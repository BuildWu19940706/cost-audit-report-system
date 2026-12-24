---
id: job-audit
title: 异步作业与变更审计
files:
  - backend/src/main/java/com/pipeline/report/kernel/audit/AuditTrailService.java
  - backend/src/main/java/com/pipeline/report/kernel/execution/ExecutionRepository.java
  - backend/src/test/java/com/pipeline/report/RouteAHardeningTest.java
  - frontend/src/views/audit/AuditLogView.vue
  - frontend/src/domains/job/index.ts
  - frontend/src/domains/job/types.ts
  - frontend/src/domains/job/api.ts
  - frontend/src/domains/job/composables/useJobPoller.ts
  - frontend/src/domains/job/composables/useJobPoller.test.ts
  - frontend/src/domains/job/views/AuditLogView.vue
  - backend/src/main/java/com/pipeline/report/module/job/JobAndAuditController.java
  - backend/src/main/java/com/pipeline/report/module/job/AsyncJobService.java
  - backend/src/main/java/com/pipeline/report/module/job/AuditLogService.java
  - backend/src/main/java/com/pipeline/report/module/fetch/web/FetchExecutionController.java
  - backend/src/main/java/com/pipeline/report/module/fetch/FetchExecutionService.java
  - backend/src/main/java/com/pipeline/report/kernel/asyncjob/AsyncTaskDispatcher.java
  - backend/src/main/java/com/pipeline/report/kernel/asyncjob/AsyncJobRecoveryRunner.java
  - backend/src/main/java/com/pipeline/report/kernel/asyncjob/ThrottledJobProgressReporter.java
  - backend/src/main/java/com/pipeline/report/kernel/audit/AuditLogService.java
  - backend/src/main/java/com/pipeline/report/kernel/audit/AuditLogRepository.java
  - backend/src/main/java/com/pipeline/report/kernel/execution/ExecutionLedgerService.java
  - backend/src/test/java/com/pipeline/report/KernelAsyncAndRecoverySeamTest.java
rules: [T07, V05, G03, G05, AT84]
---

# 异步作业与变更审计

T14 同步说明　明细取数的异步入口已迁入 `FetchExecutionController#previewFetch`（经 `AsyncJobRepository` + `AsyncTaskDispatcher` 创建并投递异步作业）；原 `/query-reports/*` 已迁至 `QueryReportController`。填报写入与行级变更审计在同一事务中完成，多单位保存失败时一并回滚。

## 职责与入口

`/audit-logs` 提供日志筛选与作业刷新。`JobAndAuditController` 中的查询资料端点另见查询卡。

## API

| HTTP | 路径 | 处理方法 |
|---|---|---|
| GET | `/api/v1/audit-logs` | `JobAndAuditController#listAuditLogs` |
| GET | `/api/v1/jobs` | `JobAndAuditController#listJobs` |
| GET | `/api/v1/jobs/{jobGid}` | `JobAndAuditController#getJob` |

## 规则、落点与易错点

- 版本复制通过 `ExecutionLedgerService#findRequest` 校验请求哈希并回放结果。任务配置通过 `AuditTrailService` 追加审计，与业务写入共享事务。

- `FetchExecutionController#previewFetch` 仅在明细 `directCommit=true` 且来源行数大于 5000 时创建 `FETCH_COMMIT` 作业，返回 `ASYNC` 和 `asyncJobGid`。5000 行仍同步提交。该判断直接使用常量。
- `AsyncJobService#runAsync` 传入调用人快照，执行后清理用户上下文。`OOS_PC_RPT_ASYNC_JOB` 由 PENDING 经 RUNNING 进入 COMPLETED 或 FAILED。查看最终结果后再判定业务成功。
- `AuditLogService#record` 写 `OOS_PC_RPT_CHANGE_LOG`，`queryLogs` 按任务、实例、对象类型等检索。执行记录、作业进度、业务变更是三类不同证据；`OOS_PC_RPT_CHANGE_LOG` 与 `OOS_PC_RPT_APPROVAL_ACTION` 受表归属门禁的 Append-Only 红线约束（见 [ADR-0002](../../adr/0002-module-boundaries-and-table-ownership.md)）。
- 取数与换版审计：`FetchExecutionService#commitFetch` 在提交前核验 `OOS_PC_RPT_EXEC_STAGE.PAYLOAD_HASH` 完整性，`FETCH_COMMIT` 仍记录取数提交；`CLEAR_FIELDS_WRITE` 空集按保留执行时不产生删除审计；换版删除整块与实体列迁移分别写 `MIGRATE_BLOCK_DELETE`、`MIGRATE_ENTITY_ROW`（CR-018）。

## 测试与关联卡片

`RouteAHardeningTest` 验证作业跨单位访问隔离。手工边界用例见[验证矩阵](../../核心功能验证矩阵.md) D1。需用可控来源分别验证 5000、5001 行及失败后的状态，现有取数测试不能证明异步全链路通过。

相关流程见 [fetch](fetch.md)、[write-guard](write-guard.md)、[query-material](query-material.md)。调用方见 [API 索引](../generated/api.md)。

## 变更历史

- [CR-018 验收整改第一批：取数空集、计算空值、汇总重算与换版迁移](../../changes/CR-018-验收整改第一批数据正确性修复.md)：空集保留不产生删除审计，换版删除整块/实体迁移留痕
- [CR-010 监审任务周期类型与按周期分份](../../changes/CR-010-监审任务周期类型与按周期分份.md)。

<!-- Wave 0 门禁基线同步：关联共享入口（MaterialController / MaterialWorkspaceView / BindingSettingView / TemplateDesignerDialog）经 P0-01/P0-02 修复及 TS noImplicitReturns 校准，本域业务规则无变更。 -->

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 T13 同步：关联共享入口 MaterialController 与 RouteAHardeningTest 已对齐审批域收口，本域业务规则无变更。 -->

<!-- Wave 2 T14 同步：JobAndAuditController 已迁出 /query-reports/* 至 QueryReportController，FetchExecutionService 同步清理重复 import。 -->

<!-- Wave 3 T17 同步：FetchCommitUseCase 注册为 FETCH_COMMIT AsyncTaskHandler 并接入 AsyncTaskDispatcher（5000 行阈值 + ProgressReporter + resolveExecutionGid 孤儿对账），FetchExecutionController 与 FetchExecutionService 已收口委托。 -->

<!-- Wave 4 T23 同步：前端异步作业轮询与审计日志迁入 domains/job/（公开桶 index.ts 导出 useJobPoller 供 domains/fill 合法导入，终态按 WorkspaceKey 一致性防过期刷新并自动清理定时器），旧 views/audit/AuditLogView.vue 保留为薄包装入口。 -->
