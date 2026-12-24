<template>
  <div class="fetch-profile-page">
    <el-alert
      type="info"
      show-icon
      :closable="false"
      title="取数方案用于按监审数据版本统一路由各模板数据块的取数接口。版本绑定取数方案后，运行时将强制锁定对应接口，禁止填报员手动切换。"
    />

    <el-card shadow="never" class="profile-card">
      <div class="rpt-toolbar">
        <div class="rpt-toolbar-group">
          <span class="rpt-section-title">取数方案台账</span>
          <el-input
            v-model="keyword"
            placeholder="搜索方案编码或名称"
            clearable
            size="small"
            style="width: 220px"
          />
        </div>
        <div class="rpt-toolbar-group">
          <el-button size="small" :loading="loading" @click="loadAll">刷新</el-button>
          <el-button type="primary" size="small" @click="openEditor(null)">+ 新建取数方案</el-button>
        </div>
      </div>

      <el-table
        v-loading="loading"
        :data="filteredProfiles"
        border
        stripe
        size="small"
        class="rpt-table--compact"
      >
        <el-table-column prop="profileCode" label="方案编码" width="150">
          <template #default="{ row }"><span class="rpt-code">{{ row.profileCode }}</span></template>
        </el-table-column>
        <el-table-column prop="profileName" label="取数方案名称" min-width="200" show-overflow-tooltip />
        <el-table-column prop="description" label="方案说明" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="row.description">{{ row.description }}</span>
            <span v-else class="rpt-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column prop="itemCount" label="路由块数" width="96" align="right">
          <template #default="{ row }"><span class="rpt-num">{{ row.itemCount }}</span></template>
        </el-table-column>
        <el-table-column prop="boundVersionCount" label="已绑版本数" width="105" align="right">
          <template #default="{ row }"><span class="rpt-num">{{ row.boundVersionCount }}</span></template>
        </el-table-column>
        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }">
            <span class="rpt-badge" :class="row.enabled ? 'rpt-badge--normal' : 'rpt-badge--exceed'">
              {{ row.enabled ? '启用' : '停用' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="145" align="center" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openEditor(row)">配置路由</el-button>
            <el-button link type="danger" size="small" @click="removeProfile(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog
      v-model="editorVisible"
      :title="editingGid ? '编辑取数方案与模板路由' : '新建取数方案'"
      width="880px"
      destroy-on-close
    >
      <el-form :model="form" label-width="100px" size="small">
        <el-row :gutter="12">
          <el-col :span="10">
            <el-form-item label="方案编码" required>
              <el-input v-model="form.profileCode" :disabled="Boolean(editingGid)" placeholder="例如 PROF_FORMAL_2025" />
            </el-form-item>
          </el-col>
          <el-col :span="10">
            <el-form-item label="方案名称" required>
              <el-input v-model="form.profileName" placeholder="例如 正式版接口取数方案" />
            </el-form-item>
          </el-col>
          <el-col :span="4">
            <el-form-item label="启用">
              <el-switch v-model="form.enabled" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="说明">
          <el-input v-model="form.description" placeholder="说明该方案适用的监审数据版本口径与数据源切换意图" />
        </el-form-item>
      </el-form>

      <div class="route-header">
        <span class="rpt-section-title">模板数据块取数规则路由映射（仅需配置需指定取数规则的模板块，未配置项沿用块默认规则）</span>
        <el-button size="small" type="primary" plain @click="addRouteRow">+ 新增路由项</el-button>
      </div>

      <el-table :data="form.items" border size="small" max-height="360">
        <el-table-column label="模板 · 数据块" min-width="250">
          <template #default="{ row }">
            <el-select
              v-model="row._targetKey"
              filterable
              size="small"
              style="width: 100%"
              placeholder="选择模板与数据块"
              @change="(val: string) => onPickBlock(row, val)"
            >
              <el-option
                v-for="tb in templateBlocks"
                :key="`${tb.tmplGid}#${tb.blockKey}`"
                :label="blockOptionLabel(tb)"
                :value="`${tb.tmplGid}#${tb.blockKey}`"
                :disabled="tb.routable === false"
              />
              <template #empty>
                <div class="route-empty-tip">{{ emptyCandidateTip }}</div>
              </template>
            </el-select>
          </template>
        </el-table-column>
        <el-table-column label="强制锁定取数规则" min-width="250">
          <template #default="{ row }">
            <el-select
              v-model="row.planKey"
              filterable
              size="small"
              style="width: 100%"
              :disabled="!row._targetKey"
              :placeholder="row._targetKey ? '选择该数据块下的取数规则' : '请先选择模板与数据块'"
            >
              <el-option
                v-for="rule in ruleOptionsFor(row)"
                :key="rule.planKey"
                :label="`${rule.planName} (${rule.planKey})${rule.isDefault ? ' [默认]' : ''}`"
                :value="rule.planKey"
              />
            </el-select>
            <div v-if="row._targetKey && !ruleOptionsFor(row).length" class="route-item-warn">
              该数据块暂无取数规则，请先在模板设计器「取数规则配置」中新增并发布
            </div>
            <div v-else-if="ruleInvalid(row)" class="route-item-warn">
              该路由项未绑定有效规则（历史数据或规则已失效），请重新选择
            </div>
          </template>
        </el-table-column>
        <el-table-column label="取数接口（规则自带）" min-width="180">
          <template #default="{ row }">
            <span class="route-interface">{{ ruleInterfaceLabel(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="附加参数 JSON（可选）" width="210">
          <template #default="{ row }">
            <el-input v-model="row._extraParamsText" size="small" placeholder='例如 {"caliber":"FORMAL"}' />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="70" align="center">
          <template #default="{ $index }">
            <el-button link type="danger" size="small" @click="form.items.splice($index, 1)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <template #footer>
        <el-button @click="editorVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveProfile">保存取数方案</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import type { FetchProfile, FetchRoute, RouteDraft, TemplateBlock } from '../types'
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchApi } from '../api'
import { confirmAction } from '../../../shared/utils/confirmAction'

const loading = ref(false)
const saving = ref(false)
const keyword = ref('')
const profiles = ref<FetchProfile[]>([])
const templateBlocks = ref<TemplateBlock[]>([])

const editorVisible = ref(false)
const editingGid = ref<string | null>(null)
const form = reactive<{
  profileCode: string
  profileName: string
  description: string
  enabled: boolean
  items: RouteDraft[]
}>({
  profileCode: '',
  profileName: '',
  description: '',
  enabled: true,
  items: []
})

const filteredProfiles = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return profiles.value
  return profiles.value.filter(
    (p) =>
      String(p.profileCode || '').toLowerCase().includes(kw) ||
      String(p.profileName || '').toLowerCase().includes(kw) ||
      String(p.description || '').toLowerCase().includes(kw)
  )
})

const routableBlocks = computed(() => templateBlocks.value.filter((tb) => tb.routable !== false))

const emptyCandidateTip = computed(() =>
  templateBlocks.value.length
    ? '当前模板块均未配置取数规则：请先在模板设计器「取数规则配置」中新增规则并发布'
    : '暂无模板块：请先在模板设计器中创建模板并添加数据块'
)

/**
 * 候选块选项中标注真实原因：无规则 / 规则只在草稿版本（需先发布）。
 */
// @feature fetch @rule AT79
function blockOptionLabel(tb: TemplateBlock) {
  const base = `${tb.tmplName} · ${tb.blockName} (${tb.blockKey})`
  if (tb.routable !== false) return base
  if (Number(tb.draftPlanCount || 0) > 0) {
    const ver = tb.draftVersionNo != null ? ` V${tb.draftVersionNo}` : ''
    return `${base} — 草稿${ver} 已配置 ${tb.draftPlanCount} 条规则，需先发布`
  }
  return `${base} — 未配置取数规则`
}

async function loadAll() {
  loading.value = true
  try {
    const [pRes, tbRes] = await Promise.allSettled([
      fetchApi.list(),
      fetchApi.blocks()
    ])
    if (pRes.status === 'fulfilled') {
      profiles.value = pRes.value || []
    } else {
      ElMessage.error(pRes.reason instanceof Error ? pRes.reason.message : '加载失败')
    }
    if (tbRes.status === 'fulfilled') {
      templateBlocks.value = tbRes.value || []
    } else {
      ElMessage.error(tbRes.reason instanceof Error ? tbRes.reason.message : '加载失败')
    }
  } finally {
    loading.value = false
  }
}

async function openEditor(row: FetchProfile | null) {
  if (!row) {
    editingGid.value = null
    form.profileCode = ''
    form.profileName = ''
    form.description = ''
    form.enabled = true
    form.items = []
    editorVisible.value = true
    return
  }
  try {
    const detail = await fetchApi.detail(row.profileGid)
    editingGid.value = detail.profileGid != null ? String(detail.profileGid) : null
    form.profileCode = detail.profileCode || ''
    form.profileName = detail.profileName || ''
    form.description = detail.description || ''
    form.enabled = detail.enabled !== false
    form.items = (detail.items || []).map((it) => ({
      tmplGid: it.tmplGid,
      blockKey: it.blockKey,
      planKey: it.planKey || '',
      _targetKey: `${it.tmplGid}#${it.blockKey}`,
      _extraParamsText: it.extraParams && Object.keys(it.extraParams).length ? JSON.stringify(it.extraParams) : ''
    }))
    editorVisible.value = true
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  }
}

function addRouteRow() {
  if (!routableBlocks.value.length) {
    ElMessage.warning(emptyCandidateTip.value)
    return
  }
  form.items.push({
    tmplGid: null,
    blockKey: '',
    planKey: '',
    _targetKey: '',
    _extraParamsText: ''
  })
}

function onPickBlock(row: RouteDraft, key: string) {
  const tb = templateBlocks.value.find((x) => `${x.tmplGid}#${x.blockKey}` === key)
  if (!tb) return
  if (tb.routable === false) {
    row._targetKey = ''
    ElMessage.warning(blockOptionLabel(tb))
    return
  }
  row.tmplGid = tb.tmplGid
  row.blockKey = tb.blockKey
  const rules = tb.rules || []
  if (!rules.some((r) => r.planKey === row.planKey)) {
    row.planKey = tb.defaultPlanKey || rules[0]?.planKey || ''
  }
}

function ruleOptionsFor(row: RouteDraft) {
  const tb = templateBlocks.value.find((x) => `${x.tmplGid}#${x.blockKey}` === row._targetKey)
  return tb?.rules || []
}

function ruleInterfaceLabel(row: RouteDraft) {
  const rule = ruleOptionsFor(row).find((r) => r.planKey === row.planKey)
  if (!rule) return '—'
  return `${rule.resourceName} (${rule.resourceCode})`
}

function ruleInvalid(row: RouteDraft) {
  if (!row._targetKey) return false
  if (!row.planKey) return true
  return !ruleOptionsFor(row).some((r) => r.planKey === row.planKey)
}

async function saveProfile() {
  if (!form.profileCode.trim() || !form.profileName.trim()) {
    ElMessage.warning('请填写方案编码和方案名称')
    return
  }
  const items: FetchRoute[] = []
  for (const row of form.items) {
    if (!row.tmplGid || !row.blockKey || !row.planKey) {
      ElMessage.warning('请补全所有路由项的模板数据块与取数规则')
      return
    }
    let extraParams: Record<string, unknown> = {}
    if (row._extraParamsText && row._extraParamsText.trim()) {
      try {
        const parsed = JSON.parse(row._extraParamsText)
        if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
          ElMessage.error(`路由项 [${row.blockKey}] 的附加参数必须是 JSON 对象`)
          return
        }
        extraParams = parsed
      } catch {
        ElMessage.error(`路由项 [${row.blockKey}] 的附加参数不是合法 JSON`)
        return
      }
    }
    items.push({
      tmplGid: row.tmplGid,
      blockKey: row.blockKey,
      planKey: row.planKey,
      extraParams
    })
  }
  saving.value = true
  try {
    const payload = {
      profileCode: form.profileCode.trim(),
      profileName: form.profileName.trim(),
      description: form.description,
      enabled: form.enabled,
      items
    }
    if (editingGid.value) {
      await fetchApi.update(editingGid.value, payload)
      ElMessage.success('取数方案已更新')
    } else {
      await fetchApi.create(payload)
      ElMessage.success('取数方案已创建')
    }
    editorVisible.value = false
    await loadAll()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  } finally {
    saving.value = false
  }
}

async function removeProfile(row: FetchProfile) {
  const ok = await confirmAction(
    `确定删除取数方案「${row.profileName}」吗？（若已绑定数据版本，需先在数据版本管理中解绑）`,
    `删除取数方案`,
    { type: 'warning', confirmText: '删除', cancelText: '取消', danger: true }
  )
  if (!ok) return
  try {
    await fetchApi.remove(row.profileGid)
    ElMessage.success('已删除取数方案')
    await loadAll()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  }
}

onMounted(loadAll)
</script>

<style scoped>
.fetch-profile-page {
  display: flex;
  flex-direction: column;
  gap: var(--rpt-space-3);
}
.profile-card :deep(.el-card__body) {
  padding: var(--rpt-space-4);
}
.route-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin: var(--rpt-space-3) 0 var(--rpt-space-2);
}
.route-empty-tip {
  padding: 10px 12px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--el-text-color-secondary);
  white-space: normal;
}
.route-item-warn {
  margin-top: 2px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-color-danger);
}
.route-interface {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
</style>
