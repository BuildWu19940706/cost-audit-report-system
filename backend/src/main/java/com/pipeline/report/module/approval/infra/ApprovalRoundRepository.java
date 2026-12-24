package com.pipeline.report.module.approval.infra;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;

/**
 * 审批轮次表 {@code OOS_PC_RPT_APPROVAL_ROUND} 唯一写入仓储。
 */
// @feature approval @rule A01
@Repository
@RequiredArgsConstructor
public class ApprovalRoundRepository {

    private final JdbcTemplate jdbcTemplate;

    public int updateOnSubmit(long roundGid, int expectedRoundRev, String fromNode,
                              String effectiveBasis, String toNode, String snapshotJson,
                              Timestamp now, String actor) {
        return jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_APPROVAL_ROUND SET REPORT_BASIS = ?, PROCESS_NODE = ?, ROUND_REV = ROUND_REV + 1, " +
                "SNAPSHOT_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE ROUND_GID = ? AND ROUND_REV = ? AND PROCESS_NODE = ?",
                effectiveBasis, toNode, snapshotJson, now, actor,
                roundGid, expectedRoundRev, fromNode);
    }

    public int updateOnPass(long roundGid, int expectedRoundRev, String fromNode,
                            String toNode, String nextRoundState, String snapshotJson,
                            Timestamp closedAt, Timestamp now, String actor) {
        return jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_APPROVAL_ROUND SET PROCESS_NODE = ?, ROUND_STATE = ?, ROUND_REV = ROUND_REV + 1, " +
                "SNAPSHOT_JSON = ?, CLOSED_AT = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE ROUND_GID = ? AND ROUND_REV = ? AND PROCESS_NODE = ?",
                toNode, nextRoundState, snapshotJson, closedAt,
                now, actor, roundGid, expectedRoundRev, fromNode);
    }

    public int invalidateRound(long roundGid, int expectedRoundRev, String expectedFromNode,
                               Timestamp now, String actor) {
        return jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_APPROVAL_ROUND SET ROUND_STATE = 'INVALIDATED', CLOSED_AT = ?, ROUND_REV = ROUND_REV + 1, " +
                "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE ROUND_GID = ? AND ROUND_REV = ? AND PROCESS_NODE = ?",
                now, now, actor, roundGid, expectedRoundRev, expectedFromNode);
    }

    public int updateOnWithdraw(long roundGid, int expectedRoundRev, String fromNode,
                                String toNode, String nextReportBasis, Timestamp now, String actor) {
        return jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_APPROVAL_ROUND SET PROCESS_NODE = ?, REPORT_BASIS = ?, ROUND_REV = ROUND_REV + 1, " +
                "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE ROUND_GID = ? AND ROUND_REV = ? AND PROCESS_NODE = ?",
                toNode, nextReportBasis, now, actor, roundGid, expectedRoundRev, fromNode);
    }

    public int invalidateOpenRounds(long relUnitGid, Timestamp now, String actor) {
        return jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_APPROVAL_ROUND SET ROUND_STATE = 'INVALIDATED', CLOSED_AT = ?, ROUND_REV = ROUND_REV + 1, " +
                "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ? AND ROUND_STATE = 'OPEN'",
                now, now, actor, relUnitGid);
    }

    public Integer findRoundNo(long roundGid) {
        return jdbcTemplate.queryForObject(
                "SELECT ROUND_NO FROM OOS_PC_RPT_APPROVAL_ROUND WHERE ROUND_GID = ?",
                Integer.class, roundGid);
    }

    public int nextRoundNo(long relUnitGid) {
        Integer maxNo = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(ROUND_NO), 0) FROM OOS_PC_RPT_APPROVAL_ROUND WHERE REL_UNIT_GID = ?",
                Integer.class, relUnitGid);
        return (maxNo == null ? 0 : maxNo) + 1;
    }

    public void insertRound(long roundGid, long relUnitGid, int roundNo, String reportBasis,
                            String processNode, String roundState, String snapshotJson,
                            Timestamp now, String actor) {
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_APPROVAL_ROUND (ROUND_GID, REL_UNIT_GID, ROUND_NO, REPORT_BASIS, PROCESS_NODE, " +
                "ROUND_STATE, ROUND_REV, SNAPSHOT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?, ?)",
                roundGid, relUnitGid, roundNo, reportBasis, processNode, roundState, snapshotJson,
                now, actor, now, actor);
    }

    /** 只读查询模板全部非查询类数据块键（用于提报强校验检查 A08 / AT15）。 */
    public List<String> findRequiredNonQueryBlockKeys(long tmplVersionGid) {
        return jdbcTemplate.queryForList(
                "SELECT BLOCK_KEY FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ? AND TABLE_TYPE <> 'QUERY'",
                String.class, tmplVersionGid);
    }
}
