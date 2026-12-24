import type { AsyncJobState, Gid } from '../../shared/types/index.ts'

/** 变更审计日志记录（对应 GET /api/v1/audit-logs）。 */
export interface AuditLogItem {
  logGid?: Gid
  taskGid?: Gid | null
  relUnitGid?: Gid | null
  objectType: string
  objectKey?: string | null
  blockKey?: string | null
  operator?: string | null
  operatedAt?: string | null
  reason?: string | null
  before?: unknown
  after?: unknown
}

/** 审计日志查询参数。 */
export interface AuditLogQueryParams {
  taskGid?: Gid
  relUnitGid?: Gid
  objectType?: string
  keyword?: string
  limit?: number
}

/** 异步后台作业记录（对应 GET /api/v1/jobs 与 GET /api/v1/jobs/{jobGid}）。 */
export interface AsyncJobRecord {
  jobGid: Gid
  taskGid?: Gid | null
  relUnitGid?: Gid | null
  jobType: string
  jobState?: AsyncJobState
  state?: AsyncJobState
  totalRows: number
  processedRows?: number
  progressPct: number
  stageMessage?: string | null
  result?: unknown
  errorMessage?: string | null
  startedAt?: string | null
  finishedAt?: string | null
  creTime?: string | null
  founder?: string | null
}

/** 轮询器运行状态。 */
export type JobPollerStatus = 'IDLE' | 'POLLING' | 'COMPLETED' | 'FAILED' | 'CANCELLED'

/** 发起单次作业轮询时的配置选项。 */
export interface JobPollOptions {
  jobGid: Gid
  /** 发起轮询时锁定的工作台上下文键快照（G3：仅终态仍匹配时触发刷新回调）。 */
  workspaceKey: string
  /** 获取当前最新工作台上下文键的函数。 */
  getCurrentWorkspaceKey: () => string
  /** 轮询间隔毫秒，默认 1000ms。 */
  intervalMs?: number
  /** 仅当终态 COMPLETED 且当前 workspaceKey 与快照一致时触发。 */
  onCompleted?: (job: AsyncJobRecord) => void | Promise<void>
  /** 终态 FAILED 或轮询异常时触发。 */
  onFailed?: (job: AsyncJobRecord | null, errorMessage: string) => void
  /** 终态 COMPLETED 但 workspaceKey 已变化，刷新回调被抑制时触发。 */
  onSuppressed?: (job: AsyncJobRecord) => void
}
