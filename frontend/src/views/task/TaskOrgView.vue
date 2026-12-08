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
        <el-descriptions-item label="组织调动记录">
          <span class="rpt-num-inline">{{ transfers.length }} 条</span>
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

      <!-- 右侧：当前生效组织树 + 组织调动台账 -->
      <el-col :span="12">
        <el-card shadow="never" class="task-card org-tree-section">
          <div class="rpt-toolbar">
            <div class="rpt-toolbar-group">
              <span class="rpt-section-title">当前生效组织关系树</span>
              <span class="rpt-secondary">汇总按当天生效树执行</span>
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
              <el-button type="primary" size="small" @click="openTransferDialog">
                + 登记组织调动
              </el-button>
            </div>
          </div>

          <div class="org-tree-scroll">
            <el-tree
              ref="orgTreeRef"
              :data="session.orgTree"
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

        <el-card shadow="never" class="task-card">
          <div class="rpt-toolbar">
            <div class="rpt-toolbar-group">
              <span class="rpt-section-title">组织调动台账</span>
              <span class="rpt-secondary">共 <strong class="rpt-num-inline">{{ transfers.length }}</strong> 条记录</span>
            </div>
          </div>

          <el-table
            v-loading="loadingAll"
            :data="transfers"
            border
            stripe
            size="small"
            class="rpt-table--compact"
            max-height="calc(100vh - 640px)"
          >
            <el-table-column prop="compName" label="调动单位" width="145" show-overflow-tooltip>
              <template #default="{ row }"><span class="org-name-text">{{ row.compName }}</span></template>
            </el-table-column>
            <el-table-column label="上级变更" min-width="200" show-overflow-tooltip>
              <template #default="{ row }">
                <span class="rpt-muted">{{ row.oldParentName || '-' }}</span>
                <span class="transfer-arrow" aria-hidden="true">→</span>
                <strong class="org-name-text">{{ row.newParentName }}</strong>
              </template>
            </el-table-column>
            <el-table-column prop="effectiveDate" label="生效日期" width="120" align="right">
              <template #default="{ row }"><span class="rpt-num">{{ row.effectiveDate }}</span></template>
            </el-table-column>

            <template #empty>
              <div class="rpt-empty compact-empty">
                <p class="rpt-empty-title">暂无组织调动记录</p>
                <p class="rpt-empty-desc">如需调整单位直属上级关系，可点击上方「+ 登记组织调动」。</p>
              </div>
            </template>
          </el-table>
        </el-card>
      </el-col>
    </el-row>

    <!-- 登记组织调动弹窗 (V-02) -->
    <el-dialog
      v-model="transferVisible"
      title="登记组织调动（按生效日期变更直属关系）"
      width="500px"
      close-on-press-escape
      @closed="resetTransferValidation"
    >
      <el-alert
        type="info"
        :closable="false"
        class="dialog-alert"
        title="若生效日期为当天或之前，将立即刷新生效组织树，后续跨单位汇总按新归属校验直属下级与上下级冲突。"
      />
      <el-form
        ref="transferFormRef"
        :model="transferForm"
        :rules="transferRules"
        label-width="96px"
        size="small"
        @submit.prevent="submitTransfer"
      >
        <el-form-item label="调动单位" prop="compId">
          <el-select v-model="transferForm.compId" filterable style="width:100%" placeholder="选择需调动的下级单位">
            <el-option v-for="s in scopes.filter((x: any) => x.parentCompId)" :key="s.sourceCompId" :label="`${s.compName} (${s.compCode})`" :value="s.sourceCompId" />
          </el-select>
        </el-form-item>
        <el-form-item label="调入上级" prop="newParentCompId">
          <el-select v-model="transferForm.newParentCompId" filterable style="width:100%" placeholder="选择调入后的新上级单位">
            <el-option v-for="s in scopes" :key="s.sourceCompId" :label="`${s.compName} (${s.compCode})`" :value="s.sourceCompId" />
          </el-select>
        </el-form-item>
        <el-form-item label="生效日期" prop="effectiveDate">
          <el-date-picker v-model="transferForm.effectiveDate" type="date" value-format="YYYY-MM-DD" style="width:100%" placeholder="选择生效日期" />
        </el-form-item>
        <el-form-item label="调动原因">
          <el-input v-model="transferForm.reason" placeholder="例如：区域管网公司重组划转" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="transferVisible = false">取消</el-button>
        <el-button type="primary" :loading="submittingTransfer" @click="submitTransfer">保存组织调动</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { api } from '../../api/client'
import { confirmAction } from '../../utils/confirmAction'
import { useSessionStore } from '../../stores/session'

const router = useRouter()
const session = useSessionStore()
const scopes = ref<any[]>([])
const transfers = ref<any[]>([])
const loadingAll = ref(false)
const scopeKeyword = ref('')
const scopeFilter = ref<'ALL' | 'PUBLISHED' | 'UNPUBLISHED' | 'LOCKED'>('ALL')
const treeKeyword = ref('')
const orgTreeRef = ref<any>(null)

const activeTask = computed(() =>
  session.tasks.find((t: any) => String(t.taskGid) === session.activeTaskGid)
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

function filterOrgNode(value: string, data: any) {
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
    const [sc, tr] = await Promise.all([
      api.get(`/tasks/${session.activeTaskGid}/scopes`),
      api.get(`/tasks/${session.activeTaskGid}/org-transfers`)
    ])
    scopes.value = (sc as any) || []
    transfers.value = (tr as any) || []
    await session.refreshOrgTree()
  } finally {
    loadingAll.value = false
  }
}

async function confirmLockToggle(row: any) {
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

async function toggleScope(row: any) {
  try {
    await api.patch(`/tasks/${session.activeTaskGid}/scopes/${row.sourceCompId}`, {
      published: row.published,
      locked: row.locked
    })
    ElMessage.success(`已更新单位 ${row.compName} 任务范围状态`)
  } catch {
    await loadAll()
  }
}

const transferVisible = ref(false)
const submittingTransfer = ref(false)
const transferFormRef = ref<FormInstance>()
const transferForm = reactive({
  compId: '',
  newParentCompId: '',
  effectiveDate: new Date().toISOString().slice(0, 10),
  reason: ''
})
const transferRules: FormRules = {
  compId: [{ required: true, message: '请选择需要调动的单位', trigger: 'change' }],
  newParentCompId: [
    { required: true, message: '请选择调入后的上级单位', trigger: 'change' },
    {
      validator: (_rule, value, callback) => {
        if (value && value === transferForm.compId) callback(new Error('调入上级不能与调动单位相同'))
        else callback()
      },
      trigger: 'change'
    }
  ],
  effectiveDate: [{ required: true, message: '请选择调动生效日期', trigger: 'change' }]
}

function resetTransferValidation() {
  transferFormRef.value?.clearValidate()
}
function openTransferDialog() {
  const movable = scopes.value.filter((x: any) => x.parentCompId)
  transferForm.compId = movable[0]?.sourceCompId || ''
  transferForm.newParentCompId = scopes.value[0]?.sourceCompId || ''
  transferForm.effectiveDate = new Date().toISOString().slice(0, 10)
  transferForm.reason = ''
  transferVisible.value = true
}
async function submitTransfer() {
  if (transferFormRef.value) {
    const valid = await transferFormRef.value.validate().catch(() => false)
    if (!valid) return
  }
  submittingTransfer.value = true
  try {
    await api.post(`/tasks/${session.activeTaskGid}/org-transfers`, transferForm)
    ElMessage.success('组织调动已登记并刷新生效组织树')
    transferVisible.value = false
    await loadAll()
  } finally {
    submittingTransfer.value = false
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
.transfer-arrow {
  margin: 0 6px;
  color: var(--rpt-text-muted);
}
.compact-empty {
  padding: var(--rpt-space-4);
}
.dialog-alert {
  margin-bottom: var(--rpt-space-3);
}
</style>
