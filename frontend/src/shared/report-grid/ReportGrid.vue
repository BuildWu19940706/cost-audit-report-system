<template>
  <div
    ref="tableRoot"
    class="dyn-report-wrap"
    role="region"
    :aria-label="resolvedAriaLabel"
  >
    <div
      v-if="showHeaderMeta && (block?.reportInfo?.title || block?.reportInfo?.unitInfo)"
      class="report-meta-bar"
    >
      <strong class="report-title">{{ block?.reportInfo?.title || block?.blockName }}</strong>
      <span class="report-unit">{{ block?.reportInfo?.unitInfo || '' }}</span>
    </div>

    <el-table
      :data="tableRows"
      border
      stripe
      size="small"
      :max-height="maxHeight"
      @selection-change="onSelectionChange"
    >
      <el-table-column v-if="selectable" type="selection" :selectable="selectableRow" width="44" fixed="left" />
      <el-table-column
        v-if="showRowNo"
        label="序号"
        width="64"
        align="center"
        fixed="left"
      >
        <template #default="{ $index }">
          {{ rowNoStart + $index }}
        </template>
      </el-table-column>
      <el-table-column
        v-if="showOrgColumn"
        prop="sourceCompName"
        label="填报单位"
        width="145"
        fixed="left"
      />

      <HeaderColumnNode
        v-for="node in headerTree"
        :key="node.key"
        :node="node"
        :editable="editable"
        :issue-map="issueMap"
      />

      <el-table-column
        v-if="(showRowDelete && editable) || rows.some(row => row.sourceWritable === false)"
        label="操作"
        width="72"
        align="center"
        fixed="right"
      >
        <template #default="{ $index, row }">
          <el-button
            v-if="showRowDelete && canEditRow(row)"
            link
            type="danger"
            size="small"
            :aria-label="`删除第 ${$index + 1} 行`"
            @click="emit('delete-row', { index: $index, row })"
          >
            删除
          </el-button>
          <span v-else-if="row.sourceWritable === false" class="rpt-muted">只读</span>
          <span v-else class="rpt-muted">-</span>
        </template>
      </el-table-column>
    </el-table>

    <div v-if="showHeaderMeta && block?.reportInfo?.instructions" class="report-instructions">
      <span class="instructions-label">填报说明：</span>
      <span class="instructions-text">{{ block.reportInfo.instructions }}</span>
    </div>

    <!-- 屏幕阅读器礼貌状态播报区（始终挂载，避免动态插入漏读） -->
    <div class="sr-only" role="status" aria-live="polite" aria-atomic="true">
      {{ liveAnnouncement }}
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, provide, ref, toRaw, watch, watchEffect } from 'vue'
import type { EnumDict } from '../types/index.ts'
import {
  buildBlockItemMap,
  buildEnumLookupMap,
  canEditCellByPolicy,
  resolveCellPolicy,
  resolveRowKey
} from './cellPolicy.ts'
import { reportGridContextKey } from './context.ts'
import { buildHeaderTree, collectLeafFields } from './headerTree.ts'
import HeaderColumnNode from './HeaderColumnNode.vue'
import { buildBulkPastePatches, buildCellPatch } from './reportGridPatch.ts'
import type {
  BulkPatchPayload,
  CellPatch,
  CellPolicy,
  GridBlockSchema,
  GridCellDirection,
  GridCellValue,
  GridColumn,
  GridRow,
  GridRowDeletePayload,
  GridValidationHighlight
} from './types.ts'

defineOptions({ name: 'ReportGrid' })

const props = withDefaults(
  defineProps<{
    block: GridBlockSchema | null | undefined
    rows: readonly GridRow[]
    editable?: boolean
    rowEditable?: (row: GridRow) => boolean
    enums?: readonly EnumDict[]
    issueMap?: Readonly<Record<string, string>>
    highlight?: GridValidationHighlight | null
    selectable?: boolean
    showRowNo?: boolean
    rowNoStart?: number
    showOrgColumn?: boolean
    showRowDelete?: boolean
    showHeaderMeta?: boolean
    maxHeight?: number | string
    ariaLabel?: string
  }>(),
  {
    editable: false,
    rowEditable: undefined,
    enums: () => [],
    issueMap: undefined,
    highlight: null,
    selectable: false,
    showRowNo: false,
    rowNoStart: 1,
    showOrgColumn: false,
    showRowDelete: false,
    showHeaderMeta: true,
    maxHeight: 500,
    ariaLabel: ''
  }
)

const emit = defineEmits<{
  'cell-patch': [patch: CellPatch]
  'bulk-patch': [patches: CellPatch[]]
  'paste-outcome': [payload: BulkPatchPayload]
  'delete-row': [payload: GridRowDeletePayload]
  'selection-change': [rows: GridRow[]]
}>()

const tableRows = computed<GridRow[]>(() => [...props.rows])
const resolvedAriaLabel = computed(
  () => props.ariaLabel || props.block?.reportInfo?.title || props.block?.blockName || '动态填报表格'
)

function selectableRow(row: GridRow): boolean {
  return row.sourceWritable !== false
}

function canEditRow(row: GridRow): boolean {
  return props.editable && (!props.rowEditable || props.rowEditable(row))
}

const fields = computed<GridColumn[]>(() =>
  (props.block?.fields ?? []).filter((f) => f.visible !== false)
)
const headerTree = computed(() => buildHeaderTree(fields.value))
const leafFields = computed(() => collectLeafFields(headerTree.value))
const rowPositions = computed(() => new Map(props.rows.map((row, idx) => [toRaw(row), idx])))
const fieldPositions = computed(
  () => new Map(leafFields.value.map((field, idx) => [field.fieldKey || field.fieldCode, idx]))
)
const itemMap = computed(() => buildBlockItemMap(props.block))
const enumMap = computed(() => buildEnumLookupMap(props.enums))

// 使用稳定业务/兜底行键（与 reportGridPatch#resolveRowKey 同源），父组件不可变替换行对象后编辑焦点不失活
function stableRowKey(row: GridRow, explicitIndex?: number): string {
  const idx = explicitIndex ?? rowPositions.value.get(toRaw(row)) ?? -1
  return resolveRowKey(row, idx)
}

function cellKey(row: GridRow, field: GridColumn, explicitIndex?: number): string {
  return `${stableRowKey(row, explicitIndex)}::${field.fieldKey || field.fieldCode}`
}

// 无固定项目（items）的明细表各行共享相同列策略，按列缓存将策略计算降至 O(列)
const cacheByColumn = computed(
  () => props.block?.tableType !== 'DIMENSION' && !(props.block?.items && props.block.items.length)
)

function policyCacheKey(row: GridRow | null, field: GridColumn): string {
  return cacheByColumn.value
    ? String(field.fieldKey || field.fieldCode)
    : cellKey(row as GridRow, field)
}

const policyCache = computed<Map<string, CellPolicy>>(() => {
  const policies = new Map<string, CellPolicy>()
  if (cacheByColumn.value) {
    for (const field of fields.value) {
      policies.set(
        policyCacheKey(null, field),
        resolveCellPolicy(props.block, null, field, itemMap.value)
      )
    }
    return policies
  }
  for (let rowIndex = 0; rowIndex < props.rows.length; rowIndex++) {
    const row = props.rows[rowIndex]
    for (const field of fields.value) {
      policies.set(
        cellKey(row, field, rowIndex),
        resolveCellPolicy(props.block, row, field, itemMap.value)
      )
    }
  }
  return policies
})

function getCellPolicy(row: GridRow, field: GridColumn): CellPolicy {
  return (
    policyCache.value.get(policyCacheKey(row, field)) ??
    resolveCellPolicy(props.block, row, field, itemMap.value)
  )
}

function canEditCell(row: GridRow, field: GridColumn): boolean {
  return canEditCellByPolicy({
    editable: props.editable,
    rowEditable: props.rowEditable,
    row,
    field,
    policy: getCellPolicy(row, field)
  })
}

const activeCellKey = ref('')
function setActiveCell(key: string) {
  activeCellKey.value = key
}

watch([() => props.block, () => props.editable, () => props.rowEditable], () => setActiveCell(''))

// 筛选、翻页或删除行导致激活格离开当前视图时，自动失活编辑器（按稳定行键匹配，不受不可变克隆行对象影响）
watchEffect(() => {
  const key = activeCellKey.value
  if (!key) return
  if (cacheByColumn.value) {
    const separator = key.indexOf('::')
    const rowId = key.slice(0, separator)
    const colKey = key.slice(separator + 2)
    if (
      policyCache.value.has(colKey) &&
      props.rows.some((row, idx) => resolveRowKey(row, idx) === rowId)
    ) {
      return
    }
  } else if (policyCache.value.has(key)) {
    return
  }
  setActiveCell('')
})

/**
 * 纯受控单格补丁派发：绝不原地写入 props.rows，经 buildCellPatch 守卫后向外 emit('cell-patch')。
 */
function emitCellPatch(row: GridRow, field: GridColumn, value: GridCellValue) {
  const rowIndex = rowPositions.value.get(toRaw(row))
  if (rowIndex === undefined) return
  const patch = buildCellPatch({
    block: props.block,
    row,
    rowIndex,
    field,
    value,
    editable: props.editable,
    rowEditable: props.rowEditable,
    itemMap: itemMap.value,
    policy: getCellPolicy(row, field)
  })
  if (patch) {
    emit('cell-patch', patch)
  }
}

/**
 * 网格方向键导航：按步长（1 / -1 / width / -width）跳过只读与固定列，激活首个可达可编辑格。
 */
function moveToAdjacentCell(
  row: GridRow,
  field: GridColumn,
  direction: GridCellDirection
): boolean {
  const r = rowPositions.value.get(toRaw(row))
  const c = fieldPositions.value.get(field.fieldKey || field.fieldCode)
  if (!props.editable || r === undefined || c === undefined) return false

  const width = leafFields.value.length
  if (width === 0) return false
  const stepMap: Record<GridCellDirection, number> = {
    next: 1,
    prev: -1,
    down: width,
    up: -width
  }
  const step = stepMap[direction]
  const size = props.rows.length * width
  for (let i = r * width + c + step; i >= 0 && i < size; i += step) {
    const targetRow = props.rows[Math.floor(i / width)]
    const targetField = leafFields.value[i % width]
    if (canEditCell(targetRow, targetField)) {
      setActiveCell(cellKey(targetRow, targetField))
      return true
    }
  }
  return false
}

const liveAnnouncement = ref('')

/**
 * 纯受控 TSV 矩阵粘贴：经 buildBulkPastePatches 跳过只读格且零原地突变，一次性派发 bulk-patch。
 */
function pasteMatrix(startRow: GridRow, startField: GridColumn, text: string): boolean {
  const startRowIndex = rowPositions.value.get(toRaw(startRow))
  const startColIndex = fieldPositions.value.get(startField.fieldKey || startField.fieldCode)
  if (!props.editable || startRowIndex === undefined || startColIndex === undefined) return false

  const outcome = buildBulkPastePatches({
    block: props.block,
    rows: props.rows,
    leafFields: leafFields.value,
    startRowIndex,
    startColIndex,
    clipboardText: text,
    editable: props.editable,
    rowEditable: props.rowEditable,
    itemMap: itemMap.value,
    getPolicy: getCellPolicy
  })
  if (!outcome.handled) return false

  const patches = [...outcome.patches]
  emit('bulk-patch', patches)
  emit('paste-outcome', {
    patches,
    updatedCount: outcome.updatedCount,
    skippedReadonlyCount: outcome.skippedReadonlyCount,
    skippedOutOfBoundsCount: outcome.skippedOutOfBoundsCount,
    totalCells: outcome.totalCells
  })
  liveAnnouncement.value = `已粘贴 ${outcome.updatedCount} 个单元格，跳过 ${outcome.skippedReadonlyCount} 个只读格`
  return true
}

function onSelectionChange(selected: GridRow[]) {
  emit('selection-change', selected)
}

const tableRoot = ref<HTMLElement>()
const flashingCellKey = ref('')
let flashTimeout: ReturnType<typeof setTimeout> | undefined

function issueCellDomId(row: GridRow, field: GridColumn): string {
  return cellKey(row, field)
}

function findCellElement(domId: string): HTMLElement | null {
  return tableRoot.value?.querySelector<HTMLElement>(`[data-cell-id="${CSS.escape(domId)}"]`) ?? null
}

async function focusCell(rowKeyOrId: string, fieldKeyOrCode: string) {
  if (!rowKeyOrId || !fieldKeyOrCode) return
  let matchedRow: GridRow | undefined
  let matchedIndex = -1
  for (let i = 0; i < props.rows.length; i++) {
    const r = props.rows[i]
    if (
      resolveRowKey(r, i) === rowKeyOrId ||
      r.rowKey === rowKeyOrId ||
      r.itemKey === rowKeyOrId ||
      r.recordKey === rowKeyOrId ||
      r.itemCode === rowKeyOrId
    ) {
      matchedRow = r
      matchedIndex = i
      break
    }
  }
  const field = leafFields.value.find(
    (f) => f.fieldKey === fieldKeyOrCode || f.fieldCode === fieldKeyOrCode
  )
  if (!matchedRow || !field) return

  clearTimeout(flashTimeout)
  const targetKey = cellKey(matchedRow, field, matchedIndex)
  flashingCellKey.value = targetKey
  flashTimeout = setTimeout(() => {
    flashingCellKey.value = ''
  }, 2500)

  await nextTick()
  const cellEl = findCellElement(targetKey)
  const prefersReducedMotion =
    typeof window !== 'undefined' &&
    typeof window.matchMedia === 'function' &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  cellEl?.scrollIntoView({
    block: 'center',
    inline: 'center',
    behavior: prefersReducedMotion ? 'auto' : 'smooth'
  })
  const focusTarget = cellEl?.querySelector<HTMLElement>(
    '.cell-display-trigger, input, [tabindex="0"]'
  )
  focusTarget?.focus({ preventScroll: true })
  liveAnnouncement.value = `已定位至 ${matchedRow.itemName || matchedRow.itemCode || rowKeyOrId} 的 ${field.fieldName || field.fieldCode}`
}

watch(
  () => props.highlight,
  (next) => {
    if (next?.rowKey && next?.fieldKeyOrCode) {
      void focusCell(next.rowKey, next.fieldKeyOrCode)
    }
  }
)

onBeforeUnmount(() => clearTimeout(flashTimeout))

defineExpose({ focusCell })

provide(reportGridContextKey, {
  itemMap,
  enumMap,
  activeCellKey,
  flashingCellKey,
  setActiveCell,
  cellKey,
  getCellPolicy,
  issueCellDomId,
  findCellElement,
  canEditRow,
  emitCellPatch,
  moveToAdjacentCell,
  pasteMatrix
})
</script>

<style scoped>
.report-meta-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--rpt-space-2);
  padding: 2px 4px;
}
.report-title {
  font-size: var(--rpt-text-subtitle);
  color: var(--rpt-text-primary);
}
.report-unit {
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-muted);
}
.report-instructions {
  margin-top: var(--rpt-space-2);
  padding: var(--rpt-space-2) var(--rpt-space-3);
  background: var(--rpt-bg-subtle);
  border-radius: var(--rpt-radius-md);
  border: 1px solid var(--rpt-border-default);
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-secondary);
  line-height: var(--rpt-leading-body);
}
.instructions-label {
  font-weight: 600;
  color: var(--rpt-text-secondary);
}
.instructions-text {
  white-space: pre-wrap;
}
.sr-only {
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
