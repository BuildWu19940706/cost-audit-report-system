---
id: template-bundle
title: 模板配置包迁移
files:
  - frontend/src/domains/template/api.ts
  - frontend/src/domains/template/components/BundleExport.vue
  - frontend/src/domains/template/components/BundleImportDialog.vue
  - frontend/src/domains/template/components/import.css
  - frontend/src/domains/template/types.ts
  - frontend/src/domains/template/views/TemplateCenterView.vue
  - frontend/src/views/template/TemplateCenterView.vue
  - backend/src/main/java/com/pipeline/report/module/template/TemplateController.java
  - backend/src/main/java/com/pipeline/report/module/template/TemplateService.java
  - backend/src/main/java/com/pipeline/report/module/template/domain/BundlePlanner.java
  - backend/src/main/java/com/pipeline/report/module/template/application/TemplateBundleService.java
  - backend/src/main/java/com/pipeline/report/module/template/web/TemplateImportController.java
  - backend/src/main/java/com/pipeline/report/module/template/web/dto/ExportConfigBundleRequest.java
  - backend/src/main/java/com/pipeline/report/module/template/web/dto/ConfigBundleImportRequest.java
  - backend/src/test/java/com/pipeline/report/TemplateBundleAndCatalogSeamTest.java
  - backend/src/test/java/com/pipeline/report/Cr006TemplateGovernanceTest.java
  - backend/src/test/java/com/pipeline/report/RouteAHardeningTest.java
  - docs/templates/标准模板配置包示例.json
rules: [M17, M18, M30]
---

# 模板配置包迁移

## 职责与入口

配置包导出与导入分别按需挂载 `BundleExport.vue` 和 `BundleImportDialog.vue`，JSON 下载经模板域 API 调用共享下载工具。

`/templates`（`TemplateCenterView.vue`，列表分页档位 100/200/500、默认 100）按[配置包契约](../../03_报表模板配置导入导出契约规范.md)在环境间传递模板定义。

## API

| HTTP | 路径 | 处理方法 |
|---|---|---|
| POST | `/api/v1/templates/config-bundle/export` | `TemplateImportController#exportConfigBundle` |
| POST | `/api/v1/templates/config-bundle/import` | `TemplateImportController#importConfigBundle` |
| POST | `/api/v1/templates/config-bundle/preview` | `TemplateImportController#previewConfigBundle` |
| GET | `/api/v1/templates/config-bundle/sample` | `TemplateImportController#getSampleConfigBundle` |

## 规则、落点与易错点

- `TemplateBundleService#exportConfigBundle` 支持选择版本来源。导入时按业务编码解析引用，不沿用原环境的物理主键。
- 纯内存规划器 `BundlePlanner`（严守 ARCH-02/ARCH-07）在预检与导入间复用拓扑排序、成环检测与变更动作规划；预检零数据库写入，循环依赖抛 `CIRCULAR_DEPENDENCY`，缺少外部模板时返回 `BLOCKED_MISSING_DEPENDENCY`。
- `TemplateBundleService#importConfigBundleToDraft` 采用“事务外拓扑规划 → `TransactionTemplate` 短事务原子落库/回滚”模式，无变化跳过、绝不自动发布。

## 测试与关联卡片

`TemplateBundleAndCatalogSeamTest` 验证纯内存拓扑排序、成环拒止、预检零写库与异常全包回滚；`Cr006TemplateGovernanceTest#bundleImportSortsDependenciesAndBlocksMissingReference` 验证顺序和缺依赖，`RouteAHardeningTest#test06_CrossEnvTemplateBundleExportImportNoChangeSkipsDraft` 验证幂等。

相关流程见 [template-designer](template-designer.md)、[template-publish](template-publish.md)、[binding](binding.md)。调用方见 [API 索引](../generated/api.md)。

## 变更历史

[CR-006](../../changes/CR-006-full-review-fixes.md)。

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 模板域收官同步（T11）：配置包导出/预检/导入已拆至 domain/BundlePlanner + application/TemplateBundleService + web/TemplateImportController，预检纯内存零写入、正式导入透传预检快照 draftRev 乐观锁短事务原子提交/回滚。 -->

<!-- Wave 2 T13 同步：关联测试 RouteAHardeningTest 已改调 ReopenMaterialUseCase，本域业务规则无变更。 -->

<!-- Wave 2 T14 同步：只读查询入口迁入 module.query（WorkspaceQueryService / WorkspaceQueryController），关联测试仅切换读入口调用，本域业务规则无变更。 -->
