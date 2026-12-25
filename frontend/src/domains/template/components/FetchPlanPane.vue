<template>
  <div class="tab-toolbar">
    <el-button size="small" @click="resourceCatalogVisible = true">查看系统接口与实体目录</el-button>
  </div>
  <el-row :gutter="14">
    <el-col :span="8">
      <div class="tab-toolbar">
        <strong style="font-size:13px">取数规则（{{ currentBlock.fetchPlans?.length || 0 }}）</strong>
        <el-button v-if="!editingVer.readOnly" size="small" type="primary" @click="newFetchPlan">+ 新增规则</el-button>
      </div>
      <el-table :data="currentBlock.fetchPlans || []" border size="small" highlight-current-row max-height="400" @row-click="selectFetchPlan">
        <el-table-column prop="planName" label="规则名称" min-width="120" />
        <el-table-column label="接口" min-width="130" show-overflow-tooltip>
          <template #default="{ row }">{{ row.resourceName || row.resourceCode || '—' }}</template>
        </el-table-column>
        <el-table-column label="默认" width="58" align="center">
          <template #default="{ row }">
            <el-radio
              :model-value="blockDefaultPlanKey"
              :value="row.planKey"
              :disabled="editingVer.readOnly"
              @change="setDefaultFetchPlan(row)"
            >
              <span />
            </el-radio>
          </template>
        </el-table-column>
        <el-table-column label="策略" width="110" align="center">
          <template #default="{ row }">{{ writeStrategyLabel(row.writeStrategy) }}</template>
        </el-table-column>
        <el-table-column v-if="!editingVer.readOnly" label="删" width="48" align="center">
          <template #default="{ $index }"><el-button link type="danger" size="small" @click.stop="deleteFetchPlan($index)">删</el-button></template>
        </el-table-column>
      </el-table>
      <div style="margin-top:6px;font-size:12px;color:var(--rpt-text-muted,#909399)">
        默认规则用于「未绑定取数方案」的填报资料；绑定方案时以方案指定的规则为准。
      </div>
    </el-col>

    <el-col :span="16">
      <el-card v-if="fetchForm" shadow="never">
        <template #header>
          <div style="display:flex;justify-content:space-between;align-items:center">
            <strong style="font-size:13px">{{ fetchIdx >= 0 ? '编辑取数规则' : '新建取数规则' }}</strong>
            <el-button v-if="!editingVer.readOnly" size="small" type="primary" @click="saveFetchPlanForm">保存该规则</el-button>
          </div>
        </template>
        <el-form :model="fetchForm" label-width="115px" size="small" :disabled="editingVer.readOnly">
          <el-row :gutter="10">
            <el-col :span="12"><el-form-item label="规则编码"><el-input v-model="fetchForm.planKey" /></el-form-item></el-col>
            <el-col :span="12"><el-form-item label="规则名称"><el-input v-model="fetchForm.planName" /></el-form-item></el-col>
          </el-row>
          <el-row :gutter="10">
            <el-col :span="12">
              <el-form-item label="取数接口">
                <el-select v-model="fetchForm.resourceGid" style="width:100%" @change="onFetchApiChange">
                  <el-option v-for="r in apiResources" :key="r.resourceGid" :label="`${r.resourceName} (${r.resourceCode})`" :value="r.resourceGid" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="接口来源类型">
                <el-select v-model="fetchForm.sourceType" style="width:100%">
                  <el-option value="MID_API" label="数据中台预置接口" />
                  <el-option value="INTERNAL_API" label="系统内部统计接口" />
                </el-select>
              </el-form-item>
            </el-col>
          </el-row>
          <el-row :gutter="10">
            <el-col :span="12">
              <el-form-item label="写入策略">
                <el-select v-model="fetchForm.writeStrategy" style="width:100%">
                  <el-option value="FIELD_UPDATE" label="按匹配键更新映射字段" />
                  <el-option value="CLEAR_FIELDS_WRITE" label="清空映射字段后写入" />
                  <el-option v-if="currentBlock.tableType === 'DETAIL'" value="CLEAR_DATA_WRITE" label="清空目标范围全量写入" />
                  <el-option v-if="currentBlock.tableType === 'DETAIL'" value="SYNC_KEYS" label="按业务主键同步增改删" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="成功空集策略">
                <el-select v-model="fetchForm.emptyPolicy" style="width:100%">
                  <el-option value="KEEP" label="保留原值 (KEEP)" />
                  <el-option value="ERROR" label="报错阻断 (ERROR)" />
                  <el-option v-if="currentBlock.tableType === 'DETAIL'" value="CLEAR_SCOPE" label="清空目标范围 (CLEAR_SCOPE)" />
                </el-select>
                <div v-if="fetchForm.writeStrategy === 'CLEAR_FIELDS_WRITE' && fetchForm.emptyPolicy === 'CLEAR_SCOPE'" class="hint" style="font-size:11px;color:#e6a23c;line-height:1.4">
                  规格 §8.1：清空映射字段后写入遇成功空集保留原数据，CLEAR_SCOPE 不会删除记录。
                </div>
              </el-form-item>
            </el-col>
          </el-row>
          <el-form-item label="记录匹配主键">
            <el-select v-model="fetchForm.keyFields" multiple filterable allow-create style="width:100%" placeholder="选择或输入组合业务主键字段编码（维度表推荐 itemCode）">
              <el-option
                v-if="currentBlock.tableType === 'DIMENSION' && !currentBlock.fields.some((x) => x.fieldCode === 'itemCode')"
                label="项目编码 (itemCode · 推荐)"
                value="itemCode"
              />
              <el-option v-for="f in currentBlock.fields" :key="f.fieldCode" :label="`${f.fieldName} (${f.fieldCode})`" :value="f.fieldCode" />
            </el-select>
          </el-form-item>

          <div class="mapping-header">
            <div class="mapping-header-main">
              <strong style="font-size:12px">返回字段映射（支持单位换算倍数，如元→万元填 0.0001）</strong>
              <span v-if="fetchContractFields.length" class="mapping-contract">
                接口已登记 {{ fetchContractFields.length }} 个返回字段
                <el-tooltip
                  v-if="fetchUnmappedFields.length"
                  :content="`未映射：${fetchUnmappedFields.join('、')}`"
                  placement="top"
                >
                  <span class="mapping-contract-alert">未映射 {{ fetchUnmappedFields.length }}</span>
                </el-tooltip>
              </span>
              <span v-else-if="fetchForm.resourceGid" class="mapping-contract-missing">
                该接口未登记契约，来源字段可手填但无法校验
              </span>
              <span v-if="fetchInvalidMappingCount" class="mapping-contract-invalid">
                失效映射 {{ fetchInvalidMappingCount }} 条
              </span>
            </div>
            <div class="mapping-header-actions">
              <el-button
                v-if="!editingVer.readOnly && fetchSameNameCandidates.length"
                size="small" link type="primary"
                @click="applySameNameMappings"
              >按同名补全（{{ fetchSameNameCandidates.length }}）</el-button>
              <el-button
                v-if="!editingVer.readOnly && fetchInvalidMappingCount"
                size="small" link type="warning"
                @click="repairInvalidByTargetName"
              >按目标字段同名修复</el-button>
              <el-button
                v-if="!editingVer.readOnly && fetchInvalidMappingCount"
                size="small" link type="danger"
                @click="removeInvalidMappingRows"
              >移除失效行</el-button>
              <el-button v-if="!editingVer.readOnly" size="small" link type="primary" @click="addMappingRow">+ 添加映射</el-button>
            </div>
          </div>
          <el-table :data="fetchForm.mappings" border size="small" max-height="190">
            <el-table-column label="接口来源字段">
              <template #default="{ row }">
                <el-select
                  v-model="row.sourceField"
                  size="small"
                  filterable
                  :allow-create="!fetchContractFields.length"
                  :placeholder="fetchContractFields.length ? '选择接口返回字段' : '接口未登记契约，可手填'"
                  style="width:100%"
                >
                  <el-option v-for="rf in fetchContractFields" :key="rf" :label="rf" :value="rf" />
                </el-select>
                <div v-if="sourceFieldWarning(row)" class="route-item-warn">{{ sourceFieldWarning(row) }}</div>
              </template>
            </el-table-column>
            <el-table-column label="写入目标字段">
              <template #default="{ row }">
                <el-select v-model="row.targetField" size="small" filterable style="width:100%">
                  <el-option v-for="f in currentBlock.fields" :key="f.fieldCode" :label="`${f.fieldName} (${f.fieldCode})`" :value="f.fieldCode" />
                </el-select>
              </template>
            </el-table-column>
            <el-table-column label="单位换算倍数" width="120">
              <template #default="{ row }"><el-input v-model="row.unitMultiplier" size="small" placeholder="默认 1" /></template>
            </el-table-column>
            <el-table-column v-if="!editingVer.readOnly" label="删" width="46" align="center">
              <template #default="{ $index }"><el-button link type="danger" size="small" @click="fetchForm.mappings.splice($index, 1)">删</el-button></template>
            </el-table-column>
          </el-table>
        </el-form>
      </el-card>
      <el-empty v-else description="请在左侧选择已有方案，或点击“+ 新增方案”配置中台/内部取数" :image-size="60" />
    </el-col>
  </el-row>
  <ResourceCatalog v-if="resourceCatalogVisible" v-model="resourceCatalogVisible" />
</template>

<script setup lang="ts">
import { copy, isLocalFormPending, type Draft } from '../composables/draft'
import { watch, computed, onUnmounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { Field, Id, FetchPlan } from '../types'
import type { FetchMappingRow } from '../../fetch/utils/fetchMapping'
import { buildSameNameMappings, removeInvalidMappings, repairSourceFieldsByName, resolveContractFields, sourceFieldIssue, unmappedContractFields, usedSourceFields } from '../../fetch/utils/fetchMapping'
import { writeStrategyLabel } from '../../../shared/utils/labels'
import { useMetaStore } from '../../../stores/meta.store'
import ResourceCatalog from './ResourceCatalog.vue'
import { usePane, type PaneProps } from '../composables/usePane'

const props = defineProps<PaneProps>()
const emit = defineEmits<{ change: [draft: Draft], pending: [dirty: boolean] }>()
const { editingVer, currentBlock, markDirty, confirmRemoval } = usePane(props, next => emit('change', next))
const meta = useMetaStore()
const apiResources = computed(() =>
  meta.resources.filter((r) => ['MID_API', 'INNER_API', 'QUERY_API', 'API'].includes(r.resourceKind ?? '') || String(r.resourceCode || '').startsWith('IF_'))
)
const resourceCatalogVisible = ref(false)
const fetchContractFields = computed<string[]>(() => {
  if (!fetchForm.value?.resourceGid) return []
  const r = apiResources.value.find((x) => String(x.resourceGid) === String(fetchForm.value?.resourceGid))
  return resolveContractFields(r?.contract ?? r?.contractJson)
})
const fetchMappedSourceFields = computed(() => usedSourceFields(fetchForm.value?.mappings || []))
const fetchUnmappedFields = computed(() => unmappedContractFields(fetchForm.value?.mappings || [], fetchContractFields.value))
const fetchInvalidMappingCount = computed(
  () => (fetchForm.value?.mappings || []).filter((row) => !!sourceFieldIssue(row, fetchContractFields.value)).length
)
const fetchSameNameCandidates = computed(() =>
  buildSameNameMappings(
    fetchContractFields.value,
    (currentBlock.value?.fields || []).map((f: Field) => f.fieldCode),
    fetchMappedSourceFields.value
  )
)

function sourceFieldWarning(row: FetchMappingRow) {
  const issue = sourceFieldIssue(row, fetchContractFields.value)
  if (!issue) return ''
  return issue === 'EMPTY'
    ? '未选择来源字段，取数会把该目标字段写成空值'
    : '契约未登记该字段，取数会把该目标字段写成空值'
}

function addMappingRow() {
  if (!fetchForm.value) return
  if (!Array.isArray(fetchForm.value.mappings)) fetchForm.value.mappings = []
  fetchForm.value.mappings.push({ sourceField: '', targetField: '', unitMultiplier: '' })
}

function applySameNameMappings() {
  if (!fetchForm.value) return
  const rows = fetchSameNameCandidates.value
  if (!rows.length) {
    ElMessage.info('接口返回契约与本块字段没有可自动补全的同名字段')
    return
  }
  if (!Array.isArray(fetchForm.value.mappings)) fetchForm.value.mappings = []
  fetchForm.value.mappings.push(...rows.map((row) => ({ ...row })))
  ElMessage.success(`已按同名字段补充 ${rows.length} 条映射`)
}

function repairInvalidByTargetName() {
  if (!fetchForm.value) return
  const result = repairSourceFieldsByName(fetchForm.value?.mappings || [], fetchContractFields.value)
  if (!result.repaired) {
    ElMessage.info('没有可同名修复的失效映射，请手动重选或移除失效行')
    return
  }
  fetchForm.value.mappings = result.mappings
  ElMessage.success(`已按目标字段同名修复 ${result.repaired} 条映射`)
}

function removeInvalidMappingRows() {
  if (!fetchForm.value) return
  const before = (fetchForm.value?.mappings || []).length
  fetchForm.value.mappings = removeInvalidMappings(fetchForm.value?.mappings || [], fetchContractFields.value)
  const removed = before - fetchForm.value.mappings.length
  if (removed) ElMessage.success(`已移除 ${removed} 条失效映射`)
}
// 9. 可视化取数方案 (D-13)
const fetchIdx = ref(-1)
const fetchForm = ref<FetchPlan | null>(null)
// 仅实际编辑当前表单字段时标记 pending；新建初始化或切选已有方案均恢复干净态（D-04/D-05）。
let pending = false
watch(fetchForm, (value, previous) => {
  pending = isLocalFormPending(value, previous)
  emit('pending', pending)
}, { deep: true, flush: 'sync' })
onUnmounted(() => {
  pending = false
  emit('pending', false)
})

function newFetchPlan() {
  fetchIdx.value = -1
  const defApi = apiResources.value[0]
  fetchForm.value = {
    planKey: `FP_${Date.now().toString(36).toUpperCase()}`,
    planName: '新建取数规则',
    resourceGid: defApi?.resourceGid || 8201,
    resourceCode: defApi?.resourceCode || 'IF_MID_BASIC_INDICATORS',
    sourceType: 'MID_API',
    writeStrategy: 'FIELD_UPDATE',
    emptyPolicy: 'KEEP',
    isDefault: !(currentBlock.value.fetchPlans || []).length,
    keyFields: currentBlock.value.tableType === 'DIMENSION' ? ['itemCode'] : [],
    mappings: [],
    params: {}
  }
}
function selectFetchPlan(row: FetchPlan) {
  fetchIdx.value = (currentBlock.value.fetchPlans || []).indexOf(row)
  fetchForm.value = copy({
    ...row,
    isDefault: !!row.isDefault,
    keyFields: row.keyFields || [],
    mappings: row.mappings || [],
    sourceType: row.sourceType || 'MID_API'
  })
}
function onFetchApiChange(gid: Id) {
  const apiRes = apiResources.value.find((r) => r.resourceGid === gid)
  if (apiRes && fetchForm.value) fetchForm.value.resourceCode = apiRes.resourceCode ?? ''
  // 切换接口不清空已有映射，按新契约重新判定失效项（避免误切一次就丢整张映射表）
  const invalid = (fetchForm.value?.mappings || []).filter((row) => !!sourceFieldIssue(row, fetchContractFields.value))
  if (invalid.length) {
    ElMessage.warning(`已切换取数接口：${invalid.length} 条来源字段不在新接口契约内，可点「按目标字段同名修复」或手动重选`)
  }
}
const blockDefaultPlanKey = computed(() => {
  const plans = currentBlock.value?.fetchPlans || []
  const def = plans.find((p) => p.isDefault)
  return def?.planKey || plans[0]?.planKey || ''
})

function setDefaultFetchPlan(row: FetchPlan) {
  if (editingVer.value?.readOnly) return
  for (const p of currentBlock.value?.fetchPlans || []) p.isDefault = p.planKey === row.planKey
  if (fetchForm.value && fetchForm.value.planKey === row.planKey) fetchForm.value.isDefault = true
  else if (fetchForm.value) fetchForm.value.isDefault = false
  markDirty()
}

function saveFetchPlanForm() {
  if (!fetchForm.value) return
  const payload = copy(fetchForm.value)
  if (fetchIdx.value >= 0) currentBlock.value.fetchPlans[fetchIdx.value] = payload
  else {
    currentBlock.value.fetchPlans.push(payload)
    fetchIdx.value = currentBlock.value.fetchPlans.length - 1
  }
  // 同块只允许一条默认规则：本规则设为默认时清空其他标记；没有默认时回退第一条
  const plans = currentBlock.value.fetchPlans
  if (payload.isDefault) {
    for (const p of plans) p.isDefault = p.planKey === payload.planKey
  }
  if (plans.length && !plans.some((p) => p.isDefault)) plans[0].isDefault = true
  pending = false
  emit('pending', false)
  markDirty()
  ElMessage.success('取数规则已写入草稿（请点击右上角保存草稿持久化）')
}
async function deleteFetchPlan(idx: number) {
  const plan = currentBlock.value.fetchPlans[idx]
  if (!await confirmRemoval('取数规则', plan.planName || plan.planKey)) return
  currentBlock.value.fetchPlans.splice(idx, 1)
  if (currentBlock.value.fetchPlans.length && !currentBlock.value.fetchPlans.some((p) => p.isDefault)) {
    currentBlock.value.fetchPlans[0].isDefault = true
  }
  if (fetchIdx.value === idx) {
    fetchIdx.value = -1
    fetchForm.value = null
  } else if (fetchIdx.value > idx) {
    fetchIdx.value--
  }
  markDirty()
}

function flush() {
  if (pending && fetchForm.value?.planName) saveFetchPlanForm()
}
defineExpose({ flush })
</script>
<style scoped src="./pane.css"></style>
<style scoped>
.mapping-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 10px;
  margin: 6px 0 6px;
}
.mapping-header-main {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.mapping-header-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  flex-shrink: 0;
}
.mapping-contract {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.mapping-contract-alert {
  color: var(--el-color-warning);
  cursor: help;
  border-bottom: 1px dashed var(--el-color-warning);
}
.mapping-contract-missing {
  font-size: 12px;
  color: var(--el-color-info);
}
.mapping-contract-invalid {
  font-size: 12px;
  font-weight: 600;
  color: var(--el-color-danger);
}
</style>
