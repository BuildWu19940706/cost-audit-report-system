---
id: excel-io
title: 数据 Excel 导入导出
files:
  - backend/src/main/java/com/pipeline/report/module/excel/ExcelController.java
  - backend/src/main/java/com/pipeline/report/module/excel/ExcelService.java
  - backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java
  - frontend/src/views/fill/MaterialWorkspaceView.vue
  - backend/src/test/java/com/pipeline/report/MultiOrgBlockViewAndExportTest.java
  - backend/src/test/java/com/pipeline/report/DetailBlockControlAndSingleExportTest.java
  - backend/src/test/java/com/pipeline/report/DetailUpdateOnlyImportTest.java
rules: [F07, E06, AT69, AT70, AT71, AT72, AT73]
---

# 数据 Excel 导入导出

## 入口与规则

- `ExcelController#exportExcel` 接收工作台导出请求。`ExcelService#exportMaterial` 对启用单位多选的目标块合并全量命中行，未指定块时合并所有启用块。其余块取主单位数据。
- 表头和列顺序沿用模板。多单位工作簿的隐藏表 `__META__` 标记 `multiOrgExport=true` 及 `reimportable=false`；单单位标准版继续使用原元数据格式。
- `ExcelController#previewImport` 进行回导预检并拒绝多单位合并文件。`MaterialWorkspaceView.vue#exportCsv` 按块配置导出，文件首列沿用模板。

## 测试

- MultiOrgBlockViewAndExportTest 读取实际工作簿，对照列头、选中块行、其余块、隐藏元数据及回导预检。

工作台顶部按主单位导出整表。在块工具栏导出时，传入 `singleBlock=true` 和 `blockKey`，只渲染该块。单单位标准文件的 `__RPT_META__` 标记 `singleBlockExport=true`、目标块及可回导状态；多单位单块文件沿用不可回导的 `__META__`。

块工具栏预检携带 `targetBlockKey`，检查当前模板配置、文件来源标记及块范围。旧接口省略该参数时逐块检查导入开关。提交前复核权限与预检范围，三种明细导入模式均独立于手动新增开关。DetailBlockControlAndSingleExportTest 检查工作簿及预检、提交后的数据。

## 安全与防护约定

- `WebConfig#configurePoiSecurity` 收紧 Apache POI `ZipSecureFile` 解压阈值防 Zip Bomb；`ExcelService#previewImport` 强制校验 20MB 大小上限与 `.xlsx` ZIP 魔数，元数据表使用 `DataFormatter` 安全读取。
- 展示版导出与查询导出对以 `= + - @ \t \r` 开头的文本单元格执行前置单引号转义防 Excel 公式注入（CWE-1236），标准可回导导出保持原值无损。
- 多层表头分隔符统一为 `/`（CR-006）：`HeaderAssembler#parseHeaderPath` 不再把 `>`、`|` 当作层级分隔符，与前端 `utils/headerTree.ts` 一致；否则同一 `headerPath="A>B"` 在页面是单层、导出却是两层合并表头。

## 变更历史

- [CR-006 全量走查确认项与组织、审批口径收口](../../changes/CR-006-full-review-fixes.md)：多层表头分隔符统一为 `/`（`>`、`|` 视为普通字符）

- [CR-003 明细块三态 Excel 导入策略与隐藏主键覆盖更新](../../changes/CR-003-detail-update-only-import.md)

- [CR-002 明细块新增与导入控制、工作台分块操作](../../changes/CR-002-detail-add-import-control.md)

- [CR-001 多单位筛选结果导出](../../changes/CR-001-block-multi-org-ux.md)
