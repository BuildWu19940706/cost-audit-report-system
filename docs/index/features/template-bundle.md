---
id: template-bundle
title: 模板配置包迁移
files:
  - frontend/src/views/template/TemplateCenterView.vue
  - backend/src/main/java/com/pipeline/report/module/template/TemplateController.java
  - backend/src/main/java/com/pipeline/report/module/template/TemplateService.java
  - backend/src/test/java/com/pipeline/report/Cr006TemplateGovernanceTest.java
  - backend/src/test/java/com/pipeline/report/RouteAHardeningTest.java
  - docs/templates/标准模板配置包示例.json
rules: [M17, M18, M30]
---

# 模板配置包迁移

## 职责与入口

`/templates`（`TemplateCenterView.vue`，列表分页档位 100/200/500、默认 100）按[配置包契约](../../03_报表模板配置导入导出契约规范.md)在环境间传递模板定义。

## API

| HTTP | 路径 | 处理方法 |
|---|---|---|
| POST | `/api/v1/templates/config-bundle/export` | `TemplateController#exportConfigBundle` |
| POST | `/api/v1/templates/config-bundle/import` | `TemplateController#importConfigBundle` |
| POST | `/api/v1/templates/config-bundle/preview` | `TemplateController#previewConfigBundle` |
| GET | `/api/v1/templates/config-bundle/sample` | `TemplateController#getSampleConfigBundle` |

## 规则、落点与易错点

- `TemplateService#exportConfigBundle` 支持选择版本来源。导入时按业务编码解析引用，不沿用原环境的物理主键。
- `evaluateOrApplyBundle` 在预检与导入间复用依赖排序。循环依赖报错，缺少外部模板时检查每项 `BLOCKED_MISSING_DEPENDENCY`，不能只看请求成功。
- `importConfigBundleToDraft` 写模板及版本定义（`OOS_PC_RPT_TMPL_VERSION`）。无变化可跳过，导入后另行发布与绑定。

## 测试与关联卡片

`Cr006TemplateGovernanceTest#bundleImportSortsDependenciesAndBlocksMissingReference` 验证顺序和缺依赖，`RouteAHardeningTest#test06_CrossEnvTemplateBundleExportImportNoChangeSkipsDraft` 验证幂等。

相关流程见 [template-designer](template-designer.md)、[template-publish](template-publish.md)、[binding](binding.md)。调用方见 [API 索引](../generated/api.md)。

## 变更历史

[CR-006](../../changes/CR-006-full-review-fixes.md)。

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 模板核心拆解同步（T10）：主档/草稿/发布已独立拆分，Bundle 端点暂留 TemplateController/TemplateService 待 T11 迁出。 -->
