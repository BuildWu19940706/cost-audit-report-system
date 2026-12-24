<template>
  <el-card shadow="never" style="margin-bottom:12px;background:#f8fafc">
    <div style="display:flex;align-items:center;gap:14px;flex-wrap:wrap">
      <el-checkbox
        v-model="currentBlock.unitAggregation.enabled"
        :disabled="editingVer.readOnly || currentBlock.unitAggregation.forbidden"
        @change="markDirty"
      >
        <strong>启用跨单位维度汇总</strong>
      </el-checkbox>
      <el-tag v-if="currentBlock.unitAggregation.forbidden" type="danger" size="small">
        已开启预置表/预置列模式，自动禁用跨单位维度汇总（关闭预置表开关即可启用）
      </el-tag>
      <template v-if="currentBlock.unitAggregation.enabled">
        <span class="lbl">参与汇总字段：</span>
        <el-select
          v-model="currentBlock.unitAggregation.fields"
          multiple
          collapse-tags
          size="small"
          style="width:360px"
          placeholder="选择参与逐级汇总求和的数值列"
          :disabled="editingVer.readOnly"
          @change="markDirty"
        >
          <el-option
            v-for="f in dataFields.filter((x) => x.dataType === 'NUMBER')"
            :key="f.fieldKey"
            :label="`${f.fieldName} (${f.fieldCode})${isWholeColRecalcField(f.fieldKey) ? ' [整列汇总后重算]' : ''}`"
            :value="f.fieldKey"
          />
        </el-select>
        <el-tag v-if="!currentBlock.unitAggregation.fields?.length" type="warning" size="small">
          发布前须至少选择 1 个参与汇总字段
        </el-tag>
      </template>
      <el-divider direction="vertical" />
      <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap">
        <el-tag :type="currentBlock.reportInfo.presetTable ? 'success' : 'info'" size="small" effect="plain">
          {{ currentBlock.reportInfo.presetTable ? '预置表' : '非预置表' }}
        </el-tag>
        <template v-if="!editingVer.readOnly">
          <el-tooltip
            v-if="!currentBlock.reportInfo.presetTable || !currentBlock.reportInfo.allowColumnExpansion"
            content="请先在“报表信息与操作配置”页签开启“是否为预置表”与“允许预置表列扩容”"
            placement="top"
          >
            <span style="display:inline-flex;gap:6px">
              <el-button size="small" type="primary" plain disabled>+ 复制选中列</el-button>
              <el-button v-if="selectedHeaderGroupInfo.cols.length > 1" size="small" type="success" plain disabled>
                + 复制整组({{ selectedHeaderGroupInfo.cols.length }}列)
              </el-button>
            </span>
          </el-tooltip>
          <template v-else>
            <el-button size="small" type="primary" plain @click="clonePresetColumn">
              + 复制选中列
            </el-button>
            <el-button
              v-if="selectedHeaderGroupInfo.cols.length > 1"
              size="small"
              type="success"
              plain
              :title="`将“${selectedHeaderGroupInfo.groupPath}”下全部 ${selectedHeaderGroupInfo.cols.length} 列整组复制并继承单元格配置`"
              @click="clonePresetHeaderGroup"
            >
              + 复制整组({{ selectedHeaderGroupInfo.cols.length }}列)
            </el-button>
          </template>
        </template>
      </div>
    </div>
  </el-card>

  <el-row :gutter="16">
    <!-- 左侧：单格精调 / 批量范围 + 方案2格式刷 -->
    <el-col :span="10">
      <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:8px;flex-wrap:wrap;gap:6px">
        <el-radio-group v-model="gridMode" size="small" @change="onGridModeChange">
          <el-radio-button value="SINGLE">单格精调</el-radio-button>
          <el-radio-button value="BATCH">批量范围</el-radio-button>
        </el-radio-group>
        <div v-if="!editingVer.readOnly" style="display:flex;gap:4px">
          <el-button size="small" link type="primary" @click="openBrushDialog('COL')">刷列规则</el-button>
          <el-button size="small" link type="primary" @click="openBrushDialog('ROW')">刷行规则</el-button>
        </div>
      </div>

      <!-- 单格模式 -->
      <el-form v-if="gridMode === 'SINGLE'" label-width="76px" size="small">
        <el-form-item label="固定项目">
          <el-select v-model="gridSel.itemKey" filterable style="width:100%" @change="loadGridCellForm">
            <el-option v-for="it in currentBlock.items" :key="it.itemKey" :label="`${it.itemCode} · ${it.itemName}`" :value="it.itemKey" />
          </el-select>
        </el-form-item>
        <el-form-item label="填报字段">
          <el-select v-model="gridSel.fieldKey" filterable style="width:100%" @change="loadGridCellForm">
            <el-option v-for="f in dataFields" :key="f.fieldKey" :label="`${f.fieldName} (${f.fieldCode})`" :value="f.fieldKey" />
          </el-select>
        </el-form-item>
      </el-form>

      <!-- 批量范围模式 (方案1) -->
      <el-form v-else label-width="76px" size="small">
        <el-form-item label="目标行">
          <div style="width:100%">
            <el-select v-model="batchSel.itemKeys" multiple collapse-tags collapse-tags-tooltip filterable style="width:100%" placeholder="多选固定项目行">
              <el-option v-for="it in currentBlock.items" :key="it.itemKey" :label="`${it.itemCode} · ${it.itemName}`" :value="it.itemKey" />
            </el-select>
            <div style="margin-top:4px;display:flex;gap:8px">
              <el-button link type="primary" size="small" @click="selectAllBatchItems">全选行</el-button>
              <el-button link type="primary" size="small" @click="selectCurrentRowOnly">仅当前行</el-button>
              <el-button link type="info" size="small" @click="batchSel.itemKeys = []">清空</el-button>
            </div>
          </div>
        </el-form-item>
        <el-form-item label="目标列">
          <div style="width:100%">
            <el-select v-model="batchSel.fieldKeys" multiple collapse-tags collapse-tags-tooltip filterable style="width:100%" placeholder="多选填报字段列">
              <el-option v-for="f in dataFields" :key="f.fieldKey" :label="`${f.fieldName} (${f.fieldCode})`" :value="f.fieldKey" />
            </el-select>
            <div style="margin-top:4px;display:flex;gap:8px">
              <el-button link type="primary" size="small" @click="selectAllBatchFields">全选列</el-button>
              <el-button link type="primary" size="small" @click="selectCurrentColOnly">仅当前列</el-button>
              <el-button link type="info" size="small" @click="batchSel.fieldKeys = []">清空</el-button>
            </div>
          </div>
        </el-form-item>
        <el-alert
          :type="batchCellCount > 0 ? 'primary' : 'info'"
          :closable="false"
          style="margin-bottom:8px"
          :title="`已选中 ${batchSel.itemKeys.length} 行 × ${batchSel.fieldKeys.length} 列 = 共 ${batchCellCount} 个单元格`"
        />
      </el-form>

      <div style="margin-top:6px">
        <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:6px;gap:6px">
          <span class="hint">已配置单元格覆盖清单（{{ configuredCellOverrides.length }} 项）</span>
          <div style="display:flex;align-items:center;gap:6px">
            <el-input v-model="overrideFilter" size="small" clearable placeholder="过滤项目/列" style="width:115px" />
            <el-button
              v-if="!editingVer.readOnly && configuredCellOverrides.length > 0"
              link
              type="danger"
              size="small"
              @click="clearAllCellOverrides"
            >
              清空全部
            </el-button>
          </div>
        </div>
        <el-table :data="filteredCellOverrides" border size="small" max-height="200">
          <el-table-column prop="itemName" label="项目" min-width="100" show-overflow-tooltip />
          <el-table-column prop="fieldName" label="字段" width="90" show-overflow-tooltip />
          <el-table-column prop="summary" label="覆写摘要" width="100" show-overflow-tooltip />
          <el-table-column label="操作" width="76" align="center">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="locateCellOverride(row)">选</el-button>
              <el-button
                v-if="!editingVer.readOnly"
                link
                type="danger"
                size="small"
                @click="removeCellOverride(row)"
              >删</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </el-col>

    <!-- 右侧：单元格覆盖属性表单（支持批量局部覆写） -->
    <el-col :span="14">
      <el-card shadow="never">
        <template #header>
          <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:6px">
            <div style="display:flex;align-items:center;gap:8px">
              <strong style="font-size:13px">
                {{ gridMode === 'SINGLE' ? '单格覆盖属性' : '批量覆盖属性（仅应用已勾选字段，不误改未勾选项）' }}
              </strong>
              <template v-if="gridMode === 'BATCH' && !editingVer.readOnly">
                <el-button link type="primary" size="small" @click="setAllBatchMask(true)">全选属性</el-button>
                <el-button link type="info" size="small" @click="setAllBatchMask(false)">清空勾选</el-button>
              </template>
            </div>
            <div v-if="!editingVer.readOnly" style="display:flex;gap:8px">
              <template v-if="gridMode === 'SINGLE'">
                <el-button size="small" :disabled="!gridSel.itemKey || !gridSel.fieldKey" @click="resetGridCellOverride">恢复字段默认</el-button>
                <el-button size="small" type="primary" :disabled="!gridSel.itemKey || !gridSel.fieldKey" @click="applyGridCellOverride">应用到该单元格</el-button>
              </template>
              <template v-else>
                <el-button size="small" :disabled="batchCellCount === 0" @click="resetBatchCellOverrides">批量恢复默认</el-button>
                <el-button size="small" type="primary" :disabled="batchCellCount === 0 || checkedBatchPropsCount === 0" @click="applyBatchCellOverrides">
                  批量应用到 {{ batchCellCount }} 格
                </el-button>
              </template>
            </div>
          </div>
        </template>

        <div class="grid-prop-form">
          <el-row :gutter="12" class="grid-prop-row">
            <el-col :span="12">
              <div class="grid-prop-item">
                <div class="grid-prop-label">
                  <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.kind" :disabled="editingVer.readOnly">单元格用途</el-checkbox>
                  <span v-else>单元格用途</span>
                </div>
                <div class="grid-prop-ctrl">
                  <el-select
                    v-model="gridForm.kind"
                    size="small"
                    style="width:100%"
                    :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.kind)"
                    @change="onGridKindChange"
                  >
                    <el-option value="INPUT" label="可填报 (INPUT)" />
                    <el-option value="FIXED_TEXT" label="固定文本 (FIXED_TEXT)" />
                    <el-option value="RESULT" label="计算结果 (RESULT)" />
                  </el-select>
                </div>
              </div>
            </el-col>
            <el-col :span="12">
              <div class="grid-prop-item">
                <div class="grid-prop-label">
                  <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.dataType" :disabled="editingVer.readOnly">数据类型</el-checkbox>
                  <span v-else>数据类型</span>
                </div>
                <div class="grid-prop-ctrl">
                  <el-select
                    v-model="gridForm.dataType"
                    size="small"
                    style="width:100%"
                    :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.dataType)"
                  >
                    <el-option value="TEXT" label="文本" />
                    <el-option value="NUMBER" label="数值" />
                    <el-option value="BOOLEAN" label="布尔" />
                    <el-option value="DATE" label="日期" />
                    <el-option value="ENUM" label="枚举" />
                  </el-select>
                </div>
              </div>
            </el-col>
          </el-row>

          <el-row v-if="gridForm.dataType === 'ENUM'" :gutter="12" class="grid-prop-row">
            <el-col :span="24">
              <div class="grid-prop-item">
                <div class="grid-prop-label">
                  <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.enumCode" :disabled="editingVer.readOnly">枚举字典</el-checkbox>
                  <span v-else>枚举字典</span>
                </div>
                <div class="grid-prop-ctrl">
                  <el-select
                    v-model="gridForm.enumCode"
                    size="small"
                    clearable
                    filterable
                    placeholder="请选择单元格级枚举字典"
                    style="width:100%"
                    :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.enumCode)"
                  >
                    <el-option
                      v-for="d in primaryEnums"
                      :key="d.code"
                      :label="`${cleanEnumName(d.name)} (${d.code} · ${(d.options || []).length}项)`"
                      :value="d.code"
                    />
                  </el-select>
                  <div v-if="gridForm.enumCode && (enumDictOf(gridForm.enumCode)?.options || []).length" style="margin-top:6px;display:flex;gap:4px;flex-wrap:wrap">
                    <el-tag
                      v-for="opt in enumDictOf(gridForm.enumCode)?.options || []"
                      :key="opt.value"
                      size="small"
                      type="info"
                      effect="plain"
                    >
                      {{ opt.value }}: {{ opt.label }}
                    </el-tag>
                  </div>
                </div>
              </div>
            </el-col>
          </el-row>

          <el-row :gutter="12" class="grid-prop-row">
            <el-col :span="8">
              <div class="grid-prop-item">
                <div class="grid-prop-label compact">
                  <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.readonly" :disabled="editingVer.readOnly">只读</el-checkbox>
                  <span v-else>只读</span>
                </div>
                <div class="grid-prop-ctrl">
                  <el-checkbox
                    v-model="gridForm.readonly"
                    :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.readonly)"
                  />
                </div>
              </div>
            </el-col>
            <el-col :span="8">
              <div class="grid-prop-item">
                <div class="grid-prop-label compact">
                  <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.required" :disabled="editingVer.readOnly">必填</el-checkbox>
                  <span v-else>必填</span>
                </div>
                <div class="grid-prop-ctrl">
                  <el-checkbox
                    v-model="gridForm.required"
                    :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.required)"
                  />
                </div>
              </div>
            </el-col>
            <el-col :span="8">
              <div class="grid-prop-item">
                <div class="grid-prop-label wide">
                  <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.allowManualOverride" :disabled="editingVer.readOnly">允许人工覆盖</el-checkbox>
                  <span v-else>允许人工覆盖</span>
                </div>
                <div class="grid-prop-ctrl">
                  <el-checkbox
                    v-model="gridForm.allowManualOverride"
                    :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.allowManualOverride)"
                    @change="onGridAllowOverrideChange"
                  />
                </div>
              </div>
            </el-col>
          </el-row>

          <el-row :gutter="12" class="grid-prop-row">
            <el-col :span="12">
              <div class="grid-prop-item">
                <div class="grid-prop-label">
                  <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.displayFormat" :disabled="editingVer.readOnly">显示格式</el-checkbox>
                  <span v-else>显示格式</span>
                </div>
                <div class="grid-prop-ctrl">
                  <el-select
                    v-model="gridForm.displayFormat"
                    size="small"
                    style="width:100%"
                    :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.displayFormat)"
                  >
                    <el-option value="PLAIN" label="原值" />
                    <el-option value="THOUSANDS" label="千分位" />
                    <el-option value="PERCENT" label="百分比" />
                  </el-select>
                </div>
              </div>
            </el-col>
            <el-col :span="12">
              <div class="grid-prop-item">
                <div class="grid-prop-label">
                  <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.displayScale" :disabled="editingVer.readOnly">显示小数位</el-checkbox>
                  <span v-else>显示小数位</span>
                </div>
                <div class="grid-prop-ctrl">
                  <el-input-number
                    v-model="gridForm.displayScale"
                    size="small"
                    :min="0"
                    :max="6"
                    style="width:100%"
                    :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.displayScale)"
                  />
                </div>
              </div>
            </el-col>
          </el-row>

          <el-row :gutter="12" class="grid-prop-row">
            <el-col :span="12">
              <div class="grid-prop-item">
                <div class="grid-prop-label">
                  <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.unit" :disabled="editingVer.readOnly">计量单位</el-checkbox>
                  <span v-else>计量单位</span>
                </div>
                <div class="grid-prop-ctrl">
                  <el-input
                    v-model="gridForm.unit"
                    size="small"
                    placeholder="如 万元 / %"
                    :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.unit)"
                  />
                </div>
              </div>
            </el-col>
            <el-col :span="12">
              <div class="grid-prop-item">
                <div class="grid-prop-label">
                  <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.defaultValue" :disabled="editingVer.readOnly">默认内容</el-checkbox>
                  <span v-else>默认内容</span>
                </div>
                <div class="grid-prop-ctrl">
                  <el-input
                    v-model="gridForm.defaultValue"
                    size="small"
                    placeholder="支持 0 / 否 / 固定说明"
                    :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.defaultValue)"
                  />
                </div>
              </div>
            </el-col>
          </el-row>
        </div>
      </el-card>
    </el-col>
  </el-row>
  <el-dialog v-model="brushVisible" :title="brushMode === 'COL' ? '复制选中列规则到其他列（格式刷）' : '复制选中行规则到其他行（格式刷）'" width="560px" append-to-body>
    <el-alert
      type="info"
      :closable="false"
      style="margin-bottom:12px"
      :title="brushMode === 'COL'
        ? '将源列在全部固定项目行上已配置的单元格覆盖规则（用途/类型/只读/格式等）一键同步刷到目标列。'
        : '将源行在全部填报列上已配置的单元格覆盖规则一键同步刷到目标行。'"
    />
    <el-form label-width="100px" size="small">
      <el-form-item :label="brushMode === 'COL' ? '来源列' : '来源行'" required>
        <el-select v-model="brushSourceKey" filterable style="width:100%">
          <el-option
            v-for="opt in brushOptions"
            :key="opt.key"
            :label="opt.label"
            :value="opt.key"
          />
        </el-select>
      </el-form-item>
      <el-form-item :label="brushMode === 'COL' ? '目标列(多选)' : '目标行(多选)'" required>
        <div style="width:100%">
          <el-select v-model="brushTargetKeys" multiple collapse-tags collapse-tags-tooltip filterable style="width:100%" placeholder="选择要刷入规则的目标">
            <el-option
              v-for="opt in brushOptions.filter((o) => o.key !== brushSourceKey)"
              :key="opt.key"
              :label="opt.label"
              :value="opt.key"
            />
          </el-select>
          <div style="margin-top:4px;display:flex;gap:8px">
            <el-button link type="primary" size="small" @click="selectAllBrushTargets">全选其余全部</el-button>
            <el-button link type="info" size="small" @click="brushTargetKeys = []">清空</el-button>
          </div>
        </div>
      </el-form-item>
      <el-form-item label="写入模式">
        <el-radio-group v-model="brushOverwriteMode">
          <el-radio value="OVERWRITE">覆盖目标已有配置</el-radio>
          <el-radio value="FILL_EMPTY">仅填充目标空白（保留已有覆写）</el-radio>
        </el-radio-group>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="brushVisible = false">取消</el-button>
      <el-button type="primary" :disabled="!brushSourceKey || !brushTargetKeys.length" @click="confirmBrushCopy">确认一键刷入</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { copy, computeDefaultReadonlyByPurpose, type Draft } from '../composables/draft'
import { computed, watch, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { Field } from '../types'
import type { GridCellConfig } from '../../../shared/report-grid/types'
import { useDesignerEnums } from '../composables/useDesignerEnums'
import { usePane, type PaneProps } from '../composables/usePane'

const props = defineProps<PaneProps>()
const emit = defineEmits<{ change: [draft: Draft] }>()
const { editingVer, currentBlock, dataFields, markDirty } = usePane(props, next => emit('change', next))
const { primaryEnums, cleanEnumName, resolveCanonicalEnumCode, enumDictOf } = useDesignerEnums()
function isWholeColRecalcField(fieldKey: string) {
  return (currentBlock.value?.rules || []).some((r) =>
    (r.rulePurpose || 'CALC') === 'CALC'
    && (r.aggPhase || 'RECALCULATE') === 'RECALCULATE'
    && r.target?.fieldKey === fieldKey
    && (!r.target?.itemKey || r.target.itemKey === '*')
  )
}
interface OverrideRow { itemKey: string, itemName: string, fieldKey: string, fieldName: string, summary: string }

const gridMode = ref<'SINGLE' | 'BATCH'>('SINGLE')
const gridSel = reactive({ itemKey: '', fieldKey: '' })
const batchSel = reactive<{ itemKeys: string[]; fieldKeys: string[] }>({ itemKeys: [], fieldKeys: [] })
const batchMask = reactive<Record<string, boolean>>({
  kind: true,
  dataType: true,
  enumCode: false,
  readonly: false,
  required: false,
  allowManualOverride: false,
  displayFormat: false,
  displayScale: false,
  unit: false,
  defaultValue: false
})
const overrideFilter = ref('')

const gridForm = reactive<GridCellConfig>({
  kind: 'INPUT', dataType: 'NUMBER', enumCode: '', readonly: false, required: false,
  allowManualOverride: false, displayFormat: 'PLAIN', displayScale: 2, unit: '', defaultValue: ''
})

const batchCellCount = computed(() => batchSel.itemKeys.length * batchSel.fieldKeys.length)
const checkedBatchPropsCount = computed(() => Object.values(batchMask).filter(Boolean).length)

function initGridSelection() {
  if (currentBlock.value?.tableType === 'DIMENSION') {
    gridSel.itemKey = currentBlock.value.items?.[0]?.itemKey || ''
    gridSel.fieldKey = dataFields.value[0]?.fieldKey || ''
    batchSel.itemKeys = gridSel.itemKey ? [gridSel.itemKey] : []
    batchSel.fieldKeys = dataFields.value.map((f: Field) => f.fieldKey)
    loadGridCellForm()
  }
}
function onGridModeChange() {
  if (gridMode.value === 'BATCH') {
    if (!batchSel.itemKeys.length && gridSel.itemKey) batchSel.itemKeys = [gridSel.itemKey]
    if (!batchSel.fieldKeys.length && dataFields.value.length) batchSel.fieldKeys = dataFields.value.map((f: Field) => f.fieldKey)
  } else {
    loadGridCellForm()
  }
}
function selectAllBatchItems() {
  batchSel.itemKeys = (currentBlock.value?.items || []).map((it) => it.itemKey)
}
function selectCurrentRowOnly() {
  batchSel.itemKeys = gridSel.itemKey ? [gridSel.itemKey] : (currentBlock.value?.items?.[0] ? [currentBlock.value.items[0].itemKey] : [])
}
function selectAllBatchFields() {
  batchSel.fieldKeys = dataFields.value.map((f: Field) => f.fieldKey)
}
function selectCurrentColOnly() {
  batchSel.fieldKeys = gridSel.fieldKey ? [gridSel.fieldKey] : (dataFields.value[0] ? [dataFields.value[0].fieldKey] : [])
}
function setAllBatchMask(val: boolean) {
  Object.keys(batchMask).forEach((k) => { batchMask[k] = val })
}

function onGridKindChange(kind: string) {
  gridForm.readonly = computeDefaultReadonlyByPurpose(kind, !!gridForm.allowManualOverride)
  if (gridMode.value === 'BATCH') {
    batchMask.readonly = true
  }
}
function onGridAllowOverrideChange(val: boolean | string | number) {
  if (gridForm.kind === 'RESULT') {
    gridForm.readonly = !val
    if (gridMode.value === 'BATCH') {
      batchMask.readonly = true
    }
  }
}

function loadGridCellForm() {
  const it = currentBlock.value?.items?.find((x) => x.itemKey === gridSel.itemKey)
  const f = dataFields.value.find((x) => x.fieldKey === gridSel.fieldKey)
  if (!it || !f) return
  const ov = it.cellConfig?.[f.fieldKey] || {}
  const effKind = ov.kind || f.defaultPurpose || 'INPUT'
  const effAllowOverride = !!(ov.allowManualOverride ?? f.formulaOverridable)
  const effReadonly = ov.readonly !== undefined
    ? !!ov.readonly
    : (ov.kind ? computeDefaultReadonlyByPurpose(effKind, effAllowOverride) : (f.readonly !== undefined ? !!f.readonly : computeDefaultReadonlyByPurpose(effKind, effAllowOverride)))
  Object.assign(gridForm, {
    kind: effKind,
    dataType: ov.dataType || f.dataType || 'TEXT',
    enumCode: resolveCanonicalEnumCode(ov.enumCode || f.enumCode || f.dictCode || ''),
    readonly: effReadonly,
    required: ov.required !== undefined ? !!ov.required : !!f.required,
    allowManualOverride: effAllowOverride,
    displayFormat: ov.displayFormat || f.displayFormat || 'PLAIN',
    displayScale: ov.displayScale ?? f.displayScale ?? 2,
    unit: ov.unit ?? f.unit ?? '',
    defaultValue: ov.defaultValue ?? f.defaultValue ?? ''
  })
}
function applyGridCellOverride() {
  const it = currentBlock.value?.items?.find((x) => x.itemKey === gridSel.itemKey)
  if (!it || !gridSel.fieldKey) return
  if (!it.cellConfig) it.cellConfig = {}
  it.cellConfig[gridSel.fieldKey] = { ...gridForm }
  markDirty()
  ElMessage.success('已应用单元格级配置覆盖')
}
function resetGridCellOverride() {
  const it = currentBlock.value?.items?.find((x) => x.itemKey === gridSel.itemKey)
  if (it?.cellConfig?.[gridSel.fieldKey]) {
    delete it.cellConfig[gridSel.fieldKey]
    markDirty()
    loadGridCellForm()
    ElMessage.success('已恢复为字段默认配置')
  }
}

// 方案1：批量局部属性覆写 & 批量恢复默认
function applyBatchCellOverrides() {
  const activeKeys = Object.entries(batchMask).filter(([, checked]) => checked).map(([k]) => k)
  if (!activeKeys.length || !batchCellCount.value) return
  let touched = 0
  for (const ik of batchSel.itemKeys) {
    const it = currentBlock.value?.items?.find((x) => x.itemKey === ik)
    if (!it) continue
    if (!it.cellConfig) it.cellConfig = {}
    for (const fk of batchSel.fieldKeys) {
      const prev = it.cellConfig[fk] ? { ...it.cellConfig[fk] } : {}
      for (const prop of activeKeys) {
        Object.assign(prev, { [prop]: gridForm[prop as keyof GridCellConfig] })
      }
      it.cellConfig[fk] = prev
      touched++
    }
  }
  markDirty()
  ElMessage.success(`已将 ${activeKeys.length} 项属性批量应用到 ${touched} 个单元格（未勾选属性保持原值）`)
}
function resetBatchCellOverrides() {
  let cleared = 0
  for (const ik of batchSel.itemKeys) {
    const it = currentBlock.value?.items?.find((x) => x.itemKey === ik)
    if (!it?.cellConfig) continue
    for (const fk of batchSel.fieldKeys) {
      if (it.cellConfig[fk]) {
        delete it.cellConfig[fk]
        cleared++
      }
    }
  }
  markDirty()
  ElMessage.success(`已恢复 ${cleared} 个单元格为字段默认配置`)
}

function locateCellOverride(row: OverrideRow) {
  gridMode.value = 'SINGLE'
  gridSel.itemKey = row.itemKey
  gridSel.fieldKey = row.fieldKey
  loadGridCellForm()
}

function removeCellOverride(row: OverrideRow) {
  const it = currentBlock.value?.items?.find((x) => x.itemKey === row.itemKey)
  if (!it?.cellConfig?.[row.fieldKey]) return
  delete it.cellConfig[row.fieldKey]
  markDirty()
  if (gridSel.itemKey === row.itemKey && gridSel.fieldKey === row.fieldKey) {
    loadGridCellForm()
  }
  ElMessage.success(`已删除「${row.itemName} × ${row.fieldName}」的单元格覆盖配置`)
}

async function clearAllCellOverrides() {
  try {
    await ElMessageBox.confirm(
      `确定清空当前数据块全部 ${configuredCellOverrides.value.length} 项单元格覆盖配置并恢复为字段默认吗？`,
      '清空全部单元格覆盖',
      { type: 'warning', confirmButtonText: '确认清空', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  let cleared = 0
  for (const it of currentBlock.value?.items || []) {
    if (it.cellConfig) {
      cleared += Object.keys(it.cellConfig).length
      it.cellConfig = {}
    }
  }
  markDirty()
  loadGridCellForm()
  ElMessage.success(`已清空 ${cleared} 项单元格覆盖配置`)
}

// 方案2：整列 / 整行规则格式刷弹窗
const brushVisible = ref(false)
const brushMode = ref<'COL' | 'ROW'>('COL')
const brushSourceKey = ref('')
const brushTargetKeys = ref<string[]>([])
const brushOverwriteMode = ref<'OVERWRITE' | 'FILL_EMPTY'>('OVERWRITE')

const brushOptions = computed(() => {
  if (brushMode.value === 'COL') {
    return dataFields.value.map((f: Field) => ({ key: f.fieldKey, label: `${f.fieldName} (${f.fieldCode})` }))
  }
  return (currentBlock.value?.items || []).map((it) => ({ key: it.itemKey, label: `${it.itemCode} · ${it.itemName}` }))
})

function openBrushDialog(mode: 'COL' | 'ROW') {
  brushMode.value = mode
  brushOverwriteMode.value = 'OVERWRITE'
  brushSourceKey.value = mode === 'COL'
    ? (gridSel.fieldKey || dataFields.value[0]?.fieldKey || '')
    : (gridSel.itemKey || currentBlock.value?.items?.[0]?.itemKey || '')
  brushTargetKeys.value = []
  brushVisible.value = true
}
function selectAllBrushTargets() {
  brushTargetKeys.value = brushOptions.value.filter((o) => o.key !== brushSourceKey.value).map((o) => o.key)
}
function confirmBrushCopy() {
  let updated = 0
  if (brushMode.value === 'COL') {
    for (const it of currentBlock.value?.items || []) {
      const srcCfg = it.cellConfig?.[brushSourceKey.value]
      for (const tgtFk of brushTargetKeys.value) {
        if (!it.cellConfig) it.cellConfig = {}
        if (srcCfg) {
          if (brushOverwriteMode.value === 'OVERWRITE' || !it.cellConfig[tgtFk]) {
            it.cellConfig[tgtFk] = copy(srcCfg)
            updated++
          }
        } else if (brushOverwriteMode.value === 'OVERWRITE' && it.cellConfig[tgtFk]) {
          delete it.cellConfig[tgtFk]
          updated++
        }
      }
    }
  } else {
    const srcItem = currentBlock.value?.items?.find((x) => x.itemKey === brushSourceKey.value)
    if (srcItem) {
      for (const tgtIk of brushTargetKeys.value) {
        const tgtItem = currentBlock.value?.items?.find((x) => x.itemKey === tgtIk)
        if (!tgtItem) continue
        if (!tgtItem.cellConfig) tgtItem.cellConfig = {}
        for (const f of dataFields.value) {
          const srcCfg = srcItem.cellConfig?.[f.fieldKey]
          if (srcCfg) {
            if (brushOverwriteMode.value === 'OVERWRITE' || !tgtItem.cellConfig[f.fieldKey]) {
              tgtItem.cellConfig[f.fieldKey] = copy(srcCfg)
              updated++
            }
          } else if (brushOverwriteMode.value === 'OVERWRITE' && tgtItem.cellConfig[f.fieldKey]) {
            delete tgtItem.cellConfig[f.fieldKey]
            updated++
          }
        }
      }
    }
  }
  brushVisible.value = false
  markDirty()
  ElMessage.success(`规则刷入完成，共更新 ${updated} 个单元格配置`)
}

const configuredCellOverrides = computed(() => {
  const list: OverrideRow[] = []
  for (const it of currentBlock.value?.items || []) {
    for (const [fk, cfg] of Object.entries(it.cellConfig || {})) {
      const f = currentBlock.value.fields?.find((x) => x.fieldKey === fk)
      const parts = [cfg.dataType, cfg.kind, cfg.readonly ? '只读' : ''].filter(Boolean)
      list.push({
        itemKey: it.itemKey,
        itemName: it.itemName,
        fieldKey: fk,
        fieldName: f?.fieldName || fk,
        summary: parts.join('/') || '已覆写'
      })
    }
  }
  return list
})
const filteredCellOverrides = computed(() => {
  const kw = overrideFilter.value.trim().toLowerCase()
  if (!kw) return configuredCellOverrides.value
  return configuredCellOverrides.value.filter(
    (x) => String(x.itemName || '').toLowerCase().includes(kw) || String(x.fieldName || '').toLowerCase().includes(kw)
  )
})

function normalizeHeaderPathStr(hp: Field["headerPath"]): string {
  if (Array.isArray(hp)) return hp.map((s) => String(s || '').trim()).filter(Boolean).join('/')
  return String(hp || '').trim()
}

const selectedPresetField = computed(() => {
  const srcKey = gridMode.value === 'SINGLE' ? gridSel.fieldKey : (batchSel.fieldKeys[0] || gridSel.fieldKey)
  return dataFields.value.find((x) => x.fieldKey === srcKey) || dataFields.value[dataFields.value.length - 1] || null
})

const selectedHeaderGroupInfo = computed(() => {
  const src = selectedPresetField.value
  if (!src) return { groupPath: '', cols: [] as Field[] }
  const gp = normalizeHeaderPathStr(src.headerPath)
  if (!gp) return { groupPath: '', cols: [] as Field[] }
  const cols = dataFields.value.filter((f: Field) => normalizeHeaderPathStr(f.headerPath) === gp)
  return { groupPath: gp, cols }
})

function nextExpandLabel(curName: string, existingNames: string[]): { nextName: string; seq: number } {
  const baseName = String(curName || '').replace(/\(扩\d+\)$/, '')
  const prefix = `${baseName}(扩`
  let maxNo = 0
  for (const name of existingNames) {
    const s = String(name || '')
    if (s.startsWith(prefix) && s.endsWith(')')) {
      const inner = s.slice(prefix.length, -1)
      if (/^\d+$/.test(inner)) {
        maxNo = Math.max(maxNo, Number(inner))
      }
    }
  }
  const seq = maxNo + 1
  return { nextName: `${baseName}(扩${seq})`, seq }
}

function nextUniqueFieldCode(rawCode: string, preferredSeq?: number): string {
  const baseCode = String(rawCode || '').replace(/_(?:E|G)\d+$/, '')
  const used = new Set((currentBlock.value?.fields || []).map((f: Field) => f.fieldCode))
  let idx = preferredSeq ?? 1
  let candidate = `${baseCode}_E${idx}`
  while (used.has(candidate)) {
    idx++
    candidate = `${baseCode}_E${idx}`
  }
  return candidate
}

function clonePresetColumn() {
  if (!currentBlock.value?.reportInfo?.presetTable || !currentBlock.value?.reportInfo?.allowColumnExpansion) {
    ElMessage.warning('请先在“报表信息与操作配置”中开启“是否为预置表”和“允许预置表列扩容”')
    return
  }
  const src = selectedPresetField.value
  if (!src) return
  const srcGp = normalizeHeaderPathStr(src.headerPath)
  const siblingNames = dataFields.value
    .filter((f: Field) => normalizeHeaderPathStr(f.headerPath) === srcGp)
    .map((f: Field) => String(f.fieldName || ''))
  const { nextName, seq } = nextExpandLabel(String(src.fieldName || ''), siblingNames)

  const clone = copy(src)
  clone.fieldKey = `FK_COL_${Date.now().toString(36)}`
  clone.fieldCode = nextUniqueFieldCode(src.fieldCode, seq)
  clone.fieldName = nextName
  const srcIdx = currentBlock.value.fields.findIndex((x) => x.fieldKey === src.fieldKey)
  if (srcIdx >= 0) {
    currentBlock.value.fields.splice(srcIdx + 1, 0, clone)
  } else {
    currentBlock.value.fields.push(clone)
  }
  // 同步复制原列在所有固定项目行上的单元格级覆盖配置 (cellConfig)
  let copiedCells = 0
  for (const it of currentBlock.value.items || []) {
    if (it.cellConfig && it.cellConfig[src.fieldKey]) {
      it.cellConfig[clone.fieldKey] = copy(it.cellConfig[src.fieldKey])
      copiedCells++
    }
  }
  gridSel.fieldKey = clone.fieldKey
  loadGridCellForm()
  markDirty()
  ElMessage.success(`已复制预置列：${clone.fieldName}（同步继承 ${copiedCells} 项单元格覆盖配置）`)
}

function clonePresetHeaderGroup() {
  if (!currentBlock.value?.reportInfo?.presetTable || !currentBlock.value?.reportInfo?.allowColumnExpansion) {
    ElMessage.warning('请先在“报表信息与操作配置”中开启“是否为预置表”和“允许预置表列扩容”')
    return
  }
  const { groupPath, cols } = selectedHeaderGroupInfo.value
  if (!groupPath || cols.length <= 1) {
    ElMessage.warning('当前选中列未归属多列父表头分组')
    return
  }
  // 1. 统一按「原分组名称(扩N)」从 1 递增（自动剥离尾部 (扩N) 防套娃）
  const segs = groupPath.split('/')
  const oldLastSeg = segs[segs.length - 1]
  const prefixSegs = segs.slice(0, -1)
  const prefixKey = prefixSegs.join('/')
  const siblingSegs: string[] = []
  for (const f of dataFields.value) {
    const fp = normalizeHeaderPathStr(f.headerPath)
    if (!fp) continue
    const fSegs = fp.split('/')
    if (fSegs.slice(0, -1).join('/') === prefixKey) {
      siblingSegs.push(fSegs[fSegs.length - 1])
    }
  }
  const { nextName: newLastSeg, seq: nextNo } = nextExpandLabel(oldLastSeg, siblingSegs)
  const newGroupPath = prefixSegs.length ? `${prefixKey}/${newLastSeg}` : newLastSeg

  // 2. 紧插在原分组最后一列之后（避免插到“备注”等尾列之后）
  let insertAfterIdx = -1
  const colKeySet = new Set(cols.map((c) => c.fieldKey))
  currentBlock.value.fields.forEach((f: Field, idx: number) => {
    if (colKeySet.has(f.fieldKey)) insertAfterIdx = idx
  })

  const ts = Date.now().toString(36)
  const usedCodes = new Set((currentBlock.value.fields || []).map((f: Field) => f.fieldCode))
  const clonedCols: Field[] = []
  let copiedCells = 0

  cols.forEach((srcCol, idx: number) => {
    const clone = copy(srcCol)
    clone.fieldKey = `FK_GRP_${ts}_${idx + 1}`
    const baseCode = String(srcCol.fieldCode || '').replace(/_G\d+(?:_\d+)?$/, '')
    let codeCandidate = `${baseCode}_G${nextNo}`
    let dupSeq = 1
    while (usedCodes.has(codeCandidate)) {
      codeCandidate = `${baseCode}_G${nextNo}_${dupSeq++}`
    }
    usedCodes.add(codeCandidate)
    clone.fieldCode = codeCandidate
    clone.headerPath = Array.isArray(srcCol.headerPath) ? [...prefixSegs, newLastSeg] : newGroupPath
    if (typeof clone.fieldName === 'string' && clone.fieldName.includes(oldLastSeg)) {
      clone.fieldName = clone.fieldName.replace(oldLastSeg, newLastSeg)
    }
    clonedCols.push(clone)
    for (const it of currentBlock.value.items || []) {
      if (it.cellConfig && it.cellConfig[srcCol.fieldKey]) {
        it.cellConfig[clone.fieldKey] = copy(it.cellConfig[srcCol.fieldKey])
        copiedCells++
      }
    }
  })

  if (insertAfterIdx >= 0) {
    currentBlock.value.fields.splice(insertAfterIdx + 1, 0, ...clonedCols)
  } else {
    currentBlock.value.fields.push(...clonedCols)
  }
  if (clonedCols.length) {
    gridSel.fieldKey = clonedCols[0].fieldKey
    loadGridCellForm()
  }
  markDirty()
  ElMessage.success(`已整组扩容「${newGroupPath}」共 ${clonedCols.length} 列（同步继承 ${copiedCells} 项单元格覆盖配置）`)
}

watch(() => props.index, initGridSelection, { immediate: true })
</script>
<style scoped src="./pane.css"></style>
<style scoped>
.grid-prop-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.grid-prop-item {
  display: flex;
  align-items: center;
  gap: 8px;
}
.grid-prop-label {
  width: 108px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  font-size: 12px;
  color: #606266;
}
.grid-prop-label.compact {
  width: 72px;
}
.grid-prop-label.wide {
  width: 118px;
}
.grid-prop-ctrl {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
}
</style>
