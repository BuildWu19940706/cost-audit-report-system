package com.pipeline.report.module.task.infra;

import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.task.facade.TaskFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class DataVersionRepository {
    private final JdbcTemplate jdbcTemplate;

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

    public void freeze(Long dataVersionGid, boolean freeze, Timestamp now, String user) {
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
    }

    public void bindProfile(Long dataVersionGid, Long fetchProfileGid, boolean create, Timestamp now, String user) {
        if (create) {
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
    }

    public List<Long> owners(Long dataVersionGid) {
        return jdbcTemplate.queryForList(
                "SELECT TASK_GID FROM OOS_PC_AUDIT_DATA_VERSION WHERE DATA_VERSION_GID = ?", Long.class, dataVersionGid);
    }

    public List<Map<String, Object>> extension(Long dataVersionGid) {
        return jdbcTemplate.queryForList(
                "SELECT IS_FROZEN, COPY_STATE FROM OOS_PC_RPT_VERSION_EXT WHERE DATA_VERSION_GID = ?",
                dataVersionGid);
    }

    public void insert(Long newVerGid, Long fromVersionGid, Long taskGid, String desc, String newCode, String newName, Timestamp now, String user) {
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_AUDIT_DATA_VERSION (DATA_VERSION_GID, MODEL_DATA_GID, P_DATA_VERSION_GID, IS_DEFAULT, TASK_GID, " +
                "DETAIL_DESC, CAL_VERSION, SETTLE_VERSION_NAME, COMP_ID, CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME, AUDIT_VERSION_TYPE) " +
                "VALUES (?, 'MODEL_2025', ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)",
                newVerGid, fromVersionGid, taskGid, desc != null ? desc : ("复制自版本 " + fromVersionGid),
                newCode, newName, UserContext.require().getCompId(), now, user, user, now
        );
    }

    public void beginCopy(Long newVerGid, Long fromVersionGid, Long execGid, Long fetchProfileGid, Timestamp now, String user) {
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_VERSION_EXT (DATA_VERSION_GID, IS_FROZEN, COPY_STATE, COPIED_FROM_VERSION_GID, " +
                "VERSION_REV, COPY_EXEC_GID, FETCH_PROFILE_GID, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, 0, 'PREPARING', ?, 1, ?, ?, ?, ?, ?, ?)",
                newVerGid, fromVersionGid, execGid, fetchProfileGid, now, user, now, user
        );
    }

    public void finishCopy(Timestamp now, String user, Long newVerGid) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_VERSION_EXT SET COPY_STATE = 'READY', VERSION_REV = VERSION_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE DATA_VERSION_GID = ?",
                now, user, newVerGid
        );
    }

    public List<Long> ids(Long taskGid) {
        return jdbcTemplate.queryForList(
                "SELECT DATA_VERSION_GID FROM OOS_PC_AUDIT_DATA_VERSION WHERE TASK_GID = ?", Long.class, taskGid);
    }

    public Optional<TaskFacade.Version> snapshot(long id) {
        return jdbcTemplate.query("""
                SELECT v.DATA_VERSION_GID, v.TASK_GID, v.SETTLE_VERSION_NAME, e.IS_FROZEN, e.FETCH_PROFILE_GID FROM OOS_PC_AUDIT_DATA_VERSION v LEFT JOIN OOS_PC_RPT_VERSION_EXT e ON e.DATA_VERSION_GID = v.DATA_VERSION_GID WHERE v.DATA_VERSION_GID = ?
                """, (rs, i) -> new TaskFacade.Version(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getInt(4) == 1, rs.getObject(5) == null ? null : rs.getLong(5)), id).stream().findFirst();
    }
}
