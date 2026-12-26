---
id: query-material
title: 查询资料与只读导出
files:
  - backend/src/main/java/com/pipeline/report/adapter/mock/MockExternalFetchAdapter.java
  - frontend/src/shared/report-grid/blockDisplayPolicy.test.ts
  - frontend/src/shared/report-grid/blockDisplayPolicy.ts
  - backend/src/main/java/com/pipeline/report/engine/grid/ReportCsv.java
  - backend/src/main/java/com/pipeline/report/engine/grid/QueryContract.java
  - frontend/src/domains/query/api.ts
  - frontend/src/domains/query/components/QueryMaterialPanel.vue
  - frontend/src/domains/query/index.ts
  - frontend/src/domains/query/queryExport.test.ts
  - frontend/src/domains/query/queryPanelState.ts
  - frontend/src/domains/query/queryPanelState.test.ts
  - frontend/src/domains/query/types.ts
  - frontend/src/router/index.ts
  - backend/src/main/java/com/pipeline/report/adapter/port/ExternalFetchPort.java
  - backend/src/main/java/com/pipeline/report/kernel/snapshot/PageSnapshotStore.java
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
  - backend/src/test/java/com/pipeline/report/Cr026QueryJointPaginationTest.java
  - backend/src/main/resources/db/h2/V20__register_query_trust_revenue_resource.sql
  - backend/src/main/resources/db/gaussdb/V20__register_query_trust_revenue_resource.sql
  - database/gaussdb/V20__register_query_trust_revenue_resource.sql
rules: [M11, G01, G03, AT87, AT98, AT99, AT100, AT101, AT102, AT103, AT104, AT105, AT106]
---

# 查询资料与只读导出

T25 前端迁移。填报工作台经 `domains/query/index.ts` 引入 `QueryMaterialPanel`，以只读 ReportGrid 展示结果。Excel 与 CSV 均由服务端生成。全量忽略用户筛选，按条件与当前页使用上次查询的条件，当前页另传快照及实际分页参数。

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
- `QueryReportController#searchQueryReport` 委托 `QueryReportService#searchDirect` 核验查询菜单、启用的 QUERY_API 契约、单位 ID 与编码的一致性及每行归属。直查仅接收声明的业务参数，带任务、版本和筛选的查询走模板或资料入口。资料导出由 `ExportWorkbookUseCase#exportQueryReport` 生成。接口失败、超出分页或行数上限时检查查询条件。
- `WorkspaceQueryProjection` 登记受控只读 SQL 投影，强制经 `OrgPort` 做管辖单位过滤，零 DML；`WorkspaceQueryService` 复用 `ApprovalFacade` 与 `TemplateFacade` 唯一口径，严禁依赖 `module.fill` 或 `module.task`。
- `MetaQueryController` 经 `TemplateFacade` 读取启用资源目录与标准枚举字典（`listEnabledResources` / `listEnabledEnumDicts`），配合 `OrgAdapter` / `MenuAuthAdapter` 承接原 `SystemMetaController` 全部端点，彻底消除 Controller 直查 `JdbcTemplate`。
- `WriteGuardService#requireWritable` 拒绝查询类写入。查询结果不能当作填报草稿提报；只读投影与禁 DML 边界见 [ADR-0002](../../adr/0002-module-boundaries-and-table-ownership.md)。

- **CR-026 中台联合分页与行级单位映射（AT98 / AT100～AT106）**：
  - V20 迁移新增独立查询资源 `8206 IF_MID_TRUST_REVENUE_QUERY`（`RESOURCE_KIND='QUERY_API'`，声明 `supportsPaging=true`、`supportsMultiOrg=true`、`multiOrgParam="compCodes"`、`rowOrgCodeField="compCode"`、`supportedFilterModes=["EQ","LIKE","RANGE","IN"]`），与填报取数资源 `8202 IF_MID_TRUST_REVENUE` 彻底隔离。
  - `QueryReportService#executeMaterialQuery` / `#executeTemplateQuery` 一次调用 `ExternalFetchPort` 的 `fetchPage` 传入 `CTX_ORGS` 授权单位编码数组与全部下推条件，禁止逐单位循环查询、全量扫描或当前页二次过滤；响应逐行复核 `rowOrgCodeField` 归属授权集合，缺失或越权整次拒绝；不再自动附加系统“编报单位”列，业务单位由模板映射字段展示。
  - 资料查询与导出逐单位核验同一任务、数据版本、资料、模板版本、有效绑定和编报范围。按模板执行须给出任务及数据版本。发布和执行共用 `QueryContract`，只接受契约指定的唯一 `CTX_ORGS` 映射，禁止覆盖筛选和排序。
  - 资料和按模板执行的 HTTP 查询均只返回单页，忽略旧参数 `includeAllRows`。查询每页至多 500 行，页码、序号和快照以响应为准。跨页导出按单位及资源约定的次序分页，校验页号、进度、总数、行归属及源快照连续性，声明唯一键时按单位校验。CSV 逐批写临时文件，失败清理，全部通过后交付。
  - `QueryReportService#recheckExportScope` 在每批暂存后、下一批请求或返回结果前复核当前任务、版本、资料范围、管辖及单位编码映射。导出每批 500 行，按总条数核对中台返回的总页数。总页数为 0 视为未提供，仍校验行数和后续页标记。
  - 未声明行唯一键时，`QueryReportService#checkBatchOverlap` 记录每条原始行指纹首次出现的批次。指纹包括单位和未展示字段，与字段排列顺序无关。跨批出现完全相同的行时中止导出并提示批次，同批相同行保留。合法记录可能完全相同，或同一记录重返时字段会变化的资源，需要中台提供稳定行唯一键。
  - 兼容下载 `POST /materials/{relUnitGid}/export` 接收 URL、表单或 JSON 中的单选 `compIds`。例如在华东实例传 `{"compIds":["ORG_NORTH"]}`，有权限时只导出华北，未知或越权单位返回 403。未指定单位时使用主实例。多选、筛选与当前页导出使用查询专用接口。
  - 查询面板提供三类普通导出下拉按钮（`ALL` / `FILTERED` / `CURRENT_PAGE` × Excel/CSV），当前页导出经 `PageSnapshotStore` 保证与页面已加载数据一致，序号跨页连续（`(pageNum-1)*pageSize + idx + 1`）。覆盖测试见 `Cr026QueryJointPaginationTest` 与 `queryExport.test.ts`。

## 测试与关联卡片

`ReportSystemAcceptanceTest#testQueryMaterialDrilldownAndIsolation` 核对查询穿透和隔离，`DynamicHeaderExportTest` 核对合并导出排除查询资料。

相关流程见 [write-guard](write-guard.md)、[excel-io](excel-io.md)、[fill-workspace](fill-workspace.md)。调用方见 [API 索引](../generated/api.md)。

## 变更历史

- [CR-026 报表单位展示、联合分页及导入导出优化](../../changes/CR-026-报表单位展示、联合分页及导入导出优化.md)　已开发自测完成，待独立验收。查询按中台返回行映射单位，联合分页，条件下推，三范围导出与当前页快照。

- [CR-025 单单位明细服务端过滤与查询按钮](../../changes/CR-025-单单位明细服务端过滤与查询按钮.md)　共用详情接口新增可选筛选参数，查询资料仍走原只读查询。

[CR-024 工作台数据块选项卡切换](../../changes/CR-024-工作台数据块选项卡切换.md)　只读查询单块也展示选项卡。

[CR-013](../../changes/CR-013-查询匹配方式词表统一.md)。

<!-- Wave 0 门禁基线同步：完成 P0-02 受控流式 CSV 导出端点登记与关联工作台视图 TS noImplicitReturns 校准。 -->

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 T13 同步：关联共享入口 MaterialController 已迁出 7 个审批端点至 ApprovalController，本域业务规则无变更。 -->
