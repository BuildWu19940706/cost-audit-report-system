<template>
  <el-tabs type="border-card">
    <el-tab-pane label="业务及配置变更审计日志">
      <div class="card-toolbar">
        <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap">
          <el-input
            v-model="keyword"
            placeholder="搜索操作类型、说明、操作人或对象ID"
            clearable
            size="small"
            style="width:260px"
            @keyup.enter="loadLogs"
          />
          <el-select v-model="objectType" placeholder="操作类型" clearable size="small" style="width:185px" @change="loadLogs">
            <el-option value="TEMPLATE" label="创建模板" />
            <el-option value="TEMPLATE_SAVE" label="保存模板草稿" />
            <el-option value="TEMPLATE_PUBLISH" label="模板发布" />
            <el-option value="TEMPLATE_BUNDLE_IMPORT" label="模板配置包导入" />
            <el-option value="TEMPLATE_EXCEL_IMPORT" label="Excel导入生成模板" />
            <el-option value="TASK_BINDING" label="任务绑定" />
            <el-option value="TEMPLATE_MIGRATION" label="换版迁移" />
            <el-option value="VERSION_COPY" label="数据版本复制" />
            <el-option value="VERSION_FREEZE" label="版本冻结/解冻" />
            <el-option value="SINGLE_FREEZE" label="单表冻结" />
            <el-option value="SINGLE_UNFREEZE" label="单表解冻" />
            <el-option value="COMPLETED_REOPEN" label="已办结单表重开" />
            <el-option value="ORG_TRANSFER" label="组织调动" />
            <el-option value="DIM_SAVE" label="维度数据保存" />
            <el-option value="DTL_SAVE" label="明细数据保存" />
            <el-option value="DTL_DELETE" label="明细数据删除" />
            <el-option value="ENTITY_SAVE" label="实体数据保存" />
            <el-option value="ENTITY_DELETE" label="实体数据删除" />
            <el-option value="BUSINESS_STATE" label="无业务声明变更" />
            <el-option value="FETCH_COMMIT" label="接口取数提交" />
            <el-option value="UNIT_AGGREGATE" label="跨单位汇总" />
            <el-option value="EXCEL_IMPORT" label="标准Excel回导" />
            <el-option value="APPROVAL_SUBMIT" label="整表提报" />
            <el-option value="APPROVAL_PASS" label="审核/复核通过" />
            <el-option value="APPROVAL_RETURN" label="审批退回" />
            <el-option value="APPROVAL_WITHDRAW" label="撤回提报" />
          </el-select>
          <el-button size="small" type="primary" @click="loadLogs">搜索</el-button>
        </div>

        <div style="display:flex;gap:8px">
          <el-button size="small" @click="exportLogs">导出操作记录 (JSON)</el-button>
          <el-button size="small" @click="loadLogs">刷新</el-button>
        </div>
      </div>

      <el-table v-loading="loadingList" :data="logs" border stripe size="small" max-height="500">
        <el-table-column prop="operatedAt" label="操作时间" width="185" />
        <el-table-column prop="operator" label="操作人" width="105" />
        <el-table-column label="操作类型" width="165">
          <template #default="{ row }"><el-tag size="small" type="info">{{ auditObjectTypeLabel(row.objectType) }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="reason" label="操作说明" min-width="230" />
        <el-table-column label="上下文" width="180">
          <template #default="{ row }">
            <span style="font-family:monospace;font-size:12px;color:#475569">
              {{ [row.objectKey, row.blockKey].filter(Boolean).join(' / ') || '-' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="变更快照" width="115" align="center" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openDiff(row)">前后值对比</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-tab-pane>

    <el-tab-pane label="大明细异步后台作业（>5,000行）">
      <div class="card-toolbar">
        <span>异步导入、导出、取数、汇总进度追踪</span>
        <el-button size="small" @click="loadJobs">刷新</el-button>
      </div>
      <el-table :data="jobs" border size="small" empty-text="当前没有进行中或历史异步大明细作业">
        <el-table-column prop="jobGid" label="作业ID" width="180" />
        <el-table-column label="类型" width="130">
          <template #default="{ row }">{{ jobTypeLabel(row.jobType) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="105" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="jobStateTagType(row.jobState)">{{ jobStateLabel(row.jobState) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="totalRows" label="总行数" width="90" />
        <el-table-column label="进度" width="160">
          <template #default="{ row }"><el-progress :percentage="row.progressPct || 0" /></template>
        </el-table-column>
        <el-table-column prop="founder" label="发起人" width="110" />
        <el-table-column prop="errorMessage" label="错误信息" />
      </el-table>
    </el-tab-pane>
  </el-tabs>

  <!-- 修改前后值结构化对比弹窗 (L-01) -->
  <el-dialog v-model="diffVisible" :title="`变更前后值对比 · ${auditObjectTypeLabel(diffRow?.objectType)}`" width="760px">
    <div v-if="diffRow">
      <div style="font-size:12px;color:#64748b;margin-bottom:10px">
        操作人：<strong>{{ diffRow.operator }}</strong> · 时间：{{ diffRow.operatedAt }} · 说明：{{ diffRow.reason }}
      </div>
      <el-row :gutter="14">
        <el-col :span="12">
          <div style="font-weight:600;font-size:13px;margin-bottom:6px;color:#dc2626">修改前快照 (Before)</div>
          <pre class="json-box">{{ formatJson(diffRow.before) }}</pre>
        </el-col>
        <el-col :span="12">
          <div style="font-weight:600;font-size:13px;margin-bottom:6px;color:#16a34a">修改后快照 (After)</div>
          <pre class="json-box">{{ formatJson(diffRow.after) }}</pre>
        </el-col>
      </el-row>
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../../api/client'
import { auditObjectTypeLabel, jobStateLabel, jobStateTagType, jobTypeLabel } from '../../utils/labels'

const keyword = ref('')
const objectType = ref('')
const logs = ref<any[]>([])
const loadingList = ref(false)
let logRequest = 0
const jobs = ref<any[]>([])

const diffVisible = ref(false)
const diffRow = ref<any>(null)

async function loadLogs() {
  const request = ++logRequest
  loadingList.value = true
  try {
    const result: any = await api.get('/audit-logs', {
      params: {
        keyword: keyword.value || undefined,
        objectType: objectType.value || undefined,
        limit: 150
      }
    })
    if (request === logRequest) logs.value = result
  } finally {
    if (request === logRequest) loadingList.value = false
  }
}
async function loadJobs() {
  jobs.value = (await api.get('/jobs')) as any
}
function openDiff(row: any) {
  diffRow.value = row
  diffVisible.value = true
}
function formatJson(obj: any) {
  if (!obj || (typeof obj === 'object' && !Object.keys(obj).length)) return '（无前置快照）'
  return JSON.stringify(obj, null, 2)
}
function exportLogs() {
  const blob = new Blob([JSON.stringify(logs.value, null, 2)], { type: 'application/json;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `成本监审报表_操作审计日志_${new Date().toISOString().slice(0, 10)}.json`
  a.click()
  URL.revokeObjectURL(url)
  ElMessage.success(`已导出 ${logs.value.length} 条审计记录`)
}

onMounted(() => {
  loadLogs()
  loadJobs()
})
</script>

<style scoped>
.json-box {
  background: #0f172a;
  color: #e2e8f0;
  padding: 12px;
  border-radius: 6px;
  font-size: 12px;
  max-height: 360px;
  overflow: auto;
  margin: 0;
}
</style>
