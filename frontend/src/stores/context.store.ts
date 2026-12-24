import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { api } from '../api/client'
import type { DataVersionSummary, Gid, TaskSummary } from '../shared/types'
import { confirmAction } from '../shared/utils/confirmAction'

export interface DirtyGuard {
  id: string
  isDirty: () => boolean
  label?: () => string
  onDiscard?: () => void
}

function readStorage(key: string, fallback: string): string {
  if (typeof localStorage === 'undefined') return fallback
  return localStorage.getItem(key) || fallback
}

/**
 * 全局业务上下文薄 Store（零 any）：
 * 管理当前激活监审任务、数据版本列表与全局路由/切换未保存脏拦截钩子注册表。
 */
export const useContextStore = defineStore('context', () => {
  const tasks = ref<TaskSummary[]>([])
  const activeTaskGid = ref<Gid>(readStorage('rpt_task', '1001'))
  const dataVersions = ref<DataVersionSummary[]>([])
  const activeDataVersionGid = ref<Gid>(readStorage('rpt_ver', '2001'))
  const unsavedDirty = ref<boolean>(false)
  const unsavedLabel = ref<string>('')

  const dirtyGuards = new Map<string, DirtyGuard>()
  const guardVersion = ref<number>(0)

  const hasDirtyState = computed<boolean>(() => {
    void guardVersion.value
    if (unsavedDirty.value) return true
    for (const guard of dirtyGuards.values()) {
      if (guard.isDirty()) return true
    }
    return false
  })

  function resolveDirtyLabel(): string {
    if (unsavedDirty.value && unsavedLabel.value) {
      return unsavedLabel.value
    }
    for (const guard of dirtyGuards.values()) {
      if (guard.isDirty()) {
        const label = guard.label?.()
        if (label) return label
      }
    }
    return unsavedLabel.value || '正在编辑的内容'
  }

  function setUnsaved(dirty: boolean, label = ''): void {
    unsavedDirty.value = dirty
    unsavedLabel.value = dirty ? label : ''
  }

  function registerDirtyGuard(guard: DirtyGuard): () => void {
    dirtyGuards.set(guard.id, guard)
    guardVersion.value++
    return () => {
      unregisterDirtyGuard(guard.id)
    }
  }

  function unregisterDirtyGuard(id: string): void {
    if (dirtyGuards.delete(id)) {
      guardVersion.value++
    }
  }

  async function confirmLeaveIfDirty(targetDesc = '切换页面'): Promise<boolean> {
    const activeGuards = Array.from(dirtyGuards.values()).filter((g) => g.isDirty())
    if (!unsavedDirty.value && activeGuards.length === 0) {
      return true
    }
    const confirmed = await confirmAction(
      `当前「${resolveDirtyLabel()}」存在未保存修改，确定放弃修改并${targetDesc}吗？`,
      '未保存修改提醒',
      {
        type: 'warning',
        confirmText: '放弃修改并离开',
        cancelText: '留下继续编辑'
      }
    )
    if (!confirmed) return false

    setUnsaved(false)
    for (const guard of activeGuards) {
      guard.onDiscard?.()
    }
    return true
  }

  function setActiveTaskGid(taskGid: Gid): void {
    activeTaskGid.value = String(taskGid)
    if (typeof localStorage !== 'undefined') {
      localStorage.setItem('rpt_task', activeTaskGid.value)
    }
  }

  function setActiveDataVersionGid(dataVersionGid: Gid): void {
    activeDataVersionGid.value = String(dataVersionGid)
    if (typeof localStorage !== 'undefined') {
      localStorage.setItem('rpt_ver', activeDataVersionGid.value)
    }
  }

  async function loadTasks(): Promise<void> {
    const list = await api.get<TaskSummary[], TaskSummary[]>('/tasks')
    tasks.value = list ?? []
    if (
      tasks.value.length > 0 &&
      !tasks.value.some((t) => String(t.taskGid) === activeTaskGid.value)
    ) {
      activeTaskGid.value = String(tasks.value[0].taskGid)
    }
  }

  async function loadDataVersions(): Promise<void> {
    if (!activeTaskGid.value) return
    const list = await api.get<DataVersionSummary[], DataVersionSummary[]>(
      `/tasks/${activeTaskGid.value}/data-versions`
    )
    dataVersions.value = list ?? []
    if (
      dataVersions.value.length > 0 &&
      !dataVersions.value.some((v) => String(v.dataVersionGid) === activeDataVersionGid.value)
    ) {
      activeDataVersionGid.value = String(dataVersions.value[0].dataVersionGid)
    }
  }

  return {
    tasks,
    activeTaskGid,
    dataVersions,
    activeDataVersionGid,
    unsavedDirty,
    unsavedLabel,
    hasDirtyState,
    setUnsaved,
    registerDirtyGuard,
    unregisterDirtyGuard,
    confirmLeaveIfDirty,
    setActiveTaskGid,
    setActiveDataVersionGid,
    loadTasks,
    loadDataVersions
  }
})
