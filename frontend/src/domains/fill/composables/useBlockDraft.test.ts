import test from 'node:test'
import assert from 'node:assert/strict'
import { ApiError } from '../../../shared/types/index.ts'
import type { CellPatch } from '../../../shared/report-grid/types.ts'
import type { FillRow } from '../types.ts'
import { resolveDraftRowKey, useBlockDraft } from './useBlockDraft.ts'

function deepFreeze<T>(obj: T): T {
  if (obj === null || typeof obj !== 'object') return obj
  Object.freeze(obj)
  for (const key of Object.keys(obj as Record<string, unknown>)) {
    const val = (obj as Record<string, unknown>)[key]
    if (val !== null && typeof val === 'object' && !Object.isFrozen(val)) {
      deepFreeze(val)
    }
  }
  return obj
}

test('G7 useBlockDraft: 深冻结原始行零突变、单格与批量补丁合入、改回原值与撤销', () => {
  const serverRows: readonly FillRow[] = deepFreeze([
    {
      itemKey: 'ITEM_01',
      itemCode: '01',
      itemName: '折旧费',
      rowRev: 3,
      values: { amt: '100.00', remark: '原备注' }
    },
    {
      itemKey: 'ITEM_02',
      itemCode: '02',
      itemName: '维护费',
      rowRev: 2,
      values: { amt: '200.00', remark: '' }
    }
  ])

  const unsavedLog: boolean[] = []
  let registeredGuard: { isDirty: () => boolean; onDiscard?: () => void } | null = null

  const draft = useBlockDraft({
    dirtyGuard: {
      id: 'test-fill',
      label: () => '测试表 / 块1',
      registerDirtyGuard: (guard) => {
        registeredGuard = guard
        return () => {
          registeredGuard = null
        }
      },
      setUnsaved: (dirty) => {
        unsavedLog.push(dirty)
      }
    }
  })

  draft.resetFromServer(serverRows, { multiOrg: false })
  assert.equal(draft.isDirty.value, false)
  assert.equal(registeredGuard?.isDirty(), false)

  // 1. 单格补丁：零突变原始深冻结行
  const patch1: CellPatch = {
    rowIndex: 0,
    rowKey: 'ITEM_01',
    fieldKey: 'FK_AMT',
    fieldCode: 'amt',
    previousValue: '100.00',
    value: '1234567890123456.78'
  }
  draft.applyCellPatch(patch1)
  assert.equal(serverRows[0].values.amt, '100.00', '绝不允许原地修改服务端快照')
  assert.equal(draft.displayRows.value[0].values.amt, '1234567890123456.78')
  assert.equal(draft.isDirty.value, true)
  assert.equal(registeredGuard?.isDirty(), true)

  // 2. 批量补丁合入
  draft.applyBulkPatches([
    {
      rowIndex: 0,
      rowKey: 'ITEM_01',
      fieldKey: 'FK_REMARK',
      fieldCode: 'remark',
      previousValue: '原备注',
      value: '新备注'
    },
    {
      rowIndex: 1,
      rowKey: 'ITEM_02',
      fieldKey: 'FK_AMT',
      fieldCode: 'amt',
      previousValue: '200.00',
      value: '250.00'
    }
  ])
  assert.equal(serverRows[1].values.amt, '200.00')
  assert.equal(draft.displayRows.value[0].values.remark, '新备注')
  assert.equal(draft.displayRows.value[1].values.amt, '250.00')

  // 3. 撤销最后一次批量补丁
  assert.equal(draft.undo(), true)
  assert.equal(draft.displayRows.value[0].values.remark, '原备注')
  assert.equal(draft.displayRows.value[1].values.amt, '200.00')
  assert.equal(draft.displayRows.value[0].values.amt, '1234567890123456.78')
  assert.equal(draft.isDirty.value, true)

  // 4. 改回原始值后自动恢复干净态
  draft.applyCellPatch({
    rowIndex: 0,
    rowKey: 'ITEM_01',
    fieldKey: 'FK_AMT',
    fieldCode: 'amt',
    previousValue: '1234567890123456.78',
    value: '100.00'
  })
  assert.equal(draft.isDirty.value, false)
  assert.equal(unsavedLog[unsavedLog.length - 1], false)
})

test('G7 useBlockDraft: 多单位行键结合 relUnitGid 隔离同名项目，保存遇 REV_CONFLICT 完整保留草稿', async () => {
  const multiOrgServerRows: readonly FillRow[] = deepFreeze([
    {
      relUnitGid: '1001',
      sourceCompId: 'C001',
      sourceCompName: '单位A',
      itemKey: 'ITEM_01',
      itemCode: '01',
      rowRev: 5,
      values: { amt: '10.00' }
    },
    {
      relUnitGid: '1002',
      sourceCompId: 'C002',
      sourceCompName: '单位B',
      itemKey: 'ITEM_01',
      itemCode: '01',
      rowRev: 8,
      values: { amt: '20.00' }
    }
  ])

  const draft = useBlockDraft()
  draft.resetFromServer(multiOrgServerRows, { multiOrg: true })

  const rowKeyA = resolveDraftRowKey(multiOrgServerRows[0], 0, true)
  const rowKeyB = resolveDraftRowKey(multiOrgServerRows[1], 1, true)
  assert.equal(rowKeyA, '1001::ITEM_01')
  assert.equal(rowKeyB, '1002::ITEM_01')
  assert.notEqual(rowKeyA, rowKeyB)

  // 修改单位A与单位B同名 ITEM_01，验证提交包含两个单位且末单位冲突时两者草稿均完整保留
  draft.applyCellPatch({
    rowIndex: 0,
    rowKey: rowKeyA,
    fieldKey: 'FK_AMT',
    fieldCode: 'amt',
    previousValue: '10.00',
    value: '99.50'
  })
  assert.equal(draft.displayRows.value[0].values.amt, '99.50')
  assert.equal(draft.displayRows.value[1].values.amt, '20.00')
  assert.equal(multiOrgServerRows[0].values.amt, '10.00')

  draft.applyCellPatch({
    rowIndex: 1,
    rowKey: rowKeyB,
    fieldKey: 'FK_AMT',
    fieldCode: 'amt',
    previousValue: '20.00',
    value: '88.25'
  })

  const unitsPayload = draft.buildMultiOrgSaveUnits({
    '1001': { compId: 'C001', dataRev: 7, bindingRev: 1 },
    '1002': { compId: 'C002', dataRev: 9, bindingRev: 1 }
  })
  assert.equal(unitsPayload.length, 2)
  assert.equal(unitsPayload[0].relUnitGid, '1001')
  assert.equal(unitsPayload[0].expectedDataRev, 7)
  assert.equal(unitsPayload[0].rows[0].values.amt, '99.50')
  assert.equal(unitsPayload[1].relUnitGid, '1002')
  assert.equal(unitsPayload[1].expectedDataRev, 9)
  assert.equal(unitsPayload[1].rows[0].values.amt, '88.25')

  // 模拟多单位保存末单位（单位B）遭遇 REV_CONFLICT 乐观锁冲突：两单位草稿均必须完整保留不丢失
  await assert.rejects(
    () =>
      draft.executeSave(async () => {
        throw new ApiError({
          code: 'REV_CONFLICT',
          message: '单位B数据已被其他用户更新',
          retryable: true,
          httpStatus: 409
        })
      }),
    (err: unknown) => err instanceof ApiError && err.code === 'REV_CONFLICT'
  )

  assert.equal(draft.isDirty.value, true, 'REV_CONFLICT 后必须保留未保存状态')
  assert.equal(draft.displayRows.value[0].values.amt, '99.50', 'REV_CONFLICT 后单位A草稿严禁丢失')
  assert.equal(draft.displayRows.value[1].values.amt, '88.25', 'REV_CONFLICT 后末单位B草稿严禁丢失')
  const retryUnits = draft.buildMultiOrgSaveUnits({
    '1001': { compId: 'C001', dataRev: 7, bindingRev: 1 },
    '1002': { compId: 'C002', dataRev: 9, bindingRev: 1 }
  })
  assert.equal(retryUnits.length, 2)
  assert.equal(retryUnits[0].rows[0].values.amt, '99.50')
  assert.equal(retryUnits[1].rows[0].values.amt, '88.25')
})

test('useBlockDraft: 明细临时新增行与删除键管理，单单位保存遇 REV_CONFLICT 完整保留新增与删除草稿', async () => {
  const detailRows: readonly FillRow[] = deepFreeze([
    { recordKey: 'REC_1', rowRev: 1, values: { name: '管线1', amt: '50' } },
    { recordKey: 'REC_2', rowRev: 1, values: { name: '管线2', amt: '80' } }
  ])

  const draft = useBlockDraft()
  draft.resetFromServer(detailRows, { multiOrg: false })

  const added = draft.addTempRow({ name: '新建管线', amt: '120' })
  assert.ok(added.rowKey.startsWith('__new__'))
  assert.equal(draft.displayRows.value.length, 3)

  draft.deleteRow(draft.displayRows.value[0])
  assert.equal(draft.displayRows.value.length, 2)
  assert.deepEqual(draft.deletedKeys.value, ['REC_1'])

  await assert.rejects(() =>
    draft.executeSave(async () => {
      throw new ApiError({ code: 'REV_CONFLICT', message: '修订冲突', retryable: true, httpStatus: 409 })
    })
  )

  // 冲突后新增行与删除键均完整保留
  assert.equal(draft.isDirty.value, true)
  assert.equal(draft.displayRows.value.length, 2)
  assert.deepEqual(draft.deletedKeys.value, ['REC_1'])
  const payload = draft.buildSingleOrgSavePayload()
  assert.equal(payload.rows.length, 2)
  assert.equal(payload.rows[1].values.name, '新建管线')
  assert.deepEqual(payload.deleteRecordKeys, ['REC_1'])
})

test('D-06: 保存成功但后续 loadDetail 失败时已清理草稿脏状态，不会重复提交新增行或删除键', async () => {
  const detailRows: readonly FillRow[] = deepFreeze([
    { recordKey: 'REC_1', rowRev: 1, values: { name: '管线1', amt: '50' } }
  ])
  const draft = useBlockDraft()
  draft.resetFromServer(detailRows, { multiOrg: false })

  // 新增一行并删除原行
  draft.addTempRow({ name: '新增管线A', amt: '200' })
  draft.deleteRow(draft.displayRows.value[0])
  assert.equal(draft.isDirty.value, true)
  assert.equal(draft.addedRows.value.length, 1)
  assert.deepEqual(draft.deletedKeys.value, ['REC_1'])

  let saveCalls = 0
  await draft.executeSave(async () => {
    saveCalls += 1
    return { dataRev: 2 }
  })
  // 保存落库成功后立即固化本地状态，即使随后的 loadDetail 失败也已清零脏状态
  draft.commitLocalSuccess()

  const simulateReloadFailure = async () => {
    throw new Error('网络抖动导致 loadDetail 超时')
  }
  await assert.rejects(simulateReloadFailure)

  assert.equal(saveCalls, 1)
  assert.equal(draft.isDirty.value, false, '保存成功后即使重载失败，isDirty 也必须已归零')
  assert.equal(draft.addedRows.value.length, 0, 'addedRows 必须已清空防止重复提交')
  assert.deepEqual(draft.deletedKeys.value, [], 'deletedKeys 必须已清空防止重复删除')
  assert.equal(draft.canUndo.value, false, '保存成功后 undoStack 必须已清空')
})

test('D-18: 同值连续触发 applyCellPatch 不重复压入 undoStack', () => {
  const serverRows: readonly FillRow[] = deepFreeze([
    { itemKey: 'ITEM_01', itemCode: '01', rowRev: 1, values: { remark: '初始' } }
  ])
  const draft = useBlockDraft()
  draft.resetFromServer(serverRows, { multiOrg: false })

  // 模拟 IME compositionend + input 连续派发同值
  draft.applyCellPatch({
    rowIndex: 0,
    rowKey: 'ITEM_01',
    fieldKey: 'FK_REMARK',
    fieldCode: 'remark',
    previousValue: '初始',
    value: '中文输入'
  })
  draft.applyCellPatch({
    rowIndex: 0,
    rowKey: 'ITEM_01',
    fieldKey: 'FK_REMARK',
    fieldCode: 'remark',
    previousValue: '中文输入',
    value: '中文输入'
  })

  // 只需撤销 1 次即可回到“初始”
  assert.equal(draft.undo(), true)
  assert.equal(draft.displayRows.value[0].values.remark, '初始')
  assert.equal(draft.canUndo.value, false)
})
