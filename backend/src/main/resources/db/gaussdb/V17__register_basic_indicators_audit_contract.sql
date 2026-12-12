-- 登记 IF_MID_BASIC_INDICATORS_AUDIT（中台-基本情况财务指标接口，审定口径）契约
-- 该接口此前仅有 MockExternalFetchAdapter 分支，OOS_PC_RPT_RESOURCE 未登记，配置界面无候选字段、发布前校验无契约可用
-- 返回行与申报口径接口（8201）同构，仅为表1-1基本情况表 ROW_8~ROW_74 的审定数

INSERT INTO OOS_PC_RPT_RESOURCE (
    RESOURCE_GID, RESOURCE_CODE, RESOURCE_VERSION, RESOURCE_KIND, RESOURCE_NAME,
    IMPLEMENTATION_REF, CONTRACT_JSON, CONTENT_HASH, IS_ENABLED, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER
)
SELECT 8205, 'IF_MID_BASIC_INDICATORS_AUDIT', '1.0', 'FETCH_API', '中台-基本情况财务指标接口（审定口径）',
       'mock://mid-platform/basic-indicators-audit',
       '{"mode":"DIMENSION","params":["compCode","year"],"returnFields":["itemCode","itemName","val2023","val2024","val2025","remark"],"supportsPaging":true,"notes":"返回表1-1基本情况表 ROW_8~ROW_74 的审定口径数据，结构与 IF_MID_BASIC_INDICATORS 一致，推荐按 itemCode 匹配"}'::jsonb,
       'HASH_IF_BASIC_AUDIT_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'
WHERE NOT EXISTS (SELECT 1 FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'IF_MID_BASIC_INDICATORS_AUDIT');

-- 存量环境已手工登记但契约缺失或过期时，以本脚本为准补齐契约字段
UPDATE OOS_PC_RPT_RESOURCE
SET RESOURCE_NAME = '中台-基本情况财务指标接口（审定口径）',
    CONTRACT_JSON = '{"mode":"DIMENSION","params":["compCode","year"],"returnFields":["itemCode","itemName","val2023","val2024","val2025","remark"],"supportsPaging":true,"notes":"返回表1-1基本情况表 ROW_8~ROW_74 的审定口径数据，结构与 IF_MID_BASIC_INDICATORS 一致，推荐按 itemCode 匹配"}'::jsonb,
    CONTENT_HASH = 'HASH_IF_BASIC_AUDIT_V1',
    LAST_UP_TIME = CURRENT_TIMESTAMP,
    LS_MODIFIER = 'system'
WHERE RESOURCE_CODE = 'IF_MID_BASIC_INDICATORS_AUDIT';
