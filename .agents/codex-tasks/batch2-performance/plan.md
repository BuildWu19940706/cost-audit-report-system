# 第 2 批：前后端全链路性能优化任务规格书（给 Codex 执行）

## 1. 背景与严格约束
- 项目根目录：`/Users/wulin/antigravity/报表系统`
- 技术栈：openGauss/GaussDB + H2(local test) / Java 17 / Spring Boot 3.3 / Vue 3 / TypeScript / Element Plus / Vite 5
- **严格约束**：
  1. 仅实施本规格书规划的第 2 批性能优化内容，**不要做规划外的无关重构或业务规则修改**。
  2. 不得引入 Redis 等外部中间件依赖，不修改已有的 `V1`–`V7` 数据库迁移文件。
  3. 保持所有对外 REST API 契约向后兼容（新增字段或可选参数可，不得破坏已有 19 个自动化测试）。
  4. 本仓库不含独立认证登录模块，请勿添加任何 Spring Security / JWT / 登录拦截。
  5. 所有代码注释与报错消息使用中文。

---

## 2. 数据库迁移（V8 高频索引）

新建完全一致的幂等 SQL 迁移脚本并同步写入以下 3 个路径：
- `backend/src/main/resources/db/gaussdb/V8__performance_indexes.sql`
- `backend/src/main/resources/db/h2/V8__performance_indexes.sql`
- `database/gaussdb/V8__performance_indexes.sql`

要求使用 `CREATE INDEX IF NOT EXISTS`（兼容 H2 PostgreSQL 模式与 openGauss 5.x），创建以下 5 个高频查询索引（请先核对 `V2`/`V3`/`V7` 确认列存在与索引名无冲突）：
1. `IDX_RPT_BINDING_TMPL_VER ON OOS_PC_RPT_TASK_BINDING (TMPL_VERSION_GID)`
2. `IDX_REL_UNIT_DATA_VER ON OOS_PC_SOURCE_IND_REL_UNIT (DATA_VERSION_GID)`
3. `IDX_RPT_APPR_ACT_ROUND_TYPE ON OOS_PC_RPT_APPROVAL_ACTION (ROUND_GID, ACTION_TYPE, ACTION_GID DESC)`
4. `IDX_RPT_EXEC_REL_KIND_TIME ON OOS_PC_RPT_EXECUTION (REL_UNIT_GID, EXEC_KIND, EXEC_STATE, LAST_UP_TIME DESC)`
5. `IDX_RPT_CHG_LOG_ACTED_AT ON OOS_PC_RPT_CHANGE_LOG (ACTED_AT DESC)`

---

## 3. 后端性能优化清单

### 3.1 消除 N+1 SQL 查询风暴
1. **`MaterialFillService.java`（`listMaterials`）**：
   - 先查询主资料实例列表（避免在 `RowMapper` 内嵌套查库）。
   - 收集结果集中的 `tmplVersionGids`、`roundGids`、`relUnitGids`，用批量 `IN` SQL（若集合大则分批，例如每批 500）一次性预查：
     - `OOS_PC_RPT_TMPL_BLOCK`（判定 `queryOnly` 与块数）；
     - `OOS_PC_RPT_FETCH_PLAN`（判定 `hasFetchPlan`）；
     - `OOS_PC_RPT_APPROVAL_ACTION`（批量判定每条实例当前轮次的汇总取数资格，逻辑须与 `ApprovalService.evaluateQualification` 完全等价！请先读 `ApprovalService.evaluateQualification` 与 `MaterialFillService.listMaterials` 确保所有返回字段名称与语义 100% 一致）。
   - `getMaterialDetail` 中统计 `blockRowCounts` 避免用 `loadBlockRows(..., 1, 1)` 全量反序列化 `DATA_JSON`，改用轻量的 `COUNT(1)` 按块聚合统计。
2. **`TemplateService.java` & `TemplateController.java`**：
   - `listTemplates`：用批量 `IN` 查询 `OOS_PC_RPT_TMPL_BLOCK` 与 `OOS_PC_RPT_TASK_BINDING GROUP BY TMPL_GID` 替代 `RowMapper` 逐条查询。
   - `getPublishOverview`：待发布草稿列表用批量 `IN` + `GROUP BY TMPL_VERSION_GID` 统计 `DIM_FIELD`/`DTL_FIELD`/`BOUND_FIELD` 字段数，替代 `RowMapper` 内 `3N` 次 `COUNT(1)`。
   - 新增轻量 `countTemplates()` 方法及 `GET /api/v1/templates/count` 接口，返回 `Map.of("count", total)`，供前端侧边栏角标使用，无需首屏拉全量模板列表。
   - **`getVersionDetail` 已发布版本内存缓存**：对 `VERSION_STATE = 'PUBLISHED'` 的不可变模板版本建立线程安全有界缓存（如 `ConcurrentHashMap` 或同步 LRU `LinkedHashMap`，上限 256 条）。**重要**：命中缓存时必须返回深拷贝（如 `deepCopyMap`），防止调用方修改返回的 `blocks`/`fields` 污染缓存；`DRAFT` 版本绝不缓存。
3. **`TaskBindingService.java`（`listTaskBindings`）**：
   - 批量 `IN` 预查 `OOS_PC_RPT_TMPL_BLOCK`（合并原先重复的 2 次查库）与 `OOS_PC_RPT_MATERIAL_SCOPE`，消除 `1+3N` 查询。
4. **`UnitAggregationService.java`（`listAggregationCandidates` & `previewAggregate`）**：
   - 批量预加载目标及全部候选下级单位的 `OOS_PC_SOURCE_IND_REL_UNIT`、`OOS_PC_RPT_TASK_SCOPE`、`OOS_PC_RPT_APPROVAL_ROUND` 及审批动作状态，避免在逐下级单位循环中重复调用 `loadContext`/`evaluateQualification`。
5. **`CalcAndValidateService.java`**：
   - 在单次 `executeCalculate` 和 `validateMaterial` 调用生命周期内建立局部缓存对象（如 `CalcContextCache`），缓存：
     - 本表其他数据块（`OTHER_BLOCK`）已加载的行数据；
     - 外部模板（`EXTERNAL_TEMPLATE`）的 `getVersionDetail`、源实例 `relUnitGid` 及已加载行数据；
   - 彻底消除逐行循环重复查库与反序列化 JSON。

### 3.2 批量 DML、外部调用移出事务、分页去冗余与流式导出
1. **`FetchExecutionService.java`**：
   - `previewFetch`：**移除方法上的 `@Transactional`**。先在事务外完成外部 HTTP 接口分页拉取、字段校验、数据映射和差异计算；仅在最终写入 `OOS_PC_RPT_EXECUTION` 和 `OOS_PC_RPT_EXEC_STAGE` 时使用注入的 `TransactionTemplate` 开启短事务；
   - 写入 `OOS_PC_RPT_EXEC_STAGE` 改用 `jdbcTemplate.batchUpdate(...)` 批量提交。
2. **`MaterialFillService.java`**：
   - `saveBlockData` 对 `DTL_JSON` 批量新增（如超过 1 条新增记录）使用 `jdbcTemplate.batchUpdate(...)` 批量插入；注意保留原有审计日志、版本号自增与所有返回值字段语义一致。
3. **`QueryReportService.java` & `ExcelService.java`**：
   - `QueryReportService.executeMaterialQuery` 与 `executeTemplateQuery` 增加 `boolean includeAllRows` 重载（原签名方法默认传 `false`），当 `includeAllRows == false` 时响应体**不返回** `allMatchedRows`；当 `includeAllRows == true` 时保留返回 `allMatchedRows`。同时在 `MaterialController` 的查询接口中支持可选请求参数 `includeAllRows`（默认 `false`）。
   - `ExcelService.exportQueryReport` 内部显式传 `includeAllRows = true` 以导出全部匹配行。
   - `ExcelService`：大明细导出（单表行数 > 1,000 时或流式导出路径）采用 `SXSSFWorkbook(200)` 并在 `finally` 中调用 `sxssf.dispose()` 清理磁盘临时文件，注意保留合并单元格与基础样式兼容（请确认现有 `DynamicHeaderExportTest` 与 `RouteAHardeningTest` 的导出回导测试 100% 通过）；`exportMergedPresentation` 增加单次合并表数量上限校验（如最多 50 张，超过抛 `BizException("LIMIT_EXCEEDED", ...)`）。

---

## 4. 前端性能优化清单

### 4.1 首屏主包瘦身拆包与设计器懒加载
1. **`frontend/src/main.ts`**：
   - 移除 `import * as ElementPlusIconsVue from '@element-plus/icons-vue'` 全量图标注册，改为按需引入并仅注册全项目实际使用的 9 个图标：`Document`, `Promotion`, `OfficeBuilding`, `Files`, `Connection`, `EditPen`, `Finished`, `List`, `ArrowDown`。
2. **`frontend/vite.config.ts`**：
   - 在 `build.rollupOptions.output.manualChunks` 中拆分：
     - `vue-vendor`：`vue`、`vue-router`、`pinia`
     - `element-plus`：`element-plus`、`@element-plus/icons-vue`
3. **`frontend/src/views/template/TemplateCenterView.vue`**：
   - 将 `TemplateDesignerDialog` 改为 `defineAsyncComponent(() => import('./TemplateDesignerDialog.vue'))` 异步懒加载，不再打包进 `TemplateCenterView` 初始路由 chunk。

### 4.2 动态报表大表 O(1) 策略缓存 + Click-to-Edit
1. **`frontend/src/utils/headerTree.ts`**：
   - 增强 `resolveCellPolicy(block, row, field, itemMap?)` 与 `formatCellDisplay(val, policy, enums, enumMap?)`，支持可选 O(1) `Map` 参数（同时完全保持旧调用签名向后兼容）。
2. **`frontend/src/components/DynamicReportTable.vue`**：
   - 通过 `computed` 预构建：
     - `itemMap`（按 `itemKey` 与 `itemCode` 索引 `block.items`）；
     - `enumMap`（按 `code` 索引 `props.enums`）；
     - `policyCache`（`Map<string, any>` 缓存行-列 `resolveCellPolicy` 结果，随 `block` 变更重建）；
   - 通过 `provide` 向所有子级 `HeaderColumnNode` 共享：`itemMap`、`enumMap`、`getCellPolicy(row, field)`、`activeCellKey`（当前处于编辑态的唯一单元格标识 `rowKey::fieldKey`）与 `setActiveCell(key)`。
3. **`frontend/src/components/HeaderColumnNode.vue`**：
   - 彻底消除渲染期对 `block.items.find` 和 `enums.find` 的线性遍历，统一通过注入的 `getCellPolicy`、`itemMap`、`enumMap` 获取。
   - **Click-to-Edit 实现**：
     - 当单元格可编辑（`editable && !policy.readonly`）但**未激活**（`activeCellKey !== myKey`）时，仅渲染轻量 `<div class="cell-display-trigger" tabindex="0" @click="activateCell" @focus="activateCell">` 展示格式化文本（空值时保持可点击高度和浅蓝提示底色，不挂载 `<el-input>` / `<el-select>` / `<el-date-picker>`）；
     - 当点击或 Tab 聚焦激活后，立即挂载对应类型的 Element 控件并自动聚焦（`nextTick` 中调用控件 `focus()`），失焦或按 `Enter` / `Escape` 退出激活态；数值/文本输入框保持原有 `@update:model-value` 与 `emit('cell-change', ...)` 行为，确保编辑、校验红框、格式化显示 100% 无回归。

### 4.3 设计器 Tab 懒加载 & 消除多余/重复网络请求
1. **`frontend/src/views/template/TemplateDesignerDialog.vue`**：
   - 为设计器内的全部 10 个 `<el-tab-pane>` 加上 `lazy` 属性，避免编辑字段时后台隐藏的「填报预览」大表同步重算重渲染；
   - 打开设计器时通过 `await session.ensureDesignerMetaLoaded()` 按需确保 `systemFields` 和 `resources` 已加载。
2. **`frontend/src/stores/session.ts`**：
   - `loadSession()` 中把 `api.get('/templates')` 替换为轻量 `api.get('/templates/count')`；把 `system-fields` 和 `resources` 抽离为惰性方法 `ensureDesignerMetaLoaded()`（带 `designerMetaLoaded` 标志，仅首次打开模板设计器时并发拉取一次，切换用户时重置）；
   - `refreshTemplateCount()` 同样改调 `api.get('/templates/count')`。
3. **清理页面双发/串行请求**：
   - `frontend/src/views/fill/DataCompileView.vue`：移除导致挂载时与 `watch(..., { immediate: true })` 重复请求的 `onMounted(() => loadMaterials())`（保留单次加载逻辑，并确保切任务/版本/账号正常刷新）。
   - `frontend/src/views/approval/ApprovalCenterView.vue`：同理消除挂载双发 `GET /materials` 请求。
   - `frontend/src/views/task/BindingSettingView.vue`：将串行的 `bindings` / `templates` / `scopes` 三个请求改为 `Promise.all` 并发加载。
   - `frontend/src/views/fill/MaterialWorkspaceView.vue`：在 `runValidate()` 中校验不修改业务数据，直接更新 `detail.value.blockStates` 或无需在刚刚 `saveCurrentBlock()` 后再次全量 `loadDetail()`；在 `saveCurrentBlock()` 仅更新当前块数据与 `dataRev` 或避免 `runCalc()` 时连续触发两次全量 `loadDetail()`。
   - `frontend/src/views/fill/QueryMaterialPanel.vue`：适配分页查询默认不返回 `allMatchedRows`；点击「导出 CSV」若需要全量数据（`exportAll !== false` 且 `total > rows.length`），调用查询接口带 `includeAllRows: true` 获取全量匹配行再导出。

---

## 5. 测试与构建要求（Codex 必须全部亲自运行并确认通过）

1. 在 `backend/src/test/java/com/pipeline/report/RouteAHardeningTest.java` 新增集成测试 `test09_Batch2PerformanceAndEquivalence`：
   - 验证 `V8` 索引在 H2 中迁移生效；
   - 验证 `GET /api/v1/templates/count`（通过 `TemplateController` 或 `TemplateService.countTemplates()`）与 `listTemplates` 条数一致；
   - 验证批查重构后的 `listMaterials`、`listTemplates`、`getPublishOverview`、`listTaskBindings` 返回完整关键字段（`queryOnly`、`hasFetchPlan`、`qualified`、`blockCount`、`fieldCount`、`boundTaskCount` 等）；
   - 验证 `TemplateService.getVersionDetail` 对 `PUBLISHED` 版本返回独立深拷贝（修改返回 Map 不影响再次查询）且 `DRAFT` 版本修改后立即可见（不走脏缓存）；
   - 验证 `QueryReportService.executeMaterialQuery` 默认不包含 `allMatchedRows`，传 `includeAllRows=true` 时返回全量，且 `ExcelService.exportQueryReport` 正常工作；
   - 验证 `ExcelService.exportMergedPresentation` 超过上限（>50）抛出 `LIMIT_EXCEEDED`。
2. 必跑构建与测试命令（全部必须退出码 0）：
   - 后端测试与打包：
     `/Users/wulin/.m2/wrapper/dists/apache-maven-3.9.16/56ba1f9f/bin/mvn -f backend/pom.xml package -o`
   - 前端生产构建：
     `npm --prefix frontend run build`
3. 在输出报告中清晰列出：
   - 修改/新增的文件清单与关键实现说明；
   - 前后端构建与测试命令的实际输出结果（包含测试总数、前端打包后的关键 chunk 体积对比）。
