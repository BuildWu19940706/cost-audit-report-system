import { defineStore } from 'pinia'
import { ElMessageBox } from 'element-plus'
import { api } from '../api/client'

export const useSessionStore = defineStore('session', {
  state: () => ({
    currentUsername: localStorage.getItem('rpt_current_user') || 'admin',
    user: null as any,
    org: null as any,
    manageableOrgs: [] as any[],
    orgTree: [] as any[],
    availableUsers: [] as any[],
    tasks: [] as any[],
    activeTaskGid: localStorage.getItem('rpt_task') || '1001',
    dataVersions: [] as any[],
    activeDataVersionGid: localStorage.getItem('rpt_ver') || '2001',
    enums: [] as any[],
    systemFields: [] as any[],
    resources: [] as any[],
    designerMetaLoaded: false,
    designerMetaRequest: null as Promise<void> | null,
    templateCount: 0,
    unsavedDirty: false,
    unsavedLabel: ''
  }),
  actions: {
    setUnsaved(dirty: boolean, label = '') {
      this.unsavedDirty = dirty
      this.unsavedLabel = dirty ? label : ''
    },
    async confirmDiscardIfDirty(targetDesc = '切换页面'): Promise<boolean> {
      if (!this.unsavedDirty) return true
      try {
        await ElMessageBox.confirm(
          `当前「${this.unsavedLabel || '正在编辑的内容'}」存在未保存修改，确定放弃修改并${targetDesc}吗？`,
          '未保存修改提醒',
          { confirmButtonText: '放弃修改并离开', cancelButtonText: '留下继续编辑', type: 'warning' }
        )
        this.setUnsaved(false)
        return true
      } catch {
        return false
      }
    },
    async loadSession() {
      const me: any = await api.get('/auth/me')
      this.user = me.user
      this.org = me.org
      this.manageableOrgs = me.manageableOrgs || []
      this.availableUsers = me.availableUsers || []

      const [tasks, tree, enums, templateCount] = await Promise.all([
        api.get('/tasks'),
        api.get('/orgs/tree'),
        api.get('/meta/enums'),
        api.get('/templates/count')
      ])
      this.tasks = (tasks as any) || []
      this.orgTree = (tree as any) || []
      this.enums = (enums as any) || []
      this.templateCount = (templateCount as any).count

      if (this.tasks.length && !this.tasks.some((t: any) => String(t.taskGid) === this.activeTaskGid)) {
        this.activeTaskGid = String(this.tasks[0].taskGid)
      }
      await this.loadDataVersions()
    },
    async loadDataVersions() {
      if (!this.activeTaskGid) return
      this.dataVersions = (await api.get(`/tasks/${this.activeTaskGid}/data-versions`)) as any
      if (this.dataVersions.length && !this.dataVersions.some((v: any) => String(v.dataVersionGid) === this.activeDataVersionGid)) {
        this.activeDataVersionGid = String(this.dataVersions[0].dataVersionGid)
      }
    },
    async refreshOrgTree() {
      const [me, tree]: any = await Promise.all([api.get('/auth/me'), api.get('/orgs/tree')])
      this.org = me.org
      this.manageableOrgs = me.manageableOrgs || []
      this.orgTree = tree || []
    },
    async ensureDesignerMetaLoaded() {
      if (this.designerMetaLoaded) return
      if (this.designerMetaRequest) return this.designerMetaRequest
      const request = Promise.all([api.get('/meta/system-fields'), api.get('/resources')])
        .then(([fields, resources]) => {
          if (this.designerMetaRequest !== request) return
          this.systemFields = fields as any
          this.resources = resources as any
          this.designerMetaLoaded = true
        })
        .finally(() => {
          if (this.designerMetaRequest === request) this.designerMetaRequest = null
        })
      this.designerMetaRequest = request
      await request
    },
    async refreshTemplateCount() {
      const result: any = await api.get('/templates/count')
      this.templateCount = result.count
    },
    async switchUser(username: string) {
      this.designerMetaRequest = null
      this.designerMetaLoaded = false
      this.systemFields = []
      this.resources = []
      this.org = null
      this.manageableOrgs = []
      this.currentUsername = username
      localStorage.setItem('rpt_current_user', username)
      await this.loadSession()
    }
  }
})
