import type { EnumDict } from '../types/index.ts'
import { buildEnumLookupMap, getRowCellRawValue } from './cellPolicy.ts'
import { splitHeaderPath } from './headerTree.ts'
import type { GridColumn, GridEnumLookup, GridRow } from './types.ts'

export interface CsvExportOptions {
  /** 是否在业务列前附加系统“填报单位”列（兼容旧入参 includeOrg）。 */
  includeOrg?: boolean
  showReportingOrg?: boolean
  /** 是否在最前附加系统“序号”列（AT99）。 */
  showRowNo?: boolean
  /** 序号起始值（当前页传 (pageNum - 1) * pageSize + 1；全量/按条件传 1）。 */
  rowNoStart?: number
  /** 枚举字典列表，用于将枚举值格式化为中文显示名称（AT105）。 */
  enums?: readonly EnumDict[]
  /** 是否启用 CSV 公式注入防护（默认 true，保留纯负数不被误加单引号）。 */
  preventFormulaInjection?: boolean
}

const FORMULA_PREFIX_RE = /^[=+@\t\r]/
const PURE_NEGATIVE_NUMBER_RE = /^-\d+(?:\.\d+)?$/

/**
 * 单个 CSV 单元格安全转义：
 * - 防 Excel 公式注入（`=`, `+`, `@`, `\t`, `\r` 以及非纯负数的 `-` 前缀自动加单引号 `'`）；
 * - 含逗号、引号、换行时按 RFC 4180 转义双引号并包裹。
 */
export function escapeCsvCell(value: unknown, preventFormulaInjection = true): string {
  let text = value === null || value === undefined ? '' : String(value)
  if (preventFormulaInjection && text.length > 0) {
    if (
      FORMULA_PREFIX_RE.test(text) ||
      (text.startsWith('-') && !PURE_NEGATIVE_NUMBER_RE.test(text.trim()))
    ) {
      text = `'${text}`
    }
  }
  return `"${text.replace(/"/g, '""')}"`
}

function formatCsvFieldHeader(field: GridColumn): string {
  const path = splitHeaderPath(field.headerPath)
  const leaf = field.fieldName || field.fieldCode
  return path.length ? `${path.join('/')}/${leaf}` : leaf
}

function formatCsvFieldValue(
  rawVal: unknown,
  field: GridColumn,
  enumLookup: Map<string, GridEnumLookup>
): string {
  if (rawVal === null || rawVal === undefined) return ''
  const text = String(rawVal)
  if (text === '') return ''
  const dataType = String(field.dataType || 'TEXT').trim().toUpperCase()
  if (dataType === 'BOOLEAN') {
    const t = text.trim().toLowerCase()
    if (t === 'true' || t === '1' || t === '是') return '是'
    if (t === 'false' || t === '0' || t === '否') return '否'
    return text
  }
  if (dataType === 'ENUM') {
    const code = String(field.enumCode || field.dictCode || '').trim()
    const mapped = enumLookup.get(code)?.labelsByValue.get(text.trim())
    return mapped ?? text
  }
  if (dataType === 'DATE') {
    const t = text.trim()
    return /^\d{4}-\d{2}-\d{2}/.test(t) ? t.slice(0, 10) : t
  }
  return text
}

/**
 * 纯函数生成带 UTF-8 BOM 的 RFC 4180 普通导出 CSV 文本（CR-026 / AT104 / AT105）：
 * - 第一行为扁平化中文表头，紧接数据行，严禁附带字段编码行、__ORG__ 或 __ROW_NO__；
 * - 业务列按 visible !== false 过滤（所见即所得，不受 exportable 限制）；
 * - 列顺序固定为：序号（如开启）→ 填报单位（如开启）→ 可见业务列。
 */
export function buildCsvContent(
  fields: readonly GridColumn[],
  rows: readonly GridRow[],
  options: CsvExportOptions = {}
): string {
  const showReportingOrg = Boolean(options.showReportingOrg ?? options.includeOrg ?? false)
  const showRowNo = Boolean(options.showRowNo ?? false)
  const rowNoStart = Math.max(1, Math.floor(Number(options.rowNoStart) || 1))
  const preventFormulaInjection = options.preventFormulaInjection ?? true
  const enumLookup = buildEnumLookupMap(options.enums ?? [])

  const visible = fields.filter((field) => field.visible !== false)
  const headers = [
    ...(showRowNo ? ['序号'] : []),
    ...(showReportingOrg ? ['填报单位'] : []),
    ...visible.map(formatCsvFieldHeader)
  ]

  const lines: string[][] = [headers]
  let seq = rowNoStart
  for (const row of rows) {
    const line: string[] = []
    if (showRowNo) {
      line.push(String(seq++))
    }
    if (showReportingOrg) {
      line.push(String(row.sourceCompName ?? ''))
    }
    for (const field of visible) {
      let cellVal: unknown
      if (field.role === 'ITEM_CODE') {
        cellVal = row.itemCode ?? row.values?.[field.fieldCode] ?? ''
      } else if (field.role === 'ITEM_NAME') {
        cellVal = row.itemName ?? row.values?.[field.fieldCode] ?? ''
      } else {
        cellVal = getRowCellRawValue(row, field) ?? ''
      }
      line.push(formatCsvFieldValue(cellVal, field, enumLookup))
    }
    lines.push(line)
  }

  return (
    '\ufeff' +
    lines
      .map((line) => line.map((cell) => escapeCsvCell(cell, preventFormulaInjection)).join(','))
      .join('\r\n')
  )
}

/**
 * 构建 UTF-8 CSV Blob 对象。
 */
export function createCsvBlob(csvContent: string): Blob {
  return new Blob([csvContent], { type: 'text/csv;charset=utf-8' })
}

/**
 * 浏览器端触发 UTF-8 BOM CSV 文件下载（与纯构建算法分离，便于单测）。
 */
export function exportRowsToCsv(
  filename: string,
  fields: readonly GridColumn[],
  rows: readonly GridRow[],
  options: boolean | CsvExportOptions = false
): void {
  const normalized: CsvExportOptions =
    typeof options === 'boolean' ? { showReportingOrg: options } : options
  const csv = buildCsvContent(fields, rows, normalized)
  const blob = createCsvBlob(csv)
  const url = URL.createObjectURL(blob)
  try {
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = filename
    anchor.click()
  } finally {
    URL.revokeObjectURL(url)
  }
}
