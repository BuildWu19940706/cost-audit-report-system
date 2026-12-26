import type { GridColumn, GridCellConfig, GridReportInfo } from '../../shared/report-grid/types'
import type { FetchMappingRow } from '../fetch/utils/fetchMapping'

export type Id = string | number
export interface ReportType {
  typeGid?: Id
  typeCode: string
  typeName: string
  tableType: string
  storageMode: string
  resourceGid?: Id
  builtin?: boolean
}
export interface TemplateSummary {
  tmplGid: Id
  tmplCode: string
  tmplName: string
  scopeType: string
  ownerTaskGid?: Id
  primaryTableType?: string
  latestVersionGid?: Id
  latestVersionNo?: number
  draftVersionGid?: Id
  boundTaskCount?: number
}
export interface VersionSummary extends TemplateSummary {
  tmplVersionGid: Id
  versionNo: number
  versionState: string
  draftRev: number
  isLatest?: boolean
  boundCount?: number
}
export interface TemplateVersion extends VersionSummary {
  readOnly: boolean
  manifest: { tmplName: string }
  blocks: Block[]
}
export interface Field extends GridColumn {
  fieldKey: string
  fieldName: string
  queryMode?: string
  queryable?: boolean
  saveScale?: number
  minValue?: string
  maxValue?: string
}
export interface FixedItem {
  itemKey: string
  itemCode: string
  itemName: string
  attrs: Record<string, string>
  cellConfig: Record<string, GridCellConfig>
}
export interface RuleSource {
  alias: string
  sourceKind: string
  sourceTmplGid: string
  sourceTmplName: string
  sourceBlockKey: string
  fieldKey: string
  fieldCode: string
  orgScope: string
  aggMode: string
  sourcePeriod: string
  itemKeys: string[]
  fieldFilters: {fieldCode: string, op: string, value: string}[]
}
export interface ValidationOptions {
  operator?: string
  tolerance?: number
  severity: string
  message: string
}
export interface RuleForm extends ValidationOptions {
  ruleKey: string
  ruleName: string
  rulePurpose: 'CALC' | 'VALIDATE'
  scope: string
  targetFieldKey: string
  targetItemKey: string
  expressionText: string
  mulNull: string
  sumEmpty: string
  aggPhase: string
  scale: number
  sources: RuleSource[]
}
export interface Rule extends Pick<RuleForm, 'ruleKey' | 'ruleName' | 'rulePurpose' | 'aggPhase'> {
  target: { fieldKey: string, fieldCode: string, itemKey: string }
  expression: { type: string, text: string, sources: RuleSource[], ast?: unknown }
  config: ValidationOptions & { scale: number, nullStrategy: { mulNull?: string, sumEmpty?: string } }
}
export interface FetchPlan {
  planKey: string
  planName: string
  resourceGid: Id
  resourceCode: string
  sourceType: string
  writeStrategy: string
  emptyPolicy: string
  isDefault: boolean
  keyFields: string[]
  mappings: FetchMappingRow[]
  params: Record<string, unknown>
}
export interface Block {
  blockKey: string
  blockName: string
  tableType: string
  storageMode: string
  businessType: string
  resourceGid?: Id | null
  matchFields: string[]
  reportInfo: GridReportInfo & {
    presetTable?: boolean
    allowColumnExpansion?: boolean
    exportOptions?: { showRowNo: boolean }
    dynamicHeaderExport?: {
      enabled: boolean, sourceItemKey: string, sourceItemCode: string, replaceTarget: string,
      stripLeafGroupPrefix: boolean, hideSourceRow: boolean, emptySlotPolicy: string
    }
  }
  unitAggregation: { enabled: boolean, forbidden: boolean, fields: string[] }
  queryConfig: {
    allowManualAdd?: boolean, allowExcelImport?: boolean, excelImportPolicy?: string,
    allowMultiOrgSelect: boolean, showReportingOrgColumn?: boolean,
    pagination: boolean, multiple: boolean, exportAll?: boolean,
    pageSizes: number[], defaultPageSize: number,
    fixedParams: {paramKey: string, label: string, value: string}[]
  }
  queryInterface: {
    resourceCode: string
    paramMappings: { paramName: string, sourceType: string, fieldCode: string }[]
    resultMappings: FetchMappingRow[]
  }
  fields: Field[]
  items: FixedItem[]
  rules: Rule[]
  fetchPlans: FetchPlan[]
}
export interface CheckIssue {
  code: string
  message: string
  severity: string
  blockKey?: string
  ruleKey?: string
}
export interface CreateTemplate {
  tmplCode: string
  tmplName: string
  scopeType: string
  ownerTaskGid: Id | null
  copyFromVersionGid?: Id
  blocks?: Partial<Block>[]
}
export interface ExcelTemplate {
  tmplCode: string
  tmplName: string
  scopeType: string
  tableTypes: string[]
  blockCount: number
  totalFields: number
  totalItems: number
  blocks: (Pick<Block, 'blockKey' | 'blockName' | 'fields' | 'items'> & {
    importTypeCode: string, enableUnitAgg: boolean, fieldCount: number, itemCount: number
  })[]
}
export interface ExcelPreview {
  valid: boolean
  errors: {sheet: string, rowNo: number, column: string, message: string}[]
  errorCount: number
  warnings: string[]
  templates: ExcelTemplate[]
  templateCount: number
}
export interface ConfigBundle {
  schemaFormat: string
  schemaVersion: string
  templateCount: number
  templates: {
    tmplCode: string, tmplName: string, scopeType: string,
    manifest: TemplateVersion['manifest'], blocks: Partial<Block>[]
  }[]
}
export interface BundlePreview {
  total: number
  createdTemplateCount: number
  createdDraftCount: number
  updatedDraftCount: number
  skippedNoChangeCount: number
  items: {action: string, tmplCode: string, tmplName: string, summary: string}[]
  canImport: boolean
}
