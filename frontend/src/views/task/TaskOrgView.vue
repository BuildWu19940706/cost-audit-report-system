<template>
  <div>
    <!-- 任务概况卡 -->
    <el-card shadow="never" style="margin-bottom:14px">
      <div class="card-toolbar" style="margin-bottom:8px">
        <strong>当前监审任务概况</strong>
        <div style="display:flex;gap:8px">
          <el-button size="small" @click="loadAll">刷新</el-button>
          <el-button size="small" type="primary" plain @click="router.push('/bindings')">前往报送数据设置 →</el-button>
        </div>
      </div>
      <el-descriptions v-if="activeTask" :column="5" border size="small">
        <el-descriptions-item label="监审任务名称">{{ activeTask.taskTitle }}</el-descriptions-item>
        <el-descriptions-item label="监审业务类型">天然气管道运输</el-descriptions-item>
        <el-descriptions-item label="监审年度">{{ activeTask.startYear }} — {{ activeTask.endYear }}</el-descriptions-item>
        <el-descriptions-item label="范围单位数">{{ scopes.length }} 家</el-descriptions-item>
        <el-descriptions-item label="任务状态">
          <el-tag :type="activeTask.enabled ? 'success' : 'info'" size="small">{{ activeTask.enabled ? '启用中' : '已停用' }}</el-tag>
        </el-descriptions-item>
      </el-descriptions>
    </el-card>

    <el-row :gutter="16">
      <el-col :span="12">
        <el-card shadow="never">
          <template #header>
            <div style="display:flex;justify-content:space-between;align-items:center">
              <strong>监审范围与下发/锁定控制</strong>
              <span style="font-size:12px;color:#64748b">控制单位填报入口开放与只读锁定</span>
            </div>
          </template>
          <el-table :data="scopes" border stripe size="small">
            <el-table-column prop="compCode" label="单位编码" width="90" />
            <el-table-column prop="compName" label="单位名称" min-width="150" />
            <el-table-column label="下发状态" width="90" align="center">
              <template #default="{ row }">
                <el-switch v-model="row.published" size="small" @change="toggleScope(row)" />
              </template>
            </el-table-column>
            <el-table-column label="单位锁定" width="90" align="center">
              <template #default="{ row }">
                <el-switch v-model="row.locked" size="small" active-color="#ef4444" @change="toggleScope(row)" />
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>

      <el-col :span="12">
        <el-card shadow="never" style="margin-bottom:14px">
          <template #header>
            <div style="display:flex;justify-content:space-between;align-items:center">
              <strong>当前生效组织关系树（汇总按当天生效树执行）</strong>
              <el-button type="primary" size="small" @click="openTransferDialog">登记组织调动</el-button>
            </div>
          </template>
          <el-tree
            :data="session.orgTree"
            :props="{ label: 'compName', children: 'children' }"
            default-expand-all
            node-key="compId"
          >
            <template #default="{ data }">
              <div style="display:flex;align-items:center;gap:8px;font-size:13px">
                <span>{{ data.compName }}</span>
                <el-tag size="small" type="info" effect="plain">{{ data.compCode }}</el-tag>
              </div>
            </template>
          </el-tree>
        </el-card>

        <el-card shadow="never">
          <template #header><strong style="font-size:13px">组织调动台账（{{ transfers.length }} 条）</strong></template>
          <el-table :data="transfers" border size="small" empty-text="暂无组织调动记录">
            <el-table-column prop="compName" label="调动单位" width="130" />
            <el-table-column label="上级变更" min-width="160">
              <template #default="{ row }">{{ row.oldParentName || '-' }} → <strong>{{ row.newParentName }}</strong></template>
            </el-table-column>
            <el-table-column prop="effectiveDate" label="生效日期" width="105" />
          </el-table>
        </el-card>
      </el-col>
    </el-row>

    <!-- 登记组织调动弹窗 (V-02) -->
    <el-dialog v-model="transferVisible" title="登记组织调动（按生效日期变更直属关系）" width="480px">
      <el-alert type="info" :closable="false" style="margin-bottom:12px"
        title="若生效日期为当天或之前，将立即刷新生效组织树，后续跨单位汇总按新归属校验直属下级与上下级冲突。" />
      <el-form :model="transferForm" label-width="95px" size="small">
        <el-form-item label="调动单位" required>
          <el-select v-model="transferForm.compId" style="width:100%">
            <el-option v-for="s in scopes.filter((x: any) => x.parentCompId)" :key="s.sourceCompId" :label="s.compName" :value="s.sourceCompId" />
          </el-select>
        </el-form-item>
        <el-form-item label="调入上级" required>
          <el-select v-model="transferForm.newParentCompId" style="width:100%">
            <el-option v-for="s in scopes" :key="s.sourceCompId" :label="s.compName" :value="s.sourceCompId" />
          </el-select>
        </el-form-item>
        <el-form-item label="生效日期" required>
          <el-date-picker v-model="transferForm.effectiveDate" type="date" value-format="YYYY-MM-DD" style="width:100%" />
        </el-form-item>
        <el-form-item label="调动原因">
          <el-input v-model="transferForm.reason" placeholder="例如：区域管网公司重组划转" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="transferVisible = false">取消</el-button>
        <el-button type="primary" @click="submitTransfer">保存组织调动</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api } from '../../api/client'
import { useSessionStore } from '../../stores/session'

const router = useRouter()
const session = useSessionStore()
const scopes = ref<any[]>([])
const transfers = ref<any[]>([])

const activeTask = computed(() =>
  session.tasks.find((t: any) => String(t.taskGid) === session.activeTaskGid)
)

async function loadAll() {
  const [sc, tr] = await Promise.all([
    api.get(`/tasks/${session.activeTaskGid}/scopes`),
    api.get(`/tasks/${session.activeTaskGid}/org-transfers`)
  ])
  scopes.value = (sc as any) || []
  transfers.value = (tr as any) || []
  await session.refreshOrgTree()
}

async function toggleScope(row: any) {
  try {
    await api.patch(`/tasks/${session.activeTaskGid}/scopes/${row.sourceCompId}`, {
      published: row.published,
      locked: row.locked
    })
    ElMessage.success(`已更新单位 ${row.compName} 任务范围状态`)
  } catch {
    await loadData()
  }
}

const transferVisible = ref(false)
const transferForm = reactive({
  compId: '',
  newParentCompId: '',
  effectiveDate: new Date().toISOString().slice(0, 10),
  reason: ''
})
function openTransferDialog() {
  const movable = scopes.value.filter((x: any) => x.parentCompId)
  transferForm.compId = movable[0]?.sourceCompId || ''
  transferForm.newParentCompId = scopes.value[0]?.sourceCompId || ''
  transferForm.effectiveDate = new Date().toISOString().slice(0, 10)
  transferForm.reason = ''
  transferVisible.value = true
}
async function submitTransfer() {
  await api.post(`/tasks/${session.activeTaskGid}/org-transfers`, transferForm)
  ElMessage.success('组织调动已登记并刷新生效组织树')
  transferVisible.value = false
  await loadAll()
}

onMounted(loadAll)
</script>
