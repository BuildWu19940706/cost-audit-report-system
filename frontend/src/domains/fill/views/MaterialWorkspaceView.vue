<template>
  <el-result v-if="ws.loadError.value" icon="error" title="资料加载失败" :sub-title="ws.loadError.value">
    <template #extra>
      <el-button type="primary" @click="ws.retryDetail">重新加载</el-button>
    </template>
  </el-result>
  <el-skeleton v-else-if="ws.loadingDetail.value && !ws.detail.value" :rows="8" animated />
  <QueryMaterialPanel
    v-else-if="ws.detail.value && ws.detail.value.queryOnly"
    :detail="ws.detail.value"
    @go-back="ws.goBack"
    @switch-unit="ws.onWorkspaceOrgSingleChange"
  />
  <div v-else-if="ws.detail.value" :inert="ws.workspaceBusy.value" class="workspace-page">
    <WorkspaceHeaderBar
      :detail="ws.detail.value"
      :active-block-key="ws.activeBlockKey.value"
      :active-period-key="ws.activePeriodKey.value"
      :dirty="ws.draft.isDirty.value"
      :validating="ws.validating.value"
      :withdrawing="ws.withdrawing.value"
      :can-show-validate="ws.canShowValidate.value"
      :can-show-material-export="ws.canShowMaterialExport.value"
      :can-show-no-business="ws.canShowNoBusiness.value"
      :can-show-freeze="ws.canShowFreeze.value"
      :can-show-withdraw="ws.canShowWithdraw.value"
      :can-show-submit="ws.canShowSubmit.value"
      :proxy-fill-blocked="ws.proxyFillBlocked.value"
      :proxy-fill-blocked-unit-names="ws.proxyFillBlockedUnitNames.value"
      :active-async-job="ws.currentContextActiveJob.value"
      :async-job-state="ws.currentContextJobState.value"
      :is-polling-job="ws.currentContextIsPollingJob.value"
      @go-back="ws.goBack"
      @change-block="ws.onSelectBlockChange"
      @change-period="ws.onPeriodChange"
      @validate="ws.runValidate"
      @open-export="ws.exportDialogVisible.value = true"
      @open-no-business="ws.openNoBusinessDialog"
      @toggle-freeze="ws.toggleFreeze"
      @open-reopen="ws.openApprovalDialog('reopen')"
      @open-history="ws.openApprovalDialog('history')"
      @withdraw="ws.handleWithdraw"
      @open-submit="ws.openApprovalDialog('submit')"
      @review-copied-agg="ws.reviewCopiedAgg"
    />

    <el-card shadow="never" class="ws-body-card">
      <BlockToolbar
        v-if="ws.activeBlock.value"
        :block="ws.activeBlock.value"
        :server-total="ws.detailServerTotal.value"
        :source-comp-id="ws.detail.value.sourceCompId"
        :sibling-instances="ws.detail.value.siblingInstances || []"
        :allow-multi-org="ws.allowMultiOrg.value"
        :selected-comp-ids="ws.selectedWorkspaceCompIds.value"
        :multi-org-read-only="ws.multiOrgReadOnly.value"
        :current-block-state="ws.currentBlockState.value"
        :queryable-fields="ws.queryableFields.value"
        :detail-filters="ws.detailFilters"
        :show-detail-filters="ws.showDetailFilters.value"
        :active-filter-count="ws.activeFilterCount.value"
        :filtered-row-count="ws.filteredRows.value.length"
        :total-loaded-row-count="ws.draft.displayRows.value.length"
        :enums="ws.enums.value"
        :active-fixed-params="ws.activeFixedParams.value"
        :writable="ws.detail.value.writable"
        :can-edit="ws.canEdit.value"
        :can-modify-rows="ws.canModifyRows.value"
        :no-business-declared="ws.noBusinessDeclared.value"
        :proxy-fill-blocked="ws.proxyFillBlocked.value"
        :proxy-fill-blocked-unit-names="ws.proxyFillBlockedUnitNames.value"
        :can-show-calc="ws.canShowCalc.value"
        :calculating="ws.calculating.value"
        :can-show-fetch="ws.canShowFetch.value"
        :can-show-aggregate="ws.canShowAggregate.value"
        :can-show-block-export="ws.canShowBlockExport.value"
        :can-show-block-import="ws.canShowBlockImport.value"
        :can-import-in-current-view="ws.canImportInCurrentView.value"
        :block-excel-import-label="ws.blockExcelImportLabel.value"
        :allow-manual-add="ws.allowManualAdd.value"
        :can-show-batch-delete="ws.canShowBatchDelete.value"
        :selected-row-count="ws.selectedRows.value.length"
        :selected-rows-blocked="ws.selectedRowsBlocked.value"
        :can-show-save="ws.canShowSave.value"
        :can-undo="ws.draft.canUndo.value"
        :saving-block="ws.savingBlock.value"
        @change-multi-org="onWorkspaceOrgMultiChange"
        @change-single-org="ws.onWorkspaceOrgSingleChange"
        @toggle-filters="ws.showDetailFilters.value = !ws.showDetailFilters.value"
        @update-filter="ws.updateDetailFilter"
        @query-multi-org="ws.queryMultiOrgData"
        @reset-filters="ws.resetDetailFilters"
        @calc="runCalc"
        @open-fetch="openFetchDialog"
        @open-aggregate="openAggDialog"
        @open-import="ws.importDialogVisible.value = true"
        @open-export="ws.exportDialogVisible.value = true"
        @add-row="ws.addDetailRow"
        @batch-delete="ws.batchDeleteSelectedRows"
        @undo="ws.undoDraft"
        @save="ws.saveCurrentBlock"
      />

      <ReportGrid
        v-if="ws.activeBlock.value"
        ref="gridRef"
        :block="ws.activeBlock.value"
        :rows="ws.filteredRows.value"
        :editable="ws.canModifyRows.value"
        :row-editable="ws.canModifySourceRows"
        :enums="ws.enums.value"
        :issue-map="ws.activeBlockIssueMap.value"
        :selectable="ws.isDetailSelectable.value"
        :show-org-column="ws.multiOrgReadOnly.value"
        :show-row-delete="ws.activeBlock.value.tableType === 'DETAIL' && ws.canModifyRows.value"
        :max-height="ws.workspaceTableMaxHeight.value"
        @cell-patch="ws.onCellPatch"
        @bulk-patch="ws.onBulkPatch"
        @paste-outcome="ws.onPasteOutcome"
        @delete-row="ws.onDeleteDetailRow"
        @selection-change="ws.onTableSelectionChange"
      />

      <div class="pager-bar">
        <span class="rpt-secondary">
          提报前强校验：<strong>{{ ws.detail.value.requireValidation ? '开启' : '关闭' }}</strong>
          <span v-if="ws.detail.value.delegatedFill" class="meta-sep">
            上级代填：<strong>{{ ws.detail.value.allowProxyFill === false ? '禁止' : '允许' }}</strong>
          </span>
          <span v-if="ws.detail.value.lastFetchTime" class="meta-sep">
            最近取数：<span class="rpt-num-inline">{{ ws.detail.value.lastFetchTime }}</span>
          </span>
        </span>
        <div class="cell-legend" aria-label="单元格状态图例">
          <span class="legend-item"><i class="legend-swatch is-calc" />公式计算</span>
          <span class="legend-item"><i class="legend-swatch is-fetched" />接口取数</span>
          <span class="legend-item"><i class="legend-swatch is-agg" />跨单位汇总</span>
          <span class="legend-item"><i class="legend-swatch is-override" />人工覆写</span>
          <span class="legend-item"><i class="legend-swatch is-readonly" />只读/禁填</span>
        </div>
        <el-pagination
          v-if="(ws.activeBlock.value?.tableType === 'DETAIL' && ws.activeBlock.value?.queryConfig?.pagination !== false) || (ws.multiOrgReadOnly.value && ws.detailServerTotal.value > ws.detailPageSize.value)"
          :current-page="ws.detailPageNum.value"
          :page-size="ws.detailPageSize.value"
          :page-sizes="ws.activeBlock.value?.queryConfig?.pageSizes || [20, 50, 100, 200, 500]"
          :total="ws.detailServerTotal.value"
          layout="total, sizes, prev, pager, next"
          size="small"
          @current-change="ws.onDetailPageChange"
          @size-change="ws.onDetailPageSizeChange"
        />
        <span v-else class="rpt-muted">支持 Tab / Enter 移动单元格、Excel 区域粘贴、Ctrl+Z 撤销、Ctrl+S 保存</span>
      </div>

      <div
        v-if="ws.valResult.value"
        class="val-summary-bar"
        :class="{ 'has-err': !ws.valResult.value.passed, 'has-warn': ws.valResult.value.passed && ws.valResult.value.issueCount > 0 }"
        role="status"
        aria-live="polite"
      >
        <span v-if="ws.valResult.value.passed && !ws.valResult.value.issueCount">
          ✓ 整表校验通过（修订 #{{ ws.valResult.value.dataRev }}）
        </span>
        <span v-else-if="ws.valResult.value.passed">
          校验通过，存在 <strong>{{ ws.valResult.value.issueCount }}</strong> 项警告提示。
          <el-button link type="warning" size="small" @click="ws.valDrawerVisible.value = true">查看警告明细</el-button>
        </span>
        <span v-else>
          校验未通过：共 <strong>{{ ws.valResult.value.issueCount }}</strong> 项问题（含 <strong>{{ ws.valBlockingCount.value }}</strong> 项阻断）。
          <el-button link type="danger" size="small" @click="ws.valDrawerVisible.value = true">查看并定位全部问题</el-button>
        </span>
      </div>
    </el-card>

    <!-- 6 个按需弹窗 + 1 个校验溯源抽屉（严格 v-if 按需挂载） -->
    <FetchDialog
      v-if="ws.fetchDialogVisible.value"
      :visible="ws.fetchDialogVisible.value"
      :block="ws.activeBlock.value"
      :preview-result="ws.fetchExec.previewResult.value"
      :previewing="ws.fetchExec.previewing.value"
      :committing="ws.fetchExec.committing.value"
      :active-job="ws.currentContextActiveJob.value"
      :job-status="ws.currentContextJobStatus.value"
      :job-state="ws.currentContextJobState.value"
      :job-error="ws.currentContextJobError.value"
      :is-polling-job="ws.currentContextIsPollingJob.value"
      @close="ws.fetchDialogVisible.value = false"
      @preview="ws.handleFetchPreview"
      @commit="ws.handleFetchCommit"
      @cancel-job="ws.fetchExec.cancelJobPolling('用户取消轮询')"
    />
    <AggregateDialog
      v-if="ws.aggDialogVisible.value"
      :visible="ws.aggDialogVisible.value"
      :rel-unit-gid="ws.relUnitGid.value"
      :block-key="ws.activeBlockKey.value"
      :period-key="ws.detail.value.periodKey"
      :writable="ws.detail.value.writable"
      @close="ws.aggDialogVisible.value = false"
      @executed="ws.handleAggExecuted"
    />
    <ImportExcelDialog
      v-if="ws.importDialogVisible.value"
      :visible="ws.importDialogVisible.value"
      :rel-unit-gid="ws.relUnitGid.value"
      :block="ws.activeBlock.value"
      :period-key="ws.detail.value.periodKey"
      :multi-org-read-only="ws.multiOrgReadOnly.value"
      :excel-import-policy="ws.excelImportPolicy.value"
      :can-import="ws.canImportInCurrentView.value"
      @close="ws.importDialogVisible.value = false"
      @committed="ws.handleImportCommitted"
    />
    <ExportDialog
      v-if="ws.exportDialogVisible.value"
      :visible="ws.exportDialogVisible.value"
      :exporting="ws.exporter.exporting.value"
      :period-key="ws.detail.value.periodKey"
      :period-label="ws.activePeriodLabel.value"
      :block-name="ws.activeBlock.value?.blockName || ''"
      :is-query-block="ws.isQueryBlock.value"
      :can-show-material-export="ws.canShowMaterialExport.value"
      :has-dynamic-header-export="ws.hasDynamicHeaderExport.value"
      :can-show-block-export="ws.canShowBlockExport.value"
      :can-show-blank-template="ws.canShowBlankTemplate.value"
      :block-excel-export-label="ws.blockExcelExportLabel.value"
      :csv-export-label="ws.csvExportLabel.value"
      @close="ws.exportDialogVisible.value = false"
      @export-excel="ws.handleExportExcel"
      @export-csv="exportCsv"
    />
    <ApprovalDialog
      v-if="ws.approvalDialogVisible.value"
      :visible="ws.approvalDialogVisible.value"
      :mode="ws.approvalDialogMode.value"
      :rel-unit-gid="ws.relUnitGid.value"
      :process-node="ws.detail.value.processNode"
      :report-basis="ws.detail.value.reportBasis"
      :submitting="ws.submitting.value"
      @close="ws.approvalDialogVisible.value = false"
      @submit="ws.handleSubmitMaterial"
      @reopen="ws.handleReopenMaterial"
    />
    <NoBusinessDialog
      v-if="ws.noBusinessDialogVisible.value"
      :visible="ws.noBusinessDialogVisible.value"
      :business-state="ws.detail.value.businessState"
      :material-name="ws.detail.value.materialName"
      :source-comp-name="ws.detail.value.sourceCompName"
      :submitting="ws.updatingNoBusiness.value"
      @close="ws.noBusinessDialogVisible.value = false"
      @confirm="ws.confirmNoBusiness"
    />
    <ValidationDrawer
      v-if="ws.valDrawerVisible.value"
      :visible="ws.valDrawerVisible.value"
      :rel-unit-gid="ws.relUnitGid.value"
      :period-key="ws.detail.value.periodKey"
      :val-result="ws.valResult.value"
      :locating-issue="ws.locatingIssue.value"
      @close="ws.valDrawerVisible.value = false"
      @jump-to-issue="ws.jumpToIssue"
    />
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ReportGrid } from '../../../shared/report-grid'
import { QueryMaterialPanel } from '../../query'
import AggregateDialog from '../components/AggregateDialog.vue'
import ApprovalDialog from '../components/ApprovalDialog.vue'
import BlockToolbar from '../components/BlockToolbar.vue'
import ExportDialog from '../components/ExportDialog.vue'
import FetchDialog from '../components/FetchDialog.vue'
import ImportExcelDialog from '../components/ImportExcelDialog.vue'
import NoBusinessDialog from '../components/NoBusinessDialog.vue'
import ValidationDrawer from '../components/ValidationDrawer.vue'
import WorkspaceHeaderBar from '../components/WorkspaceHeaderBar.vue'
import { useMaterialWorkspace, type ReportGridExposed } from '../composables/useMaterialWorkspace'

const gridRef = ref<ReportGridExposed | null>(null)
const ws = useMaterialWorkspace(gridRef)
function onWorkspaceOrgMultiChange(compIds: string[]) { return ws.onWorkspaceOrgMultiChange(compIds) }
function runCalc() { return ws.runCalc() }
function openFetchDialog() { ws.openFetchDialog() }
function openAggDialog() { ws.aggDialogVisible.value = true }
function exportCsv() { return ws.handleExportCsv() }
</script>

<style scoped>
.workspace-page { display: flex; flex-direction: column; gap: var(--rpt-space-3); }
.ws-body-card :deep(.el-card__body) { padding: var(--rpt-space-3) var(--rpt-space-4); }
.pager-bar { display: flex; justify-content: space-between; align-items: center; margin-top: var(--rpt-space-3); flex-wrap: wrap; gap: var(--rpt-space-2); }
.meta-sep { margin-left: 14px; }
.cell-legend { display: inline-flex; align-items: center; gap: 10px; flex-wrap: wrap; font-size: 12px; color: var(--rpt-text-secondary, #64748b); }
.legend-item { display: inline-flex; align-items: center; gap: 4px; }
.legend-swatch { display: inline-block; width: 10px; height: 10px; border-radius: 2px; border: 1px solid rgba(15, 23, 42, 0.16); }
.legend-swatch.is-calc { background: #ecfeff; border-color: #0891b2; }
.legend-swatch.is-fetched { background: #eff6ff; border-color: #2563eb; }
.legend-swatch.is-agg { background: #f0fdf4; border-color: #16a34a; }
.legend-swatch.is-override { background: #fffbeb; border-color: #d97706; }
.legend-swatch.is-readonly { background: #f1f5f9; border-color: #cbd5e1; }
.val-summary-bar { margin-top: var(--rpt-space-2); padding: var(--rpt-space-2) var(--rpt-space-3); border-radius: var(--rpt-radius-md); font-size: var(--rpt-text-body); background: var(--rpt-status-normal-bg); color: var(--rpt-status-normal-text); border: 1px solid var(--rpt-status-normal-border); }
.val-summary-bar.has-err { background: var(--rpt-status-exceed-bg); color: var(--rpt-status-exceed-text); border-color: var(--rpt-status-exceed-border); }
.val-summary-bar.has-warn { background: var(--rpt-status-warning-bg); color: var(--rpt-status-warning-text); border-color: var(--rpt-status-warning-border); }
</style>
