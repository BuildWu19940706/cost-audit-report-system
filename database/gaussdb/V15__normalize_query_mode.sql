-- V15: 查询匹配方式词表统一（FUZZY→LIKE，EXACT/PERIOD→EQ）
-- 仅改写字段配置 JSON 中的 queryMode，不动数据与其它配置；openGauss 列为 JSONB，需转 text 再回写

UPDATE OOS_PC_RPT_BOUND_FIELD
SET FIELD_CONFIG_JSON = (REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(FIELD_CONFIG_JSON::text, '"queryMode":"FUZZY"', '"queryMode":"LIKE"'), '"queryMode": "FUZZY"', '"queryMode": "LIKE"'), '"queryMode":"EXACT"', '"queryMode":"EQ"'), '"queryMode": "EXACT"', '"queryMode": "EQ"'), '"queryMode":"PERIOD"', '"queryMode":"EQ"'), '"queryMode": "PERIOD"', '"queryMode": "EQ"'))::jsonb;

UPDATE OOS_PC_RPT_DIM_FIELD
SET FIELD_CONFIG_JSON = (REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(FIELD_CONFIG_JSON::text, '"queryMode":"FUZZY"', '"queryMode":"LIKE"'), '"queryMode": "FUZZY"', '"queryMode": "LIKE"'), '"queryMode":"EXACT"', '"queryMode":"EQ"'), '"queryMode": "EXACT"', '"queryMode": "EQ"'), '"queryMode":"PERIOD"', '"queryMode":"EQ"'), '"queryMode": "PERIOD"', '"queryMode": "EQ"'))::jsonb;

UPDATE OOS_PC_RPT_DTL_FIELD
SET FIELD_CONFIG_JSON = (REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(FIELD_CONFIG_JSON::text, '"queryMode":"FUZZY"', '"queryMode":"LIKE"'), '"queryMode": "FUZZY"', '"queryMode": "LIKE"'), '"queryMode":"EXACT"', '"queryMode":"EQ"'), '"queryMode": "EXACT"', '"queryMode": "EQ"'), '"queryMode":"PERIOD"', '"queryMode":"EQ"'), '"queryMode": "PERIOD"', '"queryMode": "EQ"'))::jsonb;
