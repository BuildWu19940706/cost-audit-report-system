<template>
  <el-dialog
    :model-value="visible"
    :title="dialogTitle"
    width="95%"
    top="2.5vh"
    :before-close="handleBeforeClose"
    destroy-on-close
  >
    <div v-if="editingVer" class="designer-root" v-loading="busy" :inert="busy">
      <!-- 顶部控制栏：版本切换、数据块切换、检查/保存/发布 -->
      <div class="designer-topbar">
        <div class="topbar-left">
          <span class="lbl">模板版本：</span>
          <el-select
            aria-label="模板版本"
            :model-value="String(editingVer.tmplVersionGid)"
            size="small"
            style="width:170px"
            @change="onSwitchVersion"
          >
            <el-option
              v-for="v in versions"
              :key="v.tmplVersionGid"
              :label="`V${v.versionNo} · ${v.versionState === 'DRAFT' ? '草稿' : '已发布'}`"
              :value="String(v.tmplVersionGid)"
            />
          </el-select>
          <el-button
            v-if="editingVer.readOnly && !hasDraftVersion"
            size="small"
            type="warning"
            plain
            @click="createAdjustmentDraft"
          >
            基于此版创建调整草稿
          </el-button>
          <el-divider direction="vertical" />
          <span class="lbl">当前数据块：</span>
          <el-radio-group v-model="activeBlockIdx" aria-label="当前数据块" size="small">
            <el-radio-button v-for="(b, idx) in editingVer.blocks" :key="b.blockKey + '_' + idx" :value="idx">
              {{ b.blockName }} ({{ typeShort(b.tableType) }})
            </el-radio-button>
          </el-radio-group>
        </div>

        <div class="topbar-right">
          <el-tag v-if="dirty" role="status" type="warning" size="small">草稿有未保存修改</el-tag>
          <el-button v-if="!editingVer.readOnly" size="small" @click="saveDraft">保存草稿</el-button>
          <el-button v-if="!editingVer.readOnly" size="small" type="warning" plain @click="checkDraft">检查模型</el-button>
          <el-button v-if="!editingVer.readOnly" size="small" type="success" @click="publishDraft">发布整个模板</el-button>
        </div>
      </div>

      <el-alert
        v-if="editingVer.readOnly"
        type="info"
        :closable="false"
        style="margin-bottom:10px"
        title="当前为已发布历史版本（只读），不可直接修改；如需调整请点击上方“基于此版创建调整草稿”。"
      />

      <!-- 按块类型启用配置页签 -->
      <el-tabs :key="editingVer.tmplVersionGid" v-model="activeTab" type="border-card" class="designer-tabs">
        <el-tab-pane lazy label="数据块管理" name="blocks">
          <BlockNavSidebar v-if="activeTab === 'blocks'" ref="blockNav" :report-types="reportTypes" @select="activeBlockIdx = $event" @configure="activeTab = 'fields'"
            :version="editingVer" :index="activeBlockIdx" @change="update" />
        </el-tab-pane>
        <el-tab-pane lazy v-if="currentBlock" label="报表信息与操作配置" name="info">
          <BasicMetaPane section="info"
            :version="editingVer" :index="activeBlockIdx" @change="update" :key="activeBlockIdx" v-if="activeTab === 'info'" />
        </el-tab-pane>
        <el-tab-pane lazy v-if="currentBlock && currentBlock.tableType === 'DETAIL'" label="存储配置" name="storage">
          <BasicMetaPane section="storage"
            :version="editingVer" :index="activeBlockIdx" @change="update" :key="activeBlockIdx" v-if="activeTab === 'storage'" />
        </el-tab-pane>
        <el-tab-pane lazy v-if="currentBlock" label="字段定义" name="fields">
          <FieldSchemaPane
            :version="editingVer" :index="activeBlockIdx" @change="update" :key="activeBlockIdx" v-if="activeTab === 'fields'" />
        </el-tab-pane>
        <el-tab-pane lazy v-if="currentBlock && currentBlock.tableType === 'DIMENSION'" label="固定项目" name="items">
          <DimensionItemPane
            :version="editingVer" :index="activeBlockIdx" @change="update" :key="activeBlockIdx" v-if="activeTab === 'items'" />
        </el-tab-pane>
        <el-tab-pane lazy v-if="currentBlock && currentBlock.tableType === 'DIMENSION'" label="单元格与汇总配置" name="grid">
          <CellOverrideGridPane
            :version="editingVer" :index="activeBlockIdx" @change="update" :key="activeBlockIdx" v-if="activeTab === 'grid'" />
        </el-tab-pane>
        <el-tab-pane lazy v-if="currentBlock && currentBlock.tableType === 'QUERY'" label="查询接口配置" name="interface">
          <BasicMetaPane section="interface"
            :version="editingVer" :index="activeBlockIdx" @change="update" :key="activeBlockIdx" v-if="activeTab === 'interface'" />
        </el-tab-pane>
        <el-tab-pane lazy v-if="currentBlock && currentBlock.tableType !== 'QUERY'" label="计算与校验规则" name="rules">
          <FormulaRulePane ref="rules" @pending="setPending('rules', $event)" :catalog="catalog"
            :version="editingVer" :index="activeBlockIdx" @change="update" :key="activeBlockIdx" />
        </el-tab-pane>
        <el-tab-pane lazy v-if="currentBlock && currentBlock.tableType !== 'QUERY'" label="取数规则配置" name="fetch">
          <FetchPlanPane ref="fetch" @pending="setPending('fetch', $event)"
            :version="editingVer" :index="activeBlockIdx" @change="update" :key="activeBlockIdx" />
        </el-tab-pane>
        <el-tab-pane lazy v-if="currentBlock" :label="currentBlock?.tableType === 'QUERY' ? '展示预览' : '填报预览'" name="preview">
          <HeaderTreePreviewPane :block="currentBlock" v-if="activeTab === 'preview'" />
        </el-tab-pane>
      </el-tabs>
    </div>
    <PublishCheckDrawer v-if="checkVisible" v-model="checkVisible" :issues="checkIssues" @locate="locateCheckIssue" />
  </el-dialog>
</template>

<script setup lang="ts">
import { nextTick, ref } from 'vue'
import { ElMessageBox } from 'element-plus'
import type { ReportType, CheckIssue } from '../types'
import { useTemplateDesigner } from '../composables/useTemplateDesigner'
import BlockNavSidebar from './BlockNavSidebar.vue'
import BasicMetaPane from './BasicMetaPane.vue'
import FieldSchemaPane from './FieldSchemaPane.vue'
import DimensionItemPane from './DimensionItemPane.vue'
import CellOverrideGridPane from './CellOverrideGridPane.vue'
import FormulaRulePane from './FormulaRulePane.vue'
import FetchPlanPane from './FetchPlanPane.vue'
import HeaderTreePreviewPane from './HeaderTreePreviewPane.vue'
import PublishCheckDrawer from './PublishCheckDrawer.vue'

const props = defineProps<{
  visible: boolean
  versionGid: string | number | null
  reportTypes: ReportType[]
}>()

const emit = defineEmits<{ 'update:visible': [visible: boolean], saved: [], published: [] }>()
const blockNav = ref<InstanceType<typeof BlockNavSidebar>>()
const rules = ref<InstanceType<typeof FormulaRulePane>>()
const fetch = ref<InstanceType<typeof FetchPlanPane>>()
const {
  editingVer, currentBlock, activeBlockIdx, activeTab, dialogTitle, dirty, busy,
  versions, catalog, hasDraftVersion, checkVisible, checkIssues, update, setPending, discard,
  onSwitchVersion, createAdjustmentDraft, saveDraft, checkDraft, publishDraft
} = useTemplateDesigner(props, event => event === 'saved' ? emit('saved') : emit('published'), () => {
  if (activeTab.value === 'rules') rules.value?.flush()
  if (activeTab.value === 'fetch') fetch.value?.flush()
})

function typeShort(t: string) {
  return t === 'DIMENSION' ? '维度' : t === 'QUERY' ? '查询' : '明细'
}
async function handleBeforeClose(done: () => void) {
  if (busy.value) return
  if (dirty.value) {
    try {
      await ElMessageBox.confirm('模板草稿有未保存修改，确定关闭并放弃修改吗？', '未保存提醒', {
        confirmButtonText: '放弃并关闭',
        cancelButtonText: '继续编辑',
        type: 'warning'
      })
    } catch {
      return
    }
  }
  discard()
  emit('update:visible', false)
  done()
}

const checkCodesByTab = {
  fields: ['NO_FIELDS', 'DUP_FIELD_KEY', 'DUP_FIELD_CODE', 'RESERVED_SYSTEM_CODE', 'MISSING_ENUM_CODE',
    'INVALID_ENUM_CODE', 'MISSING_ITEM_CODE_FIELD', 'MISSING_HEADER_GROUP_PATH', 'QUERY_FILTER_NOT_PUSHABLE',
    'QUERY_MISSING_VISIBLE_ORG_FIELD', 'ENTITY_MISSING_VISIBLE_ORG_FIELD'],
  items: ['DUP_ITEM_KEY', 'DUP_ITEM_CODE'],
  rules: ['INVALID_OTHER_BLOCK', 'MISSING_SOURCE_BLOCK', 'QUERY_BLOCK_SOURCE', 'MISSING_SOURCE_FIELD',
    'MISSING_EXT_TMPL', 'EXT_SELF_REF', 'EXT_NOT_PUBLISHED', 'EXT_SCOPE_FORBIDDEN', 'MISSING_EXT_BLOCK',
    'EXT_QUERY_FORBIDDEN', 'MISSING_EXT_FIELD', 'DUP_CALC_TARGET', 'CALC_SCOPE_OVERLAP', 'SELF_REF_RULE',
    'CYCLE_RULE', 'EXT_CYCLE_RULE'],
  interface: ['MISSING_QUERY_INTERFACE', 'INVALID_QUERY_INTERFACE', 'QUERY_CONTRACT_MISSING',
    'QUERY_RESOURCE_NO_PAGING', 'QUERY_RESOURCE_NO_MULTI_ORG', 'QUERY_RESOURCE_NO_ROW_ORG_ID',
    'QUERY_MISSING_CTX_ORGS_MAPPING'],
  info: ['INVALID_FIXED_PARAM', 'DUP_FIXED_PARAM', 'INVALID_PAGE_SIZE', 'INVALID_DYNAMIC_HEADER_EXPORT',
    'MISSING_HEADER_SOURCE_ITEM', 'INVALID_HEADER_REPLACE_TARGET', 'AGG_FORBIDDEN',
    'DIMENSION_MULTI_ORG_FORBIDDEN', 'QUERY_PAGINATION_REQUIRED']
}

async function locateCheckIssue(issue: CheckIssue) {
  if (!editingVer.value) return
  const blocks = editingVer.value.blocks
  const tab = Object.entries(checkCodesByTab).find(([, codes]) => codes.includes(issue.code))?.[0] || 'blocks'
  let idx = blocks.findIndex((block) => block.blockKey === issue.blockKey)
  if (!issue.blockKey && tab === 'rules' && !currentBlock.value?.rules?.length) {
    idx = blocks.findIndex((block) => block.tableType !== 'QUERY' && block.rules?.length)
  }
  if (idx >= 0) activeBlockIdx.value = idx
  activeTab.value = tab
  checkVisible.value = false
  await nextTick()
  if (issue.ruleKey) await rules.value?.locate(issue.ruleKey)
  if (issue.code === 'NO_BLOCKS') blockNav.value?.add()
}
</script>

<style scoped>
.designer-topbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
  padding: 10px 12px;
  background: #f8fafc;
  border-radius: 6px;
  border: 1px solid #e2e8f0;
}
.topbar-left, .topbar-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.lbl {
  font-size: 12px;
  color: #475569;
  font-weight: 600;
}
</style>
