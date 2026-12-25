<template>
  <!-- @feature fill-workspace @rule AT71 -->
  <el-tabs
    v-if="tabs.length"
    class="block-tabs"
    :model-value="detail.activeBlockKey"
    :before-leave="beforeLeave"
    aria-label="切换数据块"
  >
    <el-tab-pane v-for="tab in tabs" :key="tab.blockKey" :name="tab.blockKey">
      <template #label>
        <span class="block-label">
          <el-tooltip v-if="tab.dirty" content="当前数据块有未保存修改">
            <span class="dirty-dot" role="img" aria-label="当前数据块有未保存修改" />
          </el-tooltip>
          {{ tab.blockName }}
          <span v-if="tab.rowCount !== null" class="rpt-num-inline" title="主单位行数">({{ tab.rowCount }})</span>
          <el-tooltip v-if="tab.incomplete" content="存在未合格的下级来源单位，补齐并重新汇总后方可提报">
            <el-tag type="danger" size="small">不完整</el-tag>
          </el-tooltip>
          <el-tooltip v-if="tab.stale" content="下级来源单位已改数，不阻断提报。如需同步，请重新跨单位汇总">
            <el-tag type="warning" size="small">待更新</el-tag>
          </el-tooltip>
          <el-tooltip
            v-if="tab.issues"
            :content="`整表校验中，本块有 ${tab.issues.blocking} 项阻断、${tab.issues.warnings} 项警告`"
          >
            <el-tag :type="tab.issues.blocking ? 'danger' : 'warning'" size="small" round class="rpt-num-inline">
              {{ tab.issues.blocking + tab.issues.warnings }}
            </el-tag>
          </el-tooltip>
        </span>
      </template>
    </el-tab-pane>
  </el-tabs>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { buildBlockTabs } from '../composables/blockTabMeta.ts'
import type { MaterialDetail, ValidateIssueItem } from '../types.ts'

const props = defineProps<{
  detail: MaterialDetail
  dirty: boolean
  issues?: ValidateIssueItem[]
  beforeLeave: (name: string | number) => Promise<boolean>
}>()

const tabs = computed(() => buildBlockTabs(props.detail, props.dirty, props.issues))
</script>

<style scoped>
.block-tabs :deep(.el-tabs__header) { margin-bottom: var(--rpt-space-2); }
.block-label { display: inline-flex; align-items: center; gap: 5px; white-space: nowrap; }
.dirty-dot { width: 7px; height: 7px; border-radius: 50%; background: var(--rpt-status-warning-dot); }
</style>
