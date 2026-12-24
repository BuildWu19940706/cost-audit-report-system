<template>
  <span role="status">正在导出配置包…</span>
</template>

<script setup lang="ts">
import { templateApi as api } from '../api'
import { ElMessage } from 'element-plus'
import { onMounted } from 'vue'
import type { TemplateSummary } from '../types'

const props = defineProps<{ selected: TemplateSummary[], sourceMode: string }>()
const emit = defineEmits<{ closed: [] }>()

// @feature template-bundle @rule M17
onMounted(async () => {
  try {
    const tmplGids = props.selected.map(t => t.tmplGid)
    const bundle = await api.exportBundle(tmplGids, props.sourceMode)
    const tag = tmplGids.length === 1 ? props.selected[0].tmplCode : `批量${tmplGids.length}张`
    api.downloadJson(`报表模板配置包_${tag}_${new Date().toISOString().slice(0, 10)}.json`, bundle)
    ElMessage.success(`已导出 ${bundle.templateCount} 张模板配置 JSON，可直接导入其他环境草稿`)
  } finally {
    emit('closed')
  }
})
</script>
