import type { Ref } from 'vue'
import { severityTagType } from '../../../shared/utils/labels.ts'
import type { MaterialDetail, ValidateIssueItem } from '../types.ts'
import type { useWorkspaceContext } from './useWorkspaceContext.ts'

// @feature fill-workspace @rule AT71
export function buildBlockTabs(
  detail: Pick<MaterialDetail, 'template' | 'blockRowCounts' | 'blockStates' | 'activeBlockKey'>,
  dirty: boolean,
  issues: readonly ValidateIssueItem[] = []
) {
  const counts = new Map<string, { blocking: number; warnings: number }>()
  for (const { blockKey, severity } of issues) {
    if (!blockKey) continue
    const tone = severityTagType(severity)
    if (tone === 'info') continue
    const count = counts.get(blockKey) ?? { blocking: 0, warnings: 0 }
    if (tone === 'danger') count.blocking++
    else count.warnings++
    counts.set(blockKey, count)
  }

  return (detail.template?.blocks ?? []).map(({ blockKey, blockName, tableType }) => {
    const state = detail.blockStates?.[blockKey]
    return {
      blockKey,
      blockName,
      dirty: dirty && detail.activeBlockKey === blockKey,
      rowCount: tableType === 'QUERY' ? null : (detail.blockRowCounts?.[blockKey] ?? 0),
      incomplete: state?.completeness === 'INCOMPLETE',
      stale: state?.dependencyStale === true,
      issues: counts.get(blockKey)
    }
  })
}

interface BlockTabGuardOptions {
  activeBlockKey: Readonly<Ref<string>>
  busy: Readonly<Ref<boolean>>
  dirty: Readonly<Ref<boolean>>
  context: Pick<ReturnType<typeof useWorkspaceContext>, 'currentSeq' | 'isSeqCurrent'>
  confirmLeave: () => Promise<boolean>
  select: (key: string) => Promise<boolean>
}

// @feature fill-workspace @rule AT71
export function createBlockTabGuard(options: BlockTabGuardOptions) {
  let pending = false
  return async (name: string | number): Promise<boolean> => {
    const key = String(name)
    // el-tabs 同样对外部 modelValue 调用 beforeLeave。先放行已加载的块，包括校验定位。
    if (key === options.activeBlockKey.value) return true
    if (pending || options.busy.value) return false

    pending = true
    try {
      if (options.dirty.value) {
        const seq = options.context.currentSeq.value
        if (!(await options.confirmLeave())) return false
        if (options.busy.value || !options.context.isSeqCurrent(seq)) return false
      }
      // 高亮只跟随 loadDetail 回写的 activeBlockKey，避免点击回调晚到覆盖新上下文。
      await options.select(key)
      return false
    } finally {
      pending = false
    }
  }
}
