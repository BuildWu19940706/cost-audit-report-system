<!-- 自动生成，请勿手改。重新生成：python3 tools/index/gen_index.py -->

# 前端索引

## 路由

| 路径 | 页面 | 标题 |
|---|---|---|
| `/` | → 重定向 /compile |  |
| `/templates` | `frontend/src/views/template/TemplateCenterView.vue` | 报表模板库 |
| `/publish` | `frontend/src/views/template/PublishCenterView.vue` | 模型发布中心 |
| `/tasks` | `frontend/src/views/task/TaskOrgView.vue` | 监审任务与组织 |
| `/versions` | `frontend/src/views/task/DataVersionView.vue` | 数据版本管理 |
| `/bindings` | `frontend/src/views/task/BindingSettingView.vue` | 报送数据设置 |
| `/fetch-profiles` | `frontend/src/views/fetch/FetchProfileView.vue` | 取数方案路由 |
| `/compile` | `frontend/src/views/fill/DataCompileView.vue` | 数据编制与填报 |
| `/materials/:relUnitGid` | `frontend/src/views/fill/MaterialWorkspaceView.vue` | 资料工作台 |
| `/approvals` | `frontend/src/views/approval/ApprovalCenterView.vue` | 整表审核中心 |
| `/query-reports` | → 重定向 /compile |  |
| `/audit-logs` | `frontend/src/views/audit/AuditLogView.vue` | 操作审计与异步作业 |

## 文件明细

### frontend/src/App.vue

- 函数：`formatRoles`、`onSwitchVersion`、`onSwitchUser`
- 计算属性：`activeMenu`、`currentTaskTitle`、`currentRoleLabels`

### frontend/src/components/DynamicReportTable.vue

- 引用组件：`HeaderColumnNode ← ./HeaderColumnNode.vue`
- 函数：`canEditRow`、`cellKey`、`policyKey`、`setActiveCell`、`getCellPolicy`、`canEditCell`、`moveToAdjacentCell`、`pasteMatrix`、`issueCellDomId`、`focusCell`
- 计算属性：`fields`、`headerTree`、`leafFields`、`rowPositions`、`fieldPositions`、`itemMap`、`enumMap`、`cacheByColumn`、`policyCache`

### frontend/src/components/HeaderColumnNode.vue

- 函数：`leafLabel`、`isFixedCol`、`colWidth`、`activateCell`、`finishEdit`、`onTab`、`onPaste`、`onEditorKey`、`displayOf`、`fixedAttrVal`、`normalizeBool`、`enumOptionsOf`、`datePickerType`、`dateValueFormat`、`inputPlaceholder`、`cellIssue`、`cellTitle`、`cellClass`、`onUpdate`

### frontend/src/domains/template/api.ts

- 函数：`headers`、`reportError`、`list`、`types`、`createType`、`deleteType`、`create`、`remove`、`versions`、`version`、`newDraft`、`save`、`check`、`publish`、`overview`、`importT1`、`standardExcel`、`previewExcel`、`createExcel`、`sample`、`exportBundle`、`bundle`、`downloadJson`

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
- 函数：`selectHeaderSource`、`onPageSizesChange`、`addCustomPageSize`、`addFixedParam`、`onExcelImportPolicyChange`、`onToggleExportRowNo`、`onTogglePresetTable`、`addQueryParamMapping`、`addQueryResultMapping`
- 计算属性：`apiResources`、`pageSizeChoices`、`storageMappingPreview`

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

- 函数：`copy`、`loadedDraft`、`editDraft`、`saveResult`、`previewHeaders`、`isFixedField`、`normalizeBlockDefaults`、`computeDefaultReadonlyByPurpose`、`buildBlock`、`buildField`、`buildItem`

### frontend/src/domains/template/composables/useDesignerEnums.ts

- 函数：`useDesignerEnums`、`cleanEnumName`、`enumDisplayLabel`、`resolveCanonicalEnumCode`、`enumDictOf`、`enumAliasesOf`
- 计算属性：`primaryEnums`

### frontend/src/domains/template/composables/usePane.ts

- 函数：`usePane`、`markDirty`、`confirmRemoval`
- 计算属性：`currentBlock`、`dataFields`

### frontend/src/domains/template/composables/useTemplateDesigner.test.ts

- 函数：`freeze`

### frontend/src/domains/template/composables/useTemplateDesigner.ts

- 函数：`useTemplateDesigner`、`discard`、`update`、`markPending`、`loadVersion`、`onSwitchVersion`、`createAdjustmentDraft`、`confirmMappingIssuesBeforeSave`、`run`
- 计算属性：`editingVer`、`dirty`、`currentBlock`、`hasDraftVersion`、`dialogTitle`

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

### frontend/src/shared/http/download.ts

- 函数：`readHeader`、`sanitizeFilename`、`parseContentDispositionFilename`、`isJsonContentType`、`resolveBlobResponse`、`triggerBrowserDownload`、`downloadFile`

### frontend/src/shared/http/http.ts

- 函数：`registerAuthHeaderProvider`、`registerErrorNotifier`、`readRuntimeEnv`、`isDemoAuthFallbackAllowed`、`resolveAuthHeaderUser`、`isRecord`、`extractIssues`、`normalizeApiError`、`normalizeAxiosError`、`isApiEnvelope`、`notifyIfRegistered`、`unwrapResponse`、`httpRequest`、`httpGet`、`httpPost`、`httpPut`、`httpPatch`、`httpDelete`

### frontend/src/shared/report-grid/CellEditor.vue

- 函数：`toInputString`、`normalizeBool`、`datePickerType`、`dateValueFormat`、`inputPlaceholder`、`onDropdownVisibleChange`、`onDirectPatch`、`onCompositionStart`、`onCompositionEnd`、`onTextInput`、`isImeActive`、`onInputKeydown`、`onPaste`、`focus`
- 计算属性：`numberInputStyle`

### frontend/src/shared/report-grid/HeaderColumnNode.vue

- 引用组件：`CellEditor ← ./CellEditor.vue`
- 函数：`leafLabel`、`isFixedCol`、`colWidth`、`isReadonlyCell`、`activateCell`、`finishEdit`、`restoreTriggerFocus`、`onEditorNavigate`、`onEditorCancel`、`onTriggerKeydown`、`onPaste`、`onEditorPasteText`、`rawValueOf`、`fixedAttrVal`、`displayOf`、`enumOptionsOf`、`cellIssue`、`cellAriaLabel`、`cellTitle`、`cellClass`

### frontend/src/shared/report-grid/ReportGrid.vue

- 引用组件：`HeaderColumnNode ← ./HeaderColumnNode.vue`
- 函数：`canEditRow`、`stableRowKey`、`cellKey`、`policyCacheKey`、`getCellPolicy`、`canEditCell`、`setActiveCell`、`emitCellPatch`、`moveToAdjacentCell`、`pasteMatrix`、`onSelectionChange`、`issueCellDomId`、`findCellElement`、`focusCell`
- 计算属性：`tableRows`、`resolvedAriaLabel`、`fields`、`headerTree`、`leafFields`、`rowPositions`、`fieldPositions`、`itemMap`、`enumMap`、`cacheByColumn`、`policyCache`

### frontend/src/shared/report-grid/cellPolicy.ts

- 函数：`isFixedColumn`、`buildBlockItemMap`、`buildEnumLookupMap`、`parseDisplayScale`、`resolveCellPolicy`、`canEditCellByPolicy`、`getRowCellRawValue`、`resolveRowKey`、`formatCellDisplay`

### frontend/src/shared/report-grid/csvExport.ts

- 函数：`escapeCsvCell`、`buildCsvContent`、`createCsvBlob`、`exportRowsToCsv`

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

### frontend/src/shared/utils/confirmAction.ts

- 函数：`confirmAction`

### frontend/src/shared/utils/decimalFormat.ts

- 函数：`parseSignedInt`、`normalizeScale`、`stripLeadingZeros`、`isAllZeros`、`addOneToDigitString`、`roundHalfUp`、`groupThousands`、`formatDecimalString`

### frontend/src/shared/utils/labels.ts

- 函数：`nodeLabel`、`nodeTagType`、`roundStateLabel`、`roundStateTagType`、`actionTypeLabel`、`actionTypeTagType`、`reportBasisLabel`、`tableTypeLabel`、`storageModeLabel`、`versionStateLabel`、`versionStateTagType`、`severityLabel`、`severityTagType`、`dataTypeLabel`、`queryModeLabel`、`writeStrategyLabel`、`emptyPolicyLabel`、`auditObjectTypeLabel`、`jobTypeLabel`、`jobStateLabel`、`jobStateTagType`

### frontend/src/stores/auth.store.ts

- 函数：`readInitialUsername`、`loadMe`、`loadOrgTree`、`loadAuth`、`refreshOrgTree`、`setCurrentUsername`、`switchUser`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `loadMe` | GET | `/auth/me` | `MetaQueryController#me` |
| `loadOrgTree` | GET | `/orgs/tree` | `MetaQueryController#orgTree` |
| `refreshOrgTree` | GET | `/auth/me` | `MetaQueryController#me` |
| `refreshOrgTree` | GET | `/orgs/tree` | `MetaQueryController#orgTree` |

### frontend/src/stores/context.store.ts

- 函数：`readStorage`、`resolveDirtyLabel`、`setUnsaved`、`registerDirtyGuard`、`unregisterDirtyGuard`、`confirmLeaveIfDirty`、`setActiveTaskGid`、`setActiveDataVersionGid`、`loadTasks`、`loadDataVersions`
- 计算属性：`hasDirtyState`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `loadTasks` | GET | `/tasks` | `TaskController#listTasks` |
| `loadDataVersions` | GET | `/tasks/${activeTaskGid.value}/data-versions` | `TaskController#listDataVersions` |

### frontend/src/stores/meta.store.ts

- 函数：`loadEnums`、`refreshTemplateCount`、`loadBaseMeta`、`ensureDesignerMetaLoaded`、`resetDesignerMeta`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `loadEnums` | GET | `/meta/enums` | `MetaQueryController#listEnums` |
| `refreshTemplateCount` | GET | `/templates/count` | `TemplateCatalogController#count` |
| `ensureDesignerMetaLoaded` | GET | `/meta/system-fields` | `MetaQueryController#listSystemFields` |
| `ensureDesignerMetaLoaded` | GET | `/resources` | `MetaQueryController#listResources` |

### frontend/src/stores/session.ts

- 函数：`setUnsaved`、`confirmDiscardIfDirty`、`loadSession`、`loadDataVersions`、`refreshOrgTree`、`ensureDesignerMetaLoaded`、`refreshTemplateCount`、`switchUser`

### frontend/src/utils/aggregatePreview.ts

- 函数：`aggregatePreviewRows`

### frontend/src/utils/confirmAction.ts

- 函数：`confirmAction`

### frontend/src/utils/csvExportIntegrity.ts

- 函数：`describeCsvPageMismatch`、`isCsvPageConsistent`、`collectAllDetailRows`

### frontend/src/utils/fetchMapping.ts

- 函数：`readText`、`resolveContractFields`、`usedSourceFields`、`sourceFieldIssue`、`unmappedContractFields`、`buildSameNameMappings`、`repairSourceFieldsByName`、`removeInvalidMappings`、`collectMappingIssues`

### frontend/src/utils/headerTree.ts

- 函数：`splitHeaderPath`、`buildHeaderTree`、`collectLeafFields`、`parseClipboardMatrix`、`resolveCellPolicy`、`formatCellDisplay`、`exportRowsToCsv`

### frontend/src/utils/labels.ts

- 函数：`nodeLabel`、`roundStateLabel`、`roundStateTagType`、`actionTypeLabel`、`actionTypeTagType`、`reportBasisLabel`、`tableTypeLabel`、`storageModeLabel`、`versionStateLabel`、`severityLabel`、`severityTagType`、`dataTypeLabel`、`queryModeLabel`、`writeStrategyLabel`、`emptyPolicyLabel`、`auditObjectTypeLabel`、`jobTypeLabel`、`jobStateLabel`、`jobStateTagType`

### frontend/src/views/approval/ApprovalCenterView.vue

- 引用组件：`DynamicReportTable ← ../../components/DynamicReportTable.vue`
- 函数：`isPendingNode`、`nodeBadgeClass`、`resetFilters`、`clearSelection`、`loadList`、`onSelChange`、`quickPass`、`batchPass`、`openInlineReview`、`submitModalReview`、`openHistory`
- 计算属性：`pendingCount`、`completedCount`、`qualifiedCount`、`compNameOptions`、`hasExtraFilter`、`displayRows`、`tableMaxHeight`、`historyModalTitle`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `loadList` | GET | `/materials?${params.toString()}` | `WorkspaceQueryController#listMaterials` |
| `quickPass` | POST | `/materials/${row.relUnitGid}/review` | `ApprovalController#review` |
| `batchPass` | POST | `/materials/batch-review` | `ApprovalController#batchReview` |
| `openInlineReview` | GET | `/materials/${row.relUnitGid}/all-blocks` | `WorkspaceQueryController#getAllBlocks` |
| `submitModalReview` | POST | `/materials/${reviewData.value.relUnitGid}/review` | `ApprovalController#review` |
| `openHistory` | GET | `/materials/${row.relUnitGid}/approval-history` | `ApprovalController#approvalHistory` |

### frontend/src/views/audit/AuditLogView.vue

- 函数：`resetLogFilters`、`jobBadgeClass`、`loadLogs`、`loadJobs`、`openDiff`、`formatJson`、`exportLogs`
- 计算属性：`hasLogFilter`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `loadLogs` | GET | `/audit-logs` | `JobAndAuditController#listAuditLogs` |
| `loadJobs` | GET | `/jobs` | `JobAndAuditController#listJobs` |

### frontend/src/views/fetch/FetchProfileView.vue

- 函数：`blockOptionLabel`、`loadAll`、`openEditor`、`addRouteRow`、`onPickBlock`、`ruleOptionsFor`、`ruleInterfaceLabel`、`ruleInvalid`、`saveProfile`、`removeProfile`
- 计算属性：`filteredProfiles`、`routableBlocks`、`emptyCandidateTip`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `loadAll` | GET | `/fetch-profiles` | `FetchProfileController#listProfiles` |
| `loadAll` | GET | `/fetch-profiles/template-blocks` | `FetchProfileController#listTemplateBlockCandidates` |
| `openEditor` | GET | `/fetch-profiles/${row.profileGid}` | `FetchProfileController#getProfile` |
| `saveProfile` | PUT | `/fetch-profiles/${editingGid.value}` | `FetchProfileController#updateProfile` |
| `saveProfile` | POST | `/fetch-profiles` | `FetchProfileController#createProfile` |
| `removeProfile` | DELETE | `/fetch-profiles/${row.profileGid}` | `FetchProfileController#deleteProfile` |

### frontend/src/views/fill/DataCompileView.vue

- 引用组件：`DynamicReportTable ← ../../components/DynamicReportTable.vue`
- 函数：`filterOrgNode`、`resetFilters`、`clearSelection`、`loadMaterials`、`periodCompletenessSummary`、`periodCompletenessHint`、`onSelectOrg`、`onSelectionChange`、`exportMerged`、`openWorkspace`、`freezeSingle`、`unfreezeSingle`、`reopenCompletedSingle`、`openBatchSubmit`、`confirmBatchSubmit`、`openBatchFetch`、`confirmBatchFetch`、`openGroupPreview`、`nodeBadgeClass`
- 计算属性：`activeVersionName`、`manageableTree`、`selectedOrgName`、`isDelegated`、`catalogOptions`、`editingCount`、`inAuditCount`、`completedCount`、`alertCount`、`hasFilter`、`filteredItems`、`fillableItems`、`tableMaxHeight`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `loadMaterials` | GET | `/materials?${params.toString()}` | `WorkspaceQueryController#listMaterials` |
| `exportMerged` | POST | `/materials/export-merged` | `ExcelController#exportMerged` |
| `freezeSingle` | POST | `/materials/${row.relUnitGid}/freeze` | `MaterialFillController#freeze` |
| `unfreezeSingle` | POST | `/materials/${row.relUnitGid}/unfreeze` | `MaterialFillController#unfreeze` |
| `reopenCompletedSingle` | POST | `/materials/${row.relUnitGid}/reopen` | `ApprovalController#reopen` |
| `confirmBatchSubmit` | POST | `/materials/batch-submit` | `ApprovalController#batchSubmit` |
| `confirmBatchFetch` | POST | `/materials/batch-fetch` | `FetchExecutionController#batchFetch` |
| `openGroupPreview` | GET | `/materials/${target.relUnitGid}/all-blocks` | `WorkspaceQueryController#getAllBlocks` |

### frontend/src/views/fill/MaterialWorkspaceView.vue

- 引用组件：`DynamicReportTable ← ../../components/DynamicReportTable.vue`、`QueryMaterialPanel ← ./QueryMaterialPanel.vue`
- 函数：`nodeBadgeClass`、`runAction`、`onBulkPaste`、`formatTime`、`rowProxyFillBlocked`、`canModifySourceRows`、`enumOptions`、`clearDetailFilters`、`resetDetailFilters`、`filterDetailRows`、`isBlockingIssue`、`loadDetail`、`isCurrent`、`retryDetail`、`fetchDetail`、`onDetailPageChange`、`onDetailPageSizeChange`、`onWorkspaceOrgSingleChange`、`onWorkspaceOrgMultiChange`、`queryMultiOrgData`、`multiOrgParams`、`loadMultiOrgData`、`clearMultiOrgDirtyTracking`、`fetchMergedPage`、`onSelectBlockChange`、`onPeriodChange`、`onCellChange`、`addDetailRow`、`onDeleteDetailRow`、`onTableSelectionChange`、`batchDeleteSelectedRows`、`persistCurrentBlock`、`saveAndReload`、`saveCurrentBlock`、`runCalc`、`runValidate`、`orgScopeLabel`、`openSourcePreview`、`loadSourcePreviewPage`、`jumpToIssue`、`matchesRow`、`toggleNoBusiness`、`toggleFreeze`、`reopenCompletedMaterial`、`reviewCopiedAgg`、`doSubmit`、`doWithdraw`、`openFetchDialog`、`runFetchPreview`、`commitFetch`、`invalidateAggPreview`、`openAggDialog`、`onAggModeChange`、`toggleAggComp`、`runAggPreview`、`runAggExecute`、`exportExcel`、`exportCsv`、`defaultDetailImportMode`、`openImportDialog`、`resetImportDialog`、`onFileSelect`、`commitImport`、`openHistory`、`goBack`、`handleBeforeUnload`、`handleSaveShortcut`
- 计算属性：`relUnitGid`、`workspaceBusy`、`activeFilterCount`、`workspaceTableMaxHeight`、`multiOrgReadOnly`、`siblingCompIds`、`activeBlock`、`isDrilldownMode`、`isQueryBlock`、`allowMultiOrg`、`proxyFillForbidden`、`selfCompId`、`proxyFillBlocked`、`selectedRowsBlocked`、`proxyFillBlockedUnitNames`、`noBusinessDeclared`、`canEdit`、`canModifyRows`、`isPureQueryMaterial`、`canShowSave`、`canShowCalc`、`canShowValidate`、`canShowFetch`、`canShowAggregate`、`canShowMaterialExport`、`canShowBlockExport`、`hasDynamicHeaderExport`、`csvExportLabel`、`allowManualAdd`、`excelImportPolicy`、`canShowBlockImport`、`canImportInCurrentView`、`blockExcelExportLabel`、`blockExcelImportLabel`、`canShowBlankTemplate`、`canShowNoBusiness`、`canShowFreeze`、`canShowSubmit`、`canShowWithdraw`、`isDetailSelectable`、`canShowBatchDelete`、`activeFixedParams`、`currentBlockState`、`queryableFields`、`filteredRows`、`pagedRows`、`valBlockingCount`、`activeBlockIssueMap`、`activeLockedFetchRoute`、`activeFetchPlan`、`fetchRuleLabel`、`fetchRuleInterfaceLabel`、`fetchRuleMissing`、`aggPreviewRows`、`importPreviewSummary`、`clearedFieldNames`、`ignoredFieldNames`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `fetchDetail` | GET | `/materials/${gid}` | `WorkspaceQueryController#getMaterial` |
| `fetchDetail` | GET | `/materials/${gid}` | `WorkspaceQueryController#getMaterial` |
| `fetchMergedPage` | GET | `/materials/${relUnitGid.value}/multi-org-data` | `WorkspaceQueryController#getMultiOrgData` |
| `persistCurrentBlock` | PATCH | `/materials/${relUnitGid.value}/blocks/${activeBlockKey.value}/multi-org-save` | `MaterialFillController#saveMultiOrgBlock` |
| `persistCurrentBlock` | PATCH | `/materials/${relUnitGid.value}/blocks/${activeBlockKey.value}` | `MaterialFillController#saveBlock` |
| `runCalc` | POST | `/materials/${relUnitGid.value}/calculate` | `CalcController#calculate` |
| `runValidate` | POST | `/materials/${relUnitGid.value}/validate` | `CalcController#validate` |
| `loadSourcePreviewPage` | POST | `/materials/${relUnitGid.value}/validate/source-preview` | `CalcController#previewValidationSource` |
| `matchesRow` | GET | `/materials/${gid}` | `WorkspaceQueryController#getMaterial` |
| `toggleNoBusiness` | POST | `/materials/${relUnitGid.value}/business-state` | `MaterialFillController#setBusinessState` |
| `toggleFreeze` | POST | `/materials/${relUnitGid.value}/${freeze ? 'freeze' : 'unfreeze'}` | `MaterialFillController#freeze` |
| `toggleFreeze` | POST | `/materials/${relUnitGid.value}/${freeze ? 'freeze' : 'unfreeze'}` | `MaterialFillController#unfreeze` |
| `reopenCompletedMaterial` | POST | `/materials/${relUnitGid.value}/reopen` | `ApprovalController#reopen` |
| `reviewCopiedAgg` | POST | `/materials/${relUnitGid.value}/review-copied-aggregation` | `MaterialFillController#reviewCopiedAggregation` |
| `doSubmit` | POST | `/materials/${relUnitGid.value}/submit` | `ApprovalController#submit` |
| `doWithdraw` | POST | `/materials/${relUnitGid.value}/withdraw` | `ApprovalController#withdraw` |
| `runFetchPreview` | POST | `/materials/${relUnitGid.value}/fetch/preview` | `FetchExecutionController#previewFetch` |
| `commitFetch` | POST | `/executions/${fetchPreview.value.execGid}/commit` | `FetchExecutionController#commitFetch` |
| `openAggDialog` | GET | `/materials/${relUnitGid.value}/aggregate/candidates` | `AggregateController#listAggregateCandidates` |
| `runAggPreview` | POST | `/materials/${relUnitGid.value}/aggregate/preview` | `AggregateController#previewAggregate` |
| `runAggExecute` | POST | `/materials/${relUnitGid.value}/aggregate/execute` | `AggregateController#executeAggregate` |
| `exportExcel` | POST | `/materials/${relUnitGid.value}/export` | `ExcelController#exportExcel` |
| `exportCsv` | GET | `/materials/${relUnitGid.value}/multi-org-data` | `WorkspaceQueryController#getMultiOrgData` |
| `exportCsv` | GET | `/materials/${snapshot.relUnitGid}` | `WorkspaceQueryController#getMaterial` |
| `onFileSelect` | POST | `/materials/${relUnitGid.value}/import/preview?${qs.toString()}` | `ExcelController#previewImport` |
| `commitImport` | POST | `/import-executions/${importPreview.value.execGid}/commit` | `ExcelController#commitImport` |
| `openHistory` | GET | `/materials/${relUnitGid.value}/approval-history` | `ApprovalController#approvalHistory` |

### frontend/src/views/fill/QueryMaterialPanel.vue

- 引用组件：`DynamicReportTable ← ../../components/DynamicReportTable.vue`
- 函数：`enumOptions`、`modePlaceholder`、`initFromDetail`、`queryRequest`、`executeQuery`、`resetFilters`、`onSwitchBlock`、`onSingleOrgChange`、`onMultiOrgChange`、`exportExcel`、`exportCsv`
- 计算属性：`queryBlocks`、`activeBlock`、`allowMultiOrg`、`multiOrgMode`、`queryableFields`、`exportAllFlag`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `exportExcel` | POST | `/materials/${props.detail.relUnitGid}/query/export` | `ExcelController#exportQueryExcel` |
| `exportCsv` | POST | `/materials/${props.detail.relUnitGid}/query/export-csv` | `WorkspaceQueryController#exportQueryCsv` |

### frontend/src/views/task/BindingSettingView.vue

- 函数：`resetFilters`、`isQueryTemplateObj`、`isQueryVersionGid`、`templateTypeLabel`、`focusNewMatCode`、`resetNewMatValidation`、`loadData`、`onNewTemplateChange`、`openNewMaterial`、`submitNewMaterial`、`openBind`、`submitInitialBind`、`toggleValidation`、`toggleProxyFill`、`toggleIsComAnn`、`openRebind`、`runPreview`、`confirmAdopt`、`openScopeEdit`、`saveScopeEdit`
- 计算属性：`publishedTemplates`、`boundCount`、`unboundCount`、`upgradableCount`、`queryOnlyCount`、`hasFilter`、`filteredBindings`、`bindFormIsQuery`、`newMatIsQuery`、`rebindCandidateTemplates`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `loadData` | GET | `/tasks/${session.activeTaskGid}/bindings` | `TaskController#listBindings` |
| `loadData` | GET | `/templates` | `TemplateCatalogController#list` |
| `loadData` | GET | `/tasks/${session.activeTaskGid}/scopes` | `TaskController#listScopes` |
| `submitNewMaterial` | POST | `/tasks/${session.activeTaskGid}/materials` | `TaskController#registerMaterial` |
| `submitInitialBind` | POST | `/tasks/${session.activeTaskGid}/bindings` | `TaskController#createBinding` |
| `toggleValidation` | PATCH | `/bindings/${row.bindingGid}` | `TaskController#updateBinding` |
| `toggleProxyFill` | PATCH | `/bindings/${row.bindingGid}` | `TaskController#updateBinding` |
| `toggleIsComAnn` | PATCH | `/bindings/${row.bindingGid}` | `TaskController#updateBinding` |
| `runPreview` | POST | `/bindings/${currentRow.value.bindingGid}/preview` | `TaskController#previewRebind` |
| `confirmAdopt` | POST | `/bindings/${currentRow.value.bindingGid}/adopt` | `TaskController#adoptRebind` |
| `saveScopeEdit` | PATCH | `/bindings/${currentRow.value.bindingGid}` | `TaskController#updateBinding` |

### frontend/src/views/task/DataVersionView.vue

- 函数：`resetFilters`、`focusCalVersionInput`、`resetCopyValidation`、`openCopy`、`loadList`、`bindFetchProfile`、`setFreeze`、`doCopy`
- 计算属性：`activeVersionCount`、`frozenVersionCount`、`totalInstanceCount`、`hasFilter`、`filteredVersions`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `loadList` | GET | `/fetch-profiles` | `FetchProfileController#listProfiles` |
| `bindFetchProfile` | PATCH | `/data-versions/${row.dataVersionGid}/fetch-profile` | `TaskController#bindFetchProfile` |
| `setFreeze` | POST | `/data-versions/${row.dataVersionGid}/${freeze ? 'freeze' : 'unfreeze'}` | `TaskController#freezeVersion` |
| `setFreeze` | POST | `/data-versions/${row.dataVersionGid}/${freeze ? 'freeze' : 'unfreeze'}` | `TaskController#unfreezeVersion` |
| `doCopy` | POST | `/tasks/${session.activeTaskGid}/data-versions/copy` | `TaskController#copyDataVersion` |

### frontend/src/views/task/TaskOrgView.vue

- 函数：`resetScopeFilter`、`filterOrgNode`、`loadAll`、`confirmLockToggle`、`toggleScope`
- 计算属性：`activeTask`、`publishedScopeCount`、`unpublishedScopeCount`、`lockedScopeCount`、`hasScopeFilter`、`filteredScopes`

| 所在函数 | HTTP | 请求路径 | 后端处理方法 |
|---|---|---|---|
| `loadAll` | GET | `/tasks/${session.activeTaskGid}/scopes` | `TaskController#listScopes` |
| `toggleScope` | PATCH | `/tasks/${session.activeTaskGid}/scopes/${row.sourceCompId}` | `TaskController#updateScope` |

