<template>
  <!-- @feature fill-workspace @rule AT71 -->
  <div
    class="val-summary-bar"
    :class="{ 'has-err': !result.passed, 'has-warn': result.passed && result.issueCount > 0 }"
    role="status"
    aria-live="polite"
  >
    <span v-if="result.passed && !result.issueCount">
      ✓ 整表校验通过（修订 #{{ result.dataRev }}）
    </span>
    <span v-else-if="result.passed">
      校验通过，存在 <strong>{{ result.issueCount }}</strong> 项警告提示。
      <el-button link type="warning" size="small" @click="emit('open')">查看警告明细</el-button>
    </span>
    <span v-else>
      校验未通过：共 <strong>{{ result.issueCount }}</strong> 项问题（含 <strong>{{ blockingCount }}</strong> 项阻断）。
      <el-button link type="danger" size="small" @click="emit('open')">查看并定位全部问题</el-button>
    </span>
  </div>
</template>

<script setup lang="ts">
import type { ValidateResponse } from '../types.ts'

defineProps<{ result: ValidateResponse; blockingCount: number }>()
const emit = defineEmits<{ open: [] }>()
</script>

<style scoped>
.val-summary-bar { margin-top: var(--rpt-space-2); padding: var(--rpt-space-2) var(--rpt-space-3); border-radius: var(--rpt-radius-md); font-size: var(--rpt-text-body); background: var(--rpt-status-normal-bg); color: var(--rpt-status-normal-text); border: 1px solid var(--rpt-status-normal-border); }
.val-summary-bar.has-err { background: var(--rpt-status-exceed-bg); color: var(--rpt-status-exceed-text); border-color: var(--rpt-status-exceed-border); }
.val-summary-bar.has-warn { background: var(--rpt-status-warning-bg); color: var(--rpt-status-warning-text); border-color: var(--rpt-status-warning-border); }
</style>
