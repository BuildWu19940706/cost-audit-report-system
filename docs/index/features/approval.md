---
id: approval
title: 整表审批与取数资格
files:
  - backend/src/test/java/com/pipeline/report/RouteAHardeningTest.java
  - frontend/src/views/approval/ApprovalCenterView.vue
  - frontend/src/views/fill/DataCompileView.vue
  - frontend/src/views/fill/MaterialWorkspaceView.vue
  - backend/src/main/java/com/pipeline/report/module/fill/MaterialController.java
  - backend/src/main/java/com/pipeline/report/module/approval/ApprovalService.java
  - backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java
  - backend/src/test/java/com/pipeline/report/ApprovalSeamTest.java
rules: [A01, A02, A03, A04, A05, A06, A07, A08, A09, A10, A11, A12, A13, AT14, AT15, AT22, AT65, AT66, AT67]
---

# 整表审批与取数资格

## 职责与入口

从 `/compile` 或资料工作台提报，`/approvals` 办理审核。按资料实例统一流转，跨块、跨期共用轮次。

## API

| HTTP | 路径 | 处理方法 |
|---|---|---|
| POST | `/api/v1/materials/batch-review` | `MaterialController#batchReview` |
| POST | `/api/v1/materials/batch-submit` | `MaterialController#batchSubmit` |
| GET | `/api/v1/materials/{relUnitGid}/approval-history` | `MaterialController#approvalHistory` |
| POST | `/api/v1/materials/{relUnitGid}/freeze` | `MaterialFillController#freeze` |
| POST | `/api/v1/materials/{relUnitGid}/reopen` | `MaterialController#reopen` |
| POST | `/api/v1/materials/{relUnitGid}/review` | `MaterialController#review` |
| POST | `/api/v1/materials/{relUnitGid}/review-copied-aggregation` | `MaterialFillController#reviewCopiedAggregation` |
| POST | `/api/v1/materials/{relUnitGid}/submit` | `MaterialController#submit` |
| POST | `/api/v1/materials/{relUnitGid}/unfreeze` | `MaterialFillController#unfreeze` |
| POST | `/api/v1/materials/{relUnitGid}/withdraw` | `MaterialController#withdraw` |

## 规则、落点与易错点

- 按 F08 与 AT65，`ApprovalService#submit` 拒绝无数据且未声明的提报，`RouteAHardeningTest` 覆盖声明后提报。无业务声明只免提报前强校验，不能绕过不完整汇总拦截。
- `ApprovalService#submit`、`review`、`withdraw` 管理节点。管理审核后进入管理复核，再转法人填报，法人审核、复核后办结。初始选法人口径可直接进入法人审核。仅待管理审核或待法人审核可申请撤回。
- `OOS_PC_RPT_APPROVAL_ROUND` 记录轮次，`OOS_PC_RPT_APPROVAL_ACTION` 记录动作。三岗互斥仅统计本轮提报（`SUBMIT`）及审核段通过（`PASS` 且 `FROM_NODE IN ('MGMT_AUDIT', 'LEGAL_AUDIT')`）办理人，管理复核人可继续法人复核，避免标准三岗在法人复核死锁（`ApprovalSeamTest#standardThreeRolesCanCompleteMgmtAndLegalWithoutDeadlock`）。`evaluateQualifications` 取本轮管理复核或法人审核最新通过凭据，比较模板版本、绑定修订、数据修订与业务状态。失效轮次和不完整汇总不合格。
- 批量逐实例反馈。`MaterialFillService#setSingleFreeze` 解冻时保留节点和资格，`MaterialFillService#reopenCompleted` 要求原因并立即作废旧轮次、退回草稿，版本冻结见数据版本卡。

## 测试与关联卡片

`ApprovalSeamTest` 覆盖退回原因、改数后重审、撤回、复核互斥和批量隔离。验收时分别断言流程节点和资格。

相关流程见 [fill-workspace](fill-workspace.md)、[write-guard](write-guard.md)、[data-version](data-version.md)、[aggregate](aggregate.md)。调用方见 [API 索引](../generated/api.md)。

## 变更历史

- [CR-022 模板动态导出与空表声明](../../changes/CR-022-模板动态导出与空表声明.md)　未声明的空表拒绝提报，声明后仍走审批，声明本身不授予资格。

[CR-006](../../changes/CR-006-full-review-fixes.md)、[CR-010](../../changes/CR-010-监审任务周期类型与按周期分份.md)。

<!-- Wave 0 门禁基线同步：关联共享入口（MaterialController / MaterialWorkspaceView / BindingSettingView / TemplateDesignerDialog）经 P0-01/P0-02 修复及 TS noImplicitReturns 校准，本域业务规则无变更。 -->

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->
