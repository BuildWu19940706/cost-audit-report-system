---
id: fetch
title: 接口取数与多版本取数方案路由
files:
  - frontend/src/domains/fetch/utils/fetchMapping.ts
  - frontend/src/domains/fetch/api.ts
  - frontend/src/domains/fetch/index.ts
  - frontend/src/domains/fetch/profile.test.ts
  - frontend/src/domains/fetch/types.ts
  - frontend/src/domains/fetch/utils/fetchMapping.test.ts
  - frontend/src/domains/fetch/views/FetchProfileView.vue
  - backend/src/main/java/com/pipeline/report/module/fetch/web/FetchExecutionController.java
  - backend/src/main/java/com/pipeline/report/module/fetch/web/FetchProfileController.java
  - backend/src/main/java/com/pipeline/report/module/fetch/facade/FetchProfileFacade.java
  - backend/src/main/java/com/pipeline/report/module/fetch/infra/FetchProfileRepository.java
  - backend/src/main/java/com/pipeline/report/module/fetch/infra/FetchExecutionReadRepository.java
  - backend/src/main/java/com/pipeline/report/module/fetch/application/FetchProfileUseCase.java
  - backend/src/main/java/com/pipeline/report/module/fetch/application/FetchPreviewUseCase.java
  - backend/src/main/java/com/pipeline/report/module/fetch/application/FetchCommitUseCase.java
  - backend/src/main/java/com/pipeline/report/module/fetch/application/BatchFetchUseCase.java
  - frontend/src/domains/fill/views/MaterialWorkspaceView.vue
  - backend/src/main/java/com/pipeline/report/kernel/period/PeriodResolver.java
  - backend/src/test/java/com/pipeline/report/Cr006DataIntegrityTest.java
  - backend/src/test/java/com/pipeline/report/FetchExecutionSeamTest.java
  - backend/src/test/java/com/pipeline/report/FetchContractInventoryTest.java
  - backend/src/test/java/com/pipeline/report/FetchBatchAndThresholdG3Test.java
  - backend/src/main/resources/db/h2/V17__register_basic_indicators_audit_contract.sql
  - backend/src/main/resources/db/gaussdb/V17__register_basic_indicators_audit_contract.sql
  - database/gaussdb/V17__register_basic_indicators_audit_contract.sql
  - backend/src/test/java/com/pipeline/report/IdempotencyAuthG3Test.java
rules: [AT10, AT48, AT49, AT50, AT51, AT52, AT53, AT54, AT57, AT58, AT59, AT79, AT83, AT84, DQ01, DQ02, DQ03, DQ04, R61, R62, R63, T01, T02, T03, T04, T05, T06, T08, T09, AT100, AT101, AT102]
---

# 接口取数与按规则的取数方案路由

T25 前端迁移。取数方案管理和映射校验已迁入取数域，模板设计器直接复用 `domains/fetch/utils/fetchMapping.ts`。

`FetchExecutionController#commitFetch` 按预检执行号提交，`FetchExecutionController#batchFetch` 按实例执行批量取数。明细直接提交的异步分支见[作业与审计](job-audit.md)。

T14 同步说明　取数预览、提交及批量取数已迁入独立控制器 `FetchExecutionController`（URL 保持 `/api/v1/materials/...` 与 `/api/v1/executions/...` 不变）；`FetchExecutionService` 改用 `kernel.period.PeriodResolver`、`TemplateFacade`、`FillDataFacade` 与 `kernel.audit.AuditLogService`，彻底切断 `fetch ↔ task` 循环依赖。

## 职责
管理预置接口取数执行（拉取→暂存→预检→原子提交）以及两层解耦的取数方案路由（模板数据块的取数规则绑定唯一接口并声明默认规则 → 取数方案按 `TMPL_GID + BLOCK_KEY` 指定规则 → 数据版本绑定并在运行时锁定规则；未绑定方案时按块默认规则执行）。

## 入口
- 前端路由：`/fetch-profiles` → `FetchProfileView.vue`
- 工作台取数：`MaterialWorkspaceView.vue#openFetchDialog`、`runFetchPreview`

## API
| HTTP | 路径 | 处理方法 |
|---|---|---|
| GET | `/api/v1/fetch-profiles` | `FetchProfileController#listProfiles` |
| GET | `/api/v1/fetch-profiles/template-blocks` | `FetchProfileController#listTemplateBlockCandidates` |
| GET | `/api/v1/fetch-profiles/{profileGid}` | `FetchProfileController#getProfile` |
| POST | `/api/v1/fetch-profiles` | `FetchProfileController#createProfile` |
| PUT | `/api/v1/fetch-profiles/{profileGid}` | `FetchProfileController#updateProfile` |
| DELETE | `/api/v1/fetch-profiles/{profileGid}` | `FetchProfileController#deleteProfile` |
| POST | `/api/v1/materials/{relUnitGid}/fetch/preview` | `FetchExecutionController#previewFetch` |
| POST | `/api/v1/executions/{execGid}/commit` | `FetchExecutionController#commitFetch` |
| POST | `/api/v1/materials/batch-fetch` | `FetchExecutionController#batchFetch` |

## 后端核心符号

- `FetchProfileUseCase#rebindBlockers` 返回换版目标缺失的块或取数规则，供预检与采用复核共用。版本绑定和复制在写入前核验取数方案。
- `FetchPreviewUseCase` 在分页拉取外部数据前挂起调用方事务，并断言没有活动事务。暂存写入仍使用短事务。
- `FetchProfileUseCase#resolveLockedRoute`：按 `(dataVersionGid, tmplGid, blockKey)` 解析强制锁定的取数规则编码与附加参数（接口由规则联查，不再随路由保存）。
- `FetchProfileUseCase#listTemplateBlockCandidates`：返回模板生效版本（已发布优先、无发布取最新草稿）下**全部数据块**及该块 `rules`（`planKey`/名称/接口/策略/`isDefault`）；未配置规则的块以 `routable=false`、`planCount=0` 返回，若规则只在草稿版本则带 `draftPlanCount`/`draftVersionNo`，前端置灰并提示"需先发布"。禁止静默过滤，否则新建取数方案下拉只剩"无数据"且无原因提示。
- `FetchProfileUseCase#replaceProfileItems`：路由项只接收 `planKey` 并校验其在生效版本存在；保存后校验已绑定该方案的数据版本下资料采用版本均含对应规则（`FETCH_PROFILE_INCOMPATIBLE`）。
- `FetchPreviewUseCase#previewFetch`：规则解析优先级为"方案锁定规则 > 调用方显式规则 > 块默认规则"；锁定态传其他规则抛 `FORBIDDEN`，锁定规则不在当前版本抛 `NOT_FOUND` 且不回退；接口只取规则 `RESOURCE_GID`，`resourceCode` 入参仅记录到预检上下文。
- `FetchPreviewUseCase#previewFetch` 的 `periodMode=ROW_PERIOD` 必须由调用方显式传入期间，缺失直接 `VALIDATION_ERROR`，禁止回退到硬编码期间写错分区。
- 取数提交写入的 `valueStates=FETCHED` 仅在值实际变化时生效：同值取数保留原 `MANUAL`/`MANUAL_OVERRIDE` 状态且不递增 `DATA_REV`，避免误动作废取数资格（A10 / T07）。
- 字段映射的来源键取自规则 `MAPPINGS_JSON.sourceField`，按 `Map.get` 精确匹配（大小写敏感）；取不到即写 `null`，后端不做缺失告警。配置界面以 `OOS_PC_RPT_RESOURCE.CONTRACT_JSON.returnFields` 为唯一候选来源，契约未登记时退回手填并提示无法校验。

## 数据表
- `OOS_PC_RPT_FETCH_PROFILE`、`OOS_PC_RPT_FETCH_PROFILE_ITEM`（`PROFILE_GID`、`TMPL_GID`、`BLOCK_KEY`、`PLAN_KEY`）、`OOS_PC_RPT_FETCH_PLAN.IS_DEFAULT`、`OOS_PC_RPT_VERSION_EXT.FETCH_PROFILE_GID`

## 预置接口契约（V17）

- `8201 IF_MID_BASIC_INDICATORS`（申报口径）与 `8205 IF_MID_BASIC_INDICATORS_AUDIT`（审定口径）契约同构：`mode=DIMENSION`、`params=["compCode","year"]`、`returnFields=["itemCode","itemName","val2023","val2024","val2025","remark"]`、`supportsPaging=true`；审定口径仅返回表1-1 ROW_8～ROW_74 的审定数，演示环境由 Mock 按申报口径放大生成。
- 接口必须先登记 `OOS_PC_RPT_RESOURCE`（`RESOURCE_KIND='FETCH_API'`、`IS_ENABLED=1`）：取数规则按 `resourceGid` 选取并解析接口，契约 `returnFields` 是配置界面映射来源字段的唯一候选；查询块若以同一 `resourceCode` 绑定查询接口，发布前 `validResourceCodes` 校验同样拦截未登记接口。
- 契约由迁移维护（[V17 h2](../../../backend/src/main/resources/db/h2/V17__register_basic_indicators_audit_contract.sql)、[V17 gaussdb](../../../backend/src/main/resources/db/gaussdb/V17__register_basic_indicators_audit_contract.sql)、[DBA 交付镜像](../../../database/gaussdb/V17__register_basic_indicators_audit_contract.sql)）；脚本先按编码判重插入，再按编码补齐契约，可重复执行。

## 主键规范化与清理动作边界（CR-006）

- `FetchPreviewUseCase#normalizeKeyPart` 为两侧主键共用：`Number`/`BigDecimal` 转 canonical 字符串（`1001.0` → `1001`），字符串只做 `trim` 不解析数值（保护 `01001` 前导零编码），因此 `01001` 与 `1001` 仍视为不同主键。
- `applyMappings` 与 `DELETE` 的 `before` 快照对全部数值来源及 `NUMBER` 目标列统一经 `DecimalUtils.toCanonicalString` 规范化输出，消除 `BigDecimal` 尾随零（`100.00`）与浮点精度漂移。
- 取数暂存校验和改为逐行确定串哈希聚合：预览时存每行 `PAYLOAD_JSON` 原串与 `PAYLOAD_HASH = sha256(rawJson)`，整体 `STAGE_HASH = sha256({periodKey, payloadHashes})`；`commitFetch` 先逐行验 `PAYLOAD_HASH` 再验整体 `STAGE_HASH`，随后用 `JsonCodec#parseMapExact`（`USE_BIG_DECIMAL_FOR_FLOATS`）精确反序列化并直接从已校验载荷读取 `op`/`recordKey`，兼顾防篡改与 >15 位金额零精度损失。
- `CLEAR_FIELDS_WRITE` 只对 `loadBlockRows` 标记 `saved=true` 的已落库行产生 `CLEAR_FIELDS`；模板合成行（未落库）不参与清理计数，避免造出空记录。
- **成功空集与写入策略联合判定（CR-018 / T09 / R63）**：`CLEAR_FIELDS_WRITE` 遇成功空集一律保留原数据（规格 §8.1），即使方案同时选择了 `CLEAR_SCOPE` 也归一为 KEEP，不产生 `DELETE`/`CLEAR_FIELDS`，预检上下文 `emptyPolicyApplied` 返回实际策略；其余写入策略的 `CLEAR_SCOPE` 才删除目标期间明细。维度块继续拒绝 `CLEAR_DATA_WRITE`、`SYNC_KEYS` 与 `CLEAR_SCOPE`，空集不得删除维度项目。
- 易错点：空集分支必须同时看 `writeStrategy`，只判断 `emptyPolicy` 会把“清空结果字段后写入”的保留语义误实现为删除；前端设计器在两者同时选择时会给出规格提示，但保存不拦截。

## 测试
- `FetchProfileRoutingTest#versionBoundFetchProfileLocksPlanKeyAndBlocksManualRuleSwitch`（锁定规则、未绑定默认与显式覆盖）
- `FetchProfileRoutingTest#referencedRuleCannotBeRenamedOrDeleted`（`FETCH_PLAN_REFERENCED`）
- `FetchProfileRoutingTest#publishBlocksWhenRoutedRuleMissingInTargetVersion`（`FETCH_PLAN_MISSING`）
- `FetchProfileRoutingTest#bindingBlocksWhenMaterialVersionLacksRoutedRule`（`FETCH_PROFILE_INCOMPATIBLE`）
- `FetchProfileRoutingTest#saveDraftEnforcesRuleKeyUniquenessAndSingleDefault`
- `FetchExecutionSeamTest#bigDecimalTrailingZerosHighPrecisionAndEntityClearScopeCommitWithoutCorruption` / `stageRejectsModifiedPayloadAndRecomputedRowHash`（`BigDecimal` 尾随零、20 位大数无损、实体 `CLEAR_SCOPE` 删行与单行/整体哈希反篡改）
- `FetchExecutionSeamTest#successEmptyResultMatrixKeepsClearFieldsWriteScopeAndDeletesOnlyDetailRows`（4 写入策略 × 3 空集策略矩阵，断言行数、金额与人工备注）
- `FetchExecutionSeamTest#dimensionBlockRejectsDeleteStrategiesAndKeepsItemsOnEmptySuccessResult`（维度块拒绝删除策略并保留项目值）
- `Cr006DataIntegrityTest`（数值/前导零主键、`CLEAR_FIELDS` 跳过合成行）
- `FetchContractInventoryTest#auditCaliberBasicIndicatorsIsRegisteredAsFetchApiWithContract`（审定口径接口已登记、契约为维度块字段、Mock 返回字段一致）
- `FetchContractInventoryTest#everyEnabledFetchApiContractMatchesMockAdapterReturnFields`（全部启用 `FETCH_API` 契约 `returnFields` 非空，且 Mock 声明字段与返回行均对齐契约）

## 期间参数为准（CR-010）

- `periodMode` 停用：`FetchExecutionService` 不再读取该配置，目标期间一律按 `PeriodResolver` 校验资料合法集合；旧方案中的值被忽略，模板保存不再写回。
- 服务端注入 `periodKey`/`periodYear`，方案 `PARAMS_JSON` 的键或值可用 `{{periodKey}}`/`{{periodYear}}` 占位符接接口参数。
- 维度块预览确认写入；明细块 `directCommit=true` 时由 `FetchExecutionController` 直接原子提交，超过 5000 行经 `AsyncTaskDispatcher` 创建 `ASYNC_JOB` 异步提交。
- `EXECUTION` 写入 `PERIOD_KEY`，`STAGE_HASH`/`REQUEST_HASH` 纳入期间，同一请求内容跨期不共用幂等结果。

## 验收定位

接口规则与空集分支见 R61～63。按 DQ01～04、AT10、57 验证同名记录、组合键、来源空值以及清理范围，避免跨版本或跨期。

## 变更历史

- [CR-026 报表单位展示、联合分页及导入导出优化](../../changes/CR-026-报表单位展示、联合分页及导入导出优化.md)　已开发自测完成，待独立验收。查询走 V20 新增资源 `8206 IF_MID_TRUST_REVENUE_QUERY`（`QUERY_API`）多编码联合分页，保持既有填报取数资源 `8202 IF_MID_TRUST_REVENUE`（`FETCH_API`）零改动。
- 2026-12-12 缺陷修复：`IF_MID_BASIC_INDICATORS_AUDIT`（中台-基本情况财务指标接口，审定口径）此前只在 `MockExternalFetchAdapter#buildMockRows` 增加了分支，未在 `OOS_PC_RPT_RESOURCE` 登记资源与 `CONTRACT_JSON`，导致配置界面无法选取该接口、映射来源字段无候选、运行时只能依赖适配器硬编码字段。V17 迁移补登记 `8205` 契约（与 `8201` 同构，只补数据不改表结构），并新增 `FetchContractInventoryTest` 防止同类"只有 Mock 分支、没有契约"的接口再次进入基线。
- 2026-12-12 取数规则「返回字段映射」的来源字段改为契约下拉（`CONTRACT_JSON.returnFields`），契约缺失降级手填；新增按同名补全、失效映射修复/移除与落库前汇总确认，降低来源键填错后静默写空值的风险。纯前端，未改后端口径。
- [CR-018 验收整改第一批：取数空集、计算空值、汇总重算与换版迁移](../../changes/CR-018-验收整改第一批数据正确性修复.md)：成功空集按写入策略联合判定，`CLEAR_FIELDS_WRITE + CLEAR_SCOPE` 保留原数据
- [CR-010 监审任务周期类型与按周期分份](../../changes/CR-010-监审任务周期类型与按周期分份.md)：periodMode 停用、期间注入与占位符、明细直存

- [CR-009 取数方案改为按取数规则路由](../../changes/CR-009-fetch-rule-routing.md)：删除候选切换接口、路由改绑规则、默认规则、接口列删除与三层引用保护
- 2026-12-11 缺陷修复：取数方案候选块列表不再静默过滤未配置取数规则的块，返回 `routable`/`planCount`/`draftPlanCount` 并由前端置灰提示，修复"新建取数方案时模板与数据块下拉显示无数据"。
- [CR-006 全量走查确认项与组织、审批口径收口](../../changes/CR-006-full-review-fixes.md)：取数主键规范化、`CLEAR_FIELDS` 跳过未落库行

- [CR-004](../../changes/CR-004-agg-rule-drilldown-fetch-profile.md)：新增取数方案路由与版本级强制锁定接口（CR-009 已改为按规则路由）

<!-- Wave 0 门禁基线同步：关联共享入口（MaterialController / MaterialWorkspaceView / BindingSettingView / TemplateDesignerDialog）经 P0-01/P0-02 修复及 TS noImplicitReturns 校准，本域业务规则无变更。 -->

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 T13 同步：关联共享入口 MaterialController 已迁出 7 个审批端点至 ApprovalController，本域业务规则无变更。 -->

<!-- Wave 2 T14 同步：已将取数路由拆至 FetchExecutionController，FetchExecutionService 改用 kernel.period.PeriodResolver / TemplateFacade / FillDataFacade 切断最后 1 条模块环并移除重复 import。 -->

<!-- Wave 3 T17 同步：module.fetch 完成深层拆解（FetchProfileFacade / FetchProfileRepository / FetchExecutionReadRepository / FetchProfileUseCase / FetchPreviewUseCase / FetchCommitUseCase / BatchFetchUseCase / web/FetchProfileController），全量执行台账读写收口至 ExecutionLedgerService，打通 AsyncTaskDispatcher 5000 行异步阈值与 FETCH_COMMIT 孤儿对账，修复批量取数分份 periodKey 透传并清零 fetch 域 table_ownership 与 ARCH-04 豁免；原 FetchExecutionService / FetchProfileService 瘦身为零 SQL @Deprecated 薄委托桥接；新增 FetchBatchAndThresholdG3Test 覆盖 G3 与 ARCH-08。 -->
