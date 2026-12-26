import { queryPageSize, queryPageSizes } from '../../../shared/report-grid/blockDisplayPolicy.ts'
import { buildHeaderTree } from '../../../shared/report-grid/headerTree.ts'
import type { CheckIssue, Block, Field, FixedItem, ReportType, TemplateVersion } from '../types'

export interface Draft {
  version: TemplateVersion
  dirty: boolean
}

// API 草稿是 JSON 文档，序列化同时剥离 Vue 的响应式代理。
export function copy<T>(value: T): T {
  return JSON.parse(JSON.stringify(value))
}

// @feature template-designer @rule M04
export function loadedDraft(version: TemplateVersion): Draft {
  const snapshot = copy(version)
  normalizeBlockDefaults(snapshot)
  // 旧草稿的超限档位在发布校验前须先持久化。已发布版本只做展示兼容。
  const dirty = !version.readOnly && version.blocks.some(b => b.tableType === 'QUERY' &&
    (b.queryConfig?.defaultPageSize > 500 || b.queryConfig?.pageSizes?.some(size => size > 500)))
  return { version: snapshot, dirty }
}

export function editDraft(source: TemplateVersion, edit?: (version: TemplateVersion) => void): Draft {
  const version = copy(source)
  edit?.(version)
  return { version, dirty: true }
}

export function saveResult(state: Draft, result: TemplateVersion | 'REV_CONFLICT'): Draft {
  return result === 'REV_CONFLICT' ? state : loadedDraft(result)
}

/**
 * 局部子表单（规则/取数方案）是否产生未写回草稿的实际编辑：
 * 仅当表单非空且为同一对象引用内部字段变更（value === previous）时为 true；
 * 刚新建（newRule/newFetchPlan）或切换选中已有记录（value !== previous）均为 false。
 */
export function isLocalFormPending<T>(value: T | null, previous: T | null | undefined): boolean {
  return !!value && value === previous
}

/** 结合草稿脏态与各子面板局部未写回态，计算顶层是否存在未保存修改（支持局部放弃后恢复干净态）。 */
export function hasUnsavedChanges(draftDirty: boolean, pendingBySource: Record<string, boolean>): boolean {
  return draftDirty || Object.values(pendingBySource).some(Boolean)
}

// @feature template-designer @rule M20
export function previewHeaders(block: Block) {
  return buildHeaderTree(block.fields.filter(field => field.visible !== false))
}
export const dynamicHeaderDefaults = {
  enabled: false, sourceItemKey: '', sourceItemCode: '', replaceTarget: 'LEAF_HEADER',
  stripLeafGroupPrefix: true, hideSourceRow: true, emptySlotPolicy: 'HIDE_EMPTY_COLUMNS'
}

export function isFixedField(f: Field) {
  return ['ITEM_CODE', 'ITEM_NAME', 'FIXED_ITEM'].includes(f.role ?? '') || !!f.fixedItem
}
/**
 * 补齐并归一化模板草稿的默认结构与历史版本向前兼容兜底：
 * - presetTable（预置表）强制禁用跨单位汇总并默认开启列扩展；
 * - DETAIL 块将旧字段 allowExcelImport 迁移映射为新三态枚举 excelImportPolicy（FULL / UPDATE_ONLY / DISABLED）；
 * - 补齐 dynamicHeaderExport 的 sourceItemKey / sourceItemCode 双向对齐及默认查询分页配置。
 */
function normalizeBlockDefaults(ver: TemplateVersion) {
  if (!ver.manifest) ver.manifest = { tmplName: ver.tmplName }
  if (!ver.manifest.tmplName) ver.manifest.tmplName = ver.tmplName
  for (const b of ver.blocks || []) {
    if (!b.reportInfo) b.reportInfo = { title: b.blockName, unitInfo: '单位：万元', instructions: '' }
    if (b.reportInfo.allowColumnExpansion === undefined) {
      b.reportInfo.allowColumnExpansion = !!b.reportInfo.presetTable
    }
    if (!b.unitAggregation) b.unitAggregation = { enabled: false, forbidden: false, fields: [] }
    b.unitAggregation.forbidden = !!b.reportInfo.presetTable
    if (b.unitAggregation.forbidden) b.unitAggregation.enabled = false
    if (!Array.isArray(b.fields)) b.fields = []
    if (!Array.isArray(b.unitAggregation.fields)) b.unitAggregation.fields = []
    if (b.tableType === 'DETAIL') {
      b.unitAggregation.enabled = false
      b.unitAggregation.fields = []
    } else if (b.unitAggregation.fields.length) {
      const keySet = new Set(b.fields.map((f) => f.fieldKey).filter(Boolean))
      const codeToKey = new Map(b.fields.map((f) => [f.fieldCode, f.fieldKey]))
      b.unitAggregation.fields = Array.from(new Set(
        b.unitAggregation.fields
          .map((raw) => {
            const s = String(raw || '').trim()
            if (!s) return ''
            return keySet.has(s) ? s : (codeToKey.get(s) || s)
          })
          .filter(Boolean)
      ))
    }
    if (!b.queryConfig) {
      b.queryConfig = {
        allowMultiOrgSelect: false,
        pagination: b.tableType !== 'DIMENSION',
        multiple: false,
        pageSizes: [20, 50, 200, 500, 1000],
        defaultPageSize: 50,
        fixedParams: []
      }
    }
    if (b.tableType === 'DIMENSION') {
      b.queryConfig.allowMultiOrgSelect = false
      b.queryConfig.pagination = false
      b.queryConfig.multiple = false
      delete b.queryConfig.showReportingOrgColumn
      if (b.reportInfo.exportOptions) {
        delete (b.reportInfo.exportOptions as Record<string, unknown>).showRowNo
      }
    } else if (b.tableType === 'DETAIL') {
      b.queryConfig.allowManualAdd ??= true
      const rawPolicy = b.queryConfig.excelImportPolicy
      b.queryConfig.excelImportPolicy = ['FULL', 'UPDATE_ONLY', 'DISABLED'].includes(rawPolicy ?? '')
        ? rawPolicy
        : (b.queryConfig.allowExcelImport === false ? 'DISABLED' : 'FULL')
      b.queryConfig.allowExcelImport = b.queryConfig.excelImportPolicy !== 'DISABLED'
      if (typeof b.queryConfig.showReportingOrgColumn !== 'boolean') {
        delete b.queryConfig.showReportingOrgColumn
      }
    } else if (b.tableType === 'QUERY') {
      delete b.queryConfig.showReportingOrgColumn
      if (typeof b.queryConfig.multiple !== 'boolean') {
        b.queryConfig.multiple = Boolean(b.queryConfig.allowMultiOrgSelect)
      }
      b.queryConfig.allowMultiOrgSelect = b.queryConfig.multiple
      b.queryConfig.pageSizes = queryPageSizes(b.queryConfig.pageSizes)
      b.queryConfig.defaultPageSize = queryPageSize(b.queryConfig.defaultPageSize)
    }
    if (!Array.isArray(b.queryConfig.pageSizes) || !b.queryConfig.pageSizes.length) {
      b.queryConfig.pageSizes = [20, 50, 200, 500, 1000]
    }
    if (!b.queryConfig.pageSizes.includes(b.queryConfig.defaultPageSize)) {
      b.queryConfig.defaultPageSize = b.queryConfig.pageSizes[0]
    }
    if (!Array.isArray(b.queryConfig.fixedParams)) b.queryConfig.fixedParams = []
    if (!b.queryInterface) b.queryInterface = { resourceCode: '', paramMappings: [], resultMappings: [] }
    if (!Array.isArray(b.fields)) b.fields = []
    if (!Array.isArray(b.items)) b.items = []
    if (b.tableType === 'DIMENSION') {
      const config = { ...dynamicHeaderDefaults, ...b.reportInfo.dynamicHeaderExport }
      const source = b.items.find((it) => config.sourceItemKey && it.itemKey === config.sourceItemKey)
        || b.items.find((it) => config.sourceItemCode && it.itemCode === config.sourceItemCode)
      if (source) {
        config.sourceItemKey = source.itemKey
        config.sourceItemCode = source.itemCode
      }
      b.reportInfo.dynamicHeaderExport = config
    }
    if (!Array.isArray(b.rules)) b.rules = []
    if (!Array.isArray(b.fetchPlans)) b.fetchPlans = []
    for (const f of b.fields) {
      if (f.readonly === undefined) f.readonly = f.editable === false
      if (f.queryMode === undefined) f.queryMode = 'EQ'
    }
  }
}

export function computeDefaultReadonlyByPurpose(purpose: string, allowManualOverride: boolean): boolean {
  if (purpose === 'FIXED_TEXT') return true
  if (purpose === 'RESULT') return !allowManualOverride
  return false
}

// @feature template-designer @rule M04
export function buildBlock(newBlockForm: { blockKey: string, blockName: string }, rt: Pick<ReportType, 'tableType' | 'storageMode' | 'typeCode' | 'resourceGid'>): Block {
  const b: Block = {
    blockKey: newBlockForm.blockKey.trim(),
    blockName: newBlockForm.blockName.trim(),
    tableType: rt.tableType,
    storageMode: rt.storageMode,
    businessType: rt.typeCode,
    resourceGid: rt.resourceGid || null,
    matchFields: rt.tableType === 'DIMENSION' ? ['itemCode'] : [],
    reportInfo: { title: newBlockForm.blockName.trim(), unitInfo: '单位：万元', instructions: '' },
    unitAggregation: { enabled: false, forbidden: false, fields: [] },
    queryConfig: {
      ...(rt.tableType === 'DETAIL' ? { allowManualAdd: true, allowExcelImport: true, excelImportPolicy: 'FULL' } : {}),
      allowMultiOrgSelect: false, pagination: rt.tableType !== 'DIMENSION', multiple: false,
      pageSizes: rt.tableType === 'QUERY' ? queryPageSizes() : [20, 50, 200, 500, 1000], defaultPageSize: 50, fixedParams: []
    },
    queryInterface: { resourceCode: '', paramMappings: [], resultMappings: [] },
    fields: rt.tableType === 'DIMENSION'
      ? [
          { fieldKey: 'FK_ITEM_CODE', fieldCode: 'itemCode', fieldName: '项目编码', dataType: 'TEXT', role: 'ITEM_CODE', visible: true, readonly: true, editable: false, exportable: true },
          { fieldKey: 'FK_ITEM_NAME', fieldCode: 'itemName', fieldName: '项目名称', dataType: 'TEXT', role: 'ITEM_NAME', visible: true, readonly: true, editable: false, exportable: true }
        ]
      : [{ fieldKey: '', fieldCode: 'bizCode', fieldName: '业务编码', dataType: 'TEXT', visible: true, readonly: false, editable: true, exportable: true, queryable: true, queryMode: 'LIKE' }],
    items: [], rules: [], fetchPlans: []
  }
  if (b.tableType === 'DIMENSION') b.reportInfo.dynamicHeaderExport = { ...dynamicHeaderDefaults }
  return b
}

// @feature template-designer @rule M05
export function buildField(idx: number, isFixed: boolean): Field {
  return {
    fieldKey: `FK_${Date.now().toString(36)}_${idx}`,
    fieldCode: isFixed ? `fixed_${idx}` : `col_${idx}`,
    fieldName: isFixed ? `固定列${idx}` : `新字段${idx}`,
    role: isFixed ? 'FIXED_ITEM' : 'DATA',
    fixedItem: isFixed,
    dataType: isFixed ? 'TEXT' : 'NUMBER',
    headerPath: '',
    displayFormat: 'PLAIN',
    displayScale: 2,
    saveScale: 2,
    visible: true,
    readonly: isFixed,
    editable: !isFixed,
    exportable: true,
    required: false,
    queryable: false,
    queryMode: 'EQ'
  }
}

// @feature template-designer @rule M07
export function buildItem(idx: number): FixedItem {
  return {
    itemKey: `IK_${Date.now().toString(36)}_${idx}`,
    itemCode: `P${String(idx).padStart(3, '0')}`,
    itemName: `项目${idx}`,
    attrs: {},
    cellConfig: {}
  }
}

// @feature template-publish @rule AT97 @rule AT98
export function publishWarnings(issues: readonly CheckIssue[]): string {
  const lines = issues.filter(issue => issue.severity === 'WARNING')
    .map(issue => (issue.blockKey ? '【' + issue.blockKey + '】' : '') + issue.message)
  return lines.length ? '发布提醒：' + lines.join('；') + '。' : ''
}
