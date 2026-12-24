import { computed, getCurrentScope, onScopeDispose, ref } from 'vue'
import type { AsyncJobState, Gid } from '../../../shared/types/index.ts'
import { getAsyncJob } from '../api.ts'
import type { AsyncJobRecord, JobPollOptions, JobPollerStatus } from '../types.ts'

export interface JobPollerDeps {
  fetchJob?: (jobGid: Gid) => Promise<AsyncJobRecord>
  setTimer?: (fn: () => void, delayMs: number) => ReturnType<typeof setTimeout>
  clearTimer?: (handle: ReturnType<typeof setTimeout>) => void
}

/** 归一化服务端返回的作业状态（兼容 jobState 与 state 两种字段名）。 */
export function normalizeJobState(job?: Partial<AsyncJobRecord> | null): AsyncJobState {
  const raw = job?.jobState ?? job?.state ?? 'PENDING'
  if (raw === 'RUNNING' || raw === 'COMPLETED' || raw === 'FAILED') {
    return raw
  }
  return 'PENDING'
}

/** 判断异步作业是否已进入终态。 */
export function isTerminalJobState(state: AsyncJobState): boolean {
  return state === 'COMPLETED' || state === 'FAILED'
}

function extractErrorMessage(err: unknown, fallback = '异步作业状态查询失败'): string {
  if (err instanceof Error && err.message.trim()) return err.message
  if (typeof err === 'object' && err !== null && 'message' in err) {
    const msg = (err as { message?: unknown }).message
    if (typeof msg === 'string' && msg.trim()) return msg
  }
  return fallback
}

/**
 * 异步后台作业轮询 Composable（G3）：
 * - 轮询 `/jobs/{jobGid}` 获取进度并更新响应式状态；
 * - 终态 `COMPLETED` 仅在当前 `WorkspaceKey` 与发起轮询时快照一致时才触发刷新回调，防止切页/切期后误刷新；
 * - 支持手动 `cancel()` 并在 `onScopeDispose`（组件卸载）时自动清理定时器，零泄漏。
 */
// @feature job-audit @rule G03 @rule T07
export function useJobPoller(deps: JobPollerDeps = {}) {
  const fetchJob = deps.fetchJob ?? getAsyncJob
  const setTimer = deps.setTimer ?? ((fn, ms) => setTimeout(fn, ms))
  const clearTimer = deps.clearTimer ?? ((handle) => clearTimeout(handle))

  const status = ref<JobPollerStatus>('IDLE')
  const job = ref<AsyncJobRecord | null>(null)
  const errorMessage = ref('')
  const activeJobGid = ref<Gid | null>(null)
  const originWorkspaceKey = ref('')
  const suppressed = ref(false)

  const isPolling = computed(() => status.value === 'POLLING')
  const normalizedJobState = computed<AsyncJobState>(() => normalizeJobState(job.value))

  let timerHandle: ReturnType<typeof setTimeout> | null = null
  let pollSessionId = 0

  function stopTimer(): void {
    if (timerHandle !== null) {
      clearTimer(timerHandle)
      timerHandle = null
    }
  }

  function cancel(reason = '已取消异步作业轮询'): void {
    pollSessionId++
    stopTimer()
    if (status.value === 'POLLING' || status.value === 'IDLE') {
      status.value = 'CANCELLED'
      errorMessage.value = reason
    }
  }

  function reset(): void {
    pollSessionId++
    stopTimer()
    status.value = 'IDLE'
    job.value = null
    errorMessage.value = ''
    activeJobGid.value = null
    originWorkspaceKey.value = ''
    suppressed.value = false
  }

  async function pollOnce(sessionId: number, options: JobPollOptions): Promise<void> {
    if (sessionId !== pollSessionId) return
    try {
      const record = await fetchJob(options.jobGid)
      if (sessionId !== pollSessionId) return

      const state = normalizeJobState(record)
      const normalized: AsyncJobRecord = {
        ...record,
        jobState: state,
        state
      }
      job.value = normalized

      if (state === 'COMPLETED') {
        stopTimer()
        status.value = 'COMPLETED'
        errorMessage.value = ''
        if (options.getCurrentWorkspaceKey() === options.workspaceKey) {
          suppressed.value = false
          await options.onCompleted?.(normalized)
        } else {
          suppressed.value = true
          options.onSuppressed?.(normalized)
        }
        return
      }

      if (state === 'FAILED') {
        stopTimer()
        status.value = 'FAILED'
        const msg = normalized.errorMessage?.trim() || '异步作业执行失败'
        errorMessage.value = msg
        if (options.getCurrentWorkspaceKey() === options.workspaceKey) {
          suppressed.value = false
          options.onFailed?.(normalized, msg)
        } else {
          suppressed.value = true
        }
        return
      }

      const intervalMs = Math.max(50, options.intervalMs ?? 1000)
      stopTimer()
      timerHandle = setTimer(() => {
        timerHandle = null
        void pollOnce(sessionId, options)
      }, intervalMs)
    } catch (err: unknown) {
      if (sessionId !== pollSessionId) return
      stopTimer()
      status.value = 'FAILED'
      const msg = extractErrorMessage(err)
      errorMessage.value = msg
      if (options.getCurrentWorkspaceKey() === options.workspaceKey) {
        suppressed.value = false
        options.onFailed?.(job.value, msg)
      } else {
        suppressed.value = true
      }
    }
  }

  async function start(options: JobPollOptions): Promise<void> {
    stopTimer()
    const sessionId = ++pollSessionId
    status.value = 'POLLING'
    errorMessage.value = ''
    suppressed.value = false
    activeJobGid.value = String(options.jobGid)
    originWorkspaceKey.value = options.workspaceKey
    job.value = {
      jobGid: String(options.jobGid),
      jobType: 'FETCH_COMMIT',
      jobState: 'PENDING',
      state: 'PENDING',
      totalRows: 0,
      processedRows: 0,
      progressPct: 0
    }
    await pollOnce(sessionId, options)
  }

  if (getCurrentScope()) {
    onScopeDispose(() => {
      cancel('视图已离开，自动停止轮询')
    })
  }

  return {
    status,
    job,
    errorMessage,
    activeJobGid,
    originWorkspaceKey,
    suppressed,
    isPolling,
    normalizedJobState,
    start,
    cancel,
    reset
  }
}
