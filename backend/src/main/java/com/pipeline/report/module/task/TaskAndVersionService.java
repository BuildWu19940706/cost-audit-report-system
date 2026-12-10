package com.pipeline.report.module.task;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.*;
import com.pipeline.report.module.job.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class TaskAndVersionService {

    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final MenuAuthAdapter authAdapter;
    private final AuditLogService auditLogService;

    public List<Map<String, Object>> listTasks() {
        return jdbcTemplate.query(
                "SELECT TASK_GID, TASK_TITLE, START_YEAR, END_YEAR, IS_ENABLED, ARCHIVAL_STATUS, STOP_DATE " +
                "FROM OOS_PC_AUDIT_TASKS WHERE IS_DELETE = 0 ORDER BY TASK_GID",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("taskGid", rs.getLong("TASK_GID"));
                    m.put("taskTitle", rs.getString("TASK_TITLE"));
                    m.put("startYear", rs.getInt("START_YEAR"));
                    m.put("endYear", rs.getInt("END_YEAR"));
                    m.put("enabled", rs.getInt("IS_ENABLED") == 1);
                    m.put("archived", rs.getInt("ARCHIVAL_STATUS") == 1);
                    m.put("stopDate", rs.getTimestamp("STOP_DATE") != null ? rs.getTimestamp("STOP_DATE").toInstant() : null);
                    return m;
                }
        );
    }

    public List<Map<String, Object>> listTaskScopes(Long taskGid) {
        authAdapter.requireMenu("TASK_SETTING");
        return jdbcTemplate.query(
                "SELECT s.TASK_SCOPE_GID, s.TASK_GID, s.SOURCE_COMP_ID, s.IS_PUBLISH, s.IS_LOCKED, " +
                "o.COMP_CODE, o.COMP_NAME, o.PARENT_COMP_ID, o.ORG_LEVEL " +
                "FROM OOS_PC_AUDIT_TASK_SCOPE s LEFT JOIN SYS_MOCK_ORG o ON s.SOURCE_COMP_ID = o.COMP_ID " +
                "WHERE s.TASK_GID = ? AND s.IS_DELETE = 0 ORDER BY o.SORT_NO, s.SOURCE_COMP_ID",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("taskScopeGid", rs.getLong("TASK_SCOPE_GID"));
                    m.put("taskGid", rs.getLong("TASK_GID"));
                    m.put("sourceCompId", rs.getString("SOURCE_COMP_ID"));
                    m.put("compCode", rs.getString("COMP_CODE"));
                    m.put("compName", rs.getString("COMP_NAME"));
                    m.put("parentCompId", rs.getString("PARENT_COMP_ID"));
                    m.put("orgLevel", rs.getInt("ORG_LEVEL"));
                    m.put("published", rs.getInt("IS_PUBLISH") == 1);
                    m.put("locked", rs.getInt("IS_LOCKED") == 1);
                    return m;
                },
                taskGid
        );
    }

    @Transactional
    public void updateTaskScope(Long taskGid, String sourceCompId, Boolean published, Boolean locked) {
        authAdapter.requireMenu("TASK_SETTING");
        if (published == null && locked == null) {
            throw new BizException("VALIDATION_ERROR", "未指定要变更的范围状态（下发/锁定）");
        }
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        int affected = 0;
        if (published != null) {
            affected += jdbcTemplate.update(
                    "UPDATE OOS_PC_AUDIT_TASK_SCOPE SET IS_PUBLISH = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                    "WHERE TASK_GID = ? AND SOURCE_COMP_ID = ? AND COALESCE(IS_DELETE, 0) = 0",
                    published ? 1 : 0, now, user, taskGid, sourceCompId
            );
        }
        if (locked != null) {
            affected += jdbcTemplate.update(
                    "UPDATE OOS_PC_AUDIT_TASK_SCOPE SET IS_LOCKED = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                    "WHERE TASK_GID = ? AND SOURCE_COMP_ID = ? AND COALESCE(IS_DELETE, 0) = 0",
                    locked ? 1 : 0, now, user, taskGid, sourceCompId
            );
        }
        // G01：服务端必须确认确实命中范围行，避免前端持有失效单位编码时静默“成功”
        if (affected == 0) {
            throw new BizException("NOT_FOUND", "任务范围内不存在该单位: " + sourceCompId);
        }
    }

    public List<Map<String, Object>> listDataVersions(Long taskGid) {
        return jdbcTemplate.query(
                "SELECT v.DATA_VERSION_GID, v.TASK_GID, v.CAL_VERSION, v.SETTLE_VERSION_NAME, v.DETAIL_DESC, v.IS_DEFAULT, " +
                "COALESCE(e.IS_FROZEN, 0) AS IS_FROZEN, COALESCE(e.COPY_STATE, 'READY') AS COPY_STATE, " +
                "e.COPIED_FROM_VERSION_GID, COALESCE(e.VERSION_REV, 1) AS VERSION_REV, e.FETCH_PROFILE_GID, " +
                "fp.PROFILE_CODE AS FETCH_PROFILE_CODE, fp.PROFILE_NAME AS FETCH_PROFILE_NAME, v.CRE_TIME, " +
                "(SELECT pv.SETTLE_VERSION_NAME FROM OOS_PC_AUDIT_DATA_VERSION pv WHERE pv.DATA_VERSION_GID = e.COPIED_FROM_VERSION_GID) AS COPIED_FROM_NAME, " +
                "(SELECT COUNT(1) FROM OOS_PC_SOURCE_IND_REL_UNIT u WHERE u.DATA_VERSION_GID = v.DATA_VERSION_GID) AS INSTANCE_COUNT " +
                "FROM OOS_PC_AUDIT_DATA_VERSION v " +
                "LEFT JOIN OOS_PC_RPT_VERSION_EXT e ON v.DATA_VERSION_GID = e.DATA_VERSION_GID " +
                "LEFT JOIN OOS_PC_RPT_FETCH_PROFILE fp ON e.FETCH_PROFILE_GID = fp.PROFILE_GID " +
                "WHERE v.TASK_GID = ? ORDER BY v.DATA_VERSION_GID",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("dataVersionGid", rs.getLong("DATA_VERSION_GID"));
                    m.put("taskGid", rs.getLong("TASK_GID"));
                    m.put("calVersion", rs.getString("CAL_VERSION"));
                    m.put("versionName", rs.getString("SETTLE_VERSION_NAME"));
                    m.put("detailDesc", rs.getString("DETAIL_DESC"));
                    m.put("isDefault", rs.getInt("IS_DEFAULT") == 1);
                    m.put("frozen", rs.getInt("IS_FROZEN") == 1);
                    m.put("copyState", rs.getString("COPY_STATE"));
                    m.put("copiedFromVersionGid", rs.getObject("COPIED_FROM_VERSION_GID") != null ? rs.getLong("COPIED_FROM_VERSION_GID") : null);
                    m.put("copiedFromVersionName", rs.getString("COPIED_FROM_NAME"));
                    m.put("instanceCount", rs.getInt("INSTANCE_COUNT"));
                    m.put("versionRev", rs.getInt("VERSION_REV"));
                    m.put("fetchProfileGid", rs.getObject("FETCH_PROFILE_GID") != null ? rs.getLong("FETCH_PROFILE_GID") : null);
                    m.put("fetchProfileCode", rs.getString("FETCH_PROFILE_CODE"));
                    m.put("fetchProfileName", rs.getString("FETCH_PROFILE_NAME"));
                    m.put("creTime", rs.getTimestamp("CRE_TIME") != null ? rs.getTimestamp("CRE_TIME").toInstant() : null);
                    return m;
                },
                taskGid
        );
    }

    /**
     * 登记组织调动（V-02：按生效日期更新组织直属上级关系，用于验证跨单位汇总按当天组织树执行）。
     */
    public List<Map<String, Object>> listOrgTransfers(Long taskGid) {
        authAdapter.requireMenu("TASK_SETTING");
        return jdbcTemplate.query(
                "SELECT t.TRANSFER_GID, t.TASK_GID, t.COMP_ID, t.OLD_PARENT_COMP_ID, t.NEW_PARENT_COMP_ID, " +
                "t.EFFECTIVE_DATE, t.REASON, t.CRE_TIME, t.FOUNDER, " +
                "o.COMP_NAME, op.COMP_NAME AS OLD_PARENT_NAME, np.COMP_NAME AS NEW_PARENT_NAME " +
                "FROM SYS_MOCK_ORG_TRANSFER t " +
                "LEFT JOIN SYS_MOCK_ORG o ON t.COMP_ID = o.COMP_ID " +
                "LEFT JOIN SYS_MOCK_ORG op ON t.OLD_PARENT_COMP_ID = op.COMP_ID " +
                "LEFT JOIN SYS_MOCK_ORG np ON t.NEW_PARENT_COMP_ID = np.COMP_ID " +
                "WHERE t.TASK_GID = ? ORDER BY t.EFFECTIVE_DATE DESC, t.TRANSFER_GID DESC",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("transferGid", rs.getLong("TRANSFER_GID"));
                    m.put("taskGid", rs.getLong("TASK_GID"));
                    m.put("compId", rs.getString("COMP_ID"));
                    m.put("compName", rs.getString("COMP_NAME"));
                    m.put("oldParentCompId", rs.getString("OLD_PARENT_COMP_ID"));
                    m.put("oldParentName", rs.getString("OLD_PARENT_NAME"));
                    m.put("newParentCompId", rs.getString("NEW_PARENT_COMP_ID"));
                    m.put("newParentName", rs.getString("NEW_PARENT_NAME"));
                    m.put("effectiveDate", rs.getDate("EFFECTIVE_DATE") != null ? rs.getDate("EFFECTIVE_DATE").toLocalDate().toString() : null);
                    m.put("reason", rs.getString("REASON"));
                    m.put("founder", rs.getString("FOUNDER"));
                    return m;
                },
                taskGid
        );
    }

    @Transactional
    public Map<String, Object> recordOrgTransfer(Long taskGid, String compId, String newParentCompId, String effectiveDateStr, String reason) {
        authAdapter.requireMenu("TASK_SETTING");
        if (compId == null || newParentCompId == null || compId.equals(newParentCompId)) {
            throw new BizException("VALIDATION_ERROR", "调动单位与调入上级不能相同");
        }
        Map<String, Object> targetOrg = jdbcTemplate.queryForMap(
                "SELECT COMP_ID, COMP_NAME, PARENT_COMP_ID, ORG_PATH, ORG_LEVEL FROM SYS_MOCK_ORG WHERE COMP_ID = ?", compId);
        Map<String, Object> newParent = jdbcTemplate.queryForMap(
                "SELECT COMP_ID, COMP_NAME, ORG_PATH, ORG_LEVEL FROM SYS_MOCK_ORG WHERE COMP_ID = ?", newParentCompId);

        String oldPath = String.valueOf(targetOrg.get("ORG_PATH"));
        String newParentPath = String.valueOf(newParent.get("ORG_PATH"));
        if (newParentPath.startsWith(oldPath + "/") || newParentPath.equals(oldPath)) {
            throw new BizException("HIERARCHY_CONFLICT", "不能将单位调动至其自身或下级单位名下（防止组织树成环）");
        }

        java.time.LocalDate effDate = (effectiveDateStr != null && !effectiveDateStr.isBlank())
                ? java.time.LocalDate.parse(effectiveDateStr) : java.time.LocalDate.now();
        String oldParent = targetOrg.get("PARENT_COMP_ID") != null ? targetOrg.get("PARENT_COMP_ID").toString() : null;
        long transferGid = idGenerator.nextId();
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        jdbcTemplate.update(
                "INSERT INTO SYS_MOCK_ORG_TRANSFER (TRANSFER_GID, TASK_GID, COMP_ID, OLD_PARENT_COMP_ID, NEW_PARENT_COMP_ID, EFFECTIVE_DATE, REASON, CRE_TIME, FOUNDER) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                transferGid, taskGid, compId, oldParent, newParentCompId, java.sql.Date.valueOf(effDate),
                reason != null ? reason : "监审任务组织关系调整", now, user
        );

        boolean appliedNow = !effDate.isAfter(java.time.LocalDate.now());
        if (appliedNow) {
            int newLevel = ((Number) newParent.get("ORG_LEVEL")).intValue() + 1;
            int oldLevel = ((Number) targetOrg.get("ORG_LEVEL")).intValue();
            int levelDelta = newLevel - oldLevel;
            String newPath = newParentPath + "/" + compId;

            jdbcTemplate.update(
                    "UPDATE SYS_MOCK_ORG SET PARENT_COMP_ID = ?, ORG_LEVEL = ?, ORG_PATH = ? WHERE COMP_ID = ?",
                    newParentCompId, newLevel, newPath, compId);

            // 同步刷新所有下级子孙的 ORG_PATH 与 ORG_LEVEL
            List<Map<String, Object>> descendants = jdbcTemplate.queryForList(
                    "SELECT COMP_ID, ORG_PATH, ORG_LEVEL FROM SYS_MOCK_ORG WHERE ORG_PATH LIKE ?",
                    oldPath + "/%");
            for (Map<String, Object> d : descendants) {
                String dPath = String.valueOf(d.get("ORG_PATH"));
                String updatedPath = newPath + dPath.substring(oldPath.length());
                int updatedLevel = ((Number) d.get("ORG_LEVEL")).intValue() + levelDelta;
                jdbcTemplate.update(
                        "UPDATE SYS_MOCK_ORG SET ORG_PATH = ?, ORG_LEVEL = ? WHERE COMP_ID = ?",
                        updatedPath, updatedLevel, d.get("COMP_ID"));
            }
        }

        auditLogService.record(taskGid, null, null, "ORG_TRANSFER", compId, null, null,
                Map.of("parentCompId", oldParent == null ? "" : oldParent),
                Map.of("parentCompId", newParentCompId, "effectiveDate", effDate.toString(), "appliedNow", appliedNow),
                "登记组织调动：" + targetOrg.get("COMP_NAME") + " → " + newParent.get("COMP_NAME"));
        return Map.of("transferGid", transferGid, "compId", compId, "newParentCompId", newParentCompId,
                "effectiveDate", effDate.toString(), "appliedNow", appliedNow);
    }

    /**
     * 冻结或解冻整套监审数据版本（A12 / AT18 / AT66）。
     * 解冻不自动退回或恢复资格；冻结不取消已有有效资格。
     */
    @Transactional
    public Map<String, Object> setVersionFreeze(Long dataVersionGid, boolean freeze) {
        authAdapter.requireMenu("VERSION_MANAGE");
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        Integer cnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_VERSION_EXT WHERE DATA_VERSION_GID = ?",
                Integer.class, dataVersionGid);
        if (cnt == null || cnt == 0) {
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_VERSION_EXT (DATA_VERSION_GID, IS_FROZEN, COPY_STATE, VERSION_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, 'READY', 1, ?, ?, ?, ?)",
                    dataVersionGid, freeze ? 1 : 0, now, user, now, user);
        } else {
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_VERSION_EXT SET IS_FROZEN = ?, VERSION_REV = VERSION_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                    "WHERE DATA_VERSION_GID = ?",
                    freeze ? 1 : 0, now, user, dataVersionGid);
        }
        // 当整版本重新冻结时，清除之前的单表重开覆盖标识，由管理员按需重新单表重开
        if (freeze) {
            jdbcTemplate.update(
                    "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET FREEZE_OVERRIDE = 0 WHERE DATA_VERSION_GID = ?",
                    dataVersionGid);
        }
        List<Long> taskGids = jdbcTemplate.queryForList(
                "SELECT TASK_GID FROM OOS_PC_AUDIT_DATA_VERSION WHERE DATA_VERSION_GID = ?", Long.class, dataVersionGid);
        if (taskGids.isEmpty()) {
            throw new BizException("NOT_FOUND", "监审数据版本不存在: " + dataVersionGid);
        }
        Long taskGid = taskGids.get(0);
        auditLogService.record(taskGid, null, null, "DATA_VERSION_FREEZE", String.valueOf(dataVersionGid),
                null, null, null, Map.of("frozen", freeze), freeze ? "冻结监审数据版本" : "解冻监审数据版本");
        return Map.of("dataVersionGid", dataVersionGid, "frozen", freeze);
    }

    /**
     * 复制监审数据版本（V01～V03 / AT16 / Q03）。
     * 复制当前已保存值（含维度、明细、三类实体及汇总值/人工调整），不隐式重算；
     * 新版本内所有实例恢复草稿、解除冻结、新建轮次且不继承原审批凭据与取数资格。
     */
    /**
     * 绑定或解除监审数据版本的取数方案（CR-004 / AT79）。
     */
    // @feature data-version @rule AT79
    @Transactional
    public Map<String, Object> bindFetchProfile(Long dataVersionGid, Long fetchProfileGid) {
        authAdapter.requireMenu("VERSION_MANAGE");
        List<Long> taskGids = jdbcTemplate.queryForList(
                "SELECT TASK_GID FROM OOS_PC_AUDIT_DATA_VERSION WHERE DATA_VERSION_GID = ?", Long.class, dataVersionGid);
        if (taskGids.isEmpty()) {
            throw new BizException("NOT_FOUND", "监审数据版本不存在: " + dataVersionGid);
        }
        Long taskGid = taskGids.get(0);

        List<Map<String, Object>> extRows = jdbcTemplate.queryForList(
                "SELECT IS_FROZEN, COPY_STATE FROM OOS_PC_RPT_VERSION_EXT WHERE DATA_VERSION_GID = ?",
                dataVersionGid);
        if (!extRows.isEmpty()) {
            Map<String, Object> ext = extRows.get(0);
            if (ext.get("IS_FROZEN") != null && ((Number) ext.get("IS_FROZEN")).intValue() == 1) {
                throw new BizException("FROZEN", "当前监审数据版本已整版本冻结，禁止变更取数方案");
            }
            if ("PREPARING".equals(String.valueOf(ext.get("COPY_STATE")))) {
                throw new BizException("CONFLICT", "当前监审数据版本正在复制准备中，请稍后再变更取数方案");
            }
        }

        String profileName = null;
        if (fetchProfileGid != null) {
            List<Map<String, Object>> prof = jdbcTemplate.queryForList(
                    "SELECT PROFILE_NAME, IS_ENABLED FROM OOS_PC_RPT_FETCH_PROFILE WHERE PROFILE_GID = ?", fetchProfileGid);
            if (prof.isEmpty()) {
                throw new BizException("NOT_FOUND", "取数方案不存在: " + fetchProfileGid);
            }
            if (((Number) prof.get(0).get("IS_ENABLED")).intValue() != 1) {
                throw new BizException("VALIDATION_ERROR", "取数方案已停用，无法绑定至数据版本");
            }
            profileName = String.valueOf(prof.get(0).get("PROFILE_NAME"));
        }
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        if (extRows.isEmpty()) {
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_VERSION_EXT (DATA_VERSION_GID, IS_FROZEN, COPY_STATE, VERSION_REV, FETCH_PROFILE_GID, " +
                    "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, 0, 'READY', 1, ?, ?, ?, ?, ?)",
                    dataVersionGid, fetchProfileGid, now, user, now, user);
        } else {
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_VERSION_EXT SET FETCH_PROFILE_GID = ?, VERSION_REV = VERSION_REV + 1, " +
                    "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE DATA_VERSION_GID = ?",
                    fetchProfileGid, now, user, dataVersionGid);
        }
        auditLogService.record(taskGid, null, null, "DATA_VERSION_FETCH_PROFILE", String.valueOf(dataVersionGid),
                null, null, null, Map.of("fetchProfileGid", fetchProfileGid != null ? fetchProfileGid : ""),
                fetchProfileGid != null ? ("绑定取数方案：" + profileName) : "解除取数方案绑定（恢复模板默认）");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dataVersionGid", dataVersionGid);
        out.put("fetchProfileGid", fetchProfileGid);
        out.put("fetchProfileName", profileName);
        return out;
    }

    @Transactional
    public Map<String, Object> copyDataVersion(Long taskGid, Long fromVersionGid, String newCode, String newName, String desc, String requestId) {
        return copyDataVersion(taskGid, fromVersionGid, newCode, newName, desc, requestId, null);
    }

    @Transactional
    public Map<String, Object> copyDataVersion(Long taskGid, Long fromVersionGid, String newCode, String newName, String desc, String requestId, Long fetchProfileGid) {
        authAdapter.requireMenu("VERSION_MANAGE");
        String user = UserContext.require().getUsername();
        String reqId = (requestId != null && !requestId.isBlank()) ? requestId : ("COPY_VER-" + UUID.randomUUID());

        // 获取任务级排他行锁，与 TaskBindingService.adoptMigration 跨事务互斥
        jdbcTemplate.queryForList("SELECT TASK_GID FROM OOS_PC_AUDIT_TASKS WHERE TASK_GID = ? FOR UPDATE", taskGid);

        // 互斥检查：如果该任务下存在 PREPARING 中的换版绑定，阻止复制
        Integer preparing = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING WHERE TASK_GID = ? AND BINDING_STATE = 'PREPARING'",
                Integer.class, taskGid);
        if (preparing != null && preparing > 0) {
            throw new BizException("BINDING_CHANGED", "当前任务正在执行模板换版迁移，请稍后再复制数据版本", null, true);
        }

        // V01/V02：来源版本必须存在且属于当前任务，否则会静默创建一条无实例、父版本指向外部任务的空版本
        List<Long> srcTaskGid = jdbcTemplate.queryForList(
                "SELECT TASK_GID FROM OOS_PC_AUDIT_DATA_VERSION WHERE DATA_VERSION_GID = ?", Long.class, fromVersionGid);
        if (srcTaskGid.isEmpty() || !taskGid.equals(srcTaskGid.get(0))) {
            throw new BizException("NOT_FOUND", "来源数据版本不存在或不属于当前任务: " + fromVersionGid);
        }

        String reqHash = JsonUtils.sha256(Map.of(
                "taskGid", taskGid,
                "fromVersionGid", fromVersionGid,
                "newCode", newCode != null ? newCode : "",
                "newName", newName != null ? newName : ""
        ));
        // 幂等检查（同 ID 同参重放，同 ID 变参拒绝）
        List<Map<String, Object>> prevExec = jdbcTemplate.queryForList(
                "SELECT EXEC_GID, REQUEST_HASH, RESULT_JSON FROM OOS_PC_RPT_EXECUTION WHERE TASK_GID = ? AND REQUEST_ID = ?",
                taskGid, reqId);
        if (!prevExec.isEmpty()) {
            String prevHash = String.valueOf(prevExec.get(0).get("REQUEST_HASH"));
            if (!reqHash.equals(prevHash)) {
                throw new BizException("IDEMPOTENT_CONFLICT", "版本复制幂等请求ID [" + reqId + "] 参数不一致，拒绝重放");
            }
            return JsonUtils.parseMap(String.valueOf(prevExec.get(0).get("RESULT_JSON")));
        }

        long newVerGid = idGenerator.nextId();
        long execGid = idGenerator.nextId();
        Timestamp now = Timestamp.from(Instant.now());

        jdbcTemplate.update(
                "INSERT INTO OOS_PC_AUDIT_DATA_VERSION (DATA_VERSION_GID, MODEL_DATA_GID, P_DATA_VERSION_GID, IS_DEFAULT, TASK_GID, " +
                "DETAIL_DESC, CAL_VERSION, SETTLE_VERSION_NAME, COMP_ID, CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME, AUDIT_VERSION_TYPE) " +
                "VALUES (?, 'MODEL_2025', ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)",
                newVerGid, fromVersionGid, taskGid, desc != null ? desc : ("复制自版本 " + fromVersionGid),
                newCode, newName, UserContext.require().getCompId(), now, user, user, now
        );
        if (fetchProfileGid != null) {
            Integer profCnt = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_FETCH_PROFILE WHERE PROFILE_GID = ? AND IS_ENABLED = 1",
                    Integer.class, fetchProfileGid);
            if (profCnt == null || profCnt == 0) {
                throw new BizException("NOT_FOUND", "指定的取数方案不存在或已停用: " + fetchProfileGid);
            }
        }
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_VERSION_EXT (DATA_VERSION_GID, IS_FROZEN, COPY_STATE, COPIED_FROM_VERSION_GID, " +
                "VERSION_REV, COPY_EXEC_GID, FETCH_PROFILE_GID, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, 0, 'PREPARING', ?, 1, ?, ?, ?, ?, ?, ?)",
                newVerGid, fromVersionGid, execGid, fetchProfileGid, now, user, now, user
        );

        // 复制全部来源实例及其业务行（维度、公共明细、三类实体）
        List<Map<String, Object>> srcInstances = jdbcTemplate.queryForList(
                "SELECT REL_UNIT_GID, TASK_GID, SOURCE_INDEX_GID, SOURCE_COMP_ID, TMPL_VERSION_GID, BINDING_REV, " +
                "BUSINESS_STATE, BLOCK_STATE_JSON " +
                "FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE TASK_GID = ? AND DATA_VERSION_GID = ?",
                taskGid, fromVersionGid);

        int copiedInstances = 0;
        int copiedRows = 0;
        for (Map<String, Object> src : srcInstances) {
            long oldRelGid = ((Number) src.get("REL_UNIT_GID")).longValue();
            long tmplVerGid = ((Number) src.get("TMPL_VERSION_GID")).longValue();
            List<String> blockTypes = jdbcTemplate.queryForList(
                    "SELECT TABLE_TYPE FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ?",
                    String.class, tmplVerGid);
            boolean queryOnly = !blockTypes.isEmpty() && blockTypes.stream().allMatch("QUERY"::equals);

            long newRelGid = idGenerator.nextId();
            long newRoundGid = idGenerator.nextId();

            // 复制后的块状态保留数据完整性/COPIED标记，不继承旧审核凭据；查询类不标记复制汇总来源
            Map<String, Object> blockState = JsonUtils.parseMap(src.get("BLOCK_STATE_JSON"));
            // AT16：复制版本必须重新核对复制汇总；不得继承源版本的“已复核沿用”凭据
            blockState.keySet().removeIf(k -> k.startsWith("_copiedAggregationReviewed"));
            if (!queryOnly) {
                blockState.put("_copiedFromRelUnitGid", String.valueOf(oldRelGid));
            }

            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_SOURCE_IND_REL_UNIT (REL_UNIT_GID, TASK_GID, SOURCE_INDEX_GID, SOURCE_COMP_ID, " +
                    "REPORT_STATUS, UPLOAD_NUM, COMP_ID, CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME, AUDIT_STATUS, " +
                    "DATA_VERSION_GID, TMPL_VERSION_GID, BINDING_REV, DATA_REV, CURRENT_ROUND_GID, IS_FROZEN, FREEZE_OVERRIDE, " +
                    "BUSINESS_STATE, BLOCK_STATE_JSON, COPIED_FROM_REL_UNIT_GID) " +
                    "VALUES (?, ?, ?, ?, 0, 0, ?, ?, ?, ?, ?, 0, ?, ?, ?, 1, NULL, 0, 0, ?, ?, ?)",
                    newRelGid, taskGid, ((Number) src.get("SOURCE_INDEX_GID")).longValue(), src.get("SOURCE_COMP_ID"),
                    UserContext.require().getCompId(), now, user, user, now,
                    newVerGid, tmplVerGid, ((Number) src.get("BINDING_REV")).intValue(),
                    src.getOrDefault("BUSINESS_STATE", "HAS_DATA"), JsonUtils.toJson(blockState), queryOnly ? null : oldRelGid
            );

            // 新实例独立建立第 1 轮 DRAFT 轮次（无 PASS，独立重审）
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_APPROVAL_ROUND (ROUND_GID, REL_UNIT_GID, ROUND_NO, REPORT_BASIS, PROCESS_NODE, " +
                    "ROUND_STATE, ROUND_REV, SNAPSHOT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, 1, NULL, 'DRAFT', 'OPEN', 1, '{}', ?, ?, ?, ?)",
                    newRoundGid, newRelGid, now, user, now, user
            );
            jdbcTemplate.update(
                    "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET CURRENT_ROUND_GID = ? WHERE REL_UNIT_GID = ?",
                    newRoundGid, newRelGid
            );

            if (queryOnly) {
                copiedInstances++;
                continue;
            }

            // 1. 复制公共维度行
            List<Map<String, Object>> dimRows = jdbcTemplate.queryForList(
                    "SELECT BLOCK_KEY, RECORD_KEY, ITEM_KEY, PERIOD_KEY, DIM_KEY, DIMENSION_JSON, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON " +
                    "FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ?", oldRelGid);
            for (Map<String, Object> r : dimRows) {
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_DIM_DATA (DIM_DATA_GID, REL_UNIT_GID, BLOCK_KEY, RECORD_KEY, ITEM_KEY, PERIOD_KEY, " +
                        "DIM_KEY, DIMENSION_JSON, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?)",
                        idGenerator.nextId(), newRelGid, r.get("BLOCK_KEY"), r.get("RECORD_KEY"), r.get("ITEM_KEY"),
                        r.get("PERIOD_KEY"), r.get("DIM_KEY"), r.get("DIMENSION_JSON"), r.get("DATA_JSON"),
                        r.get("VALUE_STATE_JSON"), r.get("LINEAGE_JSON"), now, user, now, user
                );
                copiedRows++;
            }

            // 2. 复制公共明细行
            List<Map<String, Object>> dtlRows = jdbcTemplate.queryForList(
                    "SELECT BLOCK_KEY, RECORD_KEY, PERIOD_KEY, SORT_NO, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON " +
                    "FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ?", oldRelGid);
            for (Map<String, Object> r : dtlRows) {
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_DTL_DATA (DTL_DATA_GID, REL_UNIT_GID, BLOCK_KEY, RECORD_KEY, PERIOD_KEY, SORT_NO, " +
                        "DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?)",
                        idGenerator.nextId(), newRelGid, r.get("BLOCK_KEY"), r.get("RECORD_KEY"), r.get("PERIOD_KEY"),
                        r.get("SORT_NO"), r.get("DATA_JSON"), r.get("VALUE_STATE_JSON"), r.get("LINEAGE_JSON"),
                        now, user, now, user
                );
                copiedRows++;
            }

            // 3. 复制三类实体明细（生成新物理主键，映射新 DATA_VERSION_GID 和 REL_UNIT_GID）
            copiedRows += copyEntityTable("OOS_PC_ACCOUNT_ENTITY_REL", "ACC_ENT_REL_GID", oldRelGid, newRelGid, newVerGid, user, now);
            copiedRows += copyEntityTable("OOS_PC_SPEC_ASSET_CARD", "SPEC_ASSET_CARD_GID", oldRelGid, newRelGid, newVerGid, user, now);
            copiedRows += copyEntityTable("OOS_PC_AUDIT_SPEC_CERTS", "AUDIT_SPEC_CERTS_GID", oldRelGid, newRelGid, newVerGid, user, now);
            copiedInstances++;
        }

        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_VERSION_EXT SET COPY_STATE = 'READY', VERSION_REV = VERSION_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE DATA_VERSION_GID = ?",
                now, user, newVerGid
        );

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("dataVersionGid", newVerGid);
        summary.put("calVersion", newCode);
        summary.put("versionName", newName);
        summary.put("copiedFromVersionGid", fromVersionGid);
        summary.put("copiedInstances", copiedInstances);
        summary.put("copiedRows", copiedRows);
        summary.put("copyState", "READY");

        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_EXECUTION (EXEC_GID, TASK_GID, REL_UNIT_GID, EXEC_KIND, REQUEST_ID, REQUEST_HASH, " +
                "EXEC_STATE, EXPECTED_CONTEXT_JSON, RUN_CONFIG_JSON, RESULT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, NULL, 'VERSION_COPY', ?, ?, 'COMMITTED', '{}', '{}', ?, ?, ?, ?, ?)",
                execGid, taskGid, reqId, reqHash, JsonUtils.toJson(summary),
                now, user, now, user
        );
        auditLogService.record(taskGid, null, execGid, "VERSION_COPY", String.valueOf(newVerGid),
                null, null, Map.of("fromVersionGid", fromVersionGid), summary, "复制监审数据版本");
        return summary;
    }

    private int copyEntityTable(String table, String pkCol, long oldRelGid, long newRelGid, long newVerGid, String user, Timestamp now) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM " + table + " WHERE REL_UNIT_GID = ?", oldRelGid);
        String normPkCol = pkCol.toUpperCase(Locale.ROOT);
        int count = 0;
        for (Map<String, Object> r : rows) {
            // openGauss/PG 返回小写列名，统一归一化为大写后再覆写系统列，防止 INSERT 出现重复列名
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : r.entrySet()) {
                copy.put(entry.getKey().toUpperCase(Locale.ROOT), entry.getValue());
            }
            copy.put(normPkCol, idGenerator.nextId());
            copy.put("REL_UNIT_GID", newRelGid);
            if (copy.containsKey("DATA_VERSION_GID")) {
                copy.put("DATA_VERSION_GID", newVerGid);
            }
            copy.put("ROW_REV", 1);
            copy.put("CRE_TIME", now);
            copy.put("FOUNDER", user);
            copy.put("LAST_UP_TIME", now);
            copy.put("LS_MODIFIER", user);

            List<String> cols = new ArrayList<>(copy.keySet());
            String colSql = String.join(", ", cols);
            String phSql = String.join(", ", Collections.nCopies(cols.size(), "?"));
            Object[] vals = cols.stream().map(copy::get).toArray();
            jdbcTemplate.update("INSERT INTO " + table + " (" + colSql + ") VALUES (" + phSql + ")", vals);
            count++;
        }
        return count;
    }
}
