-- =============================================================================
-- V4__seed_mock_data.sql
-- 面向 openGauss / GaussDB：本地运行演示及验收种子数据
-- 涵盖：3级组织机构树、多角色测试账号、监审任务(2023-2025)、基础数据版本(D1)、
--      示例资料目录、开发预置资源目录(实体目录/枚举字典/中台与内部模拟接口)。
-- =============================================================================

-- 1. 模拟组织机构树（集团总部 -> 分公司 -> 作业区，便于验证 AT63 上下级混选与上级代填下级）
INSERT INTO SYS_MOCK_ORG (COMP_ID, COMP_CODE, COMP_NAME, PARENT_COMP_ID, ORG_LEVEL, ORG_PATH, FINANCE_ORG_CODE, EFFECTIVE_DATE, IS_ENABLED, SORT_NO) VALUES
('ORG_HQ',    '1000',   '国家管网集团总部',   NULL,       1, '/ORG_HQ',                         'FIN_1000',   CURRENT_DATE, 1, 1),
('ORG_EAST',  '1001',   '华东管道分公司',     'ORG_HQ',   2, '/ORG_HQ/ORG_EAST',                'FIN_1001',   CURRENT_DATE, 1, 2),
('ORG_NORTH', '1002',   '华北管道分公司',     'ORG_HQ',   2, '/ORG_HQ/ORG_NORTH',               'FIN_1002',   CURRENT_DATE, 1, 3),
('ORG_WEST',  '1003',   '西南管道分公司',     'ORG_HQ',   2, '/ORG_HQ/ORG_WEST',                'FIN_1003',   CURRENT_DATE, 1, 4),
('ORG_EAST_A','100101', '华东南京输气作业区', 'ORG_EAST', 3, '/ORG_HQ/ORG_EAST/ORG_EAST_A',     'FIN_100101', CURRENT_DATE, 1, 5),
('ORG_EAST_B','100102', '华东苏州输气作业区', 'ORG_EAST', 3, '/ORG_HQ/ORG_EAST/ORG_EAST_B',     'FIN_100102', CURRENT_DATE, 1, 6);

-- 2. 模拟用户与菜单权限（落实 AT66 菜单访问权限 + 三岗互斥：FILLER/AUDITOR可兼任，REVIEWER互斥）
INSERT INTO SYS_MOCK_USER (USER_ID, USERNAME, DISPLAY_NAME, COMP_ID, ROLE_CODES, MENU_CODES, IS_ENABLED) VALUES
(101, 'admin',        '总部系统管理员', 'ORG_HQ',    'ADMIN,DESIGNER,FILLER,AUDITOR',
 'TEMPLATE_DESIGN,TEMPLATE_PUBLISH,TASK_SETTING,VERSION_MANAGE,REPORT_FILL,FETCH_EXEC,AGGREGATE_EXEC,OVERRIDE_FORMULA,WITHDRAW,REOPEN_FROZEN,APPROVAL_CENTER,QUERY_REPORT,AUDIT_LOG', 1),
(102, 'hq_reviewer',  '总部复核专员',   'ORG_HQ',    'REVIEWER',
 'REPORT_FILL,APPROVAL_CENTER,QUERY_REPORT,AUDIT_LOG', 1),
(103, 'east_filler',  '华东填报审核员', 'ORG_EAST',  'FILLER,AUDITOR',
 'REPORT_FILL,FETCH_EXEC,AGGREGATE_EXEC,OVERRIDE_FORMULA,WITHDRAW,APPROVAL_CENTER,QUERY_REPORT,AUDIT_LOG', 1),
(104, 'east_reviewer','华东复核专员',   'ORG_EAST',  'REVIEWER',
 'REPORT_FILL,APPROVAL_CENTER,QUERY_REPORT,AUDIT_LOG', 1),
(105, 'north_filler', '华北填报审核员', 'ORG_NORTH', 'FILLER,AUDITOR',
 'REPORT_FILL,FETCH_EXEC,AGGREGATE_EXEC,OVERRIDE_FORMULA,WITHDRAW,APPROVAL_CENTER,QUERY_REPORT,AUDIT_LOG', 1),
(106, 'north_reviewer','华北复核专员',  'ORG_NORTH', 'REVIEWER',
 'REPORT_FILL,APPROVAL_CENTER,QUERY_REPORT,AUDIT_LOG', 1);

-- 3. 监审任务（2023-2025 天然气管输定价成本监审）
INSERT INTO OOS_PC_AUDIT_TASKS (
    TASK_GID, SYS_PARAM_GID, TASK_TITLE, IS_ENABLED, STOP_DATE, IS_REFERENCE, IS_DEFAULT,
    START_YEAR, END_YEAR, IS_DELETE, VERSION_ID, ARCHIVAL_STATUS, COMP_ID, CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME
) VALUES (
    1001, 9001, '2023-2025年天然气管道运输定价成本监审任务', 1, '2026-12-31 23:59:59+08', 0, 1,
    2023, 2025, 0, 1, 0, 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP
);

-- 4. 监审任务单位范围（下发全部演示单位）
INSERT INTO OOS_PC_AUDIT_TASK_SCOPE (
    TASK_SCOPE_GID, TASK_GID, IS_PUBLISH, SOURCE_COMP_ID, STOP_DATE, IS_DELETE, VERSION_ID,
    COMP_ID, CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME, IS_LOCKED
) VALUES
(1101, 1001, 1, 'ORG_HQ',     '2026-12-31 23:59:59+08', 0, 1, 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, 0),
(1102, 1001, 1, 'ORG_EAST',   '2026-12-31 23:59:59+08', 0, 1, 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, 0),
(1103, 1001, 1, 'ORG_NORTH',  '2026-12-31 23:59:59+08', 0, 1, 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, 0),
(1104, 1001, 1, 'ORG_WEST',   '2026-12-31 23:59:59+08', 0, 1, 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, 0),
(1105, 1001, 1, 'ORG_EAST_A', '2026-12-31 23:59:59+08', 0, 1, 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, 0),
(1106, 1001, 1, 'ORG_EAST_B', '2026-12-31 23:59:59+08', 0, 1, 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, 0);

-- 5. 监审数据版本（D1 基础版）及扩展表
INSERT INTO OOS_PC_AUDIT_DATA_VERSION (
    DATA_VERSION_GID, MODEL_DATA_GID, P_DATA_VERSION_GID, IS_DEFAULT, TASK_GID, DETAIL_DESC,
    CAL_VERSION, SETTLE_VERSION_NAME, COMP_ID, CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME,
    AUDIT_VERSION_TYPE, COMPANY_CODE, MAP_STATE, STRATEGY_TYPE, BATCH_NO
) VALUES (
    2001, 'MODEL_2025', NULL, 1, 1001, '2023-2025成本监审基础报送版本',
    'D1', 'D1-基础版', 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP,
    0, '1000', 1, 0, 'BATCH_2025_01'
);

INSERT INTO OOS_PC_RPT_VERSION_EXT (
    DATA_VERSION_GID, IS_FROZEN, COPY_STATE, COPIED_FROM_VERSION_GID, VERSION_REV, COPY_EXEC_GID,
    CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER
) VALUES (
    2001, 0, 'READY', NULL, 1, NULL,
    CURRENT_TIMESTAMP, 'admin', CURRENT_TIMESTAMP, 'admin'
);

-- 6. 示例资料目录（启动时可同步导入交接包中全部 36 张模板并按需挂载至资料目录）
INSERT INTO OOS_PC_SOURCE_INDEX (
    SOURCE_INDEX_GID, TASK_GID, P_SOURCE_INDEX_GID, SYS_PARAM_GID, IS_LEAF, COST_MONITOR_ID,
    PRJ_NAME, LABEL_NAME, IS_REQUIRE, FILE_TYPE, IS_COM_ANN, IS_EDIT, STRUCT_FLAG,
    REPORT_CAL, IS_NOT_CLCT, LOCAL_DATA, CLOSE_DATE, COMP_ID, CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME, DATA_JSON, TINY_REMARK
) VALUES
(3001, 1001, NULL, 9001, 1, 'S03', '表1-1基本情况表', '表1-1基本情况表', 1, 'EXCEL', 0, 1, 1, 'ALL', 0, 1, '2026-12-31 23:59:59+08', 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, '{}', '核心维度表'),
(3002, 1001, NULL, 9001, 1, 'S04', '表1-2会计主体相关性表', '表1-2会计主体相关性表', 1, 'EXCEL', 0, 1, 1, 'ALL', 0, 1, '2026-12-31 23:59:59+08', 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, '{}', '实体明细-会计主体'),
(3003, 1001, NULL, 9001, 1, 'S09', '表3-4租出资产申报表', '表3-4租出资产申报表', 1, 'EXCEL', 0, 1, 1, 'ALL', 0, 1, '2026-12-31 23:59:59+08', 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, '{}', '实体明细-特殊资产'),
(3004, 1001, NULL, 9001, 1, 'S13', '表3-8政府和社会无偿投入或移交形成资产申报表', '表3-8无偿投入资产(双块)', 1, 'EXCEL', 0, 1, 1, 'ALL', 0, 1, '2026-12-31 23:59:59+08', 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, '{}', '双数据块统一审批样例'),
(3005, 1001, NULL, 9001, 1, 'S18', '表4-2各业务收入成本情况表', '表4-2各业务收入成本情况表', 1, 'EXCEL', 0, 1, 1, 'ALL', 0, 1, '2026-12-31 23:59:59+08', 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, '{}', '多层表头维度表'),
(3006, 1001, NULL, 9001, 1, 'S19', '表4-3受托运维业务收入成本情况表', '表4-3受托运维业务收入成本情况表', 1, 'EXCEL', 0, 1, 1, 'ALL', 1, 1, '2026-12-31 23:59:59+08', 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, '{}', '预置资产列(禁汇总)'),
(3007, 1001, NULL, 9001, 1, 'S20', '表4-4受托运维收入申报表_XX年', '表4-4受托运维收入申报表', 1, 'EXCEL', 1, 1, 1, 'ALL', 0, 1, '2026-12-31 23:59:59+08', 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, '{}', '公共JSON明细表'),
(3008, 1001, NULL, 9001, 1, 'S32', '表4-16输气损耗相关情况表_XX年', '表4-16输气损耗相关情况表', 1, 'EXCEL', 1, 1, 1, 'ALL', 1, 1, '2026-12-31 23:59:59+08', 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP, '{}', '32行固定分区(禁汇总)');

-- 7. 开发预置资源目录（实体目录、枚举字典、模拟中台与内部接口）
INSERT INTO OOS_PC_RPT_RESOURCE (
    RESOURCE_GID, RESOURCE_CODE, RESOURCE_VERSION, RESOURCE_KIND, RESOURCE_NAME,
    IMPLEMENTATION_REF, CONTRACT_JSON, CONTENT_HASH, IS_ENABLED, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER
) VALUES
-- 实体目录
(8001, 'ENTITY_ACCOUNT_SUBJECT', '1.0', 'ENTITY_CATALOG', '会计主体相关性实体', 'OOS_PC_ACCOUNT_ENTITY_REL',
 '{"table":"OOS_PC_ACCOUNT_ENTITY_REL","pk":"ACC_ENT_REL_GID","columns":[{"code":"COMP_NAME","name":"单位名称","type":"TEXT","maxLength":200},{"code":"ACCOUNT_BOOK_NAME","name":"账套名称","type":"TEXT","maxLength":200},{"code":"CORRELATION_TYPE","name":"相关性类别","type":"TEXT","maxLength":64},{"code":"IS_GAS_PIPE","name":"是否管输主体","type":"BOOLEAN"},{"code":"REMARK","name":"备注","type":"TEXT","maxLength":500}]}'::jsonb,
 'HASH_ENT_ACC_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'),
(8002, 'ENTITY_SPEC_ASSET', '1.0', 'ENTITY_CATALOG', '特殊资产卡片实体', 'OOS_PC_SPEC_ASSET_CARD',
 '{"table":"OOS_PC_SPEC_ASSET_CARD","pk":"SPEC_ASSET_CARD_GID","columns":[{"code":"ASSET_CODE","name":"资产编码","type":"TEXT","maxLength":64},{"code":"ASSET_NAME","name":"资产名称","type":"TEXT","maxLength":200},{"code":"ASSET_TYPE","name":"资产类型","type":"ENUM","dictCode":"DICT_ASSET_TYPE"},{"code":"ORIGINAL_VALUE","name":"资产原值","type":"NUMBER","precision":19,"scale":2},{"code":"NET_VALUE","name":"资产净值","type":"NUMBER","precision":19,"scale":2},{"code":"DEPRECIATION_YEAR","name":"年折旧额","type":"NUMBER","precision":19,"scale":2},{"code":"REMARK","name":"备注","type":"TEXT","maxLength":500}]}'::jsonb,
 'HASH_ENT_ASSET_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'),
(8003, 'ENTITY_SPEC_VOUCHER', '1.0', 'ENTITY_CATALOG', '特殊凭证明细实体', 'OOS_PC_AUDIT_SPEC_CERTS',
 '{"table":"OOS_PC_AUDIT_SPEC_CERTS","pk":"AUDIT_SPEC_CERTS_GID","columns":[{"code":"DOCUMENT_NO","name":"凭证号","type":"TEXT","maxLength":64},{"code":"ACC_PERIOD","name":"会计期间","type":"TEXT","maxLength":20},{"code":"SUBJECT_CODE","name":"科目编码","type":"TEXT","maxLength":64},{"code":"SUBJECT_NAME","name":"科目名称","type":"TEXT","maxLength":200},{"code":"AMOUNT","name":"金额","type":"NUMBER","precision":19,"scale":2},{"code":"SUMMARY","name":"摘要","type":"TEXT","maxLength":500}]}'::jsonb,
 'HASH_ENT_VOUCHER_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'),
-- 预置枚举字典
(8101, 'DICT_ASSET_TYPE', '1.0', 'ENUM_DICT', '枚举-资产类型', 'builtin:dict:asset_type',
 '{"items":[{"key":"PIPELINE","label":"天然气管道"},{"key":"STATION","label":"站场设施"},{"key":"LAND","label":"土地使用权"},{"key":"BUILDING","label":"房屋建筑物"},{"key":"OTHER","label":"其他资产"}]}'::jsonb,
 'HASH_DICT_ASSET_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'),
(8102, 'DICT_YES_NO', '1.0', 'ENUM_DICT', '枚举-是否', 'builtin:dict:yes_no',
 '{"items":[{"key":"Y","label":"是"},{"key":"N","label":"否"}]}'::jsonb,
 'HASH_DICT_YN_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'),
-- 预置取数接口（中台/内部）
(8201, 'IF_MID_BASIC_INDICATORS', '1.0', 'FETCH_API', '中台-基本情况财务指标接口', 'mock://mid-platform/basic-indicators',
 '{"mode":"DIMENSION","params":["compCode","year"],"returnFields":["itemCode","itemName","val2023","val2024","val2025"],"supportsPaging":true}'::jsonb,
 'HASH_IF_BASIC_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'),
(8202, 'IF_MID_TRUST_REVENUE', '1.0', 'FETCH_API', '中台-受托运维收入明细接口', 'mock://mid-platform/trust-revenue',
 '{"mode":"PUBLIC_DETAIL","params":["compCode","year"],"returnFields":["contractNo","customerName","serviceType","revenueAmt","taxRate","remark"],"supportsPaging":true}'::jsonb,
 'HASH_IF_TRUST_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'),
(8203, 'IF_MID_RENTAL_ASSETS', '1.0', 'FETCH_API', '中台-租出资产卡片接口', 'mock://mid-platform/rental-assets',
 '{"mode":"ENTITY_DETAIL","entityCode":"ENTITY_SPEC_ASSET","params":["compCode","year"],"returnFields":["assetCode","assetName","assetType","originalValue","netValue","depreciationYear"],"supportsPaging":true}'::jsonb,
 'HASH_IF_ASSET_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'),
(8204, 'IF_INNER_COST_SUMMARY', '1.0', 'FETCH_API', '内部-明细分组统计结果接口', 'mock://internal/cost-summary',
 '{"mode":"DIMENSION","params":["taskGid","dataVersionGid","compCode","year"],"returnFields":["itemCode","totalAmount"],"supportsPaging":false}'::jsonb,
 'HASH_IF_INNER_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system');
