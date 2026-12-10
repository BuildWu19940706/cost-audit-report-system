---
id: calc-validate
title: 计算与校验引擎及溯源预览
files:
  - backend/src/main/java/com/pipeline/report/module/calc/CalcAndValidateService.java
  - backend/src/main/java/com/pipeline/report/module/calc/FormulaExpressionEngine.java
  - backend/src/main/java/com/pipeline/report/common/ValidationIssue.java
  - backend/src/main/java/com/pipeline/report/module/fill/MaterialController.java
  - frontend/src/views/fill/MaterialWorkspaceView.vue
rules: [AT75, AT76, AT77, AT78, AT81]
---

# 计算与校验引擎及溯源预览

## 职责
执行模板计算规则与整表校验规则，支持 `IF`/逻辑/数学受限公式、跨单位来源范围 `orgScope`（含实时穿透未审核提醒与大明细 SQL 下推聚合）、多比较符容差校验及不通过数据溯源预览。

## 入口
- 工作台：`MaterialWorkspaceView.vue#runCalc`、`runValidate`、`openSourcePreview`

## API
| HTTP | 路径 | 处理方法 |
|---|---|---|
| POST | `/api/v1/materials/{relUnitGid}/calculate` | `MaterialController#calculate` |
| POST | `/api/v1/materials/{relUnitGid}/validate` | `MaterialController#validate` |
| POST | `/api/v1/materials/{relUnitGid}/validate/source-preview` | `MaterialController#previewValidationSource` |

## 后端核心符号
- `FormulaExpressionEngine#evaluateNumeric` / `validateSyntax` / `collectIdentifiers`：递归下降受限公式求值、发布前语法预检与标识符采集。
- `CalcAndValidateService#executeCalculate` / `validateMaterial`：按 `orgScope`（`SELF` / `SELF_AND_DESCENDANTS` / `DIRECT_CHILDREN` / `LEAF_DESCENDANTS`）解析跨单位与跨表来源，大明细 `SUM`/`COUNT` 下推数据库 SQL 或流式聚合。
- `CalcAndValidateService#previewValidationSource`：按 `ValidationIssue.sources` 分页预览涉及报表与下级明细行。

## 未声明标识符检查（CR-006）
- `collectIdentifiers` 在语法模式下采集变量名，排除函数名与 `true/false/null`，字符串字面量内容不参与（不用正则）。
- `TemplateService#checkDraft` 新增 `UNDECLARED_IDENTIFIER`（BLOCKING）：公式引用的名字必须来自规则 `sources[].alias` 或本块 `fieldCode`（运行时默认注入当前行字段），否则阻断发布并列出未声明变量与已声明清单。
- **运行时不改**：未知标识符仍按空值策略处理，避免存量模板批量计算失败。

## 纵向合计口径（CR-006）
- `orgScope=SELF` 的纵向汇总按规则用途区分：`CALC` 规则**排除当前行**（维度块按 `itemKey`、明细块按 `recordKey`，由 `evalAst` 的 `excludeCurrentRow` 参数控制），避免本行被重复计入合计。
- `VALIDATE` 规则**保留含本行**，AT77/78 期望值 `50.04` 固定不变；`orgScope != SELF` 走 `aggregateAcrossInstances` 的语义不变。
- 易错点：不要"一律排除本行"，历史上这样改会让 AT77/78 得到 `-50`；`OTHER_BLOCK` 自指属配置错误，由发布检查阻断，不在求值期兜。

## 表1-1 利润链口径（CR-007）
- 表 1-1（`COST_0e182f78_S03`）配置 30 条表达式规则（原 18 条 + 12 条），规则来源是 `docs/requirements/03_模板与样例/成本调查表_T1模板配置_20261115.json` 的 `expressionRules`，经 `TemplateService#importT1Templates` → `#convertT1ExpressionRules` 转成块 `rules`。
- 利润链四行 × 三个年度列（`FIELD:B/C/D`）：`ROW_19` 营业总成本、`ROW_37` 利润总额为 `CALC`（下级合计自动算）；`ROW_34` 营业利润（13 个分项）、`ROW_39` 净利润（利润总额−所得税）为 `VALIDATE`（只比对不改写）。
- 口径分界：目标行能否完全由直接下级项推出且不引入企业独立估计；`ROW_39` 的减项所得税属企业估计值，重算会覆盖填报判断，故只校验。
- 导入判重：`importT1Templates` 见同 `TMPL_CODE` 的 `SCOPE_TYPE='COMMON'` 模板即整张跳过，新增规则只在首次导入/删表重建后生效，不会增量更新既有版本。
- 易错点：`CALC` 规则的 `expression` 不能写 `total = (...)`，公式引擎会把 `=` 当比较符求值成 1/0；左侧 `total =` 只用于 `VALIDATE`，导入时会被剥离成 `skipAlias`。
- 写保护：CALC 目标格由 `MaterialFillService#enforceCellWriteProtection` 按 `formulaTargets` 判为公式格，人工保存抛 `FORBIDDEN`；仅当单元格 `allowManualOverride` 或字段 `formulaOverridable` 为真才放行并标记 `MANUAL_OVERRIDE`。

## 测试
- `CalcFormulaAndOrgScopeTest`
- `CalcAndValidateSeamTest`
- `Cr006DataIntegrityTest#calcSelfScopeExcludesCurrentRowWhenCalculatingVerticalSum`
- `Cr006TemplateGovernanceTest#undeclaredFormulaIdentifierBlocksPublish`
- `RouteAHardeningTest#test02_T1ImportRetainsKeysCellOverridesDefaultsAnd30Rules`：T1 导入后表 1-1 为 30 条规则，校验利润链 4 条规则键的 CALC/VALIDATE 归属（CR-007）
- `RouteAHardeningTest#test02b_T1BasicInfoProfitChainCalcAndValidate`：CALC 目标格写保护、营业利润勾稽命中、计算后合计与复校验通过（CR-007）

## 变更历史
- [CR-007 基本情况表利润链合计计算与校验](../../changes/CR-007-basic-info-profit-chain-rules.md)：表 1-1 新增 12 条规则，营业总成本/利润总额 CALC、营业利润/净利润 VALIDATE

- [CR-006 全量走查确认项与组织、审批口径收口](../../changes/CR-006-full-review-fixes.md)：CALC 纵向汇总排除本行、VALIDATE 保持含本行、公式未声明标识符阻断发布

- [CR-004](../../changes/CR-004-agg-rule-drilldown-fetch-profile.md)：升级公式引擎、跨单位 `orgScope`、比较符容差及校验数据预览
