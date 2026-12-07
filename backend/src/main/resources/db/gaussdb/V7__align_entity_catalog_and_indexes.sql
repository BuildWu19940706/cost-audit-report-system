-- V7: 对齐三类物理实体目录真实列名、统一枚举字典入库、补齐核心高频查询索引

-- 1. 对齐三类物理实体目录契约（与 V1 存量实体物理表列名 100% 一致，杜绝保存静默丢数）
UPDATE OOS_PC_RPT_RESOURCE
SET CONTRACT_JSON = '{"table":"OOS_PC_ACCOUNT_ENTITY_REL","pk":"ACC_ENT_REL_GID","columns":[{"code":"ACC_BOOK_CODE","name":"账簿编号","type":"TEXT","maxLength":50},{"code":"ACC_BOOK_NAME","name":"会计主体名称","type":"TEXT","maxLength":200},{"code":"ACC_BOO_NAME","name":"会计账套名称","type":"TEXT","maxLength":200},{"code":"PAR_GROU_ACC","name":"所属上级公司","type":"TEXT","maxLength":200},{"code":"IS_MAIN_BIZ_POWER","name":"是否主营管输业务","type":"BOOLEAN"},{"code":"COST_RELA","name":"成本相关性","type":"NUMBER","precision":2,"scale":0},{"code":"REMARK","name":"备注","type":"TEXT","maxLength":4000}]}'::jsonb,
    CONTENT_HASH = 'HASH_ENT_ACC_V2',
    LAST_UP_TIME = CURRENT_TIMESTAMP,
    LS_MODIFIER = 'system'
WHERE RESOURCE_CODE = 'ENTITY_ACCOUNT_SUBJECT';

UPDATE OOS_PC_RPT_RESOURCE
SET CONTRACT_JSON = '{"table":"OOS_PC_SPEC_ASSET_CARD","pk":"SPEC_ASSET_CARD_GID","columns":[{"code":"ASSET_CODE","name":"资产编码","type":"TEXT","maxLength":200},{"code":"ASSET_NAME","name":"资产名称","type":"TEXT","maxLength":2000},{"code":"ASSET_TYPE","name":"资产类型","type":"ENUM","dictCode":"DICT_ASSET_TYPE"},{"code":"ACC_ASSE_ORI_VAL","name":"资产原值","type":"NUMBER","precision":19,"scale":2},{"code":"ACC_NET_VAL","name":"资产净值","type":"NUMBER","precision":19,"scale":2},{"code":"ACC_ACC_DEP_YEAR","name":"年折旧额","type":"NUMBER","precision":19,"scale":2},{"code":"REMARK","name":"备注","type":"TEXT","maxLength":2000}]}'::jsonb,
    CONTENT_HASH = 'HASH_ENT_ASSET_V2',
    LAST_UP_TIME = CURRENT_TIMESTAMP,
    LS_MODIFIER = 'system'
WHERE RESOURCE_CODE = 'ENTITY_SPEC_ASSET';

UPDATE OOS_PC_RPT_RESOURCE
SET CONTRACT_JSON = '{"table":"OOS_PC_AUDIT_SPEC_CERTS","pk":"AUDIT_SPEC_CERTS_GID","columns":[{"code":"DOCUMENT_NO","name":"凭证号","type":"TEXT","maxLength":500},{"code":"FISC_MONTH","name":"会计期间","type":"NUMBER","precision":10,"scale":0},{"code":"SUB_CODE","name":"科目编码","type":"TEXT","maxLength":200},{"code":"SUB_NAME","name":"科目名称","type":"TEXT","maxLength":2000},{"code":"AMT","name":"金额","type":"NUMBER","precision":19,"scale":2},{"code":"ENTRY_SUMY","name":"摘要","type":"TEXT","maxLength":2000},{"code":"REMARK","name":"备注","type":"TEXT","maxLength":4000}]}'::jsonb,
    CONTENT_HASH = 'HASH_ENT_VOUCHER_V2',
    LAST_UP_TIME = CURRENT_TIMESTAMP,
    LS_MODIFIER = 'system'
WHERE RESOURCE_CODE = 'ENTITY_SPEC_VOUCHER';

-- 2. 统一枚举字典入库（消除 SystemMetaController 硬编码双源分裂）
UPDATE OOS_PC_RPT_RESOURCE
SET CONTRACT_JSON = '{"items":[{"key":"PIPELINE","label":"天然气管道"},{"key":"STATION","label":"压气/分输站场"},{"key":"EQUIPMENT","label":"专用设备"},{"key":"LAND","label":"土地使用权"},{"key":"BUILDING","label":"房屋建筑物"},{"key":"OTHER","label":"其他资产"}],"aliases":["ASSET_TYPE"]}'::jsonb,
    CONTENT_HASH = 'HASH_DICT_ASSET_V2',
    LAST_UP_TIME = CURRENT_TIMESTAMP,
    LS_MODIFIER = 'system'
WHERE RESOURCE_CODE = 'DICT_ASSET_TYPE';

INSERT INTO OOS_PC_RPT_RESOURCE (
    RESOURCE_GID, RESOURCE_CODE, RESOURCE_VERSION, RESOURCE_KIND, RESOURCE_NAME,
    IMPLEMENTATION_REF, CONTRACT_JSON, CONTENT_HASH, IS_ENABLED, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER
)
SELECT 8103, 'DICT_SERVICE_TYPE', '1.0', 'ENUM_DICT', '枚举-运维服务类型', 'builtin:dict:service_type',
       '{"items":[{"key":"管线代维","label":"管线代维"},{"key":"站场巡检","label":"站场巡检"},{"key":"应急抢修","label":"应急抢修"},{"key":"技术咨询","label":"技术咨询"}],"aliases":["SERVICE_TYPE"]}'::jsonb,
       'HASH_DICT_SERVICE_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'
WHERE NOT EXISTS (SELECT 1 FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'DICT_SERVICE_TYPE');

INSERT INTO OOS_PC_RPT_RESOURCE (
    RESOURCE_GID, RESOURCE_CODE, RESOURCE_VERSION, RESOURCE_KIND, RESOURCE_NAME,
    IMPLEMENTATION_REF, CONTRACT_JSON, CONTENT_HASH, IS_ENABLED, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER
)
SELECT 8104, 'DICT_ENTITY_REL_TYPE', '1.0', 'ENUM_DICT', '枚举-会计主体相关性', 'builtin:dict:entity_rel_type',
       '{"items":[{"key":"CORE","label":"直接相关（核心管输）"},{"key":"SHARED","label":"共同相关（需分摊）"},{"key":"UNRELATED","label":"无关业务（应剔除）"}],"aliases":["ENTITY_REL_TYPE"]}'::jsonb,
       'HASH_DICT_ENT_REL_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'
WHERE NOT EXISTS (SELECT 1 FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'DICT_ENTITY_REL_TYPE');

INSERT INTO OOS_PC_RPT_RESOURCE (
    RESOURCE_GID, RESOURCE_CODE, RESOURCE_VERSION, RESOURCE_KIND, RESOURCE_NAME,
    IMPLEMENTATION_REF, CONTRACT_JSON, CONTENT_HASH, IS_ENABLED, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER
)
SELECT 8105, 'DICT_PIPELINE_TYPE', '1.0', 'ENUM_DICT', '枚举-管道类别', 'builtin:dict:pipeline_type',
       '{"items":[{"key":"TRUNK","label":"干线管道"},{"key":"BRANCH","label":"支线管道"},{"key":"INTERCONNECT","label":"联络线"}],"aliases":["PIPELINE_TYPE"]}'::jsonb,
       'HASH_DICT_PIPE_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'
WHERE NOT EXISTS (SELECT 1 FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'DICT_PIPELINE_TYPE');

INSERT INTO OOS_PC_RPT_RESOURCE (
    RESOURCE_GID, RESOURCE_CODE, RESOURCE_VERSION, RESOURCE_KIND, RESOURCE_NAME,
    IMPLEMENTATION_REF, CONTRACT_JSON, CONTENT_HASH, IS_ENABLED, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER
)
SELECT 8106, 'DICT_REPORT_BASIS', '1.0', 'ENUM_DICT', '枚举-报送口径', 'builtin:dict:report_basis',
       '{"items":[{"key":"MANAGEMENT","label":"管理口径"},{"key":"LEGAL","label":"法人口径"}],"aliases":["REPORT_BASIS"]}'::jsonb,
       'HASH_DICT_BASIS_V1', 1, CURRENT_TIMESTAMP, 'system', CURRENT_TIMESTAMP, 'system'
WHERE NOT EXISTS (SELECT 1 FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'DICT_REPORT_BASIS');

-- 3. 补齐高频查询缺失索引
CREATE INDEX IF NOT EXISTS IDX_RPT_EXEC_SOURCE_SRC_REL ON OOS_PC_RPT_EXEC_SOURCE (SOURCE_REL_UNIT_GID);
CREATE INDEX IF NOT EXISTS IDX_RPT_CHANGE_LOG_TASK_TIME ON OOS_PC_RPT_CHANGE_LOG (TASK_GID, ACTED_AT DESC);
CREATE INDEX IF NOT EXISTS IDX_REL_UNIT_TASK_SRC ON OOS_PC_SOURCE_IND_REL_UNIT (TASK_GID, SOURCE_INDEX_GID);
CREATE INDEX IF NOT EXISTS IDX_TMPL_VER_TMPL_STATE ON OOS_PC_RPT_TMPL_VERSION (TMPL_GID, VERSION_STATE);
