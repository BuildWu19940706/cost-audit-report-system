<template>
  <el-row :gutter="14">
    <el-col :span="7">
      <div class="tab-toolbar">
        <strong style="font-size:13px">规则目录（{{ currentBlock.rules?.length || 0 }}）</strong>
        <div v-if="!editingVer.readOnly" style="display:flex;gap:6px">
          <el-button size="small" type="primary" @click="newRule('CALC')">+ 计算规则</el-button>
          <el-button size="small" type="warning" plain @click="newRule('VALIDATE')">+ 校验规则</el-button>
        </div>
      </div>
      <div class="hint" style="margin:4px 0">
        规则按列表顺序执行；同一字段后置规则覆盖前置规则。
      </div>
      <el-table
        ref="ruleTableRef"
        :data="currentBlock.rules || []"
        border
        size="small"
        highlight-current-row
        max-height="400"
        @row-click="selectRule"
      >
        <el-table-column label="序" width="38" align="center">
          <template #default="{ $index }">{{ $index + 1 }}</template>
        </el-table-column>
        <el-table-column prop="ruleName" label="规则名称" min-width="108" show-overflow-tooltip />
        <el-table-column label="用途" width="62" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.rulePurpose === 'CALC' ? 'primary' : 'warning'">
              {{ row.rulePurpose === 'CALC' ? '计算' : '校验' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="排序" width="54" align="center">
          <template #default="{ $index }">
            <el-button
              link
              size="small"
              title="上移"
              :disabled="editingVer.readOnly || $index === 0"
              @click.stop="moveRule($index, -1)"
            >↑</el-button>
            <el-button
              link
              size="small"
              title="下移"
              :disabled="editingVer.readOnly || $index === (currentBlock.rules?.length || 1) - 1"
              @click.stop="moveRule($index, 1)"
            >↓</el-button>
          </template>
        </el-table-column>
        <el-table-column v-if="!editingVer.readOnly" label="删" width="44" align="center">
          <template #default="{ $index }">
            <el-button link type="danger" size="small" @click.stop="deleteRule($index)">删</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-col>

    <el-col :span="17">
      <el-card v-if="ruleForm" shadow="never">
        <template #header>
          <div style="display:flex;justify-content:space-between;align-items:center">
            <strong style="font-size:13px">{{ ruleIdx >= 0 ? '编辑规则' : '新建规则' }}（可视化受限表达式）</strong>
            <el-button v-if="!editingVer.readOnly" size="small" type="primary" @click="saveRuleForm">保存该规则</el-button>
          </div>
        </template>
        <el-form :model="ruleForm" label-width="125px" size="small" :disabled="editingVer.readOnly">
          <el-row :gutter="10">
            <el-col :span="12"><el-form-item label="规则编码"><el-input v-model="ruleForm.ruleKey" /></el-form-item></el-col>
            <el-col :span="12"><el-form-item label="规则名称"><el-input v-model="ruleForm.ruleName" /></el-form-item></el-col>
          </el-row>
          <el-row :gutter="10">
            <el-col :span="12">
              <el-form-item label="规则用途">
                <el-radio-group v-model="ruleForm.rulePurpose">
                  <el-radio value="CALC">公式计算</el-radio>
                  <el-radio value="VALIDATE">数据校验</el-radio>
                </el-radio-group>
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="作用范围">
                <el-select v-model="ruleForm.scope" style="width:100%">
                  <el-option value="EACH_RECORD" label="每条记录 / 全部项目" />
                  <el-option v-if="currentBlock.tableType === 'DIMENSION'" value="SPECIFIED_ITEM" label="指定固定项目" />
                </el-select>
              </el-form-item>
            </el-col>
          </el-row>
          <el-row :gutter="10">
            <el-col :span="12">
              <el-form-item label="目标字段">
                <el-select v-model="ruleForm.targetFieldKey" filterable style="width:100%">
                  <el-option v-for="f in dataFields" :key="f.fieldKey" :label="`${f.fieldName} (${f.fieldCode})`" :value="f.fieldKey" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col v-if="ruleForm.scope === 'SPECIFIED_ITEM'" :span="12">
              <el-form-item label="目标固定项目">
                <el-select v-model="ruleForm.targetItemKey" filterable style="width:100%">
                  <el-option v-for="it in currentBlock.items" :key="it.itemKey" :label="`${it.itemCode} · ${it.itemName}`" :value="it.itemKey" />
                </el-select>
              </el-form-item>
            </el-col>
          </el-row>
          <el-form-item v-if="!editingVer.readOnly && expressionTokens.length" label="插入字段或变量">
            <div class="expression-tokens">
              <button
                v-for="(token, index) in expressionTokens"
                :key="index"
                type="button"
                :title="token.label"
                class="expression-token"
                @click="appendExpressionToken(token.code)"
              >
                <el-tag size="small" effect="plain" :type="token.source ? 'success' : 'primary'">{{ token.code }}</el-tag>
              </button>
            </div>
          </el-form-item>
          <el-form-item v-if="!editingVer.readOnly" label="快捷函数与逻辑">
            <div class="expression-tokens">
              <button
                v-for="fn in FORMULA_SNIPPETS"
                :key="fn.code"
                type="button"
                :title="fn.tip"
                class="expression-token"
                @click="appendExpressionToken(fn.code)"
              >
                <el-tag size="small" effect="plain" type="warning">{{ fn.label }}</el-tag>
              </button>
            </div>
          </el-form-item>
          <el-form-item label="受限表达式">
            <el-input
              v-model="ruleForm.expressionText"
              type="textarea"
              :rows="2"
              placeholder="例如：IF(B > 0, A / B, 0) 或 IF(assetType == '管道', val2025 * 0.05, 0)（支持 IF/AND/OR/NOT/ISNULL/NVL/ABS/ROUND/MAX/MIN 及比较符）"
            />
          </el-form-item>

          <!-- 规则级空值策略开关 + 汇总阶段策略 -->
          <el-row :gutter="10">
            <el-col :span="8">
              <el-form-item label="乘法遇空策略">
                <el-select v-model="ruleForm.mulNull" style="width:100%">
                  <el-option value="NULL" label="结果置空 (默认)" />
                  <el-option value="ZERO" label="空值按 0 参与" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="8">
              <el-form-item label="求和全空策略">
                <el-select v-model="ruleForm.sumEmpty" style="width:100%">
                  <el-option value="NULL" label="结果置空 (默认)" />
                  <el-option value="ZERO" label="返回 0" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col v-if="ruleForm.rulePurpose === 'CALC' && currentBlock.tableType === 'DIMENSION'" :span="8">
              <el-form-item label="单位汇总处理">
                <el-select
                  v-model="ruleForm.aggPhase"
                  style="width:100%"
                  :disabled="hasCrossOrgSource"
                >
                  <el-option value="RECALCULATE" label="汇总后重算(比率/派生)" />
                  <el-option value="SOURCE_SUM" label="直接汇总来源值" />
                </el-select>
              </el-form-item>
            </el-col>
          </el-row>

          <el-row v-if="ruleForm.rulePurpose === 'CALC'" :gutter="10">
            <el-col :span="12">
              <el-form-item label="结果保存小数位">
                <el-input-number v-model="ruleForm.scale" :min="0" :max="6" style="width:100%" />
              </el-form-item>
            </el-col>
          </el-row>
          <ValidationRulePane v-else :options="ruleForm" @patch="Object.assign(ruleForm, $event)" />

          <!-- 来源变量定义表（支持当前行 / 本块记录集 / 本表其他数据块 / 已发布外部模板） -->
          <div class="tab-toolbar" style="margin-top:6px">
            <strong style="font-size:12px">来源变量映射（可在表达式中按变量名引用）</strong>
            <el-button v-if="!editingVer.readOnly" size="small" link type="primary" @click="addRuleSource">+ 添加变量</el-button>
          </div>
          <el-table :data="ruleForm.sources" border size="small">
            <el-table-column label="变量名" width="68">
              <template #default="{ row }"><el-input v-model="row.alias" size="small" placeholder="A" /></template>
            </el-table-column>
            <el-table-column label="来源类型" width="138">
              <template #default="{ row }">
                <el-select v-model="row.sourceKind" size="small" style="width:100%" @change="onRuleSourceKindChange(row)">
                  <el-option value="CURRENT_RECORD" label="当前行" />
                  <el-option value="RECORD_SET" label="本块记录集" />
                  <el-option
                    value="OTHER_BLOCK"
                    :label="otherNonQueryBlocks.length ? '本表其他数据块' : '本表其他数据块(无多块)'"
                    :disabled="otherNonQueryBlocks.length === 0"
                  />
                  <el-option value="EXTERNAL_TEMPLATE" label="其他外部表(已发布)" />
                </el-select>
              </template>
            </el-table-column>
            <el-table-column label="来源表" min-width="145">
              <template #default="{ row }">
                <el-select
                  v-if="row.sourceKind === 'EXTERNAL_TEMPLATE'"
                  v-model="row.sourceTmplGid"
                  size="small"
                  filterable
                  style="width:100%"
                  placeholder="选择已发布外部模板"
                  @change="onExternalTmplChange(row)"
                >
                  <el-option
                    v-for="t in externalTemplateOptions"
                    :key="t.tmplGid"
                    :label="`${t.tmplName} (V${t.latestVersionNo})`"
                    :value="String(t.tmplGid)"
                  />
                </el-select>
                <span v-else class="hint" :title="editingVer.tmplName">本表</span>
              </template>
            </el-table-column>
            <el-table-column label="数据块" min-width="145">
              <template #default="{ row }">
                <el-select
                  v-if="row.sourceKind === 'OTHER_BLOCK'"
                  v-model="row.sourceBlockKey"
                  size="small"
                  style="width:100%"
                  placeholder="选择本表其他块"
                  @change="onSourceBlockChanged(row)"
                >
                  <el-option v-for="b in otherNonQueryBlocks" :key="b.blockKey" :label="`${b.blockName} (${b.blockKey})`" :value="b.blockKey" />
                </el-select>
                <template v-else-if="row.sourceKind === 'EXTERNAL_TEMPLATE'">
                  <el-select
                    v-if="row.sourceTmplGid && externalBlocksOf(row).length > 0"
                    v-model="row.sourceBlockKey"
                    size="small"
                    style="width:100%"
                    placeholder="选择外部数据块"
                    @change="onSourceBlockChanged(row)"
                  >
                    <el-option v-for="b in externalBlocksOf(row)" :key="b.blockKey" :label="`${b.blockName} (${b.blockKey})`" :value="b.blockKey" />
                  </el-select>
                  <span v-else-if="!row.sourceTmplGid" class="hint">请先选来源表</span>
                  <span v-else class="hint">加载中...</span>
                </template>
                <span v-else class="hint" :title="currentBlock.blockName">当前块 ({{ currentBlock.blockName }})</span>
              </template>
            </el-table-column>
            <el-table-column label="取数字段" min-width="135">
              <template #default="{ row }">
                <el-select v-model="row.fieldCode" size="small" filterable style="width:100%" @change="syncRuleSourceFieldKey(row)">
                  <el-option v-for="f in sourceFieldsOf(row)" :key="f.fieldKey || f.fieldCode" :label="`${f.fieldName}(${f.fieldCode})`" :value="f.fieldCode" />
                </el-select>
              </template>
            </el-table-column>
            <!-- @feature template-designer @rule AT84 -->
            <el-table-column label="来源期间" width="118">
              <template #default="{ row }">
                <el-select
                  v-if="row.sourceKind !== 'CURRENT_RECORD'"
                  v-model="row.sourcePeriod"
                  size="small"
                  style="width:100%"
                  :title="row.sourcePeriod === 'ALL' ? '全周期仅支持 SUM/COUNT，且仅适用于流量类字段' : '相对当前期间读取来源已保存值，不触发跨期重算'"
                >
                  <el-option value="CURRENT" label="同期间" />
                  <el-option value="LAST" label="末年" />
                  <el-option value="FIRST" label="首年" />
                  <el-option value="OFFSET:-1" label="上一年" />
                  <el-option value="ALL" label="全周期" />
                </el-select>
                <span v-else class="hint">同行</span>
              </template>
            </el-table-column>
            <el-table-column label="取值单位范围" width="136">
              <template #default="{ row }">
                <el-select
                  v-if="row.sourceKind !== 'CURRENT_RECORD'"
                  v-model="row.orgScope"
                  size="small"
                  style="width:100%"
                  @change="onRuleSourceOrgScopeChange(row)"
                >
                  <el-option value="SELF" label="本单位" />
                  <el-option value="SELF_AND_DESCENDANTS" label="本单位及全部下级" />
                  <el-option value="DIRECT_CHILDREN" label="直属下一级(不跳级)" />
                  <el-option value="LEAF_DESCENDANTS" label="仅底层叶子单位" />
                </el-select>
                <span v-else class="hint">本单位</span>
              </template>
            </el-table-column>
            <el-table-column label="聚合" width="78">
              <template #default="{ row }">
                <el-select v-if="row.sourceKind !== 'CURRENT_RECORD'" v-model="row.aggMode" size="small" style="width:100%">
                  <el-option value="SUM" label="求和" />
                  <el-option value="SINGLE" label="单值" />
                  <el-option value="COUNT" label="计数" />
                </el-select>
                <span v-else class="hint">同行</span>
              </template>
            </el-table-column>
            <el-table-column label="数据筛选" width="88" align="center">
              <template #default="{ row }">
                <el-button
                  v-if="row.sourceKind !== 'CURRENT_RECORD'"
                  link type="primary" size="small"
                  @click="openSourceFilterDialog(row)"
                >
                  筛选({{ sourceFilterCount(row) }})
                </el-button>
                <span v-else class="hint">-</span>
              </template>
            </el-table-column>
            <el-table-column v-if="!editingVer.readOnly" label="删" width="42" align="center">
              <template #default="{ $index }"><el-button link type="danger" size="small" @click="ruleForm.sources.splice($index, 1)">删</el-button></template>
            </el-table-column>
          </el-table>
        </el-form>
      </el-card>
      <el-empty v-else description="请在左侧选择已有规则，或点击“+ 计算规则 / + 校验规则”新增" :image-size="60" />
    </el-col>
  </el-row>
  <el-dialog v-model="sourceFilterVisible" :title="`来源变量筛选配置 · ${filterTargetSource?.alias || ''}`" width="640px" append-to-body>
    <div v-if="filterTargetSource">
      <el-form label-width="115px" size="small" :disabled="editingVer?.readOnly">
        <el-form-item v-if="sourceItemsOf(filterTargetSource).length" label="限定固定项目">
          <el-select v-model="filterTargetSource.itemKeys" multiple collapse-tags collapse-tags-tooltip filterable style="width:100%" placeholder="留空表示全部项目">
            <el-option v-for="it in sourceItemsOf(filterTargetSource)" :key="it.itemKey" :label="`${it.itemCode} · ${it.itemName}`" :value="it.itemKey" />
          </el-select>
        </el-form-item>
      </el-form>

      <div class="tab-toolbar" style="margin-top:8px">
        <strong style="font-size:12px">字段筛选条件（且关系）</strong>
        <el-button v-if="!editingVer?.readOnly" size="small" link type="primary" @click="addSourceFilterCond">+ 添加条件</el-button>
      </div>
      <el-table :data="filterTargetSource.fieldFilters || []" border size="small" empty-text="未设置字段筛选条件（默认读取全部符合项目的记录）">
        <el-table-column label="来源字段" width="160">
          <template #default="{ row }">
            <el-select v-model="row.fieldCode" size="small" filterable style="width:100%" :disabled="editingVer?.readOnly">
              <el-option v-for="f in sourceAllFieldsOf(filterTargetSource)" :key="f.fieldCode" :label="`${f.fieldName}(${f.fieldCode})`" :value="f.fieldCode" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column label="比较方式" width="125">
          <template #default="{ row }">
            <el-select v-model="row.op" size="small" style="width:100%" :disabled="editingVer?.readOnly">
              <el-option value="EQ" label="等于 (=)" />
              <el-option value="NEQ" label="不等于 (!=)" />
              <el-option value="IN" label="属于 (逗号分隔)" />
              <el-option value="NOT_IN" label="不属于" />
              <el-option value="GT" label="大于 (>)" />
              <el-option value="GTE" label="大于等于 (>=)" />
              <el-option value="LT" label="小于 (<)" />
              <el-option value="LTE" label="小于等于 (<=)" />
              <el-option value="IS_EMPTY" label="为空" />
              <el-option value="NOT_EMPTY" label="不为空" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column label="比较值">
          <template #default="{ row }">
            <el-input
              v-if="!['IS_EMPTY', 'NOT_EMPTY'].includes(row.op)"
              v-model="row.value"
              size="small"
              :disabled="editingVer?.readOnly"
              placeholder="输入值（多值用逗号分隔）"
            />
            <span v-else class="hint">无需填值</span>
          </template>
        </el-table-column>
        <el-table-column v-if="!editingVer?.readOnly" label="删" width="46" align="center">
          <template #default="{ $index }">
            <el-button link type="danger" size="small" @click="filterTargetSource.fieldFilters.splice($index, 1)">删</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>
    <template #footer>
      <el-button type="primary" @click="sourceFilterVisible = false">完成</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { copy, isFixedField, isLocalFormPending, type Draft } from '../composables/draft'
import { watch, computed, onUnmounted, reactive, ref, toRef } from 'vue'
import { ElMessage } from 'element-plus'
import type { TemplateVersion, Field, RuleSource, Rule, RuleForm, TemplateSummary } from '../types'
import { templateApi as api } from '../api'
import ValidationRulePane from './ValidationRulePane.vue'
import { usePane, type PaneProps } from '../composables/usePane'

const props = defineProps<PaneProps & { catalog: TemplateSummary[] }>()
const emit = defineEmits<{ change: [draft: Draft], pending: [dirty: boolean] }>()
const { editingVer, currentBlock, dataFields, markDirty, confirmRemoval } = usePane(props, next => emit('change', next))
const allTemplatesCatalog = toRef(props, 'catalog')
const externalTmplCache = reactive<Record<string, TemplateVersion>>({})

const otherNonQueryBlocks = computed(() =>
  (editingVer.value?.blocks || []).filter(
    (b) => b.blockKey !== currentBlock.value?.blockKey && b.tableType !== 'QUERY'
  )
)

const externalTemplateOptions = computed(() => {
  const curTmplGid = String(editingVer.value?.tmplGid || '')
  const curScope = editingVer.value?.scopeType || 'COMMON'
  const curOwner = editingVer.value?.ownerTaskGid != null ? String(editingVer.value.ownerTaskGid) : ''
  return allTemplatesCatalog.value.filter((t) => {
    if (!t.latestVersionGid) return false
    if (String(t.tmplGid) === curTmplGid) return false
    if (t.primaryTableType === 'QUERY') return false
    // 作用域规则（选项A）：公共模板仅能引用公共模板；任务专用模板可引用公共模板及同任务专用模板
    if (curScope === 'COMMON') return t.scopeType === 'COMMON'
    if (t.scopeType === 'TASK') return String(t.ownerTaskGid || '') === curOwner
    return true
  })
})

async function ensureExternalTmplLoaded(tmplGid: string) {
  if (!tmplGid || externalTmplCache[tmplGid]) return externalTmplCache[tmplGid]
  const meta = allTemplatesCatalog.value.find((t) => String(t.tmplGid) === String(tmplGid))
  if (!meta?.latestVersionGid) return null
  const ver = await api.version(meta.latestVersionGid)
  externalTmplCache[tmplGid] = ver
  return ver
}

function externalBlocksOf(src: RuleSource) {
  const ver = externalTmplCache[String(src.sourceTmplGid || '')]
  return (ver?.blocks || []).filter((b) => b.tableType !== 'QUERY')
}

function resolveSourceBlockDef(src: RuleSource) {
  if (src.sourceKind === 'OTHER_BLOCK') {
    return (editingVer.value?.blocks || []).find((b) => b.blockKey === src.sourceBlockKey) || null
  }
  if (src.sourceKind === 'EXTERNAL_TEMPLATE') {
    return externalBlocksOf(src).find((b) => b.blockKey === src.sourceBlockKey) || null
  }
  return currentBlock.value
}

function sourceFieldsOf(src: RuleSource) {
  const blk = resolveSourceBlockDef(src)
  return (blk?.fields || []).filter((f: Field) => !isFixedField(f))
}
function sourceAllFieldsOf(src: RuleSource) {
  const blk = resolveSourceBlockDef(src)
  return blk?.fields || []
}
function sourceItemsOf(src: RuleSource) {
  const blk = resolveSourceBlockDef(src)
  return blk?.tableType === 'DIMENSION' ? (blk.items || []) : []
}

function onRuleSourceKindChange(src: RuleSource) {
  src.itemKeys = []
  src.fieldFilters = []
  if (src.sourceKind === 'CURRENT_RECORD') {
    src.sourceBlockKey = ''
    src.sourceTmplGid = ''
    src.sourceTmplName = ''
    src.aggMode = 'SINGLE'
    src.fieldCode = dataFields.value[0]?.fieldCode || ''
    src.fieldKey = dataFields.value[0]?.fieldKey || ''
  } else if (src.sourceKind === 'RECORD_SET') {
    src.sourceBlockKey = ''
    src.sourceTmplGid = ''
    src.sourceTmplName = ''
    src.aggMode = src.aggMode || 'SUM'
    src.fieldCode = dataFields.value[0]?.fieldCode || ''
    src.fieldKey = dataFields.value[0]?.fieldKey || ''
  } else if (src.sourceKind === 'OTHER_BLOCK') {
    src.sourceTmplGid = ''
    src.sourceTmplName = ''
    src.aggMode = src.aggMode || 'SUM'
    const firstOther = otherNonQueryBlocks.value[0]
    src.sourceBlockKey = firstOther?.blockKey || ''
    onSourceBlockChanged(src)
  } else if (src.sourceKind === 'EXTERNAL_TEMPLATE') {
    src.sourceBlockKey = ''
    src.fieldCode = ''
    src.fieldKey = ''
    src.aggMode = src.aggMode || 'SUM'
  }
}

async function onExternalTmplChange(src: RuleSource) {
  const meta = externalTemplateOptions.value.find((t) => String(t.tmplGid) === String(src.sourceTmplGid))
  src.sourceTmplName = meta?.tmplName || ''
  src.sourceBlockKey = ''
  src.fieldCode = ''
  src.fieldKey = ''
  src.itemKeys = []
  src.fieldFilters = []
  const ver = await ensureExternalTmplLoaded(String(src.sourceTmplGid))
  const blks = (ver?.blocks || []).filter((b) => b.tableType !== 'QUERY')
  if (blks.length) {
    src.sourceBlockKey = blks[0].blockKey
    onSourceBlockChanged(src)
  }
}

function onSourceBlockChanged(src: RuleSource) {
  src.itemKeys = []
  src.fieldFilters = []
  const fs = sourceFieldsOf(src)
  src.fieldCode = fs[0]?.fieldCode || ''
  src.fieldKey = fs[0]?.fieldKey || ''
}

function syncRuleSourceFieldKey(src: RuleSource) {
  const hit = sourceFieldsOf(src).find((f: Field) => f.fieldCode === src.fieldCode)
  src.fieldKey = hit?.fieldKey || ''
}

const sourceFilterVisible = ref(false)
const filterTargetSource = ref<RuleSource | null>(null)
function openSourceFilterDialog(src: RuleSource) {
  if (!Array.isArray(src.itemKeys)) src.itemKeys = []
  if (!Array.isArray(src.fieldFilters)) src.fieldFilters = []
  filterTargetSource.value = src
  sourceFilterVisible.value = true
}
function addSourceFilterCond() {
  if (!filterTargetSource.value) return
  if (!Array.isArray(filterTargetSource.value.fieldFilters)) filterTargetSource.value.fieldFilters = []
  const fs = sourceAllFieldsOf(filterTargetSource.value)
  filterTargetSource.value.fieldFilters.push({ fieldCode: fs[0]?.fieldCode || '', op: 'EQ', value: '' })
}
function sourceFilterCount(src: RuleSource) {
  return (src.itemKeys?.length || 0) + (src.fieldFilters?.length || 0)
}

const ruleIdx = ref(-1)
const ruleForm = ref<RuleForm | null>(null)
// 仅实际编辑当前表单字段时标记 pending；新建初始化或切选已有规则均恢复干净态（D-04/D-05）。
let pending = false
watch(ruleForm, (value, previous) => {
  pending = isLocalFormPending(value, previous)
  emit('pending', pending)
}, { deep: true, flush: 'sync' })
onUnmounted(() => {
  pending = false
  emit('pending', false)
})

const ruleTableRef = ref<{setCurrentRow(row: Rule): void} | null>(null)
const expressionTokens = computed(() => [
  ...dataFields.value.filter((field) => field.fieldCode).map((field) => ({
    code: field.fieldCode, label: field.fieldName, source: false
  })),
  ...(ruleForm.value?.sources || []).filter((source) => source.alias?.trim()).map((source) => ({
    code: source.alias, label: `来源变量 ${source.alias}`, source: true
  }))
])
function appendExpressionToken(code: string) {
  if (ruleForm.value) ruleForm.value.expressionText += code
}
function newRule(purpose: 'CALC' | 'VALIDATE') {
  ruleIdx.value = -1
  ruleForm.value = {
    ruleKey: `R_${Date.now().toString(36).toUpperCase()}`,
    ruleName: purpose === 'CALC' ? '新建计算规则' : '新建校验规则',
    rulePurpose: purpose,
    scope: 'EACH_RECORD',
    targetFieldKey: dataFields.value[0]?.fieldKey || '',
    targetItemKey: currentBlock.value.items?.[0]?.itemKey || '*',
    expressionText: '',
    mulNull: 'NULL',
    sumEmpty: 'NULL',
    aggPhase: 'RECALCULATE',
    scale: 2,
    operator: '=',
    tolerance: 0.01,
    severity: 'ERROR',
    message: '',
    sources: []
  }
}
async function selectRule(row: Rule) {
  ruleIdx.value = (currentBlock.value.rules || []).indexOf(row)
  const ns: Rule["config"]["nullStrategy"] = row.config?.nullStrategy || {}
  const srcs = copy(row.expression?.sources || []).map((s): RuleSource => ({
    ...s,
    aggMode: s.aggMode ?? (s.sourceKind === 'CURRENT_RECORD' ? 'SINGLE' : 'SUM'),
    orgScope: s.orgScope || 'SELF',
    sourcePeriod: s.sourcePeriod || 'CURRENT',
    itemKeys: s.itemKeys ?? [],
    fieldFilters: s.fieldFilters ?? [],
    sourceTmplGid: s.sourceTmplGid != null ? String(s.sourceTmplGid) : ''
  }))
  ruleForm.value = {
    ruleKey: row.ruleKey,
    ruleName: row.ruleName,
    rulePurpose: row.rulePurpose || 'CALC',
    scope: row.target?.itemKey && row.target.itemKey !== '*' ? 'SPECIFIED_ITEM' : 'EACH_RECORD',
    targetFieldKey: row.target?.fieldKey || '',
    targetItemKey: row.target?.itemKey || '*',
    expressionText: row.expression?.text || '',
    mulNull: ns.mulNull || 'NULL',
    sumEmpty: ns.sumEmpty || 'NULL',
    aggPhase: row.aggPhase || 'RECALCULATE',
    scale: row.config?.scale ?? 2,
    operator: row.config?.operator || '=',
    tolerance: row.config?.tolerance ?? 0.01,
    severity: row.config?.severity || 'ERROR',
    message: row.config?.message || '',
    sources: srcs
  }
  for (const s of srcs) {
    if (s.sourceKind === 'EXTERNAL_TEMPLATE' && s.sourceTmplGid) {
      await ensureExternalTmplLoaded(s.sourceTmplGid)
    }
  }
}
const FORMULA_SNIPPETS = [
  { label: 'IF(条件, 真, 假)', code: 'IF(A > 0, A, 0)', tip: '条件分支判断（支持嵌套与文本比较）' },
  { label: 'AND()', code: 'AND(A > 0, B > 0)', tip: '逻辑与' },
  { label: 'OR()', code: 'OR(A > 0, B > 0)', tip: '逻辑或' },
  { label: 'ISNULL()', code: 'ISNULL(A)', tip: '判断是否为空' },
  { label: 'NVL()', code: 'NVL(A, 0)', tip: '为空时返回默认值' },
  { label: 'ABS()', code: 'ABS(A)', tip: '绝对值' },
  { label: 'ROUND()', code: 'ROUND(A, 2)', tip: '四舍五入保留小数' },
  { label: 'MAX()', code: 'MAX(A, B)', tip: '取最大值' },
  { label: 'MIN()', code: 'MIN(A, B)', tip: '取最小值' }
]
const hasCrossOrgSource = computed(() =>
  (ruleForm.value?.sources || []).some((s) => s.orgScope && s.orgScope !== 'SELF')
)
function onRuleSourceOrgScopeChange(row: RuleSource) {
  if (row.orgScope && row.orgScope !== 'SELF' && ruleForm.value) {
    ruleForm.value.aggPhase = 'RECALCULATE'
  }
}
function addRuleSource() {
  if (!ruleForm.value) return
  const f0 = dataFields.value[0]
  ruleForm.value.sources.push({
    alias: `V${ruleForm.value.sources.length + 1}`,
    sourceKind: 'CURRENT_RECORD',
    sourceTmplGid: '',
    sourceTmplName: '',
    sourceBlockKey: '',
    fieldKey: f0?.fieldKey || '',
    fieldCode: f0?.fieldCode || '',
    orgScope: 'SELF',
    aggMode: 'SUM',
    sourcePeriod: 'CURRENT',
    itemKeys: [],
    fieldFilters: []
  })
}
// @feature template-designer @rule AT88：写入前本地提示，不阻断编辑
function normalizedItemKey(rule: Rule) {
  const raw = (rule?.target?.itemKey ?? '*').toString().trim()
  return !raw || raw === 'CURRENT' ? '*' : raw
}
function calcTargetKey(rule: Rule) {
  return `${normalizedItemKey(rule)}::${rule?.target?.fieldKey || ''}`
}
// @feature template-designer @rule AT88
function ruleOrderHints(payload: Rule): string[] {
  const others = (currentBlock.value?.rules || []).filter((_r, i: number) => i !== ruleIdx.value)
  const hints: string[] = []
  const ruleKey = (payload.ruleKey || '').trim()
  if (ruleKey && others.some((r) => (r.ruleKey || '').trim() === ruleKey)) {
    hints.push(`规则编码重复：${ruleKey}（保存草稿将失败）`)
  }
  if (payload.rulePurpose !== 'CALC') return hints
  const calcRules = others.filter((r) => (r.rulePurpose || 'CALC') === 'CALC')
  const sameTarget = calcRules.find((r) => calcTargetKey(r) === calcTargetKey(payload))
  if (sameTarget) {
    hints.push(`同目标计算规则已存在：${sameTarget.ruleName || sameTarget.ruleKey}（发布检查将阻断）`)
  }
  const sameField = calcRules.filter((r) => r.target?.fieldKey === payload.target.fieldKey)
  const wildcardRule = sameField.find((r) => normalizedItemKey(r) === '*')
  const itemRule = sameField.find((r) => normalizedItemKey(r) !== '*')
  const selfWildcard = normalizedItemKey(payload) === '*'
  if ((selfWildcard && itemRule) || (!selfWildcard && wildcardRule)) {
    hints.push(`字段 ${payload.target.fieldKey} 同时存在全列规则与指定项目规则，按列表顺序后置覆盖前置（发布检查将提醒）`)
  }
  return hints
}
// @feature template-designer @rule AT88
function moveRule(idx: number, delta: number) {
  if (editingVer.value?.readOnly) return
  const rules = currentBlock.value?.rules
  if (!rules) return
  const target = idx + delta
  if (target < 0 || target >= rules.length) return
  const [moved] = rules.splice(idx, 1)
  rules.splice(target, 0, moved)
  if (ruleIdx.value === idx) ruleIdx.value = target
  else if (ruleIdx.value === target) ruleIdx.value = idx
  markDirty()
}
function saveRuleForm() {
  const f = ruleForm.value
  if (!f) return
  const targetField = currentBlock.value.fields.find((x) => x.fieldKey === f.targetFieldKey)
  const effectiveAggPhase = f.rulePurpose === 'CALC' && currentBlock.value?.tableType === 'DIMENSION'
    ? (hasCrossOrgSource.value ? 'RECALCULATE' : f.aggPhase)
    : 'RECALCULATE'
  const payload = {
    ruleKey: f.ruleKey,
    ruleName: f.ruleName,
    rulePurpose: f.rulePurpose,
    aggPhase: effectiveAggPhase,
    target: {
      fieldKey: f.targetFieldKey,
      fieldCode: targetField?.fieldCode || f.targetFieldKey,
      itemKey: f.scope === 'SPECIFIED_ITEM' ? f.targetItemKey : '*'
    },
    expression: {
      type: 'EXPR_TEXT',
      text: f.expressionText,
      sources: copy(f.sources)
    },
    config: {
      scale: f.scale,
      operator: f.rulePurpose === 'VALIDATE' ? (f.operator || '=') : undefined,
      tolerance: f.rulePurpose === 'VALIDATE' ? (f.tolerance ?? 0.01) : undefined,
      severity: f.severity,
      message: f.message,
      nullStrategy: { mulNull: f.mulNull, sumEmpty: f.sumEmpty }
    }
  }
  const hints = ruleOrderHints(payload)
  if (ruleIdx.value >= 0) currentBlock.value.rules[ruleIdx.value] = payload
  else {
    currentBlock.value.rules.push(payload)
    ruleIdx.value = currentBlock.value.rules.length - 1
  }
  pending = false
  emit('pending', false)
  markDirty()
  if (hints.length) ElMessage.warning('规则已写入草稿：' + hints.join('；'))
  else ElMessage.success('规则已写入草稿（请点击右上角保存草稿持久化）')
}
async function deleteRule(idx: number) {
  const rule = currentBlock.value.rules[idx]
  if (!await confirmRemoval('规则', rule.ruleName || rule.ruleKey)) return
  currentBlock.value.rules.splice(idx, 1)
  if (ruleIdx.value === idx) {
    ruleIdx.value = -1
    ruleForm.value = null
  } else if (ruleIdx.value > idx) {
    ruleIdx.value--
  }
  markDirty()
}

async function locate(key: string) {
  const rule = currentBlock.value.rules.find(r => r.ruleKey === key)
  if (rule) {
    await selectRule(rule)
    ruleTableRef.value?.setCurrentRow(rule)
  }
}
function flush() {
  if (pending && ruleForm.value?.ruleName && ruleForm.value.targetFieldKey) saveRuleForm()
}
defineExpose({ locate, flush })
</script>
<style scoped src="./pane.css"></style>
<style scoped>
.expression-tokens {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.expression-token {
  display: inline-flex;
  background: transparent;
  border: 0;
  padding: 0;
  cursor: pointer;
}
</style>
