<template>
  <div ref="tableRoot" class="dyn-report-wrap">
    <div v-if="showHeaderMeta && (block?.reportInfo?.title || block?.reportInfo?.unitInfo)" class="report-meta-bar">
      <strong class="report-title">{{ block?.reportInfo?.title || block?.blockName }}</strong>
      <span class="report-unit">{{ block?.reportInfo?.unitInfo || '' }}</span>
    </div>

    <el-table
      :data="rows"
      border
      stripe
      size="small"
      :max-height="maxHeight"
      @selection-change="(sel: any[]) => emit('selection-change', sel)"
    >
      <el-table-column v-if="selectable" type="selection" width="44" fixed="left" />
      <el-table-column v-if="showOrgColumn" prop="sourceCompName" label="所属单位" width="145" fixed="left" />
      <el-table-column v-if="block?.tableType !== 'DIMENSION'" type="index" label="#" width="48" align="center" fixed="left" />

      <HeaderColumnNode
        v-for="node in headerTree"
        :key="node.key"
        :node="node"
        :editable="editable"
        :issue-map="issueMap"
        @cell-change="(p: any) => emit('cell-change', p)"
      />

      <el-table-column v-if="showRowDelete && editable" label="操作" width="72" align="center" fixed="right">
        <template #default="{ $index, row }">
          <el-button v-if="canEditRow(row)" link type="danger" size="small" @click="emit('delete-row', { index: $index, row })">删除</el-button>
          <span v-else class="rpt-muted">-</span>
        </template>
      </el-table-column>
    </el-table>

    <div v-if="showHeaderMeta && block?.reportInfo?.instructions" class="report-instructions">
      <span style="font-weight:600;color:var(--rpt-text-secondary)">填报说明：</span>
      <span style="white-space:pre-wrap">{{ block.reportInfo.instructions }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, provide, ref, toRaw, watch, watchEffect } from 'vue'
import HeaderColumnNode from './HeaderColumnNode.vue'
import { buildHeaderTree, collectLeafFields, parseClipboardMatrix, reportTableKey, resolveCellPolicy, type CellDirection } from '../utils/headerTree'

const props = withDefaults(defineProps<{
  block: any
  rows: any[]
  editable?: boolean
  rowEditable?: (row: any) => boolean
  enums?: any[]
  issueMap?: Record<string, string>
  selectable?: boolean
  showOrgColumn?: boolean
  showRowDelete?: boolean
  showHeaderMeta?: boolean
  maxHeight?: number | string
}>(), {
  editable: false,
  rowEditable: undefined,
  enums: () => [],
  selectable: false,
  showOrgColumn: false,
  showRowDelete: false,
  showHeaderMeta: true,
  maxHeight: 500
})

const emit = defineEmits(['cell-change', 'delete-row', 'selection-change', 'bulk-paste'])

/** 行级可编辑判定：整体可编辑且当前行未被行级策略（如上级代填禁用）锁定 */
function canEditRow(row: any) {
  return props.editable && (!props.rowEditable || props.rowEditable(row))
}

const fields = computed(() => (props.block?.fields || []).filter((f: any) => f.visible !== false))
const headerTree = computed(() => buildHeaderTree(fields.value))
const leafFields = computed(() => collectLeafFields(headerTree.value))
const rowPositions = computed(() => new Map(props.rows.map((row, i) => [toRaw(row), i])))
const fieldPositions = computed(() => new Map(leafFields.value.map((field, i) => [field.fieldKey || field.fieldCode, i])))
const itemMap = computed(() => {
  const items = new Map<string, any>()
  for (const item of props.block?.items || []) {
    for (const key of [item.itemKey, item.itemCode]) {
      if (key && !items.has(key)) items.set(key, item)
    }
  }
  return items
})
const enumMap = computed(() => {
  const enums = new Map<string, any>()
  for (const dict of props.enums) {
    const labelsByValue = new Map<string, string>()
    for (const option of dict.options || []) {
      const value = String(option.value)
      if (!labelsByValue.has(value)) labelsByValue.set(value, option.label)
    }
    if (!enums.has(dict.code)) enums.set(dict.code, { ...dict, labelsByValue })
  }
  return enums
})

// 多单位结果可能共用业务行键，新建明细也可能没有行键。对象标识在编辑、筛选及排序时保持稳定。
const rowKeys = new WeakMap<object, number>()
let nextRowKey = 0
function cellKey(row: any, field: any) {
  const raw = toRaw(row)
  let rowKey = rowKeys.get(raw)
  if (rowKey === undefined) {
    rowKey = ++nextRowKey
    rowKeys.set(raw, rowKey)
  }
  return `${rowKey}::${field.fieldKey || field.fieldCode}`
}

// 无固定项目（items）的明细表各行共享相同列策略，按列缓存可将策略解析开销从 O(行×列) 降至 O(列)
const cacheByColumn = computed(() => props.block?.tableType !== 'DIMENSION' && !props.block?.items?.length)
function policyKey(row: any, field: any) {
  return cacheByColumn.value ? String(field.fieldKey || field.fieldCode) : cellKey(row, field)
}

const policyCache = computed(() => {
  const policies = new Map<string, ReturnType<typeof resolveCellPolicy>>()
  if (cacheByColumn.value) {
    for (const field of fields.value) {
      policies.set(policyKey(null, field), resolveCellPolicy(props.block, null, field, itemMap.value))
    }
    return policies
  }
  for (const row of props.rows) {
    for (const field of fields.value) {
      policies.set(cellKey(row, field), resolveCellPolicy(props.block, row, field, itemMap.value))
    }
  }
  return policies
})
const activeCellKey = ref('')
function setActiveCell(key: string) {
  activeCellKey.value = key
}
watch([() => props.block, () => props.editable, () => props.rowEditable], () => setActiveCell(''))
// 当筛选、翻页或删除行导致当前激活行/列离开视图时，自动失活编辑器（按列缓存模式下需拆分 rowKey::fieldKey 双向校验）
watchEffect(() => {
  const key = activeCellKey.value
  if (!key) return
  if (cacheByColumn.value) {
    const separator = key.indexOf('::')
    const rowKey = Number(key.slice(0, separator))
    if (policyCache.value.has(key.slice(separator + 2)) && props.rows.some(row => rowKeys.get(toRaw(row)) === rowKey)) return
  } else if (policyCache.value.has(key)) return
  setActiveCell('')
})
function getCellPolicy(row: any, field: any) {
  return policyCache.value.get(policyKey(row, field)) ?? resolveCellPolicy(props.block, row, field, itemMap.value)
}

function canEditCell(row: any, field: any) {
  return canEditRow(row) && !field.fixedItem && !['ITEM_CODE', 'ITEM_NAME', 'FIXED_ITEM'].includes(field.role)
    && !getCellPolicy(row, field).readonly
}

/**
 * 将二维单元格网格展开为一维下标，按方向步长（1 / -1 / width / -width）顺序跳过只读与固定列，
 * 激活首个可达的可编辑单元格；无可达目标时返回 false。
 */
function moveToAdjacentCell(row: any, field: any, direction: CellDirection) {
  const r = rowPositions.value.get(toRaw(row))
  const c = fieldPositions.value.get(field.fieldKey || field.fieldCode)
  if (!props.editable || r === undefined || c === undefined) return false
  const width = leafFields.value.length
  const step = { next: 1, prev: -1, down: width, up: -width }[direction]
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

/**
 * Excel 多格矩阵粘贴：单格纯文本时 parseClipboardMatrix 返回 null，放行浏览器原生粘贴；
 * 多格矩阵从起点单元格按行列边界写入，自动跳过只读/固定列且不越界，结束后发出 bulk-paste 汇总事件。
 */
function pasteMatrix(startRow: any, startField: any, text: string) {
  const r = rowPositions.value.get(toRaw(startRow))
  const c = fieldPositions.value.get(startField.fieldKey || startField.fieldCode)
  if (!props.editable || r === undefined || c === undefined) return false
  const matrix = parseClipboardMatrix(text)
  if (!matrix) return false
  let updatedCount = 0
  for (let y = 0; y < matrix.length && r + y < props.rows.length; y++) {
    const row = props.rows[r + y]
    for (let x = 0; x < matrix[y].length && c + x < leafFields.value.length; x++) {
      const field = leafFields.value[c + x]
      if (!canEditCell(row, field)) continue
      const value = matrix[y][x]
      row.values ??= {}
      row.values[field.fieldCode] = value
      emit('cell-change', { row, field, value })
      updatedCount++
    }
  }
  emit('bulk-paste', { updatedCount })
  return true
}

const tableRoot = ref<HTMLElement>()
const flashingCellKey = ref('')
let flashTimeout: ReturnType<typeof setTimeout> | undefined
function issueCellDomId(row: any, field: any) {
  const id = row.itemKey || row.recordKey
  return id ? `${id}::${field.fieldKey || field.fieldCode}` : cellKey(row, field)
}

async function focusCell(rowId: string, fieldKeyOrCode: string) {
  if (!rowId || !fieldKeyOrCode) return
  const row = props.rows.find(r => r.itemKey === rowId || r.recordKey === rowId)
  const field = leafFields.value.find(f => f.fieldKey === fieldKeyOrCode || f.fieldCode === fieldKeyOrCode)
  if (!row || !field) return
  clearTimeout(flashTimeout)
  flashingCellKey.value = cellKey(row, field)
  flashTimeout = setTimeout(() => { flashingCellKey.value = '' }, 2500)
  await nextTick()
  const id = CSS.escape(issueCellDomId(row, field))
  tableRoot.value?.querySelector(`[data-cell-id="${id}"]`)?.scrollIntoView({ block: 'center', inline: 'center', behavior: 'smooth' })
}
onBeforeUnmount(() => clearTimeout(flashTimeout))
defineExpose({ focusCell })

provide(reportTableKey, {
  itemMap, enumMap, activeCellKey, setActiveCell, cellKey, getCellPolicy, issueCellDomId, flashingCellKey,
  moveToAdjacentCell, pasteMatrix, canEditRow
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
</style>
