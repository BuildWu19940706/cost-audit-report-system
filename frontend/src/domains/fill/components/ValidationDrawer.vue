<template>
  <el-drawer
    :model-value="visible"
    title="整表校验问题与数据溯源（不改写企业原值）"
    size="68%"
    destroy-on-close
    @update:model-value="emit('close')"
  >
    <div v-if="valResult" class="val-drawer-body">
      <el-alert
        :type="
          !valResult.passed
            ? 'error'
            : (valResult.issueCount || 0) > 0
              ? 'warning'
              : 'success'
        "
        :closable="false"
        :title="
          !valResult.passed
            ? `整表校验未通过：共发现 ${valResult.issueCount || 0} 项问题（含 ${blockingCount} 项阻断错误），修复后才能提报`
            : (valResult.issueCount || 0) > 0
              ? `整表校验通过（含 ${valResult.issueCount} 项警告提示，允许提报）`
              : '整表校验全部通过！'
        "
      />

      <el-alert
        v-if="(valResult.unverifiedChildCount || 0) > 0"
        type="warning"
        show-icon
        :closable="false"
        :title="`实时穿透提示：本次跨单位校验引用了 ${valResult.unverifiedChildCount} 家尚未审核通过的下级单位最新保存数据（${(valResult.unverifiedChildren || []).map((c) => c.compName || c.compId).join('、')}）。`"
      />

      <el-table
        v-if="valResult.issues?.length"
        :data="valResult.issues"
        border
        size="small"
        max-height="360"
      >
        <el-table-column label="等级" width="96" align="center">
          <template #default="{ row }">
            <span
              class="rpt-badge"
              :class="isBlockingIssue(row.severity) ? 'rpt-badge--exceed' : 'rpt-badge--warning'"
            >
              {{ isBlockingIssue(row.severity) ? '错误(阻断)' : '警告' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="blockKey" label="数据块" width="105" show-overflow-tooltip>
          <template #default="{ row }"><span class="rpt-code">{{ row.blockKey }}</span></template>
        </el-table-column>
        <el-table-column label="项目/记录" width="105" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="rpt-code">{{ row.itemKey || row.recordKey }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="message" label="问题描述" min-width="200" />
        <el-table-column label="核对拆解" width="180" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="row.actualValue != null || row.expectedValue != null" class="rpt-code">
              {{ row.actualValue ?? '空' }} {{ row.operator || '=' }} {{ row.expectedValue ?? '空' }}
              <template v-if="row.diffValue != null"> (差 {{ row.diffValue }})</template>
            </span>
            <span v-else class="rpt-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="165" align="center" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="row.blockKey && row.fieldKey && (row.itemKey || row.recordKey)"
              link
              type="primary"
              size="small"
              :disabled="locatingIssue"
              @click="emit('jump-to-issue', row)"
            >
              定位单元格
            </el-button>
            <el-button
              v-if="row.sources?.length"
              link
              type="warning"
              size="small"
              @click="openSourcePreview(row)"
            >
              查看涉及数据
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <!-- CR-004 / AT78：校验涉及数据溯源预览区 -->
      <div v-if="activeIssue" class="source-preview-panel">
        <div class="source-preview-head">
          <span class="rpt-section-title">校验规则涉及报表数据预览</span>
          <el-button size="small" link type="info" @click="activeIssue = null">收起溯源预览</el-button>
        </div>

        <el-descriptions :column="3" border size="small">
          <el-descriptions-item label="规则名称">
            {{ activeIssue.ruleName || activeIssue.ruleKey || '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="目标位置">
            <span class="rpt-code">
              {{ activeIssue.blockKey }} / {{ activeIssue.itemKey || activeIssue.recordKey }} / {{ activeIssue.fieldKey }}
            </span>
          </el-descriptions-item>
          <el-descriptions-item label="容差">{{ activeIssue.tolerance ?? '0.01' }}</el-descriptions-item>
          <el-descriptions-item label="实际值">
            <strong class="rpt-num-inline">{{ activeIssue.actualValue ?? '空' }}</strong>
          </el-descriptions-item>
          <el-descriptions-item label="核对关系与核对值">
            <strong class="rpt-num-inline">
              {{ activeIssue.operator || '=' }} {{ activeIssue.expectedValue ?? '空' }}
            </strong>
          </el-descriptions-item>
          <el-descriptions-item label="差额">
            <strong class="rpt-num-inline">{{ activeIssue.diffValue ?? '-' }}</strong>
          </el-descriptions-item>
          <el-descriptions-item label="规则公式" :span="3">
            <span class="rpt-code">{{ activeIssue.expressionText || '-' }}</span>
          </el-descriptions-item>
        </el-descriptions>

        <el-tabs v-model="activeSourceAlias" @tab-change="loadSourcePreviewPage(1)">
          <el-tab-pane
            v-for="s in activeIssue.sources || []"
            :key="s.alias"
            :name="s.alias"
            :label="sourceTabLabel(s)"
          />
        </el-tabs>

        <el-alert
          v-if="sourcePreviewData?.emptyReason"
          type="info"
          :closable="false"
          :title="sourcePreviewData.emptyReason"
        />
        <el-alert
          v-else-if="sourcePreviewData?.truncated"
          type="warning"
          :closable="false"
          title="涉及数据量较大，当前预览仅展示前 2,000 条匹配记录。"
        />

        <el-table
          v-loading="sourcePreviewLoading"
          :data="sourcePreviewData?.rows || []"
          border
          stripe
          size="small"
          max-height="320"
        >
          <el-table-column prop="_compName" label="所属单位" width="150" show-overflow-tooltip />
          <el-table-column
            v-for="col in sourcePreviewData?.columns || []"
            :key="col.fieldCode"
            :label="col.fieldName || col.fieldCode"
            min-width="120"
            show-overflow-tooltip
          >
            <template #default="{ row }">{{ row[col.fieldCode] ?? '-' }}</template>
          </el-table-column>
        </el-table>

        <div
          v-if="(sourcePreviewData?.total || 0) > sourcePreviewPageSize"
          class="source-pager"
        >
          <el-pagination
            small
            layout="total, prev, pager, next"
            :total="sourcePreviewData?.total || 0"
            :page-size="sourcePreviewPageSize"
            :current-page="sourcePreviewPageNum"
            @current-change="loadSourcePreviewPage"
          />
        </div>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { Gid } from '../../../shared/types'
import { previewValidationSource } from '../api'
import { getErrorMessage } from '../composables/errorMessage'
import type {
  SourcePreviewResponse,
  ValidateIssueItem,
  ValidateIssueSource,
  ValidateResponse
} from '../types'

const props = defineProps<{
  visible: boolean
  relUnitGid: Gid
  periodKey: string
  valResult: ValidateResponse | null
  locatingIssue: boolean
}>()

const emit = defineEmits<{
  close: []
  'jump-to-issue': [issue: ValidateIssueItem]
}>()

const activeIssue = ref<ValidateIssueItem | null>(null)
const activeSourceAlias = ref('')
const sourcePreviewLoading = ref(false)
const sourcePreviewData = ref<SourcePreviewResponse | null>(null)
const sourcePreviewPageNum = ref(1)
const sourcePreviewPageSize = 20

function isBlockingIssue(severity?: string): boolean {
  const s = String(severity || '').trim().toUpperCase()
  return s === 'BLOCKING' || s === 'ERROR'
}

const blockingCount = computed(() => {
  if (props.valResult?.blockingCount !== undefined) return Number(props.valResult.blockingCount)
  return (props.valResult?.issues ?? []).filter((i) => isBlockingIssue(i.severity)).length
})

function orgScopeLabel(scope?: string): string {
  const map: Record<string, string> = {
    SELF: '本单位',
    SELF_AND_DESCENDANTS: '本单位及全部下级',
    DIRECT_CHILDREN: '直属下一级',
    LEAF_DESCENDANTS: '底层叶子单位'
  }
  return map[scope || 'SELF'] || scope || '本单位'
}

function sourceTabLabel(s: ValidateIssueSource): string {
  const label =
    s.sourceLabel ||
    [s.sourceTmplName, s.sourceBlockName, s.fieldName].filter(Boolean).join(' · ') ||
    s.sourceKind ||
    ''
  return `${s.alias}: ${label} (${orgScopeLabel(s.orgScope)}) = ${s.evaluatedValue ?? s.computedValue ?? '空'}`
}

async function openSourcePreview(issue: ValidateIssueItem): Promise<void> {
  activeIssue.value = issue
  activeSourceAlias.value = issue.sources?.[0]?.alias ?? ''
  sourcePreviewData.value = null
  if (activeSourceAlias.value) {
    await loadSourcePreviewPage(1)
  }
}

async function loadSourcePreviewPage(pageNum = 1): Promise<void> {
  if (!activeIssue.value || !activeSourceAlias.value) return
  const srcObj = (activeIssue.value.sources ?? []).find((s) => s.alias === activeSourceAlias.value)
  if (!srcObj) return

  sourcePreviewPageNum.value = pageNum
  sourcePreviewLoading.value = true
  try {
    sourcePreviewData.value = await previewValidationSource(props.relUnitGid, {
      periodKey: props.periodKey || 'TASK_PERIOD',
      blockKey: activeIssue.value.blockKey,
      source: srcObj,
      pageNum,
      pageSize: sourcePreviewPageSize
    })
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '加载校验涉及数据失败'))
  } finally {
    sourcePreviewLoading.value = false
  }
}
</script>

<style scoped>
.val-drawer-body {
  display: flex;
  flex-direction: column;
  gap: var(--rpt-space-3);
}
.source-preview-panel {
  display: flex;
  flex-direction: column;
  gap: var(--rpt-space-2);
  padding: var(--rpt-space-3);
  border-radius: var(--rpt-radius-md);
  background: var(--rpt-bg-subtle);
  border: 1px solid var(--rpt-border-default);
}
.source-preview-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.source-pager {
  display: flex;
  justify-content: flex-end;
}
</style>
