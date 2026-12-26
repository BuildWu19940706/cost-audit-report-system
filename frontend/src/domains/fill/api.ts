import { downloadFile, type DownloadedFile } from '../../shared/http/download.ts'
import { httpGet, httpPatch, httpPost } from '../../shared/http/http.ts'
import type { Gid } from '../../shared/types/index.ts'
import type {
  AggregateCandidatesResponse,
  AggregateExecuteResponse,
  AggregatePreviewResponse,
  AllBlocksPreviewResponse,
  ApprovalHistoryItem,
  BatchFetchPayload,
  BatchFetchResponse,
  BatchSubmitResponse,
  CalcResponse,
  FetchPreviewPayload,
  FetchPreviewResponse,
  ImportPreviewResponse,
  MaterialDetail,
  MaterialListResponse,
  MultiOrgDataResponse,
  ReopenResponse,
  SaveBlockPayload,
  SaveBlockResponse,
  SaveMultiOrgPayload,
  SaveMultiOrgResponse,
  SourcePreviewResponse,
  ValidateIssueSource,
  ValidateResponse
} from './types.ts'

export interface MaterialDetailParams {
  openWorkspace?: boolean
  blockKey?: string
  periodKey?: string
  pageNum?: number
  pageSize?: number
  filtersJson?: string
}

/** 数据编制台账列表。 */
// @feature fill-workspace @rule AT75
export function listMaterials(params: {
  taskGid: Gid
  dataVersionGid: Gid
  compIds: string[]
  excludeQuery?: boolean
  openWorkspace?: boolean
}): Promise<MaterialListResponse> {
  const qs = new URLSearchParams()
  qs.append('taskGid', String(params.taskGid))
  qs.append('dataVersionGid', String(params.dataVersionGid))
  for (const compId of params.compIds) {
    qs.append('compIds', compId)
  }
  if (params.openWorkspace) qs.set('openWorkspace', 'true')
  if (params.excludeQuery) {
    qs.append('excludeQuery', 'true')
  }
  return httpGet<MaterialListResponse>(`/materials?${qs.toString()}`)
}

/** 资料工作台详情与指定块当页数据。 */
// @feature fill-workspace @rule AT67
export function getMaterialDetail(
  relUnitGid: Gid,
  params: MaterialDetailParams = {}
): Promise<MaterialDetail> {
  return httpGet<MaterialDetail>(`/materials/${relUnitGid}`, { params })
}

/** 调查表全块预览。 */
export function getAllBlocksPreview(
  relUnitGid: Gid,
  periodKey?: string
): Promise<AllBlocksPreviewResponse> {
  return httpGet<AllBlocksPreviewResponse>(`/materials/${relUnitGid}/all-blocks`, {
    params: periodKey ? { periodKey } : undefined
  })
}

/** 多单位协同分页查看。 */
// @feature fill-workspace @rule AT68
export function getMultiOrgData(
  relUnitGid: Gid,
  params: URLSearchParams
): Promise<MultiOrgDataResponse> {
  return httpGet<MultiOrgDataResponse>(`/materials/${relUnitGid}/multi-org-data`, { params })
}

/** 单单位单块保存。 */
// @feature fill-workspace @rule AT09
export function saveBlock(
  relUnitGid: Gid,
  blockKey: string,
  payload: SaveBlockPayload
): Promise<SaveBlockResponse> {
  return httpPatch<SaveBlockResponse>(`/materials/${relUnitGid}/blocks/${blockKey}`, payload)
}

/** 多单位协同单块保存。 */
// @feature fill-workspace @rule AT73
export function saveMultiOrgBlock(
  relUnitGid: Gid,
  blockKey: string,
  payload: SaveMultiOrgPayload
): Promise<SaveMultiOrgResponse> {
  return httpPatch<SaveMultiOrgResponse>(
    `/materials/${relUnitGid}/blocks/${blockKey}/multi-org-save`,
    payload
  )
}

/** 公式计算。 */
export function calculateMaterial(
  relUnitGid: Gid,
  payload: { blockKey: string; periodKey: string; expectedDataRev: number }
): Promise<CalcResponse> {
  return httpPost<CalcResponse>(`/materials/${relUnitGid}/calculate`, payload)
}

/** 整表校验。 */
export function validateMaterial(
  relUnitGid: Gid,
  payload: { periodKey: string }
): Promise<ValidateResponse> {
  return httpPost<ValidateResponse>(`/materials/${relUnitGid}/validate`, payload)
}

/** 校验规则涉及报表数据分页预览（AT78）。 */
export function previewValidationSource(
  relUnitGid: Gid,
  payload: {
    periodKey: string
    blockKey?: string
    source: ValidateIssueSource
    pageNum: number
    pageSize: number
  }
): Promise<SourcePreviewResponse> {
  return httpPost<SourcePreviewResponse>(
    `/materials/${relUnitGid}/validate/source-preview`,
    payload
  )
}

/** 无相关业务声明切换。 */
// @feature fill-workspace @rule AT65
export function setBusinessState(
  relUnitGid: Gid,
  payload: { businessState: 'HAS_DATA' | 'NO_BUSINESS'; expectedDataRev: number }
): Promise<{ relUnitGid: Gid; businessState: string; dataRev: number }> {
  return httpPost(`/materials/${relUnitGid}/business-state`, payload)
}

/** 单表冻结 / 解冻。 */
export function freezeMaterial(relUnitGid: Gid): Promise<Record<string, unknown>> {
  return httpPost(`/materials/${relUnitGid}/freeze`)
}

export function unfreezeMaterial(relUnitGid: Gid): Promise<Record<string, unknown>> {
  return httpPost(`/materials/${relUnitGid}/unfreeze`)
}

/** 已办结重开。 */
export function reopenMaterial(relUnitGid: Gid, reason: string): Promise<ReopenResponse> {
  return httpPost<ReopenResponse>(`/materials/${relUnitGid}/reopen`, { reason })
}

/** 复核复制汇总值。 */
export function reviewCopiedAggregation(relUnitGid: Gid): Promise<Record<string, unknown>> {
  return httpPost(`/materials/${relUnitGid}/review-copied-aggregation`)
}

/** 整表提报 / 撤回 / 审批时间线。 */
export function submitMaterial(
  relUnitGid: Gid,
  payload: { reportBasis: string; expectedDataRev: number }
): Promise<Record<string, unknown>> {
  return httpPost(`/materials/${relUnitGid}/submit`, payload)
}

export function withdrawMaterial(relUnitGid: Gid): Promise<Record<string, unknown>> {
  return httpPost(`/materials/${relUnitGid}/withdraw`, {})
}

export function getApprovalHistory(relUnitGid: Gid): Promise<ApprovalHistoryItem[]> {
  return httpGet<ApprovalHistoryItem[]>(`/materials/${relUnitGid}/approval-history`)
}

export function batchSubmitMaterials(payload: {
  relUnitGids: Gid[]
  reportBasis: string
}): Promise<BatchSubmitResponse> {
  return httpPost<BatchSubmitResponse>('/materials/batch-submit', payload)
}

/** 外部接口取数预检 / 提交 / 批量取数（T17）。 */
export function previewFetch(
  relUnitGid: Gid,
  payload: FetchPreviewPayload
): Promise<FetchPreviewResponse> {
  return httpPost<FetchPreviewResponse>(`/materials/${relUnitGid}/fetch/preview`, payload)
}

export function commitFetch(execGid: Gid, requestId?: string): Promise<Record<string, unknown>> {
  return httpPost(`/executions/${execGid}/commit`, requestId ? { requestId } : {})
}

// @feature fetch @rule AT84
export function batchFetchMaterials(payload: BatchFetchPayload): Promise<BatchFetchResponse> {
  return httpPost<BatchFetchResponse>('/materials/batch-fetch', payload)
}

/** 跨单位汇总候选 / 预检 / 执行。 */
export function getAggregateCandidates(
  relUnitGid: Gid,
  blockKey: string
): Promise<AggregateCandidatesResponse> {
  return httpGet<AggregateCandidatesResponse>(`/materials/${relUnitGid}/aggregate/candidates`, {
    params: { blockKey }
  })
}

export function previewAggregate(
  relUnitGid: Gid,
  payload: { blockKey: string; periodKey: string; selectedCompIds: string[] }
): Promise<AggregatePreviewResponse> {
  return httpPost<AggregatePreviewResponse>(`/materials/${relUnitGid}/aggregate/preview`, payload)
}

export function executeAggregate(
  relUnitGid: Gid,
  payload: {
    blockKey: string
    periodKey: string
    selectedCompIds: string[]
    allowIncomplete: boolean
  }
): Promise<AggregateExecuteResponse> {
  return httpPost<AggregateExecuteResponse>(`/materials/${relUnitGid}/aggregate/execute`, payload)
}

/** 标准/展示 Excel 导出（整表导出、本块标准回导文件、空白导入模板）。 */
// @feature excel-io @rule AT71 @rule AT72 @rule AT107
export function exportMaterialExcel(
  relUnitGid: Gid,
  params: URLSearchParams,
  fallbackFilename: string
): Promise<DownloadedFile> {
  return downloadFile({
    method: 'POST',
    url: `/materials/${relUnitGid}/export`,
    params,
    fallbackFilename,
    autoSave: true
  })
}

export interface NormalBlockExportPayload {
  format: 'EXCEL' | 'CSV'
  scope: 'ALL' | 'FILTERED' | 'CURRENT_PAGE'
  periodKey: string
  compIds?: string[]
  filters?: Record<string, string>
  pageNum?: number
  pageSize?: number
  pageSnapshotId?: string
}

/** 数据块普通导出（ALL / FILTERED / CURRENT_PAGE × EXCEL / CSV，所见即所得且不可回导，CR-026）。 */
// @feature excel-io @rule AT103 @rule AT104 @rule AT105 @rule AT106
export function exportBlockNormalFile(
  relUnitGid: Gid,
  blockKey: string,
  payload: NormalBlockExportPayload,
  fallbackFilename: string
): Promise<DownloadedFile> {
  return downloadFile({
    method: 'POST',
    url: `/materials/${relUnitGid}/blocks/${encodeURIComponent(blockKey)}/export`,
    data: payload,
    fallbackFilename,
    autoSave: true
  })
}

/** 多张资料正式版合并导出。 */
export function exportMergedExcel(
  payload: { relUnitGids: Gid[]; periodKey: string },
  fallbackFilename: string
): Promise<DownloadedFile> {
  return downloadFile({
    method: 'POST',
    url: '/materials/export-merged',
    data: payload,
    fallbackFilename,
    autoSave: true
  })
}

/** 标准 Excel 回导预检与提交。 */
export function previewImportExcel(
  relUnitGid: Gid,
  qs: URLSearchParams,
  formData: FormData
): Promise<ImportPreviewResponse> {
  return httpPost<ImportPreviewResponse>(
    `/materials/${relUnitGid}/import/preview?${qs.toString()}`,
    formData
  )
}

export function commitImportExcel(execGid: Gid): Promise<Record<string, unknown>> {
  return httpPost(`/import-executions/${execGid}/commit`)
}
