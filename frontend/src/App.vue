<template>
  <el-container class="app-shell">
    <el-aside width="232px" class="app-aside">
      <div class="brand">
        <div class="brand-title">成本监审报表平台</div>
        <div class="brand-sub">天然气管输定价 · GaussDB</div>
      </div>

      <el-menu
        :default-active="activeMenu"
        router
        background-color="#0f172a"
        text-color="#cbd5e1"
        active-text-color="#38bdf8"
        class="side-menu"
      >
        <el-menu-item-group title="模型设计中心">
          <el-menu-item index="/templates">
            <el-icon><Document /></el-icon>
            <span class="menu-label-row">
              <span>报表模板库</span>
              <el-tag v-if="meta.templateCount" size="small" effect="dark" type="info" class="menu-badge">
                {{ meta.templateCount }}
              </el-tag>
            </span>
          </el-menu-item>
          <el-menu-item index="/publish">
            <el-icon><Promotion /></el-icon>
            <span>模型发布中心</span>
          </el-menu-item>
        </el-menu-item-group>

        <el-menu-item-group title="任务与报送配置">
          <el-menu-item index="/tasks">
            <el-icon><OfficeBuilding /></el-icon>
            <span>监审任务与组织</span>
          </el-menu-item>
          <el-menu-item index="/versions">
            <el-icon><Files /></el-icon>
            <span>数据版本管理</span>
          </el-menu-item>
          <el-menu-item index="/bindings">
            <el-icon><Connection /></el-icon>
            <span>报送数据设置</span>
          </el-menu-item>
          <el-menu-item index="/fetch-profiles">
            <el-icon><Guide /></el-icon>
            <span>取数方案路由</span>
          </el-menu-item>
        </el-menu-item-group>

        <el-menu-item-group title="数据编审工作台">
          <el-menu-item index="/compile">
            <el-icon><EditPen /></el-icon>
            <span>数据编制与填报</span>
          </el-menu-item>
          <el-menu-item index="/approvals">
            <el-icon><Finished /></el-icon>
            <span>整表审核中心</span>
          </el-menu-item>
        </el-menu-item-group>

        <el-menu-item-group title="监控与审计">
          <el-menu-item index="/audit-logs">
            <el-icon><List /></el-icon>
            <span>操作审计与异步作业</span>
          </el-menu-item>
        </el-menu-item-group>
      </el-menu>
    </el-aside>

    <el-container class="app-body">
      <el-header class="app-header">
        <div class="header-left">
          <el-breadcrumb separator="/">
            <el-breadcrumb-item>{{ route.meta.group || '报表平台' }}</el-breadcrumb-item>
            <el-breadcrumb-item>
              <strong class="breadcrumb-current">{{ route.meta.title || '工作台' }}</strong>
            </el-breadcrumb-item>
          </el-breadcrumb>

          <template v-if="!route.meta.hideVersionBar">
            <el-divider direction="vertical" />
            <el-tag v-if="currentTaskTitle" type="info" effect="plain" size="small">
              任务：{{ currentTaskTitle }}
            </el-tag>
            <el-select
              :model-value="context.activeDataVersionGid"
              size="small"
              style="width: 175px"
              placeholder="监审数据版本"
              @change="onSwitchVersion"
            >
              <el-option
                v-for="v in context.dataVersions"
                :key="v.dataVersionGid"
                :label="`${v.versionName}${v.frozen ? ' (已冻结)' : ''}`"
                :value="String(v.dataVersionGid)"
              />
            </el-select>
          </template>
          <el-tag v-if="context.hasDirtyState" type="warning" size="small" effect="light">
            有未保存修改
          </el-tag>
        </div>

        <div class="header-right">
          <span class="user-org" v-if="auth.org">
            所属单位：<strong>{{ auth.org.compName }}</strong>
          </span>
          <span class="user-roles" v-if="currentRoleLabels.length">
            岗位：<el-tag
              v-for="r in currentRoleLabels"
              :key="r"
              size="small"
              type="info"
              effect="plain"
              class="role-tag"
            >{{ r }}</el-tag>
          </span>
          <el-select
            :model-value="auth.currentUsername"
            size="small"
            style="width: 240px"
            placeholder="切换演示岗位账号"
            @change="onSwitchUser"
          >
            <el-option
              v-for="u in auth.availableUsers"
              :key="u.username"
              :label="`${u.displayName} (${u.username})`"
              :value="u.username"
            >
              <div class="user-option-row">
                <span>{{ u.displayName }} ({{ u.username }})</span>
                <span class="user-option-roles">{{ formatRoles(u.roles) }}</span>
              </div>
            </el-option>
          </el-select>
        </div>
      </el-header>

      <el-main class="app-main">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useMetaStore } from './stores/meta.store'
import { useContextStore } from './stores/context.store'
import { useAuthStore } from './stores/auth.store'

const route = useRoute()
const meta = useMetaStore()
const context = useContextStore()
const auth = useAuthStore()

const activeMenu = computed(() => String(route.meta.activeMenu || route.path))

const currentTaskTitle = computed(() => {
  const t = context.tasks.find(x => String(x.taskGid) === context.activeTaskGid)
  return t ? t.taskTitle : ''
})

const ROLE_LABELS: Record<string, string> = {
  ADMIN: '管理员',
  DESIGNER: '模板设计',
  FILLER: '填报员',
  AUDITOR: '审核员',
  REVIEWER: '复核员'
}

const currentRoleLabels = computed<string[]>(() => {
  const roles = auth.user?.roles || []
  return roles.map((r: string) => ROLE_LABELS[r] || r)
})

function formatRoles(roles?: string[]) {
  if (!roles?.length) return ''
  return roles.map((r) => ROLE_LABELS[r] || r).join('/')
}

async function onSwitchVersion(verGid: string) {
  if (verGid === context.activeDataVersionGid) return
  const ok = await context.confirmLeaveIfDirty('切换数据版本')
  if (!ok) return
  context.setActiveDataVersionGid(verGid)
}

async function onSwitchUser(username: string) {
  if (username === auth.currentUsername) return
  const ok = await context.confirmLeaveIfDirty('切换账号')
  if (!ok) return
  meta.resetDesignerMeta()
  auth.setCurrentUsername(username)
  if (!await loadSession()) return
  ElMessage.success(`已切换演示账号：${auth.user?.displayName} (${auth.org?.compName})`)
}

async function loadSession() {
  try {
    await Promise.all([auth.loadAuth(), context.loadTasks(), meta.loadBaseMeta()])
    await context.loadDataVersions()
    return true
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '加载基础数据失败')
    return false
  }
}

onMounted(loadSession)
</script>

<style>
html, body, #app {
  margin: 0;
  height: 100%;
  overflow: hidden;
  font-family: var(--rpt-font-sans);
  font-size: var(--rpt-text-body);
  line-height: var(--rpt-leading-body);
  color: var(--rpt-text-body);
  background: var(--rpt-bg-canvas);
}
.app-shell {
  height: 100vh;
  overflow: hidden;
}
.app-body {
  min-width: 0;
  min-height: 0;
  height: 100%;
  overflow: hidden;
}
.app-aside {
  background: var(--rpt-bg-sidebar);
  color: var(--rpt-text-on-solid);
  display: flex;
  flex-direction: column;
  overflow-y: auto;
  overscroll-behavior: contain;
}
.brand {
  padding: var(--rpt-space-4);
  border-bottom: 1px solid var(--rpt-bg-sidebar-border);
}
.brand-title {
  font-size: var(--rpt-text-section-title);
  font-weight: 700;
  line-height: var(--rpt-leading-heading);
  color: var(--rpt-text-sidebar-strong);
}
.brand-sub {
  font-size: var(--rpt-text-caption);
  line-height: var(--rpt-leading-caption);
  color: var(--rpt-text-sidebar-muted);
  margin-top: 3px;
}
.side-menu {
  border-right: none;
  flex: 1;
}
.menu-label-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
}
.menu-badge {
  display: inline-flex;
  align-items: center;
  height: 18px;
  line-height: var(--rpt-leading-caption);
  padding: 0 6px;
  font-size: var(--rpt-text-caption);
  font-variant-numeric: tabular-nums;
  border-radius: 9px;
}
.app-header {
  background: var(--rpt-bg-surface);
  border-bottom: 1px solid var(--rpt-border-default);
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: var(--rpt-header-height) !important;
  padding: 0 var(--rpt-space-5);
}
.breadcrumb-current {
  color: var(--rpt-text-primary);
  font-weight: 600;
}
.header-left, .header-right {
  display: flex;
  align-items: center;
  gap: var(--rpt-space-3);
}
.user-org {
  font-size: var(--rpt-text-body);
  color: var(--rpt-text-secondary);
}
.user-roles {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-secondary);
}
.role-tag {
  margin: 0;
}
.user-option-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.user-option-roles {
  font-size: 12px;
  color: var(--rpt-text-muted);
}
.app-main {
  min-height: 0;
  padding: var(--rpt-space-4);
  overflow-y: auto;
  overscroll-behavior: contain;
}
.card-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: var(--rpt-space-3);
  flex-wrap: wrap;
  gap: var(--rpt-space-3);
}
</style>
