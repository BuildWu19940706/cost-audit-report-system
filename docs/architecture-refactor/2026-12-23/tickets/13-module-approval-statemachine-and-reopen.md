# 13: 收口 `module.approval`（`ApprovalFacade`、`ApprovalStateMachine`、`QualificationEvaluator`、`ReopenMaterialUseCase`）

**所属波次**：Wave 2（纯算法引擎抽离与标杆业务域拆解）  
**拆分模式**：Module Deep Refactor  
**Blocked by**：`12`  
**执行 Provider**：`codex` / `gpt-6.3-astra`（`reasoningEffort: high`）  
**交叉 Review**：`antigravity` / `gemini-4-neon`  
**Status**：ready-for-agent

## What to build
1. **显式状态机与资格域（`module/approval/domain/`，零 Spring/JDBC）**：
   - `ApprovalStateMachine`：集中声明合法节点、可写节点集 `{DRAFT, MGMT_FILL, LEGAL_FILL}`、管理/法人口径转移矩阵、三岗互斥规则（填报与初审可兼任，复核排除本轮全部提报人与通过审核人）、撤回与 `COMPLETED -> DRAFT` 重开转移规则；
   - `QualificationEvaluator`：严格依据真实 `PASS` 动作快照与当前修订/业务状态派生取数资格（含不完整汇总拒止与撤回未改数恢复资格）。
2. **单一归属仓储与 Facade**：
   - `infra/ApprovalRoundRepository`（唯一写 `OOS_PC_RPT_APPROVAL_ROUND`）；
   - `infra/ApprovalActionRepository`（严格 Append-Only 写 `OOS_PC_RPT_APPROVAL_ACTION`）；
   - `facade/ApprovalFacade`（暴露资格批量评估、初始化轮次、换版/复制重置轮次供 `query` / `task` / `aggregate` 调用）。
3. **承接已办结重开并收口 `ApprovalController`（落实 Q4）**：
   - `application/ReopenMaterialUseCase` 承接原 `MaterialFillService#reopenCompleted`，遵循 **Q4 单向方向 `module.approval -> module.fill.facade`**，通过 `FillInstanceFacade` 锁实例 → 写轮次/动作 → 调 `FillInstanceFacade#applyReopenFreezeOverride`；
   - `application/ApprovalUseCase` 的 `submit` 在 `FillInstanceFacade` 持锁短事务内调用 `FillDataFacade#hasAnyBusinessData` 并通过 `FillInstanceFacade#updateApprovalPointer` 更新实例上报计数；
   - 新增 `web/ApprovalController`（承接原 `MaterialController` 的 `submit`/`review`/`withdraw`/`approval-history`/`reopen`/`batch-submit`/`batch-review` 端点，URL 100% 不变），删除 `MaterialFillService#reopenCompleted` 与 `MaterialController` 对应审批方法。
   - 更新 `docs/index/features/approval.md` 并清零 `approval` 域 `table_ownership.json` 豁免。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 1.4 节、第 3.3 节、第 4.2 节
- `docs/architecture-refactor/2026-12-23/plan-grilling-decisions.md`（Q4、Q5）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/module/approval/**`
- `backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java`（仅删 `reopenCompleted`）
- `backend/src/main/java/com/pipeline/report/module/fill/MaterialController.java`（仅删已迁至 `ApprovalController` 的 7 个端点）
- `backend/src/test/java/com/pipeline/report/ApprovalStateMachineSeamTest.java`（新增）
- `docs/index/features/approval.md`
- `tools/index/table_ownership.json`（清零 `approval` 豁免）

## 测试接缝（Seam）与验收标准
- [ ] `ApprovalStateMachineSeamTest` 覆盖全部节点流转、三岗互斥边界、F01 退回永久失效屏障、已办结重开豁免冻结、提报持锁 `hasData` 并发复验。
- [ ] `module.approval` 仅单向依赖 `module.fill.facade`，`ARCH-02/03/04` 零违规；命令组 A 全绿。

## 独立回滚点
独立审批域重构 commit，HTTP 路由与动作表契约 100% 兼容。
