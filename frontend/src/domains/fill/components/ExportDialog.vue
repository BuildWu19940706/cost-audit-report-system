<template>
  <el-dialog
    :model-value="visible"
    title="数据导出中心"
    width="620px"
    close-on-press-escape
    @update:model-value="emit('close')"
  >
    <el-alert
      type="info"
      :closable="false"
      class="dialog-alert"
      :title="`当前导出期间：${periodLabel || periodKey}；整表导出与本块普通导出均不可回导，回导请使用独立标准回导文件。`"
    />

    <div v-if="canShowMaterialExport" class="export-section">
      <div class="export-section-title">整表导出（按主单位与模板“整表是否导出”配置，不可回导）</div>
      <div class="export-actions">
        <el-button
          size="small"
          type="primary"
          plain
          :loading="exporting"
          @click="emit('export-excel', { exportMode: 'STANDARD', singleBlock: false, blankTemplate: false })"
        >
          导出整表标准 Excel
        </el-button>
        <el-button
          v-if="hasDynamicHeaderExport"
          size="small"
          :loading="exporting"
          @click="emit('export-excel', { exportMode: 'PRESENTATION', singleBlock: false, blankTemplate: false })"
        >
          替换表头合并导出
        </el-button>
      </div>
    </div>

    <div v-if="canShowBlockExport" class="export-section">
      <div class="export-section-title">当前数据块普通导出（{{ blockName }} · 所见即所得，不可回导）</div>
      <div class="export-actions">
        <el-dropdown
          trigger="click"
          :disabled="exporting"
          @command="(fmt: 'EXCEL' | 'CSV') => emit('export-normal', { scope: 'ALL', format: fmt })"
        >
          <el-button size="small" :loading="exporting">全量导出 ▾</el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="EXCEL">导出 Excel</el-dropdown-item>
              <el-dropdown-item command="CSV">导出 CSV</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <el-dropdown
          v-if="!isDimensionBlock"
          trigger="click"
          :disabled="exporting"
          @command="(fmt: 'EXCEL' | 'CSV') => emit('export-normal', { scope: 'FILTERED', format: fmt })"
        >
          <el-button size="small" :loading="exporting">按当前条件导出 ▾</el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="EXCEL">导出 Excel</el-dropdown-item>
              <el-dropdown-item command="CSV">导出 CSV</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <el-dropdown
          v-if="!isDimensionBlock"
          trigger="click"
          :disabled="exporting"
          @command="(fmt: 'EXCEL' | 'CSV') => emit('export-normal', { scope: 'CURRENT_PAGE', format: fmt })"
        >
          <el-button size="small" :loading="exporting">导出当前页 ▾</el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="EXCEL">导出 Excel</el-dropdown-item>
              <el-dropdown-item command="CSV">导出 CSV</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </div>

    <div v-if="!isQueryBlock && (canShowStandardReimport || canShowBlankTemplate)" class="export-section">
      <div class="export-section-title">本块标准回导文件（仅限本块回导，不含系统序号与填报单位列）</div>
      <div class="export-actions">
        <el-button
          v-if="canShowStandardReimport"
          size="small"
          :loading="exporting"
          @click="emit('export-excel', { exportMode: 'STANDARD', singleBlock: true, blankTemplate: false })"
        >
          {{ blockExcelExportLabel }}
        </el-button>
        <el-button
          v-if="canShowBlankTemplate"
          size="small"
          :loading="exporting"
          @click="emit('export-excel', { exportMode: 'STANDARD', singleBlock: true, blankTemplate: true })"
        >
          下载空白导入模板
        </el-button>
      </div>
    </div>

    <template #footer>
      <el-button @click="emit('close')">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import type { WorkspaceExportMode } from '../types'

defineProps<{
  visible: boolean
  exporting: boolean
  periodKey: string
  periodLabel?: string
  blockName: string
  isQueryBlock: boolean
  isDimensionBlock?: boolean
  canShowMaterialExport: boolean
  hasDynamicHeaderExport: boolean
  canShowBlockExport: boolean
  canShowStandardReimport?: boolean
  canShowBlankTemplate: boolean
  blockExcelExportLabel: string
}>()

const emit = defineEmits<{
  close: []
  'export-excel': [
    payload: { exportMode: WorkspaceExportMode; singleBlock: boolean; blankTemplate: boolean }
  ]
  'export-normal': [payload: { scope: 'ALL' | 'FILTERED' | 'CURRENT_PAGE'; format: 'EXCEL' | 'CSV' }]
}>()
</script>

<style scoped>
.dialog-alert {
  margin-bottom: var(--rpt-space-3);
}
.export-section {
  margin-bottom: var(--rpt-space-3);
  padding: var(--rpt-space-3);
  border-radius: var(--rpt-radius-md);
  background: var(--rpt-bg-subtle);
  border: 1px solid var(--rpt-border-default);
}
.export-section-title {
  font-size: var(--rpt-text-caption);
  font-weight: 600;
  color: var(--rpt-text-secondary);
  margin-bottom: var(--rpt-space-2);
}
.export-actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--rpt-space-2);
}
</style>
