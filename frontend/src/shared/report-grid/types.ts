import type { DecimalDisplayFormat } from '../utils/decimalFormat.ts'
import type { EnumDict, ValidationSeverity } from '../types/index.ts'

/** 单元格原始值类型（高精度金额以 string 传递，严禁静默转为浮点）。 */
export type GridCellValue = string | number | boolean | null | undefined

/** 单元格数据类型。 */
export type GridDataType = 'TEXT' | 'NUMBER' | 'DATE' | 'ENUM' | 'BOOLEAN' | (string & {})

/** 单元格用途分类。 */
export type GridCellKind = 'INPUT' | 'RESULT' | 'FIXED_TEXT' | (string & {})

/** 字段角色。 */
export type GridFieldRole = 'ITEM_CODE' | 'ITEM_NAME' | 'FIXED_ITEM' | 'DATA' | (string & {})

/** 单元格值来源状态（用于右上角角标与提示）。 */
export type GridValueState =
  | 'CALCULATED'
  | 'MANUAL_OVERRIDE'
  | 'FETCHED'
  | 'AGGREGATED'
  | (string & {})

/** 网格键盘导航方向。 */
export type GridCellDirection = 'next' | 'prev' | 'down' | 'up'

/** 维度项目上的单元格级策略覆盖配置（M24 / AT44）。 */
export interface GridCellConfig {
  kind?: GridCellKind
  dataType?: GridDataType
  readonly?: boolean
  required?: boolean
  allowManualOverride?: boolean
  displayFormat?: DecimalDisplayFormat
  displayScale?: number | string | null
  unit?: string
  enumCode?: string
  defaultValue?: GridCellValue
}

/** 维度块固定项目定义。 */
export interface GridBlockItem {
  itemKey?: string
  itemCode?: string
  itemName?: string
  attrs?: Readonly<Record<string, GridCellValue>>
  cellConfig?: Readonly<Record<string, GridCellConfig>>
}

/** 块级表头元信息。 */
export interface GridReportInfo {
  title?: string
  unitInfo?: string
  instructions?: string
}

/** 动态表格列定义。 */
export interface GridColumn {
  fieldKey?: string
  fieldCode: string
  fieldName?: string
  headerPath?: string | readonly string[] | null
  role?: GridFieldRole
  fixedItem?: boolean
  visible?: boolean
  exportable?: boolean
  dataType?: GridDataType
  defaultPurpose?: GridCellKind
  readonly?: boolean
  editable?: boolean
  required?: boolean
  formulaOverridable?: boolean
  displayFormat?: DecimalDisplayFormat
  displayScale?: number | null
  unit?: string
  enumCode?: string
  dictCode?: string
  maxLength?: number | null
  dateFormat?: string
  defaultValue?: GridCellValue
  width?: number
  minWidth?: number
}

/** 动态表格块结构描述。 */
export interface GridBlockSchema {
  blockKey?: string
  blockName?: string
  tableType?: 'DIMENSION' | 'DETAIL' | 'ENTITY' | (string & {})
  fields?: readonly GridColumn[]
  items?: readonly GridBlockItem[]
  reportInfo?: GridReportInfo
}

/** 受控表格行数据（严格只读消费，引擎永不原地突变）。 */
export interface GridRow {
  readonly rowKey?: string
  readonly itemKey?: string
  readonly itemCode?: string
  readonly itemName?: string
  readonly recordKey?: string
  readonly sourceWritable?: boolean
  readonly sourceCompId?: string
  readonly sourceCompName?: string
  readonly values?: Readonly<Record<string, GridCellValue>>
  readonly valueStates?: Readonly<Record<string, GridValueState>>
  readonly [extraKey: string]: unknown
}

/** 合成后的单元格有效策略。 */
export interface CellPolicy {
  readonly kind: GridCellKind
  readonly dataType: GridDataType
  readonly readonly: boolean
  readonly required: boolean
  readonly allowManualOverride: boolean
  readonly displayFormat: DecimalDisplayFormat
  readonly displayScale: number
  readonly unit: string
  readonly enumCode: string
  readonly maxLength: number | undefined
  readonly dateFormat: string
  readonly defaultValue: GridCellValue
}

/** 多级表头树节点。 */
export interface HeaderTreeNode {
  readonly key: string
  readonly label: string
  readonly field?: GridColumn
  readonly children?: HeaderTreeNode[]
}

/** 单格受控变更补丁。 */
export interface CellPatch {
  readonly rowIndex: number
  readonly rowKey: string
  readonly fieldKey: string
  readonly fieldCode: string
  readonly previousValue: GridCellValue
  readonly value: GridCellValue
}

/** TSV 矩阵粘贴解析与补丁生成结果。 */
export interface PasteOutcome {
  readonly handled: boolean
  readonly patches: readonly CellPatch[]
  readonly updatedCount: number
  readonly skippedReadonlyCount: number
  readonly skippedOutOfBoundsCount: number
  readonly totalCells: number
}

/** 批量补丁事件载荷。 */
export interface BulkPatchPayload {
  readonly patches: readonly CellPatch[]
  readonly updatedCount: number
  readonly skippedReadonlyCount: number
  readonly skippedOutOfBoundsCount: number
  readonly totalCells: number
}

/** 校验错误单元格高亮定位描述。 */
export interface GridValidationHighlight {
  readonly rowKey: string
  readonly fieldKeyOrCode: string
  readonly message?: string
  readonly severity?: ValidationSeverity
}

/** 枚举字典查询索引结构。 */
export interface GridEnumLookup extends Omit<EnumDict, 'labelsByValue'> {
  readonly labelsByValue: ReadonlyMap<string, string>
}

/** 行删除事件载荷。 */
export interface GridRowDeletePayload {
  readonly index: number
  readonly row: GridRow
}
