<template>
  <el-card shadow="never">
    <div class="card-toolbar">
      <div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap">
        <el-radio-group v-model="viewMode" size="small">
          <el-radio-button value="PENDING">待审核 ({{ pendingCount }})</el-radio-button>
          <el-radio-button value="ALL">全部台账 ({{ allRows.length }})</el-radio-button>
        </el-radio-group>
        <el-input v-model="keyword" placeholder="搜索资料名称/单位" clearable size="small" style="width:210px" />
      </div>

      <div style="display:flex;gap:8px">
        <el-button size="small" type="success" :disabled="!selectedIds.length" @click="batchPass">
          批量通过 ({{ selectedIds.length }})
        </el-button>
        <el-button size="small" @click="loadList">刷新</el-button>
      </div>
    </div>

    <el-table v-loading="loadingList" :data="displayRows" border stripe size="small" @selection-change="onSelChange">
      <el-table-column type="selection" width="44" :selectable="(r: any) => isPendingNode(r.processNode)" />
      <el-table-column prop="materialName" label="资料名称" min-width="210" />
      <el-table-column prop="sourceCompName" label="编报单位" width="145" />
      <el-table-column label="模板/数据修订" width="120" align="center">
        <template #default="{ row }">V{{ row.versionNo }} / r{{ row.dataRev }}</template>
      </el-table-column>
      <el-table-column label="当前节点" width="125" align="center">
        <template #default="{ row }">
          <el-tag :type="isPendingNode(row.processNode) ? 'warning' : (row.processNode === 'COMPLETED' ? 'success' : 'info')" size="small">
            {{ nodeLabel(row.processNode) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="报送口径" width="105" align="center">
        <template #default="{ row }">{{ reportBasisLabel(row.reportBasis) }}</template>
      </el-table-column>
      <el-table-column label="取数资格" width="95" align="center">
        <template #default="{ row }">
          <el-tag :type="row.qualified ? 'success' : 'info'" size="small">{{ row.qualified ? '有效' : '未获得' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="250" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openInlineReview(row)">
            {{ isPendingNode(row.processNode) ? '弹窗直审' : '预览整表' }}
          </el-button>
          <el-button v-if="isPendingNode(row.processNode)" link type="success" size="small" @click="quickPass(row)">快速通过</el-button>
          <el-button link type="info" size="small" @click="openHistory(row)">轮次记录</el-button>
        </template>
      </el-table-column>
    </el-table>
  </el-card>

  <!-- 整表多页签弹窗直审 (A-01) -->
  <el-dialog
    v-model="reviewModalVisible"
    :title="`整表审核 · ${reviewData?.materialName || ''} (${reviewData?.sourceCompName || ''})`"
    width="92%"
    top="3vh"
  >
    <div v-if="reviewData">
      <el-descriptions :column="5" border size="small" style="margin-bottom:12px">
        <el-descriptions-item label="编报单位">{{ reviewData.sourceCompName }}</el-descriptions-item>
        <el-descriptions-item label="当前节点">
          <el-tag type="warning" size="small">{{ nodeLabel(reviewData.processNode) }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="报送口径">{{ reportBasisLabel(reviewData.reportBasis) }}</el-descriptions-item>
        <el-descriptions-item label="数据修订 / 绑定修订">r{{ reviewData.dataRev }} / r{{ reviewData.bindingRev }}</el-descriptions-item>
        <el-descriptions-item label="业务状态">
          {{ reviewData.businessState === 'NO_BUSINESS' ? '已声明无相关业务' : '正常有业务数据' }}
        </el-descriptions-item>
      </el-descriptions>

      <el-tabs type="border-card" style="margin-bottom:14px">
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
            :max-height="380"
          />
        </el-tab-pane>
      </el-tabs>

      <el-form v-if="isPendingNode(reviewData.processNode)" label-width="115px" size="small">
        <el-form-item label="审核/退回意见">
          <el-input
            v-model="reviewComment"
            type="textarea"
            :rows="2"
            placeholder="请填写审核意见（退回整表时必填，可说明需修改的数据块及字段）"
          />
        </el-form-item>
      </el-form>
    </div>

    <template #footer>
      <el-button @click="reviewModalVisible = false">关闭</el-button>
      <template v-if="reviewData && isPendingNode(reviewData.processNode)">
        <el-button type="danger" @click="submitModalReview('RETURN')">退回整表修改</el-button>
        <el-button type="success" @click="submitModalReview('PASS')">整表审核通过</el-button>
      </template>
    </template>
  </el-dialog>

  <!-- 轮次记录弹窗 -->
  <el-dialog v-model="failureVisible" title="批量审批失败明细" width="650px">
    <el-table :data="failedRows" border size="small">
      <el-table-column prop="costMonitorId" label="资料编码" width="110" />
      <el-table-column prop="materialName" label="资料名称" min-width="150" />
      <el-table-column prop="sourceCompName" label="编报单位" width="110" />
      <el-table-column prop="message" label="失败原因" min-width="180" />
    </el-table>
  </el-dialog>

  <el-dialog v-model="histVisible" title="整表审批轮次与动作事实" width="760px">
    <el-table :data="historyList" border size="small">
      <el-table-column prop="roundNo" label="轮次" width="55" align="center" />
      <el-table-column label="轮次状态" width="95" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="roundStateTagType(row.roundState)">{{ roundStateLabel(row.roundState) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="动作" width="95" align="center">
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
      <el-table-column prop="operator" label="办理人" width="95" />
      <el-table-column prop="reason" label="意见/原因" />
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
const viewMode = ref<'PENDING' | 'ALL'>('PENDING')
const keyword = ref('')
const selectedIds = ref<string[]>([])

function isPendingNode(node: string) {
  return ['MGMT_AUDIT', 'MGMT_REVIEW', 'LEGAL_AUDIT', 'LEGAL_REVIEW'].includes(node)
}

const pendingCount = computed(() => allRows.value.filter((r) => isPendingNode(r.processNode)).length)
const displayRows = computed(() => {
  const base = viewMode.value === 'PENDING' ? allRows.value.filter((r) => isPendingNode(r.processNode)) : allRows.value
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return base
  return base.filter(
    (r) => String(r.materialName || '').toLowerCase().includes(kw) || String(r.sourceCompName || '').toLowerCase().includes(kw)
  )
})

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
  if (!await confirmAction(`确认通过「${row.sourceCompName}」的「${row.materialName}」吗？`, '快速通过')) return
  await api.post(`/materials/${row.relUnitGid}/review`, {
    actionType: 'PASS',
    expectedNode: row.processNode,
    reason: '审核通过'
  })
  ElMessage.success('整表审核已通过')
  await loadList()
}

async function batchPass() {
  const ids = [...selectedIds.value]
  if (!ids.length || !await confirmAction(`确认通过所选的 ${ids.length} 份资料吗？`, '批量通过')) return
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
}

// 弹窗直审 (A-01)
const reviewModalVisible = ref(false)
const reviewData = ref<any>(null)
const reviewComment = ref('')

async function openInlineReview(row: any) {
  reviewComment.value = ''
  reviewData.value = (await api.get(`/materials/${row.relUnitGid}/all-blocks`)) as any
  reviewModalVisible.value = true
}

async function submitModalReview(actionType: 'PASS' | 'RETURN') {
  if (actionType === 'RETURN' && !reviewComment.value.trim()) {
    ElMessage.warning('退回整表时必须填写退回原因')
    return
  }
  await api.post(`/materials/${reviewData.value.relUnitGid}/review`, {
    actionType,
    expectedNode: reviewData.value.processNode,
    reason: reviewComment.value.trim() || '审核通过'
  })
  ElMessage.success(actionType === 'PASS' ? '整表审核已通过' : '整表已退回修改，旧轮次凭据已失效')
  reviewModalVisible.value = false
  await loadList()
}

const histVisible = ref(false)
const historyList = ref<any[]>([])
async function openHistory(row: any) {
  historyList.value = (await api.get(`/materials/${row.relUnitGid}/approval-history`)) as any
  histVisible.value = true
}

watch(() => [session.activeTaskGid, session.activeDataVersionGid, session.currentUsername, session.manageableOrgs], loadList, { immediate: true })
</script>
