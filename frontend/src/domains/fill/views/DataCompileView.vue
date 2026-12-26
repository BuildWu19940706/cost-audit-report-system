<template>
  <div class="compile-layout">
    <!-- 左侧组织树（单选一家单位，支持实时过滤） -->
    <el-card shadow="never" class="org-tree-card">
      <template #header>
        <div class="tree-card-header">
          <span class="rpt-section-title">编报单位（单选）</span>
          <el-tag size="small" type="info" effect="plain" class="rpt-num-inline">
            {{ authStore.manageableOrgs.length }} 家
          </el-tag>
        </div>
      </template>

      <el-input
        v-model="orgKeyword"
        placeholder="搜索单位名称/编码"
        aria-label="搜索编报单位"
        clearable
        size="small"
        class="org-search-input"
      />

      <div class="org-tree-scroll">
        <el-tree
          ref="treeRef"
          :data="manageableTree"
          node-key="compId"
          :props="{ label: 'compName', children: 'children' }"
          :filter-node-method="filterOrgNode"
          default-expand-all
          highlight-current
          :expand-on-click-node="false"
          :current-node-key="selectedCompId"
          @node-click="onSelectOrg"
        >
          <template #default="{ data }">
            <div class="tree-node-row">
              <span class="rpt-ellipsis">{{ data.compName }}</span>
              <el-tag
                v-if="data.compId !== authStore.org?.compId"
                size="small"
                type="info"
                effect="plain"
                class="sub-org-tag"
              >
                下级
              </el-tag>
            </div>
          </template>
        </el-tree>
      </div>

      <div class="tree-footer">
        <div>当前版本：<strong class="tree-footer-strong">{{ activeVersionName || '-' }}</strong></div>
        <div class="tree-footer-tip">
          点击单位切换其资料台账；进入具体资料后按模板配置控制是否支持多单位查看。
        </div>
      </div>
    </el-card>

    <!-- 右侧资料台账 -->
    <el-card shadow="never" class="compile-main-card">
      <div class="rpt-kpi-strip compile-kpi-strip" role="group" aria-label="资料办理状态快速筛选">
        <button
          type="button"
          class="rpt-kpi-item"
          :class="{ 'is-active': statusFilter === 'ALL' }"
          :aria-pressed="statusFilter === 'ALL'"
          @click="statusFilter = 'ALL'"
        >
          <span class="rpt-kpi-label">全部资料</span>
          <span class="rpt-kpi-value">{{ items.length }}</span>
        </button>
        <button
          type="button"
          class="rpt-kpi-item"
          :class="{ 'is-active': statusFilter === 'EDITING' }"
          :aria-pressed="statusFilter === 'EDITING'"
          @click="statusFilter = 'EDITING'"
        >
          <span class="rpt-kpi-label">待填报 / 退回</span>
          <span class="rpt-kpi-value">{{ editingCount }}</span>
        </button>
        <button
          type="button"
          class="rpt-kpi-item"
          :class="{ 'is-active': statusFilter === 'IN_AUDIT' }"
          :aria-pressed="statusFilter === 'IN_AUDIT'"
          @click="statusFilter = 'IN_AUDIT'"
        >
          <span class="rpt-kpi-label">审核流转中</span>
          <span class="rpt-kpi-value kpi-warning">{{ inAuditCount }}</span>
        </button>
        <button
          type="button"
          class="rpt-kpi-item"
          :class="{ 'is-active': statusFilter === 'COMPLETED' }"
          :aria-pressed="statusFilter === 'COMPLETED'"
          @click="statusFilter = 'COMPLETED'"
        >
          <span class="rpt-kpi-label">已办结</span>
          <span class="rpt-kpi-value kpi-approved">{{ completedCount }}</span>
        </button>
        <button
          type="button"
          class="rpt-kpi-item"
          :class="{ 'is-active': statusFilter === 'ALERT' }"
          :aria-pressed="statusFilter === 'ALERT'"
          @click="statusFilter = 'ALERT'"
        >
          <span class="rpt-kpi-label">冻结 / 待关注</span>
          <span class="rpt-kpi-value kpi-exceed">{{ alertCount }}</span>
        </button>
      </div>

      <div class="rpt-toolbar">
        <div class="rpt-toolbar-group">
          <el-input
            v-model="searchKeyword"
            placeholder="搜索表号或资料名称"
            aria-label="搜索表号或资料名称"
            clearable
            size="small"
            class="compile-search-input"
          />
          <el-select
            v-if="catalogOptions.length > 1"
            v-model="selectedCatalog"
            placeholder="全部目录"
            aria-label="按目录分组筛选"
            clearable
            size="small"
            class="catalog-select"
          >
            <el-option v-for="c in catalogOptions" :key="c" :label="c" :value="c" />
          </el-select>
          <el-button v-if="hasFilter" size="small" link type="info" @click="resetFilters">清空筛选</el-button>
          <span v-if="isDelegated" class="rpt-badge rpt-badge--warning">
            代管/代填下级：{{ selectedOrgName }}
          </span>
        </div>

        <div class="rpt-toolbar-group">
          <el-button
            size="small"
            :loading="previewingGroup"
            :disabled="!selectedRows.length && !fillableItems.length"
            @click="openGroupPreview"
          >
            调查表组合预览
          </el-button>
          <el-button size="small" :loading="loadingList" @click="loadMaterials">刷新</el-button>
        </div>
      </div>

      <div v-if="selectedRows.length" class="selection-action-bar" role="status" aria-live="polite">
        <span class="selection-summary">
          已勾选 <strong class="rpt-num-inline">{{ selectedRows.length }}</strong> 张可填报资料
        </span>
        <div class="rpt-toolbar-group">
          <el-button size="small" type="primary" @click="openBatchSubmit">
            批量上报所选 ({{ selectedRows.length }})
          </el-button>
          <el-button size="small" type="primary" plain @click="batchFetchVisible = true">
            批量取数 ({{ selectedRows.length }})
          </el-button>
          <el-button size="small" :loading="mergingExport" @click="exportMerged">
            合并导出正式版 ({{ selectedRows.length }})
          </el-button>
          <el-button size="small" link type="info" @click="clearSelection">取消勾选</el-button>
        </div>
      </div>

      <el-table
        ref="ledgerTableRef"
        v-loading="loadingList"
        :data="filteredItems"
        border
        stripe
        size="small"
        class="rpt-table--compact"
        :max-height="tableMaxHeight"
        @selection-change="onSelectionChange"
      >
        <el-table-column type="selection" width="42" :selectable="isRowSelectable" />
        <el-table-column prop="labelName" label="目录" width="110" show-overflow-tooltip />
        <el-table-column prop="costMonitorId" label="表号" width="84" show-overflow-tooltip>
          <template #default="{ row }"><span class="rpt-code">{{ row.costMonitorId }}</span></template>
        </el-table-column>
        <el-table-column label="资料名称" min-width="235" show-overflow-tooltip>
          <template #default="{ row }">
            <el-button
              link
              :type="row.queryOnly ? 'success' : 'primary'"
              class="material-link-btn"
              @click="openWorkspace(row)"
            >
              {{ row.materialName }}
            </el-button>
            <el-tag v-if="row.queryOnly" size="small" type="success" effect="plain" class="inline-tag">查询表</el-tag>
            <el-tag v-if="row.virtualDrilldown" size="small" type="warning" effect="plain" class="inline-tag">
              下级填报 · 穿透查看
            </el-tag>
            <el-tag
              v-if="row.delegatedFill && !row.virtualDrilldown"
              size="small"
              type="info"
              effect="plain"
              class="inline-tag"
            >
              {{ row.queryOnly ? '下级单位' : '代填下级' }}
            </el-tag>
            <!-- @feature fill-workspace @rule AT84 -->
            <el-tag v-if="isSplitPeriodMaterial(row)" size="small" type="warning" effect="plain" class="inline-tag">
              按周期分份
            </el-tag>
            <span
              v-if="isSplitPeriodMaterial(row) && row.periodCompleteness"
              class="rpt-muted inline-tag"
              :title="periodCompletenessHint(row)"
            >
              {{ periodCompletenessSummary(row) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="数据块" width="96" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.queryOnly" size="small" type="success" effect="plain">
              {{ (row.blockCount || 0) > 1 ? `${row.blockCount} 查询页` : '只读查询' }}
            </el-tag>
            <el-tag v-else size="small" :type="(row.blockCount || 0) > 1 ? 'primary' : 'info'" effect="plain">
              {{ (row.blockCount || 0) > 1 ? `${row.blockCount} 页签` : '单报表' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="办理状态" width="150">
          <template #default="{ row }">
            <span v-if="row.queryOnly" class="rpt-badge rpt-badge--normal">只读查询</span>
            <span v-else-if="row.virtualDrilldown" class="rpt-badge rpt-badge--warning">下级汇总穿透</span>
            <div v-else class="status-cell-group">
              <span class="rpt-badge" :class="nodeBadgeClass(row.processNode)">
                {{ nodeLabel(row.processNode) }}
              </span>
              <el-tag v-if="row.businessState === 'NO_BUSINESS'" type="info" effect="plain" size="small">
                无业务
              </el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="取数资格 / 状态提醒" min-width="220">
          <template #default="{ row }">
            <span v-if="row.queryOnly" class="rpt-muted">-</span>
            <div v-else-if="row.virtualDrilldown" class="status-cell-group">
              <span class="rpt-badge" :class="row.qualified ? 'rpt-badge--normal' : 'rpt-badge--warning'">
                {{ row.qualificationReason || `下级已审核 ${row.childQualifiedCount || 0}/${row.childTotalCount || 0} 家` }}
              </span>
            </div>
            <div v-else class="status-cell-group">
              <span class="rpt-badge" :class="row.qualified ? 'rpt-badge--normal' : 'badge-neutral'">
                {{ row.qualified ? '具备取数资格' : '未获资格' }}
              </span>
              <span v-if="row.effectiveFrozen" class="rpt-badge rpt-badge--exceed">已冻结</span>
              <span v-if="row.freezeOverride" class="rpt-badge rpt-badge--warning">单表已重开</span>
              <span v-if="row.incomplete" class="rpt-badge rpt-badge--exceed">汇总不完整</span>
              <span v-if="row.dependencyStale" class="rpt-badge rpt-badge--warning">待更新</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="提报次数" width="84" align="right">
          <template #default="{ row }">
            <span :class="row.queryOnly ? 'rpt-muted' : 'rpt-num'">
              {{ row.queryOnly ? '-' : (row.uploadNum ?? 0) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="175" fixed="right">
          <template #default="{ row }">
            <template v-if="row.queryOnly">
              <el-button link type="success" size="small" @click="openWorkspace(row)">进入查询</el-button>
            </template>
            <template v-else-if="row.virtualDrilldown">
              <el-button link type="warning" size="small" @click="openWorkspace(row)">穿透查看</el-button>
            </template>
            <template v-else>
              <el-button link type="primary" size="small" @click="openWorkspace(row)">打开填报</el-button>
              <el-button v-if="row.effectiveFrozen" link type="warning" size="small" @click="unfreezeSingle(row)">
                单表解冻
              </el-button>
              <el-button v-else link type="danger" size="small" @click="freezeSingle(row)">冻结</el-button>
              <el-button
                v-if="row.processNode === 'COMPLETED'"
                link
                type="warning"
                size="small"
                @click="reopenCompletedSingle(row)"
              >
                重开
              </el-button>
            </template>
          </template>
        </el-table-column>

        <template #empty>
          <div class="rpt-empty">
            <template v-if="hasFilter">
              <p class="rpt-empty-title">未找到符合条件的资料</p>
              <p class="rpt-empty-desc">
                当前筛选条件下暂无匹配台账，请调整关键词或清空筛选查看当前单位全部资料。
              </p>
              <div class="rpt-empty-actions">
                <el-button size="small" type="primary" plain @click="resetFilters">清空筛选</el-button>
              </div>
            </template>
            <template v-else>
              <p class="rpt-empty-title">当前单位暂无可编制资料</p>
              <p class="rpt-empty-desc">
                可切换左侧其他编报单位，或在「报送数据设置」中为当前单位绑定报表模板。
              </p>
            </template>
          </div>
        </template>
      </el-table>
    </el-card>
  </div>

  <!-- 批量上报弹窗 -->
  <el-dialog
    v-if="batchSubmitVisible"
    v-model="batchSubmitVisible"
    title="批量整表上报确认"
    width="480px"
    close-on-press-escape
  >
    <el-alert
      type="info"
      :closable="false"
      class="dialog-alert"
      :title="`已勾选 ${selectedRows.length} 张资料；将按整表逐张原子提报，启用提报强校验的资料须校验通过。`"
    />
    <el-form label-width="105px" size="small">
      <el-form-item label="首次提报口径">
        <el-radio-group v-model="batchSubmitBasis">
          <el-radio value="MANAGEMENT">管理口径</el-radio>
          <el-radio value="LEGAL">法人口径</el-radio>
        </el-radio-group>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="batchSubmitVisible = false">取消</el-button>
      <el-button type="primary" :loading="batchRunning" @click="confirmBatchSubmit">确认批量上报</el-button>
    </template>
  </el-dialog>

  <!-- 批量取数弹窗（T17：识别按周期分份 SPLIT 资料并必传 periodKey） -->
  <BatchFetchDialog
    v-if="batchFetchVisible"
    :visible="batchFetchVisible"
    :selected-rows="selectedRows"
    :running="batchRunning"
    @close="batchFetchVisible = false"
    @confirm="confirmBatchFetch"
  />

  <!-- 批量执行结果弹窗 -->
  <el-dialog
    v-if="batchResultVisible"
    v-model="batchResultVisible"
    title="批量操作结果明细"
    width="680px"
    close-on-press-escape
  >
    <el-table :data="batchResults" border size="small" max-height="380">
      <el-table-column prop="title" label="目标资料 / 数据块" min-width="200" show-overflow-tooltip />
      <el-table-column label="状态" width="110" align="center">
        <template #default="{ row }">
          <span
            class="rpt-badge"
            :class="
              !row.success
                ? 'rpt-badge--exceed'
                : row.status === 'ASYNC'
                  ? 'rpt-badge--warning'
                  : 'rpt-badge--normal'
            "
          >
            {{ !row.success ? '失败' : row.status === 'ASYNC' ? '异步作业' : '成功' }}
          </span>
        </template>
      </el-table-column>
      <el-table-column prop="message" label="结果说明" min-width="230" show-overflow-tooltip />
    </el-table>
  </el-dialog>

  <!-- 调查表组合预览弹窗（已升级使用纯受控 ReportGrid） -->
  <el-dialog
    v-if="groupPreviewVisible"
    v-model="groupPreviewVisible"
    :title="`调查表组合预览 · ${groupPreviewData?.materialName || ''}`"
    width="92%"
    top="4vh"
    close-on-press-escape
  >
    <div v-if="groupPreviewData">
      <div class="preview-meta-bar">
        编报单位：<strong>{{ groupPreviewData.sourceCompName }}</strong> · 数据版本：<strong>{{ activeVersionName }}</strong> · 共
        <span class="rpt-num-inline">{{ groupPreviewData.template?.blocks?.length || 0 }}</span> 个数据块
      </div>
      <el-tabs type="border-card">
        <el-tab-pane
          v-for="b in groupPreviewData.template?.blocks || []"
          :key="b.blockKey"
          :label="`${b.blockName} (${groupPreviewData.allBlocksData?.[b.blockKey]?.total || 0}行)`"
        >
          <ReportGrid
            :block="b"
            :rows="groupPreviewData.allBlocksData?.[b.blockKey]?.rows || []"
            :editable="false"
            :enums="metaStore.enums"
            max-height="calc(100vh - 300px)"
          />
        </el-tab-pane>
      </el-tabs>
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ReportGrid } from '../../../shared/report-grid'
import type { OrgNode } from '../../../shared/types'
import { confirmAction } from '../../../shared/utils/confirmAction'
import { nodeLabel } from '../../../shared/utils/labels'
import { useAuthStore } from '../../../stores/auth.store'
import { useContextStore } from '../../../stores/context.store'
import { useMetaStore } from '../../../stores/meta.store'
import {
  batchFetchMaterials,
  batchSubmitMaterials,
  exportMergedExcel,
  freezeMaterial,
  getAllBlocksPreview,
  listMaterials,
  reopenMaterial,
  unfreezeMaterial
} from '../api'
import BatchFetchDialog from '../components/BatchFetchDialog.vue'
import { getErrorMessage } from '../composables/errorMessage'
import {
  isSplitPeriodMaterial,
  type AllBlocksPreviewResponse,
  type BatchFetchPayload,
  type MaterialListItem
} from '../types'

interface OrgTreeNode extends OrgNode {
  children: OrgTreeNode[]
}

interface BatchResultDisplayItem {
  title: string
  success: boolean
  status?: string
  message: string
}

interface TreeInstanceLike {
  filter: (value: string) => void
}

interface TableInstanceLike {
  clearSelection: () => void
}

const router = useRouter()
const authStore = useAuthStore()
const contextStore = useContextStore()
const metaStore = useMetaStore()

const selectedCompId = ref('')
const orgKeyword = ref('')
const treeRef = ref<TreeInstanceLike | null>(null)
const ledgerTableRef = ref<TableInstanceLike | null>(null)
const searchKeyword = ref('')
const selectedCatalog = ref('')
const statusFilter = ref<'ALL' | 'EDITING' | 'IN_AUDIT' | 'COMPLETED' | 'ALERT'>('ALL')
const items = ref<MaterialListItem[]>([])
const selectedRows = ref<MaterialListItem[]>([])
const mergingExport = ref(false)
const previewingGroup = ref(false)
const loadingList = ref(false)
let ledgerRequest = 0

const activeVersionName = computed(() => {
  const v = contextStore.dataVersions.find(
    (x) => String(x.dataVersionGid) === contextStore.activeDataVersionGid
  )
  return v ? v.versionName : ''
})

const manageableTree = computed<OrgTreeNode[]>(() => {
  const list = authStore.manageableOrgs ?? []
  const map = new Map<string, OrgTreeNode>()
  for (const o of list) {
    map.set(o.compId, { ...o, children: [] })
  }
  const roots: OrgTreeNode[] = []
  for (const node of map.values()) {
    if (node.parentCompId && map.has(node.parentCompId)) {
      map.get(node.parentCompId)?.children.push(node)
    } else {
      roots.push(node)
    }
  }
  return roots
})

function filterOrgNode(value: string, data: Record<string, unknown>): boolean {
  if (!value) return true
  const kw = value.trim().toLowerCase()
  return (
    String(data.compName ?? '').toLowerCase().includes(kw) ||
    String(data.compCode ?? '').toLowerCase().includes(kw)
  )
}

watch(orgKeyword, (val) => {
  treeRef.value?.filter(val)
})

const selectedOrgName = computed(
  () => authStore.manageableOrgs.find((o) => o.compId === selectedCompId.value)?.compName || ''
)
const isDelegated = computed(
  () => Boolean(selectedCompId.value) && selectedCompId.value !== authStore.org?.compId
)

const catalogOptions = computed<string[]>(() =>
  Array.from(
    new Set(items.value.map((x) => x.labelName).filter((v): v is string => Boolean(v)))
  )
)

const editingCount = computed(
  () =>
    items.value.filter(
      (x) => !x.queryOnly && ['DRAFT', 'MGMT_FILL', 'LEGAL_FILL'].includes(x.processNode)
    ).length
)
const inAuditCount = computed(
  () =>
    items.value.filter(
      (x) =>
        !x.queryOnly &&
        (x.processNode?.includes('AUDIT') || x.processNode?.includes('REVIEW'))
    ).length
)
const completedCount = computed(
  () => items.value.filter((x) => !x.queryOnly && x.processNode === 'COMPLETED').length
)
const alertCount = computed(
  () =>
    items.value.filter(
      (x) => !x.queryOnly && (x.effectiveFrozen || x.incomplete || x.dependencyStale)
    ).length
)
const hasFilter = computed(() =>
  Boolean(searchKeyword.value.trim() || selectedCatalog.value || statusFilter.value !== 'ALL')
)

const filteredItems = computed<MaterialListItem[]>(() => {
  let list = items.value
  if (statusFilter.value === 'EDITING') {
    list = list.filter(
      (x) => !x.queryOnly && ['DRAFT', 'MGMT_FILL', 'LEGAL_FILL'].includes(x.processNode)
    )
  } else if (statusFilter.value === 'IN_AUDIT') {
    list = list.filter(
      (x) =>
        !x.queryOnly &&
        (x.processNode?.includes('AUDIT') || x.processNode?.includes('REVIEW'))
    )
  } else if (statusFilter.value === 'COMPLETED') {
    list = list.filter((x) => !x.queryOnly && x.processNode === 'COMPLETED')
  } else if (statusFilter.value === 'ALERT') {
    list = list.filter(
      (x) => !x.queryOnly && (x.effectiveFrozen || x.incomplete || x.dependencyStale)
    )
  }
  if (selectedCatalog.value) {
    list = list.filter((x) => x.labelName === selectedCatalog.value)
  }
  const kw = searchKeyword.value.trim().toLowerCase()
  if (!kw) return list
  return list.filter(
    (x) =>
      String(x.materialName || '').toLowerCase().includes(kw) ||
      String(x.costMonitorId || '').toLowerCase().includes(kw)
  )
})

const fillableItems = computed(() => filteredItems.value.filter((x) => !x.queryOnly))
const tableMaxHeight = computed(() => `calc(100vh - ${selectedRows.value.length ? 305 : 260}px)`)

function isRowSelectable(row: MaterialListItem): boolean {
  return !row.queryOnly && !row.virtualDrilldown
}

function resetFilters(): void {
  searchKeyword.value = ''
  selectedCatalog.value = ''
  statusFilter.value = 'ALL'
}

function clearSelection(): void {
  ledgerTableRef.value?.clearSelection()
  selectedRows.value = []
}

async function loadMaterials(): Promise<void> {
  const request = ++ledgerRequest
  loadingList.value = false
  selectedRows.value = []
  items.value = []
  if (!contextStore.activeTaskGid || !contextStore.activeDataVersionGid) return
  if (!selectedCompId.value && authStore.org?.compId) {
    selectedCompId.value = authStore.org.compId
  }
  if (!selectedCompId.value) return
  loadingList.value = true
  try {
    const res = await listMaterials({
      openWorkspace: true,
      taskGid: contextStore.activeTaskGid,
      dataVersionGid: contextStore.activeDataVersionGid,
      compIds: [selectedCompId.value]
    })
    if (request === ledgerRequest) items.value = res.items ?? []
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '加载资料台账失败'))
  } finally {
    if (request === ledgerRequest) loadingList.value = false
  }
}

function periodCompletenessSummary(row: MaterialListItem): string {
  const entries = Object.entries(row.periodCompleteness ?? {})
  if (!entries.length) return ''
  return entries
    .map(
      ([period, state]) =>
        `${String(period).replace('YEAR:', '')}:${state === 'COMPLETE' ? '完整' : state === 'INCOMPLETE' ? '不完整' : '无状态'}`
    )
    .join(' / ')
}

function periodCompletenessHint(row: MaterialListItem): string {
  return periodCompletenessSummary(row) || '各期间完成度'
}

function onSelectOrg(node: OrgTreeNode): void {
  selectedCompId.value = node.compId
  void loadMaterials()
}

function onSelectionChange(sel: MaterialListItem[]): void {
  selectedRows.value = sel
}

async function exportMerged(): Promise<void> {
  if (!selectedRows.value.length || mergingExport.value) return
  const fileName = `${selectedOrgName.value || '报表'}_正式报表合并导出.xlsx`
  mergingExport.value = true
  try {
    await exportMergedExcel(
      {
        relUnitGids: selectedRows.value.map((row) => row.relUnitGid),
        periodKey: selectedRows.value[0]?.defaultPeriodKey || 'TASK_PERIOD'
      },
      fileName
    )
    ElMessage.success('正式报表已合并导出')
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '合并导出失败'))
  } finally {
    mergingExport.value = false
  }
}

function openWorkspace(row: MaterialListItem): void {
  if (!row?.relUnitGid) return
  if (row.virtualDrilldown) {
    const query: Record<string, string> = {
      drilldown: '1',
      parentCompId: String(row.drilldownParentCompId || selectedCompId.value || '')
    }
    if (Array.isArray(row.childCompIds) && row.childCompIds.length) {
      query.compIds = row.childCompIds.join(',')
    }
    void router.push({ path: `/materials/${row.relUnitGid}`, query })
    return
  }
  void router.push(`/materials/${row.relUnitGid}`)
}

async function freezeSingle(row: MaterialListItem): Promise<void> {
  const ok = await confirmAction(
    `冻结「${row.materialName}」后将暂停本表填报和审批（不改变当前审批节点与汇总资格）。是否继续？`,
    `冻结「${row.materialName}」`,
    { type: 'warning', confirmText: '冻结本表', cancelText: '取消', danger: true }
  )
  if (!ok) return
  try {
    await freezeMaterial(row.relUnitGid)
    ElMessage.success('已单表冻结（未改变当前审批节点与汇总资格）')
    await loadMaterials()
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '冻结失败'))
  }
}

async function unfreezeSingle(row: MaterialListItem): Promise<void> {
  const ok = await confirmAction(
    `解除冻结「${row.materialName}」后，该表将恢复物理可操作状态。是否继续？`,
    `单表解冻「${row.materialName}」`,
    { type: 'info', confirmText: '确认解冻', cancelText: '取消' }
  )
  if (!ok) return
  try {
    await unfreezeMaterial(row.relUnitGid)
    ElMessage.success('已单表解冻（恢复物理可操作状态）')
    await loadMaterials()
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '解冻失败'))
  }
}

async function reopenCompletedSingle(row: MaterialListItem): Promise<void> {
  let reason = ''
  try {
    const promptRes = await ElMessageBox.prompt(
      `确定重开已办结资料「${row.materialName}（${row.sourceCompName || selectedOrgName.value}）」吗？重开后旧审批轮次立即作废并退回初始填报(DRAFT)，需重新走完审批。请输入重开原因：`,
      '已办结单表重开确认',
      {
        confirmButtonText: '确认重开',
        cancelButtonText: '取消',
        inputPlaceholder: '必填：例如 财务核算调整需补录数据',
        inputValidator: (v) => (v && v.trim().length > 0 ? true : '重开原因不能为空'),
        type: 'warning'
      }
    )
    reason = promptRes.value.trim()
  } catch {
    return
  }

  try {
    const res = await reopenMaterial(row.relUnitGid, reason)
    ElMessage.success(`已重开并重置至 ${nodeLabel(res.processNode)}`)
    await loadMaterials()
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '重开失败'))
  }
}

// 批量上报 / 批量取数 / 组合预览
const batchRunning = ref(false)
const batchSubmitVisible = ref(false)
const batchSubmitBasis = ref('MANAGEMENT')
const batchFetchVisible = ref(false)
const batchResultVisible = ref(false)
const batchResults = ref<BatchResultDisplayItem[]>([])

function openBatchSubmit(): void {
  batchSubmitBasis.value = 'MANAGEMENT'
  batchSubmitVisible.value = true
}

async function confirmBatchSubmit(): Promise<void> {
  batchRunning.value = true
  try {
    const nameById = new Map(selectedRows.value.map((r) => [String(r.relUnitGid), r.materialName]))
    const res = await batchSubmitMaterials({
      relUnitGids: selectedRows.value.map((r) => r.relUnitGid),
      reportBasis: batchSubmitBasis.value
    })
    batchResults.value = (res.results ?? []).map((x) => ({
      title: nameById.get(String(x.relUnitGid)) || String(x.relUnitGid),
      success: x.success,
      message: x.message
    }))
    batchSubmitVisible.value = false
    batchResultVisible.value = true
    await loadMaterials()
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '批量上报失败'))
  } finally {
    batchRunning.value = false
  }
}

async function confirmBatchFetch(payload: BatchFetchPayload): Promise<void> {
  batchRunning.value = true
  try {
    const res = await batchFetchMaterials(payload)
    batchResults.value = (res.results ?? []).map((x) => ({
      title: `${x.materialName} / ${x.blockName}`,
      success: x.success,
      status: x.status,
      message: x.asyncJobGid ? `${x.message}（作业号 ${x.asyncJobGid}）` : x.message
    }))
    batchFetchVisible.value = false
    batchResultVisible.value = true
    await loadMaterials()
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '批量取数失败'))
  } finally {
    batchRunning.value = false
  }
}

const groupPreviewVisible = ref(false)
const groupPreviewData = ref<AllBlocksPreviewResponse | null>(null)
async function openGroupPreview(): Promise<void> {
  const target = selectedRows.value[0] || fillableItems.value[0]
  if (!target) return
  previewingGroup.value = true
  try {
    groupPreviewData.value = await getAllBlocksPreview(target.relUnitGid)
    groupPreviewVisible.value = true
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '加载组合预览失败'))
  } finally {
    previewingGroup.value = false
  }
}

function nodeBadgeClass(n: string): string {
  if (n === 'COMPLETED') return 'rpt-badge--approved'
  if (n?.includes('AUDIT') || n?.includes('REVIEW')) return 'rpt-badge--warning'
  if (n?.includes('FILL')) return 'rpt-badge--add'
  return 'badge-neutral'
}

watch(
  () => [
    contextStore.activeTaskGid,
    contextStore.activeDataVersionGid,
    authStore.currentUsername,
    authStore.org?.compId
  ],
  () => {
    if (
      !selectedCompId.value ||
      !authStore.manageableOrgs.some((o) => o.compId === selectedCompId.value)
    ) {
      selectedCompId.value = authStore.org?.compId || ''
    }
    void loadMaterials()
  },
  { immediate: true }
)
</script>

<style scoped>
.compile-layout {
  display: grid;
  grid-template-columns: 260px minmax(0, 1fr);
  gap: var(--rpt-space-4);
  align-items: start;
}
.org-tree-card {
  min-height: calc(100vh - 88px);
  display: flex;
  flex-direction: column;
}
.org-tree-card :deep(.el-card__body) {
  padding: var(--rpt-space-3);
  display: flex;
  flex-direction: column;
  flex: 1;
}
.tree-card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.org-search-input {
  margin-bottom: var(--rpt-space-2);
}
.org-tree-scroll {
  flex: 1;
  max-height: calc(100vh - 280px);
  overflow-y: auto;
  overscroll-behavior: contain;
}
.tree-node-row {
  display: flex;
  align-items: center;
  min-width: 0;
  font-size: var(--rpt-text-body);
}
.sub-org-tag {
  margin-left: 6px;
  flex-shrink: 0;
}
.tree-footer {
  margin-top: var(--rpt-space-3);
  padding-top: var(--rpt-space-3);
  border-top: 1px solid var(--rpt-border-default);
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-secondary);
  line-height: var(--rpt-leading-body);
}
.tree-footer-strong {
  color: var(--rpt-text-primary);
}
.tree-footer-tip {
  margin-top: 4px;
  color: var(--rpt-text-muted);
}
.compile-main-card :deep(.el-card__body) {
  padding: var(--rpt-space-4);
}
.compile-kpi-strip {
  margin-bottom: var(--rpt-space-3);
}
.kpi-warning {
  color: var(--rpt-status-warning-text);
}
.kpi-approved {
  color: var(--rpt-status-approved-text);
}
.kpi-exceed {
  color: var(--rpt-status-exceed-text);
}
.compile-search-input {
  width: 220px;
}
.catalog-select {
  width: 145px;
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
.material-link-btn {
  font-weight: 500;
}
.inline-tag {
  margin-left: 6px;
}
.status-cell-group {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
}
.badge-neutral {
  color: var(--rpt-text-secondary);
  background-color: var(--rpt-bg-subtle);
  border-color: var(--rpt-border-default);
}
.badge-neutral::before {
  background-color: var(--rpt-text-muted);
}
.dialog-alert {
  margin-bottom: var(--rpt-space-3);
}
.preview-meta-bar {
  margin-bottom: var(--rpt-space-2);
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-secondary);
}
</style>
