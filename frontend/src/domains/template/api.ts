import { ElMessage } from 'element-plus'
import { useAuthStore } from '../../stores/auth.store'
import { httpGet, httpPost, httpPut, httpDelete } from '../../shared/http/http'
import { downloadFile, triggerBrowserDownload } from '../../shared/http/download'
import type {
  BundlePreview, CheckIssue, ConfigBundle, CreateTemplate, ExcelPreview, ExcelTemplate,
  Id, ReportType, TemplateSummary, TemplateVersion, VersionSummary
} from './types'

// 模板域保留原有身份头和错误提示，不改写共享客户端的全局回调。
function headers() {
  const user = useAuthStore().currentUsername
  return user ? { 'X-User': user } : {}
}

function reportError(error: unknown): never {
  ElMessage.error(error instanceof Error ? error.message : '请求失败')
  throw error
}

const http = {
  get: <T>(url: string, params?: Record<string, Id>) =>
    httpGet<T>(url, { headers: headers(), params }).catch(reportError),
  post: <T>(url: string, data?: unknown, params?: Record<string, Id>) =>
    httpPost<T>(url, data, { headers: headers(), params }).catch(reportError),
  put: <T>(url: string, data: unknown) =>
    httpPut<T>(url, data, { headers: headers() }).catch(reportError),
  delete: (url: string) => httpDelete(url, { headers: headers() }).catch(reportError)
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
    headers: headers(), url: '/templates/import-excel/standard-template', fallbackFilename: '报表模板标准导入模板.xlsx'
  }).catch(reportError)
}
function previewExcel(data: FormData) {
  return http.post<ExcelPreview>('/templates/import-excel/preview', data)
}
function createExcel(ownerTaskGid: Id, templates: ExcelTemplate[]) {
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
  const params = { ownerTaskGid: ownerTaskGid || undefined }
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
