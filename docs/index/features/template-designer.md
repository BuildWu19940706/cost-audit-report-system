---
id: template-designer
title: 模板设计器
files:
  - backend/src/main/java/com/pipeline/report/engine/grid/QueryContract.java
  - frontend/src/domains/template/api.ts
  - frontend/src/domains/template/components/BasicMetaPane.vue
  - frontend/src/domains/template/components/BlockNavSidebar.vue
  - frontend/src/domains/template/components/CellOverrideGridPane.vue
  - frontend/src/domains/template/components/DimensionItemPane.vue
  - frontend/src/domains/template/components/FetchPlanPane.vue
  - frontend/src/domains/template/components/FieldSchemaPane.vue
  - frontend/src/domains/template/components/FormulaRulePane.vue
  - frontend/src/domains/template/components/HeaderTreePreviewPane.vue
  - frontend/src/domains/template/components/PublishCheckDrawer.vue
  - frontend/src/domains/template/components/ResourceCatalog.vue
  - frontend/src/domains/template/components/TemplateDesignerDialog.vue
  - frontend/src/domains/template/components/ValidationRulePane.vue
  - frontend/src/domains/template/components/pane.css
  - frontend/src/domains/template/composables/draft.ts
  - frontend/src/domains/template/composables/useDesignerEnums.ts
  - frontend/src/domains/template/composables/usePane.ts
  - frontend/src/domains/template/composables/useTemplateDesigner.test.ts
  - frontend/src/domains/template/composables/useTemplateDesigner.ts
  - frontend/src/domains/template/index.ts
  - frontend/src/domains/template/types.ts
  - frontend/src/domains/template/views/TemplateCenterView.vue
  - frontend/src/shared/report-grid/blockDisplayPolicy.ts
  - backend/src/main/java/com/pipeline/report/engine/grid/BlockDisplayPolicy.java
  - backend/src/test/java/com/pipeline/report/engine/grid/BlockDisplayPolicyTest.java
  - backend/src/main/java/com/pipeline/report/engine/grid/HeaderAssembler.java
  - backend/src/test/java/com/pipeline/report/engine/grid/HeaderAssemblerTest.java
  - backend/src/main/java/com/pipeline/report/engine/grid/CellPolicyEvaluator.java
  - backend/src/test/java/com/pipeline/report/engine/grid/CellPolicyEvaluatorTest.java
  - backend/src/main/java/com/pipeline/report/module/template/facade/TemplateFacade.java
  - backend/src/main/java/com/pipeline/report/module/template/facade/TemplateDefinition.java
  - backend/src/main/java/com/pipeline/report/module/template/facade/EntityCatalogMeta.java
  - backend/src/main/java/com/pipeline/report/module/template/domain/ValidationIssue.java
  - backend/src/main/java/com/pipeline/report/module/template/domain/DefinitionCanonicalizer.java
  - backend/src/main/java/com/pipeline/report/module/template/domain/TemplateCheckContext.java
  - backend/src/main/java/com/pipeline/report/module/template/domain/BlockStructureValidator.java
  - backend/src/main/java/com/pipeline/report/module/template/domain/RuleAstAndDagValidator.java
  - backend/src/main/java/com/pipeline/report/module/template/domain/FetchPlanValidator.java
  - backend/src/main/java/com/pipeline/report/module/template/domain/EntityBindingValidator.java
  - backend/src/main/java/com/pipeline/report/module/template/domain/TemplateCheckEngine.java
  - backend/src/main/java/com/pipeline/report/module/template/infra/TemplateRepository.java
  - backend/src/main/java/com/pipeline/report/module/template/infra/TemplateVersionRepository.java
  - backend/src/main/java/com/pipeline/report/module/template/infra/TemplateDefinitionRepository.java
  - backend/src/main/java/com/pipeline/report/module/template/infra/CustomTypeRepository.java
  - backend/src/main/java/com/pipeline/report/module/template/infra/CatalogResourceRepository.java
  - backend/src/main/java/com/pipeline/report/module/template/application/TemplateCatalogService.java
  - backend/src/main/java/com/pipeline/report/module/template/application/TemplateDraftService.java
  - backend/src/main/java/com/pipeline/report/module/template/application/EntityCatalogSyncService.java
  - backend/src/main/java/com/pipeline/report/module/template/web/TemplateCatalogController.java
  - backend/src/main/java/com/pipeline/report/module/template/web/TemplateVersionController.java
  - backend/src/main/java/com/pipeline/report/module/template/web/EntityCatalogController.java
  - backend/src/main/java/com/pipeline/report/module/template/web/dto/CreateTemplateRequest.java
  - backend/src/main/java/com/pipeline/report/module/template/web/dto/CreateCustomTypeRequest.java
  - backend/src/main/java/com/pipeline/report/module/template/web/dto/SaveDraftRequest.java
  - backend/src/test/java/com/pipeline/report/TemplateValidateAndPublishSeamTest.java
  - backend/src/test/java/com/pipeline/report/DetailManualAddControlTest.java
  - backend/src/test/java/com/pipeline/report/TemplateValidateSeamTest.java
  - backend/src/test/java/com/pipeline/report/Cr006TemplateGovernanceTest.java
  - backend/src/test/java/com/pipeline/report/Cr008TemplateDeleteTest.java
  - backend/src/main/java/com/pipeline/report/module/ops/application/OfflineTemplateRebuildService.java
  - backend/src/main/java/com/pipeline/report/module/ops/web/OpsTemplateRebuildController.java
  - backend/src/test/java/com/pipeline/report/TemplateBundleAndCatalogSeamTest.java
  - backend/src/main/resources/entity-catalogs.json
  - backend/src/test/java/com/pipeline/report/Cr012EntityCatalogTest.java
  - backend/src/test/java/com/pipeline/report/Cr012RebuildTest.java
  - backend/src/test/java/com/pipeline/report/Cr012RebuildRollbackTest.java
  - backend/src/test/java/com/pipeline/report/Cr013QueryModeTest.java
  - backend/src/test/java/com/pipeline/report/Cr014CalcRuleDedupTest.java
  - backend/src/test/java/com/pipeline/report/Cr016EntityCatalogSyncTest.java
  - backend/src/test/resources/entity-catalogs/sync-fixture.json
  - backend/src/test/java/com/pipeline/report/Cr017AdjustVoucherEntityTest.java
  - database/ddl/V16__audit_adj_certs_entity_table.sql
  - backend/src/main/resources/db/h2/V16__audit_adj_certs_entity_table.sql
rules: [AT08, AT21, AT23, AT25, AT26, AT28, AT34, AT35, AT36, AT41, AT42, AT43, AT60, AT68, AT70, AT72, AT82, AT84, AT85, AT86, AT87, AT88, AT89, AT90, M03, M04, M05, M06, M07, M08, M09, M10, M11, M12, M13, M14, M15, M16, M20, M21, M22, M23, M24, M25, M26, M27, M28, M29, M31, M32, M33, M34, M35, R54, R55, R56, R57, R58, R65, AT96, AT97, AT98, AT99, AT104]
---

# 模板设计器

`TemplateCatalogController#list`、`TemplateCatalogController#count`、`TemplateCatalogController#create` 管理模板库，`TemplateCatalogController#deleteTemplate` 处理删除，`TemplateCatalogController#listTypes`、`TemplateCatalogController#createType`、`TemplateCatalogController#deleteType` 管理报表类型；`TemplateVersionController#saveDraft`、`TemplateVersionController#check` 负责草稿保存与纯内存校验。跨模块统一经 `TemplateFacade` 消费不可变快照 `TemplateDefinition` 与 `EntityCatalogMeta`。CR-012 一次性重建入口已迁入 `@Profile("ops")` 的 `OpsTemplateRebuildController#rebuildEntityTemplates`（在线环境零注册返回 404），默认仅预演，实际重建需额外授权。实体目录启动结果见 `EntityCatalogController#syncStatus`。旧 `TemplateService` 保留薄门面委托转发。

## 配置入口

路由直接加载 `domains/template/views/` 下的页面。`TemplateDesignerDialog.vue` 组织十个子面板，查询和存储由基础配置面板按块类型展示。面板通过 `usePane` 编辑独立副本并提交新快照，`useTemplateDesigner` 统一管理修订号和离开拦截。遇到 `REV_CONFLICT` 保留本地内容及原修订号。预览使用共享 `ReportGrid`，样例编辑不会写入草稿。

旧表头入口委托给 `engine.grid.HeaderAssembler#assemble`，按完整祖先路径合并连续列。`CellPolicyEvaluator#evaluate` 提供字段及单元格覆盖判定，区分只读默认值回传与公式人工覆盖，权限检查仍由调用方负责。T09 尚未切换填报服务。

在模板设计器的“填报页单位控制与查询操作配置”中，逐块设置 `queryConfig.allowMultiOrgSelect`。开启后，填报页默认选中可管辖的本级及下级实例；选中多家按 AT73 校验协同编辑权限，选中一家按实例权限编辑。详见[填报工作台](fill-workspace.md)。

明细块可独立配置“允许手动新增明细行”和“允许 Excel 导入”。新块和历史模板中缺失或为 null 的开关均按开启处理。关闭手动新增后仍可编辑、删除已有行。

## 发布前依赖校验与权限

- `TemplateDraftService#checkDraft`（经 `TemplateCheckEngine` 与 4 个纯内存分项校验器：`BlockStructureValidator`、`RuleAstAndDagValidator`、`FetchPlanValidator`、`EntityBindingValidator`）与 `TemplateCatalogService#getPublishOverview` 要求具备 `TEMPLATE_DESIGN` 或 `TEMPLATE_PUBLISH` 菜单权限；`RuleAstAndDagValidator` 直接复用 `engine.formula.FormulaExpressionEngine` 与 `RuleDependencyGraph`，彻底切断 `template -> calc` 跨模块依赖。
- 规则依赖图校验中，目标节点 `tNode` 与来源节点 `extractRuleDeps` 均将 `itemKey` 为 `"CURRENT"` 或空白统一归一化为通配符 `"*"`，确保同块与跨块自引用/环路（AT08）检出一致。
- 单条计算规则同样进入自环检测（`CalculationOrder#topoOrderRulesInBlock`），目标字段作为自身来源时报 `CIRCULAR_DEPENDENCY`，不再因规则数量少被跳过。
- `TemplateDraftService#createDraftFromPublished` 校验草稿起点版本属于本模板且状态为 `PUBLISHED`（M18 / AT24），阻止跨模板定义灌入当前模板。
- 表 4-3 / 表 4-9 预置结构补齐方法 `TemplateCatalogService#ensureTable49PresetStructure` 已从 `ApplicationReadyEvent` 自动启动链路剥离（P2-01），仅作为显式幂等修复方法保留。

## 启动补数据与配置包导入（CR-006）

- `TemplateCatalogService#ensureDynamicHeaderPreset` 的预置补数据只作用于 `VERSION_STATE='DRAFT'`，写库前逐块复查版本状态，已发布版本的 `DIM_ITEM`、`BLOCK_CONFIG_JSON` 与 `DEFINITION_HASH` 一律不动（版本不可变）；且已从 `ApplicationReadyEvent` 启动链路剥离为显式幂等修复方法（P2-01）。
- `TemplateBundleService#importConfigBundleToDraft` / `BundlePlanner#sortTemplatesByDependency` 导入前按包内 `sourceTmplCode` 依赖做拓扑排序，被引用模板优先导入，与包内先后顺序无关；包内成环抛 `CIRCULAR_DEPENDENCY`。
- 解析不到的 `sourceTmplCode` 记 `MISSING_DEPENDENCY` 并只阻塞该模板（`action=BLOCKED_MISSING_DEPENDENCY`），其余模板照常导入，不回滚整包；模板中心将该动作显示为「依赖缺失已阻塞」。
- 易错点：预览模式没有真实 gid，判断依赖是否可达要看 `satisfiedTmplCodes`（目标环境已有或本包已成功处理的编码），不能只查 `tmplGidByCode`。

## 复制与发布（CR-006）

- 任务模块通过 `TemplateFacade` 获取最新发布版本和不可变定义。绑定列表由 `TemplateRepository#bindingSummaries` 批量读取模板、版本和块摘要。

- `TemplateCatalogService#createTemplate` 复制分支前置校验来源作用域（公共只能从公共复制，任务专用可从公共或同任务复制），并扫描来源版本的 `EXTERNAL_TEMPLATE` 引用，缺失/未发布抛 `MISSING_EXT_TMPL`，不等发布时才报。
- `TemplatePublishService#publishDraft` 撞并发时先按 `TMPL_GID + reqId` 重查已发布记录：请求哈希一致返回同一版本，未命中才抛 `REV_CONFLICT`。该幂等依赖 `V11__align_unique_indexes.sql` 在 h2 上把 `(TMPL_GID, PUBLISH_REQUEST_ID)`、`(OWNER_TASK_GID, TMPL_CODE)` 升级为唯一索引。

## 模板删除与报表类型兜底（CR-008）

- 模板库列表的「删除」仅对未被引用的模板可用：`TemplateCatalogService#listTemplates` 返回 `boundTaskCount`、`fetchProfileRefCount`、`externalRefCount` 与 `deletable`，任一引用计数大于 0 时 `deletable=false`，前端按钮置灰并以 title 提示原因。
- `TemplateCatalogService#deleteTemplate`（`DELETE /api/v1/templates/{tmplGid}`）在删除前重新校验三类引用：任务资料绑定（`TASK_BINDING` → 版本）、取数方案路由（`FETCH_PROFILE_ITEM.TMPL_GID`）、其他模板规则的 `EXTERNAL_TEMPLATE` 外部来源；命中抛 `TMPL_REFERENCED` 并提示具体引用方（资料名、方案名（块键）、引用模板/规则），最多列 3 项后以数量概括。
- 未被引用时按版本级联删除 `FETCH_PLAN`、`RULE`、`DIM_ITEM`、`DIM_FIELD`、`DTL_FIELD`、`BOUND_FIELD`、`TMPL_BLOCK`（`TemplateDefinitionRepository#deleteVersionContent`，与草稿重写共用），再删版本与模板主档，并清理 `publishedBlocks` 版本缓存，写审计日志 `TEMPLATE_DELETE`。
- 易错点：`EXTERNAL_TEMPLATE` 引用可能只在草稿版本中（未发布），引用扫描不能只查 `LATEST_VERSION_GID`；`sourceTmplGid` 需按数值比较，禁止用字符串 `contains` 匹配（`123` 会误命中 `1234`）；`TemplateDefinitionRepository#findExternalTemplateRefs` 按「模板 + 规则键」去重，草稿与已发布版本的同一规则副本只计一条。
- `CustomTypeRepository#ensureBuiltinTypes` 在 `listCustomTypes` 前按 `TYPE_CODE` 幂等补录 6 个内置报表类型（逐码判缺失，内置总数相同但缺某码时同样补齐），修复历史库未执行 V5 种子导致「报表类型」下拉「无数据」；前端 `TemplateCenterView.vue#loadReportTypes` 在空数组或接口异常时回退内置类型列表（含实体类型 `resourceGid` 8001～8003，与 V5 种子一致），并在打开新建弹窗时刷新。

## 取数规则配置与引用保护（CR-009）

- 每个数据块可配置多条取数规则（`fetchPlans`）：规则编码/名称、唯一取数接口、写入策略、空集策略、匹配主键、字段映射、附加参数；**不再提供「候选切换接口」**，接口由规则自带，取数方案只选规则。
- 「返回字段映射」的接口来源字段**只允许从该接口契约的 `returnFields` 中选择**（契约来自 `OOS_PC_RPT_RESOURCE.CONTRACT_JSON`，由数据库迁移维护，界面只读）。契约缺失或 `returnFields` 为空时下拉降级为可手填，并红字提示“该接口未登记契约，无法校验”。
- 映射区标题常驻显示契约字段数、未映射字段数与失效映射数；「按同名补全」只补 `sourceField === targetField`（大小写敏感，含 `itemCode` 等固定列）且尚未引用的行，重复点击幂等，不覆盖已配置的换算倍数。
- 编辑中切换取数接口不清空既有映射，只按新契约重新判定并提示失效条数；失效行提供「按目标字段同名修复」与「移除失效行」。
- 落库前（保存草稿、预检、发布触发的自动保存）扫描整份模板全部数据块的映射，汇总提示“N 条来源字段为空或不在契约内”，取消则中止落库。判定只覆盖填了目标字段的行；后端 `FetchPreviewUseCase#applyMappings` 对取不到的来源键写入 `null` 而非报错，因此该确认是唯一的前端防线。
- 空集策略与写入策略组合：`CLEAR_FIELDS_WRITE + CLEAR_SCOPE` 仍可保存，设计器提示"规格 §8.1 遇成功空集保留原数据"，运行时按 KEEP 执行（CR-018）；不要在保存期拦截该组合。
- 规则列表提供「默认」单选：同块有规则时必须有且仅有一条默认规则（`FETCH_PLAN.IS_DEFAULT`），未显式指定时保存自动取第一条；编码为空、同块编码重复或存在多条默认直接拒绝（`VALIDATION_ERROR` / `DUPLICATE_KEY`）。
- `TemplateDraftService#ensureReferencedRuleKeysKept`：保存草稿前比对旧规则编码，被取数方案引用的 `(模板, 块, 规则编码)` 消失（改名或删除均表现为旧编码消失）→ `FETCH_PLAN_REFERENCED` 并列出引用方案，需先在取数方案中改选规则。
- `TemplatePublishService#verifyAndSnapshotRoutedFetchPlans`（复用 `FetchPlanValidator#validateRoutedPlans`）：发布前校验方案引用的数据块与规则在待发布版本存在并生成路由签名快照，缺失 → `FETCH_PLAN_MISSING` 硬阻断，锁后路由漂移 → `REV_CONFLICT` 拒止，避免"最新已发布版取不到数"。

## 来源变量期间选项（CR-010）

- 来源变量新增可选 `sourcePeriod`（`CURRENT`/`LAST`/`FIRST`/`OFFSET:n`/`ALL`），界面提供上年 `OFFSET:-1`；`ALL` 仅 `SUM`/`COUNT` 并在悬停提示存量类字段双计风险。
- 服务端约束：相对周期与全周期仅允许整期资料引用分份来源，违者 `VALIDATION_ERROR`。

## 实体目录物理化与一次性重建（CR-012 / AT85）

- 三个实体目录（8001 会计主体、8002 特殊资产、8003 特殊凭证）改为“业务列并集”：来源 T1 的 S04、S09～S16、S26、S27，表4-13（S29）废弃；目录编码统一为大写物理列名，类型/长度/精度以物理列为准，`defaultVisible` 仅原 7 个核心列（8001 保留 `COST_RELA`）。
- `TemplateDefinitionRepository#loadEntityCatalogFields` 读取契约中的 `defaultVisible/defaultExportable`；`T1BlockMapper#buildEntityFieldsFromT1` 按 T1 顺序生成实体块字段，T1 未出现的目录列追加末尾并隐藏；`#normalizeEntityFields` 在保存时强制“编码∈目录、类型/storagePath 以目录为准”，只允许改显示名、显示/导出、顺序与查询条件；`#checkEntityBlockFields` 在发布前阻断未知编码、类型/路径不一致与缺列（`ENTITY_FIELD_UNKNOWN` / `ENTITY_TYPE_MISMATCH` / `ENTITY_STORAGE_MISMATCH` / `ENTITY_COLUMNS_MISSING`）。
- `OfflineTemplateRebuildService#dryRun/execute`（`@Profile("ops")` 离线维护端点 `POST /api/v1/templates/rebuild-entity-templates?dryRun=`）：白名单 11 张重建、S29 只删；守卫为实例当前轮次 DRAFT、维度/JSON/实体三表 0 行、无外部规则与取数方案引用、数据版本未冻结；执行前写 JSON 备份到 `report.rebuild-backup-dir`，单事务删除→重导 T1（仅重建的 11 张重新创建，其余 24 张跳过，最终仍 35 张）→按快照恢复 11 张资料绑定；守卫失败整体中止；严禁物理删除 `OOS_PC_RPT_CHANGE_LOG` 与 `OOS_PC_RPT_APPROVAL_ACTION`（仅追加 `TEMPLATE_REBUILD` 审计记录）。
- 易错点：目录只覆盖业务列并集，物理表其余列不可填报；实体字段布尔按“1 是 / 0 否”落库（字符列存 `'1'/'0'`），旧目录的 `COL_*` 与“序号”不得再出现。

## 查询匹配方式词表统一（CR-013 / AT87）

- 字段「查询条件 / 匹配方式」只保留 `EQ` 精确、`LIKE` 模糊（包含）、`RANGE` 区间、`IN` 多值；关闭查询后可存 `NONE`。
- `TemplateDefinitionRepository#normalizeQueryMode` 在 T1 导入（普通块与实体块）与草稿保存落库时统一映射：`FUZZY→LIKE`、`EXACT/PERIOD→EQ`、非法值→`EQ`；V15 把既有三张字段表的历史值一次性归一。
- 易错点：旧 T1 里的 `FUZZY` 曾按精确相等执行；归一后行为变为包含匹配，属已确认的行为变化。

## 计算规则查重与执行顺序（CR-014 / AT88）

- `TemplateDraftService#checkDraft` 对同一数据块内的 `CALC` 规则按 `blockKey:itemKey:fieldKey` 判重，`itemKey` 空白或 `CURRENT` 归一为 `*`；命中报 `DUP_CALC_TARGET`（BLOCKING），问题项带 `ruleKey`/`ruleName` 供前端定位。
- 同块同字段同时存在 `itemKey='*'` 的 `CALC` 与指定项目 `CALC` 时，另报 `CALC_SCOPE_OVERLAP`（WARNING），不区分 `aggPhase`，不阻断发布：汇总阶段会把整列 `RECALCULATE` 目标排除求和，阶段差异不能隔离两者。该告警只对非 `QUERY` 块生效，`QUERY` 规则不参与计算。
- `VALIDATE` 不做重复校验，`CALC` 与 `VALIDATE` 同格也不报；重复的校验规则只会让整表校验结果出现重复问题。
- 规则列表顺序即执行顺序（`SORT_NO`），同目标后置规则覆盖前置规则。规则表提供执行序号与「上移/下移」（只读版本按钮禁用），规则目录上方提示覆盖方向；`FormulaRulePane.vue#saveRuleForm` 写入前本地提示同目标、范围重叠与 `ruleKey` 重复（比较前去首尾空格），但不阻断编辑。
- `TemplateDraftService#saveDraft` 落库前按块检查非空 `ruleKey` 重复，命中抛 `DUPLICATE_KEY`，避免唯一索引冲突落成 `INTERNAL_ERROR`。
- 易错点：判重只看目标，不看公式是否相同；重叠告警不得按 `aggPhase` 分组；`CALC_SCOPE_OVERLAP` 必须登记进 `checkCodesByTab.rules` 并填 `ruleKey`，否则弹窗分组与定位会落空。

## 报表信息配置：导出序号列（CR-012 / AT86）

- `BasicMetaPane.vue` 的「报表信息与操作配置」页签对明细块提供 `reportInfo.exportOptions.showRowNo`（默认关闭），文案注明仅正式展示版与合并导出生效。

## 实体目录配置化同步（CR-016 / AT89）

- 权威来源为 `backend/src/main/resources/entity-catalogs.json`（`report.entity-catalog-path` 可覆盖外部文件）。`EntityCatalogSyncService#run` 在容器启动完成后执行 `#sync`，按 `RESOURCE_CODE` 原地 upsert `OOS_PC_RPT_RESOURCE`（`RESOURCE_VERSION` 固定 `1.0`）与 `OOS_PC_RPT_CUSTOM_TYPE`；`CONTENT_HASH` 为规范化 JSON 的 SHA-256，`LS_MODIFIER='catalog-sync'`，内容未变化不写库。
- 文件即全集：未被文件声明且无模板/报表类型引用的目录置 `IS_ENABLED=0`；仍被引用则保留启用并在状态接口列入 `retained`。结构错误与物理表/列/主键缺失整条跳过，目录行与类型行一起不落库；类型族、长度、精度、`dictCode` 不一致只告警。
- `GET /api/v1/entity-catalogs/sync-status`（`EntityCatalogController#syncStatus`）返回最近同步时间、filePath、每条目录 `APPLIED/SKIPPED` 与 reason/warnings、`retained`（含引用方 `TMPL_CODE@V版本`）、`disabled` 与 `missingInFile/extraInFile`；结果仅在内存，另写 `ENTITY_CATALOG_SYNC` 审计日志。
- `TemplateCatalogService#findEntityCatalogByGid` 是启用判定唯一入口：`loadEntityCatalogFields` 与 `EntityDataRepository#resolveEntityTable` 都经它判断 `IS_ENABLED`，禁用目录新建/保存直接报 `ENTITY_CATALOG_DISABLED`。
- 易错点：`columns[].deprecated=true` 的列保留但强制 `defaultVisible=false`；文件删列若仍被 `OOS_PC_RPT_BOUND_FIELD` 引用只告警并保留，引用清零后才真正删除；同一 `resourceCode` 的 `resourceGid` 被改动时该条永久 `SKIPPED`，不得静默改主键。

## 调整凭证实体明细接入（CR-017 / AT90）

- 第 4 个实体目录 `8004`（`ENTITY_AUDIT_ADJUST_VOUCHER`，中文名“调整凭证表”）绑定 `OOS_PC_AUDIT_ADJ_CERTS`，由 `entity-catalogs.json` 声明 81 个业务列；启动同步同时落库目录行与 `ENT_ADJ_VOUCHER` 报表类型行。
- 物理表按业务方 89 个字段原样建表，并补齐 `REL_UNIT_GID`/`BLOCK_KEY`/`RECORD_KEY`/`PERIOD_KEY`/`ROW_REV`/`VALUE_STATE_JSON`/`LINEAGE_JSON`，唯一键为期间 + 记录键。GaussDB 交付脚本在 `database/ddl/`，H2 等价脚本为 `V16`（登记为 h2 例外）。
- 默认可见 10 列为凭证编号、凭证日期、摘要、科目编码/名称、借方金额、贷方金额、调整类型、调整后金额、调整原因；后续只改 JSON 的 `defaultVisible` 即可调整。81 个业务列 `name` 已按权威表结构快照回填，且 `V18__fix_adj_certs_comments.sql` 幂等补正 `OOS_PC_AUDIT_ADJ_CERTS` 全部 89 列注释（见 `Cr017AdjustVoucherEntityTest#adjustVoucher81ColumnsHaveRealChineseNamesAndDdlComments`）。
- 实体块保存草稿（`TemplateDefinitionRepository#saveBlockFields`）保留目录物理列约束的同时透传用户配置的 `formulaOverridable`，支持实体块公式列人工覆盖。
- 易错点：全新 GaussDB 环境未先执行 `database/ddl/V16__audit_adj_certs_entity_table.sql` 时，8004 会以 `SKIPPED（物理表不存在）` 出现，目录与类型行都不会写入，属预期护栏。

## 验收定位

表头与年度核对 AT25、26、28、41，字段及项目身份核对 AT23、34～36、42～43。涉及预置字典、显示精度或固定年度时，连同 R54～58、65 检查草稿、发布与历史读取。

## CR-026 走查回归

历史查询草稿可以开启分页，开启后锁定。查询档位上限 500，超限的可编辑草稿归一化后标记待保存，已发布版本仅兼容显示。单位参数和筛选能力在发布与执行时共用 `QueryContract`。

## 变更历史

- [CR-026 报表单位展示、联合分页及导入导出优化](../../changes/CR-026-报表单位展示、联合分页及导入导出优化.md)　已开发自测完成，待独立验收。维度块强制单选、明细区分 `showReportingOrgColumn` 缺省值、序号列更名为「是否显示序号列」、字段列更名为「整表是否导出」、移除 `exportAll`、新增 `CTX_ORGS` 与联合查询发布校验。

- [CR-022 模板动态导出与空表声明](../../changes/CR-022-模板动态导出与空表声明.md)　标题、单位、说明及字段配置用于动态导出，设计人员无需维护底板或单元格坐标。

- [CR-018 验收整改第一批：取数空集、计算空值、汇总重算与换版迁移](../../changes/CR-018-验收整改第一批数据正确性修复.md)：取数规则空集组合提示，运行期按规格保留原数据
- [CR-017 调整凭证实体明细接入](../../changes/CR-017-调整凭证实体明细接入.md)：新增 8004 目录与 `OOS_PC_AUDIT_ADJ_CERTS` 建表脚本

- [CR-016 实体明细目录配置化同步与数据驱动接入](../../changes/CR-016-实体目录配置化同步.md)：目录改由配置文件驱动、同步状态接口、废弃列与删列两阶段、实体表读取数据驱动

- [CR-014 计算规则查重与规则执行顺序显式化](../../changes/CR-014-计算规则查重与规则执行顺序显式化.md)：CALC 同目标阻断、范围重叠警告、规则序号与上移/下移、ruleKey 重复前置拦截

- [CR-013 查询匹配方式词表统一](../../changes/CR-013-查询匹配方式词表统一.md)：FUZZY→LIKE、EXACT/PERIOD→EQ，导入/保存/V15 三处一致

- [CR-012 实体明细字段物理化、一次性重建与导出序号列](../../changes/CR-012-实体明细字段物理化与导出序号列.md)：目录改为业务列并集、实体字段物理化、一次性重建入口、导出序号开关

- [CR-010 监审任务周期类型与按周期分份](../../changes/CR-010-监审任务周期类型与按周期分份.md)：来源变量期间选项与全周期 SUM/COUNT 提示

- [CR-009 取数方案改为按取数规则路由](../../changes/CR-009-fetch-rule-routing.md)：删除候选切换接口、默认规则单选、被引用规则改名删除拦截与发布预检
- [CR-008 模板删除与报表类型可选兜底](../../changes/CR-008-template-delete-and-type-fallback.md)：未被引用的模板可删除、引用校验、内置报表类型自愈
- [CR-006 全量走查确认项与组织、审批口径收口](../../changes/CR-006-full-review-fixes.md)：补数据限定草稿、配置包依赖闭环、复制前置校验、发布幂等、未声明公式变量阻断

- [CR-003 明细块三态 Excel 导入策略与隐藏主键覆盖更新](../../changes/CR-003-detail-update-only-import.md)

- [CR-002 明细块新增与导入控制、工作台分块操作](../../changes/CR-002-detail-add-import-control.md)

- [CR-001 明确单位多选的生效范围与默认值](../../changes/CR-001-block-multi-org-ux.md)

<!-- Wave 0 门禁基线同步：关联共享入口（MaterialController / MaterialWorkspaceView / BindingSettingView / TemplateDesignerDialog）经 P0-01/P0-02 修复及 TS noImplicitReturns 校准，本域业务规则无变更。 -->

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 模板核心拆解同步（T10）：已完成 TemplateRepository 主表升序加锁与 TemplateDefinitionRepository 路由查询 PROFILE_GID 确定排序收口。 -->

<!-- Wave 2 模板域收官同步（T11）：实体目录同步已迁至 application/EntityCatalogSyncService + infra/CatalogResourceRepository + web/EntityCatalogController，更新命中已有行时回读真实 RESOURCE_GID 绑定类型，OOS_PC_RPT_CUSTOM_TYPE 统一收口经 CustomTypeRepository，TemplateFacade 暴露 OOS_PC_RPT_RESOURCE 只读查询，module.template 表归属豁免清零。 -->

<!-- Wave 2 T14 同步：只读查询入口迁入 module.query（WorkspaceQueryService / WorkspaceQueryController），关联测试仅切换读入口调用，本域业务规则无变更。 -->
