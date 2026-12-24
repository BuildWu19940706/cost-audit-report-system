---
id: template-publish
title: 模板发布与版本历史
files:
  - backend/src/test/java/com/pipeline/report/Cr014CalcRuleDedupTest.java
  - frontend/src/views/template/PublishCenterView.vue
  - frontend/src/views/template/TemplateCenterView.vue
  - backend/src/main/java/com/pipeline/report/module/template/TemplateController.java
  - backend/src/main/java/com/pipeline/report/module/template/TemplateService.java
  - backend/src/test/java/com/pipeline/report/TemplateValidateSeamTest.java
  - backend/src/test/java/com/pipeline/report/Cr006TemplateGovernanceTest.java
rules: [M02, M17, M18, M19, AT02, AT24, AT88]
---

# 模板发布与版本历史

## 职责与入口

`/templates` 维护草稿，`/publish` 查看发布概览和办理发布。

## API

| HTTP | 路径 | 处理方法 |
|---|---|---|
| GET | `/api/v1/templates/publish-overview` | `TemplateController#publishOverview` |
| GET | `/api/v1/templates/versions/{tmplVersionGid}` | `TemplateController#versionDetail` |
| POST | `/api/v1/templates/versions/{tmplVersionGid}/check` | `TemplateController#check` |
| PUT | `/api/v1/templates/versions/{tmplVersionGid}/draft` | `TemplateController#saveDraft` |
| POST | `/api/v1/templates/versions/{tmplVersionGid}/publish` | `TemplateController#publish` |
| POST | `/api/v1/templates/{tmplGid}/new-draft` | `TemplateController#newDraft` |
| GET | `/api/v1/templates/{tmplGid}/versions` | `TemplateController#versions` |

## 规则、落点与易错点

- `TemplateService#createDraftFromPublished` 校验起点版本已发布且归属本模板。区分模板主键 `tmplGid` 和版本主键 `tmplVersionGid`。
- `checkDraft` 供设计或发布角色预检，重复计算目标、循环依赖需定位到规则。`publishDraft` 校验发布菜单，发布中心提交 `expectedDraftRev`，接口另接收可选 `requestId`，冲突时重新加载。
- `TemplateService#copyVersionContent` 直接写入块/字段/固定项目/规则/取数方案，不递增 `DRAFT_REV`、不额外写 `TEMPLATE_SAVE` 审计；跨模板复制（`createTemplate`）传入新 `overrideManifest` 保留新模板 `tmplCode`/`tmplName`/`reportTitle`，未传 `unitInfo`/`instructions` 时继承源模板值，显式传入空串则按输入生效；同模板派生草稿（`createDraftFromPublished`）沿用源 manifest。
- `OOS_PC_RPT_TMPL_VERSION` 保存历史，`OOS_PC_RPT_TEMPLATE.LATEST_VERSION_GID` 指向最新版。旧绑定保持原版本。

## 测试与关联卡片

`TemplateValidateSeamTest` 核对复制（含 `#copyFromPublishedPreservesNewTemplateNameAndCode`）与实体约束，`Cr006TemplateGovernanceTest` 核对发布治理，`Cr014CalcRuleDedupTest` 核对重复目标。

相关流程见 [template-designer](template-designer.md)、[binding](binding.md)。调用方见 [API 索引](../generated/api.md)。

## 变更历史

[CR-006](../../changes/CR-006-full-review-fixes.md)、[CR-014](../../changes/CR-014-计算规则查重与规则执行顺序显式化.md)。

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->
