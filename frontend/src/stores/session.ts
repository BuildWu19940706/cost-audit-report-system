import { defineStore, storeToRefs } from 'pinia'
import { useAuthStore } from './auth.store'
import { useContextStore } from './context.store'
import { useMetaStore } from './meta.store'

/**
 * 兼容过渡期薄委托代理 Store（零 any）：
 * 将原有 useSessionStore 的状态与动作统一委托至 auth / context / meta 三个薄 Store，
 * 保障 Wave 4 尚未迁移的既有视图（App.vue、MaterialWorkspaceView 等）100% 兼容零回归。
 */
export const useSessionStore = defineStore('session', () => {
  const auth = useAuthStore()
  const context = useContextStore()
  const meta = useMetaStore()

  const {
    currentUsername,
    user,
    org,
    manageableOrgs,
    orgTree,
    availableUsers
  } = storeToRefs(auth)

  const {
    tasks,
    activeTaskGid,
    dataVersions,
    activeDataVersionGid,
    unsavedDirty,
    unsavedLabel
  } = storeToRefs(context)

  const {
    enums,
    systemFields,
    resources,
    designerMetaLoaded,
    templateCount
  } = storeToRefs(meta)

  function setUnsaved(dirty: boolean, label = ''): void {
    context.setUnsaved(dirty, label)
  }

  function confirmDiscardIfDirty(targetDesc = '切换页面'): Promise<boolean> {
    return context.confirmLeaveIfDirty(targetDesc)
  }

  async function loadSession(): Promise<void> {
    await Promise.all([auth.loadAuth(), context.loadTasks(), meta.loadBaseMeta()])
    await context.loadDataVersions()
  }

  function loadDataVersions(): Promise<void> {
    return context.loadDataVersions()
  }

  function refreshOrgTree(): Promise<void> {
    return auth.refreshOrgTree()
  }

  function ensureDesignerMetaLoaded(): Promise<void> {
    return meta.ensureDesignerMetaLoaded()
  }

  function refreshTemplateCount(): Promise<void> {
    return meta.refreshTemplateCount()
  }

  async function switchUser(username: string): Promise<void> {
    meta.resetDesignerMeta()
    auth.setCurrentUsername(username)
    await loadSession()
  }

  return {
    currentUsername,
    user,
    org,
    manageableOrgs,
    orgTree,
    availableUsers,
    tasks,
    activeTaskGid,
    dataVersions,
    activeDataVersionGid,
    enums,
    systemFields,
    resources,
    designerMetaLoaded,
    templateCount,
    unsavedDirty,
    unsavedLabel,
    setUnsaved,
    confirmDiscardIfDirty,
    loadSession,
    loadDataVersions,
    refreshOrgTree,
    ensureDesignerMetaLoaded,
    refreshTemplateCount,
    switchUser
  }
})
