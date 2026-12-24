<template>
  <el-dialog
    :model-value="visible"
    title="数据导出中心"
    width="560px"
    close-on-press-escape
    @update:model-value="emit('close')"
  >
    <el-alert
      type="info"
      :closable="false"
      class="dialog-alert"
      :title="`当前导出期间：${periodLabel || periodKey}；分份明细全量 CSV 导出自动校验期间与修订号一致性。`"
    />

    <div class="export-section">
      <div class="export-section-title">整表导出</div>
      <div class="export-actions">
        <el-button
          v-if="canShowMaterialExport"
          size="small"
          type="primary"
          plain
          :loading="exporting"
          @click="emit('export-excel', { exportMode: 'STANDARD', singleBlock: false, blankTemplate: false })"
        >
          导出整表标准 Excel
        </el-button>
        <el-button
          v-if="canShowMaterialExport && hasDynamicHeaderExport"
          size="small"
          :loading="exporting"
          @click="emit('export-excel', { exportMode: 'PRESENTATION', singleBlock: false, blankTemplate: false })"
        >
          替换表头合并导出
        </el-button>
      </div>
    </div>

    <div v-if="canShowBlockExport" class="export-section">
      <div class="export-section-title">当前数据块导出（{{ blockName }}）</div>
      <div class="export-actions">
        <el-button
          v-if="!isQueryBlock"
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
        <el-button size="small" :loading="exporting" @click="emit('export-csv')">
          {{ csvExportLabel }}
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
  canShowMaterialExport: boolean
  hasDynamicHeaderExport: boolean
  canShowBlockExport: boolean
  canShowBlankTemplate: boolean
  blockExcelExportLabel: string
  csvExportLabel: string
}>()

const emit = defineEmits<{
  close: []
  'export-excel': [
    payload: { exportMode: WorkspaceExportMode; singleBlock: boolean; blankTemplate: boolean }
  ]
  'export-csv': []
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
