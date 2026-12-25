---
id: query-material
title: 查询资料与只读导出
files:
  - frontend/src/domains/query/api.ts
  - frontend/src/domains/query/components/QueryMaterialPanel.vue
  - frontend/src/domains/query/index.ts
  - frontend/src/domains/query/queryExport.test.ts
  - frontend/src/domains/query/queryPanelState.ts
  - frontend/src/domains/query/queryPanelState.test.ts
  - frontend/src/domains/query/types.ts
  - frontend/src/router/index.ts
  - backend/src/main/java/com/pipeline/report/adapter/port/ExternalFetchPort.java
  - backend/src/main/java/com/pipeline/report/module/excel/application/ExportWorkbookUseCase.java
  - frontend/src/domains/fill/views/MaterialWorkspaceView.vue
  - frontend/src/domains/fill/views/DataCompileView.vue
  - backend/src/main/java/com/pipeline/report/module/query/application/QueryReportService.java
  - backend/src/main/java/com/pipeline/report/module/query/application/WorkspaceQueryService.java
  - backend/src/main/java/com/pipeline/report/module/query/infra/WorkspaceQueryProjection.java
  - backend/src/main/java/com/pipeline/report/module/query/facade/QueryFacade.java
  - backend/src/main/java/com/pipeline/report/module/query/web/WorkspaceQueryController.java
  - backend/src/main/java/com/pipeline/report/module/query/web/QueryReportController.java
  - backend/src/main/java/com/pipeline/report/module/query/web/MetaQueryController.java
  - backend/src/main/java/com/pipeline/report/module/excel/web/ExcelController.java
  - backend/src/test/java/com/pipeline/report/ReportSystemAcceptanceTest.java
  - backend/src/test/java/com/pipeline/report/CsvExportIntegrityG1Test.java
  - backend/src/test/java/com/pipeline/report/WorkspaceQueryProjectionSeamTest.java
rules: [M11, G01, G03, AT87]
---

# 查询资料与只读导出

T25 前端迁移。填报工作台经 `domains/query/index.ts` 引入 `QueryMaterialPanel`，以只读 ReportGrid 展示结果。全量 CSV 通过 queryApi 和共享下载工具提交上次查询条件，当前页 CSV 在本地生成。

T14 同步说明　建立 `module.query` 受控只读投影层（`WorkspaceQueryProjection` + `WorkspaceQueryService` + `QueryFacade`）与 3 个薄壳控制器（`WorkspaceQueryController`、`QueryReportController`、`MetaQueryController`），承接原 `MaterialController` 读端点、原 `JobAndAuditController` 的 `/query-reports/*` 与原 `SystemMetaController` 元数据端点；严守 Q4（仅依赖 `template.facade` / `approval.facade` / `fetch.facade`）且零 DML。

## 职责与入口

`/query-reports` 重定向到 `/compile`。查询类资料在资料工作台内通过 `QueryMaterialPanel.vue` 打开只读面板，另有按模板执行与接口分页入口。

## API

| HTTP | 路径 | 处理方法 |
|---|---|---|
| GET | `/api/v1/materials` | `WorkspaceQueryController#listMaterials` |
| GET | `/api/v1/materials/{relUnitGid}` | `WorkspaceQueryController#getMaterial`，可选 `filtersJson` 为 JSON 对象字符串，仅[填报明细](fill-workspace.md)按已生效条件分页，查询类资料忽略该条件 |
| GET | `/api/v1/materials/{relUnitGid}/all-blocks` | `WorkspaceQueryController#getAllBlocks` |
| GET | `/api/v1/materials/{relUnitGid}/multi-org-data` | `WorkspaceQueryController#getMultiOrgData` |
| POST | `/api/v1/materials/{relUnitGid}/query/export` | `ExcelController#exportQueryExcel` |
| POST | `/api/v1/query-reports/execute-template` | `QueryReportController#executeQueryTemplate` |
| POST | `/api/v1/query-reports/search` | `QueryReportController#searchQueryReport` |
| POST | `/api/v1/materials/{relUnitGid}/query` | `WorkspaceQueryController#queryMaterial` |
| POST | `/api/v1/materials/{relUnitGid}/query/export-csv` | `WorkspaceQueryController#exportQueryCsv` |

## 规则、落点与易错点

- `QueryMaterialPanel.vue` 与填报工作台采用统一页面骨架：顶部上下文栏展示返回、表名、主单位标签、版本号、单位信息及右侧「只读查询」状态徽标；主卡片依次为查询块选项卡（单块也显示，零块隐藏，仅展示块名）、块工具栏（左侧单位选择器与多选全选/仅本级及筛选折叠开关，右侧导出 CSV/Excel）、固定参数条、多单位提示、支持超 4 项折叠与已生效/待生效提示的筛选栏、动态高度只读 `ReportGrid` 以及底部分页与入参弹窗入口。`queryPanelState.ts` 封装单位归一化、筛选草稿/生效态与表格高度计算，覆盖见 `queryPanelState.test.ts`。

- `QueryReportService#executeMaterialQuery` 从 `OOS_PC_SOURCE_IND_REL_UNIT` 对应的实例上下文校验查询类型、管辖单位和多选开关。`executeTemplateQuery` 按模板版本执行，检查查询菜单。`exportQueryCsvToTempFile` 实现受控全量流式 CSV 导出（默认上限 `report.query.csv-max-rows: 50000`，超限立即中止抛 `VALIDATION_ERROR` 禁止静默少行）。
- `QueryReportController#searchQueryReport` 调用 `ExternalFetchAdapter` 的 `fetchPage` 并强制约束管辖单位范围。资料导出由 `ExportWorkbookUseCase#exportQueryReport` 生成。接口失败、超出分页或行数上限时检查查询条件。
- `WorkspaceQueryProjection` 登记受控只读 SQL 投影，强制经 `OrgPort` 做管辖单位过滤，零 DML；`WorkspaceQueryService` 复用 `ApprovalFacade` 与 `TemplateFacade` 唯一口径，严禁依赖 `module.fill` 或 `module.task`。
- `MetaQueryController` 经 `TemplateFacade` 读取启用资源目录与标准枚举字典（`listEnabledResources` / `listEnabledEnumDicts`），配合 `OrgAdapter` / `MenuAuthAdapter` 承接原 `SystemMetaController` 全部端点，彻底消除 Controller 直查 `JdbcTemplate`。
- `WriteGuardService#requireWritable` 拒绝查询类写入。查询结果不能当作填报草稿提报；只读投影与禁 DML 边界见 [ADR-0002](../../adr/0002-module-boundaries-and-table-ownership.md)。

## 测试与关联卡片

`ReportSystemAcceptanceTest#testQueryMaterialDrilldownAndIsolation` 核对查询穿透和隔离，`DynamicHeaderExportTest` 核对合并导出排除查询资料。

相关流程见 [write-guard](write-guard.md)、[excel-io](excel-io.md)、[fill-workspace](fill-workspace.md)。调用方见 [API 索引](../generated/api.md)。

## 变更历史

- [CR-025 单单位明细服务端过滤与查询按钮](../../changes/CR-025-单单位明细服务端过滤与查询按钮.md)　共用详情接口新增可选筛选参数，查询资料仍走原只读查询。

[CR-024 工作台数据块选项卡切换](../../changes/CR-024-工作台数据块选项卡切换.md)　只读查询单块也展示选项卡。

[CR-013](../../changes/CR-013-查询匹配方式词表统一.md)。

<!-- Wave 0 门禁基线同步：完成 P0-02 受控流式 CSV 导出端点登记与关联工作台视图 TS noImplicitReturns 校准。 -->

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 T13 同步：关联共享入口 MaterialController 已迁出 7 个审批端点至 ApprovalController，本域业务规则无变更。 -->
