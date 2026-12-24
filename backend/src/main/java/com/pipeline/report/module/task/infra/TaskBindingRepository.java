package com.pipeline.report.module.task.infra;

import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.module.task.facade.TaskFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class TaskBindingRepository {
    private final JdbcTemplate jdbcTemplate;

    public Integer preparing(Long taskGid) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING WHERE TASK_GID = ? AND BINDING_STATE = 'PREPARING'",
                Integer.class, taskGid);
    }

    public void insertDefault(Long bindingGid, Long taskGid, Long sourceIndexGid, Long queryVerGid, Timestamp now, String user) {
        jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_TASK_BINDING (BINDING_GID, TASK_GID, SOURCE_INDEX_GID, TMPL_VERSION_GID, " +
                    "BINDING_REV, BINDING_STATE, REQUIRE_VALIDATION, SOURCE_POLICY_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, 1, 'READY', 0, '{}', ?, ?, ?, ?)",
                    bindingGid, taskGid, sourceIndexGid, queryVerGid, now, user, now, user
            );
    }

    public Integer count(Long taskGid, Long sourceIndexGid) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING WHERE TASK_GID = ? AND SOURCE_INDEX_GID = ?",
                Integer.class, taskGid, sourceIndexGid);
    }

    public void insert(Long bindingGid, Long taskGid, Long sourceIndexGid, Long tmplVersionGid, int reqVal, int proxyFill, Timestamp now, String user) {
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_TASK_BINDING (BINDING_GID, TASK_GID, SOURCE_INDEX_GID, TMPL_VERSION_GID, " +
                "BINDING_REV, BINDING_STATE, REQUIRE_VALIDATION, ALLOW_PROXY_FILL, SOURCE_POLICY_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, ?, 1, 'READY', ?, ?, '{}', ?, ?, ?, ?)",
                bindingGid, taskGid, sourceIndexGid, tmplVersionGid,
                reqVal, proxyFill, now, user, now, user
        );
    }

    public Map<String, Object> lock(Long bindingGid) {
        return jdbcTemplate.queryForMap(
                "SELECT TASK_GID, SOURCE_INDEX_GID, TMPL_VERSION_GID, BINDING_REV, BINDING_STATE FROM OOS_PC_RPT_TASK_BINDING " +
                "WHERE BINDING_GID = ? FOR UPDATE",
                bindingGid);
    }

    public void validation(boolean requireValidation, Timestamp now, String user, Long bindingGid) {
        jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_TASK_BINDING SET REQUIRE_VALIDATION = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE BINDING_GID = ?",
                    requireValidation ? 1 : 0, now, user, bindingGid
            );
    }

    public void proxy(boolean allowProxyFill, Timestamp now, String user, Long bindingGid) {
        jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_TASK_BINDING SET ALLOW_PROXY_FILL = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE BINDING_GID = ?",
                    allowProxyFill ? 1 : 0, now, user, bindingGid
            );
    }

    public Map<String, Object> policy(Long bindingGid) {
        return jdbcTemplate.queryForMap(
                "SELECT TASK_GID, SOURCE_POLICY_JSON FROM OOS_PC_RPT_TASK_BINDING WHERE BINDING_GID = ?", bindingGid);
    }

    public void updatePolicy(Map<String, Object> policy, Timestamp now, String user, Long bindingGid) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TASK_BINDING SET SOURCE_POLICY_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE BINDING_GID = ?",
                JsonCodec.toJson(policy), now, user, bindingGid
        );
    }

    public Map<String, Object> find(Long bindingGid) {
        return jdbcTemplate.queryForMap(
                "SELECT BINDING_GID, TASK_GID, SOURCE_INDEX_GID, TMPL_VERSION_GID, BINDING_REV, BINDING_STATE " +
                "FROM OOS_PC_RPT_TASK_BINDING WHERE BINDING_GID = ?", bindingGid);
    }

    public List<Map<String, Object>> previewInstances(Long taskGid, Long sourceIndexGid) {
        return jdbcTemplate.queryForList(
                "SELECT u.REL_UNIT_GID, u.DATA_VERSION_GID, u.SOURCE_COMP_ID, u.DATA_REV, u.IS_FROZEN AS INST_FROZEN, " +
                "COALESCE(u.FREEZE_OVERRIDE, 0) AS FREEZE_OVERRIDE, COALESCE(ve.IS_FROZEN, 0) AS VER_FROZEN, " +
                "dv.SETTLE_VERSION_NAME, r.PROCESS_NODE " +
                "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                "LEFT JOIN OOS_PC_RPT_VERSION_EXT ve ON u.DATA_VERSION_GID = ve.DATA_VERSION_GID " +
                "LEFT JOIN OOS_PC_AUDIT_DATA_VERSION dv ON u.DATA_VERSION_GID = dv.DATA_VERSION_GID " +
                "LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON u.CURRENT_ROUND_GID = r.ROUND_GID " +
                "WHERE u.TASK_GID = ? AND u.SOURCE_INDEX_GID = ? AND u.DATA_VERSION_GID IS NOT NULL",
                taskGid, sourceIndexGid);
    }

    public int prepare(Timestamp now, String user, Long bindingGid, int curBindingRev) {
        return jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TASK_BINDING SET BINDING_STATE = 'PREPARING', LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE BINDING_GID = ? AND BINDING_REV = ?",
                now, user, bindingGid, curBindingRev);
    }

    public void adopt(Long toVersionGid, int newBindingRev, Timestamp now, String user, Long bindingGid) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TASK_BINDING SET TMPL_VERSION_GID = ?, BINDING_REV = ?, BINDING_STATE = 'READY', " +
                "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE BINDING_GID = ?",
                toVersionGid, newBindingRev, now, user, bindingGid);
    }

    public List<Map<String, Object>> list(Long taskGid) {
        return jdbcTemplate.query(
                "SELECT idx.SOURCE_INDEX_GID, idx.COST_MONITOR_ID, idx.PRJ_NAME, idx.LABEL_NAME, idx.CLOSE_DATE, idx.IS_NOT_CLCT, idx.IS_COM_ANN, " +
                "b.BINDING_GID, b.TMPL_VERSION_GID, b.BINDING_REV, b.BINDING_STATE, b.REQUIRE_VALIDATION, b.ALLOW_PROXY_FILL, b.SOURCE_POLICY_JSON " +
                "FROM OOS_PC_SOURCE_INDEX idx " +
                "LEFT JOIN OOS_PC_RPT_TASK_BINDING b ON idx.TASK_GID = b.TASK_GID AND idx.SOURCE_INDEX_GID = b.SOURCE_INDEX_GID " +
                "WHERE idx.TASK_GID = ? ORDER BY idx.SOURCE_INDEX_GID",
                (rs, i) -> {
                    Long bindingGid = rs.getObject("BINDING_GID") != null ? rs.getLong("BINDING_GID") : null;
                    Long curVerGid = rs.getObject("TMPL_VERSION_GID") != null ? rs.getLong("TMPL_VERSION_GID") : null;
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("sourceIndexGid", rs.getLong("SOURCE_INDEX_GID"));
                    m.put("costMonitorId", rs.getString("COST_MONITOR_ID"));
                    m.put("materialName", rs.getString("PRJ_NAME"));
                    m.put("labelName", rs.getString("LABEL_NAME"));
                    m.put("bindingGid", bindingGid);
                    m.put("tmplVersionGid", curVerGid);
                    m.put("bindingRev", rs.getObject("BINDING_REV") != null ? rs.getInt("BINDING_REV") : null);
                    m.put("bindingState", rs.getString("BINDING_STATE"));
                    m.put("requireValidation", rs.getInt("REQUIRE_VALIDATION") == 1);
                    m.put("allowProxyFill", rs.getObject("ALLOW_PROXY_FILL") == null || rs.getInt("ALLOW_PROXY_FILL") == 1);
                    m.put("sourcePolicy", JsonCodec.parseMap(rs.getString("SOURCE_POLICY_JSON")));
                    m.put("isComAnn", rs.getObject("IS_COM_ANN") != null && rs.getInt("IS_COM_ANN") == 1);
                    return m;
                },
                taskGid
        );
    }

    public Optional<TaskFacade.Binding> snapshot(long id) {
        return jdbcTemplate.query("""
                SELECT BINDING_GID, TASK_GID, SOURCE_INDEX_GID, TMPL_VERSION_GID, BINDING_REV, BINDING_STATE FROM OOS_PC_RPT_TASK_BINDING WHERE BINDING_GID = ?
                """, (rs, i) -> new TaskFacade.Binding(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getInt(5), rs.getString(6)), id).stream().findFirst();
    }
}
