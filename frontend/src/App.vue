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
              <el-tag v-if="session.templateCount" size="small" effect="dark" type="info" class="menu-badge">
                {{ session.templateCount }}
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

    <el-container>
      <el-header class="app-header">
        <div class="header-left">
          <el-breadcrumb separator="/">
            <el-breadcrumb-item>{{ route.meta.group || '报表平台' }}</el-breadcrumb-item>
            <el-breadcrumb-item>
              <strong style="color:#0f172a">{{ route.meta.title || '工作台' }}</strong>
            </el-breadcrumb-item>
          </el-breadcrumb>

          <template v-if="!route.meta.hideVersionBar">
            <el-divider direction="vertical" />
            <el-tag v-if="currentTaskTitle" type="info" effect="plain" size="small">
              任务：{{ currentTaskTitle }}
            </el-tag>
            <el-select
              :model-value="session.activeDataVersionGid"
              size="small"
              style="width: 175px"
              placeholder="监审数据版本"
              @change="onSwitchVersion"
            >
              <el-option
                v-for="v in session.dataVersions"
                :key="v.dataVersionGid"
                :label="`${v.versionName}${v.frozen ? ' (已冻结)' : ''}`"
                :value="String(v.dataVersionGid)"
              />
            </el-select>
          </template>
          <el-tag v-if="session.unsavedDirty" type="warning" size="small" effect="light">
            有未保存修改
          </el-tag>
        </div>

        <div class="header-right">
          <span class="user-org" v-if="session.org">
            所属单位：<strong>{{ session.org.compName }}</strong>
          </span>
          <el-select
            :model-value="session.currentUsername"
            size="small"
            style="width: 195px"
            @change="onSwitchUser"
          >
            <el-option
              v-for="u in session.availableUsers"
              :key="u.username"
              :label="`${u.displayName} (${u.username})`"
              :value="u.username"
            />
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
import { useSessionStore } from './stores/session'

const route = useRoute()
const session = useSessionStore()

const activeMenu = computed(() => String(route.meta.activeMenu || route.path))

const currentTaskTitle = computed(() => {
  const t = session.tasks.find((x: any) => String(x.taskGid) === session.activeTaskGid)
  return t ? t.taskTitle : ''
})

async function onSwitchVersion(verGid: string) {
  if (verGid === session.activeDataVersionGid) return
  const ok = await session.confirmDiscardIfDirty('切换数据版本')
  if (!ok) return
  session.activeDataVersionGid = verGid
  localStorage.setItem('rpt_ver', verGid)
}

async function onSwitchUser(username: string) {
  if (username === session.currentUsername) return
  const ok = await session.confirmDiscardIfDirty('切换账号')
  if (!ok) return
  await session.switchUser(username)
  ElMessage.success(`已切换演示账号：${session.user?.displayName} (${session.org?.compName})`)
}

onMounted(() => {
  session.loadSession()
})
</script>

<style>
html, body, #app {
  margin: 0;
  height: 100%;
  font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'Microsoft YaHei', sans-serif;
  background: #f1f5f9;
}
.app-shell {
  height: 100vh;
}
.app-aside {
  background: #0f172a;
  color: #fff;
  display: flex;
  flex-direction: column;
  overflow-y: auto;
}
.brand {
  padding: 16px;
  border-bottom: 1px solid #1e293b;
}
.brand-title {
  font-size: 16px;
  font-weight: 700;
  color: #f8fafc;
}
.brand-sub {
  font-size: 12px;
  color: #94a3b8;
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
  height: 18px;
  line-height: 16px;
  padding: 0 6px;
  font-size: 11px;
  border-radius: 9px;
}
.app-header {
  background: #ffffff;
  border-bottom: 1px solid #e2e8f0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 54px !important;
  padding: 0 18px;
}
.header-left, .header-right {
  display: flex;
  align-items: center;
  gap: 10px;
}
.user-org {
  font-size: 13px;
  color: #475569;
}
.app-main {
  padding: 16px;
  overflow-y: auto;
}
.card-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
  flex-wrap: wrap;
  gap: 10px;
}
</style>
