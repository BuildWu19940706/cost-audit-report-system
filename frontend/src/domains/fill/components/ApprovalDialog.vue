<template>
  <el-dialog
    :model-value="visible"
    :title="dialogTitle"
    :width="mode === 'history' ? '780px' : '480px'"
    close-on-press-escape
    @update:model-value="emit('close')"
  >
    <template v-if="mode === 'submit'">
      <el-form label-width="105px" size="small">
        <el-form-item v-if="processNode === 'DRAFT'" label="首次提报口径">
          <el-radio-group v-model="submitBasis">
            <el-radio value="MANAGEMENT">管理口径 (管理审核→复核→法人)</el-radio>
            <el-radio value="LEGAL">法人口径 (法人审核→复核→办结)</el-radio>
          </el-radio-group>
        </el-form-item>
        <div v-else class="basis-note">
          当前将沿用既定口径（<strong>{{ reportBasisLabel(reportBasis) }}</strong>）提报整张资料全部数据块。
        </div>
      </el-form>
    </template>

    <template v-else-if="mode === 'reopen'">
      <el-alert
        type="warning"
        show-icon
        :closable="false"
        class="dialog-alert"
        title="确认重开后，当前已办结审批轮次与取数资格将立即作废，报表退回“初始填报（DRAFT）”重新走审批流程。"
      />
      <el-form label-width="85px" size="small">
        <el-form-item label="重开原因" required>
          <el-input
            v-model="reopenReason"
            type="textarea"
            :rows="3"
            placeholder="必填：请说明重开修改的业务原因"
          />
        </el-form-item>
      </el-form>
    </template>

    <template v-else>
      <el-table v-loading="loadingHistory" :data="historyList" border size="small" max-height="420">
        <el-table-column prop="roundNo" label="轮次" width="60" align="center">
          <template #default="{ row }"><span class="rpt-num-inline">{{ row.roundNo }}</span></template>
        </el-table-column>
        <el-table-column label="轮次状态" width="98" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="roundStateTagType(row.roundState)">
              {{ roundStateLabel(row.roundState) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="动作" width="98" align="center">
          <template #default="{ row }">
            <el-tag size="small" effect="plain" :type="actionTypeTagType(row.actionType)">
              {{ actionTypeLabel(row.actionType) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="原节点" width="120" align="center">
          <template #default="{ row }">{{ nodeLabel(row.fromNode) }}</template>
        </el-table-column>
        <el-table-column label="目标节点" width="120" align="center">
          <template #default="{ row }">{{ nodeLabel(row.toNode) }}</template>
        </el-table-column>
        <el-table-column prop="operator" label="办理人" width="95" show-overflow-tooltip />
        <el-table-column prop="reason" label="意见/说明" min-width="150" show-overflow-tooltip />
        <template #empty>
          <div class="rpt-empty">
            <p class="rpt-empty-title">暂无审批办理记录</p>
          </div>
        </template>
      </el-table>
    </template>

    <template #footer>
      <el-button @click="emit('close')">{{ mode === 'history' ? '关闭' : '取消' }}</el-button>
      <el-button
        v-if="mode === 'submit'"
        type="primary"
        :loading="submitting"
        @click="emit('submit', submitBasis)"
      >
        确认整表提报
      </el-button>
      <el-button
        v-if="mode === 'reopen'"
        type="warning"
        :loading="submitting"
        :disabled="!reopenReason.trim()"
        @click="emit('reopen', reopenReason.trim())"
      >
        确认重开并退回草稿
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { Gid } from '../../../shared/types'
import {
  actionTypeLabel,
  actionTypeTagType,
  nodeLabel,
  reportBasisLabel,
  roundStateLabel,
  roundStateTagType
} from '../../../shared/utils/labels'
import { getApprovalHistory } from '../api'
import { getErrorMessage } from '../composables/errorMessage'
import type { ApprovalHistoryItem } from '../types'

const props = defineProps<{
  visible: boolean
  mode: 'submit' | 'reopen' | 'history'
  relUnitGid: Gid
  processNode: string
  reportBasis?: string | null
  submitting: boolean
}>()

const emit = defineEmits<{
  close: []
  submit: [reportBasis: string]
  reopen: [reason: string]
}>()

const submitBasis = ref('MANAGEMENT')
const reopenReason = ref('')
const loadingHistory = ref(false)
const historyList = ref<ApprovalHistoryItem[]>([])

const dialogTitle = computed(() => {
  if (props.mode === 'submit') return '整表提报审批'
  if (props.mode === 'reopen') return '已办结单表重开（退回初始填报）'
  return '整表审批轮次与操作时间线'
})

async function loadHistory(): Promise<void> {
  if (props.mode !== 'history') return
  loadingHistory.value = true
  try {
    historyList.value = (await getApprovalHistory(props.relUnitGid)) ?? []
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '加载审批时间线失败'))
  } finally {
    loadingHistory.value = false
  }
}

onMounted(() => {
  void loadHistory()
})
</script>

<style scoped>
.dialog-alert {
  margin-bottom: var(--rpt-space-3);
}
.basis-note {
  font-size: var(--rpt-text-body);
  color: var(--rpt-text-secondary);
  line-height: var(--rpt-leading-body);
}
</style>
