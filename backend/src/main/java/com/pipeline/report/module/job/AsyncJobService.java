package com.pipeline.report.module.job;

import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.CurrentUser;
import com.pipeline.report.common.JsonUtils;
import com.pipeline.report.common.SnowflakeIdGenerator;
import com.pipeline.report.common.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

/**
 * 大明细（>5,000行）异步作业调度与进度追踪服务（Q15）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AsyncJobService {

    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final OrgAdapter orgAdapter;

    public Long createJob(Long taskGid, Long relUnitGid, String jobType, int totalRows, Map<String, Object> payload) {
        long jobGid = idGenerator.nextId();
        String user = UserContext.get() != null ? UserContext.get().getUsername() : "system";
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_ASYNC_JOB (JOB_GID, TASK_GID, REL_UNIT_GID, JOB_TYPE, JOB_STATE, TOTAL_ROWS, " +
                "PROCESSED_ROWS, PROGRESS_PCT, PAYLOAD_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, ?, 'PENDING', ?, 0, 0, ?, ?, ?, ?, ?)",
                jobGid, taskGid, relUnitGid, jobType, totalRows, JsonUtils.toJson(payload), now, user, now, user);
        return jobGid;
    }

    @Async("taskExecutor")
    public void runAsync(Long jobGid, CurrentUser callerSnapshot, Supplier<Map<String, Object>> task) {
        executeJob(jobGid, callerSnapshot, task);
    }

    @Async("taskExecutor")
    public void runAsync(Long jobGid, Supplier<Map<String, Object>> task) {
        executeJob(jobGid, UserContext.get(), task);
    }

    private void executeJob(Long jobGid, CurrentUser callerSnapshot, Supplier<Map<String, Object>> task) {
        if (callerSnapshot != null) {
            UserContext.set(callerSnapshot);
        }
        try {
            Timestamp start = Timestamp.from(Instant.now());
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_ASYNC_JOB SET JOB_STATE = 'RUNNING', STARTED_AT = ?, PROGRESS_PCT = 10, LAST_UP_TIME = ? WHERE JOB_GID = ?",
                    start, start, jobGid);
            Map<String, Object> result = task.get();
            Timestamp end = Timestamp.from(Instant.now());
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_ASYNC_JOB SET JOB_STATE = 'COMPLETED', PROGRESS_PCT = 100, PROCESSED_ROWS = TOTAL_ROWS, " +
                    "RESULT_JSON = ?, FINISHED_AT = ?, LAST_UP_TIME = ? WHERE JOB_GID = ?",
                    JsonUtils.toJson(result), end, end, jobGid);
        } catch (Exception ex) {
            Timestamp end = Timestamp.from(Instant.now());
            String safeMessage;
            if (ex instanceof BizException) {
                safeMessage = ex.getMessage();
            } else {
                log.error("Async job {} failed unexpectedly", jobGid, ex);
                safeMessage = "异步任务执行发生内部异常，请联系管理员查看服务端日志";
            }
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_ASYNC_JOB SET JOB_STATE = 'FAILED', ERROR_MESSAGE = ?, FINISHED_AT = ?, LAST_UP_TIME = ? WHERE JOB_GID = ?",
                    safeMessage, end, end, jobGid);
        } finally {
            UserContext.clear();
        }
    }

    public Map<String, Object> getJob(Long jobGid) {
        List<Map<String, Object>> list = jdbcTemplate.query(
                "SELECT j.JOB_GID, j.TASK_GID, j.REL_UNIT_GID, j.JOB_TYPE, j.JOB_STATE, j.TOTAL_ROWS, j.PROCESSED_ROWS, j.PROGRESS_PCT, " +
                "j.RESULT_JSON, j.ERROR_MESSAGE, j.STARTED_AT, j.FINISHED_AT, j.CRE_TIME, j.FOUNDER, r.SOURCE_COMP_ID " +
                "FROM OOS_PC_RPT_ASYNC_JOB j LEFT JOIN OOS_PC_SOURCE_IND_REL_UNIT r ON j.REL_UNIT_GID = r.REL_UNIT_GID " +
                "WHERE j.JOB_GID = ?",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("jobGid", rs.getLong("JOB_GID"));
                    m.put("taskGid", rs.getLong("TASK_GID"));
                    m.put("relUnitGid", rs.getObject("REL_UNIT_GID") != null ? rs.getLong("REL_UNIT_GID") : null);
                    m.put("jobType", rs.getString("JOB_TYPE"));
                    m.put("jobState", rs.getString("JOB_STATE"));
                    m.put("totalRows", rs.getInt("TOTAL_ROWS"));
                    m.put("processedRows", rs.getInt("PROCESSED_ROWS"));
                    m.put("progressPct", rs.getInt("PROGRESS_PCT"));
                    m.put("result", JsonUtils.parseMap(rs.getString("RESULT_JSON")));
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
        Map<String, Object> job = list.get(0);
        String compId = (String) job.remove("_compId");
        enforceJobOrgScope(compId, (String) job.get("founder"));
        return job;
    }

    public List<Map<String, Object>> listJobs(Long taskGid) {
        CurrentUser user = UserContext.require();
        boolean isAdmin = user.hasRole("ADMIN");
        Set<String> allowedCompIds = isAdmin ? Set.of() : manageableCompIds(user);

        StringBuilder sql = new StringBuilder(
                "SELECT j.JOB_GID, j.TASK_GID, j.REL_UNIT_GID, j.JOB_TYPE, j.JOB_STATE, j.TOTAL_ROWS, j.PROGRESS_PCT, " +
                "j.ERROR_MESSAGE, j.CRE_TIME, j.FOUNDER, r.SOURCE_COMP_ID " +
                "FROM OOS_PC_RPT_ASYNC_JOB j LEFT JOIN OOS_PC_SOURCE_IND_REL_UNIT r ON j.REL_UNIT_GID = r.REL_UNIT_GID WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (taskGid != null) {
            sql.append(" AND j.TASK_GID = ?");
            args.add(taskGid);
        }
        if (!isAdmin) {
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
            m.put("relUnitGid", rs.getObject("REL_UNIT_GID") != null ? rs.getLong("REL_UNIT_GID") : null);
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

    private void enforceJobOrgScope(String compId, String founder) {
        CurrentUser user = UserContext.require();
        if (user.hasRole("ADMIN")) return;
        if (compId != null && !compId.isBlank()) {
            if (!manageableCompIds(user).contains(compId)) {
                throw new BizException("FORBIDDEN", "无权查看非管辖单位的异步作业");
            }
        } else if (founder != null && !founder.equals(user.getUsername())) {
            throw new BizException("FORBIDDEN", "无权查看他人发起的全局异步作业");
        }
    }

    private Set<String> manageableCompIds(CurrentUser user) {
        Set<String> set = new HashSet<>();
        for (OrgAdapter.OrgNode n : orgAdapter.listSelfAndDescendants(user.getCompId())) {
            if (n.getCompId() != null) set.add(n.getCompId());
        }
        return set;
    }
}
