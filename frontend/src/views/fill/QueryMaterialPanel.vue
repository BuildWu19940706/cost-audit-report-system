<template>
  <div>
    <!-- 顶部上下文与导出工具栏（查询类资料纯净视图：仅保留返回、单位切换与导出） -->
    <el-card shadow="never" style="margin-bottom:12px">
      <div class="card-toolbar" style="margin-bottom:0">
        <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap">
          <el-button size="small" @click="emit('go-back')">← 返回编制</el-button>
          <strong style="font-size:15px">{{ detail.materialName }}</strong>
          <el-tag size="small">V{{ detail.template?.versionNo }}</el-tag>
          <el-tag size="small" type="success" effect="plain">只读查询</el-tag>
          <span v-if="activeBlock?.reportInfo?.unitInfo" style="font-size:12px;color:#64748b">
            {{ activeBlock.reportInfo.unitInfo }}
          </span>
        </div>

        <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap">
          <template v-if="(detail.siblingInstances || []).length">
            <span style="font-size:12px;color:#475569;font-weight:600">
              {{ allowMultiOrg ? '查询单位（支持多选）：' : '查询单位：' }}
            </span>
            <el-select
              v-if="allowMultiOrg"
              v-model="selectedCompIds"
              multiple
              collapse-tags
              size="small"
              style="width:240px"
              @change="onMultiOrgChange"
            >
              <el-option
                v-for="s in detail.siblingInstances"
                :key="s.compId"
                :label="`${s.compName}${s.delegatedFill ? ' (下级)' : ''}`"
                :value="s.compId"
              />
            </el-select>
            <el-select
              v-else
              :model-value="detail.sourceCompId"
              size="small"
              style="width:195px"
              @change="onSingleOrgChange"
            >
              <el-option
                v-for="s in detail.siblingInstances"
                :key="s.compId"
                :label="`${s.compName}${s.delegatedFill ? ' (下级)' : ''}`"
                :value="s.compId"
              />
            </el-select>
          </template>

          <el-button size="small" type="primary" plain :loading="exportingExcel" :disabled="!result" @click="exportExcel">
            {{ exportAllFlag ? '全量导出 Excel' : '导出当前页 Excel' }}
          </el-button>
          <el-button size="small" :loading="exportingCsv" :disabled="!result || loading" @click="exportCsv">
            {{ exportAllFlag ? '全量导出 CSV' : '导出当前页 CSV' }}
          </el-button>
        </div>
      </div>

      <el-alert
        v-if="multiOrgMode"
        type="info"
        show-icon
        :closable="false"
        style="margin-top:8px"
        :title="`当前正在合并查询 ${selectedCompIds.length} 家单位的实时接口数据，结果列表与导出文件将自动附带「编报单位」列。`"
      />
    </el-card>

    <!-- 查询主卡片 -->
    <el-card shadow="never">
      <el-tabs
        v-if="queryBlocks.length > 1"
        :model-value="activeBlockKey"
        @tab-change="onSwitchBlock"
        style="margin-bottom:8px"
      >
        <el-tab-pane
          v-for="b in queryBlocks"
          :key="b.blockKey"
          :name="b.blockKey"
          :label="b.blockName"
        />
      </el-tabs>

      <!-- 按模板字段动态生成的查询条件表单 -->
      <div v-if="activeBlock" class="query-filter-panel">
        <el-form inline size="small" @submit.prevent="executeQuery(1)">
          <el-form-item v-for="f in queryableFields" :key="f.fieldCode" :label="f.fieldName">
            <template v-if="f.queryMode === 'RANGE'">
              <el-input v-model="filters[f.fieldCode + '_min']" placeholder="最小值" clearable style="width:95px" />
              <span style="margin:0 4px">~</span>
              <el-input v-model="filters[f.fieldCode + '_max']" placeholder="最大值" clearable style="width:95px" />
            </template>
            <el-select
              v-else-if="f.dataType === 'ENUM' || f.enumCode || f.dictCode"
              v-model="filters[f.fieldCode]"
              clearable
              placeholder="全部"
              style="width:140px"
            >
              <el-option v-for="o in enumOptions(f.enumCode || f.dictCode)" :key="o.value" :label="o.label" :value="o.value" />
            </el-select>
            <el-input
              v-else
              v-model="filters[f.fieldCode]"
              clearable
              :placeholder="modePlaceholder(f.queryMode)"
              style="width:155px"
            />
          </el-form-item>

          <el-form-item>
            <el-button type="primary" :loading="loading" @click="executeQuery(1)">执行查询</el-button>
            <el-button @click="resetFilters">重置</el-button>
          </el-form-item>
        </el-form>
      </div>

      <!-- 查询结果表（真多级表头 + 格式化数值 + 多单位列） -->
      <DynamicReportTable
        v-if="activeBlock && result"
        :block="activeBlock"
        :rows="result.rows || []"
        :editable="false"
        :enums="session.enums"
        :selectable="!!result.queryConfig?.multiple"
        :show-org-column="multiOrgMode"
        :max-height="460"
      />

      <!-- 分页器 -->
      <div v-if="result && result.queryConfig?.pagination !== false" class="query-pager-bar">
        <span style="font-size:12px;color:#64748b">
          {{ activeBlock?.reportInfo?.instructions || '只读查询实时接口数据，支持按当前条件导出 Excel 与 CSV。' }}
        </span>
        <el-pagination
          v-model:current-page="pageNo"
          v-model:page-size="pageSize"
          :page-sizes="result.queryConfig?.pageSizes || [20, 50, 200, 500]"
          :total="result.total || 0"
          layout="total, sizes, prev, pager, next"
          size="small"
          @current-change="executeQuery"
          @size-change="() => executeQuery(1)"
        />
      </div>

      <!-- 可折叠接口入参预览 -->
      <el-collapse v-if="result" style="margin-top:14px">
        <el-collapse-item :title="`本次接口入参预览（接口：${result.resourceCode}）`" name="params">
          <pre class="param-preview">{{ JSON.stringify(result.resolvedParams, null, 2) }}</pre>
        </el-collapse-item>
      </el-collapse>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../../api/client'
import { useSessionStore } from '../../stores/session'
import DynamicReportTable from '../../components/DynamicReportTable.vue'
import { exportRowsToCsv } from '../../utils/headerTree'

const props = defineProps<{ detail: any }>()
const emit = defineEmits<{
  (e: 'go-back'): void
  (e: 'switch-unit', compId: string): void
}>()

const session = useSessionStore()
const activeBlockKey = ref('')
const selectedCompIds = ref<string[]>([])
const filters = reactive<Record<string, any>>({})
const pageNo = ref(1)
const pageSize = ref(20)
const loading = ref(false)
const exportingExcel = ref(false)
const exportingCsv = ref(false)
let querySequence = 0
let lastQuery: ReturnType<typeof queryRequest> | undefined
const result = ref<any>(null)

const queryBlocks = computed(() =>
  (props.detail?.template?.blocks || []).filter((b: any) => b.tableType === 'QUERY')
)
const activeBlock = computed(() =>
  queryBlocks.value.find((b: any) => b.blockKey === activeBlockKey.value) || queryBlocks.value[0] || null
)
const allowMultiOrg = computed(() => !!activeBlock.value?.queryConfig?.allowMultiOrgSelect)
const multiOrgMode = computed(() => allowMultiOrg.value && selectedCompIds.value.length > 1)
const queryableFields = computed(() =>
  (activeBlock.value?.fields || []).filter((f: any) => f.queryable)
)
const exportAllFlag = computed(() => result.value?.queryConfig?.exportAll !== false)

function enumOptions(code: string) {
  return session.enums.find((e) => e.code === code)?.options || []
}
function modePlaceholder(mode: string) {
  return ({ LIKE: '模糊查询', EQ: '精确匹配', IN: '逗号分隔多值' } as any)[mode] || '请输入'
}

async function initFromDetail() {
  if (!props.detail) return
  Object.keys(filters).forEach((k) => delete filters[k])
  activeBlockKey.value = props.detail.activeBlockKey || queryBlocks.value[0]?.blockKey || ''
  selectedCompIds.value = props.detail.sourceCompId ? [props.detail.sourceCompId] : []
  pageSize.value = activeBlock.value?.queryConfig?.defaultPageSize || 20
  await executeQuery(1)
}

function queryRequest() {
  return {
    url: `/materials/${props.detail.relUnitGid}/query`,
    body: {
      blockKey: activeBlock.value.blockKey,
      compIds: selectedCompIds.value.length ? [...selectedCompIds.value] : [props.detail.sourceCompId],
      filters: { ...filters },
      pageNum: pageNo.value,
      pageSize: pageSize.value
    }
  }
}

async function executeQuery(targetPage = pageNo.value) {
  if (!props.detail?.relUnitGid || !activeBlock.value) return
  pageNo.value = targetPage
  const sequence = ++querySequence
  const request = queryRequest()
  loading.value = true
  result.value = null
  try {
    const response = await api.post(request.url, request.body)
    if (sequence === querySequence) {
      result.value = response
      lastQuery = request
    }
  } finally {
    if (sequence === querySequence) loading.value = false
  }
}

function resetFilters() {
  Object.keys(filters).forEach((k) => delete filters[k])
  executeQuery(1)
}

function onSwitchBlock(bk: any) {
  const nextBk = String(bk)
  if (nextBk === activeBlockKey.value) return
  activeBlockKey.value = nextBk
  Object.keys(filters).forEach((k) => delete filters[k])
  pageSize.value = activeBlock.value?.queryConfig?.defaultPageSize || 20
  executeQuery(1)
}

function onSingleOrgChange(compId: string) {
  emit('switch-unit', compId)
}

function onMultiOrgChange(compIds: string[]) {
  if (!compIds.length) {
    selectedCompIds.value = [props.detail.sourceCompId]
    executeQuery(1)
    return
  }
  if (compIds.length === 1 && compIds[0] !== props.detail.sourceCompId) {
    emit('switch-unit', compIds[0])
    return
  }
  executeQuery(1)
}

async function exportExcel() {
  if (!props.detail?.relUnitGid || !activeBlock.value) return
  exportingExcel.value = true
  try {
    const resp: any = await api.post(
      `/materials/${props.detail.relUnitGid}/query/export`,
      {
        blockKey: activeBlock.value.blockKey,
        compIds: selectedCompIds.value.length ? selectedCompIds.value : [props.detail.sourceCompId],
        filters: { ...filters },
        pageNum: pageNo.value,
        pageSize: pageSize.value
      },
      { responseType: 'blob' }
    )
    const url = URL.createObjectURL(new Blob([resp.data]))
    const a = document.createElement('a')
    a.href = url
    const unitTag = multiOrgMode.value ? `多单位(${selectedCompIds.value.length}家)` : (props.detail.sourceCompName || '')
    a.download = `${props.detail.materialName}_${unitTag}_查询导出.xlsx`
    a.click()
    URL.revokeObjectURL(url)
    ElMessage.success('原版式 Excel 导出成功')
  } finally {
    exportingExcel.value = false
  }
}

async function exportCsv() {
  if (!result.value || !activeBlock.value || !lastQuery) return
  let rowsToExport = result.value.rows || []
  const request = lastQuery
  const includeOrg = multiOrgMode.value
  const unitTag = includeOrg ? `多单位(${request.body.compIds.length}家)` : (props.detail.sourceCompName || '')
  const filename = `${props.detail.materialName}_${unitTag}_查询导出.csv`
  const fields = activeBlock.value.fields || []
  exportingCsv.value = true
  try {
    if (exportAllFlag.value && result.value.total > rowsToExport.length) {
      // 沿用上次已执行的筛选条件，避免将表单中尚未提交的修改带入导出。
      const full: any = await api.post(request.url, request.body, { params: { includeAllRows: true } })
      rowsToExport = full.allMatchedRows ?? full.rows ?? []
    }
    exportRowsToCsv(filename, fields, rowsToExport, includeOrg)
    ElMessage.success(`已导出 ${rowsToExport.length} 条记录`)
  } finally {
    exportingCsv.value = false
  }
}

watch(
  () => [props.detail?.relUnitGid, props.detail?.tmplVersionGid],
  () => {
    initFromDetail()
  },
  { immediate: true }
)
</script>

<style scoped>
.query-filter-panel {
  padding: 12px 12px 0;
  margin-bottom: 12px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
}
.query-pager-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 12px;
  flex-wrap: wrap;
  gap: 8px;
}
.param-preview {
  background: #0f172a;
  color: #e2e8f0;
  padding: 10px 12px;
  border-radius: 6px;
  font-size: 12px;
  margin: 0;
}
</style>
