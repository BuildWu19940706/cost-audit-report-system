package com.pipeline.report.module.fill.infra;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import com.pipeline.report.shared.jdbc.BatchQuery;
import com.pipeline.report.shared.jdbc.JsonCodec;

import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.module.fill.domain.BlockMigration;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

import static com.pipeline.report.module.fill.domain.CellConstraintValidator.*;
import static com.pipeline.report.module.fill.domain.RowChangePlanner.*;

// @feature fill-workspace @rule AT09
@RequiredArgsConstructor
@Repository
public class DtlDataRepository {
    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final AuditLogService auditLogService;

    public boolean hasData(Long relUnitGid) {
        return !jdbcTemplate.queryForList("SELECT 1 FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? LIMIT 1",
                Integer.class, relUnitGid).isEmpty();
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> load(Long relUnitGid, Map<String, Object> block, String periodKey, int page, int pageSize) {
        String bk = String.valueOf(block.get("blockKey"));
        long offset = Math.max(0L, (long) (Math.max(1, page) - 1) * Math.max(1, pageSize));
        Integer total = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                Integer.class, relUnitGid, bk, periodKey);
        List<Map<String, Object>> rows = jdbcTemplate.query(
                "SELECT RECORD_KEY, PERIOD_KEY, SORT_NO, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV " +
                "FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ? " +
                "ORDER BY SORT_NO, DTL_DATA_GID LIMIT ? OFFSET ?",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("recordKey", rs.getString("RECORD_KEY"));
                    m.put("periodKey", rs.getString("PERIOD_KEY"));
                    m.put("sortNo", rs.getInt("SORT_NO"));
                    m.put("rowRev", rs.getInt("ROW_REV"));
                    m.put("saved", true);
                    m.put("values", JsonCodec.parseMap(rs.getString("DATA_JSON")));
                    m.put("valueStates", JsonCodec.parseMap(rs.getString("VALUE_STATE_JSON")));
                    m.put("lineage", JsonCodec.parseMap(rs.getString("LINEAGE_JSON")));
                    return m;
                },
                relUnitGid, bk, periodKey, pageSize, offset);
        return Map.of("rows", rows, "total", total == null ? 0 : total, "pageNum", page, "page", page, "pageSize", pageSize);
    }

    public Map<String, Integer> lockRevisions(Long relUnitGid, Map<String, Object> block, String periodKey, Set<String> requestedKeys) {
        String table = "OOS_PC_RPT_DTL_DATA";
        Map<String, Integer> existing = new HashMap<>();
        BatchQuery.forEach(new NamedParameterJdbcTemplate(jdbcTemplate), "SELECT RECORD_KEY, ROW_REV FROM " + table +
                        " WHERE REL_UNIT_GID = :rel AND BLOCK_KEY = :block AND PERIOD_KEY = :period" +
                        " AND RECORD_KEY IN (:ids) ORDER BY RECORD_KEY FOR UPDATE",
                requestedKeys, Map.of("rel", relUnitGid, "block", block.get("blockKey"), "period", periodKey),
                rs -> existing.put(rs.getString("RECORD_KEY"), rs.getInt("ROW_REV")));
        return existing;
    }

    // @feature fill-workspace @rule AT09
    @SuppressWarnings("unchecked")
    public int[] save(InstanceSnapshot ctx, Map<String, Object> block, String periodKey,
                      List<Map<String, Object>> rows, List<String> deleteRecordKeys, String user, Timestamp now,
                      Map<String, Map<String, Object>> fieldByCode, Set<String> formulaTargets, boolean manualSave) {
        String blockKey = String.valueOf(block.get("blockKey"));
        long relUnitGid = ctx.relUnitGid();
        int upsertedCount = 0;
        int deletedCount = 0;
        for (String delKey : deleteRecordKeys) {
            int del = jdbcTemplate.update(
                    "DELETE FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ? AND RECORD_KEY = ?",
                    relUnitGid, blockKey, periodKey, delKey);
            if (del > 0) {
                deletedCount += del;
                auditLogService.record(ctx.taskGid(), relUnitGid, null, "DTL_DELETE", delKey, blockKey, null, null, null, "删除明细行", periodKey);
            }
        }
        Integer maxSort = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(SORT_NO), 0) FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                Integer.class, relUnitGid, blockKey, periodKey);
        int sortIdx = (maxSort != null ? maxSort : 0) + 1;
        List<String> recordKeys = rows.stream().map(r -> {
            Object key = r.get("recordKey");
            return key != null && !key.toString().isBlank() ? key.toString() : "REC_" + UUID.randomUUID().toString().substring(0, 12);
        }).toList();
        record DetailRow(long id, int revision, String dataJson, String statesJson) {}
        Map<String, DetailRow> existing = new HashMap<>();
        BatchQuery.forEach(new NamedParameterJdbcTemplate(jdbcTemplate), """
                SELECT RECORD_KEY, DTL_DATA_GID, ROW_REV, DATA_JSON, VALUE_STATE_JSON FROM OOS_PC_RPT_DTL_DATA
                WHERE REL_UNIT_GID = :rel AND BLOCK_KEY = :block AND PERIOD_KEY = :period AND RECORD_KEY IN (:ids)
                """, recordKeys, Map.of("rel", relUnitGid, "block", blockKey, "period", periodKey),
                rs -> existing.put(rs.getString("RECORD_KEY"), new DetailRow(rs.getLong("DTL_DATA_GID"), rs.getInt("ROW_REV"),
                        rs.getString("DATA_JSON"), rs.getString("VALUE_STATE_JSON"))));
        List<Object[]> inserts = new ArrayList<>();
        Set<String> pendingKeys = new HashSet<>();
        for (int index = 0; index < rows.size(); index++) {
            Map<String, Object> r = rows.get(index);
            String recKey = recordKeys.get(index);
            Map<String, Object> incomingValues = normalizeRowValues(fieldByCode, null, (Map<String, Object>) r.getOrDefault("values", Map.of()));
            Map<String, Object> incomingStates = new LinkedHashMap<>((Map<String, Object>) r.getOrDefault("valueStates", Map.of()));
            boolean forceState = Boolean.TRUE.equals(r.get("forceState"));
            DetailRow row = existing.get(recKey);
            Map<String, Object> oldData = row == null ? Map.of() : JsonCodec.parseMap(row.dataJson());
            Map<String, Object> oldStates = row == null ? Map.of() : JsonCodec.parseMap(row.statesJson());
            if (manualSave) {
                // 明细块单元格写保护仅在人工保存生效；取数/计算/汇总/回导按各自规则写入（CR-006 4.5）
                incomingStates = protect(fieldByCode, null, null, oldData, oldStates,
                        incomingValues, incomingStates, formulaTargets, true, UserContext.require().hasMenu("OVERRIDE_FORMULA"));
            }
            var change = plan(row == null ? 0 : row.revision(), oldData, oldStates, incomingValues,
                    incomingStates, manualSave, forceState);
            if (row == null) {
                if (!hasIncomingDataValues(List.of(Map.of("values", incomingValues)))) {
                    throw new BizException("VALIDATION_ERROR", "明细块新增行至少须填写一个业务字段，禁止插入纯空明细行");
                }
                long id = idGenerator.nextId();
                var cleanInsertData = change.values();
                var rowStates = change.states();
                String dataJson = JsonCodec.toJson(cleanInsertData);
                String statesJson = JsonCodec.toJson(rowStates);
                inserts.add(new Object[]{id, relUnitGid, blockKey, recKey, periodKey, sortIdx++,
                        dataJson, statesJson, now, user, now, user});
                existing.put(recKey, new DetailRow(id, 1, dataJson, statesJson));
                pendingKeys.add(recKey);
                if (inserts.size() >= 500) {
                    insertDetailRows(inserts);
                    pendingKeys.clear();
                }
                upsertedCount++;
                auditLogService.record(ctx.taskGid(), relUnitGid, null, "DTL_SAVE", recKey, blockKey, null, null, cleanInsertData, "明细填报新增", periodKey);
            } else if (change.operation() == Operation.UPDATE) {
                var merged = change.values();
                String mergedJson = JsonCodec.toJson(merged);
                String mergedStatesJson = JsonCodec.toJson(change.states());
                // 同一请求重复编辑刚新增的行时，先落库以保留逐行乐观锁和审计顺序。
                if (pendingKeys.contains(recKey)) {
                    insertDetailRows(inserts);
                    pendingKeys.clear();
                }
                Object expRowRevObj = r.get("expectedRowRev");
                int updated;
                if (expRowRevObj != null) {
                    int expRowRev = Integer.parseInt(expRowRevObj.toString());
                    updated = jdbcTemplate.update(
                            "UPDATE OOS_PC_RPT_DTL_DATA SET DATA_JSON = ?, VALUE_STATE_JSON = ?, ROW_REV = ROW_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                            "WHERE DTL_DATA_GID = ? AND ROW_REV = ?",
                            mergedJson, mergedStatesJson, now, user, row.id(), expRowRev);
                } else {
                    updated = jdbcTemplate.update(
                            "UPDATE OOS_PC_RPT_DTL_DATA SET DATA_JSON = ?, VALUE_STATE_JSON = ?, ROW_REV = ROW_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                            "WHERE DTL_DATA_GID = ?",
                            mergedJson, mergedStatesJson, now, user, row.id());
                }
                if (updated == 0) {
                    throw new BizException("REV_CONFLICT", "明细行 [" + recKey + "] 已被其他用户并发修改，请刷新后重试", null, true);
                }
                existing.put(recKey, new DetailRow(row.id(), change.rowRev(), mergedJson, mergedStatesJson));
                upsertedCount++;
                auditLogService.record(ctx.taskGid(), relUnitGid, null, "DTL_SAVE", recKey, blockKey, null, oldData, merged, "明细填报修改", periodKey);
            }
        }
        insertDetailRows(inserts);
        return new int[]{upsertedCount, deletedCount};
    }

    private void insertDetailRows(List<Object[]> inserts) {
        if (inserts.isEmpty()) return;
        jdbcTemplate.batchUpdate("""
                INSERT INTO OOS_PC_RPT_DTL_DATA (DTL_DATA_GID, REL_UNIT_GID, BLOCK_KEY, RECORD_KEY, PERIOD_KEY, SORT_NO,
                    DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, '{}', 1, ?, ?, ?, ?)
                """, inserts);
        inserts.clear();
    }

    // @feature fill-workspace @rule AT09
    public List<String> copy(long source, long target, String key) {
        var rows = jdbcTemplate.queryForList("""
                SELECT RECORD_KEY, PERIOD_KEY, SORT_NO, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON
                FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? ORDER BY PERIOD_KEY, RECORD_KEY
                """, source, key);
        var now = Timestamp.from(Instant.now());
        String actor = UserContext.require().getUsername();
        jdbcTemplate.batchUpdate("""
                INSERT INTO OOS_PC_RPT_DTL_DATA (DTL_DATA_GID, REL_UNIT_GID, BLOCK_KEY, RECORD_KEY, PERIOD_KEY,
                    SORT_NO, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?)
                """, rows, 500, (ps, row) -> {
            int index = 1;
            ps.setLong(index++, idGenerator.nextId());
            ps.setLong(index++, target);
            ps.setString(index++, key);
            for (String column : List.of("RECORD_KEY", "PERIOD_KEY", "SORT_NO",
                    "DATA_JSON", "VALUE_STATE_JSON", "LINEAGE_JSON")) {
                ps.setObject(index++, row.get(column));
            }
            ps.setTimestamp(index++, now);
            ps.setString(index++, actor);
            ps.setTimestamp(index++, now);
            ps.setString(index, actor);
        });
        return rows.stream().map(row -> row.get("PERIOD_KEY").toString()).toList();
    }

    // @feature fill-workspace @rule AT09
    public List<String> migrate(long id, String key, BlockMigration migration) {
        return migrate(id, key, migration, null);
    }

    public List<String> migrate(long id, String key, BlockMigration migration, Long task) {
        var rows = jdbcTemplate.queryForList("""
                SELECT DTL_DATA_GID, RECORD_KEY, PERIOD_KEY, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON
                FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? ORDER BY PERIOD_KEY, RECORD_KEY
                """, id, key);
        List<String> changed = new ArrayList<>();
        var now = Timestamp.from(Instant.now());
        String actor = UserContext.require().getUsername();
        List<Object[]> batch = new ArrayList<>();
        for (var row : rows) {
            var values = JsonCodec.parseMapExact(row.get("DATA_JSON"));
            var states = JsonCodec.parseMapExact(row.get("VALUE_STATE_JSON"));
            var lineage = JsonCodec.parseMapExact(row.get("LINEAGE_JSON"));
            var data = migration.remap(values, true);
            var flags = migration.remap(states, false);
            var sources = migration.remap(lineage, false);
            if (values.equals(data) && states.equals(flags) && lineage.equals(sources)) continue;
            changed.add(Objects.toString(row.get("PERIOD_KEY"), ""));
            if (task != null) auditLogService.record(task, id, null, "MIGRATE_ROW", String.valueOf(row.get("RECORD_KEY")),
                    key, null, values, data, "模板换版兼容迁移");
            batch.add(new Object[]{JsonCodec.toJson(data), JsonCodec.toJson(flags), JsonCodec.toJson(sources),
                    now, actor, row.get("DTL_DATA_GID")});
        }
        jdbcTemplate.batchUpdate("""
                UPDATE OOS_PC_RPT_DTL_DATA SET DATA_JSON = ?, VALUE_STATE_JSON = ?, LINEAGE_JSON = ?,
                ROW_REV = ROW_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE DTL_DATA_GID = ?
                """, batch, 500, (ps, args) -> {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
        });
        return changed;
    }

    public int copyAll(long oldRelGid, long newRelGid) {
        var now = Timestamp.from(Instant.now());
        String user = UserContext.require().getUsername();
        List<Map<String, Object>> dtlRows = jdbcTemplate.queryForList(
                "SELECT BLOCK_KEY, RECORD_KEY, PERIOD_KEY, SORT_NO, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON " +
                "FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ?", oldRelGid);
        for (Map<String, Object> r : dtlRows) {
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_DTL_DATA (DTL_DATA_GID, REL_UNIT_GID, BLOCK_KEY, RECORD_KEY, PERIOD_KEY, SORT_NO, " +
                    "DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?)",
                    idGenerator.nextId(), newRelGid, r.get("BLOCK_KEY"), r.get("RECORD_KEY"), r.get("PERIOD_KEY"),
                    r.get("SORT_NO"), r.get("DATA_JSON"), r.get("VALUE_STATE_JSON"), r.get("LINEAGE_JSON"),
                    now, user, now, user
            );
        }
        return dtlRows.size();
    }

    public int removeBlock(long id, String key) {
        return jdbcTemplate.update("DELETE FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ?", id, key);
    }
}
