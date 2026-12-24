<template>
  <el-card shadow="never" class="ws-header-card">
    <div class="ws-context-row">
      <div class="rpt-toolbar-group">
        <el-button size="small" @click="emit('go-back')">← 返回编制</el-button>
        <span class="rpt-section-title">{{ detail.materialName }}</span>
        <el-tag size="small" type="primary" effect="plain">{{ detail.sourceCompName }}</el-tag>

        <el-select
          v-if="detail.template?.blocks?.length"
          :model-value="activeBlockKey"
          size="small"
          aria-label="切换数据块"
          class="ws-block-select"
          :disabled="detail.template.blocks.length === 1"
          @change="(v: string) => emit('change-block', v)"
        >
          <el-option
            v-for="b in detail.template.blocks"
            :key="b.blockKey"
            :value="b.blockKey"
            :label="`${b.blockName} (${detail.blockRowCounts?.[b.blockKey] ?? 0} 行)`"
          />
        </el-select>

        <!-- @feature fill-workspace @rule AT84 -->
        <el-select
          v-if="detail.periods?.length"
          :model-value="activePeriodKey"
          size="small"
          aria-label="切换期间"
          class="ws-block-select"
          :disabled="detail.periods.length === 1"
          @change="(v: string) => emit('change-period', v)"
        >
          <el-option
            v-for="p in detail.periods"
            :key="p.periodKey"
            :value="p.periodKey"
            :label="p.label"
          />
        </el-select>

        <span class="ws-rev-meta rpt-num-inline">
          V{{ detail.template?.versionNo }} · 修订#{{ detail.dataRev }}
        </span>
      </div>

      <div class="rpt-toolbar-group">
        <span class="rpt-badge" :class="nodeBadgeClass(detail.processNode)">
          {{ nodeLabel(detail.processNode) }}
        </span>
        <span class="rpt-badge" :class="detail.qualified ? 'rpt-badge--normal' : 'badge-neutral'">
          {{ detail.qualified ? '具备取数资格' : detail.qualificationReason }}
        </span>
        <span v-if="detail.effectiveFrozen" class="rpt-badge rpt-badge--exceed">已冻结</span>
        <el-tag v-if="detail.businessState === 'NO_BUSINESS'" size="small" type="info" effect="plain">
          已声明无相关业务
        </el-tag>
        <span v-if="dirty" class="rpt-badge rpt-badge--warning">有未保存修改</span>
        <span v-else class="rpt-badge rpt-badge--normal">已保存</span>
      </div>
    </div>

    <div class="ws-action-row">
      <div class="rpt-toolbar-group">
        <el-button v-if="canShowValidate" size="small" :loading="validating" @click="emit('validate')">
          整表校验
        </el-button>
        <el-button v-if="canShowMaterialExport" size="small" @click="emit('open-export')">
          导出中心
        </el-button>
        <el-dropdown v-if="canShowNoBusiness || canShowFreeze" trigger="click">
          <el-button size="small">更多状态操作 ▾</el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item
                v-if="canShowNoBusiness"
                :disabled="!detail.writable || proxyFillBlocked"
                @click="emit('open-no-business')"
              >
                {{ detail.businessState === 'NO_BUSINESS' ? '取消无业务声明' : '声明无相关业务' }}
              </el-dropdown-item>
              <el-dropdown-item v-if="canShowFreeze" @click="emit('toggle-freeze', !detail.effectiveFrozen)">
                {{ detail.effectiveFrozen ? '单表解冻' : '冻结本表' }}
              </el-dropdown-item>
              <el-dropdown-item
                v-if="canShowFreeze && detail.processNode === 'COMPLETED'"
                @click="emit('open-reopen')"
              >
                已办结重开
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <el-button size="small" link type="info" @click="emit('open-history')">审批时间线</el-button>
      </div>

      <div class="rpt-toolbar-group">
        <el-button
          v-if="canShowWithdraw"
          size="small"
          type="warning"
          plain
          :loading="withdrawing"
          @click="emit('withdraw')"
        >
          撤回整表
        </el-button>
        <el-button v-if="canShowSubmit" size="small" type="primary" plain @click="emit('open-submit')">
          整表提报
        </el-button>
      </div>
    </div>

    <div v-if="activeAsyncJob && isPollingJob" class="ws-async-banner">
      <JobProgressBar
        :state="asyncJobState"
        :progress-pct="activeAsyncJob.progressPct"
        :processed-rows="activeAsyncJob.processedRows ?? null"
        :total-rows="activeAsyncJob.totalRows"
        stage-message="后台异步取数正在执行，完成后将自动刷新当前数据块…"
        :job-type="activeAsyncJob.jobType"
      />
    </div>

    <el-alert
      v-if="proxyFillBlocked"
      type="warning"
      show-icon
      :closable="false"
      class="ws-alert"
      title="该目录资料已禁止上级代填下级数据，当前为只读查看；仍可执行跨单位汇总与公式计算。"
    />
    <el-alert
      v-else-if="proxyFillBlockedUnitNames.length"
      type="warning"
      show-icon
      :closable="false"
      class="ws-alert"
      :title="`该目录资料已禁止上级代填下级数据：${proxyFillBlockedUnitNames.join('、')} 的数据行只读且不可参与多单位回导，本单位数据仍可编辑；如需编辑下级数据请仅选择本单位或由下级自填。`"
    />
    <el-alert
      v-if="detail.latestReject && ['MGMT_FILL', 'LEGAL_FILL'].includes(detail.processNode)"
      type="error"
      show-icon
      :closable="false"
      class="ws-alert"
    >
      <template #title>
        退回重填提示：{{ detail.latestReject.actor }} 于 {{ formatTime(detail.latestReject.actedAt ?? null) }} 驳回 — 「{{ detail.latestReject.comment || '请核对修改后重新提报' }}」
        <el-button link type="primary" size="small" @click="emit('open-history')">
          查看完整审批时间线
        </el-button>
      </template>
    </el-alert>
    <el-alert
      v-if="detail.copiedFromVersionName && !detail.copiedAggregationReviewed"
      type="warning"
      show-icon
      :closable="false"
      class="ws-alert"
    >
      <template #title>
        本资料复制自「{{ detail.copiedFromVersionName }}」，请核对下方复制过来的汇总金额与人工调整：
        <el-button
          size="small"
          type="primary"
          plain
          class="review-copy-btn"
          :disabled="!detail.writable || proxyFillBlocked"
          @click="emit('review-copied-agg')"
        >
          复核并沿用当前值
        </el-button>
      </template>
    </el-alert>
  </el-card>
</template>

<script setup lang="ts">
import type { AsyncJobState } from '../../../shared/types'
import JobProgressBar from '../../../shared/ui/JobProgressBar.vue'
import { nodeLabel } from '../../../shared/utils/labels'
import type { AsyncJobRecord } from '../../job'
import type { MaterialDetail } from '../types'

defineProps<{
  detail: MaterialDetail
  activeBlockKey: string
  activePeriodKey: string
  dirty: boolean
  validating: boolean
  withdrawing: boolean
  canShowValidate: boolean
  canShowMaterialExport: boolean
  canShowNoBusiness: boolean
  canShowFreeze: boolean
  canShowWithdraw: boolean
  canShowSubmit: boolean
  proxyFillBlocked: boolean
  proxyFillBlockedUnitNames: string[]
  activeAsyncJob: AsyncJobRecord | null
  asyncJobState: AsyncJobState
  isPollingJob: boolean
}>()

const emit = defineEmits<{
  'go-back': []
  'change-block': [blockKey: string]
  'change-period': [periodKey: string]
  validate: []
  'open-export': []
  'open-no-business': []
  'toggle-freeze': [freeze: boolean]
  'open-reopen': []
  'open-history': []
  withdraw: []
  'open-submit': []
  'review-copied-agg': []
}>()

function nodeBadgeClass(node?: string): string {
  if (node === 'COMPLETED') return 'rpt-badge--approved'
  if (node?.includes('AUDIT') || node?.includes('REVIEW')) return 'rpt-badge--warning'
  if (node?.includes('FILL')) return 'rpt-badge--add'
  return 'badge-neutral'
}

function formatTime(value: string | number | null): string {
  if (value == null) return '时间未知'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? String(value) : date.toLocaleString('zh-CN', { hour12: false })
}
</script>

<style scoped>
.ws-header-card :deep(.el-card__body) {
  padding: var(--rpt-space-3) var(--rpt-space-4);
}
.ws-context-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: var(--rpt-space-3);
  padding-bottom: var(--rpt-space-2);
  border-bottom: 1px solid var(--rpt-border-default);
}
.ws-block-select {
  width: 230px;
}
.ws-rev-meta {
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-muted);
}
.ws-action-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: var(--rpt-space-3);
  margin-top: var(--rpt-space-2);
}
.ws-alert {
  margin-top: var(--rpt-space-2);
}
.ws-async-banner {
  margin-top: var(--rpt-space-2);
  padding: var(--rpt-space-2) var(--rpt-space-3);
  border-radius: var(--rpt-radius-md);
  background: var(--rpt-bg-subtle);
  border: 1px solid var(--rpt-border-default);
}
.review-copy-btn {
  margin-left: 8px;
}
.badge-neutral {
  color: var(--rpt-text-secondary);
  background-color: var(--rpt-bg-subtle);
  border-color: var(--rpt-border-default);
}
.badge-neutral::before {
  background-color: var(--rpt-text-muted);
}
</style>
