# 19: 重构 `module.task`（拆仓储与用例，换版迁移/版本复制全部经 Facade 协作，清零跨表直写）

**所属波次**：Wave 3（全量后端模块收官与长事务纯化）  
**拆分模式**：Wide Refactor — Migrate  
**Blocked by**：`17`  
**执行 Provider**：`acpRegistry_codebuddy_code` / `deepseek-v4-pro`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. **拆解 `TaskAndVersionService` 与 1,330 行 `TaskBindingService`**：
   - `infra/{TaskRepository,TaskScopeRepository,DataVersionRepository,MaterialCatalogRepository,TaskBindingRepository,MaterialScopeRepository,MigrationRepository}`（唯一操作 3.1 节表 #1~#8）；
   - `facade/TaskFacade`（对外只读任务/版本/绑定元数据）；
   - `application/{TaskScopeUseCase,DataVersionUseCase,BindingUseCase,RebindMigrationUseCase}`：
     - **彻底消除跨表直写**：新建/更新资料实例与复制/迁移维度/JSON明细/实体物理表行全部改调 `FillInstanceFacade` 与 `FillDataFacade`；
     - 审批轮次初始化与换版/复制重置全部改调 `ApprovalFacade`；
     - 取数方案兼容检查改调 `FetchProfileFacade`（消除直查 `OOS_PC_RPT_FETCH_PROFILE_ITEM`）；
     - 版本复制执行记录改调 `ExecutionLedgerService`；
   - `web/TaskController` 拆清请求/响应强类型 DTO（消除裸 `Map` 入参，并保证所有 GID 强类型防截断）。
2. 删除旧 `module/task/PeriodResolver.java` 桥接，更新 `task-scope`、`data-version`、`binding` 3 张卡片与 `table_ownership.json`。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 3.1 节（表 #1~#8）、第 3.2 节

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/module/task/**`
- `backend/src/test/java/com/pipeline/report/TaskRebindAndCopySeamTest.java`（新增）
- `docs/index/features/{task-scope,data-version,binding}.md`
- `tools/index/table_ownership.json`（移除 `task` 豁免）

## 测试接缝（Seam）与验收标准
- [ ] `TaskRebindAndCopySeamTest` 覆盖首次绑定、换版预检（19 位 GID `frozenBlockers` 字符串化）、换版精确 `BigDecimal` 迁移（G5）、版本复制经 Facade 原子落库。
- [ ] 命令组 A 全绿（与 `T18`/`T22` 零文件交集）。

## 独立回滚点
独立模块 commit，所有 `/api/v1/tasks/**` 与绑定接口 100% 兼容。
