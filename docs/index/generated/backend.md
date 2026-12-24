<!-- 自动生成，请勿手改。重新生成：python3 tools/index/gen_index.py -->

# 后端类与方法大纲

每个方法列出：可见性、方法名、方法体内引用的数据表、对其他组件的调用。用 `类名#方法名` 在代码中 grep 定位。

## com.pipeline.report

### ReportSystemApplication

`backend/src/main/java/com/pipeline/report/ReportSystemApplication.java` · class · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `main` | public | — | — |

## com.pipeline.report.adapter

### ExternalFetchAdapter

`backend/src/main/java/com/pipeline/report/adapter/ExternalFetchAdapter.java` · interface · 0 个方法

### ExternalFetchAdapter.FetchPageResponse

`backend/src/main/java/com/pipeline/report/adapter/ExternalFetchAdapter.java` · class · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `builder` | public | — | — |

### FetchPageResponse.Builder

`backend/src/main/java/com/pipeline/report/adapter/ExternalFetchAdapter.java` · class · 10 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `success` | public | — | — |
| `sourceBatch` | public | — | — |
| `errorMessage` | public | — | — |
| `pageNo` | public | — | — |
| `totalPages` | public | — | — |
| `totalCount` | public | — | — |
| `hasMore` | public | — | — |
| `expectedFields` | public | — | — |
| `rows` | public | — | — |
| `build` | public | — | — |

### MenuAuthAdapter

`backend/src/main/java/com/pipeline/report/adapter/MenuAuthAdapter.java` · interface · 0 个方法

### OrgAdapter

`backend/src/main/java/com/pipeline/report/adapter/OrgAdapter.java` · interface · 0 个方法

### OrgAdapter.OrgNode

`backend/src/main/java/com/pipeline/report/adapter/OrgAdapter.java` · class · 0 个方法

## com.pipeline.report.adapter.mock

### MockExternalFetchAdapter

`backend/src/main/java/com/pipeline/report/adapter/mock/MockExternalFetchAdapter.java` · class · 10 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `fetchPage` | public | — | — |
| `expectedFieldsFor` | private | — | — |
| `buildMockRows` | private | — | — |
| `resolveCompFactor` | private | — | — |
| `buildBasicInfoTableRows` | private | — | — |
| `basicRow` | private | — | — |
| `basicIntRow` | private | — | — |
| `basicRatioRow` | private | — | — |
| `fmt` | private | — | — |
| `row` | private | — | — |

### MockMenuAuthAdapter

`backend/src/main/java/com/pipeline/report/adapter/mock/MockMenuAuthAdapter.java` · class · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `loadUserByUsername` | public | SYS_MOCK_USER | — |
| `listAllUsers` | public | SYS_MOCK_USER | — |
| `requireMenu` | public | — | — |
| `checkReviewerExclusion` | public | — | — |
| `splitSet` | private | — | — |

### MockOrgAdapter

`backend/src/main/java/com/pipeline/report/adapter/mock/MockOrgAdapter.java` · class · 7 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listAllActiveOrgs` | public | SYS_MOCK_ORG | — |
| `getOrg` | public | SYS_MOCK_ORG | — |
| `listSelfAndDescendants` | public | — | — |
| `isSelfOrDescendant` | public | — | — |
| `listDirectChildren` | public | — | — |
| `detectAncestorDescendantConflicts` | public | — | — |
| `findByCompIds` | public | SYS_MOCK_ORG | — |

## com.pipeline.report.adapter.port

### ExternalFetchPort

`backend/src/main/java/com/pipeline/report/adapter/port/ExternalFetchPort.java` · interface · 0 个方法

### FetchPageResponse

`backend/src/main/java/com/pipeline/report/adapter/port/FetchPageResponse.java` · class · 19 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `FetchPageResponse` | public | — | — |
| `isSuccess` | public | — | — |
| `setSuccess` | public | — | — |
| `getSourceBatch` | public | — | — |
| `setSourceBatch` | public | — | — |
| `getErrorMessage` | public | — | — |
| `setErrorMessage` | public | — | — |
| `getPageNo` | public | — | — |
| `setPageNo` | public | — | — |
| `getTotalPages` | public | — | — |
| `setTotalPages` | public | — | — |
| `getTotalCount` | public | — | — |
| `setTotalCount` | public | — | — |
| `isHasMore` | public | — | — |
| `setHasMore` | public | — | — |
| `getExpectedFields` | public | — | — |
| `setExpectedFields` | public | — | — |
| `getRows` | public | — | — |
| `setRows` | public | — | — |

### MenuAuthPort

`backend/src/main/java/com/pipeline/report/adapter/port/MenuAuthPort.java` · interface · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `loadTrustedPrincipal` | package | — | — |

### OrgNode

`backend/src/main/java/com/pipeline/report/adapter/port/OrgNode.java` · class · 20 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `OrgNode` | public | — | — |
| `getCompId` | public | — | — |
| `setCompId` | public | — | — |
| `getCompCode` | public | — | — |
| `setCompCode` | public | — | — |
| `getCompName` | public | — | — |
| `setCompName` | public | — | — |
| `getParentCompId` | public | — | — |
| `setParentCompId` | public | — | — |
| `getOrgLevel` | public | — | — |
| `setOrgLevel` | public | — | — |
| `getOrgPath` | public | — | — |
| `setOrgPath` | public | — | — |
| `getFinanceOrgCode` | public | — | — |
| `setFinanceOrgCode` | public | — | — |
| `getSortNo` | public | — | — |
| `setSortNo` | public | — | — |
| `getChildren` | public | — | — |
| `setChildren` | public | — | — |
| `builder` | public | — | — |

### OrgNode.Builder

`backend/src/main/java/com/pipeline/report/adapter/port/OrgNode.java` · class · 10 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `compId` | public | — | — |
| `compCode` | public | — | — |
| `compName` | public | — | — |
| `parentCompId` | public | — | — |
| `orgLevel` | public | — | — |
| `orgPath` | public | — | — |
| `financeOrgCode` | public | — | — |
| `sortNo` | public | — | — |
| `children` | public | — | — |
| `build` | public | — | — |

### OrgPort

`backend/src/main/java/com/pipeline/report/adapter/port/OrgPort.java` · interface · 0 个方法

## com.pipeline.report.bootstrap

### GaussDbSchemaMigrator

`backend/src/main/java/com/pipeline/report/bootstrap/GaussDbSchemaMigrator.java` · class · @Component · 9 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `GaussDbSchemaMigrator` | public | — | — |
| `GaussDbSchemaMigrator (重载2)` | public | — | — |
| `migrate` | public | — | — |
| `ensureHistoryTable` | private | — | — |
| `handleAlreadyApplied` | private | — | — |
| `applyInSingleTransaction` | private | — | — |
| `readAllBytes` | private | — | — |
| `sha256Hex` | private | — | — |
| `extractVersionNumber` | private | — | — |

### GaussDbSchemaMigrator.NamedByteArrayResource

`backend/src/main/java/com/pipeline/report/bootstrap/GaussDbSchemaMigrator.java` · class · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `NamedByteArrayResource` | private | — | — |
| `getFilename` | public | — | — |

### JacksonAndAsyncConfig

`backend/src/main/java/com/pipeline/report/bootstrap/JacksonAndAsyncConfig.java` · class · @Configuration · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `longToStringCustomizer` | public | — | — |
| `reportTaskExecutor` | public | — | — |

### WebMvcAndSecurityConfig

`backend/src/main/java/com/pipeline/report/bootstrap/WebMvcAndSecurityConfig.java` · class · @Configuration · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `configurePoiSecurity` | public | — | — |
| `assertProductionSecurity` | public | — | — |
| `isLocalOrDemo` | private | — | — |
| `addCorsMappings` | public | — | — |
| `addInterceptors` | public | — | `authAdapter.loadUserByUsername` |

## com.pipeline.report.common

### ApiResponse

`backend/src/main/java/com/pipeline/report/common/ApiResponse.java` · class · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ok` | public | — | — |
| `ok (重载2)` | public | — | — |
| `error` | public | — | — |

### BatchQuery

`backend/src/main/java/com/pipeline/report/common/BatchQuery.java` · class · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `BatchQuery` | private | — | — |
| `forEach` | public | — | — |

### BizException

`backend/src/main/java/com/pipeline/report/common/BizException.java` · class · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `BizException` | public | — | — |
| `BizException (重载2)` | public | — | — |
| `BizException (重载3)` | public | — | — |
| `getIssues` | public | — | — |

### CurrentUser

`backend/src/main/java/com/pipeline/report/common/CurrentUser.java` · class · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `hasMenu` | public | — | — |
| `hasRole` | public | — | — |
| `toShared` | public | — | — |
| `fromShared` | public | — | — |

### DecimalUtils

`backend/src/main/java/com/pipeline/report/common/DecimalUtils.java` · class · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `DecimalUtils` | private | — | — |
| `parse` | public | — | — |
| `toCanonicalString` | public | — | — |
| `exceedsConstraint` | public | — | — |
| `formatDisplay` | public | — | — |

### GlobalExceptionHandler

`backend/src/main/java/com/pipeline/report/common/GlobalExceptionHandler.java` · class · 0 个方法

### JsonUtils

`backend/src/main/java/com/pipeline/report/common/JsonUtils.java` · class · 11 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `JsonUtils` | private | — | — |
| `mapper` | public | — | — |
| `toJson` | public | — | — |
| `fromJson` | public | — | — |
| `fromJson (重载2)` | public | — | — |
| `parseMap` | public | — | — |
| `parseFilters` | public | — | — |
| `parseMap (重载2)` | public | — | — |
| `parseMapExact` | public | — | — |
| `parseMapExact (重载2)` | public | — | — |
| `sha256` | public | — | — |

### SnowflakeIdGenerator

`backend/src/main/java/com/pipeline/report/common/SnowflakeIdGenerator.java` · class · @Component · 0 个方法

### UserContext

`backend/src/main/java/com/pipeline/report/common/UserContext.java` · class · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `UserContext` | private | — | — |
| `set` | public | — | — |
| `get` | public | — | — |
| `require` | public | — | — |
| `clear` | public | — | — |

### ValidationIssue

`backend/src/main/java/com/pipeline/report/common/ValidationIssue.java` · class · 0 个方法

### WriteGuardService

`backend/src/main/java/com/pipeline/report/common/WriteGuardService.java` · class · @Service · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `loadContext` | public | — | — |
| `requireReadable` | public | — | — |
| `requireTaskAndBindingActive` | public | — | — |
| `requireWritable` | public | — | — |
| `requireWritable (重载2)` | public | — | — |

### WriteGuardService.InstanceContext

`backend/src/main/java/com/pipeline/report/common/WriteGuardService.java` · class · 26 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `getRelUnitGid` | public | — | — |
| `getTaskGid` | public | — | — |
| `getDataVersionGid` | public | — | — |
| `getSourceIndexGid` | public | — | — |
| `getSourceCompId` | public | — | — |
| `getTmplVersionGid` | public | — | — |
| `getBindingRev` | public | — | — |
| `getDataRev` | public | — | — |
| `getCurrentRoundGid` | public | — | — |
| `getProcessNode` | public | — | — |
| `getRoundState` | public | — | — |
| `getReportBasis` | public | — | — |
| `getRoundRev` | public | — | — |
| `isInstanceFrozen` | public | — | — |
| `isVersionFrozen` | public | — | — |
| `isFreezeOverride` | public | — | — |
| `isEffectiveFrozen` | public | — | — |
| `getBusinessState` | public | — | — |
| `getBlockState` | public | — | — |
| `getBindingGid` | public | — | — |
| `getBindingState` | public | — | — |
| `getBindingTmplVersionGid` | public | — | — |
| `getLatestBindingRev` | public | — | — |
| `isRequireValidation` | public | — | — |
| `isAllowProxyFill` | public | — | — |
| `isQueryOnly` | public | — | — |

## com.pipeline.report.engine.formula

### AstEvaluator

`backend/src/main/java/com/pipeline/report/engine/formula/AstEvaluator.java` · class · 12 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `AstEvaluator` | private | — | — |
| `evaluate` | public | — | — |
| `evaluate (重载2)` | public | — | — |
| `Snapshot` | public | — | — |
| `evaluate (重载3)` | public | — | — |
| `evalAst` | private | — | — |
| `aggregate` | private | — | — |
| `binary` | private | — | — |
| `function` | private | — | — |
| `expression` | private | — | — |
| `parseNumericOrThrow` | private | — | — |
| `matchesFieldFilters` | private | — | — |

### FormulaExpressionEngine

`backend/src/main/java/com/pipeline/report/engine/formula/FormulaExpressionEngine.java` · class · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `FormulaExpressionEngine` | private | — | — |
| `validateSyntax` | public | — | — |
| `collectIdentifiers` | public | — | — |
| `evaluateNumeric` | public | — | — |
| `toNumber` | private | — | — |
| `toBoolean` | private | — | — |

### FormulaExpressionEngine.Parser

`backend/src/main/java/com/pipeline/report/engine/formula/FormulaExpressionEngine.java` · class · 17 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `Parser` | package | — | — |
| `checkDepth` | private | — | — |
| `requireNumber` | private | — | — |
| `skipWs` | private | — | — |
| `match` | private | — | — |
| `parseOr` | private | — | — |
| `parseAnd` | private | — | — |
| `parseCompare` | private | — | — |
| `evalCompare` | private | — | — |
| `valuesEqual` | private | — | — |
| `parseAddSub` | private | — | — |
| `parseMulDiv` | private | — | — |
| `parseUnary` | private | — | — |
| `parsePrimary` | private | — | — |
| `parseStringLiteral` | private | — | — |
| `parseFunctionCall` | private | — | — |
| `evalFunction` | private | — | — |

### RuleDependencyGraph

`backend/src/main/java/com/pipeline/report/engine/formula/RuleDependencyGraph.java` · class · 9 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `RuleDependencyGraph` | private | — | — |
| `templateOrder` | public | — | — |
| `normalizeItemKey` | private | — | — |
| `extractRuleDeps` | private | — | — |
| `PeriodSourceRef` | private | — | — |
| `periodOrder` | public | — | — |
| `collectPeriodSourceRefs` | private | — | — |
| `Frame` | private | — | — |
| `order` | private | — | — |

## com.pipeline.report.engine.grid

### CellPolicyEvaluator

`backend/src/main/java/com/pipeline/report/engine/grid/CellPolicyEvaluator.java` · class · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `CellPolicyEvaluator` | private | — | — |
| `Policy` | public | — | — |
| `evaluate` | public | — | — |

### DynamicHeaderExportResolver

`backend/src/main/java/com/pipeline/report/engine/grid/DynamicHeaderExportResolver.java` · class · 10 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `DynamicHeaderExportResolver` | private | — | — |
| `ResolvedBlockExport` | public | — | — |
| `resolve` | public | — | — |
| `findRow` | private | — | — |
| `values` | private | — | — |
| `isMeaningfulValue` | public | — | — |
| `isFixedMetaColumn` | private | — | — |
| `isProtectedLeaf` | private | — | — |
| `resolveLeaves` | private | — | — |
| `resolveGroups` | private | — | — |

### HeaderAssembler

`backend/src/main/java/com/pipeline/report/engine/grid/HeaderAssembler.java` · class · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `HeaderAssembler` | private | — | — |
| `HeaderGroup` | public | — | — |
| `AssembledHeader` | public | — | — |
| `parseHeaderPath` | public | — | — |
| `assemble` | public | — | — |

## com.pipeline.report.engine.period

### PeriodRuleCalculator

`backend/src/main/java/com/pipeline/report/engine/period/PeriodRuleCalculator.java` · record · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `allowedPeriods` | public | — | — |
| `defaultPeriod` | public | — | — |
| `normalize` | public | — | — |
| `periodKeyOf` | public | — | — |
| `yearOf` | public | — | — |
| `resolveRelativePeriods` | public | — | — |

## com.pipeline.report.kernel.asyncjob

### AsyncJobQueryService

`backend/src/main/java/com/pipeline/report/kernel/asyncjob/AsyncJobQueryService.java` · class · @Service · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `getJob` | public | — | — |
| `listJobs` | public | — | — |
| `enforceJobOrgScope` | private | — | — |
| `manageableCompIds` | private | — | `orgAdapter.listSelfAndDescendants` |

### AsyncJobRecoveryRunner

`backend/src/main/java/com/pipeline/report/kernel/asyncjob/AsyncJobRecoveryRunner.java` · class · @Component · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `AsyncJobRecoveryRunner` | public | — | — |
| `run` | public | — | — |
| `recoverOrphanJobs` | public | — | — |
| `resolve` | private | — | — |

### AsyncJobRepository

`backend/src/main/java/com/pipeline/report/kernel/asyncjob/AsyncJobRepository.java` · class · @Repository · 9 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `create` | public | OOS_PC_RPT_ASYNC_JOB | — |
| `findOrphans` | package | OOS_PC_RPT_ASYNC_JOB | — |
| `pendingContext` | package | OOS_PC_RPT_ASYNC_JOB | — |
| `complete` | package | OOS_PC_RPT_ASYNC_JOB | — |
| `fail` | package | OOS_PC_RPT_ASYNC_JOB | — |
| `start` | public | OOS_PC_RPT_ASYNC_JOB | — |
| `progress` | package | OOS_PC_RPT_ASYNC_JOB | — |
| `find` | package | OOS_PC_RPT_ASYNC_JOB, OOS_PC_SOURCE_IND_REL_UNIT | — |
| `list` | package | OOS_PC_RPT_ASYNC_JOB, OOS_PC_SOURCE_IND_REL_UNIT | — |

### AsyncJobRepository.Orphan

`backend/src/main/java/com/pipeline/report/kernel/asyncjob/AsyncJobRepository.java` · record · 0 个方法

### AsyncTaskDispatcher

`backend/src/main/java/com/pipeline/report/kernel/asyncjob/AsyncTaskDispatcher.java` · class · @Service · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `AsyncTaskDispatcher` | public | — | — |
| `dispatch` | public | — | — |
| `runAsync` | public | — | — |
| `schedule` | private | — | — |
| `submit` | private | — | — |
| `run` | private | — | — |

### AsyncTaskDispatcher.DispatchResult

`backend/src/main/java/com/pipeline/report/kernel/asyncjob/AsyncTaskDispatcher.java` · record · 0 个方法

### AsyncTaskHandler

`backend/src/main/java/com/pipeline/report/kernel/asyncjob/AsyncTaskHandler.java` · interface · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `resolveExecutionGid` | package | — | — |
| `executionGid` | package | — | — |

### JobContext

`backend/src/main/java/com/pipeline/report/kernel/asyncjob/JobContext.java` · record · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `actorSnapshot` | public | — | — |
| `copy` | private | — | — |

### ProgressReporter

`backend/src/main/java/com/pipeline/report/kernel/asyncjob/ProgressReporter.java` · interface · 0 个方法

### ThrottledJobProgressReporter

`backend/src/main/java/com/pipeline/report/kernel/asyncjob/ThrottledJobProgressReporter.java` · class · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ThrottledJobProgressReporter` | public | — | — |
| `report` | public | — | — |

## com.pipeline.report.kernel.audit

### AuditLogRepository

`backend/src/main/java/com/pipeline/report/kernel/audit/AuditLogRepository.java` · class · @Repository · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `append` | package | OOS_PC_RPT_CHANGE_LOG | — |
| `owners` | package | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `query` | package | OOS_PC_RPT_CHANGE_LOG, OOS_PC_SOURCE_IND_REL_UNIT | — |

### AuditLogService

`backend/src/main/java/com/pipeline/report/kernel/audit/AuditLogService.java` · class · @Service · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `record` | public | — | — |
| `record (重载2)` | public | — | — |
| `queryLogs` | public | — | `orgAdapter.listSelfAndDescendants` |
| `queryLogs (重载2)` | public | — | — |

### AuditTrailService

`backend/src/main/java/com/pipeline/report/kernel/audit/AuditTrailService.java` · interface · 0 个方法

## com.pipeline.report.kernel.execution

### ExecutionLedgerService

`backend/src/main/java/com/pipeline/report/kernel/execution/ExecutionLedgerService.java` · class · @Service · 12 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `NewExecution` | public | — | — |
| `createExecution` | public | — | — |
| `updateExecution` | public | — | — |
| `findExecutionState` | public | — | — |
| `ExecutionSource` | public | — | — |
| `addSource` | public | — | — |
| `findDependentParentRelUnitGids` | public | — | — |
| `StageRow` | public | — | — |
| `writeStages` | public | — | — |
| `readStages` | public | — | — |
| `RequestResult` | public | — | — |
| `findRequest` | public | — | — |

### ExecutionRepository

`backend/src/main/java/com/pipeline/report/kernel/execution/ExecutionRepository.java` · class · @Repository · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `create` | package | OOS_PC_RPT_EXECUTION | — |
| `update` | package | OOS_PC_RPT_EXECUTION | — |
| `findState` | package | OOS_PC_RPT_EXECUTION | — |
| `addSource` | package | OOS_PC_RPT_EXEC_SOURCE | — |
| `findDependentParentRelUnitGids` | package | OOS_PC_RPT_EXECUTION, OOS_PC_RPT_EXEC_SOURCE | — |
| `findRequest` | package | OOS_PC_RPT_EXECUTION | — |

### ExecutionStageRepository

`backend/src/main/java/com/pipeline/report/kernel/execution/ExecutionStageRepository.java` · class · @Repository · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `insert` | package | OOS_PC_RPT_EXEC_STAGE | — |
| `read` | package | OOS_PC_RPT_EXEC_STAGE | — |

## com.pipeline.report.kernel.guard

### ApprovalInstancePort

`backend/src/main/java/com/pipeline/report/kernel/guard/ApprovalInstancePort.java` · interface · 0 个方法

### ApprovalInstancePort.ApprovalChange

`backend/src/main/java/com/pipeline/report/kernel/guard/ApprovalInstancePort.java` · interface · 0 个方法

### ApprovalInstancePort.Passed

`backend/src/main/java/com/pipeline/report/kernel/guard/ApprovalInstancePort.java` · record · 0 个方法

### ApprovalInstancePort.Returned

`backend/src/main/java/com/pipeline/report/kernel/guard/ApprovalInstancePort.java` · record · 0 个方法

### ApprovalInstancePort.Submitted

`backend/src/main/java/com/pipeline/report/kernel/guard/ApprovalInstancePort.java` · record · 0 个方法

### ApprovalInstancePort.Withdrawn

`backend/src/main/java/com/pipeline/report/kernel/guard/ApprovalInstancePort.java` · record · 0 个方法

### ChangeOrigin

`backend/src/main/java/com/pipeline/report/kernel/guard/ChangeOrigin.java` · enum · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `rejectClientValue` | private | — | — |

### InstanceBusinessDataPort

`backend/src/main/java/com/pipeline/report/kernel/guard/InstanceBusinessDataPort.java` · interface · 0 个方法

### InstanceLockPort

`backend/src/main/java/com/pipeline/report/kernel/guard/InstanceLockPort.java` · interface · 0 个方法

### InstanceSnapshot

`backend/src/main/java/com/pipeline/report/kernel/guard/InstanceSnapshot.java` · record · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `effectiveFrozen` | public | — | — |
| `blockState` | public | — | — |

### MaterialContextReader

`backend/src/main/java/com/pipeline/report/kernel/guard/MaterialContextReader.java` · class · @Repository · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `load` | public | OOS_PC_AUDIT_TASKS, OOS_PC_AUDIT_TASK_SCOPE, OOS_PC_RPT_APPROVAL_ROUND, OOS_PC_RPT_MATERIAL_SCOPE, OOS_PC_RPT_TASK_BINDING, OOS_PC_RPT_TMPL_BLOCK, OOS_PC_RPT_VERSION_EXT, OOS_PC_SOURCE_IND_REL_UNIT | — |

### WriteGuardService

`backend/src/main/java/com/pipeline/report/kernel/guard/WriteGuardService.java` · class · @Service · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `loadFreshSnapshot` | public | — | — |
| `requireReadable` | public | — | — |
| `requireTaskAndBindingActive` | public | — | — |
| `requireWritable` | public | — | — |
| `verifyLockedWritable` | public | — | — |
| `verify` | private | — | — |

### WritePolicy

`backend/src/main/java/com/pipeline/report/kernel/guard/WritePolicy.java` · class · @Component · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `verifyWritable` | public | — | — |
| `requireTaskAndBindingActive` | public | — | — |

## com.pipeline.report.kernel.period

### MaterialPeriod

`backend/src/main/java/com/pipeline/report/kernel/period/MaterialPeriod.java` · record · 0 个方法

### PeriodCalculator

`backend/src/main/java/com/pipeline/report/kernel/period/PeriodCalculator.java` · interface · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `allowedPeriods` | package | — | — |
| `defaultPeriod` | package | — | — |
| `rules` | private | — | — |

### PeriodResolver

`backend/src/main/java/com/pipeline/report/kernel/period/PeriodResolver.java` · class · @Service · 13 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `resolve` | public | OOS_PC_AUDIT_TASKS, OOS_PC_SOURCE_INDEX, OOS_PC_SOURCE_IND_REL_UNIT | — |
| `resolveByTaskAndIndex` | public | OOS_PC_AUDIT_TASKS, OOS_PC_SOURCE_INDEX | — |
| `build` | private | — | — |
| `normalize` | public | — | — |
| `normalizeForWrite` | public | — | — |
| `normalizeForRead` | public | — | — |
| `describe` | public | — | — |
| `periodKeyOf` | public | — | — |
| `yearOf` | public | — | — |
| `resolveRelativePeriods` | public | — | — |
| `scopedBlockKey` | public | — | — |
| `readBlockState` | public | — | — |
| `writeBlockState` | public | — | — |

## com.pipeline.report.module.aggregate

### UnitAggregationService

`backend/src/main/java/com/pipeline/report/module/aggregate/UnitAggregationService.java` · class · @Service · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listAggregationCandidates` | public | — | — |
| `previewAggregate` | public | — | — |
| `executeAggregate` | public | — | — |

## com.pipeline.report.module.aggregate.application

### AggregateCandidateUseCase

`backend/src/main/java/com/pipeline/report/module/aggregate/application/AggregateCandidateUseCase.java` · class · @Service · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listAggregationCandidates` | public | — | — |
| `selectDescendants` | public | — | — |
| `descendants` | private | — | — |
| `dimensionBlock` | package | — | — |

### AggregatePreviewUseCase

`backend/src/main/java/com/pipeline/report/module/aggregate/application/AggregatePreviewUseCase.java` · class · @Service · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `previewAggregate` | public | — | — |
| `prepare` | package | — | — |
| `sources` | private | — | — |
| `recheckLocked` | package | — | — |
| `evaluate` | private | — | — |

### AggregatePreviewUseCase.Plan

`backend/src/main/java/com/pipeline/report/module/aggregate/application/AggregatePreviewUseCase.java` · record · 0 个方法

### AggregateResults

`backend/src/main/java/com/pipeline/report/module/aggregate/application/AggregateResults.java` · class · 8 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `AggregateResults` | private | — | — |
| `Candidates` | public | — | — |
| `Candidate` | public | — | — |
| `Eligible` | public | — | — |
| `Missing` | public | — | — |
| `Preview` | public | — | — |
| `Execution` | public | — | — |
| `asMap` | public | — | — |

### ExecuteAggregateUseCase

`backend/src/main/java/com/pipeline/report/module/aggregate/application/ExecuteAggregateUseCase.java` · class · @Service · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `executeAggregate` | public | — | — |
| `requireAvailable` | private | — | — |
| `apply` | private | — | — |
| `rows` | private | — | — |

## com.pipeline.report.module.aggregate.domain

### DimensionAggregator

`backend/src/main/java/com/pipeline/report/module/aggregate/domain/DimensionAggregator.java` · class · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `DimensionAggregator` | private | — | — |
| `aggregate` | public | — | — |

## com.pipeline.report.module.aggregate.infra

### AggregateReadProjection

`backend/src/main/java/com/pipeline/report/module/aggregate/infra/AggregateReadProjection.java` · class · @Repository · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `taskMembers` | public | OOS_PC_AUDIT_TASK_SCOPE | — |
| `loadSourceContexts` | public | OOS_PC_RPT_APPROVAL_ROUND, OOS_PC_RPT_MATERIAL_SCOPE, OOS_PC_RPT_TASK_BINDING, OOS_PC_SOURCE_IND_REL_UNIT | — |
| `Previous` | public | — | — |
| `previous` | public | OOS_PC_RPT_EXECUTION | — |

## com.pipeline.report.module.aggregate.web

### AggregateController

`backend/src/main/java/com/pipeline/report/module/aggregate/web/AggregateController.java` · class · @RestController · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `PreviewRequest` | public | — | — |
| `ExecuteRequest` | public | — | — |
| `listAggregateCandidates` | public | — | — |
| `previewAggregate` | public | — | — |
| `executeAggregate` | public | — | — |

## com.pipeline.report.module.approval

### ApprovalService

`backend/src/main/java/com/pipeline/report/module/approval/ApprovalService.java` · class · @Service · 7 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `QualificationContext` | public | — | — |
| `evaluateQualification` | public | — | — |
| `evaluateQualifications` | public | — | — |
| `submit` | public | — | — |
| `review` | public | — | — |
| `withdraw` | public | — | — |
| `listApprovalHistory` | public | — | — |

### ApprovalService.QualificationResult

`backend/src/main/java/com/pipeline/report/module/approval/ApprovalService.java` · class · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `from` | package | — | — |

## com.pipeline.report.module.approval.application

### ApprovalUseCase

`backend/src/main/java/com/pipeline/report/module/approval/application/ApprovalUseCase.java` · class · @Service · 15 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `evaluateQualification` | public | — | — |
| `evaluateQualifications` | public | — | — |
| `initializeRound` | public | — | — |
| `resetRound` | public | — | — |
| `submit` | public | — | — |
| `doSubmit` | private | — | `auditLogService.record`, `periodResolver.allowedPeriods`, `periodResolver.defaultPeriod`, `periodResolver.resolve` |
| `review` | public | — | — |
| `doReview` | private | — | `auditLogService.record`, `authAdapter.checkReviewerExclusion` |
| `withdraw` | public | — | — |
| `doWithdraw` | private | — | `auditLogService.record` |
| `listApprovalHistory` | public | — | — |
| `batchSubmit` | public | — | — |
| `batchReview` | public | — | — |
| `toPassSnapshot` | private | — | — |
| `buildAuditSnapshot` | private | — | — |

### ReopenMaterialUseCase

`backend/src/main/java/com/pipeline/report/module/approval/application/ReopenMaterialUseCase.java` · class · @Service · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `reopenCompleted` | public | — | `auditLogService.record` |

## com.pipeline.report.module.approval.domain

### ApprovalStateMachine

`backend/src/main/java/com/pipeline/report/module/approval/domain/ApprovalStateMachine.java` · class · 14 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ApprovalStateMachine` | private | — | — |
| `SubmitTransition` | public | — | — |
| `ReviewTransition` | public | — | — |
| `WithdrawTransition` | public | — | — |
| `isValidNode` | public | — | — |
| `isWritableNode` | public | — | — |
| `isReviewableNode` | public | — | — |
| `resolveSubmitTransition` | public | — | — |
| `resolveReviewTransition` | public | — | — |
| `countsTowardReviewExclusion` | public | — | — |
| `isParticipantExcludedFromReview` | public | — | — |
| `validateThreeRoleExclusion` | public | — | — |
| `resolveWithdrawTransition` | public | — | — |
| `validateReopenTransition` | public | — | — |

### QualificationEvaluator

`backend/src/main/java/com/pipeline/report/module/approval/domain/QualificationEvaluator.java` · class · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `QualificationEvaluator` | private | — | — |
| `QualificationInput` | public | — | — |
| `PassActionSnapshot` | public | — | — |
| `QualificationDecision` | public | — | — |
| `evaluate` | public | — | — |

## com.pipeline.report.module.approval.facade

### ApprovalFacade

`backend/src/main/java/com/pipeline/report/module/approval/facade/ApprovalFacade.java` · interface · 0 个方法

### ApprovalQualification

`backend/src/main/java/com/pipeline/report/module/approval/facade/ApprovalQualification.java` · record · 0 个方法

### QualificationSnapshot

`backend/src/main/java/com/pipeline/report/module/approval/facade/QualificationSnapshot.java` · record · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `read` | public | — | — |

## com.pipeline.report.module.approval.infra

### ApprovalActionRepository

`backend/src/main/java/com/pipeline/report/module/approval/infra/ApprovalActionRepository.java` · class · @Repository · 8 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `IdempotentActionRecord` | public | — | — |
| `PassActionRecord` | public | — | — |
| `findByRequestId` | public | OOS_PC_RPT_APPROVAL_ACTION | — |
| `findLatestQualifyingPassByRounds` | public | OOS_PC_RPT_APPROVAL_ACTION | — |
| `findSubmitAndAuditActors` | public | OOS_PC_RPT_APPROVAL_ACTION | — |
| `countLegalFillHistory` | public | OOS_PC_RPT_APPROVAL_ACTION | — |
| `appendAction` | public | OOS_PC_RPT_APPROVAL_ACTION | — |
| `listHistoryByRelUnitGid` | public | OOS_PC_RPT_APPROVAL_ACTION, OOS_PC_RPT_APPROVAL_ROUND | — |

### ApprovalRoundRepository

`backend/src/main/java/com/pipeline/report/module/approval/infra/ApprovalRoundRepository.java` · class · @Repository · 9 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `updateOnSubmit` | public | OOS_PC_RPT_APPROVAL_ROUND | — |
| `updateOnPass` | public | OOS_PC_RPT_APPROVAL_ROUND | — |
| `invalidateRound` | public | OOS_PC_RPT_APPROVAL_ROUND | — |
| `updateOnWithdraw` | public | OOS_PC_RPT_APPROVAL_ROUND | — |
| `invalidateOpenRounds` | public | OOS_PC_RPT_APPROVAL_ROUND | — |
| `findRoundNo` | public | OOS_PC_RPT_APPROVAL_ROUND | — |
| `nextRoundNo` | public | OOS_PC_RPT_APPROVAL_ROUND | — |
| `insertRound` | public | OOS_PC_RPT_APPROVAL_ROUND | — |
| `findRequiredNonQueryBlockKeys` | public | OOS_PC_RPT_TMPL_BLOCK | — |

## com.pipeline.report.module.approval.web

### ApprovalController

`backend/src/main/java/com/pipeline/report/module/approval/web/ApprovalController.java` · class · @RestController · 8 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `submit` | public | — | — |
| `review` | public | — | — |
| `withdraw` | public | — | — |
| `approvalHistory` | public | — | — |
| `reopen` | public | — | — |
| `batchReview` | public | — | — |
| `batchSubmit` | public | — | — |
| `parseRelUnitGids` | private | — | — |

## com.pipeline.report.module.calc

### CalcAndValidateService

`backend/src/main/java/com/pipeline/report/module/calc/CalcAndValidateService.java` · class · @Service · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `executeCalculate` | public | — | — |
| `executeCalculate (重载2)` | public | — | — |
| `validateMaterial` | public | — | — |
| `previewValidationSource` | public | — | — |
| `legacy` | private | — | — |

### FormulaExpressionEngine

`backend/src/main/java/com/pipeline/report/module/calc/FormulaExpressionEngine.java` · class · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `FormulaExpressionEngine` | private | — | — |
| `validateSyntax` | public | — | — |
| `collectIdentifiers` | public | — | — |
| `evaluateNumeric` | public | — | — |

## com.pipeline.report.module.calc.application

### CalcFacadeService

`backend/src/main/java/com/pipeline/report/module/calc/application/CalcFacadeService.java` · class · @Service · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `executeCalculateInLockedTx` | public | — | — |
| `executeValidate` | public | — | — |

### CalculateUseCase

`backend/src/main/java/com/pipeline/report/module/calc/application/CalculateUseCase.java` · class · @Service · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `executeCalculate` | public | — | — |
| `executeCalculateInLockedTx` | public | — | — |
| `calculate` | private | — | `fillService.saveGeneratedBlockData`, `periodResolver.allowedPeriods`, `periodResolver.normalize`, `periodResolver.resolve`, `templateService.getVersionDefinition` |
| `Plan` | private | — | — |
| `plan` | private | — | — |

### EvaluationBoundary

`backend/src/main/java/com/pipeline/report/module/calc/application/EvaluationBoundary.java` · class · @Component · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `EvaluationBoundary` | package | — | — |
| `evaluate` | package | — | — |

### ValidateUseCase

`backend/src/main/java/com/pipeline/report/module/calc/application/ValidateUseCase.java` · class · @Service · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `executeValidate` | public | — | `periodResolver.allowedPeriods`, `periodResolver.defaultPeriod`, `periodResolver.resolve`, `templateService.getVersionDefinition` |
| `isBlockingSeverity` | private | — | — |
| `normalizeCompareOp` | private | — | — |
| `matchesCompareOperator` | private | — | — |
| `validatePeriod` | private | — | — |

### ValidationSourcePreviewUseCase

`backend/src/main/java/com/pipeline/report/module/calc/application/ValidationSourcePreviewUseCase.java` · class · @Service · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `previewValidationSource` | public | — | `fillService.loadBlockRows`, `periodResolver.normalizeForRead`, `templateService.getVersionDefinition` |
| `validateDeclaredValidationSource` | private | — | — |
| `safeParseInt` | private | — | — |
| `safeParseLong` | private | — | — |

## com.pipeline.report.module.calc.domain

### CalculationOrder

`backend/src/main/java/com/pipeline/report/module/calc/domain/CalculationOrder.java` · class · 7 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `CalculationOrder` | private | — | — |
| `targets` | public | — | — |
| `InBlockDep` | private | — | — |
| `topoOrderRulesInBlock` | public | — | — |
| `extractInBlockDeps` | private | — | — |
| `resolveTargetBlocks` | private | — | — |
| `collectCrossBlockDeps` | private | — | — |

### FormulaInputs

`backend/src/main/java/com/pipeline/report/module/calc/domain/FormulaInputs.java` · class · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `Source` | private | — | — |
| `FormulaInputs` | public | — | — |
| `savedRows` | public | — | — |
| `local` | public | — | — |
| `fixed` | public | — | — |
| `evaluate` | public | — | — |

### FormulaInputs.BlockIndex

`backend/src/main/java/com/pipeline/report/module/calc/domain/FormulaInputs.java` · class · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `BlockIndex` | public | — | — |

### SourceValues

`backend/src/main/java/com/pipeline/report/module/calc/domain/SourceValues.java` · class · 9 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `SourceValues` | private | — | — |
| `AggResult` | public | — | — |
| `isCurrentRow` | public | — | — |
| `buildSourceTrace` | public | — | — |
| `resolveFieldName` | public | — | — |
| `resolveEffectiveFieldCode` | public | — | — |
| `parseNumericOrThrow` | public | — | — |
| `aggregateSourceRowsWithCount` | public | — | — |
| `matchesFieldFilters` | public | — | — |

## com.pipeline.report.module.calc.facade

### CalcFacade

`backend/src/main/java/com/pipeline/report/module/calc/facade/CalcFacade.java` · interface · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `executeCalculateInLockedTx` | package | — | — |

## com.pipeline.report.module.calc.infra

### CalcSnapshotLoader

`backend/src/main/java/com/pipeline/report/module/calc/infra/CalcSnapshotLoader.java` · class · @Service · 11 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `open` | public | — | — |
| `BlockRowsKey` | private | — | — |
| `ExternalSource` | private | — | — |
| `ExternalBinding` | public | — | — |
| `ScopedInstance` | public | — | — |
| `resolveSourcePeriodMode` | private | — | — |
| `aggregateOverPeriods` | private | — | — |
| `aggregateOverInstancesAndPeriods` | private | — | — |
| `emptyAggregate` | private | — | — |
| `foldAggregates` | private | — | — |
| `aggregateAcrossInstances` | private | — | — |

### CalcSnapshotLoader.Snapshot

`backend/src/main/java/com/pipeline/report/module/calc/infra/CalcSnapshotLoader.java` · class · 23 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `lineage` | public | — | — |
| `loadedRows` | public | — | — |
| `inputs` | public | — | — |
| `revision` | public | — | — |
| `loadRevisions` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `recordLineage` | package | — | — |
| `unverifiedChildrenList` | public | — | — |
| `subtree` | package | — | `orgAdapter.listSelfAndDescendants` |
| `resolveTargetCompIds` | package | — | — |
| `loadExternalBinding` | public | OOS_PC_RPT_TASK_BINDING, OOS_PC_RPT_TMPL_VERSION, OOS_PC_SOURCE_INDEX | `templateService.getVersionDefinition` |
| `resolveScopedInstances` | public | — | — |
| `loadScopedInstances` | package | OOS_PC_RPT_APPROVAL_ROUND, OOS_PC_SOURCE_IND_REL_UNIT | `approvalService.evaluateQualifications` |
| `rows` | private | — | — |
| `rows (重载2)` | package | — | `fillService.loadBlockRows` |
| `sourcePeriods` | package | — | `periodResolver.allowedPeriods` |
| `requireRelativePeriodAllowed` | package | — | — |
| `loadSavedRows` | package | OOS_PC_RPT_DIM_DATA, OOS_PC_RPT_DTL_DATA | — |
| `loadExternalSource` | package | OOS_PC_SOURCE_IND_REL_UNIT | `templateService.getVersionDefinition` |
| `loadSourceInstance` | package | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `prepare` | public | — | — |
| `allManual` | private | — | — |
| `collect` | private | — | — |
| `bind` | private | — | — |

### ScopedDetailReader

`backend/src/main/java/com/pipeline/report/module/calc/infra/ScopedDetailReader.java` · class · @Component · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `aggregate` | package | OOS_PC_RPT_DTL_DATA | `templateService.findEntityCatalogByGid` |

## com.pipeline.report.module.calc.web

### CalcController

`backend/src/main/java/com/pipeline/report/module/calc/web/CalcController.java` · class · @RestController · 13 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `CalculateRequest` | public | — | — |
| `ValidateRequest` | public | — | — |
| `Source` | public | — | — |
| `PreviewRequest` | public | — | — |
| `Child` | public | — | — |
| `Calculation` | public | — | — |
| `Validation` | public | — | — |
| `Column` | public | — | — |
| `Preview` | public | — | — |
| `calculate` | public | — | `calculationService.executeCalculate` |
| `validate` | public | — | `validationService.executeValidate` |
| `previewValidationSource` | public | — | `previewService.previewValidationSource` |
| `period` | private | — | — |

### CalcController.ExplicitForce

`backend/src/main/java/com/pipeline/report/module/calc/web/CalcController.java` · class · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `deserialize` | public | — | — |

## com.pipeline.report.module.excel

### DynamicHeaderExportResolver

`backend/src/main/java/com/pipeline/report/module/excel/DynamicHeaderExportResolver.java` · class · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `DynamicHeaderExportResolver` | private | — | — |
| `ResolvedBlockExport` | public | — | — |
| `resolve` | public | — | — |
| `isMeaningfulValue` | package | — | — |

### ExcelService

`backend/src/main/java/com/pipeline/report/module/excel/ExcelService.java` · class · @Service · 12 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `exportQueryReport` | public | — | — |
| `exportOriginalLayout` | public | — | — |
| `exportPresentationLayout` | public | — | — |
| `exportMaterial` | public | — | — |
| `exportMaterial (重载2)` | public | — | — |
| `exportMaterial (重载3)` | public | — | — |
| `exportMaterial (重载4)` | public | — | — |
| `exportMergedPresentation` | public | — | — |
| `previewImport` | public | — | — |
| `previewImport (重载2)` | public | — | — |
| `previewImport (重载3)` | public | — | — |
| `commitImport` | public | — | — |

## com.pipeline.report.module.excel.application

### CommitImportUseCase

`backend/src/main/java/com/pipeline/report/module/excel/application/CommitImportUseCase.java` · class · @Service · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `commitImport` | public | — | — |
| `commitLocked` | private | — | `auditLogService.record`, `fillService.saveGeneratedBlockData` |

### ExportWorkbookUseCase

`backend/src/main/java/com/pipeline/report/module/excel/application/ExportWorkbookUseCase.java` · class · @Service · 12 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `exportQueryReport` | public | — | `queryReportService.executeMaterialQuery` |
| `exportOriginalLayout` | public | — | — |
| `exportPresentationLayout` | public | — | — |
| `exportMaterial` | public | — | — |
| `exportMaterial (重载2)` | public | — | — |
| `exportMaterial (重载3)` | public | — | — |
| `exportMaterial (重载4)` | public | — | `periodResolver.normalizeForRead` |
| `exportMergedPresentation` | public | — | `periodResolver.normalizeForRead` |
| `prepare` | private | — | `fillService.loadBlockRows` |
| `verifyExportRevision` | private | — | — |
| `loadMultiOrgFilteredRows` | private | — | `fillService.loadBlockRows`, `orgAdapter.listSelfAndDescendants` |
| `matchesFilters` | private | — | — |

### StageImportUseCase

`backend/src/main/java/com/pipeline/report/module/excel/application/StageImportUseCase.java` · class · @Service · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `previewImport` | public | — | `fillService.loadBlockRows`, `periodResolver.normalize`, `periodResolver.resolve` |
| `stageHash` | package | — | — |
| `validateMetadata` | private | — | `periodResolver.normalize` |
| `stageMultiOrg` | private | — | `orgAdapter.listSelfAndDescendants` |

## com.pipeline.report.module.excel.domain

### ExcelBlockRules

`backend/src/main/java/com/pipeline/report/module/excel/domain/ExcelBlockRules.java` · class · 7 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ExcelBlockRules` | private | — | — |
| `templateBlocksByKey` | public | — | — |
| `requireFillBlock` | public | — | — |
| `resolveExcelImportPolicy` | public | — | — |
| `checkExcelImportAllowed` | public | — | — |
| `validateImportBlocks` | public | — | — |
| `editableFieldCodes` | public | — | — |

### ExcelRowFingerprint

`backend/src/main/java/com/pipeline/report/module/excel/domain/ExcelRowFingerprint.java` · class · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ExcelRowFingerprint` | private | — | — |
| `editableRowHash` | public | — | — |
| `normalizeForHash` | private | — | — |

### ImportDiffPlanner

`backend/src/main/java/com/pipeline/report/module/excel/domain/ImportDiffPlanner.java` · class · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ImportDiffPlanner` | private | — | — |
| `Change` | public | — | — |
| `plan` | public | — | — |
| `delete` | private | — | — |
| `values` | private | — | — |
| `buildCompositeBizKey` | private | — | — |

## com.pipeline.report.module.excel.infra

### ExcelCellWriter

`backend/src/main/java/com/pipeline/report/module/excel/infra/ExcelCellWriter.java` · class · 14 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ExcelCellWriter` | private | — | — |
| `writeExport` | package | — | — |
| `uniqueSheetName` | package | — | — |
| `writeMetadata` | package | — | — |
| `writeTypedCell` | package | — | — |
| `isPotentialFormulaText` | private | — | — |
| `resolveDisplayScale` | private | — | — |
| `resolveNumericStyle` | private | — | — |
| `createTitleStyle` | package | — | — |
| `createInstructionStyle` | package | — | — |
| `createHeaderStyle` | package | — | — |
| `createDataStyle` | package | — | — |
| `sanitizeSheetName` | package | — | — |
| `cellConfigOf` | private | — | — |

### ExcelReadProjection

`backend/src/main/java/com/pipeline/report/module/excel/infra/ExcelReadProjection.java` · class · @Repository · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `materialName` | public | OOS_PC_SOURCE_INDEX | — |
| `unitIds` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `existingKeys` | public | OOS_PC_RPT_DTL_DATA | — |
| `targets` | public | OOS_PC_RPT_EXECUTION | — |
| `lockExecution` | public | OOS_PC_RPT_EXECUTION | — |

### ExcelWorkbookParser

`backend/src/main/java/com/pipeline/report/module/excel/infra/ExcelWorkbookParser.java` · class · @Component · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `Parsed` | public | — | — |
| `parse` | public | — | — |
| `parseBlock` | private | — | — |
| `readTypedCell` | private | — | — |
| `readCellAsString` | private | — | — |

### ExportSheet

`backend/src/main/java/com/pipeline/report/module/excel/infra/ExportSheet.java` · record · 0 个方法

### MaterialSheetRenderer

`backend/src/main/java/com/pipeline/report/module/excel/infra/MaterialSheetRenderer.java` · class · 11 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `MaterialSheetRenderer` | private | — | — |
| `isRowNoEnabled` | private | — | — |
| `textDisplayWidth` | private | — | — |
| `trackColumnWidth` | private | — | — |
| `trackGroupHeaderWidth` | private | — | — |
| `boundedColumnWidth` | private | — | — |
| `availableUnits` | private | — | — |
| `estimateMergedLines` | private | — | — |
| `estimateWrappedHeight` | private | — | — |
| `applyWholeTableLayout` | private | — | — |
| `renderMaterialSheet` | package | — | — |

### PresentationExcelExporter

`backend/src/main/java/com/pipeline/report/module/excel/infra/PresentationExcelExporter.java` · class · @Component · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `export` | public | — | — |
| `exportQuery` | public | — | — |

### StandardExcelExporter

`backend/src/main/java/com/pipeline/report/module/excel/infra/StandardExcelExporter.java` · class · @Component · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `export` | public | — | — |

## com.pipeline.report.module.excel.web

### ExcelController

`backend/src/main/java/com/pipeline/report/module/excel/web/ExcelController.java` · class · @RestController · 10 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `QueryExportRequest` | public | — | — |
| `PreviewResponse` | public | — | — |
| `CommitResponse` | public | — | — |
| `exportExcel` | public | — | — |
| `MergedExportRequest` | public | — | — |
| `exportMerged` | public | — | — |
| `workbookResponse` | private | — | — |
| `exportQueryExcel` | public | — | — |
| `previewImport` | public | — | — |
| `commitImport` | public | — | — |

## com.pipeline.report.module.fetch

### FetchExecutionService

`backend/src/main/java/com/pipeline/report/module/fetch/FetchExecutionService.java` · class · @Service · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `previewFetch` | public | — | — |
| `previewFetch (重载2)` | public | — | — |
| `commitFetch` | public | — | — |

### FetchProfileService

`backend/src/main/java/com/pipeline/report/module/fetch/FetchProfileService.java` · class · @Service · 10 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `LockedRoute` | public | — | — |
| `listProfiles` | public | — | — |
| `getProfileDetail` | public | — | — |
| `listTemplateBlockCandidates` | public | — | — |
| `createProfile` | public | — | — |
| `updateProfile` | public | — | — |
| `deleteProfile` | public | — | — |
| `assertProfileCompatibleWithDataVersion` | public | — | — |
| `resolveLockedRoute` | public | — | — |
| `listLockedRoutesForTemplate` | public | — | — |

## com.pipeline.report.module.fetch.application

### BatchFetchUseCase

`backend/src/main/java/com/pipeline/report/module/fetch/application/BatchFetchUseCase.java` · class · @Service · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `BatchFetchItem` | public | — | — |
| `executeBatch` | public | — | — |

### FetchCommitUseCase

`backend/src/main/java/com/pipeline/report/module/fetch/application/FetchCommitUseCase.java` · class · @Service · 8 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `CommitCommand` | public | — | — |
| `DispatchOutcome` | public | — | — |
| `jobType` | public | — | — |
| `resolveExecutionGid` | public | — | — |
| `execute` | public | — | — |
| `dispatchCommit` | public | — | — |
| `commitFetch` | public | — | — |
| `commitFetch (重载2)` | public | — | `auditLogService.record`, `executionLedgerService.readStages`, `executionLedgerService.updateExecution`, `periodResolver.normalizeForWrite` |

### FetchPreviewUseCase

`backend/src/main/java/com/pipeline/report/module/fetch/application/FetchPreviewUseCase.java` · class · @Service · 18 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `previewFetch` | public | — | `executionLedgerService.createExecution`, `executionLedgerService.writeStages`, `periodResolver.normalizeForWrite` |
| `FetchResult` | private | — | — |
| `fetchAllPages` | private | — | — |
| `resolveEffectivePlan` | private | — | — |
| `buildCallParams` | private | — | — |
| `StagePlan` | private | — | — |
| `buildStagePlan` | private | — | — |
| `extractNumericFields` | private | — | — |
| `applyPeriodPlaceholders` | private | — | — |
| `replacePeriodPlaceholderValue` | private | — | — |
| `applyMappings` | private | — | — |
| `resolveDimFieldRole` | private | — | — |
| `normalizeKeyPart` | private | — | — |
| `normalizeWriteValue` | private | — | — |
| `normalizeSnapshotValues` | private | — | — |
| `describeSourceKey` | private | — | — |
| `buildTargetNormalizedKey` | private | — | — |
| `buildSourceNormalizedKey` | private | — | — |

### FetchProfileUseCase

`backend/src/main/java/com/pipeline/report/module/fetch/application/FetchProfileUseCase.java` · class · @Service · 18 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listProfiles` | public | — | — |
| `getProfileDetail` | public | — | — |
| `listTemplateBlockCandidates` | public | — | — |
| `createProfile` | public | — | `auditLogService.record` |
| `updateProfile` | public | — | `auditLogService.record` |
| `deleteProfile` | public | — | `auditLogService.record` |
| `assertProfileCompatibleWithDataVersion` | public | — | — |
| `resolveLockedRoute` | public | — | — |
| `listLockedRoutesForTemplate` | public | — | — |
| `replaceProfileItems` | private | — | — |
| `ensureRulesExistInBoundVersions` | private | — | — |
| `describeMissingRuleBindings` | private | — | — |
| `findRuleInEffectiveVersion` | private | — | — |
| `validateProfileLengths` | private | — | — |
| `parseEnabled` | private | — | — |
| `reqString` | private | — | — |
| `requireEnabledName` | public | — | — |
| `rebindBlockers` | public | — | — |

## com.pipeline.report.module.fetch.facade

### FetchProfileFacade

`backend/src/main/java/com/pipeline/report/module/fetch/facade/FetchProfileFacade.java` · interface · 0 个方法

### FetchProfileFacade.LockedRoute

`backend/src/main/java/com/pipeline/report/module/fetch/facade/FetchProfileFacade.java` · record · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `toMap` | public | — | — |

## com.pipeline.report.module.fetch.infra

### FetchExecutionReadRepository

`backend/src/main/java/com/pipeline/report/module/fetch/infra/FetchExecutionReadRepository.java` · class · @Repository · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ExecutionTarget` | public | — | — |
| `LockedExecution` | public | — | — |
| `findTarget` | public | OOS_PC_RPT_EXECUTION | — |
| `lockForCommit` | public | OOS_PC_RPT_EXECUTION | — |

### FetchProfileRepository

`backend/src/main/java/com/pipeline/report/module/fetch/infra/FetchProfileRepository.java` · class · @Repository · 24 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listProfiles` | public | OOS_PC_RPT_FETCH_PROFILE, OOS_PC_RPT_FETCH_PROFILE_ITEM, OOS_PC_RPT_VERSION_EXT | — |
| `findProfileHeader` | public | OOS_PC_RPT_FETCH_PROFILE | — |
| `findProfileItemsWithTemplate` | public | OOS_PC_RPT_FETCH_PROFILE_ITEM, OOS_PC_RPT_TEMPLATE | — |
| `findProfileItemKeys` | public | OOS_PC_RPT_FETCH_PROFILE_ITEM | — |
| `existsByCode` | public | OOS_PC_RPT_FETCH_PROFILE | — |
| `existsById` | public | OOS_PC_RPT_FETCH_PROFILE | — |
| `countBoundVersions` | public | OOS_PC_RPT_VERSION_EXT | — |
| `insertProfile` | public | OOS_PC_RPT_FETCH_PROFILE | — |
| `updateProfile` | public | OOS_PC_RPT_FETCH_PROFILE | — |
| `deleteProfileItems` | public | OOS_PC_RPT_FETCH_PROFILE_ITEM | — |
| `deleteProfile` | public | OOS_PC_RPT_FETCH_PROFILE | — |
| `insertProfileItem` | public | OOS_PC_RPT_FETCH_PROFILE_ITEM | — |
| `listTemplatesWithVersions` | public | OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_VERSION | — |
| `findTemplateVersionMeta` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `listTemplateBlocks` | public | OOS_PC_RPT_TMPL_BLOCK | — |
| `countFetchPlansInVersion` | public | OOS_PC_RPT_FETCH_PLAN | — |
| `resolveEffectiveVersionGid` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `loadRulesInVersion` | public | OOS_PC_RPT_FETCH_PLAN, OOS_PC_RPT_RESOURCE | — |
| `findMissingRuleBindings` | public | OOS_PC_AUDIT_DATA_VERSION, OOS_PC_RPT_FETCH_PLAN, OOS_PC_RPT_TASK_BINDING, OOS_PC_RPT_TMPL_VERSION, OOS_PC_RPT_VERSION_EXT, OOS_PC_SOURCE_INDEX | — |
| `findMissingRuleBindingsInVersion` | public | OOS_PC_AUDIT_DATA_VERSION, OOS_PC_RPT_FETCH_PLAN, OOS_PC_RPT_TASK_BINDING, OOS_PC_RPT_TMPL_VERSION, OOS_PC_SOURCE_INDEX | — |
| `findLockedRoute` | public | OOS_PC_RPT_FETCH_PROFILE, OOS_PC_RPT_FETCH_PROFILE_ITEM, OOS_PC_RPT_VERSION_EXT | — |
| `findLockedRoutesForTemplate` | public | OOS_PC_RPT_FETCH_PROFILE, OOS_PC_RPT_FETCH_PROFILE_ITEM, OOS_PC_RPT_VERSION_EXT | — |
| `toLockedRoute` | private | — | — |
| `rebindBlockers` | public | OOS_PC_AUDIT_DATA_VERSION, OOS_PC_RPT_FETCH_PLAN, OOS_PC_RPT_FETCH_PROFILE, OOS_PC_RPT_FETCH_PROFILE_ITEM, OOS_PC_RPT_TMPL_BLOCK, OOS_PC_RPT_VERSION_EXT | — |

## com.pipeline.report.module.fetch.web

### FetchExecutionController

`backend/src/main/java/com/pipeline/report/module/fetch/web/FetchExecutionController.java` · class · @RestController · 8 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `PreviewFetchRequest` | public | — | — |
| `CommitFetchRequest` | public | — | — |
| `BatchFetchItemRequest` | public | — | — |
| `BatchFetchRequest` | public | — | — |
| `previewFetch` | public | — | — |
| `previewFetch (重载2)` | public | — | — |
| `commitFetch` | public | — | — |
| `batchFetch` | public | — | — |

### FetchProfileController

`backend/src/main/java/com/pipeline/report/module/fetch/web/FetchProfileController.java` · class · @RestController · 8 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `FetchProfileItemRequest` | public | — | — |
| `SaveFetchProfileRequest` | public | — | — |
| `listProfiles` | public | — | — |
| `listTemplateBlockCandidates` | public | — | — |
| `getProfile` | public | — | — |
| `createProfile` | public | — | — |
| `updateProfile` | public | — | — |
| `deleteProfile` | public | — | — |

## com.pipeline.report.module.fill

### MaterialFillService

`backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java` · class · @Service · 17 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `saveMultiOrgBlockData` | public | — | — |
| `loadMultiOrgFilteredRows` | public | — | — |
| `selectedCompanies` | private | — | — |
| `loadMultiOrgFilteredRows (重载2)` | private | OOS_PC_SOURCE_IND_REL_UNIT | `orgAdapter.listSelfAndDescendants`, `periodResolver.normalize`, `periodResolver.resolve` |
| `matchesFilters` | private | — | — |
| `reviewCopiedAggregation` | public | — | — |
| `saveBlockData` | public | — | — |
| `saveGeneratedBlockData` | public | — | — |
| `setBusinessState` | public | — | — |
| `setSingleFreeze` | public | — | — |
| `hasAnyBusinessData` | public | — | — |
| `loadBlockRows` | public | — | — |
| `resolveEntityTable` | public | — | — |
| `resolveEntityPk` | public | — | — |
| `itemsByKey` | public | — | — |
| `cellConfigOf` | public | — | — |
| `cellDataType` | public | — | — |

## com.pipeline.report.module.fill.application

### ApplyGeneratedBlockChanges

`backend/src/main/java/com/pipeline/report/module/fill/application/ApplyGeneratedBlockChanges.java` · class · @Service · 11 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `saveGeneratedBlockData` | public | — | — |
| `hasAnyBusinessData` | public | — | — |
| `loadBlockRows` | public | — | — |
| `copyBlockData` | public | — | — |
| `block` | private | — | — |
| `recordChanges` | private | — | — |
| `migrateBlockData` | public | — | — |
| `hasMaterialData` | public | — | — |
| `copyVersionRows` | public | — | — |
| `migrateVersionRows` | public | — | — |
| `entityResourceSignature` | private | — | — |

### BlockDataReader

`backend/src/main/java/com/pipeline/report/module/fill/application/BlockDataReader.java` · class · @Service · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `hasAnyBusinessData` | public | — | — |
| `loadBlockRows` | public | — | `periodResolver.defaultPeriod`, `periodResolver.resolve` |

### FillInstanceLockCoordinator

`backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` · class · @Service · 21 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `lockReadable` | public | — | — |
| `lockWritable` | public | — | — |
| `lockInstances` | public | — | — |
| `lockPrepared` | private | — | — |
| `markDependentParentsStale` | public | — | — |
| `currentScope` | private | — | — |
| `withLockedInstances` | public | — | — |
| `bumpRevisionAndMergeBlockState` | public | — | — |
| `applyReopenFreezeOverride` | public | — | — |
| `requireLockedTarget` | private | — | — |
| `updateApprovalPointer` | public | — | — |
| `mergeBlockStatesWithoutRevBump` | public | — | — |
| `recordAggregationBlockState` | public | — | — |
| `ensureInstance` | public | — | — |
| `lockVersion` | public | — | — |
| `copyInstance` | public | — | — |
| `attachInitialRound` | public | — | — |
| `lockForRebind` | public | — | — |
| `verifyRebind` | package | — | — |
| `adoptVersion` | public | — | — |
| `initBlockStateMap` | private | — | — |

### FillInstanceLockCoordinator.LockScope

`backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` · class · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `afterCommit` | public | — | — |

### InstanceStateUseCase

`backend/src/main/java/com/pipeline/report/module/fill/application/InstanceStateUseCase.java` · class · @Service · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `lockedContext` | private | — | — |
| `reviewCopiedAggregation` | public | — | `auditLogService.record` |
| `setBusinessState` | public | — | `auditLogService.record` |
| `setSingleFreeze` | public | — | `auditLogService.record` |

### SaveBlockUseCase

`backend/src/main/java/com/pipeline/report/module/fill/application/SaveBlockUseCase.java` · class · @Service · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `saveBlockData` | public | — | — |
| `save` | package | — | `periodResolver.normalizeForWrite` |
| `validateExistingDetailRows` | private | — | — |
| `loadAllowedEnumValues` | private | OOS_PC_RPT_RESOURCE | — |

### SaveMultiOrgUseCase

`backend/src/main/java/com/pipeline/report/module/fill/application/SaveMultiOrgUseCase.java` · class · @Service · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `saveMultiOrgBlockData` | public | — | `orgAdapter.listSelfAndDescendants`, `periodResolver.normalizeForWrite` |

## com.pipeline.report.module.fill.domain

### BlockMigration

`backend/src/main/java/com/pipeline/report/module/fill/domain/BlockMigration.java` · class · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `BlockMigration` | public | — | — |
| `column` | private | — | — |
| `columns` | public | — | — |
| `remap` | public | — | — |
| `physicalValues` | public | — | — |

### CellConstraintValidator

`backend/src/main/java/com/pipeline/report/module/fill/domain/CellConstraintValidator.java` · class · 10 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `CellConstraintValidator` | private | — | — |
| `tryParseBooleanFlag` | public | — | — |
| `parseBooleanFlag` | public | — | — |
| `itemsByKey` | public | — | — |
| `cellConfigOf` | public | — | — |
| `cellDataType` | public | — | — |
| `normalizeRowValues` | public | — | — |
| `validateRowConstraints` | public | — | — |
| `isValidDateText` | public | — | — |
| `cellEnumCode` | public | — | — |

### RowChangePlanner

`backend/src/main/java/com/pipeline/report/module/fill/domain/RowChangePlanner.java` · class · 18 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `RowChangePlanner` | private | — | — |
| `Plan` | public | — | — |
| `plan` | public | — | — |
| `filterNonNullValues` | private | — | — |
| `mergeRowData` | private | — | — |
| `mergeValueStates` | public | — | — |
| `isValueEquivalent` | public | — | — |
| `delete` | public | — | — |
| `protect` | public | — | — |
| `sameCellValue` | public | — | — |
| `parseQuietly` | package | — | — |
| `canonicalCellValue` | private | — | — |
| `invalidateStaleManualOverrides` | public | — | — |
| `crossRowInvalidations` | public | — | — |
| `isRuleAffectedByCrossRowChanges` | private | — | — |
| `collectRuleInputFields` | private | — | — |
| `collectCalcTargets` | public | — | — |
| `hasIncomingDataValues` | public | — | — |

### RowChangePlanner.Operation

`backend/src/main/java/com/pipeline/report/module/fill/domain/RowChangePlanner.java` · enum · 0 个方法

## com.pipeline.report.module.fill.facade

### FillDataFacade

`backend/src/main/java/com/pipeline/report/module/fill/facade/FillDataFacade.java` · interface · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `saveGeneratedBlockData` | package | — | — |

### FillInstanceFacade

`backend/src/main/java/com/pipeline/report/module/fill/facade/FillInstanceFacade.java` · interface · 0 个方法

### FillInstanceFacade.BlockMetadata

`backend/src/main/java/com/pipeline/report/module/fill/facade/FillInstanceFacade.java` · record · 0 个方法

### FillInstanceFacade.CreatedInstance

`backend/src/main/java/com/pipeline/report/module/fill/facade/FillInstanceFacade.java` · record · 0 个方法

### InstanceLockPolicy

`backend/src/main/java/com/pipeline/report/module/fill/facade/InstanceLockPolicy.java` · record · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `readable` | public | — | — |
| `active` | public | — | — |
| `writable` | public | — | — |

### InstanceLockPolicy.Guard

`backend/src/main/java/com/pipeline/report/module/fill/facade/InstanceLockPolicy.java` · enum · 0 个方法

### LockedInstanceContext

`backend/src/main/java/com/pipeline/report/module/fill/facade/LockedInstanceContext.java` · record · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `snapshot` | public | — | — |

## com.pipeline.report.module.fill.infra

### DimDataRepository

`backend/src/main/java/com/pipeline/report/module/fill/infra/DimDataRepository.java` · class · @Repository · 9 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `hasData` | public | OOS_PC_RPT_DIM_DATA | — |
| `load` | public | OOS_PC_RPT_DIM_DATA | — |
| `save` | public | OOS_PC_RPT_DIM_DATA | `auditLogService.record` |
| `invalidateCrossRowManualOverrides` | private | OOS_PC_RPT_DIM_DATA | — |
| `copy` | public | OOS_PC_RPT_DIM_DATA | — |
| `migrate` | public | — | — |
| `migrate (重载2)` | public | OOS_PC_RPT_DIM_DATA | `auditLogService.record` |
| `copyAll` | public | OOS_PC_RPT_DIM_DATA | — |
| `removeBlock` | public | OOS_PC_RPT_DIM_DATA | — |

### DtlDataRepository

`backend/src/main/java/com/pipeline/report/module/fill/infra/DtlDataRepository.java` · class · @Repository · 10 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `hasData` | public | OOS_PC_RPT_DTL_DATA | — |
| `load` | public | OOS_PC_RPT_DTL_DATA | — |
| `lockRevisions` | public | OOS_PC_RPT_DTL_DATA | — |
| `save` | public | OOS_PC_RPT_DTL_DATA | `auditLogService.record` |
| `insertDetailRows` | private | OOS_PC_RPT_DTL_DATA | — |
| `copy` | public | OOS_PC_RPT_DTL_DATA | — |
| `migrate` | public | — | — |
| `migrate (重载2)` | public | OOS_PC_RPT_DTL_DATA | `auditLogService.record` |
| `copyAll` | public | OOS_PC_RPT_DTL_DATA | — |
| `removeBlock` | public | OOS_PC_RPT_DTL_DATA | — |

### EntityDataRepository

`backend/src/main/java/com/pipeline/report/module/fill/infra/EntityDataRepository.java` · class · @Repository · 21 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `requireColumns` | public | — | — |
| `catalog` | private | — | `templateService.findEntityCatalogByTable` |
| `resolveEntityTable` | public | — | `templateService.findEntityCatalogByGid` |
| `requireEntityTable` | private | — | — |
| `legacyEntityTableByGid` | private | OOS_PC_ACCOUNT_ENTITY_REL, OOS_PC_AUDIT_SPEC_CERTS, OOS_PC_SPEC_ASSET_CARD | — |
| `legacyEntityTableByBusinessType` | private | OOS_PC_ACCOUNT_ENTITY_REL, OOS_PC_AUDIT_SPEC_CERTS, OOS_PC_SPEC_ASSET_CARD | — |
| `resolveEntityPk` | public | — | — |
| `hasData` | public | — | `templateService.listEntityDataCatalogs` |
| `lockRevisions` | public | — | — |
| `loadEntityRows` | public | — | — |
| `readColumnIgnoreCase` | private | — | — |
| `saveEntityRows` | public | — | `auditLogService.record` |
| `entityValuesEqual` | private | — | — |
| `convertEntityColumnValue` | private | — | — |
| `copyEntityRows` | public | — | — |
| `migrateEntityRows` | public | — | — |
| `migrateEntityRows (重载2)` | public | — | `auditLogService.record` |
| `copyAll` | public | — | `templateService.listEntityDataCatalogs` |
| `copyEntityTable` | private | — | — |
| `removeBlock` | public | — | `templateService.findEntityCatalogByGid` |
| `hasMaterialData` | public | OOS_PC_RPT_DIM_DATA, OOS_PC_RPT_DTL_DATA, OOS_PC_SOURCE_IND_REL_UNIT | `templateService.listEntityDataCatalogs` |

### MaterialInstanceRepository

`backend/src/main/java/com/pipeline/report/module/fill/infra/MaterialInstanceRepository.java` · class · @Repository · 22 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `lock` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `markParentsStale` | public | OOS_PC_RPT_EXECUTION, OOS_PC_RPT_EXEC_SOURCE, OOS_PC_SOURCE_IND_REL_UNIT | — |
| `markStale` | private | — | — |
| `bump` | public | OOS_PC_SOURCE_IND_REL_UNIT | `periodResolver.defaultPeriod`, `periodResolver.resolve` |
| `businessState` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `freeze` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `review` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `isOpenDraft` | public | OOS_PC_RPT_APPROVAL_ROUND | — |
| `reopen` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `updateApprovalPointer` | public | OOS_PC_RPT_APPROVAL_ROUND, OOS_PC_SOURCE_IND_REL_UNIT | — |
| `mergeBlockMetadata` | public | OOS_PC_SOURCE_IND_REL_UNIT | `periodResolver.defaultPeriod`, `periodResolver.resolve` |
| `recordAggregationBlockState` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `versionIds` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `materialIds` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `resetOverride` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `existing` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `validBinding` | public | OOS_PC_AUDIT_DATA_VERSION, OOS_PC_RPT_MATERIAL_SCOPE, OOS_PC_RPT_TASK_BINDING | — |
| `preparingCopy` | public | OOS_PC_AUDIT_DATA_VERSION, OOS_PC_RPT_VERSION_EXT | — |
| `insert` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `attachRound` | public | OOS_PC_RPT_APPROVAL_ROUND, OOS_PC_SOURCE_IND_REL_UNIT | — |
| `adopt` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `isCopyTarget` | public | OOS_PC_RPT_VERSION_EXT, OOS_PC_SOURCE_IND_REL_UNIT | — |

## com.pipeline.report.module.fill.web

### MaterialFillController

`backend/src/main/java/com/pipeline/report/module/fill/web/MaterialFillController.java` · class · @RestController · 15 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `BlockRequest` | public | — | — |
| `MultiRequest` | public | — | — |
| `BusinessRequest` | public | — | — |
| `SaveResult` | public | — | — |
| `MultiResult` | public | — | — |
| `BusinessResult` | public | — | — |
| `FreezeResult` | public | — | — |
| `ReviewResult` | public | — | — |
| `saveBlock` | public | — | — |
| `saveMultiOrgBlock` | public | — | — |
| `setBusinessState` | public | — | — |
| `freeze` | public | — | — |
| `unfreeze` | public | — | — |
| `setFreeze` | private | — | — |
| `reviewCopiedAggregation` | public | — | — |

## com.pipeline.report.module.job

### AsyncJobService

`backend/src/main/java/com/pipeline/report/module/job/AsyncJobService.java` · class · @Service · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `createJob` | public | — | — |
| `runAsync` | public | — | — |
| `getJob` | public | — | — |
| `listJobs` | public | — | — |

### AuditLogService

`backend/src/main/java/com/pipeline/report/module/job/AuditLogService.java` · class · @Service · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `record` | public | — | — |
| `record (重载2)` | public | — | — |
| `queryLogs` | public | — | — |
| `queryLogs (重载2)` | public | — | — |

### JobAndAuditController

`backend/src/main/java/com/pipeline/report/module/job/JobAndAuditController.java` · class · @RestController · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listAuditLogs` | public | — | `auditLogService.queryLogs`, `authAdapter.requireMenu` |
| `listJobs` | public | — | `asyncJobService.listJobs` |
| `getJob` | public | — | `asyncJobService.getJob` |
| `requireJobAccess` | private | — | — |

## com.pipeline.report.module.ops.application

### OfflineTemplateRebuildService

`backend/src/main/java/com/pipeline/report/module/ops/application/OfflineTemplateRebuildService.java` · class · @Service · 11 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `dataTables` | private | — | `templateService.listEntityDataCatalogs` |
| `dryRun` | public | — | — |
| `execute` | public | — | `auditLogService.record`, `templateService.importT1Templates` |
| `requireAdmin` | private | — | `authAdapter.requireMenu` |
| `analyze` | private | OOS_PC_AUDIT_DATA_VERSION, OOS_PC_RPT_APPROVAL_ROUND, OOS_PC_RPT_BOUND_FIELD, OOS_PC_RPT_DIM_FIELD, OOS_PC_RPT_DTL_FIELD, OOS_PC_RPT_MATERIAL_SCOPE, OOS_PC_RPT_RULE, OOS_PC_RPT_TASK_BINDING, OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_BLOCK, OOS_PC_RPT_TMPL_VERSION, OOS_PC_RPT_VERSION_EXT, OOS_PC_SOURCE_INDEX, OOS_PC_SOURCE_IND_REL_UNIT | `templateService.fetchProfileReferrersForRebuild` |
| `templateLabel` | private | OOS_PC_RPT_TEMPLATE | — |
| `deleteMaterialsAndTemplates` | private | OOS_PC_RPT_APPROVAL_ACTION, OOS_PC_RPT_APPROVAL_ROUND, OOS_PC_RPT_ASYNC_JOB, OOS_PC_RPT_CHANGE_LOG, OOS_PC_RPT_EXECUTION, OOS_PC_RPT_EXEC_SOURCE, OOS_PC_RPT_EXEC_STAGE, OOS_PC_RPT_MATERIAL_SCOPE, OOS_PC_RPT_MIGRATION, OOS_PC_RPT_TASK_BINDING, OOS_PC_SOURCE_INDEX, OOS_PC_SOURCE_IND_REL_UNIT | `templateService.deleteTemplate` |
| `restoreBindings` | private | OOS_PC_RPT_MATERIAL_SCOPE, OOS_PC_RPT_TASK_BINDING, OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_VERSION, OOS_PC_SOURCE_INDEX | `taskBindingService.registerNewMaterial` |
| `writeBackup` | private | — | — |
| `suffixOf` | private | — | — |
| `placeholders` | private | — | — |

### OfflineTemplateRebuildService.RebuildPlan

`backend/src/main/java/com/pipeline/report/module/ops/application/OfflineTemplateRebuildService.java` · class · 7 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `allCodes` | package | — | — |
| `dataRows` | package | — | — |
| `failedGuards` | package | — | — |
| `buildGuards` | package | — | — |
| `addGuard` | private | — | — |
| `deleteCounts` | package | — | — |
| `toReport` | package | — | — |

## com.pipeline.report.module.ops.web

### OpsTemplateRebuildController

`backend/src/main/java/com/pipeline/report/module/ops/web/OpsTemplateRebuildController.java` · class · @RestController · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `rebuildEntityTemplates` | public | — | `rebuildService.dryRun`, `rebuildService.execute` |

## com.pipeline.report.module.query

### QueryReportService

`backend/src/main/java/com/pipeline/report/module/query/QueryReportService.java` · class · @Service · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `QueryReportService` | public | — | — |
| `executeMaterialQuery` | public | — | — |
| `executeMaterialQuery (重载2)` | public | — | — |
| `executeTemplateQuery` | public | — | — |
| `executeTemplateQuery (重载2)` | public | — | — |
| `exportQueryCsvToTempFile` | public | — | — |

## com.pipeline.report.module.query.application

### QueryReportService

`backend/src/main/java/com/pipeline/report/module/query/application/QueryReportService.java` · class · @Service · 15 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `executeMaterialQuery` | public | — | — |
| `executeMaterialQuery (重载2)` | public | — | — |
| `resolveQueryContext` | private | — | `orgAdapter.listSelfAndDescendants` |
| `executeTemplateQuery` | public | — | — |
| `executeTemplateQuery (重载2)` | public | — | `authAdapter.requireMenu`, `orgAdapter.getOrg` |
| `exportQueryCsvToTempFile` | public | — | — |
| `createExportTempFile` | private | — | — |
| `deleteQuietly` | private | — | — |
| `csvHeader` | private | — | — |
| `csvDataLine` | private | — | — |
| `writeCsvRow` | private | — | — |
| `resolveQueryBlock` | private | — | — |
| `buildResolvedParams` | private | — | — |
| `forEachMappedRow` | private | — | `fetchAdapter.fetchPage` |
| `matchesFilters` | private | — | — |

### QueryReportService.QueryContext

`backend/src/main/java/com/pipeline/report/module/query/application/QueryReportService.java` · class · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `QueryContext` | package | — | — |

### QueryReportService.QueryRows

`backend/src/main/java/com/pipeline/report/module/query/application/QueryReportService.java` · class · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `QueryRows` | package | — | — |
| `add` | package | — | — |
| `writeTo` | package | — | — |

### WorkspaceQueryService

`backend/src/main/java/com/pipeline/report/module/query/application/WorkspaceQueryService.java` · class · @Service · 21 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listMaterials` | public | — | — |
| `listMaterials (重载2)` | public | — | `orgAdapter.listSelfAndDescendants`, `periodResolver.describe`, `periodResolver.resolve` |
| `getMaterialDetail` | public | — | `orgAdapter.getOrg`, `periodResolver.defaultPeriod`, `periodResolver.describe`, `periodResolver.normalize`, `periodResolver.resolve` |
| `getAllBlocksPreview` | public | — | — |
| `getAllBlocks` | public | — | — |
| `getMultiOrgBlockData` | public | — | — |
| `getMultiOrgBlockData (重载2)` | public | — | — |
| `getMultiOrgData` | public | — | — |
| `loadMultiOrgFilteredRows` | public | — | — |
| `selectedCompanies` | private | — | — |
| `loadMultiOrgFilteredRows (重载2)` | private | — | `periodResolver.normalize`, `periodResolver.resolve` |
| `matchesFilters` | private | — | — |
| `insertByCostMonitorId` | private | — | — |
| `compareCostMonitorId` | private | — | — |
| `leadingNumber` | private | — | — |
| `effectiveBlockStates` | private | — | — |
| `blockSupportsAggregation` | private | — | — |
| `aggregatableBlockKeys` | private | — | — |
| `summarizePeriodCompleteness` | private | — | — |
| `hasDependencyStale` | private | — | — |
| `hasIncompleteBlock` | private | — | — |

## com.pipeline.report.module.query.facade

### QueryFacade

`backend/src/main/java/com/pipeline/report/module/query/facade/QueryFacade.java` · interface · 0 个方法

## com.pipeline.report.module.query.infra

### WorkspaceQueryProjection

`backend/src/main/java/com/pipeline/report/module/query/infra/WorkspaceQueryProjection.java` · class · @Repository · 30 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `MaterialRow` | public | — | — |
| `MaterialBlocks` | public | — | — |
| `ManageableScope` | public | — | — |
| `CopyMeta` | public | — | — |
| `resolveManageableScope` | public | — | `orgAdapter.listSelfAndDescendants` |
| `verifyManageable` | public | — | — |
| `findMaterialsForComps` | public | OOS_PC_RPT_APPROVAL_ROUND, OOS_PC_RPT_MATERIAL_SCOPE, OOS_PC_RPT_TASK_BINDING, OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_VERSION, OOS_PC_RPT_VERSION_EXT, OOS_PC_SOURCE_INDEX, OOS_PC_SOURCE_IND_REL_UNIT | — |
| `findChildMaterialsForComps` | public | OOS_PC_RPT_APPROVAL_ROUND, OOS_PC_RPT_MATERIAL_SCOPE, OOS_PC_RPT_TASK_BINDING, OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_VERSION, OOS_PC_RPT_VERSION_EXT, OOS_PC_SOURCE_INDEX, OOS_PC_SOURCE_IND_REL_UNIT | — |
| `loadMaterialBlocks` | public | OOS_PC_RPT_FETCH_PLAN, OOS_PC_RPT_TMPL_BLOCK | — |
| `findLatestReject` | public | OOS_PC_RPT_APPROVAL_ACTION | — |
| `findBindingSourcePolicy` | public | OOS_PC_RPT_TASK_BINDING | — |
| `findMaterialName` | public | OOS_PC_SOURCE_INDEX | — |
| `findLockedFetchRoutes` | public | OOS_PC_RPT_FETCH_PROFILE, OOS_PC_RPT_FETCH_PROFILE_ITEM, OOS_PC_RPT_VERSION_EXT | — |
| `findSiblingInstances` | public | OOS_PC_RPT_APPROVAL_ROUND, OOS_PC_SOURCE_IND_REL_UNIT | — |
| `findLastFetchTime` | public | OOS_PC_RPT_EXECUTION | — |
| `findCopyMeta` | public | OOS_PC_AUDIT_DATA_VERSION, OOS_PC_SOURCE_IND_REL_UNIT | — |
| `findRelUnitGidByComp` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `findUnitRevs` | public | OOS_PC_SOURCE_IND_REL_UNIT | — |
| `loadBlockRows` | public | — | `periodResolver.defaultPeriod`, `periodResolver.resolve` |
| `countBlockRows` | public | OOS_PC_RPT_DTL_DATA | — |
| `loadDimensionRows` | private | OOS_PC_RPT_DIM_DATA | — |
| `loadDtlJsonRows` | private | OOS_PC_RPT_DTL_DATA | — |
| `loadEntityRows` | private | — | — |
| `resolveEntityTable` | private | — | — |
| `requireEntityTable` | private | — | — |
| `requireEntityColumns` | private | — | — |
| `catalog` | private | — | — |
| `legacyEntityTableByGid` | private | OOS_PC_ACCOUNT_ENTITY_REL, OOS_PC_AUDIT_SPEC_CERTS, OOS_PC_SPEC_ASSET_CARD | — |
| `legacyEntityTableByBusinessType` | private | OOS_PC_ACCOUNT_ENTITY_REL, OOS_PC_AUDIT_SPEC_CERTS, OOS_PC_SPEC_ASSET_CARD | — |
| `rawAggregationEnabled` | private | — | — |

## com.pipeline.report.module.query.web

### MetaQueryController

`backend/src/main/java/com/pipeline/report/module/query/web/MetaQueryController.java` · class · @RestController · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `me` | public | — | `authAdapter.listAllUsers`, `orgAdapter.getOrg`, `orgAdapter.listSelfAndDescendants` |
| `orgTree` | public | — | `orgAdapter.listAllActiveOrgs` |
| `manageableOrgs` | public | — | `orgAdapter.listSelfAndDescendants` |
| `listResources` | public | — | — |
| `listEnums` | public | — | — |
| `listSystemFields` | public | — | — |

### QueryReportController

`backend/src/main/java/com/pipeline/report/module/query/web/QueryReportController.java` · class · @RestController · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `searchQueryReport` | public | — | `authAdapter.requireMenu`, `fetchAdapter.fetchPage` |
| `executeQueryTemplate` | public | — | `queryReportService.executeTemplateQuery` |
| `enforceManageableOrgParams` | private | — | `orgAdapter.getOrg`, `orgAdapter.listSelfAndDescendants` |
| `resolvePageNum` | private | — | — |

### WorkspaceQueryController

`backend/src/main/java/com/pipeline/report/module/query/web/WorkspaceQueryController.java` · class · @RestController · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listMaterials` | public | — | `workspaceQueryService.listMaterials` |
| `queryMaterial` | public | — | `queryReportService.executeMaterialQuery` |
| `exportQueryCsv` | public | — | `queryReportService.exportQueryCsvToTempFile` |
| `getMaterial` | public | — | `workspaceQueryService.getMaterialDetail` |
| `getAllBlocks` | public | — | `workspaceQueryService.getAllBlocksPreview` |
| `getMultiOrgData` | public | — | `workspaceQueryService.getMultiOrgBlockData` |

## com.pipeline.report.module.task

### TaskAndVersionService

`backend/src/main/java/com/pipeline/report/module/task/TaskAndVersionService.java` · class · @Service · 8 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listTasks` | public | — | — |
| `listTaskScopes` | public | — | — |
| `updateTaskScope` | public | — | — |
| `listDataVersions` | public | — | — |
| `setVersionFreeze` | public | — | — |
| `bindFetchProfile` | public | — | — |
| `copyDataVersion` | public | — | — |
| `copyDataVersion (重载2)` | public | — | — |

### TaskBindingService

`backend/src/main/java/com/pipeline/report/module/task/TaskBindingService.java` · class · @Service · 12 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ensureDefaultQueryMaterial` | public | — | — |
| `listTaskBindings` | public | — | — |
| `registerNewMaterial` | public | — | — |
| `registerNewMaterial (重载2)` | public | — | — |
| `createInitialBinding` | public | — | — |
| `createInitialBinding (重载2)` | public | — | — |
| `updateBindingConfig` | public | — | — |
| `updateBindingConfig (重载2)` | public | — | — |
| `updateBindingConfig (重载3)` | public | — | — |
| `updateDisplayOrder` | public | — | — |
| `previewRebind` | public | — | — |
| `adoptMigration` | public | — | — |

## com.pipeline.report.module.task.application

### BindingRules

`backend/src/main/java/com/pipeline/report/module/task/application/BindingRules.java` · class · @Service · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `verifyNoMixedQueryBlocks` | package | — | `templateService.getVersionDefinition` |
| `verifyLatestPublishedVersionForTask` | package | — | `templateService.getVersionDefinition`, `templateService.latestPublishedVersion` |

### BindingUseCase

`backend/src/main/java/com/pipeline/report/module/task/application/BindingUseCase.java` · class · @Service · 13 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ensureDefaultQueryMaterial` | public | — | `authAdapter.requireMenu`, `templateService.ensureDefaultQueryTemplate` |
| `listTaskBindings` | public | — | `authAdapter.requireMenu`, `templateService.bindingSummaries` |
| `registerNewMaterial` | public | — | — |
| `registerNewMaterial (重载2)` | public | — | `authAdapter.requireMenu`, `templateService.isQueryOnlyVersion` |
| `createInitialBinding` | public | — | — |
| `createInitialBinding (重载2)` | public | — | `auditLogService.record`, `authAdapter.requireMenu`, `templateService.isQueryOnlyVersion` |
| `updateBindingConfig` | public | — | — |
| `updateBindingConfig (重载2)` | public | — | — |
| `updateBindingConfig (重载3)` | public | — | `authAdapter.requireMenu`, `templateService.isQueryOnlyVersion` |
| `applyIsComAnnSwitch` | private | — | `auditLogService.record` |
| `updateDisplayOrder` | public | — | `auditLogService.record`, `authAdapter.requireMenu` |
| `updateMaterialScopesInternal` | private | — | — |
| `assertUnitsRemovable` | private | — | — |

### DataVersionUseCase

`backend/src/main/java/com/pipeline/report/module/task/application/DataVersionUseCase.java` · class · @Service · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listDataVersions` | public | — | — |
| `setVersionFreeze` | public | — | `auditLogService.record`, `authAdapter.requireMenu` |
| `bindFetchProfile` | public | — | `auditLogService.record`, `authAdapter.requireMenu`, `fetchProfileService.assertProfileCompatibleWithDataVersion`, `fetchProfileService.requireEnabledName` |
| `copyDataVersion` | public | — | — |
| `copyDataVersion (重载2)` | public | — | `auditLogService.record`, `authAdapter.requireMenu`, `fetchProfileService.assertProfileCompatibleWithDataVersion`, `fetchProfileService.requireEnabledName` |

### RebindMigrationUseCase

`backend/src/main/java/com/pipeline/report/module/task/application/RebindMigrationUseCase.java` · class · @Service · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `previewRebind` | public | SYS_MOCK_ORG | `authAdapter.requireMenu`, `fetchProfileService.rebindBlockers`, `templateService.getVersionDefinition`, `templateService.isQueryOnlyVersion` |
| `adoptMigration` | public | — | `auditLogService.record`, `authAdapter.requireMenu`, `fetchProfileService.rebindBlockers`, `templateService.getVersionDefinition`, `templateService.isQueryOnlyVersion` |
| `entityResourceSignature` | private | — | — |
| `computeSchemaDiff` | private | — | — |

### TaskScopeUseCase

`backend/src/main/java/com/pipeline/report/module/task/application/TaskScopeUseCase.java` · class · @Service · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listTasks` | public | — | — |
| `listTaskScopes` | public | SYS_MOCK_ORG | `authAdapter.requireMenu` |
| `updateTaskScope` | public | — | `authAdapter.requireMenu` |

## com.pipeline.report.module.task.facade

### TaskFacade

`backend/src/main/java/com/pipeline/report/module/task/facade/TaskFacade.java` · class · @Service · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `Task` | public | — | — |
| `Version` | public | — | — |
| `Binding` | public | — | — |
| `task` | public | — | — |
| `version` | public | — | — |
| `binding` | public | — | — |

## com.pipeline.report.module.task.infra

### DataVersionRepository

`backend/src/main/java/com/pipeline/report/module/task/infra/DataVersionRepository.java` · class · @Repository · 10 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listDataVersions` | public | OOS_PC_AUDIT_DATA_VERSION, OOS_PC_RPT_FETCH_PROFILE, OOS_PC_RPT_VERSION_EXT, OOS_PC_SOURCE_IND_REL_UNIT | — |
| `freeze` | public | OOS_PC_RPT_VERSION_EXT | — |
| `bindProfile` | public | OOS_PC_RPT_VERSION_EXT | — |
| `owners` | public | OOS_PC_AUDIT_DATA_VERSION | — |
| `extension` | public | OOS_PC_RPT_VERSION_EXT | — |
| `insert` | public | OOS_PC_AUDIT_DATA_VERSION | — |
| `beginCopy` | public | OOS_PC_RPT_VERSION_EXT | — |
| `finishCopy` | public | OOS_PC_RPT_VERSION_EXT | — |
| `ids` | public | OOS_PC_AUDIT_DATA_VERSION | — |
| `snapshot` | public | OOS_PC_AUDIT_DATA_VERSION, OOS_PC_RPT_VERSION_EXT | — |

### MaterialCatalogRepository

`backend/src/main/java/com/pipeline/report/module/task/infra/MaterialCatalogRepository.java` · class · @Repository · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `defaultCount` | public | OOS_PC_SOURCE_INDEX | — |
| `insertDefault` | public | OOS_PC_SOURCE_INDEX | — |
| `insert` | public | OOS_PC_SOURCE_INDEX | — |
| `split` | public | OOS_PC_SOURCE_INDEX | — |
| `currentIsComAnn` | public | OOS_PC_SOURCE_INDEX | — |
| `belongsToTask` | public | OOS_PC_SOURCE_INDEX | — |

### MaterialScopeRepository

`backend/src/main/java/com/pipeline/report/module/task/infra/MaterialScopeRepository.java` · class · @Repository · 7 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `active` | public | OOS_PC_RPT_MATERIAL_SCOPE | — |
| `deactivate` | public | OOS_PC_RPT_MATERIAL_SCOPE | — |
| `count` | public | OOS_PC_RPT_MATERIAL_SCOPE | — |
| `restore` | public | OOS_PC_RPT_MATERIAL_SCOPE | — |
| `insert` | public | OOS_PC_RPT_MATERIAL_SCOPE | — |
| `blocked` | public | OOS_PC_RPT_APPROVAL_ROUND, OOS_PC_SOURCE_IND_REL_UNIT | — |
| `byBinding` | public | OOS_PC_RPT_MATERIAL_SCOPE | — |

### MigrationRepository

`backend/src/main/java/com/pipeline/report/module/task/infra/MigrationRepository.java` · class · @Repository · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `insert` | public | OOS_PC_RPT_MIGRATION | — |
| `find` | public | OOS_PC_RPT_MIGRATION | — |
| `commit` | public | OOS_PC_RPT_MIGRATION | — |

### TaskBindingRepository

`backend/src/main/java/com/pipeline/report/module/task/infra/TaskBindingRepository.java` · class · @Repository · 15 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `preparing` | public | OOS_PC_RPT_TASK_BINDING | — |
| `insertDefault` | public | OOS_PC_RPT_TASK_BINDING | — |
| `count` | public | OOS_PC_RPT_TASK_BINDING | — |
| `insert` | public | OOS_PC_RPT_TASK_BINDING | — |
| `lock` | public | OOS_PC_RPT_TASK_BINDING | — |
| `validation` | public | OOS_PC_RPT_TASK_BINDING | — |
| `proxy` | public | OOS_PC_RPT_TASK_BINDING | — |
| `policy` | public | OOS_PC_RPT_TASK_BINDING | — |
| `updatePolicy` | public | OOS_PC_RPT_TASK_BINDING | — |
| `find` | public | OOS_PC_RPT_TASK_BINDING | — |
| `previewInstances` | public | OOS_PC_AUDIT_DATA_VERSION, OOS_PC_RPT_APPROVAL_ROUND, OOS_PC_RPT_VERSION_EXT, OOS_PC_SOURCE_IND_REL_UNIT | — |
| `prepare` | public | OOS_PC_RPT_TASK_BINDING | — |
| `adopt` | public | OOS_PC_RPT_TASK_BINDING | — |
| `list` | public | OOS_PC_RPT_TASK_BINDING, OOS_PC_SOURCE_INDEX | — |
| `snapshot` | public | OOS_PC_RPT_TASK_BINDING | — |

### TaskRepository

`backend/src/main/java/com/pipeline/report/module/task/infra/TaskRepository.java` · class · @Repository · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listTasks` | public | OOS_PC_AUDIT_TASKS | — |
| `lock` | public | OOS_PC_AUDIT_TASKS | — |
| `count` | public | OOS_PC_AUDIT_TASKS | — |
| `snapshot` | public | OOS_PC_AUDIT_TASKS | — |

### TaskScopeRepository

`backend/src/main/java/com/pipeline/report/module/task/infra/TaskScopeRepository.java` · class · @Repository · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `list` | public | OOS_PC_AUDIT_TASK_SCOPE | — |
| `update` | public | OOS_PC_AUDIT_TASK_SCOPE | — |
| `companies` | public | OOS_PC_AUDIT_TASK_SCOPE | — |
| `count` | public | OOS_PC_AUDIT_TASK_SCOPE | — |

## com.pipeline.report.module.task.web

### TaskController

`backend/src/main/java/com/pipeline/report/module/task/web/TaskController.java` · class · @RestController · 17 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `listTasks` | public | — | — |
| `listScopes` | public | — | — |
| `updateScope` | public | — | — |
| `listDataVersions` | public | — | — |
| `copyDataVersion` | public | — | — |
| `bindFetchProfile` | public | — | — |
| `freezeVersion` | public | — | — |
| `unfreezeVersion` | public | — | — |
| `registerMaterial` | public | — | — |
| `listBindings` | public | — | — |
| `createBinding` | public | — | — |
| `updateBinding` | public | — | — |
| `updateDisplayOrder` | public | — | — |
| `previewRebind` | public | — | — |
| `adoptRebind` | public | — | — |
| `parseRequiredLong` | private | — | — |
| `parseOptionalLong` | private | — | — |

### TaskDtos

`backend/src/main/java/com/pipeline/report/module/task/web/TaskDtos.java` · class · 27 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `TaskDtos` | private | — | — |
| `ScopePatch` | public | — | — |
| `CopyRequest` | public | — | — |
| `ProfileRequest` | public | — | — |
| `MaterialRequest` | public | — | — |
| `BindingRequest` | public | — | — |
| `BindingPatch` | public | — | — |
| `OrderRequest` | public | — | — |
| `PreviewRequest` | public | — | — |
| `AdoptRequest` | public | — | — |
| `Task` | public | — | — |
| `Scope` | public | — | — |
| `Updated` | public | — | — |
| `Version` | public | — | — |
| `CopyResult` | public | — | — |
| `Profile` | public | — | — |
| `Freeze` | public | — | — |
| `Material` | public | — | — |
| `Binding` | public | — | — |
| `Created` | public | — | — |
| `Config` | public | — | — |
| `Order` | public | — | — |
| `FrozenBlocker` | public | — | — |
| `BlockDiff` | public | — | — |
| `Diff` | public | — | — |
| `Preview` | public | — | — |
| `Adopted` | public | — | — |

## com.pipeline.report.module.template

### EntityCatalogSyncService

`backend/src/main/java/com/pipeline/report/module/template/EntityCatalogSyncService.java` · class · @Service · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `lastSyncResult` | public | — | — |
| `sync` | public | — | — |

### HeaderAssembler

`backend/src/main/java/com/pipeline/report/module/template/HeaderAssembler.java` · class · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `HeaderAssembler` | private | — | — |
| `parseHeaderPath` | public | — | — |
| `assemble` | public | — | — |

### HeaderAssembler.AssembledHeader

`backend/src/main/java/com/pipeline/report/module/template/HeaderAssembler.java` · class · 0 个方法

### HeaderAssembler.HeaderGroup

`backend/src/main/java/com/pipeline/report/module/template/HeaderAssembler.java` · class · 0 个方法

### TemplateController

`backend/src/main/java/com/pipeline/report/module/template/TemplateController.java` · class · @Component · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `count` | public | — | `catalogService.countTemplates` |

### TemplateExcelImportService

`backend/src/main/java/com/pipeline/report/module/template/TemplateExcelImportService.java` · class · @Service · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `generateStandardTemplateWorkbook` | public | — | — |
| `previewExcel` | public | — | — |
| `createTemplatesFromPreview` | public | — | — |

### TemplateService

`backend/src/main/java/com/pipeline/report/module/template/TemplateService.java` · class · @Service · 30 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `countTemplates` | public | — | `catalogService.countTemplates` |
| `listTemplates` | public | — | `catalogService.listTemplates` |
| `listTemplates (重载2)` | public | — | `catalogService.listTemplates` |
| `getPublishOverview` | public | — | `catalogService.getPublishOverview` |
| `listCustomTypes` | public | — | `catalogService.listCustomTypes` |
| `createCustomType` | public | — | `catalogService.createCustomType` |
| `deleteCustomType` | public | — | `catalogService.deleteCustomType` |
| `isQueryOnlyVersion` | public | — | `catalogService.isQueryOnlyVersion` |
| `ensureTable49PresetStructure` | public | — | `catalogService.ensureTable49PresetStructure` |
| `ensureDefaultQueryTemplate` | public | — | `catalogService.ensureDefaultQueryTemplate` |
| `listVersions` | public | — | `draftService.listVersions` |
| `createTemplate` | public | — | `catalogService.createTemplate` |
| `deleteTemplate` | public | — | `catalogService.deleteTemplate` |
| `fetchProfileReferrersForRebuild` | public | — | `catalogService.fetchProfileReferrers` |
| `createDraftFromPublished` | public | — | `draftService.createDraftFromPublished` |
| `getVersionDetail` | public | — | `draftService.getVersionDetail` |
| `saveDraft` | public | — | `draftService.saveDraft` |
| `checkDraft` | public | — | `draftService.checkDraft` |
| `publishDraft` | public | — | `publishService.publishDraft` |
| `resolveExcelImportPolicy` | public | — | — |
| `listEntityDataCatalogs` | public | — | `catalogService.listEntityDataCatalogs` |
| `findEntityCatalogByGid` | public | — | `catalogService.findEntityCatalogByGid` |
| `findEntityCatalogByTable` | public | — | `catalogService.findEntityCatalogByTable` |
| `importT1Templates` | public | — | `excelImportService.importT1Templates` |
| `exportConfigBundle` | public | — | `bundleService.exportConfigBundle` |
| `getSampleConfigBundle` | public | — | `bundleService.getSampleConfigBundle` |
| `previewConfigBundleImport` | public | — | `bundleService.previewConfigBundleImport` |
| `importConfigBundleToDraft` | public | — | `bundleService.importConfigBundleToDraft` |
| `computeCanonicalFingerprint` | public | — | `bundleService.computeCanonicalFingerprint` |
| `canonicalizeForHash` | private | — | — |

## com.pipeline.report.module.template.application

### EntityCatalogSyncService

`backend/src/main/java/com/pipeline/report/module/template/application/EntityCatalogSyncService.java` · class · @Service · 18 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `run` | public | — | — |
| `lastSyncResult` | public | — | — |
| `sync` | public | — | — |
| `syncFromPath` | public | — | — |
| `resolveFilePath` | private | — | — |
| `readCatalogFile` | private | — | — |
| `validateStructure` | private | — | — |
| `applyEntry` | private | OOS_PC_RPT_CUSTOM_TYPE, OOS_PC_RPT_RESOURCE | — |
| `skip` | private | — | — |
| `validateSoft` | private | — | — |
| `familyOf` | private | — | — |
| `normalizeColumn` | private | — | — |
| `putIfPresent` | private | — | — |
| `recordAudit` | private | — | `auditLogService.record` |
| `castList` | private | — | — |
| `str` | private | — | — |
| `longOrNull` | private | — | — |
| `intOrNull` | private | — | — |

### TemplateBundleService

`backend/src/main/java/com/pipeline/report/module/template/application/TemplateBundleService.java` · class · @Service · 15 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `BundlePlan` | private | — | — |
| `exportConfigBundle` | public | — | `draftService.getVersionDetail` |
| `getSampleConfigBundle` | public | — | — |
| `previewConfigBundleImport` | public | — | — |
| `previewBundle` | public | — | — |
| `importConfigBundleToDraft` | public | — | — |
| `applyBundle` | public | — | `auditLogService.record`, `catalogService.createTemplate`, `draftService.createDraftFromPublished`, `draftService.saveDraft` |
| `computeCanonicalFingerprint` | public | — | — |
| `buildBundlePlanOutsideTx` | private | — | — |
| `patchIntraPackageRefs` | private | — | — |
| `toResponseItem` | private | — | — |
| `buildBundleResponse` | private | — | — |
| `loadExistingSnapshot` | private | — | `draftService.getVersionDetail` |
| `resolveExportVersionGid` | private | — | — |
| `extractPortableTemplates` | private | — | — |

### TemplateCatalogService

`backend/src/main/java/com/pipeline/report/module/template/application/TemplateCatalogService.java` · class · @Service · 31 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `countTemplates` | public | — | — |
| `listTemplates` | public | — | — |
| `getPublishOverview` | public | — | — |
| `listCustomTypes` | public | — | — |
| `createCustomType` | public | — | — |
| `deleteCustomType` | public | — | — |
| `createTemplate` | public | — | `auditLogService.record`, `draftService.copyVersionContent`, `draftService.getVersionDetail` |
| `deleteTemplate` | public | — | `auditLogService.record`, `draftService.evictPublishedCache` |
| `ensureDefaultQueryTemplate` | public | — | — |
| `ensureTable49PresetStructure` | public | — | — |
| `getVersionDefinition` | public | — | `draftService.getVersionDefinition` |
| `isQueryOnlyVersion` | public | — | — |
| `listEntityDataCatalogs` | public | — | — |
| `findEntityCatalogByGid` | public | — | — |
| `findEntityCatalogByTable` | public | — | — |
| `fetchProfileReferrers` | public | — | — |
| `activeVersion` | private | — | — |
| `requireTemplateViewMenu` | private | — | — |
| `validateCopySource` | private | — | `draftService.getVersionDetail` |
| `initBlocks` | private | — | — |
| `ensureDynamicHeaderPreset` | private | — | — |
| `defaultDynamicHeaderExport` | private | — | — |
| `buildTable49PlaceNameItem` | private | — | — |
| `isFixedItemField` | private | — | — |
| `normalizeHeaderPathString` | private | — | — |
| `buildCellCfg` | private | — | — |
| `reqString` | private | — | — |
| `listEnabledResources` | public | — | — |
| `listEnabledEnumDicts` | public | — | — |
| `latestPublishedVersion` | public | — | — |
| `bindingSummaries` | public | — | — |

### TemplateDraftService

`backend/src/main/java/com/pipeline/report/module/template/application/TemplateDraftService.java` · class · @Service · 17 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `evictPublishedCache` | public | — | — |
| `listVersions` | public | — | — |
| `createDraftFromPublished` | public | — | — |
| `getVersionDetail` | public | — | — |
| `getVersionDefinition` | public | — | — |
| `saveDraft` | public | — | `auditLogService.record` |
| `checkDraftDomain` | public | — | — |
| `checkDraft` | public | — | — |
| `buildCheckContext` | public | — | — |
| `copyVersionContent` | public | — | — |
| `toCommonIssue` | public | — | — |
| `requireTemplateViewMenu` | private | — | — |
| `ensureRuleKeysUniquePerBlock` | private | — | — |
| `ensureReferencedRuleKeysKept` | private | — | — |
| `collectDirectExternalTemplateGids` | private | — | — |
| `copyDefinition` | private | — | — |
| `summarizeRefs` | package | — | — |

### TemplateExcelImportService

`backend/src/main/java/com/pipeline/report/module/template/application/TemplateExcelImportService.java` · class · @Service · 9 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `generateStandardTemplateWorkbook` | public | — | — |
| `previewExcel` | public | — | — |
| `createTemplatesFromPreview` | public | — | `auditLogService.record` |
| `importT1Templates` | public | — | `catalogService.createTemplate`, `draftService.saveDraft`, `publishService.publishDraft` |
| `createAndSaveDraftTemplate` | private | — | `catalogService.createTemplate`, `draftService.saveDraft` |
| `buildPreviewResponse` | private | — | — |
| `addError` | private | — | — |
| `requireColumns` | private | — | — |
| `parseYesNo` | private | — | — |

### TemplatePublishService

`backend/src/main/java/com/pipeline/report/module/template/application/TemplatePublishService.java` · class · @Service · 7 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `publishDraft` | public | — | — |
| `publishDraftWithHook` | public | — | `auditLogService.record`, `draftService.buildCheckContext`, `draftService.getVersionDetail` |
| `computeDefinitionHash` | public | — | — |
| `assertCheckPassed` | private | — | — |
| `verifyAndSnapshotRoutedFetchPlans` | private | — | — |
| `verifyAndReplayIdempotent` | private | — | `draftService.getVersionDetail` |
| `verifyIdempotentGid` | private | — | — |

## com.pipeline.report.module.template.domain

### BlockStructureValidator

`backend/src/main/java/com/pipeline/report/module/template/domain/BlockStructureValidator.java` · class · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `validate` | public | — | — |
| `resolveAggFieldKeys` | package | — | — |
| `validateQueryConfig` | private | — | — |
| `checkDynamicHeaderExport` | private | — | — |
| `isFixedItemField` | private | — | — |

### BundlePlanner

`backend/src/main/java/com/pipeline/report/module/template/domain/BundlePlanner.java` · class · 12 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `BundlePlanner` | private | — | — |
| `ExistingTemplateSnapshot` | public | — | — |
| `PlannedTemplateItem` | public | — | — |
| `sortTemplatesByDependency` | public | — | — |
| `collectPackageDependencies` | public | — | — |
| `planTemplate` | public | — | — |
| `toPortableTemplate` | public | — | — |
| `normalizePortableForFingerprint` | public | — | — |
| `computeCanonicalFingerprint` | public | — | — |
| `buildImportManifest` | public | — | — |
| `buildSampleConfigBundle` | public | — | — |
| `deepCopyMap` | public | — | — |

### DefinitionCanonicalizer

`backend/src/main/java/com/pipeline/report/module/template/domain/DefinitionCanonicalizer.java` · class · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `DefinitionCanonicalizer` | private | — | — |
| `canonicalize` | public | — | — |

### EntityBindingValidator

`backend/src/main/java/com/pipeline/report/module/template/domain/EntityBindingValidator.java` · class · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `validate` | public | — | — |

### FetchPlanValidator

`backend/src/main/java/com/pipeline/report/module/template/domain/FetchPlanValidator.java` · class · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `validate` | public | — | — |
| `validateRoutedPlans` | public | — | — |

### RuleAstAndDagValidator

`backend/src/main/java/com/pipeline/report/module/template/domain/RuleAstAndDagValidator.java` · class · 7 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `validate` | public | — | — |
| `validateExpressionSyntaxAndIdentifiers` | private | — | — |
| `validateSources` | private | — | — |
| `checkCalcScopeOverlap` | private | — | — |
| `normalizeItemKey` | private | — | — |
| `extractRuleDeps` | private | — | — |
| `hasExternalTemplateCycle` | private | — | — |

### T1BlockMapper

`backend/src/main/java/com/pipeline/report/module/template/domain/T1BlockMapper.java` · class · 17 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `T1BlockMapper` | private | — | — |
| `NormalizedReportType` | public | — | — |
| `buildBlocksFromT1` | public | — | — |
| `convertSingleT1Block` | public | — | — |
| `buildEntityFieldsFromT1` | public | — | — |
| `buildPersistedExcelBlock` | public | — | — |
| `normalizeReportType` | public | — | — |
| `isEntityTypeAttempt` | public | — | — |
| `buildTable49PlaceNameItem` | public | — | — |
| `convertT1ExpressionRules` | private | — | — |
| `defaultTable43DynamicHeaderExport` | private | — | — |
| `defaultTable49DynamicHeaderExport` | private | — | — |
| `defaultDynamicHeaderExport` | private | — | — |
| `isFixedItemField` | private | — | — |
| `normalizeHeaderPathString` | private | — | — |
| `buildCellCfg` | private | — | — |
| `normalizeQueryMode` | private | — | — |

### TemplateCheckContext

`backend/src/main/java/com/pipeline/report/module/template/domain/TemplateCheckContext.java` · record · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ExternalTemplateSnapshot` | public | — | — |
| `EntityCatalogSnapshot` | public | — | — |
| `RoutedFetchPlanRef` | public | — | — |

### TemplateCheckEngine

`backend/src/main/java/com/pipeline/report/module/template/domain/TemplateCheckEngine.java` · class · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `check` | public | — | — |

### ValidationIssue

`backend/src/main/java/com/pipeline/report/module/template/domain/ValidationIssue.java` · record · 7 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `isBlocking` | public | — | — |
| `blocking` | public | — | — |
| `blocking (重载2)` | public | — | — |
| `blockingField` | public | — | — |
| `blockingItem` | public | — | — |
| `blockingRule` | public | — | — |
| `warningRule` | public | — | — |

## com.pipeline.report.module.template.facade

### EntityCatalogMeta

`backend/src/main/java/com/pipeline/report/module/template/facade/EntityCatalogMeta.java` · record · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `toLegacyMap` | public | — | — |
| `deepFreeze` | package | — | — |
| `deepUnfreeze` | package | — | — |

### TemplateDefinition

`backend/src/main/java/com/pipeline/report/module/template/facade/TemplateDefinition.java` · record · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `isPublished` | public | — | — |
| `isQueryOnly` | public | — | — |
| `toLegacyMap` | public | — | — |

### TemplateFacade

`backend/src/main/java/com/pipeline/report/module/template/facade/TemplateFacade.java` · interface · 0 个方法

### TemplateFacade.BindingSummary

`backend/src/main/java/com/pipeline/report/module/template/facade/TemplateFacade.java` · record · 0 个方法

## com.pipeline.report.module.template.infra

### CatalogResourceRepository

`backend/src/main/java/com/pipeline/report/module/template/infra/CatalogResourceRepository.java` · class · @Repository · 21 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `PhysicalColumnInfo` | public | — | — |
| `EnabledResourceCatalog` | public | — | — |
| `findByKind` | public | OOS_PC_RPT_RESOURCE | — |
| `findContractJson` | public | OOS_PC_RPT_RESOURCE | — |
| `findSummaryForSync` | public | OOS_PC_RPT_RESOURCE | — |
| `updateByNaturalKey` | public | OOS_PC_RPT_RESOURCE | — |
| `UpsertResult` | public | — | — |
| `findGidByNaturalKey` | public | OOS_PC_RPT_RESOURCE | — |
| `upsertResource` | public | OOS_PC_RPT_RESOURCE | — |
| `setEnabled` | public | OOS_PC_RPT_RESOURCE | — |
| `existsEnumDict` | public | OOS_PC_RPT_RESOURCE | — |
| `probePhysicalTable` | public | — | — |
| `findCatalogRefs` | public | OOS_PC_RPT_CUSTOM_TYPE, OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_BLOCK, OOS_PC_RPT_TMPL_VERSION | — |
| `findColumnRefs` | public | OOS_PC_RPT_BOUND_FIELD, OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_BLOCK, OOS_PC_RPT_TMPL_VERSION | — |
| `loadAllResourceCodeByGid` | public | OOS_PC_RPT_RESOURCE | — |
| `loadEnabledResourceGidByCode` | public | OOS_PC_RPT_RESOURCE | — |
| `loadEnabledCatalogForExcelPreview` | public | OOS_PC_RPT_RESOURCE | — |
| `listEnabledResources` | public | OOS_PC_RPT_RESOURCE | — |
| `listEnabledEnumDicts` | public | OOS_PC_RPT_RESOURCE | — |
| `str` | private | — | — |
| `intOrNull` | private | — | — |

### CustomTypeRepository

`backend/src/main/java/com/pipeline/report/module/template/infra/CustomTypeRepository.java` · class · @Repository · 8 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `BuiltinType` | private | — | — |
| `ensureBuiltinTypes` | public | OOS_PC_RPT_CUSTOM_TYPE | — |
| `listAll` | public | OOS_PC_RPT_CUSTOM_TYPE | — |
| `existsByCode` | public | OOS_PC_RPT_CUSTOM_TYPE | — |
| `isBuiltin` | public | OOS_PC_RPT_CUSTOM_TYPE | — |
| `insertCustom` | public | OOS_PC_RPT_CUSTOM_TYPE | — |
| `deleteByGid` | public | OOS_PC_RPT_CUSTOM_TYPE | — |
| `upsertBuiltinEntityType` | public | OOS_PC_RPT_CUSTOM_TYPE | — |

### TemplateDefinitionRepository

`backend/src/main/java/com/pipeline/report/module/template/infra/TemplateDefinitionRepository.java` · class · @Repository · 66 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `BlockMeta` | public | — | — |
| `PresetBlockRow` | public | — | — |
| `EnabledResourceCatalog` | public | — | — |
| `PreparedVersionBlocks` | public | — | — |
| `PreparedBlock` | public | — | — |
| `PreparedField` | public | — | — |
| `PreparedDimItem` | public | — | — |
| `PreparedRule` | public | — | — |
| `PreparedFetchPlan` | public | — | — |
| `FetchPlanRouteDetail` | public | — | — |
| `listBlockMetaByVersions` | public | OOS_PC_RPT_TMPL_BLOCK | — |
| `countFieldsByVersions` | public | OOS_PC_RPT_BOUND_FIELD, OOS_PC_RPT_DIM_FIELD, OOS_PC_RPT_DTL_FIELD | — |
| `countBindingsByTemplates` | public | OOS_PC_RPT_TASK_BINDING, OOS_PC_RPT_TMPL_VERSION | — |
| `countProfileRefsByTemplates` | public | OOS_PC_RPT_FETCH_PROFILE_ITEM | — |
| `findBlockTableTypes` | public | OOS_PC_RPT_TMPL_BLOCK | — |
| `findBoundMaterialNames` | public | OOS_PC_RPT_TASK_BINDING, OOS_PC_RPT_TMPL_VERSION, OOS_PC_SOURCE_INDEX | — |
| `findFetchProfileReferrers` | public | OOS_PC_RPT_FETCH_PROFILE, OOS_PC_RPT_FETCH_PROFILE_ITEM | — |
| `findFetchProfileReferrersForPlan` | public | OOS_PC_RPT_FETCH_PROFILE, OOS_PC_RPT_FETCH_PROFILE_ITEM | — |
| `findRoutedFetchPlansByTemplate` | public | OOS_PC_RPT_FETCH_PROFILE, OOS_PC_RPT_FETCH_PROFILE_ITEM | — |
| `listFetchPlanKeys` | public | OOS_PC_RPT_FETCH_PLAN | — |
| `listFetchPlanRouteDetails` | public | OOS_PC_RPT_FETCH_PLAN, OOS_PC_RPT_RESOURCE | — |
| `existsBlock` | public | OOS_PC_RPT_TMPL_BLOCK | — |
| `existsFetchPlan` | public | OOS_PC_RPT_FETCH_PLAN | — |
| `findExternalTemplateRefs` | public | OOS_PC_RPT_RULE, OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_VERSION | — |
| `findPublishedExternalTargets` | public | OOS_PC_RPT_RULE, OOS_PC_RPT_TEMPLATE | — |
| `loadEnabledResources` | public | OOS_PC_RPT_RESOURCE | — |
| `listEntityDataCatalogs` | public | OOS_PC_RPT_RESOURCE | — |
| `findEntityCatalogByGid` | public | OOS_PC_RPT_RESOURCE | — |
| `findEntityCatalogByTable` | public | OOS_PC_RPT_RESOURCE | — |
| `loadEntityCatalogFields` | public | — | — |
| `loadBlocks` | public | OOS_PC_RPT_TMPL_BLOCK | — |
| `loadBlockFields` | public | OOS_PC_RPT_BOUND_FIELD, OOS_PC_RPT_DIM_FIELD, OOS_PC_RPT_DTL_FIELD | — |
| `loadDimItems` | public | OOS_PC_RPT_DIM_ITEM | — |
| `loadRules` | public | OOS_PC_RPT_RULE | — |
| `loadFetchPlans` | public | OOS_PC_RPT_FETCH_PLAN, OOS_PC_RPT_RESOURCE | — |
| `deleteVersionContent` | public | OOS_PC_RPT_BOUND_FIELD, OOS_PC_RPT_DIM_FIELD, OOS_PC_RPT_DIM_ITEM, OOS_PC_RPT_DTL_FIELD, OOS_PC_RPT_FETCH_PLAN, OOS_PC_RPT_RULE, OOS_PC_RPT_TMPL_BLOCK | — |
| `prepareVersionBlocks` | public | — | — |
| `replaceVersionBlocks` | public | OOS_PC_RPT_TMPL_BLOCK | — |
| `writeVersionBlocks` | public | — | — |
| `prepareBlockFields` | private | — | — |
| `prepareDimItems` | private | — | — |
| `prepareRules` | private | — | — |
| `prepareFetchPlans` | private | — | — |
| `insertPreparedFields` | private | OOS_PC_RPT_BOUND_FIELD, OOS_PC_RPT_DIM_FIELD, OOS_PC_RPT_DTL_FIELD | — |
| `insertPreparedDimItems` | private | OOS_PC_RPT_DIM_ITEM | — |
| `insertPreparedRules` | private | OOS_PC_RPT_RULE | — |
| `insertPreparedFetchPlans` | private | OOS_PC_RPT_FETCH_PLAN | — |
| `insertBlock` | public | OOS_PC_RPT_TMPL_BLOCK | — |
| `saveBlockFields` | public | OOS_PC_RPT_BOUND_FIELD, OOS_PC_RPT_DIM_FIELD, OOS_PC_RPT_DTL_FIELD | — |
| `saveDimItems` | public | OOS_PC_RPT_DIM_ITEM | — |
| `saveRules` | public | OOS_PC_RPT_RULE | — |
| `saveFetchPlans` | public | OOS_PC_RPT_FETCH_PLAN | — |
| `lockDraftPresetBlocks` | public | OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_BLOCK, OOS_PC_RPT_TMPL_VERSION | — |
| `findDimItemsByCode` | public | OOS_PC_RPT_DIM_ITEM | — |
| `prependDimItem` | public | OOS_PC_RPT_DIM_ITEM | — |
| `updateBlockConfigs` | public | OOS_PC_RPT_TMPL_BLOCK | — |
| `normalizeEntityFields` | public | — | — |
| `defaultQueryConfig` | public | — | — |
| `resolveExcelImportPolicy` | public | — | — |
| `normalizeDetailQueryConfig` | public | — | — |
| `normalizeQueryMode` | public | — | — |
| `resolveEntityCatalogGid` | private | — | — |
| `toEntityCatalogMeta` | private | — | — |
| `describeRuleIdentity` | private | — | — |
| `describeConsumer` | private | — | — |
| `reqString` | private | — | — |

### TemplateRepository

`backend/src/main/java/com/pipeline/report/module/template/infra/TemplateRepository.java` · class · @Repository · 20 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `count` | public | OOS_PC_RPT_TEMPLATE | — |
| `listTemplates` | public | OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_VERSION | — |
| `findBasicByGid` | public | OOS_PC_RPT_TEMPLATE | — |
| `findLatestVersionGidByCode` | public | OOS_PC_RPT_TEMPLATE | — |
| `findLatestVersionGid` | public | OOS_PC_RPT_TEMPLATE | — |
| `findTemplateMetaByVersionGid` | public | OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_VERSION | — |
| `existsCodeInScope` | public | OOS_PC_RPT_TEMPLATE | — |
| `insert` | public | OOS_PC_RPT_TEMPLATE | — |
| `updateName` | public | OOS_PC_RPT_TEMPLATE | — |
| `updateLatestVersion` | public | OOS_PC_RPT_TEMPLATE | — |
| `updateLatestVersionDirect` | public | OOS_PC_RPT_TEMPLATE | — |
| `deleteByGid` | public | OOS_PC_RPT_TEMPLATE | — |
| `findLatestVersionGids` | public | OOS_PC_RPT_TEMPLATE | — |
| `lockTemplatesForUpdateInOrder` | public | OOS_PC_RPT_TEMPLATE | — |
| `listAllTemplateGidsOrdered` | public | OOS_PC_RPT_TEMPLATE | — |
| `listAllTemplateCodes` | public | OOS_PC_RPT_TEMPLATE | — |
| `loadTemplateCodeByGid` | public | OOS_PC_RPT_TEMPLATE | — |
| `findExportVersionMeta` | public | OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_VERSION | — |
| `findExistingWithDraft` | public | OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_VERSION | — |
| `bindingSummaries` | public | OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_BLOCK, OOS_PC_RPT_TMPL_VERSION | — |

### TemplateVersionRepository

`backend/src/main/java/com/pipeline/report/module/template/infra/TemplateVersionRepository.java` · class · @Repository · 23 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `VersionLockRow` | public | — | — |
| `PublishedRequestRecord` | public | — | — |
| `listByTemplate` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `listPublishOverviewDrafts` | public | OOS_PC_RPT_DIM_ITEM, OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_BLOCK, OOS_PC_RPT_TMPL_VERSION | — |
| `listPublishOverviewPublished` | public | OOS_PC_RPT_TASK_BINDING, OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_VERSION | — |
| `findVersionDetailHeader` | public | OOS_PC_RPT_TEMPLATE, OOS_PC_RPT_TMPL_VERSION | — |
| `findVersionStateRow` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `lockVersionForUpdate` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `lockVersionsForUpdateInOrder` | public | — | — |
| `findPublishedByRequestId` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `findVersionState` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `findLatestDraftGid` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `findMaxVersionNo` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `findManifestJson` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `listVersionGidsByTemplate` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `insertDraft` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `insertPublishedDirect` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `updateDraftManifestAndBumpRev` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `bumpDraftRev` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `updateManifestOnly` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `casPublish` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `deleteByTemplate` | public | OOS_PC_RPT_TMPL_VERSION | — |
| `findTmplAndState` | public | OOS_PC_RPT_TMPL_VERSION | — |

### TemplateWorkbookReader

`backend/src/main/java/com/pipeline/report/module/template/infra/TemplateWorkbookReader.java` · class · @Component · 14 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ParsedRow` | public | — | — |
| `ParsedSheet` | public | — | — |
| `ParsedWorkbook` | public | — | — |
| `readWorkbook` | public | — | — |
| `generateStandardTemplateWorkbook` | public | — | — |
| `parseSheet` | private | — | — |
| `mapHeaders` | private | — | — |
| `isRowBlank` | private | — | — |
| `readCellText` | private | — | — |
| `normalizeExactDecimal` | private | — | — |
| `buildStyle` | private | — | — |
| `writeHeaderRow` | private | — | — |
| `writeDataRows` | private | — | — |
| `addDropdownValidation` | private | — | — |

## com.pipeline.report.module.template.web

### EntityCatalogController

`backend/src/main/java/com/pipeline/report/module/template/web/EntityCatalogController.java` · class · @RestController · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `syncStatus` | public | — | `syncService.lastSyncResult` |

### TemplateCatalogController

`backend/src/main/java/com/pipeline/report/module/template/web/TemplateCatalogController.java` · class · @RestController · 8 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `list` | public | — | `catalogService.listTemplates` |
| `count` | public | — | `catalogService.countTemplates` |
| `publishOverview` | public | — | `catalogService.getPublishOverview` |
| `listTypes` | public | — | `catalogService.listCustomTypes` |
| `createType` | public | — | `catalogService.createCustomType` |
| `deleteType` | public | — | `catalogService.deleteCustomType` |
| `create` | public | — | `catalogService.createTemplate` |
| `deleteTemplate` | public | — | `catalogService.deleteTemplate` |

### TemplateImportController

`backend/src/main/java/com/pipeline/report/module/template/web/TemplateImportController.java` · class · @RestController · 8 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `importT1` | public | — | `excelImportService.importT1Templates` |
| `exportConfigBundle` | public | — | `bundleService.exportConfigBundle` |
| `getSampleConfigBundle` | public | — | `bundleService.getSampleConfigBundle` |
| `previewConfigBundle` | public | — | `bundleService.previewBundle` |
| `importConfigBundle` | public | — | `bundleService.applyBundle` |
| `downloadStandardImportTemplate` | public | — | `excelImportService.generateStandardTemplateWorkbook` |
| `previewImportExcel` | public | — | `excelImportService.previewExcel` |
| `createFromExcelPreview` | public | — | `excelImportService.createTemplatesFromPreview` |

### TemplateVersionController

`backend/src/main/java/com/pipeline/report/module/template/web/TemplateVersionController.java` · class · @RestController · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `versions` | public | — | `draftService.listVersions` |
| `newDraft` | public | — | `draftService.createDraftFromPublished` |
| `versionDetail` | public | — | `draftService.getVersionDetail` |
| `saveDraft` | public | — | `draftService.saveDraft` |
| `check` | public | — | `draftService.checkDraft` |
| `publish` | public | — | `publishService.publishDraft` |

## com.pipeline.report.module.template.web.dto

### ConfigBundleImportRequest

`backend/src/main/java/com/pipeline/report/module/template/web/dto/ConfigBundleImportRequest.java` · record · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `toMap` | public | — | — |

### CreateCustomTypeRequest

`backend/src/main/java/com/pipeline/report/module/template/web/dto/CreateCustomTypeRequest.java` · record · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `toMap` | public | — | — |

### CreateFromExcelPreviewRequest

`backend/src/main/java/com/pipeline/report/module/template/web/dto/CreateFromExcelPreviewRequest.java` · record · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `toMap` | public | — | — |

### CreateTemplateRequest

`backend/src/main/java/com/pipeline/report/module/template/web/dto/CreateTemplateRequest.java` · record · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `toMap` | public | — | — |

### ExportConfigBundleRequest

`backend/src/main/java/com/pipeline/report/module/template/web/dto/ExportConfigBundleRequest.java` · record · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `effectiveSourceMode` | public | — | — |

### PublishTemplateRequest

`backend/src/main/java/com/pipeline/report/module/template/web/dto/PublishTemplateRequest.java` · record · 0 个方法

### SaveDraftRequest

`backend/src/main/java/com/pipeline/report/module/template/web/dto/SaveDraftRequest.java` · record · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `toMap` | public | — | — |

## com.pipeline.report.shared.api

### ApiResponse

`backend/src/main/java/com/pipeline/report/shared/api/ApiResponse.java` · class · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ok` | public | — | — |
| `ok (重载2)` | public | — | — |
| `error` | public | — | — |

### PageResult

`backend/src/main/java/com/pipeline/report/shared/api/PageResult.java` · class · 0 个方法

### ValidationIssue

`backend/src/main/java/com/pipeline/report/shared/api/ValidationIssue.java` · class · 0 个方法

## com.pipeline.report.shared.error

### BizException

`backend/src/main/java/com/pipeline/report/shared/error/BizException.java` · class · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `BizException` | public | — | — |
| `BizException (重载2)` | public | — | — |
| `BizException (重载3)` | public | — | — |
| `BizException (重载4)` | public | — | — |
| `BizException (重载5)` | public | — | — |

### ErrorCode

`backend/src/main/java/com/pipeline/report/shared/error/ErrorCode.java` · enum · 6 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `ErrorCode` | package | — | — |
| `numericCode` | public | — | — |
| `code` | public | — | — |
| `status` | public | — | — |
| `retryable` | public | — | — |
| `fromCode` | public | — | — |

### GlobalExceptionHandler

`backend/src/main/java/com/pipeline/report/shared/error/GlobalExceptionHandler.java` · class · 4 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `handleBiz` | public | — | — |
| `handleNotFound` | public | — | — |
| `handleMethodNotAllowed` | public | — | — |
| `handleOther` | public | — | — |

## com.pipeline.report.shared.identity

### CurrentUser

`backend/src/main/java/com/pipeline/report/shared/identity/CurrentUser.java` · class · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `hasMenu` | public | — | — |
| `hasRole` | public | — | — |

### UserContext

`backend/src/main/java/com/pipeline/report/shared/identity/UserContext.java` · class · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `UserContext` | private | — | — |
| `set` | public | — | — |
| `get` | public | — | — |
| `require` | public | — | — |
| `clear` | public | — | — |

## com.pipeline.report.shared.jdbc

### BatchQuery

`backend/src/main/java/com/pipeline/report/shared/jdbc/BatchQuery.java` · class · 2 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `BatchQuery` | private | — | — |
| `forEach` | public | — | — |

### JdbcDialectHelper

`backend/src/main/java/com/pipeline/report/shared/jdbc/JdbcDialectHelper.java` · class · @Component · 7 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `JdbcDialectHelper` | public | — | — |
| `isGaussDb` | public | — | — |
| `getNullableLong` | public | — | — |
| `bindJsonParameter` | public | — | — |
| `jsonCastExpression` | public | — | — |
| `valueIgnoreCase` | public | — | — |
| `resolveColumnName` | public | — | — |

### JsonCodec

`backend/src/main/java/com/pipeline/report/shared/jdbc/JsonCodec.java` · class · 13 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `JsonCodec` | private | — | — |
| `buildStorageMapper` | private | — | — |
| `storageMapper` | public | — | — |
| `configure` | public | — | — |
| `toJson` | public | — | — |
| `fromJson` | public | — | — |
| `fromJson (重载2)` | public | — | — |
| `parseMap` | public | — | — |
| `parseFilters` | public | — | — |
| `parseMap (重载2)` | public | — | — |
| `parseMapExact` | public | — | — |
| `parseMapExact (重载2)` | public | — | — |
| `sha256` | public | — | — |

## com.pipeline.report.shared.value

### DecimalUtils

`backend/src/main/java/com/pipeline/report/shared/value/DecimalUtils.java` · class · 5 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `DecimalUtils` | private | — | — |
| `parse` | public | — | — |
| `toCanonicalString` | public | — | — |
| `exceedsConstraint` | public | — | — |
| `formatDisplay` | public | — | — |

### GidCodec

`backend/src/main/java/com/pipeline/report/shared/value/GidCodec.java` · class · 3 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `GidCodec` | private | — | — |
| `toLong` | public | — | — |
| `toPlainString` | public | — | — |

### SnowflakeIdGenerator

`backend/src/main/java/com/pipeline/report/shared/value/SnowflakeIdGenerator.java` · class · 1 个方法

| 方法 | 可见性 | 涉及表 | 跨组件调用 |
|---|---|---|---|
| `nextId` | public | — | — |

