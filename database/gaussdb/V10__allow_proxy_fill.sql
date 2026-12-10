-- =====================================================================
-- V10: 任务绑定新增“是否允许上级代填下级数据”开关（默认允许）
-- 适用环境：openGauss / GaussDB
-- =====================================================================

ALTER TABLE OOS_PC_RPT_TASK_BINDING
    ADD COLUMN IF NOT EXISTS ALLOW_PROXY_FILL NUMERIC(2) DEFAULT 1 NOT NULL;

COMMENT ON COLUMN OOS_PC_RPT_TASK_BINDING.ALLOW_PROXY_FILL IS '是否允许上级代填下级数据 1允许 0禁止 默认1';
