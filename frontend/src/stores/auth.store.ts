import { ref } from 'vue'
import { defineStore } from 'pinia'
import { bootstrapApi } from '../shared/api/bootstrapApi'
import type { OrgNode, UserInfo } from '../shared/types'

interface ViteEnvLike {
  PROD?: boolean
  MODE?: string
  VITE_DEMO_MODE?: string
}

function readInitialUsername(): string {
  const env = (import.meta as ImportMeta & { env?: ViteEnvLike }).env ?? {}
  const allowDemoFallback =
    env.PROD !== true || env.VITE_DEMO_MODE === 'true' || env.MODE === 'demo'

  if (typeof localStorage !== 'undefined') {
    const stored = localStorage.getItem('rpt_current_user')?.trim()
    if (stored) return stored
  }
  return allowDemoFallback ? 'admin' : ''
}

/**
 * 认证与组织权限薄 Store：
 * 仅持有当前登录身份、所属单位、可管辖组织列表、全量组织树与演示账号切换状态。
 */
export const useAuthStore = defineStore('auth', () => {
  const currentUsername = ref<string>(readInitialUsername())
  const user = ref<UserInfo | null>(null)
  const org = ref<OrgNode | null>(null)
  const manageableOrgs = ref<OrgNode[]>([])
  const orgTree = ref<OrgNode[]>([])
  const availableUsers = ref<UserInfo[]>([])

  async function loadMe(): Promise<void> {
    const me = await bootstrapApi.me()
    user.value = me?.user ?? null
    org.value = me?.org ?? null
    manageableOrgs.value = me?.manageableOrgs ?? await bootstrapApi.manageableOrgs()
    availableUsers.value = me?.availableUsers ?? []
  }

  async function loadOrgTree(): Promise<void> {
    const tree = await bootstrapApi.orgTree()
    orgTree.value = tree ?? []
  }

  async function loadAuth(): Promise<void> {
    await Promise.all([loadMe(), loadOrgTree()])
  }

  async function refreshOrgTree(): Promise<void> {
    const [me, tree] = await Promise.all([
      bootstrapApi.me(),
      bootstrapApi.orgTree()
    ])
    org.value = me?.org ?? null
    manageableOrgs.value = me?.manageableOrgs ?? await bootstrapApi.manageableOrgs()
    orgTree.value = tree ?? []
  }

  function setCurrentUsername(username: string): void {
    org.value = null
    manageableOrgs.value = []
    currentUsername.value = username
    if (typeof localStorage !== 'undefined') {
      localStorage.setItem('rpt_current_user', username)
    }
  }

  async function switchUser(username: string): Promise<void> {
    setCurrentUsername(username)
    await loadAuth()
  }

  return {
    currentUsername,
    user,
    org,
    manageableOrgs,
    orgTree,
    availableUsers,
    loadMe,
    loadOrgTree,
    loadAuth,
    refreshOrgTree,
    setCurrentUsername,
    switchUser
  }
})
