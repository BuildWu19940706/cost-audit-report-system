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
        <el-button size="small" type="primary" plain @click="excelImportVisible = true">
          导入 Excel 生成模板
        </el-button>
        <el-dropdown trigger="click" @command="onMoreToolCommand">
          <el-button size="small" :loading="!!t1Mode">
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
              <el-button size="small" @click="excelImportVisible = true">导入 Excel 生成模板</el-button>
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
        :page-sizes="[100, 200, 500]"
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
            v-for="tk in context.tasks"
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

  <VersionHistoryDialog v-if="verListVisible" v-model="verListVisible"
    :version-history-title="versionHistoryTitle" :version-history="versionHistory" @open="openDesigner" />
  <ExcelImportDialog v-if="excelImportVisible" v-model="excelImportVisible" @created="onExcelCreated" />
  <BundleImportDialog v-if="bundleImportVisible" v-model="bundleImportVisible" @imported="loadTemplates" />
  <BundleExport v-if="exportRequest" v-bind="exportRequest" @closed="exportRequest = undefined" />
  <T1ImportDialog v-if="t1Mode" :mode="t1Mode" @imported="loadTemplates" @closed="t1Mode = null" />
  <!-- 多块可视化设计器弹窗 -->
  <TemplateDesignerDialog
    v-if="designerVisible"
    :key="designerOpenCount"
    v-model:visible="designerVisible"
    :version-gid="designerVerGid"
    :report-types="reportTypes"
    @saved="onDesignerChanged"
    @published="onDesignerChanged"
  />
</template>

<script setup lang="ts">
import { computed, defineAsyncComponent, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { templateApi as api } from '../api'
import type { Id, CreateTemplate, TemplateSummary, VersionSummary, ReportType } from '../types'
import { useContextStore } from '../../../stores/context.store'
import { useMetaStore } from '../../../stores/meta.store'
import { confirmAction } from '../../../shared/utils/confirmAction'
import { storageModeLabel, tableTypeLabel } from '../../../shared/utils/labels'

const TemplateDesignerDialog = defineAsyncComponent(() => import('../components/TemplateDesignerDialog.vue'))
const ExcelImportDialog = defineAsyncComponent(() => import('../components/ExcelImportDialog.vue'))
const BundleImportDialog = defineAsyncComponent(() => import('../components/BundleImportDialog.vue'))
const BundleExport = defineAsyncComponent(() => import('../components/BundleExport.vue'))
const T1ImportDialog = defineAsyncComponent(() => import('../components/T1ImportDialog.vue'))
const VersionHistoryDialog = defineAsyncComponent(() => import('../components/VersionHistoryDialog.vue'))

const route = useRoute()
const context = useContextStore()
const meta = useMetaStore()

const keyword = ref('')
const scopeType = ref('')
const tableType = ref('')
const quickStatus = ref<'ALL' | 'PUBLISHED' | 'DRAFT' | 'BOUND'>('ALL')
const showAdvancedFilter = ref(false)
const templates = ref<TemplateSummary[]>([])
const loadingList = ref(false)
let latestListRequest = 0
const reportTypes = ref<ReportType[]>([])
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
const pageSize = ref(100)
const t1Mode = ref<'draft' | 'publish' | null>(null)
const exportRequest = ref<{ sourceMode: string, selected: TemplateSummary[] }>()
const excelImportVisible = ref(false)
const bundleImportVisible = ref(false)
const selectedTemplates = ref<TemplateSummary[]>([])
const mainTableRef = ref<{clearSelection(): void} | null>(null)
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

function onTemplateSelectionChange(rows: TemplateSummary[]) {
  selectedTemplates.value = rows || []
}

function clearSelection() {
  mainTableRef.value?.clearSelection()
  selectedTemplates.value = []
}

function onMoreToolCommand(cmd: string) {
  if (cmd === 'bundle-import') bundleImportVisible.value = true
  else if (cmd === 'type-mgr') typeMgrVisible.value = true
  else if (cmd === 't1-draft') t1Mode.value = 'draft'
  else if (cmd === 't1-publish') t1Mode.value = 'publish'
}

function onExportBundle(sourceMode: string) {
  if (selectedTemplates.value.length && !exportRequest.value) {
    exportRequest.value = { sourceMode, selected: [...selectedTemplates.value] }
  }
}

async function onExcelCreated(id?: Id) {
  await loadTemplates()
  if (id) openDesigner(id)
}

const pagedTemplates = computed(() => {
  const start = (pageNo.value - 1) * pageSize.value
  return filteredTemplates.value.slice(start, start + pageSize.value)
})
const publishedTemplates = computed(() => templates.value.filter((t) => t.latestVersionGid))

function typeLabel(t: string) {
  return ({ DIMENSION: '维度表', DETAIL: '明细表', QUERY: '查询表', MULTI: '多数据块' })[t] || t
}
function typeTag(t: string) {
  // 多数据块属于中性复合类型，不使用 danger 红色以免与异常/阻断语义混淆
  return ({ DIMENSION: 'primary', DETAIL: 'warning', QUERY: 'success', MULTI: 'info' })[t] || 'info'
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
    const list = await api.list(params)
    if (request !== latestListRequest) return
    templates.value = list
    if (!params.keyword && !params.scopeType && !params.tableType) {
      meta.templateCount = templates.value.length
    }
    pageNo.value = 1
  } finally {
    if (request === latestListRequest) loadingList.value = false
  }
}

async function loadReportTypes() {
  try {
    const list = await api.types()
    reportTypes.value = Array.isArray(list) && list.length ? list : FALLBACK_REPORT_TYPES
  } catch {
    reportTypes.value = FALLBACK_REPORT_TYPES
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
  createForm.ownerTaskGid = context.activeTaskGid || (context.tasks[0] ? String(context.tasks[0].taskGid) : '')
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
  const payload: CreateTemplate = {
    tmplCode: createForm.tmplCode.trim(),
    tmplName: createForm.tmplName.trim(),
    scopeType: createForm.scopeType,
    ownerTaskGid: createForm.scopeType === 'TASK' ? (createForm.ownerTaskGid || context.activeTaskGid) : null
  }
  if (createForm.createMode === 'COPY') {
    payload.copyFromVersionGid = createForm.copyFromVersionGid
  } else {
    payload.blocks = createForm.blocks.map((b) => {
      const rt = reportTypes.value.find((t) => t.typeCode === b.typeCode) || FALLBACK_REPORT_TYPES[0]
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
    const created = await api.create(payload)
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
    await api.createType(newTypeForm)
    ElMessage.success(`已新增自定义报表类型「${newTypeForm.typeName}」`)
    newTypeForm.typeCode = ''
    newTypeForm.typeName = ''
    await loadReportTypes()
    focusTypeCodeInput()
  } finally {
    addingType.value = false
  }
}
async function delReportType(row: ReportType) {
  if (row.typeGid == null) return
  const confirmed = await confirmAction(
    `删除后新建模板将无法再选择「${row.typeName}（${row.typeCode}）」，不影响已创建的模板。是否继续？`,
    `删除报表类型「${row.typeName}」`,
    { type: 'warning', confirmText: '删除类型', cancelText: '取消', danger: true }
  )
  if (!confirmed) return
  await api.deleteType(row.typeGid)
  ElMessage.success(`已删除自定义报表类型「${row.typeName}」`)
  await loadReportTypes()
}

// 设计器 & 历史版本
const designerVisible = ref(false)
const designerOpenCount = ref(0)
const designerVerGid = ref<string | number | null>(null)
const verListVisible = ref(false)
const versionHistory = ref<VersionSummary[]>([])
const versionHistoryTarget = ref<TemplateSummary | null>(null)
const versionHistoryTitle = computed(() =>
  versionHistoryTarget.value
    ? `模板版本历史 · ${versionHistoryTarget.value.tmplName} (${versionHistoryTarget.value.tmplCode})`
    : '模板版本历史'
)

function openDesigner(verGid: Id) {
  designerOpenCount.value++
  designerVerGid.value = verGid
  designerVisible.value = true
}
async function createNewDraft(tmplGid: Id) {
  creatingDraftId.value = String(tmplGid)
  try {
    const draft = await api.newDraft(tmplGid)
    await loadTemplates()
    openDesigner(draft.tmplVersionGid)
  } finally {
    creatingDraftId.value = ''
  }
}
async function deleteTemplate(row: TemplateSummary) {
  const confirmed = await confirmAction(
    `将删除模板「${row.tmplName}（${row.tmplCode}）」及其全部草稿／已发布版本定义，删除后不可恢复；已被任务采用、取数方案或被其他模板规则引用的模板不允许删除。是否继续？`,
    `删除模板「${row.tmplName}」`,
    { type: 'warning', confirmText: '删除模板', cancelText: '取消', danger: true }
  )
  if (!confirmed) return
  deletingTmplId.value = String(row.tmplGid)
  try {
    await api.remove(row.tmplGid)
    ElMessage.success(`已删除模板「${row.tmplName}」`)
    await loadTemplates()
    mainTableRef.value?.clearSelection?.()
  } finally {
    deletingTmplId.value = ''
  }
}
async function openVersions(row: TemplateSummary) {
  loadingVersionId.value = String(row.tmplGid)
  try {
    versionHistoryTarget.value = row
    versionHistory.value = await api.versions(row.tmplGid)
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
</style>
