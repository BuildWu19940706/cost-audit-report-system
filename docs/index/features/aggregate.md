---
id: aggregate
title: 跨单位维度汇总
files:
  - backend/src/test/java/com/pipeline/report/UnitAggregationSeamTest.java
  - backend/src/main/java/com/pipeline/report/module/aggregate/UnitAggregationService.java
  - backend/src/main/java/com/pipeline/report/module/aggregate/web/AggregateController.java
  - backend/src/main/java/com/pipeline/report/module/template/TemplateService.java
  - backend/src/main/java/com/pipeline/report/module/template/TemplateExcelImportService.java
  - backend/src/main/java/com/pipeline/report/kernel/period/PeriodResolver.java
  - backend/src/main/java/com/pipeline/report/module/aggregate/application/AggregateCandidateUseCase.java
  - backend/src/main/java/com/pipeline/report/module/aggregate/application/AggregatePreviewUseCase.java
  - backend/src/main/java/com/pipeline/report/module/aggregate/application/ExecuteAggregateUseCase.java
  - backend/src/main/java/com/pipeline/report/module/aggregate/application/AggregateResults.java
  - backend/src/main/java/com/pipeline/report/module/aggregate/domain/DimensionAggregator.java
  - backend/src/main/java/com/pipeline/report/module/aggregate/infra/AggregateReadProjection.java
  - backend/src/main/java/com/pipeline/report/module/fill/facade/FillInstanceFacade.java
  - backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java
  - backend/src/main/java/com/pipeline/report/module/fill/infra/MaterialInstanceRepository.java
  - backend/src/test/java/com/pipeline/report/AggregateAtomicRollbackG4Test.java
  - frontend/src/views/fill/MaterialWorkspaceView.vue
  - frontend/src/utils/aggregatePreview.ts
  - frontend/src/shared/utils/aggregatePreview.ts
  - frontend/src/shared/utils/aggregatePreview.test.ts
  - backend/src/test/java/com/pipeline/report/Cr006ScopeArchivalTest.java
rules: [AT12, AT13, AT45, AT46, AT47, AT62, AT63, AT64, AT74, AT84, DQ05, DQ06, H01, H02, H03, H04, H05, H06, H07, H08, H09, H10, R59, R60]
---

# 跨单位维度汇总

核对 AT62～AT64 时区分来源全不可用、上下级混选和已有汇总待更新。CR-006 后 AT63 仅有静态组织关系路径。

## 职责
管理多级组织下维度表（`DIMENSION`）的跨单位逐级汇总与派生重算，并强制禁止明细块（`DETAIL`）跨单位物理复制落库（废止原 H04 物理归集）。

## 入口
- 工作台按钮：`MaterialWorkspaceView.vue#openAggDialog`（仅 `DIMENSION` 且已启用跨单位汇总时可见）

## API
| HTTP | 路径 | 处理方法 |
|---|---|---|
| GET | `/api/v1/materials/{relUnitGid}/aggregate/candidates` | `AggregateController#listAggregateCandidates` |
| POST | `/api/v1/materials/{relUnitGid}/aggregate/preview` | `AggregateController#previewAggregate` |
| POST | `/api/v1/materials/{relUnitGid}/aggregate/execute` | `AggregateController#executeAggregate` |

## 后端核心符号
- `AggregateCandidateUseCase#listAggregationCandidates` 返回全部下级及实时资格。现有 `OrgPort` 无子树枚举方法，由 `OrgAdapter` 读取子树，`OrgPort` 检查混选。`AggregateCandidateUseCase#selectDescendants` 在预检与执行时挂起已有事务，返回后恢复。
- `AggregatePreviewUseCase#prepare` 在开启写事务前读取模板、期间、组织关系和来源修订。预检与执行共用该逻辑。
- `ExecuteAggregateUseCase#executeAggregate` 经 `FillInstanceLockCoordinator#withLockedInstances` 将目标、已有来源（含未合格单位）及依赖上级按实例号升序加锁。目标复核可写性，来源按有效范围重读并比对实例、模板和修订，再由 `ApprovalFacade` 依最新审批动作评估资格。详见 [ADR-0003](../../adr/0003-mvcc-lock-ordering-and-two-phase-tx.md)。
- `FillDataFacade` 写维度补丁，`ExecutionLedgerService` 记录合格与缺失来源，`FillInstanceLockCoordinator#recordAggregationBlockState` 合并完整性并清除待更新标志。写入、联动重算和审计共用同一事务。旧 `UnitAggregationService` 仅兼容 Java 调用。
- `DimensionAggregator#aggregate` 按 `fieldKey -> fieldCode` 映射参与字段、单元格级 `(itemKey, fieldCode)` 排除 `RECALCULATE` 目标；汇总后仅对本块与其依赖块触发 `RECALCULATE` 联动重算，默认不强制覆盖人工值。
- `TemplateService#saveDraft`（经 `writeVersionBlocks` 落库）：持久化维度块 `unitAggregation` 配置并保留 `fieldKey` 语义；跨单位汇总执行、台账与实例写归属详见 [ADR-0002](../../adr/0002-module-boundaries-and-table-ownership.md)。

## 业务规则与不变量
- **AT74**：`unitAggregation.fields` 统一存 `fieldKey` 并兼容历史 `fieldCode`；取消空列表兜底全量数值列求和；`DETAIL` 块强制返回 `FORBIDDEN`。
- **汇总后重算范围（CR-018 / H10 / BUG-004）**：调用 `CalcFacade#executeCalculateInLockedTx(target, blockKey, period, "RECALCULATE", false, rev)`；重算范围 = 当前汇总块 + 依赖它的块（按 `CALC` 规则反向依赖闭包），无关块不参与、行修订不变；人工覆盖默认保留，只重算本次汇总影响的非覆盖单元格。
- 易错点：不要用 `blockKey=null + forceOverwriteManual=true` 做汇总联动，会把全表无关块的人工覆盖一并覆盖并递增修订，导致审批资格失效。
- **待更新范围（CR-015）**：`dependencyStale` 只在块为 `DIMENSION`、`unitAggregation.enabled=true` 且非预置表时下发；未启用汇总的块即使库内残留旧标记，详情与编制列表也不显示“待更新”。读取侧过滤而不改写块状态。
- **编报范围过滤（CR-006 4.7）**：`AggregateReadProjection#loadSourceContexts` 经 `OOS_PC_RPT_TASK_BINDING` 关联 `MATERIAL_SCOPE` 且只取 `IS_ACTIVE=1`，被移出编报范围的单位不再作为汇总来源；数据本身不删，重新加入即恢复。
- 易错点：实例表 `OOS_PC_SOURCE_IND_REL_UNIT` 没有 `BINDING_GID` 列，绑定必须按 `(TASK_GID, SOURCE_INDEX_GID)` 解析；漏掉该关联会让已移除单位继续出现在汇总候选中。

## 预检逐单位状态展示（H06）
- `frontend/src/shared/utils/aggregatePreview.ts#aggregatePreviewRows` 为纯函数，把预检响应映射为 `{compId, compName, status}[]`，供弹窗限高紧凑表格展示单位与状态；不修改入参、不推断金额。
- `eligibleSources`：优先读取 `businessState`（缺失时兼容旧字段 `status`），只认 `NO_BUSINESS`（显示“已声明无相关业务”）与 `HAS_DATA`（显示“正常数据”），其余一律显示“状态未知”。
- `missingSources`：直接显示服务端 `reason` 原文。
- `null`、`undefined`、空对象（含无来源数组）返回 `[]`。
- `MaterialWorkspaceView.vue` 在 `aggPreview.message` 后渲染限高（`max-height`）紧凑表格；模式切换、选中单位切换、关闭重开、发起新预检均作废旧结果（序号令牌），旧异步响应不得重新写回并重新启用执行。

## 测试
- `AggregateAtomicRollbackG4Test` 覆盖联动异常回滚、组织树事务边界、来源改数与审批交错、不完整草稿拒绝提报和幂等回放。
- `DimensionAggregatorTest` 在无 Spring 上下文时验证高精度金额及整列重算排除。
- `UnitAggregationSeamTest#detailBlockPhysicalAggregationIsStrictlyForbidden`
- `UnitAggregationSeamTest#dimensionAggregationMapsFieldKeyAndPreservesBaseRowsUnderSpecifiedItemRecalc`
- `UnitAggregationSeamTest#staleFlagIsIgnoredWhenBlockHasNoUnitAggregation`（未启用汇总块不显示遗留待更新）
- `UnitAggregationSeamTest#recalculationAfterAggregationOnlyTouchesDependentBlocksAndKeepsManualOverride`（只汇总 A 时 B 的人工覆盖、备注与行修订不变）
- `Cr006ScopeArchivalTest`（移除单位后读取侧不可见、审批中拒绝移除、重新加入恢复）

## 完整性按期间（CR-010）

- 汇总完整性 `completeness`、`missingSources`、`lastAggExecGid` 写入 `块@期间` 状态；后一期成功不覆盖前一期，末年同时镜像旧扁平键。
- 汇总 `EXECUTION` 写入 `PERIOD_KEY`，执行幂等键含期间。

## 验收定位

汇总开关及规则阶段见 DQ05，重汇总保留未参与字段见 DQ06。预置表的禁用范围见 R60 与 AT45。

## 变更历史
- [CR-022 模板动态导出与空表声明](../../changes/CR-022-模板动态导出与空表声明.md)：新增 `aggregatePreviewRows` 纯函数与限高紧凑表格，旧异步响应失效
- [CR-018 验收整改第一批：取数空集、计算空值、汇总重算与换版迁移](../../changes/CR-018-验收整改第一批数据正确性修复.md)：汇总联动重算限定本块与依赖块，人工覆盖默认保留
- [CR-015 未启用跨单位汇总的块不再显示“待更新”](../../changes/CR-015-未启用汇总的块不显示待更新.md)：待更新标记按块汇总能力过滤
- [CR-010 监审任务周期类型与按周期分份](../../changes/CR-010-监审任务周期类型与按周期分份.md)：汇总完整性按期间记录

- [CR-006 全量走查确认项与组织、审批口径收口](../../changes/CR-006-full-review-fixes.md)：汇总来源上下文按有效编报范围过滤

- [CR-004](../../changes/CR-004-agg-rule-drilldown-fetch-profile.md)：废止明细物理归集并修复汇总字段映射与单元格级重算排除

<!-- Wave 0 门禁基线同步：关联共享入口（MaterialController / MaterialWorkspaceView / BindingSettingView / TemplateDesignerDialog）经 P0-01/P0-02 修复及 TS noImplicitReturns 校准，本域业务规则无变更。 -->

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 模板核心拆解同步（T10）：关联 TemplateService 瘦身为薄门面，本域业务规则无变更。 -->

<!-- Wave 2 模板域收官同步（T11）：TemplateService / TemplateExcelImportService 瘦身为薄兼容桥接，本域业务规则无变更。 -->
