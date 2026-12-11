<template>
  <div class="compile-layout">
    <!-- 左侧组织树（单选一家单位，支持实时过滤） -->
    <el-card shadow="never" class="org-tree-card">
      <template #header>
        <div class="tree-card-header">
          <span class="rpt-section-title">编报单位（单选）</span>
          <el-tag size="small" type="info" effect="plain" class="rpt-num-inline">{{ session.manageableOrgs.length }} 家</el-tag>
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
              <el-tag v-if="data.compId !== session.org?.compId" size="small" type="info" effect="plain" class="sub-org-tag">下级</el-tag>
            </div>
          </template>
        </el-tree>
      </div>

      <div class="tree-footer">
        <div>当前版本：<strong class="tree-footer-strong">{{ activeVersionName || '-' }}</strong></div>
        <div class="tree-footer-tip">点击单位切换其资料台账；进入具体资料后按模板配置控制是否支持多单位查看。</div>
      </div>
    </el-card>

    <!-- 右侧资料台账 -->
    <el-card shadow="never" class="compile-main-card">
      <!-- 紧凑状态 KPI 条（兼作一键筛选） -->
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

      <!-- 主筛选与操作栏 -->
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
          <el-button size="small" :loading="previewingGroup" :disabled="!selectedRows.length && !fillableItems.length" @click="openGroupPreview">
            调查表组合预览
          </el-button>
          <el-button size="small" :loading="loadingList" @click="loadMaterials">刷新</el-button>
        </div>
      </div>

      <!-- 勾选后的上下文批量操作条 -->
      <div v-if="selectedRows.length" class="selection-action-bar" role="status" aria-live="polite">
        <span class="selection-summary">
          已勾选 <strong class="rpt-num-inline">{{ selectedRows.length }}</strong> 张可填报资料
        </span>
        <div class="rpt-toolbar-group">
          <el-button size="small" type="primary" @click="openBatchSubmit">
            批量上报所选 ({{ selectedRows.length }})
          </el-button>
          <el-button size="small" type="primary" plain @click="openBatchFetch">
            批量取数 ({{ selectedRows.length }})
          </el-button>
          <el-button size="small" :loading="mergingExport" @click="exportMerged">
            合并导出正式版 ({{ selectedRows.length }})
          </el-button>
          <el-button size="small" link type="info" @click="clearSelection">取消勾选</el-button>
        </div>
      </div>

      <!-- 核心资料台账表（1920 弹性视口高度） -->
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
        <el-table-column type="selection" width="42" :selectable="(row: any) => !row.queryOnly && !row.virtualDrilldown" />
        <el-table-column prop="labelName" label="目录" width="110" show-overflow-tooltip />
        <el-table-column prop="costMonitorId" label="表号" width="84" show-overflow-tooltip>
          <template #default="{ row }"><span class="rpt-code">{{ row.costMonitorId }}</span></template>
        </el-table-column>
        <el-table-column label="资料名称" min-width="235" show-overflow-tooltip>
          <template #default="{ row }">
            <el-button link :type="row.queryOnly ? 'success' : 'primary'" class="material-link-btn" @click="openWorkspace(row)">
              {{ row.materialName }}
            </el-button>
            <el-tag v-if="row.queryOnly" size="small" type="success" effect="plain" class="inline-tag">查询表</el-tag>
            <el-tag v-if="row.virtualDrilldown" size="small" type="warning" effect="plain" class="inline-tag">下级填报 · 穿透查看</el-tag>
            <el-tag v-if="row.delegatedFill && !row.virtualDrilldown" size="small" type="info" effect="plain" class="inline-tag">
              {{ row.queryOnly ? '下级单位' : '代填下级' }}
            </el-tag>
            <!-- @feature fill-workspace @rule AT84 -->
            <el-tag v-if="row.isComAnn" size="small" type="warning" effect="plain" class="inline-tag">按周期分份</el-tag>
            <span v-if="row.isComAnn && row.periodCompleteness" class="rpt-muted inline-tag" :title="periodCompletenessHint(row)">
              {{ periodCompletenessSummary(row) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="数据块" width="96" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.queryOnly" size="small" type="success" effect="plain">
              {{ row.blockCount > 1 ? `${row.blockCount} 查询页` : '只读查询' }}
            </el-tag>
            <el-tag v-else size="small" :type="row.blockCount > 1 ? 'primary' : 'info'" effect="plain">
              {{ row.blockCount > 1 ? `${row.blockCount} 页签` : '单报表' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="办理状态" width="150">
          <template #default="{ row }">
            <span v-if="row.queryOnly" class="rpt-badge rpt-badge--normal">只读查询</span>
            <span v-else-if="row.virtualDrilldown" class="rpt-badge rpt-badge--warning">下级汇总穿透</span>
            <div v-else class="status-cell-group">
              <span class="rpt-badge" :class="nodeBadgeClass(row.processNode)">{{ nodeLabel(row.processNode) }}</span>
              <el-tag v-if="row.businessState === 'NO_BUSINESS'" type="info" effect="plain" size="small">无业务</el-tag>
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
            <span :class="row.queryOnly ? 'rpt-muted' : 'rpt-num'">{{ row.queryOnly ? '-' : row.uploadNum }}</span>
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
              <el-button v-if="row.effectiveFrozen" link type="warning" size="small" @click="unfreezeSingle(row)">单表解冻</el-button>
              <el-button v-else link type="danger" size="small" @click="freezeSingle(row)">冻结</el-button>
              <el-button v-if="row.processNode === 'COMPLETED'" link type="warning" size="small" @click="reopenCompletedSingle(row)">重开</el-button>
            </template>
          </template>
        </el-table-column>

        <template #empty>
          <div class="rpt-empty">
            <template v-if="hasFilter">
              <p class="rpt-empty-title">未找到符合条件的资料</p>
              <p class="rpt-empty-desc">当前筛选条件下暂无匹配台账，请调整关键词或清空筛选查看当前单位全部资料。</p>
              <div class="rpt-empty-actions">
                <el-button size="small" type="primary" plain @click="resetFilters">清空筛选</el-button>
              </div>
            </template>
            <template v-else>
              <p class="rpt-empty-title">当前单位暂无可编制资料</p>
              <p class="rpt-empty-desc">可切换左侧其他编报单位，或在「报送数据设置」中为当前单位绑定报表模板。</p>
            </template>
          </div>
        </template>
      </el-table>
    </el-card>
  </div>

  <!-- 批量上报弹窗 (F-02) -->
  <el-dialog v-model="batchSubmitVisible" title="批量整表上报确认" width="480px" close-on-press-escape>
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

  <!-- 批量取数弹窗 (F-02) -->
  <el-dialog v-model="batchFetchVisible" title="批量接口取数（按数据块选择取数方案）" width="680px" close-on-press-escape>
    <el-alert
      type="warning"
      :closable="false"
      class="dialog-alert"
      title="将按每张资料下各数据块默认规则（绑定取数方案时按方案锁定规则）逐块预检并原子写入，未配置取数规则的块将自动跳过。"
    />
    <el-table :data="batchFetchChoices" border size="small" max-height="360">
      <el-table-column prop="materialName" label="资料名称" min-width="165" show-overflow-tooltip />
      <el-table-column prop="blockName" label="数据块" width="135" show-overflow-tooltip />
      <el-table-column label="执行规则" min-width="230">
        <template #default>
          <span style="font-size:12px;color:var(--el-text-color-secondary)">
            默认规则（绑定方案时按方案锁定规则），接口由规则自带
          </span>
        </template>
      </el-table-column>
    </el-table>
    <template #footer>
      <el-button @click="batchFetchVisible = false">取消</el-button>
      <el-button type="primary" :loading="batchRunning" @click="confirmBatchFetch">确认执行批量取数</el-button>
    </template>
  </el-dialog>

  <!-- 批量执行结果弹窗 -->
  <el-dialog v-model="batchResultVisible" title="批量操作结果明细" width="660px" close-on-press-escape>
    <el-table :data="batchResults" border size="small" max-height="380">
      <el-table-column prop="title" label="目标资料 / 数据块" min-width="200" show-overflow-tooltip />
      <el-table-column label="状态" width="90" align="center">
        <template #default="{ row }">
          <span class="rpt-badge" :class="row.success ? 'rpt-badge--normal' : 'rpt-badge--exceed'">
            {{ row.success ? '成功' : '失败' }}
          </span>
        </template>
      </el-table-column>
      <el-table-column prop="message" label="结果说明" min-width="220" show-overflow-tooltip />
    </el-table>
  </el-dialog>

  <!-- 调查表组合预览弹窗 (F-02) -->
  <el-dialog v-model="groupPreviewVisible" :title="`调查表组合预览 · ${groupPreviewData?.materialName || ''}`" width="92%" top="4vh" close-on-press-escape>
    <div v-if="groupPreviewData">
      <div class="preview-meta-bar">
        编报单位：<strong>{{ groupPreviewData.sourceCompName }}</strong> · 数据版本：<strong>{{ activeVersionName }}</strong> · 共 <span class="rpt-num-inline">{{ groupPreviewData.template?.blocks?.length || 0 }}</span> 个数据块
      </div>
      <el-tabs type="border-card">
        <el-tab-pane
          v-for="b in groupPreviewData.template?.blocks || []"
          :key="b.blockKey"
          :label="`${b.blockName} (${groupPreviewData.allBlocksData?.[b.blockKey]?.total || 0}行)`"
        >
          <DynamicReportTable
            :block="b"
            :rows="groupPreviewData.allBlocksData?.[b.blockKey]?.rows || []"
            :editable="false"
            :enums="session.enums"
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
import { api } from '../../api/client'
import { confirmAction } from '../../utils/confirmAction'
import { nodeLabel } from '../../utils/labels'
import { useSessionStore } from '../../stores/session'
import DynamicReportTable from '../../components/DynamicReportTable.vue'

const router = useRouter()
const session = useSessionStore()
const selectedCompId = ref('')
const orgKeyword = ref('')
const treeRef = ref<any>(null)
const ledgerTableRef = ref<any>(null)
const searchKeyword = ref('')
const selectedCatalog = ref('')
const statusFilter = ref<'ALL' | 'EDITING' | 'IN_AUDIT' | 'COMPLETED' | 'ALERT'>('ALL')
const items = ref<any[]>([])
const selectedRows = ref<any[]>([])
const mergingExport = ref(false)
const previewingGroup = ref(false)

const activeVersionName = computed(() => {
  const v = session.dataVersions.find((x: any) => String(x.dataVersionGid) === session.activeDataVersionGid)
  return v ? v.versionName : ''
})

// 将当前用户可管辖的扁平单位构造成组织树
const manageableTree = computed(() => {
  const list = session.manageableOrgs || []
  const map = new Map<string, any>()
  for (const o of list) map.set(o.compId, { ...o, children: [] })
  const roots: any[] = []
  for (const node of map.values()) {
    if (node.parentCompId && map.has(node.parentCompId)) {
      map.get(node.parentCompId).children.push(node)
    } else {
      roots.push(node)
    }
  }
  return roots
})

function filterOrgNode(value: string, data: any) {
  if (!value) return true
  const kw = value.trim().toLowerCase()
  return String(data.compName || '').toLowerCase().includes(kw) || String(data.compCode || '').toLowerCase().includes(kw)
}

watch(orgKeyword, (val) => {
  treeRef.value?.filter(val)
})

const selectedOrgName = computed(() =>
  session.manageableOrgs.find((o: any) => o.compId === selectedCompId.value)?.compName || ''
)
const isDelegated = computed(() => !!selectedCompId.value && selectedCompId.value !== session.org?.compId)

const catalogOptions = computed(() =>
  Array.from(new Set(items.value.map((x) => x.labelName).filter(Boolean))) as string[]
)

const editingCount = computed(() =>
  items.value.filter((x) => !x.queryOnly && ['DRAFT', 'MGMT_FILL', 'LEGAL_FILL'].includes(x.processNode)).length
)
const inAuditCount = computed(() =>
  items.value.filter((x) => !x.queryOnly && (x.processNode?.includes('AUDIT') || x.processNode?.includes('REVIEW'))).length
)
const completedCount = computed(() =>
  items.value.filter((x) => !x.queryOnly && x.processNode === 'COMPLETED').length
)
const alertCount = computed(() =>
  items.value.filter((x) => !x.queryOnly && (x.effectiveFrozen || x.incomplete || x.dependencyStale)).length
)
const hasFilter = computed(() => Boolean(searchKeyword.value.trim() || selectedCatalog.value || statusFilter.value !== 'ALL'))

const filteredItems = computed(() => {
  let list = items.value
  if (statusFilter.value === 'EDITING') {
    list = list.filter((x) => !x.queryOnly && ['DRAFT', 'MGMT_FILL', 'LEGAL_FILL'].includes(x.processNode))
  } else if (statusFilter.value === 'IN_AUDIT') {
    list = list.filter((x) => !x.queryOnly && (x.processNode?.includes('AUDIT') || x.processNode?.includes('REVIEW')))
  } else if (statusFilter.value === 'COMPLETED') {
    list = list.filter((x) => !x.queryOnly && x.processNode === 'COMPLETED')
  } else if (statusFilter.value === 'ALERT') {
    list = list.filter((x) => !x.queryOnly && (x.effectiveFrozen || x.incomplete || x.dependencyStale))
  }
  if (selectedCatalog.value) {
    list = list.filter((x) => x.labelName === selectedCatalog.value)
  }
  const kw = searchKeyword.value.trim().toLowerCase()
  if (!kw) return list
  return list.filter(
    (x) => String(x.materialName || '').toLowerCase().includes(kw) || String(x.costMonitorId || '').toLowerCase().includes(kw)
  )
})
const fillableItems = computed(() => filteredItems.value.filter((x) => !x.queryOnly))

const tableMaxHeight = computed(() => `calc(100vh - ${selectedRows.value.length ? 305 : 260}px)`)

function resetFilters() {
  searchKeyword.value = ''
  selectedCatalog.value = ''
  statusFilter.value = 'ALL'
}

function clearSelection() {
  ledgerTableRef.value?.clearSelection()
  selectedRows.value = []
}

let ledgerRequest = 0
const loadingList = ref(false)
async function loadMaterials() {
  const request = ++ledgerRequest
  loadingList.value = false
  selectedRows.value = []
  items.value = []
  if (!session.activeTaskGid || !session.activeDataVersionGid) return
  if (!selectedCompId.value && session.org?.compId) {
    selectedCompId.value = session.org.compId
  }
  if (!selectedCompId.value) return
  const params = new URLSearchParams()
  params.append('taskGid', session.activeTaskGid)
  params.append('dataVersionGid', session.activeDataVersionGid)
  params.append('compIds', selectedCompId.value)
  loadingList.value = true
  try {
    const res: any = await api.get(`/materials?${params.toString()}`)
    if (request === ledgerRequest) items.value = res.items || []
  } finally {
    if (request === ledgerRequest) loadingList.value = false
  }
}

function periodCompletenessSummary(row: any) {
  const entries = Object.entries(row.periodCompleteness || {})
  if (!entries.length) return ''
  return entries.map(([period, state]) => `${String(period).replace('YEAR:', '')}:${state === 'COMPLETE' ? '完整' : state === 'INCOMPLETE' ? '不完整' : '无状态'}`).join(' / ')
}

function periodCompletenessHint(row: any) {
  return periodCompletenessSummary(row) || '各期间完成度'
}

function onSelectOrg(node: any) {
  selectedCompId.value = node.compId
  loadMaterials()
}

function onSelectionChange(sel: any[]) {
  selectedRows.value = sel
}

async function exportMerged() {
  if (!selectedRows.value.length || mergingExport.value) return
  const fileName = `${selectedOrgName.value || '报表'}_正式报表合并导出.xlsx`
  mergingExport.value = true
  try {
    const response = await api.post<Blob>('/materials/export-merged', {
      relUnitGids: selectedRows.value.map((row) => row.relUnitGid),
      periodKey: selectedRows.value[0]?.defaultPeriodKey || 'TASK_PERIOD'
    }, { responseType: 'blob' })
    const url = URL.createObjectURL(response.data)
    const link = document.createElement('a')
    link.href = url
    link.download = fileName
    link.click()
    URL.revokeObjectURL(url)
    ElMessage.success('正式报表已合并导出')
  } finally {
    mergingExport.value = false
  }
}

function openWorkspace(row: any) {
  if (!row?.relUnitGid) return
  if (row.virtualDrilldown) {
    const query: Record<string, string> = {
      drilldown: '1',
      parentCompId: String(row.drilldownParentCompId || selectedCompId.value || '')
    }
    if (Array.isArray(row.childCompIds) && row.childCompIds.length) {
      query.compIds = row.childCompIds.join(',')
    }
    router.push({
      path: `/materials/${row.relUnitGid}`,
      query
    })
    return
  }
  router.push(`/materials/${row.relUnitGid}`)
}

async function freezeSingle(row: any) {
  const ok = await confirmAction(
    `冻结「${row.materialName}」后将暂停本表填报和审批（不改变当前审批节点与汇总资格）。是否继续？`,
    `冻结「${row.materialName}」`,
    { type: 'warning', confirmText: '冻结本表', cancelText: '取消', danger: true }
  )
  if (!ok) return
  await api.post(`/materials/${row.relUnitGid}/freeze`)
  ElMessage.success('已单表冻结（未改变当前审批节点与汇总资格）')
  await loadMaterials()
}
async function unfreezeSingle(row: any) {
  const ok = await confirmAction(
    `解除冻结「${row.materialName}」后，该表将恢复物理可操作状态。是否继续？`,
    `单表解冻「${row.materialName}」`,
    { type: 'info', confirmText: '确认解冻', cancelText: '取消' }
  )
  if (!ok) return
  await api.post(`/materials/${row.relUnitGid}/unfreeze`)
  ElMessage.success('已单表解冻（恢复物理可操作状态）')
  await loadMaterials()
}
async function reopenCompletedSingle(row: any) {
  try {
    const { value: reason } = await ElMessageBox.prompt(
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
    const res: any = await api.post(`/materials/${row.relUnitGid}/reopen`, { reason: reason.trim() })
    ElMessage.success(`已重开并重置至 ${nodeLabel(res.processNode)}`)
    await loadMaterials()
  } catch {
    // 取消弹窗忽略
  }
}

// 批量上报 / 批量取数 / 组合预览
const batchRunning = ref(false)
const batchSubmitVisible = ref(false)
const batchSubmitBasis = ref('MANAGEMENT')
const batchFetchVisible = ref(false)
const batchFetchChoices = ref<any[]>([])
const batchResultVisible = ref(false)
const batchResults = ref<any[]>([])

function openBatchSubmit() {
  batchSubmitBasis.value = 'MANAGEMENT'
  batchSubmitVisible.value = true
}
async function confirmBatchSubmit() {
  batchRunning.value = true
  try {
    const nameById = new Map(selectedRows.value.map((r) => [String(r.relUnitGid), r.materialName]))
    const res: any = await api.post('/materials/batch-submit', {
      relUnitGids: selectedRows.value.map((r) => r.relUnitGid),
      reportBasis: batchSubmitBasis.value
    })
    batchResults.value = (res.results || []).map((x: any) => ({
      title: nameById.get(String(x.relUnitGid)) || String(x.relUnitGid),
      success: x.success,
      message: x.message
    }))
    batchSubmitVisible.value = false
    batchResultVisible.value = true
    await loadMaterials()
  } finally {
    batchRunning.value = false
  }
}

function openBatchFetch() {
  const list: any[] = []
  for (const r of selectedRows.value) {
    for (const b of r.blocks || []) {
      const plans = b.fetchPlans || []
      if (!plans.length) continue
      list.push({
        relUnitGid: r.relUnitGid,
        materialName: r.materialName,
        blockKey: b.blockKey,
        blockName: b.blockName
      })
    }
  }
  batchFetchChoices.value = list
  batchFetchVisible.value = true
}
async function confirmBatchFetch() {
  batchRunning.value = true
  try {
    const res: any = await api.post('/materials/batch-fetch', {
      items: batchFetchChoices.value.map((c) => ({
        relUnitGid: c.relUnitGid,
        materialName: c.materialName,
        blockKey: c.blockKey,
        blockName: c.blockName
      }))
    })
    batchResults.value = (res.results || []).map((x: any) => ({
      title: `${x.materialName} / ${x.blockName}`,
      success: x.success,
      message: x.message
    }))
    batchFetchVisible.value = false
    batchResultVisible.value = true
    await loadMaterials()
  } finally {
    batchRunning.value = false
  }
}

const groupPreviewVisible = ref(false)
const groupPreviewData = ref<any>(null)
async function openGroupPreview() {
  const target = selectedRows.value[0] || fillableItems.value[0]
  if (!target) return
  previewingGroup.value = true
  try {
    groupPreviewData.value = (await api.get(`/materials/${target.relUnitGid}/all-blocks`)) as any
    groupPreviewVisible.value = true
  } finally {
    previewingGroup.value = false
  }
}

function nodeBadgeClass(n: string) {
  if (n === 'COMPLETED') return 'rpt-badge--approved'
  if (n?.includes('AUDIT') || n?.includes('REVIEW')) return 'rpt-badge--warning'
  if (n?.includes('FILL')) return 'rpt-badge--add'
  return 'badge-neutral'
}

watch(() => [session.activeTaskGid, session.activeDataVersionGid, session.currentUsername, session.org?.compId], () => {
  if (!selectedCompId.value || !session.manageableOrgs.some((o: any) => o.compId === selectedCompId.value)) {
    selectedCompId.value = session.org?.compId || ''
  }
  loadMaterials()
}, { immediate: true })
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
