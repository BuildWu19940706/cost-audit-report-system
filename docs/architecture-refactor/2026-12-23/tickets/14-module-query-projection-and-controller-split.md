# 14: 建立 `module.query` 受控只读投影并完成 `MaterialController` 按域分壳（Wave 2 收官）

**所属波次**：Wave 2（纯算法引擎抽离与标杆业务域拆解）  
**拆分模式**：Wide Refactor — Migrate  
**Blocked by**：`11`, `13`  
**执行 Provider**：`acpRegistry_codebuddy_code` / `deepseek-v4-pro`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. **建立 `module.query` 受控只读投影（遵循 Q4：`query -> template.facade, approval.facade`）**：
   - 将 `MaterialFillService` 中的只读列表与详情组装（`listMaterials`、`getMaterialDetail`、`getAllBlocks`、`getMultiOrgData`）迁入 `module/query/infra/WorkspaceQueryProjection` 与 `module/query/application/WorkspaceQueryService`（强制注入 `OrgPort` 管辖单位过滤，零 DML，复用 `ApprovalFacade#evaluateQualifications` 唯一口径）；
   - 将 `QueryReportService` 归整至 `module/query/application/` 并暴露 `module/query/facade/QueryFacade`（供 `module.excel` 导出查询类工作簿）；
   - 新增 `module/query/web/{WorkspaceQueryController,QueryReportController,MetaQueryController}`：承接原 `MaterialController` 读端点、原 `JobAndAuditController` 的 `/query-reports/*` 与原 `SystemMetaController` 的 `/auth/me`、`/orgs/*`、`/resources`、`/meta/*`（改调 `TemplateFacade` 消除直查 `OOS_PC_RPT_RESOURCE`）。
2. **彻底拆除旧 `MaterialController` 与 `SystemMetaController`（解锁 Wave 3 四路并行）**：
   - 将原 `MaterialController` 剩余的取数/计算/汇总路由分别移入薄壳 Controller：`module/fetch/web/FetchExecutionController`、`module/calc/web/CalcController`、`module/aggregate/web/AggregateController`（URL `/api/v1/materials/...` 一字不变，暂委派现有 Service）；
   - 删除旧 `MaterialController.java`、`SystemMetaController.java` 及 `MaterialFillService.java` 中已全部迁出的只读查询代码，**彻底切断 `fill ↔ {fetch, calc, aggregate}` 与 `fill ↔ approval` 全部循环依赖**！
3. 更新 `query-material` 与 `fill-workspace` 功能卡片，更新 `table_ownership.json`。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 2.2 节、第 4.2 节
- `docs/architecture-refactor/2026-12-23/plan-grilling-decisions.md`（Q4）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/module/query/**`
- `backend/src/main/java/com/pipeline/report/module/fetch/web/FetchExecutionController.java`（新增路由壳）
- `backend/src/main/java/com/pipeline/report/module/calc/web/CalcController.java`（新增路由壳）
- `backend/src/main/java/com/pipeline/report/module/aggregate/web/AggregateController.java`（新增路由壳）
- `backend/src/main/java/com/pipeline/report/module/fill/{MaterialController,MaterialFillService}.java`（删旧 Controller 与只读查询）
- `backend/src/main/java/com/pipeline/report/common/SystemMetaController.java`（删除）
- `backend/src/main/java/com/pipeline/report/module/job/JobAndAuditController.java`（移除 `/query-reports/*`）
- `docs/index/features/{query-material,fill-workspace}.md`
- `tools/index/table_ownership.json`

## 测试接缝（Seam）与验收标准
- [ ] 全系统 88 个 HTTP 端点 URL 零破坏；`ARCH-03` 验证全部 7 对包级循环依赖清零；`module.query` 零 DML 语句。
- [ ] 本票合流后执行 **Wave 2 里程碑门禁：命令组 A + 命令组 B（openGauss Docker 冒烟）**，反例 G1/G2/G4/G5 全绿。

## 独立回滚点
独立路由归位与读投影提交，解锁 Wave 3（`T15/T16/T17`）与 Wave 4（`T21`）四路并行。
