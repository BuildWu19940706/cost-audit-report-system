<template>
  <div class="tab-toolbar">
    <span class="hint">填报页的数据块下拉列表按此处顺序展示。</span>
    <el-button v-if="!editingVer.readOnly" size="small" type="primary" @click="addBlockVisible = true">+ 新增数据块</el-button>
  </div>
  <el-table :data="editingVer.blocks" border size="small">
    <el-table-column type="index" label="#" width="46" align="center" />
    <el-table-column label="块编码" width="150">
      <template #default="{ row }">
        <el-input v-model="row.blockKey" size="small" :disabled="editingVer.readOnly" @input="markDirty" />
      </template>
    </el-table-column>
    <el-table-column label="块名称" min-width="200">
      <template #default="{ row }">
        <el-input v-model="row.blockName" size="small" :disabled="editingVer.readOnly" @input="markDirty" />
      </template>
    </el-table-column>
    <el-table-column label="报表类型" width="115" align="center">
      <template #default="{ row }">{{ tableTypeLabel(row.tableType) }}</template>
    </el-table-column>
    <el-table-column label="存储方式" width="115" align="center">
      <template #default="{ row }">{{ storageModeLabel(row.storageMode) }}</template>
    </el-table-column>
    <el-table-column label="字段 / 项目" width="115" align="center">
      <template #default="{ row }">{{ row.fields?.length || 0 }} / {{ row.items?.length || 0 }}</template>
    </el-table-column>
    <el-table-column label="操作" width="220" align="center">
      <template #default="{ $index }">
        <el-button link type="primary" size="small" @click="activeBlockIdx = $index; emit('configure')">配置</el-button>
        <el-button v-if="!editingVer.readOnly" link size="small" :disabled="$index === 0" @click="moveBlock($index, -1)">上移</el-button>
        <el-button v-if="!editingVer.readOnly" link size="small" :disabled="$index === editingVer.blocks.length - 1" @click="moveBlock($index, 1)">下移</el-button>
        <el-button v-if="!editingVer.readOnly" link type="danger" size="small" :disabled="editingVer.blocks.length <= 1" @click="removeBlock($index)">删除</el-button>
      </template>
    </el-table-column>
  </el-table>
  <el-dialog v-model="addBlockVisible" title="新增数据块" width="480px" append-to-body>
    <el-form :model="newBlockForm" label-width="105px" size="small">
      <el-form-item label="块编码" required><el-input v-model="newBlockForm.blockKey" placeholder="如 BLK_DETAIL_2" /></el-form-item>
      <el-form-item label="块名称" required><el-input v-model="newBlockForm.blockName" placeholder="如 补充明细表" /></el-form-item>
      <el-form-item label="报表类型">
        <el-select v-model="newBlockForm.typeCode" style="width:100%">
          <el-option v-for="t in reportTypes" :key="t.typeCode" :label="t.typeName" :value="t.typeCode" />
        </el-select>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="addBlockVisible = false">取消</el-button>
      <el-button type="primary" @click="confirmAddBlock">确认添加</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { buildBlock, type Draft } from '../composables/draft'
import { computed, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { ReportType } from '../types'
import { storageModeLabel, tableTypeLabel } from '../../../shared/utils/labels'
import { usePane, type PaneProps } from '../composables/usePane'

const props = defineProps<PaneProps & { reportTypes: ReportType[] }>()
const emit = defineEmits<{ change: [draft: Draft], select: [index: number], configure: [] }>()
const { editingVer, markDirty, confirmRemoval } = usePane(props, next => emit('change', next))
const activeBlockIdx = computed({ get: () => props.index, set: index => emit('select', index) })
defineExpose({ add: () => { addBlockVisible.value = true } })
const addBlockVisible = ref(false)
const newBlockForm = reactive({ blockKey: '', blockName: '', typeCode: 'DETAIL_JSON' })
function confirmAddBlock() {
  if (!newBlockForm.blockKey.trim() || !newBlockForm.blockName.trim()) {
    ElMessage.warning('请填写块编码与块名称')
    return
  }
  const rt = props.reportTypes.find((t) => t.typeCode === newBlockForm.typeCode) || { typeCode: 'DETAIL_JSON', tableType: 'DETAIL', storageMode: 'DTL_JSON' }
  const b = buildBlock(newBlockForm, rt)
  editingVer.value.blocks.push(b)
  activeBlockIdx.value = editingVer.value.blocks.length - 1
  addBlockVisible.value = false
  newBlockForm.blockKey = ''
  newBlockForm.blockName = ''
  markDirty()
}
function moveBlock(idx: number, delta: number) {
  const arr = editingVer.value.blocks
  const next = idx + delta
  if (next < 0 || next >= arr.length) return
  ;[arr[idx], arr[next]] = [arr[next], arr[idx]]
  activeBlockIdx.value = next
  markDirty()
}
async function removeBlock(idx: number) {
  if (!await confirmRemoval('数据块', editingVer.value.blocks[idx].blockName)) return
  editingVer.value.blocks.splice(idx, 1)
  activeBlockIdx.value = Math.max(0, idx - 1)
  markDirty()
}
</script>
<style scoped src="./pane.css"></style>
