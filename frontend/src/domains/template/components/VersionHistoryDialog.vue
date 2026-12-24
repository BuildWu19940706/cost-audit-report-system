<template>
  <el-dialog
    v-model="verListVisible"
    :title="versionHistoryTitle"
    width="660px"
    close-on-press-escape
  >
    <el-table :data="versionHistory" border size="small" max-height="380">
      <el-table-column label="版本" width="82" align="center">
        <template #default="{ row }"><span class="rpt-num-inline">V{{ row.versionNo }}</span></template>
      </el-table-column>
      <el-table-column label="状态" width="105" align="center">
        <template #default="{ row }">
          <span class="rpt-badge" :class="row.versionState === 'DRAFT' ? 'rpt-badge--warning' : 'rpt-badge--approved'">
            {{ versionStateLabel(row.versionState) }}
          </span>
        </template>
      </el-table-column>
      <el-table-column prop="publishedBy" label="发布人" width="115">
        <template #default="{ row }">{{ row.publishedBy || '-' }}</template>
      </el-table-column>
      <el-table-column prop="publishedAt" label="发布时间" min-width="170">
        <template #default="{ row }"><span class="rpt-num-inline">{{ row.publishedAt || '-' }}</span></template>
      </el-table-column>
      <el-table-column label="操作" width="90" align="center">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="verListVisible = false; emit('open', row.tmplVersionGid)">打开</el-button>
        </template>
      </el-table-column>
      <template #empty>
        <div class="rpt-empty">
          <p class="rpt-empty-title">暂无版本记录</p>
        </div>
      </template>
    </el-table>
  </el-dialog>
</template>

<script setup lang="ts">
import { versionStateLabel } from '../../../shared/utils/labels'
import type { VersionSummary, Id } from '../types'

const verListVisible = defineModel<boolean>()
defineProps<{ versionHistoryTitle: string, versionHistory: VersionSummary[] }>()
const emit = defineEmits<{ open: [id: Id] }>()
</script>
