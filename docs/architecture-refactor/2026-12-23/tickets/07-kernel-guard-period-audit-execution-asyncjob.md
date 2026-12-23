# 07: 建立 `kernel/{guard,period,execution,asyncjob,audit}`（`ChangeOrigin`、`REQUIRES_NEW` 进度、`PAYLOAD_JSON` 恢复对账）

**所属波次**：Wave 1（技术底座、正交隔离与并发锁序收口）  
**拆分模式**：Wide Refactor — Expand  
**Blocked by**：`04`  
**执行 Provider**：`codex` / `gpt-6.3-astra`（`reasoningEffort: high`）  
**交叉 Review**：`antigravity` / `gemini-4-neon`  
**Status**：ready-for-agent

## What to build
1. **`bootstrap/JacksonAndAsyncConfig.java`**：集中管理统一 `ObjectMapper` 与有界 `taskExecutor` 线程池。
2. **`kernel.guard`（读写分离与 `ChangeOrigin`）**：
   - `MaterialContextReader`：单只读投影 SQL 加载不可变 `InstanceSnapshot`；
   - `ChangeOrigin` 枚举：`{ MANUAL_FILL, EXCEL_IMPORT, EXTERNAL_FETCH, FORMULA_CALC, UNIT_AGGREGATE, SCHEMA_MIGRATION }`（严禁从客户端请求体传入）；
   - `WritePolicy` 纯函数策略类：`verifyWritable(InstanceSnapshot, CurrentUser, boolean isSelfOrDescendant, ChangeOrigin, Integer expectedDataRev, Integer expectedBindingRev)`，精准落位 `AT80`（仅 `MANUAL_FILL/EXCEL_IMPORT/EXTERNAL_FETCH` 触发禁代填）与冻结/节点/乐观锁校验；
   - `kernel.guard.WriteGuardService` 组装以上能力，旧 `common/WriteGuardService.java` 保留薄委托过渡。
3. **`kernel.period`、`kernel.audit`、`kernel.execution`**：
   - `kernel.period.PeriodResolver` 承接期间解析（原 `module.task.PeriodResolver` 委托过渡）；
   - `kernel.audit.{AuditLogService,AuditLogRepository}` 严格 Append-Only 写 `OOS_PC_RPT_CHANGE_LOG`；
   - `kernel.execution.{ExecutionLedgerService,ExecutionRepository,ExecutionStageRepository}` 统一封装 `EXECUTION` / `EXEC_STAGE` / `EXEC_SOURCE` 读写（包含查询直接依赖某子实例的上级 `parentRelUnitGids` 方法供 Q5 使用）。
4. **`kernel.asyncjob`（落实 Q6 裁决）**：
   - 实现 `JobContext`、`ProgressReporter`（内部使用 `Propagation.REQUIRES_NEW` 独立短事务按每 500 行或 ≥1s 节流更新 `OOS_PC_RPT_ASYNC_JOB`）、`AsyncTaskHandler<C, R>`（带 `Optional<Long> resolveExecutionGid(Map<String, Object> payloadJson)`）；
   - 实现 `AsyncTaskDispatcher`：注入 `@Value("${report.async-threshold-rows:5000}")`，`<= threshold` 同步直调、`> threshold` 持久化 `PENDING`（强制把 `execGid` 写入 `PAYLOAD_JSON`）并在 `TransactionSynchronization#afterCommit` 后投递有界线程池，移除无用户快照的危险 `runAsync(Long, Supplier)` 重载；
   - 实现 `AsyncJobRecoveryRunner`：启动期扫描滞留 `PENDING/RUNNING` 作业，经 `resolveExecutionGid(payloadJson)` 对账 `OOS_PC_RPT_EXECUTION.EXEC_STATE`——`COMMITTED → COMPLETED(100%)`，其余 → `FAILED`。
   - 原 `module/job/{AsyncJobService,AuditLogService}` 桥接委托至 `kernel.*`；同步移除 `report.async-threshold-rows` 死配置豁免。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 3.3 节、第 3.4 节
- `docs/architecture-refactor/2026-12-23/plan-grilling-decisions.md`（Q6）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/bootstrap/JacksonAndAsyncConfig.java`（新增）
- `backend/src/main/java/com/pipeline/report/kernel/**`（新增）
- `backend/src/main/java/com/pipeline/report/common/WriteGuardService.java`（薄委托）
- `backend/src/main/java/com/pipeline/report/module/task/PeriodResolver.java`（薄委托）
- `backend/src/main/java/com/pipeline/report/module/job/{AsyncJobService,AuditLogService,JobAndAuditController}.java`
- `backend/src/test/java/com/pipeline/report/KernelAsyncAndRecoverySeamTest.java`（新增）

## 测试接缝（Seam）与验收标准
- [ ] **内核 Seam 测试先红后绿**：
  - `WritePolicy` 纯单测覆盖 `ChangeOrigin` 6 种来源的 `AT80` 行为、冻结豁免与节点只读；
  - `ProgressReporter` 独立 `REQUIRES_NEW` 事务可见性验证（外层事务未提交/回滚时进度已落库）；
  - **G3 孤儿作业恢复反例**：模拟停机残留两条 `RUNNING` 作业（底层 `EXECUTION` 分别为 `COMMITTED` 与 `PREVIEWED`），触发 `AsyncJobRecoveryRunner` 后分别准确转 `COMPLETED(100%)` 与 `FAILED`。
- [ ] 命令组 A 全绿（与 `T06` 文件零交集）。

## 独立回滚点
Expand 阶段旧 `WriteGuardService` / `AsyncJobService` / `AuditLogService` 仍可透传运行。
