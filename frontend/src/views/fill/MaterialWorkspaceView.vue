<template>
  <QueryMaterialPanel
    v-if="detail && detail.queryOnly"
    :detail="detail"
    @go-back="goBack"
    @switch-unit="onWorkspaceOrgSingleChange"
  />
  <div v-else-if="detail">
    <!-- 顶部上下文与核心办理工具栏 -->
    <el-card shadow="never" style="margin-bottom:12px">
      <div class="card-toolbar" style="margin-bottom:8px">
        <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap">
          <el-button size="small" @click="goBack">← 返回编制</el-button>
          <strong style="font-size:15px">{{ detail.materialName }}</strong>
          <el-tag size="small">V{{ detail.template?.versionNo }} · 修订#{{ detail.dataRev }}</el-tag>
          <el-tag size="small" type="warning">{{ nodeLabel(detail.processNode) }}</el-tag>
          <el-tag size="small" :type="detail.qualified ? 'success' : 'info'">
            {{ detail.qualified ? '具备取数资格' : detail.qualificationReason }}
          </el-tag>
          <el-tag v-if="detail.effectiveFrozen" size="small" type="danger">已冻结</el-tag>
          <el-tag v-if="detail.businessState === 'NO_BUSINESS'" size="small" type="info">已声明无相关业务</el-tag>
          <el-tag v-if="dirty" size="small" type="warning">有未保存修改</el-tag>
          <el-tag v-else size="small" type="success" effect="plain">已保存</el-tag>
        </div>

        <!-- 填报页单位控制（由模板配置 allowMultiOrgSelect 决定单选切换 or 多选查看） -->
        <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap">
          <span style="font-size:12px;color:#475569;font-weight:600">
            {{ allowMultiOrg ? '查看/填报单位（模板允许页内多选）：' : '填报单位（模板仅单选）：' }}
          </span>
          <el-select
            v-if="allowMultiOrg"
            v-model="selectedWorkspaceCompIds"
            multiple
            collapse-tags
            size="small"
            style="width:260px"
            @change="onWorkspaceOrgMultiChange"
          >
            <el-option
              v-for="s in detail.siblingInstances || []"
              :key="s.compId"
              :label="`${s.compName}${s.delegatedFill ? ' (下级)' : ''}`"
              :value="s.compId"
            />
          </el-select>
          <el-select
            v-else
            :model-value="detail.sourceCompId"
            size="small"
            style="width:210px"
            @change="onWorkspaceOrgSingleChange"
          >
            <el-option
              v-for="s in detail.siblingInstances || []"
              :key="s.compId"
              :label="`${s.compName}${s.delegatedFill ? ' (代填下级)' : ''}`"
              :value="s.compId"
            />
          </el-select>
        </div>
      </div>

      <!-- 业务操作按钮组（按当前模板/数据块配置自动调整显隐） -->
      <div class="card-toolbar" style="margin-bottom:0">
        <div style="display:flex;gap:6px;flex-wrap:wrap">
          <el-button v-if="canShowSave" size="small" type="primary" :disabled="!canEdit" @click="saveCurrentBlock">保存本块</el-button>
          <el-button v-if="canShowCalc" size="small" :disabled="!canEdit" @click="runCalc">公式计算</el-button>
          <el-button v-if="canShowValidate" size="small" :disabled="multiOrgReadOnly" @click="runValidate">整表校验</el-button>
          <el-button v-if="canShowFetch" size="small" :disabled="!canEdit" @click="openFetchDialog">接口取数</el-button>
          <el-button v-if="canShowAggregate" size="small" :disabled="!canEdit" @click="openAggDialog">跨单位汇总</el-button>
          <el-button v-if="canShowExport" size="small" title="保留模板占位表头与标识行，用于离线填报与标准回导闭环"
            @click="exportExcel('STANDARD')">导出原版式Excel</el-button>
          <el-button v-if="canShowExport && hasDynamicHeaderExport" size="small" type="primary" plain
            title="生成上报展示版 Excel" @click="exportExcel('PRESENTATION')">替换表头合并导出</el-button>
          <el-button v-if="canShowExport" size="small" @click="exportCsv">{{ csvExportLabel }}</el-button>
          <el-button v-if="canShowImport" size="small" :disabled="!canEdit" @click="importVisible = true">标准Excel回导</el-button>
          <el-button v-if="canShowNoBusiness" size="small" :disabled="!canEdit" @click="toggleNoBusiness">
            {{ detail.businessState === 'NO_BUSINESS' ? '取消无业务声明' : '声明无相关业务' }}
          </el-button>
          <template v-if="canShowFreeze">
            <el-button v-if="detail.effectiveFrozen" size="small" type="warning" plain :disabled="multiOrgReadOnly" @click="toggleFreeze(false)">单表解冻</el-button>
            <el-button v-else size="small" type="danger" plain :disabled="multiOrgReadOnly" @click="toggleFreeze(true)">冻结本表</el-button>
            <el-button v-if="detail.processNode === 'COMPLETED'" size="small" type="warning" :disabled="multiOrgReadOnly" @click="reopenCompletedMaterial">已办结重开</el-button>
          </template>
        </div>

        <div style="display:flex;gap:6px;align-items:center">
          <el-button v-if="canShowSubmit" size="small" type="success" @click="submitVisible = true">整表提报</el-button>
          <el-button v-if="canShowWithdraw" size="small" type="warning" @click="doWithdraw">撤回整表</el-button>
          <el-button size="small" link type="info" @click="openHistory">审批时间线</el-button>
        </div>
      </div>

      <!-- 固定查询参数只读提示条（取数/查询接口自动拼接） -->
      <div v-if="activeFixedParams.length" style="margin-top:8px;display:flex;align-items:center;gap:6px;flex-wrap:wrap">
        <span style="font-size:12px;color:#64748b">当前块固定查询参数（调用取数/查询接口自动拼接）：</span>
        <el-tag v-for="fp in activeFixedParams" :key="fp.paramKey" size="small" type="info" effect="plain">
          {{ fp.label ? `${fp.label}(${fp.paramKey})` : fp.paramKey }} = {{ fp.value }}
        </el-tag>
      </div>

      <!-- 各类状态提示条 -->
      <el-alert
        v-if="multiOrgReadOnly"
        type="warning"
        show-icon
        :closable="false"
        style="margin-top:8px"
        :title="`当前在页内选中了 ${selectedWorkspaceCompIds.length} 家单位，已自动进入多单位只读合并查看模式；切回单选 1 家单位即可恢复填报与办理。`"
      />
      <el-alert
        v-if="detail.copiedFromVersionName && !detail.copiedAggregationReviewed && !multiOrgReadOnly"
        type="warning"
        show-icon
        :closable="false"
        style="margin-top:8px"
      >
        <template #title>
          本资料复制自「{{ detail.copiedFromVersionName }}」，请核对下方复制过来的汇总金额与人工调整：
          <el-button size="small" type="primary" plain style="margin-left:8px" :disabled="!canEdit" @click="reviewCopiedAgg">
            复核并沿用当前值
          </el-button>
        </template>
      </el-alert>
      <el-alert
        v-if="currentBlockState?.dependencyStale"
        type="warning"
        show-icon
        :closable="false"
        style="margin-top:8px"
        title="提示：下级来源单位已修改数据，本表显示“待更新”。原汇总值、人工调整及审批资格已保留，不阻断提报；如需同步最新数据请重新执行跨单位汇总。"
      />
      <el-alert
        v-if="currentBlockState?.completeness === 'INCOMPLETE'"
        type="error"
        show-icon
        :closable="false"
        style="margin-top:8px"
        title="当前块为不完整汇总草稿，存在未合格的下级来源单位；补齐并重新汇总后才能执行整表提报。"
      />
    </el-card>

    <!-- 多页签数据填报主卡片 -->
    <el-card shadow="never">
      <div class="tab-header-row">
        <el-tabs :model-value="activeBlockKey" @tab-change="onSwitchBlock" style="flex:1">
          <el-tab-pane
            v-for="b in detail.template.blocks"
            :key="b.blockKey"
            :name="b.blockKey"
          >
            <template #label>
              <span>{{ b.blockName }}</span>
              <el-tag size="small" type="info" effect="plain" style="margin-left:5px">
                {{ detail.blockRowCounts?.[b.blockKey] ?? 0 }} 行
              </el-tag>
            </template>
          </el-tab-pane>
        </el-tabs>

        <div style="display:flex;gap:6px;margin-left:12px;align-items:center">
          <template v-if="detail.template.blocks.length > 1 && !multiOrgReadOnly">
            <el-button size="small" :disabled="activeBlockIdx <= 0" @click="moveActiveTab(-1)">页签前移</el-button>
            <el-button size="small" :disabled="activeBlockIdx >= detail.template.blocks.length - 1" @click="moveActiveTab(1)">页签后移</el-button>
          </template>
          <el-button v-if="activeBlock?.tableType === 'DETAIL' && canEdit" size="small" type="primary" plain @click="addDetailRow">
            + 新增明细行
          </el-button>
          <el-button
            v-if="canShowBatchDelete"
            size="small"
            type="danger"
            plain
            :disabled="!selectedRows.length"
            @click="batchDeleteSelectedRows"
          >
            批量删除选中({{ selectedRows.length }})
          </el-button>
        </div>
      </div>

      <!-- 明细表页内动态查询筛选栏 (F-06) -->
      <div v-if="activeBlock?.tableType === 'DETAIL' && queryableFields.length" class="detail-filter-bar">
        <el-form inline size="small">
          <el-form-item v-for="f in queryableFields" :key="f.fieldCode" :label="f.fieldName">
            <template v-if="f.queryMode === 'RANGE'">
              <el-input v-model="detailFilters[f.fieldCode + '_min']" placeholder="最小" style="width:85px" clearable />
              <span style="margin:0 4px">-</span>
              <el-input v-model="detailFilters[f.fieldCode + '_max']" placeholder="最大" style="width:85px" clearable />
            </template>
            <el-select v-else-if="f.dataType === 'ENUM' || f.enumCode || f.dictCode" v-model="detailFilters[f.fieldCode]" clearable placeholder="全部" style="width:130px">
              <el-option v-for="o in enumOptions(f.enumCode || f.dictCode)" :key="o.value" :label="o.label" :value="o.value" />
            </el-select>
            <el-input v-else v-model="detailFilters[f.fieldCode]" :placeholder="f.queryMode === 'LIKE' ? '模糊匹配' : '精确值'" clearable style="width:140px" />
          </el-form-item>
          <el-form-item>
            <el-button size="small" @click="resetDetailFilters">重置筛选</el-button>
            <span style="font-size:12px;color:#64748b;margin-left:8px">
              仅筛选显示（命中 {{ filteredRows.length }} / 共 {{ tableRows.length }} 条，保留完整填报记录）
            </span>
          </el-form-item>
        </el-form>
      </div>

      <!-- 真·多级合并表头 + 类型化单元格控件 + 错误红框 -->
      <DynamicReportTable
        v-if="activeBlock"
        :block="activeBlock"
        :rows="pagedRows"
        :editable="canEdit && !isQueryBlock"
        :enums="session.enums"
        :issue-map="activeBlockIssueMap"
        :selectable="isDetailSelectable"
        :show-org-column="multiOrgReadOnly"
        :show-row-delete="activeBlock.tableType === 'DETAIL' && canEdit"
        :max-height="480"
        @cell-change="onCellChange"
        @delete-row="onDeleteDetailRow"
        @selection-change="onTableSelectionChange"
      />

      <!-- 明细分页器 (F-06)：多单位合并查看态为全量只读合并，不显示单单位分页器 -->
      <div v-if="activeBlock?.tableType === 'DETAIL' && !multiOrgReadOnly && activeBlock?.queryConfig?.pagination !== false" class="pager-bar">
        <span style="font-size:12px;color:#64748b">
          提报前强校验：<strong>{{ detail.requireValidation ? '开启' : '关闭' }}</strong>
          <span v-if="detail.lastFetchTime" style="margin-left:14px">最近取数：{{ detail.lastFetchTime }}</span>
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
        <span style="font-size:12px;color:#64748b">
          提报前强校验：<strong>{{ detail.requireValidation ? '开启' : '关闭' }}</strong>
          <span v-if="detail.lastFetchTime" style="margin-left:14px">最近取数：{{ detail.lastFetchTime }}</span>
        </span>
        <span style="font-size:12px;color:#64748b">
          浅蓝区域可编辑 · 浅黄区域为计算结果 · 红色边框为校验出错单元格
        </span>
      </div>

      <!-- 底部校验摘要 (F-05) -->
      <div v-if="valResult" class="val-summary-bar" :class="{ 'has-err': !valResult.passed, 'has-warn': valResult.passed && (valResult.issueCount || 0) > 0 }">
        <span v-if="valResult.passed && !(valResult.issueCount > 0)">✓ 整表校验通过（修订 #{{ valResult.dataRev }}）</span>
        <span v-else-if="valResult.passed">
          校验通过，存在 {{ valResult.issueCount }} 项警告提示（允许提报）。
          <el-button link type="warning" size="small" @click="valVisible = true">查看警告明细</el-button>
        </span>
        <span v-else>
          校验未通过：共发现 {{ valResult.issueCount }} 项问题（含 {{ valBlockingCount }} 项阻断错误），出错单元格已红框高亮。
          <el-button link type="danger" size="small" @click="valVisible = true">查看并定位全部问题</el-button>
        </span>
      </div>
    </el-card>

    <!-- 校验问题弹窗（支持一键定位页签 F-05） -->
    <el-dialog v-model="valVisible" title="整表校验结果（不改写企业原值）" width="700px">
      <el-alert
        :type="!valResult?.passed ? 'error' : ((valResult?.issueCount || 0) > 0 ? 'warning' : 'success')"
        :closable="false"
        style="margin-bottom:10px"
        :title="!valResult?.passed
          ? `整表校验未通过：共发现 ${valResult?.issueCount || 0} 项问题（含 ${valBlockingCount} 项阻断错误），修复后才能提报`
          : ((valResult?.issueCount || 0) > 0
            ? `整表校验通过（含 ${valResult?.issueCount} 项警告提示，允许提报）`
            : '整表校验全部通过！')"
      />
      <el-table v-if="valResult?.issues?.length" :data="valResult.issues" border size="small">
        <el-table-column label="等级" width="96" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="isBlockingIssue(row.severity) ? 'danger' : 'warning'">
              {{ isBlockingIssue(row.severity) ? '错误(阻断)' : '警告' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="blockKey" label="数据块" width="105" />
        <el-table-column prop="itemKey" label="项目/记录" width="105" />
        <el-table-column prop="message" label="问题描述" />
        <el-table-column label="定位" width="85" align="center">
          <template #default="{ row }">
            <el-button v-if="row.blockKey" link type="primary" size="small" @click="jumpToIssueBlock(row.blockKey)">定位页签</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <!-- 整表提报弹窗 -->
    <el-dialog v-model="submitVisible" title="整表提报审批" width="440px">
      <el-form label-width="105px" size="small">
        <el-form-item label="首次提报口径" v-if="detail.processNode === 'DRAFT'">
          <el-radio-group v-model="submitBasis">
            <el-radio value="MANAGEMENT">管理口径 (管理审核→复核→法人)</el-radio>
            <el-radio value="LEGAL">法人口径 (法人审核→复核→办结)</el-radio>
          </el-radio-group>
        </el-form-item>
        <div v-else style="font-size:13px;color:#475569">
          当前将沿用既定口径（{{ detail.reportBasis }}）提报整张资料全部数据块。
        </div>
      </el-form>
      <template #footer>
        <el-button @click="submitVisible = false">取消</el-button>
        <el-button type="primary" @click="doSubmit">确认整表提报</el-button>
      </template>
    </el-dialog>

    <!-- 接口取数预览弹窗（含样例数据表 F-10） -->
    <el-dialog v-model="fetchVisible" title="预置接口取数（拉取暂存 → 样例预检 → 原子提交）" width="760px">
      <el-form label-width="110px" size="small">
        <el-form-item label="选择取数方案">
          <el-select v-model="selectedPlanKey" style="width:100%">
            <el-option v-for="p in activeBlock?.fetchPlans || []" :key="p.planKey"
              :label="`${p.planName} [${p.writeStrategy} / 空集:${p.emptyPolicy}]`" :value="p.planKey" />
          </el-select>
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
      <el-button type="primary" plain size="small" :disabled="!selectedPlanKey" @click="runFetchPreview" style="margin-bottom:10px">
        1. 拉取并预检预览
      </el-button>
      <div v-if="fetchPreview">
        <el-descriptions :column="4" border size="small" style="margin-bottom:10px">
          <el-descriptions-item label="接口返回">{{ fetchPreview.sourceRowCount }} 条</el-descriptions-item>
          <el-descriptions-item label="拟新增">{{ fetchPreview.insertCount }}</el-descriptions-item>
          <el-descriptions-item label="拟更新">{{ fetchPreview.updateCount }}</el-descriptions-item>
          <el-descriptions-item label="拟清/删">{{ fetchPreview.clearFieldCount }} / {{ fetchPreview.deleteCount }}</el-descriptions-item>
        </el-descriptions>
        <div v-if="fetchPreview.sampleRows?.length">
          <div style="font-size:12px;color:#475569;margin-bottom:6px;font-weight:600">映射结果样例预览（前 {{ fetchPreview.sampleRows.length }} 条）：</div>
          <el-table :data="fetchPreview.sampleRows" border size="small" max-height="220">
            <el-table-column v-for="col in fetchPreview.previewFields || []" :key="col" :prop="col" :label="col" min-width="110" />
          </el-table>
        </div>
      </div>
      <template #footer>
        <el-button @click="fetchVisible = false">关闭</el-button>
        <el-button type="success" :disabled="!fetchPreview" @click="commitFetch">2. 确认原子写入</el-button>
      </template>
    </el-dialog>

    <!-- 跨单位汇总增强弹窗（模式切换 + 候选单位实时资格徽标 F-08） -->
    <el-dialog v-model="aggVisible" title="跨单位汇总（采用当天生效组织树 · 禁止上下级混选）" width="700px">
      <el-form label-width="115px" size="small" style="margin-bottom:10px">
        <el-form-item label="来源单位模式">
          <el-radio-group v-model="aggMode" @change="onAggModeChange">
            <el-radio value="DIRECT">直属下级逐级汇总</el-radio>
            <el-radio value="SPECIFIED">指定下级单位汇总</el-radio>
          </el-radio-group>
          <el-tag size="small" type="info" style="margin-left:12px">组织关系日期：{{ aggCandidatesInfo.effectiveDate }}</el-tag>
        </el-form-item>
      </el-form>

      <el-table :data="aggCandidatesInfo.candidates || []" border size="small" max-height="220" style="margin-bottom:10px">
        <el-table-column label="选" width="46" align="center">
          <template #default="{ row }">
            <el-checkbox
              :model-value="aggCompIds.includes(row.compId)"
              :disabled="aggMode === 'DIRECT'"
              @change="(checked: any) => toggleAggComp(row.compId, !!checked)"
            />
          </template>
        </el-table-column>
        <el-table-column prop="compName" label="候选下级单位" min-width="150" />
        <el-table-column label="层级" width="80" align="center">
          <template #default="{ row }">{{ row.isDirectChild ? '直属下级' : '间接下级' }}</template>
        </el-table-column>
        <el-table-column label="实时取数资格" min-width="190">
          <template #default="{ row }">
            <el-tag :type="row.qualified ? 'success' : 'warning'" size="small">{{ row.qualified ? '具备资格' : '暂不可用' }}</el-tag>
            <span style="font-size:12px;color:#64748b;margin-left:6px">{{ row.reason }}</span>
          </template>
        </el-table-column>
      </el-table>

      <el-button type="primary" plain size="small" @click="runAggPreview" style="margin-bottom:10px">1. 汇总预检（校验组织树与资格）</el-button>
      <div v-if="aggPreview">
        <el-alert :type="aggPreview.allUnavailable ? 'error' : (aggPreview.complete ? 'success' : 'warning')"
          :closable="false" :title="aggPreview.message" />
      </div>
      <template #footer>
        <el-button @click="aggVisible = false">关闭</el-button>
        <el-button type="success" :disabled="!aggPreview || aggPreview.allUnavailable" @click="runAggExecute">
          {{ aggPreview?.complete ? '2. 执行完整汇总' : '2. 先保存不完整草稿' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 标准 Excel 回导弹窗 -->
    <el-dialog v-model="importVisible" title="标准 Excel 回导（预检 → 确认提交）" width="560px" @closed="resetImportDialog">
      <el-form label-width="120px" size="small">
        <el-form-item label="明细导入模式">
          <el-radio-group v-model="detailImportMode" @change="resetImportDialog">
            <el-radio value="SYNC_KEYS">按主键同步增删改</el-radio>
            <el-radio value="REPLACE_PERIOD">清空当期覆盖</el-radio>
            <el-radio value="APPEND">追加</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="detailImportMode === 'SYNC_KEYS' && activeBlock?.tableType === 'DETAIL'" label="业务主键字段">
          <el-select v-model="importKeyFields" multiple clearable placeholder="留空按隐藏记录键同步；选择字段按组合业务键精准同步" style="width:100%" @change="resetImportDialog">
            <el-option v-for="f in activeBlock?.fields || []" :key="f.fieldCode" :label="`${f.fieldName} (${f.fieldCode})`" :value="f.fieldCode" />
          </el-select>
        </el-form-item>
        <el-form-item label="上传标准Excel">
          <input ref="importFileInputRef" type="file" accept=".xlsx" @change="onFileSelect" />
        </el-form-item>
      </el-form>
      <el-alert v-if="importPreview" type="success" :closable="false"
        :title="`预检通过：共解析 ${importPreview.totalRows} 行（拟新增 ${importPreview.insertCount ?? 0} 条 / 更新 ${importPreview.updateCount ?? 0} 条 / 删除 ${importPreview.deleteCount ?? 0} 条），点击确认写入。`" />
      <template #footer>
        <el-button @click="importVisible = false">关闭</el-button>
        <el-button type="primary" :disabled="!importPreview" @click="commitImport">确认回导写入</el-button>
      </template>
    </el-dialog>

    <!-- 审批时间线弹窗 (F-11) -->
    <el-dialog v-model="histVisible" title="整表审批轮次与操作时间线" width="680px">
      <el-table :data="historyList" border size="small" empty-text="暂无审批办理记录">
        <el-table-column prop="roundNo" label="轮次" width="55" align="center" />
        <el-table-column prop="roundState" label="轮次状态" width="95" />
        <el-table-column prop="actionType" label="动作" width="85" />
        <el-table-column prop="fromNode" label="原节点" width="115" />
        <el-table-column prop="toNode" label="目标节点" width="115" />
        <el-table-column prop="operator" label="办理人" width="95" />
        <el-table-column prop="reason" label="意见/说明" />
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../../api/client'
import { useSessionStore } from '../../stores/session'
import DynamicReportTable from '../../components/DynamicReportTable.vue'
import QueryMaterialPanel from './QueryMaterialPanel.vue'
import { exportRowsToCsv } from '../../utils/headerTree'

const route = useRoute()
const router = useRouter()
const session = useSessionStore()
const relUnitGid = computed(() => String(route.params.relUnitGid))

const detail = ref<any>(null)
const activeBlockKey = ref('')
const tableRows = ref<any[]>([])
const deletedKeys = ref<string[]>([])
const dirty = ref(false)

// 页内单位多选状态
const selectedWorkspaceCompIds = ref<string[]>([])
const multiOrgReadOnly = computed(() => allowMultiOrg.value && selectedWorkspaceCompIds.value.length > 1)

const activeBlockIdx = computed(() =>
  (detail.value?.template?.blocks || []).findIndex((b: any) => b.blockKey === activeBlockKey.value)
)
const activeBlock = computed(() =>
  detail.value?.template?.blocks?.find((b: any) => b.blockKey === activeBlockKey.value)
)
const allowMultiOrg = computed(() => !!activeBlock.value?.queryConfig?.allowMultiOrgSelect)
const canEdit = computed(() => !!detail.value?.writable && !multiOrgReadOnly.value)
const isQueryBlock = computed(() => activeBlock.value?.tableType === 'QUERY')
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
  if (!b || b.tableType === 'QUERY') return false
  if (b.tableType === 'DETAIL') return true
  return !!b.unitAggregation?.enabled && !b.unitAggregation?.forbidden && !b.reportInfo?.presetTable
})
const canShowExport = computed(() => {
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
const canShowImport = computed(() => !isQueryBlock.value)
const canShowNoBusiness = computed(() => !isPureQueryMaterial.value)
const canShowFreeze = computed(() => !isPureQueryMaterial.value)
const canShowSubmit = computed(() => !isPureQueryMaterial.value && canEdit.value)
const canShowWithdraw = computed(() => !isPureQueryMaterial.value && !multiOrgReadOnly.value && ['MGMT_AUDIT', 'LEGAL_AUDIT'].includes(detail.value?.processNode))
const isDetailSelectable = computed(() => activeBlock.value?.tableType === 'DETAIL' && !!activeBlock.value?.queryConfig?.multiple)
const canShowBatchDelete = computed(() => isDetailSelectable.value && canEdit.value)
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
function resetDetailFilters() {
  Object.keys(detailFilters).forEach((k) => delete detailFilters[k])
  detailPageNum.value = 1
}

const filteredRows = computed(() => {
  if (activeBlock.value?.tableType !== 'DETAIL' || !queryableFields.value.length) return tableRows.value
  return tableRows.value.filter((row) => {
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
  for (const iss of valResult.value?.issues || []) {
    if (iss.blockKey && iss.blockKey !== activeBlockKey.value) continue
    const rk = iss.itemKey || iss.recordKey || '*'
    const fk = iss.fieldKey || '*'
    map[`${rk}::${fk}`] = iss.message
  }
  return map
})

async function loadDetail(blockKey?: string, targetPageNum?: number, targetPageSize?: number) {
  const reqBlockKey = blockKey || activeBlockKey.value || undefined
  const reqPageNum = targetPageNum ?? 1
  const knownBlk = (detail.value?.blocks || []).find((b: any) => b.blockKey === reqBlockKey)
  const knownNoPagination = knownBlk?.tableType === 'DETAIL' && knownBlk?.queryConfig?.pagination === false
  const reqPageSize = targetPageSize ?? (knownNoPagination ? 5000 : (knownBlk?.queryConfig?.defaultPageSize || detailPageSize.value || 50))
  let res: any = await api.get(`/materials/${relUnitGid.value}`, {
    params: {
      blockKey: reqBlockKey,
      pageNum: reqPageNum,
      pageSize: reqPageSize
    }
  })
  // 首次加载或切块时，若模板关闭分页或配置了自定义 defaultPageSize 与当前请求页大小不一致，按模板配置精确拉取一次
  const loadedBlk = (res.blocks || []).find((b: any) => b.blockKey === res.activeBlockKey)
  if (loadedBlk?.tableType === 'DETAIL' && targetPageSize === undefined) {
    const noPag = loadedBlk.queryConfig?.pagination === false
    const desiredSize = noPag ? 5000 : Number(loadedBlk.queryConfig?.defaultPageSize || 50)
    if (desiredSize !== reqPageSize && (noPag ? Number(res.data?.total ?? 0) > reqPageSize : desiredSize !== reqPageSize)) {
      res = await api.get(`/materials/${relUnitGid.value}`, {
        params: {
          blockKey: res.activeBlockKey,
          pageNum: reqPageNum,
          pageSize: desiredSize
        }
      })
    }
  }
  detail.value = res
  activeBlockKey.value = res.activeBlockKey
  selectedWorkspaceCompIds.value = [res.sourceCompId]
  tableRows.value = (res.data?.rows || []).map((r: any) => ({ ...r, values: { ...(r.values || {}) } }))
  detailServerTotal.value = Number(res.data?.total ?? tableRows.value.length)
  detailPageNum.value = Number(res.data?.pageNum ?? reqPageNum)
  const blkDefaultSize = activeBlock.value?.queryConfig?.defaultPageSize || 50
  detailPageSize.value = targetPageSize ?? (activeBlock.value?.tableType === 'DETAIL' ? Number(res.data?.pageSize ?? blkDefaultSize) : blkDefaultSize)
  deletedKeys.value = []
  selectedRows.value = []
  dirty.value = false
  session.setUnsaved(false)
}

async function onDetailPageChange(nextPageNum: number) {
  if (nextPageNum === detailPageNum.value) return
  const ok = await session.confirmDiscardIfDirty('切换分页')
  if (!ok) return
  await loadDetail(activeBlockKey.value, nextPageNum, detailPageSize.value)
}

async function onDetailPageSizeChange(nextPageSize: number) {
  const ok = await session.confirmDiscardIfDirty('调整每页条数')
  if (!ok) return
  await loadDetail(activeBlockKey.value, 1, nextPageSize)
}

async function onWorkspaceOrgSingleChange(compId: string) {
  const target = (detail.value?.siblingInstances || []).find((s: any) => s.compId === compId)
  if (!target || String(target.relUnitGid) === relUnitGid.value) return
  const ok = await session.confirmDiscardIfDirty(`切换到「${target.compName}」`)
  if (!ok) return
  router.push(`/materials/${target.relUnitGid}`)
}

async function onWorkspaceOrgMultiChange(compIds: string[]) {
  if (!compIds.length) {
    selectedWorkspaceCompIds.value = [detail.value.sourceCompId]
    return
  }
  if (compIds.length === 1) {
    if (compIds[0] !== detail.value.sourceCompId) {
      await onWorkspaceOrgSingleChange(compIds[0])
    } else {
      await loadDetail(activeBlockKey.value)
    }
    return
  }
  const ok = await session.confirmDiscardIfDirty('切换为多单位合并查看')
  if (!ok) {
    selectedWorkspaceCompIds.value = [detail.value.sourceCompId]
    return
  }
  const params = new URLSearchParams()
  params.append('blockKey', activeBlockKey.value)
  params.append('periodKey', detail.value.periodKey || 'TASK_PERIOD')
  compIds.forEach((c) => params.append('compIds', c))
  const merged: any = await api.get(`/materials/${relUnitGid.value}/multi-org-data?${params.toString()}`)
  tableRows.value = (merged.rows || []).map((r: any) => ({ ...r, values: { ...(r.values || {}) } }))
  dirty.value = false
  session.setUnsaved(false)
}

async function onSwitchBlock(bk: any) {
  const nextBk = String(bk)
  if (nextBk === activeBlockKey.value) return
  const ok = await session.confirmDiscardIfDirty('切换数据块页签')
  if (!ok) return
  resetDetailFilters()
  await loadDetail(nextBk)
}

function onCellChange() {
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
    if (row.recordKey) deletedKeys.value.push(row.recordKey)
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
    if (row.recordKey) deletedKeys.value.push(row.recordKey)
  }
  tableRows.value = tableRows.value.filter((r) => !toDel.has(r))
  selectedRows.value = []
  onCellChange()
}

async function persistCurrentBlock() {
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
  detail.value.dataRev = saved.dataRev
  dirty.value = false
  session.setUnsaved(false)
  ElMessage.success('本块业务数据已保存')
  valResult.value = null
}

async function saveCurrentBlock() {
  await persistCurrentBlock()
  await loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
}

async function runCalc() {
  if (dirty.value) await persistCurrentBlock()
  try {
    const res: any = await api.post(`/materials/${relUnitGid.value}/calculate`, {
      blockKey: activeBlockKey.value,
      periodKey: detail.value.periodKey,
      expectedDataRev: detail.value.dataRev
    })
    ElMessage.success(`计算完成：执行 ${res.evaluatedRules} 条规则，更新 ${res.updatedCells} 个单元格`)
    valResult.value = null
  } finally {
    // 即使计算失败，也要取回刚保存的行键及修订号，供下次编辑使用。
    await loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
  }
}

async function runValidate() {
  if (dirty.value && canEdit.value) await saveCurrentBlock()
  valResult.value = (await api.post(`/materials/${relUnitGid.value}/validate`, {
    periodKey: detail.value.periodKey
  })) as any
  if (valResult.value.persisted) detail.value.blockStates = valResult.value.blockStates
  valVisible.value = true
}
async function jumpToIssueBlock(bk: string) {
  valVisible.value = false
  if (bk !== activeBlockKey.value) await onSwitchBlock(bk)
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

async function moveActiveTab(delta: number) {
  const ok = await session.confirmDiscardIfDirty('调整页签展示顺序')
  if (!ok) return
  const keys = detail.value.template.blocks.map((b: any) => b.blockKey)
  const idx = keys.indexOf(activeBlockKey.value)
  const next = idx + delta
  if (next < 0 || next >= keys.length) return
  ;[keys[idx], keys[next]] = [keys[next], keys[idx]]
  await api.patch(`/bindings/${detail.value.bindingGid}/display-order`, { blockOrder: keys })
  ElMessage.success('页签展示顺序已调整（纯展示不影响审批与取数资格）')
  await loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
}

// 提报 & 撤回
const submitVisible = ref(false)
const submitBasis = ref('MANAGEMENT')
async function doSubmit() {
  if (dirty.value) await saveCurrentBlock()
  await api.post(`/materials/${relUnitGid.value}/submit`, {
    reportBasis: submitBasis.value,
    expectedDataRev: detail.value.dataRev
  })
  ElMessage.success('整表提报成功')
  submitVisible.value = false
  await loadDetail(activeBlockKey.value)
}
async function doWithdraw() {
  await api.post(`/materials/${relUnitGid.value}/withdraw`, {})
  ElMessage.success('整表已撤回')
  await loadDetail(activeBlockKey.value)
}

// 接口取数 (F-10)
const fetchVisible = ref(false)
const selectedPlanKey = ref('')
const fetchMockScenario = ref('NORMAL')
const fetchPreview = ref<any>(null)
function openFetchDialog() {
  fetchPreview.value = null
  selectedPlanKey.value = activeBlock.value?.fetchPlans?.[0]?.planKey || ''
  fetchVisible.value = true
}
async function runFetchPreview() {
  fetchPreview.value = (await api.post(`/materials/${relUnitGid.value}/fetch/preview`, {
    blockKey: activeBlockKey.value,
    planKey: selectedPlanKey.value,
    periodKey: detail.value.periodKey,
    params: { mockScenario: fetchMockScenario.value }
  })) as any
}
async function commitFetch() {
  await api.post(`/executions/${fetchPreview.value.execGid}/commit`, {})
  ElMessage.success('接口取数已原子提交')
  fetchVisible.value = false
  await loadDetail(activeBlockKey.value)
}

// 跨单位汇总 (F-08)
const aggVisible = ref(false)
const aggMode = ref<'DIRECT' | 'SPECIFIED'>('DIRECT')
const aggCandidatesInfo = ref<any>({ effectiveDate: '', directChildrenIds: [], candidates: [] })
const aggCompIds = ref<string[]>([])
const aggPreview = ref<any>(null)
async function openAggDialog() {
  aggPreview.value = null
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
  aggPreview.value = null
}
function toggleAggComp(compId: string, checked: boolean) {
  if (checked && !aggCompIds.value.includes(compId)) aggCompIds.value.push(compId)
  else if (!checked) aggCompIds.value = aggCompIds.value.filter((c) => c !== compId)
}
async function runAggPreview() {
  aggPreview.value = (await api.post(`/materials/${relUnitGid.value}/aggregate/preview`, {
    blockKey: activeBlockKey.value,
    periodKey: detail.value.periodKey,
    selectedCompIds: aggCompIds.value
  })) as any
}
async function runAggExecute() {
  const res: any = await api.post(`/materials/${relUnitGid.value}/aggregate/execute`, {
    blockKey: activeBlockKey.value,
    periodKey: detail.value.periodKey,
    selectedCompIds: aggCompIds.value,
    allowIncomplete: !aggPreview.value.complete
  })
  ElMessage.success(res.complete ? '跨单位完整汇总已完成' : '已保存不完整汇总草稿')
  aggVisible.value = false
  await loadDetail(activeBlockKey.value)
}

// 导出 & 回导（校验 Blob 是否为错误 JSON，防止下载损坏文件）
async function exportExcel(exportMode: 'STANDARD' | 'PRESENTATION') {
  const { materialName, sourceCompName, periodKey } = detail.value
  const resp = await api.post<Blob>(`/materials/${relUnitGid.value}/export`, null, {
    params: { periodKey, exportMode },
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
  a.download = `${materialName}_${sourceCompName}${exportMode === 'PRESENTATION' ? '_正式展示版' : ''}.xlsx`
  a.click()
  URL.revokeObjectURL(url)
  if (exportMode === 'PRESENTATION') ElMessage.success('正式展示版 Excel 已导出')
}
function exportCsv() {
  const rowsToExport = activeBlock.value?.queryConfig?.exportAll === false ? pagedRows.value : filteredRows.value
  exportRowsToCsv(`${detail.value.materialName}_${activeBlock.value?.blockName}.csv`, activeBlock.value?.fields || [], rowsToExport, multiOrgReadOnly.value)
  ElMessage.success(`已导出 ${rowsToExport.length} 条记录`)
}

const importVisible = ref(false)
const detailImportMode = ref('SYNC_KEYS')
const importKeyFields = ref<string[]>([])
const importFileInputRef = ref<HTMLInputElement | null>(null)
const importPreview = ref<any>(null)
function resetImportDialog() {
  importPreview.value = null
  if (importFileInputRef.value) importFileInputRef.value.value = ''
}
async function onFileSelect(ev: Event) {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  importPreview.value = null
  if (!file) return
  const fd = new FormData()
  fd.append('file', file)
  const qs = new URLSearchParams()
  qs.append('detailImportMode', detailImportMode.value)
  if (detailImportMode.value === 'SYNC_KEYS' && importKeyFields.value.length) {
    importKeyFields.value.forEach((kf) => qs.append('keyFields', kf))
  }
  const preview = await api.post(
    `/materials/${relUnitGid.value}/import/preview?${qs.toString()}`,
    fd
  )
  if (input.files?.[0] === file) importPreview.value = preview
}
async function commitImport() {
  await api.post(`/import-executions/${importPreview.value.execGid}/commit`)
  ElMessage.success('标准 Excel 回导提交成功')
  importVisible.value = false
  resetImportDialog()
  await loadDetail(activeBlockKey.value, 1, detailPageSize.value)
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

function nodeLabel(n: string) {
  return ({
    DRAFT: '初始填报', MGMT_FILL: '管理填报(退回)', MGMT_AUDIT: '待管理审核', MGMT_REVIEW: '待管理复核',
    LEGAL_FILL: '法人填报', LEGAL_AUDIT: '待法人审核', LEGAL_REVIEW: '待法人复核', COMPLETED: '已办结'
  } as any)[n] || n
}

function handleBeforeUnload(e: BeforeUnloadEvent) {
  if (dirty.value) {
    e.preventDefault()
    e.returnValue = ''
  }
}

watch(relUnitGid, () => {
  valResult.value = null
  resetDetailFilters()
  loadDetail()
})
onMounted(() => {
  window.addEventListener('beforeunload', handleBeforeUnload)
  loadDetail()
})
onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', handleBeforeUnload)
  session.setUnsaved(false)
})
</script>

<style scoped>
.tab-header-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
}
.detail-filter-bar {
  padding: 10px 12px 0;
  margin-bottom: 10px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
}
.pager-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 12px;
  flex-wrap: wrap;
  gap: 8px;
}
.val-summary-bar {
  margin-top: 10px;
  padding: 8px 12px;
  border-radius: 6px;
  font-size: 13px;
  background: #f0fdf4;
  color: #166534;
  border: 1px solid #bbf7d0;
}
.val-summary-bar.has-err {
  background: #fef2f2;
  color: #991b1b;
  border-color: #fecaca;
}
.val-summary-bar.has-warn {
  background: #fffbeb;
  color: #92400e;
  border-color: #fde68a;
}
</style>
