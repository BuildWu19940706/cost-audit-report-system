-- CR-026：登记独立的中台多单位联合分页查询逻辑资源 IF_MID_TRUST_REVENUE_QUERY（8206）
-- 隔离既有填报取数资源 8202（IF_MID_TRUST_REVENUE），确保填报取数调用与契约保持不变

INSERT INTO OOS_PC_RPT_RESOURCE (
    RESOURCE_GID, RESOURCE_CODE, RESOURCE_VERSION, RESOURCE_KIND, RESOURCE_NAME,
    IMPLEMENTATION_REF, CONTRACT_JSON, CONTENT_HASH, IS_ENABLED, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER
)
SELECT 8206, 'IF_MID_TRUST_REVENUE_QUERY', '1.0', 'QUERY_API', '中台-受托运维收入联合分页查询接口',
       'mock://mid-platform/trust-revenue-query',
       '{"mode":"QUERY_JOINT_PAGE","supportsPaging":true,"supportsMultiOrg":true,"multiOrgParam":"compCodes","maxOrgCount":200,"rowOrgCodeField":"compCode","rowOrgNameField":"compName","supportedFilterModes":["EQ","LIKE","RANGE","IN"],"filterableFields":["compCode","compName","contractNo","customerName","serviceType","revenueAmt","taxRate","remark"],"params":["compCodes","year","filters","sortBy"],"returnFields":["compCode","compName","contractNo","customerName","serviceType","revenueAmt","taxRate","remark"],"notes":"CR-026 中台多单位联合分页查询契约：支持一次传入多单位编码数组 compCodes，下推 EQ/LIKE/RANGE/IN 条件并返回每行所属单位及全局总条数"}'::jsonb,
       'HASH_IF_TRUST_REV_QUERY_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'
WHERE NOT EXISTS (SELECT 1 FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'IF_MID_TRUST_REVENUE_QUERY');

UPDATE OOS_PC_RPT_RESOURCE
SET RESOURCE_NAME = '中台-受托运维收入联合分页查询接口',
    RESOURCE_KIND = 'QUERY_API',
    IMPLEMENTATION_REF = 'mock://mid-platform/trust-revenue-query',
    CONTRACT_JSON = '{"mode":"QUERY_JOINT_PAGE","supportsPaging":true,"supportsMultiOrg":true,"multiOrgParam":"compCodes","maxOrgCount":200,"rowOrgCodeField":"compCode","rowOrgNameField":"compName","supportedFilterModes":["EQ","LIKE","RANGE","IN"],"filterableFields":["compCode","compName","contractNo","customerName","serviceType","revenueAmt","taxRate","remark"],"params":["compCodes","year","filters","sortBy"],"returnFields":["compCode","compName","contractNo","customerName","serviceType","revenueAmt","taxRate","remark"],"notes":"CR-026 中台多单位联合分页查询契约：支持一次传入多单位编码数组 compCodes，下推 EQ/LIKE/RANGE/IN 条件并返回每行所属单位及全局总条数"}'::jsonb,
    CONTENT_HASH = 'HASH_IF_TRUST_REV_QUERY_V1',
    IS_ENABLED = 1,
    LAST_UP_TIME = CURRENT_TIMESTAMP,
    LS_MODIFIER = 'system'
WHERE RESOURCE_CODE = 'IF_MID_TRUST_REVENUE_QUERY';
