<!-- 自动生成，请勿手改。重新生成：python3 tools/index/gen_index.py -->

# 规则覆盖矩阵

规则来源：`docs/requirements/02_详细设计与数据字典/需求与验收追踪矩阵.csv`（活文档，新增规则在此续编号）。共 245 条。

- 卡片：在卡片 frontmatter `rules` 或代码锚点 `@rule` 中认领该编号的功能卡片
- 代码出现：主代码中直接出现该编号的文件数（单字母前缀编号可能含误报，仅供参考）
- 测试：测试方法名或方法体中出现该编号的测试

## 缺口概览

- 未被任何卡片认领：0 条
- 无测试引用：156 条

⚠ 卡片/锚点引用了规则清单中不存在的编号：`AT94`、`AT95`

## 明细

| 编号 | 功能或场景 | 卡片 | 代码出现 | 测试 |
|---|---|---|---|---|
| M01 | 模板新建 | template-designer, template-excel-import | 5 | RouteAHardeningTest#test08_Batch1P0HardeningVerification |
| M02 | 模板复制 | template-publish | 2 | TemplateValidateSeamTest#entityPhysicalConstraintsTemplateCopyAndDuplicateLeafReorderingWorkAsSpecified |
| M03 | 基本属性与类型 | template-designer | 4 | Cr008TemplateDeleteTest#missingBuiltinCodeIsRefilledEvenWhenBuiltinCountMatches<br>Cr008TemplateDeleteTest#missingBuiltinReportTypesAreRecreated |
| M04 | 多数据块设计 | template-designer, template-excel-import | 5 | ❌ |
| M05 | 字段定义 | template-designer | 1 | ❌ |
| M06 | 字段控制 | template-designer | 0 | ❌ |
| M07 | 维度与固定项目 | template-designer | 1 | ❌ |
| M08 | 项目身份与编码修改 | template-designer | 0 | ❌ |
| M09 | 固定匹配字段配置 | template-designer | 0 | ❌ |
| M10 | 固定期间及年度 | template-designer | 0 | ❌ |
| M11 | 查询条件 | query-material, template-designer | 5 | ❌ |
| M12 | 报表信息 | template-designer | 0 | ❌ |
| M13 | 计算规则配置 | template-designer | 0 | ❌ |
| M14 | 校验规则配置 | template-designer | 0 | ❌ |
| M15 | 来源及版式配置 | template-designer | 0 | ❌ |
| M16 | 编辑及覆盖能力 | template-designer | 0 | ❌ |
| M17 | 草稿与预览 | template-bundle, template-excel-import, template-publish | 5 | ❌ |
| M18 | 发布与历史版本查看 | template-bundle, template-designer, template-publish | 9 | ❌ |
| M19 | 发布检查 | template-designer, template-publish | 6 | ❌ |
| M20 | 字段上层表头路径 | template-designer | 4 | ❌ |
| M21 | 合并表头组装 | template-designer | 3 | ❌ |
| M22 | 预置行列结构 | template-designer | 0 | ❌ |
| M23 | 指定行字段默认值 | template-designer | 0 | ❌ |
| M24 | 单元格配置 | template-designer | 3 | ❌ |
| M25 | 明细业务类型与存储模式 | template-designer | 0 | ❌ |
| M26 | 实体业务字段预置 | template-designer | 0 | ❌ |
| M27 | 内置系统上下文 | template-designer | 0 | ❌ |
| M28 | 公共JSON业务字段 | template-designer | 0 | ❌ |
| M29 | 物理约束与版本快照 | template-designer | 0 | ❌ |
| M30 | 改码和兼容迁移 | template-bundle | 0 | ❌ |
| M31 | 预置字典及身份自动维护 | template-designer | 0 | ❌ |
| M32 | 输入保存与显示分离 | template-designer | 2 | ❌ |
| M33 | 模板删除 | template-designer | 2 | Cr008TemplateDeleteTest#boundTemplateIsRejected<br>Cr008TemplateDeleteTest#externalReferenceIsCountedOnceAcrossVersions<br>Cr008TemplateDeleteTest#externallyReferencedTemplateIsRejected<br>Cr008TemplateDeleteTest#fetchProfileReferencedTemplateIsRejected<br>Cr008TemplateDeleteTest#unreferencedTemplateIsDeletedWithVersionsAndBlocks |
| S01 | 沿用资料目录 | binding, task-scope | 2 | ❌ |
| S02 | 选择对应模板 | binding | 1 | ❌ |
| S03 | 设置编报单位 | binding, task-scope | 0 | DynamicHeaderExportTest#importT1<br>DynamicHeaderExportTest#mergedWorkbookPreservesSelectionOrderAndOrdinaryRowsAndRejectsQueryMaterial<br>RouteAHardeningTest#test02_T1ImportRetainsKeysCellOverridesDefaultsAnd30Rules |
| S04 | 任务统一绑定 | binding | 3 | Cr012RebuildRollbackTest#failureDuringReimportRollsBackAllDeletions<br>Cr012RebuildTest#dryRunDoesNotWriteAndExecuteRestoresElevenMaterials<br>NoDeleteTests#successfulRebuildDoesNotPhysicallyDeleteChangeLogAndApprovalAction |
| S05 | 最新版重新绑定 | binding | 2 | ❌ |
| S06 | 换版影响预检 | binding | 1 | ❌ |
| S07 | 兼容数据迁移 | binding | 1 | ❌ |
| S08 | 完整生效与历史兼容 | binding | 1 | ❌ |
| S09 | 任务周期类型与数据分份 | fill-workspace, task-scope | 2 | Cr010PeriodResolverTest#wholePeriodMaterialOnlyExposesLastYearAndMigratesLegacyKey<br>Cr010PeriodSplitTest#splitDetailKeepsSameRecordKeyIndependentAcrossYears<br>Cr012RebuildRollbackTest#failureDuringReimportRollsBackAllDeletions |
| F01 | 列表与穿透 | fill-workspace | 4 | ApprovalStateMachineSeamTest#qualificationEvaluatorEnforcesPassSnapshotIncompleteBlockAndInvalidatedBarrier |
| F02 | 信息与状态展示 | fill-workspace | 2 | ❌ |
| F03 | 维度表填报 | fill-workspace | 2 | ❌ |
| F04 | 明细表填报 | fill-workspace | 1 | DetailManualAddControlTest#unrestrictedDetailDeleteIsScopedToCurrentPeriod |
| F05 | 同页分块填报 | fill-workspace | 1 | ❌ |
| F06 | 保存与未保存处理 | fill-workspace | 1 | ❌ |
| F07 | 标准 Excel 导入 | excel-io | 0 | ❌ |
| F08 | 无业务报表 | fill-workspace | 0 | ❌ |
| F09 | 统一写入控制 | write-guard | 1 | ❌ |
| F10 | 状态回写 | fill-workspace | 0 | ❌ |
| F11 | 表4-3资产名称行 | fill-workspace | 0 | ❌ |
| F12 | 表4-16固定分区行 | fill-workspace | 0 | ❌ |
| F13 | 未使用预置位置判定 | fill-workspace | 0 | ❌ |
| C01 | 同行计算 | calc-validate | 0 | ❌ |
| C02 | 跨行指定项目计算 | calc-validate | 0 | ❌ |
| C03 | 条件汇总及内部统计结果取数 | calc-validate | 0 | ❌ |
| C04 | 同单位跨表取数 | calc-validate | 0 | ❌ |
| C05 | 跨数据块引用 | calc-validate | 0 | ❌ |
| C06 | 单一来源跨表汇总 | calc-validate | 0 | ❌ |
| C07 | 唯一取值与汇总区分 | calc-validate | 0 | ❌ |
| C08 | 计算依赖 | calc-validate | 3 | ❌ |
| C09 | 精度、显示与计量单位 | calc-validate | 0 | ❌ |
| C10 | 空值及异常处理 | calc-validate | 4 | ❌ |
| C11 | 公式人工覆盖 | calc-validate, fill-workspace | 3 | ❌ |
| C12 | 执行触发与范围 | calc-validate | 0 | ❌ |
| C13 | 计算来源与解释 | calc-validate | 0 | ❌ |
| C14 | 提报前计算检查 | calc-validate | 3 | ❌ |
| T01 | 预置接口与版本化方案 | fetch | 1 | ❌ |
| T02 | 单位及期间映射 | fetch | 0 | ❌ |
| T03 | 可配置匹配与项目定位 | fetch | 0 | ❌ |
| T04 | 取数预检与预览 | fetch | 0 | ❌ |
| T05 | 四种写入方式 | fetch | 0 | ❌ |
| T06 | 完整生效及冲突复核 | fetch | 0 | ❌ |
| T07 | 执行审计 | fetch, job-audit | 9 | ❌ |
| T08 | 批量取数与反馈 | fetch | 0 | ❌ |
| T09 | 空集及来源空值 | fetch | 1 | FetchExecutionSeamTest#dimensionBlockRejectsDeleteStrategiesAndKeepsItemsOnEmptySuccessResult |
| H01 | 来源单位选择 | aggregate | 0 | ❌ |
| H02 | 来源资格校验 | aggregate | 0 | ❌ |
| H03 | 维度表字段汇总 | aggregate | 0 | ❌ |
| H04 | 明细表归集 | aggregate | 0 | ❌ |
| H05 | 不完整汇总 | aggregate | 1 | ❌ |
| H06 | 补齐与无业务来源 | aggregate | 2 | UnitAggregationSeamTest#noBusinessChildCountsAsCompleteSourceAndReAggregateOverwritesAggFieldsWhileKeepingRemark |
| H07 | 汇总后二次修改 | aggregate | 0 | ❌ |
| H08 | 再汇总覆盖 | aggregate | 0 | ❌ |
| H09 | 来源复核与异常 | aggregate | 0 | ❌ |
| H10 | 汇总规则阶段 | aggregate | 1 | ❌ |
| A01 | 资料级统一审批单元 | approval | 5 | UnitAggregationSeamTest#recalculationAfterAggregationOnlyTouchesDependentBlocksAndKeepsManualOverride |
| A02 | 多人填报与岗位 | approval | 0 | ❌ |
| A03 | 首次提报口径 | approval | 0 | ❌ |
| A04 | 管理口径链路 | approval | 1 | ❌ |
| A05 | 法人口径链路 | approval | 3 | ❌ |
| A06 | 整表通过与退回 | approval | 1 | ❌ |
| A07 | 整表节点可写控制 | approval, write-guard | 1 | WriteGuardHttpSeamTest#allWriteEndpointsUniformlyEnforceOrgScopeMenuPermissionAndFrozenGuard |
| A08 | 整表提报条件 | approval | 2 | ❌ |
| A09 | 整表取数资格 | approval | 3 | ❌ |
| A10 | 任一块改数的资格失效与恢复 | approval | 2 | ❌ |
| A11 | 整表审批记录与轮次 | approval | 0 | ❌ |
| A12 | 单表及整版本冻结 | approval, write-guard | 5 | RouteAHardeningTest#test03_A12ModeA_AT65_OptimisticLockCAS_IdempotencyAndAuthGuards<br>WriteGuardHttpSeamTest#allWriteEndpointsUniformlyEnforceOrgScopeMenuPermissionAndFrozenGuard |
| A13 | 撤回及批量办理 | approval | 3 | ApprovalSeamTest#withdrawRevertsPendingInitialAuditPreservesQualificationWhenUneditedAndRejectsReviewedOrCrossOrg |
| V01 | 基础及复制版本 | data-version | 2 | ❌ |
| V02 | 复制当前保存值 | data-version | 1 | ❌ |
| V03 | 复制后重填重审 | data-version | 2 | ❌ |
| V04 | 任务模板调整 | binding | 0 | ❌ |
| V05 | 留存与追溯范围 | job-audit | 1 | ❌ |
| E01 | 当前数据导出 | excel-io | 1 | ❌ |
| E02 | 字段导出控制 | excel-io | 0 | ❌ |
| E03 | 同 Sheet 多数据块 | excel-io | 0 | ❌ |
| E04 | 动态区域与空块 | excel-io | 0 | ❌ |
| E05 | 导出一致性 | excel-io | 0 | ❌ |
| E06 | 标准回导与输出边界 | excel-io | 0 | ❌ |
| E07 | 预置结构及名称行导出 | excel-io | 0 | ❌ |
| G01 | 权限组合 | query-material, task-scope, write-guard | 2 | ❌ |
| G02 | 数据独立 | write-guard | 0 | BindingAndVersionSeamTest#copyDataVersionDeepCopiesEntityRowsResetsApprovalAndIsolatesVersions |
| G03 | 规模及查询 | job-audit, query-material | 3 | ❌ |
| G04 | 冲突及重复请求 | write-guard | 0 | ❌ |
| G05 | 校验与运行反馈 | job-audit | 1 | ❌ |
| R54 | 固定模板年度及表头 | template-designer | 0 | ❌ |
| R55 | 开发预置类型及枚举 | template-designer | 0 | ❌ |
| R56 | 平面固定项目 | template-designer | 0 | ❌ |
| R57 | 单元格默认与覆盖 | template-designer | 2 | ❌ |
| R58 | 输入保存与显示分离 | template-designer | 1 | ❌ |
| R59 | 按字段汇总并按规则计算 | aggregate | 0 | ❌ |
| R60 | 汇总禁用表与文本边界 | aggregate | 0 | ❌ |
| R61 | 预置接口及方案集中配置 | fetch | 0 | ❌ |
| R62 | 四种写入策略 | fetch | 0 | ❌ |
| R63 | 成功空集与失败分开 | fetch | 0 | FetchExecutionSeamTest#dimensionBlockRejectsDeleteStrategiesAndKeepsItemsOnEmptySuccessResult |
| R64 | 可视化来源数据筛选 | calc-validate | 0 | ❌ |
| R65 | 内部稳定身份自动维护 | template-designer | 0 | ❌ |
| DQ01 | “清空取数结果字段后写入”遇到新业务主键，公共明细和ENTITY明细新增记录；维度固定项目不通过取数临时新增。 | fetch | 0 | ❌ |
| DQ02 | 依据监审任务、监审数据版本、编报单位、期间及当前资料／数据块条件，删除或清空对应数据块数据；其他上下文及块保留。版本指监审数据版本，不是模板版本；范围由可信上下文及接口参数定位。 | fetch | 0 | FetchExecutionSeamTest#createDetailMaterial<br>FetchExecutionSeamTest#emptySuccessResultHonorsKeepErrorAndClearScopeWithoutTouchingOtherPeriods |
| DQ03 | 业务主键支持单个字段，也支持多个字段组合；字段组合在模板／取数方案设计时配置。同一操作范围内组合唯一，不能用显示行号替代。 | fetch | 0 | ❌ |
| DQ04 | 来源映射字段返回null或空白时清空目标旧值。0和否是有效值，不清空；缺少应有字段继续按错误处理。零条结果仍由空集策略处理。 | fetch | 0 | FetchExecutionSeamTest#fetchRejectsFailureMissingFieldIncompletePaginationAndDistinguishesNullBlankFromZeroFalse |
| DQ05 | 汇总表开关、参与字段、规则求和／重算分类以及取数方案策略，在模板设计时逐步设置，不要求本轮一次列齐所有报表。 | aggregate | 0 | ❌ |
| DQ06 | 单位重汇总保留目标未参与字段的原值，包括目标自己填写的备注；特殊参数另定规则，未明确专用规则前不默认求和或平均。 | aggregate | 0 | UnitAggregationSeamTest#noBusinessChildCountsAsCompleteSourceAndReAggregateOverwritesAggFieldsWhileKeepingRemark |
| AT01 | 空白新建公共维度模板，不选择任务及复制来源 | template-excel-import | 1 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT02 | 发布 A/B 模板新版 | template-publish | 2 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT03 | 修改项目编码及排序后发布采用 | binding | 1 | ❌ |
| AT04 | 同行数量5、单价7，配置乘法 | calc-validate | 1 | ❌ |
| AT05 | 项目A=5、项目B=7，跨行合计 | calc-validate | 0 | ❌ |
| AT06 | D2乙单位从另一张报表取指定已保存指标 | calc-validate | 0 | ❌ |
| AT07 | 单一来源跨表条件汇总及内部接口取数 | calc-validate | 0 | ❌ |
| AT08 | 比例除零、来源空值与真正计算错误 | template-designer | 3 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT09 | 人工覆盖合计后改无关字段，再改输入字段 | fill-workspace | 17 | ❌ |
| AT10 | 中台返回两条同名“其他” | fetch | 0 | ❌ |
| AT11 | 取数预览后另一人保存或任务换版 | fetch, write-guard | 3 | FetchExecutionSeamTest#compositeBusinessKeySyncsIndependentlyAndCommitRejectsConcurrentModification |
| AT12 | 下级甲合格、乙未审核，先生成汇总 | aggregate | 5 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT13 | 汇总后二次修改，再执行汇总 | aggregate | 0 | UnitAggregationSeamTest#noBusinessChildCountsAsCompleteSourceAndReAggregateOverwritesAggFieldsWhileKeepingRemark |
| AT14 | 管理复核通过进入法人填报，随后改数 | approval | 2 | ApprovalSeamTest#managementToLegalFlowInvalidatesQualificationOnEditRequiresReturnReasonAndRecoversAfterReAudit |
| AT15 | A填写完成、B必填未完成，分别关闭／开启提报校验 | approval | 2 | ApprovalSeamTest#multiBlockSubmitHonorsValidationSwitchAndBlocksStaleValidationAfterEdit |
| AT16 | 从旧版复制新监审数据版本 | data-version | 2 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT17 | 任务改用最新模板 | binding | 3 | ❌ |
| AT18 | 冻结或审核中，从导入／批量取数入口尝试改数 | data-version, write-guard | 4 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67<br>WriteGuardHttpSeamTest#allWriteEndpointsUniformlyEnforceOrgScopeMenuPermissionAndFrozenGuard |
| AT19 | A扩行、B保留不同结构后导出 | excel-io | 3 | ❌ |
| AT20 | 整表排除列与本块标准文件原样回导 | excel-io | 4 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT21 | 新建多块模板，A选维度表、B选明细表 | template-designer | 2 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT22 | 整表取得资格后，只修改A块数据 | approval | 2 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT23 | 删除默认匹配字段并新增本块字段后保存 | template-designer | 1 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT24 | 查看已发布历史模板并尝试修改 | template-publish | 2 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT25 | 按用户示例生成两层表头 | template-designer | 1 | ❌ |
| AT26 | 多层路径中有不同父级或不连续的同名分组 | template-designer | 2 | TemplateValidateSeamTest#entityPhysicalConstraintsTemplateCopyAndDuplicateLeafReorderingWorkAsSpecified |
| AT27 | 页面隐藏列、导出排除不同列 | excel-io | 1 | ReportSystemAcceptanceTest#testMultiHeaderAssembly_AT25_AT27 |
| AT28 | 多个叶列同名后修改标题或顺序 | template-designer | 1 | TemplateValidateSeamTest#entityPhysicalConstraintsTemplateCopyAndDuplicateLeafReorderingWorkAsSpecified |
| AT29 | 同单位三年度填不同资产名称，部分列未用 | fill-workspace | 0 | ❌ |
| AT30 | 加载表4-16行及默认值 | fill-workspace | 0 | ❌ |
| AT31 | 105行显示年初／年末管存，106行录入数值 | fill-workspace | 0 | ❌ |
| AT32 | 默认分区文本与业务输入0、否并存 | fill-workspace | 0 | ❌ |
| AT33 | 预置表整表输出与本块标准文件回导 | excel-io | 0 | ❌ |
| AT34 | 删除固定项目名称、行次等字段，保留项目编码 | template-designer | 1 | ❌ |
| AT35 | 新建实体明细并选择会计主体、特殊资产或特殊凭证实体 | template-designer | 0 | TemplateValidateSeamTest#entityPhysicalConstraintsTemplateCopyAndDuplicateLeafReorderingWorkAsSpecified |
| AT36 | 在多块新建和设计器追加块中切换ENTITY／JSON | template-designer | 1 | ❌ |
| AT37 | 超出实体文本长度、整数位数或小数位后手填、取数、导入 | fill-workspace | 2 | TemplateValidateSeamTest#entityPhysicalConstraintsTemplateCopyAndDuplicateLeafReorderingWorkAsSpecified |
| AT38 | 公共明细业务字段改码后整体采用新版 | binding | 0 | BindingAndVersionSeamTest#detailRebindReportsDiffAndApprovalResetAndMigratesRenamedFieldsByStableFieldKey |
| AT39 | 业务单位或凭证月份与编报单位、报送期间不同 | fill-workspace | 0 | ❌ |
| AT40 | 已发布历史目录更新及旧业务字段撞新系统编码 | binding | 0 | ❌ |
| AT41 | 新任务需要不同年度 | template-designer | 0 | ❌ |
| AT42 | 选择“枚举－资产类型” | template-designer | 0 | ❌ |
| AT43 | 固定项目调整排序 | template-designer | 0 | ❌ |
| AT44 | 同一数值列某比率格保存0.125 | fill-workspace | 5 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT45 | 表4-3、4-16、4-9进入填报 | aggregate | 0 | ❌ |
| AT46 | 已启用汇总的维度表选定字段 | aggregate | 1 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT47 | 来源备注和目标未参与字段并存 | aggregate | 1 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT48 | 方案选择预置接口 | fetch | 1 | ❌ |
| AT49 | 字段更新，返回A且目标已有A、B | fetch | 1 | ❌ |
| AT50 | 清空结果字段后写入，旧A、B，新A、C | fetch | 0 | FetchExecutionSeamTest#clearFieldsWriteUpdatesMatchedClearsUnmatchedMappedFieldsKeepsRemarkAndInsertsNewKeys |
| AT51 | 清空数据后写入，旧A、B，新A、C | fetch | 1 | ❌ |
| AT52 | 主键同步，旧A、B，新A、C | fetch | 0 | ❌ |
| AT53 | 明细接口成功零条分别选择3种空集策略 | fetch | 0 | FetchExecutionSeamTest#emptySuccessResultHonorsKeepErrorAndClearScopeWithoutTouchingOtherPeriods |
| AT54 | 接口失败、分页不全或预检后目标变化 | fetch | 0 | FetchExecutionSeamTest#fetchRejectsFailureMissingFieldIncompletePaginationAndDistinguishesNullBlankFromZeroFalse |
| AT55 | 来源变量选择项目和业务条件 | calc-validate | 0 | ❌ |
| AT56 | 字段或项目改码后查看规则 | calc-validate | 0 | ❌ |
| AT57 | 限定任务／版本／单位／期间／资料及数据块后清空或删除 | fetch | 0 | FetchExecutionSeamTest#createDetailMaterial<br>FetchExecutionSeamTest#emptySuccessResultHonorsKeepErrorAndClearScopeWithoutTouchingOtherPeriods |
| AT58 | 按两个以上字段组成业务主键取数 | fetch | 0 | FetchExecutionSeamTest#compositeBusinessKeySyncsIndependentlyAndCommitRejectsConcurrentModification |
| AT59 | 来源映射字段分别返回null、空白、0、否 | fetch | 1 | FetchExecutionSeamTest#fetchRejectsFailureMissingFieldIncompletePaginationAndDistinguishesNullBlankFromZeroFalse |
| AT60 | 模板设计时逐步设置汇总及取数方案 | template-designer | 0 | ❌ |
| AT61 | V1已有填报和审批记录，报送设置选择V2 | binding | 2 | BindingAndVersionSeamTest#detailRebindReportsDiffAndApprovalResetAndMigratesRenamedFieldsByStableFieldKey<br>ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT62 | 甲未提报、乙审核中，两家均无可汇总数据，分别在首次和已有结果时执行汇总 | aggregate | 1 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT63 | 任务期间单位调动；汇总当天同时选择某分公司及其下属单位 | aggregate, task-scope | 3 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT64 | 上级已有完整汇总并取得资格，随后下级改数 | aggregate | 4 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT65 | 某单位本期整表无业务 | approval, fill-workspace | 8 | RouteAHardeningTest#test03_A12ModeA_AT65_OptimisticLockCAS_IdempotencyAndAuthGuards |
| AT66 | 有对应菜单访问权的人员办理所列操作，随后在冻结版本中单独重开甲表 | approval, fetch, write-guard | 3 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT67 | 同一绑定版本下仅调整页签顺序，随后在允许编辑的节点修改一个受审块金额 | approval, fill-workspace | 5 | ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67 |
| AT68 | 填报页按块选择单位及合并查询 | fill-workspace, query-material, template-designer | 5 | ❌ |
| AT69 | 普通本块导出范围与回导边界 | excel-io | 1 | ❌ |
| AT70 | 独立控制明细块的手动新增和标准回导 | excel-io, fill-workspace, template-designer | 3 | ❌ |
| AT71 | 工作台块切换与单块标准文件回导 | excel-io, fill-workspace, query-material | 12 | ❌ |
| AT72 | 明细块三态Excel导入策略与隐藏主键覆盖更新 | excel-io, fill-workspace, template-designer | 9 | ❌ |
| AT73 | 多单位协同修改删除与统一覆盖回导 | excel-io, fill-workspace | 6 | WriteGuardHttpSeamTest#setupMaterial |
| AT74 | 维度汇总参与字段统一fieldKey映射、指定行重算精确排除与废止明细物理归集 | aggregate | 2 | UnitAggregationSeamTest#dimensionAggregationMapsFieldKeyAndPreservesBaseRowsUnderSpecifiedItemRecalc |
| AT75 | 多层级组织来源范围orgScope、实时穿透提醒、大明细SQL下推与虚拟穿透入口 | calc-validate, fill-workspace | 4 | CalcCrossOrgAndValidationSeamTest#directChildrenNeverSkipsLevelsWhileLeafDescendantsAggregatesDetailSqlAndReportsUnverifiedChildren |
| AT76 | 受限公式引擎支持IF条件分支、比较逻辑、空值与数学函数及发布前语法预检 | calc-validate | 2 | CalcCrossOrgAndValidationSeamTest#currentRecordTextConditionWorksInCalculateRule |
| AT77 | 校验规则支持多比较符与自定义容差 | calc-validate | 1 | CalcCrossOrgAndValidationSeamTest#validateSixOperatorsToleranceAndSourcePreviewPaginationAndAuthGuard |
| AT78 | 整表校验不通过结果公式拆解与涉及报表数据联查预览 | calc-validate | 7 | CalcCrossOrgAndValidationSeamTest#validateSixOperatorsToleranceAndSourcePreviewPaginationAndAuthGuard |
| AT79 | 取数规则路由与数据版本规则锁定 | data-version, fetch | 12 | FetchProfileRoutingTest#versionBoundFetchProfileLocksPlanKeyAndBlocksManualRuleSwitch |
| M34 | 实体明细字段物理化与序号显示 | template-designer | 0 | ❌ |
| AT80 | 任务绑定级是否允许上级代填下级数据开关 | binding, fill-workspace, write-guard | 4 | Cr026UnitDisplayAndExportImportTest#at108_109_disableWholeTableReimportIncludingLegacyPreviewedAndPreserveSingleBlockMultiOrgGuards<br>WriteGuardHttpSeamTest#allowProxyFillSwitchOnlyGuardsDataFillEntries<br>WriteGuardHttpSeamTest#setupMaterial |
| AT81 | 基本情况表利润链四行合计计算与勾稽 | calc-validate | 0 | RouteAHardeningTest#test02_T1ImportRetainsKeysCellOverridesDefaultsAnd30Rules<br>RouteAHardeningTest#test02b_T1BasicInfoProfitChainCalcAndValidate |
| AT82 | 未被引用的模板删除与被引用模板拒删 | template-designer | 0 | Cr008TemplateDeleteTest#boundTemplateIsRejected<br>Cr008TemplateDeleteTest#externalReferenceIsCountedOnceAcrossVersions<br>Cr008TemplateDeleteTest#externallyReferencedTemplateIsRejected<br>Cr008TemplateDeleteTest#fetchProfileReferencedTemplateIsRejected<br>Cr008TemplateDeleteTest#missingBuiltinCodeIsRefilledEvenWhenBuiltinCountMatches<br>Cr008TemplateDeleteTest#missingBuiltinReportTypesAreRecreated<br>Cr008TemplateDeleteTest#unreferencedTemplateIsDeletedWithVersionsAndBlocks |
| AT83 | 取数规则引用保护与版本兼容预检 | fetch, template-designer | 5 | FetchProfileRoutingTest#bindingBlocksWhenMaterialVersionLacksRoutedRule<br>FetchProfileRoutingTest#publishBlocksWhenRoutedRuleMissingInTargetVersion<br>FetchProfileRoutingTest#rebindBlocksWhenTargetVersionLacksRoutedRule<br>FetchProfileRoutingTest#referencedRuleCannotBeRenamedOrDeleted |
| AT84 | 监审任务周期类型与按周期分份 | aggregate, calc-validate, excel-io, fetch, fill-workspace, job-audit, task-scope, template-designer | 17 | Cr010PeriodResolverTest#wholePeriodMaterialOnlyExposesLastYearAndMigratesLegacyKey<br>Cr010PeriodSplitTest#splitDetailKeepsSameRecordKeyIndependentAcrossYears |
| AT85 | 实体明细字段物理化与一次性重建 | fill-workspace, template-designer, template-excel-import | 4 | Cr012EntityCatalogTest#entityTablesRoundTripTextNumberDateAndBoolean<br>Cr012EntityCatalogTest#saveDraftAlignsToCatalogAndPublishRejectsMissingColumns<br>Cr012EntityCatalogTest#t1ImportProducesPhysicalEntityColumnsWithoutColCodesOrRowNumber<br>Cr012RebuildRollbackTest#failureDuringReimportRollsBackAllDeletions<br>Cr012RebuildTest#dryRunDoesNotWriteAndExecuteRestoresElevenMaterials<br>Cr012RebuildTest#guardFailureAbortsWithoutDeletingAnything |
| AT86 | 网格与导出序号联动 | excel-io, template-designer | 5 | Cr012ExportRowNoTest#mergedExportContinuesRowNoAcrossSheets<br>Cr012ExportRowNoTest#presentationExportAddsContinuousRowNoColumnAcrossBlocks<br>Cr012ExportRowNoTest#standardExportAndDimensionBlockDoNotAddRowNo |
| AT87 | 查询匹配方式词表统一 | fill-workspace, query-material, template-designer, template-excel-import | 2 | Cr013QueryModeTest#likeMatchesSubstringWhileEqRequiresExactValue<br>Cr013QueryModeTest#setUp<br>Cr013QueryModeTest#t1ImportAndSaveDraftNormalizeLegacyQueryModes |
| AT88 | 计算规则查重与规则执行顺序 | calc-validate, template-designer, template-publish | 4 | Cr014CalcRuleDedupTest#blankAndCurrentItemKeyNormalizeToWildcard<br>Cr014CalcRuleDedupTest#duplicateCalcTargetIsBlocking<br>Cr014CalcRuleDedupTest#duplicateRuleKeyFailsSaveWithDuplicateKey<br>Cr014CalcRuleDedupTest#overlapWarningIgnoresAggPhase<br>Cr014CalcRuleDedupTest#validateRulesAreNotDeduplicated<br>Cr014CalcRuleDedupTest#wildcardAndItemRuleOverlapIsWarning |
| AT89 | 实体明细目录配置化同步与数据驱动接入 | binding, fill-workspace, template-designer | 6 | Cr016CatalogDataDrivenFillTest#catalogColumnMissingFromPhysicalTableStillThrowsSchemaMismatch<br>Cr016CatalogDataDrivenFillTest#disabledCatalogRejectsFillWithExplicitError<br>Cr016CatalogDataDrivenFillTest#fourthEntityTableFlowsThroughSaveCopyAndBusinessDataProbe<br>Cr016CatalogDataDrivenFillTest#normalizeKeepsUserFieldConfigAndAppliesCatalogDefaultsToNewColumns<br>Cr016CatalogDataDrivenFillTest#setUp<br>Cr016EntityCatalogSyncTest#removedColumnStillReferencedIsRetained<br>Cr016EntityCatalogSyncTest#setUp<br>Cr016EntityCatalogSyncTest#structuralErrorsAndGidChangeSkipEntryWithoutTouchingDatabase<br>Cr016EntityCatalogSyncTest#syncAppliesDeclaredCatalogsIdempotentlyAndSkipsBrokenEntry<br>Cr016EntityCatalogSyncTest#undeclaredCatalogRetainedWhenReferencedAndDisabledOtherwise |
| AT90 | 调整凭证实体明细接入 | fill-workspace, template-designer | 0 | Cr017AdjustVoucherEntityTest#catalogAndReportTypeAreAppliedByStartupSync<br>Cr017AdjustVoucherEntityTest#templateCanSaveAndReadAdjustVoucherRows |
| AT91 | 单单位明细服务端过滤与查询按钮 | excel-io, fill-workspace | 9 | SingleOrgDetailFilterTest#filtersBeforePagingAndKeepsTabCount |
| M35 | 查询匹配方式词表 | template-designer | 0 | ❌ |
| AT96 | 维度块单选 | fill-workspace, template-bundle, template-designer, template-excel-import, template-publish | 5 | Cr026UnitDisplayAndExportImportTest#at96_dimensionForcedSingleSelectRejectsMultiOrgRequestsWhilePreservingAggregationAndDetail<br>WriteGuardHttpSeamTest#allowProxyFillSwitchOnlyGuardsDataFillEntries |
| AT97 | 明细填报单位列 | fill-workspace, template-bundle, template-designer, template-excel-import, template-publish | 8 | Cr026UnitDisplayAndExportImportTest#at97_entityAndDtlJsonReportingOrgColumnDefaultsOverridesAndBundleRoundTrip |
| AT98 | 查询单位映射 | query-material, template-designer, template-publish | 9 | Cr026QueryJointPaginationTest#at98_at101_unitColumnMappedAt3rdPositionNoAutoAppendedOrgAndFilterPushdown |
| AT99 | 序号联动 | excel-io, fill-workspace, query-material, template-bundle, template-designer, template-excel-import | 8 | ❌ |
| AT100 | 中台联合分页 | fetch, query-material | 5 | Cr026QueryJointPaginationTest#at100_tenOrgsJumpToPage50CallsAdapterExactlyOnceWithAllTenCompCodesAndOver100kTotal |
| AT101 | 筛选下推 | fetch, query-material | 2 | Cr026QueryJointPaginationTest#at98_at101_unitColumnMappedAt3rdPositionNoAutoAppendedOrgAndFilterPushdown |
| AT102 | 查询权限与契约 | binding, excel-io, fetch, query-material, template-bundle, template-publish, write-guard | 5 | Cr026QueryJointPaginationTest#at102_queryAuthPreCallAndPostCallRowValidationAndLegacy8202Isolation |
| AT103 | 普通导出三种范围 | excel-io, fill-workspace, query-material | 15 | Cr026QueryJointPaginationTest#at103_at106_queryBatchExport3CallsDriftAbortsAndCurrentPageSnapshotImmutable<br>Cr026UnitDisplayAndExportImportTest#at99_103_104_105_106_scopesRowNoVisibleExportableFormatsAndPageSnapshotConsistency |
| AT104 | 普通导出列 | excel-io, fill-workspace, query-material, template-designer | 10 | Cr026UnitDisplayAndExportImportTest#at99_103_104_105_106_scopesRowNoVisibleExportableFormatsAndPageSnapshotConsistency |
| AT105 | 文件格式 | excel-io, query-material | 12 | Cr026UnitDisplayAndExportImportTest#at99_103_104_105_106_scopesRowNoVisibleExportableFormatsAndPageSnapshotConsistency |
| AT106 | 当前页一致性 | excel-io, fill-workspace, query-material, write-guard | 13 | Cr026UnitDisplayAndExportImportTest#at99_103_104_105_106_scopesRowNoVisibleExportableFormatsAndPageSnapshotConsistency |
| AT107 | 整表输出 | excel-io | 5 | DynamicHeaderExportTest#standardFilesKeepAllSlotsAndRoundTripIdentifierTextInNumericColumns<br>MultiOrgBlockViewAndExportTest#exportFilteredRowsWithOriginalColumns |
| AT108 | 停用整表回导 | excel-io, write-guard | 3 | Cr021ReportTest#emptyDetailWithTallSeparatorRowPreviewsNoPhantomRows<br>Cr026UnitDisplayAndExportImportTest#at108_109_disableWholeTableReimportIncludingLegacyPreviewedAndPreserveSingleBlockMultiOrgGuards<br>Cr026UnitDisplayAndExportImportTest#importFixture<br>DynamicHeaderExportTest#standardFilesKeepAllSlotsAndRoundTripIdentifierTextInNumericColumns<br>IdempotencyAuthG3Test#standardImportAdvancesRevisionPerBlockAndGuardsReplay<br>MultiOrgBlockViewAndExportTest#exportFilteredRowsWithOriginalColumns<br>ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67<br>Workbook#exactTextRoundTripAdvancesRevisionForBothBlocks |
| AT109 | 本块标准回导 | excel-io, fill-workspace, write-guard | 2 | Cr026UnitDisplayAndExportImportTest#at108_109_disableWholeTableReimportIncludingLegacyPreviewedAndPreserveSingleBlockMultiOrgGuards<br>Cr026UnitDisplayAndExportImportTest#at99_103_104_105_106_scopesRowNoVisibleExportableFormatsAndPageSnapshotConsistency<br>MultiOrgBlockViewAndExportTest#exportFilteredRowsWithOriginalColumns<br>ReportSystemAcceptanceTest#testEndToEndCoreLifecycle_AT01_to_AT67<br>Workbook#exactTextRoundTripAdvancesRevisionForBothBlocks |
| AT110 | 未保存拦截 | excel-io, fill-workspace | 3 | ❌ |
| AT111 | 穿透与协同权限 | binding, fill-workspace, write-guard | 8 | ❌ |
