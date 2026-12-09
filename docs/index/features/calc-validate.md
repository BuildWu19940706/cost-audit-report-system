---
id: calc-validate
title: 计算与校验引擎及溯源预览
files:
  - backend/src/main/java/com/pipeline/report/module/calc/CalcAndValidateService.java
  - backend/src/main/java/com/pipeline/report/module/calc/FormulaExpressionEngine.java
  - backend/src/main/java/com/pipeline/report/common/ValidationIssue.java
  - backend/src/main/java/com/pipeline/report/module/fill/MaterialController.java
  - frontend/src/views/fill/MaterialWorkspaceView.vue
rules: [AT75, AT76, AT77, AT78]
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
- `FormulaExpressionEngine#evaluateNumeric` / `validateSyntax`：递归下降受限公式求值与发布前语法预检。
- `CalcAndValidateService#executeCalculate` / `validateMaterial`：按 `orgScope`（`SELF` / `SELF_AND_DESCENDANTS` / `DIRECT_CHILDREN` / `LEAF_DESCENDANTS`）解析跨单位与跨表来源，大明细 `SUM`/`COUNT` 下推数据库 SQL 或流式聚合。
- `CalcAndValidateService#previewValidationSource`：按 `ValidationIssue.sources` 分页预览涉及报表与下级明细行。

## 测试
- `CalcFormulaAndOrgScopeTest`
- `CalcAndValidateSeamTest`

## 变更历史
- [CR-004](../../changes/CR-004-agg-rule-drilldown-fetch-profile.md)：升级公式引擎、跨单位 `orgScope`、比较符容差及校验数据预览
