<template>
  <el-card shadow="never">
    <div class="card-toolbar">
      <div>
        <strong>监审数据版本管理</strong>
        <span style="font-size:12px;color:#64748b;margin-left:10px">
          报表模板由任务统一绑定；复制版本完整拷贝当前保存值（含汇总与人工调整），新版本从草稿独立审批。
        </span>
      </div>
      <div style="display:flex;gap:8px">
        <el-button size="small" @click="loadList">刷新</el-button>
        <el-button type="primary" size="small" @click="openCopy">+ 复制新增数据版本</el-button>
      </div>
    </div>

    <el-table v-loading="loadingList" :data="session.dataVersions" border stripe size="small">
      <el-table-column prop="calVersion" label="版本编码" width="95" />
      <el-table-column prop="versionName" label="数据版本名称" min-width="180" />
      <el-table-column label="复制来源" width="160">
        <template #default="{ row }">
          {{ row.copiedFromVersionName || (row.copiedFromVersionGid ? `版本#${row.copiedFromVersionGid}` : '任务基础版本') }}
        </template>
      </el-table-column>
      <el-table-column prop="instanceCount" label="实例数量" width="95" align="center" />
      <el-table-column label="初始化状态" width="105" align="center">
        <template #default="{ row }">
          <el-tag :type="row.copyState === 'READY' ? 'success' : 'warning'" size="small">
            {{ row.copyState === 'READY' ? '可用' : row.copyState }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="冻结状态" width="100" align="center">
        <template #default="{ row }">
          <el-tag :type="row.frozen ? 'danger' : 'success'" size="small" effect="plain">
            {{ row.frozen ? '已冻结' : '未冻结' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="detailDesc" label="说明" min-width="160" />
      <el-table-column label="操作" width="160" align="center" fixed="right">
        <template #default="{ row }">
          <el-button v-if="!row.frozen" link type="danger" size="small" @click="setFreeze(row, true)">整版本冻结</el-button>
          <el-button v-else link type="success" size="small" @click="setFreeze(row, false)">解除冻结</el-button>
        </template>
      </el-table-column>
    </el-table>
  </el-card>

  <el-dialog v-model="copyVisible" title="复制新增监审数据版本" width="480px">
    <el-alert
      type="info"
      :closable="false"
      style="margin-bottom:12px"
      title="复制来源版本当前保存值（含已汇总金额及人工调整，新版本填报页支持复核沿用）；新实例从草稿开始，独立审批与获取取数资格。"
    />
    <el-form :model="copyForm" label-width="105px" size="small">
      <el-form-item label="复制来源版本" required>
        <el-select v-model="copyForm.fromVersionGid" style="width:100%">
          <el-option v-for="v in session.dataVersions" :key="v.dataVersionGid" :label="`${v.calVersion} · ${v.versionName}`" :value="String(v.dataVersionGid)" />
        </el-select>
      </el-form-item>
      <el-form-item label="新版本编码" required><el-input v-model="copyForm.calVersion" placeholder="例如 D2" /></el-form-item>
      <el-form-item label="新版本名称" required><el-input v-model="copyForm.versionName" placeholder="例如 D2-正式上报版" /></el-form-item>
      <el-form-item label="版本说明"><el-input v-model="copyForm.detailDesc" placeholder="可选" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="copyVisible = false">取消</el-button>
      <el-button type="primary" :loading="copying" @click="doCopy">确认复制创建</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../../api/client'
import { confirmAction } from '../../utils/confirmAction'
import { useSessionStore } from '../../stores/session'

const session = useSessionStore()
const copyVisible = ref(false)
const copying = ref(false)
const copyForm = reactive({ fromVersionGid: '', calVersion: '', versionName: '', detailDesc: '' })

function openCopy() {
  const n = session.dataVersions.length + 1
  copyForm.fromVersionGid = session.activeDataVersionGid || String(session.dataVersions[0]?.dataVersionGid || '')
  copyForm.calVersion = `D${n}`
  copyForm.versionName = `D${n}-调整版本`
  copyForm.detailDesc = ''
  copyVisible.value = true
}

const loadingList = ref(false)
async function loadList() {
  loadingList.value = true
  try {
    await session.loadDataVersions()
  } finally {
    loadingList.value = false
  }
}

async function setFreeze(row: any, freeze: boolean) {
  const action = freeze ? '冻结' : '解冻'
  if (!await confirmAction(`确认${action}「${row.versionName}」吗？此操作将影响该版本下全部编报单位。`, `整版本${action}`)) return
  await api.post(`/data-versions/${row.dataVersionGid}/${freeze ? 'freeze' : 'unfreeze'}`)
  ElMessage.success(freeze ? '整套数据版本已冻结（如需编辑单张报表可前往数据编制单独重开）' : '已解除数据版本冻结')
  await loadList()
}

async function doCopy() {
  copying.value = true
  try {
    const res: any = await api.post(`/tasks/${session.activeTaskGid}/data-versions/copy`, copyForm)
    ElMessage.success(`复制成功：共复制 ${res.copiedInstances} 份实例、${res.copiedRows} 行数据`)
    copyVisible.value = false
    await loadList()
  } finally {
    copying.value = false
  }
}

onMounted(loadList)
</script>
