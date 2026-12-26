<!-- 自动生成，请勿手改。重新生成：python3 tools/index/gen_index.py -->

# 前端索引

## 路由

| 路径 | 页面 | 标题 |
|---|---|---|
| `/` | → 重定向 /compile |  |
| `/templates` | `frontend/src/domains/template/views/TemplateCenterView.vue` | 报表模板库 |
| `/publish` | `frontend/src/domains/template/views/PublishCenterView.vue` | 模型发布中心 |
| `/tasks` | `frontend/src/domains/task/views/TaskOrgView.vue` | 监审任务与组织 |
| `/versions` | `frontend/src/domains/task/views/DataVersionView.vue` | 数据版本管理 |
| `/bindings` | `frontend/src/domains/task/views/BindingSettingView.vue` | 报送数据设置 |
| `/fetch-profiles` | `frontend/src/domains/fetch/views/FetchProfileView.vue` | 取数方案路由 |
| `/compile` | `frontend/src/domains/fill/views/DataCompileView.vue` | 数据编制与填报 |
| `/materials/:relUnitGid` | `frontend/src/domains/fill/views/MaterialWorkspaceView.vue` | 资料工作台 |
| `/approvals` | `frontend/src/domains/approval/views/ApprovalCenterView.vue` | 整表审核中心 |
| `/query-reports` | → 重定向 /compile |  |
| `/audit-logs` | `frontend/src/domains/job/views/AuditLogView.vue` | 操作审计与异步作业 |

## 文件明细

### frontend/src/App.vue

- 函数：`formatRoles`、`onSwitchVersion`、`onSwitchUser`、`loadSession`
- 计算属性：`activeMenu`、`currentTaskTitle`、`currentRoleLabels`

### frontend/src/domains/approval/api.ts

- 函数：`list`

### frontend/src/domains/approval/views/ApprovalCenterView.vue

- 引用组件：`ApprovalHistoryTimeline ← ../components/ApprovalHistoryTimeline.vue`
- 函数：`isPendingNode`、`nodeBadgeClass`、`resetFilters`、`clearSelection`、`loadList`、`onSelChange`、`quickPass`、`batchPass`、`openInlineReview`、`submitModalReview`、`openHistory`
- 计算属性：`pendingCount`、`completedCount`、`qualifiedCount`、`compNameOptions`、`hasExtraFilter`、`displayRows`、`tableMaxHeight`、`historyModalTitle`

### frontend/src/domains/fetch/utils/fetchMapping.ts

- 函数：`readText`、`resolveContractFields`、`usedSourceFields`、`sourceFieldIssue`、`unmappedContractFields`、`buildSameNameMappings`、`repairSourceFieldsByName`、`removeInvalidMappings`、`collectMappingIssues`

### frontend/src/domains/fetch/views/FetchProfileView.vue

- 函数：`blockOptionLabel`、`loadAll`、`openEditor`、`addRouteRow`、`onPickBlock`、`ruleOptionsFor`、`ruleInterfaceLabel`、`ruleInvalid`、`saveProfile`、`removeProfile`
- 计算属性：`filteredProfiles`、`routableBlocks`、`emptyCandidateTip`

### frontend/src/domains/fill/api.ts

- 函数：`listMaterials`、`getMaterialDetail`、`getAllBlocksPreview`、`getMultiOrgData`、`saveBlock`、`saveMultiOrgBlock`、`calculateMaterial`、`validateMaterial`、`previewValidationSource`、`setBusinessState`、`freezeMaterial`、`unfreezeMaterial`、`reopenMaterial`、`reviewCopiedAggregation`、`submitMaterial`、`withdrawMaterial`、`getApprovalHistory`、`batchSubmitMaterials`、`previewFetch`、`commitFetch`、`batchFetchMaterials`、`getAggregateCandidates`、`previewAggregate`、`executeAggregate`、`exportMaterialExcel`、`exportBlockNormalFile`、`exportMergedExcel`、`previewImportExcel`、`commitImportExcel`

### frontend/src/domains/fill/components/AggregateDialog.vue

- 函数：`invalidatePreview`、`onAggModeChange`、`toggleComp`、`loadCandidates`、`runPreview`、`runExecute`
- 计算属性：`previewRows`

### frontend/src/domains/fill/components/ApprovalDialog.vue

- 函数：`loadHistory`
- 计算属性：`dialogTitle`

### frontend/src/domains/fill/components/BatchFetchDialog.vue

- 函数：`buildChoices`、`applyDefaultPeriodToSplits`、`onConfirm`
- 计算属性：`sharedSplitPeriodOptions`、`hasSplitItems`、`missingSplitPeriod`

### frontend/src/domains/fill/components/BlockTabsBar.vue

- 计算属性：`tabs`

### frontend/src/domains/fill/components/BlockToolbar.vue

- 函数：`readFilter`、`enumOptions`
- 计算属性：`hasExtraFilters`、`visibleQueryableFields`、`hiddenFilledFilterCount`、`siblingCompIds`

### frontend/src/domains/fill/components/FetchDialog.vue

- 引用组件：`JobProgressBar ← ../../../shared/ui/JobProgressBar.vue`
- 计算属性：`lockedRoute`、`activePlan`、`ruleLabel`、`interfaceLabel`、`ruleMissing`、`canCommitPreview`、`jobStageMessage`

### frontend/src/domains/fill/components/ImportExcelDialog.vue

- 函数：`resetPreview`、`onFileSelect`、`onCommit`
- 计算属性：`previewSummary`、`clearedFieldNames`、`ignoredFieldNames`

### frontend/src/domains/fill/components/NoBusinessDialog.vue

- 计算属性：`isNoBusiness`

### frontend/src/domains/fill/components/ValidationDrawer.vue

- 函数：`isBlockingIssue`、`orgScopeLabel`、`sourceTabLabel`、`openSourcePreview`、`loadSourcePreviewPage`
- 计算属性：`blockingCount`

### frontend/src/domains/fill/components/WorkspaceHeaderBar.vue

- 引用组件：`JobProgressBar ← ../../../shared/ui/JobProgressBar.vue`
- 函数：`nodeBadgeClass`、`formatTime`

### frontend/src/domains/fill/composables/blockTabMeta.test.ts

- 函数：`setupGuard`

### frontend/src/domains/fill/composables/blockTabMeta.ts

- 函数：`buildBlockTabs`、`createBlockTabGuard`

### frontend/src/domains/fill/composables/cr026WorkspaceGuards.test.ts

- 函数：`makeDetailBlock`

### frontend/src/domains/fill/composables/detailFilterState.test.ts

- 函数：`guard`、`guard`

### frontend/src/domains/fill/composables/detailFilterState.ts

- 函数：`normalizeFilters`、`hasAppliedFilters`、`filtersDirty`、`serializeFilters`、`resolveFilterAction`

### frontend/src/domains/fill/composables/errorMessage.ts

- 函数：`getErrorMessage`

### frontend/src/domains/fill/composables/useBlockDraft.test.ts

- 函数：`deepFreeze`、`simulateReloadFailure`

### frontend/src/domains/fill/composables/useBlockDraft.ts

- 函数：`resolveDraftRowKey`、`clonePatchesMap`、`cloneDeletedByUnit`、`valuesEqual`、`useBlockDraft`、`syncDirtyGuard`、`pushUndoSnapshot`、`clearDraftOnly`、`resetFromServer`、`discardDraft`、`commitLocalSuccess`、`applyPatchesInternal`、`applyCellPatch`、`applyBulkPatches`、`addTempRow`、`deleteRows`、`deleteRow`、`undo`、`buildSingleOrgSavePayload`、`buildMultiOrgSaveUnits`、`executeSave`
- 计算属性：`serverRowIndex`、`displayRows`、`isDirty`、`canUndo`

### frontend/src/domains/fill/composables/useFetchExecution.ts

- 函数：`isAsyncJobForContext`、`useFetchExecution`、`clearPreview`、`resetJobPoller`、`runPreview`、`commitCurrentPreview`
- 计算属性：`hasActiveAsyncJob`

### frontend/src/domains/fill/composables/useMaterialWorkspace.ts

- 函数：`useMaterialWorkspace`、`rowProxyFillBlocked`、`canModifySourceRows`、`updateDetailFilter`、`clearDetailFilters`、`isBlockingIssue`、`buildMultiOrgParams`、`runAction`、`fetchMergedPage`、`loadDetail`、`retryDetail`、`onPeriodChange`、`onWorkspaceOrgSingleChange`、`onWorkspaceOrgMultiChange`、`handleFilterAction`、`onDetailPageChange`、`onDetailPageSizeChange`、`onCellPatch`、`onBulkPatch`、`onPasteOutcome`、`addDetailRow`、`onDeleteDetailRow`、`onTableSelectionChange`、`batchDeleteSelectedRows`、`persistCurrentBlock`、`reloadAfterWrite`、`saveAndReload`、`undoDraft`、`saveCurrentBlock`、`runCalc`、`runValidate`、`jumpToIssue`、`matchesRow`、`openFetchDialog`、`onFetchCommitted`、`handleFetchPreview`、`handleFetchCommit`、`ensureNoUnsavedBusinessData`、`openImportDialog`、`handleExportExcel`、`handleExportBlockNormal`、`handleExportCsv`、`openNoBusinessDialog`、`confirmNoBusiness`、`toggleFreeze`、`reviewCopiedAgg`、`openApprovalDialog`、`handleSubmitMaterial`、`handleReopenMaterial`、`handleWithdraw`、`handleAggExecuted`、`handleImportCommitted`、`goBack`、`handleBeforeUnload`、`handleSaveShortcut`
- 计算属性：`relUnitGid`、`activeBlockKey`、`activeBlock`、`isActiveJobForCurrentContext`、`currentContextActiveJob`、`currentContextIsPollingJob`、`currentContextJobStatus`、`currentContextJobState`、`currentContextJobError`、`workspaceBusy`、`isDrilldownMode`、`isQueryBlock`、`allowMultiOrg`、`multiOrgReadOnly`、`showReportingOrgColumn`、`showRowNoColumn`、`rowNoStart`、`siblingCompIds`、`proxyFillForbidden`、`selfCompId`、`proxyFillBlocked`、`selectedRowsBlocked`、`proxyFillBlockedUnitNames`、`noBusinessDeclared`、`canEdit`、`canModifyRows`、`isPureQueryMaterial`、`canShowSave`、`canShowCalc`、`canShowValidate`、`canShowFetch`、`canShowAggregate`、`canShowMaterialExport`、`canShowBlockExport`、`hasDynamicHeaderExport`、`csvExportLabel`、`allowManualAdd`、`excelImportPolicy`、`canShowBlockImport`、`canImportInCurrentView`、`blockExcelExportLabel`、`blockExcelImportLabel`、`canShowBlankTemplate`、`canShowNoBusiness`、`canShowFreeze`、`canShowSubmit`、`canShowWithdraw`、`isDetailSelectable`、`canShowBatchDelete`、`activeFixedParams`、`currentBlockState`、`activePeriodLabel`、`queryableFields`、`activeFilterCount`、`filtersDirty`、`workspaceTableMaxHeight`、`valBlockingCount`、`activeBlockIssueMap`

### frontend/src/domains/fill/composables/useWorkspaceContext.test.ts

- 函数：`deferred`

### frontend/src/domains/fill/composables/useWorkspaceContext.ts

- 函数：`buildWorkspaceKey`、`useWorkspaceContext`、`getWorkspaceKey`、`invalidate`、`updateContext`、`syncResolvedMeta`、`beginRequest`、`isTokenCurrent`、`isSeqCurrent`、`runGuarded`、`dispose`
- 计算属性：`workspaceKey`

### frontend/src/domains/fill/composables/useWorkspaceExport.ts

- 函数：`useWorkspaceExport`、`exportExcel`、`exportBlockNormal`、`exportBlockCsv`

### frontend/src/domains/fill/composables/workspaceGuards.ts

- 函数：`evaluateUnsavedTransferGuard`、`buildUnitSwitchNavigation`、`mayEditSourceRow`

### frontend/src/domains/fill/types.ts

- 函数：`isSplitPeriodMaterial`

### frontend/src/domains/fill/views/DataCompileView.vue

- 引用组件：`BatchFetchDialog ← ../components/BatchFetchDialog.vue`
- 函数：`filterOrgNode`、`isRowSelectable`、`resetFilters`、`clearSelection`、`loadMaterials`、`periodCompletenessSummary`、`periodCompletenessHint`、`onSelectOrg`、`onSelectionChange`、`exportMerged`、`openWorkspace`、`freezeSingle`、`unfreezeSingle`、`reopenCompletedSingle`、`openBatchSubmit`、`confirmBatchSubmit`、`confirmBatchFetch`、`openGroupPreview`、`nodeBadgeClass`
- 计算属性：`activeVersionName`、`manageableTree`、`selectedOrgName`、`isDelegated`、`catalogOptions`、`editingCount`、`inAuditCount`、`completedCount`、`alertCount`、`hasFilter`、`filteredItems`、`fillableItems`、`tableMaxHeight`

### frontend/src/domains/fill/views/MaterialWorkspaceView.vue

- 引用组件：`AggregateDialog ← ../components/AggregateDialog.vue`、`ApprovalDialog ← ../components/ApprovalDialog.vue`、`BlockTabsBar ← ../components/BlockTabsBar.vue`、`BlockToolbar ← ../components/BlockToolbar.vue`、`ExportDialog ← ../components/ExportDialog.vue`、`FetchDialog ← ../components/FetchDialog.vue`、`ImportExcelDialog ← ../components/ImportExcelDialog.vue`、`NoBusinessDialog ← ../components/NoBusinessDialog.vue`、`ValidationDrawer ← ../components/ValidationDrawer.vue`、`ValidationSummary ← ../components/ValidationSummary.vue`、`WorkspaceHeaderBar ← ../components/WorkspaceHeaderBar.vue`
- 函数：`onWorkspaceOrgMultiChange`、`runCalc`、`openFetchDialog`、`openAggDialog`

### frontend/src/domains/job/api.ts

- 函数：`listAuditLogs`、`listAsyncJobs`、`getAsyncJob`

### frontend/src/domains/job/composables/useJobPoller.test.ts

- 函数：`createFakeTimers`、`clearTimer`、`activeTimers`、`flushNext`

### frontend/src/domains/job/composables/useJobPoller.ts

- 函数：`normalizeJobState`、`isTerminalJobState`、`extractErrorMessage`、`useJobPoller`、`stopTimer`、`cancel`、`reset`、`pollOnce`、`start`
- 计算属性：`isPolling`、`normalizedJobState`

### frontend/src/domains/job/views/AuditLogView.vue

- 函数：`resolveState`、`resetLogFilters`、`jobBadgeClass`、`errorText`、`loadLogs`、`loadJobs`、`openDiff`、`formatJson`、`exportLogs`
- 计算属性：`hasLogFilter`

### frontend/src/domains/query/api.ts

- 函数：`csv`

### frontend/src/domains/query/components/QueryMaterialPanel.vue

- 函数：`enumOptions`、`modePlaceholder`、`clearDraftFilters`、`initFromDetail`、`queryRequest`、`executeQuery`、`submitQuery`、`resetFilters`、`onSwitchBlock`、`onSingleOrgChange`、`onMultiOrgChange`、`exportWithScope`
- 计算属性：`queryBlocks`、`activeBlock`、`siblingInstances`、`siblingCompIds`、`allowMultiOrg`、`multiOrgMode`、`showRowNoColumn`、`rowNoStart`、`queryableFields`、`activeFixedParams`、`hasExtraFilters`、`visibleQueryableFields`、`hiddenFilledFilterCount`、`activeFilterCount`、`filtersDirty`、`tableMaxHeight`

### frontend/src/domains/query/queryPanelState.ts

- 函数：`resolveQueryCompIds`、`resolveQueryResetAction`、`countQueryActiveFilters`、`isQueryFiltersDirty`、`normalizeQueryFilters`、`computeQueryTableMaxHeight`

### frontend/src/domains/task/views/BindingSettingView.vue

- 函数：`resetFilters`、`isQueryTemplateObj`、`isQueryVersionGid`、`templateTypeLabel`、`focusNewMatCode`、`resetNewMatValidation`、`loadData`、`onNewTemplateChange`、`openNewMaterial`、`submitNewMaterial`、`openBind`、`submitInitialBind`、`toggleValidation`、`toggleProxyFill`、`toggleIsComAnn`、`openRebind`、`runPreview`、`confirmAdopt`、`openScopeEdit`、`saveScopeEdit`
- 计算属性：`publishedTemplates`、`boundCount`、`unboundCount`、`upgradableCount`、`queryOnlyCount`、`hasFilter`、`filteredBindings`、`bindFormIsQuery`、`newMatIsQuery`、`rebindCandidateTemplates`

### frontend/src/domains/task/views/DataVersionView.vue

- 函数：`resetFilters`、`focusCalVersionInput`、`resetCopyValidation`、`openCopy`、`loadList`、`bindFetchProfile`、`setFreeze`、`doCopy`
- 计算属性：`activeVersionCount`、`frozenVersionCount`、`totalInstanceCount`、`hasFilter`、`filteredVersions`

### frontend/src/domains/task/views/TaskOrgView.vue

- 函数：`resetScopeFilter`、`filterOrgNode`、`loadAll`、`confirmLockToggle`、`toggleScope`
- 计算属性：`activeTask`、`publishedScopeCount`、`unpublishedScopeCount`、`lockedScopeCount`、`hasScopeFilter`、`filteredScopes`

### frontend/src/domains/template/api.ts

- 函数：`reportError`、`list`、`types`、`createType`、`deleteType`、`create`、`remove`、`versions`、`version`、`newDraft`、`save`、`check`、`publish`、`overview`、`importT1`、`standardExcel`、`previewExcel`、`createExcel`、`sample`、`exportBundle`、`bundle`、`downloadJson`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `list` | GET | `/templates` | `TemplateCatalogController#list` |
| `types` | GET | `/templates/types` | `TemplateCatalogController#listTypes` |
| `createType` | POST | `/templates/types` | `TemplateCatalogController#createType` |
| `deleteType` | DELETE | `/templates/types/${id}` | `TemplateCatalogController#deleteType` |
| `create` | POST | `/templates` | `TemplateCatalogController#create` |
| `remove` | DELETE | `/templates/${id}` | `TemplateCatalogController#deleteTemplate` |
| `versions` | GET | `/templates/${id}/versions` | `TemplateVersionController#versions` |
| `version` | GET | `/templates/versions/${id}` | `TemplateVersionController#versionDetail` |
| `newDraft` | POST | `/templates/${id}/new-draft` | `TemplateVersionController#newDraft` |
| `save` | PUT | `/templates/versions/${tmplVersionGid}/draft` | `TemplateVersionController#saveDraft` |
| `check` | POST | `/templates/versions/${id}/check` | `TemplateVersionController#check` |
| `publish` | POST | `/templates/versions/${tmplVersionGid}/publish` | `TemplateVersionController#publish` |
| `overview` | GET | `/templates/publish-overview` | `TemplateCatalogController#publishOverview` |
| `importT1` | POST | `/templates/import-t1?autoPublish=${autoPublish}` | `TemplateImportController#importT1` |
| `previewExcel` | POST | `/templates/import-excel/preview` | `TemplateImportController#previewImportExcel` |
| `createExcel` | POST | `/templates/import-excel/create` | `TemplateImportController#createFromExcelPreview` |
| `sample` | GET | `/templates/config-bundle/sample` | `TemplateImportController#getSampleConfigBundle` |
| `exportBundle` | POST | `/templates/config-bundle/export` | `TemplateImportController#exportConfigBundle` |
| `bundle` | POST | `/templates/config-bundle/preview` | `TemplateImportController#previewConfigBundle` |
| `bundle` | POST | `/templates/config-bundle/import` | `TemplateImportController#importConfigBundle` |

### frontend/src/domains/template/components/BasicMetaPane.vue

- 引用组件：`ResourceCatalog ← ./ResourceCatalog.vue`
- 函数：`onToggleShowReportingOrgColumn`、`onToggleQueryMultiple`、`selectHeaderSource`、`onPageSizesChange`、`addCustomPageSize`、`addFixedParam`、`onExcelImportPolicyChange`、`onToggleExportRowNo`、`onTogglePresetTable`、`addQueryParamMapping`、`addQueryResultMapping`
- 计算属性：`effectiveShowReportingOrgColumn`、`showReportingOrgColumnHint`、`apiResources`、`pageSizeLimit`、`pageSizeChoices`、`storageMappingPreview`

### frontend/src/domains/template/components/BlockNavSidebar.vue

- 函数：`confirmAddBlock`、`moveBlock`、`removeBlock`
- 计算属性：`activeBlockIdx`

### frontend/src/domains/template/components/BundleImportDialog.vue

- 函数：`downloadSampleBundle`、`resetBundleImport`、`onBundleFileSelect`、`confirmImportBundle`、`bundleActionLabel`、`bundleActionTag`

### frontend/src/domains/template/components/CellOverrideGridPane.vue

- 函数：`isWholeColRecalcField`、`initGridSelection`、`onGridModeChange`、`selectAllBatchItems`、`selectCurrentRowOnly`、`selectAllBatchFields`、`selectCurrentColOnly`、`setAllBatchMask`、`onGridKindChange`、`onGridAllowOverrideChange`、`loadGridCellForm`、`applyGridCellOverride`、`resetGridCellOverride`、`applyBatchCellOverrides`、`resetBatchCellOverrides`、`locateCellOverride`、`removeCellOverride`、`clearAllCellOverrides`、`openBrushDialog`、`selectAllBrushTargets`、`confirmBrushCopy`、`normalizeHeaderPathStr`、`nextExpandLabel`、`nextUniqueFieldCode`、`clonePresetColumn`、`clonePresetHeaderGroup`
- 计算属性：`batchCellCount`、`checkedBatchPropsCount`、`brushOptions`、`configuredCellOverrides`、`filteredCellOverrides`、`selectedPresetField`、`selectedHeaderGroupInfo`

### frontend/src/domains/template/components/DimensionItemPane.vue

- 函数：`isHeaderIdentifierItem`、`headerIdentifierHint`、`getFixedFieldCellValue`、`setFixedFieldCellValue`、`addItem`、`copyItem`、`moveItem`、`removeItem`
- 计算属性：`allFixedFields`、`hiddenFixedFieldsCount`、`displayedFixedFields`

### frontend/src/domains/template/components/ExcelImportDialog.vue

- 函数：`resetExcelImport`、`onExcelTemplateSelectionChange`、`importTypeLabel`、`importTypeTag`、`downloadStandardExcelTemplate`、`onExcelFileSelect`、`confirmCreateFromExcel`

### frontend/src/domains/template/components/FetchPlanPane.vue

- 引用组件：`ResourceCatalog ← ./ResourceCatalog.vue`
- 函数：`sourceFieldWarning`、`addMappingRow`、`applySameNameMappings`、`repairInvalidByTargetName`、`removeInvalidMappingRows`、`newFetchPlan`、`selectFetchPlan`、`onFetchApiChange`、`setDefaultFetchPlan`、`saveFetchPlanForm`、`deleteFetchPlan`、`flush`
- 计算属性：`apiResources`、`fetchContractFields`、`fetchMappedSourceFields`、`fetchUnmappedFields`、`fetchInvalidMappingCount`、`fetchSameNameCandidates`、`blockDefaultPlanKey`

### frontend/src/domains/template/components/FieldSchemaPane.vue

- 函数：`mergedFieldType`、`applyMergedFieldType`、`onToggleReadonly`、`addField`、`removeField`、`moveField`、`openRenameCode`、`confirmRenameCode`、`openFieldProps`、`onPropsPurposeChange`、`onPropsFormulaOverridableChange`、`saveFieldProps`

### frontend/src/domains/template/components/FormulaRulePane.vue

- 引用组件：`ValidationRulePane ← ./ValidationRulePane.vue`
- 函数：`ensureExternalTmplLoaded`、`externalBlocksOf`、`resolveSourceBlockDef`、`sourceFieldsOf`、`sourceAllFieldsOf`、`sourceItemsOf`、`onRuleSourceKindChange`、`onExternalTmplChange`、`onSourceBlockChanged`、`syncRuleSourceFieldKey`、`openSourceFilterDialog`、`addSourceFilterCond`、`sourceFilterCount`、`appendExpressionToken`、`newRule`、`selectRule`、`onRuleSourceOrgScopeChange`、`addRuleSource`、`normalizedItemKey`、`calcTargetKey`、`ruleOrderHints`、`moveRule`、`saveRuleForm`、`deleteRule`、`locate`、`flush`
- 计算属性：`otherNonQueryBlocks`、`externalTemplateOptions`、`expressionTokens`、`hasCrossOrgSource`

### frontend/src/domains/template/components/HeaderTreePreviewPane.vue

- 引用组件：`ReportGrid ← ../../../shared/report-grid/ReportGrid.vue`
- 函数：`apply`
- 计算属性：`headers`、`samples`

### frontend/src/domains/template/components/PublishCheckDrawer.vue

- 计算属性：`checkBlockingCount`、`checkWarningCount`、`checkAlertType`、`checkSummary`

### frontend/src/domains/template/components/ResourceCatalog.vue

- 计算属性：`catalogResources`

### frontend/src/domains/template/components/TemplateDesignerDialog.vue

- 引用组件：`BlockNavSidebar ← ./BlockNavSidebar.vue`、`BasicMetaPane ← ./BasicMetaPane.vue`、`FieldSchemaPane ← ./FieldSchemaPane.vue`、`DimensionItemPane ← ./DimensionItemPane.vue`、`CellOverrideGridPane ← ./CellOverrideGridPane.vue`、`FormulaRulePane ← ./FormulaRulePane.vue`、`FetchPlanPane ← ./FetchPlanPane.vue`、`HeaderTreePreviewPane ← ./HeaderTreePreviewPane.vue`、`PublishCheckDrawer ← ./PublishCheckDrawer.vue`
- 函数：`typeShort`、`handleBeforeClose`、`locateCheckIssue`

### frontend/src/domains/template/composables/draft.ts

- 函数：`copy`、`loadedDraft`、`editDraft`、`saveResult`、`isLocalFormPending`、`hasUnsavedChanges`、`previewHeaders`、`isFixedField`、`normalizeBlockDefaults`、`computeDefaultReadonlyByPurpose`、`buildBlock`、`buildField`、`buildItem`、`publishWarnings`

### frontend/src/domains/template/composables/useDesignerEnums.ts

- 函数：`useDesignerEnums`、`cleanEnumName`、`enumDisplayLabel`、`resolveCanonicalEnumCode`、`enumDictOf`、`enumAliasesOf`
- 计算属性：`primaryEnums`

### frontend/src/domains/template/composables/usePane.ts

- 函数：`usePane`、`markDirty`、`confirmRemoval`
- 计算属性：`currentBlock`、`dataFields`

### frontend/src/domains/template/composables/useTemplateDesigner.test.ts

- 函数：`freeze`

### frontend/src/domains/template/composables/useTemplateDesigner.ts

- 函数：`useTemplateDesigner`、`discard`、`update`、`setPending`、`loadVersion`、`onSwitchVersion`、`createAdjustmentDraft`、`confirmMappingIssuesBeforeSave`、`run`
- 计算属性：`editingVer`、`hasPendingForm`、`dirty`、`currentBlock`、`hasDraftVersion`、`dialogTitle`

### frontend/src/domains/template/views/PublishCenterView.vue

- 函数：`resetPubFilters`、`loadOverview`、`confirmPublish`
- 计算属性：`latestPublishedCount`、`adoptedPublishedCount`、`hasPubFilter`、`filteredPublished`、`publishedTableMaxHeight`

### frontend/src/domains/template/views/TemplateCenterView.vue

- 函数：`setQuickStatus`、`resetAllFilters`、`onTemplateSelectionChange`、`clearSelection`、`onMoreToolCommand`、`onExportBundle`、`onExcelCreated`、`typeLabel`、`typeTag`、`loadTemplates`、`loadReportTypes`、`focusCreateCodeInput`、`resetCreateValidation`、`openCreateDialog`、`addCreateBlockRow`、`submitCreate`、`focusTypeCodeInput`、`addReportType`、`delReportType`、`openDesigner`、`createNewDraft`、`deleteTemplate`、`openVersions`、`onDesignerChanged`
- 计算属性：`publishedCount`、`draftCount`、`boundCount`、`advancedFilterCount`、`hasAnyFilter`、`filteredTemplates`、`tableMaxHeight`、`pagedTemplates`、`publishedTemplates`、`versionHistoryTitle`

### frontend/src/main.ts

- 引用组件：`App ← ./App.vue`

### frontend/src/router/index.ts

- 函数：`isDynamicImportError`

### frontend/src/shared/api/bootstrapApi.ts

- 函数：`enums`、`templateCount`、`systemFields`、`resources`、`me`、`manageableOrgs`、`orgTree`、`tasks`、`dataVersions`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `enums` | GET | `/meta/enums` | `MetaQueryController#listEnums` |
| `templateCount` | GET | `/templates/count` | `TemplateCatalogController#count` |
| `systemFields` | GET | `/meta/system-fields` | `MetaQueryController#listSystemFields` |
| `resources` | GET | `/resources` | `MetaQueryController#listResources` |
| `me` | GET | `/auth/me` | `MetaQueryController#me` |
| `manageableOrgs` | GET | `/orgs/manageable` | `MetaQueryController#manageableOrgs` |
| `orgTree` | GET | `/orgs/tree` | `MetaQueryController#orgTree` |
| `tasks` | GET | `/tasks` | `TaskController#listTasks` |
| `dataVersions` | GET | `/tasks/${taskGid}/data-versions` | `TaskController#listDataVersions` |

### frontend/src/shared/http/download.ts

- 函数：`readHeader`、`sanitizeFilename`、`parseContentDispositionFilename`、`isJsonContentType`、`resolveBlobResponse`、`triggerBrowserDownload`、`downloadFile`

### frontend/src/shared/http/http.ts

- 函数：`registerAuthHeaderProvider`、`registerViewContextProvider`、`registerErrorNotifier`、`readRuntimeEnv`、`isDemoAuthFallbackAllowed`、`resolveAuthHeaderUser`、`isRecord`、`extractIssues`、`normalizeApiError`、`normalizeAxiosError`、`isApiEnvelope`、`notifyIfRegistered`、`unwrapResponse`、`httpRequest`、`httpGet`、`httpPost`、`httpPut`、`httpPatch`、`httpDelete`

### frontend/src/shared/report-grid/CellEditor.vue

- 函数：`toInputString`、`normalizeBool`、`datePickerType`、`dateValueFormat`、`inputPlaceholder`、`onDropdownVisibleChange`、`onDirectPatch`、`onCompositionStart`、`onCompositionEnd`、`onTextInput`、`isImeActive`、`onInputKeydown`、`onPaste`、`focus`
- 计算属性：`numberInputStyle`

### frontend/src/shared/report-grid/HeaderColumnNode.vue

- 引用组件：`CellEditor ← ./CellEditor.vue`
- 函数：`leafLabel`、`isFixedCol`、`colWidth`、`isReadonlyCell`、`activateCell`、`finishEdit`、`restoreTriggerFocus`、`onEditorNavigate`、`onEditorCancel`、`onTriggerKeydown`、`onPaste`、`onEditorPasteText`、`rawValueOf`、`fixedAttrVal`、`displayOf`、`enumOptionsOf`、`cellIssue`、`cellAriaLabel`、`cellTitle`、`cellClass`

### frontend/src/shared/report-grid/ReportGrid.vue

- 引用组件：`HeaderColumnNode ← ./HeaderColumnNode.vue`
- 函数：`selectableRow`、`canEditRow`、`stableRowKey`、`cellKey`、`policyCacheKey`、`getCellPolicy`、`canEditCell`、`setActiveCell`、`emitCellPatch`、`moveToAdjacentCell`、`pasteMatrix`、`onSelectionChange`、`issueCellDomId`、`findCellElement`、`focusCell`
- 计算属性：`tableRows`、`resolvedAriaLabel`、`fields`、`headerTree`、`leafFields`、`rowPositions`、`fieldPositions`、`itemMap`、`enumMap`、`cacheByColumn`、`policyCache`

### frontend/src/shared/report-grid/blockDisplayPolicy.ts

- 函数：`blockTableType`、`blockStorageMode`、`isDimensionBlock`、`isDetailBlock`、`isQueryBlock`、`isEntityDetailBlock`、`isPublicDetailBlock`、`isMultiOrgAllowed`、`resolveShowReportingOrgColumn`、`shouldShowReportingOrgColumn`、`shouldShowRowNo`、`computeRowNoStart`、`computeRowNo`、`getVisibleFields`、`getExportableFields`、`allowedNormalExportScopes`、`queryPageSize`、`queryPageSizes`

### frontend/src/shared/report-grid/cellPolicy.ts

- 函数：`isFixedColumn`、`buildBlockItemMap`、`buildEnumLookupMap`、`parseDisplayScale`、`resolveCellPolicy`、`canEditCellByPolicy`、`getRowCellRawValue`、`resolveRowKey`、`formatCellDisplay`

### frontend/src/shared/report-grid/csvExport.ts

- 函数：`escapeCsvCell`、`formatCsvFieldHeader`、`formatCsvFieldValue`、`buildCsvContent`、`createCsvBlob`、`exportRowsToCsv`

### frontend/src/shared/report-grid/headerTree.ts

- 函数：`splitHeaderPath`、`buildHeaderTree`、`collectLeafFields`、`parseClipboardMatrix`

### frontend/src/shared/report-grid/reportGridPatch.test.ts

- 函数：`deepFreeze`、`createFixture`

### frontend/src/shared/report-grid/reportGridPatch.ts

- 函数：`buildCellPatch`、`buildBulkPastePatches`

### frontend/src/shared/types/index.ts

- 函数：`isApiError`

### frontend/src/shared/ui/JobProgressBar.vue

- 引用组件：`StatusBadge ← ./StatusBadge.vue`
- 计算属性：`clampedPercentage`、`progressStatus`、`resolvedJobType`、`rowCounterText`

### frontend/src/shared/ui/StatusBadge.vue

- 计算属性：`resolvedLabel`、`resolvedType`

### frontend/src/shared/utils/aggregatePreview.ts

- 函数：`aggregatePreviewRows`

### frontend/src/shared/utils/confirmAction.ts

- 函数：`confirmAction`

### frontend/src/shared/utils/csvExportIntegrity.ts

- 函数：`describeCsvPageMismatch`、`isCsvPageConsistent`、`collectAllDetailRows`

### frontend/src/shared/utils/decimalFormat.ts

- 函数：`parseSignedInt`、`normalizeScale`、`stripLeadingZeros`、`isAllZeros`、`addOneToDigitString`、`roundHalfUp`、`groupThousands`、`formatDecimalString`

### frontend/src/shared/utils/labels.ts

- 函数：`nodeLabel`、`nodeTagType`、`roundStateLabel`、`roundStateTagType`、`actionTypeLabel`、`actionTypeTagType`、`reportBasisLabel`、`tableTypeLabel`、`storageModeLabel`、`versionStateLabel`、`versionStateTagType`、`severityLabel`、`severityTagType`、`dataTypeLabel`、`queryModeLabel`、`writeStrategyLabel`、`emptyPolicyLabel`、`auditObjectTypeLabel`、`jobTypeLabel`、`jobStateLabel`、`jobStateTagType`

### frontend/src/stores/auth.store.ts

- 函数：`readInitialUsername`、`loadMe`、`loadOrgTree`、`loadAuth`、`refreshOrgTree`、`setCurrentUsername`、`switchUser`

### frontend/src/stores/context.store.ts

- 函数：`readStorage`、`resolveDirtyLabel`、`setUnsaved`、`registerDirtyGuard`、`unregisterDirtyGuard`、`confirmLeaveIfDirty`、`setActiveTaskGid`、`setActiveDataVersionGid`、`loadTasks`、`loadDataVersions`
- 计算属性：`hasDirtyState`

### frontend/src/stores/meta.store.ts

- 函数：`loadEnums`、`refreshTemplateCount`、`loadBaseMeta`、`ensureDesignerMetaLoaded`、`resetDesignerMeta`

