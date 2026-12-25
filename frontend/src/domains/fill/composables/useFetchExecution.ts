import { computed, getCurrentScope, onScopeDispose, ref } from 'vue'
import type { Gid } from '../../../shared/types/index.ts'
import { useJobPoller, type AsyncJobRecord } from '../../job/index.ts'
import { commitFetch, previewFetch } from '../api.ts'
import type { FetchPreviewPayload, FetchPreviewResponse } from '../types.ts'

export interface StartFetchPreviewOptions {
  relUnitGid: Gid
  payload: FetchPreviewPayload
  workspaceKey: string
  getCurrentWorkspaceKey: () => string
  onCommitted?: (res: FetchPreviewResponse) => void | Promise<void>
  onAsyncCompleted?: (job: AsyncJobRecord) => void | Promise<void>
  onAsyncSuppressed?: (job: AsyncJobRecord) => void
  onAsyncFailed?: (job: AsyncJobRecord | null, errorMessage: string) => void
}

export function isAsyncJobForContext(originWorkspaceKey: string | null, currentWorkspaceKey: string): boolean {
  return originWorkspaceKey !== null && originWorkspaceKey === currentWorkspaceKey
}

/**
 * 外部接口取数执行与 5000+ 行异步作业进度追踪 Composable（G3 / T17）：
 * - 通过 `domains/job` 公开桶导入 `useJobPoller`，严守跨业务域架构边界；
 * - 统一处理预览、同步直存、5000+ 行 `ASYNC` 轮询与安全上下文刷新。
 */
// @feature fetch @rule AT84 @rule G03
export function useFetchExecution() {
  const previewing = ref(false)
  const committing = ref(false)
  const previewResult = ref<FetchPreviewResponse | null>(null)
  const originWorkspaceKey = ref<string | null>(null)
  let previewSeq = 0
  let disposed = false

  const jobPoller = useJobPoller()

  if (getCurrentScope()) {
    onScopeDispose(() => {
      disposed = true
      previewSeq++
      jobPoller.cancel('取数视图已卸载')
    })
  }

  const hasActiveAsyncJob = computed(
    () =>
      jobPoller.status.value === 'POLLING' ||
      jobPoller.status.value === 'FAILED' ||
      jobPoller.status.value === 'COMPLETED'
  )

  function clearPreview(): void {
    previewSeq++
    previewResult.value = null
  }

  function resetJobPoller(): void {
    originWorkspaceKey.value = null
    jobPoller.reset()
  }

  async function runPreview(options: StartFetchPreviewOptions): Promise<FetchPreviewResponse> {
    const seq = ++previewSeq
    previewing.value = true
    try {
      const res = await previewFetch(options.relUnitGid, options.payload)
      if (disposed || seq !== previewSeq || options.getCurrentWorkspaceKey() !== options.workspaceKey) {
        return res
      }
      previewResult.value = res

      if (res.status === 'COMMITTED') {
        await options.onCommitted?.(res)
      } else if (res.status === 'ASYNC' && res.asyncJobGid) {
        originWorkspaceKey.value = options.workspaceKey
        void jobPoller.start({
          jobGid: String(res.asyncJobGid),
          workspaceKey: options.workspaceKey,
          getCurrentWorkspaceKey: options.getCurrentWorkspaceKey,
          intervalMs: 1000,
          onCompleted: options.onAsyncCompleted,
          onSuppressed: options.onAsyncSuppressed,
          onFailed: options.onAsyncFailed
        })
      }
      return res
    } finally {
      if (seq === previewSeq) {
        previewing.value = false
      }
    }
  }

  async function commitCurrentPreview(execGid: Gid): Promise<Record<string, unknown>> {
    committing.value = true
    try {
      return await commitFetch(execGid)
    } finally {
      committing.value = false
    }
  }

  return {
    previewing,
    committing,
    previewResult,
    originWorkspaceKey,
    jobStatus: jobPoller.status,
    activeJob: jobPoller.job,
    jobState: jobPoller.normalizedJobState,
    jobError: jobPoller.errorMessage,
    jobSuppressed: jobPoller.suppressed,
    isPollingJob: jobPoller.isPolling,
    hasActiveAsyncJob,
    clearPreview,
    runPreview,
    commitCurrentPreview,
    cancelJobPolling: jobPoller.cancel,
    resetJobPoller
  }
}
