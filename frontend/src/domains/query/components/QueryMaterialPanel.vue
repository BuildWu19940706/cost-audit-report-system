<template>
  <div class="workspace-page">
    <!-- 顶部上下文栏（与填报工作台 WorkspaceHeaderBar 对齐） -->
    <el-card shadow="never" class="ws-header-card">
      <div class="ws-context-row">
        <div class="rpt-toolbar-group">
          <el-button size="small" @click="emit('go-back')">← 返回编制</el-button>
          <span class="rpt-section-title">{{ detail.materialName }}</span>
          <el-tag v-if="detail.sourceCompName" size="small" type="primary" effect="plain">
            {{ detail.sourceCompName }}
          </el-tag>
          <span class="ws-rev-meta rpt-num-inline">
            V{{ detail.template?.versionNo }}
          </span>
          <span v-if="activeBlock?.reportInfo?.unitInfo" class="rpt-secondary">
            {{ activeBlock.reportInfo.unitInfo }}
          </span>
        </div>

        <div class="rpt-toolbar-group">
          <span class="rpt-badge rpt-badge--normal">只读查询</span>
        </div>
      </div>
    </el-card>

    <!-- 主卡片（与填报工作台 ws-body-card 对齐：块选项卡 → 块工具栏 → 筛选栏 → 表格 → 底部分页条） -->
    <el-card shadow="never" class="ws-body-card">
      <!-- @feature query-material @rule AT71 -->
      <el-tabs
        v-if="queryBlocks.length > 0"
        :model-value="activeBlockKey"
        class="block-tabs"
        aria-label="切换查询数据块"
        @tab-change="onSwitchBlock"
      >
        <el-tab-pane
          v-for="b in queryBlocks"
          :key="b.blockKey"
          :name="b.blockKey"
        >
          <template #label>
            <span class="block-label">{{ b.blockName }}</span>
          </template>
        </el-tab-pane>
      </el-tabs>

      <div v-if="activeBlock" class="block-toolbar-wrap">
        <div class="block-toolbar">
          <div class="block-controls">
            <template v-if="siblingInstances.length">
              <template v-if="allowMultiOrg">
                <el-select
                  :model-value="selectedCompIds"
                  multiple
                  collapse-tags
                  collapse-tags-tooltip
                  aria-label="选择多个查询单位"
                  size="small"
                  class="multi-org-select"
                  @change="onMultiOrgChange"
                >
                  <el-option
                    v-for="s in siblingInstances"
                    :key="s.compId"
                    :label="`${s.compName}${s.delegatedFill ? ' (下级)' : ''}`"
                    :value="s.compId"
                  />
                </el-select>
                <template v-if="siblingCompIds.length > 1">
                  <el-button size="small" @click="onMultiOrgChange(siblingCompIds)">全选</el-button>
                  <el-button size="small" @click="onMultiOrgChange([detail.sourceCompId])">仅本级</el-button>
                </template>
              </template>
              <el-select
                v-else
                :model-value="detail.sourceCompId"
                aria-label="选择查询单位"
                size="small"
                class="single-org-select"
                @change="onSingleOrgChange"
              >
                <el-option
                  v-for="s in siblingInstances"
                  :key="s.compId"
                  :label="`${s.compName}${s.delegatedFill ? ' (下级)' : ''}`"
                  :value="s.compId"
                />
              </el-select>
            </template>

            <el-button
              v-if="queryableFields.length"
              size="small"
              text
              type="primary"
              :aria-expanded="showFilters"
              @click="showFilters = !showFilters"
            >
              {{ showFilters ? '收起筛选' : '查询筛选' }}
              <span v-if="activeFilterCount" class="filter-count-dot">{{ activeFilterCount }}</span>
            </el-button>
          </div>

          <div class="block-controls">
            <el-button
              v-if="!queryableFields.length"
              size="small"
              type="primary"
              plain
              :loading="loading"
              @click="submitQuery"
            >
              刷新查询
            </el-button>
            <!-- @feature query-material @rule AT103 -->
            <el-dropdown
              trigger="click"
              :disabled="!result || loading || exportingExcel || exportingCsv"
              @command="(fmt: 'EXCEL' | 'CSV') => exportWithScope('ALL', fmt)"
            >
              <el-button size="small" :loading="exportingScope === 'ALL'" :disabled="!result || loading">
                全量导出 ▾
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="EXCEL">导出 Excel</el-dropdown-item>
                  <el-dropdown-item command="CSV">导出 CSV</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
            <el-dropdown
              trigger="click"
              :disabled="!result || loading || exportingExcel || exportingCsv"
              @command="(fmt: 'EXCEL' | 'CSV') => exportWithScope('FILTERED', fmt)"
            >
              <el-button size="small" :loading="exportingScope === 'FILTERED'" :disabled="!result || loading">
                按当前条件导出 ▾
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="EXCEL">导出 Excel</el-dropdown-item>
                  <el-dropdown-item command="CSV">导出 CSV</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
            <el-dropdown
              trigger="click"
              :disabled="!result || loading || exportingExcel || exportingCsv"
              @command="(fmt: 'EXCEL' | 'CSV') => exportWithScope('CURRENT_PAGE', fmt)"
            >
              <el-button size="small" type="primary" plain :loading="exportingScope === 'CURRENT_PAGE'" :disabled="!result || loading">
                导出当前页 ▾
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="EXCEL">导出 Excel</el-dropdown-item>
                  <el-dropdown-item command="CSV">导出 CSV</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </div>

        <div v-if="activeFixedParams.length" class="fixed-params-bar">
          <span class="rpt-secondary">当前块固定查询参数（自动拼接）：</span>
          <el-tag v-for="fp in activeFixedParams" :key="fp.paramKey" size="small" type="info" effect="plain">
            {{ fp.label ? `${fp.label}(${fp.paramKey})` : fp.paramKey }} = {{ fp.value }}
          </el-tag>
        </div>

        <el-alert
          v-if="multiOrgMode"
          type="info"
          show-icon
          :closable="false"
          class="ws-alert"
          :title="`当前正在执行 ${selectedCompIds.length} 家单位的中台联合分页查询，业务单位列按模板字段映射展示。`"
        />

        <!-- 按模板字段动态生成的查询条件表单（与 BlockToolbar 筛选栏统一风格） -->
        <div v-if="queryableFields.length && showFilters" class="detail-filter-bar">
          <el-form inline size="small" @submit.prevent="submitQuery">
            <el-form-item
              v-for="f in visibleQueryableFields"
              :key="f.fieldCode"
              :label="f.fieldName || f.fieldCode"
            >
              <template v-if="f.queryMode === 'RANGE'">
                <el-input
                  v-model="filters[f.fieldCode + '_min']"
                  :aria-label="(f.fieldName || f.fieldCode) + ' 最小值'"
                  placeholder="最小"
                  clearable
                  style="width:88px"
                />
                <span class="range-sep">-</span>
                <el-input
                  v-model="filters[f.fieldCode + '_max']"
                  :aria-label="(f.fieldName || f.fieldCode) + ' 最大值'"
                  placeholder="最大"
                  clearable
                  style="width:88px"
                />
              </template>
              <el-select
                v-else-if="f.dataType === 'ENUM' || f.enumCode || f.dictCode"
                v-model="filters[f.fieldCode]"
                clearable
                placeholder="全部"
                style="width:135px"
              >
                <el-option
                  v-for="o in enumOptions(f.enumCode || f.dictCode)"
                  :key="o.value"
                  :label="o.label"
                  :value="o.value"
                />
              </el-select>
              <el-input
                v-else
                v-model="filters[f.fieldCode]"
                clearable
                :placeholder="modePlaceholder(f.queryMode)"
                style="width:145px"
              />
            </el-form-item>

            <el-form-item>
              <el-button type="primary" plain size="small" :loading="loading" native-type="submit">
                查询
              </el-button>
              <el-button size="small" @click="resetFilters">重置筛选</el-button>
              <el-button
                v-if="hasExtraFilters"
                size="small"
                text
                type="primary"
                :aria-expanded="expandAllFilters"
                @click="expandAllFilters = !expandAllFilters"
              >
                {{ expandAllFilters ? '收起更多' : `展开全部(${queryableFields.length})` }}
                <span v-if="!expandAllFilters && hiddenFilledFilterCount" class="filter-count-dot">
                  {{ hiddenFilledFilterCount }}
                </span>
              </el-button>
              <span class="rpt-secondary filter-hit-hint">
                命中 <strong class="rpt-num-inline">{{ result?.total ?? 0 }}</strong> 条<span v-if="filtersDirty">（条件已修改，点击查询生效）</span>
              </span>
            </el-form-item>
          </el-form>
        </div>
      </div>

      <!-- 查询结果表（真多级表头 + 格式化数值 + 按配置显示序号 + 不附加编报单位列） -->
      <div v-loading="loading" class="query-result-wrap">
        <el-alert
          v-if="queryError"
          type="error"
          show-icon
          :closable="false"
          class="ws-alert"
          :title="queryError"
        />
        <el-alert
          v-else-if="result?.outOfRange"
          type="warning"
          show-icon
          :closable="false"
          class="ws-alert"
          :title="`当前第 ${pageNo} 页超出有效结果范围（共 ${result.total} 条），请返回有效页码。`"
        />
        <ReportGrid
          v-if="activeBlock && result"
          :block="activeBlock"
          :rows="result.rows || []"
          :editable="false"
          :enums="meta.enums"
          :selectable="false"
          :show-row-no="showRowNoColumn"
          :row-no-start="rowNoStart"
          :show-org-column="false"
          :max-height="tableMaxHeight"
        />
        <div v-else-if="!loading && !queryError" class="rpt-empty">
          <p class="rpt-empty-title">暂无查询结果</p>
          <p class="rpt-empty-desc">请调整上方查询条件后点击「查询」获取实时接口数据。</p>
        </div>
      </div>

      <!-- 底部分页与状态栏（与填报工作台 .pager-bar 对齐） -->
      <div v-if="activeBlock" class="pager-bar">
        <span class="rpt-secondary">
          {{ activeBlock.reportInfo?.instructions || '只读查询实时接口数据，支持按当前条件导出 Excel 与 CSV。' }}
          <span v-if="result" class="meta-sep">
            接口：<code class="rpt-code">{{ result.resourceCode }}</code>
          </span>
          <el-button
            v-if="result"
            size="small"
            link
            type="primary"
            class="meta-sep param-trigger"
            @click="paramDialogVisible = true"
          >
            查看入参
          </el-button>
        </span>
        <el-pagination
          v-if="result"
          v-model:current-page="pageNo"
          v-model:page-size="pageSize"
          :page-sizes="queryPageSizes(result.queryConfig?.pageSizes)"
          :total="result.total || 0"
          layout="total, sizes, prev, pager, next"
          size="small"
          @current-change="executeQuery"
          @size-change="() => executeQuery(1)"
        />
        <span v-else class="rpt-muted">实时接口数据 · 只读展示</span>
      </div>
    </el-card>

    <!-- 按需挂载的接口入参预览弹窗 -->
    <el-dialog
      v-if="paramDialogVisible && result"
      v-model="paramDialogVisible"
      :title="`本次接口入参预览（${result.resourceCode}）`"
      width="560px"
      close-on-press-escape
    >
      <pre class="param-preview">{{ JSON.stringify(result.resolvedParams, null, 2) }}</pre>
      <template #footer>
        <el-button @click="paramDialogVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { queryApi } from '../api'
import { useMetaStore } from '../../../stores/meta.store'
import { ReportGrid } from '../../../shared/report-grid'
import {
  type BlockExportFormat,
  type BlockExportScope,
  queryPageSize,
  queryPageSizes,
  computeRowNoStart,
  isMultiOrgAllowed,
  shouldShowRowNo
} from '../../../shared/report-grid/blockDisplayPolicy'
import type { BlockFixedParam } from '../../fill'
import {
  computeQueryTableMaxHeight,
  countQueryActiveFilters,
  isQueryFiltersDirty,
  normalizeQueryFilters,
  resolveQueryCompIds,
  resolveQueryResetAction
} from '../queryPanelState'
import type { QueryDetail, QueryResult } from '../types'

const DEFAULT_VISIBLE_FILTER_COUNT = 4

const props = defineProps<{ detail: QueryDetail }>()
const emit = defineEmits<{
  (e: 'go-back'): void
  (e: 'switch-unit', compId: string): void
}>()

const meta = useMetaStore()
const activeBlockKey = ref('')
const selectedCompIds = ref<string[]>([])
const filters = reactive<Record<string, string>>({})
const appliedFilters = ref<Record<string, string>>({})
const showFilters = ref(true)
const expandAllFilters = ref(false)
const paramDialogVisible = ref(false)
const pageNo = ref(1)
const pageSize = ref(20)
const loading = ref(false)
const queryError = ref('')
const exportingExcel = ref(false)
const exportingCsv = ref(false)
const exportingScope = ref<BlockExportScope | null>(null)
let querySequence = 0
let lastQuery: ReturnType<typeof queryRequest> | undefined
const result = ref<QueryResult | null>(null)

const queryBlocks = computed(() =>
  (props.detail?.template?.blocks || []).filter((b) => b.tableType === 'QUERY')
)
const activeBlock = computed(() =>
  queryBlocks.value.find((b) => b.blockKey === activeBlockKey.value) || queryBlocks.value[0] || null
)
const siblingInstances = computed(() => props.detail?.siblingInstances || [])
const siblingCompIds = computed(() => siblingInstances.value.map((s) => s.compId))
const allowMultiOrg = computed(() => isMultiOrgAllowed(activeBlock.value))
const multiOrgMode = computed(() => allowMultiOrg.value && selectedCompIds.value.length > 1)
const showRowNoColumn = computed(() => shouldShowRowNo(activeBlock.value))
const rowNoStart = computed(() => computeRowNoStart(pageNo.value, pageSize.value))
const queryableFields = computed(() =>
  (activeBlock.value?.fields || []).filter((f) => f.queryable)
)
const activeFixedParams = computed<BlockFixedParam[]>(() =>
  (activeBlock.value?.queryConfig?.fixedParams ?? []).filter(
    (fp) => fp?.paramKey && String(fp.paramKey).trim()
  )
)
const hasExtraFilters = computed(() => queryableFields.value.length > DEFAULT_VISIBLE_FILTER_COUNT)
const visibleQueryableFields = computed(() =>
  expandAllFilters.value || !hasExtraFilters.value
    ? queryableFields.value
    : queryableFields.value.slice(0, DEFAULT_VISIBLE_FILTER_COUNT)
)
const hiddenFilledFilterCount = computed(() => {
  if (expandAllFilters.value || !hasExtraFilters.value) return 0
  return queryableFields.value.slice(DEFAULT_VISIBLE_FILTER_COUNT).filter((f) => {
    if (f.queryMode === 'RANGE') {
      return Boolean((filters[`${f.fieldCode}_min`] ?? '').trim() || (filters[`${f.fieldCode}_max`] ?? '').trim())
    }
    return Boolean((filters[f.fieldCode] ?? '').trim())
  }).length
})
const activeFilterCount = computed(() => countQueryActiveFilters(appliedFilters.value))
const filtersDirty = computed(() => isQueryFiltersDirty(filters, appliedFilters.value))
const tableMaxHeight = computed(() =>
  computeQueryTableMaxHeight({
    hasTabs: queryBlocks.value.length > 0,
    hasFixedParams: activeFixedParams.value.length > 0,
    hasMultiOrgAlert: multiOrgMode.value,
    hasVisibleFilters: queryableFields.value.length > 0 && showFilters.value
  })
)

function enumOptions(code?: string) {
  return meta.enums.find((e) => e.code === code)?.options || []
}
function modePlaceholder(mode?: string) {
  return ({ LIKE: '模糊匹配', EQ: '精确值', IN: '逗号分隔多值' } as Record<string, string>)[mode || ''] || '请输入'
}

function clearDraftFilters() {
  Object.keys(filters).forEach((k) => delete filters[k])
}

async function initFromDetail() {
  if (!props.detail) return
  clearDraftFilters()
  appliedFilters.value = {}
  expandAllFilters.value = false
  paramDialogVisible.value = false
  activeBlockKey.value = props.detail.activeBlockKey || queryBlocks.value[0]?.blockKey || ''
  selectedCompIds.value = props.detail.sourceCompId ? [props.detail.sourceCompId] : []
  pageSize.value = queryPageSize(activeBlock.value?.queryConfig?.defaultPageSize)
  await executeQuery(1)
}

function queryRequest(blockKey: string) {
  return {
    gid: props.detail.relUnitGid,
    body: {
      blockKey,
      compIds: resolveQueryCompIds(allowMultiOrg.value, selectedCompIds.value, props.detail.sourceCompId),
      filters: { ...appliedFilters.value },
      pageNum: pageNo.value,
      pageSize: pageSize.value
    }
  }
}

async function executeQuery(targetPage = pageNo.value) {
  if (!props.detail?.relUnitGid || !activeBlock.value) return
  pageNo.value = targetPage
  const sequence = ++querySequence
  const request = queryRequest(activeBlock.value.blockKey)
  loading.value = true
  queryError.value = ''
  try {
    const response = await queryApi.execute(request.gid, request.body)
    if (sequence === querySequence) {
      result.value = response
      pageSize.value = queryPageSize(response.pageSize ?? request.body.pageSize)
      pageNo.value = response.pageNum ?? request.body.pageNum
      lastQuery = { ...request, body: { ...request.body, pageNum: pageNo.value, pageSize: pageSize.value } }
    }
  } catch (error) {
    if (sequence === querySequence) {
      const msg = error instanceof Error ? error.message : '查询接口调用失败'
      queryError.value = msg
      result.value = null
      ElMessage.error(msg)
    }
  } finally {
    if (sequence === querySequence) loading.value = false
  }
}

function submitQuery() {
  appliedFilters.value = normalizeQueryFilters(filters)
  return executeQuery(1)
}

function resetFilters() {
  clearDraftFilters()
  if (resolveQueryResetAction(appliedFilters.value) === 'clearDraft') return
  appliedFilters.value = {}
  executeQuery(1)
}

function onSwitchBlock(bk: string | number) {
  const nextBk = String(bk)
  if (nextBk === activeBlockKey.value) return
  activeBlockKey.value = nextBk
  clearDraftFilters()
  appliedFilters.value = {}
  expandAllFilters.value = false
  paramDialogVisible.value = false
  if (!allowMultiOrg.value) {
    selectedCompIds.value = props.detail.sourceCompId ? [props.detail.sourceCompId] : []
  }
  pageSize.value = queryPageSize(activeBlock.value?.queryConfig?.defaultPageSize)
  executeQuery(1)
}

function onSingleOrgChange(compId: string) {
  emit('switch-unit', compId)
}

function onMultiOrgChange(compIds: string[]) {
  if (!compIds.length) {
    selectedCompIds.value = [props.detail.sourceCompId]
    executeQuery(1)
    return
  }
  selectedCompIds.value = [...compIds]
  if (compIds.length === 1 && compIds[0] !== props.detail.sourceCompId) {
    emit('switch-unit', compIds[0])
    return
  }
  executeQuery(1)
}

const SCOPE_LABELS: Record<BlockExportScope, string> = {
  ALL: '全量',
  FILTERED: '按条件',
  CURRENT_PAGE: '当前页'
}

async function exportWithScope(scope: BlockExportScope, format: BlockExportFormat) {
  if (!result.value || !activeBlock.value || !lastQuery) return
  const request = lastQuery
  const unitTag = multiOrgMode.value ? `多单位(${request.body.compIds.length}家)` : (props.detail.sourceCompName || '')
  const ext = format === 'EXCEL' ? 'xlsx' : 'csv'
  const filename = `${props.detail.materialName}_${unitTag}_${SCOPE_LABELS[scope]}查询导出.${ext}`
  const exportReq = {
    ...request.body,
    filters: scope === 'ALL' ? {} : request.body.filters,
    exportScope: scope,
    pageSnapshotId: scope === 'CURRENT_PAGE' ? result.value.pageSnapshotId : undefined
  }
  exportingScope.value = scope
  if (format === 'EXCEL') exportingExcel.value = true
  else exportingCsv.value = true
  try {
    if (format === 'EXCEL') {
      await queryApi.excel(request.gid, exportReq, filename)
      ElMessage.success(`${SCOPE_LABELS[scope]} Excel 导出成功`)
    } else {
      await queryApi.csv(request.gid, exportReq, filename)
      ElMessage.success(`${SCOPE_LABELS[scope]} CSV 导出成功`)
    }
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '导出失败')
  } finally {
    exportingScope.value = null
    exportingExcel.value = false
    exportingCsv.value = false
  }
}

watch(
  () => [props.detail?.relUnitGid, props.detail?.tmplVersionGid],
  () => {
    initFromDetail()
  },
  { immediate: true }
)
</script>

<style scoped>
.workspace-page {
  display: flex;
  flex-direction: column;
  gap: var(--rpt-space-3);
}
.ws-header-card :deep(.el-card__body),
.ws-body-card :deep(.el-card__body) {
  padding: var(--rpt-space-3) var(--rpt-space-4);
}
.ws-context-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: var(--rpt-space-3);
}
.ws-rev-meta {
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-muted);
}
.block-tabs :deep(.el-tabs__header) {
  margin-bottom: var(--rpt-space-2);
}
.block-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  white-space: nowrap;
}
.block-toolbar {
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: var(--rpt-space-2);
  align-items: center;
  margin-bottom: var(--rpt-space-2);
}
.block-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--rpt-space-2);
}
.block-controls :deep(.el-button + .el-button) {
  margin-left: 0;
}
.multi-org-select {
  width: 210px;
}
.single-org-select {
  width: 185px;
}
.fixed-params-bar {
  margin-top: var(--rpt-space-2);
  margin-bottom: var(--rpt-space-2);
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.ws-alert {
  margin-bottom: var(--rpt-space-2);
}
.detail-filter-bar {
  padding: 10px 12px 2px;
  margin-bottom: var(--rpt-space-2);
  background: var(--rpt-bg-subtle);
  border: 1px solid var(--rpt-border-default);
  border-radius: var(--rpt-radius-md);
}
.detail-filter-bar :deep(.el-form-item) {
  margin-bottom: 8px;
}
.range-sep {
  margin: 0 4px;
  color: var(--rpt-text-muted);
}
.filter-hit-hint {
  margin-left: var(--rpt-space-2);
}
.query-result-wrap {
  min-height: 160px;
}
.pager-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: var(--rpt-space-3);
  flex-wrap: wrap;
  gap: var(--rpt-space-2);
}
.meta-sep {
  margin-left: 14px;
}
.param-trigger {
  padding: 0;
  vertical-align: baseline;
}
.param-preview {
  background: var(--rpt-bg-code-panel);
  color: var(--rpt-text-on-code);
  font-family: var(--rpt-font-mono);
  padding: 10px 12px;
  border-radius: var(--rpt-radius-md);
  font-size: var(--rpt-text-caption);
  line-height: var(--rpt-leading-body);
  max-height: 360px;
  overflow: auto;
  overscroll-behavior: contain;
  margin: 0;
}
</style>
