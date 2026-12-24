package com.pipeline.report.module.task.infra;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.pipeline.report.shared.jdbc.BatchQuery;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class MaterialScopeRepository {
    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;

    public List<String> active(Long bindingGid) {
        return jdbcTemplate.queryForList(
                "SELECT SOURCE_COMP_ID FROM OOS_PC_RPT_MATERIAL_SCOPE WHERE BINDING_GID = ? AND IS_ACTIVE = 1 ORDER BY SOURCE_COMP_ID",
                String.class, bindingGid);
    }

    public void deactivate(Timestamp now, String user, Long bindingGid) {
        jdbcTemplate.update("UPDATE OOS_PC_RPT_MATERIAL_SCOPE SET IS_ACTIVE = 0, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE BINDING_GID = ?",
                now, user, bindingGid);
    }

    public Integer count(Long bindingGid, String compId) {
        return jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_MATERIAL_SCOPE WHERE BINDING_GID = ? AND SOURCE_COMP_ID = ?",
                    Integer.class, bindingGid, compId);
    }

    public void restore(Timestamp now, String user, Long bindingGid, String compId) {
        jdbcTemplate.update(
                        "UPDATE OOS_PC_RPT_MATERIAL_SCOPE SET IS_ACTIVE = 1, SCOPE_REV = SCOPE_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                        "WHERE BINDING_GID = ? AND SOURCE_COMP_ID = ?",
                        now, user, bindingGid, compId);
    }

    public void insert(Long bindingGid, String compId, Timestamp now, String user) {
        jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_MATERIAL_SCOPE (MATERIAL_SCOPE_GID, BINDING_GID, SOURCE_COMP_ID, IS_ACTIVE, IS_REQUIRED, " +
                        "SCOPE_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, 1, 1, 1, ?, ?, ?, ?)",
                        idGenerator.nextId(), bindingGid, compId, now, user, now, user);
    }

    public List<Map<String, Object>> blocked(Long taskGid, Long sourceIndexGid, List<String> removedComps) {
        String placeholders = String.join(",", Collections.nCopies(removedComps.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(taskGid);
        args.add(sourceIndexGid);
        args.addAll(removedComps);
        return jdbcTemplate.queryForList(
                "SELECT u.SOURCE_COMP_ID, COALESCE(r.PROCESS_NODE, 'DRAFT') AS PROCESS_NODE " +
                        "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                        "LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON r.ROUND_GID = u.CURRENT_ROUND_GID " +
                        "WHERE u.TASK_GID = ? AND u.SOURCE_INDEX_GID = ? AND u.SOURCE_COMP_ID IN (" + placeholders + ") " +
                        "AND COALESCE(r.PROCESS_NODE, 'DRAFT') NOT IN ('DRAFT', 'COMPLETED')",
                args.toArray());
    }

    public Map<Long, List<String>> byBinding(List<Object> ids) {
        Map<Long, List<String>> scopes = new HashMap<>();
        BatchQuery.forEach(new NamedParameterJdbcTemplate(jdbcTemplate), """
                SELECT BINDING_GID, SOURCE_COMP_ID FROM OOS_PC_RPT_MATERIAL_SCOPE
                WHERE BINDING_GID IN (:ids) AND IS_ACTIVE = 1 ORDER BY BINDING_GID, SOURCE_COMP_ID
                """, ids, Map.of(),
                rs -> scopes.computeIfAbsent(rs.getLong("BINDING_GID"), k -> new ArrayList<>()).add(rs.getString("SOURCE_COMP_ID")));
        return scopes;
    }
}
