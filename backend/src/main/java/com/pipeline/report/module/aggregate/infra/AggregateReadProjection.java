package com.pipeline.report.module.aggregate.infra;

import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.module.approval.facade.QualificationSnapshot;
import com.pipeline.report.shared.jdbc.BatchQuery;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.*;

@Repository
@RequiredArgsConstructor
public class AggregateReadProjection {
    private final NamedParameterJdbcTemplate jdbc;

    // @feature aggregate @rule AT63
    public Set<String> taskMembers(long task, Collection<String> ids) {
        Set<String> inTask = new HashSet<>();
        BatchQuery.forEach(jdbc, """
                SELECT SOURCE_COMP_ID FROM OOS_PC_AUDIT_TASK_SCOPE
                WHERE TASK_GID = :task AND SOURCE_COMP_ID IN (:ids) AND IS_DELETE = 0
                """, ids, Map.of("task", task), rs -> inTask.add(rs.getString("SOURCE_COMP_ID")));
        return inTask;
    }

    // @feature aggregate @rule AT12
    public Map<String, QualificationSnapshot> loadSourceContexts(InstanceSnapshot target,
                                                                 Collection<String> compIds) {
        Map<String, QualificationSnapshot> result = new HashMap<>();
        BatchQuery.forEach(jdbc, """
                SELECT u.REL_UNIT_GID, u.SOURCE_COMP_ID, u.CURRENT_ROUND_GID, u.TMPL_VERSION_GID, u.BINDING_REV,
                       u.DATA_REV, COALESCE(u.BUSINESS_STATE, 'HAS_DATA') AS BUSINESS_STATE, u.BLOCK_STATE_JSON,
                       r.ROUND_STATE, r.PROCESS_NODE
                FROM OOS_PC_SOURCE_IND_REL_UNIT u
                JOIN OOS_PC_RPT_TASK_BINDING b ON b.TASK_GID = u.TASK_GID AND b.SOURCE_INDEX_GID = u.SOURCE_INDEX_GID
                JOIN OOS_PC_RPT_MATERIAL_SCOPE s ON s.BINDING_GID = b.BINDING_GID
                  AND s.SOURCE_COMP_ID = u.SOURCE_COMP_ID AND s.IS_ACTIVE = 1
                LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON r.ROUND_GID = u.CURRENT_ROUND_GID
                WHERE u.TASK_GID = :task AND u.DATA_VERSION_GID = :version AND u.SOURCE_INDEX_GID = :source
                  AND u.SOURCE_COMP_ID IN (:ids)
                """, compIds, Map.of("task", target.taskGid(), "version", target.dataVersionGid(),
                        "source", target.sourceIndexGid()),
                rs -> result.put(rs.getString("SOURCE_COMP_ID"), QualificationSnapshot.read(rs)));
        return result;
    }

    public record Previous(long execGid, String hash, Map<String, Object> result) {}

    public Optional<Previous> previous(long task, String requestId) {
        return jdbc.query("""
                SELECT EXEC_GID, REQUEST_HASH, RESULT_JSON FROM OOS_PC_RPT_EXECUTION
                WHERE TASK_GID = :task AND EXEC_KIND = 'AGGREGATE' AND REQUEST_ID = :request
                """, Map.of("task", task, "request", requestId), (rs, n) -> new Previous(
                rs.getLong("EXEC_GID"), rs.getString("REQUEST_HASH"), JsonCodec.parseMap(rs.getString("RESULT_JSON"))))
                .stream().findFirst();
    }
}
