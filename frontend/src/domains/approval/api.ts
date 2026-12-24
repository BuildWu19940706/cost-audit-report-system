import { httpGet, httpPost } from '../../shared/http/http.ts'
import type { Gid } from '../../shared/types/index.ts'
import type {
  ApprovalRow, BatchReviewInput, BatchReviewResult, HistoryItem, ReviewDetail, ReviewInput
} from './types.ts'

// @feature approval @rule A01
export const approvalApi = {
  list(taskGid: Gid, dataVersionGid: Gid, compIds: string[]) {
    const params = new URLSearchParams({ taskGid, dataVersionGid, excludeQuery: 'true' })
    for (const id of compIds) params.append('compIds', id)
    return httpGet<{ items: ApprovalRow[] }>(`/materials?${params}`)
  },
  detail: (gid: Gid) => httpGet<ReviewDetail>(`/materials/${gid}/all-blocks`),
  history: (gid: Gid) => httpGet<HistoryItem[]>(`/materials/${gid}/approval-history`),
  review: (gid: Gid, body: ReviewInput) => httpPost<void>(`/materials/${gid}/review`, body),
  batch: (body: BatchReviewInput) => httpPost<BatchReviewResult>('/materials/batch-review', body)
}
