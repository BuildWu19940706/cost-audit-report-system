import { getRowCellRawValue } from './cellPolicy.ts'
import type { GridColumn, GridRow } from './types.ts'

export interface CsvExportOptions {
  /** 是否在首列附加所属单位列。 */
  includeOrg?: boolean
  /** 是否在中文表头下附加字段编码行（默认 true，保持与既有模板导入/导出兼容）。 */
  includeCodeRow?: boolean
  /** 是否启用 CSV 公式注入防护（默认 true，保留纯负数不被误加引号前缀）。 */
  preventFormulaInjection?: boolean
}

const FORMULA_PREFIX_RE = /^[=+@\t\r]/
const PURE_NEGATIVE_NUMBER_RE = /^-\d+(?:\.\d+)?$/

/**
 * 单个 CSV 单元格安全转义：
 * - 防 Excel 公式注入（`=`, `+`, `@`, `\t`, `\r` 以及非纯负数的 `-` 前缀自动加单引号 `'`）；
 * - 双引号转义为 `""` 并始终以双引号包裹。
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

/**
 * 纯函数生成带 UTF-8 BOM 的 RFC 4180 CSV 文本。
 */
export function buildCsvContent(
  fields: readonly GridColumn[],
  rows: readonly GridRow[],
  options: CsvExportOptions = {}
): string {
  const {
    includeOrg = false,
    includeCodeRow = true,
    preventFormulaInjection = true
  } = options

  const visible = fields.filter((field) => field.exportable !== false)
  const headers = [
    ...(includeOrg ? ['所属单位'] : []),
    ...visible.map((field) => field.fieldName || field.fieldCode)
  ]
  const codes = [
    ...(includeOrg ? ['__ORG__'] : []),
    ...visible.map((field) => field.fieldCode)
  ]

  const lines: string[][] = includeCodeRow ? [headers, codes] : [headers]
  for (const row of rows) {
    const line: string[] = []
    if (includeOrg) {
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
      line.push(cellVal === null || cellVal === undefined ? '' : String(cellVal))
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
    typeof options === 'boolean' ? { includeOrg: options } : options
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
