<!-- 自动生成，请勿手改。重新生成：python3 tools/index/gen_index.py -->

# 代码锚点反查

由代码中的 `@feature <卡片id> [@rule 编号...]` 注释生成。用于从功能卡片反查具体实现位置。

## aggregate

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/kernel/execution/ExecutionLedgerService.java` | `findDependentParentRelUnitGids` | AT64 |
| `backend/src/main/java/com/pipeline/report/module/aggregate/application/AggregateCandidateUseCase.java` | `dimensionBlock` | AT74 |
| `backend/src/main/java/com/pipeline/report/module/aggregate/application/AggregateCandidateUseCase.java` | `listAggregationCandidates` | AT12 |
| `backend/src/main/java/com/pipeline/report/module/aggregate/application/AggregateCandidateUseCase.java` | `selectDescendants` | AT63 |
| `backend/src/main/java/com/pipeline/report/module/aggregate/application/AggregatePreviewUseCase.java` | `prepare` | AT63 |
| `backend/src/main/java/com/pipeline/report/module/aggregate/application/AggregatePreviewUseCase.java` | `recheckLocked` | AT12 |
| `backend/src/main/java/com/pipeline/report/module/aggregate/application/ExecuteAggregateUseCase.java` | `apply` | AT46 |
| `backend/src/main/java/com/pipeline/report/module/aggregate/application/ExecuteAggregateUseCase.java` | `executeAggregate` | AT12 |
| `backend/src/main/java/com/pipeline/report/module/aggregate/application/ExecuteAggregateUseCase.java` | `requireAvailable` | AT62 |
| `backend/src/main/java/com/pipeline/report/module/aggregate/domain/DimensionAggregator.java` | `aggregate` | AT47 |
| `backend/src/main/java/com/pipeline/report/module/aggregate/domain/DimensionAggregator.java` | `toString` | AT74 |
| `backend/src/main/java/com/pipeline/report/module/aggregate/infra/AggregateReadProjection.java` | `loadSourceContexts` | AT12 |
| `backend/src/main/java/com/pipeline/report/module/aggregate/infra/AggregateReadProjection.java` | `taskMembers` | AT63 |
| `backend/src/main/java/com/pipeline/report/module/aggregate/web/AggregateController.java` | `AggregateController` | — |
| `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` | `afterCommit` | AT64 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` | `markDependentParentsStale` | AT64 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` | `recordAggregationBlockState` | AT84 |
| `backend/src/main/java/com/pipeline/report/module/fill/facade/FillInstanceFacade.java` | `recordAggregationBlockState` | AT84 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/MaterialInstanceRepository.java` | `markParentsStale` | AT64 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/MaterialInstanceRepository.java` | `recordAggregationBlockState` | AT84 |
| `backend/src/test/java/com/pipeline/report/AggregateAtomicRollbackG4Test.java` | `failedRecalculationRollsBackRowsRevisionStateAndLineage` | AT46 |
| `backend/src/test/java/com/pipeline/report/AggregateAtomicRollbackG4Test.java` | `incompleteDraftCannotBeSubmittedAndReplayDoesNotDuplicateLineage` | AT12 |
| `backend/src/test/java/com/pipeline/report/AggregateAtomicRollbackG4Test.java` | `newlyQualifiedSourceIsIncludedEvenWhenRevisionDoesNotChange` | AT12 |
| `backend/src/test/java/com/pipeline/report/AggregateAtomicRollbackG4Test.java` | `revisionChangeEvenOnMissingSourceRejectsStalePlan` | AT12 |
| `backend/src/test/java/com/pipeline/report/ConcurrencyLockOrderG2Test.java` | `childWaitsForLowerParentBeforeTakingItsOwnLock` | AT64 |
| `backend/src/test/java/com/pipeline/report/ConcurrencyLockOrderG2Test.java` | `dependencyCreatedWhileWaitingIsMarkedOnlyAfterChildCommit` | AT64 |
| `frontend/src/domains/fill/components/AggregateDialog.vue` | `invalidatePreview` | H06 |
| `frontend/src/shared/utils/aggregatePreview.ts` | `AggregatePreviewRow` | H06 |
| `frontend/src/shared/utils/aggregatePreview.ts` | `aggregatePreviewRows` | H06 |

## approval

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/approval/application/ApprovalUseCase.java` | `ApprovalUseCase` | A01 |
| `backend/src/main/java/com/pipeline/report/module/approval/application/ApprovalUseCase.java` | `batchReview` | A13 |
| `backend/src/main/java/com/pipeline/report/module/approval/application/ApprovalUseCase.java` | `batchSubmit` | A13 |
| `backend/src/main/java/com/pipeline/report/module/approval/application/ApprovalUseCase.java` | `evaluateQualifications` | AT14 |
| `backend/src/main/java/com/pipeline/report/module/approval/application/ApprovalUseCase.java` | `listApprovalHistory` | A01 |
| `backend/src/main/java/com/pipeline/report/module/approval/application/ApprovalUseCase.java` | `review` | A05 |
| `backend/src/main/java/com/pipeline/report/module/approval/application/ApprovalUseCase.java` | `submit` | AT65 |
| `backend/src/main/java/com/pipeline/report/module/approval/application/ApprovalUseCase.java` | `withdraw` | A13 |
| `backend/src/main/java/com/pipeline/report/module/approval/application/ReopenMaterialUseCase.java` | `ReopenMaterialUseCase` | A12 |
| `backend/src/main/java/com/pipeline/report/module/approval/application/ReopenMaterialUseCase.java` | `reopenCompleted` | A12 |
| `backend/src/main/java/com/pipeline/report/module/approval/domain/ApprovalStateMachine.java` | `ApprovalStateMachine` | A01 |
| `backend/src/main/java/com/pipeline/report/module/approval/domain/ApprovalStateMachine.java` | `countsTowardReviewExclusion` | A06 |
| `backend/src/main/java/com/pipeline/report/module/approval/domain/ApprovalStateMachine.java` | `resolveReviewTransition` | A05 |
| `backend/src/main/java/com/pipeline/report/module/approval/domain/ApprovalStateMachine.java` | `resolveSubmitTransition` | A04 |
| `backend/src/main/java/com/pipeline/report/module/approval/domain/ApprovalStateMachine.java` | `resolveWithdrawTransition` | A13 |
| `backend/src/main/java/com/pipeline/report/module/approval/domain/ApprovalStateMachine.java` | `validateReopenTransition` | A12 |
| `backend/src/main/java/com/pipeline/report/module/approval/domain/ApprovalStateMachine.java` | `validateThreeRoleExclusion` | A06 |
| `backend/src/main/java/com/pipeline/report/module/approval/domain/QualificationEvaluator.java` | `QualificationEvaluator` | AT14 |
| `backend/src/main/java/com/pipeline/report/module/approval/domain/QualificationEvaluator.java` | `evaluate` | A09 |
| `backend/src/main/java/com/pipeline/report/module/approval/facade/ApprovalFacade.java` | `ApprovalFacade` | A09 |
| `backend/src/main/java/com/pipeline/report/module/approval/infra/ApprovalActionRepository.java` | `ApprovalActionRepository` | A09 |
| `backend/src/main/java/com/pipeline/report/module/approval/infra/ApprovalRoundRepository.java` | `ApprovalRoundRepository` | A01 |
| `backend/src/main/java/com/pipeline/report/module/approval/web/ApprovalController.java` | `ApprovalController` | A01 |
| `backend/src/main/java/com/pipeline/report/module/approval/web/ApprovalController.java` | `approvalHistory` | A01 |
| `backend/src/main/java/com/pipeline/report/module/approval/web/ApprovalController.java` | `batchReview` | A13 |
| `backend/src/main/java/com/pipeline/report/module/approval/web/ApprovalController.java` | `batchSubmit` | A13 |
| `backend/src/main/java/com/pipeline/report/module/approval/web/ApprovalController.java` | `reopen` | A12 |
| `backend/src/main/java/com/pipeline/report/module/approval/web/ApprovalController.java` | `review` | A05 |
| `backend/src/main/java/com/pipeline/report/module/approval/web/ApprovalController.java` | `submit` | AT65 |
| `backend/src/main/java/com/pipeline/report/module/approval/web/ApprovalController.java` | `withdraw` | A13 |
| `backend/src/test/java/com/pipeline/report/ConcurrencyLockOrderG2Test.java` | `submissionMustIgnoreStaleHasDataAfterLastRowDeletion` | AT65 |
| `backend/src/test/java/com/pipeline/report/ConcurrencyLockOrderG2Test.java` | `submitWaitsForInFlightDeletionBeforeLookingForBusinessData` | AT65 |
| `frontend/src/domains/approval/api.ts` | `approvalApi` | A01 |

## binding

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/fill/application/ApplyGeneratedBlockChanges.java` | `migrateVersionRows` | AT17 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` | `ensureInstance` | S04 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` | `lockForRebind` | AT17 |
| `backend/src/main/java/com/pipeline/report/module/task/application/BindingUseCase.java` | `createInitialBinding` | S04 |
| `backend/src/main/java/com/pipeline/report/module/task/application/BindingUseCase.java` | `createInitialBinding` | S04 |
| `backend/src/main/java/com/pipeline/report/module/task/application/RebindMigrationUseCase.java` | `adoptMigration` | AT61 |
| `backend/src/main/java/com/pipeline/report/module/template/infra/TemplateRepository.java` | `bindingSummaries` | S05 |
| `frontend/src/domains/task/api.ts` | `?` | AT03 |
| `frontend/src/domains/task/api.ts` | `?` | AT61 |

## calc-validate

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/engine/formula/AstEvaluator.java` | `AstEvaluator` | C10 |
| `backend/src/main/java/com/pipeline/report/engine/formula/AstEvaluator.java` | `evaluate` | AT76 |
| `backend/src/main/java/com/pipeline/report/engine/formula/AstEvaluator.java` | `evaluate` | C10 |
| `backend/src/main/java/com/pipeline/report/engine/formula/FormulaExpressionEngine.java` | `FormulaExpressionEngine` | AT76 |
| `backend/src/main/java/com/pipeline/report/engine/formula/FormulaExpressionEngine.java` | `collectIdentifiers` | AT76 |
| `backend/src/main/java/com/pipeline/report/engine/formula/FormulaExpressionEngine.java` | `evaluateNumeric` | AT76 |
| `backend/src/main/java/com/pipeline/report/engine/formula/FormulaExpressionEngine.java` | `validateSyntax` | AT76 |
| `backend/src/main/java/com/pipeline/report/engine/formula/RuleDependencyGraph.java` | `RuleDependencyGraph` | C08 |
| `backend/src/main/java/com/pipeline/report/engine/formula/RuleDependencyGraph.java` | `periodOrder` | AT84 |
| `backend/src/main/java/com/pipeline/report/engine/formula/RuleDependencyGraph.java` | `templateOrder` | C08 |
| `backend/src/main/java/com/pipeline/report/engine/period/PeriodRuleCalculator.java` | `PeriodRuleCalculator` | AT84 |
| `backend/src/main/java/com/pipeline/report/engine/period/PeriodRuleCalculator.java` | `normalize` | AT84 |
| `backend/src/main/java/com/pipeline/report/engine/period/PeriodRuleCalculator.java` | `resolveRelativePeriods` | AT84 |
| `backend/src/main/java/com/pipeline/report/module/calc/application/CalculateUseCase.java` | `executeCalculate` | AT04 |
| `backend/src/main/java/com/pipeline/report/module/calc/application/CalculateUseCase.java` | `plan` | AT04 |
| `backend/src/main/java/com/pipeline/report/module/calc/application/EvaluationBoundary.java` | `evaluate` | C08 |
| `backend/src/main/java/com/pipeline/report/module/calc/application/ValidateUseCase.java` | `executeValidate` | C14 |
| `backend/src/main/java/com/pipeline/report/module/calc/application/ValidateUseCase.java` | `matchesCompareOperator` | AT77 |
| `backend/src/main/java/com/pipeline/report/module/calc/application/ValidateUseCase.java` | `validatePeriod` | AT78 |
| `backend/src/main/java/com/pipeline/report/module/calc/domain/CalculationOrder.java` | `targets` | C08 |
| `backend/src/main/java/com/pipeline/report/module/calc/domain/FormulaInputs.java` | `evaluate` | C10 |
| `backend/src/main/java/com/pipeline/report/module/calc/domain/SourceValues.java` | `isCurrentRow` | C11 |
| `backend/src/main/java/com/pipeline/report/module/calc/infra/CalcSnapshotLoader.java` | `prepare` | AT75 |
| `backend/src/main/java/com/pipeline/report/module/calc/infra/CalcSnapshotLoader.java` | `resolveTargetCompIds` | AT75 |
| `backend/src/main/java/com/pipeline/report/module/calc/infra/ScopedDetailReader.java` | `aggregate` | AT75 |
| `backend/src/main/java/com/pipeline/report/module/calc/web/CalcController.java` | `CalcController` | AT78 |
| `backend/src/main/java/com/pipeline/report/module/calc/web/CalcController.java` | `previewValidationSource` | AT78 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` | `mergeBlockStatesWithoutRevBump` | C14 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/MaterialInstanceRepository.java` | `mergeBlockMetadata` | C14 |

## data-version

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/fill/application/ApplyGeneratedBlockChanges.java` | `copyVersionRows` | V03 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` | `copyInstance` | AT16 |
| `backend/src/main/java/com/pipeline/report/module/task/application/DataVersionUseCase.java` | `bindFetchProfile` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/task/application/DataVersionUseCase.java` | `copyDataVersion` | AT16 |
| `backend/src/main/java/com/pipeline/report/module/task/application/DataVersionUseCase.java` | `setVersionFreeze` | AT18 |
| `frontend/src/domains/task/api.ts` | `?` | V01 |

## excel-io

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/engine/grid/DynamicHeaderExportResolver.java` | `DynamicHeaderExportResolver` | E01 |
| `backend/src/main/java/com/pipeline/report/engine/grid/DynamicHeaderExportResolver.java` | `resolve` | E01 |
| `backend/src/main/java/com/pipeline/report/engine/grid/ReportCsv.java` | `ReportCsv` | — |
| `backend/src/main/java/com/pipeline/report/kernel/snapshot/PageSnapshotStore.java` | `PageContext` | — |
| `backend/src/main/java/com/pipeline/report/kernel/snapshot/PageSnapshotStore.java` | `PageSnapshotStore` | — |
| `backend/src/main/java/com/pipeline/report/module/excel/application/CommitImportUseCase.java` | `commitImport` | AT20 |
| `backend/src/main/java/com/pipeline/report/module/excel/application/ExportWorkbookUseCase.java` | `exportMaterial` | AT69 |
| `backend/src/main/java/com/pipeline/report/module/excel/application/ExportWorkbookUseCase.java` | `exportMaterial` | AT71 |
| `backend/src/main/java/com/pipeline/report/module/excel/application/ExportWorkbookUseCase.java` | `loadMatchingRows` | — |
| `backend/src/main/java/com/pipeline/report/module/excel/application/ExportWorkbookUseCase.java` | `requireSourceInstance` | — |
| `backend/src/main/java/com/pipeline/report/module/excel/application/StageImportUseCase.java` | `previewImport` | AT84 |
| `backend/src/main/java/com/pipeline/report/module/excel/application/StageImportUseCase.java` | `stageMultiOrg` | AT72 |
| `backend/src/main/java/com/pipeline/report/module/excel/domain/ExcelBlockRules.java` | `editableFieldCodes` | AT72 |
| `backend/src/main/java/com/pipeline/report/module/excel/domain/ExcelBlockRules.java` | `requireFillBlock` | AT71 |
| `backend/src/main/java/com/pipeline/report/module/excel/domain/ExcelBlockRules.java` | `resolveExcelImportPolicy` | AT72 |
| `backend/src/main/java/com/pipeline/report/module/excel/domain/ExcelRowFingerprint.java` | `editableRowHash` | AT72 |
| `backend/src/main/java/com/pipeline/report/module/excel/domain/ImportDiffPlanner.java` | `plan` | AT72 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/ExcelCellWriter.java` | `writeTypedCell` | AT20 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/ExcelReadProjection.java` | `lockExecution` | AT20 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/ExcelWorkbookParser.java` | `parse` | AT20 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/ExcelWorkbookParser.java` | `parseBlock` | AT19 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/MaterialSheetRenderer.java` | `?` | AT19 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/MaterialSheetRenderer.java` | `applyWholeTableLayout` | AT19 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/MaterialSheetRenderer.java` | `availableUnits` | AT19 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/MaterialSheetRenderer.java` | `boundedColumnWidth` | AT19 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/MaterialSheetRenderer.java` | `estimateMergedLines` | AT19 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/MaterialSheetRenderer.java` | `estimateWrappedHeight` | AT19 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/MaterialSheetRenderer.java` | `isRowNoEnabled` | AT86 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/MaterialSheetRenderer.java` | `renderMaterialSheet` | AT19 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/MaterialSheetRenderer.java` | `textDisplayWidth` | AT19 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/MaterialSheetRenderer.java` | `trackColumnWidth` | AT19 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/MaterialSheetRenderer.java` | `trackGroupHeaderWidth` | AT19 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/PresentationExcelExporter.java` | `export` | AT86 |
| `backend/src/main/java/com/pipeline/report/module/excel/infra/StandardExcelExporter.java` | `export` | AT71 |
| `backend/src/main/java/com/pipeline/report/shared/value/ImmutableData.java` | `ImmutableData` | — |
| `backend/src/test/java/com/pipeline/report/Cr021ReportTest.java` | `singleColumnBlockShowsUnitInSeparateRightAlignedCell` | AT19 |
| `backend/src/test/java/com/pipeline/report/Cr021ReportTest.java` | `wholeTableStandardExportStacksBlocksAndSetsPrintLayout` | AT19 |
| `backend/src/test/java/com/pipeline/report/Cr023PresentationLayoutTest.java` | `firstBlockSingleColumnShowsRightAlignedUnitAndUnmergedTitle` | AT19 |
| `backend/src/test/java/com/pipeline/report/Cr023PresentationLayoutTest.java` | `mergedPresentationExportUsesBoundedWidthsAndPrintArea` | AT19 |
| `backend/src/test/java/com/pipeline/report/Cr023PresentationLayoutTest.java` | `presentationExportUsesBoundedWidthsAndPrintAreaLikeStandard` | AT19 |
| `backend/src/test/java/com/pipeline/report/Cr023PresentationLayoutTest.java` | `rowNoColumnStaysCompactAndLongSubtitleDoesNotWidenColumns` | AT19 |
| `backend/src/test/java/com/pipeline/report/DetailBlockControlAndSingleExportTest.java` | `commitRechecksImportSwitchBeforeWriting` | AT70 |
| `backend/src/test/java/com/pipeline/report/DetailBlockControlAndSingleExportTest.java` | `importAddsRowsToOnlyTheSelectedBlockWhenManualAddIsDisabled` | AT71 |
| `backend/src/test/java/com/pipeline/report/DetailBlockControlAndSingleExportTest.java` | `importSwitchAppliesToTargetedAndLegacyPreviews` | AT70 |
| `backend/src/test/java/com/pipeline/report/DetailBlockControlAndSingleExportTest.java` | `mergedBlockExportKeepsTemplateFirstColumnAndRejectsReimport` | AT71 |
| `backend/src/test/java/com/pipeline/report/DetailBlockControlAndSingleExportTest.java` | `standardExportAndPreviewRequireAnExistingTargetBlock` | AT71 |
| `backend/src/test/java/com/pipeline/report/DetailBlockControlAndSingleExportTest.java` | `strictPreviewRejectsWholeReportAndOtherBlockEvenWithSameFields` | AT71 |
| `backend/src/test/java/com/pipeline/report/DetailUpdateOnlyImportTest.java` | `fullPolicySupportsBlankTemplateExportAndAppendImport` | AT72 |
| `backend/src/test/java/com/pipeline/report/DetailUpdateOnlyImportTest.java` | `hiddenKeyColumnEnablesPartialUpdateKeepingReadonlyAndUnexportedColumns` | AT72 |
| `backend/src/test/java/com/pipeline/report/DetailUpdateOnlyImportTest.java` | `multiOrgUpdateOnlyUsesRowFingerprintAndGuardsFrozenUnit` | AT72 |
| `backend/src/test/java/com/pipeline/report/DetailUpdateOnlyImportTest.java` | `updateOnlyRejectsInsertedRowsDuplicateKeysUnknownKeysAndDisallowedModes` | AT72 |
| `backend/src/test/java/com/pipeline/report/DetailUpdateOnlyImportTest.java` | `wholeReportExportMergesTitleAndWrapsInstructionsWithoutHiddenKeyColumn` | AT72 |
| `backend/src/test/java/com/pipeline/report/ExcelTwoPhaseSeamTest.java` | `exactTextRoundTripAdvancesRevisionForBothBlocks` | AT20 |
| `backend/src/test/java/com/pipeline/report/ExcelTwoPhaseSeamTest.java` | `fourModesRespectExistingKeysAndProtectedValues` | AT72 |
| `backend/src/test/java/com/pipeline/report/ExcelTwoPhaseSeamTest.java` | `parsingSuspendsCallerTransactionAndPreservesRawDecimal` | AT20 |
| `backend/src/test/java/com/pipeline/report/IdempotencyAuthG3Test.java` | `multiOrgReplayAlsoChecksUnitsOtherThanTheExportingUnit` | AT73 |
| `backend/src/test/java/com/pipeline/report/TitlePrintAreaTest.java` | `firstBlockSingleColumnKeepsTitleUnmergedWhilePrintAreaCoversWideBlock` | AT19 |
| `backend/src/test/java/com/pipeline/report/WholeTableTitleMergeTest.java` | `mergedExportTitleMergesToFirstBlockWidthPerSheet` | AT19 |
| `backend/src/test/java/com/pipeline/report/WholeTableTitleMergeTest.java` | `presentationWholeTableTitleMergesToFirstBlockWidth` | AT19 |
| `backend/src/test/java/com/pipeline/report/WholeTableTitleMergeTest.java` | `singleColumnFirstBlockLeavesTitleUnmerged` | AT19 |
| `backend/src/test/java/com/pipeline/report/WholeTableTitleMergeTest.java` | `standardWholeTableTitleMergesToFirstBlockWidth` | AT19 |
| `frontend/src/domains/fill/components/BlockToolbar.vue` | `?` | — |

## fetch

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/fetch/application/BatchFetchUseCase.java` | `BatchFetchUseCase` | AT84 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchCommitUseCase.java` | `FetchCommitUseCase` | AT11 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchCommitUseCase.java` | `commitFetch` | AT11 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchCommitUseCase.java` | `dispatchCommit` | T07 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchPreviewUseCase.java` | `FetchPreviewUseCase` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchPreviewUseCase.java` | `describeSourceKey` | AT49 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchPreviewUseCase.java` | `normalizeKeyPart` | AT51 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchPreviewUseCase.java` | `normalizeWriteValue` | AT49 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchPreviewUseCase.java` | `previewFetch` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchProfileUseCase.java` | `FetchProfileUseCase` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchProfileUseCase.java` | `assertProfileCompatibleWithDataVersion` | AT79, AT83 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchProfileUseCase.java` | `createProfile` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchProfileUseCase.java` | `deleteProfile` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchProfileUseCase.java` | `getProfileDetail` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchProfileUseCase.java` | `listLockedRoutesForTemplate` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchProfileUseCase.java` | `listProfiles` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchProfileUseCase.java` | `listTemplateBlockCandidates` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchProfileUseCase.java` | `resolveLockedRoute` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/fetch/application/FetchProfileUseCase.java` | `updateProfile` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/fetch/facade/FetchProfileFacade.java` | `FetchProfileFacade` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/fetch/infra/FetchExecutionReadRepository.java` | `FetchExecutionReadRepository` | AT11 |
| `backend/src/main/java/com/pipeline/report/module/fetch/infra/FetchProfileRepository.java` | `FetchProfileRepository` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/fetch/infra/FetchProfileRepository.java` | `rebindBlockers` | AT83 |
| `backend/src/main/java/com/pipeline/report/module/fetch/web/FetchExecutionController.java` | `FetchExecutionController` | AT84 |
| `backend/src/main/java/com/pipeline/report/module/fetch/web/FetchExecutionController.java` | `batchFetch` | AT84 |
| `backend/src/main/java/com/pipeline/report/module/fetch/web/FetchExecutionController.java` | `previewFetch` | AT84 |
| `backend/src/main/java/com/pipeline/report/module/fetch/web/FetchProfileController.java` | `FetchProfileController` | AT79 |
| `backend/src/main/java/com/pipeline/report/module/task/application/RebindMigrationUseCase.java` | `previewRebind` | AT83 |
| `backend/src/test/java/com/pipeline/report/FetchBatchAndThresholdG3Test.java` | `batchFetchRequiresPeriodKeyForSplitMaterialAndSucceedsWhenProvided` | AT84 |
| `backend/src/test/java/com/pipeline/report/FetchBatchAndThresholdG3Test.java` | `commitRejectedAfterBindingVersionChange` | AT11 |
| `backend/src/test/java/com/pipeline/report/FetchBatchAndThresholdG3Test.java` | `detailDirectCommitMatchesBetween5000SyncAnd5001AsyncWithProgress` | T07 |
| `backend/src/test/java/com/pipeline/report/FetchBatchAndThresholdG3Test.java` | `externalFetchPortExecutesOutsideActiveTransaction_arch08` | AT54 |
| `backend/src/test/java/com/pipeline/report/FetchBatchAndThresholdG3Test.java` | `orphanFetchCommitJobsRecoverFromExecutionState` | T07 |
| `backend/src/test/java/com/pipeline/report/IdempotencyAuthG3Test.java` | `fetchReplayRequiresBothMenuAndJurisdictionEvenAfterCommit` | AT66 |
| `frontend/src/domains/fetch/api.ts` | `fetchApi` | AT79 |
| `frontend/src/domains/fetch/views/FetchProfileView.vue` | `blockOptionLabel` | AT79 |
| `frontend/src/domains/fill/api.ts` | `batchFetchMaterials` | AT84 |

## fill-workspace

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/kernel/period/PeriodResolver.java` | `PeriodResolver` | AT84 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/ApplyGeneratedBlockChanges.java` | `ApplyGeneratedBlockChanges` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/ApplyGeneratedBlockChanges.java` | `copyBlockData` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/ApplyGeneratedBlockChanges.java` | `migrateBlockData` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/ApplyGeneratedBlockChanges.java` | `saveGeneratedBlockData` | AT70 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/BlockDataReader.java` | `BlockDataReader` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` | `applyReopenFreezeOverride` | AT65 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` | `bumpRevisionAndMergeBlockState` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` | `updateApprovalPointer` | AT65 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` | `withLockedInstances` | AT73 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/InstanceStateUseCase.java` | `InstanceStateUseCase` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/SaveBlockUseCase.java` | `SaveBlockUseCase` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/SaveBlockUseCase.java` | `saveBlockData` | AT70 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/SaveBlockUseCase.java` | `validateExistingDetailRows` | AT70 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/SaveMultiOrgUseCase.java` | `SaveMultiOrgUseCase` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/SaveMultiOrgUseCase.java` | `saveMultiOrgBlockData` | AT73 |
| `backend/src/main/java/com/pipeline/report/module/fill/domain/BlockMigration.java` | `BlockMigration` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/domain/CellConstraintValidator.java` | `CellConstraintValidator` | AT37 |
| `backend/src/main/java/com/pipeline/report/module/fill/domain/CellConstraintValidator.java` | `validateRowConstraints` | AT37 |
| `backend/src/main/java/com/pipeline/report/module/fill/domain/RowChangePlanner.java` | `RowChangePlanner` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/domain/RowChangePlanner.java` | `crossRowInvalidations` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/domain/RowChangePlanner.java` | `delete` | F04 |
| `backend/src/main/java/com/pipeline/report/module/fill/domain/RowChangePlanner.java` | `hasIncomingDataValues` | AT65 |
| `backend/src/main/java/com/pipeline/report/module/fill/domain/RowChangePlanner.java` | `invalidateStaleManualOverrides` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/domain/RowChangePlanner.java` | `plan` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/domain/RowChangePlanner.java` | `protect` | AT44 |
| `backend/src/main/java/com/pipeline/report/module/fill/facade/FillInstanceFacade.java` | `withLockedInstances` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/DimDataRepository.java` | `DimDataRepository` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/DimDataRepository.java` | `copy` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/DimDataRepository.java` | `invalidateCrossRowManualOverrides` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/DimDataRepository.java` | `migrate` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/DimDataRepository.java` | `save` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/DtlDataRepository.java` | `DtlDataRepository` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/DtlDataRepository.java` | `copy` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/DtlDataRepository.java` | `migrate` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/DtlDataRepository.java` | `save` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/EntityDataRepository.java` | `EntityDataRepository` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/EntityDataRepository.java` | `copyEntityRows` | AT89 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/EntityDataRepository.java` | `migrateEntityRows` | AT89 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/EntityDataRepository.java` | `requireColumns` | AT89 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/EntityDataRepository.java` | `resolveEntityPk` | AT89 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/EntityDataRepository.java` | `resolveEntityTable` | AT89 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/MaterialInstanceRepository.java` | `bump` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/MaterialInstanceRepository.java` | `businessState` | AT65 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/MaterialInstanceRepository.java` | `updateApprovalPointer` | AT65 |
| `backend/src/main/java/com/pipeline/report/module/fill/web/MaterialFillController.java` | `MaterialFillController` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/web/MaterialFillController.java` | `saveBlock` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/web/MaterialFillController.java` | `saveMultiOrgBlock` | AT73 |
| `backend/src/main/java/com/pipeline/report/module/fill/web/MaterialFillController.java` | `setBusinessState` | AT65 |
| `backend/src/main/java/com/pipeline/report/module/query/application/WorkspaceQueryService.java` | `getAllBlocksPreview` | — |
| `backend/src/main/java/com/pipeline/report/module/query/application/WorkspaceQueryService.java` | `getMaterialDetail` | AT67 |
| `backend/src/main/java/com/pipeline/report/module/query/application/WorkspaceQueryService.java` | `getMultiOrgBlockData` | AT68 |
| `backend/src/main/java/com/pipeline/report/module/query/application/WorkspaceQueryService.java` | `listMaterials` | AT75 |
| `backend/src/main/java/com/pipeline/report/module/query/application/WorkspaceQueryService.java` | `listMaterials` | AT75 |
| `backend/src/main/java/com/pipeline/report/module/query/application/WorkspaceQueryService.java` | `loadMultiOrgFilteredRows` | AT68 |
| `backend/src/main/java/com/pipeline/report/module/query/application/WorkspaceQueryService.java` | `loadWorkspacePage` | AT91 |
| `backend/src/main/java/com/pipeline/report/module/query/web/WorkspaceQueryController.java` | `getMaterial` | AT91 |
| `backend/src/main/java/com/pipeline/report/module/task/application/BindingUseCase.java` | `assertUnitsRemovable` | AT44 |
| `backend/src/test/java/com/pipeline/report/ConcurrencyLockOrderG2Test.java` | `reverseOrderMultiUnitSaveLocksAllInstancesBeforeAnyDetail` | AT73 |
| `backend/src/test/java/com/pipeline/report/DetailManualAddControlTest.java` | `restrictedDetailOnlyUpdatesAndDeletesExistingRowsInCurrentPeriod` | AT70 |
| `backend/src/test/java/com/pipeline/report/DetailManualAddControlTest.java` | `unrestrictedDetailDeleteIsScopedToCurrentPeriod` | AT70 |
| `backend/src/test/java/com/pipeline/report/DetailUpdateOnlyImportTest.java` | `multiOrgOnlineSaveSupportsEditAndDeleteForbidsInsertAndGuardsFrozenUnit` | AT73 |
| `backend/src/test/java/com/pipeline/report/MultiOrgBlockViewAndExportTest.java` | `filterAndPageAcrossUnits` | AT68 |
| `backend/src/test/java/com/pipeline/report/SingleOrgDetailFilterTest.java` | `filtersBeforePagingAndKeepsTabCount` | AT91 |
| `backend/src/test/java/com/pipeline/report/VirtualDrilldownRowOrderTest.java` | `virtualDrilldownRowSortsByCostMonitorIdWithNormalRows` | AT75 |
| `frontend/src/domains/fill/api.ts` | `getMaterialDetail` | AT67 |
| `frontend/src/domains/fill/api.ts` | `getMultiOrgData` | AT68 |
| `frontend/src/domains/fill/api.ts` | `listMaterials` | AT75 |
| `frontend/src/domains/fill/api.ts` | `saveBlock` | AT09 |
| `frontend/src/domains/fill/api.ts` | `saveMultiOrgBlock` | AT73 |
| `frontend/src/domains/fill/api.ts` | `setBusinessState` | AT65 |
| `frontend/src/domains/fill/components/BlockTabsBar.vue` | `?` | AT71 |
| `frontend/src/domains/fill/components/BlockToolbar.vue` | `emit` | AT91 |
| `frontend/src/domains/fill/components/ValidationSummary.vue` | `?` | AT71 |
| `frontend/src/domains/fill/components/WorkspaceHeaderBar.vue` | `?` | AT84 |
| `frontend/src/domains/fill/composables/blockTabMeta.test.ts` | `test` | AT71 |
| `frontend/src/domains/fill/composables/blockTabMeta.ts` | `buildBlockTabs` | AT71 |
| `frontend/src/domains/fill/composables/blockTabMeta.ts` | `createBlockTabGuard` | AT71 |
| `frontend/src/domains/fill/composables/cr026WorkspaceGuards.test.ts` | `test` | — |
| `frontend/src/domains/fill/composables/cr026WorkspaceGuards.test.ts` | `test` | — |
| `frontend/src/domains/fill/composables/detailFilterState.test.ts` | `test` | AT91 |
| `frontend/src/domains/fill/composables/detailFilterState.ts` | `normalizeFilters` | AT91 |
| `frontend/src/domains/fill/composables/detailFilterState.ts` | `resolveFilterAction` | AT91 |
| `frontend/src/domains/fill/composables/useMaterialWorkspace.ts` | `createBlockTabGuard` | AT71 |
| `frontend/src/domains/fill/composables/useMaterialWorkspace.ts` | `handleFilterAction` | AT91 |
| `frontend/src/domains/fill/composables/useMaterialWorkspace.ts` | `jumpToIssue` | AT91 |
| `frontend/src/domains/fill/composables/useMaterialWorkspace.ts` | `onFetchCommitted` | AT91 |
| `frontend/src/domains/fill/composables/useMaterialWorkspace.ts` | `reloadAfterWrite` | AT91 |
| `frontend/src/domains/fill/composables/workspaceGuards.ts` | `buildUnitSwitchNavigation` | — |
| `frontend/src/domains/fill/composables/workspaceGuards.ts` | `evaluateUnsavedTransferGuard` | — |
| `frontend/src/domains/fill/composables/workspaceGuards.ts` | `mayEditSourceRow` | — |
| `frontend/src/domains/fill/views/DataCompileView.vue` | `isSplitPeriodMaterial` | AT84 |
| `frontend/src/domains/task/views/BindingSettingView.vue` | `?` | AT84 |

## job-audit

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/kernel/asyncjob/AsyncJobRecoveryRunner.java` | `recoverOrphanJobs` | T07 |
| `backend/src/main/java/com/pipeline/report/kernel/asyncjob/AsyncTaskDispatcher.java` | `dispatch` | T07 |
| `backend/src/main/java/com/pipeline/report/kernel/asyncjob/ThrottledJobProgressReporter.java` | `report` | T07 |
| `backend/src/main/java/com/pipeline/report/kernel/audit/AuditLogRepository.java` | `append` | T07 |
| `backend/src/main/java/com/pipeline/report/kernel/execution/ExecutionLedgerService.java` | `findExecutionState` | T07 |
| `backend/src/main/java/com/pipeline/report/kernel/execution/ExecutionStageRepository.java` | `read` | G05 |
| `frontend/src/domains/job/api.ts` | `listAsyncJobs` | T07 |
| `frontend/src/domains/job/api.ts` | `listAuditLogs` | V05 |

## query-material

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/query/application/QueryReportService.java` | `checkBatchOverlap` | — |
| `backend/src/main/java/com/pipeline/report/module/query/application/QueryReportService.java` | `recheckExportScope` | — |
| `backend/src/main/java/com/pipeline/report/module/query/application/QueryReportService.java` | `searchDirect` | — |
| `backend/src/main/java/com/pipeline/report/module/query/application/QueryReportService.java` | `streamJointExportRows` | — |
| `backend/src/main/java/com/pipeline/report/module/query/application/WorkspaceQueryService.java` | `WorkspaceQueryService` | AT68 |
| `backend/src/main/java/com/pipeline/report/module/query/infra/WorkspaceQueryProjection.java` | `WorkspaceQueryProjection` | M11 |
| `backend/src/main/java/com/pipeline/report/module/query/infra/WorkspaceQueryProjection.java` | `coversQueryScope` | — |
| `backend/src/main/java/com/pipeline/report/module/query/web/MetaQueryController.java` | `MetaQueryController` | G01 |
| `backend/src/main/java/com/pipeline/report/module/query/web/WorkspaceQueryController.java` | `WorkspaceQueryController` | AT68 |
| `frontend/src/domains/query/components/QueryMaterialPanel.vue` | `?` | — |
| `frontend/src/domains/query/components/QueryMaterialPanel.vue` | `?` | AT71 |

## task-scope

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/task/application/TaskScopeUseCase.java` | `updateTaskScope` | G01 |
| `backend/src/main/java/com/pipeline/report/module/task/facade/TaskFacade.java` | `task` | S01 |
| `frontend/src/domains/task/api.ts` | `encodeURIComponent` | S01 |

## template-bundle

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateBundleService.java` | `TemplateBundleService` | AT94 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateBundleService.java` | `applyBundle` | AT94 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateBundleService.java` | `exportConfigBundle` | AT94 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateBundleService.java` | `importConfigBundleToDraft` | AT94 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateBundleService.java` | `previewBundle` | AT94 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateBundleService.java` | `previewConfigBundleImport` | AT94 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/BundlePlanner.java` | `BundlePlanner` | AT94 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/BundlePlanner.java` | `planTemplate` | AT94 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/BundlePlanner.java` | `sortTemplatesByDependency` | AT94 |
| `backend/src/main/java/com/pipeline/report/module/template/web/TemplateImportController.java` | `TemplateImportController` | AT94 |
| `frontend/src/domains/template/api.ts` | `sample` | M17 |
| `frontend/src/domains/template/components/BundleExport.vue` | `onMounted` | M17 |

## template-designer

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/engine/grid/BlockDisplayPolicy.java` | `BlockDisplayPolicy` | AT96, AT97, AT98, AT99 |
| `backend/src/main/java/com/pipeline/report/engine/grid/CellPolicyEvaluator.java` | `CellPolicyEvaluator` | R57 |
| `backend/src/main/java/com/pipeline/report/engine/grid/CellPolicyEvaluator.java` | `evaluate` | R57 |
| `backend/src/main/java/com/pipeline/report/engine/grid/HeaderAssembler.java` | `HeaderAssembler` | AT25 |
| `backend/src/main/java/com/pipeline/report/engine/grid/HeaderAssembler.java` | `assemble` | AT25 |
| `backend/src/main/java/com/pipeline/report/module/ops/application/OfflineTemplateRebuildService.java` | `dryRun` | AT85 |
| `backend/src/main/java/com/pipeline/report/module/ops/application/OfflineTemplateRebuildService.java` | `execute` | AT85 |
| `backend/src/main/java/com/pipeline/report/module/template/application/EntityCatalogSyncService.java` | `EntityCatalogSyncService` | AT89 |
| `backend/src/main/java/com/pipeline/report/module/template/application/EntityCatalogSyncService.java` | `sync` | AT89 |
| `backend/src/main/java/com/pipeline/report/module/template/application/EntityCatalogSyncService.java` | `syncFromPath` | AT89 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateCatalogService.java` | `TemplateCatalogService` | M01 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateCatalogService.java` | `createTemplate` | M01 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateCatalogService.java` | `deleteTemplate` | M33 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateCatalogService.java` | `ensureTable49PresetStructure` | M18 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateCatalogService.java` | `listCustomTypes` | M03 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateDraftService.java` | `TemplateDraftService` | M19 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateDraftService.java` | `checkDraft` | M19 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateDraftService.java` | `checkDraftDomain` | M19 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateDraftService.java` | `getVersionDefinition` | M18 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateDraftService.java` | `getVersionDetail` | M18 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateDraftService.java` | `saveDraft` | AT88 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/BlockStructureValidator.java` | `BlockStructureValidator` | M19 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/EntityBindingValidator.java` | `EntityBindingValidator` | AT85 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/FetchPlanValidator.java` | `FetchPlanValidator` | AT83 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/RuleAstAndDagValidator.java` | `RuleAstAndDagValidator` | AT08 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/T1BlockMapper.java` | `buildEntityFieldsFromT1` | AT85 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/TemplateCheckContext.java` | `TemplateCheckContext` | M19 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/TemplateCheckEngine.java` | `TemplateCheckEngine` | M19 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/TemplateCheckEngine.java` | `check` | M19 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/ValidationIssue.java` | `ValidationIssue` | M19 |
| `backend/src/main/java/com/pipeline/report/module/template/facade/EntityCatalogMeta.java` | `EntityCatalogMeta` | AT89 |
| `backend/src/main/java/com/pipeline/report/module/template/facade/TemplateDefinition.java` | `TemplateDefinition` | M18 |
| `backend/src/main/java/com/pipeline/report/module/template/facade/TemplateFacade.java` | `TemplateFacade` | M18 |
| `backend/src/main/java/com/pipeline/report/module/template/infra/CatalogResourceRepository.java` | `CatalogResourceRepository` | AT89 |
| `backend/src/main/java/com/pipeline/report/module/template/infra/CustomTypeRepository.java` | `CustomTypeRepository` | M03 |
| `backend/src/main/java/com/pipeline/report/module/template/infra/CustomTypeRepository.java` | `upsertBuiltinEntityType` | AT89 |
| `backend/src/main/java/com/pipeline/report/module/template/infra/TemplateDefinitionRepository.java` | `TemplateDefinitionRepository` | M03 |
| `backend/src/main/java/com/pipeline/report/module/template/infra/TemplateDefinitionRepository.java` | `prepareVersionBlocks` | AT88 |
| `backend/src/main/java/com/pipeline/report/module/template/infra/TemplateDefinitionRepository.java` | `replaceVersionBlocks` | AT88 |
| `backend/src/main/java/com/pipeline/report/module/template/infra/TemplateRepository.java` | `TemplateRepository` | M01 |
| `backend/src/main/java/com/pipeline/report/module/template/web/EntityCatalogController.java` | `EntityCatalogController` | AT89 |
| `backend/src/main/java/com/pipeline/report/module/template/web/TemplateCatalogController.java` | `TemplateCatalogController` | M01 |
| `backend/src/main/java/com/pipeline/report/module/template/web/TemplateCatalogController.java` | `deleteTemplate` | M33 |
| `backend/src/main/java/com/pipeline/report/module/template/web/TemplateVersionController.java` | `check` | M19 |
| `backend/src/main/java/com/pipeline/report/module/template/web/TemplateVersionController.java` | `saveDraft` | AT88 |
| `backend/src/test/java/com/pipeline/report/DetailManualAddControlTest.java` | `newDetailBlockEnablesBothControlsByDefault` | AT70 |
| `frontend/src/domains/template/api.ts` | `list` | M04 |
| `frontend/src/domains/template/components/BasicMetaPane.vue` | `?` | AT96 |
| `frontend/src/domains/template/components/BasicMetaPane.vue` | `?` | AT97 |
| `frontend/src/domains/template/components/FormulaRulePane.vue` | `?` | AT84 |
| `frontend/src/domains/template/components/FormulaRulePane.vue` | `moveRule` | AT88 |
| `frontend/src/domains/template/components/FormulaRulePane.vue` | `ruleOrderHints` | AT88 |
| `frontend/src/domains/template/composables/draft.ts` | `buildBlock` | M04 |
| `frontend/src/domains/template/composables/draft.ts` | `buildField` | M05 |
| `frontend/src/domains/template/composables/draft.ts` | `buildItem` | M07 |
| `frontend/src/domains/template/composables/draft.ts` | `loadedDraft` | M04 |
| `frontend/src/domains/template/composables/draft.ts` | `previewHeaders` | M20 |
| `frontend/src/domains/template/composables/usePane.ts` | `usePane` | M04 |
| `frontend/src/domains/template/composables/useTemplateDesigner.ts` | `useTemplateDesigner` | M04 |

## template-excel-import

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateExcelImportService.java` | `TemplateExcelImportService` | AT95 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateExcelImportService.java` | `createTemplatesFromPreview` | AT95 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateExcelImportService.java` | `importT1Templates` | AT85 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateExcelImportService.java` | `previewExcel` | AT95 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/T1BlockMapper.java` | `T1BlockMapper` | AT85 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/T1BlockMapper.java` | `buildBlocksFromT1` | AT85 |
| `backend/src/main/java/com/pipeline/report/module/template/infra/TemplateWorkbookReader.java` | `TemplateWorkbookReader` | AT95 |
| `backend/src/main/java/com/pipeline/report/module/template/infra/TemplateWorkbookReader.java` | `readWorkbook` | AT95 |
| `backend/src/main/java/com/pipeline/report/module/template/web/TemplateImportController.java` | `TemplateImportController` | AT95 |
| `frontend/src/domains/template/api.ts` | `importT1` | M01 |
| `frontend/src/domains/template/components/T1ImportDialog.vue` | `onMounted` | M01 |

## template-publish

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateCatalogService.java` | `getPublishOverview` | M17 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateDraftService.java` | `copyVersionContent` | M02 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplateDraftService.java` | `createDraftFromPublished` | M18 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplatePublishService.java` | `TemplatePublishService` | M18 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplatePublishService.java` | `computeDefinitionHash` | M18 |
| `backend/src/main/java/com/pipeline/report/module/template/application/TemplatePublishService.java` | `publishDraft` | AT02 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/DefinitionCanonicalizer.java` | `DefinitionCanonicalizer` | M18 |
| `backend/src/main/java/com/pipeline/report/module/template/domain/DefinitionCanonicalizer.java` | `canonicalize` | M18 |
| `backend/src/main/java/com/pipeline/report/module/template/infra/TemplateVersionRepository.java` | `TemplateVersionRepository` | M18 |
| `backend/src/main/java/com/pipeline/report/module/template/web/TemplateCatalogController.java` | `publishOverview` | M17 |
| `backend/src/main/java/com/pipeline/report/module/template/web/TemplateVersionController.java` | `TemplateVersionController` | M18 |
| `backend/src/main/java/com/pipeline/report/module/template/web/TemplateVersionController.java` | `publish` | AT02 |
| `frontend/src/domains/template/api.ts` | `save` | M17 |

## write-guard

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/bootstrap/WebMvcAndSecurityConfig.java` | `getSession` | — |
| `backend/src/main/java/com/pipeline/report/kernel/guard/InstanceSnapshot.java` | `effectiveFrozen` | AT66 |
| `backend/src/main/java/com/pipeline/report/kernel/guard/MaterialContextReader.java` | `load` | AT66 |
| `backend/src/main/java/com/pipeline/report/kernel/guard/WriteGuardService.java` | `verifyLockedWritable` | AT18 |
| `backend/src/main/java/com/pipeline/report/kernel/guard/WriteGuardService.java` | `withinDrilldownScope` | — |
| `backend/src/main/java/com/pipeline/report/kernel/guard/WritePolicy.java` | `requireNormalWorkspace` | — |
| `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` | `lockInstances` | AT18 |
| `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java` | `lockWritable` | AT11 |
| `backend/src/main/java/com/pipeline/report/module/fill/infra/MaterialInstanceRepository.java` | `lock` | AT18 |
| `backend/src/main/java/com/pipeline/report/shared/identity/ViewContext.java` | `ViewContext` | — |
| `backend/src/test/java/com/pipeline/report/ConcurrencyLockOrderG2Test.java` | `saveCannotPassACommittedTransitionWithUnchangedRevision` | AT18 |
| `frontend/src/shared/api/bootstrapApi.ts` | `bootstrapApi` | — |

