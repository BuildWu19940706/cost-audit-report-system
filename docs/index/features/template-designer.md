---
id: template-designer
title: 模板设计器
files:
  - frontend/src/views/template/TemplateCenterView.vue
  - frontend/src/views/template/TemplateDesignerDialog.vue
  - backend/src/main/java/com/pipeline/report/module/template/TemplateService.java
  - backend/src/main/java/com/pipeline/report/module/template/TemplateController.java
  - backend/src/test/java/com/pipeline/report/DetailManualAddControlTest.java
  - backend/src/test/java/com/pipeline/report/TemplateValidateSeamTest.java
  - backend/src/test/java/com/pipeline/report/Cr006TemplateGovernanceTest.java
  - backend/src/test/java/com/pipeline/report/Cr008TemplateDeleteTest.java
rules: [M03, M16, M33, AT08, AT68, AT70, AT72, AT82, AT84]
---

# 模板设计器

## 配置入口

在模板设计器的“填报页单位控制与查询操作配置”中，逐块设置 `queryConfig.allowMultiOrgSelect`。开启后，填报页默认选中可管辖的本级及下级实例；选中多家只读合并，选中一家按实例权限编辑。详见[填报工作台](fill-workspace.md)。

明细块可独立配置“允许手动新增明细行”和“允许 Excel 导入”。新块和历史模板中缺失或为 null 的开关均按开启处理。关闭手动新增后仍可编辑、删除已有行。

## 发布前依赖校验与权限

- `TemplateService#checkDraft` 与 `getPublishOverview` 要求具备 `TEMPLATE_DESIGN` 或 `TEMPLATE_PUBLISH` 菜单权限。
- 规则依赖图校验中，目标节点 `tNode` 与来源节点 `extractRuleDeps` 均将 `itemKey` 为 `"CURRENT"` 或空白统一归一化为通配符 `"*"`，确保同块与跨块自引用/环路（AT08）检出一致。
- 单条计算规则同样进入自环检测（`CalcAndValidateService#topoOrderRulesInBlock`），目标字段作为自身来源时报 `CIRCULAR_DEPENDENCY`，不再因规则数量少被跳过。
- `TemplateService#createDraftFromPublished` 校验草稿起点版本属于本模板且状态为 `PUBLISHED`（M18 / AT24），阻止跨模板定义灌入当前模板。

## 启动补数据与配置包导入（CR-006）

- `TemplateService#ensureDynamicHeaderPreset` 的启动补数据只作用于 `VERSION_STATE='DRAFT'`，写库前逐块复查版本状态，已发布版本的 `DIM_ITEM`、`BLOCK_CONFIG_JSON` 与 `DEFINITION_HASH` 一律不动（版本不可变）。
- `TemplateService#evaluateOrApplyBundle` 导入前按包内 `sourceTmplCode` 依赖做拓扑排序，被引用模板优先导入，与包内先后顺序无关；包内成环抛 `CIRCULAR_DEPENDENCY`。
- 解析不到的 `sourceTmplCode` 记 `MISSING_DEPENDENCY` 并只阻塞该模板（`action=BLOCKED_MISSING_DEPENDENCY`），其余模板照常导入，不回滚整包；模板中心将该动作显示为「依赖缺失已阻塞」。
- 易错点：预览模式没有真实 gid，判断依赖是否可达要看 `satisfiedTmplCodes`（目标环境已有或本包已成功处理的编码），不能只查 `tmplGidByCode`。

## 复制与发布（CR-006）

- `TemplateService#createTemplate` 复制分支前置校验来源作用域（公共只能从公共复制，任务专用可从公共或同任务复制），并扫描来源版本的 `EXTERNAL_TEMPLATE` 引用，缺失/未发布抛 `MISSING_EXT_TMPL`，不等发布时才报。
- `TemplateService#publishDraft` 撞并发时先按 `TMPL_GID + reqId` 重查已发布记录：请求哈希一致返回同一版本，未命中才抛 `REV_CONFLICT`。该幂等依赖 `V11__align_unique_indexes.sql` 在 h2 上把 `(TMPL_GID, PUBLISH_REQUEST_ID)`、`(OWNER_TASK_GID, TMPL_CODE)` 升级为唯一索引。

## 模板删除与报表类型兜底（CR-008）

- 模板库列表的「删除」仅对未被引用的模板可用：`TemplateService#listTemplates` 返回 `boundTaskCount`、`fetchProfileRefCount`、`externalRefCount` 与 `deletable`，任一引用计数大于 0 时 `deletable=false`，前端按钮置灰并以 title 提示原因。
- `TemplateService#deleteTemplate`（`DELETE /api/v1/templates/{tmplGid}`）在删除前重新校验三类引用：任务资料绑定（`TASK_BINDING` → 版本）、取数方案路由（`FETCH_PROFILE_ITEM.TMPL_GID`）、其他模板规则的 `EXTERNAL_TEMPLATE` 外部来源；命中抛 `TMPL_REFERENCED` 并提示具体引用方（资料名、方案名（块键）、引用模板/规则），最多列 3 项后以数量概括。
- 未被引用时按版本级联删除 `FETCH_PLAN`、`RULE`、`DIM_ITEM`、`DIM_FIELD`、`DTL_FIELD`、`BOUND_FIELD`、`TMPL_BLOCK`（`TemplateService#deleteVersionContent`，与草稿重写共用），再删版本与模板主档，并清理 `publishedBlocks` 版本缓存，写审计日志 `TEMPLATE_DELETE`。
- 易错点：`EXTERNAL_TEMPLATE` 引用可能只在草稿版本中（未发布），引用扫描不能只查 `LATEST_VERSION_GID`；`sourceTmplGid` 需按数值比较，禁止用字符串 `contains` 匹配（`123` 会误命中 `1234`）；`TemplateService#externalTemplateRefs` 按「模板 + 规则键」去重，草稿与已发布版本的同一规则副本只计一条。
- `TemplateService#ensureBuiltinCustomTypes` 在 `listCustomTypes` 前按 `TYPE_CODE` 幂等补录 6 个内置报表类型（逐码判缺失，内置总数相同但缺某码时同样补齐），修复历史库未执行 V5 种子导致「报表类型」下拉「无数据」；前端 `TemplateCenterView.vue#loadReportTypes` 在空数组或接口异常时回退内置类型列表（含实体类型 `resourceGid` 8001～8003，与 V5 种子一致），并在打开新建弹窗时刷新。

## 取数规则配置与引用保护（CR-009）

- 每个数据块可配置多条取数规则（`fetchPlans`）：规则编码/名称、唯一取数接口、写入策略、空集策略、匹配主键、字段映射、附加参数；**不再提供「候选切换接口」**，接口由规则自带，取数方案只选规则。
- 规则列表提供「默认」单选：同块有规则时必须有且仅有一条默认规则（`FETCH_PLAN.IS_DEFAULT`），未显式指定时保存自动取第一条；编码为空、同块编码重复或存在多条默认直接拒绝（`VALIDATION_ERROR` / `DUPLICATE_KEY`）。
- `TemplateService#ensureReferencedRuleKeysKept`：保存草稿前比对旧规则编码，被取数方案引用的 `(模板, 块, 规则编码)` 消失（改名或删除均表现为旧编码消失）→ `FETCH_PLAN_REFERENCED` 并列出引用方案，需先在取数方案中改选规则。
- `TemplateService#ensurePublishedVersionKeepsRoutedRules`：发布前校验方案引用的数据块与规则在待发布版本存在，缺失 → `FETCH_PLAN_MISSING` 硬阻断，避免"最新已发布版取不到数"。

## 来源变量期间选项（CR-010）

- 来源变量新增可选 `sourcePeriod`（`CURRENT`/`LAST`/`FIRST`/`OFFSET:n`/`ALL`），界面提供上年 `OFFSET:-1`；`ALL` 仅 `SUM`/`COUNT` 并在悬停提示存量类字段双计风险。
- 服务端约束：相对周期与全周期仅允许整期资料引用分份来源，违者 `VALIDATION_ERROR`。

## 变更历史

- [CR-010 监审任务周期类型与按周期分份](../../changes/CR-010-监审任务周期类型与按周期分份.md)：来源变量期间选项与全周期 SUM/COUNT 提示

- [CR-009 取数方案改为按取数规则路由](../../changes/CR-009-fetch-rule-routing.md)：删除候选切换接口、默认规则单选、被引用规则改名删除拦截与发布预检
- [CR-008 模板删除与报表类型可选兜底](../../changes/CR-008-template-delete-and-type-fallback.md)：未被引用的模板可删除、引用校验、内置报表类型自愈
- [CR-006 全量走查确认项与组织、审批口径收口](../../changes/CR-006-full-review-fixes.md)：补数据限定草稿、配置包依赖闭环、复制前置校验、发布幂等、未声明公式变量阻断

- [CR-003 明细块三态 Excel 导入策略与隐藏主键覆盖更新](../../changes/CR-003-detail-update-only-import.md)

- [CR-002 明细块新增与导入控制、工作台分块操作](../../changes/CR-002-detail-add-import-control.md)

- [CR-001 明确单位多选的生效范围与默认值](../../changes/CR-001-block-multi-org-ux.md)
