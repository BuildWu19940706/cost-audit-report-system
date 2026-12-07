<template>
  <el-table-column
    v-if="node.children && node.children.length"
    :label="node.label"
    align="center"
  >
    <HeaderColumnNode
      v-for="child in node.children"
      :key="child.key"
      :node="child"
      :editable="editable"
      :issue-map="issueMap"
      @cell-change="(p: any) => emit('cell-change', p)"
    />
  </el-table-column>

  <el-table-column
    v-else-if="node.field"
    :label="leafLabel(node.field)"
    :min-width="colWidth(node.field)"
    :align="node.field.dataType === 'NUMBER' ? 'right' : 'left'"
    :fixed="isFixedCol(node.field) ? 'left' : false"
  >
    <template #header>
      <span>{{ node.field.fieldName }}</span>
      <span v-if="node.field.required" style="color:#ef4444;margin-left:2px">*</span>
      <span v-if="node.field.unit" style="color:#94a3b8;font-size:11px;margin-left:3px">({{ node.field.unit }})</span>
    </template>
    <template #default="{ row }">
      <div
        class="dyn-cell"
        :class="cellClass(row, node.field)"
        :title="cellIssue(row, node.field) || ''"
        @keydown.capture="onEditorKey($event, row, node.field)"
      >
        <!-- 维度表固定项目列 -->
        <template v-if="node.field.role === 'ITEM_CODE'">
          <span class="mono-text">{{ row.itemCode }}</span>
        </template>
        <template v-else-if="node.field.role === 'ITEM_NAME'">
          <span style="font-weight:500">{{ row.itemName }}</span>
        </template>
        <template v-else-if="node.field.role === 'FIXED_ITEM' || node.field.fixedItem">
          <span>{{ fixedAttrVal(row, node.field) }}</span>
        </template>

        <!-- 只读或非编辑状态：格式化展示 -->
        <template v-else-if="!editable || policyOf(row, node.field).readonly">
          <span :class="{ 'num-text': policyOf(row, node.field).dataType === 'NUMBER' && policyOf(row, node.field).kind !== 'FIXED_TEXT' }">
            {{ displayOf(row, node.field) }}
          </span>
        </template>

        <div
          v-else-if="activeCellKey !== cellKey(row, node.field)"
          class="cell-display-trigger"
          :class="{ 'num-text': policyOf(row, node.field).dataType === 'NUMBER' }"
          :aria-label="node.field.fieldName"
          tabindex="0"
          @click="activateCell(row, node.field)"
          @focus="activateCell(row, node.field)"
        >{{ displayOf(row, node.field) }}</div>

        <!-- 仅在激活当前单元格时挂载输入控件 -->
        <template v-else>
          <el-select
            v-if="policyOf(row, node.field).dataType === 'BOOLEAN'"
            ref="editor"
            @blur="finishEdit(row, node.field)"
            :model-value="normalizeBool(row.values?.[node.field.fieldCode])"
            size="small"
            clearable
            placeholder="请选择"
            style="width:100%"
            @update:model-value="(v: any) => onUpdate(row, node.field, v)"
          >
            <el-option label="是" value="true" />
            <el-option label="否" value="false" />
          </el-select>

          <el-select
            v-else-if="policyOf(row, node.field).dataType === 'ENUM' || policyOf(row, node.field).enumCode"
            ref="editor"
            @blur="finishEdit(row, node.field)"
            :model-value="row.values?.[node.field.fieldCode] ?? ''"
            size="small"
            clearable
            filterable
            placeholder="请选择"
            style="width:100%"
            @update:model-value="(v: any) => onUpdate(row, node.field, v)"
          >
            <el-option
              v-for="opt in enumOptionsOf(policyOf(row, node.field).enumCode)"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>

          <el-date-picker
            v-else-if="policyOf(row, node.field).dataType === 'DATE'"
            ref="editor"
            @blur="finishEdit(row, node.field)"
            :model-value="row.values?.[node.field.fieldCode] ?? ''"
            :type="datePickerType(policyOf(row, node.field).dateFormat)"
            :value-format="dateValueFormat(policyOf(row, node.field).dateFormat)"
            size="small"
            placeholder="选择日期"
            style="width:100%"
            @update:model-value="(v: any) => onUpdate(row, node.field, v ?? '')"
          />

          <el-input
            v-else
            ref="editor"
            @blur="finishEdit(row, node.field)"
            :model-value="row.values?.[node.field.fieldCode] ?? ''"
            size="small"
            :maxlength="policyOf(row, node.field).maxLength || undefined"
            :input-style="policyOf(row, node.field).dataType === 'NUMBER' ? { textAlign: 'right', fontVariantNumeric: 'tabular-nums' } : {}"
            :placeholder="inputPlaceholder(policyOf(row, node.field))"
            @update:model-value="(v: any) => onUpdate(row, node.field, v)"
          >
            <template v-if="policyOf(row, node.field).displayFormat === 'PERCENT'" #suffix>
              <span style="font-size:11px;color:#94a3b8">小数</span>
            </template>
          </el-input>
        </template>
      </div>
    </template>
  </el-table-column>
</template>

<script setup lang="ts">
import { inject, nextTick, ref } from 'vue'
import { reportTableKey, formatCellDisplay, type HeaderNode } from '../utils/headerTree'

defineOptions({ name: 'HeaderColumnNode' })

const props = defineProps<{
  node: HeaderNode
  editable: boolean
  issueMap?: Record<string, string>
}>()

const emit = defineEmits(['cell-change'])

function leafLabel(f: any) {
  return f.fieldName || f.fieldCode
}

function isFixedCol(f: any) {
  return f.role === 'ITEM_CODE' || f.role === 'ITEM_NAME'
}

function colWidth(f: any) {
  if (f.role === 'ITEM_CODE') return 110
  if (f.role === 'ITEM_NAME') return 220
  if (f.dataType === 'DATE') return 145
  return 135
}

const { itemMap, enumMap, getCellPolicy: policyOf, cellKey, activeCellKey, setActiveCell } = inject(reportTableKey)!
const editor = ref<{ focus: () => void }>()
let restoringFocus = false

async function activateCell(row: any, field: any) {
  if (restoringFocus) return
  const key = cellKey(row, field)
  setActiveCell(key)
  await nextTick()
  if (activeCellKey.value === key) editor.value?.focus()
}

function finishEdit(row: any, field: any) {
  if (activeCellKey.value === cellKey(row, field)) setActiveCell('')
}

async function onEditorKey(event: KeyboardEvent, row: any, field: any) {
  if (event.isComposing || (event.key !== 'Enter' && event.key !== 'Escape')) return
  const key = cellKey(row, field)
  if (activeCellKey.value !== key) return
  const container = event.currentTarget as HTMLElement
  // 等选择器处理回车选项和日期提交后，再卸载控件并恢复键盘焦点。
  await nextTick()
  if (activeCellKey.value !== key) return
  setActiveCell('')
  await nextTick()
  if (activeCellKey.value || !container.isConnected) return
  restoringFocus = true
  container.querySelector<HTMLElement>('.cell-display-trigger')?.focus()
  restoringFocus = false
}

function displayOf(row: any, field: any) {
  const pol = policyOf(row, field)
  let val = row.values?.[field.fieldCode] ?? row[field.fieldCode]
  if ((val === null || val === undefined || val === '') && pol.kind === 'FIXED_TEXT'
      && pol.defaultValue !== null && pol.defaultValue !== undefined && pol.defaultValue !== '') {
    val = pol.defaultValue
  }
  return formatCellDisplay(val, pol, [], enumMap.value)
}

function fixedAttrVal(row: any, field: any) {
  const item = itemMap.value.get(row.itemKey) ?? itemMap.value.get(row.itemCode)
  return item?.attrs?.[field.fieldCode] ?? row.values?.[field.fieldCode] ?? ''
}

function normalizeBool(v: any) {
  if (v === true || v === 'true' || v === 1 || v === '1' || v === '是') return 'true'
  if (v === false || v === 'false' || v === 0 || v === '0' || v === '否') return 'false'
  return ''
}

function enumOptionsOf(code: string) {
  return enumMap.value.get(code)?.options || []
}

function datePickerType(fmt: string) {
  if (fmt === 'yyyy') return 'year'
  if (fmt === 'yyyy-MM') return 'month'
  return 'date'
}

function dateValueFormat(fmt: string) {
  if (fmt === 'yyyy') return 'YYYY'
  if (fmt === 'yyyy-MM') return 'YYYY-MM'
  return 'YYYY-MM-DD'
}

function inputPlaceholder(policy: any) {
  if (policy.displayFormat === 'PERCENT') return '如 0.125'
  if (policy.dataType === 'NUMBER') return '请输入数值'
  return ''
}

function cellIssue(row: any, field: any): string {
  if (!props.issueMap) return ''
  const rk = row.itemKey || row.recordKey || ''
  return (
    props.issueMap[`${rk}::${field.fieldKey}`] ||
    props.issueMap[`${rk}::${field.fieldCode}`] ||
    props.issueMap[`*::${field.fieldKey}`] ||
    ''
  )
}

function cellClass(row: any, field: any) {
  const pol = policyOf(row, field)
  const hasErr = !!cellIssue(row, field)
  return {
    'cell-error': hasErr,
    'cell-fixed': pol.kind === 'FIXED_TEXT' || ['ITEM_CODE', 'ITEM_NAME', 'FIXED_ITEM'].includes(field.role),
    'cell-calc': pol.kind === 'RESULT',
    'cell-input': props.editable && !pol.readonly && pol.kind === 'INPUT'
  }
}

function onUpdate(row: any, field: any, val: any) {
  if (!row.values) row.values = {}
  row.values[field.fieldCode] = val
  emit('cell-change', { row, field, value: val })
}
</script>

<style scoped>
.dyn-cell {
  min-height: 26px;
  display: flex;
  align-items: center;
  width: 100%;
  border-radius: 3px;
  padding: 1px 2px;
}
.cell-display-trigger {
  width: 100%;
  min-height: 24px;
  line-height: 24px;
  cursor: text;
}
.cell-display-trigger:empty {
  background: rgba(56, 189, 248, 0.08);
}
.cell-fixed {
  color: #334155;
}
.cell-input {
  background: rgba(56, 189, 248, 0.08);
}
.cell-calc {
  background: rgba(245, 158, 11, 0.08);
}
.cell-error {
  outline: 2px solid #ef4444;
  background: #fef2f2 !important;
}
.mono-text {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  color: #475569;
}
.num-text {
  width: 100%;
  text-align: right;
  font-variant-numeric: tabular-nums;
}
</style>
