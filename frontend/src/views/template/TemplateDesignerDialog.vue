<template>
  <el-dialog
    :model-value="visible"
    :title="dialogTitle"
    width="95%"
    top="2.5vh"
    :before-close="handleBeforeClose"
    destroy-on-close
  >
    <div v-if="editingVer" class="designer-root">
      <!-- 顶部控制栏：版本切换、数据块切换、检查/保存/发布 -->
      <div class="designer-topbar">
        <div class="topbar-left">
          <span class="lbl">模板版本：</span>
          <el-select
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
          <el-radio-group v-model="activeBlockIdx" size="small">
            <el-radio-button v-for="(b, idx) in editingVer.blocks" :key="b.blockKey + '_' + idx" :value="idx">
              {{ b.blockName }} ({{ typeShort(b.tableType) }})
            </el-radio-button>
          </el-radio-group>
        </div>

        <div class="topbar-right">
          <el-tag v-if="dirty" type="warning" size="small">草稿有未保存修改</el-tag>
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

      <!-- 10+ 专业设计页签 -->
      <el-tabs v-if="currentBlock" v-model="activeTab" type="border-card" class="designer-tabs">
        <!-- 1. 数据块管理 (D-03) -->
        <el-tab-pane lazy label="数据块管理" name="blocks">
          <div class="tab-toolbar">
            <span class="hint">填报页的数据块下拉列表按此处顺序展示。</span>
            <el-button v-if="!editingVer.readOnly" size="small" type="primary" @click="addBlockVisible = true">+ 新增数据块</el-button>
          </div>
          <el-table :data="editingVer.blocks" border size="small">
            <el-table-column type="index" label="#" width="46" align="center" />
            <el-table-column label="块编码" width="150">
              <template #default="{ row }">
                <el-input v-model="row.blockKey" size="small" :disabled="editingVer.readOnly" @input="markDirty" />
              </template>
            </el-table-column>
            <el-table-column label="块名称" min-width="200">
              <template #default="{ row }">
                <el-input v-model="row.blockName" size="small" :disabled="editingVer.readOnly" @input="markDirty" />
              </template>
            </el-table-column>
            <el-table-column label="报表类型" width="115" align="center">
              <template #default="{ row }">{{ tableTypeLabel(row.tableType) }}</template>
            </el-table-column>
            <el-table-column label="存储方式" width="115" align="center">
              <template #default="{ row }">{{ storageModeLabel(row.storageMode) }}</template>
            </el-table-column>
            <el-table-column label="字段 / 项目" width="115" align="center">
              <template #default="{ row }">{{ row.fields?.length || 0 }} / {{ row.items?.length || 0 }}</template>
            </el-table-column>
            <el-table-column label="操作" width="220" align="center">
              <template #default="{ $index }">
                <el-button link type="primary" size="small" @click="activeBlockIdx = $index; activeTab = 'fields'">配置</el-button>
                <el-button v-if="!editingVer.readOnly" link size="small" :disabled="$index === 0" @click="moveBlock($index, -1)">上移</el-button>
                <el-button v-if="!editingVer.readOnly" link size="small" :disabled="$index === editingVer.blocks.length - 1" @click="moveBlock($index, 1)">下移</el-button>
                <el-button v-if="!editingVer.readOnly" link type="danger" size="small" :disabled="editingVer.blocks.length <= 1" @click="removeBlock($index)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <!-- 2. 报表信息与查询/单位多选配置 (D-04 + allowMultiOrgSelect) -->
        <el-tab-pane lazy label="报表信息与操作配置" name="info">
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
        </el-tab-pane>

        <!-- 3. 存储配置 (D-05, DETAIL专用) -->
        <el-tab-pane lazy v-if="currentBlock.tableType === 'DETAIL'" label="存储配置" name="storage">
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
          <el-table :data="session.systemFields" border size="small" style="margin-bottom:12px">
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
        </el-tab-pane>

        <!-- 4. 字段定义与属性弹窗 (D-06, D-07) -->
        <el-tab-pane lazy label="字段定义" name="fields">
          <div class="tab-toolbar">
            <div style="display:flex;gap:8px;align-items:center">
              <span class="hint">
                {{ currentBlock.tableType === 'DIMENSION' ? '区分固定项目列与填报数据列；点击“改码”自动同步引用，点击“属性”配置多级表头/格式/精度/范围。' : '支持配置查询条件及匹配方式（用于明细页内筛选与查询报表）。' }}
              </span>
            </div>
            <div style="display:flex;gap:8px">
              <el-button size="small" plain @click="enumDictVisible = true">查看枚举字典</el-button>
              <template v-if="!editingVer.readOnly">
                <el-button v-if="currentBlock.tableType === 'DIMENSION'" size="small" plain @click="addField(true)">+ 新增固定项目字段</el-button>
                <el-button v-if="currentBlock.storageMode !== 'ENTITY'" size="small" type="primary" @click="addField(false)">+ 新增填报字段</el-button>
              </template>
            </div>
          </div>

          <el-table :data="currentBlock.fields" border size="small" max-height="420">
            <el-table-column label="分类" width="84" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="isFixedField(row) ? 'info' : 'primary'">
                  {{ isFixedField(row) ? '固定列' : '数据列' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="字段编码" width="155">
              <template #default="{ row }">
                <div style="display:flex;align-items:center;gap:4px">
                  <span class="mono-code">{{ row.fieldCode }}</span>
                  <el-button
                    v-if="!editingVer.readOnly && !row.physicalLocked && row.role !== 'ITEM_CODE'"
                    link type="primary" size="small"
                    @click="openRenameCode(row)"
                  >改码</el-button>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="字段名称（末级表头）" min-width="150">
              <template #default="{ row }">
                <el-input v-model="row.fieldName" size="small" :disabled="editingVer.readOnly" @input="markDirty" />
              </template>
            </el-table-column>
            <el-table-column label="存储映射" width="115">
              <template #default="{ row }">
                <span class="mono-code">{{ row.storagePath ? `列:${row.storagePath}` : `JSON:${row.fieldCode}` }}</span>
              </template>
            </el-table-column>
            <el-table-column label="数据类型（含枚举）" width="215">
              <template #default="{ row }">
                <div style="display:flex;align-items:center;gap:4px">
                  <el-select
                    :model-value="mergedFieldType(row)"
                    size="small"
                    style="flex:1;min-width:0"
                    :disabled="editingVer.readOnly || row.physicalLocked"
                    @change="(val: string) => applyMergedFieldType(row, val)"
                  >
                    <el-option value="TEXT" label="文本" />
                    <el-option value="NUMBER" label="数值" />
                    <el-option value="BOOLEAN" label="布尔（是/否）" />
                    <el-option value="DATE" label="日期" />
                    <el-option
                      v-for="en in primaryEnums"
                      :key="en.code"
                      :value="`ENUM:${en.code}`"
                      :label="enumDisplayLabel(en)"
                    >
                      <div style="display:flex;justify-content:space-between;align-items:center;gap:12px">
                        <span>{{ enumDisplayLabel(en) }}</span>
                        <span style="font-size:var(--rpt-text-caption);color:var(--rpt-text-muted)">{{ (en.options || []).length }}项</span>
                      </div>
                    </el-option>
                  </el-select>
                  <el-popover
                    v-if="row.dataType === 'ENUM' && (row.enumCode || row.dictCode)"
                    placement="left"
                    :width="320"
                    trigger="click"
                  >
                    <template #reference>
                      <el-button link type="primary" size="small" style="padding:0 2px;flex-shrink:0">枚举项</el-button>
                    </template>
                    <div>
                      <div style="font-weight:600;font-size:12px;margin-bottom:6px;display:flex;justify-content:space-between">
                        <span>{{ enumDisplayLabel(enumDictOf(row.enumCode || row.dictCode)) }}</span>
                        <span class="mono-code" style="color:#64748b">{{ resolveCanonicalEnumCode(row.enumCode || row.dictCode) }}</span>
                      </div>
                      <el-table :data="enumDictOf(row.enumCode || row.dictCode)?.options || []" border size="small" max-height="220">
                        <el-table-column prop="value" label="值编码" width="110" />
                        <el-table-column prop="label" label="显示名称" />
                      </el-table>
                    </div>
                  </el-popover>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="显示" width="52" align="center">
              <template #default="{ row }"><el-checkbox v-model="row.visible" :disabled="editingVer.readOnly" @change="markDirty" /></template>
            </el-table-column>
            <el-table-column label="只读" width="52" align="center">
              <template #default="{ row }"><el-checkbox v-model="row.readonly" :disabled="editingVer.readOnly" @change="onToggleReadonly(row)" /></template>
            </el-table-column>
            <el-table-column label="必填" width="52" align="center">
              <template #default="{ row }"><el-checkbox v-model="row.required" :disabled="editingVer.readOnly" @change="markDirty" /></template>
            </el-table-column>
            <el-table-column label="导出" width="52" align="center">
              <template #default="{ row }"><el-checkbox v-model="row.exportable" :disabled="editingVer.readOnly" @change="markDirty" /></template>
            </el-table-column>
            <el-table-column v-if="currentBlock.tableType !== 'DIMENSION'" label="查询条件 / 匹配方式" width="155">
              <template #default="{ row }">
                <div style="display:flex;align-items:center;gap:4px">
                  <el-checkbox v-model="row.queryable" :disabled="editingVer.readOnly" @change="markDirty" />
                  <el-select v-if="row.queryable" v-model="row.queryMode" size="small" :disabled="editingVer.readOnly" style="width:95px" @change="markDirty">
                    <el-option value="EQ" label="精确" />
                    <el-option value="LIKE" label="模糊" />
                    <el-option value="RANGE" label="区间" />
                    <el-option value="IN" label="多值" />
                  </el-select>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="235" align="center" fixed="right">
              <template #default="{ $index, row }">
                <el-button link type="primary" size="small" @click="openFieldProps(row)">属性</el-button>
                <template v-if="!editingVer.readOnly">
                  <el-button link size="small" :disabled="$index === 0" @click="moveField($index, 0)">置顶</el-button>
                  <el-button link size="small" :disabled="$index === 0" @click="moveField($index, $index - 1)">上移</el-button>
                  <el-button link size="small" :disabled="$index === currentBlock.fields.length - 1" @click="moveField($index, $index + 1)">下移</el-button>
                  <el-button link size="small" :disabled="$index === currentBlock.fields.length - 1" @click="moveField($index, currentBlock.fields.length - 1)">置底</el-button>
                </template>
                <el-button
                  v-if="!editingVer.readOnly && !row.physicalLocked && row.role !== 'ITEM_CODE'"
                  link type="danger" size="small"
                  @click="removeField($index, row)"
                >删</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <!-- 5. 固定项目 (D-08, DIMENSION专用) -->
        <el-tab-pane lazy v-if="currentBlock.tableType === 'DIMENSION'" label="固定项目" name="items">
          <div class="tab-toolbar">
            <div style="display:flex;gap:12px;align-items:center;flex-wrap:wrap">
              <el-checkbox v-model="showHiddenFixedCols">
                显示隐藏固定字段列
                <span v-if="hiddenFixedFieldsCount > 0" style="color:var(--rpt-status-warning);font-weight:600">（含 {{ hiddenFixedFieldsCount }} 个隐藏列）</span>
                <span v-else style="color:var(--rpt-text-muted)">（当前无隐藏固定列）</span>
              </el-checkbox>
              <span class="hint">隐藏状态来源于“字段定义”中固定列的“显示”开关；按稳定内部身份 (itemKey) 维护项目兼容。</span>
            </div>
            <el-button v-if="!editingVer.readOnly" size="small" type="primary" @click="addItem">+ 新增固定项目</el-button>
          </div>
          <el-alert
            v-if="!displayedFixedFields.length"
            type="info"
            :closable="false"
            style="margin-bottom:10px"
            title="当前所有固定字段列均已设为隐藏，请勾选上方“显示隐藏固定字段列”展开维护。"
          />
          <el-table :data="currentBlock.items" border size="small" max-height="420">
            <el-table-column type="index" label="#" width="46" align="center" />
            <el-table-column
              v-for="ff in displayedFixedFields"
              :key="ff.fieldKey || ff.fieldCode"
              :label="`${ff.fieldName}${ff.visible === false ? '（隐藏）' : ''}`"
              :min-width="ff.role === 'ITEM_NAME' ? 210 : 145"
            >
              <template #default="{ row }">
                <div style="display:flex;align-items:center;gap:6px">
                  <el-input
                    :model-value="getFixedFieldCellValue(row, ff)"
                    size="small"
                    :disabled="editingVer.readOnly"
                    @update:model-value="(v: string) => setFixedFieldCellValue(row, ff, v)"
                  />
                  <el-tooltip
                    v-if="ff.role === 'ITEM_CODE' && isHeaderIdentifierItem(row)"
                    :content="headerIdentifierHint(row)"
                    placement="top"
                  >
                    <el-tag type="warning" size="small" effect="plain">标识行</el-tag>
                  </el-tooltip>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="itemKey" label="稳定身份" width="110" />
            <el-table-column v-if="!editingVer.readOnly" label="操作" width="205" align="center" fixed="right">
              <template #default="{ $index, row }">
                <el-button link size="small" @click="copyItem($index, row)">复制</el-button>
                <el-button link size="small" :disabled="$index === 0" @click="moveItem($index, -1)">上移</el-button>
                <el-button link size="small" :disabled="$index === currentBlock.items.length - 1" @click="moveItem($index, 1)">下移</el-button>
                <el-tooltip
                  v-if="isHeaderIdentifierItem(row)"
                  :content="headerIdentifierHint(row)"
                  placement="top"
                >
                  <span>
                    <el-button link type="danger" size="small" disabled>删除</el-button>
                  </span>
                </el-tooltip>
                <el-button v-else link type="danger" size="small" @click="removeItem($index, row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <!-- 6. 单元格配置与跨单位汇总字段配置 (D-09, DIMENSION专用) -->
        <el-tab-pane lazy v-if="currentBlock.tableType === 'DIMENSION'" label="单元格与汇总配置" name="grid">
          <el-card shadow="never" style="margin-bottom:12px;background:#f8fafc">
            <div style="display:flex;align-items:center;gap:14px;flex-wrap:wrap">
              <el-checkbox
                v-model="currentBlock.unitAggregation.enabled"
                :disabled="editingVer.readOnly || currentBlock.unitAggregation.forbidden"
                @change="markDirty"
              >
                <strong>启用跨单位维度汇总</strong>
              </el-checkbox>
              <el-tag v-if="currentBlock.unitAggregation.forbidden" type="danger" size="small">
                已开启预置表/预置列模式，自动禁用跨单位维度汇总（关闭预置表开关即可启用）
              </el-tag>
              <template v-if="currentBlock.unitAggregation.enabled">
                <span class="lbl">参与汇总字段：</span>
                <el-select
                  v-model="currentBlock.unitAggregation.fields"
                  multiple
                  collapse-tags
                  size="small"
                  style="width:360px"
                  placeholder="选择参与逐级汇总求和的数值列"
                  :disabled="editingVer.readOnly"
                  @change="markDirty"
                >
                  <el-option
                    v-for="f in dataFields.filter((x: any) => x.dataType === 'NUMBER')"
                    :key="f.fieldKey"
                    :label="`${f.fieldName} (${f.fieldCode})${isWholeColRecalcField(f.fieldKey) ? ' [整列汇总后重算]' : ''}`"
                    :value="f.fieldKey"
                  />
                </el-select>
                <el-tag v-if="!currentBlock.unitAggregation.fields?.length" type="warning" size="small">
                  发布前须至少选择 1 个参与汇总字段
                </el-tag>
              </template>
              <el-divider direction="vertical" />
              <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap">
                <el-tag :type="currentBlock.reportInfo.presetTable ? 'success' : 'info'" size="small" effect="plain">
                  {{ currentBlock.reportInfo.presetTable ? '预置表' : '非预置表' }}
                </el-tag>
                <template v-if="!editingVer.readOnly">
                  <el-tooltip
                    v-if="!currentBlock.reportInfo.presetTable || !currentBlock.reportInfo.allowColumnExpansion"
                    content="请先在“报表信息与操作配置”页签开启“是否为预置表”与“允许预置表列扩容”"
                    placement="top"
                  >
                    <span style="display:inline-flex;gap:6px">
                      <el-button size="small" type="primary" plain disabled>+ 复制选中列</el-button>
                      <el-button v-if="selectedHeaderGroupInfo.cols.length > 1" size="small" type="success" plain disabled>
                        + 复制整组({{ selectedHeaderGroupInfo.cols.length }}列)
                      </el-button>
                    </span>
                  </el-tooltip>
                  <template v-else>
                    <el-button size="small" type="primary" plain @click="clonePresetColumn">
                      + 复制选中列
                    </el-button>
                    <el-button
                      v-if="selectedHeaderGroupInfo.cols.length > 1"
                      size="small"
                      type="success"
                      plain
                      :title="`将“${selectedHeaderGroupInfo.groupPath}”下全部 ${selectedHeaderGroupInfo.cols.length} 列整组复制并继承单元格配置`"
                      @click="clonePresetHeaderGroup"
                    >
                      + 复制整组({{ selectedHeaderGroupInfo.cols.length }}列)
                    </el-button>
                  </template>
                </template>
              </div>
            </div>
          </el-card>

          <el-row :gutter="16">
            <!-- 左侧：单格精调 / 批量范围 + 方案2格式刷 -->
            <el-col :span="10">
              <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:8px;flex-wrap:wrap;gap:6px">
                <el-radio-group v-model="gridMode" size="small" @change="onGridModeChange">
                  <el-radio-button value="SINGLE">单格精调</el-radio-button>
                  <el-radio-button value="BATCH">批量范围</el-radio-button>
                </el-radio-group>
                <div v-if="!editingVer.readOnly" style="display:flex;gap:4px">
                  <el-button size="small" link type="primary" @click="openBrushDialog('COL')">刷列规则</el-button>
                  <el-button size="small" link type="primary" @click="openBrushDialog('ROW')">刷行规则</el-button>
                </div>
              </div>

              <!-- 单格模式 -->
              <el-form v-if="gridMode === 'SINGLE'" label-width="76px" size="small">
                <el-form-item label="固定项目">
                  <el-select v-model="gridSel.itemKey" filterable style="width:100%" @change="loadGridCellForm">
                    <el-option v-for="it in currentBlock.items" :key="it.itemKey" :label="`${it.itemCode} · ${it.itemName}`" :value="it.itemKey" />
                  </el-select>
                </el-form-item>
                <el-form-item label="填报字段">
                  <el-select v-model="gridSel.fieldKey" filterable style="width:100%" @change="loadGridCellForm">
                    <el-option v-for="f in dataFields" :key="f.fieldKey" :label="`${f.fieldName} (${f.fieldCode})`" :value="f.fieldKey" />
                  </el-select>
                </el-form-item>
              </el-form>

              <!-- 批量范围模式 (方案1) -->
              <el-form v-else label-width="76px" size="small">
                <el-form-item label="目标行">
                  <div style="width:100%">
                    <el-select v-model="batchSel.itemKeys" multiple collapse-tags collapse-tags-tooltip filterable style="width:100%" placeholder="多选固定项目行">
                      <el-option v-for="it in currentBlock.items" :key="it.itemKey" :label="`${it.itemCode} · ${it.itemName}`" :value="it.itemKey" />
                    </el-select>
                    <div style="margin-top:4px;display:flex;gap:8px">
                      <el-button link type="primary" size="small" @click="selectAllBatchItems">全选行</el-button>
                      <el-button link type="primary" size="small" @click="selectCurrentRowOnly">仅当前行</el-button>
                      <el-button link type="info" size="small" @click="batchSel.itemKeys = []">清空</el-button>
                    </div>
                  </div>
                </el-form-item>
                <el-form-item label="目标列">
                  <div style="width:100%">
                    <el-select v-model="batchSel.fieldKeys" multiple collapse-tags collapse-tags-tooltip filterable style="width:100%" placeholder="多选填报字段列">
                      <el-option v-for="f in dataFields" :key="f.fieldKey" :label="`${f.fieldName} (${f.fieldCode})`" :value="f.fieldKey" />
                    </el-select>
                    <div style="margin-top:4px;display:flex;gap:8px">
                      <el-button link type="primary" size="small" @click="selectAllBatchFields">全选列</el-button>
                      <el-button link type="primary" size="small" @click="selectCurrentColOnly">仅当前列</el-button>
                      <el-button link type="info" size="small" @click="batchSel.fieldKeys = []">清空</el-button>
                    </div>
                  </div>
                </el-form-item>
                <el-alert
                  :type="batchCellCount > 0 ? 'primary' : 'info'"
                  :closable="false"
                  style="margin-bottom:8px"
                  :title="`已选中 ${batchSel.itemKeys.length} 行 × ${batchSel.fieldKeys.length} 列 = 共 ${batchCellCount} 个单元格`"
                />
              </el-form>

              <div style="margin-top:6px">
                <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:6px;gap:6px">
                  <span class="hint">已配置单元格覆盖清单（{{ configuredCellOverrides.length }} 项）</span>
                  <div style="display:flex;align-items:center;gap:6px">
                    <el-input v-model="overrideFilter" size="small" clearable placeholder="过滤项目/列" style="width:115px" />
                    <el-button
                      v-if="!editingVer.readOnly && configuredCellOverrides.length > 0"
                      link
                      type="danger"
                      size="small"
                      @click="clearAllCellOverrides"
                    >
                      清空全部
                    </el-button>
                  </div>
                </div>
                <el-table :data="filteredCellOverrides" border size="small" max-height="200">
                  <el-table-column prop="itemName" label="项目" min-width="100" show-overflow-tooltip />
                  <el-table-column prop="fieldName" label="字段" width="90" show-overflow-tooltip />
                  <el-table-column prop="summary" label="覆写摘要" width="100" show-overflow-tooltip />
                  <el-table-column label="操作" width="76" align="center">
                    <template #default="{ row }">
                      <el-button link type="primary" size="small" @click="locateCellOverride(row)">选</el-button>
                      <el-button
                        v-if="!editingVer.readOnly"
                        link
                        type="danger"
                        size="small"
                        @click="removeCellOverride(row)"
                      >删</el-button>
                    </template>
                  </el-table-column>
                </el-table>
              </div>
            </el-col>

            <!-- 右侧：单元格覆盖属性表单（支持批量局部覆写） -->
            <el-col :span="14">
              <el-card shadow="never">
                <template #header>
                  <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:6px">
                    <div style="display:flex;align-items:center;gap:8px">
                      <strong style="font-size:13px">
                        {{ gridMode === 'SINGLE' ? '单格覆盖属性' : '批量覆盖属性（仅应用已勾选字段，不误改未勾选项）' }}
                      </strong>
                      <template v-if="gridMode === 'BATCH' && !editingVer.readOnly">
                        <el-button link type="primary" size="small" @click="setAllBatchMask(true)">全选属性</el-button>
                        <el-button link type="info" size="small" @click="setAllBatchMask(false)">清空勾选</el-button>
                      </template>
                    </div>
                    <div v-if="!editingVer.readOnly" style="display:flex;gap:8px">
                      <template v-if="gridMode === 'SINGLE'">
                        <el-button size="small" :disabled="!gridSel.itemKey || !gridSel.fieldKey" @click="resetGridCellOverride">恢复字段默认</el-button>
                        <el-button size="small" type="primary" :disabled="!gridSel.itemKey || !gridSel.fieldKey" @click="applyGridCellOverride">应用到该单元格</el-button>
                      </template>
                      <template v-else>
                        <el-button size="small" :disabled="batchCellCount === 0" @click="resetBatchCellOverrides">批量恢复默认</el-button>
                        <el-button size="small" type="primary" :disabled="batchCellCount === 0 || checkedBatchPropsCount === 0" @click="applyBatchCellOverrides">
                          批量应用到 {{ batchCellCount }} 格
                        </el-button>
                      </template>
                    </div>
                  </div>
                </template>

                <div class="grid-prop-form">
                  <el-row :gutter="12" class="grid-prop-row">
                    <el-col :span="12">
                      <div class="grid-prop-item">
                        <div class="grid-prop-label">
                          <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.kind" :disabled="editingVer.readOnly">单元格用途</el-checkbox>
                          <span v-else>单元格用途</span>
                        </div>
                        <div class="grid-prop-ctrl">
                          <el-select
                            v-model="gridForm.kind"
                            size="small"
                            style="width:100%"
                            :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.kind)"
                            @change="onGridKindChange"
                          >
                            <el-option value="INPUT" label="可填报 (INPUT)" />
                            <el-option value="FIXED_TEXT" label="固定文本 (FIXED_TEXT)" />
                            <el-option value="RESULT" label="计算结果 (RESULT)" />
                          </el-select>
                        </div>
                      </div>
                    </el-col>
                    <el-col :span="12">
                      <div class="grid-prop-item">
                        <div class="grid-prop-label">
                          <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.dataType" :disabled="editingVer.readOnly">数据类型</el-checkbox>
                          <span v-else>数据类型</span>
                        </div>
                        <div class="grid-prop-ctrl">
                          <el-select
                            v-model="gridForm.dataType"
                            size="small"
                            style="width:100%"
                            :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.dataType)"
                          >
                            <el-option value="TEXT" label="文本" />
                            <el-option value="NUMBER" label="数值" />
                            <el-option value="BOOLEAN" label="布尔" />
                            <el-option value="DATE" label="日期" />
                            <el-option value="ENUM" label="枚举" />
                          </el-select>
                        </div>
                      </div>
                    </el-col>
                  </el-row>

                  <el-row v-if="gridForm.dataType === 'ENUM'" :gutter="12" class="grid-prop-row">
                    <el-col :span="24">
                      <div class="grid-prop-item">
                        <div class="grid-prop-label">
                          <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.enumCode" :disabled="editingVer.readOnly">枚举字典</el-checkbox>
                          <span v-else>枚举字典</span>
                        </div>
                        <div class="grid-prop-ctrl">
                          <el-select
                            v-model="gridForm.enumCode"
                            size="small"
                            clearable
                            filterable
                            placeholder="请选择单元格级枚举字典"
                            style="width:100%"
                            :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.enumCode)"
                          >
                            <el-option
                              v-for="d in primaryEnums"
                              :key="d.code"
                              :label="`${cleanEnumName(d.name)} (${d.code} · ${(d.options || []).length}项)`"
                              :value="d.code"
                            />
                          </el-select>
                          <div v-if="gridForm.enumCode && (enumDictOf(gridForm.enumCode)?.options || []).length" style="margin-top:6px;display:flex;gap:4px;flex-wrap:wrap">
                            <el-tag
                              v-for="opt in enumDictOf(gridForm.enumCode)?.options || []"
                              :key="opt.value"
                              size="small"
                              type="info"
                              effect="plain"
                            >
                              {{ opt.value }}: {{ opt.label }}
                            </el-tag>
                          </div>
                        </div>
                      </div>
                    </el-col>
                  </el-row>

                  <el-row :gutter="12" class="grid-prop-row">
                    <el-col :span="8">
                      <div class="grid-prop-item">
                        <div class="grid-prop-label compact">
                          <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.readonly" :disabled="editingVer.readOnly">只读</el-checkbox>
                          <span v-else>只读</span>
                        </div>
                        <div class="grid-prop-ctrl">
                          <el-checkbox
                            v-model="gridForm.readonly"
                            :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.readonly)"
                          />
                        </div>
                      </div>
                    </el-col>
                    <el-col :span="8">
                      <div class="grid-prop-item">
                        <div class="grid-prop-label compact">
                          <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.required" :disabled="editingVer.readOnly">必填</el-checkbox>
                          <span v-else>必填</span>
                        </div>
                        <div class="grid-prop-ctrl">
                          <el-checkbox
                            v-model="gridForm.required"
                            :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.required)"
                          />
                        </div>
                      </div>
                    </el-col>
                    <el-col :span="8">
                      <div class="grid-prop-item">
                        <div class="grid-prop-label wide">
                          <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.allowManualOverride" :disabled="editingVer.readOnly">允许人工覆盖</el-checkbox>
                          <span v-else>允许人工覆盖</span>
                        </div>
                        <div class="grid-prop-ctrl">
                          <el-checkbox
                            v-model="gridForm.allowManualOverride"
                            :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.allowManualOverride)"
                            @change="onGridAllowOverrideChange"
                          />
                        </div>
                      </div>
                    </el-col>
                  </el-row>

                  <el-row :gutter="12" class="grid-prop-row">
                    <el-col :span="12">
                      <div class="grid-prop-item">
                        <div class="grid-prop-label">
                          <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.displayFormat" :disabled="editingVer.readOnly">显示格式</el-checkbox>
                          <span v-else>显示格式</span>
                        </div>
                        <div class="grid-prop-ctrl">
                          <el-select
                            v-model="gridForm.displayFormat"
                            size="small"
                            style="width:100%"
                            :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.displayFormat)"
                          >
                            <el-option value="PLAIN" label="原值" />
                            <el-option value="THOUSANDS" label="千分位" />
                            <el-option value="PERCENT" label="百分比" />
                          </el-select>
                        </div>
                      </div>
                    </el-col>
                    <el-col :span="12">
                      <div class="grid-prop-item">
                        <div class="grid-prop-label">
                          <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.displayScale" :disabled="editingVer.readOnly">显示小数位</el-checkbox>
                          <span v-else>显示小数位</span>
                        </div>
                        <div class="grid-prop-ctrl">
                          <el-input-number
                            v-model="gridForm.displayScale"
                            size="small"
                            :min="0"
                            :max="6"
                            style="width:100%"
                            :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.displayScale)"
                          />
                        </div>
                      </div>
                    </el-col>
                  </el-row>

                  <el-row :gutter="12" class="grid-prop-row">
                    <el-col :span="12">
                      <div class="grid-prop-item">
                        <div class="grid-prop-label">
                          <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.unit" :disabled="editingVer.readOnly">计量单位</el-checkbox>
                          <span v-else>计量单位</span>
                        </div>
                        <div class="grid-prop-ctrl">
                          <el-input
                            v-model="gridForm.unit"
                            size="small"
                            placeholder="如 万元 / %"
                            :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.unit)"
                          />
                        </div>
                      </div>
                    </el-col>
                    <el-col :span="12">
                      <div class="grid-prop-item">
                        <div class="grid-prop-label">
                          <el-checkbox v-if="gridMode === 'BATCH'" v-model="batchMask.defaultValue" :disabled="editingVer.readOnly">默认内容</el-checkbox>
                          <span v-else>默认内容</span>
                        </div>
                        <div class="grid-prop-ctrl">
                          <el-input
                            v-model="gridForm.defaultValue"
                            size="small"
                            placeholder="支持 0 / 否 / 固定说明"
                            :disabled="editingVer.readOnly || (gridMode === 'SINGLE' ? (!gridSel.itemKey || !gridSel.fieldKey) : !batchMask.defaultValue)"
                          />
                        </div>
                      </div>
                    </el-col>
                  </el-row>
                </div>
              </el-card>
            </el-col>
          </el-row>
        </el-tab-pane>

        <!-- 7. 查询接口配置 (D-11, QUERY专用) -->
        <el-tab-pane lazy v-if="currentBlock.tableType === 'QUERY'" label="查询接口配置" name="interface">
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
        </el-tab-pane>

        <!-- 8. 可视化计算与校验规则编辑器 (D-12 + 规则级空值策略开关) -->
        <el-tab-pane lazy v-if="currentBlock.tableType !== 'QUERY'" label="计算与校验规则" name="rules">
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
                  <el-row v-else :gutter="10">
                    <el-col :span="6">
                      <el-form-item label="比较关系">
                        <el-select v-model="ruleForm.operator" style="width:100%">
                          <el-option value="=" label="等于 (=)" />
                          <el-option value="!=" label="不等于 (!=)" />
                          <el-option value=">" label="大于 (>)" />
                          <el-option value=">=" label="大于等于 (>=)" />
                          <el-option value="<" label="小于 (<)" />
                          <el-option value="<=" label="小于等于 (<=)" />
                        </el-select>
                      </el-form-item>
                    </el-col>
                    <el-col :span="6">
                      <el-form-item label="允许容差">
                        <el-input-number v-model="ruleForm.tolerance" :min="0" :step="0.01" :precision="4" style="width:100%" />
                      </el-form-item>
                    </el-col>
                    <el-col :span="6">
                      <el-form-item label="校验级别">
                        <el-select v-model="ruleForm.severity" style="width:100%">
                          <el-option value="ERROR" label="错误 (阻断提报)" />
                          <el-option value="WARN" label="警告 (允许提报)" />
                        </el-select>
                      </el-form-item>
                    </el-col>
                    <el-col :span="6">
                      <el-form-item label="错误提示信息">
                        <el-input v-model="ruleForm.message" placeholder="例如：资产总计须等于下级明细之和" />
                      </el-form-item>
                    </el-col>
                  </el-row>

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
        </el-tab-pane>

        <!-- 9. 可视化多方案取数配置 (D-13) -->
        <el-tab-pane lazy v-if="currentBlock.tableType !== 'QUERY'" label="取数规则配置" name="fetch">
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
                        v-if="currentBlock.tableType === 'DIMENSION' && !currentBlock.fields.some((x: any) => x.fieldCode === 'itemCode')"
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
        </el-tab-pane>

        <!-- 10. 填报/展示实时预览 (D-14) -->
        <el-tab-pane lazy :label="currentBlock.tableType === 'QUERY' ? '展示预览' : '填报预览'" name="preview">
          <div style="margin-bottom:10px;display:flex;gap:10px;align-items:center">
            <el-tag type="primary" size="small">所见即所得预览</el-tag>
            <span class="hint">浅蓝单元格为可填报区，浅黄为计算结果区；已真实渲染多级嵌套合并表头。</span>
          </div>
          <DynamicReportTable
            v-if="activeTab === 'preview'"
            :block="currentBlock"
            :rows="previewSampleRows"
            :editable="currentBlock.tableType !== 'QUERY'"
            :enums="session.enums"
            :selectable="!!currentBlock.queryConfig?.multiple"
            :max-height="390"
          />
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 新增数据块弹窗 -->
    <el-dialog v-model="addBlockVisible" title="新增数据块" width="480px" append-to-body>
      <el-form :model="newBlockForm" label-width="105px" size="small">
        <el-form-item label="块编码" required><el-input v-model="newBlockForm.blockKey" placeholder="如 BLK_DETAIL_2" /></el-form-item>
        <el-form-item label="块名称" required><el-input v-model="newBlockForm.blockName" placeholder="如 补充明细表" /></el-form-item>
        <el-form-item label="报表类型">
          <el-select v-model="newBlockForm.typeCode" style="width:100%">
            <el-option v-for="t in reportTypes" :key="t.typeCode" :label="t.typeName" :value="t.typeCode" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="addBlockVisible = false">取消</el-button>
        <el-button type="primary" @click="confirmAddBlock">确认添加</el-button>
      </template>
    </el-dialog>

    <!-- 受控改码弹窗 (D-06) -->
    <el-dialog v-model="renameVisible" title="字段受控改码（同步联动规则与取数引用）" width="460px" append-to-body>
      <el-alert type="info" :closable="false" style="margin-bottom:12px"
        title="字段内部稳定身份 (fieldKey) 保持不变，改码后自动同步更新本块计算规则与取数映射中的字段编码。" />
      <el-form label-width="95px" size="small">
        <el-form-item label="原编码"><el-input :model-value="renameTarget?.fieldCode" disabled /></el-form-item>
        <el-form-item label="新编码" required><el-input v-model="renameNewCode" placeholder="英文字母/数字/下划线" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="renameVisible = false">取消</el-button>
        <el-button type="primary" @click="confirmRenameCode">确认改码</el-button>
      </template>
    </el-dialog>

    <!-- 字段属性弹窗 (D-07) -->
    <el-dialog v-model="propsVisible" :title="`字段属性配置 · ${propsTarget?.fieldName || ''}`" width="580px" append-to-body>
      <el-form v-if="propsTarget" :model="propsForm" label-width="130px" size="small" :disabled="editingVer?.readOnly">
        <el-form-item label="上层表头分组路径">
          <el-input v-model="propsForm.headerPath" placeholder="多层用 / 分隔，如：管输业务/2025年（字面斜杠写 \/）" />
        </el-form-item>
        <el-row :gutter="10">
          <el-col :span="12">
            <el-form-item label="默认用途">
              <el-select v-model="propsForm.defaultPurpose" style="width:100%" @change="onPropsPurposeChange">
                <el-option value="INPUT" label="可填报 (INPUT)" />
                <el-option value="FIXED_TEXT" label="固定文本 (FIXED_TEXT)" />
                <el-option value="RESULT" label="计算结果 (RESULT)" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="计量单位">
              <el-input v-model="propsForm.unit" placeholder="如 万元 / 公里 / %" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="10">
          <el-col :span="16">
            <el-form-item label="默认值">
              <el-input v-model="propsForm.defaultValue" placeholder="留空表示无默认值" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-button size="small" @click="propsForm.defaultValue = ''">取消默认值</el-button>
          </el-col>
        </el-row>
        <el-row v-if="propsTarget.dataType === 'NUMBER'" :gutter="10">
          <el-col :span="12">
            <el-form-item label="显示格式">
              <el-select v-model="propsForm.displayFormat" style="width:100%">
                <el-option value="PLAIN" label="普通数值" />
                <el-option value="THOUSANDS" label="千分位" />
                <el-option value="PERCENT" label="百分比" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="保存/显示小数位">
              <div style="display:flex;gap:6px">
                <el-input-number v-model="propsForm.saveScale" :min="0" :max="6" controls-position="right" style="width:85px" />
                <el-input-number v-model="propsForm.displayScale" :min="0" :max="6" controls-position="right" style="width:85px" />
              </div>
            </el-form-item>
          </el-col>
          <el-col :span="12"><el-form-item label="最小值"><el-input v-model="propsForm.minValue" placeholder="不限" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="最大值"><el-input v-model="propsForm.maxValue" placeholder="不限" /></el-form-item></el-col>
        </el-row>
        <el-row v-if="propsTarget.dataType === 'TEXT'" :gutter="10">
          <el-col :span="12"><el-form-item label="最大字符长度"><el-input-number v-model="propsForm.maxLength" :min="1" :max="2000" style="width:100%" /></el-form-item></el-col>
        </el-row>
        <el-row v-if="propsTarget.dataType === 'DATE'" :gutter="10">
          <el-col :span="12">
            <el-form-item label="日期格式">
              <el-select v-model="propsForm.dateFormat" style="width:100%">
                <el-option value="yyyy-MM-dd" label="yyyy-MM-dd" />
                <el-option value="yyyy-MM" label="yyyy-MM" />
                <el-option value="yyyy" label="yyyy" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <div v-if="propsTarget.dataType === 'ENUM' && (propsTarget.enumCode || propsTarget.dictCode)" style="margin:4px 0 12px 130px">
          <div style="font-size:12px;color:#334155;font-weight:600;margin-bottom:6px">
            绑定枚举项（{{ enumDisplayLabel(enumDictOf(propsTarget.enumCode || propsTarget.dictCode)) }} · {{ resolveCanonicalEnumCode(propsTarget.enumCode || propsTarget.dictCode) }}）：
          </div>
          <el-table :data="enumDictOf(propsTarget.enumCode || propsTarget.dictCode)?.options || []" border size="small" max-height="180">
            <el-table-column prop="value" label="值编码" width="130" />
            <el-table-column prop="label" label="显示名称" />
          </el-table>
        </div>
        <el-row :gutter="10">
          <el-col :span="12">
            <el-form-item label="默认只读">
              <el-checkbox v-model="propsForm.readonly" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="允许人工覆盖公式">
              <el-checkbox v-model="propsForm.formulaOverridable" @change="onPropsFormulaOverridableChange" />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="propsVisible = false">关闭</el-button>
        <el-button v-if="!editingVer?.readOnly" type="primary" @click="saveFieldProps">应用属性</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="resourceCatalogVisible" title="系统接口与实体目录" width="min(820px, 95vw)" append-to-body>
      <el-table :data="catalogResources" row-key="resourceGid" border size="small" max-height="440">
        <el-table-column type="expand" width="42">
          <template #default="{ row }">
            <div class="resource-contract">
              <template v-if="['ENTITY', 'ENTITY_CATALOG'].includes(row.resourceKind)">
                <strong>物理字段</strong>
                <el-table :data="row.contract?.columns || []" border size="small" empty-text="暂无登记字段">
                  <el-table-column prop="code" label="字段编码" min-width="170" />
                  <el-table-column prop="name" label="字段名称" />
                  <el-table-column prop="type" label="数据类型" width="110" />
                </el-table>
              </template>
              <el-descriptions v-else :column="1" border size="small">
                <el-descriptions-item label="契约参数">{{ row.contract?.params?.join('、') || '无' }}</el-descriptions-item>
                <el-descriptions-item label="返回字段">{{ row.contract?.returnFields?.join('、') || '无' }}</el-descriptions-item>
              </el-descriptions>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="resourceCode" label="资源编码" min-width="190" />
        <el-table-column prop="resourceName" label="资源名称" min-width="170" />
        <el-table-column label="类型" width="110">
          <template #default="{ row }">{{ resourceKinds[row.resourceKind] }}</template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button type="primary" @click="resourceCatalogVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- 系统枚举字典目录弹窗 -->
    <el-dialog v-model="enumDictVisible" title="系统标准枚举字典目录" width="760px" append-to-body>
      <el-alert
        type="info"
        :closable="false"
        style="margin-bottom:10px"
        title="以下为当前系统已注册启用的标准枚举字典（来源：OOS_PC_RPT_RESOURCE / ENUM_DICT）。展开任意行即可查看全部枚举值编码与显示名称。"
      />
      <el-table :data="primaryEnums" border size="small" max-height="440" default-expand-all>
        <el-table-column type="expand" width="38">
          <template #default="{ row }">
            <div style="padding:8px 14px;background:#f8fafc">
              <el-table :data="row.options || []" border size="small">
                <el-table-column prop="value" label="枚举值编码" width="180" />
                <el-table-column prop="label" label="显示名称" />
              </el-table>
              <div v-if="enumAliasesOf(row.code).length" style="margin-top:6px;font-size:var(--rpt-text-caption);color:var(--rpt-text-secondary)">
                兼容历史简写编码：{{ enumAliasesOf(row.code).join('、') }}
              </div>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="code" label="标准字典编码" width="210" />
        <el-table-column label="枚举名称" min-width="180">
          <template #default="{ row }">{{ cleanEnumName(row.name) }}</template>
        </el-table-column>
        <el-table-column label="枚举项数" width="100" align="center">
          <template #default="{ row }"><el-tag size="small">{{ (row.options || []).length }} 项</el-tag></template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button type="primary" @click="enumDictVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- 来源变量数据筛选弹窗（支持固定项目多选 + 字段条件构建器） -->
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

    <!-- 整列/整行规则格式刷弹窗 (方案2) -->
    <el-dialog v-model="brushVisible" :title="brushMode === 'COL' ? '复制选中列规则到其他列（格式刷）' : '复制选中行规则到其他行（格式刷）'" width="560px" append-to-body>
      <el-alert
        type="info"
        :closable="false"
        style="margin-bottom:12px"
        :title="brushMode === 'COL'
          ? '将源列在全部固定项目行上已配置的单元格覆盖规则（用途/类型/只读/格式等）一键同步刷到目标列。'
          : '将源行在全部填报列上已配置的单元格覆盖规则一键同步刷到目标行。'"
      />
      <el-form label-width="100px" size="small">
        <el-form-item :label="brushMode === 'COL' ? '来源列' : '来源行'" required>
          <el-select v-model="brushSourceKey" filterable style="width:100%">
            <el-option
              v-for="opt in brushOptions"
              :key="opt.key"
              :label="opt.label"
              :value="opt.key"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="brushMode === 'COL' ? '目标列(多选)' : '目标行(多选)'" required>
          <div style="width:100%">
            <el-select v-model="brushTargetKeys" multiple collapse-tags collapse-tags-tooltip filterable style="width:100%" placeholder="选择要刷入规则的目标">
              <el-option
                v-for="opt in brushOptions.filter((o) => o.key !== brushSourceKey)"
                :key="opt.key"
                :label="opt.label"
                :value="opt.key"
              />
            </el-select>
            <div style="margin-top:4px;display:flex;gap:8px">
              <el-button link type="primary" size="small" @click="selectAllBrushTargets">全选其余全部</el-button>
              <el-button link type="info" size="small" @click="brushTargetKeys = []">清空</el-button>
            </div>
          </div>
        </el-form-item>
        <el-form-item label="写入模式">
          <el-radio-group v-model="brushOverwriteMode">
            <el-radio value="OVERWRITE">覆盖目标已有配置</el-radio>
            <el-radio value="FILL_EMPTY">仅填充目标空白（保留已有覆写）</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="brushVisible = false">取消</el-button>
        <el-button type="primary" :disabled="!brushSourceKey || !brushTargetKeys.length" @click="confirmBrushCopy">确认一键刷入</el-button>
      </template>
    </el-dialog>

    <!-- 发布前检查问题清单弹窗 (D-02) -->
    <el-dialog v-model="checkVisible" title="模型发布前检查结果" width="660px" append-to-body>
      <el-alert
        :type="checkAlertType"
        :closable="false"
        style="margin-bottom:10px"
        :title="checkSummary"
      />
      <el-table v-if="checkIssues.length" :data="checkIssues" border size="small">
        <el-table-column label="级别" width="105" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="severityTagType(row.severity)">{{ severityLabel(row.severity) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="blockKey" label="数据块" width="110" />
        <el-table-column prop="code" label="问题码" width="145" />
        <el-table-column prop="message" label="问题描述" />
        <el-table-column label="定位" width="60" align="center">
          <template #default="{ row }">
            <el-button link type="primary" @click="locateCheckIssue(row)">定位</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../../api/client'
import { useSessionStore } from '../../stores/session'
import { confirmAction } from '../../utils/confirmAction'
import {
  severityLabel,
  severityTagType,
  storageModeLabel,
  tableTypeLabel,
  writeStrategyLabel
} from '../../utils/labels'
import {
  buildSameNameMappings,
  collectMappingIssues,
  removeInvalidMappings,
  repairSourceFieldsByName,
  resolveContractFields,
  sourceFieldIssue,
  unmappedContractFields,
  usedSourceFields
} from '../../utils/fetchMapping'
import DynamicReportTable from '../../components/DynamicReportTable.vue'

const props = defineProps<{
  visible: boolean
  versionGid: string | number | null
  reportTypes: any[]
}>()

const emit = defineEmits(['update:visible', 'saved', 'published'])

const session = useSessionStore()
const editingVer = ref<any>(null)
const versions = ref<any[]>([])
const activeBlockIdx = ref(0)
const activeTab = ref('fields')
const dirty = ref(false)

const currentBlock = computed(() => editingVer.value?.blocks?.[activeBlockIdx.value])
const hasDraftVersion = computed(() => versions.value.some((v) => v.versionState === 'DRAFT'))
const dialogTitle = computed(() =>
  editingVer.value
    ? `模板多块可视化设计器：${editingVer.value.tmplName}（V${editingVer.value.versionNo} · ${editingVer.value.versionState === 'DRAFT' ? '草稿' : '已发布只读'}）`
    : '模板设计器'
)

const apiResources = computed(() =>
  session.resources.filter((r: any) => ['MID_API', 'INNER_API', 'QUERY_API', 'API'].includes(r.resourceKind) || String(r.resourceCode || '').startsWith('IF_'))
)
const resourceCatalogVisible = ref(false)
const resourceKinds: Record<string, string> = {
  MID_API: '中台接口', QUERY_API: '查询接口', INNER_API: '内部接口', FETCH_API: '取数接口',
  API: '接口', ENTITY: '物理实体', ENTITY_CATALOG: '物理实体'
}
const catalogResources = computed(() => session.resources.filter(r => resourceKinds[r.resourceKind]))

const dataFields = computed(() => (currentBlock.value?.fields || []).filter((f: any) => !isFixedField(f)))
const showHiddenFixedCols = ref(false)
const allFixedFields = computed(() => (currentBlock.value?.fields || []).filter((f: any) => isFixedField(f)))
const hiddenFixedFieldsCount = computed(() => allFixedFields.value.filter((f: any) => f.visible === false).length)
const displayedFixedFields = computed(() =>
  allFixedFields.value.filter((f: any) => showHiddenFixedCols.value || f.visible !== false)
)

const dynamicHeaderDefaults = {
  enabled: false, sourceItemKey: '', sourceItemCode: '', replaceTarget: 'LEAF_HEADER',
  stripLeafGroupPrefix: true, hideSourceRow: true, emptySlotPolicy: 'HIDE_EMPTY_COLUMNS'
}

function selectHeaderSource(itemKey: string) {
  const item = currentBlock.value.items.find((it: any) => it.itemKey === itemKey)
  const config = currentBlock.value.reportInfo.dynamicHeaderExport
  config.sourceItemKey = item?.itemKey || ''
  config.sourceItemCode = item?.itemCode || ''
  markDirty()
}

function isHeaderIdentifierItem(row: any) {
  const info = currentBlock.value?.reportInfo
  const config = info?.dynamicHeaderExport
  return !!((config?.sourceItemKey && config.sourceItemKey === row.itemKey)
    || (config?.sourceItemCode && config.sourceItemCode === row.itemCode)
    || (info?.presetTable && ['ASSET_NAME', 'PLACE_NAME'].includes(row.itemCode)))
}

function headerIdentifierHint(row: any) {
  return `“${row.itemName || row.itemCode}”用于填写横向预置列或分组的表头名称，此标识行受删除保护`
}

function getFixedFieldCellValue(row: any, ff: any): string {
  if (ff.role === 'ITEM_CODE') return row.itemCode ?? ''
  if (ff.role === 'ITEM_NAME') return row.itemName ?? ''
  return row.attrs?.[ff.fieldCode] ?? ''
}
function setFixedFieldCellValue(row: any, ff: any, val: string) {
  if (ff.role === 'ITEM_CODE') {
    const config = currentBlock.value.reportInfo.dynamicHeaderExport
    if (config?.sourceItemKey && config.sourceItemKey === row.itemKey) config.sourceItemCode = val
    row.itemCode = val
  } else if (ff.role === 'ITEM_NAME') {
    row.itemName = val
  } else {
    if (!row.attrs) row.attrs = {}
    row.attrs[ff.fieldCode] = val
  }
  markDirty()
}

function isFixedField(f: any) {
  return ['ITEM_CODE', 'ITEM_NAME', 'FIXED_ITEM'].includes(f.role) || !!f.fixedItem
}
function typeShort(t: string) {
  return t === 'DIMENSION' ? '维度' : t === 'QUERY' ? '查询' : '明细'
}
function markDirty() {
  dirty.value = true
  session.setUnsaved(true, editingVer.value?.tmplName || '模板草稿')
}

/**
 * 补齐并归一化模板草稿的默认结构与历史版本向前兼容兜底：
 * - presetTable（预置表）强制禁用跨单位汇总并默认开启列扩展；
 * - DETAIL 块将旧字段 allowExcelImport 迁移映射为新三态枚举 excelImportPolicy（FULL / UPDATE_ONLY / DISABLED）；
 * - 补齐 dynamicHeaderExport 的 sourceItemKey / sourceItemCode 双向对齐及默认查询分页配置。
 */
function normalizeBlockDefaults(ver: any) {
  if (!ver.manifest) ver.manifest = { tmplName: ver.tmplName }
  if (!ver.manifest.tmplName) ver.manifest.tmplName = ver.tmplName
  for (const b of ver.blocks || []) {
    if (!b.reportInfo) b.reportInfo = { title: b.blockName, unitInfo: '单位：万元', instructions: '' }
    if (b.reportInfo.allowColumnExpansion === undefined) {
      b.reportInfo.allowColumnExpansion = !!b.reportInfo.presetTable
    }
    if (!b.unitAggregation) b.unitAggregation = { enabled: false, forbidden: false, fields: [] }
    b.unitAggregation.forbidden = !!b.reportInfo.presetTable
    if (b.unitAggregation.forbidden) b.unitAggregation.enabled = false
    if (!Array.isArray(b.fields)) b.fields = []
    if (!Array.isArray(b.unitAggregation.fields)) b.unitAggregation.fields = []
    if (b.tableType === 'DETAIL') {
      b.unitAggregation.enabled = false
      b.unitAggregation.fields = []
    } else if (b.unitAggregation.fields.length) {
      const keySet = new Set(b.fields.map((f: any) => f.fieldKey).filter(Boolean))
      const codeToKey = new Map(b.fields.map((f: any) => [f.fieldCode, f.fieldKey]))
      b.unitAggregation.fields = Array.from(new Set(
        b.unitAggregation.fields
          .map((raw: any) => {
            const s = String(raw || '').trim()
            if (!s) return ''
            return keySet.has(s) ? s : (codeToKey.get(s) || s)
          })
          .filter(Boolean)
      ))
    }
    if (!b.queryConfig) {
      b.queryConfig = {
        allowMultiOrgSelect: false,
        pagination: b.tableType !== 'DIMENSION',
        multiple: false,
        exportAll: true,
        pageSizes: [20, 50, 200, 500, 1000],
        defaultPageSize: 50,
        fixedParams: []
      }
    }
    if (b.tableType === 'DETAIL') {
      b.queryConfig.allowManualAdd ??= true
      const rawPolicy = b.queryConfig.excelImportPolicy
      b.queryConfig.excelImportPolicy = ['FULL', 'UPDATE_ONLY', 'DISABLED'].includes(rawPolicy)
        ? rawPolicy
        : (b.queryConfig.allowExcelImport === false ? 'DISABLED' : 'FULL')
      b.queryConfig.allowExcelImport = b.queryConfig.excelImportPolicy !== 'DISABLED'
    }
    if (!Array.isArray(b.queryConfig.pageSizes) || !b.queryConfig.pageSizes.length) {
      b.queryConfig.pageSizes = [20, 50, 200, 500, 1000]
    }
    if (!b.queryConfig.pageSizes.includes(b.queryConfig.defaultPageSize)) {
      b.queryConfig.defaultPageSize = b.queryConfig.pageSizes[0]
    }
    if (!Array.isArray(b.queryConfig.fixedParams)) b.queryConfig.fixedParams = []
    if (!b.queryInterface) b.queryInterface = { resourceCode: '', paramMappings: [], resultMappings: [] }
    if (!Array.isArray(b.fields)) b.fields = []
    if (!Array.isArray(b.items)) b.items = []
    if (b.tableType === 'DIMENSION') {
      const config = { ...dynamicHeaderDefaults, ...b.reportInfo.dynamicHeaderExport }
      const source = b.items.find((it: any) => config.sourceItemKey && it.itemKey === config.sourceItemKey)
        || b.items.find((it: any) => config.sourceItemCode && it.itemCode === config.sourceItemCode)
      if (source) {
        config.sourceItemKey = source.itemKey
        config.sourceItemCode = source.itemCode
      }
      b.reportInfo.dynamicHeaderExport = config
    }
    if (!Array.isArray(b.rules)) b.rules = []
    if (!Array.isArray(b.fetchPlans)) b.fetchPlans = []
    for (const f of b.fields) {
      if (f.readonly === undefined) f.readonly = f.editable === false
      if (f.queryMode === undefined) f.queryMode = 'EQ'
    }
  }
}

async function loadVersion(verGid: string | number, isClosed = () => false) {
  const ver: any = await api.get(`/templates/versions/${verGid}`)
  if (isClosed()) return
  normalizeBlockDefaults(ver)
  editingVer.value = ver
  const [vers, allTmpls]: any = await Promise.all([
    api.get(`/templates/${ver.tmplGid}/versions`),
    api.get('/templates')
  ])
  if (isClosed()) return
  versions.value = vers || []
  allTemplatesCatalog.value = allTmpls || []
  activeBlockIdx.value = 0
  activeTab.value = 'fields'
  dirty.value = false
  session.setUnsaved(false)
  ruleForm.value = null
  fetchForm.value = null
  initGridSelection()
}

watch(
  () => [props.visible, props.versionGid, session.currentUsername] as const,
  async ([visible, versionGid], _previous, onCleanup) => {
    if (!visible || !versionGid) return
    let closed = false
    onCleanup(() => { closed = true })
    await Promise.all([session.ensureDesignerMetaLoaded(), loadVersion(versionGid, () => closed)])
  },
  { immediate: true }
)

watch(activeBlockIdx, () => {
  ruleForm.value = null
  ruleIdx.value = -1
  fetchForm.value = null
  fetchIdx.value = -1
  initGridSelection()
  const blk = currentBlock.value
  if (!blk) return
  // 切换数据块时确保当前页签在目标块有效，避免停留在专属页签造成白屏
  const invalidForBlock =
    ((activeTab.value === 'items' || activeTab.value === 'grid') && blk.tableType !== 'DIMENSION') ||
    (activeTab.value === 'storage' && blk.tableType !== 'DETAIL') ||
    (activeTab.value === 'interface' && blk.tableType !== 'QUERY') ||
    ((activeTab.value === 'rules' || activeTab.value === 'fetch') && blk.tableType === 'QUERY')
  if (invalidForBlock) {
    activeTab.value = 'fields'
  }
})

async function onSwitchVersion(verGid: string) {
  if (dirty.value) {
    const ok = await session.confirmDiscardIfDirty('切换模板版本')
    if (!ok) return
  }
  await loadVersion(verGid)
}

async function createAdjustmentDraft() {
  const draft: any = await api.post(`/templates/${editingVer.value.tmplGid}/new-draft?fromVersionGid=${editingVer.value.tmplVersionGid}`)
  ElMessage.success(`已基于 V${editingVer.value.versionNo} 创建调整草稿 V${draft.versionNo}`)
  await loadVersion(draft.tmplVersionGid)
  emit('saved')
}

async function handleBeforeClose(done: () => void) {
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
  dirty.value = false
  session.setUnsaved(false)
  emit('update:visible', false)
  done()
}

// 1. 数据块管理
const addBlockVisible = ref(false)
const newBlockForm = reactive({ blockKey: '', blockName: '', typeCode: 'DETAIL_JSON' })
function confirmAddBlock() {
  if (!newBlockForm.blockKey.trim() || !newBlockForm.blockName.trim()) {
    ElMessage.warning('请填写块编码与块名称')
    return
  }
  const rt = props.reportTypes.find((t) => t.typeCode === newBlockForm.typeCode) || { tableType: 'DETAIL', storageMode: 'DTL_JSON', resourceGid: null }
  const b: any = {
    blockKey: newBlockForm.blockKey.trim(),
    blockName: newBlockForm.blockName.trim(),
    tableType: rt.tableType,
    storageMode: rt.storageMode,
    businessType: rt.typeCode,
    resourceGid: rt.resourceGid || null,
    matchFields: rt.tableType === 'DIMENSION' ? ['itemCode'] : [],
    reportInfo: { title: newBlockForm.blockName.trim(), unitInfo: '单位：万元', instructions: '' },
    unitAggregation: { enabled: false, forbidden: false, fields: [] },
    queryConfig: {
      ...(rt.tableType === 'DETAIL' ? { allowManualAdd: true, allowExcelImport: true, excelImportPolicy: 'FULL' } : {}),
      allowMultiOrgSelect: false, pagination: rt.tableType !== 'DIMENSION', multiple: false,
      exportAll: true, pageSizes: [20, 50, 200, 500, 1000], defaultPageSize: 50, fixedParams: []
    },
    queryInterface: { resourceCode: '', paramMappings: [], resultMappings: [] },
    fields: rt.tableType === 'DIMENSION'
      ? [
          { fieldKey: 'FK_ITEM_CODE', fieldCode: 'itemCode', fieldName: '项目编码', dataType: 'TEXT', role: 'ITEM_CODE', visible: true, readonly: true, editable: false, exportable: true },
          { fieldKey: 'FK_ITEM_NAME', fieldCode: 'itemName', fieldName: '项目名称', dataType: 'TEXT', role: 'ITEM_NAME', visible: true, readonly: true, editable: false, exportable: true }
        ]
      : [{ fieldKey: '', fieldCode: 'bizCode', fieldName: '业务编码', dataType: 'TEXT', visible: true, readonly: false, editable: true, exportable: true, queryable: true, queryMode: 'LIKE' }],
    items: [], rules: [], fetchPlans: []
  }
  if (b.tableType === 'DIMENSION') b.reportInfo.dynamicHeaderExport = { ...dynamicHeaderDefaults }
  editingVer.value.blocks.push(b)
  activeBlockIdx.value = editingVer.value.blocks.length - 1
  addBlockVisible.value = false
  newBlockForm.blockKey = ''
  newBlockForm.blockName = ''
  markDirty()
}
function moveBlock(idx: number, delta: number) {
  const arr = editingVer.value.blocks
  const next = idx + delta
  if (next < 0 || next >= arr.length) return
  ;[arr[idx], arr[next]] = [arr[next], arr[idx]]
  activeBlockIdx.value = next
  markDirty()
}
async function confirmRemoval(kind: string, name: string) {
  const version = editingVer.value
  const confirmed = await confirmAction(`确定删除${kind}「${name}」吗？`, `删除${kind}`)
  return confirmed && props.visible && editingVer.value === version && !version.readOnly
}
async function removeBlock(idx: number) {
  if (!await confirmRemoval('数据块', editingVer.value.blocks[idx].blockName)) return
  editingVer.value.blocks.splice(idx, 1)
  activeBlockIdx.value = Math.max(0, idx - 1)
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
  const sample: Record<string, any> = {}
  for (const f of currentBlock.value?.fields || []) {
    sample[f.fieldCode] = f.dataType === 'NUMBER' ? 0 : f.dataType === 'BOOLEAN' ? false : ''
  }
  return JSON.stringify({
    storageTable: currentBlock.value?.storageMode === 'ENTITY' ? currentBlock.value?.businessType : 'OOS_PC_RPT_DTL_DATA',
    systemColumns: { REL_UNIT_GID: 10001, BLOCK_KEY: currentBlock.value?.blockKey, RECORD_KEY: 'REC_001', ROW_REV: 1 },
    businessPayload: sample
  }, null, 2)
})

// 4. 字段定义、受控改码与属性弹窗
const enumDictVisible = ref(false)
const primaryEnums = computed(() => (session.enums || []).filter((e: any) => !e.aliasOf))

function cleanEnumName(name: string) {
  return String(name || '').replace(/^(枚举[-：:\s]*)+/, '').trim() || String(name || '')
}
function enumDisplayLabel(en: any) {
  if (!en) return '枚举'
  return `枚举-${cleanEnumName(en.name)}`
}
function resolveCanonicalEnumCode(code: string) {
  if (!code) return ''
  const hit = (session.enums || []).find((e: any) => e.code === code)
  return hit?.aliasOf || code
}
function enumDictOf(code: string) {
  if (!code) return null
  const canonical = resolveCanonicalEnumCode(code)
  return (session.enums || []).find((e: any) => e.code === canonical)
    || (session.enums || []).find((e: any) => e.code === code)
    || null
}
function enumAliasesOf(code: string) {
  return (session.enums || []).filter((e: any) => e.aliasOf === code).map((e: any) => e.code)
}

function mergedFieldType(f: any) {
  if (f.dataType === 'ENUM' && (f.enumCode || f.dictCode)) {
    return `ENUM:${resolveCanonicalEnumCode(f.enumCode || f.dictCode)}`
  }
  return f.dataType || 'TEXT'
}
function applyMergedFieldType(f: any, val: string) {
  if (val.startsWith('ENUM:')) {
    const code = resolveCanonicalEnumCode(val.slice(5))
    f.dataType = 'ENUM'
    f.enumCode = code
    f.dictCode = code
  } else {
    f.dataType = val
    f.enumCode = ''
    f.dictCode = ''
  }
  markDirty()
}
function onToggleReadonly(f: any) {
  f.editable = !f.readonly
  markDirty()
}
function addField(isFixed: boolean) {
  const idx = (currentBlock.value.fields?.length || 0) + 1
  currentBlock.value.fields.push({
    fieldKey: `FK_${Date.now().toString(36)}_${idx}`,
    fieldCode: isFixed ? `fixed_${idx}` : `col_${idx}`,
    fieldName: isFixed ? `固定列${idx}` : `新字段${idx}`,
    role: isFixed ? 'FIXED_ITEM' : 'DATA',
    fixedItem: isFixed,
    dataType: isFixed ? 'TEXT' : 'NUMBER',
    headerPath: '',
    displayFormat: 'PLAIN',
    displayScale: 2,
    saveScale: 2,
    visible: true,
    readonly: isFixed,
    editable: !isFixed,
    exportable: true,
    required: false,
    queryable: false,
    queryMode: 'EQ'
  })
  markDirty()
}
async function removeField(idx: number, f: any) {
  if (!await confirmRemoval('字段', f.fieldName || f.fieldCode)) return
  currentBlock.value.fields.splice(idx, 1)
  markDirty()
  ElMessage.info(`已删除字段 ${f.fieldName}`)
}
function moveField(fromIdx: number, toIdx: number) {
  const arr = currentBlock.value?.fields
  if (!arr || fromIdx === toIdx || toIdx < 0 || toIdx >= arr.length) return
  const [moved] = arr.splice(fromIdx, 1)
  arr.splice(toIdx, 0, moved)
  markDirty()
}

const renameVisible = ref(false)
const renameTarget = ref<any>(null)
const renameNewCode = ref('')
function openRenameCode(f: any) {
  renameTarget.value = f
  renameNewCode.value = f.fieldCode
  renameVisible.value = true
}
function confirmRenameCode() {
  const code = renameNewCode.value.trim()
  if (!/^[A-Za-z_][A-Za-z0-9_]*$/.test(code)) {
    ElMessage.warning('字段编码须以字母或下划线开头，仅含字母/数字/下划线')
    return
  }
  const oldCode = renameTarget.value.fieldCode
  if (oldCode !== code && currentBlock.value.fields.some((x: any) => x.fieldCode === code)) {
    ElMessage.warning('字段编码已存在')
    return
  }
  renameTarget.value.fieldCode = code
  const renamedFk = renameTarget.value.fieldKey
  const curBk = currentBlock.value.blockKey
  // 1. 若为维度表固定列，同步迁移 items[*].attrs 中的原属性键
  for (const it of currentBlock.value.items || []) {
    if (it.attrs && Object.prototype.hasOwnProperty.call(it.attrs, oldCode)) {
      it.attrs[code] = it.attrs[oldCode]
      if (oldCode !== code) delete it.attrs[oldCode]
    }
  }
  // 2. 联动同步取数映射与查询接口映射
  for (const p of currentBlock.value.fetchPlans || []) {
    if (Array.isArray(p.keyFields)) p.keyFields = p.keyFields.map((k: string) => (k === oldCode ? code : k))
    for (const mp of p.mappings || []) {
      if (mp.targetField === oldCode) mp.targetField = code
    }
  }
  if (currentBlock.value.queryInterface) {
    for (const pm of currentBlock.value.queryInterface.paramMappings || []) {
      if (pm.fieldCode === oldCode) pm.fieldCode = code
    }
    for (const rm of currentBlock.value.queryInterface.resultMappings || []) {
      if (rm.targetField === oldCode) rm.targetField = code
    }
  }
  // 3. 联动同步本块计算/校验规则，以及同模板其他块中引用本块(OTHER_BLOCK)的规则
  const wordRegex = new RegExp(`\\b${oldCode.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\b`, 'g')
  for (const r of currentBlock.value.rules || []) {
    if (r.target?.fieldCode === oldCode) r.target.fieldCode = code
    if (r.expression) {
      if (typeof r.expression.text === 'string' && r.expression.text) {
        r.expression.text = r.expression.text.replace(wordRegex, code)
      }
      for (const s of r.expression.sources || []) {
        if (s.fieldCode === oldCode) s.fieldCode = code
        for (const fl of s.fieldFilters || []) {
          if (fl.fieldCode === oldCode) fl.fieldCode = code
        }
      }
    }
  }
  for (const otherBlk of editingVer.value?.blocks || []) {
    if (otherBlk.blockKey === curBk) continue
    for (const r of otherBlk.rules || []) {
      for (const s of r.expression?.sources || []) {
        if (s.sourceKind === 'OTHER_BLOCK' && s.sourceBlockKey === curBk) {
          if (s.fieldCode === oldCode || (renamedFk && s.fieldKey === renamedFk)) s.fieldCode = code
          for (const fl of s.fieldFilters || []) {
            if (fl.fieldCode === oldCode) fl.fieldCode = code
          }
        }
      }
    }
  }
  // CR-004 / BUG-01: unitAggregation.fields 统一存稳定 fieldKey，修改 fieldCode 时无需替换
  renameVisible.value = false
  markDirty()
  ElMessage.success(`已改码 ${oldCode} → ${code}，并同步更新关联规则、固定属性、接口映射与汇总配置`)
}

function computeDefaultReadonlyByPurpose(purpose: string, allowManualOverride: boolean): boolean {
  if (purpose === 'FIXED_TEXT') return true
  if (purpose === 'RESULT') return !allowManualOverride
  return false
}

const propsVisible = ref(false)
const propsTarget = ref<any>(null)
const propsForm = reactive<any>({})
function openFieldProps(f: any) {
  propsTarget.value = f
  const defaultPurpose = f.defaultPurpose || (isFixedField(f) ? 'FIXED_TEXT' : 'INPUT')
  const formulaOverridable = !!f.formulaOverridable
  Object.assign(propsForm, {
    headerPath: Array.isArray(f.headerPath) ? f.headerPath.join('/') : (f.headerPath || ''),
    defaultPurpose,
    readonly: f.readonly !== undefined ? !!f.readonly : computeDefaultReadonlyByPurpose(defaultPurpose, formulaOverridable),
    unit: f.unit || '',
    defaultValue: f.defaultValue ?? '',
    displayFormat: f.displayFormat || 'PLAIN',
    saveScale: f.saveScale ?? 2,
    displayScale: f.displayScale ?? 2,
    minValue: f.minValue ?? '',
    maxValue: f.maxValue ?? '',
    maxLength: f.maxLength ?? 200,
    dateFormat: f.dateFormat || 'yyyy-MM-dd',
    formulaOverridable
  })
  propsVisible.value = true
}
function onPropsPurposeChange(purpose: string) {
  propsForm.readonly = computeDefaultReadonlyByPurpose(purpose, !!propsForm.formulaOverridable)
}
function onPropsFormulaOverridableChange(val: boolean | string | number) {
  if (propsForm.defaultPurpose === 'RESULT') {
    propsForm.readonly = !val
  }
}
function saveFieldProps() {
  Object.assign(propsTarget.value, {
    headerPath: propsForm.headerPath,
    defaultPurpose: propsForm.defaultPurpose,
    readonly: !!propsForm.readonly,
    editable: !propsForm.readonly,
    unit: propsForm.unit,
    defaultValue: propsForm.defaultValue === '' ? null : propsForm.defaultValue,
    displayFormat: propsForm.displayFormat,
    saveScale: propsForm.saveScale,
    displayScale: propsForm.displayScale,
    minValue: propsForm.minValue === '' ? null : propsForm.minValue,
    maxValue: propsForm.maxValue === '' ? null : propsForm.maxValue,
    maxLength: propsForm.maxLength,
    dateFormat: propsForm.dateFormat,
    formulaOverridable: propsForm.formulaOverridable
  })
  propsVisible.value = false
  markDirty()
}

// 5. 固定项目
function setItemExtraAttr(row: any, code: string, val: string) {
  if (!row.attrs) row.attrs = {}
  row.attrs[code] = val
  markDirty()
}
function addItem() {
  const idx = (currentBlock.value.items?.length || 0) + 1
  currentBlock.value.items.push({
    itemKey: `IK_${Date.now().toString(36)}_${idx}`,
    itemCode: `P${String(idx).padStart(3, '0')}`,
    itemName: `项目${idx}`,
    attrs: {},
    cellConfig: {}
  })
  markDirty()
}
function copyItem(idx: number, row: any) {
  const clone = JSON.parse(JSON.stringify(row))
  clone.itemKey = `IK_${Date.now().toString(36)}_${idx}`
  clone.itemCode = `${row.itemCode}_COPY`
  clone.itemName = `${row.itemName} (副本)`
  currentBlock.value.items.splice(idx + 1, 0, clone)
  markDirty()
}
function moveItem(idx: number, delta: number) {
  const arr = currentBlock.value.items
  const next = idx + delta
  if (next < 0 || next >= arr.length) return
  ;[arr[idx], arr[next]] = [arr[next], arr[idx]]
  markDirty()
}
async function removeItem(idx: number, row: any) {
  if (isHeaderIdentifierItem(row)) return
  if (!await confirmRemoval('固定项目', row.itemName || row.itemCode)) return
  currentBlock.value.items.splice(idx, 1)
  markDirty()
  ElMessage.info(`已删除固定项目 ${row.itemName}`)
}

// 6. 单元格配置与批量配置 (D-09 + 方案1范围多选局部覆写 + 方案2行列格式刷)
function onExcelImportPolicyChange(policy: string) {
  if (currentBlock.value?.queryConfig) {
    currentBlock.value.queryConfig.allowExcelImport = policy !== 'DISABLED'
  }
  markDirty()
}

/** CR-012：正式展示版/合并导出序号列开关（默认关闭，仅明细块）。 */
function onToggleExportRowNo(val: any) {
  const block = currentBlock.value
  if (!block) return
  if (!block.reportInfo) block.reportInfo = {}
  const info = block.reportInfo
  info.exportOptions = { ...(info.exportOptions || {}), showRowNo: !!val }
  markDirty()
}

function onTogglePresetTable(val: any) {
  const isPreset = !!val
  currentBlock.value.unitAggregation.forbidden = isPreset
  if (isPreset) {
    currentBlock.value.unitAggregation.enabled = false
  } else {
    currentBlock.value.reportInfo.allowColumnExpansion = false
    currentBlock.value.reportInfo.dynamicHeaderExport.enabled = false
  }
  markDirty()
}

const gridMode = ref<'SINGLE' | 'BATCH'>('SINGLE')
const gridSel = reactive({ itemKey: '', fieldKey: '' })
const batchSel = reactive<{ itemKeys: string[]; fieldKeys: string[] }>({ itemKeys: [], fieldKeys: [] })
const batchMask = reactive<Record<string, boolean>>({
  kind: true,
  dataType: true,
  enumCode: false,
  readonly: false,
  required: false,
  allowManualOverride: false,
  displayFormat: false,
  displayScale: false,
  unit: false,
  defaultValue: false
})
const overrideFilter = ref('')

const gridForm = reactive<any>({
  kind: 'INPUT', dataType: 'NUMBER', enumCode: '', readonly: false, required: false,
  allowManualOverride: false, displayFormat: 'PLAIN', displayScale: 2, unit: '', defaultValue: ''
})

const batchCellCount = computed(() => batchSel.itemKeys.length * batchSel.fieldKeys.length)
const checkedBatchPropsCount = computed(() => Object.values(batchMask).filter(Boolean).length)

function initGridSelection() {
  if (currentBlock.value?.tableType === 'DIMENSION') {
    gridSel.itemKey = currentBlock.value.items?.[0]?.itemKey || ''
    gridSel.fieldKey = dataFields.value[0]?.fieldKey || ''
    batchSel.itemKeys = gridSel.itemKey ? [gridSel.itemKey] : []
    batchSel.fieldKeys = dataFields.value.map((f: any) => f.fieldKey)
    loadGridCellForm()
  }
}
function onGridModeChange() {
  if (gridMode.value === 'BATCH') {
    if (!batchSel.itemKeys.length && gridSel.itemKey) batchSel.itemKeys = [gridSel.itemKey]
    if (!batchSel.fieldKeys.length && dataFields.value.length) batchSel.fieldKeys = dataFields.value.map((f: any) => f.fieldKey)
  } else {
    loadGridCellForm()
  }
}
function selectAllBatchItems() {
  batchSel.itemKeys = (currentBlock.value?.items || []).map((it: any) => it.itemKey)
}
function selectCurrentRowOnly() {
  batchSel.itemKeys = gridSel.itemKey ? [gridSel.itemKey] : (currentBlock.value?.items?.[0] ? [currentBlock.value.items[0].itemKey] : [])
}
function selectAllBatchFields() {
  batchSel.fieldKeys = dataFields.value.map((f: any) => f.fieldKey)
}
function selectCurrentColOnly() {
  batchSel.fieldKeys = gridSel.fieldKey ? [gridSel.fieldKey] : (dataFields.value[0] ? [dataFields.value[0].fieldKey] : [])
}
function setAllBatchMask(val: boolean) {
  Object.keys(batchMask).forEach((k) => { batchMask[k] = val })
}

function onGridKindChange(kind: string) {
  gridForm.readonly = computeDefaultReadonlyByPurpose(kind, !!gridForm.allowManualOverride)
  if (gridMode.value === 'BATCH') {
    batchMask.readonly = true
  }
}
function onGridAllowOverrideChange(val: boolean | string | number) {
  if (gridForm.kind === 'RESULT') {
    gridForm.readonly = !val
    if (gridMode.value === 'BATCH') {
      batchMask.readonly = true
    }
  }
}

function loadGridCellForm() {
  const it = currentBlock.value?.items?.find((x: any) => x.itemKey === gridSel.itemKey)
  const f = dataFields.value.find((x: any) => x.fieldKey === gridSel.fieldKey)
  if (!it || !f) return
  const ov = it.cellConfig?.[f.fieldKey] || {}
  const effKind = ov.kind || f.defaultPurpose || 'INPUT'
  const effAllowOverride = !!(ov.allowManualOverride ?? f.formulaOverridable)
  const effReadonly = ov.readonly !== undefined
    ? !!ov.readonly
    : (ov.kind ? computeDefaultReadonlyByPurpose(effKind, effAllowOverride) : (f.readonly !== undefined ? !!f.readonly : computeDefaultReadonlyByPurpose(effKind, effAllowOverride)))
  Object.assign(gridForm, {
    kind: effKind,
    dataType: ov.dataType || f.dataType || 'TEXT',
    enumCode: resolveCanonicalEnumCode(ov.enumCode || f.enumCode || f.dictCode || ''),
    readonly: effReadonly,
    required: ov.required !== undefined ? !!ov.required : !!f.required,
    allowManualOverride: effAllowOverride,
    displayFormat: ov.displayFormat || f.displayFormat || 'PLAIN',
    displayScale: ov.displayScale ?? f.displayScale ?? 2,
    unit: ov.unit ?? f.unit ?? '',
    defaultValue: ov.defaultValue ?? f.defaultValue ?? ''
  })
}
function applyGridCellOverride() {
  const it = currentBlock.value?.items?.find((x: any) => x.itemKey === gridSel.itemKey)
  if (!it || !gridSel.fieldKey) return
  if (!it.cellConfig) it.cellConfig = {}
  it.cellConfig[gridSel.fieldKey] = { ...gridForm }
  markDirty()
  ElMessage.success('已应用单元格级配置覆盖')
}
function resetGridCellOverride() {
  const it = currentBlock.value?.items?.find((x: any) => x.itemKey === gridSel.itemKey)
  if (it?.cellConfig?.[gridSel.fieldKey]) {
    delete it.cellConfig[gridSel.fieldKey]
    markDirty()
    loadGridCellForm()
    ElMessage.success('已恢复为字段默认配置')
  }
}

// 方案1：批量局部属性覆写 & 批量恢复默认
function applyBatchCellOverrides() {
  const activeKeys = Object.entries(batchMask).filter(([, checked]) => checked).map(([k]) => k)
  if (!activeKeys.length || !batchCellCount.value) return
  let touched = 0
  for (const ik of batchSel.itemKeys) {
    const it = currentBlock.value?.items?.find((x: any) => x.itemKey === ik)
    if (!it) continue
    if (!it.cellConfig) it.cellConfig = {}
    for (const fk of batchSel.fieldKeys) {
      const prev = it.cellConfig[fk] ? { ...it.cellConfig[fk] } : {}
      for (const prop of activeKeys) {
        prev[prop] = gridForm[prop]
      }
      it.cellConfig[fk] = prev
      touched++
    }
  }
  markDirty()
  ElMessage.success(`已将 ${activeKeys.length} 项属性批量应用到 ${touched} 个单元格（未勾选属性保持原值）`)
}
function resetBatchCellOverrides() {
  let cleared = 0
  for (const ik of batchSel.itemKeys) {
    const it = currentBlock.value?.items?.find((x: any) => x.itemKey === ik)
    if (!it?.cellConfig) continue
    for (const fk of batchSel.fieldKeys) {
      if (it.cellConfig[fk]) {
        delete it.cellConfig[fk]
        cleared++
      }
    }
  }
  markDirty()
  ElMessage.success(`已恢复 ${cleared} 个单元格为字段默认配置`)
}

function locateCellOverride(row: any) {
  gridMode.value = 'SINGLE'
  gridSel.itemKey = row.itemKey
  gridSel.fieldKey = row.fieldKey
  loadGridCellForm()
}

function removeCellOverride(row: any) {
  const it = currentBlock.value?.items?.find((x: any) => x.itemKey === row.itemKey)
  if (!it?.cellConfig?.[row.fieldKey]) return
  delete it.cellConfig[row.fieldKey]
  markDirty()
  if (gridSel.itemKey === row.itemKey && gridSel.fieldKey === row.fieldKey) {
    loadGridCellForm()
  }
  ElMessage.success(`已删除「${row.itemName} × ${row.fieldName}」的单元格覆盖配置`)
}

async function clearAllCellOverrides() {
  try {
    await ElMessageBox.confirm(
      `确定清空当前数据块全部 ${configuredCellOverrides.value.length} 项单元格覆盖配置并恢复为字段默认吗？`,
      '清空全部单元格覆盖',
      { type: 'warning', confirmButtonText: '确认清空', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  let cleared = 0
  for (const it of currentBlock.value?.items || []) {
    if (it.cellConfig) {
      cleared += Object.keys(it.cellConfig).length
      it.cellConfig = {}
    }
  }
  markDirty()
  loadGridCellForm()
  ElMessage.success(`已清空 ${cleared} 项单元格覆盖配置`)
}

// 方案2：整列 / 整行规则格式刷弹窗
const brushVisible = ref(false)
const brushMode = ref<'COL' | 'ROW'>('COL')
const brushSourceKey = ref('')
const brushTargetKeys = ref<string[]>([])
const brushOverwriteMode = ref<'OVERWRITE' | 'FILL_EMPTY'>('OVERWRITE')

const brushOptions = computed(() => {
  if (brushMode.value === 'COL') {
    return dataFields.value.map((f: any) => ({ key: f.fieldKey, label: `${f.fieldName} (${f.fieldCode})` }))
  }
  return (currentBlock.value?.items || []).map((it: any) => ({ key: it.itemKey, label: `${it.itemCode} · ${it.itemName}` }))
})

function openBrushDialog(mode: 'COL' | 'ROW') {
  brushMode.value = mode
  brushOverwriteMode.value = 'OVERWRITE'
  brushSourceKey.value = mode === 'COL'
    ? (gridSel.fieldKey || dataFields.value[0]?.fieldKey || '')
    : (gridSel.itemKey || currentBlock.value?.items?.[0]?.itemKey || '')
  brushTargetKeys.value = []
  brushVisible.value = true
}
function selectAllBrushTargets() {
  brushTargetKeys.value = brushOptions.value.filter((o: any) => o.key !== brushSourceKey.value).map((o: any) => o.key)
}
function confirmBrushCopy() {
  let updated = 0
  if (brushMode.value === 'COL') {
    for (const it of currentBlock.value?.items || []) {
      const srcCfg = it.cellConfig?.[brushSourceKey.value]
      for (const tgtFk of brushTargetKeys.value) {
        if (!it.cellConfig) it.cellConfig = {}
        if (srcCfg) {
          if (brushOverwriteMode.value === 'OVERWRITE' || !it.cellConfig[tgtFk]) {
            it.cellConfig[tgtFk] = JSON.parse(JSON.stringify(srcCfg))
            updated++
          }
        } else if (brushOverwriteMode.value === 'OVERWRITE' && it.cellConfig[tgtFk]) {
          delete it.cellConfig[tgtFk]
          updated++
        }
      }
    }
  } else {
    const srcItem = currentBlock.value?.items?.find((x: any) => x.itemKey === brushSourceKey.value)
    if (srcItem) {
      for (const tgtIk of brushTargetKeys.value) {
        const tgtItem = currentBlock.value?.items?.find((x: any) => x.itemKey === tgtIk)
        if (!tgtItem) continue
        if (!tgtItem.cellConfig) tgtItem.cellConfig = {}
        for (const f of dataFields.value) {
          const srcCfg = srcItem.cellConfig?.[f.fieldKey]
          if (srcCfg) {
            if (brushOverwriteMode.value === 'OVERWRITE' || !tgtItem.cellConfig[f.fieldKey]) {
              tgtItem.cellConfig[f.fieldKey] = JSON.parse(JSON.stringify(srcCfg))
              updated++
            }
          } else if (brushOverwriteMode.value === 'OVERWRITE' && tgtItem.cellConfig[f.fieldKey]) {
            delete tgtItem.cellConfig[f.fieldKey]
            updated++
          }
        }
      }
    }
  }
  brushVisible.value = false
  markDirty()
  ElMessage.success(`规则刷入完成，共更新 ${updated} 个单元格配置`)
}

const configuredCellOverrides = computed(() => {
  const list: any[] = []
  for (const it of currentBlock.value?.items || []) {
    for (const [fk, cfg] of Object.entries<any>(it.cellConfig || {})) {
      const f = currentBlock.value.fields?.find((x: any) => x.fieldKey === fk)
      const parts = [cfg.dataType, cfg.kind, cfg.readonly ? '只读' : ''].filter(Boolean)
      list.push({
        itemKey: it.itemKey,
        itemName: it.itemName,
        fieldKey: fk,
        fieldName: f?.fieldName || fk,
        summary: parts.join('/') || '已覆写'
      })
    }
  }
  return list
})
const filteredCellOverrides = computed(() => {
  const kw = overrideFilter.value.trim().toLowerCase()
  if (!kw) return configuredCellOverrides.value
  return configuredCellOverrides.value.filter(
    (x) => String(x.itemName || '').toLowerCase().includes(kw) || String(x.fieldName || '').toLowerCase().includes(kw)
  )
})

function normalizeHeaderPathStr(hp: any): string {
  if (Array.isArray(hp)) return hp.map((s) => String(s || '').trim()).filter(Boolean).join('/')
  return String(hp || '').trim()
}

const selectedPresetField = computed(() => {
  const srcKey = gridMode.value === 'SINGLE' ? gridSel.fieldKey : (batchSel.fieldKeys[0] || gridSel.fieldKey)
  return dataFields.value.find((x: any) => x.fieldKey === srcKey) || dataFields.value[dataFields.value.length - 1] || null
})

const selectedHeaderGroupInfo = computed(() => {
  const src = selectedPresetField.value
  if (!src) return { groupPath: '', cols: [] as any[] }
  const gp = normalizeHeaderPathStr(src.headerPath)
  if (!gp) return { groupPath: '', cols: [] as any[] }
  const cols = dataFields.value.filter((f: any) => normalizeHeaderPathStr(f.headerPath) === gp)
  return { groupPath: gp, cols }
})

const fetchContractFields = computed<string[]>(() => {
  if (!fetchForm.value?.resourceGid) return []
  const r = apiResources.value.find((x: any) => String(x.resourceGid) === String(fetchForm.value.resourceGid))
  return resolveContractFields(r?.contract ?? r?.contractJson)
})
const fetchMappedSourceFields = computed(() => usedSourceFields(fetchForm.value?.mappings || []))
const fetchUnmappedFields = computed(() => unmappedContractFields(fetchForm.value?.mappings || [], fetchContractFields.value))
const fetchInvalidMappingCount = computed(
  () => (fetchForm.value?.mappings || []).filter((row: any) => !!sourceFieldIssue(row, fetchContractFields.value)).length
)
const fetchSameNameCandidates = computed(() =>
  buildSameNameMappings(
    fetchContractFields.value,
    (currentBlock.value?.fields || []).map((f: any) => f.fieldCode),
    fetchMappedSourceFields.value
  )
)

function sourceFieldWarning(row: any) {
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
  const result = repairSourceFieldsByName(fetchForm.value?.mappings || [], fetchContractFields.value)
  if (!result.repaired) {
    ElMessage.info('没有可同名修复的失效映射，请手动重选或移除失效行')
    return
  }
  fetchForm.value.mappings = result.mappings
  ElMessage.success(`已按目标字段同名修复 ${result.repaired} 条映射`)
}

function removeInvalidMappingRows() {
  const before = (fetchForm.value?.mappings || []).length
  fetchForm.value.mappings = removeInvalidMappings(fetchForm.value?.mappings || [], fetchContractFields.value)
  const removed = before - fetchForm.value.mappings.length
  if (removed) ElMessage.success(`已移除 ${removed} 条失效映射`)
}

function nextExpandLabel(curName: string, existingNames: string[]): { nextName: string; seq: number } {
  const baseName = String(curName || '').replace(/\(扩\d+\)$/, '')
  const prefix = `${baseName}(扩`
  let maxNo = 0
  for (const name of existingNames) {
    const s = String(name || '')
    if (s.startsWith(prefix) && s.endsWith(')')) {
      const inner = s.slice(prefix.length, -1)
      if (/^\d+$/.test(inner)) {
        maxNo = Math.max(maxNo, Number(inner))
      }
    }
  }
  const seq = maxNo + 1
  return { nextName: `${baseName}(扩${seq})`, seq }
}

function nextUniqueFieldCode(rawCode: string, preferredSeq?: number): string {
  const baseCode = String(rawCode || '').replace(/_(?:E|G)\d+$/, '')
  const used = new Set((currentBlock.value?.fields || []).map((f: any) => f.fieldCode))
  let idx = preferredSeq ?? 1
  let candidate = `${baseCode}_E${idx}`
  while (used.has(candidate)) {
    idx++
    candidate = `${baseCode}_E${idx}`
  }
  return candidate
}

function clonePresetColumn() {
  if (!currentBlock.value?.reportInfo?.presetTable || !currentBlock.value?.reportInfo?.allowColumnExpansion) {
    ElMessage.warning('请先在“报表信息与操作配置”中开启“是否为预置表”和“允许预置表列扩容”')
    return
  }
  const src = selectedPresetField.value
  if (!src) return
  const srcGp = normalizeHeaderPathStr(src.headerPath)
  const siblingNames = dataFields.value
    .filter((f: any) => normalizeHeaderPathStr(f.headerPath) === srcGp)
    .map((f: any) => String(f.fieldName || ''))
  const { nextName, seq } = nextExpandLabel(String(src.fieldName || ''), siblingNames)

  const clone = JSON.parse(JSON.stringify(src))
  clone.fieldKey = `FK_COL_${Date.now().toString(36)}`
  clone.fieldCode = nextUniqueFieldCode(src.fieldCode, seq)
  clone.fieldName = nextName
  const srcIdx = currentBlock.value.fields.findIndex((x: any) => x.fieldKey === src.fieldKey)
  if (srcIdx >= 0) {
    currentBlock.value.fields.splice(srcIdx + 1, 0, clone)
  } else {
    currentBlock.value.fields.push(clone)
  }
  // 同步复制原列在所有固定项目行上的单元格级覆盖配置 (cellConfig)
  let copiedCells = 0
  for (const it of currentBlock.value.items || []) {
    if (it.cellConfig && it.cellConfig[src.fieldKey]) {
      it.cellConfig[clone.fieldKey] = JSON.parse(JSON.stringify(it.cellConfig[src.fieldKey]))
      copiedCells++
    }
  }
  gridSel.fieldKey = clone.fieldKey
  loadGridCellForm()
  markDirty()
  ElMessage.success(`已复制预置列：${clone.fieldName}（同步继承 ${copiedCells} 项单元格覆盖配置）`)
}

function clonePresetHeaderGroup() {
  if (!currentBlock.value?.reportInfo?.presetTable || !currentBlock.value?.reportInfo?.allowColumnExpansion) {
    ElMessage.warning('请先在“报表信息与操作配置”中开启“是否为预置表”和“允许预置表列扩容”')
    return
  }
  const { groupPath, cols } = selectedHeaderGroupInfo.value
  if (!groupPath || cols.length <= 1) {
    ElMessage.warning('当前选中列未归属多列父表头分组')
    return
  }
  // 1. 统一按「原分组名称(扩N)」从 1 递增（自动剥离尾部 (扩N) 防套娃）
  const segs = groupPath.split('/')
  const oldLastSeg = segs[segs.length - 1]
  const prefixSegs = segs.slice(0, -1)
  const prefixKey = prefixSegs.join('/')
  const siblingSegs: string[] = []
  for (const f of dataFields.value) {
    const fp = normalizeHeaderPathStr(f.headerPath)
    if (!fp) continue
    const fSegs = fp.split('/')
    if (fSegs.slice(0, -1).join('/') === prefixKey) {
      siblingSegs.push(fSegs[fSegs.length - 1])
    }
  }
  const { nextName: newLastSeg, seq: nextNo } = nextExpandLabel(oldLastSeg, siblingSegs)
  const newGroupPath = prefixSegs.length ? `${prefixKey}/${newLastSeg}` : newLastSeg

  // 2. 紧插在原分组最后一列之后（避免插到“备注”等尾列之后）
  let insertAfterIdx = -1
  const colKeySet = new Set(cols.map((c: any) => c.fieldKey))
  currentBlock.value.fields.forEach((f: any, idx: number) => {
    if (colKeySet.has(f.fieldKey)) insertAfterIdx = idx
  })

  const ts = Date.now().toString(36)
  const usedCodes = new Set((currentBlock.value.fields || []).map((f: any) => f.fieldCode))
  const clonedCols: any[] = []
  let copiedCells = 0

  cols.forEach((srcCol: any, idx: number) => {
    const clone = JSON.parse(JSON.stringify(srcCol))
    clone.fieldKey = `FK_GRP_${ts}_${idx + 1}`
    const baseCode = String(srcCol.fieldCode || '').replace(/_G\d+(?:_\d+)?$/, '')
    let codeCandidate = `${baseCode}_G${nextNo}`
    let dupSeq = 1
    while (usedCodes.has(codeCandidate)) {
      codeCandidate = `${baseCode}_G${nextNo}_${dupSeq++}`
    }
    usedCodes.add(codeCandidate)
    clone.fieldCode = codeCandidate
    clone.headerPath = Array.isArray(srcCol.headerPath) ? [...prefixSegs, newLastSeg] : newGroupPath
    if (typeof clone.fieldName === 'string' && clone.fieldName.includes(oldLastSeg)) {
      clone.fieldName = clone.fieldName.replace(oldLastSeg, newLastSeg)
    }
    clonedCols.push(clone)
    for (const it of currentBlock.value.items || []) {
      if (it.cellConfig && it.cellConfig[srcCol.fieldKey]) {
        it.cellConfig[clone.fieldKey] = JSON.parse(JSON.stringify(it.cellConfig[srcCol.fieldKey]))
        copiedCells++
      }
    }
  })

  if (insertAfterIdx >= 0) {
    currentBlock.value.fields.splice(insertAfterIdx + 1, 0, ...clonedCols)
  } else {
    currentBlock.value.fields.push(...clonedCols)
  }
  if (clonedCols.length) {
    gridSel.fieldKey = clonedCols[0].fieldKey
    loadGridCellForm()
  }
  markDirty()
  ElMessage.success(`已整组扩容「${newGroupPath}」共 ${clonedCols.length} 列（同步继承 ${copiedCells} 项单元格覆盖配置）`)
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

// 8. 可视化计算/校验规则 (D-12 + 本表其他数据块 + 已发布外部模板)
const allTemplatesCatalog = ref<any[]>([])
const externalTmplCache = reactive<Record<string, any>>({})

const otherNonQueryBlocks = computed(() =>
  (editingVer.value?.blocks || []).filter(
    (b: any) => b.blockKey !== currentBlock.value?.blockKey && b.tableType !== 'QUERY'
  )
)

const externalTemplateOptions = computed(() => {
  const curTmplGid = String(editingVer.value?.tmplGid || '')
  const curScope = editingVer.value?.scopeType || 'COMMON'
  const curOwner = editingVer.value?.ownerTaskGid != null ? String(editingVer.value.ownerTaskGid) : ''
  return allTemplatesCatalog.value.filter((t: any) => {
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
  const meta = allTemplatesCatalog.value.find((t: any) => String(t.tmplGid) === String(tmplGid))
  if (!meta?.latestVersionGid) return null
  const ver: any = await api.get(`/templates/versions/${meta.latestVersionGid}`)
  externalTmplCache[tmplGid] = ver
  return ver
}

function externalBlocksOf(src: any) {
  const ver = externalTmplCache[String(src.sourceTmplGid || '')]
  return (ver?.blocks || []).filter((b: any) => b.tableType !== 'QUERY')
}

function resolveSourceBlockDef(src: any) {
  if (src.sourceKind === 'OTHER_BLOCK') {
    return (editingVer.value?.blocks || []).find((b: any) => b.blockKey === src.sourceBlockKey) || null
  }
  if (src.sourceKind === 'EXTERNAL_TEMPLATE') {
    return externalBlocksOf(src).find((b: any) => b.blockKey === src.sourceBlockKey) || null
  }
  return currentBlock.value
}

function sourceFieldsOf(src: any) {
  const blk = resolveSourceBlockDef(src)
  return (blk?.fields || []).filter((f: any) => !isFixedField(f))
}
function sourceAllFieldsOf(src: any) {
  const blk = resolveSourceBlockDef(src)
  return blk?.fields || []
}
function sourceItemsOf(src: any) {
  const blk = resolveSourceBlockDef(src)
  return blk?.tableType === 'DIMENSION' ? (blk.items || []) : []
}

function onRuleSourceKindChange(src: any) {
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

async function onExternalTmplChange(src: any) {
  const meta = externalTemplateOptions.value.find((t: any) => String(t.tmplGid) === String(src.sourceTmplGid))
  src.sourceTmplName = meta?.tmplName || ''
  src.sourceBlockKey = ''
  src.fieldCode = ''
  src.fieldKey = ''
  src.itemKeys = []
  src.fieldFilters = []
  const ver = await ensureExternalTmplLoaded(String(src.sourceTmplGid))
  const blks = (ver?.blocks || []).filter((b: any) => b.tableType !== 'QUERY')
  if (blks.length) {
    src.sourceBlockKey = blks[0].blockKey
    onSourceBlockChanged(src)
  }
}

function onSourceBlockChanged(src: any) {
  src.itemKeys = []
  src.fieldFilters = []
  const fs = sourceFieldsOf(src)
  src.fieldCode = fs[0]?.fieldCode || ''
  src.fieldKey = fs[0]?.fieldKey || ''
}

function syncRuleSourceFieldKey(src: any) {
  const hit = sourceFieldsOf(src).find((f: any) => f.fieldCode === src.fieldCode)
  src.fieldKey = hit?.fieldKey || ''
}

const sourceFilterVisible = ref(false)
const filterTargetSource = ref<any>(null)
function openSourceFilterDialog(src: any) {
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
function sourceFilterCount(src: any) {
  return (src.itemKeys?.length || 0) + (src.fieldFilters?.length || 0)
}

const ruleIdx = ref(-1)
const ruleForm = ref<any>(null)
const ruleTableRef = ref<any>(null)
const expressionTokens = computed(() => [
  ...dataFields.value.filter((field: any) => field.fieldCode).map((field: any) => ({
    code: field.fieldCode, label: field.fieldName, source: false
  })),
  ...(ruleForm.value?.sources || []).filter((source: any) => source.alias?.trim()).map((source: any) => ({
    code: source.alias, label: `来源变量 ${source.alias}`, source: true
  }))
])
function appendExpressionToken(code: string) {
  ruleForm.value.expressionText += code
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
async function selectRule(row: any) {
  ruleIdx.value = (currentBlock.value.rules || []).indexOf(row)
  const ns = row.config?.nullStrategy || {}
  const srcs = JSON.parse(JSON.stringify(row.expression?.sources || [])).map((s: any) => ({
    aggMode: s.sourceKind === 'CURRENT_RECORD' ? 'SINGLE' : 'SUM',
    orgScope: s.orgScope || 'SELF',
    sourcePeriod: s.sourcePeriod || 'CURRENT',
    itemKeys: [],
    fieldFilters: [],
    ...s,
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
  (ruleForm.value?.sources || []).some((s: any) => s.orgScope && s.orgScope !== 'SELF')
)
function onRuleSourceOrgScopeChange(row: any) {
  if (row.orgScope && row.orgScope !== 'SELF' && ruleForm.value) {
    ruleForm.value.aggPhase = 'RECALCULATE'
  }
}
function isWholeColRecalcField(fieldKey: string) {
  return (currentBlock.value?.rules || []).some((r: any) =>
    (r.rulePurpose || 'CALC') === 'CALC'
    && (r.aggPhase || 'RECALCULATE') === 'RECALCULATE'
    && r.target?.fieldKey === fieldKey
    && (!r.target?.itemKey || r.target.itemKey === '*')
  )
}
function addRuleSource() {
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
function normalizedItemKey(rule: any) {
  const raw = (rule?.target?.itemKey ?? '*').toString().trim()
  return !raw || raw === 'CURRENT' ? '*' : raw
}
function calcTargetKey(rule: any) {
  return `${normalizedItemKey(rule)}::${rule?.target?.fieldKey || ''}`
}
// @feature template-designer @rule AT88
function ruleOrderHints(payload: any): string[] {
  const others = (currentBlock.value?.rules || []).filter((_r: any, i: number) => i !== ruleIdx.value)
  const hints: string[] = []
  const ruleKey = (payload.ruleKey || '').trim()
  if (ruleKey && others.some((r: any) => (r.ruleKey || '').trim() === ruleKey)) {
    hints.push(`规则编码重复：${ruleKey}（保存草稿将失败）`)
  }
  if (payload.rulePurpose !== 'CALC') return hints
  const calcRules = others.filter((r: any) => (r.rulePurpose || 'CALC') === 'CALC')
  const sameTarget = calcRules.find((r: any) => calcTargetKey(r) === calcTargetKey(payload))
  if (sameTarget) {
    hints.push(`同目标计算规则已存在：${sameTarget.ruleName || sameTarget.ruleKey}（发布检查将阻断）`)
  }
  const sameField = calcRules.filter((r: any) => r.target?.fieldKey === payload.target.fieldKey)
  const wildcardRule = sameField.find((r: any) => normalizedItemKey(r) === '*')
  const itemRule = sameField.find((r: any) => normalizedItemKey(r) !== '*')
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
  const targetField = currentBlock.value.fields.find((x: any) => x.fieldKey === f.targetFieldKey)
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
      sources: f.sources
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

// 9. 可视化取数方案 (D-13)
const fetchIdx = ref(-1)
const fetchForm = ref<any>(null)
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
function selectFetchPlan(row: any) {
  fetchIdx.value = (currentBlock.value.fetchPlans || []).indexOf(row)
  fetchForm.value = JSON.parse(JSON.stringify({
    ...row,
    isDefault: !!row.isDefault,
    keyFields: row.keyFields || [],
    mappings: row.mappings || [],
    sourceType: row.sourceType || 'MID_API'
  }))
}
function onFetchApiChange(gid: any) {
  const apiRes = apiResources.value.find((r: any) => r.resourceGid === gid)
  if (apiRes) fetchForm.value.resourceCode = apiRes.resourceCode
  // 切换接口不清空已有映射，按新契约重新判定失效项（避免误切一次就丢整张映射表）
  const invalid = (fetchForm.value?.mappings || []).filter((row: any) => !!sourceFieldIssue(row, fetchContractFields.value))
  if (invalid.length) {
    ElMessage.warning(`已切换取数接口：${invalid.length} 条来源字段不在新接口契约内，可点「按目标字段同名修复」或手动重选`)
  }
}
const blockDefaultPlanKey = computed(() => {
  const plans = currentBlock.value?.fetchPlans || []
  const def = plans.find((p: any) => p.isDefault)
  return def?.planKey || plans[0]?.planKey || ''
})

function setDefaultFetchPlan(row: any) {
  if (editingVer.value?.readOnly) return
  for (const p of currentBlock.value?.fetchPlans || []) p.isDefault = p.planKey === row.planKey
  if (fetchForm.value && fetchForm.value.planKey === row.planKey) fetchForm.value.isDefault = true
  else if (fetchForm.value) fetchForm.value.isDefault = false
  markDirty()
}

function saveFetchPlanForm() {
  const payload = JSON.parse(JSON.stringify(fetchForm.value))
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
  if (plans.length && !plans.some((p: any) => p.isDefault)) plans[0].isDefault = true
  markDirty()
  ElMessage.success('取数规则已写入草稿（请点击右上角保存草稿持久化）')
}
async function deleteFetchPlan(idx: number) {
  const plan = currentBlock.value.fetchPlans[idx]
  if (!await confirmRemoval('取数规则', plan.planName || plan.planKey)) return
  currentBlock.value.fetchPlans.splice(idx, 1)
  if (currentBlock.value.fetchPlans.length && !currentBlock.value.fetchPlans.some((p: any) => p.isDefault)) {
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

// 10. 实时预览样例行
const previewSampleRows = computed(() => {
  const b = currentBlock.value
  if (!b) return []
  if (b.tableType === 'DIMENSION') {
    return (b.items || []).map((it: any) => {
      const values: Record<string, any> = {}
      for (const f of b.fields || []) {
        const ov = it.cellConfig?.[f.fieldKey]
        values[f.fieldCode] = ov?.defaultValue ?? f.defaultValue ?? ''
      }
      return { itemKey: it.itemKey, itemCode: it.itemCode, itemName: it.itemName, values }
    })
  }
  return [1, 2].map((i) => {
    const values: Record<string, any> = {}
    for (const f of b.fields || []) {
      values[f.fieldCode] = f.defaultValue ?? (f.dataType === 'NUMBER' ? (i * 100).toFixed(2) : f.dataType === 'BOOLEAN' ? 'true' : `样例${i}`)
    }
    return { recordKey: `PREVIEW_${i}`, values }
  })
})

// 保存 / 检查 / 发布
const checkVisible = ref(false)
const checkIssues = ref<any[]>([])
const checkBlockingCount = computed(() => checkIssues.value.filter((i: any) => i.severity === 'BLOCKING').length)
const checkWarningCount = computed(() => checkIssues.value.filter((i: any) => i.severity !== 'BLOCKING').length)
const checkAlertType = computed(() => (checkBlockingCount.value ? 'error' : checkWarningCount.value ? 'warning' : 'success'))
const checkSummary = computed(() => {
  if (!checkIssues.value.length) return '模型结构、字段编码、固定项目及依赖环检查全部通过！'
  const counts = `阻断 ${checkBlockingCount.value} 项、提醒 ${checkWarningCount.value} 项`
  return checkBlockingCount.value
    ? `检查发现${counts}，阻断项需处理后才可发布`
    : `检查发现${counts}，提醒项不阻断发布`
})
const checkCodesByTab = {
  fields: ['NO_FIELDS', 'DUP_FIELD_KEY', 'DUP_FIELD_CODE', 'RESERVED_SYSTEM_CODE', 'MISSING_ENUM_CODE',
    'INVALID_ENUM_CODE', 'MISSING_ITEM_CODE_FIELD', 'MISSING_HEADER_GROUP_PATH'],
  items: ['DUP_ITEM_KEY', 'DUP_ITEM_CODE'],
  rules: ['INVALID_OTHER_BLOCK', 'MISSING_SOURCE_BLOCK', 'QUERY_BLOCK_SOURCE', 'MISSING_SOURCE_FIELD',
    'MISSING_EXT_TMPL', 'EXT_SELF_REF', 'EXT_NOT_PUBLISHED', 'EXT_SCOPE_FORBIDDEN', 'MISSING_EXT_BLOCK',
    'EXT_QUERY_FORBIDDEN', 'MISSING_EXT_FIELD', 'DUP_CALC_TARGET', 'CALC_SCOPE_OVERLAP', 'SELF_REF_RULE',
    'CYCLE_RULE', 'EXT_CYCLE_RULE'],
  interface: ['MISSING_QUERY_INTERFACE', 'INVALID_QUERY_INTERFACE'],
  info: ['INVALID_FIXED_PARAM', 'DUP_FIXED_PARAM', 'INVALID_PAGE_SIZE', 'INVALID_DYNAMIC_HEADER_EXPORT',
    'MISSING_HEADER_SOURCE_ITEM', 'INVALID_HEADER_REPLACE_TARGET', 'AGG_FORBIDDEN']
}

function locateCheckIssue(issue: { blockKey?: string; code: string; ruleKey?: string }) {
  const blocks = editingVer.value.blocks
  const tab = Object.entries(checkCodesByTab).find(([, codes]) => codes.includes(issue.code))?.[0] || 'blocks'
  let idx = blocks.findIndex((block: any) => block.blockKey === issue.blockKey)
  if (!issue.blockKey && tab === 'rules' && !currentBlock.value?.rules?.length) {
    idx = blocks.findIndex((block: any) => block.tableType !== 'QUERY' && block.rules?.length)
  }
  if (idx >= 0) activeBlockIdx.value = idx
  activeTab.value = tab
  if (issue.ruleKey) {
    const rule = (currentBlock.value?.rules || []).find((r: any) => r.ruleKey === issue.ruleKey)
    if (rule) {
      selectRule(rule)
      ruleTableRef.value?.setCurrentRow(rule)
    }
  }
  checkVisible.value = false
  if (issue.code === 'NO_BLOCKS') addBlockVisible.value = true
}

/** 落库前汇总检查取数映射与接口契约，返回 false 表示用户选择返回修改。 */
async function confirmMappingIssuesBeforeSave(): Promise<boolean> {
  const issues = collectMappingIssues(editingVer.value?.blocks || [], session.resources || [])
  if (!issues.length) return true
  const detail = issues
    .slice(0, 3)
    .map((i) => `${i.blockName || i.blockKey} · ${i.planName || i.planKey}：${i.sourceField || '（空）'}${i.type === 'EMPTY' ? ' 未选择' : ' 不在契约内'}`)
    .join('；')
  try {
    await ElMessageBox.confirm(
      `共 ${issues.length} 条取数映射的来源字段为空或不在接口契约内，保存后执行取数会把对应目标字段写成空值。${detail}${issues.length > 3 ? `；等 ${issues.length} 条` : ''}。是否继续保存草稿？`,
      '取数映射契约校验',
      { confirmButtonText: '继续保存', cancelButtonText: '返回修改', type: 'warning' }
    )
    return true
  } catch {
    return false
  }
}

async function saveDraft(): Promise<boolean> {
  // 若右侧规则或取数方案表单处于打开编辑态，自动先并入当前块，防止忘记点局部“保存”导致静默丢数
  if (!editingVer.value?.readOnly) {
    if (ruleForm.value && activeTab.value === 'rules' && ruleForm.value.ruleName && ruleForm.value.targetFieldKey) {
      saveRuleForm()
    }
    if (fetchForm.value && activeTab.value === 'fetch' && fetchForm.value.planName) {
      saveFetchPlanForm()
    }
  }
  if (!(await confirmMappingIssuesBeforeSave())) return false
  const saved: any = await api.put(`/templates/versions/${editingVer.value.tmplVersionGid}/draft`, {
    expectedDraftRev: editingVer.value.draftRev,
    manifest: editingVer.value.manifest,
    blocks: editingVer.value.blocks
  })
  normalizeBlockDefaults(saved)
  editingVer.value = saved
  dirty.value = false
  session.setUnsaved(false)
  ElMessage.success('模板草稿已保存到数据库')
  emit('saved')
  return true
}

async function checkDraft() {
  if (dirty.value && !(await saveDraft())) return
  checkIssues.value = (await api.post(`/templates/versions/${editingVer.value.tmplVersionGid}/check`)) as any
  checkVisible.value = true
}

async function publishDraft() {
  if (dirty.value && !(await saveDraft())) return
  const issues: any[] = (await api.post(`/templates/versions/${editingVer.value.tmplVersionGid}/check`)) as any
  const blocking = issues.filter((i) => i.severity === 'BLOCKING')
  if (blocking.length) {
    checkIssues.value = issues
    checkVisible.value = true
    return
  }
  try {
    await ElMessageBox.confirm(
      `确定将「${editingVer.value.tmplName}」V${editingVer.value.versionNo} 发布为不可变版本吗？发布后已有任务绑定不会自动升级，需在报送设置中预检换版。`,
      '发布确认',
      { confirmButtonText: '确认发布', cancelButtonText: '取消', type: 'info' }
    )
  } catch {
    return
  }
  const pub: any = await api.post(`/templates/versions/${editingVer.value.tmplVersionGid}/publish`, {
    expectedDraftRev: editingVer.value.draftRev
  })
  normalizeBlockDefaults(pub)
  editingVer.value = pub
  versions.value = (await api.get(`/templates/${pub.tmplGid}/versions`)) as any
  dirty.value = false
  session.setUnsaved(false)
  ElMessage.success(`模板已发布为不可变版本 V${pub.versionNo}`)
  emit('published')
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
.tab-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
  gap: 8px;
  flex-wrap: wrap;
}
.resource-contract {
  display: grid;
  gap: 6px;
  padding: 8px 16px;
}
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
.hint {
  font-size: 12px;
  color: #64748b;
}
.mono-code {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  color: #334155;
}
.code-preview {
  background: #0f172a;
  color: #e2e8f0;
  padding: 12px;
  border-radius: 6px;
  font-size: 12px;
  max-height: 220px;
  overflow: auto;
}
.grid-prop-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.grid-prop-item {
  display: flex;
  align-items: center;
  gap: 8px;
}
.grid-prop-label {
  width: 108px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  font-size: 12px;
  color: #606266;
}
.grid-prop-label.compact {
  width: 72px;
}
.grid-prop-label.wide {
  width: 118px;
}
.grid-prop-ctrl {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
}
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
