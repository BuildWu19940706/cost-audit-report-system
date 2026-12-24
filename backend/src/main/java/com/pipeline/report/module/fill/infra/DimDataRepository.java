package com.pipeline.report.module.fill.infra;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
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
public class DimDataRepository {
    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final AuditLogService auditLogService;

    public boolean hasData(Long relUnitGid) {
        // 提报期间持有实例锁，找到首个非空业务值即可结束。实填的 0 也属于有数。
        Boolean hasDimensionValue = jdbcTemplate.query(
                "SELECT DATA_JSON FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ?", rs -> {
                    while (rs.next()) {
                        for (Object value : JsonCodec.parseMap(rs.getString(1)).values()) {
                            if (value != null && !value.toString().isBlank()) return true;
                        }
                    }
                    return false;
                }, relUnitGid);
        return Boolean.TRUE.equals(hasDimensionValue);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> load(Long relUnitGid, Map<String, Object> block, String periodKey, int page, int pageSize) {
        String bk = String.valueOf(block.get("blockKey"));
        List<Map<String, Object>> items = (List<Map<String, Object>>) block.getOrDefault("items", List.of());
        List<Map<String, Object>> savedRows = jdbcTemplate.queryForList(
                "SELECT ITEM_KEY, RECORD_KEY, DIM_KEY, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV " +
                "FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                relUnitGid, bk, periodKey);
        Map<String, Map<String, Object>> byItem = new HashMap<>();
        for (Map<String, Object> sr : savedRows) {
            byItem.put(String.valueOf(sr.get("ITEM_KEY")), sr);
        }
        List<Map<String, Object>> fields = (List<Map<String, Object>>) block.getOrDefault("fields", List.of());
        Map<String, String> fieldCodeByKey = new HashMap<>();
        for (Map<String, Object> f : fields) {
            if (f.get("fieldKey") != null && f.get("fieldCode") != null) {
                fieldCodeByKey.put(String.valueOf(f.get("fieldKey")), String.valueOf(f.get("fieldCode")));
            }
        }
        List<Map<String, Object>> merged = new ArrayList<>();
        for (Map<String, Object> it : items) {
            String ik = String.valueOf(it.get("itemKey"));
            Map<String, Object> sr = byItem.get(ik);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("itemKey", ik);
            row.put("itemCode", it.get("itemCode"));
            row.put("itemName", it.get("itemName"));
            row.put("cellConfig", it.get("cellConfig"));
            row.put("recordKey", sr != null ? sr.get("RECORD_KEY") : ("DIM_" + ik + "_" + periodKey + "_DEFAULT"));
            row.put("rowRev", sr != null ? sr.get("ROW_REV") : 0);
            // 显式区分"已落库行"与"模板合成行"，供取数清理动作与保存兜底判定（CR-006 4.15）
            row.put("saved", sr != null);
            Map<String, Object> values = sr != null ? new LinkedHashMap<>(JsonCodec.parseMap(sr.get("DATA_JSON"))) : new LinkedHashMap<>();
            // 若未填值且单元格配置存在非空默认值（如表 4-16 105 行预置文字），回填默认展示值
            if (it.get("cellConfig") instanceof Map<?, ?> ccMap) {
                for (Map.Entry<?, ?> entry : ccMap.entrySet()) {
                    if (entry.getValue() instanceof Map<?, ?> cfg && cfg.get("defaultValue") != null
                            && !cfg.get("defaultValue").toString().isBlank()) {
                        String rawKey = String.valueOf(entry.getKey());
                        String fc = fieldCodeByKey.getOrDefault(rawKey, rawKey);
                        if (!values.containsKey(fc) || values.get(fc) == null) {
                            values.put(fc, cfg.get("defaultValue"));
                        }
                    }
                }
            }
            row.put("values", values);
            row.put("valueStates", sr != null ? JsonCodec.parseMap(sr.get("VALUE_STATE_JSON")) : new LinkedHashMap<>());
            row.put("lineage", sr != null ? JsonCodec.parseMap(sr.get("LINEAGE_JSON")) : new LinkedHashMap<>());
            merged.add(row);
        }
        return Map.of("rows", merged, "total", merged.size(), "pageNum", 1, "page", 1, "pageSize", merged.size());
    }

    // @feature fill-workspace @rule AT09
    @SuppressWarnings("unchecked")
    public int[] save(InstanceSnapshot ctx, Map<String, Object> block, String periodKey,
                      List<Map<String, Object>> rows, String user, Timestamp now,
                      Map<String, Map<String, Object>> fieldByCode, Set<String> formulaTargets, boolean manualSave) {
        String blockKey = String.valueOf(block.get("blockKey"));
        long relUnitGid = ctx.relUnitGid();
        int upsertedCount = 0;
        var itemsByKey = itemsByKey(block);
        Map<String, Set<String>> changedFieldsByItem = new LinkedHashMap<>();
        Set<String> explicitlyOverriddenCells = new HashSet<>();
        for (Map<String, Object> r : rows) {
            String itemKey = String.valueOf(r.get("itemKey"));
            if (!itemsByKey.isEmpty() && !itemsByKey.containsKey(itemKey)) {
                // 表4-3 / 表4-16 等预置表或维度表：普通填报不能新增模板外项目（F03 / Q19）
                throw new BizException("CAPACITY_EXCEEDED", "项目 [" + itemKey + "] 不在当前模板预置项目中，如容量不足请联系管理员发布新版扩容");
            }
            String dimKey = r.get("dimKey") != null ? r.get("dimKey").toString() : "DEFAULT";
            Map<String, Object> itemDef = itemsByKey.get(itemKey);
            Map<String, Object> incomingValues = normalizeRowValues(fieldByCode, itemDef, (Map<String, Object>) r.getOrDefault("values", Map.of()));
            Map<String, Object> incomingStates = new LinkedHashMap<>((Map<String, Object>) r.getOrDefault("valueStates", Map.of()));
            incomingStates.forEach((k, v) -> {
                if ("MANUAL_OVERRIDE".equals(v)) {
                    explicitlyOverriddenCells.add(itemKey + ":" + k);
                }
            });

            List<Map<String, Object>> existed = jdbcTemplate.queryForList(
                    "SELECT DIM_DATA_GID, RECORD_KEY, DATA_JSON, VALUE_STATE_JSON, ROW_REV FROM OOS_PC_RPT_DIM_DATA " +
                    "WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND ITEM_KEY = ? AND PERIOD_KEY = ? AND DIM_KEY = ?",
                    relUnitGid, blockKey, itemKey, periodKey, dimKey);
            Map<String, Object> oldDataForGuard = existed.isEmpty() ? Map.of() : JsonCodec.parseMap(existed.get(0).get("DATA_JSON"));
            Map<String, Object> oldStatesForGuard = existed.isEmpty() ? Map.of() : JsonCodec.parseMap(existed.get(0).get("VALUE_STATE_JSON"));

            // 检查公式人工覆盖权限（C11）：仅当本次确实新产生或改写人工覆盖值时才校验菜单权限，
            // 原样回传历史 MANUAL_OVERRIDE 的回显状态不应要求普通填报人具备 OVERRIDE_FORMULA。
            incomingStates = protect(fieldByCode, itemDef, itemKey, oldDataForGuard, oldStatesForGuard, incomingValues, incomingStates, formulaTargets, manualSave,
                    UserContext.require().hasMenu("OVERRIDE_FORMULA"));

            int revision = existed.isEmpty() ? 0 : ((Number) existed.get(0).get("ROW_REV")).intValue();
            var change = plan(revision, oldDataForGuard, oldStatesForGuard, incomingValues, incomingStates,
                    manualSave, Boolean.TRUE.equals(r.get("forceState")));
            if (change.operation() == Operation.UNCHANGED) continue;
            if (change.operation() == Operation.INSERT) {
                var cleanInsertData = change.values();
                var insertStates = change.states();
                String recKey = "DIM_" + itemKey + "_" + periodKey + "_" + dimKey;
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_DIM_DATA (DIM_DATA_GID, REL_UNIT_GID, BLOCK_KEY, RECORD_KEY, ITEM_KEY, PERIOD_KEY, " +
                        "DIM_KEY, DIMENSION_JSON, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, '{}', ?, ?, '{}', 1, ?, ?, ?, ?)",
                        idGenerator.nextId(), relUnitGid, blockKey, recKey, itemKey, periodKey, dimKey,
                        JsonCodec.toJson(cleanInsertData), JsonCodec.toJson(insertStates), now, user, now, user);
                changedFieldsByItem.computeIfAbsent(itemKey, k -> new LinkedHashSet<>()).addAll(cleanInsertData.keySet());
                upsertedCount++;
                auditLogService.record(ctx.taskGid(), relUnitGid, null, "DIM_SAVE", recKey, blockKey, null, null, cleanInsertData, "维度填报新增", periodKey);
            } else {
                Map<String, Object> ex = existed.get(0);
                var oldData = oldDataForGuard;
                var mergedData = change.values();
                var mergedStates = change.states();
                Set<String> changedFields = new LinkedHashSet<>();
                for (Map.Entry<String, Object> e : incomingValues.entrySet()) {
                    if (!isValueEquivalent(oldData.get(e.getKey()), e.getValue())) {
                        changedFields.add(e.getKey());
                    }
                }
                if (!changedFields.isEmpty()) {
                    changedFieldsByItem.computeIfAbsent(itemKey, k -> new LinkedHashSet<>()).addAll(changedFields);
                    invalidateStaleManualOverrides(block, fieldByCode, itemKey, changedFields, incomingStates, mergedStates);
                }
                Object expRowRevObj = r.get("expectedRowRev");
                int updated;
                if (expRowRevObj != null) {
                    int expRowRev = Integer.parseInt(expRowRevObj.toString());
                    updated = jdbcTemplate.update(
                            "UPDATE OOS_PC_RPT_DIM_DATA SET DATA_JSON = ?, VALUE_STATE_JSON = ?, ROW_REV = ROW_REV + 1, " +
                            "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE DIM_DATA_GID = ? AND ROW_REV = ?",
                            JsonCodec.toJson(mergedData), JsonCodec.toJson(mergedStates), now, user,
                            ((Number) ex.get("DIM_DATA_GID")).longValue(), expRowRev);
                } else {
                    updated = jdbcTemplate.update(
                            "UPDATE OOS_PC_RPT_DIM_DATA SET DATA_JSON = ?, VALUE_STATE_JSON = ?, ROW_REV = ROW_REV + 1, " +
                            "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE DIM_DATA_GID = ?",
                            JsonCodec.toJson(mergedData), JsonCodec.toJson(mergedStates), now, user,
                            ((Number) ex.get("DIM_DATA_GID")).longValue());
                }
                if (updated == 0) {
                    throw new BizException("REV_CONFLICT", "行 [" + itemKey + "] 已被其他用户并发修改，请刷新后重试", null, true);
                }
                upsertedCount++;
                auditLogService.record(ctx.taskGid(), relUnitGid, null, "DIM_SAVE",
                        String.valueOf(ex.get("RECORD_KEY")), blockKey, null, oldData, mergedData, "维度填报修改", periodKey);
            }
        }
        if (!changedFieldsByItem.isEmpty()) {
            invalidateCrossRowManualOverrides(relUnitGid, block, periodKey, fieldByCode,
                    changedFieldsByItem, explicitlyOverriddenCells, now, user);
        }
        return new int[]{upsertedCount, 0};
    }

    /**
     * 处理同块内跨行汇总/跨行引用公式的 {@code MANUAL_OVERRIDE} 失效联动（AT09 核心场景：修改明细项后清除合计行的人工覆盖）。
     */
    // @feature fill-workspace @rule AT09
    @SuppressWarnings("unchecked")
    private void invalidateCrossRowManualOverrides(Long relUnitGid,
                                                   Map<String, Object> block,
                                                   String periodKey,
                                                   Map<String, Map<String, Object>> fieldByCode,
                                                   Map<String, Set<String>> changedFieldsByItem,
                                                   Set<String> explicitlyOverriddenCells,
                                                   Timestamp now,
                                                   String user) {
        String currentBlockKey = String.valueOf(block.getOrDefault("blockKey", ""));
        var fieldsToInvalidateByItem = crossRowInvalidations(block, fieldByCode, changedFieldsByItem, explicitlyOverriddenCells);
        if (fieldsToInvalidateByItem.isEmpty()) return;

        for (Map.Entry<String, Set<String>> entry : fieldsToInvalidateByItem.entrySet()) {
            String tgtItem = entry.getKey();
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT DIM_DATA_GID, VALUE_STATE_JSON FROM OOS_PC_RPT_DIM_DATA " +
                    "WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND ITEM_KEY = ? AND PERIOD_KEY = ?",
                    relUnitGid, currentBlockKey, tgtItem, periodKey);
            for (Map<String, Object> row : rows) {
                Map<String, Object> states = new LinkedHashMap<>(JsonCodec.parseMap(row.get("VALUE_STATE_JSON")));
                boolean modified = false;
                for (String fc : entry.getValue()) {
                    if ("MANUAL_OVERRIDE".equals(states.get(fc))) {
                        states.remove(fc);
                        modified = true;
                    }
                }
                if (modified) {
                    jdbcTemplate.update(
                            "UPDATE OOS_PC_RPT_DIM_DATA SET VALUE_STATE_JSON = ?, ROW_REV = ROW_REV + 1, " +
                            "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE DIM_DATA_GID = ?",
                            JsonCodec.toJson(states), now, user, ((Number) row.get("DIM_DATA_GID")).longValue());
                }
            }
        }
    }

    // @feature fill-workspace @rule AT09
    public List<String> copy(long source, long target, String key) {
        var rows = jdbcTemplate.queryForList("""
                SELECT RECORD_KEY, PERIOD_KEY, ITEM_KEY, DIM_KEY, DIMENSION_JSON, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON
                FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? ORDER BY PERIOD_KEY, RECORD_KEY
                """, source, key);
        var now = Timestamp.from(Instant.now());
        String actor = UserContext.require().getUsername();
        jdbcTemplate.batchUpdate("""
                INSERT INTO OOS_PC_RPT_DIM_DATA (DIM_DATA_GID, REL_UNIT_GID, BLOCK_KEY, RECORD_KEY, PERIOD_KEY,
                    ITEM_KEY, DIM_KEY, DIMENSION_JSON, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?)
                """, rows, 500, (ps, row) -> {
            int index = 1;
            ps.setLong(index++, idGenerator.nextId());
            ps.setLong(index++, target);
            ps.setString(index++, key);
            for (String column : List.of("RECORD_KEY", "PERIOD_KEY", "ITEM_KEY", "DIM_KEY", "DIMENSION_JSON",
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
                SELECT DIM_DATA_GID, RECORD_KEY, PERIOD_KEY, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON
                FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? ORDER BY PERIOD_KEY, RECORD_KEY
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
                    now, actor, row.get("DIM_DATA_GID")});
        }
        jdbcTemplate.batchUpdate("""
                UPDATE OOS_PC_RPT_DIM_DATA SET DATA_JSON = ?, VALUE_STATE_JSON = ?, LINEAGE_JSON = ?,
                ROW_REV = ROW_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE DIM_DATA_GID = ?
                """, batch, 500, (ps, args) -> {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
        });
        return changed;
    }

    public int copyAll(long oldRelGid, long newRelGid) {
        var now = Timestamp.from(Instant.now());
        String user = UserContext.require().getUsername();
        List<Map<String, Object>> dimRows = jdbcTemplate.queryForList(
                "SELECT BLOCK_KEY, RECORD_KEY, ITEM_KEY, PERIOD_KEY, DIM_KEY, DIMENSION_JSON, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON " +
                "FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ?", oldRelGid);
        for (Map<String, Object> r : dimRows) {
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_DIM_DATA (DIM_DATA_GID, REL_UNIT_GID, BLOCK_KEY, RECORD_KEY, ITEM_KEY, PERIOD_KEY, " +
                    "DIM_KEY, DIMENSION_JSON, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?)",
                    idGenerator.nextId(), newRelGid, r.get("BLOCK_KEY"), r.get("RECORD_KEY"), r.get("ITEM_KEY"),
                    r.get("PERIOD_KEY"), r.get("DIM_KEY"), r.get("DIMENSION_JSON"), r.get("DATA_JSON"),
                    r.get("VALUE_STATE_JSON"), r.get("LINEAGE_JSON"), now, user, now, user
            );
        }
        return dimRows.size();
    }

    public int removeBlock(long id, String key) {
        return jdbcTemplate.update("DELETE FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ?", id, key);
    }
}
