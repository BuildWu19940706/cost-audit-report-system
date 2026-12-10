<template>
  <el-card shadow="never" class="tmpl-page-card">
    <!-- 顶部紧凑统计概览条（兼作一键状态筛选） -->
    <div class="rpt-kpi-strip" role="group" aria-label="模板状态快速筛选">
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': quickStatus === 'ALL' }"
        :aria-pressed="quickStatus === 'ALL'"
        @click="setQuickStatus('ALL')"
      >
        <span class="rpt-kpi-label">全部模板</span>
        <span class="rpt-kpi-value">{{ templates.length }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': quickStatus === 'PUBLISHED' }"
        :aria-pressed="quickStatus === 'PUBLISHED'"
        @click="setQuickStatus('PUBLISHED')"
      >
        <span class="rpt-kpi-label">已发布</span>
        <span class="rpt-kpi-value kpi-approved">{{ publishedCount }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': quickStatus === 'DRAFT' }"
        :aria-pressed="quickStatus === 'DRAFT'"
        @click="setQuickStatus('DRAFT')"
      >
        <span class="rpt-kpi-label">有待发草稿</span>
        <span class="rpt-kpi-value kpi-warning">{{ draftCount }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': quickStatus === 'BOUND' }"
        :aria-pressed="quickStatus === 'BOUND'"
        @click="setQuickStatus('BOUND')"
      >
        <span class="rpt-kpi-label">任务已采用</span>
        <span class="rpt-kpi-value kpi-normal">{{ boundCount }}</span>
      </button>
    </div>

    <!-- 主工具栏：常用筛选外露 + 次要条件可折叠 + 单一主按钮 -->
    <div class="rpt-toolbar">
      <div class="rpt-toolbar-group">
        <el-input
          v-model="keyword"
          placeholder="搜索模板编码或名称（回车查询）"
          aria-label="搜索模板编码或名称"
          clearable
          size="small"
          class="tmpl-search-input"
          @keyup.enter="loadTemplates"
          @clear="loadTemplates"
        />
        <el-select
          v-model="tableType"
          placeholder="报表类型"
          aria-label="按报表类型筛选"
          clearable
          size="small"
          class="tmpl-filter-select"
          @change="loadTemplates"
        >
          <el-option label="维度表" value="DIMENSION" />
          <el-option label="明细表" value="DETAIL" />
          <el-option label="查询表" value="QUERY" />
          <el-option label="多数据块报表" value="MULTI" />
        </el-select>
        <el-button size="small" @click="loadTemplates">查询</el-button>
        <el-button
          size="small"
          text
          type="primary"
          :aria-expanded="showAdvancedFilter"
          @click="showAdvancedFilter = !showAdvancedFilter"
        >
          {{ showAdvancedFilter ? '收起筛选' : '更多筛选' }}
          <span v-if="advancedFilterCount" class="filter-count-dot">{{ advancedFilterCount }}</span>
        </el-button>
        <el-button v-if="hasAnyFilter" size="small" link type="info" @click="resetAllFilters">
          清空筛选
        </el-button>
      </div>

      <div class="rpt-toolbar-group">
        <el-button size="small" type="primary" plain @click="openExcelImportDialog">
          导入 Excel 生成模板
        </el-button>
        <el-dropdown trigger="click" @command="onMoreToolCommand">
          <el-button size="small" :loading="importingT1">
            更多工具
            <el-icon class="el-icon--right" aria-hidden="true"><ArrowDown /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="bundle-import">导入配置包 JSON（应用草稿）</el-dropdown-item>
              <el-dropdown-item command="type-mgr">自定义报表类型管理</el-dropdown-item>
              <el-dropdown-item divided command="t1-draft">生成 36 张 T1 成本调查表（仅草稿）</el-dropdown-item>
              <el-dropdown-item command="t1-publish">生成 36 张 T1 成本调查表并一键发布</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <el-button size="small" type="primary" @click="openCreateDialog">
          + 新建报表模板
        </el-button>
      </div>
    </div>

    <!-- 可折叠次要筛选区 -->
    <div v-if="showAdvancedFilter" class="advanced-filter-bar">
      <div class="rpt-toolbar-group">
        <label class="filter-field-label" for="tmpl-scope-select">适用范围</label>
        <el-select
          id="tmpl-scope-select"
          v-model="scopeType"
          placeholder="全部范围"
          clearable
          size="small"
          class="tmpl-filter-select"
          @change="loadTemplates"
        >
          <el-option label="公共模板" value="COMMON" />
          <el-option label="任务专用" value="TASK" />
        </el-select>
      </div>
      <span class="rpt-secondary">次要条件切换后自动刷新列表；可配合上方状态卡片快速定位草稿或已发布版本。</span>
    </div>

    <!-- 勾选模板后的上下文批量操作条 -->
    <div v-if="selectedTemplates.length" class="selection-action-bar" role="status" aria-live="polite">
      <span class="selection-summary">
        已勾选 <strong class="rpt-num-inline">{{ selectedTemplates.length }}</strong> 张模板
      </span>
      <div class="rpt-toolbar-group">
        <el-dropdown trigger="click" @command="onExportBundle">
          <el-button size="small" type="primary" plain>
            导出配置包 JSON
            <el-icon class="el-icon--right" aria-hidden="true"><ArrowDown /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="PREFER_PUBLISHED">优先导出最新发布版（推荐发生产）</el-dropdown-item>
              <el-dropdown-item command="PREFER_DRAFT">优先导出当前最新草稿</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <el-button size="small" link type="info" @click="clearSelection">取消勾选</el-button>
      </div>
    </div>

    <!-- 核心模板台账表格（1920 弹性视口高度最大化） -->
    <el-table
      ref="mainTableRef"
      v-loading="loadingList"
      :data="pagedTemplates"
      row-key="tmplGid"
      border
      stripe
      size="small"
      class="rpt-table--compact"
      :max-height="tableMaxHeight"
      @selection-change="onTemplateSelectionChange"
    >
      <el-table-column type="selection" width="44" align="center" :reserve-selection="true" />
      <el-table-column prop="tmplCode" label="模板编码" width="185" show-overflow-tooltip>
        <template #default="{ row }">
          <span class="rpt-code">{{ row.tmplCode }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="tmplName" label="模板名称" min-width="260" show-overflow-tooltip>
        <template #default="{ row }">
          <span class="tmpl-name-text">{{ row.tmplName }}</span>
        </template>
      </el-table-column>
      <el-table-column label="报表类型" width="145" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="typeTag(row.primaryTableType)" effect="light">
            {{ typeLabel(row.primaryTableType) }}
          </el-tag>
          <span v-if="row.blockCount > 1" class="block-count-hint">{{ row.blockCount }}块</span>
        </template>
      </el-table-column>
      <el-table-column label="适用范围" width="105" align="center">
        <template #default="{ row }">
          <el-tag :type="row.scopeType === 'COMMON' ? 'primary' : 'warning'" size="small" effect="plain">
            {{ row.scopeType === 'COMMON' ? '公共模板' : '任务专用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="最新发布版" width="115" align="center">
        <template #default="{ row }">
          <span v-if="row.latestVersionNo" class="rpt-badge rpt-badge--approved rpt-num-inline">
            V{{ row.latestVersionNo }}
          </span>
          <span v-else class="rpt-muted">未发布</span>
        </template>
      </el-table-column>
      <el-table-column label="草稿状态" width="105" align="center">
        <template #default="{ row }">
          <span v-if="row.draftVersionGid" class="rpt-badge rpt-badge--warning">有草稿</span>
          <span v-else class="rpt-muted">-</span>
        </template>
      </el-table-column>
      <el-table-column label="采用任务数" width="105" align="right">
        <template #default="{ row }">
          <span class="rpt-num">{{ row.boundTaskCount || 0 }}</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="255" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openDesigner(row.draftVersionGid || row.latestVersionGid)">
            {{ row.draftVersionGid ? '编辑草稿' : '设计/查看' }}
          </el-button>
          <el-button
            v-if="row.latestVersionGid && !row.draftVersionGid"
            link
            type="warning"
            size="small"
            :loading="creatingDraftId === String(row.tmplGid)"
            @click="createNewDraft(row.tmplGid)"
          >
            调整草稿
          </el-button>
          <el-button
            link
            type="info"
            size="small"
            :loading="loadingVersionId === String(row.tmplGid)"
            @click="openVersions(row)"
          >
            版本({{ row.publishedCount }})
          </el-button>
          <el-button
            link
            type="danger"
            size="small"
            :disabled="row.deletable === false"
            :loading="deletingTmplId === String(row.tmplGid)"
            :title="row.deletable === false ? `不能删除：${row.deleteBlockedReason || '模板已被引用'}` : '删除模板'"
            @click="deleteTemplate(row)"
          >
            删除
          </el-button>
        </template>
      </el-table-column>

      <template #empty>
        <div class="rpt-empty">
          <template v-if="hasAnyFilter">
            <p class="rpt-empty-title">未找到符合条件的报表模板</p>
            <p class="rpt-empty-desc">
              当前筛选条件{{ keyword ? `（关键词“${keyword}”）` : '' }}下暂无匹配记录，请调整筛选条件或清空后查看全部模板。
            </p>
            <div class="rpt-empty-actions">
              <el-button size="small" type="primary" plain @click="resetAllFilters">清空筛选</el-button>
            </div>
          </template>
          <template v-else>
            <p class="rpt-empty-title">暂无报表模板</p>
            <p class="rpt-empty-desc">可新建空白/复制模板，或导入标准 Excel 模板快速生成草稿。</p>
            <div class="rpt-empty-actions">
              <el-button size="small" type="primary" @click="openCreateDialog">+ 新建报表模板</el-button>
              <el-button size="small" @click="openExcelImportDialog">导入 Excel 生成模板</el-button>
            </div>
          </template>
        </div>
      </template>
    </el-table>

    <div class="table-footer-bar">
      <span class="rpt-secondary">
        共 <strong class="rpt-num-inline">{{ filteredTemplates.length }}</strong> 张模板
        <template v-if="filteredTemplates.length !== templates.length">
          （当前筛选自 {{ templates.length }} 张）
        </template>
      </span>
      <el-pagination
        v-model:current-page="pageNo"
        v-model:page-size="pageSize"
        :page-sizes="[10, 20, 50, 100]"
        :total="filteredTemplates.length"
        layout="total, sizes, prev, pager, next"
        size="small"
      />
    </div>
  </el-card>

  <!-- 新建/复制模板弹窗 (T-05 + T-07) -->
  <el-dialog
    v-model="createVisible"
    title="新建报表模板"
    width="720px"
    close-on-press-escape
    @opened="focusCreateCodeInput"
    @closed="resetCreateValidation"
  >
    <el-form
      ref="createFormRef"
      :model="createForm"
      :rules="createRules"
      label-width="112px"
      size="small"
      @submit.prevent="submitCreate"
    >
      <el-form-item label="创建方式">
        <el-radio-group v-model="createForm.createMode">
          <el-radio value="BLANK">空白创建</el-radio>
          <el-radio value="COPY">复制已有已发布模板</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item v-if="createForm.createMode === 'COPY'" label="复制来源模板" prop="copyFromVersionGid">
        <el-select v-model="createForm.copyFromVersionGid" filterable style="width:100%" placeholder="请选择已发布模板">
          <el-option
            v-for="t in publishedTemplates"
            :key="t.latestVersionGid"
            :label="`${t.tmplName} (${t.tmplCode} · V${t.latestVersionNo})`"
            :value="String(t.latestVersionGid)"
          />
        </el-select>
      </el-form-item>
      <el-row :gutter="12">
        <el-col :span="12">
          <el-form-item label="模板编码" prop="tmplCode">
            <el-input ref="createCodeInputRef" v-model="createForm.tmplCode" placeholder="例如 RPT_CUSTOM_01" />
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="模板名称" prop="tmplName">
            <el-input v-model="createForm.tmplName" placeholder="例如 自定义管输费用表" />
          </el-form-item>
        </el-col>
      </el-row>
      <el-form-item label="适用范围">
        <el-radio-group v-model="createForm.scopeType">
          <el-radio value="COMMON">公共模板（全任务可选）</el-radio>
          <el-radio value="TASK">任务专用模板（仅所属任务可选）</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item v-if="createForm.scopeType === 'TASK'" label="归属监审任务" prop="ownerTaskGid">
        <el-select v-model="createForm.ownerTaskGid" style="width:100%" placeholder="选择该专用模板归属的监审任务">
          <el-option
            v-for="tk in session.tasks"
            :key="tk.taskGid"
            :label="`${tk.taskTitle} (${tk.startYear}-${tk.endYear})`"
            :value="String(tk.taskGid)"
          />
        </el-select>
      </el-form-item>

      <template v-if="createForm.createMode === 'BLANK'">
        <el-form-item label="数据块配置">
          <div class="dialog-subblock">
            <div class="dialog-subblock-head">
              <span class="rpt-secondary">支持单块或多块混合配置（填报页按块生成页签）</span>
              <el-button size="small" type="primary" plain @click="addCreateBlockRow">+ 添加数据块</el-button>
            </div>
            <el-table :data="createForm.blocks" border size="small">
              <el-table-column label="块编码" width="135">
                <template #default="{ row }"><el-input v-model="row.blockKey" size="small" placeholder="如 BLK_MAIN" /></template>
              </el-table-column>
              <el-table-column label="块名称">
                <template #default="{ row }"><el-input v-model="row.blockName" size="small" placeholder="如 主数据块" /></template>
              </el-table-column>
              <el-table-column label="报表类型" width="205">
                <template #default="{ row }">
                  <el-select v-model="row.typeCode" size="small" style="width:100%">
                    <el-option v-for="rt in reportTypes" :key="rt.typeCode" :label="rt.typeName" :value="rt.typeCode" />
                  </el-select>
                </template>
              </el-table-column>
              <el-table-column label="操作" width="56" align="center">
                <template #default="{ $index }">
                  <el-button link type="danger" size="small" :disabled="createForm.blocks.length <= 1" @click="createForm.blocks.splice($index, 1)">删除</el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </el-form-item>
      </template>
    </el-form>
    <template #footer>
      <el-button @click="createVisible = false">取消</el-button>
      <el-button type="primary" :loading="creatingTemplate" @click="submitCreate">创建草稿并打开设计器</el-button>
    </template>
  </el-dialog>

  <!-- 报表类型管理弹窗 (T-02) -->
  <el-dialog
    v-model="typeMgrVisible"
    title="自定义报表类型管理"
    width="780px"
    close-on-press-escape
    @opened="focusTypeCodeInput"
  >
    <el-form inline size="small" class="dialog-inline-form" @submit.prevent="addReportType">
      <el-form-item label="编码">
        <el-input ref="typeCodeInputRef" v-model="newTypeForm.typeCode" placeholder="如 DTL_PIPE" style="width:124px" />
      </el-form-item>
      <el-form-item label="名称">
        <el-input v-model="newTypeForm.typeName" placeholder="如 管线专表明细" style="width:155px" />
      </el-form-item>
      <el-form-item label="分类">
        <el-select v-model="newTypeForm.tableType" style="width:105px">
          <el-option value="DIMENSION" label="维度表" />
          <el-option value="DETAIL" label="明细表" />
          <el-option value="QUERY" label="查询表" />
        </el-select>
      </el-form-item>
      <el-form-item label="存储">
        <el-select v-model="newTypeForm.storageMode" style="width:118px">
          <el-option value="DIM_JSON" label="维度JSON" />
          <el-option value="DTL_JSON" label="明细JSON" />
          <el-option value="ENTITY" label="物理实体" />
          <el-option value="QUERY_ONLY" label="只读查询" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" :loading="addingType" native-type="submit">新增类型</el-button>
      </el-form-item>
    </el-form>
    <el-table :data="reportTypes" border size="small" max-height="360">
      <el-table-column prop="typeCode" label="类型编码" width="140">
        <template #default="{ row }"><span class="rpt-code">{{ row.typeCode }}</span></template>
      </el-table-column>
      <el-table-column prop="typeName" label="类型名称" min-width="160" show-overflow-tooltip />
      <el-table-column label="基础分类" width="100" align="center">
        <template #default="{ row }">{{ tableTypeLabel(row.tableType) }}</template>
      </el-table-column>
      <el-table-column label="存储方式" width="110" align="center">
        <template #default="{ row }">{{ storageModeLabel(row.storageMode) }}</template>
      </el-table-column>
      <el-table-column label="来源" width="80" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="row.builtin ? 'info' : 'success'" effect="plain">
            {{ row.builtin ? '内置' : '自定义' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="76" align="center">
        <template #default="{ row }">
          <el-button v-if="!row.builtin" link type="danger" size="small" @click="delReportType(row)">删除</el-button>
          <span v-else class="rpt-muted">-</span>
        </template>
      </el-table-column>
    </el-table>
  </el-dialog>

  <!-- 历史版本弹窗 -->
  <el-dialog
    v-model="verListVisible"
    :title="versionHistoryTitle"
    width="660px"
    close-on-press-escape
  >
    <el-table :data="versionHistory" border size="small" max-height="380">
      <el-table-column label="版本" width="82" align="center">
        <template #default="{ row }"><span class="rpt-num-inline">V{{ row.versionNo }}</span></template>
      </el-table-column>
      <el-table-column label="状态" width="105" align="center">
        <template #default="{ row }">
          <span class="rpt-badge" :class="row.versionState === 'DRAFT' ? 'rpt-badge--warning' : 'rpt-badge--approved'">
            {{ versionStateLabel(row.versionState) }}
          </span>
        </template>
      </el-table-column>
      <el-table-column prop="publishedBy" label="发布人" width="115">
        <template #default="{ row }">{{ row.publishedBy || '-' }}</template>
      </el-table-column>
      <el-table-column prop="publishedAt" label="发布时间" min-width="170">
        <template #default="{ row }"><span class="rpt-num-inline">{{ row.publishedAt || '-' }}</span></template>
      </el-table-column>
      <el-table-column label="操作" width="90" align="center">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="verListVisible = false; openDesigner(row.tmplVersionGid)">打开</el-button>
        </template>
      </el-table-column>
      <template #empty>
        <div class="rpt-empty">
          <p class="rpt-empty-title">暂无版本记录</p>
        </div>
      </template>
    </el-table>
  </el-dialog>

  <!-- 标准 Excel 模板导入弹窗（强校验，仅支持维度表 / 公共明细表 / 查询表） -->
  <el-dialog
    v-model="excelImportVisible"
    title="标准 Excel 模板导入（维度表 / 公共明细表 / 查询表）"
    width="980px"
    close-on-press-escape
    @closed="resetExcelImport"
  >
    <el-alert
      type="info"
      :closable="false"
      class="dialog-alert"
      title="请先下载标准导入 Excel 模板并按规范填写（仅支持 DIMENSION 维度表、DETAIL_JSON 公共明细表、QUERY 查询表）。物理实体明细表请点击「新建报表模板」引用内部物理字段。"
    />
    <div class="upload-bar">
      <el-button type="primary" plain size="small" :loading="downloadingStdExcel" @click="downloadStandardExcelTemplate">
        1. 下载标准 Excel 导入模板 (.xlsx)
      </el-button>
      <label class="file-picker-label">
        <span class="file-picker-btn">2. 选择 Excel 文件 (.xlsx / .xls)</span>
        <input
          ref="excelFileInputRef"
          type="file"
          accept=".xlsx,.xls"
          aria-label="选择标准 Excel 模板文件"
          class="sr-only-input"
          @change="onExcelFileSelect"
        />
      </label>
      <span v-if="excelFileName" class="rpt-secondary">已选文件：{{ excelFileName }}</span>
      <span v-if="parsingExcel" class="parsing-status" role="status" aria-live="polite">正在执行强校验...</span>
    </div>

    <div v-if="excelPreview">
      <div v-if="!excelPreview.valid" class="preview-section">
        <el-alert
          type="error"
          :closable="false"
          class="dialog-alert-sm"
          :title="`标准模板校验未通过：共发现 ${excelPreview.errorCount} 处错误，请按下方定位修正 Excel 后重新上传`"
        />
        <el-table :data="excelPreview.errors || []" border size="small" max-height="260">
          <el-table-column prop="sheet" label="工作表" width="130" />
          <el-table-column label="行号" width="84" align="center">
            <template #default="{ row }"><span class="rpt-num-inline">{{ row.rowNo > 0 ? `第 ${row.rowNo} 行` : '-' }}</span></template>
          </el-table-column>
          <el-table-column prop="column" label="列名 / 位置" width="150" show-overflow-tooltip />
          <el-table-column prop="message" label="错误原因与修正指引" min-width="320" />
        </el-table>
      </div>

      <el-alert
        v-if="excelPreview.warnings?.length"
        type="warning"
        :closable="false"
        class="dialog-alert-sm"
        :title="`共 ${excelPreview.warnings.length} 条提示：${excelPreview.warnings.join('；')}`"
      />

      <div v-if="excelPreview.valid && (excelPreview.templates || []).length">
        <el-alert
          type="success"
          :closable="false"
          class="dialog-alert-sm"
          :title="`校验通过：共解析出 ${excelPreview.templateCount} 张标准模板（空行已自动忽略）。勾选后生成草稿，绝不自动发布。`"
        />
        <el-table
          ref="excelTmplTableRef"
          :data="excelPreview.templates || []"
          border
          size="small"
          max-height="360"
          @selection-change="onExcelTemplateSelectionChange"
        >
          <el-table-column type="selection" width="44" align="center" />
          <el-table-column type="expand" width="38">
            <template #default="{ row }">
              <div class="expand-preview-panel">
                <div v-for="blk in row.blocks || []" :key="blk.blockKey" class="expand-block-item">
                  <div class="expand-block-head">
                    <strong>数据块：{{ blk.blockName }} ({{ blk.blockKey }})</strong>
                    <el-tag size="small" :type="importTypeTag(blk.importTypeCode)">{{ importTypeLabel(blk.importTypeCode) }}</el-tag>
                    <span class="rpt-secondary">单位：{{ blk.unitInfo }}</span>
                    <span v-if="blk.enableUnitAgg" class="agg-enabled-hint">已开启单位汇总</span>
                  </div>
                  <div class="expand-sub-label">业务字段 ({{ blk.fields?.length || 0 }})：</div>
                  <div class="expand-tag-list">
                    <el-tag v-for="f in blk.fields || []" :key="f.fieldKey" size="small" effect="plain">
                      {{ f.headerPath ? `${f.headerPath} / ` : '' }}{{ f.fieldName }} ({{ f.fieldCode }} · {{ dataTypeLabel(f.dataType) }}<template v-if="f.queryable"> · 查询:{{ queryModeLabel(f.queryMode) }}</template>)
                    </el-tag>
                  </div>
                  <div v-if="blk.tableType === 'DIMENSION' && blk.items?.length">
                    <div class="expand-sub-label">
                      维度行项目 (共 {{ blk.items.length }} 行，展示前 12 项)：
                    </div>
                    <div class="expand-tag-list">
                      <el-tag
                        v-for="it in blk.items.slice(0, 12)"
                        :key="it.itemKey"
                        size="small"
                        :type="it.rowType === 'SECTION' ? 'warning' : 'info'"
                      >
                        {{ it.itemCode }} · {{ it.itemName }}<template v-if="it.rowType === 'SECTION'"> [分节只读]</template>
                      </el-tag>
                    </div>
                  </div>
                </div>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="tmplCode" label="模板编码" width="175">
            <template #default="{ row }"><span class="rpt-code">{{ row.tmplCode }}</span></template>
          </el-table-column>
          <el-table-column prop="tmplName" label="模板名称" min-width="200" show-overflow-tooltip />
          <el-table-column label="作用域" width="90" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="row.scopeType === 'COMMON' ? 'info' : 'warning'">
                {{ row.scopeType === 'COMMON' ? '公共' : '任务专用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="包含类型" width="180">
            <template #default="{ row }">
              <el-tag
                v-for="tp in row.tableTypes || []"
                :key="tp"
                size="small"
                :type="importTypeTag(tp)"
                style="margin-right:4px"
              >
                {{ importTypeLabel(tp) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="结构摘要" width="150" align="center">
            <template #default="{ row }">
              <span class="rpt-num-inline">
                {{ row.blockCount }}块 / {{ row.totalFields }}列<template v-if="row.totalItems"> / {{ row.totalItems }}项</template>
              </span>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <template #footer>
      <el-button @click="excelImportVisible = false">关闭</el-button>
      <el-button
        type="primary"
        :loading="creatingFromExcel"
        :disabled="!excelPreview?.valid || !selectedExcelTemplates.length"
        @click="confirmCreateFromExcel"
      >
        生成模板草稿 ({{ selectedExcelTemplates.length }})
      </el-button>
    </template>
  </el-dialog>

  <!-- 跨环境模板配置包导入预检弹窗（无变动不生成草稿，绝不自动发布） -->
  <el-dialog
    v-model="bundleImportVisible"
    title="导入模板配置包（应用至草稿 · 无变动自动跳过）"
    width="780px"
    close-on-press-escape
    @closed="resetBundleImport"
  >
    <el-alert
      type="info"
      :closable="false"
      class="dialog-alert"
      title="上传其他环境导出的模板配置 JSON，系统将自动比对规范指纹：无变动直接跳过；有变动则生成或更新草稿（不自动发布），核验后在发布中心发布即可生效。"
    />
    <div class="upload-bar">
      <el-button type="primary" plain size="small" @click="downloadSampleBundle">1. 下载标准配置样例 JSON</el-button>
      <label class="file-picker-label">
        <span class="file-picker-btn">2. 选择配置包文件 (.json)</span>
        <input
          ref="bundleFileInputRef"
          type="file"
          accept=".json"
          aria-label="选择模板配置包 JSON 文件"
          class="sr-only-input"
          @change="onBundleFileSelect"
        />
      </label>
      <span v-if="bundleFileName" class="rpt-secondary">已选文件：{{ bundleFileName }}</span>
    </div>

    <div v-if="bundlePreview">
      <el-descriptions :column="5" border size="small" class="dialog-alert-sm">
        <el-descriptions-item label="配置包总数"><span class="rpt-num-inline">{{ bundlePreview.total }}</span></el-descriptions-item>
        <el-descriptions-item label="新建模板草稿"><span class="rpt-num-inline">{{ bundlePreview.createdTemplateCount }}</span></el-descriptions-item>
        <el-descriptions-item label="派生新草稿"><span class="rpt-num-inline">{{ bundlePreview.createdDraftCount }}</span></el-descriptions-item>
        <el-descriptions-item label="更新现有草稿"><span class="rpt-num-inline">{{ bundlePreview.updatedDraftCount }}</span></el-descriptions-item>
        <el-descriptions-item label="无变动跳过"><span class="rpt-num-inline">{{ bundlePreview.skippedNoChangeCount }}</span></el-descriptions-item>
      </el-descriptions>
      <el-table :data="bundlePreview.items || []" border size="small" max-height="300">
        <el-table-column prop="tmplCode" label="模板编码" width="165">
          <template #default="{ row }"><span class="rpt-code">{{ row.tmplCode }}</span></template>
        </el-table-column>
        <el-table-column prop="tmplName" label="模板名称" min-width="175" show-overflow-tooltip />
        <el-table-column label="处理动作" width="130" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="bundleActionTag(row.action)">{{ bundleActionLabel(row.action) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="summary" label="预检说明" min-width="230" show-overflow-tooltip />
      </el-table>
    </div>

    <template #footer>
      <el-button @click="bundleImportVisible = false">关闭</el-button>
      <el-button
        type="primary"
        :loading="applyingBundle"
        :disabled="!bundlePreview || !bundlePreview.canImport"
        @click="confirmImportBundle"
      >
        确认应用至草稿
      </el-button>
    </template>
  </el-dialog>

  <!-- 多块可视化设计器弹窗 -->
  <TemplateDesignerDialog
    v-if="hasOpenedDesigner"
    :key="designerOpenCount"
    v-model:visible="designerVisible"
    :version-gid="designerVerGid"
    :report-types="reportTypes"
    @saved="onDesignerChanged"
    @published="onDesignerChanged"
  />
</template>

<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { api } from '../../api/client'
import { useSessionStore } from '../../stores/session'
import { confirmAction } from '../../utils/confirmAction'
import {
  dataTypeLabel,
  queryModeLabel,
  storageModeLabel,
  tableTypeLabel,
  versionStateLabel
} from '../../utils/labels'

const TemplateDesignerDialog = defineAsyncComponent(() => import('./TemplateDesignerDialog.vue'))

const route = useRoute()
const session = useSessionStore()

const keyword = ref('')
const scopeType = ref('')
const tableType = ref('')
const quickStatus = ref<'ALL' | 'PUBLISHED' | 'DRAFT' | 'BOUND'>('ALL')
const showAdvancedFilter = ref(false)
const templates = ref<any[]>([])
const loadingList = ref(false)
let latestListRequest = 0
const reportTypes = ref<any[]>([])
/** 内置报表类型兜底（CR-008）：后端种子数据缺失或接口异常时保证新建弹窗仍可选用 */
const FALLBACK_REPORT_TYPES = [
  { typeCode: 'DIMENSION', typeName: '维度表（固定项目）', tableType: 'DIMENSION', storageMode: 'DIM_JSON', builtin: true },
  { typeCode: 'DETAIL_JSON', typeName: '公共JSON明细表', tableType: 'DETAIL', storageMode: 'DTL_JSON', builtin: true },
  { typeCode: 'ENT_ACCOUNT', typeName: '实体明细 - 会计主体相关性', tableType: 'DETAIL', storageMode: 'ENTITY', resourceGid: 8001, builtin: true },
  { typeCode: 'ENT_ASSET', typeName: '实体明细 - 特殊资产卡片', tableType: 'DETAIL', storageMode: 'ENTITY', resourceGid: 8002, builtin: true },
  { typeCode: 'ENT_VOUCHER', typeName: '实体明细 - 特殊凭证明细', tableType: 'DETAIL', storageMode: 'ENTITY', resourceGid: 8003, builtin: true },
  { typeCode: 'QUERY', typeName: '查询表（只读接口）', tableType: 'QUERY', storageMode: 'QUERY_ONLY', builtin: true }
]
const pageNo = ref(1)
const pageSize = ref(20)
const importingT1 = ref(false)
const selectedTemplates = ref<any[]>([])
const mainTableRef = ref<any>(null)
const creatingDraftId = ref('')
const deletingTmplId = ref('')
const loadingVersionId = ref('')

const publishedCount = computed(() => templates.value.filter((t) => t.latestVersionNo).length)
const draftCount = computed(() => templates.value.filter((t) => t.draftVersionGid).length)
const boundCount = computed(() => templates.value.filter((t) => (t.boundTaskCount || 0) > 0).length)
const advancedFilterCount = computed(() => (scopeType.value ? 1 : 0))
const hasAnyFilter = computed(() => Boolean(keyword.value.trim() || tableType.value || scopeType.value || quickStatus.value !== 'ALL'))

const filteredTemplates = computed(() => {
  if (quickStatus.value === 'PUBLISHED') return templates.value.filter((t) => t.latestVersionNo)
  if (quickStatus.value === 'DRAFT') return templates.value.filter((t) => t.draftVersionGid)
  if (quickStatus.value === 'BOUND') return templates.value.filter((t) => (t.boundTaskCount || 0) > 0)
  return templates.value
})

const tableMaxHeight = computed(() => {
  let offset = 286
  if (showAdvancedFilter.value) offset += 46
  if (selectedTemplates.value.length) offset += 44
  return `calc(100vh - ${offset}px)`
})

function setQuickStatus(status: 'ALL' | 'PUBLISHED' | 'DRAFT' | 'BOUND') {
  quickStatus.value = status
  pageNo.value = 1
}

function resetAllFilters() {
  const needReload = Boolean(keyword.value.trim() || tableType.value || scopeType.value)
  keyword.value = ''
  tableType.value = ''
  scopeType.value = ''
  quickStatus.value = 'ALL'
  pageNo.value = 1
  if (needReload) loadTemplates()
}

function onTemplateSelectionChange(rows: any[]) {
  selectedTemplates.value = rows || []
}

function clearSelection() {
  mainTableRef.value?.clearSelection()
  selectedTemplates.value = []
}

function onMoreToolCommand(cmd: string) {
  if (cmd === 'bundle-import') openBundleImportDialog()
  else if (cmd === 'type-mgr') typeMgrVisible.value = true
  else if (cmd === 't1-draft') onImportT1('draft')
  else if (cmd === 't1-publish') onImportT1('publish')
}

function triggerJsonDownload(filename: string, obj: any) {
  const blob = new Blob([JSON.stringify(obj, null, 2)], { type: 'application/json;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  a.click()
  URL.revokeObjectURL(url)
}

async function onExportBundle(sourceMode: string) {
  if (!selectedTemplates.value.length) return
  const tmplGids = selectedTemplates.value.map((t) => t.tmplGid)
  const bundle: any = await api.post('/templates/config-bundle/export', { tmplGids, sourceMode })
  const tag = tmplGids.length === 1 ? selectedTemplates.value[0].tmplCode : `批量${tmplGids.length}张`
  triggerJsonDownload(`报表模板配置包_${tag}_${new Date().toISOString().slice(0, 10)}.json`, bundle)
  ElMessage.success(`已导出 ${bundle.templateCount} 张模板配置 JSON，可直接导入其他环境草稿`)
}

// 标准 Excel 模板导入（维度表 / 公共明细表 / 查询表）
const excelImportVisible = ref(false)
const excelFileInputRef = ref<HTMLInputElement | null>(null)
const excelTmplTableRef = ref<any>(null)
const downloadingStdExcel = ref(false)
const parsingExcel = ref(false)
const creatingFromExcel = ref(false)
const excelPreview = ref<any>(null)
const excelFileName = ref('')
const selectedExcelTemplates = ref<any[]>([])

function openExcelImportDialog() {
  resetExcelImport()
  excelImportVisible.value = true
}
function resetExcelImport() {
  excelPreview.value = null
  excelFileName.value = ''
  selectedExcelTemplates.value = []
  if (excelFileInputRef.value) excelFileInputRef.value.value = ''
}
function onExcelTemplateSelectionChange(rows: any[]) {
  selectedExcelTemplates.value = rows || []
}
function importTypeLabel(code: string) {
  return ({ DIMENSION: '维度表', DETAIL_JSON: '公共明细表', QUERY: '查询表' } as any)[code] || code
}
function importTypeTag(code: string) {
  return ({ DIMENSION: 'primary', DETAIL_JSON: 'warning', QUERY: 'success' } as any)[code] || 'info'
}
async function downloadStandardExcelTemplate() {
  downloadingStdExcel.value = true
  try {
    const resp: any = await api.get('/templates/import-excel/standard-template', { responseType: 'blob' })
    const raw = resp?.data ?? resp
    const blob = raw instanceof Blob ? raw : new Blob([raw], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' })
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = '报表模板标准导入模板.xlsx'
    a.click()
    URL.revokeObjectURL(url)
    ElMessage.success('已下载标准 Excel 导入模板（含维度表 / 公共明细表 / 查询表示例）')
  } finally {
    downloadingStdExcel.value = false
  }
}
async function onExcelFileSelect(ev: Event) {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  excelPreview.value = null
  selectedExcelTemplates.value = []
  if (!file) return
  excelFileName.value = file.name
  parsingExcel.value = true
  try {
    const fd = new FormData()
    fd.append('file', file)
    const res: any = await api.post('/templates/import-excel/preview', fd)
    excelPreview.value = res
    if (res.valid && (res.templates || []).length) {
      await nextTick()
      if (excelTmplTableRef.value) {
        for (const t of res.templates) {
          excelTmplTableRef.value.toggleRowSelection(t, true)
        }
      }
    }
  } finally {
    parsingExcel.value = false
    input.value = ''
  }
}
async function confirmCreateFromExcel() {
  if (!excelPreview.value?.valid || !selectedExcelTemplates.value.length) return
  creatingFromExcel.value = true
  try {
    const res: any = await api.post('/templates/import-excel/create', {
      ownerTaskGid: session.activeTaskGid || null,
      templates: selectedExcelTemplates.value
    })
    ElMessage.success(`已生成 ${res.createdCount} 张报表模板草稿`)
    excelImportVisible.value = false
    await loadTemplates()
    if (res.created?.length === 1 && res.created[0].tmplVersionGid) {
      openDesigner(res.created[0].tmplVersionGid)
    }
  } finally {
    creatingFromExcel.value = false
  }
}

async function downloadSampleBundle() {
  const sample: any = await api.get('/templates/config-bundle/sample')
  triggerJsonDownload('标准模板配置包示例.json', sample)
  ElMessage.success('已下载标准模板配置规范样例 JSON')
}

const bundleImportVisible = ref(false)
const bundleFileInputRef = ref<HTMLInputElement | null>(null)
const bundleFileName = ref('')
const parsedBundlePayload = ref<any>(null)
const bundlePreview = ref<any>(null)
const applyingBundle = ref(false)

function openBundleImportDialog() {
  resetBundleImport()
  bundleImportVisible.value = true
}
function resetBundleImport() {
  bundleFileName.value = ''
  parsedBundlePayload.value = null
  bundlePreview.value = null
  if (bundleFileInputRef.value) bundleFileInputRef.value.value = ''
}
async function onBundleFileSelect(ev: Event) {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  bundlePreview.value = null
  parsedBundlePayload.value = null
  if (!file) return
  bundleFileName.value = file.name
  try {
    const text = await file.text()
    const parsed = JSON.parse(text)
    parsedBundlePayload.value = parsed
    bundlePreview.value = (await api.post('/templates/config-bundle/preview', parsed, {
      params: { ownerTaskGid: session.activeTaskGid || undefined }
    })) as any
  } catch (err: any) {
    ElMessage.error(err?.message?.includes('JSON') ? 'JSON 文件格式无效，请检查文件内容后重新上传' : (err?.message || '配置包预检失败，请核对文件结构'))
  } finally {
    input.value = ''
  }
}
async function confirmImportBundle() {
  if (!parsedBundlePayload.value) return
  applyingBundle.value = true
  try {
    const res: any = await api.post('/templates/config-bundle/import', parsedBundlePayload.value, {
      params: { ownerTaskGid: session.activeTaskGid || undefined }
    })
    ElMessage.success(
      `导入完成：新建 ${res.createdTemplateCount}、派生草稿 ${res.createdDraftCount}、更新草稿 ${res.updatedDraftCount}、无变动跳过 ${res.skippedNoChangeCount}（均未自动发布，请核验后发布）`
    )
    bundleImportVisible.value = false
    await loadTemplates()
  } finally {
    applyingBundle.value = false
  }
}
function bundleActionLabel(action: string) {
  return ({
    CREATED_TEMPLATE: '新建模板草稿',
    CREATED_DRAFT: '派生新草稿',
    UPDATED_DRAFT: '更新现有草稿',
    SKIPPED_NO_CHANGE: '无变动跳过',
    BLOCKED_MISSING_DEPENDENCY: '依赖缺失已阻塞',
    ERROR: '校验失败'
  } as any)[action] || action
}
function bundleActionTag(action: string) {
  return ({
    CREATED_TEMPLATE: 'success',
    CREATED_DRAFT: 'primary',
    UPDATED_DRAFT: 'warning',
    SKIPPED_NO_CHANGE: 'info',
    BLOCKED_MISSING_DEPENDENCY: 'warning',
    ERROR: 'danger'
  } as any)[action] || 'info'
}

const pagedTemplates = computed(() => {
  const start = (pageNo.value - 1) * pageSize.value
  return filteredTemplates.value.slice(start, start + pageSize.value)
})
const publishedTemplates = computed(() => templates.value.filter((t) => t.latestVersionGid))

function typeLabel(t: string) {
  return ({ DIMENSION: '维度表', DETAIL: '明细表', QUERY: '查询表', MULTI: '多数据块' } as any)[t] || t
}
function typeTag(t: string) {
  // 多数据块属于中性复合类型，不使用 danger 红色以免与异常/阻断语义混淆
  return ({ DIMENSION: 'primary', DETAIL: 'warning', QUERY: 'success', MULTI: 'info' } as any)[t] || 'info'
}

async function loadTemplates() {
  const request = ++latestListRequest
  const params = {
    keyword: keyword.value.trim() || undefined,
    scopeType: scopeType.value || undefined,
    tableType: tableType.value || undefined
  }
  loadingList.value = true
  try {
    const list: any = await api.get('/templates', { params })
    if (request !== latestListRequest) return
    templates.value = list
    if (!params.keyword && !params.scopeType && !params.tableType) {
      session.templateCount = templates.value.length
    }
    pageNo.value = 1
  } finally {
    if (request === latestListRequest) loadingList.value = false
  }
}

async function loadReportTypes() {
  try {
    const list: any = await api.get('/templates/types')
    reportTypes.value = Array.isArray(list) && list.length ? list : FALLBACK_REPORT_TYPES
  } catch {
    reportTypes.value = FALLBACK_REPORT_TYPES
  }
}

async function onImportT1(cmd: string) {
  const autoPublish = cmd === 'publish'
  if (autoPublish) {
    const confirmed = await confirmAction(
      '将批量导入 36 张标准 T1 成本调查表并直接发布为不可变版本（已存在模板将自动跳过）。发布后版本不可直接修改，需新建调整草稿。是否继续？',
      '生成并一键发布 T1 模板',
      { type: 'warning', confirmText: '生成并发布', cancelText: '取消' }
    )
    if (!confirmed) return
  }
  importingT1.value = true
  try {
    const res: any = await api.post(`/templates/import-t1?autoPublish=${autoPublish}`)
    ElMessage.success(`完成：新增 ${res.imported} 张模板，跳过已存在 ${res.skipped} 张${autoPublish ? '（已发布）' : '（草稿状态）'}`)
    await loadTemplates()
  } finally {
    importingT1.value = false
  }
}

// 新建/复制模板
const createVisible = ref(false)
const creatingTemplate = ref(false)
const createFormRef = ref<FormInstance>()
const createCodeInputRef = ref<{ focus: () => void } | null>(null)
const createForm = reactive({
  createMode: 'BLANK',
  copyFromVersionGid: '',
  tmplCode: '',
  tmplName: '',
  scopeType: 'COMMON',
  ownerTaskGid: '',
  blocks: [{ blockKey: 'BLK_MAIN', blockName: '主数据块', typeCode: 'DIMENSION' }]
})
const createRules: FormRules = {
  copyFromVersionGid: [
    {
      validator: (_rule, value, callback) => {
        if (createForm.createMode === 'COPY' && !value) callback(new Error('请选择要复制的已发布模板'))
        else callback()
      },
      trigger: 'change'
    }
  ],
  tmplCode: [
    { required: true, message: '请输入模板编码，例如 RPT_CUSTOM_01', trigger: 'blur' }
  ],
  tmplName: [
    { required: true, message: '请输入模板名称，例如 自定义管输费用表', trigger: 'blur' }
  ],
  ownerTaskGid: [
    {
      validator: (_rule, value, callback) => {
        if (createForm.scopeType === 'TASK' && !value) callback(new Error('请选择该专用模板归属的监审任务'))
        else callback()
      },
      trigger: 'change'
    }
  ]
}

function focusCreateCodeInput() {
  createCodeInputRef.value?.focus()
}
function resetCreateValidation() {
  createFormRef.value?.clearValidate()
}
function openCreateDialog() {
  void loadReportTypes()
  createForm.createMode = 'BLANK'
  createForm.copyFromVersionGid = ''
  createForm.tmplCode = ''
  createForm.tmplName = ''
  createForm.scopeType = 'COMMON'
  createForm.ownerTaskGid = session.activeTaskGid || (session.tasks[0] ? String(session.tasks[0].taskGid) : '')
  createForm.blocks = [{ blockKey: 'BLK_MAIN', blockName: '主数据块', typeCode: 'DIMENSION' }]
  createVisible.value = true
}
function addCreateBlockRow() {
  const n = createForm.blocks.length + 1
  createForm.blocks.push({ blockKey: `BLK_${n}`, blockName: `数据块${n}`, typeCode: 'DETAIL_JSON' })
}
async function submitCreate() {
  if (createFormRef.value) {
    const valid = await createFormRef.value.validate().catch(() => false)
    if (!valid) return
  }
  if (createForm.createMode === 'BLANK') {
    const emptyBlock = createForm.blocks.find((b) => !b.blockKey.trim() || !b.blockName.trim())
    if (emptyBlock) {
      ElMessage.warning('请填写所有数据块的块编码和块名称')
      return
    }
  }
  const payload: any = {
    tmplCode: createForm.tmplCode.trim(),
    tmplName: createForm.tmplName.trim(),
    scopeType: createForm.scopeType,
    ownerTaskGid: createForm.scopeType === 'TASK' ? (createForm.ownerTaskGid || session.activeTaskGid) : null
  }
  if (createForm.createMode === 'COPY') {
    payload.copyFromVersionGid = createForm.copyFromVersionGid
  } else {
    payload.blocks = createForm.blocks.map((b) => {
      const rt = reportTypes.value.find((t) => t.typeCode === b.typeCode) || { tableType: 'DIMENSION', storageMode: 'DIM_JSON', resourceGid: null }
      return {
        blockKey: b.blockKey.trim(),
        blockName: b.blockName.trim(),
        tableType: rt.tableType,
        storageMode: rt.storageMode,
        businessType: rt.typeCode,
        resourceGid: rt.resourceGid
      }
    })
  }
  creatingTemplate.value = true
  try {
    const created: any = await api.post('/templates', payload)
    createVisible.value = false
    await loadTemplates()
    openDesigner(created.tmplVersionGid)
  } finally {
    creatingTemplate.value = false
  }
}

// 报表类型管理
const typeMgrVisible = ref(false)
const addingType = ref(false)
const typeCodeInputRef = ref<{ focus: () => void } | null>(null)
const newTypeForm = reactive({ typeCode: '', typeName: '', tableType: 'DETAIL', storageMode: 'DTL_JSON' })

function focusTypeCodeInput() {
  typeCodeInputRef.value?.focus()
}
async function addReportType() {
  newTypeForm.typeCode = newTypeForm.typeCode.trim()
  newTypeForm.typeName = newTypeForm.typeName.trim()
  if (!newTypeForm.typeCode || !newTypeForm.typeName) {
    ElMessage.warning('请填写自定义报表类型的编码和名称后再新增')
    return
  }
  addingType.value = true
  try {
    await api.post('/templates/types', newTypeForm)
    ElMessage.success(`已新增自定义报表类型「${newTypeForm.typeName}」`)
    newTypeForm.typeCode = ''
    newTypeForm.typeName = ''
    await loadReportTypes()
    focusTypeCodeInput()
  } finally {
    addingType.value = false
  }
}
async function delReportType(row: any) {
  const confirmed = await confirmAction(
    `删除后新建模板将无法再选择「${row.typeName}（${row.typeCode}）」，不影响已创建的模板。是否继续？`,
    `删除报表类型「${row.typeName}」`,
    { type: 'warning', confirmText: '删除类型', cancelText: '取消', danger: true }
  )
  if (!confirmed) return
  await api.delete(`/templates/types/${row.typeGid}`)
  ElMessage.success(`已删除自定义报表类型「${row.typeName}」`)
  await loadReportTypes()
}

// 设计器 & 历史版本
const designerVisible = ref(false)
const designerOpenCount = ref(0)
const hasOpenedDesigner = computed(() => designerOpenCount.value > 0)
const designerVerGid = ref<string | number | null>(null)
const verListVisible = ref(false)
const versionHistory = ref<any[]>([])
const versionHistoryTarget = ref<any>(null)
const versionHistoryTitle = computed(() =>
  versionHistoryTarget.value
    ? `模板版本历史 · ${versionHistoryTarget.value.tmplName} (${versionHistoryTarget.value.tmplCode})`
    : '模板版本历史'
)

function openDesigner(verGid: any) {
  designerOpenCount.value++
  designerVerGid.value = verGid
  designerVisible.value = true
}
async function createNewDraft(tmplGid: any) {
  creatingDraftId.value = String(tmplGid)
  try {
    const draft: any = await api.post(`/templates/${tmplGid}/new-draft`)
    await loadTemplates()
    openDesigner(draft.tmplVersionGid)
  } finally {
    creatingDraftId.value = ''
  }
}
async function deleteTemplate(row: any) {
  const confirmed = await confirmAction(
    `将删除模板「${row.tmplName}（${row.tmplCode}）」及其全部草稿／已发布版本定义，删除后不可恢复；已被任务采用、取数方案或被其他模板规则引用的模板不允许删除。是否继续？`,
    `删除模板「${row.tmplName}」`,
    { type: 'warning', confirmText: '删除模板', cancelText: '取消', danger: true }
  )
  if (!confirmed) return
  deletingTmplId.value = String(row.tmplGid)
  try {
    await api.delete(`/templates/${row.tmplGid}`)
    ElMessage.success(`已删除模板「${row.tmplName}」`)
    await loadTemplates()
    mainTableRef.value?.clearSelection?.()
  } finally {
    deletingTmplId.value = ''
  }
}
async function openVersions(row: any) {
  loadingVersionId.value = String(row.tmplGid)
  try {
    versionHistoryTarget.value = row
    versionHistory.value = (await api.get(`/templates/${row.tmplGid}/versions`)) as any
    verListVisible.value = true
  } finally {
    loadingVersionId.value = ''
  }
}
async function onDesignerChanged() {
  await loadTemplates()
}

onMounted(async () => {
  await Promise.all([loadTemplates(), loadReportTypes()])
  if (route.query.openVersionGid) {
    openDesigner(String(route.query.openVersionGid))
  }
})
</script>

<style scoped>
.tmpl-page-card :deep(.el-card__body) {
  padding: var(--rpt-space-4);
}
.tmpl-search-input {
  width: 240px;
}
.tmpl-filter-select {
  width: 140px;
}
.kpi-approved {
  color: var(--rpt-status-approved-text);
}
.kpi-warning {
  color: var(--rpt-status-warning-text);
}
.kpi-normal {
  color: var(--rpt-status-normal-text);
}
.advanced-filter-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--rpt-space-3);
  padding: var(--rpt-space-2) var(--rpt-space-3);
  margin-bottom: var(--rpt-space-3);
  background: var(--rpt-bg-subtle);
  border: 1px solid var(--rpt-border-default);
  border-radius: var(--rpt-radius-md);
}
.filter-field-label {
  font-size: var(--rpt-text-caption);
  font-weight: 500;
  color: var(--rpt-text-secondary);
}
.selection-action-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--rpt-space-3);
  padding: 6px var(--rpt-space-3);
  margin-bottom: var(--rpt-space-3);
  background: var(--rpt-accent-soft);
  border: 1px solid var(--rpt-accent-border);
  border-radius: var(--rpt-radius-md);
}
.selection-summary {
  font-size: var(--rpt-text-body);
  color: var(--rpt-text-primary);
}
.tmpl-name-text {
  font-weight: 500;
  color: var(--rpt-text-primary);
}
.block-count-hint {
  font-size: var(--rpt-text-caption);
  font-variant-numeric: tabular-nums;
  color: var(--rpt-text-muted);
  margin-left: 6px;
}
.table-footer-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: var(--rpt-space-3);
}
.dialog-subblock {
  width: 100%;
}
.dialog-subblock-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: var(--rpt-space-2);
}
.dialog-inline-form {
  margin-bottom: var(--rpt-space-3);
}
.dialog-alert {
  margin-bottom: var(--rpt-space-3);
}
.dialog-alert-sm {
  margin-bottom: var(--rpt-space-2);
}
.upload-bar {
  display: flex;
  align-items: center;
  gap: var(--rpt-space-3);
  margin-bottom: var(--rpt-space-3);
  flex-wrap: wrap;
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
.parsing-status {
  font-size: var(--rpt-text-caption);
  color: var(--rpt-accent-solid);
  font-weight: 500;
}
.preview-section {
  margin-bottom: var(--rpt-space-3);
}
.expand-preview-panel {
  padding: var(--rpt-space-2) var(--rpt-space-4);
  background: var(--rpt-bg-subtle);
}
.expand-block-item {
  margin-bottom: var(--rpt-space-3);
  padding-bottom: var(--rpt-space-2);
  border-bottom: 1px dashed var(--rpt-border-default);
}
.expand-block-item:last-child {
  margin-bottom: 0;
  padding-bottom: 0;
  border-bottom: none;
}
.expand-block-head {
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-primary);
  margin-bottom: 6px;
  display: flex;
  align-items: center;
  gap: var(--rpt-space-2);
  flex-wrap: wrap;
}
.agg-enabled-hint {
  color: var(--rpt-accent-solid);
  font-weight: 500;
}
.expand-sub-label {
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-body);
  margin-bottom: 4px;
  font-weight: 600;
}
.expand-tag-list {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 6px;
}
</style>
