import { httpGet } from '../../shared/http/http.ts'
import type { Gid } from '../../shared/types/index.ts'
import type { AsyncJobRecord, AuditLogItem, AuditLogQueryParams } from './types.ts'

/** 查询变更审计日志列表。 */
// @feature job-audit @rule V05
export function listAuditLogs(params: AuditLogQueryParams = {}): Promise<AuditLogItem[]> {
  return httpGet<AuditLogItem[]>('/audit-logs', {
    params: {
      taskGid: params.taskGid || undefined,
      relUnitGid: params.relUnitGid || undefined,
      objectType: params.objectType || undefined,
      keyword: params.keyword?.trim() || undefined,
      limit: params.limit ?? 150
    }
  })
}

/** 查询异步后台作业列表。 */
// @feature job-audit @rule T07
export function listAsyncJobs(taskGid?: Gid): Promise<AsyncJobRecord[]> {
  return httpGet<AsyncJobRecord[]>('/jobs', {
    params: taskGid ? { taskGid } : undefined
  })
}

/** 查询单条异步作业实时进度与终态结果。 */
// @feature job-audit @rule T07 @rule G03
export function getAsyncJob(jobGid: Gid): Promise<AsyncJobRecord> {
  return httpGet<AsyncJobRecord>(`/jobs/${jobGid}`)
}
