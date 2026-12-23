# 09: 抽离零框架依赖纯领域引擎 `engine/{formula,period,grid}` 并补毫秒级纯单测（Expand）

**所属波次**：Wave 2（纯算法引擎抽离与标杆业务域拆解）  
**拆分模式**：Wide Refactor — Expand  
**Blocked by**：`08`  
**执行 Provider**：`codex` / `gpt-6.3-astra`（`reasoningEffort: high`）  
**交叉 Review**：`antigravity` / `gemini-4-neon`  
**Status**：ready-for-agent

## What to build
1. **`engine.formula`**：抽离无状态纯 Java 的 `FormulaExpressionEngine`、`AstEvaluator`（承接 `CalcAndValidateService#evalAst:979-1264`）与 `RuleDependencyGraph`（承接模板静态校验及运行期 `块 × 期间` 跨期 DAG 拓扑排序与成环精准定位）。
2. **`engine.period`**：抽离 `PeriodRuleCalculator`（纯期间计算与跨期相对 `OFFSET` 解析）。
3. **`engine.grid`**：抽离 `HeaderAssembler`、`DynamicHeaderExportResolver`、`CellPolicyEvaluator`（零 POI/Spring 依赖的纯表头树与单元格策略引擎）。
4. 原位置类（`module.calc.FormulaExpressionEngine`、`module.template.HeaderAssembler`、`module.excel.DynamicHeaderExportResolver`）保留薄委托以保持零编译破坏，立刻切断 `calc ↔ template` 包循环依赖。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 2.1 节、第 2.2 节、第 4.3 节、第 5.1 节（ARCH-02）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/engine/**`（新增）
- `backend/src/main/java/com/pipeline/report/module/calc/FormulaExpressionEngine.java`（委托桥接）
- `backend/src/main/java/com/pipeline/report/module/template/HeaderAssembler.java`（委托桥接）
- `backend/src/main/java/com/pipeline/report/module/excel/DynamicHeaderExportResolver.java`（委托桥接）
- `backend/src/test/java/com/pipeline/report/engine/**`（新增零 SpringContext 纯 JUnit 5 毫秒单测）

## 测试接缝（Seam）与验收标准
- [ ] 纯单测覆盖 `AstEvaluator`（普通加减空按 0、比例缺值/分母 0 为空、实填 0 保留、`BigDecimal` 精度）、`RuleDependencyGraph`（**G4 跨期 `OFFSET` 成环精确定位**）、`HeaderAssembler`、`CellPolicyEvaluator`。
- [ ] `ARCH-02` 验证 `..engine..` 零 Spring / JDBC / POI / `UserContext` 依赖。
- [ ] 命令组 A 全绿。

## 独立回滚点
纯算法抽离 + 薄委托，零数据库及行为变更风险。
