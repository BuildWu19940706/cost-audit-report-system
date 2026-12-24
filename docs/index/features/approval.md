---
id: approval
title: 整表审批与取数资格
files:
  - frontend/src/domains/approval/api.ts
  - frontend/src/domains/approval/approval.test.ts
  - frontend/src/domains/approval/components/ApprovalHistoryTimeline.vue
  - frontend/src/domains/approval/index.ts
  - frontend/src/domains/approval/types.ts
  - frontend/src/domains/approval/views/ApprovalCenterView.vue
  - backend/src/main/java/com/pipeline/report/kernel/guard/ApprovalInstancePort.java
  - backend/src/main/java/com/pipeline/report/module/approval/ApprovalService.java
  - backend/src/main/java/com/pipeline/report/module/approval/application/ApprovalUseCase.java
  - backend/src/main/java/com/pipeline/report/module/approval/application/ReopenMaterialUseCase.java
  - backend/src/main/java/com/pipeline/report/module/approval/domain/ApprovalStateMachine.java
  - backend/src/main/java/com/pipeline/report/module/approval/domain/QualificationEvaluator.java
  - backend/src/main/java/com/pipeline/report/module/approval/facade/ApprovalFacade.java
  - backend/src/main/java/com/pipeline/report/module/approval/facade/ApprovalQualification.java
  - backend/src/main/java/com/pipeline/report/module/approval/facade/QualificationSnapshot.java
  - backend/src/main/java/com/pipeline/report/module/approval/infra/ApprovalActionRepository.java
  - backend/src/main/java/com/pipeline/report/module/approval/infra/ApprovalRoundRepository.java
  - backend/src/main/java/com/pipeline/report/module/approval/web/ApprovalController.java
  - backend/src/test/java/com/pipeline/report/ApprovalSeamTest.java
  - backend/src/test/java/com/pipeline/report/ApprovalStateMachineSeamTest.java
  - backend/src/test/java/com/pipeline/report/RouteAHardeningTest.java
  - frontend/src/views/approval/ApprovalCenterView.vue
  - frontend/src/views/fill/DataCompileView.vue
  - frontend/src/views/fill/MaterialWorkspaceView.vue
rules: [A01, A02, A03, A04, A05, A06, A07, A08, A09, A10, A11, A12, A13, AT14, AT15, AT22, AT65, AT66, AT67]
---

# 整表审批与取数资格

T25 前端迁移。审批中心通过 approvalApi 办理整表和批量审核，ApprovalHistoryTimeline 展示轮次记录。

## 职责与入口

从 `/compile` 或资料工作台提报，`/approvals` 办理审核。按资料实例统一流转，跨块、跨期共用轮次。全部审批 HTTP 入口归位于 `ApprovalController`，对外服务契约经 `ApprovalFacade` 暴露（`ApprovalService` 为零 SQL 薄兼容门面）。

## API

| HTTP | 路径 | 处理方法 |
|---|---|---|
| POST | `/api/v1/materials/batch-review` | `ApprovalController#batchReview` |
| POST | `/api/v1/materials/batch-submit` | `ApprovalController#batchSubmit` |
| GET | `/api/v1/materials/{relUnitGid}/approval-history` | `ApprovalController#approvalHistory` |
| POST | `/api/v1/materials/{relUnitGid}/freeze` | `MaterialFillController#freeze` |
| POST | `/api/v1/materials/{relUnitGid}/reopen` | `ApprovalController#reopen` |
| POST | `/api/v1/materials/{relUnitGid}/review` | `ApprovalController#review` |
| POST | `/api/v1/materials/{relUnitGid}/review-copied-aggregation` | `MaterialFillController#reviewCopiedAggregation` |
| POST | `/api/v1/materials/{relUnitGid}/submit` | `ApprovalController#submit` |
| POST | `/api/v1/materials/{relUnitGid}/unfreeze` | `MaterialFillController#unfreeze` |
| POST | `/api/v1/materials/{relUnitGid}/withdraw` | `ApprovalController#withdraw` |

## 规则、落点与易错点

- `ApprovalFacade` 为首次绑定与复制初始化独立草稿轮次。换版调用 `ApprovalUseCase#resetRound`，在绑定准备中、实例已锁且未冻结时按修订作废当前轮次，包括已完成轮次。查询资料换版不重置审批。

- 纯领域状态机 `ApprovalStateMachine` 集中声明合法节点、可写节点集 `{DRAFT, MGMT_FILL, LEGAL_FILL}`、管理/法人口径转移矩阵、三岗互斥规则、撤回与 `COMPLETED -> DRAFT` 重开规则；`QualificationEvaluator` 纯函数依据真实 `PASS` 动作快照与当前修订、绑定修订、业务状态及块完整性派生取数资格。
- 按 F08 与 AT65，`ApprovalUseCase#submit` 在持锁短事务内调用业务数据存在性检查（`hasAnyBusinessData`）并发复验并拒绝无数据且未声明的提报，`ApprovalStateMachineSeamTest` 与 `RouteAHardeningTest` 覆盖并发删除复验与声明后提报。无业务声明只免提报前强校验，不能绕过不完整汇总拦截。
- `ApprovalRoundRepository` 唯一写 `OOS_PC_RPT_APPROVAL_ROUND`，`ApprovalActionRepository` 严格 Append-Only 写 `OOS_PC_RPT_APPROVAL_ACTION`（严禁 UPDATE/DELETE），实例表摘要更新与重开冻结豁免统一收口至 `ApprovalInstancePort` / `FillInstanceFacade`。
- 三岗互斥仅统计本轮提报（`SUBMIT`）及审核段通过（`PASS` 且 `FROM_NODE IN ('MGMT_AUDIT', 'LEGAL_AUDIT')`）办理人，管理复核人可继续法人复核，避免标准三岗在法人复核死锁（`ApprovalSeamTest#standardThreeRolesCanCompleteMgmtAndLegalWithoutDeadlock`）。
- 批量逐实例独立原子提交并隔离失败。`ReopenMaterialUseCase#reopenCompleted` 承接已办结单表重开，必填原因并立即 CAS 失效旧轮次、追加 `REOPEN_RESET` 动作、新建 `DRAFT` 轮次并在整版本冻结下自动附带 `FREEZE_OVERRIDE=1` 豁免。

## 测试与关联卡片

`ApprovalStateMachineSeamTest` 覆盖全部节点流转、三岗互斥边界、F01 退回永久失效屏障、撤回未改数恢复资格、已办结重开豁免冻结与提报持锁并发复验；`ApprovalSeamTest` 覆盖退回原因、改数后重审、撤回、复核互斥和批量隔离。

相关流程见 [fill-workspace](fill-workspace.md)、[write-guard](write-guard.md)、[data-version](data-version.md)、[aggregate](aggregate.md)。调用方见 [API 索引](../generated/api.md)。

## 变更历史

- [CR-022 模板动态导出与空表声明](../../changes/CR-022-模板动态导出与空表声明.md)　未声明的空表拒绝提报，声明后仍走审批，声明本身不授予资格。

[CR-006](../../changes/CR-006-full-review-fixes.md)、[CR-010](../../changes/CR-010-监审任务周期类型与按周期分份.md)。

<!-- Wave 0 门禁基线同步：关联共享入口（MaterialController / MaterialWorkspaceView / BindingSettingView / TemplateDesignerDialog）经 P0-01/P0-02 修复及 TS noImplicitReturns 校准，本域业务规则无变更。 -->

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 T13 收口：拆分 ApprovalStateMachine / QualificationEvaluator 纯领域层、ApprovalRoundRepository / ApprovalActionRepository 单一归属仓储、ApprovalFacade、ApprovalUseCase / ReopenMaterialUseCase 与 ApprovalController，清零 approval 域表归属豁免。 -->

<!-- Wave 2 T14 同步：只读查询入口迁入 module.query（WorkspaceQueryService / WorkspaceQueryController），关联测试仅切换读入口调用，本域业务规则无变更。 -->
