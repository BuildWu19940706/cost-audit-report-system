import {
  buildBlockItemMap,
  canEditCellByPolicy,
  getRowCellRawValue,
  resolveCellPolicy,
  resolveRowKey
} from './cellPolicy.ts'
import { parseClipboardMatrix } from './headerTree.ts'
import type {
  CellPatch,
  CellPolicy,
  GridBlockItem,
  GridBlockSchema,
  GridCellValue,
  GridColumn,
  GridRow,
  PasteOutcome
} from './types.ts'

export interface BuildCellPatchParams {
  block?: GridBlockSchema | null
  row: GridRow
  rowIndex: number
  field: GridColumn
  value: GridCellValue
  editable: boolean
  rowEditable?: (row: GridRow) => boolean
  itemMap?: ReadonlyMap<string, GridBlockItem>
  policy?: CellPolicy
}

/**
 * 纯函数单格受控编辑补丁生成器（G7）：
 * - 严禁修改输入 `row` 或 `row.values`；
 * - 若单元格不可写（整表只读、行级锁定、固定项目列或策略只读），返回 `null`。
 */
export function buildCellPatch(params: BuildCellPatchParams): CellPatch | null {
  const { block, row, rowIndex, field, value, editable, rowEditable, itemMap } = params
  const policy = params.policy ?? resolveCellPolicy(block, row, field, itemMap)

  if (!canEditCellByPolicy({ editable, rowEditable, row, field, policy })) {
    return null
  }

  return {
    rowIndex,
    rowKey: resolveRowKey(row, rowIndex),
    fieldKey: field.fieldKey || field.fieldCode,
    fieldCode: field.fieldCode,
    previousValue: getRowCellRawValue(row, field),
    value
  }
}

export interface BuildBulkPastePatchesParams {
  block?: GridBlockSchema | null
  rows: readonly GridRow[]
  leafFields: readonly GridColumn[]
  startRowIndex: number
  startColIndex: number
  clipboardText: string
  editable: boolean
  rowEditable?: (row: GridRow) => boolean
  itemMap?: ReadonlyMap<string, GridBlockItem>
  getPolicy?: (row: GridRow, field: GridColumn) => CellPolicy
}

const UNHANDLED_PASTE_OUTCOME: PasteOutcome = {
  handled: false,
  patches: [],
  updatedCount: 0,
  skippedReadonlyCount: 0,
  skippedOutOfBoundsCount: 0,
  totalCells: 0
}

/**
 * 纯函数 TSV 矩阵粘贴补丁生成器（G7）：
 * - 单格纯文本返回 `handled: false`，放行浏览器原生粘贴；
 * - 多格矩阵从起点行列扫描，自动跳过只读格/固定列/越界格并精确统计跳过数量；
 * - 全程不触碰、不修改输入 `rows` 数组及其嵌套对象。
 */
export function buildBulkPastePatches(params: BuildBulkPastePatchesParams): PasteOutcome {
  const {
    block,
    rows,
    leafFields,
    startRowIndex,
    startColIndex,
    clipboardText,
    editable,
    rowEditable,
    getPolicy
  } = params

  if (!editable || startRowIndex < 0 || startColIndex < 0) {
    return UNHANDLED_PASTE_OUTCOME
  }

  const matrix = parseClipboardMatrix(clipboardText)
  if (!matrix) {
    return UNHANDLED_PASTE_OUTCOME
  }

  const itemMap = params.itemMap ?? buildBlockItemMap(block)
  const patches: CellPatch[] = []
  let skippedReadonlyCount = 0
  let skippedOutOfBoundsCount = 0
  let totalCells = 0

  for (let y = 0; y < matrix.length; y++) {
    const targetRowIndex = startRowIndex + y
    const matrixRow = matrix[y]
    for (let x = 0; x < matrixRow.length; x++) {
      totalCells++
      const targetColIndex = startColIndex + x
      if (targetRowIndex >= rows.length || targetColIndex >= leafFields.length) {
        skippedOutOfBoundsCount++
        continue
      }
      const row = rows[targetRowIndex]
      const field = leafFields[targetColIndex]
      const policy = getPolicy
        ? getPolicy(row, field)
        : resolveCellPolicy(block, row, field, itemMap)

      const patch = buildCellPatch({
        block,
        row,
        rowIndex: targetRowIndex,
        field,
        value: matrixRow[x],
        editable,
        rowEditable,
        itemMap,
        policy
      })

      if (!patch) {
        skippedReadonlyCount++
        continue
      }
      patches.push(patch)
    }
  }

  return {
    handled: true,
    patches,
    updatedCount: patches.length,
    skippedReadonlyCount,
    skippedOutOfBoundsCount,
    totalCells
  }
}
