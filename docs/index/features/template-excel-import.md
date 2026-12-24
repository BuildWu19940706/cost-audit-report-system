---
id: template-excel-import
title: 模板 Excel 与 T1 导入
files:
  - frontend/src/domains/template/api.ts
  - frontend/src/domains/template/components/ExcelImportDialog.vue
  - frontend/src/domains/template/components/T1ImportDialog.vue
  - frontend/src/domains/template/components/import.css
  - frontend/src/domains/template/types.ts
  - frontend/src/domains/template/views/TemplateCenterView.vue
  - frontend/src/views/template/TemplateCenterView.vue
  - backend/src/main/java/com/pipeline/report/module/template/TemplateController.java
  - backend/src/main/java/com/pipeline/report/module/template/TemplateExcelImportService.java
  - backend/src/main/java/com/pipeline/report/module/template/TemplateService.java
  - backend/src/main/java/com/pipeline/report/module/template/domain/T1BlockMapper.java
  - backend/src/main/java/com/pipeline/report/module/template/infra/TemplateWorkbookReader.java
  - backend/src/main/java/com/pipeline/report/module/template/application/TemplateExcelImportService.java
  - backend/src/main/java/com/pipeline/report/module/template/web/TemplateImportController.java
  - backend/src/main/java/com/pipeline/report/module/template/web/dto/CreateFromExcelPreviewRequest.java
  - backend/src/test/java/com/pipeline/report/TemplateBundleAndCatalogSeamTest.java
  - backend/src/test/java/com/pipeline/report/ReportSystemAcceptanceTest.java
  - backend/src/test/java/com/pipeline/report/Cr013QueryModeTest.java
rules: [M01, M04, M17, AT01, AT87]
---

# 模板 Excel 与 T1 导入

## 职责与入口

模板中心按需挂载 `ExcelImportDialog.vue` 和 `T1ImportDialog.vue`，前者处理上传、预检、勾选建模，后者处理 T1 批量生成与发布确认。

`/templates` 的模板库（`TemplateCenterView.vue`，列表分页档位 100/200/500、默认 100）支持标准 Excel 建模和交接包 T1 导入。填报数据回导走 Excel 工作台。

## API

标准工作簿下载由 `ExcelImportDialog.vue#downloadStandardExcelTemplate` 调用 `api.ts#standardExcel`，经共享 `downloadFile` 解析二进制响应。机械索引仅识别常规 HTTP 方法，此下载调用方以本条为准。

| HTTP | 路径 | 处理方法 |
|---|---|---|
| POST | `/api/v1/templates/import-excel/create` | `TemplateImportController#createFromExcelPreview` |
| POST | `/api/v1/templates/import-excel/preview` | `TemplateImportController#previewImportExcel` |
| GET | `/api/v1/templates/import-excel/standard-template` | `TemplateImportController#downloadStandardImportTemplate` |
| POST | `/api/v1/templates/import-t1` | `TemplateImportController#importT1` |

## 规则、落点与易错点

- `TemplateWorkbookReader#readWorkbook` 在事务外封装 Apache POI 工作簿解析（内建 ARCH-08 活跃事务守卫，并用 `DataFormatter` 替代浮点读取以遵守 ARCH-07）；`application.TemplateExcelImportService#previewExcel` 接收 multipart 的 `file`，检查设计权限、扩展名（xls/xlsx）及 20 MB 上限，返回解析结果。
- `application.TemplateExcelImportService#createTemplatesFromPreview` 事务外经 `T1BlockMapper#buildPersistedExcelBlock` 构造块载荷，再通过 `TransactionTemplate` 短事务原子创建模板与首版草稿。
- `T1ImportDialog.vue` 调用 `TemplateImportController#importT1` → `application.TemplateExcelImportService#importT1Templates`，事务外读取 T1 JSON 并经 `T1BlockMapper`（含表 4-3/4-9 预设映射）转换，再短事务落库。`autoPublish` 默认 false，当前配置移除了 S29。

## 测试与关联卡片

`TemplateBundleAndCatalogSeamTest` 覆盖 Excel 事务外解析（ARCH-08）与建草稿；`ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67` 断言导入 35 张；`Cr013QueryModeTest` 检查查询模式归一。另验空选择、缺所属任务及错误文件。

相关流程见 [template-designer](template-designer.md)、[template-publish](template-publish.md)、[excel-io](excel-io.md)。调用方见 [API 索引](../generated/api.md)。

## 变更历史

[CR-012](../../changes/CR-012-实体明细字段物理化与导出序号列.md)、[CR-013](../../changes/CR-013-查询匹配方式词表统一.md)。

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 模板域收官同步（T11）：Excel/T1 导模已拆至 domain/T1BlockMapper + infra/TemplateWorkbookReader + application/TemplateExcelImportService + web/TemplateImportController，严守同批次编码预去重、事务外解析 Excel（ARCH-08）与零浮点读取（ARCH-07）。 -->

<!-- Wave 2 T14 同步：只读查询入口迁入 module.query（WorkspaceQueryService / WorkspaceQueryController），关联测试仅切换读入口调用，本域业务规则无变更。 -->
