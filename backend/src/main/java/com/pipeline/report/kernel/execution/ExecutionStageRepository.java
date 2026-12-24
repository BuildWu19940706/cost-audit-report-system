package com.pipeline.report.kernel.execution;

import com.pipeline.report.kernel.execution.ExecutionLedgerService.StageRow;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.jdbc.JdbcDialectHelper;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

@Repository
@RequiredArgsConstructor
public class ExecutionStageRepository {
    private final JdbcTemplate jdbc;
    private final JdbcDialectHelper dialect;
    private final SnowflakeIdGenerator ids;
    private final TransactionTemplate transactions;

    void insert(long execGid, List<StageRow> rows, String actor) {
        transactions.executeWithoutResult(status -> jdbc.batchUpdate("""
                INSERT INTO OOS_PC_RPT_EXEC_STAGE (STAGE_GID, EXEC_GID, SEQ_NO, STAGE_KIND, TARGET_REL_UNIT_GID,
                       BLOCK_KEY, RECORD_KEY, OPERATION, PAYLOAD_JSON, PAYLOAD_HASH, FOUNDER, LS_MODIFIER)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, rows, 500, (ps, row) -> {
            String payload = JsonCodec.toJson(row.payload());
            ps.setLong(1, ids.nextId());
            ps.setLong(2, execGid);
            ps.setLong(3, row.sequence());
            ps.setString(4, row.kind());
            ps.setObject(5, row.targetRelUnitGid());
            ps.setString(6, row.blockKey());
            ps.setString(7, row.recordKey());
            ps.setString(8, row.operation());
            ps.setString(9, payload);
            ps.setString(10, JsonCodec.sha256(payload));
            ps.setString(11, actor);
            ps.setString(12, actor);
        }));
    }

    // @feature job-audit @rule G05
    List<StageRow> read(long execGid) {
        return jdbc.query("""
                SELECT SEQ_NO, STAGE_KIND, TARGET_REL_UNIT_GID, BLOCK_KEY, RECORD_KEY, OPERATION, PAYLOAD_JSON, PAYLOAD_HASH
                  FROM OOS_PC_RPT_EXEC_STAGE WHERE EXEC_GID = ? ORDER BY SEQ_NO
                """, (rs, i) -> {
            String raw = rs.getString("PAYLOAD_JSON");
            Map<String, Object> payload = JsonCodec.parseMapExact(raw);
            // JSONB 可能重排键并插入空格，按写入时的规范键序校验。
            String canonical = dialect.isGaussDb() ? JsonCodec.toJson(payload) : raw;
            if (!JsonCodec.sha256(canonical).equals(rs.getString("PAYLOAD_HASH"))) {
                throw new BizException("STAGE_CORRUPTED", "暂存明细单行校验和不一致，已拒绝提交");
            }
            return new StageRow(rs.getLong("SEQ_NO"), rs.getString("STAGE_KIND"),
                    dialect.getNullableLong(rs, "TARGET_REL_UNIT_GID"), rs.getString("BLOCK_KEY"),
                    rs.getString("RECORD_KEY"), rs.getString("OPERATION"), payload);
        }, execGid);
    }
}
