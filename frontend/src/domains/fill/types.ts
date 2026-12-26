import type {
  GridBlockSchema,
  GridCellValue,
  GridColumn,
  GridReportInfo,
  GridRow,
  GridValueState
} from '../../shared/report-grid/types.ts'
import type { Gid, ValidationIssue } from '../../shared/types/index.ts'

/** 工作台上下文键构成要素（G7：实例 + 模板版本 + 数据块 + 期间 + 排序去重单位集）。 */
export interface WorkspaceKeyParts {
  relUnitGid: Gid
  tmplVersionGid?: Gid | null
  blockKey: string
  periodKey: string
  compIds: readonly string[]
}

/** 资料期间选项。 */
export interface MaterialPeriodOption {
  periodKey: string
  periodYear?: number
  label: string
  default?: boolean
}

/** 块级强制锁定取数路由（CR-004 / AT79）。 */
export interface LockedFetchRoute {
  profileGid?: Gid
  profileName?: string
  planKey: string
}

/** 块级预置取数计划定义。 */
export interface BlockFetchPlan {
  planKey: string
  planName: string
  isDefault?: boolean
  resourceCode?: string
  resourceName?: string
  writeStrategy?: string
  emptyPolicy?: string
}

/** 块级固定查询参数。 */
export interface BlockFixedParam {
  paramKey: string
  label?: string
  value?: string | number | boolean
}

/** 块级查询与编辑控制配置。 */
export interface BlockQueryConfig {
  pagination?: boolean
  defaultPageSize?: number
  pageSizes?: number[]
  allowMultiOrgSelect?: boolean
  showReportingOrgColumn?: boolean
  allowManualAdd?: boolean
  allowExcelImport?: boolean
  excelImportPolicy?: 'FULL' | 'UPDATE_ONLY' | 'DISABLED'
  exportAll?: boolean
  multiple?: boolean
  fixedParams?: BlockFixedParam[]
}

/** 块级规则摘要。 */
export interface BlockRuleSummary {
  ruleKey?: string
  rulePurpose?: 'CALC' | 'VALIDATE' | (string & {})
}

/** 块级报表头扩展信息。 */
export interface FillBlockReportInfo extends GridReportInfo {
  presetTable?: boolean
  exportOptions?: {
    showRowNo?: boolean
  }
  dynamicHeaderExport?: {
    enabled?: boolean
  }
}

/** 块级字段定义（在 GridColumn 基础上补充查询筛选元数据）。 */
export interface FillBlockColumn extends GridColumn {
  queryable?: boolean
  queryMode?: 'NONE' | 'EQ' | 'LIKE' | 'RANGE' | 'IN' | (string & {})
}

/** 块级完整定义。 */
export interface FillBlockSchema extends GridBlockSchema {
  blockKey: string
  blockName: string
  tableType: 'DIMENSION' | 'DETAIL' | 'QUERY' | 'ENTITY' | (string & {})
  fields?: FillBlockColumn[]
  rules?: BlockRuleSummary[]
  fetchPlans?: BlockFetchPlan[]
  lockedFetchRoute?: LockedFetchRoute | null
  queryConfig?: BlockQueryConfig
  unitAggregation?: {
    enabled?: boolean
    forbidden?: boolean
  }
  reportInfo?: FillBlockReportInfo
}

/** 同资料可切换的其他单位实例摘要。 */
export interface SiblingInstance {
  relUnitGid: Gid
  compId: string
  compName: string
  delegatedFill?: boolean
}

/** 数据块状态元数据。 */
export interface BlockStateInfo {
  dependencyStale?: boolean
  completeness?: string
  fillStatus?: string
  validatedDataRev?: number
}

/** 最近退回信息。 */
export interface LatestRejectInfo {
  actor?: string
  actedAt?: string | number | null
  comment?: string | null
}

/** 填报业务行结构。 */
export interface FillRow extends GridRow {
  rowKey?: string
  relUnitGid?: Gid
  rowRev?: number
  saved?: boolean
  values: Record<string, GridCellValue>
  valueStates?: Record<string, GridValueState>
}

/** 单块分页业务数据载荷。 */
export interface MaterialBlockDataPage {
  rows: FillRow[]
  total: number
  pageNum?: number
  pageSize?: number
  pageSnapshotId?: string
}

/** 资料模板定义摘要。 */
export interface MaterialTemplateSchema {
  tmplGid?: Gid
  tmplCode?: string
  tmplName?: string
  versionNo?: number | string
  blocks: FillBlockSchema[]
}

/** 资料详情响应（对应 GET /api/v1/materials/{relUnitGid}）。 */
export interface MaterialDetail {
  relUnitGid: Gid
  taskGid: Gid
  dataVersionGid: Gid
  sourceIndexGid: Gid
  materialName: string
  sourceCompId: string
  sourceCompName: string
  tmplVersionGid: Gid
  queryOnly: boolean
  bindingGid?: Gid | null
  bindingRev: number
  dataRev: number
  processNode: string
  latestReject?: LatestRejectInfo | null
  reportBasis?: string | null
  roundRev?: number
  effectiveFrozen: boolean
  versionFrozen?: boolean
  instanceFrozen?: boolean
  freezeOverride?: boolean
  requireValidation: boolean
  allowProxyFill?: boolean
  delegatedFill?: boolean
  businessState: 'HAS_DATA' | 'NO_BUSINESS' | (string & {})
  qualified: boolean
  qualificationReason: string
  drilldownReadOnly?: boolean
  writable: boolean
  lockedFetchRoutes?: Record<string, LockedFetchRoute>
  blockStates?: Record<string, BlockStateInfo>
  template: MaterialTemplateSchema
  activeBlockKey: string
  periodKey: string
  periodType?: string
  isComAnn?: boolean
  periods?: MaterialPeriodOption[]
  defaultPeriodKey?: string
  data: MaterialBlockDataPage
  pageSnapshotId?: string
  blockRowCounts?: Record<string, number>
  siblingInstances?: SiblingInstance[]
  lastFetchTime?: string | null
  copiedFromVersionName?: string | null
  copiedAggregationReviewed?: boolean
}

/** 编制台账列表项中的块摘要。 */
export interface MaterialListBlockSummary {
  blockKey: string
  blockName: string
  fetchPlans?: BlockFetchPlan[]
}

/** 编制台账列表项（对应 GET /api/v1/materials）。 */
export interface MaterialListItem {
  relUnitGid: Gid
  taskGid?: Gid
  dataVersionGid?: Gid
  sourceIndexGid?: Gid
  costMonitorId?: string
  materialName: string
  labelName?: string
  sourceCompId: string
  sourceCompName?: string
  tmplVersionGid?: Gid
  dataRev?: number
  bindingRev?: number
  processNode: string
  businessState?: string
  uploadNum?: number
  effectiveFrozen?: boolean
  freezeOverride?: boolean
  delegatedFill?: boolean
  queryOnly?: boolean
  virtualDrilldown?: boolean
  drilldownParentCompId?: string
  childTotalCount?: number
  childQualifiedCount?: number
  childCompIds?: string[]
  blockCount?: number
  blocks?: MaterialListBlockSummary[]
  hasFetchPlan?: boolean
  qualified?: boolean
  qualificationReason?: string
  dependencyStale?: boolean
  incomplete?: boolean
  isComAnn?: boolean
  split?: boolean
  periodMode?: 'SPLIT' | 'WHOLE' | (string & {})
  periodType?: string
  periods?: MaterialPeriodOption[]
  defaultPeriodKey?: string
  periodCompleteness?: Record<string, string>
}

export interface MaterialListResponse {
  multiCompReadOnly: boolean
  selectedCompIds: string[]
  items: MaterialListItem[]
}

export interface MultiOrgUnitRev {
  compId: string
  dataRev: number
  bindingRev: number
}

export interface MultiOrgDataResponse {
  rows: FillRow[]
  total: number
  pageNum: number
  pageSize: number
  unitRevs: Record<string, MultiOrgUnitRev>
  pageSnapshotId?: string
}

export interface SaveBlockRowPayload {
  recordKey?: string
  itemKey?: string
  itemCode?: string
  itemName?: string
  expectedRowRev?: number
  values: Record<string, GridCellValue>
}

export interface SaveBlockPayload {
  periodKey: string
  expectedDataRev: number
  expectedBindingRev: number
  rows: SaveBlockRowPayload[]
  deleteRecordKeys: string[]
}

export interface SaveBlockResponse {
  relUnitGid: Gid
  blockKey: string
  changed: boolean
  upsertedCount: number
  deletedCount: number
  dataRev: number
}

export interface SaveMultiOrgUnitPayload {
  relUnitGid: Gid
  expectedDataRev?: number
  expectedBindingRev?: number
  rows: SaveBlockRowPayload[]
  deleteRecordKeys: string[]
}

export interface SaveMultiOrgPayload {
  periodKey: string
  units: SaveMultiOrgUnitPayload[]
}

export interface SaveMultiOrgResponse {
  affectedUnits: number
  upsertedCount: number
  deletedCount: number
  unitDataRevs?: Record<string, number>
}

export interface UnverifiedChildInfo {
  compId: string
  compName?: string
}

export interface CalcResponse {
  evaluatedRules: number
  updatedCells: number
  unverifiedChildCount?: number
  unverifiedChildren?: UnverifiedChildInfo[]
}

export interface ValidateIssueSource {
  alias: string
  sourceLabel?: string
  sourceTmplName?: string
  sourceBlockName?: string
  fieldName?: string
  sourceKind?: string
  orgScope?: string
  evaluatedValue?: string | number | null
  computedValue?: string | number | null
  [key: string]: unknown
}

export interface ValidateIssueItem extends Omit<ValidationIssue, 'sources'> {
  sources?: ValidateIssueSource[]
}

export interface ValidateResponse {
  passed: boolean
  dataRev?: number
  issueCount: number
  blockingCount?: number
  unverifiedChildCount?: number
  unverifiedChildren?: UnverifiedChildInfo[]
  persisted?: boolean
  blockStates?: Record<string, BlockStateInfo>
  issues: ValidateIssueItem[]
}

export interface SourcePreviewColumn {
  fieldCode: string
  fieldName?: string
}

export interface SourcePreviewResponse {
  columns: SourcePreviewColumn[]
  rows: Array<Record<string, unknown>>
  total: number
  emptyReason?: string | null
  truncated?: boolean
}

export interface FetchPreviewPayload {
  blockKey: string
  periodKey: string
  planKey?: string
  params?: Record<string, unknown>
  resourceCode?: string
  directCommit?: boolean
  requestId?: string
}

export interface FetchPreviewResponse {
  execGid: Gid
  taskGid?: Gid
  tableType?: string
  sourceRowCount: number
  insertCount: number
  updateCount: number
  clearFieldCount: number
  deleteCount: number
  sampleRows?: Array<Record<string, unknown>>
  previewFields?: string[]
  status?: 'PREVIEWED' | 'COMMITTED' | 'ASYNC' | (string & {})
  asyncJobGid?: Gid | null
}

export interface BatchFetchItemPayload {
  relUnitGid: Gid
  materialName: string
  blockKey: string
  blockName: string
  periodKey?: string
  planKey?: string
}

export interface BatchFetchPayload {
  periodKey?: string
  items: BatchFetchItemPayload[]
}

export interface BatchFetchResultRow {
  relUnitGid: Gid
  materialName: string
  blockName: string
  success: boolean
  status?: 'COMMITTED' | 'ASYNC' | (string & {})
  execGid?: Gid
  asyncJobGid?: Gid
  errorCode?: string
  message: string
}

export interface BatchFetchResponse {
  total: number
  successCount: number
  results: BatchFetchResultRow[]
}

export interface AggregateCandidate {
  compId: string
  compName: string
  isDirectChild?: boolean
  qualified: boolean
  reason?: string
}

export interface AggregateCandidatesResponse {
  effectiveDate: string
  directChildrenIds: string[]
  candidates: AggregateCandidate[]
}

export interface AggregatePreviewSource {
  compId?: string
  compName?: string
  status?: string
  businessState?: string
  reason?: string
}

export interface AggregatePreviewResponse {
  complete: boolean
  allUnavailable: boolean
  message: string
  eligibleSources?: AggregatePreviewSource[]
  missingSources?: AggregatePreviewSource[]
}

export interface AggregateExecuteResponse {
  complete: boolean
}

export interface ImportPreviewField {
  fieldCode?: string
  fieldName: string
}

export interface ImportPreviewResponse {
  execGid: Gid
  totalRows: number
  multiOrgUpdateOnly?: boolean
  affectedUnitCount?: number
  insertCount?: number
  updateCount?: number
  deleteCount?: number
  unchangedCount?: number
  clearedFields?: ImportPreviewField[]
  ignoredFields?: ImportPreviewField[]
}

export interface ApprovalHistoryItem {
  roundNo: number
  roundState: string
  actionType: string
  fromNode: string
  toNode: string
  operator?: string
  reason?: string
  actedAt?: string
}

export interface BatchSubmitResultItem {
  relUnitGid: Gid
  success: boolean
  message: string
}

export interface BatchSubmitResponse {
  results: BatchSubmitResultItem[]
}

export interface AllBlocksPreviewResponse {
  materialName: string
  sourceCompName: string
  template: MaterialTemplateSchema
  allBlocksData: Record<string, MaterialBlockDataPage>
}

export interface ReopenResponse {
  processNode: string
}

export type WorkspaceExportMode = 'STANDARD' | 'PRESENTATION'

/** 纯工具函数：识别是否为按周期分份（SPLIT）资料。 */
export function isSplitPeriodMaterial(item: Pick<MaterialListItem, 'isComAnn' | 'split' | 'periodMode' | 'periods'>): boolean {
  return Boolean(item.isComAnn || item.split || item.periodMode === 'SPLIT' || (item.periods?.length ?? 0) > 1)
}
