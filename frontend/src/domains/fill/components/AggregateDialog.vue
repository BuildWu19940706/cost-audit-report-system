<template>
  <el-dialog
    :model-value="visible"
    title="跨单位汇总（采用当天生效组织树 · 禁止上下级混选）"
    width="720px"
    close-on-press-escape
    @update:model-value="emit('close')"
  >
    <el-form label-width="115px" size="small" class="dialog-alert">
      <el-form-item label="来源单位模式">
        <el-radio-group v-model="aggMode" @change="onAggModeChange">
          <el-radio value="DIRECT">直属下级逐级汇总</el-radio>
          <el-radio value="SPECIFIED">指定下级单位汇总</el-radio>
        </el-radio-group>
        <el-tag size="small" type="info" effect="plain" class="rpt-num-inline date-tag">
          组织关系日期：{{ candidatesInfo.effectiveDate || '-' }}
        </el-tag>
      </el-form-item>
    </el-form>

    <el-table
      v-loading="loadingCandidates"
      :data="candidatesInfo.candidates"
      border
      size="small"
      max-height="240"
      class="dialog-alert"
    >
      <el-table-column label="选" width="46" align="center">
        <template #default="{ row }">
          <el-checkbox
            :model-value="selectedCompIds.includes(row.compId)"
            :disabled="aggMode === 'DIRECT'"
            :aria-label="`选择候选下级单位 ${row.compName}`"
            @change="(checked) => toggleComp(row.compId, Boolean(checked))"
          />
        </template>
      </el-table-column>
      <el-table-column prop="compName" label="候选下级单位" min-width="155" show-overflow-tooltip />
      <el-table-column label="层级" width="88" align="center">
        <template #default="{ row }">{{ row.isDirectChild ? '直属下级' : '间接下级' }}</template>
      </el-table-column>
      <el-table-column label="实时取数资格" min-width="210">
        <template #default="{ row }">
          <span class="rpt-badge" :class="row.qualified ? 'rpt-badge--normal' : 'rpt-badge--warning'">
            {{ row.qualified ? '具备资格' : '暂不可用' }}
          </span>
          <span class="rpt-secondary reason-text">{{ row.reason }}</span>
        </template>
      </el-table-column>
    </el-table>

    <el-button
      type="primary"
      plain
      size="small"
      :loading="previewing"
      class="dialog-alert"
      @click="runPreview"
    >
      1. 汇总预检（校验组织树与资格）
    </el-button>

    <div v-if="preview">
      <el-alert
        :type="preview.allUnavailable ? 'error' : preview.complete ? 'success' : 'warning'"
        :closable="false"
        :title="preview.message"
      />
      <el-table
        v-if="previewRows.length"
        :data="previewRows"
        size="small"
        border
        max-height="200"
        class="rpt-agg-preview-rows"
      >
        <el-table-column prop="compName" label="单位" min-width="140" show-overflow-tooltip />
        <el-table-column prop="status" label="状态" min-width="140" show-overflow-tooltip />
      </el-table>
    </div>

    <template #footer>
      <el-button @click="emit('close')">关闭</el-button>
      <el-button
        type="primary"
        :loading="executing"
        :disabled="!writable || !preview || preview.allUnavailable"
        @click="runExecute"
      >
        {{ preview?.complete ? '2. 执行完整汇总' : '2. 先保存不完整草稿' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { Gid } from '../../../shared/types'
import { aggregatePreviewRows } from '../../../utils/aggregatePreview'
import { executeAggregate, getAggregateCandidates, previewAggregate } from '../api'
import { getErrorMessage } from '../composables/errorMessage'
import type { AggregateCandidatesResponse, AggregatePreviewResponse } from '../types'

const props = defineProps<{
  visible: boolean
  relUnitGid: Gid
  blockKey: string
  periodKey: string
  writable: boolean
}>()

const emit = defineEmits<{
  close: []
  executed: [complete: boolean]
}>()

const loadingCandidates = ref(false)
const previewing = ref(false)
const executing = ref(false)
const aggMode = ref<'DIRECT' | 'SPECIFIED'>('DIRECT')
const candidatesInfo = ref<AggregateCandidatesResponse>({
  effectiveDate: '',
  directChildrenIds: [],
  candidates: []
})
const selectedCompIds = ref<string[]>([])
const preview = ref<AggregatePreviewResponse | null>(null)
const previewRows = computed(() => aggregatePreviewRows(preview.value))

let previewSeq = 0

// @feature aggregate @rule H06 旧异步响应不得重新启用执行
function invalidatePreview(): void {
  previewSeq += 1
  preview.value = null
}

function onAggModeChange(): void {
  if (aggMode.value === 'DIRECT') {
    selectedCompIds.value = [...candidatesInfo.value.directChildrenIds]
  }
  invalidatePreview()
}

function toggleComp(compId: string, checked: boolean): void {
  if (checked && !selectedCompIds.value.includes(compId)) {
    selectedCompIds.value = [...selectedCompIds.value, compId]
  } else if (!checked) {
    selectedCompIds.value = selectedCompIds.value.filter((c) => c !== compId)
  }
  invalidatePreview()
}

async function loadCandidates(): Promise<void> {
  loadingCandidates.value = true
  try {
    const info = await getAggregateCandidates(props.relUnitGid, props.blockKey)
    candidatesInfo.value = {
      effectiveDate: info.effectiveDate ?? '',
      directChildrenIds: info.directChildrenIds ?? [],
      candidates: info.candidates ?? []
    }
    selectedCompIds.value = [...candidatesInfo.value.directChildrenIds]
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '加载汇总候选单位失败'))
  } finally {
    loadingCandidates.value = false
  }
}

async function runPreview(): Promise<void> {
  invalidatePreview()
  const seq = previewSeq
  previewing.value = true
  try {
    const res = await previewAggregate(props.relUnitGid, {
      blockKey: props.blockKey,
      periodKey: props.periodKey,
      selectedCompIds: selectedCompIds.value
    })
    if (seq !== previewSeq || !props.visible) return
    preview.value = res
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '汇总预检失败'))
  } finally {
    previewing.value = false
  }
}

async function runExecute(): Promise<void> {
  if (!props.writable || !preview.value || preview.value.allUnavailable) return
  executing.value = true
  try {
    const res = await executeAggregate(props.relUnitGid, {
      blockKey: props.blockKey,
      periodKey: props.periodKey,
      selectedCompIds: selectedCompIds.value,
      allowIncomplete: !preview.value.complete
    })
    ElMessage.success(res.complete ? '跨单位完整汇总已完成' : '已保存不完整汇总草稿')
    emit('executed', Boolean(res.complete))
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '跨单位汇总执行失败'))
  } finally {
    executing.value = false
  }
}

onMounted(() => {
  void loadCandidates()
})
</script>

<style scoped>
.dialog-alert {
  margin-bottom: var(--rpt-space-3);
}
.date-tag {
  margin-left: 12px;
}
.reason-text {
  margin-left: 6px;
}
.rpt-agg-preview-rows {
  margin-top: var(--rpt-space-2);
}
</style>
