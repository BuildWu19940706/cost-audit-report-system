<template>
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
</template>

<script setup lang="ts">
import { templateApi as api } from '../api'
import { ElMessage } from 'element-plus'
import { useContextStore } from '../../../stores/context.store'
import { nextTick, ref } from 'vue'
import { dataTypeLabel, queryModeLabel } from '../../../shared/utils/labels'
import type { ExcelTemplate, ExcelPreview, Id } from '../types'

const context = useContextStore()
const excelImportVisible = defineModel<boolean>()
const emit = defineEmits<{ created: [id?: Id] }>()
const excelFileInputRef = ref<HTMLInputElement | null>(null)
const excelTmplTableRef = ref<{toggleRowSelection(row: ExcelTemplate, selected: boolean): void} | null>(null)
const downloadingStdExcel = ref(false)
const parsingExcel = ref(false)
const creatingFromExcel = ref(false)
const excelPreview = ref<ExcelPreview | null>(null)
const excelFileName = ref('')
const selectedExcelTemplates = ref<ExcelTemplate[]>([])

function resetExcelImport() {
  excelPreview.value = null
  excelFileName.value = ''
  selectedExcelTemplates.value = []
  if (excelFileInputRef.value) excelFileInputRef.value.value = ''
}
function onExcelTemplateSelectionChange(rows: ExcelTemplate[]) {
  selectedExcelTemplates.value = rows || []
}
function importTypeLabel(code: string) {
  return ({ DIMENSION: '维度表', DETAIL_JSON: '公共明细表', QUERY: '查询表' })[code] || code
}
function importTypeTag(code: string) {
  return ({ DIMENSION: 'primary', DETAIL_JSON: 'warning', QUERY: 'success' })[code] || 'info'
}
async function downloadStandardExcelTemplate() {
  downloadingStdExcel.value = true
  try {
    await api.standardExcel()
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
    const res = await api.previewExcel(fd)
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
    const res = await api.createExcel(context.activeTaskGid || null, selectedExcelTemplates.value)
    ElMessage.success(`已生成 ${res.createdCount} 张报表模板草稿`)
    excelImportVisible.value = false
    emit('created', res.created?.length === 1 ? res.created[0].tmplVersionGid : undefined)
  } finally {
    creatingFromExcel.value = false
  }
}
</script>
<style scoped src="./import.css"></style>
<style scoped>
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
