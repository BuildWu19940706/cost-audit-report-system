import { computed, onScopeDispose, ref, watch } from 'vue'
import { confirmAction } from '../../../shared/utils/confirmAction'
import { copy, isFixedField, editDraft, type Draft } from './draft'
import type { TemplateVersion } from '../types'

export interface PaneProps {
  version: TemplateVersion
  index: number
}

// 面板只编辑自己的副本。自身提交时保留表格行引用，外部替换版本时重建副本。
// @feature template-designer @rule M04
export function usePane(props: PaneProps, submit: (next: Draft) => void) {
  const editingVer = ref(copy(props.version))
  const currentBlock = computed(() => editingVer.value.blocks[props.index])
  const dataFields = computed(() => currentBlock.value?.fields.filter(f => !isFixedField(f)) || [])
  let submitted: TemplateVersion
  let disposed = false
  onScopeDispose(() => { disposed = true })
  watch(() => props.version, version => {
    if (version !== submitted) editingVer.value = copy(version)
  })
  function markDirty() {
    if (disposed || props.version.readOnly) return
    const next = editDraft(editingVer.value)
    submitted = next.version
    submit(next)
  }
  async function confirmRemoval(kind: string, name: string) {
    const version = editingVer.value
    const confirmed = await confirmAction(`确定删除${kind}「${name}」吗？`, `删除${kind}`)
    return confirmed && !disposed && editingVer.value === version && !version.readOnly
  }
  return { editingVer, currentBlock, dataFields, markDirty, confirmRemoval }
}
