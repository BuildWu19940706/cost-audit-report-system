<template>
  <div class="tab-toolbar">
    <div style="display:flex;gap:12px;align-items:center;flex-wrap:wrap">
      <el-checkbox v-model="showHiddenFixedCols">
        显示隐藏固定字段列
        <span v-if="hiddenFixedFieldsCount > 0" style="color:var(--rpt-status-warning);font-weight:600">（含 {{ hiddenFixedFieldsCount }} 个隐藏列）</span>
        <span v-else style="color:var(--rpt-text-muted)">（当前无隐藏固定列）</span>
      </el-checkbox>
      <span class="hint">隐藏状态来源于“字段定义”中固定列的“显示”开关；按稳定内部身份 (itemKey) 维护项目兼容。</span>
    </div>
    <el-button v-if="!editingVer.readOnly" size="small" type="primary" @click="addItem">+ 新增固定项目</el-button>
  </div>
  <el-alert
    v-if="!displayedFixedFields.length"
    type="info"
    :closable="false"
    style="margin-bottom:10px"
    title="当前所有固定字段列均已设为隐藏，请勾选上方“显示隐藏固定字段列”展开维护。"
  />
  <el-table :data="currentBlock.items" border size="small" max-height="420">
    <el-table-column type="index" label="#" width="46" align="center" />
    <el-table-column
      v-for="ff in displayedFixedFields"
      :key="ff.fieldKey || ff.fieldCode"
      :label="`${ff.fieldName}${ff.visible === false ? '（隐藏）' : ''}`"
      :min-width="ff.role === 'ITEM_NAME' ? 210 : 145"
    >
      <template #default="{ row }">
        <div style="display:flex;align-items:center;gap:6px">
          <el-input
            :model-value="getFixedFieldCellValue(row, ff)"
            size="small"
            :disabled="editingVer.readOnly"
            @update:model-value="(v: string) => setFixedFieldCellValue(row, ff, v)"
          />
          <el-tooltip
            v-if="ff.role === 'ITEM_CODE' && isHeaderIdentifierItem(row)"
            :content="headerIdentifierHint(row)"
            placement="top"
          >
            <el-tag type="warning" size="small" effect="plain">标识行</el-tag>
          </el-tooltip>
        </div>
      </template>
    </el-table-column>
    <el-table-column prop="itemKey" label="稳定身份" width="110" />
    <el-table-column v-if="!editingVer.readOnly" label="操作" width="205" align="center" fixed="right">
      <template #default="{ $index, row }">
        <el-button link size="small" @click="copyItem($index, row)">复制</el-button>
        <el-button link size="small" :disabled="$index === 0" @click="moveItem($index, -1)">上移</el-button>
        <el-button link size="small" :disabled="$index === currentBlock.items.length - 1" @click="moveItem($index, 1)">下移</el-button>
        <el-tooltip
          v-if="isHeaderIdentifierItem(row)"
          :content="headerIdentifierHint(row)"
          placement="top"
        >
          <span>
            <el-button link type="danger" size="small" disabled>删除</el-button>
          </span>
        </el-tooltip>
        <el-button v-else link type="danger" size="small" @click="removeItem($index, row)">删除</el-button>
      </template>
    </el-table-column>
  </el-table>
</template>

<script setup lang="ts">
import { buildItem, copy, isFixedField, type Draft } from '../composables/draft'
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { Field, FixedItem } from '../types'
import { usePane, type PaneProps } from '../composables/usePane'

const props = defineProps<PaneProps>()
const emit = defineEmits<{ change: [draft: Draft] }>()
const { editingVer, currentBlock, markDirty, confirmRemoval } = usePane(props, next => emit('change', next))
const showHiddenFixedCols = ref(false)
const allFixedFields = computed(() => (currentBlock.value?.fields || []).filter((f: Field) => isFixedField(f)))
const hiddenFixedFieldsCount = computed(() => allFixedFields.value.filter((f: Field) => f.visible === false).length)
const displayedFixedFields = computed(() =>
  allFixedFields.value.filter((f: Field) => showHiddenFixedCols.value || f.visible !== false)
)
function isHeaderIdentifierItem(row: FixedItem) {
  const info = currentBlock.value?.reportInfo
  const config = info?.dynamicHeaderExport
  return !!((config?.sourceItemKey && config.sourceItemKey === row.itemKey)
    || (config?.sourceItemCode && config.sourceItemCode === row.itemCode)
    || (info?.presetTable && ['ASSET_NAME', 'PLACE_NAME'].includes(row.itemCode)))
}

function headerIdentifierHint(row: FixedItem) {
  return `“${row.itemName || row.itemCode}”用于填写横向预置列或分组的表头名称，此标识行受删除保护`
}

function getFixedFieldCellValue(row: FixedItem, ff: Field): string {
  if (ff.role === 'ITEM_CODE') return row.itemCode ?? ''
  if (ff.role === 'ITEM_NAME') return row.itemName ?? ''
  return row.attrs?.[ff.fieldCode] ?? ''
}
function setFixedFieldCellValue(row: FixedItem, ff: Field, val: string) {
  if (ff.role === 'ITEM_CODE') {
    const config = currentBlock.value.reportInfo.dynamicHeaderExport
    if (config?.sourceItemKey && config.sourceItemKey === row.itemKey) config.sourceItemCode = val
    row.itemCode = val
  } else if (ff.role === 'ITEM_NAME') {
    row.itemName = val
  } else {
    if (!row.attrs) row.attrs = {}
    row.attrs[ff.fieldCode] = val
  }
  markDirty()
}

// 5. 固定项目
function addItem() {
  const idx = (currentBlock.value.items?.length || 0) + 1
  currentBlock.value.items.push(buildItem(idx))
  markDirty()
}
function copyItem(idx: number, row: FixedItem) {
  const clone = copy(row)
  clone.itemKey = `IK_${Date.now().toString(36)}_${idx}`
  clone.itemCode = `${row.itemCode}_COPY`
  clone.itemName = `${row.itemName} (副本)`
  currentBlock.value.items.splice(idx + 1, 0, clone)
  markDirty()
}
function moveItem(idx: number, delta: number) {
  const arr = currentBlock.value.items
  const next = idx + delta
  if (next < 0 || next >= arr.length) return
  ;[arr[idx], arr[next]] = [arr[next], arr[idx]]
  markDirty()
}
async function removeItem(idx: number, row: FixedItem) {
  if (isHeaderIdentifierItem(row)) return
  if (!await confirmRemoval('固定项目', row.itemName || row.itemCode)) return
  currentBlock.value.items.splice(idx, 1)
  markDirty()
  ElMessage.info(`已删除固定项目 ${row.itemName}`)
}
</script>
<style scoped src="./pane.css"></style>
