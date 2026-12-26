<template>
  <div class="block-toolbar-wrap">
    <div class="block-toolbar">
      <div class="block-controls">
        <template v-if="allowMultiOrg">
          <el-select
            :model-value="selectedCompIds"
            aria-label="查看单位"
            multiple
            collapse-tags
            collapse-tags-tooltip
            size="small"
            class="multi-org-select"
            @change="(v: string[]) => emit('change-multi-org', v)"
          >
            <el-option
              v-for="s in siblingInstances"
              :key="s.compId"
              :label="s.compName"
              :value="s.compId"
            />
          </el-select>
          <template v-if="siblingCompIds.length > 1">
            <el-button size="small" @click="emit('change-multi-org', siblingCompIds)">全选</el-button>
            <el-button size="small" @click="emit('change-multi-org', [sourceCompId])">仅本级</el-button>
          </template>
        </template>
        <el-select
          v-else
          :model-value="sourceCompId"
          aria-label="填报单位"
          size="small"
          class="single-org-select"
          @change="(v: string) => emit('change-single-org', v)"
        >
          <el-option
            v-for="s in siblingInstances"
            :key="s.compId"
            :label="s.compName"
            :value="s.compId"
          />
        </el-select>

        <el-button
          v-if="block.tableType === 'DETAIL' && queryableFields.length"
          size="small"
          text
          type="primary"
          :aria-expanded="showDetailFilters"
          @click="emit('toggle-filters')"
        >
          {{ showDetailFilters ? '收起筛选' : '明细筛选' }}
          <span v-if="activeFilterCount" class="filter-count-dot">{{ activeFilterCount }}</span>
        </el-button>
      </div>

      <div class="block-controls">
        <el-button v-if="canShowCalc" size="small" :loading="calculating" :disabled="!canEdit" @click="emit('calc')">
          公式计算
        </el-button>
        <el-button
          v-if="canShowFetch"
          size="small"
          :disabled="!canEdit || proxyFillBlocked"
          @click="emit('open-fetch')"
        >
          接口取数
        </el-button>
        <el-button
          v-if="canShowAggregate"
          size="small"
          :disabled="!writable || noBusinessDeclared"
          @click="emit('open-aggregate')"
        >
          跨单位汇总
        </el-button>
        <el-button
          v-if="canShowBlockImport"
          size="small"
          :loading="exporting"
          :disabled="!canImportInCurrentView"
          @click="emit('download-standard-reimport')"
        >
          下载标准回导文件
        </el-button>
        <el-button
          v-if="canShowBlankTemplate"
          size="small"
          :loading="exporting"
          @click="emit('download-blank-template')"
        >
          下载空白导入模板
        </el-button>
        <el-button
          v-if="canShowBlockImport"
          size="small"
          :disabled="!canImportInCurrentView"
          @click="emit('open-import')"
        >
          {{ blockExcelImportLabel }}
        </el-button>
        <!-- @feature excel-io @rule AT103 -->
        <template v-if="canShowBlockExport">
          <el-dropdown
            trigger="click"
            :disabled="exporting"
            @command="(fmt: 'EXCEL' | 'CSV') => emit('export-normal', { scope: 'ALL', format: fmt })"
          >
            <el-button size="small" :loading="exporting">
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
            v-if="block.tableType !== 'DIMENSION'"
            trigger="click"
            :disabled="exporting"
            @command="(fmt: 'EXCEL' | 'CSV') => emit('export-normal', { scope: 'FILTERED', format: fmt })"
          >
            <el-button size="small" :loading="exporting">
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
            v-if="block.tableType !== 'DIMENSION'"
            trigger="click"
            :disabled="exporting"
            @command="(fmt: 'EXCEL' | 'CSV') => emit('export-normal', { scope: 'CURRENT_PAGE', format: fmt })"
          >
            <el-button size="small" :loading="exporting">
              导出当前页 ▾
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="EXCEL">导出 Excel</el-dropdown-item>
                <el-dropdown-item command="CSV">导出 CSV</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </template>
        <el-button
          v-if="block.tableType === 'DETAIL' && allowManualAdd && canEdit && !proxyFillBlocked"
          size="small"
          type="primary"
          plain
          @click="emit('add-row')"
        >
          + 新增明细行
        </el-button>
        <el-button
          v-if="canShowBatchDelete"
          size="small"
          type="danger"
          plain
          :disabled="!selectedRowCount || selectedRowsBlocked"
          @click="emit('batch-delete')"
        >
          批量删除选中({{ selectedRowCount }})
        </el-button>
        <el-button
          v-if="canShowSave"
          size="small"
          title="撤销上一步修改 (Ctrl+Z / Cmd+Z)"
          :disabled="!canUndo || !canModifyRows"
          @click="emit('undo')"
        >
          撤销
        </el-button>
        <el-button
          v-if="canShowSave"
          size="small"
          type="primary"
          title="快捷键 Ctrl+S / Cmd+S"
          :loading="savingBlock"
          :disabled="!canModifyRows"
          @click="emit('save')"
        >
          保存本块
        </el-button>
      </div>
    </div>

    <div v-if="activeFixedParams.length" class="fixed-params-bar">
      <span class="rpt-secondary">当前块固定查询参数（自动拼接）：</span>
      <el-tag v-for="fp in activeFixedParams" :key="fp.paramKey" size="small" type="info" effect="plain">
        {{ fp.label ? `${fp.label}(${fp.paramKey})` : fp.paramKey }} = {{ fp.value }}
      </el-tag>
    </div>

    <el-alert
      v-if="multiOrgReadOnly"
      type="info"
      show-icon
      :closable="false"
      class="ws-alert"
      :title="`当前数据块选中了 ${selectedCompIds.length} 家单位，仅可修改或删除有权限的已有行。只读行不可编辑，多单位不支持新增。`"
    />
    <el-alert
      v-if="currentBlockState?.dependencyStale"
      type="warning"
      show-icon
      :closable="false"
      class="ws-alert"
      title="提示：下级来源单位已修改数据，本表显示“待更新”。原汇总值、人工调整及审批资格已保留，不阻断提报；如需同步最新数据请重新执行跨单位汇总。"
    />
    <el-alert
      v-if="currentBlockState?.completeness === 'INCOMPLETE'"
      type="error"
      show-icon
      :closable="false"
      class="ws-alert"
      title="当前块为不完整汇总草稿，存在未合格的下级来源单位；补齐并重新汇总后才能执行整表提报。"
    />

    <div
      v-if="block.tableType === 'DETAIL' && queryableFields.length && showDetailFilters"
      class="detail-filter-bar"
    >
      <!-- @feature fill-workspace @rule AT91 -->
      <el-form inline size="small" @submit.prevent="emit('query-detail')">
        <el-form-item v-for="f in visibleQueryableFields" :key="f.fieldCode" :label="f.fieldName || f.fieldCode">
          <template v-if="f.queryMode === 'RANGE'">
            <el-input
              :model-value="readFilter(f.fieldCode + '_min')"
              :aria-label="(f.fieldName || f.fieldCode) + ' 最小值'"
              placeholder="最小"
              style="width:88px"
              clearable
              @update:model-value="(v: string) => emit('update-filter', { key: f.fieldCode + '_min', value: v })"
            />
            <span class="range-sep">-</span>
            <el-input
              :model-value="readFilter(f.fieldCode + '_max')"
              :aria-label="(f.fieldName || f.fieldCode) + ' 最大值'"
              placeholder="最大"
              style="width:88px"
              clearable
              @update:model-value="(v: string) => emit('update-filter', { key: f.fieldCode + '_max', value: v })"
            />
          </template>
          <el-select
            v-else-if="f.dataType === 'ENUM' || f.enumCode || f.dictCode"
            :model-value="readFilter(f.fieldCode)"
            clearable
            placeholder="全部"
            style="width:135px"
            @update:model-value="(v: string) => emit('update-filter', { key: f.fieldCode, value: v })"
          >
            <el-option
              v-for="o in enumOptions(f.enumCode || f.dictCode || '')"
              :key="o.value"
              :label="o.label"
              :value="o.value"
            />
          </el-select>
          <el-input
            v-else
            :model-value="readFilter(f.fieldCode)"
            :placeholder="f.queryMode === 'LIKE' ? '模糊匹配' : f.queryMode === 'IN' ? '逗号分隔多值' : '精确值'"
            clearable
            style="width:145px"
            @update:model-value="(v: string) => emit('update-filter', { key: f.fieldCode, value: v })"
          />
        </el-form-item>
        <el-form-item>
          <el-button native-type="submit" size="small" type="primary" plain>
            查询
          </el-button>
          <el-button size="small" @click="emit('reset-filters')">重置筛选</el-button>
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
            命中 <strong class="rpt-num-inline">{{ serverTotal }}</strong> 条<span v-if="filtersDirty">（条件已修改，点击查询生效）</span>
          </span>
        </el-form-item>
      </el-form>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { EnumDict, EnumOption } from '../../../shared/types'
import type {
  BlockFixedParam,
  BlockStateInfo,
  FillBlockColumn,
  FillBlockSchema,
  SiblingInstance
} from '../types'

const props = defineProps<{
  block: FillBlockSchema
  serverTotal: number
  sourceCompId: string
  siblingInstances: readonly SiblingInstance[]
  allowMultiOrg: boolean
  selectedCompIds: readonly string[]
  multiOrgReadOnly: boolean
  currentBlockState?: BlockStateInfo
  queryableFields: readonly FillBlockColumn[]
  detailFilters: Readonly<Record<string, string>>
  showDetailFilters: boolean
  activeFilterCount: number
  filtersDirty: boolean
  enums: readonly EnumDict[]
  activeFixedParams: readonly BlockFixedParam[]
  writable: boolean
  canEdit: boolean
  canModifyRows: boolean
  noBusinessDeclared: boolean
  proxyFillBlocked: boolean
  proxyFillBlockedUnitNames: readonly string[]
  canShowCalc: boolean
  calculating: boolean
  canShowFetch: boolean
  canShowAggregate: boolean
  canShowBlockExport: boolean
  canShowBlankTemplate?: boolean
  canShowBlockImport: boolean
  canImportInCurrentView: boolean
  blockExcelImportLabel: string
  exporting?: boolean
  allowManualAdd: boolean
  canShowBatchDelete: boolean
  selectedRowCount: number
  selectedRowsBlocked: boolean
  canShowSave: boolean
  canUndo?: boolean
  savingBlock: boolean
}>()

const emit = defineEmits<{
  'change-multi-org': [compIds: string[]]
  'change-single-org': [compId: string]
  'toggle-filters': []
  'update-filter': [payload: { key: string; value: string }]
  'query-detail': []
  'reset-filters': []
  calc: []
  'open-fetch': []
  'open-aggregate': []
  'open-import': []
  'open-export': []
  'download-standard-reimport': []
  'download-blank-template': []
  'export-normal': [payload: { scope: 'ALL' | 'FILTERED' | 'CURRENT_PAGE'; format: 'EXCEL' | 'CSV' }]
  'add-row': []
  'batch-delete': []
  undo: []
  save: []
}>()

const DEFAULT_VISIBLE_FILTER_COUNT = 4
const expandAllFilters = ref(false)
watch(
  () => props.block.blockKey,
  () => {
    expandAllFilters.value = false
  }
)

const hasExtraFilters = computed(
  () => props.queryableFields.length > DEFAULT_VISIBLE_FILTER_COUNT
)
const visibleQueryableFields = computed(() =>
  expandAllFilters.value || !hasExtraFilters.value
    ? props.queryableFields
    : props.queryableFields.slice(0, DEFAULT_VISIBLE_FILTER_COUNT)
)
const hiddenFilledFilterCount = computed(() => {
  if (expandAllFilters.value || !hasExtraFilters.value) return 0
  return props.queryableFields.slice(DEFAULT_VISIBLE_FILTER_COUNT).filter((f) => {
    if (f.queryMode === 'RANGE') {
      return Boolean(readFilter(`${f.fieldCode}_min`).trim() || readFilter(`${f.fieldCode}_max`).trim())
    }
    return Boolean(readFilter(f.fieldCode).trim())
  }).length
})

const siblingCompIds = computed(() => props.siblingInstances.map((s) => s.compId))

function readFilter(key: string): string {
  return props.detailFilters[key] ?? ''
}

function enumOptions(code: string): EnumOption[] {
  return props.enums.find((e) => e.code === code)?.options ?? []
}
</script>

<style scoped>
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
</style>
