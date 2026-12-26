---
id: fill-workspace
title: 填报工作台
files:
  - frontend/src/shared/report-grid/types.ts
  - backend/src/main/java/com/pipeline/report/engine/grid/DetailFilter.java
  - backend/src/main/java/com/pipeline/report/engine/grid/BlockDisplayPolicy.java
  - backend/src/main/java/com/pipeline/report/kernel/snapshot/PageSnapshotStore.java
  - backend/src/main/java/com/pipeline/report/module/task/application/BindingUseCase.java
  - backend/src/main/java/com/pipeline/report/module/fill/application/ApplyGeneratedBlockChanges.java
  - backend/src/main/java/com/pipeline/report/module/fill/application/BlockDataReader.java
  - backend/src/main/java/com/pipeline/report/module/fill/application/InstanceStateUseCase.java
  - backend/src/main/java/com/pipeline/report/module/fill/application/SaveBlockUseCase.java
  - backend/src/main/java/com/pipeline/report/module/fill/application/SaveMultiOrgUseCase.java
  - backend/src/main/java/com/pipeline/report/module/fill/domain/BlockMigration.java
  - backend/src/main/java/com/pipeline/report/module/fill/domain/CellConstraintValidator.java
  - backend/src/main/java/com/pipeline/report/module/fill/domain/RowChangePlanner.java
  - backend/src/main/java/com/pipeline/report/module/fill/infra/DimDataRepository.java
  - backend/src/main/java/com/pipeline/report/module/fill/infra/DtlDataRepository.java
  - backend/src/main/java/com/pipeline/report/module/fill/infra/EntityDataRepository.java
  - backend/src/main/java/com/pipeline/report/module/fill/web/MaterialFillController.java
  - backend/src/test/java/com/pipeline/report/FillFacadeSeamTest.java
  - backend/src/test/java/com/pipeline/report/module/fill/RowChangePlannerUnitTest.java
  - backend/src/test/java/com/pipeline/report/Cr017AdjustVoucherEntityTest.java
  - frontend/src/domains/fill/views/MaterialWorkspaceView.vue
  - frontend/src/domains/fill/views/DataCompileView.vue
  - frontend/src/domains/fill/index.ts
  - frontend/src/domains/fill/types.ts
  - frontend/src/domains/fill/api.ts
  - frontend/src/domains/fill/composables/useWorkspaceContext.ts
  - frontend/src/domains/fill/composables/useWorkspaceContext.test.ts
  - frontend/src/domains/fill/composables/useBlockDraft.ts
  - frontend/src/domains/fill/composables/useBlockDraft.test.ts
  - frontend/src/domains/fill/composables/useWorkspaceExport.ts
  - frontend/src/domains/fill/composables/useWorkspaceExport.test.ts
  - frontend/src/domains/fill/composables/useFetchExecution.ts
  - frontend/src/domains/fill/composables/useMaterialWorkspace.ts
  - frontend/src/domains/fill/composables/workspaceGuards.ts
  - frontend/src/domains/fill/composables/cr026WorkspaceGuards.test.ts
  - frontend/src/domains/fill/composables/detailFilterState.ts
  - frontend/src/domains/fill/composables/detailFilterState.test.ts
  - frontend/src/domains/fill/composables/blockTabMeta.ts
  - frontend/src/domains/fill/composables/blockTabMeta.test.ts
  - frontend/src/domains/fill/composables/errorMessage.ts
  - frontend/src/domains/fill/components/WorkspaceHeaderBar.vue
  - frontend/src/domains/fill/components/BlockTabsBar.vue
  - frontend/src/domains/fill/components/BlockToolbar.vue
  - frontend/src/domains/fill/components/ValidationSummary.vue
  - frontend/src/domains/fill/components/FetchDialog.vue
  - frontend/src/domains/fill/components/AggregateDialog.vue
  - frontend/src/domains/fill/components/ImportExcelDialog.vue
  - frontend/src/domains/fill/components/ExportDialog.vue
  - frontend/src/domains/fill/components/ApprovalDialog.vue
  - frontend/src/domains/fill/components/NoBusinessDialog.vue
  - frontend/src/domains/fill/components/ValidationDrawer.vue
  - frontend/src/domains/fill/components/BatchFetchDialog.vue
  - frontend/src/shared/report-grid/ReportGrid.vue
  - frontend/src/shared/report-grid/blockDisplayPolicy.ts
  - frontend/src/shared/report-grid/blockDisplayPolicy.test.ts
  - frontend/src/shared/report-grid/HeaderColumnNode.vue
  - frontend/src/shared/report-grid/headerTree.ts
  - frontend/src/shared/report-grid/headerTreeIntegration.test.ts
  - frontend/src/shared/utils/csvExportIntegrity.ts
  - frontend/src/shared/utils/csvExportIntegrity.test.ts
  - backend/src/main/java/com/pipeline/report/module/query/web/WorkspaceQueryController.java
  - backend/src/main/java/com/pipeline/report/module/query/application/WorkspaceQueryService.java
  - backend/src/main/java/com/pipeline/report/module/query/infra/WorkspaceQueryProjection.java
  - backend/src/main/java/com/pipeline/report/shared/jdbc/JsonCodec.java
  - backend/src/main/java/com/pipeline/report/kernel/guard/WriteGuardService.java
  - backend/src/main/java/com/pipeline/report/kernel/period/PeriodResolver.java
  - backend/src/main/java/com/pipeline/report/module/task/web/TaskController.java
  - frontend/src/domains/task/views/BindingSettingView.vue
  - backend/src/test/java/com/pipeline/report/SingleOrgDetailFilterTest.java
  - backend/src/test/java/com/pipeline/report/MultiOrgBlockViewAndExportTest.java
  - backend/src/test/java/com/pipeline/report/DetailManualAddControlTest.java
  - backend/src/test/java/com/pipeline/report/CalcAndValidateSeamTest.java
  - backend/src/test/java/com/pipeline/report/Cr006DataIntegrityTest.java
  - backend/src/test/java/com/pipeline/report/Cr006ScopeArchivalTest.java
  - backend/src/test/java/com/pipeline/report/WriteGuardHttpSeamTest.java
  - backend/src/test/java/com/pipeline/report/Cr010PeriodResolverTest.java
  - backend/src/test/java/com/pipeline/report/Cr010PeriodSplitTest.java
  - backend/src/test/java/com/pipeline/report/VirtualDrilldownRowOrderTest.java
  - backend/src/test/java/com/pipeline/report/Cr012EntityCatalogTest.java
  - backend/src/test/java/com/pipeline/report/Cr013QueryModeTest.java
  - backend/src/main/java/com/pipeline/report/module/template/application/EntityCatalogSyncService.java
  - backend/src/main/resources/entity-catalogs.json
  - backend/src/test/java/com/pipeline/report/Cr016CatalogDataDrivenFillTest.java
  - backend/src/main/java/com/pipeline/report/module/fill/facade/FillInstanceFacade.java
  - backend/src/main/java/com/pipeline/report/module/fill/facade/FillDataFacade.java
  - backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java
  - backend/src/main/java/com/pipeline/report/module/fill/infra/MaterialInstanceRepository.java
  - backend/src/test/java/com/pipeline/report/ConcurrencyLockOrderG2Test.java
  - backend/src/test/java/com/pipeline/report/Cr026UnitDisplayAndExportImportTest.java
rules: [AT09, AT29, AT30, AT31, AT32, AT37, AT39, AT65, AT67, AT68, AT70, AT71, AT72, AT73, AT80, AT84, AT85, AT87, AT89, AT90, AT91, C11, F01, F02, F03, F04, F05, F06, F08, F10, F11, F12, F13, S09, AT96, AT97, AT99, AT103, AT104, AT106, AT109, AT110, AT111]
---

# 填报工作台

`WorkspaceQueryController#listMaterials` 提供编制列表，`WorkspaceQueryController#getAllBlocks` 提供整表预览，`MaterialFillController#saveBlock` 保存单块，`MaterialFillController#saveMultiOrgBlock` 按涉改单位复核并保存，`MaterialFillController#setBusinessState` 变更整表业务声明。

## 入口与规则

- 在 `/materials/:relUnitGid` 打开主单位资料。单选块切换整个实例，多选块按块保存查看单位，首次进入全选可管辖实例。
- `MaterialWorkspaceView.vue#onWorkspaceOrgMultiChange` 先处理未保存修改。仅本级恢复单单位数据，单选下级跳转该实例，多选按页加载合并行。
- 多选按 AT73 可协同修改已有行、删除已有明细，禁止新增。按主单位状态和来源行权限判断可写性。整表办理始终使用标题所示主单位。数据块顺序由绑定决定，工作台仅提供切换入口。

## 数据编制虚拟穿透行（CR-011 / AT75）

- 上级单位不在某份资料编报范围内、且下级已有实例时，`WorkspaceQueryService#listMaterials` 生成 `virtualDrilldown` 行；该行不创建上级实例，`relUnitGid` 复用下级实例，仅用于穿透查看。
- 虚拟行按 `costMonitorId` 并入普通实例行排序：`insertByCostMonitorId` 将其插入首个表号更大的行之前；表号数字前缀按数值比较，无数字前缀按字典序比较。普通行相对顺序不变；多单位视图不生成虚拟行。
- `DataCompileView.vue` 按后端返回顺序渲染，不做二次排序；虚拟行不可勾选、不参与提报/冻结，操作仅“穿透查看”。

## 写用例与事务边界（T12）

- `MaterialFillController` 承接原路径的单块、多单位、业务声明、冻结、解冻与复制汇总审阅。旧服务写方法转调对应的应用用例，查询和重开编排暂留原处。
- `SaveBlockUseCase` 读取 `TemplateFacade` 快照，`CellConstraintValidator` 校验补丁的类型、精度和范围。暂存允许不完整数据，完整行才检查必填。`RowChangePlannerUnitTest` 覆盖空值与零、覆盖权限、同值回写和行修订。
- `SaveMultiOrgUseCase` 一次传齐涉改单位。`FillInstanceLockCoordinator#withLockedInstances` 合并目标和直接依赖上级，按实例号升序加锁再复核，子表改数、上级待更新和审计同事务提交。`InstanceStateUseCase` 管理整表声明、冻结和复制审阅。
- `FillDataFacade` 由 `ApplyGeneratedBlockChanges` 实现，生成数据来源由服务端指定。复制按同任务、同单位、同资料及同模板校验，兼容换版须加入调用方的绑定事务，按稳定字段键迁移值、状态和溯源。实体动态表、主键和业务列由目录核准。任务级复制与换版只允许在调用方的事务内执行，分别校验版本复制准备状态和绑定换版准备状态。
- `FillFacadeSeamTest` 验证读写、整批冲突回滚、冻结、复制、迁移回滚及越权拒止。`ConcurrencyLockOrderG2Test` 验证并发审批、冻结和父子联锁。

## API 与测试

- `WorkspaceQueryController#getMaterial` 返回主单位、同资料可选实例和模板定义。
- `WorkspaceQueryController#getAllBlocks` 返回整张资料全部数据块及业务数据预览。
- `WorkspaceQueryController#getMultiOrgData` 接收单位、块、期间、筛选及分页参数。`WorkspaceQueryService#loadMultiOrgFilteredRows`校验管辖范围，用字段的 EQ、LIKE、RANGE 策略过滤各单位行后再分页。
- MultiOrgBlockViewAndExportTest 与 WorkspaceQueryProjectionSeamTest 验证跨单位分页、来源、只读零 DML 及越权拒绝。

## 明细显式查询（F04 / AT91）

- 与[查询资料](query-material.md)一致，筛选栏默认展示前 4 个字段，收起时提示隐藏字段中已填写的数量。切换数据块后恢复折叠状态。表格最大高度随视口调整，计算值最低为 320px。
- `BlockToolbar.vue` 通过表单提交统一处理查询按钮和输入框回车。输入草稿与 `appliedFilters` 不同时提示“（条件已修改，点击查询生效）”。翻页、调整每页条数、切换查看范围及按条件导出沿用已生效条件。全量导出忽略用户筛选。
- `detailFilterState.ts#resolveFilterAction` 对查询（含空条件）及重置生效条件调用未保存守卫，取消保留原状。确认后重查第 1 页。没有生效条件时重置只清输入框，不影响编辑、页码和网络请求。
- `GET /api/v1/materials/{relUnitGid}` 可传 JSON 对象字符串 `filtersJson`。`WorkspaceQueryService#loadWorkspacePage` 忽略 null 和全空白项，DTL_JSON 与 ENTITY 明细有条件时加载当期全量、复用 AT87 过滤后分页。无有效条件或非明细保留原读取路径。命中提示与分页取 `data.total`，选项卡取独立的主单位 `blockRowCounts`。
- `useMaterialWorkspace.ts#reloadAfterWrite` 在实际保存、协同保存、取数提交（含异步）、计算、回导成功后清空两组条件并重读主单位详情与所选范围首页。未改保存保留条件和页码。`jumpToIssue` 找不到当前行时先确认，清除筛选并按未筛选总数检索。
- 回归见 `SingleOrgDetailFilterTest`、`detailFilterState.test.ts` 和 `useWorkspaceExport.test.ts`。

## 数据块选项卡（F01 / AT71）

- 主卡片表格上方由 `BlockTabsBar.vue` 按绑定顺序展示线条型选项卡，单块也可见。顶部保留期间选择、整表校验、导出、状态及审批。块工具栏集中单位选择、筛选、保存、计算、取数、汇总、本块文件及行操作（不再重复展示块名与左侧行数标签，多单位/分页总条数由底部分页条与筛选命中提示展示）。
- `blockTabMeta.ts#buildBlockTabs` 读取主单位行数（查询块省略）、不完整和待更新状态，当前块有草稿时显示橙点。按块统计整表校验问题，有阻断标红，仅警告标黄。无块标识的问题只进整表摘要，切换期间清除旧校验结果。
- `createBlockTabGuard` 在 `before-leave` 内拦截忙碌和重复点击，草稿确认后复核请求代次，再由 `loadDetail` 恢复单位选择并更新工作台上下文。高亮只跟随详情的 `activeBlockKey`。外部回写也会触发钩子，目标已是当前块时须优先放行，否则会拦截校验定位。回归见 `blockTabMeta.test.ts`。

关闭手动新增时，手动保存只允许更新或删除当前实例、本块、本期的已有记录，含新增行的整批请求被拒绝。JSON 和 ENTITY 均执行此检查；取数、汇总、计算及允许的 Excel 导入沿用各自的写入规则。DetailManualAddControlTest 覆盖两种存储。

## 人工覆写失效联动与并发安全（C11 / AT09）

- 维度表保存时，`RowChangePlanner#invalidateStaleManualOverrides` 与 `RowChangePlanner#crossRowInvalidations` 监测规范值发生变化的输入字段，按同行链式传递依赖与跨行合计依赖自动清除受影响公式目标格过期的 `MANUAL_OVERRIDE` 状态（兼容 `FIELD_REF`/`BIN_OP`/`FUNC`/`EXPR_TEXT` 与 `AGG_RANGE`），使后续重算覆盖过期人工值；改无关字段保持覆盖值不变。
- `WorkspaceQueryController` 对查询与填报分页参数执行上限保护（查询 `pageSize <= 500`、填报与多单位查看 `pageSize <= 10000`），并禁用对外 `includeAllRows`。单单位与多单位的明细读取及普通导出共用 `DetailFilter`，IN 条件支持逗号分隔的多个值。导出分批校验总数、进度及实例修订。
- `FillInstanceLockCoordinator#recordAggregationBlockState` 要求目标已持锁且通过写入复核，合并当期汇总完整性、缺失单位与执行号，清除当期待更新标志，不额外递增修订。
- `FillInstanceLockCoordinator#mergeBlockStatesWithoutRevBump` 只接受已通过写入复核的持锁实例。计算可合并块血缘，校验可合并校验状态和问题数，`validatedDataRev` 取持锁实例的当前修订。保留最新的完整性、待更新标记及末年兼容键，元数据写入不递增 `DATA_REV`。
- `BLOCK_STATE_JSON` 更新（含下级改数标记 `dependencyStale`）前统一使用 `SELECT ... FOR UPDATE` 行锁防并发覆盖；`FillInstanceLockCoordinator#bumpRevisionAndMergeBlockState` 升级修订前先加锁重读，避免请求开始时的快照覆盖汇总写入的 `completeness`。
- “待更新”只对仍启用跨单位汇总的块展示（CR-015）：详情 `effectiveBlockStates` 与编制列表 `hasDependencyStale` 按块 `unitAggregation.enabled` / 预置表标记过滤，未启用汇总块的历史标记不下发；库内标记不清理，页面刷新即不再显示，重新启用并汇总后由汇总动作清除。
- 明细/实体行（`DTL_JSON`、`ENTITY`）的删除与存在性判定统一按 `REL_UNIT_GID + BLOCK_KEY + PERIOD_KEY + RECORD_KEY` 限定本期（F04），跨期间主键不得删除或覆盖本期数据。
- 公式人工覆盖权限（C11）仅在本次确实新产生或改写 `MANUAL_OVERRIDE` 值时校验 `OVERRIDE_FORMULA`；原样回传历史覆盖状态不再要求普通填报人具备该菜单。
- 冻结/解冻与已办结重开（A12 / AT66 / G01）在 `requireReadable` 之后追加 `WriteGuardService#requireTaskAndBindingActive`，任务归档、范围锁定或换版迁移中的资料不得变更状态。
- 多单位协同编辑同样受冻结与审批节点只读约束（A07/F05）：`WorkspaceQueryService` 按来源实例调用写入守卫，返回 `sourceWritable`。网格按行控制编辑、粘贴和删除，主单位只读时其他可写单位仍可修改，提交时逐一复核涉改单位。

## 上级代填下级开关（AT80）

- 在「报送数据设置」按“任务 + 目录资料”绑定配置开关 `allowProxyFill`（默认允许）。关闭后仅禁止上级对下级实例的**数据填写类**写入：手工保存、Excel 导入、接口取数、无业务声明、复核沿用复制汇总；提报、撤回、单表冻结/重开、公式重算、汇总到本级均放行。
- 服务端统一拦截：`WriteGuardService#requireWritable` 新增 `guardProxyFill` 维度，仅数据填写类入口传 `true`；在任务/绑定有效性校验之后判定，命中 `!allowProxyFill && 目标单位 ≠ 操作人本单位` 抛 `PROXY_FILL_FORBIDDEN`。绑定缺失时 `ALLOW_PROXY_FILL` 视为允许，与绑定列表读取口径一致。
- 前端 `MaterialWorkspaceView` 在下级且被禁时置灰数据填写类按钮并提示，保留汇总与公式计算；多单位协同模式（同时查看本单位与下级）下通过 `ReportGrid.vue#canEditRow` 行级判定，下级单位行只读、本单位行仍可编辑。切换开关不递增 `BINDING_REV`，换版沿用原值。
- 易错点：Excel 多单位覆盖更新回导的逐单位守卫失败时，禁代填（`PROXY_FILL_FORBIDDEN`）不能用“数据已被修改”措辞包装，否则会把权限拦截误报成修订冲突。

## 无相关业务与写入互斥（CR-006 4.4）

- `setBusinessState` 只拦"已有数据却声明无业务"；反方向由 `SaveBlockUseCase#saveBlockData` 在落库收口统一拦截：`NO_BUSINESS` 且本次含非空值或明细块提交任意非空 `rows`（含 `[{"values": {}}]`）时抛 `FORBIDDEN`，覆盖人工保存、取数、计算、汇总与 Excel 回导；非空状态下亦拒绝插入全部业务字段为空的纯空明细行（`VALIDATION_ERROR`）。
- 零行保存、计算结果无变化（计算仅在确有变更时才调用保存）与只读查询放行；前端 `MaterialWorkspaceView.vue` 用 `noBusinessDeclared` 置灰输入区、保存、取数、计算、汇总与导入入口，仅作 UX。
- 易错点：拦截不能只放在人工保存入口，否则其余四条写入路径仍会造出"状态无业务、实际有数"的矛盾数据。

## 单元格写保护与空行兜底（CR-006 4.5 / 4.15）

- `RowChangePlanner#protect` 增加 `manualSave` 参数：`DIMENSION`、`DTL_JSON`、`ENTITY` 三分支统一调用；人工保存时忽略客户端回传的 `CALCULATED`/`CALC`/`FETCHED`/`AGGREGATED` 状态，只读或固定文本格被改非空且偏离默认值抛 `READONLY_CELL`，命中 `collectCalcTargets`（`*:fieldCode` 或具体记录）且未配置 `allowManualOverride`/`formulaOverridable` 时抛 `FORBIDDEN`，`ITEM_CODE`/`ITEM_NAME` 角色列豁免。
- 公式目标格是否允许人工覆盖以模板单元格配置为准，客户端回传 `MANUAL_OVERRIDE` 不能绕过 `allowManualOverride`；放行时仍需 `OVERRIDE_FORMULA` 菜单并强制写入 `MANUAL_OVERRIDE` 状态。
- 值是否变化按规范文本比较（数值统一 canonical 字符串）：实体块旧值取自物理列（`BigDecimal` 等），与前端回传的 JSON 数值/字符串类型不同也不得误判为篡改。
- 取数、计算、汇总、Excel 回导走 `saveGeneratedBlockData`（`manualSave=false`），继续按系统状态放行，不受该保护影响。
- `loadBlockRows` 为每行加显式 `saved` 标记，区分模板合成行与已落库行；`saveBlockData` 维度分支在既有行不存在且值全空时跳过写入，不递增 `DATA_REV`、不写审计。
- `RowChangePlanner#mergeValueStates` 统一 `DIMENSION`、`DTL_JSON`、`ENTITY` 三分支状态合并，并将 `VALUE_STATE_JSON` 持久化到 `OOS_PC_RPT_DTL_DATA` 与实体物理表（新增与更新均写库）：仅在值语义变化或显式 `forceState` 时覆写系统状态；仅旧值非空且被清空时写 `CLEARED`，原无该键提交空串不写 `CLEARED` 也不往 `DATA_JSON` 写 `null` 键。
- `normalizeRowValues` 与 `validateRowConstraints` 的 `BOOLEAN` 列统一按 `tryParseBooleanFlag`（兼容 `Boolean`、`1`/`0`、`true`/`false`、`是`/`否`）严格解析，非法文本保留原串并统一收集返回 400 `VALIDATION_ERROR`，禁止静默转 `false`（见 `DetailBlockControlAndSingleExportTest`）。

## 移除编报单位（CR-006 4.7）

- 移除只把 `OOS_PC_RPT_MATERIAL_SCOPE.IS_ACTIVE` 置 0，实例与数据留存；读取侧改为经 `OOS_PC_RPT_TASK_BINDING`（实例表无 `BINDING_GID`）关联 `MATERIAL_SCOPE` 并只取 `IS_ACTIVE=1`，被移除单位不再出现在编制列表。
- `BindingUseCase#updateMaterialScopesInternal` 在停用前做移除前置校验：被移除单位任一实例当前轮次不在 `DRAFT`/`COMPLETED` 时整次拒绝，提示"请先撤回或退回该单位资料后再移出编报范围"，避免审批中的资料轮次卡死。
- 重新加入范围会复位 `IS_ACTIVE=1` 并递增 `SCOPE_REV`，历史数据原样回归；`Cr006ScopeArchivalTest` 覆盖移除不可见、审批中拒绝、重新加入可写三条路径。

## 监审任务周期类型与按周期分份（CR-010）

- 工作台顶部新增期间下拉：整期资料一项「整期（末年）」，分份资料列任务各年、默认末个周期；切换沿用未保存确认。
- 保存/读取/取数/计算/校验/汇总/导出/回导一律带当前期间；期间由 `PeriodResolver` 按任务周期类型 + 起止年 + `IS_COM_ANN` 解析（整期=末个周期，分份=各年）。非 `YEAR` 周期类型、非法期间直接报错；旧 `TASK_PERIOD` 入参仅按末年别名兼容读取，不再写入新数据。
- 无业务声明维持整表单值：任一块、任一期有数据即有业务。
- 块状态 `completeness`/`fillStatus`/`dependencyStale`/`validatedDataRev` 按 `块@期间` 存，末年同时镜像旧扁平键供兼容读取；`bumpRevisionAndMergeBlockState` 与 `markDependentParentsStale` 均按块×期间写入，避免 2023 保存覆盖末年状态。

## 实体明细字段物理化（CR-012 / AT85）

- 实体块字段编码即实体表物理列名，`storagePath` 与编码一致；不再出现 `COL_*` 与“序号”字段。T1 未出现的目录列由模板导入追加到末尾并默认隐藏。
- `EntityDataRepository#convertEntityColumnValue` 布尔按“1 是 / 0 否”落库：字符型物理列写 `'1'/'0'`，数值型写 `1/0`，入参兼容 `true/false`、`1/0`、`是/否`；读取按物理值原样返回，前端 `formatCellDisplay` 统一显示为“是/否”。
- 保存时仍以 `OOS_PC_RPT_BOUND_FIELD.STORAGE_PATH` 对应物理列；目录外列由发布前校验拦截，运行期保留 `SCHEMA_MISMATCH` 兜底。

## 查询筛选语义（CR-013 / AT87）

- `DetailFilter#matchesFilters` 处理网格与导出的筛选。`IN` 按中英文逗号拆分多个候选值，`LIKE` 按忽略大小写的包含匹配，`RANGE` 按 `字段_min`/`字段_max` 数值区间，其余（`EQ` 及历史值）按全等匹配。
- 旧 `FUZZY` 字段经 V15 归一为 `LIKE` 后，填报页筛选从全等变为包含；`EXACT`/`PERIOD` 归一为 `EQ`。
- 易错点：填报页过滤暂不支持 `IN`（查询报表支持），设计器仍提供该选项时按全等处理。

## 实体表数据驱动与目录禁用（CR-016 / AT89）

- `EntityDataRepository#resolveEntityTable` 不再使用 `ALLOWED_ENTITY_TABLES`：按 `resourceGid` 读目录 `IMPLEMENTATION_REF`，校验表名格式、`INFORMATION_SCHEMA` 存在性与 `IS_ENABLED=1`；历史 8001～8003 与 `businessType` 回退得到的表仍须有启用的目录。`#resolveEntityPk` 从目录 `CONTRACT_JSON.pk` 读取。
- 换版删除整块或实体列变更由 `ApplyGeneratedBlockChanges` 在采用时清值/迁移并留审计；填报页不保留无模板块的孤儿数据，新增块按空行展示（CR-018）。
- `#hasAnyBusinessData` 遍历全部 `ENTITY_CATALOG`（忽略 `IS_ENABLED`）统计实体行，新增目录表无需改代码；`ApplyGeneratedBlockChanges#hasMaterialData` 与 `DataVersionUseCase#copyDataVersion` 共用同一声明来源。
- 目录被禁用后保存/填报直接报 `ENTITY_CATALOG_DISABLED`，不会静默回退到旧表；目录声明的列不在物理表时仍由保存期 `SCHEMA_MISMATCH` 兜底。
- 易错点：目录表名来自配置文件，所有动态 SQL 拼接前必须过 `^OOS_PC_[A-Z0-9_]+$` 校验；数据完整性扫描不能只看启用目录，否则历史数据会漏检。

## 调整凭证（AT90）

沿用目录驱动读写。目录 8004 的 `OOS_PC_AUDIT_ADJ_CERTS` 由 DBA 单独交付，字段及风险见[设计器](template-designer.md)。`Cr017AdjustVoucherEntityTest` 核对目录和类型同步、模板及行保存读取。

## 验收定位

预置资产名称、分区行、未使用位置及零值见 F11～13、AT29～32。实体字段长度精度及编报单位和业务单位的区别见 AT37、39。

## 读取范围与穿透导出（AT106、AT111）

详情、同资料单位选择器和多单位行读取均须过滤已移出范围的单位。明确请求无权读取的单位时整次拒绝，先核验读取范围再计算 `sourceWritable`。普通导出与页面受同一穿透父单位约束。回归见 `Cr026UnitDisplayAndExportImportTest`。

## 变更历史

- [CR-026 报表单位展示、联合分页及导入导出优化](../../changes/CR-026-报表单位展示、联合分页及导入导出优化.md)　已开发自测完成，待独立验收。维度单选（前后端强制），明细按 `BlockDisplayPolicy` 区分 ENTITY/DTL_JSON 填报单位列缺省值与跨页序号，虚拟穿透 `drilldown=1` 全程只读（单单位切换保留穿透参数），未保存业务草稿统一拦截导出与回导（`workspaceGuards.ts`）。

- [CR-025 单单位明细服务端过滤与查询按钮](../../changes/CR-025-单单位明细服务端过滤与查询按钮.md)　单、多单位共用显式查询与未保存拦截，写后清空条件并刷新，校验定位可跳出筛选。

- [CR-024 工作台数据块选项卡切换](../../changes/CR-024-工作台数据块选项卡切换.md)　按块显示主单位行数和状态，切换时保护未保存草稿。

- [CR-022 模板动态导出与空表声明](../../changes/CR-022-模板动态导出与空表声明.md)　空报须先声明无相关业务，部分块为空不影响其他数据随整表办理。

- [CR-018 验收整改第一批：取数空集、计算空值、汇总重算与换版迁移](../../changes/CR-018-验收整改第一批数据正确性修复.md)：换版删除整块/实体列变更清值迁移，填报页不保留孤儿块数据
- [CR-017 调整凭证接入](../../changes/CR-017-调整凭证实体明细接入.md)

- [CR-016 实体明细目录配置化同步与数据驱动接入](../../changes/CR-016-实体目录配置化同步.md)：实体表/主键改由目录驱动，禁用目录明确报错，业务数据探测遍历全部目录

- [CR-015 未启用跨单位汇总的块不再显示“待更新”](../../changes/CR-015-未启用汇总的块不显示待更新.md)：详情与列表按块汇总能力过滤遗留标记

- [CR-013 查询匹配方式词表统一](../../changes/CR-013-查询匹配方式词表统一.md)：LIKE/EQ 语义明确，历史 FUZZY/EXACT/PERIOD 归一

- [CR-012 实体明细字段物理化、一次性重建与导出序号列](../../changes/CR-012-实体明细字段物理化与导出序号列.md)：实体块字段改用物理列，布尔按 1 是 0 否

- [CR-011 数据编制虚拟穿透行按表号并入正常排序](../../changes/CR-011-virtual-drilldown-row-order.md)：虚拟行不再固定追加在列表末尾

- [CR-010 监审任务周期类型与按周期分份](../../changes/CR-010-监审任务周期类型与按周期分份.md)：期间下拉、按期间保存/校验/导出、块状态按期间、无业务整表口径

- [CR-006 全量走查确认项与组织、审批口径收口](../../changes/CR-006-full-review-fixes.md)：无业务写入互斥、明细/实体单元格写保护、维度空行兜底、移除编报单位软归档

- [CR-005 任务绑定级“是否允许上级代填下级”开关](../../changes/CR-005-allow-proxy-fill.md)

- [CR-003 明细块三态 Excel 导入策略与隐藏主键覆盖更新](../../changes/CR-003-detail-update-only-import.md)

- [CR-002 明细块新增与导入控制、工作台分块操作](../../changes/CR-002-detail-add-import-control.md)

- [CR-001 按块选择单位与移除页签移动](../../changes/CR-001-block-multi-org-ux.md)

<!-- Wave 0 门禁基线同步：关联共享入口（MaterialController / MaterialWorkspaceView / BindingSettingView / TemplateDesignerDialog）经 P0-01/P0-02 修复及 TS noImplicitReturns 校准，本域业务规则无变更。 -->

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 T13 同步：MaterialController 审批端点与 MaterialFillService#reopenCompleted 已迁回 module.approval，FillInstanceFacade 对齐 ApprovalInstancePort 过渡端口，本域填报规则无变更。 -->

<!-- Wave 4 T23 同步：前端工作台与数据编制垂直迁入 domains/fill/（MaterialWorkspaceView 主壳 ≤ 300 行 + 受控 ReportGrid 切换 + WorkspaceKey 防串页 + useBlockDraft 补丁/冲突保留 + useWorkspaceExport G1 跨期校验 + useFetchExecution 异步进度 + 6 弹窗 1 抽屉 v-if 按需挂载 + DataCompileView 分份批取期间选择器），路由直接加载域内页面。 -->
