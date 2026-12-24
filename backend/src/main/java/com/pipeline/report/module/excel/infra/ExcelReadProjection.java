package com.pipeline.report.module.excel.infra;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.pipeline.report.shared.jdbc.BatchQuery;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.*;

/** 仅查询现有门面未提供的目录、实例映射、变更键和执行上下文。台账写入统一由内核负责。 */
@Repository
@RequiredArgsConstructor
public class ExcelReadProjection {
    private final JdbcTemplate jdbcTemplate;

    public String materialName(InstanceSnapshot ctx) {
        return jdbcTemplate.queryForObject(
                "SELECT PRJ_NAME FROM OOS_PC_SOURCE_INDEX WHERE SOURCE_INDEX_GID = ?",
                String.class, ctx.sourceIndexGid());
    }

    public List<Long> unitIds(InstanceSnapshot ctx, String cid) {
        return jdbcTemplate.queryForList(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE TASK_GID = ? AND DATA_VERSION_GID = ? AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                Long.class, ctx.taskGid(), ctx.dataVersionGid(), ctx.sourceIndexGid(), cid);
    }

    public Set<String> existingKeys(long targetUnitGid, String bk, String periodKey, List<String> changedKeys) {
        Set<String> existingKeys = new HashSet<>();
        BatchQuery.forEach(new NamedParameterJdbcTemplate(jdbcTemplate),
                "SELECT RECORD_KEY FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = :rel AND BLOCK_KEY = :block AND PERIOD_KEY = :period AND RECORD_KEY IN (:ids)",
                changedKeys,
                Map.of("rel", targetUnitGid, "block", bk, "period", periodKey),
                rs -> existingKeys.add(rs.getString("RECORD_KEY")));
        return existingKeys;
    }

    public List<Map<String, Object>> targets(long execGid) {
        return jdbcTemplate.queryForList("""
                SELECT EXEC_KIND, REL_UNIT_GID, EXPECTED_CONTEXT_JSON FROM OOS_PC_RPT_EXECUTION WHERE EXEC_GID = ?
                """, execGid);
    }

    // @feature excel-io @rule AT20
    public List<Map<String, Object>> lockExecution(long execGid, long relUnitGid) {
        return jdbcTemplate.queryForList("""
                SELECT EXPECTED_CONTEXT_JSON, EXEC_STATE, EXPIRES_AT, STAGE_HASH, RESULT_JSON FROM OOS_PC_RPT_EXECUTION
                 WHERE EXEC_GID = ? AND REL_UNIT_GID = ? AND EXEC_KIND = 'IMPORT' FOR UPDATE
                """, execGid, relUnitGid);
    }
}
