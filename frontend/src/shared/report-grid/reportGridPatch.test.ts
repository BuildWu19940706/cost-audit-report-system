import test from 'node:test'
import assert from 'node:assert/strict'
import { resolveRowKey } from './cellPolicy.ts'
import { buildCellPatch, buildBulkPastePatches } from './reportGridPatch.ts'
import type { GridBlockSchema, GridColumn, GridRow } from './types.ts'

/** 递归深冻结工具：任何原地突变都会在严格模式下立刻抛出 TypeError（G7 核心反例）。 */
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

function createFixture() {
  const fields: GridColumn[] = [
    { fieldKey: 'FK_CODE', fieldCode: 'itemCode', fieldName: '编码', role: 'ITEM_CODE', dataType: 'TEXT' },
    { fieldKey: 'FK_IN1', fieldCode: 'amount1', fieldName: '金额1', dataType: 'NUMBER', defaultPurpose: 'INPUT' },
    { fieldKey: 'FK_CALC', fieldCode: 'total', fieldName: '合计', dataType: 'NUMBER', defaultPurpose: 'RESULT' },
    { fieldKey: 'FK_IN2', fieldCode: 'amount2', fieldName: '金额2', dataType: 'NUMBER', defaultPurpose: 'INPUT' }
  ]

  const block: GridBlockSchema = deepFreeze({
    blockKey: 'BLK_1',
    tableType: 'DIMENSION',
    fields,
    items: [
      {
        itemKey: 'ROW_1',
        itemCode: '01'
      },
      {
        itemKey: 'ROW_2',
        itemCode: '02',
        cellConfig: {
          FK_IN2: { readonly: true }
        }
      }
    ]
  })

  const rows: readonly GridRow[] = deepFreeze([
    {
      itemKey: 'ROW_1',
      itemCode: '01',
      values: { amount1: '100.00', total: '150.00', amount2: '50.00' }
    },
    {
      itemKey: 'ROW_2',
      itemCode: '02',
      values: { amount1: '200.00', total: '260.00', amount2: '60.00' }
    }
  ])

  return { block, fields: deepFreeze(fields), rows }
}

test('G7 单格编辑补丁：深冻结 rows 零原地突变，只读格返回 null，可写格产出精确 CellPatch', () => {
  const { block, fields, rows } = createFixture()

  // 1. 合法可写单元格：不抛 TypeError，产出精确补丁且原 rows 纹丝不动
  const patch = buildCellPatch({
    block,
    row: rows[0],
    rowIndex: 0,
    field: fields[1],
    value: '1234567890123456.78',
    editable: true
  })

  assert.deepEqual(patch, {
    rowIndex: 0,
    rowKey: 'ROW_1',
    fieldKey: 'FK_IN1',
    fieldCode: 'amount1',
    previousValue: '100.00',
    value: '1234567890123456.78'
  })
  assert.equal(rows[0].values?.amount1, '100.00')

  // 2. 公式只读列：零补丁生成
  const readonlyPatch = buildCellPatch({
    block,
    row: rows[0],
    rowIndex: 0,
    field: fields[2],
    value: '999',
    editable: true
  })
  assert.equal(readonlyPatch, null)

  // 3. 单元格级覆盖只读：零补丁生成
  const cellOverrideReadonlyPatch = buildCellPatch({
    block,
    row: rows[1],
    rowIndex: 1,
    field: fields[3],
    value: '888',
    editable: true
  })
  assert.equal(cellOverrideReadonlyPatch, null)

  // 4. 整表只读或行级锁定：零补丁生成
  assert.equal(
    buildCellPatch({
      block,
      row: rows[0],
      rowIndex: 0,
      field: fields[1],
      value: '777',
      editable: false
    }),
    null
  )
  assert.equal(
    buildCellPatch({
      block,
      row: rows[0],
      rowIndex: 0,
      field: fields[1],
      value: '777',
      editable: true,
      rowEditable: () => false
    }),
    null
  )
})

test('G7 含只读列的 TSV 矩阵粘贴：深冻结 rows 零 TypeError 突变，只读格零补丁且精确统计跳过数', () => {
  const { block, fields, rows } = createFixture()

  // 从 (row=0, col=1 [amount1]) 粘贴 3 行 x 4 列：
  // - col=1 (amount1): row0 可写, row1 可写
  // - col=2 (total, RESULT 只读): row0 跳过, row1 跳过
  // - col=3 (amount2): row0 可写, row1 因 cellConfig.readonly=true 跳过
  // - 第 4 列超出列边界: row0/row1 各越界 1 格
  // - 第 3 行超出 row 边界: 4 格越界
  const clipboardText = [
    '101\t999\t51\tEXTRA_C1',
    '201\t888\t61\tEXTRA_C2',
    '301\t777\t71\tEXTRA_C3'
  ].join('\r\n')

  const outcome = buildBulkPastePatches({
    block,
    rows,
    leafFields: fields,
    startRowIndex: 0,
    startColIndex: 1,
    clipboardText,
    editable: true
  })

  assert.equal(outcome.handled, true)
  assert.equal(outcome.totalCells, 12)
  assert.equal(outcome.updatedCount, 3)
  assert.equal(outcome.skippedReadonlyCount, 3)
  assert.equal(outcome.skippedOutOfBoundsCount, 6)

  assert.deepEqual(outcome.patches, [
    {
      rowIndex: 0,
      rowKey: 'ROW_1',
      fieldKey: 'FK_IN1',
      fieldCode: 'amount1',
      previousValue: '100.00',
      value: '101'
    },
    {
      rowIndex: 0,
      rowKey: 'ROW_1',
      fieldKey: 'FK_IN2',
      fieldCode: 'amount2',
      previousValue: '50.00',
      value: '51'
    },
    {
      rowIndex: 1,
      rowKey: 'ROW_2',
      fieldKey: 'FK_IN1',
      fieldCode: 'amount1',
      previousValue: '200.00',
      value: '201'
    }
  ])

  // 深冻结原数据丝毫未被修改
  assert.equal(rows[0].values?.amount1, '100.00')
  assert.equal(rows[0].values?.total, '150.00')
  assert.equal(rows[0].values?.amount2, '50.00')
  assert.equal(rows[1].values?.amount1, '200.00')
  assert.equal(rows[1].values?.amount2, '60.00')
})

test('TSV 矩阵粘贴：单格纯文本不拦截（handled=false），行级只读锁正确计入跳过数', () => {
  const { block, fields, rows } = createFixture()

  const singleOutcome = buildBulkPastePatches({
    block,
    rows,
    leafFields: fields,
    startRowIndex: 0,
    startColIndex: 1,
    clipboardText: '12345.67',
    editable: true
  })
  assert.equal(singleOutcome.handled, false)
  assert.equal(singleOutcome.patches.length, 0)

  const rowLockedOutcome = buildBulkPastePatches({
    block,
    rows,
    leafFields: fields,
    startRowIndex: 0,
    startColIndex: 1,
    clipboardText: '11\t22\n33\t44',
    editable: true,
    rowEditable: (row) => row.itemKey !== 'ROW_2'
  })
  assert.equal(rowLockedOutcome.handled, true)
  // row0: amount1 可写(1), total 只读(跳过1); row1: 整行锁住 -> 2 格均计入 skippedReadonlyCount
  assert.equal(rowLockedOutcome.updatedCount, 1)
  assert.equal(rowLockedOutcome.skippedReadonlyCount, 3)
  assert.equal(rowLockedOutcome.patches[0].rowKey, 'ROW_1')
  assert.equal(rowLockedOutcome.patches[0].value, '11')
})

test('不可变行克隆稳定 rowKey（含兜底 row_${rowIndex}）及 ENUM/DATE 单格与矩阵粘贴补丁', () => {
  const fields: readonly GridColumn[] = deepFreeze([
    {
      fieldKey: 'FK_ENUM',
      fieldCode: 'pipeType',
      fieldName: '管网类型',
      dataType: 'ENUM',
      defaultPurpose: 'INPUT'
    },
    {
      fieldKey: 'FK_DATE',
      fieldCode: 'bizDate',
      fieldName: '投产日期',
      dataType: 'DATE',
      defaultPurpose: 'INPUT'
    }
  ])

  // 无 itemKey / rowKey 的明细临时行，回退至 row_${rowIndex}
  const initialRow: GridRow = deepFreeze({ values: { pipeType: 'TRUNK', bizDate: '2026-01-01' } })
  const clonedRow: GridRow = deepFreeze({ values: { pipeType: 'BRANCH', bizDate: '2026-01-01' } })

  assert.equal(resolveRowKey(initialRow, 0), 'row_0')
  assert.equal(resolveRowKey(clonedRow, 0), 'row_0')

  const enumPatch = buildCellPatch({
    row: initialRow,
    rowIndex: 0,
    field: fields[0],
    value: 'BRANCH',
    editable: true
  })
  assert.deepEqual(enumPatch, {
    rowIndex: 0,
    rowKey: 'row_0',
    fieldKey: 'FK_ENUM',
    fieldCode: 'pipeType',
    previousValue: 'TRUNK',
    value: 'BRANCH'
  })

  const rows: readonly GridRow[] = deepFreeze([
    initialRow,
    { values: { pipeType: 'TRUNK', bizDate: '2026-02-01' } }
  ])
  const pasteOutcome = buildBulkPastePatches({
    rows,
    leafFields: fields,
    startRowIndex: 0,
    startColIndex: 0,
    clipboardText: 'BRANCH\t2026-06-30\nTRUNK\t2026-12-31',
    editable: true
  })

  assert.equal(pasteOutcome.handled, true)
  assert.equal(pasteOutcome.updatedCount, 4)
  assert.equal(pasteOutcome.skippedReadonlyCount, 0)
  assert.deepEqual(
    pasteOutcome.patches.map((p) => [p.rowKey, p.fieldCode, p.value]),
    [
      ['row_0', 'pipeType', 'BRANCH'],
      ['row_0', 'bizDate', '2026-06-30'],
      ['row_1', 'pipeType', 'TRUNK'],
      ['row_1', 'bizDate', '2026-12-31']
    ]
  )
  assert.equal(rows[0].values?.bizDate, '2026-01-01')
})
