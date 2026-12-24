package com.pipeline.report.kernel.execution;

import com.pipeline.report.kernel.execution.ExecutionLedgerService.ExecutionSource;
import com.pipeline.report.kernel.execution.ExecutionLedgerService.NewExecution;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Repository
@RequiredArgsConstructor
public class ExecutionRepository {
    private final JdbcTemplate jdbc;
    private final SnowflakeIdGenerator ids;

    long create(NewExecution e, String actor) {
        long id = ids.nextId();
        jdbc.update("""
                INSERT INTO OOS_PC_RPT_EXECUTION (EXEC_GID, TASK_GID, REL_UNIT_GID, MIGRATION_GID, BLOCK_KEY,
                       PERIOD_KEY, EXEC_KIND, REQUEST_ID, REQUEST_HASH, EXEC_STATE, EXPECTED_CONTEXT_JSON,
                       RUN_CONFIG_JSON, STAGE_HASH, EXPIRES_AT, RESULT_JSON, FOUNDER, LS_MODIFIER)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, e.taskGid(), e.relUnitGid(), e.migrationGid(), e.blockKey(), e.periodKey(),
                e.kind(), e.requestId(), e.requestHash(), e.state(), JsonCodec.toJson(e.expectedContext()),
                JsonCodec.toJson(e.runConfig()), e.stageHash(), e.expiresAt() == null ? null : Timestamp.from(e.expiresAt()),
                e.result() == null ? "{}" : JsonCodec.toJson(e.result()), actor, actor);
        return id;
    }

    boolean update(long id, String expectedState, String state, Map<String, Object> result, String actor) {
        return jdbc.update("""
                UPDATE OOS_PC_RPT_EXECUTION SET EXEC_STATE = ?, RESULT_JSON = ?, LS_MODIFIER = ?,
                       LAST_UP_TIME = CURRENT_TIMESTAMP WHERE EXEC_GID = ? AND EXEC_STATE = ?
                """, state, JsonCodec.toJson(result), actor, id, expectedState) == 1;
    }

    Optional<String> findState(long id) {
        return jdbc.queryForList("SELECT EXEC_STATE FROM OOS_PC_RPT_EXECUTION WHERE EXEC_GID = ?", String.class, id)
                .stream().findFirst();
    }

    void addSource(long execGid, ExecutionSource source, String actor) {
        jdbc.update("""
                INSERT INTO OOS_PC_RPT_EXEC_SOURCE (EXEC_SOURCE_GID, EXEC_GID, SOURCE_KEY, SOURCE_REL_UNIT_GID,
                       SOURCE_BLOCK_KEY, SOURCE_STATE, SOURCE_SNAPSHOT_JSON, MISSING_REASON, FOUNDER, LS_MODIFIER)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, ids.nextId(), execGid, source.sourceKey(), source.sourceRelUnitGid(), source.sourceBlockKey(),
                source.state(), JsonCodec.toJson(source.snapshot()), source.missingReason(), actor, actor);
    }

    Set<Long> findDependentParentRelUnitGids(long sourceRelUnitGid) {
        return Set.copyOf(jdbc.queryForList("""
                SELECT DISTINCT e.REL_UNIT_GID FROM OOS_PC_RPT_EXEC_SOURCE s
                  JOIN OOS_PC_RPT_EXECUTION e ON e.EXEC_GID = s.EXEC_GID
                 WHERE s.SOURCE_REL_UNIT_GID = ? AND e.EXEC_STATE = 'COMMITTED' AND e.REL_UNIT_GID IS NOT NULL
                """, Long.class, sourceRelUnitGid));
    }

    Optional<ExecutionLedgerService.RequestResult> findRequest(long task, String requestId) {
        return jdbc.query("SELECT REQUEST_HASH, RESULT_JSON FROM OOS_PC_RPT_EXECUTION WHERE TASK_GID = ? AND REQUEST_ID = ?",
                (rs, i) -> new ExecutionLedgerService.RequestResult(rs.getString(1), rs.getString(2)), task, requestId)
                .stream().findFirst();
    }
}
