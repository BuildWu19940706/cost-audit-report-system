---
id: template-excel-import
title: 模板 Excel 与 T1 导入
files:
  - frontend/src/views/template/TemplateCenterView.vue
  - backend/src/main/java/com/pipeline/report/module/template/TemplateController.java
  - backend/src/main/java/com/pipeline/report/module/template/TemplateExcelImportService.java
  - backend/src/main/java/com/pipeline/report/module/template/TemplateService.java
  - backend/src/test/java/com/pipeline/report/ReportSystemAcceptanceTest.java
  - backend/src/test/java/com/pipeline/report/Cr013QueryModeTest.java
rules: [M01, M04, M17, AT01, AT87]
---

# 模板 Excel 与 T1 导入

## 职责与入口

`/templates` 的模板库（`TemplateCenterView.vue`，列表分页档位 100/200/500、默认 100）支持标准 Excel 建模和交接包 T1 导入。填报数据回导走 Excel 工作台。

## API

| HTTP | 路径 | 处理方法 |
|---|---|---|
| POST | `/api/v1/templates/import-excel/create` | `TemplateController#createFromExcelPreview` |
| POST | `/api/v1/templates/import-excel/preview` | `TemplateController#previewImportExcel` |
| GET | `/api/v1/templates/import-excel/standard-template` | `TemplateController#downloadStandardImportTemplate` |
| POST | `/api/v1/templates/import-t1` | `TemplateController#importT1` |

## 规则、落点与易错点

- `TemplateExcelImportService#previewExcel` 接收 multipart 的 `file`，检查设计权限、扩展名（xls/xlsx）及 20 MB 上限，返回解析结果。使用下载的标准建模表，不能假定任意原始调查表可识别。
- `createTemplatesFromPreview` 读取选中的 `templates`，任务专用模板还要求 `ownerTaskGid`。创建模板和草稿，落入 `OOS_PC_RPT_TEMPLATE`、`OOS_PC_RPT_TMPL_VERSION` 及块定义。
- `TemplateCenterView.vue#onImportT1` 调用 `TemplateService#importT1Templates`，由后端读取配置路径。`autoPublish` 接口默认 false，发布动作须明确选择。当前配置移除了 S29。

## 测试与关联卡片

`ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67` 断言导入 35 张。`Cr013QueryModeTest` 检查查询模式归一。另验空选择、缺所属任务及错误文件。

相关流程见 [template-designer](template-designer.md)、[template-publish](template-publish.md)、[excel-io](excel-io.md)。调用方见 [API 索引](../generated/api.md)。

## 变更历史

[CR-012](../../changes/CR-012-实体明细字段物理化与导出序号列.md)、[CR-013](../../changes/CR-013-查询匹配方式词表统一.md)。

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 模板核心拆解同步（T10）：主档/草稿/发布已独立拆分，Excel/T1 导入端点暂留 TemplateController/TemplateService 待 T11 迁出。 -->
