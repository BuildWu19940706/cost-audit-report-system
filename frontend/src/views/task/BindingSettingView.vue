<template>
  <el-card shadow="never">
    <div class="card-toolbar">
      <div>
        <strong>报送数据设置</strong>
        <span style="font-size:12px;color:#64748b;margin-left:8px">
          同任务同资料全部数据版本与单位统一绑定；支持填报类及只读查询类最新已发布模板（两类严格隔离，禁止跨类换版）。
        </span>
      </div>
      <div style="display:flex;gap:8px">
        <el-button size="small" @click="loadData">刷新</el-button>
        <el-button size="small" type="primary" @click="openNewMaterial">+ 新增报表资料</el-button>
        <el-button size="small" type="success" plain @click="router.push('/compile')">进入数据编制 →</el-button>
      </div>
    </div>

    <el-table v-loading="loadingList" :data="bindings" border stripe size="small">
      <el-table-column prop="costMonitorId" label="资料编码" width="90" />
      <el-table-column label="资料名称" min-width="220">
        <template #default="{ row }">
          <span>{{ row.materialName }}</span>
          <el-tag v-if="row.queryOnly" size="small" type="success" effect="plain" style="margin-left:6px">查询表</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="对应模板与版本" min-width="230">
        <template #default="{ row }">
          <template v-if="row.bindingGid">
            <span>{{ row.tmplName }}</span>
            <el-tag size="small" type="success" style="margin-left:6px">V{{ row.versionNo }}</el-tag>
            <el-tag v-if="row.hasNewerVersion" size="small" type="warning" style="margin-left:4px">有新版 V{{ row.latestVersionNo }}</el-tag>
          </template>
          <span v-else style="color:#94a3b8">未绑定模板</span>
        </template>
      </el-table-column>
      <el-table-column label="数据块" width="160">
        <template #default="{ row }">
          <template v-if="row.blockCount">
            <el-tag size="small" :type="row.queryOnly ? 'success' : 'info'">{{ row.blockCount }} 个数据块</el-tag>
            <div style="font-size:11px;color:#64748b;margin-top:2px">{{ (row.blockNames || []).join(' / ') }}</div>
          </template>
          <span v-else style="color:#94a3b8">-</span>
        </template>
      </el-table-column>
      <el-table-column label="编报/适用单位" width="110" align="center">
        <template #default="{ row }">{{ row.scopeCompIds?.length || 0 }} 家</template>
      </el-table-column>
      <el-table-column label="提报强校验" width="95" align="center">
        <template #default="{ row }">
          <el-switch v-if="row.bindingGid && !row.queryOnly" v-model="row.requireValidation" size="small" @change="toggleValidation(row)" />
          <span v-else style="color:#94a3b8">-</span>
        </template>
      </el-table-column>
      <el-table-column label="办理边界" width="95" align="center">
        <template #default="{ row }">
          <el-tag v-if="row.queryOnly" size="small" type="success" effect="plain">只读查询</el-tag>
          <el-tag v-else size="small" effect="plain">整表统一</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="210" fixed="right">
        <template #default="{ row }">
          <el-button v-if="!row.bindingGid" link type="primary" size="small" @click="openBind(row)">首次绑定模板</el-button>
          <template v-else>
            <el-button link type="warning" size="small" @click="openRebind(row)">换版预检</el-button>
            <el-button link type="primary" size="small" @click="openScopeEdit(row)">编报单位</el-button>
          </template>
        </template>
      </el-table-column>
    </el-table>
  </el-card>

  <!-- 新增报表资料弹窗 (S-01) -->
  <el-dialog v-model="newMatVisible" title="新增报送报表资料" width="540px">
    <el-form :model="newMatForm" label-width="115px" size="small">
      <el-form-item label="资料编码" required>
        <el-input v-model="newMatForm.costMonitorId" placeholder="例如 表5-1 或 MAT_01" />
      </el-form-item>
      <el-form-item label="资料名称" required>
        <el-input v-model="newMatForm.materialName" placeholder="例如 补充管输成本明细表" />
      </el-form-item>
      <el-form-item label="目录分组">
        <el-input v-model="newMatForm.labelName" placeholder="例如 101 调查表" />
      </el-form-item>
      <el-form-item label="选用已发布模板" required>
        <el-select v-model="newMatForm.tmplVersionGid" filterable style="width:100%" placeholder="选择最新已发布模板（含填报类与查询表）" @change="onNewTemplateChange">
          <el-option
            v-for="t in publishedTemplates"
            :key="t.latestVersionGid"
            :label="`[${templateTypeLabel(t)}] ${t.tmplName} (${t.tmplCode} · V${t.latestVersionNo} · ${t.blockCount}块)`"
            :value="String(t.latestVersionGid)"
          />
        </el-select>
      </el-form-item>
      <el-alert
        v-if="newMatIsQuery"
        type="success"
        :closable="false"
        show-icon
        style="margin-bottom:12px"
        title="已选择查询表模板：登记后将在「数据编制与填报」中穿透展示，仅支持只读查询与导出，不参与提报审批。"
      />
      <el-form-item :label="newMatIsQuery ? '适用查看单位' : '编报单位范围'">
        <el-select v-model="newMatForm.scopeCompIds" multiple style="width:100%">
          <el-option v-for="s in taskScopes" :key="s.sourceCompId" :label="s.compName" :value="s.sourceCompId" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="!newMatIsQuery" label="提报前强校验">
        <el-switch v-model="newMatForm.requireValidation" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="newMatVisible = false">取消</el-button>
      <el-button type="primary" @click="submitNewMaterial">登记资料并初始化实例</el-button>
    </template>
  </el-dialog>

  <!-- 首次绑定弹窗 -->
  <el-dialog v-model="bindVisible" :title="`首次绑定模板：${currentRow?.materialName || ''}`" width="540px">
    <el-form label-width="115px" size="small">
      <el-form-item label="最新已发布模板" required>
        <el-select v-model="bindForm.tmplVersionGid" filterable style="width:100%" placeholder="选择最新已发布模板（含填报类与查询表）">
          <el-option
            v-for="t in publishedTemplates"
            :key="t.latestVersionGid"
            :label="`[${templateTypeLabel(t)}] ${t.tmplName} (${t.tmplCode} · V${t.latestVersionNo})`"
            :value="String(t.latestVersionGid)"
          />
        </el-select>
      </el-form-item>
      <el-alert
        v-if="bindFormIsQuery"
        type="success"
        :closable="false"
        show-icon
        style="margin-bottom:12px"
        title="该资料将绑定为只读查询类资料，在「数据编制与填报」穿透后仅保留查询与导出能力。"
      />
      <el-form-item :label="bindFormIsQuery ? '适用查看单位' : '编报单位范围'">
        <el-select v-model="bindForm.scopeCompIds" multiple style="width:100%">
          <el-option v-for="s in taskScopes" :key="s.sourceCompId" :label="s.compName" :value="s.sourceCompId" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="!bindFormIsQuery" label="提报前强校验">
        <el-switch v-model="bindForm.requireValidation" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="bindVisible = false">取消</el-button>
      <el-button type="primary" @click="submitInitialBind">确认绑定并初始化实例</el-button>
    </template>
  </el-dialog>

  <!-- 换版风险预检弹窗 (S-03 增强详情) -->
  <el-dialog v-model="rebindVisible" :title="currentRow?.queryOnly ? '查询表模板换版确认（无数据迁移与审批重置）' : '整表模板换版影响预检与风险确认'" width="720px">
    <el-form label-width="115px" size="small" style="margin-bottom:12px">
      <el-form-item label="目标最新模板">
        <el-select v-model="rebindTargetVerGid" filterable style="width:72%" @change="runPreview">
          <el-option
            v-for="t in rebindCandidateTemplates"
            :key="t.latestVersionGid"
            :label="`[${templateTypeLabel(t)}] ${t.tmplName} (${t.tmplCode} · V${t.latestVersionNo})`"
            :value="String(t.latestVersionGid)"
          />
        </el-select>
        <el-button style="margin-left:8px" @click="runPreview">重新预检</el-button>
      </el-form-item>
    </el-form>

    <div v-if="previewResult">
      <el-alert
        :type="previewResult.canAdopt ? (previewResult.queryOnly ? 'info' : 'warning') : 'error'"
        :closable="false"
        :title="previewResult.riskSummary"
        style="margin-bottom:12px"
      />
      <el-descriptions :column="2" border size="small" style="margin-bottom:12px">
        <el-descriptions-item label="版本切换">V{{ previewResult.fromVersionNo }} → V{{ previewResult.toVersionNo }}</el-descriptions-item>
        <el-descriptions-item :label="previewResult.queryOnly ? '受影响查询实例' : '受影响实例 / 重置审批'">
          {{ previewResult.queryOnly ? `${previewResult.affectedInstanceCount} 份（不重置审批）` : `${previewResult.affectedInstanceCount} 份 / ${previewResult.approvalResetCount} 份` }}
        </el-descriptions-item>
        <el-descriptions-item label="涉及数据版本">{{ (previewResult.affectedVersionNames || []).join('、') || '-' }}</el-descriptions-item>
        <el-descriptions-item label="涉及实例单位">{{ (previewResult.scopeOrgNames || []).join('、') || '-' }}</el-descriptions-item>
        <el-descriptions-item :label="previewResult.queryOnly ? '配置的适用单位' : '配置的编报单位'" :span="2">{{ (previewResult.applicableOrgNames || []).join('、') || '-' }}</el-descriptions-item>
      </el-descriptions>

      <div v-if="previewResult.frozenBlockers?.length" style="margin-bottom:12px">
        <div style="font-weight:600;color:#dc2626;margin-bottom:6px">冻结阻断清单（须先解冻或单独重开目标报表后才能换版）：</div>
        <el-table :data="previewResult.frozenBlockers" border size="small">
          <el-table-column prop="versionName" label="数据版本" width="135" />
          <el-table-column prop="sourceCompId" label="编报单位" width="120" />
          <el-table-column prop="reason" label="阻断原因" />
        </el-table>
      </div>

      <div v-if="previewResult.diff?.notes?.length">
        <div style="font-weight:600;margin-bottom:6px">{{ previewResult.queryOnly ? '查询字段变更明细：' : '字段兼容迁移决策明细：' }}</div>
        <ul style="margin:0;padding-left:18px;font-size:13px;color:#334155">
          <li v-for="(n, idx) in previewResult.diff.notes" :key="idx">{{ n }}</li>
        </ul>
      </div>
    </div>

    <template #footer>
      <el-button @click="rebindVisible = false">取消（维持原版本）</el-button>
      <el-button :type="previewResult?.queryOnly ? 'primary' : 'danger'" :disabled="!previewResult?.canAdopt" @click="confirmAdopt">
        {{ previewResult?.queryOnly ? '确认切换查询模板版本' : '确认换版迁移并重置审批为草稿' }}
      </el-button>
    </template>
  </el-dialog>

  <!-- 编报单位编辑弹窗 -->
  <el-dialog v-model="scopeVisible" title="配置资料编报单位" width="460px">
    <el-select v-model="editScopeCompIds" multiple style="width:100%">
      <el-option v-for="s in taskScopes" :key="s.sourceCompId" :label="s.compName" :value="s.sourceCompId" />
    </el-select>
    <template #footer>
      <el-button @click="scopeVisible = false">取消</el-button>
      <el-button type="primary" @click="saveScopeEdit">保存</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../../api/client'
import { useSessionStore } from '../../stores/session'

const router = useRouter()
const session = useSessionStore()
const bindings = ref<any[]>([])
const loadingList = ref(false)
let listRequest = 0
const allTemplates = ref<any[]>([])
const taskScopes = ref<any[]>([])
const publishedTemplates = computed(() =>
  allTemplates.value.filter((t) => t.latestVersionGid)
)
function isQueryTemplateObj(t: any) {
  return Boolean(t?.queryOnly || t?.primaryTableType === 'QUERY')
}
function isQueryVersionGid(verGid: string) {
  const t = publishedTemplates.value.find((x) => String(x.latestVersionGid) === String(verGid))
  return isQueryTemplateObj(t)
}
function templateTypeLabel(t: any) {
  return ({ DIMENSION: '维度表', DETAIL: '明细表', QUERY: '查询表', MULTI: '多数据块' } as any)[t?.primaryTableType] || t?.primaryTableType || ''
}

const currentRow = ref<any>(null)
const bindVisible = ref(false)
const bindForm = reactive({ tmplVersionGid: '', scopeCompIds: [] as string[], requireValidation: false })
const bindFormIsQuery = computed(() => isQueryVersionGid(bindForm.tmplVersionGid))

const newMatVisible = ref(false)
const newMatForm = reactive({
  costMonitorId: '',
  materialName: '',
  labelName: '101 调查表',
  tmplVersionGid: '',
  scopeCompIds: [] as string[],
  requireValidation: false
})
const newMatIsQuery = computed(() => isQueryVersionGid(newMatForm.tmplVersionGid))

const rebindVisible = ref(false)
const rebindTargetVerGid = ref('')
const previewResult = ref<any>(null)
const rebindCandidateTemplates = computed(() =>
  publishedTemplates.value.filter((t) => isQueryTemplateObj(t) === Boolean(currentRow.value?.queryOnly))
)

const scopeVisible = ref(false)
const editScopeCompIds = ref<string[]>([])

async function loadData() {
  const request = ++listRequest
  loadingList.value = true
  try {
    const [bindingList, templates, scopes]: any = await Promise.all([
      api.get(`/tasks/${session.activeTaskGid}/bindings`),
      api.get('/templates'),
      api.get(`/tasks/${session.activeTaskGid}/scopes`)
    ])
    if (request !== listRequest) return
    bindings.value = bindingList
    allTemplates.value = templates
    taskScopes.value = scopes
  } finally {
    if (request === listRequest) loadingList.value = false
  }
}

function onNewTemplateChange(verGid: string) {
  const isQ = isQueryVersionGid(verGid)
  if (isQ) {
    newMatForm.requireValidation = false
    if (!newMatForm.labelName || newMatForm.labelName === '101 调查表') {
      newMatForm.labelName = '201 查询报表'
    }
  } else if (newMatForm.labelName === '201 查询报表') {
    newMatForm.labelName = '101 调查表'
  }
}

function openNewMaterial() {
  newMatForm.costMonitorId = ''
  newMatForm.materialName = ''
  newMatForm.tmplVersionGid = publishedTemplates.value[0] ? String(publishedTemplates.value[0].latestVersionGid) : ''
  newMatForm.labelName = isQueryVersionGid(newMatForm.tmplVersionGid) ? '201 查询报表' : '101 调查表'
  newMatForm.scopeCompIds = taskScopes.value.map((s) => s.sourceCompId)
  newMatForm.requireValidation = false
  newMatVisible.value = true
}
async function submitNewMaterial() {
  newMatForm.costMonitorId = newMatForm.costMonitorId.trim()
  newMatForm.materialName = newMatForm.materialName.trim()
  if (!newMatForm.costMonitorId || !newMatForm.materialName || !newMatForm.tmplVersionGid) {
    return ElMessageBox.alert('请填写资料编码和名称，并选择已发布模板。', '资料信息不完整', { type: 'warning' })
  }
  await api.post(`/tasks/${session.activeTaskGid}/materials`, newMatForm)
  ElMessage.success('报表资料已登记并初始化全部数据版本与编报单位实例')
  newMatVisible.value = false
  await loadData()
}

function openBind(row: any) {
  currentRow.value = row
  bindForm.tmplVersionGid = ''
  bindForm.scopeCompIds = taskScopes.value.map((s) => s.sourceCompId)
  bindForm.requireValidation = false
  bindVisible.value = true
}
async function submitInitialBind() {
  if (!bindForm.tmplVersionGid) {
    return ElMessageBox.alert('请选择要绑定的已发布模板。', '缺少模板', { type: 'warning' })
  }
  await api.post(`/tasks/${session.activeTaskGid}/bindings`, {
    sourceIndexGid: currentRow.value.sourceIndexGid,
    tmplVersionGid: bindForm.tmplVersionGid,
    scopeCompIds: bindForm.scopeCompIds,
    requireValidation: bindForm.requireValidation
  })
  ElMessage.success('绑定成功并已初始化各单位资料实例')
  bindVisible.value = false
  await loadData()
}

async function toggleValidation(row: any) {
  const nextVal = row.requireValidation
  try {
    await api.patch(`/bindings/${row.bindingGid}`, { requireValidation: nextVal })
    ElMessage.success('已更新提报前强校验开关')
  } catch {
    row.requireValidation = !nextVal
  }
}

function openRebind(row: any) {
  currentRow.value = row
  rebindTargetVerGid.value = row.latestVersionGid ? String(row.latestVersionGid) : ''
  previewResult.value = null
  rebindVisible.value = true
  if (rebindTargetVerGid.value && rebindTargetVerGid.value !== String(row.tmplVersionGid)) {
    runPreview()
  }
}
async function runPreview() {
  if (!rebindTargetVerGid.value) return
  previewResult.value = (await api.post(`/bindings/${currentRow.value.bindingGid}/preview`, {
    targetVersionGid: rebindTargetVerGid.value
  })) as any
}
async function confirmAdopt() {
  const res: any = await api.post(`/bindings/${currentRow.value.bindingGid}/adopt`, {
    migrationGid: previewResult.value.migrationGid
  })
  ElMessage.success(
    res.queryOnly
      ? `查询模板换版成功：已同步更新 ${res.migratedInstances} 份查询资料实例`
      : `换版成功：共迁移 ${res.migratedInstances} 份实例，审批状态已重置为草稿`
  )
  rebindVisible.value = false
  await loadData()
}

function openScopeEdit(row: any) {
  currentRow.value = row
  editScopeCompIds.value = [...(row.scopeCompIds || [])]
  scopeVisible.value = true
}
async function saveScopeEdit() {
  await api.patch(`/bindings/${currentRow.value.bindingGid}`, { scopeCompIds: editScopeCompIds.value })
  ElMessage.success('编报单位范围已更新')
  scopeVisible.value = false
  await loadData()
}

onMounted(loadData)
</script>
