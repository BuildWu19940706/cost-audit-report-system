-- 升级 IF_MID_BASIC_INDICATORS 契约：支持表1-1基本情况表三大块全量数据行（含 remark 备注字段）
UPDATE OOS_PC_RPT_RESOURCE
SET RESOURCE_NAME = '中台-基本情况表全量指标接口(表1-1)',
    CONTRACT_JSON = '{"mode":"DIMENSION","params":["compCode","year"],"returnFields":["itemCode","itemName","val2023","val2024","val2025","remark"],"supportsPaging":true,"notes":"返回表1-1基本情况表 ROW_8~ROW_74 全量财务、人员与管输生产指标，推荐按 itemCode 匹配"}'::jsonb,
    CONTENT_HASH = 'HASH_IF_BASIC_V2',
    LAST_UP_TIME = CURRENT_TIMESTAMP,
    LS_MODIFIER = 'system'
WHERE RESOURCE_CODE = 'IF_MID_BASIC_INDICATORS';
