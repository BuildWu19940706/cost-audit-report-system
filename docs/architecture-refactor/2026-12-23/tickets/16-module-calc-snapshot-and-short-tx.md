# 16: 拆解 `module.calc`（无锁快照装载 + `engine.formula` 纯求值 + 短事务经 `FillInstanceFacade` 落库，G4）

**所属波次**：Wave 3（全量后端模块收官与长事务纯化）  
**拆分模式**：Module Deep Refactor  
**Blocked by**：`14`  
**执行 Provider**：`codex` / `gpt-6.3-astra`（`reasoningEffort: high`）  
**交叉 Review**：`antigravity` / `gemini-4-neon`  
**Status**：ready-for-agent

## What to build
1. **拆解 2,086 行 `CalcAndValidateService`**：
   - `facade/CalcFacade`：对外暴露 `executeCalculateInLockedTx`（供 `module.aggregate` 在同一短事务内联动重算）与 `executeValidate`；
   - `infra/CalcSnapshotLoader`（只读无写锁）：一次性批量装载本表及跨表/跨期/跨单位引用快照与初始 `expectedDataRev`（经 `TemplateFacade`、`FillDataFacade`、`ApprovalFacade`）；
   - `application/{CalculateUseCase,ValidateUseCase,ValidationSourcePreviewUseCase}`：在事务外调用 `engine.formula`（`RuleDependencyGraph` + `AstEvaluator`）完成全部求值与规则判断；进入 `TransactionTemplate` 短事务通过 `FillInstanceFacade` 加锁并核对 `expectedDataRev` 无并发漂移后，经 `FillDataFacade` 落库计算结果与更新 `BLOCK_STATE_JSON.validatedDataRev`（彻底清除 `calc` 直写 `OOS_PC_SOURCE_IND_REL_UNIT`）；
   - `web/CalcController` 升级强类型 DTO，删除旧 `CalcAndValidateService.java` 与 `FormulaExpressionEngine.java` 桥接。
2. 更新 `calc-validate` 卡片并移除 `table_ownership.json` 中 `calc` 的历史豁免。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 3.4 节、第 4.3 节、第 5.4 节（G4）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/module/calc/**`
- `backend/src/test/java/com/pipeline/report/CalcSnapshotAndCycleG4Test.java`（新增）
- `docs/index/features/calc-validate.md`
- `tools/index/table_ownership.json`（移除 `calc` 豁免）

## 测试接缝（Seam）与验收标准
- [ ] **G4 计算与校验反例先红后绿**：跨期 `OFFSET` 成环精确定位、空值 vs 实填 `0`、人工覆盖保护、计算求值期外部并发改数触发 `REV_CONFLICT` 拒止；断言求值期零活动事务。
- [ ] 命令组 A 全绿（与 `T15`/`T17`/`T21` 零文件交集）。

## 独立回滚点
独立模块 commit，计算与溯源响应格式 100% 兼容。
