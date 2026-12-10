import type { ComputedRef, InjectionKey, Ref } from 'vue'

export type CellDirection = 'next' | 'prev' | 'down' | 'up'

export const reportTableKey: InjectionKey<{
  itemMap: ComputedRef<Map<string, any>>
  enumMap: ComputedRef<Map<string, any>>
  getCellPolicy: (row: any, field: any) => ReturnType<typeof resolveCellPolicy>
  cellKey: (row: any, field: any) => string
  activeCellKey: Ref<string>
  setActiveCell: (key: string) => void
  issueCellDomId: (row: any, field: any) => string
  flashingCellKey: Ref<string>
  moveToAdjacentCell: (row: any, field: any, direction: CellDirection) => boolean
  pasteMatrix: (row: any, field: any, text: string) => boolean
  canEditRow: (row: any) => boolean
}> = Symbol('报表单元格')

export interface HeaderNode {
  key: string
  label: string
  field?: any
  children?: HeaderNode[]
}

/**
 * 解析 headerPath（支持 \/ 转义为字面斜杠），将平铺字段转换为嵌套多级表头树。
 */
export function splitHeaderPath(rawPath: any): string[] {
  if (!rawPath) return []
  if (Array.isArray(rawPath)) {
    return rawPath.map((s) => String(s || '').trim()).filter(Boolean)
  }
  const str = String(rawPath).trim()
  if (!str) return []
  const parts: string[] = []
  let buf = ''
  for (let i = 0; i < str.length; i++) {
    if (str[i] === '\\' && str[i + 1] === '/') {
      buf += '/'
      i++
    } else if (str[i] === '/') {
      if (buf.trim()) parts.push(buf.trim())
      buf = ''
    } else {
      buf += str[i]
    }
  }
  if (buf.trim()) parts.push(buf.trim())
  return parts
}

export function buildHeaderTree(fields: any[]): HeaderNode[] {
  const roots: HeaderNode[] = []
  for (let i = 0; i < fields.length; i++) {
    const f = fields[i]
    const segments = splitHeaderPath(f.headerPath)
    let level = roots
    for (let d = 0; d < segments.length; d++) {
      const seg = segments[d]
      // 仅合并相邻同名的上层分组节点，防止跨越不同区块错误合并
      const last = level[level.length - 1]
      if (last && !last.field && last.label === seg) {
        level = last.children!
      } else {
        const node: HeaderNode = {
          key: `GRP_${d}_${i}_${seg}`,
          label: seg,
          children: []
        }
        level.push(node)
        level = node.children!
      }
    }
    level.push({
      key: f.fieldKey || f.fieldCode || `COL_${i}`,
      label: f.fieldName || f.fieldCode,
      field: f
    })
  }
  return roots
}

export function collectLeafFields(nodes: HeaderNode[]): any[] {
  return nodes.flatMap(node => node.children?.length ? collectLeafFields(node.children) : node.field ? [node.field] : [])
}

/**
 * 解析剪贴板中的 TSV/多行矩阵文本（兼容 Excel 双引号包裹与双引号转义）。
 * @param text 剪贴板纯文本
 * @returns 至少包含 2 行或 2 列时返回二维字符串矩阵；单格纯文本返回 `null`（调用方据此放行原生粘贴）
 */
export function parseClipboardMatrix(text: string): string[][] | null {
  const source = text.replace(/\r\n/g, '\n').replace(/\n$/, '')
  if (!/[\t\n]/.test(source)) return null
  const matrix: string[][] = [[]]
  // Excel 对包含制表符、换行或引号的字段加双引号，字段内部的双引号写成两个。
  const quotedField = /"((?:[^"]|"")*)"(?=[\t\n]|$)/y
  let start = 0
  while (start <= source.length) {
    quotedField.lastIndex = start
    const quoted = source[start] === '"' ? quotedField.exec(source) : null
    let end = start
    if (quoted) {
      end = quotedField.lastIndex
      matrix[matrix.length - 1].push(quoted[1].replace(/""/g, '"'))
    } else {
      while (end < source.length && source[end] !== '\t' && source[end] !== '\n') end++
      matrix[matrix.length - 1].push(source.slice(start, end))
    }
    if (source[end] === '\n') matrix.push([])
    start = end + 1
  }
  return matrix.length > 1 || matrix[0].length > 1 ? matrix : null
}

/**
 * 解析单个单元格的有效填报策略（M24 / AT44）：
 * 单元格级 `item.cellConfig` 优先覆写字段级默认属性；`RESULT`（公式结果）列默认只读，
 * 仅当配置了 `allowManualOverride` 或 `formulaOverridable` 时允许具备权限的用户人工覆盖。
 */
export function resolveCellPolicy(block: any, row: any, field: any, itemMap?: Map<string, any>) {
  const item = itemMap
    ? itemMap.get(row?.itemKey) ?? itemMap.get(row?.itemCode)
    : (block?.items || []).find((it: any) => it.itemKey === row?.itemKey || it.itemCode === row?.itemCode)
  const cellCfg = item?.cellConfig?.[field.fieldKey] || item?.cellConfig?.[field.fieldCode] || {}
  const defaultPurpose = cellCfg.kind || field.defaultPurpose || (field.role && ['ITEM_CODE', 'ITEM_NAME', 'FIXED_ITEM'].includes(field.role) ? 'FIXED_TEXT' : 'INPUT')
  const dataType = cellCfg.dataType || field.dataType || 'TEXT'
  const readonly = cellCfg.readonly !== undefined
    ? !!cellCfg.readonly
    : (defaultPurpose === 'FIXED_TEXT' || (defaultPurpose === 'RESULT' && !cellCfg.allowManualOverride && !field.formulaOverridable) || field.readonly === true || field.editable === false)
  const required = cellCfg.required !== undefined ? !!cellCfg.required : !!field.required
  const displayFormat = cellCfg.displayFormat || field.displayFormat || 'PLAIN'
  const displayScale = cellCfg.displayScale !== undefined && cellCfg.displayScale !== '' ? Number(cellCfg.displayScale) : (field.displayScale ?? 2)
  const unit = cellCfg.unit !== undefined ? cellCfg.unit : (field.unit || '')
  const enumCode = cellCfg.enumCode || field.enumCode || field.dictCode || ''
  return {
    kind: defaultPurpose,
    dataType,
    readonly,
    required,
    allowManualOverride: !!(cellCfg.allowManualOverride || field.formulaOverridable),
    displayFormat,
    displayScale,
    unit,
    enumCode,
    maxLength: field.maxLength,
    dateFormat: field.dateFormat || 'yyyy-MM-dd',
    defaultValue: cellCfg.defaultValue !== undefined ? cellCfg.defaultValue : field.defaultValue
  }
}

/**
 * 按单元格策略格式化展示值：
 * - BOOLEAN 映射为 是/否；ENUM 按字典编码映射为显示标签；
 * - NUMBER 按 displayFormat（PLAIN / THOUSANDS / PERCENT）与 displayScale 格式化，
 *   其中 PERCENT 遵循“存储小数、展示乘 100 并附 %”口径（如 0.125 -> 12.50%）。
 */
export function formatCellDisplay(val: any, policy: any, enums: any[] = [], enumMap?: Map<string, any>): string {
  if (val === null || val === undefined || val === '') return ''
  if (policy.dataType === 'BOOLEAN') {
    if ([true, 1, 'true', '1', '是'].includes(val)) return '是'
    if ([false, 0, 'false', '0', '否'].includes(val)) return '否'
  }
  if (policy.dataType === 'ENUM' || policy.enumCode) {
    const dict = enumMap ? enumMap.get(policy.enumCode) : enums.find((e) => e.code === policy.enumCode)
    if (dict?.labelsByValue) return dict.labelsByValue.get(String(val)) ?? String(val)
    const hit = dict?.options?.find((o: any) => String(o.value) === String(val))
    if (hit) return hit.label
  }
  if (policy.dataType === 'NUMBER') {
    const n = Number(val)
    if (!Number.isNaN(n)) {
      const scale = Number.isInteger(policy.displayScale) ? policy.displayScale : 2
      if (policy.displayFormat === 'PERCENT') {
        return `${(n * 100).toFixed(scale)}%`
      }
      if (policy.displayFormat === 'THOUSANDS') {
        return n.toLocaleString('zh-CN', { minimumFractionDigits: scale, maximumFractionDigits: scale })
      }
      return n.toFixed(scale)
    }
  }
  return String(val)
}

export function exportRowsToCsv(filename: string, fields: any[], rows: any[], includeOrg = false) {
  const visible = fields.filter((f) => f.exportable !== false)
  const headers = [
    ...(includeOrg ? ['所属单位'] : []),
    ...visible.map((f) => f.fieldName || f.fieldCode)
  ]
  const codes = [
    ...(includeOrg ? ['__ORG__'] : []),
    ...visible.map((f) => f.fieldCode)
  ]
  const lines = [headers, codes]
  for (const r of rows) {
    const line: string[] = []
    if (includeOrg) line.push(String(r.sourceCompName || ''))
    for (const f of visible) {
      let v: any
      if (f.role === 'ITEM_CODE') v = r.itemCode ?? r.values?.[f.fieldCode] ?? ''
      else if (f.role === 'ITEM_NAME') v = r.itemName ?? r.values?.[f.fieldCode] ?? ''
      else v = r.values?.[f.fieldCode] ?? r[f.fieldCode] ?? ''
      line.push(v === null || v === undefined ? '' : String(v))
    }
    lines.push(line)
  }
  const csv = '\ufeff' + lines.map((row) => row.map((c) => `"${String(c).replace(/"/g, '""')}"`).join(',')).join('\r\n')
  const blob = new Blob([csv], { type: 'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  a.click()
  URL.revokeObjectURL(url)
}
