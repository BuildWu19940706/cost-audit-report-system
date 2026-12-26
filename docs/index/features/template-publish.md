---
id: template-publish
title: 模板发布与版本历史
files:
  - backend/src/main/java/com/pipeline/report/engine/grid/QueryContract.java
  - frontend/src/domains/template/composables/useTemplateDesigner.test.ts
  - frontend/src/domains/template/composables/draft.ts
  - frontend/src/domains/template/api.ts
  - frontend/src/domains/template/components/PublishCheckDrawer.vue
  - frontend/src/domains/template/components/VersionHistoryDialog.vue
  - frontend/src/domains/template/composables/useTemplateDesigner.ts
  - frontend/src/domains/template/types.ts
  - frontend/src/domains/template/views/PublishCenterView.vue
  - frontend/src/domains/template/views/TemplateCenterView.vue
  - backend/src/test/java/com/pipeline/report/Cr014CalcRuleDedupTest.java
  - backend/src/main/java/com/pipeline/report/module/template/application/TemplateCatalogService.java
  - backend/src/main/java/com/pipeline/report/module/template/application/TemplateDraftService.java
  - backend/src/main/java/com/pipeline/report/module/template/application/TemplatePublishService.java
  - backend/src/main/java/com/pipeline/report/module/template/domain/DefinitionCanonicalizer.java
  - backend/src/main/java/com/pipeline/report/module/template/infra/TemplateVersionRepository.java
  - backend/src/main/java/com/pipeline/report/module/template/web/TemplateCatalogController.java
  - backend/src/main/java/com/pipeline/report/module/template/web/TemplateVersionController.java
  - backend/src/main/java/com/pipeline/report/module/template/web/dto/PublishTemplateRequest.java
  - backend/src/test/java/com/pipeline/report/TemplateValidateSeamTest.java
  - backend/src/test/java/com/pipeline/report/TemplateValidateAndPublishSeamTest.java
  - backend/src/test/java/com/pipeline/report/Cr006TemplateGovernanceTest.java
rules: [M02, M17, M18, M19, AT02, AT24, AT88, AT96, AT97, AT98, AT102]
---

# 模板发布与版本历史

## 职责与入口

发布中心和版本历史位于 `domains/template`。设计器由 `useTemplateDesigner` 依次保存、检查、确认发布，阻断项通过 `PublishCheckDrawer.vue` 回到对应块和页签。

`/templates` 维护草稿，`/publish` 查看发布概览和办理发布。

## API

| HTTP | 路径 | 处理方法 |
|---|---|---|
| GET | `/api/v1/templates/publish-overview` | `TemplateCatalogController#publishOverview` |
| GET | `/api/v1/templates/versions/{tmplVersionGid}` | `TemplateVersionController#versionDetail` |
| POST | `/api/v1/templates/versions/{tmplVersionGid}/check` | `TemplateVersionController#check` |
| PUT | `/api/v1/templates/versions/{tmplVersionGid}/draft` | `TemplateVersionController#saveDraft` |
| POST | `/api/v1/templates/versions/{tmplVersionGid}/publish` | `TemplateVersionController#publish` |
| POST | `/api/v1/templates/{tmplGid}/new-draft` | `TemplateVersionController#newDraft` |
| GET | `/api/v1/templates/{tmplGid}/versions` | `TemplateVersionController#versions` |

## 规则、落点与易错点

- `TemplateDraftService#createDraftFromPublished` 校验起点版本已发布且归属本模板。区分模板主键 `tmplGid` 和版本主键 `tmplVersionGid`。
- `TemplateDraftService#checkDraft` 供设计或发布角色预检，经纯内存 `TemplateCheckEngine` 检查重复计算目标与跨块循环依赖；`TemplatePublishService#publishDraft` 采用两段式防竞态发布：事务外执行全量校验、外部传递依赖与取数方案路由签名快照采集及幂等快路径，短事务内按 `TMPL_VERSION_GID` 升序 `SELECT ... FOR UPDATE` 锁定本版本与全部外部依赖版本行（`TemplateVersionRepository#lockVersionsForUpdateInOrder`）并重验 `DRAFT_REV`、外部依赖版本/传递边与路由签名快照，同 `requestId` 幂等回放、异参拒绝，通过 `DefinitionCanonicalizer` + `JsonCodec` 计算基于 `BigDecimal` 的确定性定义哈希并 CAS 更新为 `PUBLISHED`。
- `TemplateDraftService#copyVersionContent` 直接写入块/字段/固定项目/规则/取数方案，不递增 `DRAFT_REV`、不额外写 `TEMPLATE_SAVE` 审计；跨模板复制（`TemplateCatalogService#createTemplate`）传入新 `overrideManifest` 保留新模板 `tmplCode`/`tmplName`/`reportTitle`，未传 `unitInfo`/`instructions` 时继承源模板值，显式传入空串则按输入生效；同模板派生草稿（`createDraftFromPublished`）沿用源 manifest。
- `OOS_PC_RPT_TMPL_VERSION` 保存历史，`OOS_PC_RPT_TEMPLATE.LATEST_VERSION_GID` 指向最新版。旧绑定保持原版本。

## 测试与关联卡片

`TemplateValidateSeamTest` 核对复制（含 `#copyFromPublishedPreservesNewTemplateNameAndCode`）与实体约束，`TemplateValidateAndPublishSeamTest` 核对 4 分项纯内存校验、并发改草稿 `REV_CONFLICT` 拒止、`BigDecimal` 确定性哈希与同 `requestId` 幂等回放，`Cr006TemplateGovernanceTest` 核对发布治理，`Cr014CalcRuleDedupTest` 核对重复目标。

相关流程见 [template-designer](template-designer.md)、[binding](binding.md)。调用方见 [API 索引](../generated/api.md)。

## CR-026 走查回归

设计器与发布中心均先校验并在确认框展示警告。多选实体明细缺少可见业务单位列、查询缺少可见业务单位映射时允许确认后继续。系统列或无映射的同名字段不能代替业务单位映射。查询分页关闭、档位超过 500、单位参数冲突则阻断。

## 变更历史

- [CR-026 报表单位展示、联合分页及导入导出优化](../../changes/CR-026-报表单位展示、联合分页及导入导出优化.md)　已开发自测完成，待独立验收。发布前校验维度多选阻断、自定义明细缺业务单位列提醒、查询联合分页/CTX_ORGS/筛选下推/禁止覆盖保留参数阻断与缺业务单位提醒。

[CR-006](../../changes/CR-006-full-review-fixes.md)、[CR-014](../../changes/CR-014-计算规则查重与规则执行顺序显式化.md)。

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 模板核心拆解同步（T10）：两段式发布按升序联锁模板主表（TemplateRepository#lockTemplatesForUpdateInOrder）与版本行，并按 PROFILE_GID 确定性排序比对取数路由签名快照。 -->

<!-- Wave 2 模板域收官同步（T11）：TemplateService 已清理全部残余 SQL 与大段实现，仅保留极薄向后兼容委托；table_ownership.json 中 module.template 全部历史豁免清零。 -->

<!-- Wave 2 T14 同步：只读查询入口迁入 module.query（WorkspaceQueryService / WorkspaceQueryController），关联测试仅切换读入口调用，本域业务规则无变更。 -->
