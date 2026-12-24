package com.pipeline.report.module.task.infra;

import com.pipeline.report.module.task.facade.TaskFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class TaskRepository {
    private final JdbcTemplate jdbcTemplate;

    public List<Map<String, Object>> listTasks() {
        return jdbcTemplate.query(
                "SELECT TASK_GID, TASK_TITLE, START_YEAR, END_YEAR, COALESCE(PERIOD_TYPE, 'YEAR') AS PERIOD_TYPE, IS_ENABLED, ARCHIVAL_STATUS, STOP_DATE " +
                "FROM OOS_PC_AUDIT_TASKS WHERE IS_DELETE = 0 ORDER BY TASK_GID",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("taskGid", rs.getLong("TASK_GID"));
                    m.put("taskTitle", rs.getString("TASK_TITLE"));
                    m.put("startYear", rs.getInt("START_YEAR"));
                    m.put("endYear", rs.getInt("END_YEAR"));
                    m.put("periodType", rs.getString("PERIOD_TYPE"));
                    m.put("enabled", rs.getInt("IS_ENABLED") == 1);
                    m.put("archived", rs.getInt("ARCHIVAL_STATUS") == 1);
                    m.put("stopDate", rs.getTimestamp("STOP_DATE") != null ? rs.getTimestamp("STOP_DATE").toInstant() : null);
                    return m;
                }
        );
    }

    public void lock(Long taskGid) {
        jdbcTemplate.queryForList("SELECT TASK_GID FROM OOS_PC_AUDIT_TASKS WHERE TASK_GID = ? FOR UPDATE", taskGid);
    }

    public Integer count(Long taskGid) {
        return jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_AUDIT_TASKS WHERE TASK_GID = ? AND IS_DELETE = 0",
                    Integer.class, taskGid);
    }

    public Optional<TaskFacade.Task> snapshot(long id) {
        return jdbcTemplate.query("""
                SELECT TASK_GID, TASK_TITLE, IS_ENABLED, ARCHIVAL_STATUS FROM OOS_PC_AUDIT_TASKS WHERE TASK_GID = ? AND IS_DELETE = 0
                """, (rs, i) -> new TaskFacade.Task(rs.getLong(1), rs.getString(2), rs.getInt(3) == 1, rs.getInt(4) == 1), id).stream().findFirst();
    }
}
