<template>
  <div class="binding-page">
    <el-alert
      type="info"
      show-icon
      :closable="false"
      class="binding-notice"
      title="同任务同资料全部数据版本与单位统一绑定；支持填报类及只读查询类最新已发布模板（两类严格隔离，禁止跨类换版）。"
    />

    <!-- 紧凑状态概览条（兼作一键筛选） -->
    <div class="rpt-kpi-strip binding-kpi-strip" role="group" aria-label="报送资料绑定状态快速筛选">
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': statusFilter === 'ALL' }"
        :aria-pressed="statusFilter === 'ALL'"
        @click="statusFilter = 'ALL'"
      >
        <span class="rpt-kpi-label">全部资料</span>
        <span class="rpt-kpi-value">{{ bindings.length }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': statusFilter === 'BOUND' }"
        :aria-pressed="statusFilter === 'BOUND'"
        @click="statusFilter = 'BOUND'"
      >
        <span class="rpt-kpi-label">已绑定模板</span>
        <span class="rpt-kpi-value kpi-normal">{{ boundCount }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': statusFilter === 'UNBOUND' }"
        :aria-pressed="statusFilter === 'UNBOUND'"
        @click="statusFilter = 'UNBOUND'"
      >
        <span class="rpt-kpi-label">待首次绑定</span>
        <span class="rpt-kpi-value kpi-exceed">{{ unboundCount }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': statusFilter === 'UPGRADABLE' }"
        :aria-pressed="statusFilter === 'UPGRADABLE'"
        @click="statusFilter = 'UPGRADABLE'"
      >
        <span class="rpt-kpi-label">有新版本可换版</span>
        <span class="rpt-kpi-value kpi-warning">{{ upgradableCount }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': statusFilter === 'QUERY' }"
        :aria-pressed="statusFilter === 'QUERY'"
        @click="statusFilter = 'QUERY'"
      >
        <span class="rpt-kpi-label">只读查询资料</span>
        <span class="rpt-kpi-value kpi-approved">{{ queryOnlyCount }}</span>
      </button>
    </div>

    <el-card shadow="never" class="binding-card">
      <div class="rpt-toolbar">
        <div class="rpt-toolbar-group">
          <el-input
            v-model="keyword"
            placeholder="搜索资料编码、资料名称或模板名称"
            aria-label="搜索资料编码、资料名称或模板名称"
            clearable
            size="small"
            class="binding-search-input"
          />
          <el-button v-if="hasFilter" size="small" link type="info" @click="resetFilters">
            清空筛选
          </el-button>
          <span class="rpt-secondary">
            共 <strong class="rpt-num-inline">{{ filteredBindings.length }}</strong> 项
            <template v-if="filteredBindings.length !== bindings.length">
              （筛选自 {{ bindings.length }} 项）
            </template>
          </span>
        </div>

        <div class="rpt-toolbar-group">
          <el-button size="small" :loading="loadingList" @click="loadData">刷新</el-button>
          <el-button size="small" type="primary" plain @click="router.push('/compile')">进入数据编制 →</el-button>
          <el-button size="small" type="primary" @click="openNewMaterial">+ 新增报表资料</el-button>
        </div>
      </div>

      <el-table
        v-loading="loadingList"
        :data="filteredBindings"
        border
        stripe
        size="small"
        class="rpt-table--compact"
        max-height="calc(100vh - 305px)"
      >
        <el-table-column prop="costMonitorId" label="资料编码" width="110" show-overflow-tooltip>
          <template #default="{ row }"><span class="rpt-code">{{ row.costMonitorId }}</span></template>
        </el-table-column>
        <el-table-column label="资料名称" min-width="230" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="material-name-text">{{ row.materialName }}</span>
            <el-tag v-if="row.queryOnly" size="small" type="success" effect="plain" class="inline-tag">查询表</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="对应模板与版本" min-width="255" show-overflow-tooltip>
          <template #default="{ row }">
            <template v-if="row.bindingGid">
              <span>{{ row.tmplName }}</span>
              <span class="rpt-badge rpt-badge--approved rpt-num-inline inline-tag">V{{ row.versionNo }}</span>
              <span v-if="row.hasNewerVersion" class="rpt-badge rpt-badge--warning rpt-num-inline inline-tag">
                新版 V{{ row.latestVersionNo }}
              </span>
            </template>
            <span v-else class="rpt-muted">未绑定模板</span>
          </template>
        </el-table-column>
        <el-table-column label="数据块" width="180" show-overflow-tooltip>
          <template #default="{ row }">
            <template v-if="row.blockCount">
              <el-tag size="small" :type="row.queryOnly ? 'success' : 'info'" effect="plain">
                {{ row.blockCount }} 个数据块
              </el-tag>
              <div class="block-names-sub rpt-ellipsis" :title="(row.blockNames || []).join(' / ')">
                {{ (row.blockNames || []).join(' / ') }}
              </div>
            </template>
            <span v-else class="rpt-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="编报/适用单位" width="115" align="right">
          <template #default="{ row }">
            <span class="rpt-num">{{ row.scopeCompIds?.length || 0 }} 家</span>
          </template>
        </el-table-column>
        <el-table-column label="提报强校验" width="100" align="center">
          <template #default="{ row }">
            <el-switch
              v-if="row.bindingGid && !row.queryOnly"
              v-model="row.requireValidation"
              size="small"
              :aria-label="`切换 ${row.materialName} 提报强校验`"
              @change="toggleValidation(row)"
            />
            <span v-else class="rpt-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="上级代填下级" width="110" align="center">
          <template #default="{ row }">
            <el-switch
              v-if="row.bindingGid && !row.queryOnly"
              v-model="row.allowProxyFill"
              size="small"
              :aria-label="`切换 ${row.materialName} 上级代填下级`"
              @change="toggleProxyFill(row)"
            />
            <span v-else class="rpt-muted">-</span>
          </template>
        </el-table-column>
        <!-- @feature fill-workspace @rule AT84 -->
        <el-table-column label="按周期分份" width="105" align="center">
          <template #default="{ row }">
            <el-switch
              v-if="row.bindingGid && !row.queryOnly"
              v-model="row.isComAnn"
              size="small"
              :aria-label="`切换 ${row.materialName} 按周期分份`"
              @change="toggleIsComAnn(row)"
            />
            <span v-else class="rpt-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="办理边界" width="105" align="center">
          <template #default="{ row }">
            <span v-if="row.queryOnly" class="rpt-badge rpt-badge--normal">只读查询</span>
            <span v-else class="rpt-badge rpt-badge--approved">整表统一</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button v-if="!row.bindingGid" link type="primary" size="small" @click="openBind(row)">首次绑定模板</el-button>
            <template v-else>
              <el-button link type="warning" size="small" @click="openRebind(row)">换版预检</el-button>
              <el-button link type="primary" size="small" @click="openScopeEdit(row)">编报单位</el-button>
            </template>
          </template>
        </el-table-column>

        <template #empty>
          <div class="rpt-empty">
            <template v-if="hasFilter">
              <p class="rpt-empty-title">未找到匹配的报送资料</p>
              <p class="rpt-empty-desc">当前筛选条件下暂无记录，请调整关键词或清空筛选查看全部资料。</p>
              <div class="rpt-empty-actions">
                <el-button size="small" type="primary" plain @click="resetFilters">清空筛选</el-button>
              </div>
            </template>
            <template v-else>
              <p class="rpt-empty-title">暂无报送报表资料</p>
              <p class="rpt-empty-desc">点击右上角「+ 新增报表资料」登记资料并绑定最新已发布模板。</p>
              <div class="rpt-empty-actions">
                <el-button size="small" type="primary" @click="openNewMaterial">+ 新增报表资料</el-button>
              </div>
            </template>
          </div>
        </template>
      </el-table>
    </el-card>

    <!-- 新增报表资料弹窗 (S-01) -->
    <el-dialog
      v-model="newMatVisible"
      title="新增报送报表资料"
      width="560px"
      close-on-press-escape
      @opened="focusNewMatCode"
      @closed="resetNewMatValidation"
    >
      <el-form
        ref="newMatFormRef"
        :model="newMatForm"
        :rules="newMatRules"
        label-width="115px"
        size="small"
        @submit.prevent="submitNewMaterial"
      >
        <el-form-item label="资料编码" prop="costMonitorId">
          <el-input ref="newMatCodeRef" v-model="newMatForm.costMonitorId" placeholder="例如 表5-1 或 MAT_01" />
        </el-form-item>
        <el-form-item label="资料名称" prop="materialName">
          <el-input v-model="newMatForm.materialName" placeholder="例如 补充管输成本明细表" />
        </el-form-item>
        <el-form-item label="目录分组">
          <el-input v-model="newMatForm.labelName" placeholder="例如 101 调查表" />
        </el-form-item>
        <el-form-item label="选用已发布模板" prop="tmplVersionGid">
          <el-select
            v-model="newMatForm.tmplVersionGid"
            filterable
            style="width:100%"
            placeholder="选择最新已发布模板（含填报类与查询表）"
            @change="onNewTemplateChange"
          >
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
          class="dialog-alert"
          title="已选择查询表模板：登记后将在「数据编制与填报」中穿透展示，仅支持只读查询与导出，不参与提报审批。"
        />
        <el-form-item :label="newMatIsQuery ? '适用查看单位' : '编报单位范围'">
          <el-select v-model="newMatForm.scopeCompIds" multiple style="width:100%" placeholder="选择适用单位">
            <el-option v-for="s in taskScopes" :key="s.sourceCompId" :label="s.compName" :value="s.sourceCompId" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="!newMatIsQuery" label="提报前强校验">
          <el-switch v-model="newMatForm.requireValidation" />
        </el-form-item>
        <el-form-item v-if="!newMatIsQuery" label="允许上级代填下级">
          <el-switch v-model="newMatForm.allowProxyFill" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="newMatVisible = false">取消</el-button>
        <el-button type="primary" :loading="submittingNewMat" @click="submitNewMaterial">登记资料并初始化实例</el-button>
      </template>
    </el-dialog>

    <!-- 首次绑定弹窗 -->
    <el-dialog
      v-model="bindVisible"
      :title="`首次绑定模板：${currentRow?.materialName || ''}`"
      width="560px"
      close-on-press-escape
    >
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
          class="dialog-alert"
          title="该资料将绑定为只读查询类资料，在「数据编制与填报」穿透后仅保留查询与导出能力。"
        />
        <el-form-item :label="bindFormIsQuery ? '适用查看单位' : '编报单位范围'">
          <el-select v-model="bindForm.scopeCompIds" multiple style="width:100%" placeholder="选择适用单位">
            <el-option v-for="s in taskScopes" :key="s.sourceCompId" :label="s.compName" :value="s.sourceCompId" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="!bindFormIsQuery" label="提报前强校验">
          <el-switch v-model="bindForm.requireValidation" />
        </el-form-item>
        <el-form-item v-if="!bindFormIsQuery" label="允许上级代填下级">
          <el-switch v-model="bindForm.allowProxyFill" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="bindVisible = false">取消</el-button>
        <el-button type="primary" :loading="submittingBind" @click="submitInitialBind">确认绑定并初始化实例</el-button>
      </template>
    </el-dialog>

    <!-- 换版风险预检弹窗 (S-03 增强详情) -->
    <el-dialog
      v-model="rebindVisible"
      :title="currentRow?.queryOnly ? '查询表模板换版确认（无数据迁移与审批重置）' : '整表模板换版影响预检与风险确认'"
      width="740px"
      close-on-press-escape
    >
      <el-form label-width="115px" size="small" class="dialog-alert">
        <el-form-item label="目标最新模板">
          <el-select v-model="rebindTargetVerGid" filterable style="width:74%" @change="runPreview">
            <el-option
              v-for="t in rebindCandidateTemplates"
              :key="t.latestVersionGid"
              :label="`[${templateTypeLabel(t)}] ${t.tmplName} (${t.tmplCode} · V${t.latestVersionNo})`"
              :value="String(t.latestVersionGid)"
            />
          </el-select>
          <el-button style="margin-left:8px" :loading="previewingRebind" @click="runPreview">重新预检</el-button>
        </el-form-item>
      </el-form>

      <div v-if="previewResult">
        <el-alert
          :type="previewResult.canAdopt ? (previewResult.queryOnly ? 'info' : 'warning') : 'error'"
          :closable="false"
          :title="previewResult.riskSummary"
          class="dialog-alert"
        />
        <el-descriptions :column="2" border size="small" class="dialog-alert">
          <el-descriptions-item label="版本切换">
            <span class="rpt-num-inline">V{{ previewResult.fromVersionNo }} → V{{ previewResult.toVersionNo }}</span>
          </el-descriptions-item>
          <el-descriptions-item :label="previewResult.queryOnly ? '受影响查询实例' : '受影响实例 / 重置审批'">
            <span class="rpt-num-inline">
              {{ previewResult.queryOnly ? `${previewResult.affectedInstanceCount} 份（不重置审批）` : `${previewResult.affectedInstanceCount} 份 / ${previewResult.approvalResetCount} 份` }}
            </span>
          </el-descriptions-item>
          <el-descriptions-item label="涉及数据版本">{{ (previewResult.affectedVersionNames || []).join('、') || '-' }}</el-descriptions-item>
          <el-descriptions-item label="涉及实例单位">{{ (previewResult.scopeOrgNames || []).join('、') || '-' }}</el-descriptions-item>
          <el-descriptions-item :label="previewResult.queryOnly ? '配置的适用单位' : '配置的编报单位'" :span="2">
            {{ (previewResult.applicableOrgNames || []).join('、') || '-' }}
          </el-descriptions-item>
        </el-descriptions>

        <div v-if="previewResult.frozenBlockers?.length" class="dialog-alert">
          <div class="blocker-heading">冻结阻断清单（须先解冻或单独重开目标报表后才能换版）：</div>
          <el-table :data="previewResult.frozenBlockers" border size="small" max-height="200">
            <el-table-column prop="versionName" label="数据版本" width="140" />
            <el-table-column prop="sourceCompId" label="编报单位" width="125" />
            <el-table-column prop="reason" label="阻断原因" />
          </el-table>
        </div>

        <div v-if="previewResult.ruleRefBlockers?.length" class="dialog-alert">
          <div class="blocker-heading">取数规则缺失阻断清单（须先在目标版本保留同名规则或调整取数方案后才能换版）：</div>
          <ul class="diff-list">
            <li v-for="(rb, idx) in previewResult.ruleRefBlockers" :key="idx">{{ rb }}</li>
          </ul>
        </div>

        <div v-if="previewResult.diff?.notes?.length">
          <div class="diff-heading">{{ previewResult.queryOnly ? '查询字段变更明细：' : '字段兼容迁移决策明细：' }}</div>
          <ul class="diff-list">
            <li v-for="(n, idx) in previewResult.diff.notes" :key="idx">{{ n }}</li>
          </ul>
        </div>
      </div>

      <template #footer>
        <el-button @click="rebindVisible = false">取消（维持原版本）</el-button>
        <el-button
          :type="previewResult?.queryOnly ? 'primary' : 'danger'"
          :loading="adoptingRebind"
          :disabled="!previewResult?.canAdopt"
          @click="confirmAdopt"
        >
          {{ previewResult?.queryOnly ? '确认切换查询模板版本' : '确认换版迁移并重置审批为草稿' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 编报单位编辑弹窗 -->
    <el-dialog v-model="scopeVisible" title="配置资料编报单位" width="480px" close-on-press-escape>
      <el-select v-model="editScopeCompIds" multiple style="width:100%" placeholder="选择适用编报单位">
        <el-option v-for="s in taskScopes" :key="s.sourceCompId" :label="s.compName" :value="s.sourceCompId" />
      </el-select>
      <template #footer>
        <el-button @click="scopeVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingScope" @click="saveScopeEdit">保存编报单位</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import type { BindingRow, MigrationPreview, TaskScope, TemplateOption } from '../types'
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { taskApi } from '../api'
import { useContextStore } from '../../../stores/context.store'

const router = useRouter()
const context = useContextStore()
const bindings = ref<BindingRow[]>([])
const loadingList = ref(false)
let listRequest = 0
const allTemplates = ref<TemplateOption[]>([])
const taskScopes = ref<TaskScope[]>([])
const keyword = ref('')
const statusFilter = ref<'ALL' | 'BOUND' | 'UNBOUND' | 'UPGRADABLE' | 'QUERY'>('ALL')

const publishedTemplates = computed(() =>
  allTemplates.value.filter((t) => t.latestVersionGid)
)
const boundCount = computed(() => bindings.value.filter((b) => b.bindingGid).length)
const unboundCount = computed(() => bindings.value.filter((b) => !b.bindingGid).length)
const upgradableCount = computed(() => bindings.value.filter((b) => b.hasNewerVersion).length)
const queryOnlyCount = computed(() => bindings.value.filter((b) => b.queryOnly).length)
const hasFilter = computed(() => Boolean(keyword.value.trim() || statusFilter.value !== 'ALL'))

const filteredBindings = computed(() => {
  let list = bindings.value
  if (statusFilter.value === 'BOUND') list = list.filter((b) => b.bindingGid)
  else if (statusFilter.value === 'UNBOUND') list = list.filter((b) => !b.bindingGid)
  else if (statusFilter.value === 'UPGRADABLE') list = list.filter((b) => b.hasNewerVersion)
  else if (statusFilter.value === 'QUERY') list = list.filter((b) => b.queryOnly)
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return list
  return list.filter(
    (b) =>
      String(b.costMonitorId || '').toLowerCase().includes(kw) ||
      String(b.materialName || '').toLowerCase().includes(kw) ||
      String(b.tmplName || '').toLowerCase().includes(kw)
  )
})

function resetFilters() {
  keyword.value = ''
  statusFilter.value = 'ALL'
}

function isQueryTemplateObj(t?: TemplateOption) {
  return Boolean(t?.queryOnly || t?.primaryTableType === 'QUERY')
}
function isQueryVersionGid(verGid: string) {
  const t = publishedTemplates.value.find((x) => String(x.latestVersionGid) === String(verGid))
  return isQueryTemplateObj(t)
}
function templateTypeLabel(t: TemplateOption) {
  return ({ DIMENSION: '维度表', DETAIL: '明细表', QUERY: '查询表', MULTI: '多数据块' } as Record<string, string>)[t?.primaryTableType] || t?.primaryTableType || ''
}

const currentRow = ref<BindingRow | null>(null)
const bindVisible = ref(false)
const submittingBind = ref(false)
const bindForm = reactive({ tmplVersionGid: '', scopeCompIds: [] as string[], requireValidation: false, allowProxyFill: true })
const bindFormIsQuery = computed(() => isQueryVersionGid(bindForm.tmplVersionGid))

const newMatVisible = ref(false)
const submittingNewMat = ref(false)
const newMatFormRef = ref<FormInstance>()
const newMatCodeRef = ref<{ focus: () => void } | null>(null)
const newMatForm = reactive({
  costMonitorId: '',
  materialName: '',
  labelName: '101 调查表',
  tmplVersionGid: '',
  scopeCompIds: [] as string[],
  requireValidation: false,
  allowProxyFill: true
})
const newMatRules: FormRules = {
  costMonitorId: [{ required: true, message: '请输入资料编码，例如 表5-1 或 MAT_01', trigger: 'blur' }],
  materialName: [{ required: true, message: '请输入资料名称', trigger: 'blur' }],
  tmplVersionGid: [{ required: true, message: '请选择最新已发布模板', trigger: 'change' }]
}
const newMatIsQuery = computed(() => isQueryVersionGid(newMatForm.tmplVersionGid))

const rebindVisible = ref(false)
const previewingRebind = ref(false)
const adoptingRebind = ref(false)
const rebindTargetVerGid = ref('')
const previewResult = ref<MigrationPreview | null>(null)
const rebindCandidateTemplates = computed(() =>
  publishedTemplates.value.filter((t) => isQueryTemplateObj(t) === Boolean(currentRow.value?.queryOnly))
)

const scopeVisible = ref(false)
const savingScope = ref(false)
const editScopeCompIds = ref<string[]>([])

function focusNewMatCode() {
  newMatCodeRef.value?.focus()
}
function resetNewMatValidation() {
  newMatFormRef.value?.clearValidate()
}

async function loadData() {
  const request = ++listRequest
  loadingList.value = true
  try {
    const [bindingList, templates, scopes] = await Promise.all([
      taskApi.bindings(context.activeTaskGid),
      taskApi.templates(),
      taskApi.scopes(context.activeTaskGid)
    ])
    if (request !== listRequest) return
    bindings.value = bindingList
    allTemplates.value = templates
    taskScopes.value = scopes
  } catch (error) {
    if (request === listRequest) ElMessage.error(error instanceof Error ? error.message : '操作失败')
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
  newMatForm.allowProxyFill = true
  newMatVisible.value = true
}
async function submitNewMaterial() {
  newMatForm.costMonitorId = newMatForm.costMonitorId.trim()
  newMatForm.materialName = newMatForm.materialName.trim()
  if (newMatFormRef.value) {
    const valid = await newMatFormRef.value.validate().catch(() => false)
    if (!valid) return
  }
  if (!newMatForm.costMonitorId || !newMatForm.materialName || !newMatForm.tmplVersionGid) {
    ElMessageBox.alert('请填写资料编码和名称，并选择已发布模板。', '资料信息不完整', { type: 'warning' })
    return
  }
  submittingNewMat.value = true
  try {
    await taskApi.createMaterial(context.activeTaskGid, newMatForm)
    ElMessage.success('报表资料已登记并初始化全部数据版本与编报单位实例')
    newMatVisible.value = false
    await loadData()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  } finally {
    submittingNewMat.value = false
  }
}

function openBind(row: BindingRow) {
  currentRow.value = row
  bindForm.tmplVersionGid = ''
  bindForm.scopeCompIds = taskScopes.value.map((s) => s.sourceCompId)
  bindForm.requireValidation = false
  bindForm.allowProxyFill = true
  bindVisible.value = true
}
async function submitInitialBind() {
  if (!bindForm.tmplVersionGid) {
    ElMessageBox.alert('请选择要绑定的已发布模板。', '缺少模板', { type: 'warning' })
    return
  }
  if (!currentRow.value) return
  submittingBind.value = true
  try {
    await taskApi.bind(context.activeTaskGid, {
      sourceIndexGid: currentRow.value.sourceIndexGid,
      tmplVersionGid: bindForm.tmplVersionGid,
      scopeCompIds: bindForm.scopeCompIds,
      requireValidation: bindForm.requireValidation,
      allowProxyFill: bindForm.allowProxyFill
    })
    ElMessage.success('绑定成功并已初始化各单位资料实例')
    bindVisible.value = false
    await loadData()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  } finally {
    submittingBind.value = false
  }
}

async function toggleValidation(row: BindingRow) {
  if (!row.bindingGid) return
  const nextVal = row.requireValidation
  try {
    await taskApi.patch(row.bindingGid, { requireValidation: nextVal })
    ElMessage.success('已更新提报前强校验开关')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '更新失败')
    row.requireValidation = !nextVal
  }
}

async function toggleProxyFill(row: BindingRow) {
  if (!row.bindingGid) return
  const nextVal = row.allowProxyFill
  try {
    await taskApi.patch(row.bindingGid, { allowProxyFill: nextVal })
    ElMessage.success(nextVal ? '已允许上级代填下级数据' : '已禁止上级代填下级数据')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '更新失败')
    row.allowProxyFill = !nextVal
  }
}

async function toggleIsComAnn(row: BindingRow) {
  if (!row.bindingGid) return
  const nextVal = row.isComAnn
  if (nextVal && row.hasBusinessData) {
    try {
      await ElMessageBox.confirm(
        '切换为按周期分份后，现有数据将原地保留为末年（2025）数据，之后可按年份分别填报。确认继续？',
        '确认按周期分份',
        { type: 'warning', confirmButtonText: '确认切换', cancelButtonText: '取消' }
      )
    } catch {
      row.isComAnn = !nextVal
      return
    }
  }
  try {
    await taskApi.patch(row.bindingGid, { isComAnn: nextVal })
    ElMessage.success(nextVal ? '已切换为按周期分份' : '已切换为整期一份')
  } catch (error) {
    row.isComAnn = !nextVal
    ElMessage.error(error instanceof Error ? error.message : '切换失败')
  }
}

let previewSequence = 0
function openRebind(row: BindingRow) {
  ++previewSequence
  previewingRebind.value = false
  currentRow.value = row
  rebindTargetVerGid.value = row.latestVersionGid ? String(row.latestVersionGid) : ''
  previewResult.value = null
  rebindVisible.value = true
  if (rebindTargetVerGid.value && rebindTargetVerGid.value !== String(row.tmplVersionGid)) {
    runPreview()
  }
}
async function runPreview() {
  const sequence = ++previewSequence
  previewResult.value = null
  if (!currentRow.value?.bindingGid || !rebindTargetVerGid.value) return
  previewingRebind.value = true
  try {
    const result = await taskApi.preview(currentRow.value.bindingGid, {
      targetVersionGid: rebindTargetVerGid.value
    })
    if (sequence === previewSequence) previewResult.value = result
  } catch (error) {
    if (sequence === previewSequence) ElMessage.error(error instanceof Error ? error.message : '操作失败')
  } finally {
    if (sequence === previewSequence) previewingRebind.value = false
  }
}
async function confirmAdopt() {
  if (!currentRow.value?.bindingGid || !previewResult.value?.canAdopt) return
  adoptingRebind.value = true
  try {
    const res = await taskApi.adopt(currentRow.value.bindingGid, {
      migrationGid: previewResult.value.migrationGid
    })
    ElMessage.success(
      res.queryOnly
        ? `查询模板换版成功：已同步更新 ${res.migratedInstances} 份查询资料实例`
        : `换版成功：共迁移 ${res.migratedInstances} 份实例，审批状态已重置为草稿`
    )
    rebindVisible.value = false
    await loadData()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  } finally {
    adoptingRebind.value = false
  }
}

function openScopeEdit(row: BindingRow) {
  currentRow.value = row
  editScopeCompIds.value = [...(row.scopeCompIds || [])]
  scopeVisible.value = true
}
async function saveScopeEdit() {
  if (!currentRow.value?.bindingGid) return
  savingScope.value = true
  try {
    await taskApi.patch(currentRow.value.bindingGid, { scopeCompIds: editScopeCompIds.value })
    ElMessage.success('编报单位范围已更新')
    scopeVisible.value = false
    await loadData()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  } finally {
    savingScope.value = false
  }
}

onMounted(loadData)
</script>

<style scoped>
.binding-page {
  display: flex;
  flex-direction: column;
  gap: var(--rpt-space-3);
}
.binding-notice,
.binding-kpi-strip {
  margin-bottom: 0;
}
.binding-card :deep(.el-card__body) {
  padding: var(--rpt-space-4);
}
.binding-search-input {
  width: 260px;
}
.kpi-normal {
  color: var(--rpt-status-normal-text);
}
.kpi-exceed {
  color: var(--rpt-status-exceed-text);
}
.kpi-warning {
  color: var(--rpt-status-warning-text);
}
.kpi-approved {
  color: var(--rpt-status-approved-text);
}
.material-name-text {
  font-weight: 500;
  color: var(--rpt-text-primary);
}
.inline-tag {
  margin-left: 6px;
}
.block-names-sub {
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-muted);
  margin-top: 2px;
}
.dialog-alert {
  margin-bottom: var(--rpt-space-3);
}
.blocker-heading {
  font-weight: 600;
  color: var(--rpt-status-exceed-text);
  margin-bottom: 6px;
}
.diff-heading {
  font-weight: 600;
  color: var(--rpt-text-primary);
  margin-bottom: 6px;
}
.diff-list {
  margin: 0;
  padding-left: 18px;
  font-size: var(--rpt-text-body);
  line-height: var(--rpt-leading-body);
  color: var(--rpt-text-body);
}
</style>
