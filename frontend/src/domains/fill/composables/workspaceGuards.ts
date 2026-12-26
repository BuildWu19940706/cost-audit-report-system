import { UNSAVED_EXPORT_BLOCK_MESSAGE } from '../../../shared/report-grid/blockDisplayPolicy.ts'

export type WorkspaceDataTransferAction =
  | 'WHOLE_STANDARD'
  | 'WHOLE_PRESENTATION'
  | 'BLOCK_NORMAL_ALL'
  | 'BLOCK_NORMAL_FILTERED'
  | 'BLOCK_NORMAL_CURRENT_PAGE'
  | 'STANDARD_REIMPORT_DOWNLOAD'
  | 'EXCEL_UPLOAD_PREVIEW'
  | 'BLANK_TEMPLATE_DOWNLOAD'

export interface UnsavedGuardResult {
  allowed: boolean
  message?: string
}

/**
 * CR-026 (AT110)：统一未保存业务草稿导出/回导拦截规则。
 * 除下载空白导入模板外，其余所有整表导出、本块三类普通导出、标准回导文件下载与上传预检均拦截。
 * 仅编辑未生效筛选条件草稿不视为未保存业务数据。
 */
// @feature fill-workspace @rule AT110
export function evaluateUnsavedTransferGuard(
  isBusinessDirty: boolean,
  action: WorkspaceDataTransferAction
): UnsavedGuardResult {
  if (action === 'BLANK_TEMPLATE_DOWNLOAD') {
    return { allowed: true }
  }
  if (isBusinessDirty) {
    return { allowed: false, message: UNSAVED_EXPORT_BLOCK_MESSAGE }
  }
  return { allowed: true }
}

export interface UnitSwitchNavigationTarget {
  path: string
  query?: Record<string, string>
}

/**
 * CR-026 (AT111)：工作台切换单个单位时保留虚拟穿透只读上下文，防止通过切到单家下级绕过只读。
 */
// @feature fill-workspace @rule AT111
export function buildUnitSwitchNavigation(
  targetRelUnitGid: string | number,
  isDrilldownMode: boolean,
  currentQuery: Record<string, unknown> = {}
): UnitSwitchNavigationTarget {
  const path = `/materials/${targetRelUnitGid}`
  if (!isDrilldownMode) {
    return { path }
  }
  const query: Record<string, string> = { drilldown: '1' }
  if (typeof currentQuery.parentCompId === 'string' && currentQuery.parentCompId) {
    query.parentCompId = currentQuery.parentCompId
  }
  if (typeof currentQuery.compIds === 'string' && currentQuery.compIds) {
    query.compIds = currentQuery.compIds
  }
  return { path, query }
}

// @feature fill-workspace @rule AT111
export function mayEditSourceRow(drilldown: boolean, multi: boolean, sourceWritable?: boolean): boolean {
  return !drilldown && (!multi || sourceWritable === true)
}
