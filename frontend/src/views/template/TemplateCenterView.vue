<template>
  <el-card shadow="never">
    <div class="card-toolbar">
      <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap">
        <el-input v-model="keyword" placeholder="搜索模板编码/名称" clearable style="width:210px" @keyup.enter="loadTemplates" />
        <el-select v-model="tableType" placeholder="报表类型" clearable style="width:135px" @change="loadTemplates">
          <el-option label="维度表" value="DIMENSION" />
          <el-option label="明细表" value="DETAIL" />
          <el-option label="查询表" value="QUERY" />
          <el-option label="多数据块报表" value="MULTI" />
        </el-select>
        <el-select v-model="scopeType" placeholder="适用范围" clearable style="width:120px" @change="loadTemplates">
          <el-option label="公共模板" value="COMMON" />
          <el-option label="任务专用" value="TASK" />
        </el-select>
        <el-button @click="loadTemplates">查询</el-button>
      </div>

      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <el-button @click="typeMgrVisible = true">报表类型管理</el-button>
        <el-button type="primary" plain @click="openExcelImportDialog">导入 Excel 生成模板</el-button>
        <el-dropdown @command="onExportBundle">
          <el-button type="primary" plain :disabled="!selectedTemplates.length">
            导出配置 JSON{{ selectedTemplates.length ? ` (${selectedTemplates.length})` : '' }} <el-icon class="el-icon--right"><ArrowDown /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="PREFER_PUBLISHED">优先导出最新发布版（推荐发生产）</el-dropdown-item>
              <el-dropdown-item command="PREFER_DRAFT">优先导出当前最新草稿</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <el-button type="success" plain @click="openBundleImportDialog">导入配置 JSON(应用草稿)</el-button>
        <el-dropdown @command="onImportT1">
          <el-button type="warning" plain :loading="importingT1">
            生成36张T1成本调查表 <el-icon class="el-icon--right"><ArrowDown /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="draft">仅生成草稿（不自动发布）</el-dropdown-item>
              <el-dropdown-item command="publish">生成草稿并一键发布</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <el-button type="primary" @click="openCreateDialog">+ 新建报表模板</el-button>
      </div>
    </div>

    <el-table v-loading="loadingList" :data="pagedTemplates" row-key="tmplGid" border stripe size="small" @selection-change="onTemplateSelectionChange">
      <el-table-column type="selection" width="44" align="center" :reserve-selection="true" />
      <el-table-column prop="tmplCode" label="模板编码" width="175" />
      <el-table-column prop="tmplName" label="模板名称" min-width="210" />
      <el-table-column label="报表类型" width="125" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="typeTag(row.primaryTableType)">
            {{ typeLabel(row.primaryTableType) }}
          </el-tag>
          <span v-if="row.blockCount > 1" style="font-size:11px;color:#64748b;margin-left:4px">{{ row.blockCount }}块</span>
        </template>
      </el-table-column>
      <el-table-column label="适用范围" width="95" align="center">
        <template #default="{ row }">
          <el-tag :type="row.scopeType === 'COMMON' ? 'primary' : 'warning'" size="small" effect="plain">
            {{ row.scopeType === 'COMMON' ? '公共模板' : '任务专用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="最新发布版" width="105" align="center">
        <template #default="{ row }">
          <el-tag v-if="row.latestVersionNo" type="success" size="small">V{{ row.latestVersionNo }}</el-tag>
          <span v-else style="color:#94a3b8">未发布</span>
        </template>
      </el-table-column>
      <el-table-column label="草稿状态" width="88" align="center">
        <template #default="{ row }">
          <el-tag v-if="row.draftVersionGid" type="warning" size="small">有草稿</el-tag>
          <span v-else style="color:#94a3b8">-</span>
        </template>
      </el-table-column>
      <el-table-column label="采用任务数" width="92" align="center">
        <template #default="{ row }">{{ row.boundTaskCount || 0 }}</template>
      </el-table-column>
      <el-table-column label="操作" width="270" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openDesigner(row.draftVersionGid || row.latestVersionGid)">
            {{ row.draftVersionGid ? '编辑草稿' : '设计/查看' }}
          </el-button>
          <el-button v-if="row.latestVersionGid && !row.draftVersionGid" link type="warning" size="small" @click="createNewDraft(row.tmplGid)">
            调整草稿
          </el-button>
          <el-button link type="info" size="small" @click="openVersions(row)">版本({{ row.publishedCount }})</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div style="display:flex;justify-content:flex-end;margin-top:12px">
      <el-pagination
        v-model:current-page="pageNo"
        v-model:page-size="pageSize"
        :page-sizes="[10, 20, 50]"
        :total="templates.length"
        layout="total, sizes, prev, pager, next"
        size="small"
      />
    </div>
  </el-card>

  <!-- 新建/复制模板弹窗 (T-05 + T-07) -->
  <el-dialog v-model="createVisible" title="新建报表模板" width="700px">
    <el-form :model="createForm" label-width="110px" size="small">
      <el-form-item label="创建方式">
        <el-radio-group v-model="createForm.createMode">
          <el-radio value="BLANK">空白创建</el-radio>
          <el-radio value="COPY">复制已有已发布模板</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item v-if="createForm.createMode === 'COPY'" label="复制来源模板" required>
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
          <el-form-item label="模板编码" required>
            <el-input v-model="createForm.tmplCode" placeholder="例如 RPT_CUSTOM_01" />
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="模板名称" required>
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
      <el-form-item v-if="createForm.scopeType === 'TASK'" label="归属监审任务" required>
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
          <div style="width:100%">
            <div style="display:flex;justify-content:space-between;margin-bottom:6px">
              <span style="font-size:12px;color:#64748b">支持单块或多块混合配置（填报页按块生成页签）</span>
              <el-button size="small" type="primary" plain @click="addCreateBlockRow">+ 添加数据块</el-button>
            </div>
            <el-table :data="createForm.blocks" border size="small">
              <el-table-column label="块编码" width="130">
                <template #default="{ row }"><el-input v-model="row.blockKey" size="small" /></template>
              </el-table-column>
              <el-table-column label="块名称">
                <template #default="{ row }"><el-input v-model="row.blockName" size="small" /></template>
              </el-table-column>
              <el-table-column label="报表类型" width="205">
                <template #default="{ row }">
                  <el-select v-model="row.typeCode" size="small" style="width:100%">
                    <el-option v-for="rt in reportTypes" :key="rt.typeCode" :label="rt.typeName" :value="rt.typeCode" />
                  </el-select>
                </template>
              </el-table-column>
              <el-table-column label="删" width="48" align="center">
                <template #default="{ $index }">
                  <el-button link type="danger" size="small" :disabled="createForm.blocks.length <= 1" @click="createForm.blocks.splice($index, 1)">删</el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </el-form-item>
      </template>
    </el-form>
    <template #footer>
      <el-button @click="createVisible = false">取消</el-button>
      <el-button type="primary" @click="submitCreate">创建草稿并打开设计器</el-button>
    </template>
  </el-dialog>

  <!-- 报表类型管理弹窗 (T-02) -->
  <el-dialog v-model="typeMgrVisible" title="自定义报表类型管理" width="760px">
    <el-form inline size="small" style="margin-bottom:10px">
      <el-form-item label="编码"><el-input v-model="newTypeForm.typeCode" placeholder="如 DTL_PIPE" style="width:120px" /></el-form-item>
      <el-form-item label="名称"><el-input v-model="newTypeForm.typeName" placeholder="如 管线专表明细" style="width:150px" /></el-form-item>
      <el-form-item label="分类">
        <el-select v-model="newTypeForm.tableType" style="width:105px">
          <el-option value="DIMENSION" label="维度表" />
          <el-option value="DETAIL" label="明细表" />
          <el-option value="QUERY" label="查询表" />
        </el-select>
      </el-form-item>
      <el-form-item label="存储">
        <el-select v-model="newTypeForm.storageMode" style="width:115px">
          <el-option value="DIM_JSON" label="维度JSON" />
          <el-option value="DTL_JSON" label="明细JSON" />
          <el-option value="ENTITY" label="物理实体" />
          <el-option value="QUERY_ONLY" label="只读查询" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" @click="addReportType">新增类型</el-button>
      </el-form-item>
    </el-form>
    <el-table :data="reportTypes" border size="small">
      <el-table-column prop="typeCode" label="类型编码" width="135" />
      <el-table-column prop="typeName" label="类型名称" min-width="160" />
      <el-table-column label="基础分类" width="100" align="center">
        <template #default="{ row }">{{ tableTypeLabel(row.tableType) }}</template>
      </el-table-column>
      <el-table-column label="存储方式" width="110" align="center">
        <template #default="{ row }">{{ storageModeLabel(row.storageMode) }}</template>
      </el-table-column>
      <el-table-column label="来源" width="75" align="center">
        <template #default="{ row }"><el-tag size="small" :type="row.builtin ? 'info' : 'success'">{{ row.builtin ? '内置' : '自定义' }}</el-tag></template>
      </el-table-column>
      <el-table-column label="操作" width="70" align="center">
        <template #default="{ row }">
          <el-button v-if="!row.builtin" link type="danger" size="small" @click="delReportType(row)">删除</el-button>
          <span v-else style="color:#94a3b8">-</span>
        </template>
      </el-table-column>
    </el-table>
  </el-dialog>

  <!-- 历史版本弹窗 -->
  <el-dialog v-model="verListVisible" title="模板版本历史" width="640px">
    <el-table :data="versionHistory" border size="small">
      <el-table-column label="版本" width="80"><template #default="{ row }">V{{ row.versionNo }}</template></el-table-column>
      <el-table-column label="状态" width="100">
        <template #default="{ row }"><el-tag size="small" :type="row.versionState === 'DRAFT' ? 'warning' : 'success'">{{ versionStateLabel(row.versionState) }}</el-tag></template>
      </el-table-column>
      <el-table-column prop="publishedBy" label="发布人" width="110" />
      <el-table-column prop="publishedAt" label="发布时间" />
      <el-table-column label="操作" width="90" align="center">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="verListVisible = false; openDesigner(row.tmplVersionGid)">打开</el-button>
        </template>
      </el-table-column>
    </el-table>
  </el-dialog>

  <!-- 标准 Excel 模板导入弹窗（强校验，仅支持维度表 / 公共明细表 / 查询表） -->
  <el-dialog v-model="excelImportVisible" title="标准 Excel 模板导入（维度表 / 公共明细表 / 查询表）" width="960px" @closed="resetExcelImport">
    <el-alert
      type="info"
      :closable="false"
      style="margin-bottom:12px"
      title="请先下载标准导入 Excel 模板并按规范填写（仅支持 DIMENSION 维度表、DETAIL_JSON 公共明细表、QUERY 查询表）。物理实体明细表请直接点击「新建报表模板」引用内部物理字段，再调整是否显示与表头名称。"
    />
    <div style="display:flex;align-items:center;gap:12px;margin-bottom:12px;flex-wrap:wrap">
      <el-button type="primary" plain size="small" :loading="downloadingStdExcel" @click="downloadStandardExcelTemplate">
        下载标准 Excel 导入模板 (.xlsx)
      </el-button>
      <input ref="excelFileInputRef" type="file" accept=".xlsx,.xls" @change="onExcelFileSelect" />
      <span v-if="parsingExcel" style="font-size:12px;color:#3b82f6">正在按标准模板规范执行强校验...</span>
    </div>

    <div v-if="excelPreview">
      <!-- 校验失败明细表 -->
      <div v-if="!excelPreview.valid" style="margin-bottom:12px">
        <el-alert
          type="error"
          :closable="false"
          style="margin-bottom:8px"
          :title="`标准模板校验未通过：共发现 ${excelPreview.errorCount} 处错误，请按下方定位修正 Excel 后重新上传`"
        />
        <el-table :data="excelPreview.errors || []" border size="small" max-height="260">
          <el-table-column prop="sheet" label="工作表" width="130" />
          <el-table-column label="行号" width="76" align="center">
            <template #default="{ row }">{{ row.rowNo > 0 ? `第 ${row.rowNo} 行` : '-' }}</template>
          </el-table-column>
          <el-table-column prop="column" label="列名 / 位置" width="150" show-overflow-tooltip />
          <el-table-column prop="message" label="错误原因与修正指引" min-width="320" />
        </el-table>
      </div>

      <!-- 警告提示 -->
      <el-alert
        v-if="excelPreview.warnings?.length"
        type="warning"
        :closable="false"
        style="margin-bottom:10px"
        :title="`共 ${excelPreview.warnings.length} 条提示：${excelPreview.warnings.join('；')}`"
      />

      <!-- 校验通过的模板清单 -->
      <div v-if="excelPreview.valid && (excelPreview.templates || []).length">
        <el-alert
          type="success"
          :closable="false"
          style="margin-bottom:10px"
          :title="`校验通过！共解析出 ${excelPreview.templateCount} 张标准模板（整行空行已自动安全忽略）。勾选后即可一键生成草稿，绝不自动发布。`"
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
              <div style="padding:8px 14px;background:#f8fafc">
                <div v-for="blk in row.blocks || []" :key="blk.blockKey" style="margin-bottom:10px;padding-bottom:8px;border-bottom:1px dashed #e2e8f0">
                  <div style="font-size:12px;color:#0f172a;margin-bottom:6px;display:flex;align-items:center;gap:8px;flex-wrap:wrap">
                    <strong>数据块：{{ blk.blockName }} ({{ blk.blockKey }})</strong>
                    <el-tag size="small" :type="importTypeTag(blk.importTypeCode)">{{ importTypeLabel(blk.importTypeCode) }}</el-tag>
                    <span style="color:#64748b">单位：{{ blk.unitInfo }}</span>
                    <span v-if="blk.enableUnitAgg" style="color:#0284c7">已开启单位汇总</span>
                  </div>
                  <div style="font-size:12px;color:#334155;margin-bottom:4px;font-weight:600">业务字段 ({{ blk.fields?.length || 0 }})：</div>
                  <div style="display:flex;gap:6px;flex-wrap:wrap;margin-bottom:6px">
                    <el-tag v-for="f in blk.fields || []" :key="f.fieldKey" size="small" effect="plain">
                      {{ f.headerPath ? `${f.headerPath} / ` : '' }}{{ f.fieldName }} ({{ f.fieldCode }} · {{ dataTypeLabel(f.dataType) }}<template v-if="f.queryable"> · 查询:{{ queryModeLabel(f.queryMode) }}</template>)
                    </el-tag>
                  </div>
                  <div v-if="blk.tableType === 'DIMENSION' && blk.items?.length">
                    <div style="font-size:12px;color:#334155;margin-bottom:4px;font-weight:600">
                      维度行项目 (共 {{ blk.items.length }} 行，展示前 12 项)：
                    </div>
                    <div style="display:flex;gap:6px;flex-wrap:wrap">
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
          <el-table-column prop="tmplCode" label="模板编码" width="175" />
          <el-table-column prop="tmplName" label="模板名称" min-width="200" />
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
              {{ row.blockCount }}块 / {{ row.totalFields }}列<template v-if="row.totalItems"> / {{ row.totalItems }}项</template>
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
        一键生成模板草稿 ({{ selectedExcelTemplates.length }})
      </el-button>
    </template>
  </el-dialog>

  <!-- 跨环境模板配置包导入预检弹窗（无变动不生成草稿，绝不自动发布） -->
  <el-dialog v-model="bundleImportVisible" title="一键导入模板配置包（应用至草稿 · 无变动不生成草稿）" width="780px" @closed="resetBundleImport">
    <el-alert
      type="info"
      :closable="false"
      style="margin-bottom:12px"
      title="上传从其他环境导出的模板配置 JSON（或按标准规范编写的新表 JSON），系统将自动比对规范指纹：无变动直接跳过不生成草稿；有变动生成或更新草稿（不自动发布），确认核验后在发布中心发布即可生效。"
    />
    <div style="display:flex;align-items:center;gap:12px;margin-bottom:12px;flex-wrap:wrap">
      <el-button type="primary" plain size="small" @click="downloadSampleBundle">下载标准配置样例 JSON</el-button>
      <input ref="bundleFileInputRef" type="file" accept=".json" @change="onBundleFileSelect" />
    </div>

    <div v-if="bundlePreview">
      <el-descriptions :column="5" border size="small" style="margin-bottom:10px">
        <el-descriptions-item label="配置包总数">{{ bundlePreview.total }}</el-descriptions-item>
        <el-descriptions-item label="新建模板草稿">{{ bundlePreview.createdTemplateCount }}</el-descriptions-item>
        <el-descriptions-item label="派生新草稿">{{ bundlePreview.createdDraftCount }}</el-descriptions-item>
        <el-descriptions-item label="更新现有草稿">{{ bundlePreview.updatedDraftCount }}</el-descriptions-item>
        <el-descriptions-item label="无变动跳过">{{ bundlePreview.skippedNoChangeCount }}</el-descriptions-item>
      </el-descriptions>
      <el-table :data="bundlePreview.items || []" border size="small" max-height="300">
        <el-table-column prop="tmplCode" label="模板编码" width="165" />
        <el-table-column prop="tmplName" label="模板名称" min-width="175" />
        <el-table-column label="处理动作" width="130" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="bundleActionTag(row.action)">{{ bundleActionLabel(row.action) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="summary" label="预检说明" min-width="230" />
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
import { ElMessage } from 'element-plus'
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
const templates = ref<any[]>([])
const loadingList = ref(false)
let latestListRequest = 0
const reportTypes = ref<any[]>([])
const pageNo = ref(1)
const pageSize = ref(10)
const importingT1 = ref(false)
const selectedTemplates = ref<any[]>([])

function onTemplateSelectionChange(rows: any[]) {
  selectedTemplates.value = rows || []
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
const selectedExcelTemplates = ref<any[]>([])

function openExcelImportDialog() {
  resetExcelImport()
  excelImportVisible.value = true
}
function resetExcelImport() {
  excelPreview.value = null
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
    ElMessage.success(`成功生成 ${res.createdCount} 张报表模板草稿`)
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
const parsedBundlePayload = ref<any>(null)
const bundlePreview = ref<any>(null)
const applyingBundle = ref(false)

function openBundleImportDialog() {
  resetBundleImport()
  bundleImportVisible.value = true
}
function resetBundleImport() {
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
  try {
    const text = await file.text()
    const parsed = JSON.parse(text)
    parsedBundlePayload.value = parsed
    bundlePreview.value = (await api.post('/templates/config-bundle/preview', parsed, {
      params: { ownerTaskGid: session.activeTaskGid || undefined }
    })) as any
  } catch (err: any) {
    ElMessage.error(err?.message?.includes('JSON') ? 'JSON 文件格式无效，请检查文件内容' : (err?.message || '预检失败'))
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
    ERROR: '校验失败'
  } as any)[action] || action
}
function bundleActionTag(action: string) {
  return ({
    CREATED_TEMPLATE: 'success',
    CREATED_DRAFT: 'primary',
    UPDATED_DRAFT: 'warning',
    SKIPPED_NO_CHANGE: 'info',
    ERROR: 'danger'
  } as any)[action] || 'info'
}

const pagedTemplates = computed(() => {
  const start = (pageNo.value - 1) * pageSize.value
  return templates.value.slice(start, start + pageSize.value)
})
const publishedTemplates = computed(() => templates.value.filter((t) => t.latestVersionGid))

function typeLabel(t: string) {
  return ({ DIMENSION: '维度表', DETAIL: '明细表', QUERY: '查询表', MULTI: '多数据块' } as any)[t] || t
}
function typeTag(t: string) {
  return ({ DIMENSION: 'primary', DETAIL: 'warning', QUERY: 'success', MULTI: 'danger' } as any)[t] || 'info'
}

async function loadTemplates() {
  const request = ++latestListRequest
  const params = {
    keyword: keyword.value || undefined,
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
  reportTypes.value = (await api.get('/templates/types')) as any
}

async function onImportT1(cmd: string) {
  importingT1.value = true
  try {
    const autoPublish = cmd === 'publish'
    const res: any = await api.post(`/templates/import-t1?autoPublish=${autoPublish}`)
    ElMessage.success(`完成：新增 ${res.imported} 张模板，跳过已存在 ${res.skipped} 张${autoPublish ? '（已发布）' : '（草稿状态）'}`)
    await loadTemplates()
  } finally {
    importingT1.value = false
  }
}

// 新建/复制模板
const createVisible = ref(false)
const createForm = reactive({
  createMode: 'BLANK',
  copyFromVersionGid: '',
  tmplCode: '',
  tmplName: '',
  scopeType: 'COMMON',
  ownerTaskGid: '',
  blocks: [{ blockKey: 'BLK_MAIN', blockName: '主数据块', typeCode: 'DIMENSION' }]
})
function openCreateDialog() {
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
  const payload: any = {
    tmplCode: createForm.tmplCode,
    tmplName: createForm.tmplName,
    scopeType: createForm.scopeType,
    ownerTaskGid: createForm.scopeType === 'TASK' ? (createForm.ownerTaskGid || session.activeTaskGid) : null
  }
  if (createForm.createMode === 'COPY') {
    if (!createForm.copyFromVersionGid) {
      ElMessage.warning('请选择复制来源模板')
      return
    }
    payload.copyFromVersionGid = createForm.copyFromVersionGid
  } else {
    payload.blocks = createForm.blocks.map((b) => {
      const rt = reportTypes.value.find((t) => t.typeCode === b.typeCode) || { tableType: 'DIMENSION', storageMode: 'DIM_JSON', resourceGid: null }
      return {
        blockKey: b.blockKey,
        blockName: b.blockName,
        tableType: rt.tableType,
        storageMode: rt.storageMode,
        businessType: rt.typeCode,
        resourceGid: rt.resourceGid
      }
    })
  }
  const created: any = await api.post('/templates', payload)
  createVisible.value = false
  await loadTemplates()
  openDesigner(created.tmplVersionGid)
}

// 报表类型管理
const typeMgrVisible = ref(false)
const newTypeForm = reactive({ typeCode: '', typeName: '', tableType: 'DETAIL', storageMode: 'DTL_JSON' })
async function addReportType() {
  await api.post('/templates/types', newTypeForm)
  ElMessage.success('自定义报表类型已创建')
  newTypeForm.typeCode = ''
  newTypeForm.typeName = ''
  await loadReportTypes()
}
async function delReportType(row: any) {
  if (!await confirmAction(`确定删除自定义报表类型「${row.typeName}」吗？`, '删除报表类型')) return
  await api.delete(`/templates/types/${row.typeGid}`)
  ElMessage.success('已删除自定义报表类型')
  await loadReportTypes()
}

// 设计器 & 历史版本
const designerVisible = ref(false)
const designerOpenCount = ref(0)
const hasOpenedDesigner = computed(() => designerOpenCount.value > 0)
const designerVerGid = ref<string | number | null>(null)
const verListVisible = ref(false)
const versionHistory = ref<any[]>([])

function openDesigner(verGid: any) {
  designerOpenCount.value++
  designerVerGid.value = verGid
  designerVisible.value = true
}
async function createNewDraft(tmplGid: any) {
  const draft: any = await api.post(`/templates/${tmplGid}/new-draft`)
  await loadTemplates()
  openDesigner(draft.tmplVersionGid)
}
async function openVersions(row: any) {
  versionHistory.value = (await api.get(`/templates/${row.tmplGid}/versions`)) as any
  verListVisible.value = true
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
