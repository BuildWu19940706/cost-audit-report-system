package com.pipeline.report.module.fill.infra;

import com.pipeline.report.common.BizException;
import com.pipeline.report.kernel.guard.ApprovalInstancePort.*;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class MaterialInstanceRepository {
    private final JdbcTemplate jdbc;
    private final PeriodResolver periodResolver;

    // @feature write-guard @rule AT18
    public boolean lock(long id) {
        return !jdbc.queryForList("SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ? FOR UPDATE",
                Long.class, id).isEmpty();
    }

    // @feature aggregate @rule AT64
    public void markParentsStale(long sourceId, Set<Long> locked, String actor, Timestamp now) {
        Map<Long, Set<String>> blocks = new TreeMap<>();
        jdbc.query("""
                SELECT DISTINCT e.REL_UNIT_GID, e.BLOCK_KEY FROM OOS_PC_RPT_EXEC_SOURCE s
                  JOIN OOS_PC_RPT_EXECUTION e ON e.EXEC_GID = s.EXEC_GID
                 WHERE s.SOURCE_REL_UNIT_GID = ? AND e.EXEC_STATE = 'COMMITTED' AND e.REL_UNIT_GID IS NOT NULL
                """, rs -> {
            long parent = rs.getLong(1);
            if (locked.contains(parent)) blocks.computeIfAbsent(parent, k -> new HashSet<>()).add(rs.getString(2));
        }, sourceId);
        blocks.forEach((parent, keys) -> {
            String raw = jdbc.queryForObject("SELECT BLOCK_STATE_JSON FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?",
                    String.class, parent);
            Map<String, Object> states = JsonCodec.parseMapExact(raw);
            if (markStale(states, keys)) {
                // 只合并待更新标记，保留上级原值、修订和已有审批资格。
                jdbc.update("""
                        UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ?
                         WHERE REL_UNIT_GID = ?
                        """, JsonCodec.toJson(states), now, actor, parent);
            }
        });
    }

    private boolean markStale(Map<String, Object> states, Set<String> blocks) {
        boolean changed = false;
        for (var entry : states.entrySet()) {
            if (!(entry.getValue() instanceof Map<?, ?> state) || Boolean.TRUE.equals(state.get("dependencyStale"))) continue;
            // 末年旧扁平键与各期间键必须同时更新。
            String key = entry.getKey();
            if (!blocks.contains(null) && !blocks.contains(key)
                    && blocks.stream().noneMatch(b -> key.startsWith(b + PeriodResolver.SCOPE_SEPARATOR))) continue;
            var copy = new LinkedHashMap<Object, Object>(state);
            copy.put("dependencyStale", true);
            entry.setValue(copy);
            changed = true;
        }
        return changed;
    }

    // @feature fill-workspace @rule AT09
    @SuppressWarnings("unchecked")
    public int bump(com.pipeline.report.kernel.guard.InstanceSnapshot ctx, String blockKey,
                    String periodKey, String user, Timestamp now) {
        // 本块开始写入前已在实例锁内重读，包含同一事务前面各块的最新标记。
        Map<String, Object> bStates = new LinkedHashMap<>(ctx.blockState());
        String defaultPeriod = periodResolver.defaultPeriod(periodResolver.resolve(ctx.relUnitGid()));
        Map<String, Object> bs = new LinkedHashMap<>(
                (Map<String, Object>) PeriodResolver.readBlockState(bStates, blockKey, periodKey, defaultPeriod));
        int bRev = bs.get("dataRev") != null ? Integer.parseInt(bs.get("dataRev").toString()) + 1 : 2;
        bs.put("dataRev", bRev);
        bs.put("fillStatus", "IN_PROGRESS");
        bs.put("validationStatus", "UNKNOWN");
        PeriodResolver.writeBlockState(bStates, blockKey, periodKey, bs, defaultPeriod);

        int newDataRev = ctx.dataRev() + 1;
        int updated = jdbc.update(
                "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET DATA_REV = ?, BLOCK_STATE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE REL_UNIT_GID = ? AND DATA_REV = ?",
                newDataRev, JsonCodec.toJson(bStates), now, user, ctx.relUnitGid(), ctx.dataRev()
        );
        if (updated == 0) {
            throw new BizException("REV_CONFLICT", "数据已被其他用户并发更新，请刷新后重试", null, true);
        }
        return newDataRev;
    }

    // @feature fill-workspace @rule AT65
    public int businessState(long relUnitGid, String businessState, int newRev, Timestamp now, String user, int currentRev) {
        return jdbc.update(
                "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BUSINESS_STATE = ?, DATA_REV = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE REL_UNIT_GID = ? AND DATA_REV = ?",
                businessState, newRev, now, user, relUnitGid, currentRev);
    }

    public void freeze(long id, boolean freeze, Timestamp now, String user) {
        jdbc.update("UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET IS_FROZEN = ?, FREEZE_OVERRIDE = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                freeze ? 1 : 0, freeze ? 0 : 1, now, user, id);
    }

    public void review(long relUnitGid, Map<String, Object> bState, String user) {
        jdbc.update(
                "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                JsonCodec.toJson(bState), Timestamp.from(java.time.Instant.now()), user, relUnitGid);
    }

    public boolean isOpenDraft(long id, long round) {
        return !jdbc.queryForList("SELECT 1 FROM OOS_PC_RPT_APPROVAL_ROUND WHERE REL_UNIT_GID = ? AND ROUND_GID = ? " +
                "AND PROCESS_NODE = 'DRAFT' AND ROUND_STATE = 'OPEN'", Integer.class, id, round).isEmpty();
    }

    public void reopen(long id, long previousRound, long newRound, boolean versionFrozen, String user) {
        int updated = jdbc.update("""
                UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET IS_FROZEN = 0, FREEZE_OVERRIDE = ?, CURRENT_ROUND_GID = ?,
                REPORT_STATUS = 0, AUDIT_STATUS = 0, LAST_UP_TIME = ?, LS_MODIFIER = ?
                WHERE REL_UNIT_GID = ? AND CURRENT_ROUND_GID = ?
                """, versionFrozen ? 1 : 0, newRound, Timestamp.from(java.time.Instant.now()), user, id, previousRound);
        if (updated != 1) throw new BizException("REV_CONFLICT", "审批轮次已变化", null, true);
    }

    // @feature fill-workspace @rule AT65
    public void updateApprovalPointer(long id, long round, ApprovalChange change, CurrentUser actor, Timestamp now) {
        String user = actor.getUsername();
        int updated;
        if (change instanceof Submitted) {
            updated = jdbc.update("""
                    UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET REPORT_STATUS = 1, UPLOAD_NUM = COALESCE(UPLOAD_NUM, 0) + 1,
                    REPO_TIME = ?, DEAL_USER = ?, RETURN_REASON = NULL, LAST_UP_TIME = ?, LS_MODIFIER = ?
                    WHERE REL_UNIT_GID = ? AND CURRENT_ROUND_GID = ?
                    """, now, actor.getUserId(), now, user, id, round);
        } else if (change instanceof Passed pass) {
            updated = jdbc.update("""
                    UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET AUDIT_STATUS = ?, AUDIT_TIME = ?, APPRROVE_USER = ?,
                    LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ? AND CURRENT_ROUND_GID = ?
                    """, pass.audited() ? 1 : 0, now, actor.getUserId(), now, user, id, round);
        } else if (change instanceof Returned back) {
            updated = jdbc.update("""
                    UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET CURRENT_ROUND_GID = ?, REPORT_STATUS = 0, AUDIT_STATUS = 0,
                    RETURN_REASON = ?, AUDIT_TIME = ?, APPRROVE_USER = ?, LAST_UP_TIME = ?, LS_MODIFIER = ?
                    WHERE REL_UNIT_GID = ? AND CURRENT_ROUND_GID = ? AND EXISTS (
                        SELECT 1 FROM OOS_PC_RPT_APPROVAL_ROUND WHERE ROUND_GID = ? AND REL_UNIT_GID = ? AND ROUND_STATE = 'OPEN')
                    """, back.newRound(), back.reason(), now, actor.getUserId(), now, user, id, round, back.newRound(), id);
        } else if (change instanceof Withdrawn) {
            updated = jdbc.update("""
                    UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET REPORT_STATUS = 0, LAST_UP_TIME = ?, LS_MODIFIER = ?
                    WHERE REL_UNIT_GID = ? AND CURRENT_ROUND_GID = ?
                    """, now, user, id, round);
        } else {
            throw new IllegalArgumentException("未知审批动作");
        }
        if (updated != 1) throw new BizException("REV_CONFLICT", "审批轮次已变化", null, true);
    }

    // @feature calc-validate @rule C14
    public Map<String, Object> mergeBlockMetadata(com.pipeline.report.kernel.guard.InstanceSnapshot snap,
            Collection<com.pipeline.report.module.fill.facade.FillInstanceFacade.BlockMetadata> updates, String actor) {
        var states = new LinkedHashMap<>(snap.blockState());
        if (updates.isEmpty()) return states;
        String last = periodResolver.defaultPeriod(periodResolver.resolve(snap.relUnitGid()));
        boolean touchedLineage = false;
        for (var patch : updates) {
            var state = new LinkedHashMap<>(PeriodResolver.readBlockState(states, patch.blockKey(), patch.periodKey(), last));
            if (patch.lineage() != null) {
                touchedLineage = true;
                state.put("lineage", patch.lineage());
            } else {
                state.put("validationStatus", patch.passed() ? "PASSED" : "FAILED");
                state.put("validatedDataRev", snap.dataRev());
                state.put("issueCount", patch.issueCount());
            }
            PeriodResolver.writeBlockState(states, patch.blockKey(), patch.periodKey(), state, last);
        }
        if (touchedLineage) {
            jdbc.update("UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                    JsonCodec.toJson(states), Timestamp.from(java.time.Instant.now()), actor, snap.relUnitGid());
        } else {
            jdbc.update("UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ? WHERE REL_UNIT_GID = ?",
                    JsonCodec.toJson(states), snap.relUnitGid());
        }
        return states;
    }

    // @feature aggregate @rule AT84
    public void recordAggregationBlockState(com.pipeline.report.kernel.guard.InstanceSnapshot target,
            String block, String period, String defaultPeriod, long execGid, List<Map<String, Object>> missing, String actor) {
        var states = new LinkedHashMap<>(target.blockState());
        var state = new LinkedHashMap<>(PeriodResolver.readBlockState(states, block, period, defaultPeriod));
        state.put("completeness", missing.isEmpty() ? "COMPLETE" : "INCOMPLETE");
        state.put("dependencyStale", false);
        state.put("lastAggExecGid", String.valueOf(execGid));
        state.put("missingSources", missing);
        PeriodResolver.writeBlockState(states, block, period, state, defaultPeriod);
        jdbc.update("UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                JsonCodec.toJson(states), Timestamp.from(java.time.Instant.now()), actor, target.relUnitGid());
    }
}
