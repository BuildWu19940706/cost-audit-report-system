import { createRouter, createWebHistory } from 'vue-router'
import { useSessionStore } from '../stores/session'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/compile' },
    {
      path: '/templates',
      component: () => import('../views/template/TemplateCenterView.vue'),
      meta: { group: '模型设计中心', title: '报表模板库', hideVersionBar: true }
    },
    {
      path: '/publish',
      component: () => import('../views/template/PublishCenterView.vue'),
      meta: { group: '模型设计中心', title: '模型发布中心', hideVersionBar: true }
    },
    {
      path: '/tasks',
      component: () => import('../views/task/TaskOrgView.vue'),
      meta: { group: '任务与报送配置', title: '监审任务与组织' }
    },
    {
      path: '/versions',
      component: () => import('../views/task/DataVersionView.vue'),
      meta: { group: '任务与报送配置', title: '数据版本管理' }
    },
    {
      path: '/bindings',
      component: () => import('../views/task/BindingSettingView.vue'),
      meta: { group: '任务与报送配置', title: '报送数据设置' }
    },
    {
      path: '/fetch-profiles',
      component: () => import('../views/fetch/FetchProfileView.vue'),
      meta: { group: '任务与报送配置', title: '取数方案路由', hideVersionBar: true }
    },
    {
      path: '/compile',
      component: () => import('../views/fill/DataCompileView.vue'),
      meta: { group: '数据编审工作台', title: '数据编制与填报' }
    },
    {
      path: '/materials/:relUnitGid',
      component: () => import('../views/fill/MaterialWorkspaceView.vue'),
      meta: { group: '数据编审工作台', title: '资料工作台', activeMenu: '/compile', hideVersionBar: true }
    },
    {
      path: '/approvals',
      component: () => import('../views/approval/ApprovalCenterView.vue'),
      meta: { group: '数据编审工作台', title: '整表审核中心' }
    },
    {
      path: '/query-reports',
      redirect: '/compile'
    },
    {
      path: '/audit-logs',
      component: () => import('../views/audit/AuditLogView.vue'),
      meta: { group: '监控与审计', title: '操作审计与异步作业' }
    }
  ]
})

router.beforeEach(async (to, from) => {
  if (to.fullPath === from.fullPath) return true
  const session = useSessionStore()
  if (session.unsavedDirty) {
    const ok = await session.confirmDiscardIfDirty(`前往「${to.meta.title || to.path}」`)
    if (!ok) return false
  }
  return true
})

router.afterEach((to) => {
  const title = to.meta?.title ? `${to.meta.title} · 天然气管输定价成本监审报表系统` : '天然气管输定价成本监审报表系统'
  document.title = title
  sessionStorage.removeItem('rpt_chunk_reload')
})

function isDynamicImportError(err: unknown): boolean {
  const msg = String((err as any)?.message || err || '')
  return /Failed to fetch dynamically imported module|Importing a module script failed|error loading dynamically imported module|Unable to preload CSS/i.test(msg)
}

router.onError((error, to) => {
  if (isDynamicImportError(error) && to?.fullPath) {
    const key = `reload:${to.fullPath}`
    if (sessionStorage.getItem('rpt_chunk_reload') !== key) {
      sessionStorage.setItem('rpt_chunk_reload', key)
      window.location.assign(to.fullPath)
      return
    }
  }
  console.error('[router] navigation error:', error)
})

if (typeof window !== 'undefined') {
  window.addEventListener('vite:preloadError', (event: any) => {
    event?.preventDefault?.()
    if (sessionStorage.getItem('rpt_chunk_reload') !== 'preload') {
      sessionStorage.setItem('rpt_chunk_reload', 'preload')
      window.location.reload()
    }
  })
}

export default router
