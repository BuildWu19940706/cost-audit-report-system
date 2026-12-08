---
id: excel-io
title: 数据 Excel 导入导出
files:
  - backend/src/main/java/com/pipeline/report/module/excel/ExcelController.java
  - backend/src/main/java/com/pipeline/report/module/excel/ExcelService.java
  - backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java
  - frontend/src/views/fill/MaterialWorkspaceView.vue
  - backend/src/test/java/com/pipeline/report/MultiOrgBlockViewAndExportTest.java
rules: [F07, AT69]
---

# 数据 Excel 导入导出

## 入口与规则

- `ExcelController#exportExcel` 接收工作台导出请求。`ExcelService#exportMaterial` 对启用单位多选的目标块合并全量命中行，未指定块时合并所有启用块。其余块取主单位数据。
- 表头和列顺序沿用模板。多单位工作簿的隐藏表 `__META__` 标记 `multiOrgExport=true` 及 `reimportable=false`；单单位标准版继续使用原元数据格式。
- `ExcelController#previewImport` 进行回导预检并拒绝多单位合并文件。`MaterialWorkspaceView.vue#exportCsv` 按块配置导出，文件首列沿用模板。

## 测试

- MultiOrgBlockViewAndExportTest 读取实际工作簿，对照列头、选中块行、其余块、隐藏元数据及回导预检。

## 变更历史

- [CR-001 多单位筛选结果导出](../../changes/CR-001-block-multi-org-ux.md)
