package com.pipeline.report.module.fetch.infra;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

/**
 * 取数执行台账只读查询仓储（零 DML，全部写操作统一经 {@code kernel.execution.ExecutionLedgerService}）。
 */
// @feature fetch @rule AT11
@Repository
@RequiredArgsConstructor
public class FetchExecutionReadRepository {

    private final JdbcTemplate jdbcTemplate;

    public record ExecutionTarget(String execKind, Long relUnitGid) {}

    public record LockedExecution(
            String execState,
            Timestamp expiresAt,
            String blockKey,
            String expectedContextJson,
            String stageHash,
            String periodKey
    ) {}

    public Optional<ExecutionTarget> findTarget(long execGid) {
        List<ExecutionTarget> rows = jdbcTemplate.query(
                "SELECT EXEC_KIND, REL_UNIT_GID FROM OOS_PC_RPT_EXECUTION WHERE EXEC_GID = ?",
                (rs, i) -> new ExecutionTarget(
                        rs.getString("EXEC_KIND"),
                        rs.getObject("REL_UNIT_GID") != null ? rs.getLong("REL_UNIT_GID") : null
                ),
                execGid);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public Optional<LockedExecution> lockForCommit(long execGid, long relUnitGid) {
        List<LockedExecution> rows = jdbcTemplate.query("""
                SELECT EXEC_STATE, EXPIRES_AT, BLOCK_KEY, EXPECTED_CONTEXT_JSON, STAGE_HASH, PERIOD_KEY
                  FROM OOS_PC_RPT_EXECUTION
                 WHERE EXEC_GID = ? AND REL_UNIT_GID = ? AND EXEC_KIND = 'FETCH' FOR UPDATE
                """,
                (rs, i) -> new LockedExecution(
                        rs.getString("EXEC_STATE"),
                        rs.getTimestamp("EXPIRES_AT"),
                        rs.getString("BLOCK_KEY"),
                        rs.getString("EXPECTED_CONTEXT_JSON"),
                        rs.getString("STAGE_HASH"),
                        rs.getString("PERIOD_KEY")
                ),
                execGid, relUnitGid);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }
}
