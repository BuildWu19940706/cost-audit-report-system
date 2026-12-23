<template>
  <el-result v-if="loadError" icon="error" title="资料加载失败" :sub-title="loadError">
    <template #extra>
      <el-button type="primary" @click="retryDetail">重新加载</el-button>
    </template>
  </el-result>
  <el-skeleton v-else-if="loadingDetail && !detail" :rows="8" animated />
  <QueryMaterialPanel
    v-else-if="detail && detail.queryOnly"
    :detail="detail"
    @go-back="goBack"
    @switch-unit="onWorkspaceOrgSingleChange"
  />
  <div v-else-if="detail" :inert="workspaceBusy" class="workspace-page">
    <!-- 顶部上下文与核心办理工具栏 -->
    <el-card shadow="never" class="ws-header-card">
      <div class="ws-context-row">
        <div class="rpt-toolbar-group">
          <el-button size="small" @click="goBack">← 返回编制</el-button>
          <span class="rpt-section-title">{{ detail.materialName }}</span>
          <el-tag size="small" type="primary" effect="plain">{{ detail.sourceCompName }}</el-tag>
          <el-select
            v-if="detail.template?.blocks?.length"
            :model-value="activeBlockKey"
            size="small"
            aria-label="切换数据块"
            class="ws-block-select"
            :disabled="detail.template.blocks.length === 1"
            @change="onSelectBlockChange"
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
            @change="onPeriodChange"
          >
            <el-option
              v-for="p in detail.periods"
              :key="p.periodKey"
              :value="p.periodKey"
              :label="p.label"
            />
          </el-select>
          <span class="ws-rev-meta rpt-num-inline">V{{ detail.template?.versionNo }} · 修订#{{ detail.dataRev }}</span>
        </div>

        <div class="rpt-toolbar-group">
          <span class="rpt-badge" :class="nodeBadgeClass(detail.processNode)">{{ nodeLabel(detail.processNode) }}</span>
          <span class="rpt-badge" :class="detail.qualified ? 'rpt-badge--normal' : 'badge-neutral'">
            {{ detail.qualified ? '具备取数资格' : detail.qualificationReason }}
          </span>
          <span v-if="detail.effectiveFrozen" class="rpt-badge rpt-badge--exceed">已冻结</span>
          <el-tag v-if="detail.businessState === 'NO_BUSINESS'" size="small" type="info" effect="plain">已声明无相关业务</el-tag>
          <span v-if="dirty" class="rpt-badge rpt-badge--warning">有未保存修改</span>
          <span v-else class="rpt-badge rpt-badge--normal">已保存</span>
        </div>
      </div>

      <!-- 整表办理操作 -->
      <div class="ws-action-row">
        <div class="rpt-toolbar-group">
          <el-button v-if="canShowValidate" size="small" :loading="validating" @click="runValidate">整表校验</el-button>
          <el-dropdown v-if="canShowMaterialExport" trigger="click">
            <el-button size="small">整表导出 ▾</el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item @click="exportExcel('STANDARD')">导出整表标准 Excel</el-dropdown-item>
                <el-dropdown-item v-if="hasDynamicHeaderExport" @click="exportExcel('PRESENTATION')">替换表头合并导出</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-dropdown v-if="canShowNoBusiness || canShowFreeze" trigger="click">
            <el-button size="small">更多状态操作 ▾</el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item v-if="canShowNoBusiness" :disabled="!detail.writable || proxyFillBlocked" @click="toggleNoBusiness">
                  {{ detail.businessState === 'NO_BUSINESS' ? '取消无业务声明' : '声明无相关业务' }}
                </el-dropdown-item>
                <el-dropdown-item v-if="canShowFreeze" @click="toggleFreeze(!detail.effectiveFrozen)">
                  {{ detail.effectiveFrozen ? '单表解冻' : '冻结本表' }}
                </el-dropdown-item>
                <el-dropdown-item v-if="canShowFreeze && detail.processNode === 'COMPLETED'" @click="reopenCompletedMaterial">已办结重开</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-button size="small" link type="info" @click="openHistory">审批时间线</el-button>
        </div>

        <div class="rpt-toolbar-group">
          <el-button v-if="canShowWithdraw" size="small" type="warning" plain :loading="withdrawing" @click="doWithdraw">撤回整表</el-button>
          <el-button v-if="canShowSubmit" size="small" type="primary" plain @click="submitVisible = true">整表提报</el-button>
        </div>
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

      <!-- 各类状态提示条 -->
      <el-alert
        v-if="detail.latestReject && ['MGMT_FILL', 'LEGAL_FILL'].includes(detail.processNode)"
        type="error"
        show-icon
        :closable="false"
        class="ws-alert"
      >
        <template #title>
          退回重填提示：{{ detail.latestReject.actor }} 于 {{ formatTime(detail.latestReject.actedAt) }} 驳回 — 「{{ detail.latestReject.comment || '请核对修改后重新提报' }}」
          <el-button link type="primary" size="small" @click="openHistory">查看完整审批时间线</el-button>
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
          <el-button size="small" type="primary" plain style="margin-left:8px" :disabled="!detail.writable || proxyFillBlocked" @click="reviewCopiedAgg">
            复核并沿用当前值
          </el-button>
        </template>
      </el-alert>
    </el-card>

    <!-- 当前数据块与块级操作 -->
    <el-card shadow="never" class="ws-body-card">
      <div v-if="activeBlock" class="block-toolbar">
        <div class="block-controls">
          <span class="rpt-section-title">{{ activeBlock.blockName }}</span>
          <el-tag size="small" type="info" effect="plain" class="rpt-num-inline">{{ detailServerTotal }} 行</el-tag>
          <template v-if="allowMultiOrg">
            <el-select
              :model-value="selectedWorkspaceCompIds"
              aria-label="查看单位"
              multiple
              collapse-tags
              collapse-tags-tooltip
              size="small"
              style="width:210px"
              @change="onWorkspaceOrgMultiChange"
            >
              <el-option v-for="s in detail.siblingInstances || []" :key="s.compId" :label="s.compName" :value="s.compId" />
            </el-select>
            <template v-if="siblingCompIds.length > 1">
              <el-button size="small" @click="onWorkspaceOrgMultiChange(siblingCompIds)">全选</el-button>
              <el-button size="small" @click="onWorkspaceOrgMultiChange([detail.sourceCompId])">仅本级</el-button>
            </template>
          </template>
          <el-select
            v-else
            :model-value="detail.sourceCompId"
            aria-label="填报单位"
            size="small"
            style="width:185px"
            @change="onWorkspaceOrgSingleChange"
          >
            <el-option v-for="s in detail.siblingInstances || []" :key="s.compId" :label="s.compName" :value="s.compId" />
          </el-select>
          <el-button
            v-if="activeBlock?.tableType === 'DETAIL' && queryableFields.length"
            size="small"
            text
            type="primary"
            :aria-expanded="showDetailFilters"
            @click="showDetailFilters = !showDetailFilters"
          >
            {{ showDetailFilters ? '收起筛选' : '明细筛选' }}
            <span v-if="activeFilterCount" class="filter-count-dot">{{ activeFilterCount }}</span>
          </el-button>
        </div>

        <div class="block-controls">
          <el-button v-if="canShowCalc" size="small" :loading="calculating" :disabled="!canEdit" @click="runCalc">公式计算</el-button>
          <el-button v-if="canShowFetch" size="small" :disabled="!canEdit || proxyFillBlocked" @click="openFetchDialog">接口取数</el-button>
          <el-button v-if="canShowAggregate" size="small" :disabled="!detail.writable || noBusinessDeclared" @click="openAggDialog">跨单位汇总</el-button>
          <el-dropdown v-if="canShowBlockExport || canShowBlockImport" trigger="click">
            <el-button size="small">本块导入/导出 ▾</el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item v-if="canShowBlockExport && !isQueryBlock" @click="exportExcel('STANDARD', true)">
                  {{ blockExcelExportLabel }}
                </el-dropdown-item>
                <el-dropdown-item v-if="canShowBlankTemplate" @click="exportExcel('STANDARD', true, true)">下载空白导入模板</el-dropdown-item>
                <el-dropdown-item v-if="canShowBlockExport" @click="exportCsv">{{ csvExportLabel }}</el-dropdown-item>
                <el-dropdown-item v-if="canShowBlockImport" :disabled="!canImportInCurrentView || proxyFillBlocked || proxyFillBlockedUnitNames.length > 0 || noBusinessDeclared" @click="openImportDialog">
                  {{ blockExcelImportLabel }}
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-button v-if="activeBlock.tableType === 'DETAIL' && allowManualAdd && canEdit && !proxyFillBlocked" size="small" type="primary" plain @click="addDetailRow">
            + 新增明细行
          </el-button>
          <el-button
            v-if="canShowBatchDelete"
            size="small"
            type="danger"
            plain
            :disabled="!selectedRows.length || proxyFillBlocked || selectedRowsBlocked"
            @click="batchDeleteSelectedRows"
          >
            批量删除选中({{ selectedRows.length }})
          </el-button>
          <el-button
            v-if="canShowSave"
            size="small"
            type="primary"
            title="快捷键 Ctrl+S / Cmd+S"
            :loading="savingBlock"
            :disabled="!canModifyRows"
            @click="saveCurrentBlock"
          >
            保存本块
          </el-button>
        </div>
      </div>

      <!-- 固定查询参数只读提示条（取数/查询接口自动拼接） -->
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
        :title="`当前数据块选中了 ${selectedWorkspaceCompIds.length} 家单位，支持直接修改或删除已有数据并保存，以及多单位覆盖更新回导；不支持新增行与导入新增（如需新增请点“仅本级”或单选 1 家单位）。`"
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

      <!-- 明细表页内动态查询筛选栏 (F-06，支持折叠以最大化表格可视区) -->
      <div v-if="activeBlock?.tableType === 'DETAIL' && queryableFields.length && showDetailFilters" class="detail-filter-bar">
        <el-form inline size="small">
          <el-form-item v-for="f in queryableFields" :key="f.fieldCode" :label="f.fieldName">
            <template v-if="f.queryMode === 'RANGE'">
              <el-input v-model="detailFilters[f.fieldCode + '_min']" placeholder="最小" style="width:88px" clearable />
              <span class="range-sep">-</span>
              <el-input v-model="detailFilters[f.fieldCode + '_max']" placeholder="最大" style="width:88px" clearable />
            </template>
            <el-select v-else-if="f.dataType === 'ENUM' || f.enumCode || f.dictCode" v-model="detailFilters[f.fieldCode]" clearable placeholder="全部" style="width:135px">
              <el-option v-for="o in enumOptions(f.enumCode || f.dictCode)" :key="o.value" :label="o.label" :value="o.value" />
            </el-select>
            <el-input v-else v-model="detailFilters[f.fieldCode]" :placeholder="f.queryMode === 'LIKE' ? '模糊匹配' : '精确值'" clearable style="width:145px" />
          </el-form-item>
          <el-form-item>
            <el-button v-if="multiOrgReadOnly" size="small" type="primary" plain @click="queryMultiOrgData">查询</el-button>
            <el-button size="small" @click="resetDetailFilters">重置筛选</el-button>
            <span v-if="multiOrgReadOnly" class="rpt-secondary filter-hit-hint">命中 <strong class="rpt-num-inline">{{ detailServerTotal }}</strong> 条</span>
            <span v-else class="rpt-secondary filter-hit-hint">
              仅筛选显示（命中 <strong class="rpt-num-inline">{{ filteredRows.length }}</strong> / 共 <span class="rpt-num-inline">{{ tableRows.length }}</span> 条，保留完整填报记录）
            </span>
          </el-form-item>
        </el-form>
      </div>

      <!-- 真·多级合并表头 + 类型化单元格控件 + 错误红框（1920 弹性视口高度） -->
      <DynamicReportTable
        v-if="activeBlock"
        ref="reportTableRef"
        :block="activeBlock"
        :rows="pagedRows"
        :editable="canModifyRows"
        :row-editable="canModifySourceRows"
        :enums="session.enums"
        :issue-map="activeBlockIssueMap"
        :selectable="isDetailSelectable"
        :show-org-column="multiOrgReadOnly"
        :show-row-delete="activeBlock.tableType === 'DETAIL' && canModifyRows"
        :max-height="workspaceTableMaxHeight"
        @cell-change="onCellChange"
        @bulk-paste="onBulkPaste"
        @delete-row="onDeleteDetailRow"
        @selection-change="onTableSelectionChange"
      />

      <!-- 明细与多单位合并查看分页器 -->
      <div v-if="(activeBlock?.tableType === 'DETAIL' && activeBlock?.queryConfig?.pagination !== false) || (multiOrgReadOnly && detailServerTotal > detailPageSize)" class="pager-bar">
        <span class="rpt-secondary">
          提报前强校验：<strong>{{ detail.requireValidation ? '开启' : '关闭' }}</strong>
          <span v-if="detail.delegatedFill" class="meta-sep">上级代填：<strong>{{ detail.allowProxyFill === false ? '禁止' : '允许' }}</strong></span>
          <span v-if="detail.lastFetchTime" class="meta-sep">最近取数：<span class="rpt-num-inline">{{ detail.lastFetchTime }}</span></span>
        </span>
        <el-pagination
          :current-page="detailPageNum"
          :page-size="detailPageSize"
          :page-sizes="activeBlock?.queryConfig?.pageSizes || [20, 50, 100, 200, 500]"
          :total="detailServerTotal"
          layout="total, sizes, prev, pager, next"
          size="small"
          @current-change="onDetailPageChange"
          @size-change="onDetailPageSizeChange"
        />
      </div>
      <div v-else class="pager-bar">
        <span class="rpt-secondary">
          提报前强校验：<strong>{{ detail.requireValidation ? '开启' : '关闭' }}</strong>
          <span v-if="detail.delegatedFill" class="meta-sep">上级代填：<strong>{{ detail.allowProxyFill === false ? '禁止' : '允许' }}</strong></span>
          <span v-if="detail.lastFetchTime" class="meta-sep">最近取数：<span class="rpt-num-inline">{{ detail.lastFetchTime }}</span></span>
        </span>
        <div class="cell-legend-group" aria-label="单元格底色图例">
          <span class="legend-item"><i class="legend-swatch swatch-input" aria-hidden="true" />可编辑</span>
          <span class="legend-item"><i class="legend-swatch swatch-calc" aria-hidden="true" />计算结果</span>
          <span class="legend-item"><i class="legend-swatch swatch-error" aria-hidden="true" />校验出错</span>
        </div>
      </div>

      <!-- 单元格右上角标图例（色块 + 文字双通道提示） -->
      <div class="source-legend" aria-label="单元格数据来源角标图例">
        <span class="legend-title">数据来源角标：</span>
        <span class="legend-item"><i class="legend-corner corner-calc" aria-hidden="true" />公式计算</span>
        <span class="legend-item"><i class="legend-corner corner-override" aria-hidden="true" />人工覆盖公式</span>
        <span class="legend-item"><i class="legend-corner corner-fetched" aria-hidden="true" />外部接口取数</span>
        <span class="legend-item"><i class="legend-corner corner-agg" aria-hidden="true" />跨单位汇总</span>
        <span class="rpt-muted legend-shortcut">（提示：支持 Tab / Enter 移动单元格、Excel 区域复制粘贴、Ctrl+S 快捷保存）</span>
      </div>

      <!-- 底部校验摘要 (F-05) -->
      <div v-if="valResult" class="val-summary-bar" :class="{ 'has-err': !valResult.passed, 'has-warn': valResult.passed && (valResult.issueCount || 0) > 0 }" role="status" aria-live="polite">
        <span v-if="valResult.passed && !(valResult.issueCount > 0)">✓ 整表校验通过（修订 #<span class="rpt-num-inline">{{ valResult.dataRev }}</span>）</span>
        <span v-else-if="valResult.passed">
          校验通过，存在 <strong class="rpt-num-inline">{{ valResult.issueCount }}</strong> 项警告提示（允许提报）。
          <el-button link type="warning" size="small" @click="valVisible = true">查看警告明细</el-button>
        </span>
        <span v-else>
          校验未通过：共发现 <strong class="rpt-num-inline">{{ valResult.issueCount }}</strong> 项问题（含 <strong class="rpt-num-inline">{{ valBlockingCount }}</strong> 项阻断错误），出错单元格已红框高亮。
          <el-button link type="danger" size="small" @click="valVisible = true">查看并定位全部问题</el-button>
        </span>
      </div>
    </el-card>

    <!-- 校验问题弹窗（支持一键定位数据块 F-05 与涉及数据溯源预览 AT78） -->
    <el-dialog v-model="valVisible" title="整表校验结果（不改写企业原值）" width="900px" close-on-press-escape>
      <el-alert
        :type="!valResult?.passed ? 'error' : ((valResult?.issueCount || 0) > 0 ? 'warning' : 'success')"
        :closable="false"
        class="dialog-alert"
        :title="!valResult?.passed
          ? `整表校验未通过：共发现 ${valResult?.issueCount || 0} 项问题（含 ${valBlockingCount} 项阻断错误），修复后才能提报`
          : ((valResult?.issueCount || 0) > 0
            ? `整表校验通过（含 ${valResult?.issueCount} 项警告提示，允许提报）`
            : '整表校验全部通过！')"
      />
      <el-alert
        v-if="(valResult?.unverifiedChildCount || 0) > 0"
        type="warning"
        show-icon
        :closable="false"
        class="dialog-alert"
        :title="`实时穿透提示：本次跨单位校验引用了 ${valResult.unverifiedChildCount} 家尚未审核通过的下级单位最新保存数据（${(valResult.unverifiedChildren || []).map((c: any) => c.compName || c.compId).join('、')}）。`"
      />
      <el-table v-if="valResult?.issues?.length" :data="valResult.issues" border size="small" max-height="420">
        <el-table-column label="等级" width="96" align="center">
          <template #default="{ row }">
            <span class="rpt-badge" :class="isBlockingIssue(row.severity) ? 'rpt-badge--exceed' : 'rpt-badge--warning'">
              {{ isBlockingIssue(row.severity) ? '错误(阻断)' : '警告' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="blockKey" label="数据块" width="105" show-overflow-tooltip>
          <template #default="{ row }"><span class="rpt-code">{{ row.blockKey }}</span></template>
        </el-table-column>
        <el-table-column label="项目/记录" width="105" show-overflow-tooltip>
          <template #default="{ row }"><span class="rpt-code">{{ row.itemKey || row.recordKey }}</span></template>
        </el-table-column>
        <el-table-column prop="message" label="问题描述" min-width="220" />
        <el-table-column label="核对拆解" width="185" show-overflow-tooltip>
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
              @click="jumpToIssue(row)"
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
    </el-dialog>

    <!-- 校验涉及数据溯源预览抽屉 (CR-004 / AT78) -->
    <el-drawer v-model="sourcePreviewVisible" title="校验规则涉及报表数据预览" size="65%" destroy-on-close>
      <div v-if="activeIssue" style="display:flex;flex-direction:column;gap:12px">
        <el-descriptions :column="3" border size="small">
          <el-descriptions-item label="规则名称">{{ activeIssue.ruleName || activeIssue.ruleKey || '-' }}</el-descriptions-item>
          <el-descriptions-item label="目标位置">
            <span class="rpt-code">{{ activeIssue.blockKey }} / {{ activeIssue.itemKey || activeIssue.recordKey }} / {{ activeIssue.fieldKey }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="容差">{{ activeIssue.tolerance ?? '0.01' }}</el-descriptions-item>
          <el-descriptions-item label="实际值"><strong class="rpt-num-inline">{{ activeIssue.actualValue ?? '空' }}</strong></el-descriptions-item>
          <el-descriptions-item label="核对关系与核对值">
            <strong class="rpt-num-inline">{{ activeIssue.operator || '=' }} {{ activeIssue.expectedValue ?? '空' }}</strong>
          </el-descriptions-item>
          <el-descriptions-item label="差额"><strong class="rpt-num-inline">{{ activeIssue.diffValue ?? '-' }}</strong></el-descriptions-item>
          <el-descriptions-item label="规则公式" :span="3">
            <span class="rpt-code">{{ activeIssue.expressionText || '-' }}</span>
          </el-descriptions-item>
        </el-descriptions>

        <el-tabs v-model="activeSourceAlias" @tab-change="loadSourcePreviewPage(1)">
          <el-tab-pane
            v-for="s in activeIssue.sources || []"
            :key="s.alias"
            :name="s.alias"
            :label="`${s.alias}: ${s.sourceLabel || [s.sourceTmplName, s.sourceBlockName, s.fieldName].filter(Boolean).join(' · ') || s.sourceKind} (${orgScopeLabel(s.orgScope)}) = ${s.evaluatedValue ?? s.computedValue ?? '空'}`"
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
          max-height="420"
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

        <div v-if="(sourcePreviewData?.total || 0) > sourcePreviewPageSize" style="display:flex;justify-content:flex-end">
          <el-pagination
            small
            layout="total, prev, pager, next"
            :total="sourcePreviewData.total"
            :page-size="sourcePreviewPageSize"
            :current-page="sourcePreviewPageNum"
            @current-change="loadSourcePreviewPage"
          />
        </div>
      </div>
    </el-drawer>

    <!-- 整表提报弹窗 -->
    <el-dialog v-model="submitVisible" title="整表提报审批" width="460px" close-on-press-escape>
      <el-form label-width="105px" size="small">
        <el-form-item label="首次提报口径" v-if="detail.processNode === 'DRAFT'">
          <el-radio-group v-model="submitBasis">
            <el-radio value="MANAGEMENT">管理口径 (管理审核→复核→法人)</el-radio>
            <el-radio value="LEGAL">法人口径 (法人审核→复核→办结)</el-radio>
          </el-radio-group>
        </el-form-item>
        <div v-else class="submit-basis-note">
          当前将沿用既定口径（<strong>{{ reportBasisLabel(detail.reportBasis) }}</strong>）提报整张资料全部数据块。
        </div>
      </el-form>
      <template #footer>
        <el-button @click="submitVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="doSubmit">确认整表提报</el-button>
      </template>
    </el-dialog>

    <!-- 接口取数预览弹窗（含样例数据表 F-10） -->
    <el-dialog v-model="fetchVisible" title="预置接口取数（拉取暂存 → 样例预检 → 原子提交）" width="780px" close-on-press-escape>
      <el-alert
        v-if="activeLockedFetchRoute"
        type="warning"
        show-icon
        :closable="false"
        class="dialog-alert"
        :title="`当前监审数据版本已绑定取数方案「${activeLockedFetchRoute.profileName}」，本数据块强制锁定取数规则「${fetchRuleLabel}」，接口「${fetchRuleInterfaceLabel}」。`"
      />
      <el-alert
        v-else
        type="info"
        show-icon
        :closable="false"
        class="dialog-alert"
        :title="`当前数据版本未绑定取数方案，按本数据块默认取数规则执行：「${fetchRuleLabel}」。`"
      />
      <el-form label-width="110px" size="small">
        <el-form-item label="执行取数规则">
          <el-input :model-value="fetchRuleLabel" readonly />
        </el-form-item>
        <el-form-item label="取数接口">
          <el-input :model-value="fetchRuleInterfaceLabel" readonly />
        </el-form-item>
        <el-form-item label="模拟接口场景">
          <el-select v-model="fetchMockScenario" style="width:100%">
            <el-option value="NORMAL" label="正常返回数据" />
            <el-option value="EMPTY_RESULT" label="成功返回零条（测试空集策略）" />
            <el-option value="MISSING_FIELD" label="缺少契约字段（测试失败保留原值）" />
            <el-option value="API_ERROR" label="接口超时/报错（测试不误当空集）" />
          </el-select>
        </el-form-item>
      </el-form>
      <el-button type="primary" plain size="small" :disabled="!activeFetchPlan || fetchRuleMissing" @click="runFetchPreview" class="dialog-alert">
        1. 拉取并预检预览
      </el-button>
      <el-alert
        v-if="fetchRuleMissing"
        type="error"
        show-icon
        :closable="false"
        class="dialog-alert"
        title="取数方案锁定的规则不在当前模板版本中，请先换版或调整取数方案后再取数。"
      />
      <div v-if="fetchPreview">
        <el-descriptions :column="4" border size="small" class="dialog-alert">
          <el-descriptions-item label="接口返回"><span class="rpt-num-inline">{{ fetchPreview.sourceRowCount }} 条</span></el-descriptions-item>
          <el-descriptions-item label="拟新增"><span class="rpt-num-inline">{{ fetchPreview.insertCount }}</span></el-descriptions-item>
          <el-descriptions-item label="拟更新"><span class="rpt-num-inline">{{ fetchPreview.updateCount }}</span></el-descriptions-item>
          <el-descriptions-item label="拟清/删"><span class="rpt-num-inline">{{ fetchPreview.clearFieldCount }} / {{ fetchPreview.deleteCount }}</span></el-descriptions-item>
        </el-descriptions>
        <div v-if="fetchPreview.sampleRows?.length">
          <div class="sample-heading">映射结果样例预览（前 {{ fetchPreview.sampleRows.length }} 条）：</div>
          <el-table :data="fetchPreview.sampleRows" border size="small" max-height="240">
            <el-table-column v-for="col in fetchPreview.previewFields || []" :key="col" :prop="col" :label="col" min-width="110" show-overflow-tooltip />
          </el-table>
        </div>
      </div>
      <template #footer>
        <el-button @click="fetchVisible = false">关闭</el-button>
        <el-button type="primary" :loading="committingFetch" :disabled="!fetchPreview" @click="commitFetch">2. 确认原子写入</el-button>
      </template>
    </el-dialog>

    <!-- 跨单位汇总增强弹窗（模式切换 + 候选单位实时资格徽标 F-08） -->
    <el-dialog v-model="aggVisible" title="跨单位汇总（采用当天生效组织树 · 禁止上下级混选）" width="720px" close-on-press-escape>
      <el-form label-width="115px" size="small" class="dialog-alert">
        <el-form-item label="来源单位模式">
          <el-radio-group v-model="aggMode" @change="onAggModeChange">
            <el-radio value="DIRECT">直属下级逐级汇总</el-radio>
            <el-radio value="SPECIFIED">指定下级单位汇总</el-radio>
          </el-radio-group>
          <el-tag size="small" type="info" effect="plain" class="rpt-num-inline" style="margin-left:12px">
            组织关系日期：{{ aggCandidatesInfo.effectiveDate }}
          </el-tag>
        </el-form-item>
      </el-form>

      <el-table :data="aggCandidatesInfo.candidates || []" border size="small" max-height="240" class="dialog-alert">
        <el-table-column label="选" width="46" align="center">
          <template #default="{ row }">
            <el-checkbox
              :model-value="aggCompIds.includes(row.compId)"
              :disabled="aggMode === 'DIRECT'"
              :aria-label="`选择候选下级单位 ${row.compName}`"
              @change="(checked: any) => toggleAggComp(row.compId, !!checked)"
            />
          </template>
        </el-table-column>
        <el-table-column prop="compName" label="候选下级单位" min-width="155" show-overflow-tooltip />
        <el-table-column label="层级" width="88" align="center">
          <template #default="{ row }">{{ row.isDirectChild ? '直属下级' : '间接下级' }}</template>
        </el-table-column>
        <el-table-column label="实时取数资格" min-width="210">
          <template #default="{ row }">
            <span class="rpt-badge" :class="row.qualified ? 'rpt-badge--normal' : 'rpt-badge--warning'">
              {{ row.qualified ? '具备资格' : '暂不可用' }}
            </span>
            <span class="rpt-secondary" style="margin-left:6px">{{ row.reason }}</span>
          </template>
        </el-table-column>
      </el-table>

      <el-button type="primary" plain size="small" @click="runAggPreview" class="dialog-alert">1. 汇总预检（校验组织树与资格）</el-button>
      <div v-if="aggPreview">
        <el-alert :type="aggPreview.allUnavailable ? 'error' : (aggPreview.complete ? 'success' : 'warning')"
          :closable="false" :title="aggPreview.message" />
        <el-table v-if="aggPreviewRows.length" :data="aggPreviewRows" size="small" border max-height="200"
          class="rpt-agg-preview-rows">
          <el-table-column prop="compName" label="单位" min-width="140" show-overflow-tooltip />
          <el-table-column prop="status" label="状态" min-width="140" show-overflow-tooltip />
        </el-table>
      </div>
      <template #footer>
        <el-button @click="aggVisible = false">关闭</el-button>
        <el-button type="primary" :loading="aggregating" :disabled="!detail.writable || !aggPreview || aggPreview.allUnavailable" @click="runAggExecute">
          {{ aggPreview?.complete ? '2. 执行完整汇总' : '2. 先保存不完整草稿' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 标准 Excel 回导弹窗 -->
    <el-dialog v-model="importVisible" :title="`标准 Excel 回导 — ${activeBlock?.blockName || ''}`" width="580px" close-on-press-escape @closed="resetImportDialog">
      <el-alert v-if="multiOrgReadOnly" type="warning" :closable="false" class="dialog-alert"
        title="当前为多单位覆盖更新模式（禁止导入新增）：请先导出本块标准Excel（多单位可回导），仅修改需要更新的已有行后上传；未改动行自动跳过，若改动了已提报或已冻结单位的行将被拦截。" />
      <el-alert v-else-if="excelImportPolicy === 'UPDATE_ONLY'" type="warning" :closable="false" class="dialog-alert"
        title="当前明细块仅允许覆盖更新已有行（禁止导入新增）：请先导出本块标准Excel，仅修改已有行后回导；新增行将被拦截，未出现的已有行保持不变。" />
      <el-alert v-else type="info" :closable="false" class="dialog-alert"
        title="请先在本数据块点击“导出本块标准Excel”或“下载空白导入模板”，离线编辑后回导至本块（不支持上传整表多块文件或其他块文件）。" />
      <el-form label-width="120px" size="small">
        <el-form-item v-if="activeBlock?.tableType === 'DETAIL'" label="明细导入模式">
          <el-tag v-if="multiOrgReadOnly || excelImportPolicy === 'UPDATE_ONLY'" type="warning" effect="plain">
            {{ multiOrgReadOnly ? '多单位覆盖更新已有行（按隐藏主键与行指纹匹配，禁止新增）' : '仅覆盖更新已有行（按隐藏主键匹配，禁止新增）' }}
          </el-tag>
          <el-radio-group v-else v-model="detailImportMode" @change="resetImportDialog">
            <el-radio value="UPDATE_ONLY">覆盖更新已有行</el-radio>
            <el-radio value="SYNC_KEYS">按主键同步增删改</el-radio>
            <el-radio value="REPLACE_PERIOD">清空当期覆盖</el-radio>
            <el-radio value="APPEND">追加</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="!multiOrgReadOnly && excelImportPolicy === 'FULL' && detailImportMode === 'SYNC_KEYS' && activeBlock?.tableType === 'DETAIL'" label="业务主键字段">
          <el-select v-model="importKeyFields" multiple clearable placeholder="留空按隐藏记录键同步；选择字段按组合业务键精准同步" style="width:100%" @change="resetImportDialog">
            <el-option v-for="f in activeBlock?.fields || []" :key="f.fieldCode" :label="`${f.fieldName} (${f.fieldCode})`" :value="f.fieldCode" />
          </el-select>
        </el-form-item>
        <el-form-item label="上传标准Excel">
          <label class="file-picker-label">
            <span class="file-picker-btn">选择标准 Excel 文件 (.xlsx)</span>
            <input
              ref="importFileInputRef"
              type="file"
              accept=".xlsx"
              aria-label="选择要回导的标准 Excel 文件"
              class="sr-only-input"
              @change="onFileSelect"
            />
          </label>
        </el-form-item>
      </el-form>
      <el-alert v-if="importPreview" type="success" :closable="false" :title="importPreviewSummary" />
      <el-alert v-if="importPreview?.clearedFields?.length" type="warning" :closable="false" class="dialog-alert"
        :title="`以下 ${importPreview.clearedFields.length} 列在文件中不存在，本次覆盖将清空其原有值：${clearedFieldNames}`" />
      <el-alert v-if="importPreview?.ignoredFields?.length" type="info" :closable="false" class="dialog-alert"
        :title="`以下 ${importPreview.ignoredFields.length} 列为只读/公式列，文件中的值将被忽略：${ignoredFieldNames}`" />
      <template #footer>
        <el-button @click="importVisible = false">关闭</el-button>
        <el-button type="primary" :loading="committingImport" :disabled="!importPreview" @click="commitImport">确认回导写入</el-button>
      </template>
    </el-dialog>

    <!-- 审批时间线弹窗 (F-11) -->
    <el-dialog v-model="histVisible" title="整表审批轮次与操作时间线" width="780px" close-on-press-escape>
      <el-table :data="historyList" border size="small" max-height="420">
        <el-table-column prop="roundNo" label="轮次" width="60" align="center">
          <template #default="{ row }"><span class="rpt-num-inline">{{ row.roundNo }}</span></template>
        </el-table-column>
        <el-table-column label="轮次状态" width="98" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="roundStateTagType(row.roundState)">{{ roundStateLabel(row.roundState) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="动作" width="98" align="center">
          <template #default="{ row }">
            <el-tag size="small" effect="plain" :type="actionTypeTagType(row.actionType)">{{ actionTypeLabel(row.actionType) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="原节点" width="120" align="center">
          <template #default="{ row }">{{ nodeLabel(row.fromNode) }}</template>
        </el-table-column>
        <el-table-column label="目标节点" width="120" align="center">
          <template #default="{ row }">{{ nodeLabel(row.toNode) }}</template>
        </el-table-column>
        <el-table-column prop="operator" label="办理人" width="95" show-overflow-tooltip />
        <el-table-column prop="reason" label="意见/说明" min-width="150" show-overflow-tooltip />
        <template #empty>
          <div class="rpt-empty">
            <p class="rpt-empty-title">暂无审批办理记录</p>
          </div>
        </template>
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch, type Ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../../api/client'
import {
  actionTypeLabel,
  actionTypeTagType,
  emptyPolicyLabel,
  nodeLabel,
  reportBasisLabel,
  roundStateLabel,
  roundStateTagType,
  writeStrategyLabel
} from '../../utils/labels'
import { useSessionStore } from '../../stores/session'
import DynamicReportTable from '../../components/DynamicReportTable.vue'
import QueryMaterialPanel from './QueryMaterialPanel.vue'
import { exportRowsToCsv } from '../../utils/headerTree'
import { collectAllDetailRows } from '../../utils/csvExportIntegrity'
import { confirmAction } from '../../utils/confirmAction'
import { aggregatePreviewRows } from '../../utils/aggregatePreview'

const route = useRoute()
const router = useRouter()
const session = useSessionStore()
const relUnitGid = computed(() => String(route.params.relUnitGid))

const detail = ref<any>(null)
const loadingDetail = ref(true)
const loadError = ref('')
let retryParams: [string?, number?, number?] = []
let detailRequest = 0
let disposed = false
const activeBlockKey = ref('')
const activePeriodKey = ref('')
const tableRows = ref<any[]>([])
const deletedKeys = ref<string[]>([])
const dirty = ref(false)
const savingBlock = ref(false)
const calculating = ref(false)
const validating = ref(false)
const submitting = ref(false)
const withdrawing = ref(false)
const committingFetch = ref(false)
const aggregating = ref(false)
const committingImport = ref(false)
const locatingIssue = ref(false)
const workspaceBusy = computed(() => loadingDetail.value || savingBlock.value || calculating.value
  || validating.value || submitting.value || withdrawing.value || committingFetch.value
  || aggregating.value || committingImport.value || locatingIssue.value)
const reportTableRef = ref<InstanceType<typeof DynamicReportTable> | null>(null)
const showDetailFilters = ref(true)

const activeFilterCount = computed(() =>
  Object.values(detailFilters).filter((v) => v !== null && v !== undefined && String(v).trim() !== '').length
)

const workspaceTableMaxHeight = computed(() => {
  let offset = 376
  if (activeBlock.value?.reportInfo?.instructions) offset += 44
  if (activeBlock.value?.tableType === 'DETAIL' && queryableFields.value.length && showDetailFilters.value) {
    offset += 68
  }
  if (valResult.value) offset += 48
  return `calc(100vh - ${offset}px)`
})

function nodeBadgeClass(node?: string) {
  if (node === 'COMPLETED') return 'rpt-badge--approved'
  if (node?.includes('AUDIT') || node?.includes('REVIEW')) return 'rpt-badge--warning'
  if (node?.includes('FILL')) return 'rpt-badge--add'
  return 'badge-neutral'
}

async function runAction(pending: Ref<boolean>, action: (isCurrent: () => boolean) => Promise<void>) {
  if (workspaceBusy.value || loadError.value || !detail.value) return
  const gid = relUnitGid.value
  const block = activeBlockKey.value
  pending.value = true
  try {
    await action(() => !disposed && relUnitGid.value === gid && activeBlockKey.value === block)
  } finally {
    pending.value = false
  }
}

function onBulkPaste({ updatedCount }: { updatedCount: number }) {
  ElMessage.success(`已粘贴填充 ${updatedCount} 个可编辑单元格`)
}

function formatTime(value: string | number | null) {
  if (value == null) return '时间未知'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? String(value) : date.toLocaleString('zh-CN', { hour12: false })
}

// 页内单位多选状态
const selectedWorkspaceCompIds = ref<string[]>([])
const multiOrgReadOnly = computed(() => allowMultiOrg.value && selectedWorkspaceCompIds.value.length > 1)

const blockOrgSelections = ref<Record<string, string[]>>({})
const siblingCompIds = computed<string[]>(() => (detail.value?.siblingInstances || []).map((s: any) => s.compId))
let pendingUnitSwitch: { gid: string, blockKey: string, compId: string } | undefined

const activeBlock = computed(() =>
  detail.value?.template?.blocks?.find((b: any) => b.blockKey === activeBlockKey.value)
)
const isDrilldownMode = computed(() => route.query.drilldown === '1')
const isQueryBlock = computed(() => activeBlock.value?.tableType === 'QUERY')
const allowMultiOrg = computed(() => !isQueryBlock.value && (!!activeBlock.value?.queryConfig?.allowMultiOrgSelect || isDrilldownMode.value))
// @feature fill-workspace @rule AT80
// 上级代填禁用时：非本单位实例整表只读；多单位协同模式下仅下级单位的数据行只读，本单位行仍可编辑
const proxyFillForbidden = computed(() => detail.value?.allowProxyFill === false)
const selfCompId = computed(() => session.org?.compId || '')
const proxyFillBlocked = computed(() => {
  const d = detail.value
  if (!d || !proxyFillForbidden.value) return false
  if (!selfCompId.value) return !!d.delegatedFill
  return d.sourceCompId !== selfCompId.value
})
function rowProxyFillBlocked(row: any) {
  if (!proxyFillForbidden.value) return false
  const self = selfCompId.value
  return !!self && !!row?.sourceCompId && row.sourceCompId !== self
}
const canModifySourceRows = (row: any) => !rowProxyFillBlocked(row)
const selectedRowsBlocked = computed(() => selectedRows.value.some(rowProxyFillBlocked))
const proxyFillBlockedUnitNames = computed(() => {
  if (!proxyFillForbidden.value || !selfCompId.value) return [] as string[]
  return (detail.value?.siblingInstances || [])
    .filter((s: any) => s.compId !== selfCompId.value && selectedWorkspaceCompIds.value.includes(s.compId))
    .map((s: any) => s.compName || s.compId)
})
// NO_BUSINESS：资料已声明无相关业务，服务端拒绝一切带数据的写入，前端同步置灰输入区与写入类入口（CR-006 4.4）
const noBusinessDeclared = computed(() => detail.value?.businessState === 'NO_BUSINESS')
const canEdit = computed(() => !!detail.value?.writable && !multiOrgReadOnly.value && !noBusinessDeclared.value)
// A07/F05：多单位协同同样受冻结/审批节点只读约束，主单位不可写时不得放开单元格编辑
const canModifyRows = computed(() => !isQueryBlock.value && !proxyFillBlocked.value && !!detail.value?.writable
  && !noBusinessDeclared.value)
const isPureQueryMaterial = computed(() => {
  const blks = detail.value?.template?.blocks || []
  return blks.length > 0 && blks.every((b: any) => b.tableType === 'QUERY')
})
const canShowSave = computed(() => !isQueryBlock.value)
const canShowCalc = computed(() => {
  const b = activeBlock.value
  if (!b || b.tableType === 'QUERY') return false
  return (b.rules || []).some((r: any) => r.rulePurpose === 'CALC')
})
const canShowValidate = computed(() => {
  if (isPureQueryMaterial.value) return false
  if (detail.value?.requireValidation) return true
  const blks = detail.value?.template?.blocks || []
  for (const b of blks) {
    if (b.tableType === 'QUERY') continue
    if ((b.rules || []).some((r: any) => r.rulePurpose === 'VALIDATE')) return true
    if (!b.reportInfo?.presetTable) {
      if ((b.fields || []).some((f: any) => f.required && !['ITEM_CODE', 'ITEM_NAME'].includes(f.role))) return true
      if ((b.items || []).some((it: any) => Object.values(it.cellConfig || {}).some((cc: any) => cc?.required))) return true
    }
  }
  return false
})
const canShowFetch = computed(() => {
  const b = activeBlock.value
  if (!b || b.tableType === 'QUERY') return false
  return (b.fetchPlans || []).length > 0
})
const canShowAggregate = computed(() => {
  const b = activeBlock.value
  if (!b || b.tableType !== 'DIMENSION') return false
  return !!b.unitAggregation?.enabled && !b.unitAggregation?.forbidden && !b.reportInfo?.presetTable
})
const canShowMaterialExport = computed(() => (detail.value?.template?.blocks || [])
  .some((block: any) => (block.fields || []).some((field: any) => field.exportable !== false)))
const canShowBlockExport = computed(() => {
  const fields = activeBlock.value?.fields || []
  return fields.some((f: any) => f.exportable !== false)
})
const hasDynamicHeaderExport = computed(() =>
  (detail.value?.template?.blocks || []).some((b: any) => b.reportInfo?.dynamicHeaderExport?.enabled)
)
const csvExportLabel = computed(() => {
  if (activeBlock.value?.tableType === 'DIMENSION') return '导出CSV'
  return activeBlock.value?.queryConfig?.exportAll === false ? '导出CSV(当前页)' : '导出CSV(全量)'
})
// @feature fill-workspace @rule AT70 @rule AT72
const allowManualAdd = computed(() => activeBlock.value?.queryConfig?.allowManualAdd !== false)
const excelImportPolicy = computed<'FULL' | 'UPDATE_ONLY' | 'DISABLED'>(() => {
  const b = activeBlock.value
  if (!b || b.tableType !== 'DETAIL') return 'FULL'
  const raw = b.queryConfig?.excelImportPolicy
  if (raw === 'FULL' || raw === 'UPDATE_ONLY' || raw === 'DISABLED') return raw
  return b.queryConfig?.allowExcelImport === false ? 'DISABLED' : 'FULL'
})
const canShowBlockImport = computed(() => !!activeBlock.value && !isQueryBlock.value
  && excelImportPolicy.value !== 'DISABLED')
const canImportInCurrentView = computed(() => {
  if (!canShowBlockImport.value) return false
  if (multiOrgReadOnly.value) return activeBlock.value?.tableType === 'DETAIL'
  return !!detail.value?.writable
})
const blockExcelExportLabel = computed(() => {
  if (!multiOrgReadOnly.value) return '导出本块标准Excel'
  return activeBlock.value?.tableType === 'DETAIL' && excelImportPolicy.value !== 'DISABLED'
    ? '导出本块标准Excel(多单位可回导)'
    : '导出本块合并Excel(只读)'
})
const blockExcelImportLabel = computed(() => {
  if (!multiOrgReadOnly.value) return '标准Excel回导'
  return activeBlock.value?.tableType === 'DETAIL'
    ? '标准Excel回导(多单位覆盖更新)'
    : '标准Excel回导（多单位态不可用，请先点“仅本级”）'
})
const canShowBlankTemplate = computed(() => activeBlock.value?.tableType === 'DETAIL'
  && canShowBlockExport.value && excelImportPolicy.value === 'FULL' && !multiOrgReadOnly.value)
const canShowNoBusiness = computed(() => !isPureQueryMaterial.value)
const canShowFreeze = computed(() => !isPureQueryMaterial.value)
const canShowSubmit = computed(() => !isPureQueryMaterial.value && !!detail.value?.writable)
const canShowWithdraw = computed(() => !isPureQueryMaterial.value && ['MGMT_AUDIT', 'LEGAL_AUDIT'].includes(detail.value?.processNode))
const isDetailSelectable = computed(() => activeBlock.value?.tableType === 'DETAIL' && !!activeBlock.value?.queryConfig?.multiple)
const canShowBatchDelete = computed(() => isDetailSelectable.value && canModifyRows.value)
const activeFixedParams = computed(() =>
  (activeBlock.value?.queryConfig?.fixedParams || []).filter((fp: any) => fp?.paramKey && String(fp.paramKey).trim())
)
const selectedRows = ref<any[]>([])
const currentBlockState = computed(() => detail.value?.blockStates?.[activeBlockKey.value])

// 明细服务端真分页（统一使用 pageNum / pageSize 参数，消除 100 行截断）
const detailFilters = reactive<Record<string, any>>({})
const detailPageNum = ref(1)
const detailPageSize = ref(50)
const detailServerTotal = ref(0)

const queryableFields = computed(() =>
  (activeBlock.value?.fields || []).filter((f: any) => f.queryable)
)
function enumOptions(code: string) {
  return session.enums.find((e) => e.code === code)?.options || []
}
const appliedFilters = ref<Record<string, unknown>>({})
function clearDetailFilters() {
  appliedFilters.value = {}
  Object.keys(detailFilters).forEach((k) => delete detailFilters[k])
}
function resetDetailFilters() {
  clearDetailFilters()
  if (multiOrgReadOnly.value) {
    void loadMultiOrgData(1)
    return
  }
  detailPageNum.value = 1
}

function filterDetailRows(rows: any[]) {
  if (activeBlock.value?.tableType !== 'DETAIL' || !queryableFields.value.length) return rows
  return rows.filter((row) => {
    for (const f of queryableFields.value) {
      const fc = f.fieldCode
      const mode = f.queryMode || 'EQ'
      const val = row.values?.[fc]
      if (mode === 'RANGE') {
        const mn = detailFilters[fc + '_min']
        const mx = detailFilters[fc + '_max']
        if (!mn && !mx) continue
        if (val === '' || val == null) return false
        const nv = Number(val)
        if (!Number.isNaN(nv)) {
          if (mn && nv < Number(mn)) return false
          if (mx && nv > Number(mx)) return false
        }
      } else {
        const fv = detailFilters[fc]
        if (!fv) continue
        const sv = String(val ?? '')
        if (mode === 'LIKE') {
          if (!sv.toLowerCase().includes(String(fv).toLowerCase())) return false
        } else if (sv !== String(fv)) {
          return false
        }
      }
    }
    return true
  })
}

const filteredRows = computed(() => {
  if (multiOrgReadOnly.value) return tableRows.value
  return filterDetailRows(tableRows.value)
})

const pagedRows = computed(() => {
  // 服务端已按 pageNum / pageSize 精确分页返回当前页，此处直接展示过滤后当前页行
  return filteredRows.value
})

// 校验错误单元格高亮映射 (F-05)
const valVisible = ref(false)
const valResult = ref<any>(null)
function isBlockingIssue(severity?: string) {
  const s = String(severity || '').trim().toUpperCase()
  return s === 'BLOCKING' || s === 'ERROR'
}
const valBlockingCount = computed(() => {
  if (valResult.value?.blockingCount !== undefined) return Number(valResult.value.blockingCount)
  return (valResult.value?.issues || []).filter((i: any) => isBlockingIssue(i.severity)).length
})
const activeBlockIssueMap = computed(() => {
  const map: Record<string, string> = {}
  if (multiOrgReadOnly.value) return map
  for (const iss of valResult.value?.issues || []) {
    if (iss.blockKey && iss.blockKey !== activeBlockKey.value) continue
    const rk = iss.itemKey || iss.recordKey || '*'
    const fk = iss.fieldKey || '*'
    map[`${rk}::${fk}`] = iss.message
  }
  return map
})

async function loadDetail(blockKey?: string, targetPageNum?: number, targetPageSize?: number, mergedOnly = false) {
  const request = ++detailRequest
  const gid = relUnitGid.value
  const isCurrent = () => !disposed && request === detailRequest && gid === relUnitGid.value
  retryParams = [blockKey, targetPageNum, targetPageSize]
  loadingDetail.value = true
  loadError.value = ''
  try {
    if (mergedOnly) {
      return await fetchMergedPage(targetPageNum ?? 1, targetPageSize ?? detailPageSize.value, isCurrent)
    }
    return await fetchDetail(gid, isCurrent, blockKey, targetPageNum, targetPageSize)
  } catch (error) {
    if (isCurrent()) loadError.value = (error as { message?: string })?.message || '请稍后重试'
    return false
  } finally {
    if (isCurrent()) loadingDetail.value = false
  }
}

function retryDetail() {
  return loadDetail(...retryParams)
}

async function fetchDetail(gid: string, isCurrent: () => boolean, blockKey?: string, targetPageNum?: number, targetPageSize?: number) {
  const reqBlockKey = blockKey || activeBlockKey.value || undefined
  const reqPageNum = targetPageNum ?? 1
  const knownBlk = (detail.value?.template?.blocks || []).find((b: any) => b.blockKey === reqBlockKey)
  const knownNoPagination = knownBlk?.tableType === 'DETAIL' && knownBlk?.queryConfig?.pagination === false
  const reqPageSize = targetPageSize ?? (knownNoPagination ? 5000 : (knownBlk?.queryConfig?.defaultPageSize || detailPageSize.value || 50))
  let res: any = await api.get(`/materials/${gid}`, {
    params: {
      blockKey: reqBlockKey,
      periodKey: activePeriodKey.value || undefined,
      pageNum: reqPageNum,
      pageSize: reqPageSize
    }
  })
  if (!isCurrent()) return false
  // 首次加载或切块时，若模板关闭分页或配置了自定义 defaultPageSize 与当前请求页大小不一致，按模板配置精确拉取一次
  const loadedBlk = (res.template?.blocks || []).find((b: any) => b.blockKey === res.activeBlockKey)
  if (loadedBlk?.tableType === 'DETAIL' && targetPageSize === undefined) {
    const noPag = loadedBlk.queryConfig?.pagination === false
    const desiredSize = noPag ? 5000 : Number(loadedBlk.queryConfig?.defaultPageSize || 50)
    if (desiredSize !== reqPageSize && (noPag ? Number(res.data?.total ?? 0) > reqPageSize : desiredSize !== reqPageSize)) {
      res = await api.get(`/materials/${gid}`, {
        params: {
          blockKey: res.activeBlockKey,
          periodKey: activePeriodKey.value || res.periodKey || undefined,
          pageNum: reqPageNum,
          pageSize: desiredSize
        }
      })
      if (!isCurrent()) return false
    }
  }
  detail.value = res
  activeBlockKey.value = res.activeBlockKey
  activePeriodKey.value = res.periodKey
  const remembered = blockOrgSelections.value[res.activeBlockKey]
  const available = siblingCompIds.value
  let defaultMultiIds = available
  if (isDrilldownMode.value && typeof route.query.compIds === 'string' && route.query.compIds.trim()) {
    const scoped = route.query.compIds.split(',').map((s) => s.trim()).filter((id) => available.includes(id))
    if (scoped.length) defaultMultiIds = scoped
  }
  const ids = allowMultiOrg.value ? (remembered || defaultMultiIds).filter(id => available.includes(id)) : []
  selectedWorkspaceCompIds.value = ids.length ? ids : [res.sourceCompId]
  if (ids.length === 1 && ids[0] !== res.sourceCompId) {
    await onWorkspaceOrgSingleChange(ids[0])
    return false
  }
  if (allowMultiOrg.value) blockOrgSelections.value[res.activeBlockKey] = selectedWorkspaceCompIds.value
  tableRows.value = (res.data?.rows || []).map((r: any) => ({ ...r, values: { ...(r.values || {}) } }))
  detailServerTotal.value = Number(res.data?.total ?? tableRows.value.length)
  detailPageNum.value = Number(res.data?.pageNum ?? reqPageNum)
  const blkDefaultSize = activeBlock.value?.queryConfig?.defaultPageSize || 50
  detailPageSize.value = targetPageSize ?? (activeBlock.value?.tableType === 'DETAIL' ? Number(res.data?.pageSize ?? blkDefaultSize) : blkDefaultSize)
  deletedKeys.value = []
  selectedRows.value = []
  dirty.value = false
  session.setUnsaved(false)
  if (multiOrgReadOnly.value) {
    const size = loadedBlk?.queryConfig?.pagination === false && !targetPageSize ? 10000 : detailPageSize.value
    return fetchMergedPage(reqPageNum, size, isCurrent)
  }
  return true
}

async function onDetailPageChange(nextPageNum: number) {
  if (nextPageNum === detailPageNum.value) return
  const ok = await session.confirmDiscardIfDirty('切换分页')
  if (!ok) return
  if (multiOrgReadOnly.value) {
    await loadMultiOrgData(nextPageNum)
    return
  }
  await loadDetail(activeBlockKey.value, nextPageNum, detailPageSize.value)
}

async function onDetailPageSizeChange(nextPageSize: number) {
  const ok = await session.confirmDiscardIfDirty('调整每页条数')
  if (!ok) return
  if (multiOrgReadOnly.value) {
    await loadMultiOrgData(1, nextPageSize)
    return
  }
  await loadDetail(activeBlockKey.value, 1, nextPageSize)
}

async function onWorkspaceOrgSingleChange(compId: string) {
  const target = (detail.value?.siblingInstances || []).find((s: any) => s.compId === compId)
  if (!target || String(target.relUnitGid) === relUnitGid.value) return
  const ok = await session.confirmDiscardIfDirty(`切换到「${target.compName}」`)
  if (!ok) return
  pendingUnitSwitch = { gid: String(target.relUnitGid), blockKey: activeBlockKey.value, compId }
  try {
    await router.push(`/materials/${target.relUnitGid}`)
  } finally {
    pendingUnitSwitch = undefined
  }
}

// @feature fill-workspace @rule AT68
async function onWorkspaceOrgMultiChange(compIds: string[]) {
  const ids = compIds.length ? compIds : [detail.value.sourceCompId]
  if (ids.length === 1 && ids[0] !== detail.value.sourceCompId) return onWorkspaceOrgSingleChange(ids[0])
  if (ids.length === selectedWorkspaceCompIds.value.length && ids.every(id => selectedWorkspaceCompIds.value.includes(id))) return
  if (!await session.confirmDiscardIfDirty('切换查看单位')) return
  selectedWorkspaceCompIds.value = ids
  blockOrgSelections.value[activeBlockKey.value] = ids
  if (ids.length === 1) return loadDetail(activeBlockKey.value, 1)
  dirty.value = false
  deletedKeys.value = []
  return queryMultiOrgData()
}

function queryMultiOrgData() {
  appliedFilters.value = Object.fromEntries(Object.entries(detailFilters).filter(([, v]) => v != null && v !== ''))
  return loadMultiOrgData(1)
}

function multiOrgParams() {
  const params = new URLSearchParams({ blockKey: activeBlockKey.value, periodKey: detail.value.periodKey || 'TASK_PERIOD' })
  selectedWorkspaceCompIds.value.forEach(id => params.append('compIds', id))
  if (Object.keys(appliedFilters.value).length) params.set('filtersJson', JSON.stringify(appliedFilters.value))
  return params
}

function loadMultiOrgData(pageNum: number, pageSize = detailPageSize.value) {
  return loadDetail(activeBlockKey.value, pageNum, pageSize, true)
}

const multiOrgUnitRevs = ref<Record<string, { compId: string; dataRev: number; bindingRev: number }>>({})
const dirtyRowRefs = new Set<any>()
const deletedByUnit = ref<Record<string, string[]>>({})

function clearMultiOrgDirtyTracking() {
  dirtyRowRefs.clear()
  deletedByUnit.value = {}
}

async function fetchMergedPage(pageNum: number, pageSize: number, isCurrent: () => boolean) {
  const params = multiOrgParams()
  params.set('pageNum', String(pageNum))
  params.set('pageSize', String(pageSize))
  const merged: any = await api.get(`/materials/${relUnitGid.value}/multi-org-data`, { params })
  if (!isCurrent()) return false
  tableRows.value = (merged.rows || []).map((r: any) => ({ ...r, values: { ...(r.values || {}) } }))
  multiOrgUnitRevs.value = merged.unitRevs || {}
  clearMultiOrgDirtyTracking()
  detailServerTotal.value = merged.total
  detailPageNum.value = merged.pageNum
  detailPageSize.value = merged.pageSize
  selectedRows.value = []
  dirty.value = false
  session.setUnsaved(false)
  return true
}

// @feature fill-workspace @rule AT71
async function onSelectBlockChange(nextBlockKey: string) {
  if (nextBlockKey === activeBlockKey.value) return
  if (dirty.value && !await session.confirmDiscardIfDirty('切换数据块')) return
  clearDetailFilters()
  await loadDetail(nextBlockKey)
}

// @feature fill-workspace @rule AT84
async function onPeriodChange(nextPeriodKey: string) {
  if (!nextPeriodKey || nextPeriodKey === activePeriodKey.value) return
  if (!await session.confirmDiscardIfDirty('切换期间')) return
  activePeriodKey.value = nextPeriodKey
  clearDetailFilters()
  await loadDetail(activeBlockKey.value, 1)
}

function onCellChange(payload?: any) {
  if (payload?.row) dirtyRowRefs.add(payload.row)
  dirty.value = true
  session.setUnsaved(true, `${detail.value?.materialName} / ${activeBlock.value?.blockName}`)
}

function addDetailRow() {
  tableRows.value.push({ recordKey: '', values: {} })
  onCellChange()
}
async function onDeleteDetailRow({ row }: any) {
  try {
    await ElMessageBox.confirm('确定删除该条明细记录？（需点击“保存本块”后生效）', '删除明细行', { type: 'warning' })
  } catch {
    return
  }
  const realIdx = tableRows.value.indexOf(row)
  if (realIdx >= 0) {
    if (multiOrgReadOnly.value) {
      if (row.recordKey && row.relUnitGid != null) {
        const key = String(row.relUnitGid)
        deletedByUnit.value[key] = [...(deletedByUnit.value[key] || []), row.recordKey]
      }
      dirtyRowRefs.delete(row)
    } else if (row.recordKey) {
      deletedKeys.value.push(row.recordKey)
    }
    tableRows.value.splice(realIdx, 1)
    selectedRows.value = selectedRows.value.filter((r) => r !== row)
    onCellChange()
  }
}
function onTableSelectionChange(rows: any[]) {
  selectedRows.value = rows || []
}
async function batchDeleteSelectedRows() {
  if (!selectedRows.value.length) return
  try {
    await ElMessageBox.confirm(`确定批量删除选中的 ${selectedRows.value.length} 条明细记录？（需点击“保存本块”后生效）`, '批量删除明细行', { type: 'warning' })
  } catch {
    return
  }
  const toDel = new Set(selectedRows.value)
  for (const row of selectedRows.value) {
    if (multiOrgReadOnly.value) {
      if (row.recordKey && row.relUnitGid != null) {
        const key = String(row.relUnitGid)
        deletedByUnit.value[key] = [...(deletedByUnit.value[key] || []), row.recordKey]
      }
      dirtyRowRefs.delete(row)
    } else if (row.recordKey) {
      deletedKeys.value.push(row.recordKey)
    }
  }
  tableRows.value = tableRows.value.filter((r) => !toDel.has(r))
  selectedRows.value = []
  onCellChange()
}

// @feature fill-workspace @rule AT73
async function persistCurrentBlock(isCurrent: () => boolean) {
  if (multiOrgReadOnly.value) {
    const rowsByUnit = new Map<string, any[]>()
    for (const r of dirtyRowRefs) {
      if (!tableRows.value.includes(r)) continue
      const uid = String(r.relUnitGid ?? '')
      if (!uid) continue
      if (!rowsByUnit.has(uid)) rowsByUnit.set(uid, [])
      rowsByUnit.get(uid)!.push({
        recordKey: r.recordKey,
        itemKey: r.itemKey,
        itemCode: r.itemCode,
        expectedRowRev: r.rowRev || undefined,
        values: r.values
      })
    }
    const unitIds = new Set<string>([...rowsByUnit.keys(), ...Object.keys(deletedByUnit.value)])
    const units = Array.from(unitIds).map((uid) => {
      const rev = multiOrgUnitRevs.value[uid]
      return {
        relUnitGid: uid,
        expectedDataRev: rev?.dataRev,
        expectedBindingRev: rev?.bindingRev,
        rows: rowsByUnit.get(uid) || [],
        deleteRecordKeys: deletedByUnit.value[uid] || []
      }
    }).filter((u) => u.rows.length || u.deleteRecordKeys.length)
    if (!units.length) {
      dirty.value = false
      session.setUnsaved(false)
      ElMessage.info('没有需要保存的修改')
      return true
    }
    const saved: any = await api.patch(`/materials/${relUnitGid.value}/blocks/${activeBlockKey.value}/multi-org-save`, {
      periodKey: detail.value.periodKey,
      units
    })
    if (!isCurrent()) return false
    clearMultiOrgDirtyTracking()
    dirty.value = false
    session.setUnsaved(false)
    ElMessage.success(`多单位修改已保存（涉及 ${saved.affectedUnits ?? units.length} 家单位，更新 ${saved.upsertedCount ?? 0} 条 / 删除 ${saved.deletedCount ?? 0} 条）`)
    valResult.value = null
    return true
  }
  const saved: any = await api.patch(`/materials/${relUnitGid.value}/blocks/${activeBlockKey.value}`, {
    periodKey: detail.value.periodKey,
    expectedDataRev: detail.value.dataRev,
    expectedBindingRev: detail.value.bindingRev,
    rows: tableRows.value.map((r: any) => ({
      ...r,
      expectedRowRev: r.rowRev || undefined
    })),
    deleteRecordKeys: deletedKeys.value
  })
  if (!isCurrent()) return false
  deletedKeys.value = []
  detail.value.dataRev = saved.dataRev
  dirty.value = false
  session.setUnsaved(false)
  ElMessage.success('本块业务数据已保存')
  valResult.value = null
  return true
}

async function saveAndReload(isCurrent: () => boolean) {
  if (!await persistCurrentBlock(isCurrent)) return false
  if (multiOrgReadOnly.value) {
    return loadMultiOrgData(detailPageNum.value, detailPageSize.value)
  }
  return loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
}

async function saveCurrentBlock() {
  if (!canModifyRows.value || !canShowSave.value) return
  await runAction(savingBlock, async (isCurrent) => { await saveAndReload(isCurrent) })
}

async function runCalc() {
  if (!canEdit.value || !canShowCalc.value) return
  await runAction(calculating, async (isCurrent) => {
    if (dirty.value && !await persistCurrentBlock(isCurrent)) return
    try {
      const res: any = await api.post(`/materials/${relUnitGid.value}/calculate`, {
        blockKey: activeBlockKey.value,
        periodKey: detail.value.periodKey,
        expectedDataRev: detail.value.dataRev
      })
      if (!isCurrent()) return
      if ((res.unverifiedChildCount || 0) > 0) {
        const names = (res.unverifiedChildren || []).map((c: any) => c.compName || c.compId).join('、')
        ElMessage.warning(`计算完成（更新 ${res.updatedCells} 格），注意：引用了 ${res.unverifiedChildCount} 家未审核下级最新数据（${names}）`)
      } else {
        ElMessage.success(`计算完成：执行 ${res.evaluatedRules} 条规则，更新 ${res.updatedCells} 个单元格`)
      }
      valResult.value = null
    } finally {
      // 计算失败时也要取回已保存的行键与修订号。
      if (isCurrent()) await loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
    }
  })
}

async function runValidate() {
  if (!canShowValidate.value) return
  await runAction(validating, async (isCurrent) => {
    if (dirty.value && canEdit.value && !await saveAndReload(isCurrent)) return
    const result: any = await api.post(`/materials/${relUnitGid.value}/validate`, {
      periodKey: detail.value.periodKey
    })
    if (!isCurrent()) return
    valResult.value = result
    if (result.persisted) detail.value.blockStates = result.blockStates
    valVisible.value = true
  })
}

const sourcePreviewVisible = ref(false)
const sourcePreviewLoading = ref(false)
const activeIssue = ref<any>(null)
const activeSourceAlias = ref('')
const sourcePreviewData = ref<any>(null)
const sourcePreviewPageNum = ref(1)
const sourcePreviewPageSize = 20

function orgScopeLabel(scope?: string) {
  const map: Record<string, string> = {
    SELF: '本单位',
    SELF_AND_DESCENDANTS: '本单位及全部下级',
    DIRECT_CHILDREN: '直属下一级',
    LEAF_DESCENDANTS: '底层叶子单位'
  }
  return map[scope || 'SELF'] || scope || '本单位'
}

async function openSourcePreview(issue: any) {
  activeIssue.value = issue
  activeSourceAlias.value = issue.sources?.[0]?.alias || ''
  sourcePreviewData.value = null
  sourcePreviewVisible.value = true
  if (activeSourceAlias.value) {
    await loadSourcePreviewPage(1)
  }
}

async function loadSourcePreviewPage(pageNum = 1) {
  if (!activeIssue.value || !activeSourceAlias.value) return
  const srcObj = (activeIssue.value.sources || []).find((s: any) => s.alias === activeSourceAlias.value)
  if (!srcObj) return
  sourcePreviewPageNum.value = pageNum
  sourcePreviewLoading.value = true
  try {
    sourcePreviewData.value = await api.post(`/materials/${relUnitGid.value}/validate/source-preview`, {
      periodKey: detail.value?.periodKey || 'TASK_PERIOD',
      blockKey: activeIssue.value.blockKey,
      source: srcObj,
      pageNum,
      pageSize: sourcePreviewPageSize
    })
  } finally {
    sourcePreviewLoading.value = false
  }
}

async function jumpToIssue(issue: { blockKey: string, itemKey?: string, recordKey?: string, fieldKey: string }) {
  if (workspaceBusy.value) return
  const rowId = issue.itemKey || issue.recordKey
  if (!rowId || !issue.fieldKey) return
  const gid = relUnitGid.value
  const matchesRow = (row: any) => (row.itemKey || row.recordKey) === rowId
  locatingIssue.value = true
  try {
    if (issue.blockKey !== activeBlockKey.value || multiOrgReadOnly.value) {
      if (!await session.confirmDiscardIfDirty('定位主单位校验问题')) return
      blockOrgSelections.value[issue.blockKey] = [detail.value.sourceCompId]
      if (!await loadDetail(issue.blockKey)) return
    }
    clearDetailFilters()
    if (!tableRows.value.some(matchesRow) && activeBlock.value?.tableType === 'DETAIL') {
      if (!await session.confirmDiscardIfDirty('定位其他明细页')) return
      // 校验结果只含记录键。按批查找其行序号，再按用户当前每页条数展示目标页。
      const pageSize = detailPageSize.value
      const searchSize = Math.max(500, pageSize)
      for (let offset = 0; offset < detailServerTotal.value; offset += searchSize) {
        const result: any = await api.get(`/materials/${gid}`, {
          params: { blockKey: issue.blockKey, pageNum: offset / searchSize + 1, pageSize: searchSize }
        })
        if (disposed || gid !== relUnitGid.value || activeBlockKey.value !== issue.blockKey) return
        const rows = result.data?.rows || []
        const index = rows.findIndex(matchesRow)
        if (index >= 0) {
          if (!await loadDetail(issue.blockKey, Math.floor((offset + index) / pageSize) + 1, pageSize)) return
          break
        }
        if (rows.length < searchSize) break
      }
    }
    if (!tableRows.value.some(matchesRow)) {
      ElMessage.warning('未找到对应记录，请重新校验')
      return
    }
    valVisible.value = false
    locatingIssue.value = false
    await nextTick()
    reportTableRef.value?.focusCell(rowId, issue.fieldKey)
  } finally {
    locatingIssue.value = false
  }
}

async function toggleNoBusiness() {
  const ok = await session.confirmDiscardIfDirty('切换无相关业务声明')
  if (!ok) return
  const next = detail.value.businessState === 'NO_BUSINESS' ? 'HAS_DATA' : 'NO_BUSINESS'
  try {
    await ElMessageBox.confirm(
      next === 'NO_BUSINESS'
        ? '确认显式声明本期“无相关业务”？声明后可作为受审事实直接提报，且汇总时不会将空金额计为 0。'
        : '确认取消“无相关业务”声明并恢复正常填报状态？',
      next === 'NO_BUSINESS' ? '声明无相关业务' : '取消无业务声明',
      { type: 'warning' }
    )
  } catch {
    return
  }
  await api.post(`/materials/${relUnitGid.value}/business-state`, {
    businessState: next,
    expectedDataRev: detail.value.dataRev
  })
  ElMessage.success(next === 'NO_BUSINESS' ? '已显式声明无相关业务' : '已恢复有业务状态')
  await loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
}

async function toggleFreeze(freeze: boolean) {
  const ok = await session.confirmDiscardIfDirty(freeze ? '冻结本表' : '单表解冻')
  if (!ok) return
  try {
    await ElMessageBox.confirm(
      freeze
        ? '确认冻结本张报表？冻结后将锁定写入与审批流转，但不改变原审批节点与取数资格。'
        : '确认执行单表解冻？解冻仅解除物理冻结锁，不改变当前审批节点与取数资格（已办结表仍保持只读，如需退回修改请使用“已办结重开”）。',
      freeze ? '确认冻结本表' : '确认单表解冻',
      { type: 'warning' }
    )
  } catch {
    return
  }
  await api.post(`/materials/${relUnitGid.value}/${freeze ? 'freeze' : 'unfreeze'}`)
  ElMessage.success(freeze ? '本表已冻结' : '本表已解冻（原审批状态与资格已保留）')
  await loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
}

async function reopenCompletedMaterial() {
  const ok = await session.confirmDiscardIfDirty('已办结重开')
  if (!ok) return
  try {
    const { value: reason } = await ElMessageBox.prompt(
      '确认重开后，当前已办结审批轮次与取数资格将立即作废，报表退回“初始填报（DRAFT）”重新走审批流程。请输入重开原因：',
      '已办结单表重开（退回初始填报）',
      {
        confirmButtonText: '确认重开并退回草稿',
        cancelButtonText: '取消',
        inputPlaceholder: '必填：请说明重开修改的业务原因',
        inputValidator: (v) => (v && v.trim() ? true : '重开原因不能为空'),
        type: 'warning'
      }
    )
    await api.post(`/materials/${relUnitGid.value}/reopen`, { reason: reason.trim() })
    ElMessage.success('已办结表已重开并退回初始填报（DRAFT）')
    await loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
  } catch {
    // 用户取消
  }
}

async function reviewCopiedAgg() {
  const ok = await session.confirmDiscardIfDirty('复核复制汇总值')
  if (!ok) return
  await api.post(`/materials/${relUnitGid.value}/review-copied-aggregation`)
  ElMessage.success('已复核并沿用复制版本的当前汇总值与人工调整')
  await loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
}

// 提报 & 撤回
const submitVisible = ref(false)
const submitBasis = ref('MANAGEMENT')
async function doSubmit() {
  if (!canShowSubmit.value) return
  await runAction(submitting, async (isCurrent) => {
    if (dirty.value && !await saveAndReload(isCurrent)) return
    await api.post(`/materials/${relUnitGid.value}/submit`, {
      reportBasis: submitBasis.value,
      expectedDataRev: detail.value.dataRev
    })
    if (!isCurrent()) return
    ElMessage.success('整表提报成功')
    submitVisible.value = false
    await loadDetail(activeBlockKey.value)
  })
}
async function doWithdraw() {
  if (!canShowWithdraw.value) return
  await runAction(withdrawing, async (isCurrent) => {
    if (!await confirmAction('撤回后报表将返回填报节点，确定撤回整表吗？', '撤回整表', {
      type: 'warning',
      confirmText: '撤回整表',
      cancelText: '取消'
    })) return
    if (!isCurrent()) return
    await api.post(`/materials/${relUnitGid.value}/withdraw`, {})
    if (!isCurrent()) return
    ElMessage.success('整表已撤回')
    await loadDetail(activeBlockKey.value)
  })
}

// 接口取数 (F-10)
const fetchVisible = ref(false)
const fetchMockScenario = ref('NORMAL')
const fetchPreview = ref<any>(null)
const activeLockedFetchRoute = computed(() => activeBlock.value?.lockedFetchRoute || null)
// 实际执行规则：绑定方案时取方案锁定规则，未绑定时取块默认规则（无默认标记则取第一条）
const activeFetchPlan = computed(() => {
  const plans = activeBlock.value?.fetchPlans || []
  const lockedKey = activeLockedFetchRoute.value?.planKey
  if (lockedKey) return plans.find((p: any) => p.planKey === lockedKey) || null
  return plans.find((p: any) => p.isDefault) || plans[0] || null
})
const fetchRuleLabel = computed(() => {
  const plan = activeFetchPlan.value
  if (!plan) return '未配置取数规则'
  return `${plan.planName} (${plan.planKey})`
})
const fetchRuleInterfaceLabel = computed(() => {
  const plan = activeFetchPlan.value
  if (!plan?.resourceCode) return '—'
  return `${plan.resourceName || plan.resourceCode} (${plan.resourceCode})`
})
const fetchRuleMissing = computed(() => Boolean(activeLockedFetchRoute.value) && !activeFetchPlan.value)
function openFetchDialog() {
  fetchPreview.value = null
  fetchVisible.value = true
}
async function runFetchPreview() {
  const res: any = await api.post(`/materials/${relUnitGid.value}/fetch/preview`, {
    blockKey: activeBlockKey.value,
    periodKey: detail.value.periodKey,
    params: { mockScenario: fetchMockScenario.value },
    directCommit: activeBlock.value?.tableType === 'DETAIL'
  })
  fetchPreview.value = res
  if (res.status === 'COMMITTED' || res.status === 'ASYNC') {
    fetchVisible.value = false
    ElMessage.success(res.status === 'ASYNC' ? '明细取数超过 5000 行，已转异步提交，完成后请刷新查看' : '接口取数已原子提交')
    await loadDetail(activeBlockKey.value)
  }
}
async function commitFetch() {
  if (!canEdit.value || !fetchPreview.value) return
  await runAction(committingFetch, async (isCurrent) => {
    await api.post(`/executions/${fetchPreview.value.execGid}/commit`, {})
    if (!isCurrent()) return
    ElMessage.success('接口取数已原子提交')
    fetchVisible.value = false
    await loadDetail(activeBlockKey.value)
  })
}

// 跨单位汇总 (F-08)
const aggVisible = ref(false)
const aggMode = ref<'DIRECT' | 'SPECIFIED'>('DIRECT')
const aggCandidatesInfo = ref<any>({ effectiveDate: '', directChildrenIds: [], candidates: [] })
const aggCompIds = ref<string[]>([])
const aggPreview = ref<any>(null)
const aggPreviewRows = computed(() => aggregatePreviewRows(aggPreview.value))
let aggPreviewSeq = 0
// @feature aggregate @rule H06 旧异步响应不得重新启用执行
function invalidateAggPreview() {
  aggPreviewSeq += 1
  aggPreview.value = null
}
async function openAggDialog() {
  invalidateAggPreview()
  aggMode.value = 'DIRECT'
  aggCandidatesInfo.value = (await api.get(`/materials/${relUnitGid.value}/aggregate/candidates`, {
    params: { blockKey: activeBlockKey.value }
  })) as any
  aggCompIds.value = [...(aggCandidatesInfo.value.directChildrenIds || [])]
  aggVisible.value = true
}
function onAggModeChange() {
  if (aggMode.value === 'DIRECT') {
    aggCompIds.value = [...(aggCandidatesInfo.value.directChildrenIds || [])]
  }
  invalidateAggPreview()
}
function toggleAggComp(compId: string, checked: boolean) {
  if (checked && !aggCompIds.value.includes(compId)) aggCompIds.value.push(compId)
  else if (!checked) aggCompIds.value = aggCompIds.value.filter((c) => c !== compId)
  invalidateAggPreview()
}
async function runAggPreview() {
  invalidateAggPreview()
  const seq = aggPreviewSeq
  const res = (await api.post(`/materials/${relUnitGid.value}/aggregate/preview`, {
    blockKey: activeBlockKey.value,
    periodKey: detail.value.periodKey,
    selectedCompIds: aggCompIds.value
  })) as any
  if (seq !== aggPreviewSeq || !aggVisible.value) return
  aggPreview.value = res
}
async function runAggExecute() {
  if (!detail.value?.writable || !aggPreview.value || aggPreview.value.allUnavailable) return
  await runAction(aggregating, async (isCurrent) => {
    const res: any = await api.post(`/materials/${relUnitGid.value}/aggregate/execute`, {
      blockKey: activeBlockKey.value,
      periodKey: detail.value.periodKey,
      selectedCompIds: aggCompIds.value,
      allowIncomplete: !aggPreview.value.complete
    })
    if (!isCurrent()) return
    ElMessage.success(res.complete ? '跨单位完整汇总已完成' : '已保存不完整汇总草稿')
    aggVisible.value = false
    await loadDetail(activeBlockKey.value)
  })
}

// 导出 & 回导（校验 Blob 是否为错误 JSON，防止下载损坏文件）
// @feature excel-io @rule AT71 @rule AT72
async function exportExcel(exportMode: 'STANDARD' | 'PRESENTATION', singleBlock = false, blankTemplate = false) {
  const { materialName, sourceCompName, periodKey } = detail.value
  const blockName = singleBlock ? activeBlock.value.blockName : ''
  const merged = singleBlock && !blankTemplate && multiOrgReadOnly.value
  const params = merged ? multiOrgParams() : new URLSearchParams({ periodKey })
  if (singleBlock) {
    params.set('singleBlock', 'true')
    params.set('blockKey', activeBlockKey.value)
  }
  if (blankTemplate) {
    params.set('blankTemplate', 'true')
  }
  params.set('exportMode', exportMode)
  const resp = await api.post<Blob>(`/materials/${relUnitGid.value}/export`, null, {
    params,
    responseType: 'blob'
  })
  const blob: Blob = resp.data
  if (blob && blob.type && blob.type.includes('application/json')) {
    const errText = await blob.text()
    try {
      const errObj = JSON.parse(errText)
      ElMessage.error(errObj.message || '导出失败')
    } catch {
      ElMessage.error('导出失败')
    }
    return
  }
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  const suffix = blankTemplate ? '_空白导入模板' : (exportMode === 'PRESENTATION' ? '_正式展示版' : '')
  a.download = `${materialName}${blockName ? '_' + blockName : ''}_${merged ? '多单位合并' : sourceCompName}${suffix}.xlsx`
  a.click()
  URL.revokeObjectURL(url)
  if (exportMode === 'PRESENTATION') ElMessage.success('正式展示版 Excel 已导出')
  else if (blankTemplate) ElMessage.success('空白导入模板已下载')
}
async function exportCsv() {
  const block = activeBlock.value
  const filename = `${detail.value.materialName}_${block.blockName}.csv`
  let rowsToExport = pagedRows.value
  if (block.queryConfig?.exportAll !== false) {
    if (multiOrgReadOnly.value) {
      const params = multiOrgParams()
      params.set('pageSize', '10000')
      const url = `/materials/${relUnitGid.value}/multi-org-data`
      rowsToExport = []
      for (let page = 1; ; page++) {
        params.set('pageNum', String(page))
        const result: any = await api.get(url, { params })
        rowsToExport.push(...result.rows)
        if (!result.rows.length || rowsToExport.length >= result.total) break
      }
    } else if (block.tableType === 'DETAIL' && detailServerTotal.value > tableRows.value.length) {
      // 封堵 P0-01：跨页拉取锁定 relUnitGid/blockKey/periodKey/dataRev 快照，逐页校验一致，中途变更立即中止
      const snapshot = {
        relUnitGid: relUnitGid.value,
        blockKey: activeBlockKey.value,
        periodKey: activePeriodKey.value || detail.value.periodKey || 'TASK_PERIOD',
        dataRev: Number(detail.value.dataRev)
      }
      try {
        const allRows = await collectAllDetailRows(snapshot, async (page, pageSize) => {
          const res: any = await api.get(`/materials/${snapshot.relUnitGid}`, {
            params: { blockKey: snapshot.blockKey, periodKey: snapshot.periodKey, pageNum: page, pageSize }
          })
          return {
            relUnitGid: res.relUnitGid,
            blockKey: res.activeBlockKey,
            periodKey: res.periodKey,
            dataRev: Number(res.dataRev),
            rows: res.data?.rows || [],
            total: Number(res.data?.total ?? 0)
          }
        })
        rowsToExport = filterDetailRows(allRows)
      } catch (err: any) {
        ElMessage.error(err?.message || '导出中止：数据在导出期间发生变化，请刷新后重试')
        return
      }
    }
  }
  exportRowsToCsv(filename, block.fields || [], rowsToExport, false)
  ElMessage.success(`已导出 ${rowsToExport.length} 条记录`)
}

const importVisible = ref(false)
const detailImportMode = ref('SYNC_KEYS')
const importKeyFields = ref<string[]>([])
const importFileInputRef = ref<HTMLInputElement | null>(null)
const importPreview = ref<any>(null)
const importPreviewSummary = computed(() => {
  const p = importPreview.value
  if (!p) return ''
  if (p.multiOrgUpdateOnly) {
    return `预检通过：共解析 ${p.totalRows} 行（涉及 ${p.affectedUnitCount ?? 0} 家单位，拟更新 ${p.updateCount ?? 0} 条，未改动跳过 ${p.unchangedCount ?? 0} 条），点击确认写入。`
  }
  return `预检通过：共解析 ${p.totalRows} 行（拟新增 ${p.insertCount ?? 0} 条 / 更新 ${p.updateCount ?? 0} 条 / 删除 ${p.deleteCount ?? 0} 条），点击确认写入。`
})
function defaultDetailImportMode() {
  return (multiOrgReadOnly.value || excelImportPolicy.value === 'UPDATE_ONLY') ? 'UPDATE_ONLY' : 'SYNC_KEYS'
}
const clearedFieldNames = computed(() => (importPreview.value?.clearedFields || [])
  .map((f: any) => f.fieldName).filter(Boolean).join('、'))
const ignoredFieldNames = computed(() => (importPreview.value?.ignoredFields || [])
  .map((f: any) => f.fieldName).filter(Boolean).join('、'))
function openImportDialog() {
  if (!canImportInCurrentView.value) return
  detailImportMode.value = defaultDetailImportMode()
  importKeyFields.value = []
  resetImportDialog()
  importVisible.value = true
}
watch(activeBlockKey, () => {
  importKeyFields.value = []
  detailImportMode.value = defaultDetailImportMode()
  resetImportDialog()
})
function resetImportDialog() {
  importPreview.value = null
  if (importFileInputRef.value) importFileInputRef.value.value = ''
}
// @feature excel-io @rule AT71 @rule AT72
async function onFileSelect(ev: Event) {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  importPreview.value = null
  if (!file || !canImportInCurrentView.value) return
  const fd = new FormData()
  fd.append('file', file)
  const qs = new URLSearchParams({ targetBlockKey: activeBlockKey.value })
  qs.append('detailImportMode', detailImportMode.value)
  if (detail.value?.periodKey) qs.append('periodKey', detail.value.periodKey)
  if (detailImportMode.value === 'SYNC_KEYS' && importKeyFields.value.length) {
    importKeyFields.value.forEach((kf) => qs.append('keyFields', kf))
  }
  const preview = await api.post(
    `/materials/${relUnitGid.value}/import/preview?${qs.toString()}`,
    fd
  )
  if (importVisible.value && input === importFileInputRef.value && input.files?.[0] === file) importPreview.value = preview
}
async function commitImport() {
  if (!canImportInCurrentView.value || !importPreview.value) return
  const cleared = importPreview.value.clearedFields || []
  if (detailImportMode.value === 'REPLACE_PERIOD' && cleared.length) {
    try {
      await ElMessageBox.confirm(
        `本次“清空当期覆盖”将在删除后重建本块数据，以下 ${cleared.length} 列在文件中不存在，原有值将被清空：${clearedFieldNames.value}。确认继续写入？`,
        '确认清空当期覆盖',
        { type: 'warning' }
      )
    } catch {
      return
    }
  }
  await runAction(committingImport, async (isCurrent) => {
    await api.post(`/import-executions/${importPreview.value.execGid}/commit`)
    if (!isCurrent()) return
    ElMessage.success('标准 Excel 回导提交成功')
    importVisible.value = false
    resetImportDialog()
    if (multiOrgReadOnly.value) {
      await loadMultiOrgData(detailPageNum.value, detailPageSize.value)
    } else {
      await loadDetail(activeBlockKey.value, 1, detailPageSize.value)
    }
  })
}

// 审批时间线
const histVisible = ref(false)
const historyList = ref<any[]>([])
async function openHistory() {
  historyList.value = (await api.get(`/materials/${relUnitGid.value}/approval-history`)) as any
  histVisible.value = true
}

function goBack() {
  router.push('/compile')
}

function handleBeforeUnload(e: BeforeUnloadEvent) {
  if (dirty.value) {
    e.preventDefault()
    e.returnValue = ''
  }
}

function handleSaveShortcut(e: KeyboardEvent) {
  if (!(e.ctrlKey || e.metaKey) || e.key.toLowerCase() !== 's') return
  e.preventDefault()
  if (!e.repeat && canEdit.value && canShowSave.value && !workspaceBusy.value) void saveCurrentBlock()
}

watch(relUnitGid, (gid) => {
  const target = pendingUnitSwitch?.gid === gid ? pendingUnitSwitch : undefined
  blockOrgSelections.value = {}
  if (target?.blockKey) blockOrgSelections.value[target.blockKey] = [target.compId]
  selectedWorkspaceCompIds.value = []
  detail.value = null
  activeBlockKey.value = ''
  valResult.value = null
  valVisible.value = false
  fetchVisible.value = false
  submitVisible.value = false
  aggVisible.value = false
  importVisible.value = false
  histVisible.value = false
  clearDetailFilters()
  loadDetail(target?.blockKey)
})
onMounted(async () => {
  window.addEventListener('beforeunload', handleBeforeUnload)
  window.addEventListener('keydown', handleSaveShortcut)
  await loadDetail()
})
onBeforeUnmount(() => {
  disposed = true
  window.removeEventListener('beforeunload', handleBeforeUnload)
  window.removeEventListener('keydown', handleSaveShortcut)
  session.setUnsaved(false)
})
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
.fixed-params-bar {
  margin-top: var(--rpt-space-2);
  margin-bottom: var(--rpt-space-2);
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.detail-filter-bar {
  padding: 10px 12px 0;
  margin-bottom: var(--rpt-space-2);
  background: var(--rpt-bg-subtle);
  border: 1px solid var(--rpt-border-default);
  border-radius: var(--rpt-radius-md);
}
.range-sep {
  margin: 0 4px;
  color: var(--rpt-text-muted);
}
.filter-hit-hint {
  margin-left: var(--rpt-space-2);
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
.cell-legend-group {
  display: flex;
  align-items: center;
  gap: var(--rpt-space-3);
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-secondary);
}
.source-legend {
  margin-top: var(--rpt-space-2);
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--rpt-space-3);
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-secondary);
}
.legend-title {
  font-weight: 500;
  color: var(--rpt-text-body);
}
.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.legend-swatch {
  display: inline-block;
  width: 12px;
  height: 12px;
  border-radius: 2px;
  border: 1px solid var(--rpt-border-strong);
}
.swatch-input {
  background: var(--rpt-cell-editable-bg);
}
.swatch-calc {
  background: var(--rpt-cell-calc-bg);
}
.swatch-error {
  background: var(--rpt-cell-error-bg);
  border-color: var(--rpt-cell-error-border);
}
.legend-corner {
  display: inline-block;
  width: 0;
  height: 0;
  border-top: 8px solid transparent;
  border-left: 8px solid transparent;
}
.corner-calc { border-top-color: var(--rpt-source-calculated); }
.corner-override { border-top-color: var(--rpt-source-override); }
.corner-fetched { border-top-color: var(--rpt-source-fetched); }
.corner-agg { border-top-color: var(--rpt-source-aggregated); }
.legend-shortcut {
  margin-left: auto;
}
.val-summary-bar {
  margin-top: var(--rpt-space-2);
  padding: var(--rpt-space-2) var(--rpt-space-3);
  border-radius: var(--rpt-radius-md);
  font-size: var(--rpt-text-body);
  background: var(--rpt-status-normal-bg);
  color: var(--rpt-status-normal-text);
  border: 1px solid var(--rpt-status-normal-border);
}
.val-summary-bar.has-err {
  background: var(--rpt-status-exceed-bg);
  color: var(--rpt-status-exceed-text);
  border-color: var(--rpt-status-exceed-border);
}
.val-summary-bar.has-warn {
  background: var(--rpt-status-warning-bg);
  color: var(--rpt-status-warning-text);
  border-color: var(--rpt-status-warning-border);
}
.badge-neutral {
  color: var(--rpt-text-secondary);
  background-color: var(--rpt-bg-subtle);
  border-color: var(--rpt-border-default);
}
.badge-neutral::before {
  background-color: var(--rpt-text-muted);
}
.dialog-alert {
  margin-bottom: var(--rpt-space-3);
}
.submit-basis-note {
  font-size: var(--rpt-text-body);
  color: var(--rpt-text-secondary);
  line-height: var(--rpt-leading-body);
}
.sample-heading {
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-secondary);
  margin-bottom: 6px;
  font-weight: 600;
}
.file-picker-label {
  position: relative;
  display: inline-flex;
  align-items: center;
  cursor: pointer;
}
.file-picker-btn {
  display: inline-flex;
  align-items: center;
  height: 24px;
  padding: 0 11px;
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-primary);
  background: var(--rpt-bg-surface);
  border: 1px solid var(--rpt-border-strong);
  border-radius: var(--rpt-radius-sm);
  transition: border-color 150ms ease-out, color 150ms ease-out, background-color 150ms ease-out;
}
@media (hover: hover) {
  .file-picker-label:hover .file-picker-btn {
    border-color: var(--rpt-accent-solid);
    color: var(--rpt-accent-solid);
    background: var(--rpt-accent-soft);
  }
}
.file-picker-label:focus-within .file-picker-btn {
  outline: 2px solid var(--rpt-focus-ring);
  outline-offset: 2px;
}
.sr-only-input {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}
</style>
