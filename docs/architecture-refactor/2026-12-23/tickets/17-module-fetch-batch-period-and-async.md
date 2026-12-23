# 17: 重构 `module.fetch`（修复 `batchFetch` 分份必传 `periodKey`、接入 `AsyncTaskDispatcher` 与 5000 行阈值，G3）

**所属波次**：Wave 3（全量后端模块收官与长事务纯化）  
**拆分模式**：Module Deep Refactor  
**Blocked by**：`14`  
**执行 Provider**：`acpRegistry_codebuddy_code` / `deepseek-v4-pro`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. **模块拆解与仓储收口**：
   - `facade/FetchProfileFacade`（暴露取数方案锁定与版本兼容检查供 `module.task` 与 `module.query` 使用）；
   - `infra/FetchProfileRepository`（唯一操作 `OOS_PC_RPT_FETCH_PROFILE` 与 `OOS_PC_RPT_FETCH_PROFILE_ITEM`）；
   - `application/{FetchProfileUseCase,FetchPreviewUseCase,FetchCommitUseCase,BatchFetchUseCase}`：全部执行台账读写改经 `ExecutionLedgerService`，业务落库改经 `FillInstanceFacade` + `FillDataFacade`（保留事务外分页拉取与 500 行分批暂存样板）。
2. **修复 P1-03（分份批取期间与 5000 行阈值打通）**：
   - `FetchExecutionController#batchFetch` 接收并透传 `periodKey`（消除原 `MaterialController:358` 硬编码 `null` 导致分份批取必败）；
   - 接入 `kernel.asyncjob.AsyncTaskDispatcher`（注册 `FETCH_COMMIT` `AsyncTaskHandler`，`sourceRows <= ${report.async-threshold-rows:5000}` 同步执行、`> 5000` 异步投递并经 `ProgressReporter` 实时上报进度），逐项返回 `{ status: "COMMITTED" | "ASYNC", execGid, asyncJobGid }`。
3. 升级 `FetchProfileController` / `FetchExecutionController` 强类型 DTO，更新 `fetch` 卡片与 `table_ownership.json`。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 1.3 节（P1-03）、第 3.4 节、第 5.4 节（G3）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/module/fetch/**`
- `backend/src/test/java/com/pipeline/report/FetchBatchAndThresholdG3Test.java`（新增）
- `docs/index/features/fetch.md`
- `tools/index/table_ownership.json`（移除 `fetch` 豁免）

## 测试接缝（Seam）与验收标准
- [ ] **G3 完整反例先红后绿**：5,000 行同步 vs 5,001 行异步落库结果完全一致且进度递增；分份资料批量取数传 `periodKey` 成功、漏传清晰报 `PERIOD_REQUIRED`；预览后换版提交被拒止；**`ARCH-08` 验证 `ExternalFetchPort` 拉取期零活动事务**。
- [ ] 命令组 A 全绿（与 `T15`/`T16`/`T21` 零文件交集）。

## 独立回滚点
独立模块 commit，解锁前端 `T23` 联调批取期间契约。
