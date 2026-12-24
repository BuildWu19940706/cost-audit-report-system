<template>
  <el-tabs type="border-card" class="audit-tabs">
    <el-tab-pane :label="`业务及配置变更审计日志 (${logs.length})`">
      <div class="rpt-toolbar">
        <div class="rpt-toolbar-group">
          <el-input
            v-model="keyword"
            placeholder="搜索说明、操作人或对象ID（回车查询）"
            aria-label="搜索审计日志关键词"
            clearable
            size="small"
            class="audit-search-input"
            @keyup.enter="loadLogs"
            @clear="loadLogs"
          />
          <el-select
            v-model="objectType"
            placeholder="操作类型"
            aria-label="按操作类型筛选"
            clearable
            filterable
            size="small"
            class="audit-type-select"
            @change="loadLogs"
          >
            <el-option
              v-for="opt in objectTypeOptions"
              :key="opt.value"
              :value="opt.value"
              :label="opt.label"
            />
          </el-select>
          <el-button size="small" type="primary" :loading="loadingList" @click="loadLogs">查询</el-button>
          <el-button v-if="hasLogFilter" size="small" link type="info" @click="resetLogFilters">清空筛选</el-button>
          <span class="rpt-secondary">
            显示最近 <strong class="rpt-num-inline">{{ logs.length }}</strong> 条（单次上限 150 条）
          </span>
        </div>

        <div class="rpt-toolbar-group">
          <el-button size="small" :disabled="!logs.length" @click="exportLogs">导出操作记录 (JSON)</el-button>
          <el-button size="small" :loading="loadingList" @click="loadLogs">刷新</el-button>
        </div>
      </div>

      <el-table
        v-loading="loadingList"
        :data="logs"
        border
        stripe
        size="small"
        class="rpt-table--compact"
        max-height="calc(100vh - 235px)"
      >
        <el-table-column prop="operatedAt" label="操作时间" width="190" align="right">
          <template #default="{ row }"><span class="rpt-num">{{ row.operatedAt }}</span></template>
        </el-table-column>
        <el-table-column prop="operator" label="操作人" width="115" show-overflow-tooltip />
        <el-table-column label="操作类型" width="175">
          <template #default="{ row }">
            <el-tag size="small" type="info" effect="plain">{{ auditObjectTypeLabel(row.objectType) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="reason" label="操作说明" min-width="260" show-overflow-tooltip />
        <el-table-column label="上下文" width="210" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="rpt-code">
              {{ [row.objectKey, row.blockKey].filter(Boolean).join(' / ') || '-' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="变更快照" width="120" align="center" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openDiff(row)">前后值对比</el-button>
          </template>
        </el-table-column>

        <template #empty>
          <div class="rpt-empty">
            <template v-if="hasLogFilter">
              <p class="rpt-empty-title">未找到匹配的审计日志</p>
              <p class="rpt-empty-desc">当前筛选条件下暂无操作记录，可调整关键词或清空筛选查看最近日志。</p>
              <div class="rpt-empty-actions">
                <el-button size="small" type="primary" plain @click="resetLogFilters">清空筛选</el-button>
              </div>
            </template>
            <template v-else>
              <p class="rpt-empty-title">暂无操作审计日志</p>
            </template>
          </div>
        </template>
      </el-table>
    </el-tab-pane>

    <el-tab-pane :label="`大明细异步后台作业（>5,000行 · ${jobs.length}）`">
      <div class="rpt-toolbar">
        <div class="rpt-toolbar-group">
          <span class="rpt-section-title">大明细异步后台作业追踪</span>
          <span class="rpt-secondary">覆盖异步导入、导出、取数与跨单位汇总任务进度</span>
        </div>
        <div class="rpt-toolbar-group">
          <el-button size="small" :loading="loadingJobs" @click="loadJobs">刷新</el-button>
        </div>
      </div>

      <el-table
        v-loading="loadingJobs"
        :data="jobs"
        border
        stripe
        size="small"
        class="rpt-table--compact"
        max-height="calc(100vh - 235px)"
      >
        <el-table-column prop="jobGid" label="作业ID" width="190" show-overflow-tooltip>
          <template #default="{ row }"><span class="rpt-code">{{ row.jobGid }}</span></template>
        </el-table-column>
        <el-table-column label="类型" width="140">
          <template #default="{ row }">{{ jobTypeLabel(row.jobType) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="115" align="center">
          <template #default="{ row }">
            <span class="rpt-badge" :class="jobBadgeClass(resolveState(row))">
              {{ jobStateLabel(resolveState(row)) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="totalRows" label="总行数" width="105" align="right">
          <template #default="{ row }"><span class="rpt-num">{{ row.totalRows ?? 0 }}</span></template>
        </el-table-column>
        <el-table-column label="进度" width="180">
          <template #default="{ row }"><el-progress :percentage="row.progressPct || 0" /></template>
        </el-table-column>
        <el-table-column prop="founder" label="发起人" width="115" show-overflow-tooltip />
        <el-table-column prop="errorMessage" label="错误信息" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="row.errorMessage" class="job-error-text">{{ row.errorMessage }}</span>
            <span v-else class="rpt-muted">-</span>
          </template>
        </el-table-column>

        <template #empty>
          <div class="rpt-empty">
            <p class="rpt-empty-title">当前没有进行中或历史异步大明细作业</p>
            <p class="rpt-empty-desc">
              当单次明细导入、导出、取数或跨单位汇总超过 5,000 行时，系统将自动转为后台异步作业并在此展示进度。
            </p>
          </div>
        </template>
      </el-table>
    </el-tab-pane>
  </el-tabs>

  <el-dialog
    v-if="diffVisible"
    v-model="diffVisible"
    :title="`变更前后值对比 · ${auditObjectTypeLabel(diffRow?.objectType)}`"
    width="820px"
    close-on-press-escape
  >
    <div v-if="diffRow">
      <div class="diff-meta-bar">
        <span>操作人：<strong>{{ diffRow.operator || '-' }}</strong></span>
        <span>时间：<span class="rpt-num-inline">{{ diffRow.operatedAt || '-' }}</span></span>
        <span>说明：{{ diffRow.reason || '-' }}</span>
      </div>
      <el-row :gutter="14">
        <el-col :span="12">
          <div class="diff-col-title diff-before-title">修改前快照 (Before)</div>
          <pre class="json-box">{{ formatJson(diffRow.before) }}</pre>
        </el-col>
        <el-col :span="12">
          <div class="diff-col-title diff-after-title">修改后快照 (After)</div>
          <pre class="json-box">{{ formatJson(diffRow.after) }}</pre>
        </el-col>
      </el-row>
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { auditObjectTypeLabel, jobStateLabel, jobTypeLabel } from '../../../shared/utils/labels'
import { listAsyncJobs, listAuditLogs } from '../api'
import { normalizeJobState } from '../composables/useJobPoller'
import type { AsyncJobRecord, AuditLogItem } from '../types'

const objectTypeOptions: ReadonlyArray<{ value: string; label: string }> = [
  { value: 'TEMPLATE', label: '创建模板' },
  { value: 'TEMPLATE_SAVE', label: '保存模板草稿' },
  { value: 'TEMPLATE_PUBLISH', label: '模板发布' },
  { value: 'TEMPLATE_BUNDLE_IMPORT', label: '模板配置包导入' },
  { value: 'TEMPLATE_EXCEL_IMPORT', label: 'Excel导入生成模板' },
  { value: 'TASK_BINDING', label: '任务绑定' },
  { value: 'TEMPLATE_MIGRATION', label: '换版迁移' },
  { value: 'VERSION_COPY', label: '数据版本复制' },
  { value: 'VERSION_FREEZE', label: '版本冻结/解冻' },
  { value: 'SINGLE_FREEZE', label: '单表冻结' },
  { value: 'SINGLE_UNFREEZE', label: '单表解冻' },
  { value: 'COMPLETED_REOPEN', label: '已办结单表重开' },
  { value: 'ORG_TRANSFER', label: '组织调动' },
  { value: 'DIM_SAVE', label: '维度数据保存' },
  { value: 'DTL_SAVE', label: '明细数据保存' },
  { value: 'DTL_DELETE', label: '明细数据删除' },
  { value: 'ENTITY_SAVE', label: '实体数据保存' },
  { value: 'ENTITY_DELETE', label: '实体数据删除' },
  { value: 'BUSINESS_STATE', label: '无业务声明变更' },
  { value: 'FETCH_COMMIT', label: '接口取数提交' },
  { value: 'UNIT_AGGREGATE', label: '跨单位汇总' },
  { value: 'EXCEL_IMPORT', label: '标准Excel回导' },
  { value: 'APPROVAL_SUBMIT', label: '整表提报' },
  { value: 'APPROVAL_PASS', label: '审核/复核通过' },
  { value: 'APPROVAL_RETURN', label: '审批退回' },
  { value: 'APPROVAL_WITHDRAW', label: '撤回提报' }
]

const keyword = ref('')
const objectType = ref('')
const logs = ref<AuditLogItem[]>([])
const jobs = ref<AsyncJobRecord[]>([])
const loadingList = ref(false)
const loadingJobs = ref(false)
let logRequest = 0

const diffVisible = ref(false)
const diffRow = ref<AuditLogItem | null>(null)
const hasLogFilter = computed(() => Boolean(keyword.value.trim() || objectType.value))

function resolveState(row: AsyncJobRecord): string {
  return normalizeJobState(row)
}

function resetLogFilters(): void {
  keyword.value = ''
  objectType.value = ''
  void loadLogs()
}

function jobBadgeClass(state?: string): string {
  if (state === 'COMPLETED') return 'rpt-badge--normal'
  if (state === 'FAILED') return 'rpt-badge--exceed'
  if (state === 'RUNNING') return 'rpt-badge--approved'
  if (state === 'PENDING') return 'rpt-badge--warning'
  return 'badge-neutral'
}

function errorText(err: unknown, fallback: string): string {
  if (err instanceof Error && err.message.trim()) return err.message
  return fallback
}

async function loadLogs(): Promise<void> {
  const request = ++logRequest
  loadingList.value = true
  try {
    const result = await listAuditLogs({
      keyword: keyword.value,
      objectType: objectType.value,
      limit: 150
    })
    if (request === logRequest) logs.value = result ?? []
  } catch (err: unknown) {
    ElMessage.error(errorText(err, '加载审计日志失败'))
  } finally {
    if (request === logRequest) loadingList.value = false
  }
}

async function loadJobs(): Promise<void> {
  loadingJobs.value = true
  try {
    jobs.value = (await listAsyncJobs()) ?? []
  } catch (err: unknown) {
    ElMessage.error(errorText(err, '加载异步作业失败'))
  } finally {
    loadingJobs.value = false
  }
}

function openDiff(row: AuditLogItem): void {
  diffRow.value = row
  diffVisible.value = true
}

function formatJson(obj: unknown): string {
  if (obj === null || obj === undefined) return '（无前置快照）'
  if (typeof obj === 'object' && !Array.isArray(obj) && Object.keys(obj).length === 0) {
    return '（无前置快照）'
  }
  return JSON.stringify(obj, null, 2)
}

function exportLogs(): void {
  const blob = new Blob([JSON.stringify(logs.value, null, 2)], {
    type: 'application/json;charset=utf-8'
  })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `成本监审报表_操作审计日志_${new Date().toISOString().slice(0, 10)}.json`
  a.click()
  URL.revokeObjectURL(url)
  ElMessage.success(`已导出 ${logs.value.length} 条审计记录`)
}

onMounted(() => {
  void loadLogs()
  void loadJobs()
})
</script>

<style scoped>
.audit-tabs {
  border-radius: var(--rpt-radius-md);
}
.audit-search-input {
  width: 310px;
}
.audit-type-select {
  width: 190px;
}
.job-error-text {
  color: var(--rpt-status-exceed-text);
}
.badge-neutral {
  color: var(--rpt-text-secondary);
  background-color: var(--rpt-bg-subtle);
  border-color: var(--rpt-border-default);
}
.badge-neutral::before {
  background-color: var(--rpt-text-muted);
}
.diff-meta-bar {
  display: flex;
  flex-wrap: wrap;
  gap: var(--rpt-space-4);
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-secondary);
  margin-bottom: var(--rpt-space-3);
  padding: var(--rpt-space-2) var(--rpt-space-3);
  background: var(--rpt-bg-subtle);
  border: 1px solid var(--rpt-border-default);
  border-radius: var(--rpt-radius-sm);
}
.diff-col-title {
  font-weight: 600;
  font-size: var(--rpt-text-body);
  margin-bottom: 6px;
}
.diff-before-title {
  color: var(--rpt-status-exceed-text);
}
.diff-after-title {
  color: var(--rpt-status-normal-text);
}
.json-box {
  background: var(--rpt-bg-code-panel);
  color: var(--rpt-text-on-code);
  font-family: var(--rpt-font-mono);
  padding: var(--rpt-space-3);
  border-radius: var(--rpt-radius-md);
  font-size: var(--rpt-text-caption);
  line-height: var(--rpt-leading-body);
  max-height: 420px;
  overflow: auto;
  overscroll-behavior: contain;
  margin: 0;
}
</style>
