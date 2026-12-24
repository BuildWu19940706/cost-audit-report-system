package com.pipeline.report.module.task.infra;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class TaskScopeRepository {
    private final JdbcTemplate jdbcTemplate;

    public List<Map<String, Object>> list(Long taskGid) {
        return jdbcTemplate.query(
                "SELECT TASK_SCOPE_GID, TASK_GID, SOURCE_COMP_ID, IS_PUBLISH, IS_LOCKED " +
                "FROM OOS_PC_AUDIT_TASK_SCOPE WHERE TASK_GID = ? AND IS_DELETE = 0 ORDER BY SOURCE_COMP_ID",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("taskScopeGid", rs.getLong("TASK_SCOPE_GID"));
                    m.put("taskGid", rs.getLong("TASK_GID"));
                    m.put("sourceCompId", rs.getString("SOURCE_COMP_ID"));
                    m.put("published", rs.getInt("IS_PUBLISH") == 1);
                    m.put("locked", rs.getInt("IS_LOCKED") == 1);
                    return m;
                },
                taskGid
        );
    }

    public int update(Long taskGid, String sourceCompId, Boolean published, Boolean locked, Timestamp now, String user) {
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
        return affected;
    }

    public List<String> companies(Long taskGid) {
        return jdbcTemplate.queryForList(
                    "SELECT SOURCE_COMP_ID FROM OOS_PC_AUDIT_TASK_SCOPE WHERE TASK_GID = ? AND IS_DELETE = 0",
                    String.class, taskGid);
    }

    public Integer count(Long taskGid, String compId) {
        return jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_AUDIT_TASK_SCOPE WHERE TASK_GID = ? AND SOURCE_COMP_ID = ? AND IS_DELETE = 0",
                    Integer.class, taskGid, compId);
    }
}
