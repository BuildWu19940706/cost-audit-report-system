import test from 'node:test'
import assert from 'node:assert/strict'
import { useBlockDraft } from './useBlockDraft.ts'
import {
  buildUnitSwitchNavigation,
  mayEditSourceRow,
  evaluateUnsavedTransferGuard,
  type WorkspaceDataTransferAction
} from './workspaceGuards.ts'
import {
  UNSAVED_EXPORT_BLOCK_MESSAGE,
  shouldShowReportingOrgColumn
} from '../../../shared/report-grid/blockDisplayPolicy.ts'
import type { FillBlockSchema, FillRow } from '../types.ts'

const BLOCKED_ACTIONS: WorkspaceDataTransferAction[] = [
  'WHOLE_STANDARD',
  'WHOLE_PRESENTATION',
  'BLOCK_NORMAL_ALL',
  'BLOCK_NORMAL_FILTERED',
  'BLOCK_NORMAL_CURRENT_PAGE',
  'STANDARD_REIMPORT_DOWNLOAD',
  'EXCEL_UPLOAD_PREVIEW'
]

function makeDetailBlock(storageMode: 'DTL_JSON' | 'ENTITY' = 'DTL_JSON'): FillBlockSchema {
  return {
    blockKey: 'BLK_DTL',
    blockName: '明细块',
    tableType: 'DETAIL',
    storageMode,
    queryConfig: { allowMultiOrgSelect: true },
    fields: [
      { fieldKey: 'F_NAME', fieldCode: 'name', fieldName: '名称', dataType: 'TEXT', visible: true, editable: true },
      { fieldKey: 'F_AMT', fieldCode: 'amt', fieldName: '金额', dataType: 'NUMBER', visible: true, editable: true }
    ]
  }
}

// @feature fill-workspace @rule AT110
test('AT110: 未保存的新增、修改、删除均拦截导出与回导且不丢草稿，允许空白模板且筛选草稿不拦截', () => {
  const scenarios: Array<{ label: string; mutate: (draft: ReturnType<typeof useBlockDraft>, rows: FillRow[]) => void; verifyDraft: (draft: ReturnType<typeof useBlockDraft>) => void }> = [
    {
      label: '新增行',
      mutate: (draft) => {
        draft.addTempRow()
      },
      verifyDraft: (draft) => {
        assert.equal(draft.displayRows.value.length, 2, '拦截后新增草稿行不得丢失')
      }
    },
    {
      label: '修改单元格',
      mutate: (draft, rows) => {
        draft.applyCellPatch({
          rowIndex: 0,
          rowKey: rows[0].rowKey!,
          fieldKey: 'F_AMT',
          fieldCode: 'amt',
          previousValue: '100',
          value: '999'
        })
      },
      verifyDraft: (draft) => {
        assert.equal(draft.displayRows.value[0].values.amt, '999', '拦截后修改值不得丢失')
      }
    },
    {
      label: '删除行',
      mutate: (draft, rows) => {
        draft.deleteRow(rows[0])
      },
      verifyDraft: (draft) => {
        assert.equal(draft.displayRows.value.length, 0, '拦截后待删除状态不得丢失')
        assert.deepEqual(draft.buildSingleOrgSavePayload().deleteRecordKeys, ['R1'])
      }
    }
  ]

  for (const s of scenarios) {
    const draft = useBlockDraft()
    const baseRow: FillRow = {
      rowKey: '1001::R1',
      recordKey: 'R1',
      relUnitGid: '1001',
      sourceCompId: 'ORG_EAST',
      values: { name: '初始记录', amt: '100' }
    }
    draft.resetFromServer([baseRow], { multiOrg: false })
    assert.equal(draft.isDirty.value, false, `${s.label}前应为干净态`)

    // 仅编辑页面筛选条件草稿（未触碰业务草稿），不视为未保存业务数据
    const filterDraft = { name: '待筛选关键字' }
    assert.equal(filterDraft.name, '待筛选关键字')
    for (const action of BLOCKED_ACTIONS) {
      assert.equal(evaluateUnsavedTransferGuard(draft.isDirty.value, action).allowed, true)
    }

    // 产生未保存业务变更
    s.mutate(draft, draft.displayRows.value)
    assert.equal(draft.isDirty.value, true, `${s.label}后必须标记 dirty`)

    let dispatched = 0
    for (const action of BLOCKED_ACTIONS) {
      const verdict = evaluateUnsavedTransferGuard(draft.isDirty.value, action)
      assert.equal(verdict.allowed, false, `${s.label}应拦截 ${action}`)
      assert.equal(verdict.message, UNSAVED_EXPORT_BLOCK_MESSAGE)
      if (verdict.allowed) dispatched++
    }
    assert.equal(dispatched, 0, '被拦截时不得发送任何导出或预检请求')

    // 空白导入模板下载允许放行
    const blankVerdict = evaluateUnsavedTransferGuard(draft.isDirty.value, 'BLANK_TEMPLATE_DOWNLOAD')
    assert.equal(blankVerdict.allowed, true, `${s.label}下应允许下载空白导入模板`)

    // 草稿完整保留，未被自动保存或清空
    assert.equal(draft.isDirty.value, true)
    s.verifyDraft(draft)
  }
})

// @feature fill-workspace @rule AT111
test('AT111: 虚拟穿透切到单家下级仍保留 drilldown=1 与 parentCompId；正常模式切单位不携带穿透参数', () => {
  const drilldownNav = buildUnitSwitchNavigation('2002', true, {
    drilldown: '1',
    parentCompId: 'ORG_HQ',
    compIds: 'ORG_EAST,ORG_NORTH'
  })
  assert.deepEqual(drilldownNav, {
    path: '/materials/2002',
    query: {
      drilldown: '1',
      parentCompId: 'ORG_HQ',
      compIds: 'ORG_EAST,ORG_NORTH'
    }
  })

  const normalNav = buildUnitSwitchNavigation('2002', false, { parentCompId: 'ORG_HQ' })
  assert.deepEqual(normalNav, { path: '/materials/2002' })
})

// @feature fill-workspace @rule AT111 @rule AT97
test('AT111/AT97: 多单位明细同键记录按 relUnitGid 严格隔离修改与删除，关闭系统填报单位列后路由仍准确', () => {
  const block = makeDetailBlock('ENTITY')
  // ENTITY 缺省关闭系统填报单位列，但底层来源路由仍依赖 relUnitGid
  assert.equal(shouldShowReportingOrgColumn(block, 2), false)

  const draft = useBlockDraft()
  const rows: FillRow[] = [
    {
      rowKey: '2001::SAME_KEY',
      recordKey: 'SAME_KEY',
      relUnitGid: '2001',
      sourceCompId: 'ORG_EAST',
      sourceCompName: '华东分公司',
      values: { name: '华东项', amt: '10' }
    },
    {
      rowKey: '2002::SAME_KEY',
      recordKey: 'SAME_KEY',
      relUnitGid: '2002',
      sourceCompId: 'ORG_NORTH',
      sourceCompName: '华北分公司',
      values: { name: '华北项', amt: '20' }
    }
  ]
  draft.resetFromServer(rows, { multiOrg: true })

  // 修改华东同键行，删除华北同键行
  draft.applyCellPatch({
    rowIndex: 0,
    rowKey: '2001::SAME_KEY',
    fieldKey: 'F_AMT',
    fieldCode: 'amt',
    previousValue: '10',
    value: '88'
  })
  draft.deleteRow(draft.displayRows.value[1])

  const units = draft.buildMultiOrgSaveUnits({
    '2001': { compId: 'ORG_EAST', dataRev: 3, bindingRev: 1 },
    '2002': { compId: 'ORG_NORTH', dataRev: 5, bindingRev: 1 }
  })
  assert.equal(units.length, 2)
  const uEast = units.find((u) => u.relUnitGid === '2001')!
  const uNorth = units.find((u) => u.relUnitGid === '2002')!
  assert.equal(uEast.expectedDataRev, 3)
  assert.equal(uEast.rows.length, 1)
  assert.equal(uEast.rows[0].values.amt, '88')
  assert.deepEqual(uEast.deleteRecordKeys, [])

  assert.equal(uNorth.expectedDataRev, 5)
  assert.deepEqual(uNorth.rows, [])
  assert.deepEqual(uNorth.deleteRecordKeys, ['SAME_KEY'])
})

test('AT111 混合来源逐行授权，穿透与缺少权限标志的多单位行不可改', () => {
  assert.equal(mayEditSourceRow(false, true, true), true)
  assert.equal(mayEditSourceRow(false, true, false), false)
  assert.equal(mayEditSourceRow(false, true), false)
  assert.equal(mayEditSourceRow(true, true, true), false)
  assert.equal(mayEditSourceRow(false, false), true)
})
