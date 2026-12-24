package com.pipeline.report.kernel.asyncjob;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.jdbc.JdbcDialectHelper;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.*;

@Repository
@RequiredArgsConstructor
public class AsyncJobRepository {
    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final JdbcDialectHelper dialect;

    public JobContext create(long taskGid, Long relUnitGid, String jobType, int totalRows,
                             Map<String, Object> payload, CurrentUser actor) {
        JobContext job = new JobContext(idGenerator.nextId(), taskGid, relUnitGid, actor);
        jdbcTemplate.update("""
                INSERT INTO OOS_PC_RPT_ASYNC_JOB (JOB_GID, TASK_GID, REL_UNIT_GID, JOB_TYPE, JOB_STATE, TOTAL_ROWS,
                       PROCESSED_ROWS, PROGRESS_PCT, PAYLOAD_JSON, FOUNDER, LS_MODIFIER)
                VALUES (?, ?, ?, ?, 'PENDING', ?, 0, 0, ?, ?, ?)
                """, job.jobGid(), taskGid, relUnitGid, jobType, totalRows, JsonCodec.toJson(payload),
                actor.getUsername(), actor.getUsername());
        return job;
    }

    record Orphan(long jobGid, String jobType, String payloadJson) {}

    List<Orphan> findOrphans() {
        return jdbcTemplate.query("""
                SELECT JOB_GID, JOB_TYPE, PAYLOAD_JSON FROM OOS_PC_RPT_ASYNC_JOB
                 WHERE JOB_STATE IN ('PENDING', 'RUNNING')
                """, (rs, i) -> new Orphan(rs.getLong(1), rs.getString(2), rs.getString(3)));
    }

    JobContext pendingContext(long id, CurrentUser actor) {
        return jdbcTemplate.query("""
                SELECT TASK_GID, REL_UNIT_GID FROM OOS_PC_RPT_ASYNC_JOB
                 WHERE JOB_GID = ? AND JOB_STATE = 'PENDING' AND FOUNDER = ?
                """, (rs, i) -> new JobContext(id, rs.getLong(1), dialect.getNullableLong(rs, "REL_UNIT_GID"), actor),
                id, actor.getUsername()).stream().findFirst()
                .orElseThrow(() -> new BizException("NOT_FOUND", "待执行作业不存在"));
    }

    void complete(long id, Object result) {
        jdbcTemplate.update("""
                UPDATE OOS_PC_RPT_ASYNC_JOB SET JOB_STATE = 'COMPLETED', PROGRESS_PCT = 100,
                       PROCESSED_ROWS = TOTAL_ROWS, RESULT_JSON = ?, FINISHED_AT = CURRENT_TIMESTAMP,
                       LAST_UP_TIME = CURRENT_TIMESTAMP WHERE JOB_GID = ? AND JOB_STATE IN ('PENDING', 'RUNNING')
                """, JsonCodec.toJson(result), id);
    }

    void fail(long id, String message) {
        jdbcTemplate.update("""
                UPDATE OOS_PC_RPT_ASYNC_JOB SET JOB_STATE = 'FAILED', ERROR_MESSAGE = ?, FINISHED_AT = CURRENT_TIMESTAMP,
                       LAST_UP_TIME = CURRENT_TIMESTAMP WHERE JOB_GID = ? AND JOB_STATE IN ('PENDING', 'RUNNING')
                """, message, id);
    }

    public boolean start(long jobGid) {
        return jdbcTemplate.update("""
                UPDATE OOS_PC_RPT_ASYNC_JOB SET JOB_STATE = 'RUNNING', STARTED_AT = CURRENT_TIMESTAMP,
                       LAST_UP_TIME = CURRENT_TIMESTAMP WHERE JOB_GID = ? AND JOB_STATE = 'PENDING'
                """, jobGid) == 1;
    }

    void progress(long jobGid, int rows, int percent) {
        jdbcTemplate.update("""
                UPDATE OOS_PC_RPT_ASYNC_JOB SET PROCESSED_ROWS = ?, PROGRESS_PCT = ?, LAST_UP_TIME = CURRENT_TIMESTAMP
                 WHERE JOB_GID = ? AND JOB_STATE = 'RUNNING' AND PROCESSED_ROWS < ?
                """, rows, percent, jobGid, rows);
    }

    Map<String, Object> find(long jobGid) {
        List<Map<String, Object>> list = jdbcTemplate.query(
                "SELECT j.JOB_GID, j.TASK_GID, j.REL_UNIT_GID, j.JOB_TYPE, j.JOB_STATE, j.TOTAL_ROWS, j.PROCESSED_ROWS, j.PROGRESS_PCT, " +
                "j.RESULT_JSON, j.ERROR_MESSAGE, j.STARTED_AT, j.FINISHED_AT, j.CRE_TIME, j.FOUNDER, r.SOURCE_COMP_ID " +
                "FROM OOS_PC_RPT_ASYNC_JOB j LEFT JOIN OOS_PC_SOURCE_IND_REL_UNIT r ON j.REL_UNIT_GID = r.REL_UNIT_GID " +
                "WHERE j.JOB_GID = ?",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("jobGid", rs.getLong("JOB_GID"));
                    m.put("taskGid", rs.getLong("TASK_GID"));
                    m.put("relUnitGid", dialect.getNullableLong(rs, "REL_UNIT_GID"));
                    m.put("jobType", rs.getString("JOB_TYPE"));
                    m.put("jobState", rs.getString("JOB_STATE"));
                    m.put("totalRows", rs.getInt("TOTAL_ROWS"));
                    m.put("processedRows", rs.getInt("PROCESSED_ROWS"));
                    m.put("progressPct", rs.getInt("PROGRESS_PCT"));
                    String result = rs.getString("RESULT_JSON");
                    m.put("result", result == null ? Map.of() : JsonCodec.fromJson(result, Object.class));
                    m.put("errorMessage", rs.getString("ERROR_MESSAGE"));
                    m.put("startedAt", rs.getTimestamp("STARTED_AT") != null ? rs.getTimestamp("STARTED_AT").toInstant() : null);
                    m.put("finishedAt", rs.getTimestamp("FINISHED_AT") != null ? rs.getTimestamp("FINISHED_AT").toInstant() : null);
                    m.put("founder", rs.getString("FOUNDER"));
                    m.put("_compId", rs.getString("SOURCE_COMP_ID"));
                    return m;
                },
                jobGid);
        if (list.isEmpty()) {
            throw new BizException("NOT_FOUND", "异步作业不存在: " + jobGid);
        }
        return list.get(0);
    }

    List<Map<String, Object>> list(Long taskGid, CurrentUser user, Set<String> allowedCompIds) {
        StringBuilder sql = new StringBuilder(
                "SELECT j.JOB_GID, j.TASK_GID, j.REL_UNIT_GID, j.JOB_TYPE, j.JOB_STATE, j.TOTAL_ROWS, j.PROGRESS_PCT, " +
                "j.ERROR_MESSAGE, j.CRE_TIME, j.FOUNDER, r.SOURCE_COMP_ID " +
                "FROM OOS_PC_RPT_ASYNC_JOB j LEFT JOIN OOS_PC_SOURCE_IND_REL_UNIT r ON j.REL_UNIT_GID = r.REL_UNIT_GID WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (taskGid != null) {
            sql.append(" AND j.TASK_GID = ?");
            args.add(taskGid);
        }
        if (!user.hasRole("ADMIN")) {
            if (!allowedCompIds.isEmpty()) {
                String inPlaceholders = String.join(",", Collections.nCopies(allowedCompIds.size(), "?"));
                sql.append(" AND (r.SOURCE_COMP_ID IN (").append(inPlaceholders).append(") OR (j.REL_UNIT_GID IS NULL AND j.FOUNDER = ?))");
                args.addAll(allowedCompIds);
                args.add(user.getUsername());
            } else {
                sql.append(" AND j.FOUNDER = ?");
                args.add(user.getUsername());
            }
        }
        sql.append(" ORDER BY j.CRE_TIME DESC LIMIT 50");

        return jdbcTemplate.query(sql.toString(), (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("jobGid", rs.getLong("JOB_GID"));
            m.put("taskGid", rs.getLong("TASK_GID"));
            m.put("relUnitGid", dialect.getNullableLong(rs, "REL_UNIT_GID"));
            m.put("jobType", rs.getString("JOB_TYPE"));
            m.put("jobState", rs.getString("JOB_STATE"));
            m.put("totalRows", rs.getInt("TOTAL_ROWS"));
            m.put("progressPct", rs.getInt("PROGRESS_PCT"));
            m.put("errorMessage", rs.getString("ERROR_MESSAGE"));
            m.put("creTime", rs.getTimestamp("CRE_TIME") != null ? rs.getTimestamp("CRE_TIME").toInstant() : null);
            m.put("founder", rs.getString("FOUNDER"));
            return m;
        }, args.toArray());
    }
}
