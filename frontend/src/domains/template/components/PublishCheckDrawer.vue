<template>
  <el-drawer v-model="checkVisible" title="模型发布前检查结果" size="min(760px, 95vw)" append-to-body>
    <el-alert
      :type="checkAlertType"
      :closable="false"
      style="margin-bottom:10px"
      :title="checkSummary"
    />
    <el-table v-if="checkIssues.length" :data="checkIssues" border size="small">
      <el-table-column label="级别" width="105" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="severityTagType(row.severity)">{{ severityLabel(row.severity) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="blockKey" label="数据块" width="110" />
      <el-table-column prop="code" label="问题码" width="145" />
      <el-table-column prop="message" label="问题描述" />
      <el-table-column label="定位" width="60" align="center">
        <template #default="{ row }">
          <el-button link type="primary" @click="emit('locate', row)">定位</el-button>
        </template>
      </el-table-column>
    </el-table>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, toRef } from 'vue'
import { severityLabel, severityTagType } from '../../../shared/utils/labels'
import type { CheckIssue } from '../types'
const checkVisible = defineModel<boolean>()
const props = defineProps<{ issues: CheckIssue[] }>()
const emit = defineEmits<{ locate: [issue: CheckIssue] }>()
const checkIssues = toRef(props, 'issues')
const checkBlockingCount = computed(() => checkIssues.value.filter((i) => i.severity === 'BLOCKING').length)
const checkWarningCount = computed(() => checkIssues.value.filter((i) => i.severity !== 'BLOCKING').length)
const checkAlertType = computed(() => (checkBlockingCount.value ? 'error' : checkWarningCount.value ? 'warning' : 'success'))
const checkSummary = computed(() => {
  if (!checkIssues.value.length) return '模型结构、字段编码、固定项目及依赖环检查全部通过！'
  const counts = `阻断 ${checkBlockingCount.value} 项、提醒 ${checkWarningCount.value} 项`
  return checkBlockingCount.value
    ? `检查发现${counts}，阻断项需处理后才可发布`
    : `检查发现${counts}，提醒项不阻断发布`
})
</script>
