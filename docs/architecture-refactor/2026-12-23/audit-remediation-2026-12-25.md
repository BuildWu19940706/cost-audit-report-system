# 架构重构完整性终审修复清单（2026-12-25）

- **对比基线**：`main` (`75a21cf`) vs `HEAD` (`bef2a5d`, branch `refactor/arch-2026-12-23`)
- **审计结论**：4 个宏观契约锚点集合（后端 88 个端点、62 个 `BizException` 错误码、38 类审计 `actionType`、前端 74 个 API URL）在 `HEAD` 中 **100% 保留**；经 5 组并行深查与主会话逐行复核，确认 **1 项 P0 + 6 项 P1** 须在合并 `main` 前修复，另有 **12 项 P2** 建议按优先级一并清理或后续跟进。

---

## 一、合并前必修清单（P0 / P1，共 7 项）

### 后端修复（3 项）

#### [x] D-01（P0）实体明细换版迁移与块复制在 openGauss/PG 小写列名下崩溃
- **修复与测试记录**：已在 `EntityDataRepository` 与 `WorkspaceQueryProjection` 抽取 `normalizeUpperKeys` 归一化 `SELECT *` 列名；回归测试见 `backend/src/test/java/com/pipeline/report/module/fill/EntityDataRepositoryAuditRemediationTest.java`（`d01_*`）。
- **所属模块**：`backend` / `module/fill`
- **基线位置**：`main:backend/src/main/java/com/pipeline/report/module/task/TaskBindingService.java:782-907,950-957`
- **现状位置**：
  - `backend/src/main/java/com/pipeline/report/module/fill/infra/EntityDataRepository.java:397-429`（`copyEntityRows`）
  - `backend/src/main/java/com/pipeline/report/module/fill/infra/EntityDataRepository.java:437-478`（`migrateEntityRows`）
  - `backend/src/main/java/com/pipeline/report/module/fill/domain/BlockMigration.java:62-71`（`physicalValues`）
- **问题与触发条件**：
  - `SELECT *` 在 openGauss/PostgreSQL 兼容模式下返回小写列名，而 `copyEntityRows`、`migrateEntityRows` 与 `BlockMigration.physicalValues` 直接以全大写键访问结果 `Map`（如 `rows.get(0).containsKey(column)`、`row.get(pk)`、`row.get("PERIOD_KEY")`、`row.get("VALUE_STATE_JSON")`、`row.get("LINEAGE_JSON")`、`row.get(source)`）。
  - 在 openGauss 下执行含实体明细块的换版迁移或块复制时，`migrateEntityRows` 直接抛 `SCHEMA_MISMATCH`（或 `WHERE pk = NULL` 抛 `REV_CONFLICT`）；`copyEntityRows` 缺系统列报 SQL 错误或 `NullPointerException`。
- **修复方案**：
  1. 在 `EntityDataRepository` 中抽取 `normalizeUpperKeys(List<Map<String, Object>> rows)`（效仿同文件 `copyEntityTable` L506-509），对 `copyEntityRows` 与 `migrateEntityRows` 的 `SELECT *` 结果集统一将每行键归一化为 `Locale.ROOT` 大写后再参与列检查、`BlockMigration.physicalValues` 与系统列读取。
  2. 同步排查同文件其余 `SELECT *` 读取路径（如 `loadEntityRows` / `WorkspaceQueryProjection.loadEntityRows`）在 openGauss 小写列名下的行为一致性。
- **验收与回归测试**：
  - 新增单元测试：模拟 `JdbcTemplate.queryForList("SELECT * ...")` 返回**全小写列名 Map**，覆盖 `copyEntityRows` 与 `migrateEntityRows`（含字段改名、类型清空、列交换），断言不抛 `SCHEMA_MISMATCH`/`REV_CONFLICT`/`NPE` 且生成正确的 `INSERT`/`UPDATE` 参数与审计日志。

---

#### [x] D-02（P1）实体字段 `storagePath` 为 `null` 或空串时触发白名单校验误杀
- **修复与测试记录**：已在 `EntityDataRepository`、`WorkspaceQueryProjection`、`BlockMigration` 统一 `entityColumn` 辅助解析；回归测试见 `EntityDataRepositoryAuditRemediationTest.java`（`d02_*`）。
- **所属模块**：`backend` / `module/fill` & `module/query`
- **基线位置**：`main:backend/src/main/java/com/pipeline/report/module/task/TaskBindingService.java:943-947`
- **现状位置**：
  - `backend/src/main/java/com/pipeline/report/module/fill/infra/EntityDataRepository.java:164-165,203-204`
  - `backend/src/main/java/com/pipeline/report/module/query/infra/WorkspaceQueryProjection.java:486-487`
  - `backend/src/main/java/com/pipeline/report/module/fill/domain/BlockMigration.java:41-43`
  - 参考来源：`backend/src/main/java/com/pipeline/report/module/template/infra/TemplateDefinitionRepository.java:457`
- **问题与触发条件**：
  - `TemplateDefinitionRepository:457` 执行 `m.put("storagePath", rs.getString("ROLE_OR_PATH"))`，当历史库 `ROLE_OR_PATH` 为 `NULL` 或 `""` 时，Map 中 key `"storagePath"` 存在且 value 为 `null`/空串。
  - `getOrDefault("storagePath", f.get("fieldCode"))` 在 key 存在且 value 为 `null` 时返回 `null`，`String.valueOf(null).toUpperCase(Locale.ROOT)` 变为 `"NULL"`，直接被 `requireColumns`/`requireEntityColumns` 拒绝抛 `SCHEMA_MISMATCH("实体表 [...] 未登记业务列 [NULL]")`；`BlockMigration.column` 对空串 `""` 同理报错。
- **修复方案**：
  - 在 `EntityDataRepository`、`WorkspaceQueryProjection`、`BlockMigration` 统一采用与 `main:TaskBindingService#entityColumn` 一致的辅助解析：
    ```java
    Object sp = field.get("storagePath");
    String col = (sp != null && !sp.toString().isBlank())
            ? sp.toString()
            : String.valueOf(field.get("fieldCode"));
    return col.trim().toUpperCase(Locale.ROOT);
    ```
- **验收与回归测试**：
  - 新增单元测试：构造 `field` Map 包含 `put("storagePath", null)` 和 `put("storagePath", "  ")` 两种情况，验证 `BlockMigration`、实体查询与实体保存均正确回退到 `fieldCode` 大写且通过白名单校验。

---

#### [x] D-03（P1）换版删除历史实体块 `removeBlock` 缺少 legacy 兜底且未防空串 `resourceGid`
- **修复与测试记录**：已在 `EntityDataRepository` 抽出 `resolveEntityTable(block, allowDisabled)` 供 `removeBlock` 复用；回归测试见 `EntityDataRepositoryAuditRemediationTest.java`（`d03_*`）。
- **所属模块**：`backend` / `module/fill`
- **基线位置**：`main:backend/src/main/java/com/pipeline/report/module/task/TaskBindingService.java:927-928,967-986`
- **现状位置**：`backend/src/main/java/com/pipeline/report/module/fill/infra/EntityDataRepository.java:530-536`
- **问题与触发条件**：
  - `removeBlock` 写成 `block.get("resourceGid") == null ? ... : findEntityCatalogByGid(Long.valueOf(block.get("resourceGid").toString())).orElseThrow(...)`。
  - 当历史模板块 JSON 中 `resourceGid` 为 `""` 时，`Long.valueOf("")` 抛 `NumberFormatException`（HTTP 500）；当 `resourceGid` 为历史 `8001/8002/8003` 且目录行缺失时，直接抛 `SCHEMA_MISMATCH` 阻断换版删块。
- **修复方案**：
  - `removeBlock` 复用 `resolveEntityTable(block, true)` 风格逻辑：对 `resourceGid` 做 `!= null && !isBlank()` 判空，查目录未命中时回退 `8001/8002/8003` legacy 映射与 `legacyEntityTableByBusinessType`，并保持 `allowDisabled = true`（允许清理已停用目录的旧块数据）。
- **验收与回归测试**：
  - 新增单元测试覆盖 `removeBlock` 在 `resourceGid = ""`、`resourceGid = 8001`（目录表缺失时）、以及已停用目录三种场景下均可正常定位表并执行删除。

---

### 前端修复（4 项）

#### [x] D-04（P1）模板设计器切页签/切数据块静默自动 `flush()` 误建空壳规则或覆写已放弃编辑
- **修复与测试记录**：已移除 `TemplateDesignerDialog.vue` 切页签/切块自动 `flush()`，并在 `FormulaRulePane.vue` / `FetchPlanPane.vue` 改用 `isLocalFormPending`；回归测试见 `frontend/src/domains/template/composables/useTemplateDesigner.test.ts`。
- **所属模块**：`frontend` / `domains/template`
- **基线位置**：`main:frontend/src/views/template/TemplateDesignerDialog.vue:2174-2179,3680-3688`
- **现状位置**：
  - `frontend/src/domains/template/components/TemplateDesignerDialog.vue:129-134`
  - `frontend/src/domains/template/components/FormulaRulePane.vue:549-554,567-588,770-772`
  - `frontend/src/domains/template/components/FetchPlanPane.vue:268-292,358-360`
- **问题与触发条件**：
  - `newRule()` / `newFetchPlan()` 预填非空默认名称与目标字段，触发 `watch(..., { deep: true, flush: 'sync' })` 因 `idx < 0` 立即置 `pending = true` 并 `emit('pending')`（将 `dirty` 置 `true`）。
  - `TemplateDesignerDialog.vue:129-134` 的 `watch([activeTab, activeBlockIdx])` 在切走页签或数据块时静默调用 `flush()`：
    1. 用户点「+ 计算规则 / + 校验规则 / + 新增规则」后未填任何表达式/映射直接切走，空壳垃圾规则被静默写入草稿并弹「已写入草稿」提示；
    2. 用户编辑已有规则改错想切走放弃，反而被静默覆盖写入原规则。
- **修复方案**：
  1. 移除 `TemplateDesignerDialog.vue:129-134` 切页签/切块时的静默自动 `flush()`（仅保留点击「保存草稿 / 发布前检查 / 发布」前的 `flushForms()`；或切走且存在局部未写回修改时弹窗确认）。
  2. `FormulaRulePane` / `FetchPlanPane` 在 `newRule()` / `newFetchPlan()` 初始化表单时不要仅因 `idx < 0` 立即置 `pending = true`，待用户实际编辑表单后再标记 `pending = true`；切换数据块时按 `main` 行为重置右侧表单。
- **验收与回归测试**：
  - 在 `useTemplateDesigner.test.ts` 或组件单测中覆盖：① 新建规则未填写直接切页签/切块，不向 `currentBlock.rules`/`fetchPlans` 写入空壳项；② 编辑已有规则未点「写入草稿」直接切走，原规则不被覆写；③ 点击「保存草稿」时，已编辑的局部表单仍可正常落入草稿保存。

---

#### [x] D-05（P1）模板设计器局部规则/取数表单 `pending` 触发的顶层 `dirty` 状态不可逆
- **修复与测试记录**：已在 `useTemplateDesigner.ts` 中解耦 `pendingBySource` 与 `state.value.dirty`，由 `hasUnsavedChanges` 统一驱动并支持局部放弃/切换恢复干净态；回归测试见 `frontend/src/domains/template/composables/useTemplateDesigner.test.ts`。
- **所属模块**：`frontend` / `domains/template`
- **基线位置**：`main:frontend/src/views/template/TemplateDesignerDialog.vue:3328-3363,3452-3491`
- **现状位置**：
  - `frontend/src/domains/template/components/FormulaRulePane.vue:549-554`
  - `frontend/src/domains/template/components/FetchPlanPane.vue:268-273`
  - `frontend/src/domains/template/composables/useTemplateDesigner.ts:62-66`
- **问题与触发条件**：
  - 子面板 `emit('pending')` 直接调用 `markPending()` 将 `state.value = { version, dirty: true }`。用户点「+ 新建」或改动局部表单后，点击左侧表格另一条规则以放弃编辑，子面板 `pending` 虽复位为 `false`，但父级 `dirty` 永久卡在 `true`，导致关闭弹窗、切版本、切路由持续误弹未保存确认。
- **修复方案**：
  - 将子面板局部待写入态与已写入草稿的 `state.value.dirty` 解耦：在 `useTemplateDesigner` 中维护独立的 `pendingTabs` / `hasPendingForm` 状态（`setPending(source, boolean)`），由 `hasUnsaved = computed(() => state.value.dirty || hasPendingForm.value)` 统一驱动顶栏脏标与离开拦截；子面板 `selectRule` / `selectFetchPlan` / 清空表单时发出 `emit('pending', false)` 即可恢复干净态。
- **验收与回归测试**：
  - 单测验证：干净草稿 -> 编辑规则局部表单（`hasUnsaved === true`）-> 切选另一条规则放弃（`hasUnsaved === false`）-> 关闭弹窗不触发未保存确认。

---

#### [x] D-06（P1）资料工作台保存成功后未立即清理草稿，后续 `loadDetail` 失败会导致重复提交新增行
- **修复与测试记录**：已在 `useBlockDraft.ts` 新增 `commitLocalSuccess()` 并在 `useMaterialWorkspace.ts` 单/多单位保存成功后立即调用；回归测试见 `frontend/src/domains/fill/composables/useBlockDraft.test.ts`。
- **所属模块**：`frontend` / `domains/fill`
- **基线位置**：`main:frontend/src/views/fill/MaterialWorkspaceView.vue:1353-1356,1371-1375`
- **现状位置**：`frontend/src/domains/fill/composables/useMaterialWorkspace.ts:741-781`
- **问题与触发条件**：
  - `persistCurrentBlock` 在 `saveBlock` / `saveMultiOrgBlock` 成功后只更新 `detail.value.dataRev = saved.dataRev`，未清理 `draft` 中的 `patchesByRow`、`addedRows`（`recordKey: ''`）、`deletedKeys`、`deletedByUnit`，完全依赖随后的 `loadDetail` 成功触发 `draft.resetFromServer`。
  - 若保存已落库但紧随其后的 `loadDetail` 因网络抖动/超时失败，`draft.isDirty` 仍为 `true` 且 `addedRows` 仍带空 `recordKey`，用户再次点击「保存本块」会把已落库的新增明细行再次提交造成重复行。
- **修复方案**：
  - 在 `persistCurrentBlock` 的单单位与多单位保存成功后，立即清理本地草稿脏状态（将已提交的 `displayRows` 设为新基线或调用 `draft.commitLocalSuccess()` 清空 `patchesByRow`/`addedRows`/`deletedKeys`/`deletedByUnit` 并清空/复位 `undoStack`），同时更新 `dataRev`（及多单位修订号），再执行 `loadDetail` 刷新服务端权威数据。
- **验收与回归测试**：
  - 在 `useBlockDraft.test.ts` 或工作台单测中模拟：`saveBlock` resolve 成功但随后 `loadDetail` reject -> 验证 `draft.isDirty.value === false`、再次触发保存不会重复提交先前的新增行或删除键。

---

#### [x] D-07（P1）资料工作台异步取数进度条跨上下文展示残留与弹窗状态未复位
- **修复与测试记录**：已在 `useFetchExecution.ts` 记录 `originWorkspaceKey` 与 `isAsyncJobForContext`，在 `useMaterialWorkspace.ts` / `MaterialWorkspaceView.vue` 按当前上下文过滤透传并在 `openFetchDialog` 复位非轮询态；回归测试见 `frontend/src/domains/fill/composables/useWorkspaceContext.test.ts`。
- **所属模块**：`frontend` / `domains/fill`
- **基线位置**：`main:frontend/src/views/fill/MaterialWorkspaceView.vue:1654-1657,1926-1942`
- **现状位置**：
  - `frontend/src/domains/fill/views/MaterialWorkspaceView.vue:30-32`
  - `frontend/src/domains/fill/composables/useMaterialWorkspace.ts:899-902,1153-1169`
  - `frontend/src/domains/fill/composables/useFetchExecution.ts:57-83`
- **问题与触发条件**：
  1. `MaterialWorkspaceView` 将 `ws.fetchExec.activeJob` / `isPollingJob` 直接透传给 `WorkspaceHeaderBar`，未比对作业归属的 `originWorkspaceKey === wsContext.getWorkspaceKey()`；用户在单位 A / 块 1 触发 5000+ 行异步取数后切到单位 B 或块 2，新页面顶栏仍显示“后台异步取数正在执行，完成后将自动刷新当前数据块…”（误导用户，实际完成时会被抑制）。
  2. `openFetchDialog()` 仅调用 `fetchExec.clearPreview()`，未在非 `POLLING` 状态调用 `fetchExec.resetJobPoller()`，导致前一次终态作业（`COMPLETED`/`FAILED`/`CANCELLED`）的进度条卡片在下次打开取数弹窗时残留。
- **修复方案**：
  1. 在 `useFetchExecution` 记录并暴露 `originWorkspaceKey`（在 `runPreview` 启动 `jobPoller` 时写入，`resetJobPoller` 时清空）；在 `useMaterialWorkspace` 计算 `isActiveJobForCurrentContext = computed(() => fetchExec.originWorkspaceKey.value === wsContext.getWorkspaceKey())`，仅匹配时向顶栏和弹窗透传 `activeJob` / `isPollingJob`。
  2. `openFetchDialog()` 在 `!fetchExec.isPollingJob.value` 时调用 `fetchExec.resetJobPoller()`。
  3. `watch(relUnitGid)` 切换单位时清理 `fetchExec.clearPreview()`（并在非当前上下文时不展示旧作业）。
- **验收与回归测试**：
  - 新增单测验证：① 在上下文 A 启动异步轮询后切至上下文 B，上下文 B 的 `isActiveJobForCurrentContext` 为 `false`；② 作业 `COMPLETED`/`FAILED` 后再次打开取数弹窗，旧作业状态已被复位。

---

## 二、建议一并清理或后续跟进清单（P2，共 12 项）

### 后端 P2（5 项）
- **[x] D-08** `backend/src/main/java/com/pipeline/report/module/query/web/MetaQueryController.java:36-46`：`OrgView.from(OrgNode node)` 开头增加 `if (node == null) return null;`，防止组织停用/同步延迟导致 `GET /api/v1/auth/me` 抛 NPE（500）。（回归测试：`EntityDataRepositoryAuditRemediationTest#d08_orgViewFromNullReturnsNullWithoutNpe`）
- **[x] D-09** `backend/src/main/java/com/pipeline/report/module/excel/web/ExcelController.java:30-38,96,100`：为 `PreviewResponse` 与 `CommitResponse` 加上 `@JsonIgnoreProperties(ignoreUnknown = true)`（或注入 Spring Boot `ObjectMapper`），消除 `JsonCodec.storageMapper()` 对未知字段抛 500 的脆性。（回归测试：`EntityDataRepositoryAuditRemediationTest#d09_excelControllerResponsesIgnoreUnknownFields`）
- **[ ] D-10**（暂缓，留待确认）`backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java:258,272-305` & `module/task/application/BindingUseCase.java:44-67`：涉及跨模块全局管理锁与组织管辖范围权限守卫边界及既有权限测试断言，暂保持现状待权限口径确认。
- **[x] D-11** `backend/src/main/java/com/pipeline/report/module/fill/application/ApplyGeneratedBlockChanges.java:184-186` & `EntityDataRepository.java:473-474`：`MIGRATE_BLOCK_DELETE` 审计快照补回 `"table"` 并使用 `Objects.toString(old.get("blockName"), "")`；`MIGRATE_ENTITY_ROW` 保留 `"table"` 元信息。（回归测试：`EntityDataRepositoryAuditRemediationTest#d01_migrateEntityRowsHandlesLowercaseColumnsSwapRenameAndClear`）
- **[ ] D-12**（观察项，保持现状）`backend/src/main/java/com/pipeline/report/shared/error/BizException.java:32-39`：`ErrorCode.BINDING_CHANGED` 在架构重构中统一归入 3000 段 409 可重试冲突（`retryable = true`），与前端刷新重试语义及全部既有测试兼容，暂不回调。

### 前端 P2（7 项）
- **[x] D-13** `frontend/src/domains/fill/components/BlockToolbar.vue` & `composables/useMaterialWorkspace.ts`：已接入工具栏「撤销」按钮及非输入态 `Ctrl+Z`/`Cmd+Z` 快捷键。
- **[x] D-14** `frontend/src/domains/template/api.ts:8-19` & `composables/useTemplateDesigner.ts:195-202`：对 `REV_CONFLICT` 跳过 API 层通用 `ElMessage.error`，消除双弹窗。
- **[x] D-15** `frontend/src/domains/template/composables/useTemplateDesigner.ts:117-125`：`createAdjustmentDraft` 入口已补 `busy.value || !editingVer.value` 守卫并包裹 `busy.value = true / finally`。
- **[x] D-16** `frontend/src/domains/fill/composables/useMaterialWorkspace.ts:329-341`：`parseDecimalParts` 正则已放宽兼容 `.5`、`100.` 筛选输入。
- **[x] D-17** `frontend/src/domains/fill/views/MaterialWorkspaceView.vue:122-145` & `useMaterialWorkspace.ts:272-277`：已恢复表格底栏单元格状态图例及多单位维度块「标准Excel回导(请切回单单位)」文案。
- **[x] D-18** `frontend/src/domains/fill/composables/useBlockDraft.ts:205-248`：`applyPatchesInternal` 已增加同值判等避免 IME 连续触发重复压入 `undoStack`。（回归测试：`useBlockDraft.test.ts`）
- **[x] D-19** `frontend/src/shared/http/http.ts:28-30` & `domains/template/api.ts:9-21`：已在 `HttpRequestConfig` 补充 `silentError?: boolean` 开关并明确收敛全局 `errorNotifier` 默认静默策略，避免双弹窗。

---

## 三、统一验证与收口标准

修复完成后必须全部通过：
```bash
cd backend && mvn test
cd frontend && npm test && npm run build
python3 tools/index/gen_index.py
python3 tools/index/check_index.py -v
```
- `check_index.py` 错误数为 0；
- 所有修复的 P0/P1 条目均须附带可重复执行的自动化回归测试并标注结果。
