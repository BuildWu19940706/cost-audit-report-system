# 任务规格书：横向动态扩展预置表（表 4-3 / 表 4-9 等）自动替换表头合并导出

## 1. 任务目标与核心原则

为天然气管输定价成本监审报表系统新增**「替换表头合并导出（上报展示版）」**能力，并与现有**「导出原版式Excel（标准回导版）」**彻底解耦：

1. **双轨导出隔离**：
   - **标准原版式导出（`exportMode = STANDARD`，现有默认行为）**：保留模板静态占位表头与完整标识行（如 `ASSET_NAME` / `PLACE_NAME`），继续写入 `PIPELINE_STANDARD_EXCEL_V1` 隐藏元数据，**专用于离线填报与标准 Excel 回导闭环**，保持 100% 向后兼容。
   - **替换表头合并导出（`exportMode = PRESENTATION`，本次新增）**：专用于对外上报/展示成品版。自动用标识行填报值替换对应列头或上层分组表头，剥离表 4-9 叶列冗余前缀，对独立列做纵向合并，隐藏标识行，默认裁剪全空预置列/分组（`HIDE_EMPTY_COLUMNS`）。**不支持回导**，误上传回导时明确拦截并引导。
2. **单表展示导出 + 列表页多表合并导出**：
   - 单表填报工作台：对开启配置的报表在原有「导出原版式Excel」旁新增独立「替换表头合并导出」按钮。
   - 数据编制台账页：支持勾选多张填报资料，合并导出为**同一个多 Sheet 正式版 Excel 工作簿**（每张资料一个独立 Sheet，其中 4-3 / 4-9 等开启配置的预置表自动替换表头并裁剪空列）。
3. **标识行自动识别与可扩展配置**：
   - **零数据库 DDL 变更**：配置保存在现有 `OOS_PC_RPT_TMPL_BLOCK.BLOCK_CONFIG_JSON` 的 `reportInfo.dynamicHeaderExport` 中，同时兼容 H2 与 openGauss / GaussDB。
   - 表 4-3（`ASSET_NAME`）与表 4-9（`PLACE_NAME`）**开箱即用、无需手动配置**：后端在 T1 导入与服务启动幂等初始化时自动补齐默认配置；前端设计器统一识别并保护标识行不可删除（彻底修复当前 4-9 `PLACE_NAME` 未识别为标识行的问题）。
   - 未来任意自定义横向预置表均可在模板设计器中手动指定任意固定项目为标识行并配置替换规则。

---

## 2. 详细设计与技术规格

### 2.1 配置数据结构（`block.reportInfo.dynamicHeaderExport`）

```json
{
  "enabled": true,
  "sourceItemKey": "IK_PLACE_NAME",
  "sourceItemCode": "PLACE_NAME",
  "replaceTarget": "GROUP_HEADER",
  "stripLeafGroupPrefix": true,
  "hideSourceRow": true,
  "emptySlotPolicy": "HIDE_EMPTY_COLUMNS"
}
```

字段约束与默认值：
- `enabled` (`boolean`，默认 `false`)：是否启用导出自动替换表头（仅 `DIMENSION` 且 `presetTable == true` 可启用）。
- `sourceItemKey` (`String`，可选)：标识行稳定 `itemKey`（优先匹配）。
- `sourceItemCode` (`String`，启用时必填)：标识行 `itemCode`（兜底匹配，如 `ASSET_NAME`、`PLACE_NAME`）。
- `replaceTarget` (`String`)：
  - `LEAF_HEADER`（表 4-3 模式）：按列将标识行有效值替换对应列的末级列头 `fieldName`。
  - `GROUP_HEADER`（表 4-9 模式）：按父分组将标识行该组首个有效值替换最内层上层合并表头。
- `stripLeafGroupPrefix` (`boolean`，默认 `true`，仅 `GROUP_HEADER` 生效)：若叶列 `fieldName` 匹配 `^<原最内层组名>\s*[/／]\s*(.+)$`，导出时自动剥离该冗余前缀（例如 `主要社保缴纳地1 / 实际缴费人数` → `实际缴费人数`）；设为 `false` 时将叶列中 `<原最内层组名>` 替换为新组名。
- `hideSourceRow` (`boolean`，默认 `true`)：展示版导出正文是否隐藏标识行。
- `emptySlotPolicy` (`String`，默认 `HIDE_EMPTY_COLUMNS`)：
  - `HIDE_EMPTY_COLUMNS`：当预置槽位列（`LEAF_HEADER`）或整组所有列（`GROUP_HEADER`）在标识行均无有效名称，**且**在所有非标识行正文数据中均无有效值时，展示版导出自动裁剪该空列/空分组。
  - `KEEP_TEMPLATE`：未填名称的列/分组保留模板原占位表头。

### 2.2 `HeaderAssembler.java` 增强与 Bug 修复

文件：`backend/src/main/java/com/pipeline/report/module/template/HeaderAssembler.java`

1. **修复 `List` 类型 `headerPath` 与 `\/` 转义斜杠解析**：
   - 新增辅助方法 `parseHeaderPath(Object rawPath)`：
     - 若 `rawPath == null`，返回空列表；
     - 若 `rawPath instanceof List<?> list`，遍历元素转为 `trim()` 后非空字符串（支持元素本身为单段名称）；
     - 否则按字符串解析：支持 `\/` 转义为字面 `/`，其余 `/`, `>`, `|` 作为层级分隔符，过滤空白段。
   - 彻底解决 T1 导入的 `["2023年"]`、`["主要社保缴纳地1"]` 在导出 Excel 时变成 `"[2023年]"` 的问题。
2. **逻辑分组键防相邻同名分组误合并**：
   - 支持从字段读取可选临时属性 `_headerGroupKeyPath`（`List<String>`，若未提供则退化为当前显示路径 `paths.get(idx)`）。
   - 相邻列在同一层 `lvl` 合并的条件改为：`nextKeyPath.subList(0, lvl + 1).equals(curKeyPrefix)`，展示文字 `caption` 取 `curDisplayPath.get(lvl)`。
   - 效果：表 4-9 相邻两个分组（如 `主要社保缴纳地1` 与 `主要社保缴纳地2`）即使都填了“北京市”，因逻辑分组键不同，仍各自独立合并 6 列，不会错误合并成 12 列大单元格。
3. 保持 `HeaderAssembler.assemble(List<Map<String, Object>> fields, boolean forExport)` 签名完全兼容，现有测试（含 `AT25~AT27`）全部通过。

### 2.3 新增解析器 `DynamicHeaderExportResolver.java`

文件：`backend/src/main/java/com/pipeline/report/module/excel/DynamicHeaderExportResolver.java`

无状态工具/组件类，提供 `resolve(Map<String, Object> block, List<Map<String, Object>> exportFields, List<Map<String, Object>> dataRows)` 返回 `ResolvedBlockExport`（含 `List<Map<String, Object>> resolvedFields` 与 `List<Map<String, Object>> resolvedRows`、`boolean applied`）：

1. **启用判断**：仅当 `"DIMENSION".equals(block.get("tableType"))` 且 `reportInfo.dynamicHeaderExport` 中 `enabled == true` 时进入替换流程；否则直接返回原 `exportFields` 与 `dataRows`（`applied = false`）。
2. **定位标识行**：
   - 优先匹配 `sourceItemKey`（非空且等于 `row.get("itemKey")`）；
   - 兜底匹配 `sourceItemCode`（非空且等于 `row.get("itemCode")`）。
   - 若数据行中未找到标识行，回退原样返回。
3. **有效名称判定 `isMeaningfulValue(Object val)`**：
   - 转字符串并 `trim()`，若为空，或属于占位符号集合 `{"—", "--", "-", "……", "...", "N/A", "无"}` 中的纯符号占位（注意：“无”不排除以免误伤真实词，精准排除 `"—", "——", "--", "-", "……", "..."`），视为无效/未填写。
4. **保护固定列与非预置槽位列**：
   - `isFixedMetaColumn(Map<String, Object> field)`：当 `role` 为 `ITEM_CODE`、`ITEM_NAME`、`FIXED_ITEM` 或 `Boolean.TRUE.equals(field.get("fixedItem"))` 时返回 `true`。
   - 固定列永不替换表头、永不被裁剪。
   - 对 `LEAF_HEADER` 模式的**非槽位首列保护**（如表 4-3 的 `COL_A`，其 `fieldName = "运维资产名称"`、`headerPath = ["年度"]`）：
     - 若某列在标识行的 `cellConfig` 中配置为 `FIXED_TEXT` 或 `readonly == true`，或者该列在 `headerPath` 为 `"年度"` / 列名为 `"运维资产名称"` / `"项目名称"` / `"备注"` 且标识行无值，在 `HIDE_EMPTY_COLUMNS` 下保留该列不被误裁剪（也可判定：在表 4-3 `COL_A` 在 `fields` 中紧邻固定列，且 `COL_A` 的 `headerPath` 仅包含这一列且标识行未配置可填，确保 `COL_A` 不被裁剪；而 `COL_B`~`COL_M` 及扩容列如 `COL_E_E1` 等均属于预置资产槽位列，全空时应被裁剪）。
5. **`LEAF_HEADER` 模式处理（表 4-3 类）**：
   - 对每个非固定数据列 `f`：
     - 取标识行 `values.get(fieldCode)`；
     - 若有效（`isMeaningfulValue`），克隆字段 map，将 `fieldName` 替换为该 `trim()` 后的值，同时保留 `_headerGroupKeyPath` 为原解析路径；
     - 若无效：若 `emptySlotPolicy == HIDE_EMPTY_COLUMNS`，检查所有非标识行正文数据中该列 `fieldCode` 是否全部为空（`null` 或 `isBlank()`）且非保护列，若是则裁剪不加入 `resolvedFields`；否则保留原 `fieldName`。
6. **`GROUP_HEADER` 模式处理（表 4-9 类）**：
   - 将 `exportFields` 按顺序分段：无 `headerPath` 的独立列直接原样保留（永不替换、永不裁剪）；连续且原始解析路径 `origPath` 相同的非固定数据列组成一个逻辑分组 `GroupSlice`（天然兼容原生分组及“复制整组”扩容出来的新分组）。
   - 对每个 `GroupSlice`：
     - 遍历组内各列，在标识行 `values` 中查找**首个**满足 `isMeaningfulValue` 的值作为 `newGroupName`；
     - 若 `newGroupName == null` 且 `emptySlotPolicy == HIDE_EMPTY_COLUMNS`：检查该组内所有列在所有非标识行正文数据中是否全部为空（`null` 或 `isBlank()`），若全空则整组裁剪跳过；
     - 若保留该组：
       - `oldLastSeg = origPath.get(origPath.size() - 1)`；
       - 新上层路径 `newPath`：若 `newGroupName != null`，替换末段为 `newGroupName`，否则保持 `origPath`；
       - 克隆组内每列 `f`：设置 `headerPath = newPath`，设置 `_headerGroupKeyPath = origPath`（用于 `HeaderAssembler` 防相邻同名分组误合并）；
       - 处理叶列 `fieldName`：
         - 若 `stripLeafGroupPrefix == true`：若 `fieldName` 以 `<oldLastSeg>` + 可选空白 + `/` 或 `／` + 可选空白开头（不依赖正则特殊字符出错，使用 `Pattern.quote(oldLastSeg)`），剥离该前缀只留子列名（如 `主要社保缴纳地1 / 实际缴费人数` → `实际缴费人数`）；
         - 若 `stripLeafGroupPrefix == false` 且 `newGroupName != null`：若 `fieldName` 包含 `oldLastSeg`，则替换为 `newGroupName`。
7. **标识行隐藏**：
   - 若 `hideSourceRow == true`，从 `dataRows` 中移除定位到的标识行；否则保留全部 `dataRows`。

### 2.4 `ExcelService.java` 与 `ExcelController.java` 双轨导出与多表合并导出

文件：
- `backend/src/main/java/com/pipeline/report/module/excel/ExcelService.java`
- `backend/src/main/java/com/pipeline/report/module/excel/ExcelController.java`

1. **单表导出双模式**：
   - 保留 `exportOriginalLayout(Long relUnitGid, String periodKey)` 默认委托 `exportMaterial(relUnitGid, periodKey, "STANDARD")`；
   - 新增 `exportPresentationLayout(Long relUnitGid, String periodKey)` 委托 `exportMaterial(relUnitGid, periodKey, "PRESENTATION")`；
   - 控制器 `POST /api/v1/materials/{relUnitGid}/export` 新增可选参数 `@RequestParam(defaultValue = "STANDARD") String exportMode`（支持 `STANDARD` / `PRESENTATION`，非法值抛出 `BizException("VALIDATION_ERROR", ...)`）。
   - `STANDARD` 模式：
     - 不调用 `DynamicHeaderExportResolver`（保持模板静态表头与完整标识行）；
     - 写入 `__RPT_META__`：`format = "PIPELINE_STANDARD_EXCEL_V1"`, `exportMode = "STANDARD"`, `reimportable = true`，保持原有全部字段与行元数据，确保 `previewImport` / `commitImport` 零回归。
   - `PRESENTATION` 模式：
     - 对每个 block 调用 `DynamicHeaderExportResolver.resolve(...)` 获取替换/裁剪后的 `resolvedFields` 与 `resolvedRows`；
     - 渲染多级表头时，当 `header.getGroupLevels().size() > 0`：
       - 对于无上层分组的独立列（在所有上层 `groupLevels` 均未被覆盖的列索引 `c`），将叶列标题 `fieldName` 写入首层表头单元格 `(headerStartRow, c)`，并执行纵向合并 `CellRangeAddress(headerStartRow, leafRowNum, c, c)`，同时确保该纵向合并区间内所有单元格均设置 `headerStyle`（边框完整）；
       - 常规有上层分组的列，按 `header.getGroupLevels()` 渲染水平合并分组头，并在 `leafRow` 渲染叶列标题；
     - 写入隐藏工作表 `__RPT_META__` 仅含轻量防误回导声明：
       `{"format":"PIPELINE_PRESENTATION_EXCEL_V1","exportMode":"PRESENTATION","reimportable":false,"tmplVersionGid":"...","periodKey":"..."}`；
     - 仍执行 `startDataRev == endDataRev`（E05）一致性校验。
2. **多表合并导出（新增）**：
   - Service 方法：`public byte[] exportMergedPresentation(List<Long> relUnitGids, String periodKey)`
   - Controller 端点：`POST /api/v1/materials/export-merged`，请求体 `{"relUnitGids": [...], "periodKey": "TASK_PERIOD"}`。
   - 行为：
     - 校验 `relUnitGids` 非空（去重保序）；
     - 逐一调用 `writeGuard.requireReadable(relUnitGid)`，记录各自 `startDataRev`；若包含 `ctx.isQueryOnly()` 抛出 `BizException("VALIDATION_ERROR", "合并导出仅支持填报类资料，不支持混选只读查询表")`；
     - 在同一个 `XSSFWorkbook` 中，按顺序为每张资料创建一个唯一 Sheet（通过 `uniqueSheetName(wb, materialName)` 清理非法字符、截断至 31 字符内并在重名时追加 `_2`/`_3` 后缀），复用的 `renderMaterialSheet(..., true)` 以 `PRESENTATION` 模式渲染内容（其中表 4-3 / 表 4-9 等自动替换表头、裁剪空列并隐藏标识行，普通表正常渲染展示版）；
     - 工作簿末尾写入隐藏 `__RPT_META__` 标记 `{"format":"PIPELINE_PRESENTATION_EXCEL_V1","exportMode":"PRESENTATION","merged":true,"reimportable":false}`；
     - 写完前逐一复核每张表的 `endDataRev == startDataRev`（不一致抛 `REV_CONFLICT`）。
3. **防误回导拦截（`previewImport`）**：
   - 解析 `__RPT_META__` 后立即校验：
     ```java
     if (Boolean.FALSE.equals(meta.get("reimportable"))
             || "PRESENTATION".equals(String.valueOf(meta.get("exportMode")))
             || "PIPELINE_PRESENTATION_EXCEL_V1".equals(String.valueOf(meta.get("format")))) {
         throw new BizException("VALIDATION_ERROR",
                 "当前文件为“替换表头合并导出”的正式展示版，不支持标准回导；如需离线修改并回导，请先使用“导出原版式Excel”");
     }
     ```

### 2.5 `TemplateService.java` 自动预置与发布校验

文件：`backend/src/main/java/com/pipeline/report/module/template/TemplateService.java`

1. 定义表 4-3 编码集合：`TABLE_4_3_CODES = Set.of("COST_0e182f78_S19", "S19", "T_4_3")`，与已有 `TABLE_4_9_CODES = Set.of("COST_0e182f78_S25", "S25", "T_4_9")` 对齐。
2. 新增默认配置构造辅助方法：
   - `defaultTable43DynamicHeaderExport(List<Map<String, Object>> items)`：查找 `ASSET_NAME` 项目的 `itemKey`（若存在），返回：
     `enabled=true, sourceItemKey=<found or "">, sourceItemCode="ASSET_NAME", replaceTarget="LEAF_HEADER", stripLeafGroupPrefix=false, hideSourceRow=true, emptySlotPolicy="HIDE_EMPTY_COLUMNS"`。
   - `defaultTable49DynamicHeaderExport(List<Map<String, Object>> items)`：查找 `PLACE_NAME` 项目的 `itemKey`（默认 `"IK_PLACE_NAME"`），返回：
     `enabled=true, sourceItemKey=<found or "IK_PLACE_NAME">, sourceItemCode="PLACE_NAME", replaceTarget="GROUP_HEADER", stripLeafGroupPrefix=true, hideSourceRow=true, emptySlotPolicy="HIDE_EMPTY_COLUMNS"`。
3. **`convertSingleT1Block(...)`**：
   - 将 `reportInfo` 改为可变 `LinkedHashMap`，对表 4-3 和表 4-9 自动放入对应的 `dynamicHeaderExport` 默认配置。
4. **启动幂等初始化（`ApplicationReadyEvent`）**：
   - 保留 `ensureTable49PresetStructure()` 为表 4-9 补齐 `PLACE_NAME` 行、开启 `presetTable`/`allowColumnExpansion`、禁用汇总，**并同时**为已存在 `PLACE_NAME` 的表 4-9 块（若 `reportInfo.dynamicHeaderExport == null`）补齐默认 `dynamicHeaderExport`；
   - 同样幂等扫描库内表 4-3（`t.TMPL_CODE IN ('COST_0e182f78_S19', 'S19', 'T_4_3') OR t.TMPL_NAME LIKE '%4-3%'` 且维度块存在 `ITEM_CODE = 'ASSET_NAME'`），若 `reportInfo.dynamicHeaderExport == null`，补齐默认 `dynamicHeaderExport`（并确保 `presetTable=true, allowColumnExpansion=true`, `aggCfg.enabled=false, forbidden=true`）；
   - **重要**：若 `reportInfo.containsKey("dynamicHeaderExport")` 已存在，绝不覆盖，尊重管理员手工调整。
5. **发布前检查 `checkDraft(...)`**：
   - 对维度块检查 `reportInfo.dynamicHeaderExport`：若 `enabled == true`：
     - 未开启 `presetTable` → 阻断错误 `INVALID_DYNAMIC_HEADER_EXPORT`；
     - `sourceItemKey` 与 `sourceItemCode` 均为空，或在当前块 `items` 中找不到匹配项 → 阻断错误 `MISSING_HEADER_SOURCE_ITEM`；
     - `replaceTarget` 非 `LEAF_HEADER` / `GROUP_HEADER` → 阻断错误 `INVALID_HEADER_REPLACE_TARGET`；
     - `replaceTarget == GROUP_HEADER` 时，当前块业务列中没有任何一列配置了非空 `headerPath` → 阻断错误 `MISSING_HEADER_GROUP_PATH`。

### 2.6 前端改造（Vue 3 + TypeScript + Element Plus）

1. **`frontend/src/views/template/TemplateDesignerDialog.vue`**：
   - 在 `loadVersion` / 初始化 block 时规范化 `b.reportInfo.dynamicHeaderExport` 默认结构（缺失时补默认关闭对象，避免 v-model 访问空指针）。
   - 在「报表信息与操作配置」页签（`currentBlock.tableType === 'DIMENSION'`，`允许预置表列扩容` 下方）新增「**导出自动替换表头（正式展示版）**」配置区：
     - 开关：`启用替换表头合并导出`（需先开启 `presetTable`）
     - 下拉框：`表头名称标识行`（列出当前块 `items`，选定后同步回填 `sourceItemKey` 与 `sourceItemCode`）
     - 单选框：`替换目标`（`LEAF_HEADER` 替换末级列头 - 如表4-3 / `GROUP_HEADER` 替换上层分组头 - 如表4-9）
     - 开关（仅 `GROUP_HEADER` 显示）：`剥离叶列旧分组名前缀`
     - 开关：`展示版正文隐藏标识行`
     - 单选框：`未填名称空列/空组处理`（`HIDE_EMPTY_COLUMNS` 自动隐藏全空列/组 / `KEEP_TEMPLATE` 保留模板原表头）
   - 在 `onTogglePresetTable` 关闭 `presetTable` 时，同步关闭 `dynamicHeaderExport.enabled`。
   - **升级固定项目维护页签的标识行识别与删除保护**：
     - 编写统一函数 `isHeaderIdentifierItem(row)`：
       - 若 `currentBlock.reportInfo?.dynamicHeaderExport` 配置了 `sourceItemKey` 或 `sourceItemCode` 且命中当前行，返回 `true`；
       - 兜底：若 `currentBlock.reportInfo?.presetTable` 为 `true`，且 `row.itemCode === 'ASSET_NAME' || row.itemCode === 'PLACE_NAME'`，返回 `true`；
     - 命中行在项目编码列旁显示 `<el-tag type="warning" size="small" effect="plain">标识行</el-tag>`（动态 Tooltip 说明用途），并禁用该行删除按钮！
2. **`frontend/src/views/fill/MaterialWorkspaceView.vue`**：
   - 原有按钮「导出原版式Excel」保留调用 `exportMode=STANDARD`，增加 `title` 或 `<el-tooltip>` 说明“保留模板占位表头与标识行，用于离线填报与标准回导闭环”。
   - 新增计算属性 `hasDynamicHeaderExport`：判断 `(detail.value?.template?.blocks || []).some(b => b.reportInfo?.dynamicHeaderExport?.enabled)`。
   - 当 `canShowExport && hasDynamicHeaderExport` 时，展示独立按钮「**替换表头合并导出**」（`size="small" type="primary" plain`），调用 `POST /materials/${relUnitGid}/export?periodKey=${detail.periodKey}&exportMode=PRESENTATION`，下载文件名为 `${detail.materialName}_${detail.sourceCompName}_正式展示版.xlsx`，并提示成功。
3. **`frontend/src/views/fill/DataCompileView.vue`**：
   - 在顶部批量操作栏新增按钮「**合并导出正式版 ({{ selectedRows.length }})**」（`size="small" type="primary" plain :disabled="!selectedRows.length" :loading="mergingExport"`）；
   - 点击调用 `POST /materials/export-merged`（`responseType: 'blob'`），传入 `{ relUnitGids: selectedRows.map(r => r.relUnitGid), periodKey: 'TASK_PERIOD' }`，下载文件名为 `${selectedOrgName || '报表'}_正式报表合并导出.xlsx`。

---

## 3. 自动化测试与验证命令

### 3.1 新增测试类
新增 `backend/src/test/java/com/pipeline/report/DynamicHeaderExportTest.java`（使用 `@SpringBootTest` + `@ActiveProfiles("local")`，并通过 Apache POI `XSSFWorkbook` 真实解析导出字节流验证单元格值、合并区域与隐藏元数据），必须覆盖：
1. **双轨隔离 & 标准回导闭环**：表 4-3 / 表 4-9 经 `STANDARD` 导出后，仍保留静态占位表头与标识行、无 `[2023年]` 方括号，且可直接通过 `previewImport` + `commitImport` 无损回导。
2. **表 4-3 替换表头合并导出（`PRESENTATION` + `LEAF_HEADER`）**：含原生列 + 扩容列 `管线2(扩1)`；验证已填列末级表头替换为真实资产名、全空预置列在 `HIDE_EMPTY_COLUMNS` 下自动裁剪、有正文数值但未填名的列不被误删、非槽位保护列不被误删、`ASSET_NAME` 行已隐藏、无上层分组列纵向合并。
3. **表 4-9 替换表头合并导出（`PRESENTATION` + `GROUP_HEADER`）**：含原生分组 + 整组扩容分组 `主要社保缴纳地2(扩1)`（各 6 列）；验证已填组上层合并表头替换为真实地名（如 `北京市`、`上海市`）、叶列自动剥离 `<旧组名> / ` 前缀为 `实际缴费人数` 等、全空 6 列分组整体裁剪、独立列（项目名称、注册地比例上限、备注）纵向合并、`PLACE_NAME` 行已隐藏。
4. **表 4-9 `KEEP_TEMPLATE` 模式与同名相邻分组防误合并**：两个相邻分组均填 `北京市` 时，验证导出 Excel 存在两个独立的跨 6 列合并区，而非 1 个跨 12 列合并区。
5. **展示版误回导拦截**：将单表 `PRESENTATION` 导出与多表 `exportMergedPresentation` 导出的字节流传给 `previewImport`，均抛出 `BizException` 且错误信息清晰提示不支持标准回导。
6. **多表合并导出（`exportMergedPresentation`）**：同时导出表 4-3、表 4-9 与普通维度表，验证生成单个工作簿含 3 个独立 Sheet，其中表 4-3/4-9 已自动替换表头并裁剪空列，普通表完整输出；验证混选查询表时被拦截。
7. **T1 导入默认配置、启动幂等初始化 & 发布检查拦截**：验证表 4-3 / 表 4-9 导入后默认 `emptySlotPolicy = HIDE_EMPTY_COLUMNS`；验证 `checkDraft` 拦截指向不存在标识行的无效配置。

### 3.2 必跑命令（全部需通过）
```bash
cd /Users/wulin/antigravity/报表系统/backend && mvn test
cd /Users/wulin/antigravity/报表系统/frontend && npx tsc --noEmit && npm run build
```

---

## 4. 验收标准（Acceptance Criteria）

- [ ] **AC-1**：原有「导出原版式Excel（`STANDARD`）」行为保持回导兼容，表 4-3/4-9 保留占位表头与标识行，可离线修改并标准回导成功。
- [ ] **AC-2**：表 4-3「替换表头合并导出（`PRESENTATION`）」自动将 `ASSET_NAME` 行值替换至末级列头（含扩容列），隐藏标识行，默认裁剪全空预置列，独立列纵向合并。
- [ ] **AC-3**：表 4-9「替换表头合并导出（`PRESENTATION`）」自动将 `PLACE_NAME` 行值替换至上层合并分组头（含整组扩容），叶列剥离旧组名前缀，同名相邻分组不误合并，隐藏标识行，默认裁剪全空分组。
- [ ] **AC-4**：列表页多表合并导出（`POST /api/v1/materials/export-merged`）将所选多张填报资料合并为单文件多 Sheet 正式版 Excel，其中 4-3/4-9 等预置表自动替换表头。
- [ ] **AC-5**：单表展示版与多表合并版 Excel 误传至「标准Excel回导」时，后端准确拦截并返回明确引导提示。
- [ ] **AC-6**：表 4-3（`ASSET_NAME`）与表 4-9（`PLACE_NAME`）无需手动配置即自动识别为标识行并受删除保护；模板设计器支持为任意横向预置表配置动态表头替换规则并在发布前校验合法性。
- [ ] **AC-7**：`HeaderAssembler` 正确解析 `List` 与 `String` 类型 `headerPath`（无 `[2023年]` 残留）；后端 `mvn test` 与前端 `npx tsc --noEmit && npm run build` 全部通过。
