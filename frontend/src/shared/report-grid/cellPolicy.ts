import type { EnumDict } from '../types/index.ts'
import { formatDecimalString } from '../utils/decimalFormat.ts'
import type {
  CellPolicy,
  GridBlockItem,
  GridBlockSchema,
  GridCellConfig,
  GridCellValue,
  GridColumn,
  GridEnumLookup,
  GridRow
} from './types.ts'

const FIXED_ITEM_ROLES = new Set(['ITEM_CODE', 'ITEM_NAME', 'FIXED_ITEM'])

/**
 * 判定列是否为固定项目展示列（永不可直接编辑）。
 */
export function isFixedColumn(field: GridColumn): boolean {
  return Boolean(field.fixedItem) || (typeof field.role === 'string' && FIXED_ITEM_ROLES.has(field.role))
}

/**
 * 构建块内固定项目映射表（itemKey 与 itemCode 双键索引）。
 */
export function buildBlockItemMap(block?: GridBlockSchema | null): Map<string, GridBlockItem> {
  const items = new Map<string, GridBlockItem>()
  for (const item of block?.items ?? []) {
    if (item.itemKey && !items.has(item.itemKey)) {
      items.set(item.itemKey, item)
    }
    if (item.itemCode && !items.has(item.itemCode)) {
      items.set(item.itemCode, item)
    }
  }
  return items
}

/**
 * 构建枚举字典查询索引表（O(1) label 查找）。
 */
export function buildEnumLookupMap(enums: readonly EnumDict[]): Map<string, GridEnumLookup> {
  const map = new Map<string, GridEnumLookup>()
  for (const dict of enums) {
    const labelsByValue = new Map<string, string>()
    for (const option of dict.options ?? []) {
      const value = String(option.value)
      if (!labelsByValue.has(value)) {
        labelsByValue.set(value, option.label)
      }
    }
    if (!map.has(dict.code)) {
      map.set(dict.code, { ...dict, labelsByValue })
    }
  }
  return map
}

function parseDisplayScale(raw: number | string | null | undefined, fallback: number): number {
  if (raw === undefined || raw === null || raw === '') return fallback
  if (typeof raw === 'number') {
    return Number.isFinite(raw) ? Math.max(0, Math.floor(raw)) : fallback
  }
  const trimmed = raw.trim()
  if (!/^\d+$/.test(trimmed)) return fallback
  return Number.parseInt(trimmed, 10)
}

/**
 * 解析单个单元格的有效填报策略（M24 / AT44）：
 * 单元格级 `item.cellConfig` 优先覆写字段级默认属性；
 * `RESULT`（公式结果）列默认只读，仅当配置了 `allowManualOverride` 或 `formulaOverridable` 时允许人工覆盖。
 */
export function resolveCellPolicy(
  block: GridBlockSchema | null | undefined,
  row: GridRow | null | undefined,
  field: GridColumn,
  itemMap?: ReadonlyMap<string, GridBlockItem>
): CellPolicy {
  const item = itemMap
    ? (row?.itemKey ? itemMap.get(row.itemKey) : undefined) ??
      (row?.itemCode ? itemMap.get(row.itemCode) : undefined)
    : (block?.items ?? []).find(
        (it) =>
          (row?.itemKey !== undefined && it.itemKey === row.itemKey) ||
          (row?.itemCode !== undefined && it.itemCode === row.itemCode)
      )

  const cellCfg: GridCellConfig =
    (field.fieldKey ? item?.cellConfig?.[field.fieldKey] : undefined) ??
    item?.cellConfig?.[field.fieldCode] ??
    {}

  const kind =
    cellCfg.kind ?? field.defaultPurpose ?? (isFixedColumn(field) ? 'FIXED_TEXT' : 'INPUT')
  const dataType = cellCfg.dataType ?? field.dataType ?? 'TEXT'
  const allowManualOverride = Boolean(cellCfg.allowManualOverride || field.formulaOverridable)

  const readonly =
    cellCfg.readonly !== undefined
      ? Boolean(cellCfg.readonly)
      : kind === 'FIXED_TEXT' ||
        (kind === 'RESULT' && !allowManualOverride) ||
        field.readonly === true ||
        field.editable === false

  const required = cellCfg.required !== undefined ? Boolean(cellCfg.required) : Boolean(field.required)
  const displayFormat = cellCfg.displayFormat ?? field.displayFormat ?? 'PLAIN'
  const fieldScale = parseDisplayScale(field.displayScale, 2)
  const displayScale = parseDisplayScale(cellCfg.displayScale, fieldScale)
  const unit = cellCfg.unit !== undefined ? cellCfg.unit : (field.unit ?? '')
  const enumCode = cellCfg.enumCode ?? field.enumCode ?? field.dictCode ?? ''
  const maxLength =
    typeof field.maxLength === 'number' && Number.isFinite(field.maxLength) && field.maxLength > 0
      ? field.maxLength
      : undefined
  const defaultValue = cellCfg.defaultValue !== undefined ? cellCfg.defaultValue : field.defaultValue

  return {
    kind,
    dataType,
    readonly,
    required,
    allowManualOverride,
    displayFormat,
    displayScale,
    unit,
    enumCode,
    maxLength,
    dateFormat: field.dateFormat || 'yyyy-MM-dd',
    defaultValue
  }
}

export interface CanEditCellParams {
  editable: boolean
  rowEditable?: (row: GridRow) => boolean
  row: GridRow
  field: GridColumn
  policy: CellPolicy
}

/**
 * 综合判定单元格是否允许写入：整体可编辑 && 行级可编辑 && 非固定列 && 策略非只读。
 */
export function canEditCellByPolicy(params: CanEditCellParams): boolean {
  const { editable, rowEditable, row, field, policy } = params
  if (!editable) return false
  if (rowEditable && !rowEditable(row)) return false
  if (isFixedColumn(field)) return false
  return !policy.readonly
}

/**
 * 安全读取行内某字段原始值（严格只读，绝不创建或修改 row.values）。
 */
export function getRowCellRawValue(row: GridRow, field: GridColumn): GridCellValue {
  if (row.values && Object.prototype.hasOwnProperty.call(row.values, field.fieldCode)) {
    return row.values[field.fieldCode]
  }
  const direct = row[field.fieldCode]
  if (typeof direct === 'string' || typeof direct === 'number' || typeof direct === 'boolean') {
    return direct
  }
  if (direct === null) {
    return null
  }
  return undefined
}

/**
 * 提取稳定行键（供 CellPatch 协议与校验错误聚焦使用）。
 */
export function resolveRowKey(row: GridRow, rowIndex: number): string {
  return row.rowKey || row.itemKey || row.recordKey || row.itemCode || `row_${rowIndex}`
}

/**
 * 按单元格策略格式化展示文本：
 * - NUMBER 强制经 `formatDecimalString` 纯字符串高精度格式化，杜绝浮点截断；
 * - BOOLEAN 映射为 `是` / `否`；
 * - ENUM 按字典编码映射为显示标签；
 * - 空值（null / undefined / ""）返回空串，与 "0" 严格区分。
 */
export function formatCellDisplay(
  val: GridCellValue,
  policy: Partial<CellPolicy>,
  enums: readonly EnumDict[] = [],
  enumMap?: ReadonlyMap<string, GridEnumLookup>
): string {
  if (val === null || val === undefined || val === '') return ''

  if (policy.dataType === 'BOOLEAN') {
    if (val === true || val === 1 || val === 'true' || val === '1' || val === '是') return '是'
    if (val === false || val === 0 || val === 'false' || val === '0' || val === '否') return '否'
  }

  if (policy.dataType === 'ENUM' || policy.enumCode) {
    const code = policy.enumCode || ''
    const mapped = code ? enumMap?.get(code) : undefined
    if (mapped) {
      return mapped.labelsByValue.get(String(val)) ?? String(val)
    }
    const dict = code ? enums.find((e) => e.code === code) : undefined
    const hit = dict?.options?.find((opt) => String(opt.value) === String(val))
    if (hit) return hit.label
  }

  if (policy.dataType === 'NUMBER') {
    if (typeof val === 'boolean') return String(val)
    const scale =
      typeof policy.displayScale === 'number' && Number.isInteger(policy.displayScale)
        ? policy.displayScale
        : 2
    return formatDecimalString(val, policy.displayFormat ?? 'PLAIN', scale)
  }

  return String(val)
}
