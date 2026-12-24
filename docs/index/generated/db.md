<!-- 自动生成，请勿手改。重新生成：python3 tools/index/gen_index.py -->

# 数据库表索引

来源：`backend/src/main/resources/db/gaussdb` 下 Flyway 脚本按版本叠加后的最终状态（H2 脚本为镜像）。共 37 张表。

## 总览

| 表 | 说明 | 引入版本 | 列数 | 引用的 Java 类 |
|---|---|---|---|---|
| [OOS_PC_ACCOUNT_ENTITY_REL](#oos_pc_account_entity_rel) | 监审会计主体相关性设置表 | V1 | 41 | CustomTypeRepository, EntityDataRepository, TaskBindingService, WorkspaceQueryProjection |
| [OOS_PC_AUDIT_DATA_VERSION](#oos_pc_audit_data_version) | 监审数据版本表 | V1 | 18 | FetchProfileRepository, OfflineTemplateRebuildService, TaskAndVersionService, TaskBindingService, WorkspaceQueryProjection |
| [OOS_PC_AUDIT_SPEC_CERTS](#oos_pc_audit_spec_certs) | 特殊凭证明细账记录表 | V1 | 96 | CustomTypeRepository, EntityDataRepository, TaskBindingService, WorkspaceQueryProjection |
| [OOS_PC_AUDIT_TASKS](#oos_pc_audit_tasks) | 监审任务 | V1 | 18 | MaterialContextReader, PeriodResolver, TaskAndVersionService, TaskBindingService |
| [OOS_PC_AUDIT_TASK_SCOPE](#oos_pc_audit_task_scope) | 监审任务范围 | V1 | 13 | MaterialContextReader, TaskAndVersionService, TaskBindingService, UnitAggregationService |
| [OOS_PC_RPT_APPROVAL_ACTION](#oos_pc_rpt_approval_action) | 审批动作事实 | V3 | 13 | ApprovalActionRepository, OfflineTemplateRebuildService, WorkspaceQueryProjection |
| [OOS_PC_RPT_APPROVAL_ROUND](#oos_pc_rpt_approval_round) | 资料统一审批轮次 | V3 | 13 | ApprovalActionRepository, ApprovalRoundRepository, CalcAndValidateService, MaterialContextReader, MaterialInstanceRepository, OfflineTemplateRebuildService, TaskAndVersionService, TaskBindingService, UnitAggregationService, WorkspaceQueryProjection |
| [OOS_PC_RPT_ASYNC_JOB](#oos_pc_rpt_async_job) | 大明细异步作业表（导入/导出/取数/汇总进度追踪与结果回查） | V3 | 18 | AsyncJobRepository, OfflineTemplateRebuildService |
| [OOS_PC_RPT_BOUND_FIELD](#oos_pc_rpt_bound_field) | 实体及查询字段快照 | V3 | 15 | CatalogResourceRepository, OfflineTemplateRebuildService, TemplateDefinitionRepository |
| [OOS_PC_RPT_CHANGE_LOG](#oos_pc_rpt_change_log) | 业务及配置变更审计 | V3 | 15 | AuditLogRepository, OfflineTemplateRebuildService |
| [OOS_PC_RPT_CUSTOM_TYPE](#oos_pc_rpt_custom_type) |  | V5 | 10 | CatalogResourceRepository, CustomTypeRepository, EntityCatalogSyncService |
| [OOS_PC_RPT_DIM_DATA](#oos_pc_rpt_dim_data) | 公共维度业务行 | V3 | 16 | CalcAndValidateService, DimDataRepository, OfflineTemplateRebuildService, TaskAndVersionService, TaskBindingService, WorkspaceQueryProjection |
| [OOS_PC_RPT_DIM_FIELD](#oos_pc_rpt_dim_field) | 公共维度字段定义 | V3 | 14 | OfflineTemplateRebuildService, TemplateDefinitionRepository |
| [OOS_PC_RPT_DIM_ITEM](#oos_pc_rpt_dim_item) | 公共维度固定项目定义 | V3 | 12 | TemplateDefinitionRepository, TemplateVersionRepository |
| [OOS_PC_RPT_DTL_DATA](#oos_pc_rpt_dtl_data) | 公共明细业务行 | V3 | 14 | CalcAndValidateService, DtlDataRepository, ExcelReadProjection, OfflineTemplateRebuildService, TaskAndVersionService, TaskBindingService, WorkspaceQueryProjection |
| [OOS_PC_RPT_DTL_FIELD](#oos_pc_rpt_dtl_field) | 公共明细字段定义 | V3 | 13 | OfflineTemplateRebuildService, TemplateDefinitionRepository |
| [OOS_PC_RPT_EXECUTION](#oos_pc_rpt_execution) | 统一执行记录 | V3 | 20 | ExcelReadProjection, ExecutionRepository, FetchExecutionReadRepository, MaterialInstanceRepository, OfflineTemplateRebuildService, TaskAndVersionService, UnitAggregationService, WorkspaceQueryProjection |
| [OOS_PC_RPT_EXEC_SOURCE](#oos_pc_rpt_exec_source) | 执行来源及完整性 | V3 | 12 | ExecutionRepository, MaterialInstanceRepository, OfflineTemplateRebuildService, UnitAggregationService |
| [OOS_PC_RPT_EXEC_STAGE](#oos_pc_rpt_exec_stage) | 执行暂存行 | V3 | 14 | ExecutionStageRepository, OfflineTemplateRebuildService |
| [OOS_PC_RPT_FETCH_PLAN](#oos_pc_rpt_fetch_plan) | 接口取数方案 | V3 | 18 | FetchProfileRepository, TaskBindingService, TemplateDefinitionRepository, WorkspaceQueryProjection |
| [OOS_PC_RPT_FETCH_PROFILE](#oos_pc_rpt_fetch_profile) | 取数方案主档（供监审数据版本绑定并统一路由各模板取数接口） | V9 | 9 | FetchProfileRepository, TaskAndVersionService, TaskBindingService, TemplateDefinitionRepository, WorkspaceQueryProjection |
| [OOS_PC_RPT_FETCH_PROFILE_ITEM](#oos_pc_rpt_fetch_profile_item) | 取数方案路由明细（按模板主档+数据块指定该方案强制使用的取数规则） | V9 | 10 | FetchProfileRepository, TaskBindingService, TemplateDefinitionRepository, WorkspaceQueryProjection |
| [OOS_PC_RPT_MATERIAL_SCOPE](#oos_pc_rpt_material_scope) | 资料编报单位范围 | V3 | 10 | MaterialContextReader, OfflineTemplateRebuildService, TaskBindingService, UnitAggregationService, WorkspaceQueryProjection |
| [OOS_PC_RPT_MIGRATION](#oos_pc_rpt_migration) | 任务资料采用迁移作业 | V3 | 13 | OfflineTemplateRebuildService, TaskBindingService |
| [OOS_PC_RPT_RESOURCE](#oos_pc_rpt_resource) | 开发登记资源目录 | V3 | 13 | CatalogResourceRepository, EntityCatalogSyncService, FetchProfileRepository, MetaQueryController, SaveBlockUseCase, TemplateDefinitionRepository, TemplateFacade |
| [OOS_PC_RPT_RULE](#oos_pc_rpt_rule) | 计算与校验规则 | V3 | 16 | OfflineTemplateRebuildService, TemplateDefinitionRepository |
| [OOS_PC_RPT_TASK_BINDING](#oos_pc_rpt_task_binding) | 任务资料模板绑定 | V3 | 13 | CalcAndValidateService, FetchProfileRepository, MaterialContextReader, OfflineTemplateRebuildService, TaskAndVersionService, TaskBindingService, TemplateDefinitionRepository, TemplateVersionRepository, UnitAggregationService, WorkspaceQueryProjection |
| [OOS_PC_RPT_TEMPLATE](#oos_pc_rpt_template) | 报表模板主档 | V3 | 12 | CatalogResourceRepository, FetchProfileRepository, OfflineTemplateRebuildService, TaskBindingService, TemplateDefinitionRepository, TemplateRepository, TemplateVersionRepository, WorkspaceQueryProjection |
| [OOS_PC_RPT_TMPL_BLOCK](#oos_pc_rpt_tmpl_block) | 模板数据块定义 | V3 | 16 | ApprovalRoundRepository, CatalogResourceRepository, FetchProfileRepository, MaterialContextReader, OfflineTemplateRebuildService, TaskAndVersionService, TaskBindingService, TemplateDefinitionRepository, TemplateVersionRepository, WorkspaceQueryProjection |
| [OOS_PC_RPT_TMPL_VERSION](#oos_pc_rpt_tmpl_version) | 模板完整版本 | V3 | 16 | CalcAndValidateService, CatalogResourceRepository, FetchProfileRepository, OfflineTemplateRebuildService, TaskBindingService, TemplateDefinitionRepository, TemplateRepository, TemplateVersionRepository, WorkspaceQueryProjection |
| [OOS_PC_RPT_VERSION_EXT](#oos_pc_rpt_version_ext) | 监审数据版本扩展 | V3 | 11 | FetchProfileRepository, MaterialContextReader, OfflineTemplateRebuildService, TaskAndVersionService, TaskBindingService, WorkspaceQueryProjection |
| [OOS_PC_SOURCE_INDEX](#oos_pc_source_index) | 监审成本调查表目录设置表 | V1 | 24 | CalcAndValidateService, ExcelReadProjection, FetchProfileRepository, OfflineTemplateRebuildService, PeriodResolver, TaskBindingService, TemplateDefinitionRepository, WorkspaceQueryProjection |
| [OOS_PC_SOURCE_IND_REL_UNIT](#oos_pc_source_ind_rel_unit) | 监审成本调查表上报状态记录表 | V1 | 27 | AsyncJobRepository, AuditLogRepository, CalcAndValidateService, ExcelReadProjection, MaterialContextReader, MaterialFillService, MaterialInstanceRepository, OfflineTemplateRebuildService, PeriodResolver, TaskAndVersionService, TaskBindingService, UnitAggregationService, WorkspaceQueryProjection |
| [OOS_PC_SPEC_ASSET_CARD](#oos_pc_spec_asset_card) | 特殊资产卡片明细记录表 | V1 | 148 | CustomTypeRepository, EntityDataRepository, TaskBindingService, WorkspaceQueryProjection |
| [SYS_MOCK_ORG](#sys_mock_org) | 模拟组织机构树（支持汇总当天关系、上下级混选拦截与上级代填下级校验） | V1 | 10 | MockOrgAdapter, OrgNode, TaskAndVersionService, TaskBindingService |
| [SYS_MOCK_ORG_TRANSFER](#sys_mock_org_transfer) |  | V5 | 9 | — |
| [SYS_MOCK_USER](#sys_mock_user) | 模拟用户、所属单位、岗位角色(FILLER/AUDITOR/REVIEWER)及菜单访问权限 | V1 | 7 | MockMenuAuthAdapter |

## 表结构

### OOS_PC_ACCOUNT_ENTITY_REL

监审会计主体相关性设置表 - 保留会计主体及账套业务列 按资料实例保存独立申报记录

- 主键：`ACC_ENT_REL_GID`
- 索引：`IDX_ACC_ENT_INST_PERIOD(REL_UNIT_GID,BLOCK_KEY,PERIOD_KEY) WHERE REL_UNIT_GID IS NOT NULL`；`UNIQUE UK_ACC_ENT_RECORD(REL_UNIT_GID,BLOCK_KEY,PERIOD_KEY,RECORD_KEY)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `ACC_ENT_REL_GID` | NUMERIC(19) | V1 | 沿用记录唯一编码的业务含义 用于本实体申报或原流程；原说明 非空 主健 |
| `IS_MAIN_BIZ_POWER` | NUMERIC(2) | V1 | 沿用是否主营业务的业务含义 用于本实体申报或原流程；原说明 对应 是否以成品油管输（天然气、原油）为主营业务 |
| `ACCT_BOOK_USED_NAME` | VARCHAR(200) | V1 | 沿用账套曾用名的业务含义 用于本实体申报或原流程 |
| `COST_RELA` | NUMERIC(2) | V1 | 沿用成本相关性的业务含义 用于本实体申报或原流程；原说明 先留着，管网目前不用 |
| `IS_ASSET_VE_RED` | NUMERIC(2) | V1 | 沿用是否资产核减的业务含义 用于本实体申报或原流程；原说明 先留着，管网目前不用 |
| `IS_COST_VE_RED` | NUMERIC(2) | V1 | 沿用是否成本核减的业务含义 用于本实体申报或原流程；原说明 先留着，管网目前不用 |
| `CO_CODE` | VARCHAR(50) | V1 | 沿用网省代码的业务含义 用于本实体申报或原流程；原说明 先留着，管网目前不用 |
| `ACC_BOOK_CODE` | VARCHAR(50) | V1 | 沿用账簿编号的业务含义 用于本实体申报或原流程 |
| `ACC_BOOK_NAME` | VARCHAR(200) | V1 | 沿用账簿名称的业务含义 用于本实体申报或原流程；原说明 会计主体名称 |
| `ACC_BOO_NAME` | VARCHAR(200) | V1 | 沿用账套名称的业务含义 用于本实体申报或原流程；原说明 会计账套名称 |
| `ACTI_TIME` | TIMESTAMPTZ | V1 | 沿用启用时间的业务含义 用于本实体申报或原流程 |
| `STOP_TIME` | TIMESTAMPTZ | V1 | 沿用停用时间的业务含义 用于本实体申报或原流程 |
| `PAR_GROU_ACC` | VARCHAR(200) | V1 | 沿用所属上级集团账户的业务含义 用于本实体申报或原流程；原说明 上级公司 |
| `ACCT_ENTITY_BIZ_SCOPE` | VARCHAR(2000) | V1 | 沿用会计主体经营范围的业务含义 用于本实体申报或原流程 |
| `REMARK_ONE` | VARCHAR(4000) | V1 | 沿用备注1的业务含义 用于本实体申报或原流程 |
| `REMARK_TWO` | VARCHAR(4000) | V1 | 沿用备注2的业务含义 用于本实体申报或原流程 |
| `REMARK` | VARCHAR(4000) | V1 | 沿用备注的业务含义 用于本实体申报或原流程 |
| `TASK_ID` | NUMERIC(19) | V1 | 现有会计主体任务列 显式映射TASK_GID语义 不新增同义任务列 |
| `DATA_VERSION_GID` | NUMERIC(19) | V1 | 现有监审数据版本 与关联资料实例版本必须一致 |
| `ASSET_RELA` | NUMERIC(2) | V1 | 沿用资产相关性的业务含义 用于本实体申报或原流程；原说明 先留着，管网目前不用 |
| `FISC_YEA` | NUMERIC(4) | V1 | 业务会计年度 不自动替代报送期间PERIOD_KEY |
| `CURR_DETAIL_LEVEL` | VARCHAR(20) | V1 | 沿用当前明细层级的业务含义 用于本实体申报或原流程 |
| `USCI` | VARCHAR(100) | V1 | 沿用社会信用代码的业务含义 用于本实体申报或原流程 |
| `ACCT_ENTITY_NATURE` | NUMERIC(2) | V1 | 沿用会计主体性质的业务含义 用于本实体申报或原流程 |
| `IS_BASE_UNIT` | NUMERIC(2) | V1 | 沿用是否基本单位的业务含义 用于本实体申报或原流程 |
| `RESP_CENTER_NO` | VARCHAR(200) | V1 | 沿用责任中心编号的业务含义 用于本实体申报或原流程；原说明 新 |
| `SHLD_RATIO` | NUMERIC(10,4) | V1 | 沿用上级公司持股比例的业务含义 用于本实体申报或原流程；原说明 新 |
| `WORK_CONTENT` | VARCHAR(4000) | V1 | 沿用工作内容的业务含义 用于本实体申报或原流程；原说明 新 |
| `STATION_NM` | VARCHAR(200) | V1 | 沿用持有和运营的原油、成品油、天然气管道和储气库、LNG接收站名称的业务含义 用于本实体申报或原流程；原说明 新 |
| `COMP_ID` | VARCHAR(50) | V1 | 沿用原创建单位 审计归属 不替代SOURCE_COMP_ID编报单位 |
| `CRE_TIME` | TIMESTAMPTZ | V1 | 原记录创建时间 复制生成新物理记录时记录新创建事实 |
| `FOUNDER` | VARCHAR(50) | V1 | 原记录创建账号 与审批实际办理账号职责不同 |
| `LS_MODIFIER` | VARCHAR(50) | V1 | 原最后修改账号 逐次修改仍记CHANGE_LOG |
| `LAST_UP_TIME` | TIMESTAMPTZ | V1 | 原最后修改时间 不代替DATA_REV和ROW_REV并发协议；原说明 0 |
| `REL_UNIT_GID` | NUMERIC(19) | V2 | 定位资料实例 从其解析任务数据版本及编报单位 |
| `BLOCK_KEY` | VARCHAR(64) | V2 | 同资料内实体块隔离 不用SPEC_TYPE代替 |
| `RECORD_KEY` | VARCHAR(64) | V2 | 实例块内稳定申报记录身份 跨复制保持逻辑身份 |
| `PERIOD_KEY` | VARCHAR(64) | V2 | 报送期间 独立于原会计年度月份 |
| `ROW_REV` | NUMERIC(10) | V2 | 行修订用于并发定位 默认1 |
| `VALUE_STATE_JSON` | JSONB | V2 | 字段初始化 清空及允许的人工覆盖元数据 不代替物理业务列 |
| `LINEAGE_JSON` | JSONB | V2 | 直接来源 最近执行及复制关系 |

### OOS_PC_AUDIT_DATA_VERSION

监审数据版本表 - 复用监审数据版本及所属任务 父版本不未经核实当复制来源 冻结复制状态由VERSION_EXT承接

- 主键：`DATA_VERSION_GID`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `DATA_VERSION_GID` | NUMERIC(19) | V1 | 现有监审数据版本 与关联资料实例版本必须一致；原说明 非空 主健 |
| `MODEL_DATA_GID` | VARCHAR(36) | V1 | 沿用模型主键的业务含义 用于本实体申报或原流程 |
| `P_DATA_VERSION_GID` | NUMERIC(19) | V1 | 原父版本关系 实际复制来源需确认等价或写扩展字段 |
| `IS_DEFAULT` | NUMERIC(2) | V1 | 沿用是否默认的业务含义 用于本实体申报或原流程；原说明 记录优化经营项目数据版本表是否默认版本数据，包含：0否 ，1是 |
| `TASK_GID` | NUMERIC(19) | V1 | 现有任务身份 与资料目录及实例任务必须一致 |
| `DETAIL_DESC` | VARCHAR(500) | V1 | 沿用详细说明的业务含义 用于本实体申报或原流程 |
| `CAL_VERSION` | VARCHAR(50) | V1 | 沿用测算版本的业务含义 用于本实体申报或原流程 |
| `SETTLE_VERSION_NAME` | VARCHAR(500) | V1 | 沿用测算版本名称的业务含义 用于本实体申报或原流程 |
| `COMP_ID` | VARCHAR(50) | V1 | 沿用原创建单位 审计归属 不替代SOURCE_COMP_ID编报单位 |
| `CRE_TIME` | TIMESTAMPTZ | V1 | 原记录创建时间 复制生成新物理记录时记录新创建事实 |
| `FOUNDER` | VARCHAR(50) | V1 | 原记录创建账号 与审批实际办理账号职责不同 |
| `LS_MODIFIER` | VARCHAR(50) | V1 | 原最后修改账号 逐次修改仍记CHANGE_LOG |
| `LAST_UP_TIME` | TIMESTAMPTZ | V1 | 原最后修改时间 不代替DATA_REV和ROW_REV并发协议 |
| `AUDIT_VERSION_TYPE` | NUMERIC(2) | V1 | 沿用监审版本类型的业务含义 用于本实体申报或原流程；原说明 记录电价成本分析监审版本类型，代码值0监审版本，代码值1核价版本 |
| `COMPANY_CODE` | VARCHAR(50) | V1 | 沿用网省编码的业务含义 用于本实体申报或原流程 |
| `MAP_STATE` | NUMERIC(2) | V1 | 沿用映射状态的业务含义 用于本实体申报或原流程；原说明 记录优化经营项目核价数据版本对应目标测算系统的模型映射状态，代码值0取消，代码值1启用 |
| `STRATEGY_TYPE` | NUMERIC(2) | V1 | 沿用策略类型的业务含义 用于本实体申报或原流程；原说明 用于优化经营项目核价版本数据查看权限的共享策略类型，代码值0管理范围，代码值1组织 |
| `BATCH_NO` | VARCHAR(50) | V1 | 沿用批次号的业务含义 用于本实体申报或原流程 |

### OOS_PC_AUDIT_SPEC_CERTS

特殊凭证明细账记录表 - 保留特殊凭证物理业务列 不用凭证号作为跨资料全局记录键

- 主键：`AUDIT_SPEC_CERTS_GID`
- 索引：`IDX_SPEC_CERTS_INST_PERIOD(REL_UNIT_GID,BLOCK_KEY,PERIOD_KEY) WHERE REL_UNIT_GID IS NOT NULL`；`IDX_SPEC_CERTS_DOCNO(REL_UNIT_GID,BLOCK_KEY,DOCUMENT_NO) WHERE REL_UNIT_GID IS NOT NULL`；`UNIQUE UK_SPEC_CERTS_RECORD(REL_UNIT_GID,BLOCK_KEY,PERIOD_KEY,RECORD_KEY)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `AUDIT_SPEC_CERTS_GID` | NUMERIC(19) | V1 | 沿用特殊凭证明细记录表主键的业务含义 用于本实体申报或原流程；原说明 非空 主健 |
| `TASK_GID` | NUMERIC(19) | V1 | 现有任务身份 与资料目录及实例任务必须一致 |
| `DATA_VERSION_GID` | NUMERIC(19) | V1 | 现有监审数据版本 与关联资料实例版本必须一致 |
| `SPEC_TYPE` | NUMERIC(4) | V1 | 沿用特殊业务类别 用于业务筛选 不能替代实例及块隔离；原说明 特殊凭证类型枚举（对应成本调查表的明细账申报表做编码） |
| `COMPID` | VARCHAR(50) | V1 | 实体业务所属单位内部ID 与实例编报单位分别维护；原说明 明细账字段 |
| `COMP_CODE` | VARCHAR(60) | V1 | 业务所属单位代码 不是资料实例编报身份；原说明 明细账字段 |
| `COMP_NAME` | VARCHAR(150) | V1 | 沿用单位名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `FISC_YEA` | NUMERIC(4) | V1 | 业务会计年度 不自动替代报送期间PERIOD_KEY；原说明 明细账字段 |
| `FISC_MONTH` | NUMERIC(10) | V1 | 业务会计月份或期间 不与报送期间混用；原说明 明细账字段 |
| `DOCUMENT_NO` | VARCHAR(500) | V1 | 业务凭证编号 组合键须含实际业务范围 不作全局记录键；原说明 明细账字段 |
| `CERT_DATE` | TIMESTAMPTZ | V1 | 沿用凭证日期的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `LOAN_SIGN` | VARCHAR(50) | V1 | 沿用借贷方向的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `ENTRY_SUMY` | VARCHAR(2000) | V1 | 沿用摘要的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `RESP_CENTER_NO` | VARCHAR(200) | V1 | 沿用责任中心编码的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `RESP_CENTER_NAME` | VARCHAR(2000) | V1 | 沿用责任中心名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `SUB_CODE` | VARCHAR(200) | V1 | 沿用科目编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `SUB_NAME` | VARCHAR(2000) | V1 | 沿用科目名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `LEDGER_TYPE` | VARCHAR(200) | V1 | 沿用台账类别的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `LEDGER_TYPE_NAME` | VARCHAR(2000) | V1 | 沿用台账类别名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `LEDGER_CODE` | VARCHAR(200) | V1 | 沿用台账编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `LEDGER_NAME` | VARCHAR(2000) | V1 | 沿用台帐名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `CON_COMP_CODE` | VARCHAR(200) | V1 | 沿用往来单位编码的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `CON_COMP_NAME` | VARCHAR(2000) | V1 | 沿用往来单位名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `ACCOUNTS_TYPE` | VARCHAR(200) | V1 | 沿用核算类别的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `ACCOUNTS_TYPE_NAME` | VARCHAR(2000) | V1 | 沿用核算类别名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `ACCOUNTS_CODE` | VARCHAR(200) | V1 | 沿用核算编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `ACCOUNTS_NAME` | VARCHAR(2000) | V1 | 沿用核算名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `PRODUCT_CODE` | VARCHAR(200) | V1 | 沿用产品编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `PRODUCT_NAME` | VARCHAR(2000) | V1 | 沿用产品名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `DPT_CODE` | VARCHAR(200) | V1 | 沿用部门编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `DPT_NM` | VARCHAR(2000) | V1 | 沿用部门名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `COST_CENTER_CODE` | VARCHAR(200) | V1 | 沿用成本中心编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `COST_CEN_NAM` | VARCHAR(2000) | V1 | 沿用成本中心名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `CASH_FLOW_CODE` | VARCHAR(200) | V1 | 沿用现金流量编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `CASH_FLOW` | VARCHAR(2000) | V1 | 沿用现金流量名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `ORI_DOCUMENT_NO` | VARCHAR(500) | V1 | 沿用原始编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `ASSET_IMPAIR_PROV_CODE` | VARCHAR(200) | V1 | 沿用资产减值准备编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `ASSET_IMPAIR_PROV` | VARCHAR(2000) | V1 | 沿用资产减值准备的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `CHANGE_REASON_CODE` | VARCHAR(200) | V1 | 沿用增减变动原因编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `CHANGE_REASON` | VARCHAR(2000) | V1 | 沿用增减变动原因的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `OE_CHANGE_CODE` | VARCHAR(200) | V1 | 沿用所有者权益变动编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `OE_CHANGE` | VARCHAR(2000) | V1 | 沿用所有者权益变动的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `STAFF_FORM_CODE` | VARCHAR(200) | V1 | 沿用用工类型编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `STAFF_FORM` | VARCHAR(2000) | V1 | 沿用用工类型的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `TAX_SOURCE_CODE` | VARCHAR(200) | V1 | 沿用税源属地编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `TAX_SOURCE` | VARCHAR(2000) | V1 | 沿用税源属地的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `SECUR_CHAR_CODE` | VARCHAR(200) | V1 | 沿用安全生产费用编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `SECUR_CHAR` | VARCHAR(2000) | V1 | 沿用安全生产费用的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `VA_TAX_NO` | VARCHAR(200) | V1 | 沿用增值税税率编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `VA_TAX_RATE` | VARCHAR(2000) | V1 | 沿用增值税税率的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `CONTRACT_NO` | VARCHAR(200) | V1 | 沿用合同名称编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `CON_NAME` | VARCHAR(2000) | V1 | 沿用合同名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `OTH_OPE_PRJ` | VARCHAR(200) | V1 | 沿用其他业务项目编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `OTH_OPE_PRJ_NAME` | VARCHAR(2000) | V1 | 沿用其他业务项目的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `FUND_FLOW_CODE` | VARCHAR(200) | V1 | 沿用资金流向编号的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `FUND_FLOW_NAME` | VARCHAR(2000) | V1 | 沿用资金流向的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `BI_TYPE` | VARCHAR(200) | V1 | 沿用业务类型的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `BI_TYPE_NAME` | VARCHAR(2000) | V1 | 沿用业务类型名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `INFRA_PRJ` | VARCHAR(200) | V1 | 沿用基建项目的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `INFRA_PRJ_NAME` | VARCHAR(2000) | V1 | 沿用基建项目名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `RES_PRJ` | VARCHAR(200) | V1 | 沿用科研项目的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `RES_PRJ_NAME` | VARCHAR(2000) | V1 | 沿用科研项目名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `RES_INSTITUTE` | VARCHAR(200) | V1 | 沿用科研机构的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `RES_INSTITUTE_NAME` | VARCHAR(2000) | V1 | 沿用科研机构名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `DEBIT_AMT` | NUMERIC(19,2) | V1 | 沿用借方金额的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `C_AMT_INCURR` | NUMERIC(19,2) | V1 | 沿用贷方金额的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `DEBIT_QUANTITY` | NUMERIC(19,2) | V1 | 沿用借方数量的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `CREDIT_QUANTITY` | NUMERIC(19,2) | V1 | 沿用贷方数量的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `PREPARED_BY` | VARCHAR(500) | V1 | 沿用制单的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `REVIEWER` | VARCHAR(500) | V1 | 沿用复核的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `BOOK_KEEPER` | VARCHAR(500) | V1 | 沿用记账的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `AUDIT_PRJ_ID` | VARCHAR(200) | V1 | 沿用成本监审项目编码的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `AUDIT_PRJ_NAME` | VARCHAR(2000) | V1 | 沿用成本监审项目名称的业务含义 用于本实体申报或原流程；原说明 明细账字段 |
| `RELA_TYPE` | VARCHAR(200) | V1 | 沿用关联交易类型的业务含义 用于本实体申报或原流程；原说明 特殊凭证 手工填写字段 |
| `RELATIONSHIP` | VARCHAR(2000) | V1 | 沿用与本企业关系的业务含义 用于本实体申报或原流程；原说明 特殊凭证 手工填写字段 |
| `OPPOS_UNIT` | VARCHAR(200) | V1 | 沿用企业名称的业务含义 用于本实体申报或原流程；原说明 特殊凭证 手工填写字段 |
| `IS_AUDIT` | VARCHAR(2000) | V1 | 沿用业务是否监审范围内的业务含义 用于本实体申报或原流程；原说明 特殊凭证 手工填写字段 |
| `FUNDS_TYPE` | VARCHAR(200) | V1 | 沿用不应剔除资金类型的业务含义 用于本实体申报或原流程；原说明 特殊凭证 手工填写字段 |
| `CONTENT` | VARCHAR(2000) | V1 | 沿用补助内容的业务含义 用于本实体申报或原流程；原说明 特殊凭证 手工填写字段 |
| `AMT` | NUMERIC(19,2) | V1 | 沿用补助金额的业务含义 用于本实体申报或原流程；原说明 特殊凭证 手工填写字段 |
| `REASON` | VARCHAR(4000) | V1 | 沿用理由的业务含义 用于本实体申报或原流程；原说明 特殊凭证 手工填写字段 |
| `REMARK` | VARCHAR(4000) | V1 | 沿用备注的业务含义 用于本实体申报或原流程；原说明 特殊凭证 手工填写字段 |
| `SHARE_RATIO` | NUMERIC(19,4) | V1 | 沿用分摊比例的业务含义 用于本实体申报或原流程；原说明 202604新增 |
| `SHARE_DEBIT_AMT` | NUMERIC(19,2) | V1 | 沿用分摊借方金额的业务含义 用于本实体申报或原流程；原说明 202604新增 |
| `SHARE_C_AMT_INCURR` | NUMERIC(19,2) | V1 | 沿用分摊贷方金额的业务含义 用于本实体申报或原流程；原说明 202604新增 |
| `FOUNDER` | VARCHAR(50) | V1 | 原记录创建账号 与审批实际办理账号职责不同 |
| `CRE_TIME` | TIMESTAMPTZ | V1 | 原记录创建时间 复制生成新物理记录时记录新创建事实 |
| `LS_MODIFIER` | VARCHAR(50) | V1 | 原最后修改账号 逐次修改仍记CHANGE_LOG |
| `LAST_UP_TIME` | TIMESTAMPTZ | V1 | 原最后修改时间 不代替DATA_REV和ROW_REV并发协议 |
| `REL_UNIT_GID` | NUMERIC(19) | V2 | 定位资料实例 从其解析任务数据版本及编报单位 |
| `BLOCK_KEY` | VARCHAR(64) | V2 | 同资料内实体块隔离 不用SPEC_TYPE代替 |
| `RECORD_KEY` | VARCHAR(64) | V2 | 实例块内稳定申报记录身份 跨复制保持逻辑身份 |
| `PERIOD_KEY` | VARCHAR(64) | V2 | 报送期间 独立于原会计年度月份 |
| `ROW_REV` | NUMERIC(10) | V2 | 行修订用于并发定位 默认1 |
| `VALUE_STATE_JSON` | JSONB | V2 | 字段初始化 清空及允许的人工覆盖元数据 不代替物理业务列 |
| `LINEAGE_JSON` | JSONB | V2 | 直接来源 最近执行及复制关系 |

### OOS_PC_AUDIT_TASKS

监审任务 - 复用监审任务 身份 监审起止年度及归档状态 不另建任务主表

- 主键：`TASK_GID`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `TASK_GID` | NUMERIC(19) | V1 | 现有任务身份 与资料目录及实例任务必须一致；原说明 非空 主健 |
| `SYS_PARAM_GID` | NUMERIC(19) | V1 | 沿用成本监审业务参数表主键的业务含义 用于本实体申报或原流程；原说明 电价成本分析业务参数表主键，保存监审任务对应测算模型主键信息编号 |
| `TASK_TITLE` | VARCHAR(1000) | V1 | 沿用任务标题的业务含义 用于本实体申报或原流程 |
| `IS_ENABLED` | NUMERIC(2) | V1 | 沿用是否启用的业务含义 用于本实体申报或原流程；原说明 代码值0否，代码值1是 |
| `STOP_DATE` | TIMESTAMPTZ | V1 | 沿用停止日期的业务含义 用于本实体申报或原流程 |
| `IS_REFERENCE` | NUMERIC(2) | V1 | 沿用是否引用的业务含义 用于本实体申报或原流程；原说明 代码值0否，代码值1是 |
| `IS_DEFAULT` | NUMERIC(2) | V1 | 沿用是否默认的业务含义 用于本实体申报或原流程；原说明 代码值0否，代码值1是 |
| `START_YEAR` | NUMERIC(4) | V1 | 沿用开始年份的业务含义 用于本实体申报或原流程 |
| `END_YEAR` | NUMERIC(4) | V1 | 沿用结束年份的业务含义 用于本实体申报或原流程 |
| `IS_DELETE` | NUMERIC(2) | V1 | 沿用是否删除的业务含义 用于本实体申报或原流程；原说明 代码值0否，代码值1是 |
| `VERSION_ID` | NUMERIC(10) | V1 | 沿用版本号的业务含义 用于本实体申报或原流程 |
| `ARCHIVAL_STATUS` | NUMERIC(2) | V1 | 沿用归档状态的业务含义 用于本实体申报或原流程；原说明 代码值0未归档，代码值1已归档 |
| `COMP_ID` | VARCHAR(50) | V1 | 沿用原创建单位 审计归属 不替代SOURCE_COMP_ID编报单位 |
| `CRE_TIME` | TIMESTAMPTZ | V1 | 原记录创建时间 复制生成新物理记录时记录新创建事实 |
| `FOUNDER` | VARCHAR(50) | V1 | 原记录创建账号 与审批实际办理账号职责不同 |
| `LS_MODIFIER` | VARCHAR(50) | V1 | 原最后修改账号 逐次修改仍记CHANGE_LOG |
| `LAST_UP_TIME` | TIMESTAMPTZ | V1 | 原最后修改时间 不代替DATA_REV和ROW_REV并发协议 |
| `PERIOD_TYPE` | VARCHAR(16) | V13 | 任务周期类型 YEAR=年度（本期唯一开放值），QUARTER/MONTH 仅枚举预留；解析器对非 YEAR 报错不回退 |

### OOS_PC_AUDIT_TASK_SCOPE

监审任务范围 - 复用任务单位范围 下发和锁定 资料编报范围另由MATERIAL_SCOPE限定

- 主键：`TASK_SCOPE_GID`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `TASK_SCOPE_GID` | NUMERIC(19) | V1 | 沿用监审任务单位范围设置表的主键的业务含义 用于本实体申报或原流程；原说明 非空 主健 |
| `TASK_GID` | NUMERIC(19) | V1 | 现有任务身份 与资料目录及实例任务必须一致 |
| `IS_PUBLISH` | NUMERIC(2) | V1 | 沿用是否发布的业务含义 用于本实体申报或原流程；原说明 代码值0否，代码值1是 |
| `SOURCE_COMP_ID` | VARCHAR(50) | V1 | 沿用上报单位代码的业务含义 用于本实体申报或原流程 |
| `STOP_DATE` | TIMESTAMPTZ | V1 | 沿用停止日期的业务含义 用于本实体申报或原流程 |
| `IS_DELETE` | NUMERIC(2) | V1 | 沿用是否删除的业务含义 用于本实体申报或原流程；原说明 代码值0否，代码值1是 |
| `VERSION_ID` | NUMERIC(10) | V1 | 沿用版本号的业务含义 用于本实体申报或原流程 |
| `COMP_ID` | VARCHAR(50) | V1 | 沿用原创建单位 审计归属 不替代SOURCE_COMP_ID编报单位 |
| `CRE_TIME` | TIMESTAMPTZ | V1 | 原记录创建时间 复制生成新物理记录时记录新创建事实 |
| `FOUNDER` | VARCHAR(50) | V1 | 原记录创建账号 与审批实际办理账号职责不同 |
| `LS_MODIFIER` | VARCHAR(50) | V1 | 原最后修改账号 逐次修改仍记CHANGE_LOG |
| `LAST_UP_TIME` | TIMESTAMPTZ | V1 | 原最后修改时间 不代替DATA_REV和ROW_REV并发协议 |
| `IS_LOCKED` | NUMERIC(2) | V1 | 沿用是否锁定的业务含义 用于本实体申报或原流程；原说明 代码值0否，代码值1是 |

### OOS_PC_RPT_APPROVAL_ACTION

审批动作事实 - 逐次追加 保存真实PASS及受审快照 资格由事实和当前修订派生

- 主键：`ACTION_GID`
- 索引：`UNIQUE UK_RPT_ACTION_REQ(REL_UNIT_GID,REQUEST_ID)`；`IDX_RPT_ACTION_ROUND(ROUND_GID,ACTION_TYPE)`；`IDX_RPT_APPR_ACT_ROUND_TYPE(ROUND_GID,ACTION_TYPE,ACTION_GID DESC)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `ACTION_GID` | NUMERIC(19) | V3 | 动作主键 资格可引用此ID |
| `ROUND_GID` | NUMERIC(19) | V3 | 所属统一轮次 |
| `REL_UNIT_GID` | NUMERIC(19) | V3 | 资料实例 冗余便于查询且须与轮次一致 |
| `REQUEST_ID` | VARCHAR(64) | V3 | 幂等办理请求ID |
| `REQUEST_HASH` | VARCHAR(64) | V3 | 幂等请求正文HASH 防止同ID换参数 |
| `ACTION_TYPE` | VARCHAR(32) | V3 | SUBMIT MGMT_AUDIT_PASS MGMT_REVIEW_PASS LEGAL_AUDIT_PASS RETURN等 |
| `FROM_NODE` | VARCHAR(32) | V3 | 实际办理前节点 |
| `TO_NODE` | VARCHAR(32) | V3 | 实际办理后节点 |
| `ACTOR` | VARCHAR(50) | V3 | 实际办理账号 不使用可能溢出的NUMERIC旧摘要字段 |
| `ACTED_AT` | TIMESTAMPTZ | V3 | 动作服务端时间 |
| `REASON` | VARCHAR(2000) | V3 | 退回或特殊操作原因 |
| `REVIEWED_SNAPSHOT_JSON` | JSONB | V3 | 该动作不可变受审快照 含整表及全部块修订与声明 |
| `POLICY_SNAPSHOT_JSON` | JSONB | V3 | 采用的岗位及准入制度版本 历史解释依据 |

### OOS_PC_RPT_APPROVAL_ROUND

资料统一审批轮次 - 同资料所有受审块共享轮次与节点 不把摘要当审批事实

- 主键：`ROUND_GID`
- 索引：`UNIQUE UK_RPT_ROUND_NO(REL_UNIT_GID,ROUND_NO)`；`UNIQUE UK_RPT_ROUND_OPEN(REL_UNIT_GID) WHERE ROUND_STATE = 'OPEN'`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `ROUND_GID` | NUMERIC(19) | V3 | 轮次主键 |
| `REL_UNIT_GID` | NUMERIC(19) | V3 | 整张资料实例 |
| `ROUND_NO` | NUMERIC(10) | V3 | 实例内轮次序号 |
| `REPORT_BASIS` | VARCHAR(16) | V3 | 首次提报后固定MANAGEMENT或LEGAL |
| `PROCESS_NODE` | VARCHAR(32) | V3 | 当前统一节点 如MGMT_FILL LEGAL_AUDIT |
| `ROUND_STATE` | VARCHAR(16) | V3 | OPEN CLOSED INVALIDATED |
| `ROUND_REV` | NUMERIC(10) | V3 | 节点及并发办理修订 |
| `SNAPSHOT_JSON` | JSONB | V3 | 本轮最近提报受审范围及模板绑定整表块修订 完整性 声明 |
| `CLOSED_AT` | TIMESTAMPTZ | V3 | 本轮关闭或失效时间 退回旧轮次INVALIDATED并新建无PASS轮次 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_ASYNC_JOB

大明细异步作业表（导入/导出/取数/汇总进度追踪与结果回查）

- 主键：`JOB_GID`
- 索引：`IDX_RPT_ASYNC_JOB_TASK(TASK_GID,JOB_STATE,CRE_TIME DESC)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `JOB_GID` | NUMERIC(19) | V3 |  |
| `TASK_GID` | NUMERIC(19) | V3 |  |
| `REL_UNIT_GID` | NUMERIC(19) | V3 |  |
| `EXEC_GID` | NUMERIC(19) | V3 |  |
| `JOB_TYPE` | VARCHAR(32) | V3 |  |
| `JOB_STATE` | VARCHAR(24) | V3 |  |
| `TOTAL_ROWS` | NUMERIC(10) | V3 |  |
| `PROCESSED_ROWS` | NUMERIC(10) | V3 |  |
| `PROGRESS_PCT` | NUMERIC(4) | V3 |  |
| `PAYLOAD_JSON` | JSONB | V3 |  |
| `RESULT_JSON` | JSONB | V3 |  |
| `ERROR_MESSAGE` | VARCHAR(2000) | V3 |  |
| `STARTED_AT` | TIMESTAMPTZ | V3 |  |
| `FINISHED_AT` | TIMESTAMPTZ | V3 |  |
| `CRE_TIME` | TIMESTAMPTZ | V3 |  |
| `FOUNDER` | VARCHAR(50) | V3 |  |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 |  |
| `LS_MODIFIER` | VARCHAR(50) | V3 |  |

### OOS_PC_RPT_BOUND_FIELD

实体及查询字段快照 - 保存ENTITY物理映射或QUERY返回列快照 不与公共明细JSON业务字段混存

- 主键：`BOUND_FIELD_GID`
- 索引：`UNIQUE UK_RPT_BOUND_FIELD_KEY(TMPL_VERSION_GID,BLOCK_KEY,FIELD_KEY)`；`UNIQUE UK_RPT_BOUND_FIELD_CODE(TMPL_VERSION_GID,BLOCK_KEY,FIELD_CODE)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `BOUND_FIELD_GID` | NUMERIC(19) | V3 | 绑定字段定义主键 |
| `TMPL_VERSION_GID` | NUMERIC(19) | V3 | 模板版本 |
| `BLOCK_KEY` | VARCHAR(64) | V3 | 实体或查询块 |
| `FIELD_KEY` | VARCHAR(64) | V3 | 系统稳定字段身份 |
| `FIELD_CODE` | VARCHAR(128) | V3 | 当前显示业务码 ENTITY编码来自目录 |
| `FIELD_NAME` | VARCHAR(200) | V3 | 字段显示名称 |
| `DATA_TYPE` | VARCHAR(32) | V3 | 目录业务类型 不可突破物理类型 |
| `STORAGE_PATH` | VARCHAR(200) | V3 | 登记实体物理列或查询返回字段 |
| `SORT_NO` | NUMERIC(10) | V3 | 字段显示顺序 |
| `PHYSICAL_SCHEMA_JSON` | JSONB | V3 | 目录版本 类型 长度 总位数 小数位及物理必填快照 |
| `FIELD_CONFIG_JSON` | JSONB | V3 | 版本化显示 查询 导出 默认和编辑属性 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_CHANGE_LOG

业务及配置变更审计 - 保留人工修改 删除 清空 覆盖及配置变更前后值 日志与业务同事务

- 主键：`CHANGE_GID`
- 索引：`IDX_RPT_CHANGE_LOG_INST(REL_UNIT_GID,BLOCK_KEY,ACTED_AT DESC)`；`IDX_RPT_CHANGE_LOG_TASK_TIME(TASK_GID,ACTED_AT DESC)`；`IDX_RPT_CHG_LOG_ACTED_AT(ACTED_AT DESC)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `CHANGE_GID` | NUMERIC(19) | V3 | 变更事件主键 |
| `TASK_GID` | NUMERIC(19) | V3 | 业务变更必填 通用模板变更可为空 |
| `REL_UNIT_GID` | NUMERIC(19) | V3 | 资料实例业务变更必填 |
| `EXEC_GID` | NUMERIC(19) | V3 | 批量或运行变更的执行记录 |
| `OBJECT_TYPE` | VARCHAR(32) | V3 | DIM_DATA DTL_DATA ENTITY TEMPLATE BINDING DECLARATION FREEZE等 |
| `OBJECT_KEY` | VARCHAR(200) | V3 | 目标主键或稳定复合定位 |
| `BLOCK_KEY` | VARCHAR(64) | V3 | 所属块 |
| `FIELD_KEY` | VARCHAR(64) | V3 | 单字段变更时填写 行级或配置可为空 |
| `CHANGE_TYPE` | VARCHAR(32) | V3 | INSERT UPDATE DELETE CLEAR MANUAL_OVERRIDE MIGRATE等 |
| `BEFORE_JSON` | JSONB | V3 | 变更前类型化业务值 删除需保存被删记录解释 |
| `AFTER_JSON` | JSONB | V3 | 变更后类型化业务值 删除为空 |
| `ACTOR` | VARCHAR(50) | V3 | 实际操作账号 |
| `ACTED_AT` | TIMESTAMPTZ | V3 | 操作服务端时间 |
| `REASON` | VARCHAR(2000) | V3 | 覆盖或受控操作依据 |
| `PERIOD_KEY` | VARCHAR(64) | V13 | 业务变更所属期间；配置类事件可为空 |

### OOS_PC_RPT_CUSTOM_TYPE



- 主键：`TYPE_GID`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `TYPE_GID` | BIGINT | V5 |  |
| `TYPE_CODE` | VARCHAR(64) | V5 |  |
| `TYPE_NAME` | VARCHAR(128) | V5 |  |
| `TABLE_TYPE` | VARCHAR(32) | V5 |  |
| `STORAGE_MODE` | VARCHAR(32) | V5 |  |
| `RESOURCE_GID` | BIGINT | V5 |  |
| `DESCRIPTION` | VARCHAR(500) | V5 |  |
| `IS_BUILTIN` | SMALLINT | V5 |  |
| `CRE_TIME` | TIMESTAMPTZ | V5 |  |
| `FOUNDER` | VARCHAR(64) | V5 |  |

### OOS_PC_RPT_DIM_DATA

公共维度业务行 - 按固定项目 期间和其他维度保存一行业务属性 多个值字段同包JSON

- 主键：`DIM_DATA_GID`
- 索引：`UNIQUE UK_RPT_DIM_DATA_BIZ(REL_UNIT_GID,BLOCK_KEY,ITEM_KEY,PERIOD_KEY,DIM_KEY)`；`UNIQUE UK_RPT_DIM_DATA_REC(REL_UNIT_GID,BLOCK_KEY,RECORD_KEY)`；`IDX_RPT_DIM_DATA_SCOPE(REL_UNIT_GID,BLOCK_KEY,PERIOD_KEY)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `DIM_DATA_GID` | NUMERIC(19) | V3 | 物理行主键 复制及归集生成新值 |
| `REL_UNIT_GID` | NUMERIC(19) | V3 | 权威资料实例 解析任务版本编报单位 |
| `BLOCK_KEY` | VARCHAR(64) | V3 | 所属维度块 |
| `RECORD_KEY` | VARCHAR(64) | V3 | 实例块内稳定记录身份 |
| `ITEM_KEY` | VARCHAR(64) | V3 | 稳定固定项目 无项目模板使用受控技术键 |
| `PERIOD_KEY` | VARCHAR(64) | V3 | 实际业务报送范围 固定年度表可用TASK_PERIOD |
| `DIM_KEY` | VARCHAR(128) | V3 | 其他维度规范键 无其他维度为NONE 超长用哈希并复核原文 |
| `DIMENSION_JSON` | JSONB | V3 | 其他维度原值 DIM_KEY生成及碰撞复核依据 |
| `DATA_JSON` | JSONB | V3 | 以当前版FIELD_CODE为键的业务值 不装上下文和模板固定属性 |
| `ROW_REV` | NUMERIC(10) | V3 | 行修订 默认1 实际改值才递增 |
| `VALUE_STATE_JSON` | JSONB | V3 | 按稳定字段身份记初始化 清空及人工覆盖元数据 |
| `LINEAGE_JSON` | JSONB | V3 | 生成方式 直接来源 执行及复制关系 不装全部历史 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_DIM_FIELD

公共维度字段定义 - 随模板版本冻结字段属性 不属于单位或监审数据版本

- 主键：`DIM_FIELD_GID`
- 索引：`UNIQUE UK_RPT_DIM_FIELD_KEY(TMPL_VERSION_GID,BLOCK_KEY,FIELD_KEY)`；`UNIQUE UK_RPT_DIM_FIELD_CODE(TMPL_VERSION_GID,BLOCK_KEY,FIELD_CODE)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `DIM_FIELD_GID` | NUMERIC(19) | V3 | 本版字段定义主键 |
| `TMPL_VERSION_GID` | NUMERIC(19) | V3 | 所属完整定义版本 |
| `BLOCK_KEY` | VARCHAR(64) | V3 | 所属数据块 |
| `FIELD_KEY` | VARCHAR(64) | V3 | 系统维护稳定字段身份 改码不变 |
| `FIELD_CODE` | VARCHAR(128) | V3 | 当前版业务字段码或JSON键 |
| `FIELD_NAME` | VARCHAR(200) | V3 | 显示名称及叶表头 |
| `DATA_TYPE` | VARCHAR(32) | V3 | 预置业务类型 NUMBER映射精确DECIMAL语义 |
| `SORT_NO` | NUMERIC(10) | V3 | 字段顺序 版式映射不能以其代替身份 |
| `FIELD_CONFIG_JSON` | JSONB | V3 | 类型限制 默认 控制 表头 显示及字典引用 |
| `FIELD_ROLE` | VARCHAR(32) | V3 | 维度列角色 ITEM_CODE ITEM_ATTR VALUE 项目码角色不可删除 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_DIM_ITEM

公共维度固定项目定义 - 保存平面固定项目及特殊格覆盖 不建立父子树和行用途

- 主键：`DIM_ITEM_GID`
- 索引：`UNIQUE UK_RPT_DIM_ITEM_KEY(TMPL_VERSION_GID,BLOCK_KEY,ITEM_KEY)`；`UNIQUE UK_RPT_DIM_ITEM_CODE(TMPL_VERSION_GID,BLOCK_KEY,ITEM_CODE)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `DIM_ITEM_GID` | NUMERIC(19) | V3 | 本版项目定义主键 |
| `TMPL_VERSION_GID` | NUMERIC(19) | V3 | 模板版本 |
| `BLOCK_KEY` | VARCHAR(64) | V3 | 维度块 |
| `ITEM_KEY` | VARCHAR(64) | V3 | 系统稳定项目身份 改码不变 |
| `ITEM_CODE` | VARCHAR(128) | V3 | 本版项目业务码 唯一权威值 |
| `SORT_NO` | NUMERIC(10) | V3 | 平面显示顺序 |
| `ITEM_ATTR_JSON` | JSONB | V3 | 动态固定属性 按固定属性FIELD_KEY存值 不重复项目码 |
| `CELL_CONFIG_JSON` | JSONB | V3 | 按FIELD_KEY保存特殊格属性差异 不存业务值 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_DTL_DATA

公共明细业务行 - 保存模板可配置业务字段 每条明细独立稳定身份 可按能力增删

- 主键：`DTL_DATA_GID`
- 索引：`IDX_RPT_DTL_DATA_SCOPE_SORT(REL_UNIT_GID,BLOCK_KEY,PERIOD_KEY,SORT_NO)`；`UNIQUE UK_RPT_DTL_DATA_REC(REL_UNIT_GID,BLOCK_KEY,PERIOD_KEY,RECORD_KEY)`；`IDX_RPT_DTL_DATA_PERIOD_KEY(PERIOD_KEY)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `DTL_DATA_GID` | NUMERIC(19) | V3 | 物理明细行主键 |
| `REL_UNIT_GID` | NUMERIC(19) | V3 | 资料实例 |
| `BLOCK_KEY` | VARCHAR(64) | V3 | 公共明细块 |
| `RECORD_KEY` | VARCHAR(64) | V3 | 块内稳定记录身份 不以资产号或行号替代 |
| `PERIOD_KEY` | VARCHAR(64) | V3 | 报送期间 与业务凭证月份分别维护 |
| `SORT_NO` | NUMERIC(10) | V3 | 明细显示顺序 |
| `DATA_JSON` | JSONB | V3 | 业务字段包 十进制为规范数字文本 |
| `ROW_REV` | NUMERIC(10) | V3 | 行修订 默认1 实际改值才递增 |
| `VALUE_STATE_JSON` | JSONB | V3 | 按稳定字段身份记初始化 清空及人工覆盖元数据 |
| `LINEAGE_JSON` | JSONB | V3 | 生成方式 直接来源 执行及复制关系 不装全部历史 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_DTL_FIELD

公共明细字段定义 - 随模板版本冻结字段属性 不属于单位或监审数据版本

- 主键：`DTL_FIELD_GID`
- 索引：`UNIQUE UK_RPT_DTL_FIELD_KEY(TMPL_VERSION_GID,BLOCK_KEY,FIELD_KEY)`；`UNIQUE UK_RPT_DTL_FIELD_CODE(TMPL_VERSION_GID,BLOCK_KEY,FIELD_CODE)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `DTL_FIELD_GID` | NUMERIC(19) | V3 | 本版字段定义主键 |
| `TMPL_VERSION_GID` | NUMERIC(19) | V3 | 所属完整定义版本 |
| `BLOCK_KEY` | VARCHAR(64) | V3 | 所属数据块 |
| `FIELD_KEY` | VARCHAR(64) | V3 | 系统维护稳定字段身份 改码不变 |
| `FIELD_CODE` | VARCHAR(128) | V3 | 当前版业务字段码或JSON键 |
| `FIELD_NAME` | VARCHAR(200) | V3 | 显示名称及叶表头 |
| `DATA_TYPE` | VARCHAR(32) | V3 | 预置业务类型 NUMBER映射精确DECIMAL语义 |
| `SORT_NO` | NUMERIC(10) | V3 | 字段顺序 版式映射不能以其代替身份 |
| `FIELD_CONFIG_JSON` | JSONB | V3 | 类型限制 默认 控制 表头 显示及字典引用 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_EXECUTION

统一执行记录 - 跟踪取数 计算 汇总 导入 导出 复制及迁移 执行成功不等于审批通过

- 主键：`EXEC_GID`
- 索引：`IDX_RPT_EXEC_REL_UNIT(REL_UNIT_GID,EXEC_KIND,EXEC_STATE)`；`IDX_RPT_EXEC_REL_KIND_TIME(REL_UNIT_GID,EXEC_KIND,EXEC_STATE,LAST_UP_TIME DESC)`；`UNIQUE UK_RPT_EXEC_REQ(TASK_GID,REQUEST_ID,PERIOD_KEY)`；`IDX_RPT_EXEC_PERIOD(TASK_GID,PERIOD_KEY)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `EXEC_GID` | NUMERIC(19) | V3 | 执行主键 |
| `TASK_GID` | NUMERIC(19) | V3 | 可信所属任务 |
| `REL_UNIT_GID` | NUMERIC(19) | V3 | 单实例执行时必填 版本复制及任务迁移可为空 |
| `MIGRATION_GID` | NUMERIC(19) | V3 | 采用迁移时关联任务级作业 |
| `BLOCK_KEY` | VARCHAR(64) | V3 | 单块执行必填 整表导出可为空 |
| `EXEC_KIND` | VARCHAR(24) | V3 | FETCH CALCULATE AGGREGATE VALIDATE IMPORT EXPORT COPY MIGRATE SAVE FREEZE |
| `REQUEST_ID` | VARCHAR(64) | V3 | 任务内幂等请求ID |
| `REQUEST_HASH` | VARCHAR(64) | V3 | 请求规范HASH 防止幂等ID复用变参 |
| `EXEC_STATE` | VARCHAR(24) | V3 | PREPARING PREVIEWED COMMITTED FAILED CANCELLED |
| `EXPECTED_CONTEXT_JSON` | JSONB | V3 | 目标及来源修订 节点 冻结 绑定 范围及操作者 预检重验依据 |
| `RUN_CONFIG_JSON` | JSONB | V3 | 本次方案规则接口及来源资格策略不可变快照 |
| `STAGE_HASH` | VARCHAR(64) | V3 | 全部暂存规范内容HASH 防止预检后改内容 |
| `EXPIRES_AT` | TIMESTAMPTZ | V3 | 预检有效期 具体时长为运行参数 |
| `RESULT_JSON` | JSONB | V3 | 增改清删数量 完整性或校验结果 不存十万行业务值 |
| `ERROR_JSON` | JSONB | V3 | 错误码及定位 失败不代表已改业务数据 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |
| `PERIOD_KEY` | VARCHAR(64) | V13 | 执行目标期间；整版本复制等任务级执行可为空 |

### OOS_PC_RPT_EXEC_SOURCE

执行来源及完整性 - 记录应纳入及实际来源快照 缺失也入库 不能只统计成功来源

- 主键：`EXEC_SOURCE_GID`
- 索引：`UNIQUE UK_RPT_EXEC_SRC(EXEC_GID,SOURCE_KEY)`；`IDX_RPT_EXEC_SOURCE_SRC_REL(SOURCE_REL_UNIT_GID)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `EXEC_SOURCE_GID` | NUMERIC(19) | V3 | 来源凭据行主键 |
| `EXEC_GID` | NUMERIC(19) | V3 | 目标执行记录 |
| `SOURCE_KEY` | VARCHAR(200) | V3 | 本执行来源唯一身份 实例块或接口批次 |
| `SOURCE_REL_UNIT_GID` | NUMERIC(19) | V3 | 来源为报表实例时填写 |
| `SOURCE_BLOCK_KEY` | VARCHAR(64) | V3 | 实际读取的来源块 |
| `SOURCE_STATE` | VARCHAR(24) | V3 | INCLUDED MISSING NO_BUSINESS FAILED |
| `SOURCE_SNAPSHOT_JSON` | JSONB | V3 | 来源轮次PASS动作 模板绑定整表块修订 或接口批次分页HASH |
| `MISSING_REASON` | VARCHAR(2000) | V3 | 缺失单位或不合格原因 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_EXEC_STAGE

执行暂存行 - 完整取回及校验后保存源行和变更行 提交前不可作为正式业务值读取

- 主键：`STAGE_GID`
- 索引：`UNIQUE UK_RPT_EXEC_STAGE_SEQ(EXEC_GID,SEQ_NO)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `STAGE_GID` | NUMERIC(19) | V3 | 暂存主键 |
| `EXEC_GID` | NUMERIC(19) | V3 | 所属执行 |
| `SEQ_NO` | NUMERIC(19) | V3 | 执行内稳定顺序 分页完整性及HASH排序 |
| `STAGE_KIND` | VARCHAR(16) | V3 | SOURCE或DELTA 区分来源和拟写变更 |
| `TARGET_REL_UNIT_GID` | NUMERIC(19) | V3 | 目标实例 迁移复制可覆盖多个目标 |
| `BLOCK_KEY` | VARCHAR(64) | V3 | 目标块 |
| `RECORD_KEY` | VARCHAR(64) | V3 | 拟操作记录身份 |
| `OPERATION` | VARCHAR(24) | V3 | INSERT UPDATE CLEAR_FIELDS DELETE 或元数据更新 |
| `PAYLOAD_JSON` | JSONB | V3 | 类型化源行或变更值 前修订 业务键及错误定位 |
| `PAYLOAD_HASH` | VARCHAR(64) | V3 | 本行内容HASH 汇入全执行HASH |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_FETCH_PLAN

接口取数方案 - 一个方案一个登记接口 块可多方案 映射不在块配置另存权威副本

- 主键：`FETCH_PLAN_GID`
- 索引：`UNIQUE UK_RPT_FETCH_PLAN_KEY(TMPL_VERSION_GID,BLOCK_KEY,PLAN_KEY)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `FETCH_PLAN_GID` | NUMERIC(19) | V3 | 本版取数方案主键 |
| `TMPL_VERSION_GID` | NUMERIC(19) | V3 | 模板版本 |
| `BLOCK_KEY` | VARCHAR(64) | V3 | 目标可写块 |
| `PLAN_KEY` | VARCHAR(64) | V3 | 跨版稳定方案身份 |
| `PLAN_NAME` | VARCHAR(200) | V3 | 方案显示名称 |
| `RESOURCE_GID` | NUMERIC(19) | V3 | 唯一接口契约资源版本 |
| `WRITE_STRATEGY` | VARCHAR(32) | V3 | FIELD_UPDATE CLEAR_FIELDS_WRITE CLEAR_DATA_WRITE SYNC_KEYS |
| `EMPTY_POLICY` | VARCHAR(16) | V3 | KEEP ERROR CLEAR_SCOPE |
| `PARAMS_JSON` | JSONB | V3 | 来源上下文或常量的参数映射 不覆盖可信身份 |
| `MATCH_FIELDS_JSON` | JSONB | V3 | 有序单键或组合业务键映射 不等于物理主键 |
| `MAPPINGS_JSON` | JSONB | V3 | 结果字段到稳定目标及显式单位换算 |
| `SCOPE_JSON` | JSONB | V3 | 可信实例块期间的可选生成子范围 只可缩小 |
| `PLAN_CONFIG_JSON` | JSONB | V3 | 分页大小 完整性契约及预检设置 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |
| `IS_DEFAULT` | NUMERIC(2) | V12 | 同版本同块唯一默认取数规则（1=默认），未绑定取数方案时按此规则执行 |

### OOS_PC_RPT_FETCH_PROFILE

取数方案主档（供监审数据版本绑定并统一路由各模板取数接口）

- 主键：`PROFILE_GID`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `PROFILE_GID` | NUMERIC(19) | V9 |  |
| `PROFILE_CODE` | VARCHAR(64) | V9 |  |
| `PROFILE_NAME` | VARCHAR(200) | V9 |  |
| `DESCRIPTION` | VARCHAR(1000) | V9 |  |
| `IS_ENABLED` | NUMERIC(2) | V9 |  |
| `CRE_TIME` | TIMESTAMPTZ | V9 |  |
| `FOUNDER` | VARCHAR(50) | V9 |  |
| `LAST_UP_TIME` | TIMESTAMPTZ | V9 |  |
| `LS_MODIFIER` | VARCHAR(50) | V9 |  |

### OOS_PC_RPT_FETCH_PROFILE_ITEM

取数方案路由明细（按模板主档+数据块指定该方案强制使用的取数规则）

- 主键：`PROFILE_ITEM_GID`
- 索引：`IDX_RPT_FETCH_PROFILE_ITEM_PROF(PROFILE_GID)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `PROFILE_ITEM_GID` | NUMERIC(19) | V9 |  |
| `PROFILE_GID` | NUMERIC(19) | V9 |  |
| `TMPL_GID` | NUMERIC(19) | V9 |  |
| `BLOCK_KEY` | VARCHAR(64) | V9 |  |
| `PLAN_KEY` | VARCHAR(64) | V9 |  |
| `EXTRA_PARAMS_JSON` | JSONB | V9 |  |
| `CRE_TIME` | TIMESTAMPTZ | V9 |  |
| `FOUNDER` | VARCHAR(50) | V9 |  |
| `LAST_UP_TIME` | TIMESTAMPTZ | V9 |  |
| `LS_MODIFIER` | VARCHAR(50) | V9 |  |

### OOS_PC_RPT_MATERIAL_SCOPE

资料编报单位范围 - 区分任务单位范围与每份资料适用单位 防止所有单位自动填所有资料

- 主键：`MATERIAL_SCOPE_GID`
- 索引：`UNIQUE UK_RPT_MATERIAL_SCOPE(BINDING_GID,SOURCE_COMP_ID)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `MATERIAL_SCOPE_GID` | NUMERIC(19) | V3 | 编报关系主键 |
| `BINDING_GID` | NUMERIC(19) | V3 | 任务资料绑定 |
| `SOURCE_COMP_ID` | VARCHAR(50) | V3 | 资料编报单位 必须在任务有效范围 |
| `IS_ACTIVE` | NUMERIC(2) | V3 | 当前是否需要该单位编报 默认1 |
| `IS_REQUIRED` | NUMERIC(2) | V3 | 该单位该资料是否必报 适用制度另配 |
| `SCOPE_REV` | NUMERIC(10) | V3 | 编报范围修订 预检和办理共同校验 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_MIGRATION

任务资料采用迁移作业 - 记录全任务该资料的采用准备与原子切换 用于恢复和审计

- 主键：`MIGRATION_GID`
- 索引：`IDX_RPT_MIGRATION_BINDING(BINDING_GID,JOB_STATE)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `MIGRATION_GID` | NUMERIC(19) | V3 | 迁移作业主键 |
| `BINDING_GID` | NUMERIC(19) | V3 | 唯一任务资料绑定 |
| `FROM_VERSION_GID` | NUMERIC(19) | V3 | 切换前模板版本 |
| `TO_VERSION_GID` | NUMERIC(19) | V3 | 本次拟采用模板最新发布版本 |
| `EXPECTED_BINDING_REV` | NUMERIC(10) | V3 | 切换前绑定修订 |
| `JOB_STATE` | VARCHAR(24) | V3 | PREPARING PREVIEWED COMMITTED FAILED CANCELLED |
| `SCOPE_SNAPSHOT_JSON` | JSONB | V3 | 全部数据版本单位实例及修订 任务协调锁防新增遗漏 |
| `DECISIONS_JSON` | JSONB | V3 | 按稳定身份保留 改码 新增 删除 清空和显式语义映射 |
| `RESULT_JSON` | JSONB | V3 | 准备及迁移计数 冻结影响 重审状态或失败原因 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_RESOURCE

开发登记资源目录 - 统一引用接口 实体 字典和版式的明确契约版本 若现有目录完备则复用

- 主键：`RESOURCE_GID`
- 索引：`UNIQUE UK_RPT_RESOURCE_VER(RESOURCE_KIND,RESOURCE_CODE,RESOURCE_VERSION)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `RESOURCE_GID` | NUMERIC(19) | V3 | 资源版本主键 |
| `RESOURCE_CODE` | VARCHAR(128) | V3 | 开发登记资源编码 不允许模板任填URL |
| `RESOURCE_VERSION` | VARCHAR(64) | V3 | 明确契约版本 不覆盖历史版本 |
| `RESOURCE_KIND` | VARCHAR(24) | V3 | INTERNAL_API PLATFORM ENTITY DICTIONARY LAYOUT |
| `RESOURCE_NAME` | VARCHAR(200) | V3 | 业务可选资源名称 |
| `IMPLEMENTATION_REF` | VARCHAR(500) | V3 | 受控适配器编码或对象存储引用 不含密钥 |
| `CONTRACT_JSON` | JSONB | V3 | 参数 返回字段 分页 完整性 物理模式或字典选项 |
| `CONTENT_HASH` | VARCHAR(64) | V3 | 契约或文件SHA256 校验历史定义一致 |
| `IS_ENABLED` | NUMERIC(2) | V3 | 是否允许新配置引用 停用不改历史快照 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_RULE

计算与校验规则 - 随定义发布保存受限表达式和来源筛选 校验不修改业务值

- 主键：`RULE_GID`
- 索引：`UNIQUE UK_RPT_RULE_KEY(TMPL_VERSION_GID,BLOCK_KEY,RULE_KEY)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `RULE_GID` | NUMERIC(19) | V3 | 本版规则主键 |
| `TMPL_VERSION_GID` | NUMERIC(19) | V3 | 所属完整模板版本 |
| `BLOCK_KEY` | VARCHAR(64) | V3 | 目标块 |
| `RULE_KEY` | VARCHAR(64) | V3 | 跨版稳定规则身份 |
| `RULE_NAME` | VARCHAR(200) | V3 | 业务解释名称 |
| `RULE_PURPOSE` | VARCHAR(16) | V3 | CALCULATE或VALIDATE |
| `TARGET_JSON` | JSONB | V3 | 稳定字段 项目或当前行目标 可定位校验问题 |
| `EXPRESSION_JSON` | JSONB | V3 | 受限AST及变量运算 禁止SQL脚本 |
| `INPUTS_JSON` | JSONB | V3 | 来源变量 项目集合 AND条件及SINGLE或SUM |
| `RULE_CONFIG_JSON` | JSONB | V3 | 空值策略 单位换算 结果精度 覆盖及适用条件 |
| `AGGREGATION_MODE` | VARCHAR(24) | V3 | SOURCE_SUM或RECALCULATE 参与汇总的公式必须明确 |
| `SORT_NO` | NUMERIC(10) | V3 | 展示顺序 实际执行按依赖拓扑 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_TASK_BINDING

任务资料模板绑定 - 整任务所有单位和监审数据版本共用一个权威绑定 防止混版

- 主键：`BINDING_GID`
- 索引：`UNIQUE UK_RPT_TASK_BINDING(TASK_GID,SOURCE_INDEX_GID)`；`IDX_RPT_BINDING_TMPL_VER(TMPL_VERSION_GID)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `BINDING_GID` | NUMERIC(19) | V3 | 任务资料绑定主键 |
| `TASK_GID` | NUMERIC(19) | V3 | 所属监审任务 与资料所属任务一致 |
| `SOURCE_INDEX_GID` | NUMERIC(19) | V3 | 现有资料目录主键 |
| `TMPL_VERSION_GID` | NUMERIC(19) | V3 | 统一采用的完整发布版本 |
| `BINDING_REV` | NUMERIC(10) | V3 | 采用及策略修改修订 默认1 |
| `BINDING_STATE` | VARCHAR(16) | V3 | READY PREPARING 迁移时禁止业务写入 |
| `REQUIRE_VALIDATION` | NUMERIC(2) | V3 | 提报是否要求当前修订校验通过 默认0 |
| `SOURCE_POLICY_JSON` | JSONB | V3 | 管理复核或法人审核实际PASS准入及制度版本 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |
| `ALLOW_PROXY_FILL` | NUMERIC(2) | V10 | 是否允许上级代填下级数据 1允许 0禁止 默认1 |

### OOS_PC_RPT_TEMPLATE

报表模板主档 - 维护通用及任务专用模板身份 最新发布版本只是指针 不自动修改任务绑定

- 主键：`TMPL_GID`
- 索引：`UNIQUE UK_RPT_TMPL_COMMON_CODE(TMPL_CODE) WHERE SCOPE_TYPE = 'COMMON'`；`UNIQUE UK_RPT_TMPL_TASK_CODE(OWNER_TASK_GID,TMPL_CODE) WHERE SCOPE_TYPE = 'TASK'`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `TMPL_GID` | NUMERIC(19) | V3 | 模板主键 稳定跨发布版本 |
| `TMPL_CODE` | VARCHAR(128) | V3 | 模板业务编码 在同适用域内唯一 |
| `TMPL_NAME` | VARCHAR(200) | V3 | 资料模板名称 用于选择与历史查询 |
| `SCOPE_TYPE` | VARCHAR(16) | V3 | COMMON通用 TASK任务专用 |
| `OWNER_TASK_GID` | NUMERIC(19) | V3 | TASK专用时指向所属任务 COMMON为空 |
| `LATEST_VERSION_GID` | NUMERIC(19) | V3 | 最近已发布完整版本 不能指向草稿 |
| `COPIED_FROM_VERSION_GID` | NUMERIC(19) | V3 | 复制模板的实际定义来源 不表示业务数据复制 |
| `TEMPLATE_REV` | NUMERIC(10) | V3 | 模板主档乐观修订 发布并发控制 默认1 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_TMPL_BLOCK

模板数据块定义 - 定义整版内各块类型 能力 查询 显示和汇总配置 不承载业务值

- 主键：`TMPL_BLOCK_GID`
- 索引：`UNIQUE UK_RPT_TMPL_BLOCK_KEY(TMPL_VERSION_GID,BLOCK_KEY)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `TMPL_BLOCK_GID` | NUMERIC(19) | V3 | 块版本定义主键 |
| `TMPL_VERSION_GID` | NUMERIC(19) | V3 | 完整模板版本 |
| `BLOCK_KEY` | VARCHAR(64) | V3 | 跨版稳定块身份 不是页签序号 |
| `BLOCK_NAME` | VARCHAR(200) | V3 | 页面块名称 |
| `TABLE_TYPE` | VARCHAR(16) | V3 | DIMENSION DETAIL QUERY |
| `STORAGE_MODE` | VARCHAR(16) | V3 | JSON ENTITY READ_ONLY 与类型组合校验 |
| `BUSINESS_TYPE` | VARCHAR(64) | V3 | 业务类别 如特殊资产 会计主体 通用明细 |
| `RESOURCE_GID` | NUMERIC(19) | V3 | ENTITY或QUERY的登记资源及契约版本 |
| `SORT_NO` | NUMERIC(10) | V3 | 页签显示顺序 不作为身份 |
| `BLOCK_CONFIG_JSON` | JSONB | V3 | 能力 报表信息 固定匹配字段 查询 默认及适用性 |
| `AGG_CONFIG_JSON` | JSONB | V3 | 显式开关及参与字段 禁用表不可开启 |
| `LAYOUT_JSON` | JSONB | V3 | 区域坐标 动态扩行及多块顺延映射 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_TMPL_VERSION

模板完整版本 - 保存一次发布的整张资料定义 发布后不可变 所有块同版

- 主键：`TMPL_VERSION_GID`
- 索引：`UNIQUE UK_RPT_TMPL_VER_NO(TMPL_GID,VERSION_NO)`；`IDX_TMPL_VER_TMPL_STATE(TMPL_GID,VERSION_STATE)`；`UNIQUE UK_RPT_TMPL_VER_PUB_REQ(TMPL_GID,PUBLISH_REQUEST_ID) WHERE VERSION_STATE = 'PUBLISHED' AND PUBLISH_REQUEST_ID IS NOT NULL`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `TMPL_VERSION_GID` | NUMERIC(19) | V3 | 定义版本主键 |
| `TMPL_GID` | NUMERIC(19) | V3 | 所属模板主档 |
| `VERSION_NO` | NUMERIC(10) | V3 | 模板内版本序号 草稿也分配内部序号 |
| `VERSION_STATE` | VARCHAR(16) | V3 | DRAFT或PUBLISHED 发布后只读 |
| `DRAFT_REV` | NUMERIC(10) | V3 | 草稿编辑修订 发布时比对 |
| `DEFINITION_HASH` | VARCHAR(64) | V3 | 发布时完整规范定义SHA256 包括子定义及资源引用 |
| `MANIFEST_JSON` | JSONB | V3 | schemaVersion 年度 来源字典实体快照及完整块清单 |
| `LAYOUT_RESOURCE_GID` | NUMERIC(19) | V3 | 原Excel版式资源 主体二进制由资源服务保存 |
| `PUBLISHED_AT` | TIMESTAMPTZ | V3 | 发布成功时间 草稿为空 |
| `PUBLISHED_BY` | VARCHAR(50) | V3 | 实际发布人账号 |
| `PUBLISH_REQUEST_ID` | VARCHAR(64) | V3 | 成功发布请求的模板内幂等ID 通用模板不依赖任务 |
| `PUBLISH_REQUEST_HASH` | VARCHAR(64) | V3 | 成功发布请求内容HASH 同ID变参拒绝 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |

### OOS_PC_RPT_VERSION_EXT

监审数据版本扩展 - 复用原数据版本主键 承接冻结 复制准备状态及真实复制来源

- 主键：`DATA_VERSION_GID`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `DATA_VERSION_GID` | NUMERIC(19) | V3 | 与现有版本一对一 主键兼外键 |
| `IS_FROZEN` | NUMERIC(2) | V3 | 整数据版本冻结 默认0 不等于资料冻结 |
| `COPY_STATE` | VARCHAR(16) | V3 | PREPARING READY FAILED |
| `COPIED_FROM_VERSION_GID` | NUMERIC(19) | V3 | 实际数据复制源 父版本未证实等价前不混用 |
| `VERSION_REV` | NUMERIC(10) | V3 | 冻结或复制控制修订 |
| `COPY_EXEC_GID` | NUMERIC(19) | V3 | 复制执行记录 追踪暂存及结果 |
| `CRE_TIME` | TIMESTAMPTZ | V3 | 记录创建时间 由服务端生成 |
| `FOUNDER` | VARCHAR(50) | V3 | 创建人账号 不混用现有NUMERIC办理人字段 |
| `LAST_UP_TIME` | TIMESTAMPTZ | V3 | 最近修改时间 用于运维排查 不代替业务修订 |
| `LS_MODIFIER` | VARCHAR(50) | V3 | 最近修改账号 与逐次操作日志配合 |
| `FETCH_PROFILE_GID` | NUMERIC(19) | V9 | 监审数据版本绑定的取数方案主键（为空时沿用模板默认取数接口） |

### OOS_PC_SOURCE_INDEX

监审成本调查表目录设置表 - 复用任务资料目录和报送要求 模板选择通过唯一TASK_BINDING关联

- 主键：`SOURCE_INDEX_GID`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `SOURCE_INDEX_GID` | NUMERIC(19) | V1 | 沿用监审成本调查表目录设置表主键的业务含义 用于本实体申报或原流程；原说明 非空 主健 |
| `TASK_GID` | NUMERIC(19) | V1 | 现有任务身份 与资料目录及实例任务必须一致 |
| `P_SOURCE_INDEX_GID` | NUMERIC(19) | V1 | 沿用父级监审成本调查表目录表主键的业务含义 用于本实体申报或原流程 |
| `SYS_PARAM_GID` | NUMERIC(19) | V1 | 沿用成本监审业务参数表主键的业务含义 用于本实体申报或原流程；原说明 对应CONFIG_GID |
| `IS_LEAF` | NUMERIC(2) | V1 | 沿用是否末级的业务含义 用于本实体申报或原流程；原说明 代码值0否，代码值1是 |
| `COST_MONITOR_ID` | VARCHAR(50) | V1 | 沿用成本监审调查表编码的业务含义 用于本实体申报或原流程 |
| `PRJ_NAME` | VARCHAR(200) | V1 | 沿用项目名称的业务含义 用于本实体申报或原流程 |
| `LABEL_NAME` | VARCHAR(255) | V1 | 沿用标签名称的业务含义 用于本实体申报或原流程 |
| `IS_REQUIRE` | NUMERIC(2) | V1 | 沿用是否必要的业务含义 用于本实体申报或原流程；原说明 代码值0否，代码值1是 |
| `FILE_TYPE` | VARCHAR(20) | V1 | 沿用文件类型的业务含义 用于本实体申报或原流程 |
| `IS_COM_ANN` | NUMERIC(2) | V1 | 沿用是否分年度完成的业务含义 用于本实体申报或原流程；原说明 代码值0否，代码值1是 |
| `IS_EDIT` | NUMERIC(2) | V1 | 沿用是否可编辑的业务含义 用于本实体申报或原流程；原说明 代码值0否，代码值1是 |
| `STRUCT_FLAG` | NUMERIC(2) | V1 | 沿用结构化数据标识的业务含义 用于本实体申报或原流程；原说明 结构化数据标识，代码值0非结构化，代码值1结构化 |
| `REPORT_CAL` | VARCHAR(50) | V1 | 沿用上报口径的业务含义 用于本实体申报或原流程 |
| `IS_NOT_CLCT` | NUMERIC(2) | V1 | 沿用是否参与汇总的业务含义 用于本实体申报或原流程；原说明 代码值0否，代码值1是 |
| `LOCAL_DATA` | NUMERIC(2) | V1 | 沿用是否本地数据的业务含义 用于本实体申报或原流程；原说明 代码值0否，代码值1是 |
| `CLOSE_DATE` | TIMESTAMPTZ | V1 | 沿用报送截止日期的业务含义 用于本实体申报或原流程 |
| `COMP_ID` | VARCHAR(50) | V1 | 沿用原创建单位 审计归属 不替代SOURCE_COMP_ID编报单位 |
| `CRE_TIME` | TIMESTAMPTZ | V1 | 原记录创建时间 复制生成新物理记录时记录新创建事实 |
| `FOUNDER` | VARCHAR(50) | V1 | 原记录创建账号 与审批实际办理账号职责不同 |
| `LS_MODIFIER` | VARCHAR(50) | V1 | 原最后修改账号 逐次修改仍记CHANGE_LOG |
| `LAST_UP_TIME` | TIMESTAMPTZ | V1 | 原最后修改时间 不代替DATA_REV和ROW_REV并发协议 |
| `DATA_JSON` | TEXT | V1 | 沿用数据内容JSON的业务含义 用于本实体申报或原流程 |
| `TINY_REMARK` | VARCHAR(200) | V1 | 沿用短备注的业务含义 用于本实体申报或原流程 |

### OOS_PC_SOURCE_IND_REL_UNIT

监审成本调查表上报状态记录表 - 扩展为唯一资料实例 旧状态列只作摘要 版本隔离及整表修订为核心

- 主键：`REL_UNIT_GID`
- 索引：`IDX_REL_UNIT_TASK_VER(TASK_GID,DATA_VERSION_GID,SOURCE_COMP_ID) WHERE DATA_VERSION_GID IS NOT NULL`；`IDX_REL_UNIT_TASK_SRC(TASK_GID,SOURCE_INDEX_GID)`；`IDX_REL_UNIT_DATA_VER(DATA_VERSION_GID)`；`UNIQUE UK_REL_UNIT_NEW_LINK(TASK_GID,DATA_VERSION_GID,SOURCE_INDEX_GID,SOURCE_COMP_ID) WHERE DATA_VERSION_GID IS NOT NULL`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `REL_UNIT_GID` | NUMERIC(19) | V1 | 沿用监审成本调查表上报状态记录主键的业务含义 用于本实体申报或原流程；原说明 非空 主健 |
| `TASK_GID` | NUMERIC(19) | V1 | 现有任务身份 与资料目录及实例任务必须一致 |
| `SOURCE_INDEX_GID` | NUMERIC(19) | V1 | 沿用监审成本调查表目录设置表主键的业务含义 用于本实体申报或原流程 |
| `SOURCE_COMP_ID` | VARCHAR(50) | V1 | 沿用上报单位的业务含义 用于本实体申报或原流程 |
| `REPORT_STATUS` | NUMERIC(2) | V1 | 原上报状态摘要 新流程需按已核实枚举投影 不授予取数资格；原说明 上报状态代码值0未上报，代码值1已上报 |
| `REPO_TIME` | TIMESTAMPTZ | V1 | 沿用上报时间的业务含义 用于本实体申报或原流程 |
| `DEAL_USER` | NUMERIC(10) | V1 | 原数字处理人摘要 经账号映射写入 实际办理人保存于动作事实 |
| `UPLOAD_NUM` | NUMERIC(10) | V1 | 整份资料成功提报次数 幂等重放不得重复增加 |
| `COMP_ID` | VARCHAR(50) | V1 | 沿用原创建单位 审计归属 不替代SOURCE_COMP_ID编报单位 |
| `CRE_TIME` | TIMESTAMPTZ | V1 | 原记录创建时间 复制生成新物理记录时记录新创建事实 |
| `FOUNDER` | VARCHAR(50) | V1 | 原记录创建账号 与审批实际办理账号职责不同 |
| `LS_MODIFIER` | VARCHAR(50) | V1 | 原最后修改账号 逐次修改仍记CHANGE_LOG |
| `LAST_UP_TIME` | TIMESTAMPTZ | V1 | 原最后修改时间 不代替DATA_REV和ROW_REV并发协议 |
| `RETURN_REASON` | VARCHAR(500) | V1 | 沿用回退原因的业务含义 用于本实体申报或原流程 |
| `AUDIT_TIME` | TIMESTAMPTZ | V1 | 沿用审核时间的业务含义 用于本实体申报或原流程 |
| `AUDIT_STATUS` | NUMERIC(2) | V1 | 原审核摘要 真实审批以当前统一轮次动作及修订为准；原说明 审核状态，代码值0未审核，代码值1已审核 |
| `APPRROVE_USER` | NUMERIC(10) | V1 | 原数字审核人摘要 保留原拼写 不直接写字符串账号 |
| `DATA_VERSION_GID` | NUMERIC(19) | V2 | 分离不同监审数据版本的整表状态 防止D1审批串D2 |
| `TMPL_VERSION_GID` | NUMERIC(19) | V2 | 实例实际模板完整版本 必须服从任务绑定 |
| `BINDING_REV` | NUMERIC(10) | V2 | 实例采用修订 防过期写入及混版 |
| `DATA_REV` | NUMERIC(10) | V2 | 整张资料受审修订 任一受审块实际改数递增 |
| `CURRENT_ROUND_GID` | NUMERIC(19) | V2 | 当前统一审批轮次 所有块共享 |
| `IS_FROZEN` | NUMERIC(2) | V2 | 整张资料冻结 默认0 与版本冻结叠加 |
| `BUSINESS_STATE` | VARCHAR(32) | V2 | NOT_STARTED DATA NO_BUSINESS NOT_APPLICABLE等 不以空表代替声明 |
| `BLOCK_STATE_JSON` | JSONB | V2 | 所有适用块的修订 完整性 声明 校验及依赖状态 |
| `COPIED_FROM_REL_UNIT_GID` | NUMERIC(19) | V2 | 数据版本复制的来源实例 不继承其审批资格 |
| `FREEZE_OVERRIDE` | NUMERIC(2) | V2 | 整版本冻结下的单表单独重开标识：0按版本冻结约束，1已单独重开（仅作用于本表） |

### OOS_PC_SPEC_ASSET_CARD

特殊资产卡片明细记录表 - 保留特殊资产物理业务列 按实例块独立复制 不改源资产主档

- 主键：`SPEC_ASSET_CARD_GID`
- 索引：`IDX_SPEC_ASSET_INST_PERIOD(REL_UNIT_GID,BLOCK_KEY,PERIOD_KEY) WHERE REL_UNIT_GID IS NOT NULL`；`IDX_SPEC_ASSET_CODE(REL_UNIT_GID,BLOCK_KEY,ASSET_CODE) WHERE REL_UNIT_GID IS NOT NULL`；`UNIQUE UK_SPEC_ASSET_RECORD(REL_UNIT_GID,BLOCK_KEY,PERIOD_KEY,RECORD_KEY)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `SPEC_ASSET_CARD_GID` | NUMERIC(19) | V1 | 沿用特殊资产卡片明细记录表主键的业务含义 用于本实体申报或原流程；原说明 非空 主健 |
| `TASK_GID` | NUMERIC(19) | V1 | 现有任务身份 与资料目录及实例任务必须一致 |
| `DATA_VERSION_GID` | NUMERIC(19) | V1 | 现有监审数据版本 与关联资料实例版本必须一致 |
| `SPEC_TYPE` | NUMERIC(4) | V1 | 沿用特殊业务类别 用于业务筛选 不能替代实例及块隔离；原说明 对应 特殊资产类型枚举(对应成本调查表的资产申报表) |
| `COMPID` | VARCHAR(50) | V1 | 实体业务所属单位内部ID 与实例编报单位分别维护；原说明 固定\无形资产卡片字段 |
| `COMP_CODE` | VARCHAR(60) | V1 | 业务所属单位代码 不是资料实例编报身份；原说明 固定\无形资产卡片字段 |
| `COMP_NAME` | VARCHAR(150) | V1 | 沿用所属单位名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `FISC_YEA` | NUMERIC(4) | V1 | 业务会计年度 不自动替代报送期间PERIOD_KEY；原说明 固定\无形资产卡片字段 |
| `ASSET_TYPE` | VARCHAR(200) | V1 | 沿用资产类型的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 / 00000001 固定资产 00000002 无形资产 00000004 使用权资产 |
| `ASSET_CODE` | VARCHAR(200) | V1 | 资产业务编号 可跨单位或资料重复 不作全局申报身份；原说明 固定\无形资产卡片字段 |
| `ASS_CAT_CODE` | VARCHAR(200) | V1 | 沿用资产分类编码的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ASS_CAT` | VARCHAR(2000) | V1 | 沿用资产目录名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ASSET_NAME` | VARCHAR(2000) | V1 | 沿用资产名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `MEASUR_UNIT` | VARCHAR(2000) | V1 | 沿用计量单位名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `RESP_CENTER_NO` | VARCHAR(200) | V1 | 沿用责任中心编码的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `RESP_CENTER_NAME` | VARCHAR(2000) | V1 | 沿用责任中心名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `COST_CENTER_CODE` | VARCHAR(200) | V1 | 沿用成本中心编码的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `COST_CEN_NAM` | VARCHAR(2000) | V1 | 沿用成本中心名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `SPE_AND_MOD` | VARCHAR(2000) | V1 | 沿用规格型号的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `NUM_PLATE` | VARCHAR(2000) | V1 | 沿用车牌号的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `HERST` | VARCHAR(2000) | V1 | 沿用制造厂商的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `BAR_CODE` | VARCHAR(2000) | V1 | 沿用条码的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `COM_USE_DAT` | TIMESTAMPTZ | V1 | 沿用投产日期的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ASS_ADD_DAT` | TIMESTAMPTZ | V1 | 沿用增加日期的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `DISCARD_BASE_DATE` | TIMESTAMPTZ | V1 | 沿用报废基准日的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ORIG_ASSE_CO` | VARCHAR(200) | V1 | 沿用原资产编号的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ASSE_LOCA_CODE` | VARCHAR(200) | V1 | 沿用存放安装地点编码的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ASSE_LOCA` | VARCHAR(4000) | V1 | 沿用存放安装地点名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `AUDIT_TYPE_CODE` | VARCHAR(200) | V1 | 沿用监审类别编码的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 / 业务系统字段 |
| `AUDIT_TYPE_NAME` | VARCHAR(2000) | V1 | 沿用监审类别名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 / 业务系统字段 |
| `IMPAIR_RESON_CODE` | VARCHAR(200) | V1 | 沿用减值原因编码的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `IMPAIR_RESON` | VARCHAR(2000) | V1 | 沿用减值原因名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `BRANCH_LINE_CODE` | VARCHAR(200) | V1 | 沿用分线编码的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `BRANCH_LINE_NAME` | VARCHAR(2000) | V1 | 沿用分线名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `PRICE_AREA_CODE` | VARCHAR(200) | V1 | 沿用价区编码的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `PRICE_AREA_NAME` | VARCHAR(2000) | V1 | 沿用价区名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `BRANCH_LINE_TYPE` | VARCHAR(200) | V1 | 沿用分线类型的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `BRANCH_LINE_TYPE_NAME` | VARCHAR(2000) | V1 | 沿用分线类型名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `FUND_CHANNEL_CODE` | VARCHAR(200) | V1 | 沿用资金渠道编码的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `FUND_CHANNEL` | VARCHAR(2000) | V1 | 沿用资金渠道的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `CREASE_RESON` | VARCHAR(2000) | V1 | 沿用增加原因的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ASSET_STA_CODE` | VARCHAR(200) | V1 | 沿用资产状态编码的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ASSET_STA` | VARCHAR(2000) | V1 | 沿用资产状态名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `DEPR_METHOD` | VARCHAR(2000) | V1 | 沿用折旧方法的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `USED_MONTHS` | NUMERIC(19,2) | V1 | 沿用已用月份的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ACC_EXPE_USE_MONTHS` | NUMERIC(19,2) | V1 | 沿用会计准则尚可使用月数的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ACC_ASSE_ORI_VAL` | NUMERIC(19,2) | V1 | 沿用会计准则原值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ACC_NET_VAL` | NUMERIC(19,2) | V1 | 沿用会计准则净值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ACC_DEP` | NUMERIC(19,2) | V1 | 沿用会计准则累计折旧的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ACC_IMPAIR_PROV` | NUMERIC(19,2) | V1 | 沿用减值准备的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ACC_DEP_PERIOD` | NUMERIC(19,2) | V1 | 沿用会计准则折旧年限的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ACC_RESI_RATE` | NUMERIC(19,4) | V1 | 沿用会计准则残值率的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ACC_RESI_VAL` | NUMERIC(19,2) | V1 | 沿用会计准则残值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ACC_ACC_DEP_YEAR` | NUMERIC(19,2) | V1 | 沿用会计准则年累折旧的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `ACC_DEP_COMP_DATE` | TIMESTAMPTZ | V1 | 沿用会计准则提满折旧日期的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `AUDIT_ASSE_ORI_VAL` | NUMERIC(19,2) | V1 | 沿用成本监审准则原值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `AUDIT_NET_VAL` | NUMERIC(19,2) | V1 | 沿用成本监审准则净值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `AUDIT_ACC_DEP` | NUMERIC(19,2) | V1 | 沿用成本监审准则累计折旧的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `AUDIT_DEP_PERIOD` | NUMERIC(19,2) | V1 | 沿用成本监审准则折旧年限的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `AUDIT_RESI_RATE` | NUMERIC(19,4) | V1 | 沿用成本监审准则残值率的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `AUDIT_RESI_VAL` | NUMERIC(19,2) | V1 | 沿用成本监审准则残值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `AUDIT_ACC_DEP_YEAR` | NUMERIC(19,2) | V1 | 沿用成本监审准则年累折旧的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `AUDIT_DEP_COMP_DATE` | TIMESTAMPTZ | V1 | 沿用成本监审准则提满折旧日期的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `FIRST_ESTIM_REPORT_ASSE_CO` | VARCHAR(200) | V1 | 沿用第一次资产评估报告资产编号的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `FIRST_ESTIM_REPORT_ACC_ORIVAL` | VARCHAR(2000) | V1 | 沿用第一次资产评估报告账面价值-原值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 202604数据类型新变更 |
| `FIRST_ESTIM_REPORT_NO` | VARCHAR(1000) | V1 | 沿用第一次资产评估报告号的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `FIRST_ESTIM_REPORT_ACC_NETVAL` | VARCHAR(2000) | V1 | 沿用第一次资产评估报告账面价值-净值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 202604数据类型新变更 |
| `FIRST_ESTIM_REPORT_EVAL_ORIVAL` | VARCHAR(2000) | V1 | 沿用第一次资产评估报告评估价值-原值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 202604数据类型新变更 |
| `FIRST_ESTIM_REPORT_EVAL_NETVAL` | VARCHAR(2000) | V1 | 沿用第一次资产评估报告评估价值-净值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 202604数据类型新变更 |
| `SECOND_ESTIM_REPORT_NO` | VARCHAR(1000) | V1 | 沿用第二次资产评估报告号的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `SECOND_ESTIM_REPORT_ASSE_CO` | VARCHAR(200) | V1 | 沿用第二次资产评估报告资产编号的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `SECOND_ESTIM_REPORT_ACC_ORIVAL` | VARCHAR(2000) | V1 | 沿用第二次资产评估报告账面价值-原值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 202604数据类型新变更 |
| `SECOND_ESTIM_REPORT_ACC_NETVAL` | VARCHAR(2000) | V1 | 沿用第二次资产评估报告账面价值-净值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 202604数据类型新变更 |
| `SECOND_ESTIM_REPORT_EVAL_ORIVAL` | VARCHAR(2000) | V1 | 沿用第二次资产评估报告评估价值-原值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 202604数据类型新变更 |
| `SECOND_ESTIM_REPORT_EVAL_NETVAL` | VARCHAR(2000) | V1 | 沿用第二次资产评估报告评估价值-净值的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 202604数据类型新变更 |
| `FUNC_SCOPE_CODE` | VARCHAR(200) | V1 | 沿用功能范围编码的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `FUNC_SCOPE_NAME` | VARCHAR(2000) | V1 | 沿用功能范围名称的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `IS_DELETE` | VARCHAR(200) | V1 | 沿用删除状态的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `USED_STATE` | VARCHAR(200) | V1 | 沿用使用状态编码的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `MARK_STATUS` | VARCHAR(200) | V1 | 沿用业务状态的业务含义 用于本实体申报或原流程；原说明 固定\无形资产卡片字段 |
| `AUDIT_AS_CAT_CODE` | VARCHAR(200) | V1 | 沿用监审资产大类代码的业务含义 用于本实体申报或原流程；原说明 映射监审资产项目字段 |
| `AUDIT_AS_CAT_NAME` | VARCHAR(2000) | V1 | 沿用监审资产大类名称的业务含义 用于本实体申报或原流程；原说明 映射监审资产项目字段 |
| `RENTAL_UNIT_NAME` | VARCHAR(2000) | V1 | 沿用租入单位名称的业务含义 用于本实体申报或原流程；原说明 使用权资产字段及租出资产手工填报数据 |
| `LESSOR_UNIT_NAME` | VARCHAR(2000) | V1 | 沿用租出单位名称的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `IS_INTER_LEASE` | VARCHAR(200) | V1 | 沿用监审内/外部租赁的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `LESSOR_TYPE` | VARCHAR(200) | V1 | 沿用租出方类型的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 / 若租出单位的单位性质为“总部及相关单位”，“监审主体”，此处填内部租赁，否则填外部租赁 |
| `RENT_START_DATE` | TIMESTAMPTZ | V1 | 沿用租赁开始日的业务含义 用于本实体申报或原流程；原说明 使用权资产字段及租出资产手工填报数据 |
| `RENT_END_DATE` | TIMESTAMPTZ | V1 | 沿用租赁结束日的业务含义 用于本实体申报或原流程；原说明 使用权资产字段及租出资产手工填报数据 |
| `RENT_NO` | VARCHAR(200) | V1 | 沿用租赁编号的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `CONTRACT_NO` | VARCHAR(200) | V1 | 沿用合同编号的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `CON_NAME` | VARCHAR(2000) | V1 | 沿用合同名称的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `CON_STATUS` | VARCHAR(200) | V1 | 沿用合同状态的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `NOT_CFMFIN_FEE_OPENBAL` | NUMERIC(19,2) | V1 | 沿用未确认融资费用初始的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `CUM_PROVI_FINAN_EXP` | NUMERIC(19,2) | V1 | 沿用累计计提财务费用的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `NOT_CFMFIN_FEE_ENDBAL` | NUMERIC(19,2) | V1 | 沿用未确认融资费用期末余额的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `RENT_LIAB_ENDBAL` | NUMERIC(19,2) | V1 | 沿用期末剩余租赁负债的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `RENT_PAYABLE_OPENBAL` | NUMERIC(19,2) | V1 | 沿用应付租赁付款额初始的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `CUM_RENT_PAYABLE` | NUMERIC(19,2) | V1 | 沿用累计付款额的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `RENT_PAYABLE_ENDBAL` | NUMERIC(19,2) | V1 | 沿用应付租赁付款额期末的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `ONE_MATUR_LEASE_PAY_AMT` | NUMERIC(19,2) | V1 | 沿用一年内到期租赁负债的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `ONE_MATUR_ACC_INTEREST` | NUMERIC(19,2) | V1 | 沿用一年内应计利息的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `ONE_OVER_LEASE_PAY_AMT` | NUMERIC(19,2) | V1 | 沿用一年以上租赁负债的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `ONE_OVER_ACC_INTEREST` | NUMERIC(19,2) | V1 | 沿用一年以上应计利息的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `LEA_TYPE` | VARCHAR(200) | V1 | 沿用租赁类型的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 / 当【监审内/外部租赁】=外部租赁，此项必填，枚举项：融资租赁、经营租赁 |
| `RELA_ASSET_CODE` | VARCHAR(200) | V1 | 沿用使用权资产关联的固定资产编号的业务含义 用于本实体申报或原流程；原说明 使用权资产字段 |
| `IS_AUDIT` | VARCHAR(200) | V1 | 沿用是否纳入本次成本监审的成品油管输固定/无形资产申报的业务含义 用于本实体申报或原流程；原说明 手工填写字段 租出资产 |
| `IS_INTER_RENT` | VARCHAR(200) | V1 | 沿用是否对内出租的业务含义 用于本实体申报或原流程；原说明 手工填写字段 租出资产 |
| `OCC_RATIO` | NUMERIC(19,4) | V1 | 沿用出租比例的业务含义 用于本实体申报或原流程；原说明 手工填写字段 租出资产 |
| `DEP_TO_COST` | NUMERIC(19,2) | V1 | 沿用折旧计入金额的业务含义 用于本实体申报或原流程；原说明 手工填写字段 租出资产 |
| `RENT_AMT` | NUMERIC(19,2) | V1 | 沿用租赁收入金额的业务含义 用于本实体申报或原流程；原说明 手工填写字段 租出资产 |
| `DOCUMENT_NO` | VARCHAR(500) | V1 | 业务凭证编号 组合键须含实际业务范围 不作全局记录键；原说明 手工填写字段 租出资产 |
| `REMARK` | VARCHAR(2000) | V1 | 沿用说明的业务含义 用于本实体申报或原流程；原说明 手工填写字段 |
| `IS_INTERPROVINCIAL` | VARCHAR(200) | V1 | 沿用资产类型的业务含义 用于本实体申报或原流程；原说明 手工填写字段 / 枚举值：省内管道或城市管线管道 |
| `ASSET_PURPOSE` | VARCHAR(2000) | V1 | 沿用资产用途的业务含义 用于本实体申报或原流程；原说明 手工填写字段 |
| `IDLE_REASON` | VARCHAR(2000) | V1 | 沿用闲置原因的业务含义 用于本实体申报或原流程；原说明 手工填写字段 |
| `IDLE_DATE` | TIMESTAMPTZ | V1 | 沿用开始闲置时间的业务含义 用于本实体申报或原流程；原说明 手工填写字段 |
| `REALIGN_DATE` | TIMESTAMPTZ | V1 | 沿用改线变动日期的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `IS_REALIGN_INCOME` | VARCHAR(200) | V1 | 沿用是否属于改线收益的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `BEFORE_930_TRANS_AMT` | NUMERIC(19,2) | V1 | 沿用930前划转金额的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `PC_RECV_AMT` | NUMERIC(19,2) | V1 | 沿用国家管网期间收款金额的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `TOTAL_AMT` | NUMERIC(19,2) | V1 | 沿用合计金额的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `VOUCH_RESP_CENTER_NO` | VARCHAR(200) | V1 | 沿用对应凭证责任中心编码的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `VOUCH_RESP_CENTER_NAME` | VARCHAR(2000) | V1 | 沿用对应凭证责任中心名称的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `FISC_MONTH` | NUMERIC(10) | V1 | 业务会计月份或期间 不与报送期间混用；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `ENTRY_SUMY` | VARCHAR(2000) | V1 | 沿用摘要的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `SUB_CODE` | VARCHAR(200) | V1 | 沿用科目编号的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `SUB_NAME` | VARCHAR(2000) | V1 | 沿用科目名称的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `REALIGN_COMP_TYPE` | VARCHAR(200) | V1 | 沿用改线补偿方式的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `CAR_OVER_AMT` | NUMERIC(19,2) | V1 | 沿用结转损益金额的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `OVER_DOCUMENT_NO` | VARCHAR(500) | V1 | 沿用结转损益凭证编号（会计期间-凭证编号）的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `NEW_REALIGN_PRJ_CODE` | VARCHAR(200) | V1 | 沿用新建改线项目编号（最末一级）的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `NEW_REALIGN_PRJ_NAME` | VARCHAR(2000) | V1 | 沿用新建改线项目名称的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `ACC_TEA_AMT` | NUMERIC(19,2) | V1 | 沿用截止监审最后一年底改线项目累计转资资金的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `REALIGN_ENTRY_MODE` | VARCHAR(500) | V1 | 沿用改线资产入账模式的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `REALIGN_VAL_CHG` | NUMERIC(19,2) | V1 | 沿用改线资产价值变动金额的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `REALIGN_DOCUMENT_NO` | VARCHAR(500) | V1 | 沿用改线资产转资凭证编号 （会计期间-凭证编号）的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `VALUE_CHANGE_DATE` | TIMESTAMPTZ | V1 | 沿用价值变动日期的业务含义 用于本实体申报或原流程；原说明 手工填写字段 表3-10-B政府和社会无偿投入或移交形成资产申报 |
| `FOUNDER` | VARCHAR(50) | V1 | 原记录创建账号 与审批实际办理账号职责不同 |
| `CRE_TIME` | TIMESTAMPTZ | V1 | 原记录创建时间 复制生成新物理记录时记录新创建事实 |
| `LS_MODIFIER` | VARCHAR(50) | V1 | 原最后修改账号 逐次修改仍记CHANGE_LOG |
| `LAST_UP_TIME` | TIMESTAMPTZ | V1 | 原最后修改时间 不代替DATA_REV和ROW_REV并发协议 |
| `REL_UNIT_GID` | NUMERIC(19) | V2 | 定位资料实例 从其解析任务数据版本及编报单位 |
| `BLOCK_KEY` | VARCHAR(64) | V2 | 同资料内实体块隔离 不用SPEC_TYPE代替 |
| `RECORD_KEY` | VARCHAR(64) | V2 | 实例块内稳定申报记录身份 跨复制保持逻辑身份 |
| `PERIOD_KEY` | VARCHAR(64) | V2 | 报送期间 独立于原会计年度月份 |
| `ROW_REV` | NUMERIC(10) | V2 | 行修订用于并发定位 默认1 |
| `VALUE_STATE_JSON` | JSONB | V2 | 字段初始化 清空及允许的人工覆盖元数据 不代替物理业务列 |
| `LINEAGE_JSON` | JSONB | V2 | 直接来源 最近执行及复制关系 |

### SYS_MOCK_ORG

模拟组织机构树（支持汇总当天关系、上下级混选拦截与上级代填下级校验）

- 主键：`COMP_ID`
- 索引：`IDX_MOCK_ORG_PARENT(PARENT_COMP_ID)`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `COMP_ID` | VARCHAR(50) | V1 |  |
| `COMP_CODE` | VARCHAR(50) | V1 |  |
| `COMP_NAME` | VARCHAR(200) | V1 |  |
| `PARENT_COMP_ID` | VARCHAR(50) | V1 |  |
| `ORG_LEVEL` | NUMERIC(2) | V1 |  |
| `ORG_PATH` | VARCHAR(500) | V1 |  |
| `FINANCE_ORG_CODE` | VARCHAR(64) | V1 |  |
| `EFFECTIVE_DATE` | DATE | V1 |  |
| `IS_ENABLED` | NUMERIC(2) | V1 |  |
| `SORT_NO` | NUMERIC(10) | V1 |  |

### SYS_MOCK_ORG_TRANSFER



- 主键：`TRANSFER_GID`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `TRANSFER_GID` | BIGINT | V5 |  |
| `TASK_GID` | BIGINT | V5 |  |
| `COMP_ID` | VARCHAR(64) | V5 |  |
| `OLD_PARENT_COMP_ID` | VARCHAR(64) | V5 |  |
| `NEW_PARENT_COMP_ID` | VARCHAR(64) | V5 |  |
| `EFFECTIVE_DATE` | DATE | V5 |  |
| `REASON` | VARCHAR(500) | V5 |  |
| `CRE_TIME` | TIMESTAMPTZ | V5 |  |
| `FOUNDER` | VARCHAR(64) | V5 |  |

### SYS_MOCK_USER

模拟用户、所属单位、岗位角色(FILLER/AUDITOR/REVIEWER)及菜单访问权限

- 主键：`USER_ID`

| 列 | 类型 | 引入 | 说明 |
|---|---|---|---|
| `USER_ID` | NUMERIC(10) | V1 |  |
| `USERNAME` | VARCHAR(50) | V1 |  |
| `DISPLAY_NAME` | VARCHAR(100) | V1 |  |
| `COMP_ID` | VARCHAR(50) | V1 |  |
| `ROLE_CODES` | VARCHAR(500) | V1 |  |
| `MENU_CODES` | VARCHAR(1000) | V1 |  |
| `IS_ENABLED` | NUMERIC(2) | V1 |  |

