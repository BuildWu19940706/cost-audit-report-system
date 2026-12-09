---
id: aggregate
title: 跨单位维度汇总
files:
  - backend/src/main/java/com/pipeline/report/module/aggregate/UnitAggregationService.java
  - backend/src/main/java/com/pipeline/report/module/template/TemplateService.java
  - backend/src/main/java/com/pipeline/report/module/template/TemplateExcelImportService.java
  - frontend/src/views/fill/MaterialWorkspaceView.vue
rules: [AT74, AT13]
---

# 跨单位维度汇总

## 职责
管理多级组织下维度表（`DIMENSION`）的跨单位逐级汇总与派生重算，并强制禁止明细块（`DETAIL`）跨单位物理复制落库（废止原 H04 物理归集）。

## 入口
- 工作台按钮：`MaterialWorkspaceView.vue#openAggDialog`（仅 `DIMENSION` 且已启用跨单位汇总时可见）

## API
| HTTP | 路径 | 处理方法 |
|---|---|---|
| GET | `/api/v1/materials/{relUnitGid}/aggregate/candidates` | `MaterialController#listAggregateCandidates` |
| POST | `/api/v1/materials/{relUnitGid}/aggregate/preview` | `MaterialController#previewAggregate` |
| POST | `/api/v1/materials/{relUnitGid}/aggregate/execute` | `MaterialController#executeAggregate` |

## 后端核心符号
- `UnitAggregationService#executeAggregate`：校验明细块禁归集、按 `fieldKey -> fieldCode` 映射参与字段、单元格级 `(itemKey, fieldCode)` 排除 `RECALCULATE` 目标，并在汇总后按模板块间拓扑触发整表联动重算。

## 业务规则与不变量
- **AT74**：`unitAggregation.fields` 统一存 `fieldKey` 并兼容历史 `fieldCode`；取消空列表兜底全量数值列求和；`DETAIL` 块强制返回 `FORBIDDEN`。

## 测试
- `UnitAggregationSeamTest#detailBlockPhysicalAggregationIsStrictlyForbidden`
- `UnitAggregationSeamTest#dimensionAggregationMapsFieldKeyAndPreservesBaseRowsUnderSpecifiedItemRecalc`

## 变更历史
- [CR-004](../../changes/CR-004-agg-rule-drilldown-fetch-profile.md)：废止明细物理归集并修复汇总字段映射与单元格级重算排除
