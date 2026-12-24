<template>
  <el-dialog
    :model-value="visible"
    title="预置接口取数（拉取暂存 → 样例预检 → 原子提交）"
    width="780px"
    close-on-press-escape
    @update:model-value="emit('close')"
  >
    <el-alert
      v-if="lockedRoute"
      type="warning"
      show-icon
      :closable="false"
      class="dialog-alert"
      :title="`当前监审数据版本已绑定取数方案「${lockedRoute.profileName || ''}」，本数据块强制锁定取数规则「${ruleLabel}」，接口「${interfaceLabel}」。`"
    />
    <el-alert
      v-else
      type="info"
      show-icon
      :closable="false"
      class="dialog-alert"
      :title="`当前数据版本未绑定取数方案，按本数据块默认取数规则执行：「${ruleLabel}」。`"
    />

    <el-form label-width="110px" size="small">
      <el-form-item label="执行取数规则">
        <el-input :model-value="ruleLabel" readonly />
      </el-form-item>
      <el-form-item label="取数接口">
        <el-input :model-value="interfaceLabel" readonly />
      </el-form-item>
      <el-form-item label="模拟接口场景">
        <el-select v-model="mockScenario" style="width:100%">
          <el-option value="NORMAL" label="正常返回数据" />
          <el-option value="EMPTY_RESULT" label="成功返回零条（测试空集策略）" />
          <el-option value="MISSING_FIELD" label="缺少契约字段（测试失败保留原值）" />
          <el-option value="API_ERROR" label="接口超时/报错（测试不误当空集）" />
        </el-select>
      </el-form-item>
    </el-form>

    <div class="fetch-action-bar">
      <el-button
        type="primary"
        plain
        size="small"
        :loading="previewing"
        :disabled="!activePlan || ruleMissing || isPollingJob"
        @click="emit('preview', mockScenario)"
      >
        1. 拉取并预检预览
      </el-button>
      <el-button
        v-if="isPollingJob"
        size="small"
        type="warning"
        plain
        @click="emit('cancel-job')"
      >
        取消进度轮询
      </el-button>
    </div>

    <el-alert
      v-if="ruleMissing"
      type="error"
      show-icon
      :closable="false"
      class="dialog-alert"
      title="取数方案锁定的规则不在当前模板版本中，请先换版或调整取数方案后再取数。"
    />

    <div v-if="activeJob && jobStatus !== 'IDLE'" class="async-job-card">
      <JobProgressBar
        :state="jobState"
        :progress-pct="activeJob.progressPct"
        :processed-rows="activeJob.processedRows ?? null"
        :total-rows="activeJob.totalRows"
        :stage-message="jobStageMessage"
        :error-message="jobError || activeJob.errorMessage || null"
        :job-type="activeJob.jobType"
      />
    </div>

    <div v-if="previewResult">
      <el-descriptions :column="4" border size="small" class="dialog-alert">
        <el-descriptions-item label="接口返回">
          <span class="rpt-num-inline">{{ previewResult.sourceRowCount }} 条</span>
        </el-descriptions-item>
        <el-descriptions-item label="拟新增">
          <span class="rpt-num-inline">{{ previewResult.insertCount }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="拟更新">
          <span class="rpt-num-inline">{{ previewResult.updateCount }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="拟清/删">
          <span class="rpt-num-inline">
            {{ previewResult.clearFieldCount }} / {{ previewResult.deleteCount }}
          </span>
        </el-descriptions-item>
      </el-descriptions>

      <div v-if="previewResult.sampleRows?.length">
        <div class="sample-heading">映射结果样例预览（前 {{ previewResult.sampleRows.length }} 条）：</div>
        <el-table :data="previewResult.sampleRows" border size="small" max-height="240">
          <el-table-column
            v-for="col in previewResult.previewFields || []"
            :key="col"
            :prop="col"
            :label="col"
            min-width="110"
            show-overflow-tooltip
          />
        </el-table>
      </div>
    </div>

    <template #footer>
      <el-button @click="emit('close')">关闭</el-button>
      <el-button
        type="primary"
        :loading="committing"
        :disabled="!canCommitPreview"
        @click="emit('commit')"
      >
        2. 确认原子写入
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import type { AsyncJobState } from '../../../shared/types'
import JobProgressBar from '../../../shared/ui/JobProgressBar.vue'
import type { AsyncJobRecord, JobPollerStatus } from '../../job'
import type { BlockFetchPlan, FetchPreviewResponse, FillBlockSchema } from '../types'

const props = defineProps<{
  visible: boolean
  block: FillBlockSchema | null
  previewResult: FetchPreviewResponse | null
  previewing: boolean
  committing: boolean
  activeJob: AsyncJobRecord | null
  jobStatus: JobPollerStatus
  jobState: AsyncJobState
  jobError: string
  isPollingJob: boolean
}>()

const emit = defineEmits<{
  close: []
  preview: [mockScenario: string]
  commit: []
  'cancel-job': []
}>()

const mockScenario = ref('NORMAL')

const lockedRoute = computed(() => props.block?.lockedFetchRoute ?? null)

const activePlan = computed<BlockFetchPlan | null>(() => {
  const plans = props.block?.fetchPlans ?? []
  const lockedKey = lockedRoute.value?.planKey
  if (lockedKey) return plans.find((p) => p.planKey === lockedKey) ?? null
  return plans.find((p) => p.isDefault) ?? plans[0] ?? null
})

const ruleLabel = computed(() => {
  const plan = activePlan.value
  if (!plan) return '未配置取数规则'
  return `${plan.planName} (${plan.planKey})`
})

const interfaceLabel = computed(() => {
  const plan = activePlan.value
  if (!plan?.resourceCode) return '—'
  return `${plan.resourceName || plan.resourceCode} (${plan.resourceCode})`
})

const ruleMissing = computed(() => Boolean(lockedRoute.value) && !activePlan.value)

const canCommitPreview = computed(
  () =>
    Boolean(props.previewResult) &&
    props.previewResult?.status !== 'COMMITTED' &&
    props.previewResult?.status !== 'ASYNC' &&
    !props.isPollingJob
)

const jobStageMessage = computed(() => {
  if (props.jobStatus === 'CANCELLED') return props.jobError || '已取消进度轮询'
  if (props.jobStatus === 'COMPLETED') return '后台异步取数已完成'
  if (props.jobStatus === 'POLLING') return '明细超过 5,000 行，正在后台异步写入…'
  return props.activeJob?.stageMessage ?? null
})
</script>

<style scoped>
.dialog-alert {
  margin-bottom: var(--rpt-space-3);
}
.fetch-action-bar {
  display: flex;
  align-items: center;
  gap: var(--rpt-space-2);
  margin-bottom: var(--rpt-space-3);
}
.async-job-card {
  margin-bottom: var(--rpt-space-3);
  padding: var(--rpt-space-3);
  border-radius: var(--rpt-radius-md);
  background: var(--rpt-bg-subtle);
  border: 1px solid var(--rpt-border-default);
}
.sample-heading {
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-secondary);
  margin-bottom: 6px;
  font-weight: 600;
}
</style>
