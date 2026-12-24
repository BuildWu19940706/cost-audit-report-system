package com.pipeline.report.module.approval.infra;

import com.pipeline.report.shared.jdbc.BatchQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.*;

/**
 * 审批动作事实表 {@code OOS_PC_RPT_APPROVAL_ACTION} 唯一写入仓储。
 * 严格 Append-Only：仅允许 INSERT 与只读查询，严禁任何 UPDATE / DELETE。
 */
// @feature approval @rule A09
@Repository
@RequiredArgsConstructor
public class ApprovalActionRepository {

    private final JdbcTemplate jdbcTemplate;

    public record IdempotentActionRecord(long actionGid, String toNode, String requestHash) {}

    public record PassActionRecord(long actionGid, String fromNode, String snapshotJson) {}

    public Optional<IdempotentActionRecord> findByRequestId(long relUnitGid, String requestId) {
        List<IdempotentActionRecord> list = jdbcTemplate.query(
                "SELECT ACTION_GID, TO_NODE, REQUEST_HASH FROM OOS_PC_RPT_APPROVAL_ACTION " +
                "WHERE REL_UNIT_GID = ? AND REQUEST_ID = ?",
                (rs, i) -> new IdempotentActionRecord(
                        rs.getLong("ACTION_GID"),
                        rs.getString("TO_NODE"),
                        rs.getString("REQUEST_HASH")),
                relUnitGid, requestId);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    public Map<Long, PassActionRecord> findLatestQualifyingPassByRounds(Collection<Long> roundGids) {
        Map<Long, PassActionRecord> passes = new HashMap<>();
        BatchQuery.forEach(new NamedParameterJdbcTemplate(jdbcTemplate), """
                SELECT a.ROUND_GID, a.ACTION_GID, a.FROM_NODE, a.REVIEWED_SNAPSHOT_JSON
                FROM OOS_PC_RPT_APPROVAL_ACTION a
                JOIN (SELECT ROUND_GID, MAX(ACTION_GID) AS ACTION_GID FROM OOS_PC_RPT_APPROVAL_ACTION
                      WHERE ROUND_GID IN (:ids) AND ACTION_TYPE = 'PASS' AND FROM_NODE IN ('MGMT_REVIEW', 'LEGAL_AUDIT')
                      GROUP BY ROUND_GID) latest ON latest.ACTION_GID = a.ACTION_GID
                """, roundGids, Map.of(),
                rs -> passes.put(rs.getLong("ROUND_GID"), new PassActionRecord(
                        rs.getLong("ACTION_GID"),
                        rs.getString("FROM_NODE"),
                        rs.getString("REVIEWED_SNAPSHOT_JSON"))));
        return passes;
    }

    public Set<String> findSubmitAndAuditActors(long roundGid) {
        return new HashSet<>(jdbcTemplate.queryForList(
                "SELECT DISTINCT ACTOR FROM OOS_PC_RPT_APPROVAL_ACTION " +
                "WHERE ROUND_GID = ? " +
                "AND (ACTION_TYPE = 'SUBMIT' " +
                "OR (ACTION_TYPE = 'PASS' AND FROM_NODE IN ('MGMT_AUDIT', 'LEGAL_AUDIT')))",
                String.class, roundGid));
    }

    public int countLegalFillHistory(long roundGid) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_APPROVAL_ACTION WHERE ROUND_GID = ? AND (FROM_NODE = 'LEGAL_FILL' OR TO_NODE = 'LEGAL_FILL')",
                Integer.class, roundGid);
        return count == null ? 0 : count;
    }

    public void appendAction(long actionGid, long roundGid, long relUnitGid, String requestId, String requestHash,
                             String actionType, String fromNode, String toNode, String actor, Timestamp actedAt,
                             String reason, String reviewedSnapshotJson) {
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_APPROVAL_ACTION (ACTION_GID, ROUND_GID, REL_UNIT_GID, REQUEST_ID, REQUEST_HASH, " +
                "ACTION_TYPE, FROM_NODE, TO_NODE, ACTOR, ACTED_AT, REASON, REVIEWED_SNAPSHOT_JSON, POLICY_SNAPSHOT_JSON) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, '{}')",
                actionGid, roundGid, relUnitGid, requestId, requestHash,
                actionType, fromNode, toNode, actor, actedAt, reason, reviewedSnapshotJson);
    }

    public List<Map<String, Object>> listHistoryByRelUnitGid(long relUnitGid) {
        return jdbcTemplate.query(
                "SELECT a.ACTION_GID, a.ROUND_GID, r.ROUND_NO, r.ROUND_STATE, a.ACTION_TYPE, a.FROM_NODE, a.TO_NODE, " +
                "a.REASON, a.ACTOR, a.ACTED_AT " +
                "FROM OOS_PC_RPT_APPROVAL_ACTION a JOIN OOS_PC_RPT_APPROVAL_ROUND r ON a.ROUND_GID = r.ROUND_GID " +
                "WHERE a.REL_UNIT_GID = ? ORDER BY a.ACTION_GID DESC",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("actionGid", rs.getLong("ACTION_GID"));
                    m.put("roundGid", rs.getLong("ROUND_GID"));
                    m.put("roundNo", rs.getInt("ROUND_NO"));
                    m.put("roundState", rs.getString("ROUND_STATE"));
                    m.put("actionType", rs.getString("ACTION_TYPE"));
                    m.put("fromNode", rs.getString("FROM_NODE"));
                    m.put("toNode", rs.getString("TO_NODE"));
                    m.put("reason", rs.getString("REASON"));
                    m.put("operator", rs.getString("ACTOR"));
                    m.put("operatedAt", rs.getTimestamp("ACTED_AT") != null ? rs.getTimestamp("ACTED_AT").toInstant() : null);
                    return m;
                },
                relUnitGid);
    }
}
