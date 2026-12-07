<template>
  <div>
    <el-alert
      type="info"
      show-icon
      :closable="false"
      style="margin-bottom:14px"
      title="模型发布将草稿固定为不可变版本；已有监审任务的绑定不会自动升级，需在「报送数据设置」中执行影响预检并确认换版。"
    />

    <el-card shadow="never" style="margin-bottom:16px">
      <div class="card-toolbar">
        <strong>待发布草稿（{{ drafts.length }}）</strong>
        <div style="display:flex;gap:8px">
          <el-button size="small" @click="loadOverview">刷新</el-button>
          <el-button size="small" type="primary" plain @click="router.push('/bindings')">前往报送数据设置 →</el-button>
        </div>
      </div>

      <el-table :data="drafts" border stripe size="small" empty-text="当前没有待发布草稿，可在「报表模板库」中新建或创建调整草稿。">
        <el-table-column prop="tmplCode" label="模板编码" width="175" />
        <el-table-column prop="tmplName" label="模板名称" min-width="220" />
        <el-table-column label="草稿版本" width="100" align="center">
          <template #default="{ row }"><el-tag type="warning" size="small">V{{ row.versionNo }} 草稿</el-tag></template>
        </el-table-column>
        <el-table-column label="当前最新发布" width="110" align="center">
          <template #default="{ row }">{{ row.latestVersionNo ? `V${row.latestVersionNo}` : '尚无' }}</template>
        </el-table-column>
        <el-table-column label="块 / 字段 / 项目" width="135" align="center">
          <template #default="{ row }">{{ row.blockCount }} / {{ row.fieldCount }} / {{ row.itemCount }}</template>
        </el-table-column>
        <el-table-column label="操作" width="210" align="center" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="router.push({ path: '/templates', query: { openVersionGid: String(row.tmplVersionGid) } })">
              检查设计
            </el-button>
            <el-button link type="success" size="small" @click="confirmPublish(row)">发布不可变版本</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card shadow="never">
      <div class="card-toolbar">
        <strong>已发布模型版本台账（{{ published.length }}）</strong>
        <el-input v-model="pubSearch" placeholder="按模板名称/编码过滤" clearable size="small" style="width:220px" />
      </div>

      <el-table :data="filteredPublished" border stripe size="small" max-height="440">
        <el-table-column prop="tmplCode" label="模板编码" width="175" />
        <el-table-column prop="tmplName" label="模板名称" min-width="220" />
        <el-table-column label="版本号" width="115" align="center">
          <template #default="{ row }">
            <el-tag :type="row.isLatest ? 'success' : 'info'" size="small">V{{ row.versionNo }}</el-tag>
            <span v-if="row.isLatest" style="font-size:11px;color:#16a34a;margin-left:4px">最新</span>
          </template>
        </el-table-column>
        <el-table-column label="任务采用情况" width="130" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.boundCount > 0" type="primary" size="small">已采用 ({{ row.boundCount }})</el-tag>
            <span v-else style="color:#94a3b8">尚未采用</span>
          </template>
        </el-table-column>
        <el-table-column prop="publishedBy" label="发布人" width="110" />
        <el-table-column prop="publishedAt" label="发布时间" width="190" />
        <el-table-column label="查看" width="90" align="center">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="router.push({ path: '/templates', query: { openVersionGid: String(row.tmplVersionGid) } })">
              查看定义
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../../api/client'

const router = useRouter()
const drafts = ref<any[]>([])
const published = ref<any[]>([])
const pubSearch = ref('')

const filteredPublished = computed(() => {
  const kw = pubSearch.value.trim().toLowerCase()
  if (!kw) return published.value
  return published.value.filter(
    (x) => String(x.tmplName || '').toLowerCase().includes(kw) || String(x.tmplCode || '').toLowerCase().includes(kw)
  )
})

async function loadOverview() {
  const res: any = await api.get('/templates/publish-overview')
  drafts.value = res.drafts || []
  published.value = res.published || []
}

async function confirmPublish(row: any) {
  await ElMessageBox.confirm(
    `确定发布模板「${row.tmplName}」V${row.versionNo} 吗？发布前将自动执行结构与循环依赖检查。`,
    '发布模型确认',
    { confirmButtonText: '确认发布', cancelButtonText: '取消', type: 'info' }
  )
  await api.post(`/templates/versions/${row.tmplVersionGid}/publish`, { expectedDraftRev: row.draftRev })
  ElMessage.success(`模板「${row.tmplName}」V${row.versionNo} 已成功发布`)
  await loadOverview()
}

onMounted(loadOverview)
</script>
