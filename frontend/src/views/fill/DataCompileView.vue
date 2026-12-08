<template>
  <div class="compile-layout">
    <!-- 左侧组织树（单选一家单位） -->
    <el-card shadow="never" class="org-tree-card">
      <template #header>
        <div style="display:flex;justify-content:space-between;align-items:center">
          <strong style="font-size:13px">编报单位（单选）</strong>
          <el-tag size="small" type="info">{{ session.manageableOrgs.length }} 家</el-tag>
        </div>
      </template>
      <el-tree
        ref="treeRef"
        :data="manageableTree"
        node-key="compId"
        :props="{ label: 'compName', children: 'children' }"
        default-expand-all
        highlight-current
        :expand-on-click-node="false"
        :current-node-key="selectedCompId"
        @node-click="onSelectOrg"
      >
        <template #default="{ data }">
          <div class="tree-node-row">
            <span>{{ data.compName }}</span>
            <el-tag v-if="data.compId !== session.org?.compId" size="small" type="info" effect="plain" style="margin-left:4px">下级</el-tag>
          </div>
        </template>
      </el-tree>
      <div class="tree-footer">
        <div>当前版本：<strong>{{ activeVersionName }}</strong></div>
        <div style="margin-top:4px;color:#64748b">点击单位切换其资料台账；进入具体资料后按模板配置控制是否支持多单位查看。</div>
      </div>
    </el-card>

    <!-- 右侧资料台账 -->
    <el-card shadow="never" class="compile-main-card">
      <div class="card-toolbar">
        <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap">
          <el-button size="small" type="success" :disabled="!selectedRows.length" @click="openBatchSubmit">
            批量上报所选 ({{ selectedRows.length }})
          </el-button>
          <el-button size="small" type="primary" plain :disabled="!selectedRows.length" @click="openBatchFetch">
            批量取数 ({{ selectedRows.length }})
          </el-button>
          <el-button size="small" type="primary" plain :disabled="!selectedRows.length" :loading="mergingExport" @click="exportMerged">
            合并导出正式版 ({{ selectedRows.length }})
          </el-button>
          <el-button size="small" :disabled="!selectedRows.length && !fillableItems.length" @click="openGroupPreview">
            调查表组合预览
          </el-button>
          <el-tag v-if="isDelegated" type="warning" size="small">
            当前正在代管/代填下级单位：{{ selectedOrgName }}
          </el-tag>
        </div>

        <div style="display:flex;gap:8px;align-items:center">
          <el-input v-model="searchKeyword" placeholder="搜索资料编码/名称" clearable size="small" style="width:210px" />
          <el-button size="small" @click="loadMaterials">刷新</el-button>
        </div>
      </div>

      <el-table v-loading="loadingList" :data="filteredItems" border stripe size="small" @selection-change="onSelectionChange">
        <el-table-column type="selection" width="42" :selectable="(row: any) => !row.queryOnly" />
        <el-table-column prop="labelName" label="目录" width="105" />
        <el-table-column prop="costMonitorId" label="表号" width="75" />
        <el-table-column label="资料名称" min-width="220">
          <template #default="{ row }">
            <el-button link :type="row.queryOnly ? 'success' : 'primary'" @click="openWorkspace(row)">{{ row.materialName }}</el-button>
            <el-tag v-if="row.queryOnly" size="small" type="success" effect="plain" style="margin-left:6px">查询表</el-tag>
            <el-tag v-if="row.delegatedFill" size="small" type="info" style="margin-left:6px">
              {{ row.queryOnly ? '下级单位' : '代填下级' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="数据块" width="94" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.queryOnly" size="small" type="success" effect="plain">
              {{ row.blockCount > 1 ? `${row.blockCount} 查询页` : '只读查询' }}
            </el-tag>
            <el-tag v-else size="small" :type="row.blockCount > 1 ? 'primary' : 'info'" effect="plain">
              {{ row.blockCount > 1 ? `${row.blockCount} 页签` : '单报表' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="办理状态" width="135">
          <template #default="{ row }">
            <el-tag v-if="row.queryOnly" type="success" effect="plain" size="small">只读查询</el-tag>
            <template v-else>
              <el-tag :type="nodeTagType(row.processNode)" size="small">{{ nodeLabel(row.processNode) }}</el-tag>
              <el-tag v-if="row.businessState === 'NO_BUSINESS'" type="info" size="small" style="margin-left:4px">无业务</el-tag>
            </template>
          </template>
        </el-table-column>
        <el-table-column label="取数资格 / 状态标识" min-width="210">
          <template #default="{ row }">
            <span v-if="row.queryOnly" style="color:#94a3b8">-</span>
            <template v-else>
              <el-tag :type="row.qualified ? 'success' : 'info'" size="small">{{ row.qualified ? '具备取数资格' : '未获资格' }}</el-tag>
              <el-tag v-if="row.effectiveFrozen" type="danger" size="small" style="margin-left:4px">已冻结</el-tag>
              <el-tag v-if="row.freezeOverride" type="warning" size="small" style="margin-left:4px">单表已重开</el-tag>
              <el-tag v-if="row.incomplete" type="danger" size="small" style="margin-left:4px">汇总不完整</el-tag>
              <el-tag v-if="row.dependencyStale" type="warning" size="small" style="margin-left:4px">待更新</el-tag>
            </template>
          </template>
        </el-table-column>
        <el-table-column label="提报次数" width="76" align="center">
          <template #default="{ row }">{{ row.queryOnly ? '-' : row.uploadNum }}</template>
        </el-table-column>
        <el-table-column label="操作" width="165" fixed="right">
          <template #default="{ row }">
            <template v-if="row.queryOnly">
              <el-button link type="success" size="small" @click="openWorkspace(row)">进入查询</el-button>
            </template>
            <template v-else>
              <el-button link type="primary" size="small" @click="openWorkspace(row)">打开填报</el-button>
              <el-button v-if="row.effectiveFrozen" link type="warning" size="small" @click="unfreezeSingle(row)">单表解冻</el-button>
              <el-button v-else link type="danger" size="small" @click="freezeSingle(row)">冻结</el-button>
              <el-button v-if="row.processNode === 'COMPLETED'" link type="warning" size="small" @click="reopenCompletedSingle(row)">重开</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>

  <!-- 批量上报弹窗 (F-02) -->
  <el-dialog v-model="batchSubmitVisible" title="批量整表上报确认" width="460px">
    <el-alert type="info" :closable="false" style="margin-bottom:12px"
      :title="`已勾选 ${selectedRows.length} 张资料；将按整表逐张原子提报，启用提报强校验的资料须校验通过。`" />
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
      <el-button type="success" :loading="batchRunning" @click="confirmBatchSubmit">确认批量上报</el-button>
    </template>
  </el-dialog>

  <!-- 批量取数弹窗 (F-02) -->
  <el-dialog v-model="batchFetchVisible" title="批量接口取数（按数据块选择取数方案）" width="660px">
    <el-alert type="warning" :closable="false" style="margin-bottom:10px"
      title="将按每张资料下各数据块所选方案逐块预检并原子写入，未配置方案的块将自动跳过。" />
    <el-table :data="batchFetchChoices" border size="small" max-height="360">
      <el-table-column prop="materialName" label="资料名称" min-width="160" />
      <el-table-column prop="blockName" label="数据块" width="130" />
      <el-table-column label="执行方案" width="220">
        <template #default="{ row }">
          <el-select v-model="row.planKey" size="small" style="width:100%">
            <el-option v-for="p in row.plans" :key="p.planKey" :label="p.planName" :value="p.planKey" />
            <el-option value="" :label="row.plans.length ? '跳过此块' : '未配置方案（跳过）'" />
          </el-select>
        </template>
      </el-table-column>
    </el-table>
    <template #footer>
      <el-button @click="batchFetchVisible = false">取消</el-button>
      <el-button type="primary" :loading="batchRunning" @click="confirmBatchFetch">确认执行批量取数</el-button>
    </template>
  </el-dialog>

  <!-- 批量执行结果弹窗 -->
  <el-dialog v-model="batchResultVisible" title="批量操作结果明细" width="640px">
    <el-table :data="batchResults" border size="small">
      <el-table-column prop="title" label="目标资料 / 数据块" min-width="200" />
      <el-table-column label="状态" width="80" align="center">
        <template #default="{ row }"><el-tag :type="row.success ? 'success' : 'danger'" size="small">{{ row.success ? '成功' : '失败' }}</el-tag></template>
      </el-table-column>
      <el-table-column prop="message" label="结果说明" min-width="200" />
    </el-table>
  </el-dialog>

  <!-- 调查表组合预览弹窗 (F-02) -->
  <el-dialog v-model="groupPreviewVisible" :title="`调查表组合预览 · ${groupPreviewData?.materialName || ''}`" width="90%" top="4vh">
    <div v-if="groupPreviewData">
      <div style="margin-bottom:10px;font-size:12px;color:#64748b">
        编报单位：<strong>{{ groupPreviewData.sourceCompName }}</strong> · 数据版本：<strong>{{ activeVersionName }}</strong> · 共 {{ groupPreviewData.template?.blocks?.length || 0 }} 个数据块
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
            :max-height="420"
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
import { useSessionStore } from '../../stores/session'
import DynamicReportTable from '../../components/DynamicReportTable.vue'

const router = useRouter()
const session = useSessionStore()
const selectedCompId = ref('')
const searchKeyword = ref('')
const items = ref<any[]>([])
const selectedRows = ref<any[]>([])
const mergingExport = ref(false)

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

const selectedOrgName = computed(() =>
  session.manageableOrgs.find((o: any) => o.compId === selectedCompId.value)?.compName || ''
)
const isDelegated = computed(() => !!selectedCompId.value && selectedCompId.value !== session.org?.compId)

const filteredItems = computed(() => {
  const kw = searchKeyword.value.trim().toLowerCase()
  if (!kw) return items.value
  return items.value.filter(
    (x) => String(x.materialName || '').toLowerCase().includes(kw) || String(x.costMonitorId || '').toLowerCase().includes(kw)
  )
})
const fillableItems = computed(() => filteredItems.value.filter((x) => !x.queryOnly))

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
      periodKey: 'TASK_PERIOD'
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
  router.push(`/materials/${row.relUnitGid}`)
}

async function freezeSingle(row: any) {
  if (!await confirmAction(`冻结「${row.materialName}」后将暂停本表填报和审批，是否继续？`, '冻结本表')) return
  await api.post(`/materials/${row.relUnitGid}/freeze`)
  ElMessage.success('已单表冻结（未改变当前审批节点与汇总资格）')
  await loadMaterials()
}
async function unfreezeSingle(row: any) {
  await api.post(`/materials/${row.relUnitGid}/unfreeze`)
  ElMessage.success('已单表解冻（恢复物理可操作状态）')
  await loadMaterials()
}
async function reopenCompletedSingle(row: any) {
  try {
    const { value: reason } = await ElMessageBox.prompt(
      `确定重开已办结资料「${row.sourceIndexName}（${row.compName}）」吗？重开后旧审批轮次立即作废并退回初始填报(DRAFT)，需重新走完审批。请输入重开原因：`,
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
      list.push({
        relUnitGid: r.relUnitGid,
        materialName: r.materialName,
        blockKey: b.blockKey,
        blockName: b.blockName,
        plans,
        planKey: plans[0]?.planKey || ''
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
        blockName: c.blockName,
        planKey: c.planKey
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
  groupPreviewData.value = (await api.get(`/materials/${target.relUnitGid}/all-blocks`)) as any
  groupPreviewVisible.value = true
}

function nodeLabel(n: string) {
  return ({
    DRAFT: '初始填报', MGMT_FILL: '管理填报(退回)', MGMT_AUDIT: '待管理审核', MGMT_REVIEW: '待管理复核',
    LEGAL_FILL: '法人填报', LEGAL_AUDIT: '待法人审核', LEGAL_REVIEW: '待法人复核', COMPLETED: '已办结'
  } as any)[n] || n
}
function nodeTagType(n: string) {
  if (n === 'COMPLETED') return 'success'
  if (n?.includes('AUDIT') || n?.includes('REVIEW')) return 'warning'
  if (n?.includes('FILL')) return 'primary'
  return 'info'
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
  grid-template-columns: 260px 1fr;
  gap: 14px;
  align-items: start;
}
.org-tree-card {
  min-height: 540px;
}
.tree-node-row {
  display: flex;
  align-items: center;
  font-size: 13px;
}
.tree-footer {
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px solid #e2e8f0;
  font-size: 12px;
  color: #334155;
  line-height: 1.5;
}
</style>
