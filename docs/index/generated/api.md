<!-- 自动生成，请勿手改。重新生成：python3 tools/index/gen_index.py -->

# API 端点清单

共 89 个端点。统一前缀 `/api/v1`，前端 axios baseURL 已包含该前缀。

「下游调用」为处理方法体内对 *Service / *Adapter 等组件的调用；「前端调用方」格式为 `文件#所在函数`。

## AggregateController

文件：`backend/src/main/java/com/pipeline/report/module/aggregate/web/AggregateController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| GET | `/api/v1/materials/{relUnitGid}/aggregate/candidates` | `AggregateController#listAggregateCandidates` | `aggregationService.listAggregationCandidates` | `frontend/src/views/fill/MaterialWorkspaceView.vue#openAggDialog` |
| POST | `/api/v1/materials/{relUnitGid}/aggregate/execute` | `AggregateController#executeAggregate` | `aggregationService.executeAggregate` | `frontend/src/views/fill/MaterialWorkspaceView.vue#runAggExecute` |
| POST | `/api/v1/materials/{relUnitGid}/aggregate/preview` | `AggregateController#previewAggregate` | `aggregationService.previewAggregate` | `frontend/src/views/fill/MaterialWorkspaceView.vue#runAggPreview` |

## ApprovalController

文件：`backend/src/main/java/com/pipeline/report/module/approval/web/ApprovalController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| POST | `/api/v1/materials/batch-review` | `ApprovalController#batchReview` | — | `frontend/src/views/approval/ApprovalCenterView.vue#batchPass` |
| POST | `/api/v1/materials/batch-submit` | `ApprovalController#batchSubmit` | — | `frontend/src/views/fill/DataCompileView.vue#confirmBatchSubmit` |
| GET | `/api/v1/materials/{relUnitGid}/approval-history` | `ApprovalController#approvalHistory` | — | `frontend/src/views/approval/ApprovalCenterView.vue#openHistory`<br>`frontend/src/views/fill/MaterialWorkspaceView.vue#openHistory` |
| POST | `/api/v1/materials/{relUnitGid}/reopen` | `ApprovalController#reopen` | — | `frontend/src/views/fill/DataCompileView.vue#reopenCompletedSingle`<br>`frontend/src/views/fill/MaterialWorkspaceView.vue#reopenCompletedMaterial` |
| POST | `/api/v1/materials/{relUnitGid}/review` | `ApprovalController#review` | — | `frontend/src/views/approval/ApprovalCenterView.vue#quickPass`<br>`frontend/src/views/approval/ApprovalCenterView.vue#submitModalReview` |
| POST | `/api/v1/materials/{relUnitGid}/submit` | `ApprovalController#submit` | — | `frontend/src/views/fill/MaterialWorkspaceView.vue#doSubmit` |
| POST | `/api/v1/materials/{relUnitGid}/withdraw` | `ApprovalController#withdraw` | — | `frontend/src/views/fill/MaterialWorkspaceView.vue#doWithdraw` |

## CalcController

文件：`backend/src/main/java/com/pipeline/report/module/calc/web/CalcController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| POST | `/api/v1/materials/{relUnitGid}/calculate` | `CalcController#calculate` | `calculationService.executeCalculate` | `frontend/src/views/fill/MaterialWorkspaceView.vue#runCalc` |
| POST | `/api/v1/materials/{relUnitGid}/validate` | `CalcController#validate` | `validationService.executeValidate` | `frontend/src/views/fill/MaterialWorkspaceView.vue#runValidate` |
| POST | `/api/v1/materials/{relUnitGid}/validate/source-preview` | `CalcController#previewValidationSource` | `previewService.previewValidationSource` | `frontend/src/views/fill/MaterialWorkspaceView.vue#loadSourcePreviewPage` |

## EntityCatalogController

文件：`backend/src/main/java/com/pipeline/report/module/template/web/EntityCatalogController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| GET | `/api/v1/entity-catalogs/sync-status` | `EntityCatalogController#syncStatus` | `syncService.lastSyncResult` | — |

## ExcelController

文件：`backend/src/main/java/com/pipeline/report/module/excel/ExcelController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| POST | `/api/v1/import-executions/{execGid}/commit` | `ExcelController#commitImport` | `excelService.commitImport` | `frontend/src/views/fill/MaterialWorkspaceView.vue#commitImport` |
| POST | `/api/v1/materials/export-merged` | `ExcelController#exportMerged` | `excelService.exportMergedPresentation` | `frontend/src/views/fill/DataCompileView.vue#exportMerged` |
| POST | `/api/v1/materials/{relUnitGid}/export` | `ExcelController#exportExcel` | `excelService.exportMaterial` | `frontend/src/views/fill/MaterialWorkspaceView.vue#exportExcel` |
| POST | `/api/v1/materials/{relUnitGid}/import/preview` | `ExcelController#previewImport` | `excelService.previewImport` | `frontend/src/views/fill/MaterialWorkspaceView.vue#onFileSelect` |
| POST | `/api/v1/materials/{relUnitGid}/query/export` | `ExcelController#exportQueryExcel` | `excelService.exportQueryReport` | `frontend/src/views/fill/QueryMaterialPanel.vue#exportExcel` |

## FetchExecutionController

文件：`backend/src/main/java/com/pipeline/report/module/fetch/web/FetchExecutionController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| POST | `/api/v1/executions/{execGid}/commit` | `FetchExecutionController#commitFetch` | `fetchService.commitFetch` | `frontend/src/views/fill/MaterialWorkspaceView.vue#commitFetch` |
| POST | `/api/v1/materials/batch-fetch` | `FetchExecutionController#batchFetch` | `fetchService.commitFetch`<br>`fetchService.previewFetch` | `frontend/src/views/fill/DataCompileView.vue#confirmBatchFetch` |
| POST | `/api/v1/materials/{relUnitGid}/fetch/preview` | `FetchExecutionController#previewFetch` | `fetchService.commitFetch`<br>`fetchService.previewFetch` | `frontend/src/views/fill/MaterialWorkspaceView.vue#runFetchPreview` |

## FetchProfileController

文件：`backend/src/main/java/com/pipeline/report/module/fetch/FetchProfileController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| GET | `/api/v1/fetch-profiles` | `FetchProfileController#listProfiles` | `fetchProfileService.listProfiles` | `frontend/src/views/fetch/FetchProfileView.vue#loadAll`<br>`frontend/src/views/task/DataVersionView.vue#loadList` |
| POST | `/api/v1/fetch-profiles` | `FetchProfileController#createProfile` | `fetchProfileService.createProfile` | `frontend/src/views/fetch/FetchProfileView.vue#saveProfile` |
| GET | `/api/v1/fetch-profiles/template-blocks` | `FetchProfileController#listTemplateBlockCandidates` | `fetchProfileService.listTemplateBlockCandidates` | `frontend/src/views/fetch/FetchProfileView.vue#loadAll` |
| DELETE | `/api/v1/fetch-profiles/{profileGid}` | `FetchProfileController#deleteProfile` | `fetchProfileService.deleteProfile` | `frontend/src/views/fetch/FetchProfileView.vue#removeProfile` |
| GET | `/api/v1/fetch-profiles/{profileGid}` | `FetchProfileController#getProfile` | `fetchProfileService.getProfileDetail` | `frontend/src/views/fetch/FetchProfileView.vue#openEditor` |
| PUT | `/api/v1/fetch-profiles/{profileGid}` | `FetchProfileController#updateProfile` | `fetchProfileService.updateProfile` | `frontend/src/views/fetch/FetchProfileView.vue#saveProfile` |

## JobAndAuditController

文件：`backend/src/main/java/com/pipeline/report/module/job/JobAndAuditController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| GET | `/api/v1/audit-logs` | `JobAndAuditController#listAuditLogs` | `auditLogService.queryLogs`<br>`authAdapter.requireMenu` | `frontend/src/views/audit/AuditLogView.vue#loadLogs` |
| GET | `/api/v1/jobs` | `JobAndAuditController#listJobs` | `asyncJobService.listJobs` | `frontend/src/views/audit/AuditLogView.vue#loadJobs` |
| GET | `/api/v1/jobs/{jobGid}` | `JobAndAuditController#getJob` | `asyncJobService.getJob` | — |

## MaterialFillController

文件：`backend/src/main/java/com/pipeline/report/module/fill/web/MaterialFillController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| PATCH | `/api/v1/materials/{relUnitGid}/blocks/{blockKey}` | `MaterialFillController#saveBlock` | — | `frontend/src/views/fill/MaterialWorkspaceView.vue#persistCurrentBlock` |
| PATCH | `/api/v1/materials/{relUnitGid}/blocks/{blockKey}/multi-org-save` | `MaterialFillController#saveMultiOrgBlock` | — | `frontend/src/views/fill/MaterialWorkspaceView.vue#persistCurrentBlock` |
| POST | `/api/v1/materials/{relUnitGid}/business-state` | `MaterialFillController#setBusinessState` | — | `frontend/src/views/fill/MaterialWorkspaceView.vue#toggleNoBusiness` |
| POST | `/api/v1/materials/{relUnitGid}/freeze` | `MaterialFillController#freeze` | — | `frontend/src/views/fill/DataCompileView.vue#freezeSingle`<br>`frontend/src/views/fill/MaterialWorkspaceView.vue#toggleFreeze` |
| POST | `/api/v1/materials/{relUnitGid}/review-copied-aggregation` | `MaterialFillController#reviewCopiedAggregation` | — | `frontend/src/views/fill/MaterialWorkspaceView.vue#reviewCopiedAgg` |
| POST | `/api/v1/materials/{relUnitGid}/unfreeze` | `MaterialFillController#unfreeze` | — | `frontend/src/views/fill/DataCompileView.vue#unfreezeSingle`<br>`frontend/src/views/fill/MaterialWorkspaceView.vue#toggleFreeze` |

## MetaQueryController

文件：`backend/src/main/java/com/pipeline/report/module/query/web/MetaQueryController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| GET | `/api/v1/auth/me` | `MetaQueryController#me` | `authAdapter.listAllUsers`<br>`orgAdapter.getOrg`<br>`orgAdapter.listSelfAndDescendants` | `frontend/src/stores/session.ts#loadSession`<br>`frontend/src/stores/session.ts#refreshOrgTree` |
| GET | `/api/v1/meta/enums` | `MetaQueryController#listEnums` | — | `frontend/src/stores/session.ts#loadSession` |
| GET | `/api/v1/meta/system-fields` | `MetaQueryController#listSystemFields` | — | `frontend/src/stores/session.ts#ensureDesignerMetaLoaded` |
| GET | `/api/v1/orgs/manageable` | `MetaQueryController#manageableOrgs` | `orgAdapter.listSelfAndDescendants` | — |
| GET | `/api/v1/orgs/tree` | `MetaQueryController#orgTree` | `orgAdapter.listAllActiveOrgs` | `frontend/src/stores/session.ts#loadSession`<br>`frontend/src/stores/session.ts#refreshOrgTree` |
| GET | `/api/v1/resources` | `MetaQueryController#listResources` | — | `frontend/src/stores/session.ts#ensureDesignerMetaLoaded` |

## OpsTemplateRebuildController

文件：`backend/src/main/java/com/pipeline/report/module/ops/web/OpsTemplateRebuildController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| POST | `/api/v1/templates/rebuild-entity-templates` | `OpsTemplateRebuildController#rebuildEntityTemplates` | `rebuildService.dryRun`<br>`rebuildService.execute` | — |

## QueryReportController

文件：`backend/src/main/java/com/pipeline/report/module/query/web/QueryReportController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| POST | `/api/v1/query-reports/execute-template` | `QueryReportController#executeQueryTemplate` | `queryReportService.executeTemplateQuery` | — |
| POST | `/api/v1/query-reports/search` | `QueryReportController#searchQueryReport` | `authAdapter.requireMenu`<br>`fetchAdapter.fetchPage` | — |

## TaskController

文件：`backend/src/main/java/com/pipeline/report/module/task/TaskController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| PATCH | `/api/v1/bindings/{bindingGid}` | `TaskController#updateBinding` | `taskBindingService.updateBindingConfig` | `frontend/src/views/task/BindingSettingView.vue#saveScopeEdit`<br>`frontend/src/views/task/BindingSettingView.vue#toggleIsComAnn`<br>`frontend/src/views/task/BindingSettingView.vue#toggleProxyFill`<br>`frontend/src/views/task/BindingSettingView.vue#toggleValidation` |
| POST | `/api/v1/bindings/{bindingGid}/adopt` | `TaskController#adoptRebind` | `taskBindingService.adoptMigration` | `frontend/src/views/task/BindingSettingView.vue#confirmAdopt` |
| PATCH | `/api/v1/bindings/{bindingGid}/display-order` | `TaskController#updateDisplayOrder` | `taskBindingService.updateDisplayOrder` | — |
| POST | `/api/v1/bindings/{bindingGid}/preview` | `TaskController#previewRebind` | `taskBindingService.previewRebind` | `frontend/src/views/task/BindingSettingView.vue#runPreview` |
| PATCH | `/api/v1/data-versions/{dataVersionGid}/fetch-profile` | `TaskController#bindFetchProfile` | `taskAndVersionService.bindFetchProfile` | `frontend/src/views/task/DataVersionView.vue#bindFetchProfile` |
| POST | `/api/v1/data-versions/{dataVersionGid}/freeze` | `TaskController#freezeVersion` | `taskAndVersionService.setVersionFreeze` | `frontend/src/views/task/DataVersionView.vue#setFreeze` |
| POST | `/api/v1/data-versions/{dataVersionGid}/unfreeze` | `TaskController#unfreezeVersion` | `taskAndVersionService.setVersionFreeze` | `frontend/src/views/task/DataVersionView.vue#setFreeze` |
| GET | `/api/v1/tasks` | `TaskController#listTasks` | `taskAndVersionService.listTasks` | `frontend/src/stores/session.ts#loadSession` |
| GET | `/api/v1/tasks/{taskGid}/bindings` | `TaskController#listBindings` | `taskBindingService.listTaskBindings` | `frontend/src/views/task/BindingSettingView.vue#loadData` |
| POST | `/api/v1/tasks/{taskGid}/bindings` | `TaskController#createBinding` | `taskBindingService.createInitialBinding` | `frontend/src/views/task/BindingSettingView.vue#submitInitialBind` |
| GET | `/api/v1/tasks/{taskGid}/data-versions` | `TaskController#listDataVersions` | `taskAndVersionService.listDataVersions` | `frontend/src/stores/session.ts#loadDataVersions` |
| POST | `/api/v1/tasks/{taskGid}/data-versions/copy` | `TaskController#copyDataVersion` | `taskAndVersionService.copyDataVersion` | `frontend/src/views/task/DataVersionView.vue#doCopy` |
| POST | `/api/v1/tasks/{taskGid}/materials` | `TaskController#registerMaterial` | `taskBindingService.registerNewMaterial` | `frontend/src/views/task/BindingSettingView.vue#submitNewMaterial` |
| GET | `/api/v1/tasks/{taskGid}/scopes` | `TaskController#listScopes` | `taskAndVersionService.listTaskScopes` | `frontend/src/views/task/BindingSettingView.vue#loadData`<br>`frontend/src/views/task/TaskOrgView.vue#loadAll` |
| PATCH | `/api/v1/tasks/{taskGid}/scopes/{compId}` | `TaskController#updateScope` | `taskAndVersionService.updateTaskScope` | `frontend/src/views/task/TaskOrgView.vue#toggleScope` |

## TemplateCatalogController

文件：`backend/src/main/java/com/pipeline/report/module/template/web/TemplateCatalogController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| GET | `/api/v1/templates` | `TemplateCatalogController#list` | `catalogService.listTemplates` | `frontend/src/views/task/BindingSettingView.vue#loadData`<br>`frontend/src/views/template/TemplateCenterView.vue#loadTemplates`<br>`frontend/src/views/template/TemplateDesignerDialog.vue#loadVersion` |
| POST | `/api/v1/templates` | `TemplateCatalogController#create` | `catalogService.createTemplate` | `frontend/src/views/template/TemplateCenterView.vue#submitCreate` |
| GET | `/api/v1/templates/count` | `TemplateCatalogController#count` | `catalogService.countTemplates` | `frontend/src/stores/session.ts#loadSession`<br>`frontend/src/stores/session.ts#refreshTemplateCount` |
| GET | `/api/v1/templates/publish-overview` | `TemplateCatalogController#publishOverview` | `catalogService.getPublishOverview` | `frontend/src/views/template/PublishCenterView.vue#loadOverview` |
| GET | `/api/v1/templates/types` | `TemplateCatalogController#listTypes` | `catalogService.listCustomTypes` | `frontend/src/views/template/TemplateCenterView.vue#loadReportTypes` |
| POST | `/api/v1/templates/types` | `TemplateCatalogController#createType` | `catalogService.createCustomType` | `frontend/src/views/template/TemplateCenterView.vue#addReportType` |
| DELETE | `/api/v1/templates/types/{typeGid}` | `TemplateCatalogController#deleteType` | `catalogService.deleteCustomType` | `frontend/src/views/template/TemplateCenterView.vue#delReportType` |
| DELETE | `/api/v1/templates/{tmplGid:\\d+}` | `TemplateCatalogController#deleteTemplate` | `catalogService.deleteTemplate` | `frontend/src/views/template/TemplateCenterView.vue#deleteTemplate` |

## TemplateImportController

文件：`backend/src/main/java/com/pipeline/report/module/template/web/TemplateImportController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| POST | `/api/v1/templates/config-bundle/export` | `TemplateImportController#exportConfigBundle` | `bundleService.exportConfigBundle` | `frontend/src/views/template/TemplateCenterView.vue#onExportBundle` |
| POST | `/api/v1/templates/config-bundle/import` | `TemplateImportController#importConfigBundle` | `bundleService.applyBundle` | `frontend/src/views/template/TemplateCenterView.vue#confirmImportBundle` |
| POST | `/api/v1/templates/config-bundle/preview` | `TemplateImportController#previewConfigBundle` | `bundleService.previewBundle` | `frontend/src/views/template/TemplateCenterView.vue#onBundleFileSelect` |
| GET | `/api/v1/templates/config-bundle/sample` | `TemplateImportController#getSampleConfigBundle` | `bundleService.getSampleConfigBundle` | `frontend/src/views/template/TemplateCenterView.vue#downloadSampleBundle` |
| POST | `/api/v1/templates/import-excel/create` | `TemplateImportController#createFromExcelPreview` | `excelImportService.createTemplatesFromPreview` | `frontend/src/views/template/TemplateCenterView.vue#confirmCreateFromExcel` |
| POST | `/api/v1/templates/import-excel/preview` | `TemplateImportController#previewImportExcel` | `excelImportService.previewExcel` | `frontend/src/views/template/TemplateCenterView.vue#onExcelFileSelect` |
| GET | `/api/v1/templates/import-excel/standard-template` | `TemplateImportController#downloadStandardImportTemplate` | `excelImportService.generateStandardTemplateWorkbook` | `frontend/src/views/template/TemplateCenterView.vue#downloadStandardExcelTemplate` |
| POST | `/api/v1/templates/import-t1` | `TemplateImportController#importT1` | `excelImportService.importT1Templates` | `frontend/src/views/template/TemplateCenterView.vue#onImportT1` |

## TemplateVersionController

文件：`backend/src/main/java/com/pipeline/report/module/template/web/TemplateVersionController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| GET | `/api/v1/templates/versions/{tmplVersionGid}` | `TemplateVersionController#versionDetail` | `draftService.getVersionDetail` | `frontend/src/views/template/TemplateDesignerDialog.vue#ensureExternalTmplLoaded`<br>`frontend/src/views/template/TemplateDesignerDialog.vue#loadVersion` |
| POST | `/api/v1/templates/versions/{tmplVersionGid}/check` | `TemplateVersionController#check` | `draftService.checkDraft` | `frontend/src/views/template/TemplateDesignerDialog.vue#checkDraft`<br>`frontend/src/views/template/TemplateDesignerDialog.vue#publishDraft` |
| PUT | `/api/v1/templates/versions/{tmplVersionGid}/draft` | `TemplateVersionController#saveDraft` | `draftService.saveDraft` | `frontend/src/views/template/TemplateDesignerDialog.vue#saveDraft` |
| POST | `/api/v1/templates/versions/{tmplVersionGid}/publish` | `TemplateVersionController#publish` | `publishService.publishDraft` | `frontend/src/views/template/PublishCenterView.vue#confirmPublish`<br>`frontend/src/views/template/TemplateDesignerDialog.vue#publishDraft` |
| POST | `/api/v1/templates/{tmplGid}/new-draft` | `TemplateVersionController#newDraft` | `draftService.createDraftFromPublished` | `frontend/src/views/template/TemplateCenterView.vue#createNewDraft`<br>`frontend/src/views/template/TemplateDesignerDialog.vue#createAdjustmentDraft` |
| GET | `/api/v1/templates/{tmplGid}/versions` | `TemplateVersionController#versions` | `draftService.listVersions` | `frontend/src/views/template/TemplateCenterView.vue#openVersions`<br>`frontend/src/views/template/TemplateDesignerDialog.vue#loadVersion`<br>`frontend/src/views/template/TemplateDesignerDialog.vue#publishDraft` |

## WorkspaceQueryController

文件：`backend/src/main/java/com/pipeline/report/module/query/web/WorkspaceQueryController.java`

| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |
|---|---|---|---|---|
| GET | `/api/v1/materials` | `WorkspaceQueryController#listMaterials` | `workspaceQueryService.listMaterials` | `frontend/src/views/approval/ApprovalCenterView.vue#loadList`<br>`frontend/src/views/fill/DataCompileView.vue#loadMaterials` |
| GET | `/api/v1/materials/{relUnitGid}` | `WorkspaceQueryController#getMaterial` | `workspaceQueryService.getMaterialDetail` | `frontend/src/views/fill/MaterialWorkspaceView.vue#exportCsv`<br>`frontend/src/views/fill/MaterialWorkspaceView.vue#fetchDetail`<br>`frontend/src/views/fill/MaterialWorkspaceView.vue#matchesRow` |
| GET | `/api/v1/materials/{relUnitGid}/all-blocks` | `WorkspaceQueryController#getAllBlocks` | `workspaceQueryService.getAllBlocksPreview` | `frontend/src/views/approval/ApprovalCenterView.vue#openInlineReview`<br>`frontend/src/views/fill/DataCompileView.vue#openGroupPreview` |
| GET | `/api/v1/materials/{relUnitGid}/multi-org-data` | `WorkspaceQueryController#getMultiOrgData` | `workspaceQueryService.getMultiOrgBlockData` | `frontend/src/views/fill/MaterialWorkspaceView.vue#exportCsv`<br>`frontend/src/views/fill/MaterialWorkspaceView.vue#fetchMergedPage` |
| POST | `/api/v1/materials/{relUnitGid}/query` | `WorkspaceQueryController#queryMaterial` | `queryReportService.executeMaterialQuery` | — |
| POST | `/api/v1/materials/{relUnitGid}/query/export-csv` | `WorkspaceQueryController#exportQueryCsv` | `queryReportService.exportQueryCsvToTempFile` | `frontend/src/views/fill/QueryMaterialPanel.vue#exportCsv` |

