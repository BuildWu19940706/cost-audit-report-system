package com.pipeline.report.module.fill.infra;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import com.pipeline.report.shared.value.DecimalUtils;
import com.pipeline.report.shared.jdbc.BatchQuery;
import com.pipeline.report.shared.jdbc.JsonCodec;

import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.module.fill.domain.BlockMigration;
import com.pipeline.report.module.template.facade.TemplateFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

import static com.pipeline.report.module.fill.domain.CellConstraintValidator.*;
import static com.pipeline.report.module.fill.domain.RowChangePlanner.*;

// @feature fill-workspace @rule AT09
@RequiredArgsConstructor
@Repository
public class EntityDataRepository {
    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final AuditLogService auditLogService;
    private final TemplateFacade templateService;

    private static final java.util.regex.Pattern ENTITY_TABLE_RE = java.util.regex.Pattern.compile("^OOS_PC_[A-Z0-9_]+$");

    // @feature fill-workspace @rule AT89
    public void requireColumns(String table, Collection<String> columns) {
        var catalog = catalog(table);
        var allowed = new HashSet<String>();
        for (var column : catalog.columns()) {
            String code = Objects.toString(column.get("code"), "").toUpperCase(Locale.ROOT);
            if (code.matches("[A-Z][A-Z0-9_]*")) allowed.add(code);
        }
        for (String column : columns) {
            if (!allowed.contains(column)) {
                throw new BizException("SCHEMA_MISMATCH", "实体表 [" + table + "] 未登记业务列 [" + column + "]");
            }
        }
    }

    private com.pipeline.report.module.template.facade.EntityCatalogMeta catalog(String table) {
        if (table == null || !ENTITY_TABLE_RE.matcher(table).matches()) {
            throw new BizException("CONTEXT_MISMATCH", "实体目录表名不合法: " + table);
        }
        return templateService.findEntityCatalogByTable(table)
                .filter(meta -> table.equalsIgnoreCase(meta.table()))
                .orElseThrow(() -> new BizException("CONTEXT_MISMATCH", "未登记实体目录: " + table));
    }

    // @feature fill-workspace @rule AT89
    /**
     * CR-016：实体块 → 物理表改为读目录 IMPLEMENTATION_REF。
     * <p>校验表名格式、information_schema 存在性与 IS_ENABLED=1；目录行缺失时保留 8001~8003
     * 与 businessType 兜底以兼容历史块。目录被禁用时直接报错，不再静默回退。
     */
    public String resolveEntityTable(Map<String, Object> block) {
        return resolveEntityTable(block, false);
    }

    public String resolveEntityTable(Map<String, Object> block, boolean allowDisabled) {
        Object resGidObj = block.get("resourceGid");
        if (resGidObj != null && !resGidObj.toString().isBlank()) {
            long gid = Long.parseLong(resGidObj.toString().trim());
            Map<String, Object> catalog = templateService.findEntityCatalogByGid(gid).map(meta -> meta.toLegacyMap()).orElse(null);
            if (catalog != null) {
                if (!allowDisabled && !Boolean.TRUE.equals(catalog.get("enabled"))) {
                    throw new BizException("ENTITY_CATALOG_DISABLED",
                            "实体目录 [" + gid + "] 已禁用（IS_ENABLED=0），该数据块不可填报、保存或发布");
                }
                return requireEntityTable(String.valueOf(catalog.get("table")), allowDisabled);
            }
            String legacy = legacyEntityTableByGid(gid);
            if (legacy != null) return requireEntityTable(legacy, allowDisabled);
        }
        String bt = String.valueOf(block.getOrDefault("businessType", ""));
        String legacy = legacyEntityTableByBusinessType(bt);
        if (legacy != null) return requireEntityTable(legacy, allowDisabled);
        throw new BizException("CONTEXT_MISMATCH", "无法识别实体数据块对应的物理表，请检查 resourceGid/businessType 配置: " + bt);
    }

    /** 表名格式 + information_schema 存在性校验，拒绝任何非目录登记的物理表。 */
    private String requireEntityTable(String table, boolean allowDisabled) {
        String normalized = table == null ? "" : table.trim().toUpperCase(Locale.ROOT);
        if (!ENTITY_TABLE_RE.matcher(normalized).matches()) {
            throw new BizException("CONTEXT_MISMATCH", "实体目录表名不合法: " + table);
        }
        if (!allowDisabled && !catalog(normalized).enabled()) {
            throw new BizException("ENTITY_CATALOG_DISABLED", "实体目录已禁用: " + normalized);
        }
        Integer exists = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM INFORMATION_SCHEMA.COLUMNS WHERE LOWER(TABLE_NAME) = LOWER(?)",
                Integer.class, normalized);
        if (exists == null || exists == 0) {
            throw new BizException("CONTEXT_MISMATCH", "实体物理表不存在: " + normalized);
        }
        return normalized;
    }

    private static String legacyEntityTableByGid(long gid) {
        if (gid == 8001L) return "OOS_PC_ACCOUNT_ENTITY_REL";
        if (gid == 8002L) return "OOS_PC_SPEC_ASSET_CARD";
        if (gid == 8003L) return "OOS_PC_AUDIT_SPEC_CERTS";
        return null;
    }

    private static String legacyEntityTableByBusinessType(String businessType) {
        String bt = businessType == null ? "" : businessType.trim();
        if ("ACCOUNT_ENTITY".equalsIgnoreCase(bt)) return "OOS_PC_ACCOUNT_ENTITY_REL";
        if ("SPECIAL_ASSET".equalsIgnoreCase(bt)) return "OOS_PC_SPEC_ASSET_CARD";
        if ("SPECIAL_VOUCHER".equalsIgnoreCase(bt)) return "OOS_PC_AUDIT_SPEC_CERTS";
        return null;
    }

    // @feature fill-workspace @rule AT89
    /** CR-016：实体主键从目录 CONTRACT_JSON.pk 读取，未登记则报明确错误。 */
    public String resolveEntityPk(String table) {
        String pk = catalog(table).pk();
        if (pk == null || !pk.matches("[a-zA-Z][a-zA-Z0-9_]*")) {
            throw new BizException("CONTEXT_MISMATCH", "实体目录缺少合法主键: " + table);
        }
        return pk.toUpperCase(Locale.ROOT);
    }
    public boolean hasData(Long relUnitGid) {
        for (var meta : templateService.listEntityDataCatalogs()) {
            String table = meta.table();
            catalog(table);
            if (!jdbcTemplate.queryForList("SELECT 1 FROM " + table + " WHERE REL_UNIT_GID = ? LIMIT 1",
                    Integer.class, relUnitGid).isEmpty()) return true;
        }
        return false;
    }

    public Map<String, Integer> lockRevisions(Long relUnitGid, Map<String, Object> block, String periodKey, Set<String> requestedKeys) {
        String table = resolveEntityTable(block);
        Map<String, Integer> existing = new HashMap<>();
        BatchQuery.forEach(new NamedParameterJdbcTemplate(jdbcTemplate), "SELECT RECORD_KEY, ROW_REV FROM " + table +
                        " WHERE REL_UNIT_GID = :rel AND BLOCK_KEY = :block AND PERIOD_KEY = :period" +
                        " AND RECORD_KEY IN (:ids) ORDER BY RECORD_KEY FOR UPDATE",
                requestedKeys, Map.of("rel", relUnitGid, "block", block.get("blockKey"), "period", periodKey),
                rs -> existing.put(rs.getString("RECORD_KEY"), rs.getInt("ROW_REV")));
        return existing;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> loadEntityRows(Long relUnitGid, Map<String, Object> block, String periodKey, int page, int pageSize) {
        String bk = String.valueOf(block.get("blockKey"));
        String table = resolveEntityTable(block);
        long offset = Math.max(0L, (long) (Math.max(1, page) - 1) * Math.max(1, pageSize));
        Integer total = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                Integer.class, relUnitGid, bk, periodKey);
        List<Map<String, Object>> raw = normalizeUpperKeys(jdbcTemplate.queryForList(
                "SELECT * FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ? ORDER BY CRE_TIME ASC, RECORD_KEY ASC LIMIT ? OFFSET ?",
                relUnitGid, bk, periodKey, pageSize, offset));
        List<Map<String, Object>> fields = (List<Map<String, Object>>) block.get("fields");
        requireColumns(table, fields.stream().map(EntityDataRepository::entityColumn).toList());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> r : raw) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (Map<String, Object> f : fields) {
                String code = String.valueOf(f.get("fieldCode"));
                String col = entityColumn(f);
                if (r.containsKey(col)) {
                    values.put(code, r.get(col));
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("recordKey", r.get("RECORD_KEY"));
            m.put("periodKey", r.get("PERIOD_KEY"));
            m.put("rowRev", r.get("ROW_REV"));
            m.put("saved", true);
            m.put("values", values);
            m.put("valueStates", JsonCodec.parseMap(r.get("VALUE_STATE_JSON")));
            m.put("lineage", JsonCodec.parseMap(r.get("LINEAGE_JSON")));
            rows.add(m);
        }
        return Map.of("rows", rows, "total", total == null ? 0 : total, "pageNum", page, "page", page, "pageSize", pageSize);
    }

    /** 实体字段物理列名：优先非空白 storagePath，缺省回退 fieldCode。 */
    private static String entityColumn(Map<String, Object> field) {
        Object sp = field.get("storagePath");
        String col = (sp != null && !sp.toString().isBlank())
                ? sp.toString()
                : String.valueOf(field.get("fieldCode"));
        return col.trim().toUpperCase(Locale.ROOT);
    }

    /** 将 SELECT * 结果集的每行列名统一归一化为 Locale.ROOT 大写，兼容 openGauss/PG 小写列名返回。 */
    private static List<Map<String, Object>> normalizeUpperKeys(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) return List.of();
        List<Map<String, Object>> normalized = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : r.entrySet()) {
                if (entry.getKey() != null) {
                    copy.put(entry.getKey().toUpperCase(Locale.ROOT), entry.getValue());
                }
            }
            normalized.add(copy);
        }
        return normalized;
    }

    /** 按列名忽略大小写读取行值（H2 与大写化的 openGauss 列标签差异）。 */
    private static Object readColumnIgnoreCase(Map<String, Object> row, String column) {
        if (row == null) return null;
        if (row.containsKey(column)) return row.get(column);
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(column)) return e.getValue();
        }
        return null;
    }

    public int[] saveEntityRows(InstanceSnapshot ctx, Map<String, Object> block, List<Map<String, Object>> fields,
                                 String periodKey, List<Map<String, Object>> rows, List<String> deleteRecordKeys,
                                 String user, Timestamp now, Map<String, Map<String, Object>> fieldByCode,
                                 Set<String> formulaTargets, boolean manualSave) {
        String bk = String.valueOf(block.get("blockKey"));
        String table = resolveEntityTable(block);
        String pkCol = resolveEntityPk(table);
        requireColumns(table, fields.stream().map(EntityDataRepository::entityColumn).toList());
        int upserted = 0;
        int deleted = 0;

        for (String delKey : deleteRecordKeys) {
            int del = jdbcTemplate.update(
                    "DELETE FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ? AND RECORD_KEY = ?",
                    ctx.relUnitGid(), bk, periodKey, delKey);
            if (del > 0) {
                deleted += del;
                auditLogService.record(ctx.taskGid(), ctx.relUnitGid(), null, "ENTITY_DELETE", delKey, bk, null,
                        Map.of("table", table, "recordKey", delKey), null, "删除实体明细行", periodKey);
            }
        }

        // 获取实体表实际物理列集合与列类型（必须使用 ResultSetExtractor，否则 WHERE 1=0 返回 0 行时 RowCallbackHandler 不会执行）
        Map<String, String> physicalColTypes = jdbcTemplate.query("SELECT * FROM " + table + " WHERE 1=0", rs -> {
            Map<String, String> cols = new LinkedHashMap<>();
            int cc = rs.getMetaData().getColumnCount();
            for (int i = 1; i <= cc; i++) {
                cols.put(rs.getMetaData().getColumnName(i).toUpperCase(), rs.getMetaData().getColumnTypeName(i).toUpperCase());
            }
            return cols;
        });
        if (physicalColTypes == null) {
            physicalColTypes = Map.of();
        }
        Set<String> physicalCols = physicalColTypes.keySet();
        Set<String> sysCols = Set.of("REL_UNIT_GID", "TASK_GID", "TASK_ID", "DATA_VERSION_GID", "RECORD_KEY", "BLOCK_KEY", "PERIOD_KEY",
                "ROW_REV", "VALUE_STATE_JSON", "LINEAGE_JSON", "CRE_TIME", "FOUNDER", "LAST_UP_TIME", "LS_MODIFIER", pkCol);

        for (Map<String, Object> r : rows) {
            String recKey = r.get("recordKey") != null && !r.get("recordKey").toString().isBlank()
                    ? r.get("recordKey").toString() : ("ENT_" + UUID.randomUUID().toString().substring(0, 12));
            Map<String, Object> rawValues = (Map<String, Object>) r.getOrDefault("values", Map.of());
            Map<String, Object> values = normalizeRowValues(fieldByCode, null, rawValues);
            Map<String, Object> incomingStates = new LinkedHashMap<>((Map<String, Object>) r.getOrDefault("valueStates", Map.of()));
            boolean forceState = Boolean.TRUE.equals(r.get("forceState"));

            Map<String, Object> colVals = new LinkedHashMap<>();
            for (Map<String, Object> f : fields) {
                String code = String.valueOf(f.get("fieldCode"));
                if (!values.containsKey(code)) continue;
                String phys = entityColumn(f);
                if (sysCols.contains(phys)) continue;
                if (!physicalCols.contains(phys)) {
                    throw new BizException("SCHEMA_MISMATCH",
                            "实体表 [" + table + "] 不存在物理列 [" + phys + "]（字段 " + code + "），已阻止静默丢数，请核对实体目录映射");
                }
                colVals.put(phys, convertEntityColumnValue(f, values.get(code), physicalColTypes.get(phys)));
            }

            List<Map<String, Object>> existed = jdbcTemplate.queryForList(
                    "SELECT * FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ? AND RECORD_KEY = ?",
                    ctx.relUnitGid(), bk, periodKey, recKey);
            Map<String, Object> oldData = new LinkedHashMap<>();
            Map<String, Object> oldStates;
            if (!existed.isEmpty()) {
                Map<String, Object> exRow = existed.get(0);
                for (Map<String, Object> f : fields) {
                    String code = String.valueOf(f.get("fieldCode"));
                    String phys = entityColumn(f);
                    Object rawOld = readColumnIgnoreCase(exRow, phys);
                    if ("BOOLEAN".equals(cellDataType(f, null)) && rawOld != null) {
                        Boolean parsedOld = tryParseBooleanFlag(rawOld);
                        oldData.put(code, parsedOld != null ? parsedOld : rawOld);
                    } else {
                        oldData.put(code, rawOld);
                    }
                }
                Object oldStatesRaw = readColumnIgnoreCase(exRow, "VALUE_STATE_JSON");
                oldStates = oldStatesRaw == null ? Map.of() : JsonCodec.parseMap(oldStatesRaw);
            } else {
                oldStates = Map.of();
            }
            if (manualSave) {
                // 实体块单元格写保护仅在人工保存生效；取数/计算/汇总/回导不受影响（CR-006 4.5）
                incomingStates = protect(fieldByCode, null, null, oldData, oldStates,
                        values, incomingStates, formulaTargets, true, UserContext.require().hasMenu("OVERRIDE_FORMULA"));
            }
            if (existed.isEmpty()) {
                if (!hasIncomingDataValues(List.of(Map.of("values", values)))) {
                    throw new BizException("VALIDATION_ERROR", "明细块新增行至少须填写一个业务字段，禁止插入纯空明细行");
                }
                Map<String, Object> rowStates = mergeValueStates(null, null, values, incomingStates, manualSave, forceState);
                Map<String, Object> ins = new LinkedHashMap<>();
                ins.put(pkCol, idGenerator.nextId());
                if (physicalCols.contains("TASK_GID")) ins.put("TASK_GID", ctx.taskGid());
                if (physicalCols.contains("TASK_ID")) ins.put("TASK_ID", ctx.taskGid());
                if (physicalCols.contains("DATA_VERSION_GID")) ins.put("DATA_VERSION_GID", ctx.dataVersionGid());
                ins.put("REL_UNIT_GID", ctx.relUnitGid());
                ins.put("BLOCK_KEY", bk);
                ins.put("RECORD_KEY", recKey);
                ins.put("PERIOD_KEY", periodKey);
                ins.put("ROW_REV", 1);
                ins.put("VALUE_STATE_JSON", JsonCodec.toJson(rowStates));
                ins.put("LINEAGE_JSON", "{}");
                if (physicalCols.contains("CRE_TIME")) ins.put("CRE_TIME", now);
                if (physicalCols.contains("FOUNDER")) ins.put("FOUNDER", user);
                if (physicalCols.contains("LAST_UP_TIME")) ins.put("LAST_UP_TIME", now);
                if (physicalCols.contains("LS_MODIFIER")) ins.put("LS_MODIFIER", user);
                ins.putAll(colVals);

                List<String> cols = new ArrayList<>(ins.keySet());
                String colSql = String.join(", ", cols);
                String phSql = String.join(", ", Collections.nCopies(cols.size(), "?"));
                jdbcTemplate.update("INSERT INTO " + table + " (" + colSql + ") VALUES (" + phSql + ")",
                        cols.stream().map(ins::get).toArray());
                upserted++;
                auditLogService.record(ctx.taskGid(), ctx.relUnitGid(), null, "ENTITY_SAVE", recKey, bk, null,
                        null, colVals, "实体明细新增", periodKey);
            } else {
                Map<String, Object> curRow = existed.get(0);
                Map<String, Object> oldSubset = new LinkedHashMap<>();
                boolean rowDiff = false;
                for (Map.Entry<String, Object> e : colVals.entrySet()) {
                    Object ov = readColumnIgnoreCase(curRow, e.getKey());
                    oldSubset.put(e.getKey(), ov);
                    if (!entityValuesEqual(ov, e.getValue())) {
                        rowDiff = true;
                    }
                }
                Map<String, Object> mergedStates = mergeValueStates(oldData, oldStates, values, incomingStates, manualSave, forceState);
                String mergedStatesJson = JsonCodec.toJson(mergedStates);
                boolean statesDiff = !JsonCodec.toJson(oldStates).equals(mergedStatesJson);
                if (!rowDiff && !statesDiff) continue;

                List<String> sets = new ArrayList<>();
                List<Object> params = new ArrayList<>();
                for (Map.Entry<String, Object> e : colVals.entrySet()) {
                    sets.add(e.getKey() + " = ?");
                    params.add(e.getValue());
                }
                if (physicalCols.contains("VALUE_STATE_JSON")) {
                    sets.add("VALUE_STATE_JSON = ?");
                    params.add(mergedStatesJson);
                }
                sets.add("ROW_REV = ROW_REV + 1");
                if (physicalCols.contains("LAST_UP_TIME")) {
                    sets.add("LAST_UP_TIME = ?");
                    params.add(now);
                }
                if (physicalCols.contains("LS_MODIFIER")) {
                    sets.add("LS_MODIFIER = ?");
                    params.add(user);
                }
                params.add(((Number) readColumnIgnoreCase(curRow, pkCol)).longValue());
                String whereClause = " WHERE " + pkCol + " = ?";
                if (r.get("expectedRowRev") != null) {
                    whereClause += " AND ROW_REV = ?";
                    params.add(Integer.parseInt(r.get("expectedRowRev").toString()));
                }
                int updated = jdbcTemplate.update("UPDATE " + table + " SET " + String.join(", ", sets) + whereClause, params.toArray());
                if (updated == 0) {
                    throw new BizException("REV_CONFLICT", "实体明细行 [" + recKey + "] 已被其他用户并发修改，请刷新后重试", null, true);
                }
                upserted++;
                auditLogService.record(ctx.taskGid(), ctx.relUnitGid(), null, "ENTITY_SAVE", recKey, bk, null,
                        oldSubset, colVals, "实体明细修改", periodKey);
            }
        }
        return new int[]{upserted, deleted};
    }

    private boolean entityValuesEqual(Object a, Object b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        if (a instanceof Number && b instanceof Number) {
            java.math.BigDecimal da = DecimalUtils.parse(a);
            java.math.BigDecimal db = DecimalUtils.parse(b);
            return da != null && db != null && da.compareTo(db) == 0;
        }
        return String.valueOf(a).equals(String.valueOf(b));
    }
    private Object convertEntityColumnValue(Map<String, Object> field, Object raw, String columnTypeName) {
        if (raw == null || raw.toString().isBlank()) return null;
        String type = String.valueOf(field.getOrDefault("dataType", "TEXT"));
        if ("NUMBER".equals(type)) return DecimalUtils.parse(raw);
        if ("BOOLEAN".equals(type)) {
            // CR-012：布尔统一按“1 是 / 0 否”落库；字符型物理列存 '1'/'0'，数值型存 1/0
            boolean yes = parseBooleanFlag(raw);
            boolean characterColumn = columnTypeName != null
                    && (columnTypeName.contains("CHAR") || columnTypeName.contains("TEXT") || columnTypeName.contains("CLOB"));
            if (characterColumn) return yes ? "1" : "0";
            return yes ? 1 : 0;
        }
        return raw.toString();
    }

    // @feature fill-workspace @rule AT89
    public List<String> copyEntityRows(long source, long target, long version, Map<String, Object> block) {
        String table = resolveEntityTable(block);
        String pk = resolveEntityPk(table);
        var rows = normalizeUpperKeys(jdbcTemplate.queryForList("SELECT * FROM " + table +
                " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? ORDER BY PERIOD_KEY, RECORD_KEY", source, block.get("blockKey")));
        if (rows.isEmpty()) return List.of();
        var columns = new ArrayList<String>();
        for (String column : List.of(pk, "TASK_GID", "TASK_ID", "DATA_VERSION_GID", "REL_UNIT_GID", "BLOCK_KEY",
                "RECORD_KEY", "PERIOD_KEY", "ROW_REV", "VALUE_STATE_JSON", "LINEAGE_JSON", "CRE_TIME", "FOUNDER",
                "LAST_UP_TIME", "LS_MODIFIER")) {
            if (rows.get(0).containsKey(column)) columns.add(column);
        }
        var business = catalog(table).columns().stream().map(c -> String.valueOf(c.get("code")).toUpperCase(Locale.ROOT))
                .filter(c -> !columns.contains(c)).distinct().toList();
        requireColumns(table, business);
        columns.addAll(business);
        String sql = "INSERT INTO " + table + " (" + String.join(", ", columns) + ") VALUES (" +
                String.join(", ", Collections.nCopies(columns.size(), "?")) + ")";
        var now = Timestamp.from(Instant.now());
        String actor = UserContext.require().getUsername();
        jdbcTemplate.batchUpdate(sql, rows, 500, (ps, row) -> {
            row.put(pk, idGenerator.nextId());
            row.put("REL_UNIT_GID", target);
            row.put("DATA_VERSION_GID", version);
            row.put("ROW_REV", 1);
            row.put("CRE_TIME", now);
            row.put("LAST_UP_TIME", now);
            row.put("FOUNDER", actor);
            row.put("LS_MODIFIER", actor);
            int index = 1;
            for (String column : columns) ps.setObject(index++, row.get(column));
        });
        return rows.stream().map(row -> row.get("PERIOD_KEY").toString()).toList();
    }

    // @feature fill-workspace @rule AT89
    public List<String> migrateEntityRows(long id, Map<String, Object> from, Map<String, Object> to, BlockMigration migration) {
        return migrateEntityRows(id, from, to, migration, null);
    }

    public List<String> migrateEntityRows(long id, Map<String, Object> from, Map<String, Object> to,
                                          BlockMigration migration, Long task) {
        String table = resolveEntityTable(from);
        if (!table.equals(resolveEntityTable(to))) throw new BizException("CONTEXT_MISMATCH", "禁止跨实体表迁移");
        String pk = resolveEntityPk(table);
        requireColumns(table, migration.columns());
        var rows = normalizeUpperKeys(jdbcTemplate.queryForList("SELECT * FROM " + table +
                " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? ORDER BY PERIOD_KEY, RECORD_KEY", id, from.get("blockKey")));
        if (rows.isEmpty()) return List.of();
        for (String column : migration.columns()) {
            if (!rows.get(0).containsKey(column)) throw new BizException("SCHEMA_MISMATCH", "不存在实体列: " + column);
        }
        var now = Timestamp.from(Instant.now());
        String actor = UserContext.require().getUsername();
        List<String> changed = new ArrayList<>();
        List<Object[]> batch = new ArrayList<>();
        var sql = new StringBuilder("UPDATE " + table + " SET ROW_REV = ROW_REV + 1, VALUE_STATE_JSON = ?, " +
                "LINEAGE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ?");
        for (String column : migration.physicalValues(rows.get(0)).keySet()) sql.append(", ").append(column).append(" = ?");
        sql.append(" WHERE ").append(pk).append(" = ?");
        for (var row : rows) {
            var values = migration.physicalValues(row);
            var states = JsonCodec.parseMapExact(row.get("VALUE_STATE_JSON"));
            var lineage = JsonCodec.parseMapExact(row.get("LINEAGE_JSON"));
            var flags = migration.remap(states, false);
            var sources = migration.remap(lineage, false);
            if (states.equals(flags) && lineage.equals(sources)
                    && values.entrySet().stream().allMatch(e -> entityValuesEqual(row.get(e.getKey()), e.getValue()))) continue;
            var args = new ArrayList<Object>(List.of(JsonCodec.toJson(flags), JsonCodec.toJson(sources), now, actor));
            args.addAll(values.values());
            args.add(row.get(pk));
            batch.add(args.toArray());
            changed.add(Objects.toString(row.get("PERIOD_KEY"), ""));
            if (task != null) {
                Map<String, Object> before = new LinkedHashMap<>();
                before.put("table", table);
                for (String col : values.keySet()) before.put(col, row.get(col));
                Map<String, Object> after = new LinkedHashMap<>();
                after.put("table", table);
                after.putAll(values);
                auditLogService.record(task, id, null, "MIGRATE_ENTITY_ROW", String.valueOf(row.get("RECORD_KEY")),
                        String.valueOf(from.get("blockKey")), null, before, after, "实体明细换版兼容迁移");
            }
        }
        int[][] counts = jdbcTemplate.batchUpdate(sql.toString(), batch, 500, (ps, args) -> {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
        });
        for (int[] group : counts) for (int count : group) {
            if (count != 1) throw new BizException("REV_CONFLICT", "实体明细迁移预期更新一行");
        }
        return changed;
    }

    // 历史目录即使停用，也必须复制已有行。表名和主键只来自已登记目录。
    public int copyAll(long source, long target, long version) {
        int rows = 0;
        for (var meta : templateService.listEntityDataCatalogs()) {
            String table = catalog(meta.table()).table();
            rows += copyEntityTable(table, resolveEntityPk(table), source, target, version,
                    UserContext.require().getUsername(), Timestamp.from(Instant.now()));
        }
        return rows;
    }

    private int copyEntityTable(String table, String pkCol, long oldRelGid, long newRelGid, long newVerGid, String user, Timestamp now) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM " + table + " WHERE REL_UNIT_GID = ?", oldRelGid);
        String normPkCol = pkCol.toUpperCase(Locale.ROOT);
        int count = 0;
        for (Map<String, Object> r : rows) {
            // openGauss/PG 返回小写列名，统一归一化为大写后再覆写系统列，防止 INSERT 出现重复列名
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : r.entrySet()) {
                copy.put(entry.getKey().toUpperCase(Locale.ROOT), entry.getValue());
            }
            copy.put(normPkCol, idGenerator.nextId());
            copy.put("REL_UNIT_GID", newRelGid);
            if (copy.containsKey("DATA_VERSION_GID")) {
                copy.put("DATA_VERSION_GID", newVerGid);
            }
            copy.put("ROW_REV", 1);
            copy.put("CRE_TIME", now);
            copy.put("FOUNDER", user);
            copy.put("LAST_UP_TIME", now);
            copy.put("LS_MODIFIER", user);

            List<String> cols = new ArrayList<>(copy.keySet());
            if (cols.stream().anyMatch(c -> !c.matches("[A-Z][A-Z0-9_]*"))) {
                throw new BizException("SCHEMA_MISMATCH", "非法实体物理列名");
            }
            String colSql = String.join(", ", cols);
            String phSql = String.join(", ", Collections.nCopies(cols.size(), "?"));
            Object[] vals = cols.stream().map(copy::get).toArray();
            jdbcTemplate.update("INSERT INTO " + table + " (" + colSql + ") VALUES (" + phSql + ")", vals);
            count++;
        }
        return count;
    }

    public int removeBlock(long id, String key, Map<String, Object> block) {
        String table = resolveEntityTable(block, true);
        return jdbcTemplate.update("DELETE FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ?", id, key);
    }

    public boolean hasMaterialData(long task, long index, String excludedPeriod) {
        List<String> tables = new ArrayList<>(List.of("OOS_PC_RPT_DIM_DATA", "OOS_PC_RPT_DTL_DATA"));
        for (var meta : templateService.listEntityDataCatalogs()) tables.add(catalog(meta.table()).table());
        for (String table : tables) {
            String query = "SELECT 1 FROM " + table + " t JOIN OOS_PC_SOURCE_IND_REL_UNIT u ON u.REL_UNIT_GID = t.REL_UNIT_GID "
                    + "WHERE u.TASK_GID = ? AND u.SOURCE_INDEX_GID = ?";
            Object[] args = excludedPeriod == null ? new Object[]{task, index} : new Object[]{task, index, excludedPeriod};
            if (excludedPeriod != null) query += " AND t.PERIOD_KEY <> ?";
            if (!jdbcTemplate.queryForList(query + " LIMIT 1", Integer.class, args).isEmpty()) return true;
        }
        return false;
    }
}
