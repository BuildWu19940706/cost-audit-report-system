<template>
  <el-card shadow="never" class="approval-card">
    <!-- 紧凑审批状态 KPI 条（兼作视图切换） -->
    <div class="rpt-kpi-strip approval-kpi-strip" role="group" aria-label="审核状态快速切换">
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': viewMode === 'PENDING' }"
        :aria-pressed="viewMode === 'PENDING'"
        @click="viewMode = 'PENDING'"
      >
        <span class="rpt-kpi-label">待审核 / 复核</span>
        <span class="rpt-kpi-value kpi-warning">{{ pendingCount }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': viewMode === 'ALL' }"
        :aria-pressed="viewMode === 'ALL'"
        @click="viewMode = 'ALL'"
      >
        <span class="rpt-kpi-label">全部台账</span>
        <span class="rpt-kpi-value">{{ allRows.length }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': viewMode === 'COMPLETED' }"
        :aria-pressed="viewMode === 'COMPLETED'"
        @click="viewMode = 'COMPLETED'"
      >
        <span class="rpt-kpi-label">已办结</span>
        <span class="rpt-kpi-value kpi-approved">{{ completedCount }}</span>
      </button>
      <div class="rpt-kpi-item">
        <span class="rpt-kpi-label">具备取数资格</span>
        <span class="rpt-kpi-value kpi-normal">{{ qualifiedCount }}</span>
      </div>
    </div>

    <!-- 筛选与操作栏 -->
    <div class="rpt-toolbar">
      <div class="rpt-toolbar-group">
        <el-input
          v-model="keyword"
          placeholder="搜索资料名称或编报单位"
          aria-label="搜索资料名称或编报单位"
          clearable
          size="small"
          class="approval-search-input"
        />
        <el-select
          v-model="filterCompName"
          placeholder="全部编报单位"
          aria-label="按编报单位筛选"
          clearable
          filterable
          size="small"
          class="approval-filter-select"
        >
          <el-option v-for="org in compNameOptions" :key="org" :label="org" :value="org" />
        </el-select>
        <el-select
          v-model="filterBasis"
          placeholder="报送口径"
          aria-label="按报送口径筛选"
          clearable
          size="small"
          class="approval-basis-select"
        >
          <el-option label="管理口径" value="MANAGEMENT" />
          <el-option label="法人口径" value="LEGAL" />
        </el-select>
        <el-button v-if="hasExtraFilter" size="small" link type="info" @click="resetFilters">
          清空筛选
        </el-button>
        <span class="rpt-secondary">
          当前显示 <strong class="rpt-num-inline">{{ displayRows.length }}</strong> 条
        </span>
      </div>

      <div class="rpt-toolbar-group">
        <el-button size="small" :loading="loadingList" @click="loadList">刷新</el-button>
      </div>
    </div>

    <!-- 勾选后的上下文批量通过条 -->
    <div v-if="selectedIds.length" class="selection-action-bar" role="status" aria-live="polite">
      <span class="selection-summary">
        已勾选 <strong class="rpt-num-inline">{{ selectedIds.length }}</strong> 份待审资料
      </span>
      <div class="rpt-toolbar-group">
        <el-button size="small" type="primary" :loading="batchPassing" @click="batchPass">
          批量审核通过 ({{ selectedIds.length }})
        </el-button>
        <el-button size="small" link type="info" @click="clearSelection">取消勾选</el-button>
      </div>
    </div>

    <el-table
      ref="approvalTableRef"
      v-loading="loadingList"
      :data="displayRows"
      border
      stripe
      size="small"
      class="rpt-table--compact"
      :max-height="tableMaxHeight"
      @selection-change="onSelChange"
    >
      <el-table-column type="selection" width="44" :selectable="(r: any) => isPendingNode(r.processNode)" />
      <el-table-column prop="materialName" label="资料名称" min-width="240" show-overflow-tooltip>
        <template #default="{ row }"><span class="material-name-text">{{ row.materialName }}</span></template>
      </el-table-column>
      <el-table-column prop="sourceCompName" label="编报单位" width="165" show-overflow-tooltip />
      <el-table-column label="模板/数据修订" width="130" align="right">
        <template #default="{ row }">
          <span class="rpt-num">V{{ row.versionNo }} / r{{ row.dataRev }}</span>
        </template>
      </el-table-column>
      <el-table-column label="当前节点" width="135" align="center">
        <template #default="{ row }">
          <span class="rpt-badge" :class="nodeBadgeClass(row.processNode)">
            {{ nodeLabel(row.processNode) }}
          </span>
        </template>
      </el-table-column>
      <el-table-column label="报送口径" width="105" align="center">
        <template #default="{ row }">{{ reportBasisLabel(row.reportBasis) }}</template>
      </el-table-column>
      <el-table-column label="取数资格" width="110" align="center">
        <template #default="{ row }">
          <span class="rpt-badge" :class="row.qualified ? 'rpt-badge--normal' : 'badge-neutral'">
            {{ row.qualified ? '有效' : '未获得' }}
          </span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="225" fixed="right">
        <template #default="{ row }">
          <el-button
            link
            type="primary"
            size="small"
            :loading="openingReviewId === String(row.relUnitGid)"
            @click="openInlineReview(row)"
          >
            {{ isPendingNode(row.processNode) ? '弹窗直审' : '预览整表' }}
          </el-button>
          <el-button
            v-if="isPendingNode(row.processNode)"
            link
            type="success"
            size="small"
            :loading="quickPassingId === String(row.relUnitGid)"
            @click="quickPass(row)"
          >
            快速通过
          </el-button>
          <el-button
            link
            type="info"
            size="small"
            :loading="loadingHistId === String(row.relUnitGid)"
            @click="openHistory(row)"
          >
            轮次记录
          </el-button>
        </template>
      </el-table-column>

      <template #empty>
        <div class="rpt-empty">
          <template v-if="hasExtraFilter">
            <p class="rpt-empty-title">未找到匹配的审核记录</p>
            <p class="rpt-empty-desc">当前筛选条件下暂无资料，可清空筛选条件查看列表。</p>
            <div class="rpt-empty-actions">
              <el-button size="small" type="primary" plain @click="resetFilters">清空筛选</el-button>
            </div>
          </template>
          <template v-else-if="viewMode === 'PENDING'">
            <p class="rpt-empty-title">当前没有待审核的资料</p>
            <p class="rpt-empty-desc">所有待办已处理完毕；如需查阅历史记录，可切换至「全部台账」。</p>
            <div class="rpt-empty-actions">
              <el-button size="small" type="primary" plain @click="viewMode = 'ALL'">查看全部台账</el-button>
            </div>
          </template>
          <template v-else>
            <p class="rpt-empty-title">暂无审核台账记录</p>
          </template>
        </div>
      </template>
    </el-table>
  </el-card>

  <!-- 整表多页签弹窗直审 (A-01) -->
  <el-dialog
    v-model="reviewModalVisible"
    :title="`整表审核 · ${reviewData?.materialName || ''} (${reviewData?.sourceCompName || ''})`"
    width="92%"
    top="3vh"
    close-on-press-escape
  >
    <div v-if="reviewData">
      <el-descriptions :column="5" border size="small" class="dialog-section">
        <el-descriptions-item label="编报单位">
          <strong>{{ reviewData.sourceCompName }}</strong>
        </el-descriptions-item>
        <el-descriptions-item label="当前节点">
          <span class="rpt-badge" :class="nodeBadgeClass(reviewData.processNode)">
            {{ nodeLabel(reviewData.processNode) }}
          </span>
        </el-descriptions-item>
        <el-descriptions-item label="报送口径">{{ reportBasisLabel(reviewData.reportBasis) }}</el-descriptions-item>
        <el-descriptions-item label="数据修订 / 绑定修订">
          <span class="rpt-num-inline">r{{ reviewData.dataRev }} / r{{ reviewData.bindingRev }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="业务状态">
          {{ reviewData.businessState === 'NO_BUSINESS' ? '已声明无相关业务' : '正常有业务数据' }}
        </el-descriptions-item>
      </el-descriptions>

      <el-tabs type="border-card" class="dialog-section">
        <el-tab-pane
          v-for="b in reviewData.template?.blocks || []"
          :key="b.blockKey"
          :label="`${b.blockName} (${reviewData.allBlocksData?.[b.blockKey]?.total || 0}行)`"
        >
          <DynamicReportTable
            :block="b"
            :rows="reviewData.allBlocksData?.[b.blockKey]?.rows || []"
            :editable="false"
            :enums="session.enums"
            max-height="calc(100vh - 420px)"
          />
        </el-tab-pane>
      </el-tabs>

      <el-form v-if="isPendingNode(reviewData.processNode)" label-width="115px" size="small">
        <el-form-item label="审核/退回意见">
          <el-input
            v-model="reviewComment"
            type="textarea"
            :rows="2"
            placeholder="请填写审核意见（退回整表时必填，建议指明需修改的数据块与指标行）"
          />
        </el-form-item>
      </el-form>
    </div>

    <template #footer>
      <el-button @click="reviewModalVisible = false">关闭</el-button>
      <template v-if="reviewData && isPendingNode(reviewData.processNode)">
        <el-button type="danger" plain :loading="submittingReview" @click="submitModalReview('RETURN')">
          退回整表修改
        </el-button>
        <el-button type="primary" :loading="submittingReview" @click="submitModalReview('PASS')">
          整表审核通过
        </el-button>
      </template>
    </template>
  </el-dialog>

  <!-- 批量审批失败明细弹窗 -->
  <el-dialog v-model="failureVisible" title="批量审批失败明细" width="680px" close-on-press-escape>
    <el-table :data="failedRows" border size="small" max-height="360">
      <el-table-column prop="costMonitorId" label="资料编码" width="110">
        <template #default="{ row }"><span class="rpt-code">{{ row.costMonitorId }}</span></template>
      </el-table-column>
      <el-table-column prop="materialName" label="资料名称" min-width="160" show-overflow-tooltip />
      <el-table-column prop="sourceCompName" label="编报单位" width="120" show-overflow-tooltip />
      <el-table-column prop="message" label="失败原因" min-width="200" />
    </el-table>
  </el-dialog>

  <!-- 轮次记录弹窗 -->
  <el-dialog v-model="histVisible" :title="historyModalTitle" width="780px" close-on-press-escape>
    <el-table :data="historyList" border size="small" max-height="420">
      <el-table-column prop="roundNo" label="轮次" width="60" align="center">
        <template #default="{ row }"><span class="rpt-num-inline">{{ row.roundNo }}</span></template>
      </el-table-column>
      <el-table-column label="轮次状态" width="98" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="roundStateTagType(row.roundState)">{{ roundStateLabel(row.roundState) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="动作" width="98" align="center">
        <template #default="{ row }">
          <el-tag size="small" effect="plain" :type="actionTypeTagType(row.actionType)">{{ actionTypeLabel(row.actionType) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="原节点" width="120" align="center">
        <template #default="{ row }">{{ nodeLabel(row.fromNode) }}</template>
      </el-table-column>
      <el-table-column label="目标节点" width="120" align="center">
        <template #default="{ row }">{{ nodeLabel(row.toNode) }}</template>
      </el-table-column>
      <el-table-column prop="operator" label="办理人" width="95" show-overflow-tooltip />
      <el-table-column prop="reason" label="意见/原因" min-width="150" show-overflow-tooltip />
      <template #empty>
        <div class="rpt-empty">
          <p class="rpt-empty-title">暂无审批轮次记录</p>
        </div>
      </template>
    </el-table>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../../api/client'
import { confirmAction } from '../../utils/confirmAction'
import {
  actionTypeLabel,
  actionTypeTagType,
  nodeLabel,
  reportBasisLabel,
  roundStateLabel,
  roundStateTagType
} from '../../utils/labels'
import { useSessionStore } from '../../stores/session'
import DynamicReportTable from '../../components/DynamicReportTable.vue'

const session = useSessionStore()
const allRows = ref<any[]>([])
const viewMode = ref<'PENDING' | 'ALL' | 'COMPLETED'>('PENDING')
const keyword = ref('')
const filterCompName = ref('')
const filterBasis = ref('')
const selectedIds = ref<string[]>([])
const approvalTableRef = ref<any>(null)
const batchPassing = ref(false)
const openingReviewId = ref('')
const quickPassingId = ref('')
const loadingHistId = ref('')
const submittingReview = ref(false)

function isPendingNode(node: string) {
  return ['MGMT_AUDIT', 'MGMT_REVIEW', 'LEGAL_AUDIT', 'LEGAL_REVIEW'].includes(node)
}

function nodeBadgeClass(node: string) {
  if (node === 'COMPLETED') return 'rpt-badge--approved'
  if (isPendingNode(node)) return 'rpt-badge--warning'
  if (node?.includes('FILL')) return 'rpt-badge--add'
  return 'badge-neutral'
}

const pendingCount = computed(() => allRows.value.filter((r) => isPendingNode(r.processNode)).length)
const completedCount = computed(() => allRows.value.filter((r) => r.processNode === 'COMPLETED').length)
const qualifiedCount = computed(() => allRows.value.filter((r) => r.qualified).length)
const compNameOptions = computed(() =>
  Array.from(new Set(allRows.value.map((r) => r.sourceCompName).filter(Boolean))) as string[]
)
const hasExtraFilter = computed(() => Boolean(keyword.value.trim() || filterCompName.value || filterBasis.value))

const displayRows = computed(() => {
  let base = allRows.value
  if (viewMode.value === 'PENDING') base = base.filter((r) => isPendingNode(r.processNode))
  else if (viewMode.value === 'COMPLETED') base = base.filter((r) => r.processNode === 'COMPLETED')
  if (filterCompName.value) base = base.filter((r) => r.sourceCompName === filterCompName.value)
  if (filterBasis.value) base = base.filter((r) => r.reportBasis === filterBasis.value)
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return base
  return base.filter(
    (r) => String(r.materialName || '').toLowerCase().includes(kw) || String(r.sourceCompName || '').toLowerCase().includes(kw)
  )
})

const tableMaxHeight = computed(() => `calc(100vh - ${selectedIds.value.length ? 305 : 260}px)`)

function resetFilters() {
  keyword.value = ''
  filterCompName.value = ''
  filterBasis.value = ''
}

function clearSelection() {
  approvalTableRef.value?.clearSelection()
  selectedIds.value = []
}

let listRequest = 0
const loadingList = ref(false)
const failureVisible = ref(false)
const failedRows = ref<any[]>([])
async function loadList() {
  const request = ++listRequest
  if (!session.manageableOrgs.length) {
    loadingList.value = false
    allRows.value = []
    return
  }
  const params = new URLSearchParams()
  params.append('taskGid', session.activeTaskGid)
  params.append('dataVersionGid', session.activeDataVersionGid)
  params.append('excludeQuery', 'true')
  session.manageableOrgs.forEach((o: any) => params.append('compIds', o.compId))
  loadingList.value = true
  try {
    const res: any = await api.get(`/materials?${params.toString()}`)
    if (request === listRequest) allRows.value = (res.items || []).filter((r: any) => !r.queryOnly)
  } finally {
    if (request === listRequest) loadingList.value = false
  }
}

function onSelChange(sel: any[]) {
  selectedIds.value = sel.map((s) => String(s.relUnitGid))
}

async function quickPass(row: any) {
  const ok = await confirmAction(
    `确认审核通过「${row.sourceCompName}」的「${row.materialName}」吗？通过后将流转至下一节点或办结。`,
    '整表审核通过确认',
    { type: 'info', confirmText: '审核通过', cancelText: '取消' }
  )
  if (!ok) return
  quickPassingId.value = String(row.relUnitGid)
  try {
    await api.post(`/materials/${row.relUnitGid}/review`, {
      actionType: 'PASS',
      expectedNode: row.processNode,
      reason: '审核通过'
    })
    ElMessage.success('整表审核已通过')
    await loadList()
  } finally {
    quickPassingId.value = ''
  }
}

async function batchPass() {
  const ids = [...selectedIds.value]
  if (!ids.length) return
  const ok = await confirmAction(
    `确认批量审核通过所选的 ${ids.length} 份资料吗？不符合条件或并发变更的资料将在结果清单中列出失败原因。`,
    `批量审核通过 (${ids.length} 份)`,
    { type: 'info', confirmText: `通过 ${ids.length} 份`, cancelText: '取消' }
  )
  if (!ok) return
  batchPassing.value = true
  try {
    const materials = new Map(allRows.value.map(row => [String(row.relUnitGid), row]))
    const res: any = await api.post('/materials/batch-review', {
      relUnitGids: ids,
      actionType: 'PASS',
      reason: '批量审核通过'
    })
    failedRows.value = (res.failed || []).map((failure: any) => {
      const row = materials.get(String(failure.relUnitGid))
      return { ...row, costMonitorId: row?.costMonitorId || failure.relUnitGid, message: failure.message }
    })
    failureVisible.value = failedRows.value.length > 0
    ElMessage({
      type: failureVisible.value ? 'warning' : 'success',
      message: `批量办理完成：成功 ${res.succeeded.length} 份，失败 ${failedRows.value.length} 份`
    })
    await loadList()
  } finally {
    batchPassing.value = false
  }
}

// 弹窗直审 (A-01)
const reviewModalVisible = ref(false)
const reviewData = ref<any>(null)
const reviewComment = ref('')

async function openInlineReview(row: any) {
  openingReviewId.value = String(row.relUnitGid)
  try {
    reviewComment.value = ''
    reviewData.value = (await api.get(`/materials/${row.relUnitGid}/all-blocks`)) as any
    reviewModalVisible.value = true
  } finally {
    openingReviewId.value = ''
  }
}

async function submitModalReview(actionType: 'PASS' | 'RETURN') {
  if (actionType === 'RETURN' && !reviewComment.value.trim()) {
    ElMessage.warning('退回整表时必须填写退回原因，以便编报单位定位修改')
    return
  }
  if (actionType === 'RETURN') {
    const ok = await confirmAction(
      `确定将「${reviewData.value.sourceCompName}」的「${reviewData.value.materialName}」退回修改吗？退回后当前审批轮次凭据将立即失效，需编报单位修改后重新提报。`,
      '退回整表修改确认',
      { type: 'warning', confirmText: '确认退回修改', cancelText: '取消', danger: true }
    )
    if (!ok) return
  }
  submittingReview.value = true
  try {
    await api.post(`/materials/${reviewData.value.relUnitGid}/review`, {
      actionType,
      expectedNode: reviewData.value.processNode,
      reason: reviewComment.value.trim() || '审核通过'
    })
    ElMessage.success(actionType === 'PASS' ? '整表审核已通过' : '整表已退回修改，旧轮次凭据已失效')
    reviewModalVisible.value = false
    await loadList()
  } finally {
    submittingReview.value = false
  }
}

const histVisible = ref(false)
const historyList = ref<any[]>([])
const historyTarget = ref<any>(null)
const historyModalTitle = computed(() =>
  historyTarget.value
    ? `审批轮次记录 · ${historyTarget.value.materialName} (${historyTarget.value.sourceCompName})`
    : '整表审批轮次与动作事实'
)
async function openHistory(row: any) {
  loadingHistId.value = String(row.relUnitGid)
  try {
    historyTarget.value = row
    historyList.value = (await api.get(`/materials/${row.relUnitGid}/approval-history`)) as any
    histVisible.value = true
  } finally {
    loadingHistId.value = ''
  }
}

watch(() => [session.activeTaskGid, session.activeDataVersionGid, session.currentUsername, session.manageableOrgs], loadList, { immediate: true })
</script>

<style scoped>
.approval-card :deep(.el-card__body) {
  padding: var(--rpt-space-4);
}
.approval-kpi-strip {
  margin-bottom: var(--rpt-space-3);
}
.kpi-warning {
  color: var(--rpt-status-warning-text);
}
.kpi-approved {
  color: var(--rpt-status-approved-text);
}
.kpi-normal {
  color: var(--rpt-status-normal-text);
}
.approval-search-input {
  width: 225px;
}
.approval-filter-select {
  width: 175px;
}
.approval-basis-select {
  width: 120px;
}
.selection-action-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--rpt-space-3);
  padding: 6px var(--rpt-space-3);
  margin-bottom: var(--rpt-space-3);
  background: var(--rpt-accent-soft);
  border: 1px solid var(--rpt-accent-border);
  border-radius: var(--rpt-radius-md);
}
.selection-summary {
  font-size: var(--rpt-text-body);
  color: var(--rpt-text-primary);
}
.material-name-text {
  font-weight: 500;
  color: var(--rpt-text-primary);
}
.badge-neutral {
  color: var(--rpt-text-secondary);
  background-color: var(--rpt-bg-subtle);
  border-color: var(--rpt-border-default);
}
.badge-neutral::before {
  background-color: var(--rpt-text-muted);
}
.dialog-section {
  margin-bottom: var(--rpt-space-3);
}
</style>
