---
id: task-scope
title: 监审任务与单位范围
files:
  - frontend/src/domains/task/api.ts
  - frontend/src/domains/task/index.ts
  - frontend/src/domains/task/types.ts
  - frontend/src/domains/task/views/TaskOrgView.vue
  - backend/src/main/java/com/pipeline/report/module/task/application/TaskScopeUseCase.java
  - backend/src/main/java/com/pipeline/report/module/task/infra/TaskRepository.java
  - backend/src/main/java/com/pipeline/report/module/task/infra/TaskScopeRepository.java
  - backend/src/main/java/com/pipeline/report/module/task/facade/TaskFacade.java
  - backend/src/main/java/com/pipeline/report/module/task/web/TaskDtos.java
  - backend/src/test/java/com/pipeline/report/TaskRebindAndCopySeamTest.java
  - backend/src/main/java/com/pipeline/report/kernel/period/PeriodCalculator.java
  - backend/src/main/java/com/pipeline/report/module/query/web/MetaQueryController.java
  - frontend/src/views/task/TaskOrgView.vue
  - backend/src/main/java/com/pipeline/report/module/task/web/TaskController.java
  - backend/src/main/java/com/pipeline/report/module/task/TaskAndVersionService.java
  - backend/src/main/java/com/pipeline/report/kernel/period/PeriodResolver.java
  - backend/src/main/java/com/pipeline/report/common/WriteGuardService.java
  - backend/src/main/java/com/pipeline/report/adapter/OrgAdapter.java
  - backend/src/test/java/com/pipeline/report/Cr006ScopeArchivalTest.java
  - backend/src/test/java/com/pipeline/report/Cr010PeriodResolverTest.java
rules: [S01, S03, S09, G01, AT63, AT84]
---

# 监审任务与单位范围

T25 前端迁移。任务范围视图通过 taskApi 加载和更新单位范围。

## 职责与入口

`/tasks` 展示监审任务和任务单位范围。`/bindings` 另行设置各资料的编报单位。

## API

| HTTP | 路径 | 处理方法 |
|---|---|---|
| GET | `/api/v1/orgs/manageable` | `MetaQueryController#manageableOrgs` |
| GET | `/api/v1/orgs/tree` | `MetaQueryController#orgTree` |
| GET | `/api/v1/tasks` | `TaskController#listTasks` |
| GET | `/api/v1/tasks/{taskGid}/scopes` | `TaskController#listScopes` |
| PATCH | `/api/v1/tasks/{taskGid}/scopes/{compId}` | `TaskController#updateScope` |

## 规则、落点与易错点

- 任务、版本与绑定元数据由 `TaskFacade` 返回不可变快照。读取快照不创建默认资料。HTTP 入口使用 `TaskDtos`，所有 GID 以字符串传输。

- `TaskScopeUseCase#updateTaskScope` 按任务与单位变更下发或锁定状态，未提供变更项或单位不存在时拒绝。任务表 `OOS_PC_AUDIT_TASKS`，范围表 `OOS_PC_AUDIT_TASK_SCOPE`。
- 组织来自 `OrgAdapter`。`WriteGuardService#requireTaskAndBindingActive` 另查任务归档、下发、锁定和资料有效范围。移出资料范围时保留原数据。
- `PeriodRuleCalculator#allowedPeriods` 当前仅支持年度。整期只取末年，分份按起止年展开。

## 测试与关联卡片

`Cr010PeriodResolverTest` 核对年份边界。`Cr006ScopeArchivalTest` 检查资料范围移出与恢复，任务锁定另验写入口。

相关流程见 [binding](binding.md)、[data-version](data-version.md)、[write-guard](write-guard.md)。调用方见 [API 索引](../generated/api.md)。

## 变更历史

[CR-006](../../changes/CR-006-full-review-fixes.md)、[CR-010](../../changes/CR-010-监审任务周期类型与按周期分份.md)。

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->
