import { computed, getCurrentScope, onScopeDispose, ref } from 'vue'
import type { Gid } from '../../../shared/types/index.ts'
import type { WorkspaceKeyParts } from '../types.ts'

export interface WorkspaceRequestToken {
  readonly seq: number
  readonly workspaceKey: string
}

export interface GuardedExecutionResult<T> {
  readonly applied: boolean
  readonly data?: T
}

/**
 * 构建工作台确定性上下文键（G7）：
 * `实例 + 模板版本 + 数据块 + 期间 + 排序去重单位集`
 */
export function buildWorkspaceKey(parts: WorkspaceKeyParts): string {
  const sortedComps = Array.from(
    new Set((parts.compIds ?? []).map((id) => String(id).trim()).filter(Boolean))
  ).sort()
  return [
    String(parts.relUnitGid ?? ''),
    String(parts.tmplVersionGid ?? ''),
    String(parts.blockKey ?? ''),
    String(parts.periodKey ?? ''),
    sortedComps.join(',')
  ].join('::')
}

/**
 * 工作台上下文与请求代次守卫 Composable（G7）：
 * - 维护 `WorkspaceKey = 实例+版本+块+期间+排序后单位集` 与单调递增请求代次 `seq`；
 * - 任一维度切换或组件卸载均立即递增代次，丢弃晚到的旧异步响应，彻底防止慢请求串页覆盖新草稿。
 */
// @feature fill-workspace @rule AT68 @rule AT84
export function useWorkspaceContext(initial: Partial<WorkspaceKeyParts> = {}) {
  const relUnitGid = ref<Gid>(String(initial.relUnitGid ?? ''))
  const tmplVersionGid = ref<Gid>(String(initial.tmplVersionGid ?? ''))
  const blockKey = ref<string>(String(initial.blockKey ?? ''))
  const periodKey = ref<string>(String(initial.periodKey ?? ''))
  const compIds = ref<string[]>([...(initial.compIds ?? [])])

  const currentSeq = ref(0)
  let disposed = false

  const workspaceKey = computed<string>(() =>
    buildWorkspaceKey({
      relUnitGid: relUnitGid.value,
      tmplVersionGid: tmplVersionGid.value,
      blockKey: blockKey.value,
      periodKey: periodKey.value,
      compIds: compIds.value
    })
  )

  function getWorkspaceKey(): string {
    return workspaceKey.value
  }

  function invalidate(): number {
    currentSeq.value += 1
    return currentSeq.value
  }

  /**
   * 主动切换工作台上下文（切实例/切块/切期间/切单位集），同步递增代次作废所有在途请求。
   */
  function updateContext(patch: Partial<WorkspaceKeyParts>): WorkspaceRequestToken {
    if (patch.relUnitGid !== undefined) relUnitGid.value = String(patch.relUnitGid)
    if (patch.tmplVersionGid !== undefined) {
      tmplVersionGid.value = patch.tmplVersionGid ? String(patch.tmplVersionGid) : ''
    }
    if (patch.blockKey !== undefined) blockKey.value = patch.blockKey
    if (patch.periodKey !== undefined) periodKey.value = patch.periodKey
    if (patch.compIds !== undefined) compIds.value = [...patch.compIds]
    const seq = invalidate()
    return { seq, workspaceKey: workspaceKey.value }
  }

  /**
   * 仅同步服务端首次解析返回的元数据（如首次进入时补全 tmplVersionGid/默认 blockKey/periodKey），不作废当前正在提交的请求。
   */
  function syncResolvedMeta(patch: Partial<WorkspaceKeyParts>): void {
    if (patch.relUnitGid !== undefined) relUnitGid.value = String(patch.relUnitGid)
    if (patch.tmplVersionGid !== undefined) {
      tmplVersionGid.value = patch.tmplVersionGid ? String(patch.tmplVersionGid) : ''
    }
    if (patch.blockKey !== undefined) blockKey.value = patch.blockKey
    if (patch.periodKey !== undefined) periodKey.value = patch.periodKey
    if (patch.compIds !== undefined) compIds.value = [...patch.compIds]
  }

  function beginRequest(): WorkspaceRequestToken {
    const seq = invalidate()
    return { seq, workspaceKey: workspaceKey.value }
  }

  function isTokenCurrent(token: WorkspaceRequestToken): boolean {
    return (
      !disposed &&
      token.seq === currentSeq.value &&
      token.workspaceKey === workspaceKey.value
    )
  }

  function isSeqCurrent(seq: number): boolean {
    return !disposed && seq === currentSeq.value
  }

  async function runGuarded<T>(
    executor: (token: WorkspaceRequestToken) => Promise<T>,
    onApply?: (data: T, token: WorkspaceRequestToken) => void | Promise<void>
  ): Promise<GuardedExecutionResult<T>> {
    const token = beginRequest()
    const data = await executor(token)
    if (!isTokenCurrent(token)) {
      return { applied: false }
    }
    await onApply?.(data, token)
    return { applied: true, data }
  }

  function dispose(): void {
    disposed = true
    invalidate()
  }

  if (getCurrentScope()) {
    onScopeDispose(() => {
      dispose()
    })
  }

  return {
    relUnitGid,
    tmplVersionGid,
    blockKey,
    periodKey,
    compIds,
    currentSeq,
    workspaceKey,
    getWorkspaceKey,
    updateContext,
    syncResolvedMeta,
    beginRequest,
    invalidate,
    isTokenCurrent,
    isSeqCurrent,
    runGuarded,
    dispose
  }
}
