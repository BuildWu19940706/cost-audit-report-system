<template>
  <div class="rpt-job-progress">
    <div class="rpt-job-progress__header">
      <div class="rpt-job-progress__title">
        <StatusBadge kind="job" :value="state" />
        <span v-if="resolvedJobType" class="rpt-job-progress__type">{{ resolvedJobType }}</span>
      </div>
      <span v-if="rowCounterText" class="rpt-job-progress__counter">{{ rowCounterText }}</span>
    </div>

    <el-progress
      :percentage="clampedPercentage"
      :status="progressStatus"
      :stroke-width="strokeWidth"
      :striped="state === 'RUNNING'"
      :striped-flow="state === 'RUNNING'"
    />

    <div v-if="errorMessage && state === 'FAILED'" class="rpt-job-progress__error">
      {{ errorMessage }}
    </div>
    <div v-else-if="stageMessage" class="rpt-job-progress__stage">
      {{ stageMessage }}
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { AsyncJobState } from '../types'
import { jobTypeLabel } from '../utils/labels'
import StatusBadge from './StatusBadge.vue'

const props = withDefaults(
  defineProps<{
    state: AsyncJobState | string
    progressPct: number
    processedRows?: number | null
    totalRows?: number | null
    stageMessage?: string | null
    errorMessage?: string | null
    jobType?: string | null
    strokeWidth?: number
  }>(),
  {
    processedRows: null,
    totalRows: null,
    stageMessage: null,
    errorMessage: null,
    jobType: null,
    strokeWidth: 8
  }
)

const clampedPercentage = computed<number>(() => {
  if (!Number.isFinite(props.progressPct)) return 0
  if (props.progressPct < 0) return 0
  if (props.progressPct > 100) return 100
  return Math.round(props.progressPct)
})

const progressStatus = computed<'success' | 'exception' | ''>(() => {
  if (props.state === 'COMPLETED') return 'success'
  if (props.state === 'FAILED') return 'exception'
  return ''
})

const resolvedJobType = computed<string>(() => {
  if (!props.jobType) return ''
  return jobTypeLabel(props.jobType)
})

const rowCounterText = computed<string>(() => {
  if (props.totalRows === null || props.totalRows === undefined) return ''
  const processed = props.processedRows ?? 0
  return `${processed} / ${props.totalRows} 行`
})
</script>

<style scoped>
.rpt-job-progress {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.rpt-job-progress__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.rpt-job-progress__title {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.rpt-job-progress__type {
  font-size: 13px;
  font-weight: 500;
  color: var(--rpt-text-primary, #0f172a);
}
.rpt-job-progress__counter {
  font-size: 12px;
  color: var(--rpt-text-secondary, #475569);
  font-variant-numeric: tabular-nums;
}
.rpt-job-progress__stage {
  font-size: 12px;
  color: var(--rpt-text-secondary, #475569);
}
.rpt-job-progress__error {
  font-size: 12px;
  color: var(--el-color-danger, #dc2626);
}
</style>
