import { ElMessage } from 'element-plus'
import { httpGet, httpPost, httpPut, httpDelete } from '../../shared/http/http'
import { downloadFile, triggerBrowserDownload } from '../../shared/http/download'
import type {
  BundlePreview, CheckIssue, ConfigBundle, CreateTemplate, ExcelPreview, ExcelTemplate,
  Id, ReportType, TemplateSummary, TemplateVersion, VersionSummary
} from './types'

function reportError(error: unknown): never {
  // REV_CONFLICT 由调用方（如模板设计器）用 warning 提示并保留本地草稿，跳过此处通用 error 弹窗避免双弹窗（D-14）
  if (!(error && typeof error === 'object' && 'code' in error && error.code === 'REV_CONFLICT')) {
    ElMessage.error(error instanceof Error ? error.message : '请求失败')
  }
  throw error
}

const http = {
  get: <T>(url: string, params?: Record<string, Id>) =>
    httpGet<T>(url, { params }).catch(reportError),
  post: <T>(url: string, data?: unknown, params?: Record<string, Id>) =>
    httpPost<T>(url, data, { params }).catch(reportError),
  put: <T>(url: string, data: unknown) =>
    httpPut<T>(url, data).catch(reportError),
  delete: (url: string) => httpDelete(url).catch(reportError)
}

// @feature template-designer @rule M04
function list(params?: { keyword?: string, tableType?: string, scopeType?: string }) {
  return http.get<TemplateSummary[]>('/templates', params)
}
function types() {
  return http.get<ReportType[]>('/templates/types')
}
function createType(data: ReportType) {
  return http.post('/templates/types', data)
}
function deleteType(id: Id) {
  return http.delete(`/templates/types/${id}`)
}
function create(data: CreateTemplate) {
  return http.post<TemplateVersion>('/templates', data)
}
function remove(id: Id) {
  return http.delete(`/templates/${id}`)
}
function versions(id: Id) {
  return http.get<VersionSummary[]>(`/templates/${id}/versions`)
}
function version(id: Id) {
  return http.get<TemplateVersion>(`/templates/versions/${id}`)
}
function newDraft(id: Id, from?: Id) {
  return http.post<TemplateVersion>(`/templates/${id}/new-draft`, undefined,
    from == null ? undefined : { fromVersionGid: from })
}

// @feature template-publish @rule M17
function save({ tmplVersionGid, draftRev, manifest, blocks }: TemplateVersion) {
  return http.put<TemplateVersion>(`/templates/versions/${tmplVersionGid}/draft`, {
    expectedDraftRev: draftRev, manifest, blocks
  })
}
function check(id: Id) {
  return http.post<CheckIssue[]>(`/templates/versions/${id}/check`)
}
function publish({ tmplVersionGid, draftRev }: VersionSummary) {
  return http.post<TemplateVersion>(`/templates/versions/${tmplVersionGid}/publish`, { expectedDraftRev: draftRev })
}
function overview() {
  return http.get<{ drafts: VersionSummary[], published: VersionSummary[] }>('/templates/publish-overview')
}

// @feature template-excel-import @rule M01
function importT1(autoPublish: boolean) {
  return http.post<{ imported: number, skipped: number }>(`/templates/import-t1?autoPublish=${autoPublish}`)
}
function standardExcel() {
  return downloadFile({
    url: '/templates/import-excel/standard-template', fallbackFilename: '报表模板标准导入模板.xlsx'
  }).catch(reportError)
}
function previewExcel(data: FormData) {
  return http.post<ExcelPreview>('/templates/import-excel/preview', data)
}
function createExcel(ownerTaskGid: Id | null, templates: ExcelTemplate[]) {
  return http.post<{ createdCount: number, created: VersionSummary[] }>('/templates/import-excel/create', {
    ownerTaskGid, templates
  })
}

// @feature template-bundle @rule M17
function sample() {
  return http.get<ConfigBundle>('/templates/config-bundle/sample')
}
function exportBundle(tmplGids: Id[], sourceMode: string) {
  return http.post<ConfigBundle>('/templates/config-bundle/export', { tmplGids, sourceMode })
}
function bundle(action: 'preview' | 'import', data: ConfigBundle, ownerTaskGid: Id) {
  const params = ownerTaskGid ? { ownerTaskGid } : undefined
  return action === 'preview'
    ? http.post<BundlePreview>('/templates/config-bundle/preview', data, params)
    : http.post<BundlePreview>('/templates/config-bundle/import', data, params)
}
function downloadJson(filename: string, data: ConfigBundle) {
  const blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json;charset=utf-8' })
  triggerBrowserDownload(blob, filename)
}

export const templateApi = {
  list, types, createType, deleteType, create, remove, versions, version, newDraft,
  save, check, publish, overview, importT1, standardExcel, previewExcel, createExcel,
  sample, exportBundle, bundle, downloadJson
}
