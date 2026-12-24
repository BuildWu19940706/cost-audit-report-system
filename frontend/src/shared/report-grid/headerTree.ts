import type { GridColumn, HeaderTreeNode } from './types.ts'

/**
 * 解析 headerPath（支持 `\/` 转义为字面斜杠），将平铺路径转换为多级表头分段数组。
 * 遵循 CR-006 4.11：仅识别 `/` 为层级分隔符，`>` 与 `|` 视为普通字符。
 */
export function splitHeaderPath(rawPath: string | readonly string[] | null | undefined): string[] {
  if (!rawPath) return []
  if (Array.isArray(rawPath)) {
    return rawPath.map((segment) => String(segment || '').trim()).filter(Boolean)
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

/**
 * 将列定义数组构建为递归多级表头树（M20 / M21 / AT26）。
 * 仅合并相邻且同名的上层分组节点，绝不跨列误合并非相邻同名分组。
 */
export function buildHeaderTree(fields: readonly GridColumn[]): HeaderTreeNode[] {
  const roots: HeaderTreeNode[] = []
  for (let i = 0; i < fields.length; i++) {
    const field = fields[i]
    const segments = splitHeaderPath(field.headerPath)
    let level = roots
    for (let depth = 0; depth < segments.length; depth++) {
      const seg = segments[depth]
      const last = level[level.length - 1]
      if (last && !last.field && last.label === seg && last.children) {
        level = last.children
      } else {
        const children: HeaderTreeNode[] = []
        const groupNode: HeaderTreeNode = {
          key: `GRP_${depth}_${i}_${seg}`,
          label: seg,
          children
        }
        level.push(groupNode)
        level = children
      }
    }
    level.push({
      key: field.fieldKey || field.fieldCode || `COL_${i}`,
      label: field.fieldName || field.fieldCode,
      field
    })
  }
  return roots
}

/**
 * 按从左到右的展示顺序提取多级表头树中的全部叶列定义。
 */
export function collectLeafFields(nodes: readonly HeaderTreeNode[]): GridColumn[] {
  const leaves: GridColumn[] = []
  for (const node of nodes) {
    if (node.children && node.children.length > 0) {
      leaves.push(...collectLeafFields(node.children))
    } else if (node.field) {
      leaves.push(node.field)
    }
  }
  return leaves
}

/**
 * 解析剪贴板中的 TSV / 多行矩阵文本（兼容 Excel 双引号包裹内嵌换行/制表符与 `""` 转义）。
 * @returns 至少包含 2 行或 2 列时返回二维字符串矩阵；单格纯文本返回 `null`（放行原生粘贴）。
 */
export function parseClipboardMatrix(text: string): string[][] | null {
  if (!text) return null
  const source = text.replace(/\r\n/g, '\n').replace(/\r/g, '\n').replace(/\n$/, '')
  if (!/[\t\n]/.test(source)) return null

  const matrix: string[][] = [[]]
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
      while (end < source.length && source[end] !== '\t' && source[end] !== '\n') {
        end++
      }
      matrix[matrix.length - 1].push(source.slice(start, end))
    }
    if (source[end] === '\n') {
      matrix.push([])
    }
    start = end + 1
  }

  return matrix.length > 1 || matrix[0].length > 1 ? matrix : null
}
