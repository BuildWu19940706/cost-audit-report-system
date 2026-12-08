<!-- 自动生成，请勿手改。重新生成：python3 tools/index/gen_index.py -->

# 代码锚点反查

由代码中的 `@feature <卡片id> [@rule 编号...]` 注释生成。用于从功能卡片反查具体实现位置。

## excel-io

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/excel/ExcelService.java` | `editableRowHash` | AT72 |
| `backend/src/main/java/com/pipeline/report/module/excel/ExcelService.java` | `exportMaterial` | AT69 |
| `backend/src/main/java/com/pipeline/report/module/excel/ExcelService.java` | `exportMaterial` | AT71 |
| `backend/src/main/java/com/pipeline/report/module/excel/ExcelService.java` | `exportMaterial` | AT72 |
| `backend/src/main/java/com/pipeline/report/module/excel/ExcelService.java` | `requireFillBlock` | AT71 |
| `backend/src/main/java/com/pipeline/report/module/excel/ExcelService.java` | `resolveExcelImportPolicy` | AT72 |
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
| `backend/src/test/java/com/pipeline/report/MultiOrgBlockViewAndExportTest.java` | `exportFilteredRowsWithOriginalColumns` | AT69 |

## fill-workspace

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/fill/MaterialController.java` | `saveMultiOrgBlock` | AT73 |
| `backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java` | `getMultiOrgBlockData` | AT68 |
| `backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java` | `invalidateCrossRowManualOverrides` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java` | `invalidateStaleManualOverrides` | AT09 |
| `backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java` | `loadMultiOrgFilteredRows` | AT68 |
| `backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java` | `saveBlockData` | AT70 |
| `backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java` | `saveGeneratedBlockData` | AT70 |
| `backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java` | `saveMultiOrgBlockData` | AT73 |
| `backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java` | `validateExistingDetailRows` | AT70 |
| `backend/src/test/java/com/pipeline/report/DetailManualAddControlTest.java` | `restrictedDetailOnlyUpdatesAndDeletesExistingRowsInCurrentPeriod` | AT70 |
| `backend/src/test/java/com/pipeline/report/DetailUpdateOnlyImportTest.java` | `multiOrgOnlineSaveSupportsEditAndDeleteForbidsInsertAndGuardsFrozenUnit` | AT73 |
| `backend/src/test/java/com/pipeline/report/MultiOrgBlockViewAndExportTest.java` | `filterAndPageAcrossUnits` | AT68 |
| `frontend/src/views/fill/MaterialWorkspaceView.vue` | `onSelectBlockChange` | AT71 |
| `frontend/src/views/fill/MaterialWorkspaceView.vue` | `onWorkspaceOrgMultiChange` | AT68 |
| `frontend/src/views/fill/MaterialWorkspaceView.vue` | `persistCurrentBlock` | AT73 |

## template-designer

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/template/TemplateService.java` | `defaultQueryConfig` | AT70 |
| `backend/src/main/java/com/pipeline/report/module/template/TemplateService.java` | `resolveExcelImportPolicy` | AT72 |
| `backend/src/test/java/com/pipeline/report/DetailManualAddControlTest.java` | `newDetailBlockEnablesBothControlsByDefault` | AT70 |

