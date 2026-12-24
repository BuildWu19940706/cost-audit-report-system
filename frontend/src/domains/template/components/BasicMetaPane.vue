<template>
  <template v-if="section === 'info'">
    <el-row :gutter="18">
      <el-col :span="12">
        <el-form label-width="135px" size="small">
          <el-form-item label="模板名称">
            <el-input v-model="editingVer.manifest.tmplName" :disabled="editingVer.readOnly" @input="markDirty" />
          </el-form-item>
          <el-form-item label="当前块展示标题">
            <el-input v-model="currentBlock.reportInfo.title" :disabled="editingVer.readOnly" @input="markDirty" />
          </el-form-item>
          <el-form-item label="右上角单位信息">
            <el-input v-model="currentBlock.reportInfo.unitInfo" placeholder="例如：单位：万元、公里" :disabled="editingVer.readOnly" @input="markDirty" />
          </el-form-item>
          <el-form-item label="底部填报说明">
            <el-input v-model="currentBlock.reportInfo.instructions" type="textarea" :rows="4" :disabled="editingVer.readOnly" @input="markDirty" />
          </el-form-item>
        </el-form>
      </el-col>

      <el-col :span="12">
        <el-card shadow="never" style="background:#f8fafc">
          <template #header>
            <strong style="font-size:13px">填报页单位控制与查询操作配置</strong>
          </template>
          <el-form label-width="175px" size="small">
            <el-form-item label="填报页单位允许多选查看">
              <el-switch
                v-model="currentBlock.queryConfig.allowMultiOrgSelect"
                :disabled="editingVer.readOnly"
                @change="markDirty"
              />
              <span class="hint" style="margin-left:8px">
                按数据块独立生效：开启后该块在填报页展示单位多选控件，中间层级单位进入时默认全选本级及全部下级（多选只读合并查看，单选可编辑）
              </span>
            </el-form-item>
            <!-- @feature template-designer @rule AT70 @rule AT72 -->
            <template v-if="currentBlock.tableType === 'DETAIL'">
              <el-form-item label="允许手动新增明细行">
                <el-switch v-model="currentBlock.queryConfig.allowManualAdd" :disabled="editingVer.readOnly" @change="markDirty" />
                <span class="hint" style="margin-left:8px">
                  关闭后，填报页隐藏新增明细行按钮，保存时会拦截新增行。已有行仍可编辑和删除。
                </span>
              </el-form-item>
              <el-form-item label="Excel 导入策略">
                <el-radio-group
                  v-model="currentBlock.queryConfig.excelImportPolicy"
                  :disabled="editingVer.readOnly"
                  @change="onExcelImportPolicyChange"
                >
                  <el-radio value="FULL">允许完整导入</el-radio>
                  <el-radio value="UPDATE_ONLY">仅覆盖更新已有行</el-radio>
                  <el-radio value="DISABLED">禁止导入</el-radio>
                </el-radio-group>
                <div class="hint" style="line-height:1.5;margin-top:4px">
                  完整导入支持下载空白模板及新增/覆盖/追加；仅覆盖更新按隐藏主键匹配已有行（禁新增、不删未出现行、仅改可编辑列）；禁止导入将隐藏回导入口。
                </div>
              </el-form-item>
              <!-- @feature template-designer @rule AT86 -->
              <el-form-item label="导出时增加序号列">
                <el-switch
                  :model-value="!!(currentBlock.reportInfo.exportOptions && currentBlock.reportInfo.exportOptions.showRowNo)"
                  :disabled="editingVer.readOnly"
                  @change="onToggleExportRowNo"
                />
                <div class="hint" style="line-height:1.5;margin-top:4px">
                  仅对「正式展示版 Excel」与「合并导出 Excel」生效：明细块最前增加“序号”列，编号跨块、跨表连续；标准 Excel（可回导）与 CSV 不受影响。
                </div>
              </el-form-item>
            </template>
            <template v-if="currentBlock.tableType === 'DIMENSION'">
              <el-form-item label="是否为预置表（预置列）">
                <el-switch
                  v-model="currentBlock.reportInfo.presetTable"
                  :disabled="editingVer.readOnly"
                  @change="onTogglePresetTable"
                />
                <span class="hint" style="margin-left:8px">
                  开启后空位不校验必填、开放列扩容开关，并自动禁用跨单位维度汇总
                </span>
              </el-form-item>
              <el-form-item label="允许预置表列扩容">
                <el-switch
                  v-model="currentBlock.reportInfo.allowColumnExpansion"
                  :disabled="editingVer.readOnly || !currentBlock.reportInfo.presetTable"
                  @change="markDirty"
                />
                <span class="hint" style="margin-left:8px">
                  需先开启“是否为预置表”，开启后可在“单元格与汇总配置”复制选中列扩容
                </span>
              </el-form-item>
              <template v-if="currentBlock.reportInfo.dynamicHeaderExport">
                <el-divider>导出自动替换表头（正式展示版）</el-divider>
                <el-form-item label="启用替换表头合并导出">
                  <el-switch v-model="currentBlock.reportInfo.dynamicHeaderExport.enabled"
                    :disabled="editingVer.readOnly || !currentBlock.reportInfo.presetTable" @change="markDirty" />
                </el-form-item>
                <template v-if="currentBlock.reportInfo.dynamicHeaderExport.enabled">
                  <el-form-item label="表头名称标识行">
                    <el-select :model-value="currentBlock.reportInfo.dynamicHeaderExport.sourceItemKey"
                      :disabled="editingVer.readOnly" clearable filterable placeholder="选择固定项目" @change="selectHeaderSource">
                      <el-option v-for="item in currentBlock.items" :key="item.itemKey"
                        :label="`${item.itemCode} · ${item.itemName}`" :value="item.itemKey" />
                    </el-select>
                  </el-form-item>
                  <el-form-item label="替换目标">
                    <el-radio-group v-model="currentBlock.reportInfo.dynamicHeaderExport.replaceTarget" :disabled="editingVer.readOnly" @change="markDirty">
                      <el-radio value="LEAF_HEADER">替换末级列头（如表4-3）</el-radio>
                      <el-radio value="GROUP_HEADER">替换上层分组头（如表4-9）</el-radio>
                    </el-radio-group>
                  </el-form-item>
                  <el-form-item v-if="currentBlock.reportInfo.dynamicHeaderExport.replaceTarget === 'GROUP_HEADER'" label="剥离叶列旧分组名前缀">
                    <el-switch v-model="currentBlock.reportInfo.dynamicHeaderExport.stripLeafGroupPrefix" :disabled="editingVer.readOnly" @change="markDirty" />
                  </el-form-item>
                  <el-form-item label="展示版正文隐藏标识行">
                    <el-switch v-model="currentBlock.reportInfo.dynamicHeaderExport.hideSourceRow" :disabled="editingVer.readOnly" @change="markDirty" />
                  </el-form-item>
                  <el-form-item label="未填名称空列/空组处理">
                    <el-radio-group v-model="currentBlock.reportInfo.dynamicHeaderExport.emptySlotPolicy" :disabled="editingVer.readOnly" @change="markDirty">
                      <el-radio value="HIDE_EMPTY_COLUMNS">自动隐藏全空列/组</el-radio>
                      <el-radio value="KEEP_TEMPLATE">保留模板原表头</el-radio>
                    </el-radio-group>
                  </el-form-item>
                </template>
              </template>
            </template>
            <template v-if="currentBlock.tableType !== 'DIMENSION'">
              <el-form-item label="查询方式">
                <div style="display:flex;align-items:center;gap:14px;flex-wrap:wrap">
                  <el-switch
                    v-model="currentBlock.queryConfig.pagination"
                    active-text="分页查询"
                    inactive-text="不分页"
                    :disabled="editingVer.readOnly"
                    @change="markDirty"
                  />
                  <el-checkbox
                    v-model="currentBlock.queryConfig.multiple"
                    :disabled="editingVer.readOnly"
                    @change="markDirty"
                  >
                    允许多选
                  </el-checkbox>
                  <el-checkbox
                    v-model="currentBlock.queryConfig.exportAll"
                    :disabled="editingVer.readOnly"
                    @change="markDirty"
                  >
                    全量导出查询结果
                  </el-checkbox>
                </div>
              </el-form-item>
              <template v-if="currentBlock.queryConfig.pagination">
                <el-form-item label="分页档位">
                  <el-select
                    :model-value="currentBlock.queryConfig.pageSizes"
                    multiple
                    style="width:100%"
                    :disabled="editingVer.readOnly"
                    @update:model-value="onPageSizesChange"
                  >
                    <el-option v-for="s in pageSizeChoices" :key="s" :label="`${s} 条/页`" :value="s" />
                  </el-select>
                </el-form-item>
                <el-form-item label="默认每页条数">
                  <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap;width:100%">
                    <el-select
                      v-model="currentBlock.queryConfig.defaultPageSize"
                      :disabled="editingVer.readOnly"
                      style="width:128px"
                      @change="markDirty"
                    >
                      <el-option v-for="s in currentBlock.queryConfig.pageSizes || [20, 50, 200, 500, 1000]" :key="s" :label="`${s} 条/页`" :value="s" />
                    </el-select>
                    <el-input-number
                      v-if="!editingVer.readOnly"
                      v-model="customPageSize"
                      :min="1"
                      :max="10000"
                      :step="50"
                      controls-position="right"
                      placeholder="自定义条数"
                      style="width:120px"
                    />
                    <el-button v-if="!editingVer.readOnly" size="small" @click="addCustomPageSize">添加自定义档位</el-button>
                  </div>
                </el-form-item>
              </template>
            </template>
          </el-form>

          <div style="margin-top:10px">
            <div class="tab-toolbar" style="margin-bottom:6px">
              <div>
                <strong style="font-size:12px">固定查询参数值</strong>
                <span class="hint" style="margin-left:6px">所有报表类型均支持，调用查询接口与接口取数时自动拼接</span>
              </div>
              <el-button v-if="!editingVer.readOnly" size="small" link type="primary" @click="addFixedParam">+ 添加参数</el-button>
            </div>
            <el-table :data="currentBlock.queryConfig.fixedParams || []" border size="small" empty-text="暂无固定查询参数">
              <el-table-column label="参数名" width="130">
                <template #default="{ row }"><el-input v-model="row.paramKey" size="small" placeholder="如 year" :disabled="editingVer.readOnly" @input="markDirty" /></template>
              </el-table-column>
              <el-table-column label="说明" width="120">
                <template #default="{ row }"><el-input v-model="row.label" size="small" placeholder="如 查询年度" :disabled="editingVer.readOnly" @input="markDirty" /></template>
              </el-table-column>
              <el-table-column label="固定值">
                <template #default="{ row }"><el-input v-model="row.value" size="small" placeholder="如 2025" :disabled="editingVer.readOnly" @input="markDirty" /></template>
              </el-table-column>
              <el-table-column v-if="!editingVer.readOnly" label="删" width="52" align="center">
                <template #default="{ $index }">
                  <el-button link type="danger" size="small" @click="currentBlock.queryConfig.fixedParams.splice($index, 1); markDirty()">删</el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </el-card>
      </el-col>
    </el-row>
  </template>
  <template v-if="section === 'storage'">
    <el-descriptions :column="3" border size="small" style="margin-bottom:12px">
      <el-descriptions-item label="存储策略">
        <el-tag size="small" :type="currentBlock.storageMode === 'ENTITY' ? 'warning' : 'primary'">
          {{ currentBlock.storageMode === 'ENTITY' ? '物理明细实体专表' : '公共 JSON 明细表 (OOS_PC_RPT_DTL_DATA)' }}
        </el-tag>
      </el-descriptions-item>
      <el-descriptions-item label="业务类型">{{ currentBlock.businessType || 'DETAIL' }}</el-descriptions-item>
      <el-descriptions-item label="资源目录ID">{{ currentBlock.resourceGid || '无（动态JSON）' }}</el-descriptions-item>
    </el-descriptions>

    <div style="font-weight:600;font-size:13px;margin-bottom:6px">内置系统字段（系统自动维护，业务字段不可占用）</div>
    <el-table :data="meta.systemFields" border size="small" style="margin-bottom:12px">
      <el-table-column prop="code" label="系统列名" width="170" />
      <el-table-column prop="name" label="中文名称" width="150" />
      <el-table-column prop="type" label="数据类型" width="120" />
      <el-table-column prop="desc" label="职责说明" />
    </el-table>

    <el-collapse>
      <el-collapse-item title="存储映射预览（JSON 示意）" name="jsonPreview">
        <pre class="code-preview">{{ storageMappingPreview }}</pre>
      </el-collapse-item>
    </el-collapse>
  </template>
  <template v-if="section === 'interface'">
    <div class="tab-toolbar">
      <el-button size="small" @click="resourceCatalogVisible = true">查看系统接口与实体目录</el-button>
    </div>
    <el-form label-width="120px" size="small" style="max-width:600px;margin-bottom:12px">
      <el-form-item label="绑定预置查询接口">
        <el-select v-model="currentBlock.queryInterface.resourceCode" style="width:100%" :disabled="editingVer.readOnly" @change="markDirty">
          <el-option
            v-for="r in apiResources"
            :key="r.resourceCode"
            :label="`${r.resourceName} (${r.resourceCode})`"
            :value="r.resourceCode"
          />
        </el-select>
      </el-form-item>
    </el-form>
    <el-row :gutter="16">
      <el-col :span="12">
        <div class="tab-toolbar">
          <strong style="font-size:13px">请求参数映射</strong>
          <el-button v-if="!editingVer.readOnly" size="small" link type="primary" @click="addQueryParamMapping">+ 新增</el-button>
        </div>
        <el-table :data="currentBlock.queryInterface.paramMappings || []" border size="small">
          <el-table-column label="接口参数名" width="130">
            <template #default="{ row }"><el-input v-model="row.paramName" size="small" :disabled="editingVer.readOnly" @input="markDirty" /></template>
          </el-table-column>
          <el-table-column label="取值来源" width="130">
            <template #default="{ row }">
              <el-select v-model="row.sourceType" size="small" :disabled="editingVer.readOnly" @change="markDirty">
                <el-option value="CTX_ORG" label="当前单位" />
                <el-option value="CTX_TASK" label="当前任务" />
                <el-option value="CTX_VERSION" label="当前数据版本" />
                <el-option value="FIXED" label="固定常量" />
                <el-option value="FIELD" label="查询条件字段" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column label="常量值/字段编码">
            <template #default="{ row }"><el-input v-model="row.fieldCode" size="small" :disabled="editingVer.readOnly" @input="markDirty" /></template>
          </el-table-column>
          <el-table-column v-if="!editingVer.readOnly" label="删" width="52" align="center">
            <template #default="{ $index }"><el-button link type="danger" size="small" @click="currentBlock.queryInterface.paramMappings.splice($index, 1); markDirty()">删</el-button></template>
          </el-table-column>
        </el-table>
      </el-col>
      <el-col :span="12">
        <div class="tab-toolbar">
          <strong style="font-size:13px">返回字段映射</strong>
          <el-button v-if="!editingVer.readOnly" size="small" link type="primary" @click="addQueryResultMapping">+ 新增</el-button>
        </div>
        <el-table :data="currentBlock.queryInterface.resultMappings || []" border size="small">
          <el-table-column label="接口返回键">
            <template #default="{ row }"><el-input v-model="row.sourceField" size="small" :disabled="editingVer.readOnly" @input="markDirty" /></template>
          </el-table-column>
          <el-table-column label="模板字段">
            <template #default="{ row }">
              <el-select v-model="row.targetField" size="small" :disabled="editingVer.readOnly" style="width:100%" @change="markDirty">
                <el-option v-for="f in currentBlock.fields" :key="f.fieldCode" :label="`${f.fieldName} (${f.fieldCode})`" :value="f.fieldCode" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column v-if="!editingVer.readOnly" label="删" width="52" align="center">
            <template #default="{ $index }"><el-button link type="danger" size="small" @click="currentBlock.queryInterface.resultMappings.splice($index, 1); markDirty()">删</el-button></template>
          </el-table-column>
        </el-table>
      </el-col>
    </el-row>
  </template>
  <ResourceCatalog v-if="resourceCatalogVisible" v-model="resourceCatalogVisible" />
</template>

<script setup lang="ts">
import { type Draft } from '../composables/draft'
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useMetaStore } from '../../../stores/meta.store'
import ResourceCatalog from './ResourceCatalog.vue'
import { usePane, type PaneProps } from '../composables/usePane'

const props = defineProps<PaneProps & { section: 'info' | 'storage' | 'interface' }>()
const emit = defineEmits<{ change: [draft: Draft] }>()
const { editingVer, currentBlock, markDirty } = usePane(props, next => emit('change', next))
const meta = useMetaStore()
const apiResources = computed(() =>
  meta.resources.filter((r) => ['MID_API', 'INNER_API', 'QUERY_API', 'API'].includes(r.resourceKind ?? '') || String(r.resourceCode || '').startsWith('IF_'))
)
const resourceCatalogVisible = ref(false)
function selectHeaderSource(itemKey: string) {
  const item = currentBlock.value.items.find((it) => it.itemKey === itemKey)
  const config = currentBlock.value.reportInfo.dynamicHeaderExport
  if (!config) return
  config.sourceItemKey = item?.itemKey || ''
  config.sourceItemCode = item?.itemCode || ''
  markDirty()
}

// 2. 报表信息分页档位与固定参数
const customPageSize = ref<number>(100)
const pageSizeChoices = computed(() => {
  const base = [20, 50, 100, 200, 500, 1000]
  const cur: number[] = currentBlock.value?.queryConfig?.pageSizes || []
  return Array.from(new Set([...base, ...cur])).sort((a, b) => a - b)
})
function onPageSizesChange(vals: number[]) {
  const next = Array.from(new Set((vals || []).map(Number).filter((n) => Number.isInteger(n) && n >= 1 && n <= 10000))).sort((a, b) => a - b)
  if (!next.length) {
    ElMessage.warning('至少保留一个分页档位')
    return
  }
  currentBlock.value.queryConfig.pageSizes = next
  if (!next.includes(currentBlock.value.queryConfig.defaultPageSize)) {
    currentBlock.value.queryConfig.defaultPageSize = next[0]
  }
  markDirty()
}
function addCustomPageSize() {
  const n = Number(customPageSize.value)
  if (!Number.isInteger(n) || n < 1 || n > 10000) {
    ElMessage.warning('自定义分页条数需为 1~10000 的整数')
    return
  }
  const cur: number[] = currentBlock.value.queryConfig.pageSizes || []
  if (!cur.includes(n)) {
    currentBlock.value.queryConfig.pageSizes = [...cur, n].sort((a, b) => a - b)
    markDirty()
    ElMessage.success(`已添加分页档位：${n} 条/页`)
  } else {
    ElMessage.info(`档位 ${n} 条/页 已存在`)
  }
}
function addFixedParam() {
  currentBlock.value.queryConfig.fixedParams.push({ paramKey: '', label: '', value: '' })
  markDirty()
}

// 3. 存储映射预览
const storageMappingPreview = computed(() => {
  const sample: Record<string, unknown> = {}
  for (const f of currentBlock.value?.fields || []) {
    sample[f.fieldCode] = f.dataType === 'NUMBER' ? 0 : f.dataType === 'BOOLEAN' ? false : ''
  }
  return JSON.stringify({
    storageTable: currentBlock.value?.storageMode === 'ENTITY' ? currentBlock.value?.businessType : 'OOS_PC_RPT_DTL_DATA',
    systemColumns: { REL_UNIT_GID: 10001, BLOCK_KEY: currentBlock.value?.blockKey, RECORD_KEY: 'REC_001', ROW_REV: 1 },
    businessPayload: sample
  }, null, 2)
})
function onExcelImportPolicyChange(policy: string) {
  if (currentBlock.value?.queryConfig) {
    currentBlock.value.queryConfig.allowExcelImport = policy !== 'DISABLED'
  }
  markDirty()
}

/** CR-012：正式展示版/合并导出序号列开关（默认关闭，仅明细块）。 */
function onToggleExportRowNo(val: unknown) {
  const block = currentBlock.value
  if (!block) return
  if (!block.reportInfo) block.reportInfo = {}
  const info = block.reportInfo
  info.exportOptions = { ...(info.exportOptions || {}), showRowNo: !!val }
  markDirty()
}

function onTogglePresetTable(val: unknown) {
  const isPreset = !!val
  currentBlock.value.unitAggregation.forbidden = isPreset
  if (isPreset) {
    currentBlock.value.unitAggregation.enabled = false
  } else {
    currentBlock.value.reportInfo.allowColumnExpansion = false
    const config = currentBlock.value.reportInfo.dynamicHeaderExport
    if (config) config.enabled = false
  }
  markDirty()
}

// 7. 查询接口配置
function addQueryParamMapping() {
  currentBlock.value.queryInterface.paramMappings.push({ paramName: '', sourceType: 'FIELD', fieldCode: '' })
  markDirty()
}
function addQueryResultMapping() {
  currentBlock.value.queryInterface.resultMappings.push({ sourceField: '', targetField: '' })
  markDirty()
}
</script>
<style scoped src="./pane.css"></style>
