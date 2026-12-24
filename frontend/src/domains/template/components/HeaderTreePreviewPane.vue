<template>
  <div style="margin-bottom:10px;display:flex;gap:10px;align-items:center">
    <el-tag type="primary" size="small">所见即所得预览</el-tag>
    <span class="hint">浅蓝单元格为可填报区，浅黄为计算结果区；已真实渲染多级嵌套合并表头。</span>
  </div>
  <ReportGrid
    @cell-patch="apply([$event])" @bulk-patch="apply"
    :aria-label="`表头预览，共${headers.length}个顶层列组`"
    :block="currentBlock"
    :rows="previewSampleRows"
    :editable="currentBlock.tableType !== 'QUERY'"
    :enums="session.enums"
    :selectable="!!currentBlock.queryConfig?.multiple"
    :max-height="390"
  />
</template>

<script setup lang="ts">
import { computed, ref, toRef, watch } from 'vue'
import ReportGrid from '../../../shared/report-grid/ReportGrid.vue'
import type { CellPatch, GridCellValue } from '../../../shared/report-grid/types'
import { useSessionStore } from '../../../stores/session'
import { previewHeaders } from '../composables/draft'
import type { Block } from '../types'
const props = defineProps<{ block: Block }>()
const currentBlock = toRef(props, 'block')
const headers = computed(() => previewHeaders(props.block))
const session = useSessionStore()
// 10. 实时预览样例行
const samples = computed(() => {
  const b = currentBlock.value
  if (!b) return []
  if (b.tableType === 'DIMENSION') {
    return (b.items || []).map((it) => {
      const values: Record<string, GridCellValue> = {}
      for (const f of b.fields || []) {
        const ov = it.cellConfig?.[f.fieldKey]
        values[f.fieldCode] = ov?.defaultValue ?? f.defaultValue ?? ''
      }
      return { itemKey: it.itemKey, itemCode: it.itemCode, itemName: it.itemName, values }
    })
  }
  return [1, 2].map((i) => {
    const values: Record<string, GridCellValue> = {}
    for (const f of b.fields || []) {
      values[f.fieldCode] = f.defaultValue ?? (f.dataType === 'NUMBER' ? (i * 100).toFixed(2) : f.dataType === 'BOOLEAN' ? 'true' : `样例${i}`)
    }
    return { recordKey: `PREVIEW_${i}`, values }
  })
})

const previewSampleRows = ref(samples.value)
watch(samples, rows => { previewSampleRows.value = rows })
function apply(patches: CellPatch[]) {
  for (const patch of patches) previewSampleRows.value[patch.rowIndex].values[patch.fieldCode] = patch.value
}
</script>
<style scoped src="./pane.css"></style>
