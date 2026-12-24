<template>
  <span class="rpt-muted" role="status">正在处理 T1 导入…</span>
</template>

<script setup lang="ts">
import { templateApi as api } from '../api'
import { ElMessage } from 'element-plus'
import { onMounted } from 'vue'
import { confirmAction } from '../../../shared/utils/confirmAction'

const props = defineProps<{ mode: 'publish' | 'draft' }>()
const emit = defineEmits<{ imported: [], closed: [] }>()

// @feature template-excel-import @rule M01
onMounted(async () => {
  try {
    const autoPublish = props.mode === 'publish'
    if (autoPublish) {
      const confirmed = await confirmAction(
        '将批量导入 36 张标准 T1 成本调查表并直接发布为不可变版本（已存在模板将自动跳过）。发布后版本不可直接修改，需新建调整草稿。是否继续？',
        '生成并一键发布 T1 模板',
        { type: 'warning', confirmText: '生成并发布', cancelText: '取消' }
      )
      if (!confirmed) return
    }
    const res = await api.importT1(autoPublish)
    ElMessage.success(`完成：新增 ${res.imported} 张模板，跳过已存在 ${res.skipped} 张${autoPublish ? '（已发布）' : '（草稿状态）'}`)
    emit('imported')
  } finally {
    emit('closed')
  }
})
</script>
