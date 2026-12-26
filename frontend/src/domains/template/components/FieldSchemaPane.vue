<template>
  <div class="tab-toolbar">
    <div style="display:flex;gap:8px;align-items:center">
      <span class="hint">
        {{ currentBlock.tableType === 'DIMENSION' ? '区分固定项目列与填报数据列；点击“改码”自动同步引用，点击“属性”配置多级表头/格式/精度/范围。' : '支持配置查询条件及匹配方式（用于明细页内筛选与查询报表）。' }}
      </span>
    </div>
    <div style="display:flex;gap:8px">
      <el-button size="small" plain @click="enumDictVisible = true">查看枚举字典</el-button>
      <template v-if="!editingVer.readOnly">
        <el-button v-if="currentBlock.tableType === 'DIMENSION'" size="small" plain @click="addField(true)">+ 新增固定项目字段</el-button>
        <el-button v-if="currentBlock.storageMode !== 'ENTITY'" size="small" type="primary" @click="addField(false)">+ 新增填报字段</el-button>
      </template>
    </div>
  </div>

  <el-table :data="currentBlock.fields" border size="small" max-height="420">
    <el-table-column label="分类" width="84" align="center">
      <template #default="{ row }">
        <el-tag size="small" :type="isFixedField(row) ? 'info' : 'primary'">
          {{ isFixedField(row) ? '固定列' : '数据列' }}
        </el-tag>
      </template>
    </el-table-column>
    <el-table-column label="字段编码" width="155">
      <template #default="{ row }">
        <div style="display:flex;align-items:center;gap:4px">
          <span class="mono-code">{{ row.fieldCode }}</span>
          <el-button
            v-if="!editingVer.readOnly && !row.physicalLocked && row.role !== 'ITEM_CODE'"
            link type="primary" size="small"
            @click="openRenameCode(row)"
          >改码</el-button>
        </div>
      </template>
    </el-table-column>
    <el-table-column label="字段名称（末级表头）" min-width="150">
      <template #default="{ row }">
        <el-input v-model="row.fieldName" size="small" :disabled="editingVer.readOnly" @input="markDirty" />
      </template>
    </el-table-column>
    <el-table-column label="存储映射" width="115">
      <template #default="{ row }">
        <span class="mono-code">{{ row.storagePath ? `列:${row.storagePath}` : `JSON:${row.fieldCode}` }}</span>
      </template>
    </el-table-column>
    <el-table-column label="数据类型（含枚举）" width="215">
      <template #default="{ row }">
        <div style="display:flex;align-items:center;gap:4px">
          <el-select
            :model-value="mergedFieldType(row)"
            size="small"
            style="flex:1;min-width:0"
            :disabled="editingVer.readOnly || row.physicalLocked"
            @change="(val: string) => applyMergedFieldType(row, val)"
          >
            <el-option value="TEXT" label="文本" />
            <el-option value="NUMBER" label="数值" />
            <el-option value="BOOLEAN" label="布尔（是/否）" />
            <el-option value="DATE" label="日期" />
            <el-option
              v-for="en in primaryEnums"
              :key="en.code"
              :value="`ENUM:${en.code}`"
              :label="enumDisplayLabel(en)"
            >
              <div style="display:flex;justify-content:space-between;align-items:center;gap:12px">
                <span>{{ enumDisplayLabel(en) }}</span>
                <span style="font-size:var(--rpt-text-caption);color:var(--rpt-text-muted)">{{ (en.options || []).length }}项</span>
              </div>
            </el-option>
          </el-select>
          <el-popover
            v-if="row.dataType === 'ENUM' && (row.enumCode || row.dictCode)"
            placement="left"
            :width="320"
            trigger="click"
          >
            <template #reference>
              <el-button link type="primary" size="small" style="padding:0 2px;flex-shrink:0">枚举项</el-button>
            </template>
            <div>
              <div style="font-weight:600;font-size:12px;margin-bottom:6px;display:flex;justify-content:space-between">
                <span>{{ enumDisplayLabel(enumDictOf(row.enumCode || row.dictCode)) }}</span>
                <span class="mono-code" style="color:#64748b">{{ resolveCanonicalEnumCode(row.enumCode || row.dictCode) }}</span>
              </div>
              <el-table :data="enumDictOf(row.enumCode || row.dictCode)?.options || []" border size="small" max-height="220">
                <el-table-column prop="value" label="值编码" width="110" />
                <el-table-column prop="label" label="显示名称" />
              </el-table>
            </div>
          </el-popover>
        </div>
      </template>
    </el-table-column>
    <el-table-column label="显示" width="52" align="center">
      <template #default="{ row }"><el-checkbox v-model="row.visible" :disabled="editingVer.readOnly" @change="markDirty" /></template>
    </el-table-column>
    <el-table-column label="只读" width="52" align="center">
      <template #default="{ row }"><el-checkbox v-model="row.readonly" :disabled="editingVer.readOnly" @change="onToggleReadonly(row)" /></template>
    </el-table-column>
    <el-table-column label="必填" width="52" align="center">
      <template #default="{ row }"><el-checkbox v-model="row.required" :disabled="editingVer.readOnly" @change="markDirty" /></template>
    </el-table-column>
    <el-table-column width="98" align="center">
      <template #header>
        <el-tooltip content="仅控制整表导出字段；普通本块导出跟随「显示」列" placement="top">
          <span>整表是否导出</span>
        </el-tooltip>
      </template>
      <template #default="{ row }"><el-checkbox v-model="row.exportable" :disabled="editingVer.readOnly" @change="markDirty" /></template>
    </el-table-column>
    <el-table-column v-if="currentBlock.tableType !== 'DIMENSION'" label="查询条件 / 匹配方式" width="155">
      <template #default="{ row }">
        <div style="display:flex;align-items:center;gap:4px">
          <el-checkbox v-model="row.queryable" :disabled="editingVer.readOnly" @change="markDirty" />
          <el-select v-if="row.queryable" v-model="row.queryMode" size="small" :disabled="editingVer.readOnly" style="width:95px" @change="markDirty">
            <el-option value="EQ" label="精确" />
            <el-option value="LIKE" label="模糊" />
            <el-option value="RANGE" label="区间" />
            <el-option value="IN" label="多值" />
          </el-select>
        </div>
      </template>
    </el-table-column>
    <el-table-column label="操作" width="235" align="center" fixed="right">
      <template #default="{ $index, row }">
        <el-button link type="primary" size="small" @click="openFieldProps(row)">属性</el-button>
        <template v-if="!editingVer.readOnly">
          <el-button link size="small" :disabled="$index === 0" @click="moveField($index, 0)">置顶</el-button>
          <el-button link size="small" :disabled="$index === 0" @click="moveField($index, $index - 1)">上移</el-button>
          <el-button link size="small" :disabled="$index === currentBlock.fields.length - 1" @click="moveField($index, $index + 1)">下移</el-button>
          <el-button link size="small" :disabled="$index === currentBlock.fields.length - 1" @click="moveField($index, currentBlock.fields.length - 1)">置底</el-button>
        </template>
        <el-button
          v-if="!editingVer.readOnly && !row.physicalLocked && row.role !== 'ITEM_CODE'"
          link type="danger" size="small"
          @click="removeField($index, row)"
        >删</el-button>
      </template>
    </el-table-column>
  </el-table>
  <el-dialog v-model="renameVisible" title="字段受控改码（同步联动规则与取数引用）" width="460px" append-to-body>
    <el-alert type="info" :closable="false" style="margin-bottom:12px"
      title="字段内部稳定身份 (fieldKey) 保持不变，改码后自动同步更新本块计算规则与取数映射中的字段编码。" />
    <el-form label-width="95px" size="small">
      <el-form-item label="原编码"><el-input :model-value="renameTarget?.fieldCode" disabled /></el-form-item>
      <el-form-item label="新编码" required><el-input v-model="renameNewCode" placeholder="英文字母/数字/下划线" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="renameVisible = false">取消</el-button>
      <el-button type="primary" @click="confirmRenameCode">确认改码</el-button>
    </template>
  </el-dialog>

  <!-- 字段属性弹窗 (D-07) -->
  <el-dialog v-model="propsVisible" :title="`字段属性配置 · ${propsTarget?.fieldName || ''}`" width="580px" append-to-body>
    <el-form v-if="propsTarget" :model="propsForm" label-width="130px" size="small" :disabled="editingVer?.readOnly">
      <el-form-item label="上层表头分组路径">
        <el-input v-model="propsForm.headerPath" placeholder="多层用 / 分隔，如：管输业务/2025年（字面斜杠写 \/）" />
      </el-form-item>
      <el-row :gutter="10">
        <el-col :span="12">
          <el-form-item label="默认用途">
            <el-select v-model="propsForm.defaultPurpose" style="width:100%" @change="onPropsPurposeChange">
              <el-option value="INPUT" label="可填报 (INPUT)" />
              <el-option value="FIXED_TEXT" label="固定文本 (FIXED_TEXT)" />
              <el-option value="RESULT" label="计算结果 (RESULT)" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="计量单位">
            <el-input v-model="propsForm.unit" placeholder="如 万元 / 公里 / %" />
          </el-form-item>
        </el-col>
      </el-row>
      <el-row :gutter="10">
        <el-col :span="16">
          <el-form-item label="默认值">
            <el-input v-model="propsForm.defaultValue" placeholder="留空表示无默认值" />
          </el-form-item>
        </el-col>
        <el-col :span="8">
          <el-button size="small" @click="propsForm.defaultValue = ''">取消默认值</el-button>
        </el-col>
      </el-row>
      <el-row v-if="propsTarget.dataType === 'NUMBER'" :gutter="10">
        <el-col :span="12">
          <el-form-item label="显示格式">
            <el-select v-model="propsForm.displayFormat" style="width:100%">
              <el-option value="PLAIN" label="普通数值" />
              <el-option value="THOUSANDS" label="千分位" />
              <el-option value="PERCENT" label="百分比" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="保存/显示小数位">
            <div style="display:flex;gap:6px">
              <el-input-number v-model="propsForm.saveScale" :min="0" :max="6" controls-position="right" style="width:85px" />
              <el-input-number v-model="propsForm.displayScale" :min="0" :max="6" controls-position="right" style="width:85px" />
            </div>
          </el-form-item>
        </el-col>
        <el-col :span="12"><el-form-item label="最小值"><el-input v-model="propsForm.minValue" placeholder="不限" /></el-form-item></el-col>
        <el-col :span="12"><el-form-item label="最大值"><el-input v-model="propsForm.maxValue" placeholder="不限" /></el-form-item></el-col>
      </el-row>
      <el-row v-if="propsTarget.dataType === 'TEXT'" :gutter="10">
        <el-col :span="12"><el-form-item label="最大字符长度"><el-input-number v-model="propsForm.maxLength" :min="1" :max="2000" style="width:100%" /></el-form-item></el-col>
      </el-row>
      <el-row v-if="propsTarget.dataType === 'DATE'" :gutter="10">
        <el-col :span="12">
          <el-form-item label="日期格式">
            <el-select v-model="propsForm.dateFormat" style="width:100%">
              <el-option value="yyyy-MM-dd" label="yyyy-MM-dd" />
              <el-option value="yyyy-MM" label="yyyy-MM" />
              <el-option value="yyyy" label="yyyy" />
            </el-select>
          </el-form-item>
        </el-col>
      </el-row>
      <div v-if="propsTarget.dataType === 'ENUM' && (propsTarget.enumCode || propsTarget.dictCode)" style="margin:4px 0 12px 130px">
        <div style="font-size:12px;color:#334155;font-weight:600;margin-bottom:6px">
          绑定枚举项（{{ enumDisplayLabel(enumDictOf(propsTarget.enumCode || propsTarget.dictCode)) }} · {{ resolveCanonicalEnumCode(propsTarget.enumCode || propsTarget.dictCode) }}）：
        </div>
        <el-table :data="enumDictOf(propsTarget.enumCode || propsTarget.dictCode)?.options || []" border size="small" max-height="180">
          <el-table-column prop="value" label="值编码" width="130" />
          <el-table-column prop="label" label="显示名称" />
        </el-table>
      </div>
      <el-row :gutter="10">
        <el-col :span="12">
          <el-form-item label="默认只读">
            <el-checkbox v-model="propsForm.readonly" />
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="允许人工覆盖公式">
            <el-checkbox v-model="propsForm.formulaOverridable" @change="onPropsFormulaOverridableChange" />
          </el-form-item>
        </el-col>
      </el-row>
    </el-form>
    <template #footer>
      <el-button @click="propsVisible = false">关闭</el-button>
      <el-button v-if="!editingVer?.readOnly" type="primary" @click="saveFieldProps">应用属性</el-button>
    </template>
  </el-dialog>
  <el-dialog v-model="enumDictVisible" title="系统标准枚举字典目录" width="760px" append-to-body>
    <el-alert
      type="info"
      :closable="false"
      style="margin-bottom:10px"
      title="以下为当前系统已注册启用的标准枚举字典（来源：OOS_PC_RPT_RESOURCE / ENUM_DICT）。展开任意行即可查看全部枚举值编码与显示名称。"
    />
    <el-table :data="primaryEnums" border size="small" max-height="440" default-expand-all>
      <el-table-column type="expand" width="38">
        <template #default="{ row }">
          <div style="padding:8px 14px;background:#f8fafc">
            <el-table :data="row.options || []" border size="small">
              <el-table-column prop="value" label="枚举值编码" width="180" />
              <el-table-column prop="label" label="显示名称" />
            </el-table>
            <div v-if="enumAliasesOf(row.code).length" style="margin-top:6px;font-size:var(--rpt-text-caption);color:var(--rpt-text-secondary)">
              兼容历史简写编码：{{ enumAliasesOf(row.code).join('、') }}
            </div>
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="code" label="标准字典编码" width="210" />
      <el-table-column label="枚举名称" min-width="180">
        <template #default="{ row }">{{ cleanEnumName(row.name) }}</template>
      </el-table-column>
      <el-table-column label="枚举项数" width="100" align="center">
        <template #default="{ row }"><el-tag size="small">{{ (row.options || []).length }} 项</el-tag></template>
      </el-table-column>
    </el-table>
    <template #footer>
      <el-button type="primary" @click="enumDictVisible = false">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { buildField, isFixedField, computeDefaultReadonlyByPurpose, type Draft } from '../composables/draft'
import { reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { Field } from '../types'
import { useDesignerEnums } from '../composables/useDesignerEnums'
import { usePane, type PaneProps } from '../composables/usePane'

const props = defineProps<PaneProps>()
const emit = defineEmits<{ change: [draft: Draft] }>()
const { editingVer, currentBlock, markDirty, confirmRemoval } = usePane(props, next => emit('change', next))
const { primaryEnums, cleanEnumName, resolveCanonicalEnumCode, enumDictOf, enumDisplayLabel, enumAliasesOf } = useDesignerEnums()
// 4. 字段定义、受控改码与属性弹窗
const enumDictVisible = ref(false)

function mergedFieldType(f: Field) {
  if (f.dataType === 'ENUM' && (f.enumCode || f.dictCode)) {
    return `ENUM:${resolveCanonicalEnumCode(f.enumCode || f.dictCode)}`
  }
  return f.dataType || 'TEXT'
}
function applyMergedFieldType(f: Field, val: string) {
  if (val.startsWith('ENUM:')) {
    const code = resolveCanonicalEnumCode(val.slice(5))
    f.dataType = 'ENUM'
    f.enumCode = code
    f.dictCode = code
  } else {
    f.dataType = val
    f.enumCode = ''
    f.dictCode = ''
  }
  markDirty()
}
function onToggleReadonly(f: Field) {
  f.editable = !f.readonly
  markDirty()
}
function addField(isFixed: boolean) {
  const idx = (currentBlock.value.fields?.length || 0) + 1
  currentBlock.value.fields.push(buildField(idx, isFixed))
  markDirty()
}
async function removeField(idx: number, f: Field) {
  if (!await confirmRemoval('字段', f.fieldName || f.fieldCode)) return
  currentBlock.value.fields.splice(idx, 1)
  markDirty()
  ElMessage.info(`已删除字段 ${f.fieldName}`)
}
function moveField(fromIdx: number, toIdx: number) {
  const arr = currentBlock.value?.fields
  if (!arr || fromIdx === toIdx || toIdx < 0 || toIdx >= arr.length) return
  const [moved] = arr.splice(fromIdx, 1)
  arr.splice(toIdx, 0, moved)
  markDirty()
}

const renameVisible = ref(false)
const renameTarget = ref<Field | null>(null)
const renameNewCode = ref('')
function openRenameCode(f: Field) {
  renameTarget.value = f
  renameNewCode.value = f.fieldCode
  renameVisible.value = true
}
function confirmRenameCode() {
  const code = renameNewCode.value.trim()
  if (!/^[A-Za-z_][A-Za-z0-9_]*$/.test(code)) {
    ElMessage.warning('字段编码须以字母或下划线开头，仅含字母/数字/下划线')
    return
  }
  if (!renameTarget.value) return
  const oldCode = renameTarget.value.fieldCode
  if (oldCode !== code && currentBlock.value.fields.some((x) => x.fieldCode === code)) {
    ElMessage.warning('字段编码已存在')
    return
  }
  renameTarget.value.fieldCode = code
  const renamedFk = renameTarget.value.fieldKey
  const curBk = currentBlock.value.blockKey
  // 1. 若为维度表固定列，同步迁移 items[*].attrs 中的原属性键
  for (const it of currentBlock.value.items || []) {
    if (it.attrs && Object.prototype.hasOwnProperty.call(it.attrs, oldCode)) {
      it.attrs[code] = it.attrs[oldCode]
      if (oldCode !== code) delete it.attrs[oldCode]
    }
  }
  // 2. 联动同步取数映射与查询接口映射
  for (const p of currentBlock.value.fetchPlans || []) {
    if (Array.isArray(p.keyFields)) p.keyFields = p.keyFields.map((k: string) => (k === oldCode ? code : k))
    for (const mp of p.mappings || []) {
      if (mp.targetField === oldCode) mp.targetField = code
    }
  }
  if (currentBlock.value.queryInterface) {
    for (const pm of currentBlock.value.queryInterface.paramMappings || []) {
      if (pm.fieldCode === oldCode) pm.fieldCode = code
    }
    for (const rm of currentBlock.value.queryInterface.resultMappings || []) {
      if (rm.targetField === oldCode) rm.targetField = code
    }
  }
  // 3. 联动同步本块计算/校验规则，以及同模板其他块中引用本块(OTHER_BLOCK)的规则
  const wordRegex = new RegExp(`\\b${oldCode.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\b`, 'g')
  for (const r of currentBlock.value.rules || []) {
    if (r.target?.fieldCode === oldCode) r.target.fieldCode = code
    if (r.expression) {
      if (typeof r.expression.text === 'string' && r.expression.text) {
        r.expression.text = r.expression.text.replace(wordRegex, code)
      }
      for (const s of r.expression.sources || []) {
        if (s.fieldCode === oldCode) s.fieldCode = code
        for (const fl of s.fieldFilters || []) {
          if (fl.fieldCode === oldCode) fl.fieldCode = code
        }
      }
    }
  }
  for (const otherBlk of editingVer.value?.blocks || []) {
    if (otherBlk.blockKey === curBk) continue
    for (const r of otherBlk.rules || []) {
      for (const s of r.expression?.sources || []) {
        if (s.sourceKind === 'OTHER_BLOCK' && s.sourceBlockKey === curBk) {
          if (s.fieldCode === oldCode || (renamedFk && s.fieldKey === renamedFk)) s.fieldCode = code
          for (const fl of s.fieldFilters || []) {
            if (fl.fieldCode === oldCode) fl.fieldCode = code
          }
        }
      }
    }
  }
  // CR-004 / BUG-01: unitAggregation.fields 统一存稳定 fieldKey，修改 fieldCode 时无需替换
  renameVisible.value = false
  markDirty()
  ElMessage.success(`已改码 ${oldCode} → ${code}，并同步更新关联规则、固定属性、接口映射与汇总配置`)
}

const propsVisible = ref(false)
const propsTarget = ref<Field | null>(null)
const propsForm = reactive<Partial<Field>>({})
function openFieldProps(f: Field) {
  propsTarget.value = f
  const defaultPurpose = f.defaultPurpose || (isFixedField(f) ? 'FIXED_TEXT' : 'INPUT')
  const formulaOverridable = !!f.formulaOverridable
  Object.assign(propsForm, {
    headerPath: Array.isArray(f.headerPath) ? f.headerPath.join('/') : (f.headerPath || ''),
    defaultPurpose,
    readonly: f.readonly !== undefined ? !!f.readonly : computeDefaultReadonlyByPurpose(defaultPurpose, formulaOverridable),
    unit: f.unit || '',
    defaultValue: f.defaultValue ?? '',
    displayFormat: f.displayFormat || 'PLAIN',
    saveScale: f.saveScale ?? 2,
    displayScale: f.displayScale ?? 2,
    minValue: f.minValue ?? '',
    maxValue: f.maxValue ?? '',
    maxLength: f.maxLength ?? 200,
    dateFormat: f.dateFormat || 'yyyy-MM-dd',
    formulaOverridable
  })
  propsVisible.value = true
}
function onPropsPurposeChange(purpose: string) {
  propsForm.readonly = computeDefaultReadonlyByPurpose(purpose, !!propsForm.formulaOverridable)
}
function onPropsFormulaOverridableChange(val: boolean | string | number) {
  if (propsForm.defaultPurpose === 'RESULT') {
    propsForm.readonly = !val
  }
}
function saveFieldProps() {
  if (!propsTarget.value) return
  Object.assign(propsTarget.value, {
    headerPath: propsForm.headerPath,
    defaultPurpose: propsForm.defaultPurpose,
    readonly: !!propsForm.readonly,
    editable: !propsForm.readonly,
    unit: propsForm.unit,
    defaultValue: propsForm.defaultValue === '' ? null : propsForm.defaultValue,
    displayFormat: propsForm.displayFormat,
    saveScale: propsForm.saveScale,
    displayScale: propsForm.displayScale,
    minValue: propsForm.minValue === '' ? null : propsForm.minValue,
    maxValue: propsForm.maxValue === '' ? null : propsForm.maxValue,
    maxLength: propsForm.maxLength,
    dateFormat: propsForm.dateFormat,
    formulaOverridable: propsForm.formulaOverridable
  })
  propsVisible.value = false
  markDirty()
}
</script>
<style scoped src="./pane.css"></style>
