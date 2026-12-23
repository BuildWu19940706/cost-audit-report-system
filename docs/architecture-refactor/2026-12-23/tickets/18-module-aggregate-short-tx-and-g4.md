# 18: 重构 `module.aggregate`（前置组织树移出锁外、持锁复验资格、保持汇总与联动重算同短事务原子性，G4）

**所属波次**：Wave 3（全量后端模块收官与长事务纯化）  
**拆分模式**：Module Deep Refactor  
**Blocked by**：`16`  
**执行 Provider**：`codex` / `gpt-6.3-astra`（`reasoningEffort: high`）  
**交叉 Review**：`antigravity` / `gemini-4-neon`  
**Status**：ready-for-agent

## What to build
1. 拆解 `module/aggregate/` 为 `web/AggregateController`（强类型 DTO）+ `application/{AggregateCandidateUseCase,AggregatePreviewUseCase,ExecuteAggregateUseCase}` + `domain/DimensionAggregator`（纯函数零框架依赖）。
2. **严格遵守蓝图 3.4 节铁律三**：
   - 在事务外预取组织树、校验上下级祖先/后代冲突；
   - 进入短事务后通过 `FillInstanceFacade` 按 `REL_UNIT_GID` 升序锁定目标与来源实例，锁后复验全部来源最新取数资格（`ApprovalFacade`）与 `DATA_REV`；
   - 通过 `FillDataFacade` 写入汇总维度数据、经 `ExecutionLedgerService` 记录 `EXECUTION` + `EXEC_SOURCE` 血缘，并**在同一短事务内调用 `CalcFacade#executeCalculateInLockedTx` 完成本表联动公式重算**，任一步骤抛异常整体回滚，杜绝半成品对外可见。
3. 彻底消除 `UnitAggregationService` 对 `OOS_PC_SOURCE_IND_REL_UNIT` / `EXECUTION` / `EXEC_SOURCE` 的直写，更新 `aggregate` 卡片与 `table_ownership.json`。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 3.4 节（铁律三）、第 5.4 节（G4）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/module/aggregate/**`
- `backend/src/test/java/com/pipeline/report/AggregateAtomicRollbackG4Test.java`（新增）
- `docs/index/features/aggregate.md`
- `tools/index/table_ownership.json`（移除 `aggregate` 豁免）

## 测试接缝（Seam）与验收标准
- [ ] **G4 汇总原子回滚反例先红后绿**：注入联动公式重算异常，验证目标表维度数据、实例 `DATA_REV`、血缘 `EXEC_SOURCE` 与取数资格全部精确回滚至汇总前状态；验证不完整汇总仍不可提报。
- [ ] 命令组 A 全绿（与 `T19`/`T22` 零文件交集）。

## 独立回滚点
独立模块 commit，汇总结果与血缘契约 100% 兼容。
