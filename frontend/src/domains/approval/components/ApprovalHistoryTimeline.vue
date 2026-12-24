<template>
  <el-table :data="historyList" border size="small" max-height="420">
    <el-table-column prop="roundNo" label="轮次" width="60" align="center">
      <template #default="{ row }"><span class="rpt-num-inline">{{ row.roundNo }}</span></template>
    </el-table-column>
    <el-table-column label="轮次状态" width="98" align="center">
      <template #default="{ row }">
        <el-tag size="small" :type="roundStateTagType(row.roundState)">{{ roundStateLabel(row.roundState) }}</el-tag>
      </template>
    </el-table-column>
    <el-table-column label="动作" width="98" align="center">
      <template #default="{ row }">
        <el-tag size="small" effect="plain" :type="actionTypeTagType(row.actionType)">{{ actionTypeLabel(row.actionType) }}</el-tag>
      </template>
    </el-table-column>
    <el-table-column label="原节点" width="120" align="center">
      <template #default="{ row }">{{ nodeLabel(row.fromNode) }}</template>
    </el-table-column>
    <el-table-column label="目标节点" width="120" align="center">
      <template #default="{ row }">{{ nodeLabel(row.toNode) }}</template>
    </el-table-column>
    <el-table-column prop="operator" label="办理人" width="95" show-overflow-tooltip />
    <el-table-column prop="reason" label="意见/原因" min-width="150" show-overflow-tooltip />
    <template #empty>
      <div class="rpt-empty">
        <p class="rpt-empty-title">暂无审批轮次记录</p>
      </div>
    </template>
  </el-table>
</template>

<script setup lang="ts">
import type { HistoryItem } from '../types'
import {
  actionTypeLabel, actionTypeTagType, nodeLabel, roundStateLabel, roundStateTagType
} from '../../../shared/utils/labels'

defineProps<{ historyList: HistoryItem[] }>()
</script>
