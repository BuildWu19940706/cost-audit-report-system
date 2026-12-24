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
      <span>{{ node.field.fieldName || node.field.fieldCode }}</span>
      <span v-if="node.field.required" class="header-required" aria-hidden="true">*</span>
      <span v-if="node.field.unit" class="header-unit">({{ node.field.unit }})</span>
    </template>

    <template #default="{ row }">
      <div
        class="dyn-cell"
        :class="cellClass(row, node.field)"
        :data-cell-id="ctx.issueCellDomId(row, node.field)"
        :title="cellTitle(row, node.field)"
        :aria-readonly="isReadonlyCell(row, node.field) ? 'true' : undefined"
      >
        <!-- 维度表固定项目列 -->
        <template v-if="node.field.role === 'ITEM_CODE'">
          <span class="mono-text cell-ellipsis" :tabindex="row.itemCode ? 0 : undefined">{{ row.itemCode }}</span>
        </template>
        <template v-else-if="node.field.role === 'ITEM_NAME'">
          <span class="item-name-text cell-ellipsis" :tabindex="row.itemName ? 0 : undefined">{{ row.itemName }}</span>
        </template>
        <template v-else-if="node.field.role === 'FIXED_ITEM' || node.field.fixedItem">
          <span class="cell-ellipsis" :tabindex="fixedAttrVal(row, node.field) ? 0 : undefined">{{ fixedAttrVal(row, node.field) }}</span>
        </template>

        <!-- 只读或非编辑状态：高精度纯字符串格式化展示 -->
        <template v-else-if="isReadonlyCell(row, node.field)">
          <span
            class="cell-ellipsis"
            :class="{
              'num-text':
                ctx.getCellPolicy(row, node.field).dataType === 'NUMBER' &&
                ctx.getCellPolicy(row, node.field).kind !== 'FIXED_TEXT'
            }"
            :tabindex="displayOf(row, node.field) ? 0 : undefined"
          >
            {{ displayOf(row, node.field) }}
          </span>
        </template>

        <!-- 非激活态可编辑展示触发器（支持键盘方向键导航与 Enter/Space 激活） -->
        <button
          v-else-if="ctx.activeCellKey.value !== ctx.cellKey(row, node.field)"
          type="button"
          class="cell-display-trigger"
          :class="{ 'num-text': ctx.getCellPolicy(row, node.field).dataType === 'NUMBER' }"
          :aria-label="cellAriaLabel(row, node.field)"
          :aria-invalid="cellIssue(row, node.field) ? 'true' : undefined"
          @click="activateCell(row, node.field)"
          @focus="activateCell(row, node.field)"
          @keydown="onTriggerKeydown($event, row, node.field)"
          @paste="onPaste($event, row, node.field)"
        >
          {{ displayOf(row, node.field) }}
        </button>

        <!-- 激活态按需挂载受控单格输入组件（零 props 原地突变） -->
        <CellEditor
          v-else
          ref="editorRef"
          :model-value="rawValueOf(row, node.field)"
          :policy="ctx.getCellPolicy(row, node.field)"
          :enum-options="enumOptionsOf(ctx.getCellPolicy(row, node.field).enumCode)"
          :label="cellAriaLabel(row, node.field)"
          :invalid="Boolean(cellIssue(row, node.field))"
          @patch="(val) => ctx.emitCellPatch(row, node.field!, val)"
          @navigate="(dir) => onEditorNavigate(row, node.field!, dir)"
          @cancel="() => onEditorCancel(row, node.field!)"
          @finish="() => finishEdit(row, node.field!)"
          @paste-text="(text, evt) => onEditorPasteText(row, node.field!, text, evt)"
        />
      </div>
    </template>
  </el-table-column>
</template>

<script setup lang="ts">
import { inject, nextTick, ref, watch } from 'vue'
import type { EnumOption } from '../types/index.ts'
import { formatCellDisplay, getRowCellRawValue, isFixedColumn } from './cellPolicy.ts'
import { reportGridContextKey } from './context.ts'
import CellEditor from './CellEditor.vue'
import type {
  GridCellDirection,
  GridCellValue,
  GridColumn,
  GridRow,
  HeaderTreeNode
} from './types.ts'

defineOptions({ name: 'HeaderColumnNode' })

const props = defineProps<{
  node: HeaderTreeNode
  editable: boolean
  issueMap?: Readonly<Record<string, string>>
}>()

const injectedCtx = inject(reportGridContextKey)
if (!injectedCtx) {
  throw new Error('HeaderColumnNode 必须在 ReportGrid 容器内部渲染')
}
const ctx = injectedCtx

interface CellEditorHandle {
  focus: () => void
}

const editorRef = ref<CellEditorHandle | null>(null)
watch(
  editorRef,
  (mounted) => {
    mounted?.focus()
  },
  { flush: 'post' }
)

// 防重入锁：退出编辑并把焦点安全归还 .cell-display-trigger 时，避免触发 @focus 立刻再次激活编辑器
let restoringFocus = false

function leafLabel(field: GridColumn): string {
  return field.fieldName || field.fieldCode
}

function isFixedCol(field: GridColumn): boolean {
  return field.role === 'ITEM_CODE' || field.role === 'ITEM_NAME'
}

function colWidth(field: GridColumn): number {
  if (typeof field.minWidth === 'number' && field.minWidth > 0) return field.minWidth
  if (typeof field.width === 'number' && field.width > 0) return field.width
  if (field.role === 'ITEM_CODE') return 110
  if (field.role === 'ITEM_NAME') return 220
  if (field.dataType === 'DATE') return 145
  return 135
}

function isReadonlyCell(row: GridRow, field: GridColumn): boolean {
  return !ctx.canEditRow(row) || isFixedColumn(field) || ctx.getCellPolicy(row, field).readonly
}

function activateCell(row: GridRow, field: GridColumn) {
  if (!restoringFocus) {
    ctx.setActiveCell(ctx.cellKey(row, field))
  }
}

function finishEdit(row: GridRow, field: GridColumn) {
  if (ctx.activeCellKey.value === ctx.cellKey(row, field)) {
    ctx.setActiveCell('')
  }
}

async function restoreTriggerFocus(row: GridRow, field: GridColumn) {
  const domId = ctx.issueCellDomId(row, field)
  ctx.setActiveCell('')
  await nextTick()
  if (ctx.activeCellKey.value) return
  const cellEl = document.querySelector(`[data-cell-id="${CSS.escape(domId)}"]`)
  const trigger = cellEl?.querySelector<HTMLElement>('.cell-display-trigger')
  if (!trigger || !trigger.isConnected) return
  restoringFocus = true
  trigger.focus()
  restoringFocus = false
}

function onEditorNavigate(row: GridRow, field: GridColumn, direction: GridCellDirection) {
  const moved = ctx.moveToAdjacentCell(row, field, direction)
  if (!moved) {
    void restoreTriggerFocus(row, field)
  }
}

function onEditorCancel(row: GridRow, field: GridColumn) {
  void restoreTriggerFocus(row, field)
}

function onTriggerKeydown(event: KeyboardEvent, row: GridRow, field: GridColumn) {
  if (event.isComposing || event.keyCode === 229) return

  if (event.key === 'Enter' || event.key === ' ' || event.key === 'F2') {
    event.preventDefault()
    activateCell(row, field)
    return
  }

  let direction: GridCellDirection | null = null
  if (event.key === 'Tab') direction = event.shiftKey ? 'prev' : 'next'
  else if (event.key === 'ArrowRight') direction = 'next'
  else if (event.key === 'ArrowLeft') direction = 'prev'
  else if (event.key === 'ArrowDown') direction = 'down'
  else if (event.key === 'ArrowUp') direction = 'up'

  if (direction && ctx.moveToAdjacentCell(row, field, direction)) {
    event.preventDefault()
  }
}

function onPaste(event: ClipboardEvent, row: GridRow, field: GridColumn) {
  const text = event.clipboardData?.getData('text/plain')
  if (text && ctx.pasteMatrix(row, field, text)) {
    event.preventDefault()
  }
}

function onEditorPasteText(
  row: GridRow,
  field: GridColumn,
  text: string,
  event: ClipboardEvent
) {
  if (ctx.pasteMatrix(row, field, text)) {
    event.preventDefault()
  }
}

function rawValueOf(row: GridRow, field: GridColumn): GridCellValue {
  return getRowCellRawValue(row, field)
}

function fixedAttrVal(row: GridRow, field: GridColumn): string {
  const item =
    (row.itemKey ? ctx.itemMap.value.get(row.itemKey) : undefined) ??
    (row.itemCode ? ctx.itemMap.value.get(row.itemCode) : undefined)
  const val = item?.attrs?.[field.fieldCode] ?? row.values?.[field.fieldCode] ?? ''
  return val === null || val === undefined ? '' : String(val)
}

function displayOf(row: GridRow, field: GridColumn): string {
  const policy = ctx.getCellPolicy(row, field)
  let val = getRowCellRawValue(row, field)
  if (
    (val === null || val === undefined || val === '') &&
    policy.kind === 'FIXED_TEXT' &&
    policy.defaultValue !== null &&
    policy.defaultValue !== undefined &&
    policy.defaultValue !== ''
  ) {
    val = policy.defaultValue
  }
  return formatCellDisplay(val, policy, [], ctx.enumMap.value)
}

function enumOptionsOf(code: string): readonly EnumOption[] {
  if (!code) return []
  return ctx.enumMap.value.get(code)?.options ?? []
}

function cellIssue(row: GridRow, field: GridColumn): string {
  if (!props.issueMap) return ''
  const rk = row.rowKey || row.itemKey || row.recordKey || ''
  const fk = field.fieldKey || field.fieldCode
  return (
    props.issueMap[`${rk}::${fk}`] ||
    props.issueMap[`${rk}::${field.fieldCode}`] ||
    props.issueMap[`*::${fk}`] ||
    props.issueMap[`*::${field.fieldCode}`] ||
    ''
  )
}

function cellAriaLabel(row: GridRow, field: GridColumn): string {
  const colName = field.fieldName || field.fieldCode
  const rowLabel = row.itemName || row.itemCode || row.recordKey || ''
  const issue = cellIssue(row, field)
  const base = rowLabel ? `${rowLabel} - ${colName}` : colName
  return issue ? `${base}（校验提示：${issue}）` : base
}

const VALUE_SOURCES: Readonly<Record<string, { className: string; label: string }>> = {
  CALCULATED: { className: 'state-calculated', label: '公式计算' },
  MANUAL_OVERRIDE: { className: 'state-override', label: '人工覆盖公式' },
  FETCHED: { className: 'state-fetched', label: '外部接口取数' },
  AGGREGATED: { className: 'state-aggregated', label: '跨单位汇总' }
}

function cellTitle(row: GridRow, field: GridColumn): string {
  const parts: string[] = []
  const issue = cellIssue(row, field)
  if (issue) parts.push(issue)
  const stateKey = row.valueStates?.[field.fieldCode]
  const source = stateKey ? VALUE_SOURCES[stateKey] : undefined
  if (source) parts.push(`来源：${source.label}`)
  const text =
    field.role === 'ITEM_CODE'
      ? String(row.itemCode ?? '')
      : field.role === 'ITEM_NAME'
        ? String(row.itemName ?? '')
        : field.role === 'FIXED_ITEM' || field.fixedItem
          ? fixedAttrVal(row, field)
          : displayOf(row, field)
  if (text) parts.push(text)
  return parts.join('\n')
}

function cellClass(row: GridRow, field: GridColumn) {
  const policy = ctx.getCellPolicy(row, field)
  const hasErr = Boolean(cellIssue(row, field))
  const stateKey = row.valueStates?.[field.fieldCode]
  return [
    stateKey ? VALUE_SOURCES[stateKey]?.className : undefined,
    {
      'cell-flash-highlight':
        Boolean(ctx.flashingCellKey.value) && ctx.flashingCellKey.value === ctx.cellKey(row, field),
      'cell-error': hasErr,
      'cell-fixed': policy.kind === 'FIXED_TEXT' || isFixedColumn(field),
      'cell-calc': policy.kind === 'RESULT',
      'cell-input': ctx.canEditRow(row) && !policy.readonly && policy.kind === 'INPUT'
    }
  ]
}
</script>

<style scoped>
.header-required {
  color: var(--rpt-status-exceed-text);
  margin-left: 2px;
}
.header-unit {
  color: var(--rpt-text-muted);
  font-size: var(--rpt-text-caption);
  font-weight: 400;
  margin-left: 3px;
}
.dyn-cell {
  position: relative;
  min-height: 26px;
  display: flex;
  align-items: center;
  width: 100%;
  border-radius: 3px;
  padding: 1px 2px;
}
.state-calculated {
  --corner-color: var(--rpt-source-calculated);
}
.state-override {
  --corner-color: var(--rpt-source-override);
}
.state-fetched {
  --corner-color: var(--rpt-source-fetched);
}
.state-aggregated {
  --corner-color: var(--rpt-source-aggregated);
}
.dyn-cell:is(.state-calculated, .state-override, .state-fetched, .state-aggregated)::after {
  content: '';
  position: absolute;
  top: 0;
  right: 0;
  border-top: 6px solid var(--corner-color);
  border-left: 6px solid transparent;
  pointer-events: none;
}
.cell-flash-highlight {
  box-shadow: inset 0 0 0 2px var(--rpt-focus-ring);
}
@media (prefers-reduced-motion: no-preference) {
  .cell-flash-highlight {
    animation: cell-flash 0.8s ease-in-out infinite alternate;
  }
}
@keyframes cell-flash {
  from {
    box-shadow: inset 0 0 0 2px var(--rpt-focus-ring);
  }
  to {
    box-shadow: inset 0 0 0 3px var(--rpt-accent);
  }
}
.cell-display-trigger {
  appearance: none;
  border: none;
  background: transparent;
  font: inherit;
  color: inherit;
  text-align: left;
  display: flex;
  align-items: center;
  width: 100%;
  min-height: 24px;
  line-height: var(--rpt-leading-body);
  padding: 0 4px;
  border-radius: 2px;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  cursor: text;
}
.cell-display-trigger:focus-visible {
  outline: 2px solid var(--rpt-focus-ring, #1d4ed8);
  outline-offset: -2px;
}
.cell-display-trigger:empty {
  background: var(--rpt-cell-editable-bg);
}
.cell-fixed {
  color: var(--rpt-text-body);
}
.cell-input {
  background: var(--rpt-cell-editable-bg);
}
.cell-calc {
  background: var(--rpt-cell-calc-bg);
}
.cell-error {
  outline: 2px solid var(--rpt-cell-error-border);
  background: var(--rpt-cell-error-bg) !important;
}
.mono-text {
  font-family: var(--rpt-font-mono);
  font-variant-numeric: tabular-nums;
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-secondary);
}
.num-text {
  width: 100%;
  justify-content: flex-end;
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.item-name-text {
  font-weight: 500;
}
.cell-ellipsis {
  display: block;
  flex: 1 1 auto;
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cell-ellipsis:focus-visible {
  outline: 2px solid var(--rpt-focus-ring, #1d4ed8);
  outline-offset: -2px;
  white-space: normal;
  overflow: visible;
  overflow-wrap: break-word;
  border-radius: 2px;
}
</style>
