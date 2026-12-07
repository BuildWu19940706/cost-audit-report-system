<template>
  <div class="dyn-report-wrap">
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
          <el-button link type="danger" size="small" @click="emit('delete-row', { index: $index, row })">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div v-if="showHeaderMeta && block?.reportInfo?.instructions" class="report-instructions">
      <span style="font-weight:600;color:#475569">填报说明：</span>
      <span style="white-space:pre-wrap">{{ block.reportInfo.instructions }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, provide, ref, toRaw, watch } from 'vue'
import HeaderColumnNode from './HeaderColumnNode.vue'
import { buildHeaderTree, reportTableKey, resolveCellPolicy } from '../utils/headerTree'

const props = withDefaults(defineProps<{
  block: any
  rows: any[]
  editable?: boolean
  enums?: any[]
  issueMap?: Record<string, string>
  selectable?: boolean
  showOrgColumn?: boolean
  showRowDelete?: boolean
  showHeaderMeta?: boolean
  maxHeight?: number | string
}>(), {
  editable: false,
  enums: () => [],
  selectable: false,
  showOrgColumn: false,
  showRowDelete: false,
  showHeaderMeta: true,
  maxHeight: 500
})

const emit = defineEmits(['cell-change', 'delete-row', 'selection-change'])

const fields = computed(() => (props.block?.fields || []).filter((f: any) => f.visible !== false))
const headerTree = computed(() => buildHeaderTree(fields.value))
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

const policyCache = computed(() => {
  const policies = new Map<string, ReturnType<typeof resolveCellPolicy>>()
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
watch([() => props.block, () => props.editable], () => setActiveCell(''))
watch(policyCache, (cache) => {
  if (activeCellKey.value && !cache.has(activeCellKey.value)) setActiveCell('')
})
provide(reportTableKey, {
  itemMap, enumMap, activeCellKey, setActiveCell, cellKey,
  getCellPolicy: (row, field) => policyCache.value.get(cellKey(row, field)) ?? resolveCellPolicy(props.block, row, field, itemMap.value)
})
</script>

<style scoped>
.report-meta-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
  padding: 2px 4px;
}
.report-title {
  font-size: 14px;
  color: #0f172a;
}
.report-unit {
  font-size: 12px;
  color: #64748b;
}
.report-instructions {
  margin-top: 10px;
  padding: 8px 12px;
  background: #f8fafc;
  border-radius: 6px;
  border: 1px solid #e2e8f0;
  font-size: 12px;
  color: #64748b;
  line-height: 1.6;
}
</style>
