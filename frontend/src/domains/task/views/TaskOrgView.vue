<template>
  <div class="task-org-page">
    <!-- 任务概况卡 -->
    <el-card shadow="never" class="task-card">
      <div class="rpt-toolbar task-head-toolbar">
        <div class="rpt-toolbar-group">
          <span class="rpt-section-title">当前监审任务概况</span>
          <span v-if="activeTask" class="rpt-badge" :class="activeTask.enabled ? 'rpt-badge--normal' : 'badge-disabled'">
            {{ activeTask.enabled ? '启用中' : '已停用' }}
          </span>
        </div>
        <div class="rpt-toolbar-group">
          <el-button size="small" :loading="loadingAll" @click="loadAll">刷新</el-button>
          <el-button size="small" type="primary" plain @click="router.push('/bindings')">
            前往报送数据设置 →
          </el-button>
        </div>
      </div>

      <el-descriptions v-if="activeTask" :column="5" border size="small">
        <el-descriptions-item label="监审任务名称">
          <strong class="task-title-text">{{ activeTask.taskTitle }}</strong>
        </el-descriptions-item>
        <el-descriptions-item label="监审业务类型">天然气管道运输</el-descriptions-item>
        <el-descriptions-item label="监审年度">
          <span class="rpt-num-inline">{{ activeTask.startYear }} — {{ activeTask.endYear }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="范围单位数">
          <span class="rpt-num-inline">{{ scopes.length }} 家</span>
        </el-descriptions-item>
      </el-descriptions>
    </el-card>

    <!-- 紧凑范围状态统计条（兼作左表一键筛选） -->
    <div class="rpt-kpi-strip task-kpi-strip" role="group" aria-label="单位范围状态快速筛选">
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': scopeFilter === 'ALL' }"
        :aria-pressed="scopeFilter === 'ALL'"
        @click="scopeFilter = 'ALL'"
      >
        <span class="rpt-kpi-label">范围单位总数</span>
        <span class="rpt-kpi-value">{{ scopes.length }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': scopeFilter === 'PUBLISHED' }"
        :aria-pressed="scopeFilter === 'PUBLISHED'"
        @click="scopeFilter = 'PUBLISHED'"
      >
        <span class="rpt-kpi-label">已下发开放</span>
        <span class="rpt-kpi-value kpi-normal">{{ publishedScopeCount }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': scopeFilter === 'UNPUBLISHED' }"
        :aria-pressed="scopeFilter === 'UNPUBLISHED'"
        @click="scopeFilter = 'UNPUBLISHED'"
      >
        <span class="rpt-kpi-label">未下发</span>
        <span class="rpt-kpi-value kpi-warning">{{ unpublishedScopeCount }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': scopeFilter === 'LOCKED' }"
        :aria-pressed="scopeFilter === 'LOCKED'"
        @click="scopeFilter = 'LOCKED'"
      >
        <span class="rpt-kpi-label">已锁定只读</span>
        <span class="rpt-kpi-value kpi-exceed">{{ lockedScopeCount }}</span>
      </button>
    </div>

    <el-row :gutter="16">
      <!-- 左侧：监审范围与下发/锁定控制 -->
      <el-col :span="12">
        <el-card shadow="never" class="task-card">
          <div class="rpt-toolbar">
            <div class="rpt-toolbar-group">
              <span class="rpt-section-title">监审范围与下发/锁定控制</span>
              <span class="rpt-secondary">控制单位填报入口开放与只读锁定</span>
            </div>
            <div class="rpt-toolbar-group">
              <el-input
                v-model="scopeKeyword"
                placeholder="搜索单位编码/名称"
                aria-label="搜索监审范围单位编码或名称"
                clearable
                size="small"
                class="inline-search-input"
              />
              <el-button v-if="hasScopeFilter" size="small" link type="info" @click="resetScopeFilter">
                清空
              </el-button>
            </div>
          </div>

          <el-table
            v-loading="loadingAll"
            :data="filteredScopes"
            border
            stripe
            size="small"
            class="rpt-table--compact"
            max-height="calc(100vh - 365px)"
          >
            <el-table-column prop="compCode" label="单位编码" width="110" show-overflow-tooltip>
              <template #default="{ row }"><span class="rpt-code">{{ row.compCode }}</span></template>
            </el-table-column>
            <el-table-column prop="compName" label="单位名称" min-width="180" show-overflow-tooltip>
              <template #default="{ row }"><span class="org-name-text">{{ row.compName }}</span></template>
            </el-table-column>
            <el-table-column label="下发状态" width="105" align="center">
              <template #default="{ row }">
                <el-switch
                  v-model="row.published"
                  size="small"
                  :aria-label="`切换 ${row.compName} 下发状态`"
                  @change="toggleScope(row)"
                />
              </template>
            </el-table-column>
            <el-table-column label="单位锁定" width="105" align="center">
              <template #default="{ row }">
                <el-switch
                  v-model="row.locked"
                  size="small"
                  style="--el-switch-on-color: var(--rpt-status-exceed-dot)"
                  :aria-label="`切换 ${row.compName} 单位锁定状态`"
                  :before-change="() => confirmLockToggle(row)"
                  @change="toggleScope(row)"
                />
              </template>
            </el-table-column>

            <template #empty>
              <div class="rpt-empty">
                <template v-if="hasScopeFilter">
                  <p class="rpt-empty-title">未找到匹配的监审单位</p>
                  <p class="rpt-empty-desc">当前筛选条件下暂无记录，可清空筛选查看全部范围单位。</p>
                  <div class="rpt-empty-actions">
                    <el-button size="small" type="primary" plain @click="resetScopeFilter">清空筛选</el-button>
                  </div>
                </template>
                <template v-else>
                  <p class="rpt-empty-title">当前任务暂无范围单位</p>
                </template>
              </div>
            </template>
          </el-table>
        </el-card>
      </el-col>

      <!-- 右侧：当前生效组织树 -->
      <el-col :span="12">
        <el-card shadow="never" class="task-card org-tree-section">
          <div class="rpt-toolbar">
            <div class="rpt-toolbar-group">
              <span class="rpt-section-title">当前生效组织关系树</span>
              <span class="rpt-secondary">汇总按当天生效树执行，单位变动由人工重新填报</span>
            </div>
            <div class="rpt-toolbar-group">
              <el-input
                v-model="treeKeyword"
                placeholder="过滤组织树"
                aria-label="按名称或编码过滤组织关系树"
                clearable
                size="small"
                class="tree-search-input"
              />
            </div>
          </div>

          <div class="org-tree-scroll">
            <el-tree
              ref="orgTreeRef"
              :data="auth.orgTree"
              :props="{ label: 'compName', children: 'children' }"
              :filter-node-method="filterOrgNode"
              default-expand-all
              node-key="compId"
            >
              <template #default="{ data }">
                <div class="org-tree-node">
                  <span class="org-name-text">{{ data.compName }}</span>
                  <span class="rpt-code org-code-pill">{{ data.compCode }}</span>
                </div>
              </template>
            </el-tree>
          </div>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import type { TaskScope } from '../types'
import type { OrgNode } from '../../../shared/types'
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { taskApi } from '../api'
import { confirmAction } from '../../../shared/utils/confirmAction'
import { useAuthStore } from '../../../stores/auth.store'
import { useContextStore } from '../../../stores/context.store'

const router = useRouter()
const auth = useAuthStore()
const context = useContextStore()
const scopes = ref<TaskScope[]>([])
const loadingAll = ref(false)
const scopeKeyword = ref('')
const scopeFilter = ref<'ALL' | 'PUBLISHED' | 'UNPUBLISHED' | 'LOCKED'>('ALL')
const treeKeyword = ref('')
const orgTreeRef = ref<{ filter(value: string): void } | null>(null)

const activeTask = computed(() =>
  context.tasks.find((t) => String(t.taskGid) === context.activeTaskGid)
)
const publishedScopeCount = computed(() => scopes.value.filter((s) => s.published).length)
const unpublishedScopeCount = computed(() => scopes.value.filter((s) => !s.published).length)
const lockedScopeCount = computed(() => scopes.value.filter((s) => s.locked).length)
const hasScopeFilter = computed(() => Boolean(scopeKeyword.value.trim() || scopeFilter.value !== 'ALL'))

const filteredScopes = computed(() => {
  let list = scopes.value
  if (scopeFilter.value === 'PUBLISHED') list = list.filter((s) => s.published)
  else if (scopeFilter.value === 'UNPUBLISHED') list = list.filter((s) => !s.published)
  else if (scopeFilter.value === 'LOCKED') list = list.filter((s) => s.locked)
  const kw = scopeKeyword.value.trim().toLowerCase()
  if (!kw) return list
  return list.filter(
    (s) => String(s.compName || '').toLowerCase().includes(kw) || String(s.compCode || '').toLowerCase().includes(kw)
  )
})

function resetScopeFilter() {
  scopeKeyword.value = ''
  scopeFilter.value = 'ALL'
}

function filterOrgNode(value: string, data: OrgNode) {
  if (!value) return true
  const kw = value.trim().toLowerCase()
  return String(data.compName || '').toLowerCase().includes(kw) || String(data.compCode || '').toLowerCase().includes(kw)
}

watch(treeKeyword, (val) => {
  orgTreeRef.value?.filter(val)
})

async function loadAll() {
  loadingAll.value = true
  try {
    const sc = await taskApi.scopes(context.activeTaskGid)
    scopes.value = sc || []
    await auth.refreshOrgTree()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  } finally {
    loadingAll.value = false
  }
}

async function confirmLockToggle(row: TaskScope) {
  const willLock = !row.locked
  return confirmAction(
    willLock
      ? `锁定后「${row.compName}」在当前监审任务下将转为只读，无法继续填报或提报。是否确认锁定？`
      : `解除锁定后「${row.compName}」将恢复可填报与提报权限。是否继续？`,
    willLock ? `锁定单位「${row.compName}」` : `解除锁定「${row.compName}」`,
    {
      type: 'warning',
      confirmText: willLock ? '确认锁定' : '解除锁定',
      cancelText: '取消',
      danger: willLock
    }
  )
}

async function toggleScope(row: TaskScope) {
  try {
    await taskApi.updateScope(context.activeTaskGid, row.sourceCompId, {
      published: row.published,
      locked: row.locked
    })
    ElMessage.success(`已更新单位 ${row.compName} 任务范围状态`)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '更新失败')
    await loadAll()
  }
}

onMounted(loadAll)
</script>

<style scoped>
.task-org-page {
  display: flex;
  flex-direction: column;
  gap: var(--rpt-space-3);
}
.task-card :deep(.el-card__body) {
  padding: var(--rpt-space-4);
}
.task-head-toolbar {
  margin-bottom: var(--rpt-space-2);
}
.task-kpi-strip {
  margin-bottom: 0;
}
.task-title-text {
  color: var(--rpt-text-primary);
}
.badge-disabled {
  color: var(--rpt-text-secondary);
  background-color: var(--rpt-bg-subtle);
  border-color: var(--rpt-border-default);
}
.badge-disabled::before {
  background-color: var(--rpt-text-muted);
}
.kpi-normal {
  color: var(--rpt-status-normal-text);
}
.kpi-warning {
  color: var(--rpt-status-warning-text);
}
.kpi-exceed {
  color: var(--rpt-status-exceed-text);
}
.inline-search-input {
  width: 185px;
}
.tree-search-input {
  width: 155px;
}
.org-name-text {
  font-weight: 500;
  color: var(--rpt-text-primary);
}
.org-tree-section {
  margin-bottom: var(--rpt-space-3);
}
.org-tree-scroll {
  max-height: 240px;
  overflow-y: auto;
  overscroll-behavior: contain;
}
.org-tree-node {
  display: flex;
  align-items: center;
  gap: var(--rpt-space-2);
  font-size: var(--rpt-text-body);
}
.org-code-pill {
  padding: 0 6px;
  background: var(--rpt-bg-subtle);
  border: 1px solid var(--rpt-border-default);
  border-radius: var(--rpt-radius-sm);
}
</style>
