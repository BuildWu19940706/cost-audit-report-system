---
id: calc-validate
title: 计算与校验引擎及溯源预览
files:
  - backend/src/main/java/com/pipeline/report/module/calc/application/CalcFacadeService.java
  - backend/src/main/java/com/pipeline/report/module/calc/application/CalculateUseCase.java
  - backend/src/main/java/com/pipeline/report/module/calc/application/EvaluationBoundary.java
  - backend/src/main/java/com/pipeline/report/module/calc/application/ValidateUseCase.java
  - backend/src/main/java/com/pipeline/report/module/calc/application/ValidationSourcePreviewUseCase.java
  - backend/src/main/java/com/pipeline/report/module/calc/domain/CalculationOrder.java
  - backend/src/main/java/com/pipeline/report/module/calc/domain/FormulaInputs.java
  - backend/src/main/java/com/pipeline/report/module/calc/domain/SourceValues.java
  - backend/src/main/java/com/pipeline/report/module/calc/facade/CalcFacade.java
  - backend/src/main/java/com/pipeline/report/module/calc/infra/CalcSnapshotLoader.java
  - backend/src/main/java/com/pipeline/report/module/calc/infra/ScopedDetailReader.java
  - backend/src/main/java/com/pipeline/report/module/fill/facade/FillInstanceFacade.java
  - backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java
  - backend/src/main/java/com/pipeline/report/module/fill/infra/MaterialInstanceRepository.java
  - backend/src/test/java/com/pipeline/report/CalcSnapshotAndCycleG4Test.java
  - backend/src/main/java/com/pipeline/report/engine/formula/FormulaExpressionEngine.java
  - backend/src/test/java/com/pipeline/report/engine/formula/FormulaExpressionEngineTest.java
  - backend/src/main/java/com/pipeline/report/engine/formula/AstEvaluator.java
  - backend/src/test/java/com/pipeline/report/engine/formula/AstEvaluatorTest.java
  - backend/src/main/java/com/pipeline/report/engine/formula/RuleDependencyGraph.java
  - backend/src/test/java/com/pipeline/report/engine/formula/RuleDependencyGraphTest.java
  - backend/src/main/java/com/pipeline/report/engine/period/PeriodRuleCalculator.java
  - backend/src/test/java/com/pipeline/report/engine/period/PeriodRuleCalculatorTest.java
  - backend/src/main/java/com/pipeline/report/module/calc/CalcAndValidateService.java
  - backend/src/main/java/com/pipeline/report/module/calc/FormulaExpressionEngine.java
  - backend/src/main/java/com/pipeline/report/common/ValidationIssue.java
  - backend/src/main/java/com/pipeline/report/module/calc/web/CalcController.java
  - backend/src/main/java/com/pipeline/report/kernel/period/PeriodResolver.java
  - frontend/src/domains/fill/views/MaterialWorkspaceView.vue
  - backend/src/test/java/com/pipeline/report/Cr010PeriodSplitTest.java
  - backend/src/test/java/com/pipeline/report/Cr014CalcRuleDedupTest.java
  - backend/src/test/java/com/pipeline/report/CalcAndValidateSeamTest.java
  - backend/src/test/java/com/pipeline/report/CalcFormulaAndOrgScopeTest.java
rules: [AT04, AT05, AT06, AT07, AT55, AT56, AT75, AT76, AT77, AT78, AT81, AT84, AT88, C01, C02, C03, C04, C05, C06, C07, C08, C09, C10, C12, C13, C14, R64]
---

# 计算与校验引擎及溯源预览

## 职责
执行模板计算规则与整表校验规则，支持 `IF`/逻辑/数学受限公式、跨单位来源范围 `orgScope`（含实时穿透未审核提醒与大明细 SQL 下推聚合）、多比较符容差校验及不通过数据溯源预览。

## 入口
- 工作台：`MaterialWorkspaceView.vue#runCalc`、`runValidate`、`openSourcePreview`

## API
| HTTP | 路径 | 处理方法 |
|---|---|---|
| POST | `/api/v1/materials/{relUnitGid}/calculate` | `CalcController#calculate` |
| POST | `/api/v1/materials/{relUnitGid}/validate` | `CalcController#validate` |
| POST | `/api/v1/materials/{relUnitGid}/validate/source-preview` | `CalcController#previewValidationSource` |

## 后端核心符号

- `CalcController` 使用请求和响应 Record。计算、校验及来源预览分别调用独立用例。旧 `CalcAndValidateService` 和 `FormulaExpressionEngine` 仅保留委托和异常兼容，待 T20 清理。
- `CalculateUseCase#executeCalculate` 与 `ValidateUseCase#executeValidate` 先鉴权并捕获实例数据、绑定修订及模板版本。即使请求未带修订号，写回时也必须复核快照修订。
- `EvaluationBoundary#evaluate` 在无活动事务时执行拓扑规划和纯内存求值。`CalcFacade#executeCalculateInLockedTx` 供汇总联动，在调用方连接上读取未提交的汇总数据，暂停事务执行纯计算，恢复后与汇总共同提交或回滚。挂起事务不会释放调用方已持有的锁。
- `FillInstanceLockCoordinator#withLockedInstances` 在短事务中加锁、重验修订、节点、冻结和绑定。数据漂移抛 `REV_CONFLICT`。`FillDataFacade#saveGeneratedBlockData` 按块写回，来源固定为 `FORMULA_CALC`。`mergeBlockStatesWithoutRevBump` 从持锁后的最新状态合并血缘或校验字段，不额外升修订，不覆盖并发写入的待更新标志。只读校验仅返回结果。
- `AstEvaluator#evaluate` 基于行值和来源快照求值。结构化除法沿用 18 位有效数字，文本公式沿用 DECIMAL128。
- `RuleDependencyGraph#templateOrder` 按块、项目和字段排序，`periodOrder` 按块与期间排序，报错仅列出闭环。相对期间由 `PeriodRuleCalculator#resolveRelativePeriods` 计算，偏移越界读空。
- `FormulaExpressionEngine#evaluateNumeric` / `validateSyntax` / `collectIdentifiers`：递归下降受限公式求值、发布前语法预检与标识符采集。
- `CalcSnapshotLoader.Snapshot#prepare`：按 `orgScope`（`SELF` / `SELF_AND_DESCENDANTS` / `DIRECT_CHILDREN` / `LEAF_DESCENDANTS`）解析跨单位与跨表来源，大明细 `SUM`/`COUNT` 下推数据库 SQL 或流式聚合。
- `ValidationSourcePreviewUseCase#previewValidationSource`：按 `ValidationIssue.sources` 分页预览涉及报表与下级明细行。

## 未声明标识符检查（CR-006）
- `collectIdentifiers` 在语法模式下采集变量名，排除函数名与 `true/false/null`，字符串字面量内容不参与（不用正则）。
- `TemplateService#checkDraft` 新增 `UNDECLARED_IDENTIFIER`（BLOCKING）：公式引用的名字必须来自规则 `sources[].alias` 或本块 `fieldCode`（运行时默认注入当前行字段），否则阻断发布并列出未声明变量与已声明清单。
- **运行时不改**：未知标识符仍按空值策略处理，避免存量模板批量计算失败。

## 纵向合计口径（CR-006）
- `orgScope=SELF` 的纵向汇总按规则用途区分：`CALC` 规则**排除当前行**（维度块按 `itemKey`、明细块按 `recordKey`，由 `FormulaInputs#evaluate` 按规则用途区分），避免本行被重复计入合计。
- `VALIDATE` 规则**保留含本行**，AT77/78 期望值 `50.04` 固定不变；`orgScope != SELF` 走 `aggregateAcrossInstances` 的语义不变。
- 易错点：不要"一律排除本行"，历史上这样改会让 AT77/78 得到 `-50`；`OTHER_BLOCK` 自指属配置错误，由发布检查阻断，不在求值期兜。

## 表1-1 利润链口径（CR-007）
- 表 1-1（`COST_0e182f78_S03`）配置 30 条表达式规则（原 18 条 + 12 条），规则来源是 `docs/requirements/03_模板与样例/成本调查表_T1模板配置_20261115.json` 的 `expressionRules`，经 `TemplateService#importT1Templates` → `#convertT1ExpressionRules` 转成块 `rules`。
- 利润链四行 × 三个年度列（`FIELD:B/C/D`）：`ROW_19` 营业总成本、`ROW_37` 利润总额为 `CALC`（下级合计自动算）；`ROW_34` 营业利润（13 个分项）、`ROW_39` 净利润（利润总额−所得税）为 `VALIDATE`（只比对不改写）。
- 口径分界：目标行能否完全由直接下级项推出且不引入企业独立估计；`ROW_39` 的减项所得税属企业估计值，重算会覆盖填报判断，故只校验。
- 导入判重：`importT1Templates` 见同 `TMPL_CODE` 的 `SCOPE_TYPE='COMMON'` 模板即整张跳过，新增规则只在首次导入/删表重建后生效，不会增量更新既有版本。
- 易错点：`CALC` 规则的 `expression` 不能写 `total = (...)`，公式引擎会把 `=` 当比较符求值成 1/0；左侧 `total =` 只用于 `VALIDATE`，导入时会被剥离成 `skipAlias`。
- 写保护：CALC 目标格由 `RowChangePlanner#protect` 按 `formulaTargets` 判为公式格，人工保存抛 `FORBIDDEN`；仅当单元格 `allowManualOverride` 或字段 `formulaOverridable` 为真才放行并标记 `MANUAL_OVERRIDE`。

## 空值与非法值口径（CR-018 / C10）

- **普通加减**：未填来源按 0 参与运算，双侧皆空同样得 0（表达式引擎加减分支与 `AstEvaluator#evaluate` 的 `BIN_OP +/-` 一致），不改写来源空白；`0` 与空白仍可区分。
- **除法/比例**：分子或分母未填、分母为 0 结果为空，重算为空时清空旧结果；分子正常 0 且分母非 0 仍得 0。乘法空值按规则级 `nullStrategy.mulNull`（默认 NULL，`ZERO` 时按 0）。
- **非数值**：数值上下文中文本不补 0、不消失，也不抛 `NumberFormatException`。表达式引擎 `#requireNumber`、AST `#parseNumericOrThrow` 统一抛 `VALIDATION_ERROR`，信息含数据块/字段/原始值与表达式；块级保存前抛错，因此不写部分结果。
- **联动重算范围**：`#resolveTargetBlocks` 在 `phaseFilter=RECALCULATE` 且指定块时，只取该块及其反向依赖闭包，其它块不参与；`forceOverwriteManual=false` 时保留人工覆盖（H10 / BUG-004），`forceOverwriteManual=true` 时即使公式结果与人工值相同也透传 `forceState=true` 恢复为 `CALCULATED`（维度/公共明细/实体块统一）。
- 易错点：不要用宽松 `#toNumber` 做数值运算的静默转换——它只服务比较/布尔判断；数值上下文必须走严格转换，否则文本会被当 0。

## 测试
- `AggregateAtomicRollbackG4Test` 在联动公式实际写回后注入故障，验证汇总、派生行、完整性、修订、资格和来源血缘一并回滚。
- `CalcSnapshotAndCycleG4Test` 覆盖跨期闭环路径、空值和实填零、人工覆盖恢复、求值无事务及并发保存后拒绝旧快照，以及联动重算读取未提交数据并随调用方回滚。
- `CalcFormulaAndOrgScopeTest`
- `CalcFormulaAndOrgScopeTest#additionAndSubtractionTreatBlankOperandsAsZeroIncludingBothSidesBlank`（双空/单空/负数/嵌套括号）
- `CalcFormulaAndOrgScopeTest#divisionKeepsEmptyAndNonNumericOperandsRaiseLocatedErrorInsteadOfZero`（比例空值、除零、文本定位报错）
- `CalcAndValidateSeamTest#astAdditionTreatsDoubleBlankAsZeroAndDivisionByZeroStaysEmpty`
- `CalcAndValidateSeamTest#nonNumericTextFieldInAstArithmeticRaisesLocatedValidationErrorAndWritesNothing`
- `Cr006DataIntegrityTest#calcSelfScopeExcludesCurrentRowWhenCalculatingVerticalSum`
- `Cr006TemplateGovernanceTest#undeclaredFormulaIdentifierBlocksPublish`
- `RouteAHardeningTest#test02_T1ImportRetainsKeysCellOverridesDefaultsAnd30Rules`：T1 导入后表 1-1 为 30 条规则，校验利润链 4 条规则键的 CALC/VALIDATE 归属（CR-007）
- `RouteAHardeningTest#test02b_T1BasicInfoProfitChainCalcAndValidate`：CALC 目标格写保护、营业利润勾稽命中、计算后合计与复校验通过（CR-007）

## 期间与跨形态来源（CR-010）

- 提报/整表校验遍历资料全部合法期间；块级计算/校验只跑当前期间。
- 来源变量支持 `sourcePeriod`：`CURRENT`/`LAST`/`FIRST`/`OFFSET:n`/`ALL`（`ALL` 仅 `SUM`/`COUNT`），只读已保存值不触发跨期重算；相对周期仅允许整期资料引用分份来源，分份→整期、分份→分份严格同期间；缓存键 `BlockRowsKey` 含期间。
- 计算时把来源实例/块/期间/`DATA_REV` 写入块状态 `lineage`（`LINEAGE_JSON` 口径的落地位置），校验比对后对变化来源追加 `LINEAGE_STALE` WARNING，不自动重算。
- 拓扑排序扩为“块 × 期间”：`RuleDependencyGraph#periodOrder` 输出依赖顺序，检出跨期环并定位到具体 `块@期间`。

## 执行顺序与查重边界（CR-014 / AT88）

- 块内 `CalculationOrder#topoOrderRulesInBlock` 只按“表达式引用的字段 + 行范围相交”建边，目标字段相同不建边；无依赖的规则按规则列表顺序（`SORT_NO`）执行，同目标后置规则覆盖前置规则。
- 同字段“通配范围 + 指定项目”的覆盖顺序由列表顺序决定，发布检查以 `CALC_SCOPE_OVERLAP`（WARNING）提示，不阻断发布，运行时不改语义。
- `VALIDATE` 不查重且相互独立，重复配置只会重复产出 `RECONCILE_MISMATCH`，不改写数据；`CALC` 与 `VALIDATE` 同格亦不报。
- 跨单位汇总：整列 `RECALCULATE` 目标会被 `UnitAggregationService` 排除求和，因此“指定行 `SOURCE_SUM` + 全列 `RECALCULATE`”不是互不干扰的两个阶段，仍按覆盖处理。

## 验收定位

按 C01～07 和 AT04～07 验证同行、跨行、跨块与单一来源的取值和汇总。按 C08～10、C12～14 复核依赖、精度、空值、执行范围与提报前校验。来源过滤和改码追溯见 R64、AT55、56。

## 变更历史
- [CR-018 验收整改第一批：取数空集、计算空值、汇总重算与换版迁移](../../changes/CR-018-验收整改第一批数据正确性修复.md)：加减双空为 0、非数值定位报错、联动重算限定依赖块
- [CR-014 计算规则查重与规则执行顺序显式化](../../changes/CR-014-计算规则查重与规则执行顺序显式化.md)：同目标阻断、范围重叠警告、规则列表顺序即执行顺序

- [CR-010 监审任务周期类型与按周期分份](../../changes/CR-010-监审任务周期类型与按周期分份.md)：全部期间校验、来源变量相对周期与全周期、跨期环检测

- [CR-007 基本情况表利润链合计计算与校验](../../changes/CR-007-basic-info-profit-chain-rules.md)：表 1-1 新增 12 条规则，营业总成本/利润总额 CALC、营业利润/净利润 VALIDATE

- [CR-006 全量走查确认项与组织、审批口径收口](../../changes/CR-006-full-review-fixes.md)：CALC 纵向汇总排除本行、VALIDATE 保持含本行、公式未声明标识符阻断发布

- [CR-004](../../changes/CR-004-agg-rule-drilldown-fetch-profile.md)：升级公式引擎、跨单位 `orgScope`、比较符容差及校验数据预览

<!-- Wave 0 门禁基线同步：关联共享入口（MaterialController / MaterialWorkspaceView / BindingSettingView / TemplateDesignerDialog）经 P0-01/P0-02 修复及 TS noImplicitReturns 校准，本域业务规则无变更。 -->

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 引擎抽离同步（T09）：已抽离纯 Java engine.formula（FormulaExpressionEngine / AstEvaluator / RuleDependencyGraph）并补空 nullStrategy 防护，原入口薄委托兼容。 -->

<!-- Wave 2 T13 同步：关联共享入口 MaterialController 已迁出 7 个审批端点至 ApprovalController，本域业务规则无变更。 -->
