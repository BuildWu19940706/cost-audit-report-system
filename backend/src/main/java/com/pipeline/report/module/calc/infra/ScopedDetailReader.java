package com.pipeline.report.module.calc.infra;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.module.calc.infra.CalcSnapshotLoader.ScopedInstance;
import com.pipeline.report.module.template.facade.EntityCatalogMeta;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;

import static com.pipeline.report.module.calc.domain.SourceValues.*;

/** 跨单位大明细只返回汇总快照，优先下推聚合或流式读取。 */
@Component
@RequiredArgsConstructor
class ScopedDetailReader {
    private final TemplateFacade templateService;
    private final JdbcTemplate jdbcTemplate;

    // @feature calc-validate @rule AT75
    @SuppressWarnings("unchecked")
    AggResult aggregate(CalcSnapshotLoader.Snapshot cache, List<ScopedInstance> active, Map<String, Object> blockDef,
                                               String periodKey, String fieldKey, String fieldCode,
                                               List<Map<String, Object>> fieldFilters, String mode,
                                               Map<String, Object> nullStrategy) {
        String bk = String.valueOf(blockDef.get("blockKey"));
        String storageMode = String.valueOf(blockDef.getOrDefault("storageMode", "DTL_JSON"));
        String effCode = resolveEffectiveFieldCode(blockDef, fieldKey, fieldCode);
        List<Long> relIds = active.stream().map(ScopedInstance::relGid).toList();

        // 旧版仅配置 businessType 的实体交回填报域解析，避免在计算域复制物理表映射。
        String resource = Objects.toString(blockDef.get("resourceGid"), "");
        var catalog = resource.isBlank() || !"ENTITY".equals(storageMode) ? Optional.<EntityCatalogMeta>empty()
                : templateService.findEntityCatalogByGid(Long.valueOf(resource));
        if (catalog.isPresent()) {
            String table = catalog.filter(meta -> meta.enabled() && meta.table().matches("OOS_PC_[A-Z0-9_]+"))
                    .orElseThrow(() -> new BizException("ENTITY_CATALOG_DISABLED", "实体目录不可用")).table();
            Set<String> physicalCols = jdbcTemplate.query("SELECT * FROM " + table + " WHERE 1=0", rs -> {
                Set<String> cols = new HashSet<>();
                int cc = rs.getMetaData().getColumnCount();
                for (int i = 1; i <= cc; i++) {
                    cols.add(rs.getMetaData().getColumnName(i).toUpperCase(Locale.ROOT));
                }
                return cols;
            });
            if (physicalCols == null) physicalCols = Set.of();
            Map<String, String> codeToCol = new HashMap<>();
            for (Map<String, Object> f : (List<Map<String, Object>>) blockDef.getOrDefault("fields", List.of())) {
                String fc = String.valueOf(f.get("fieldCode"));
                String sp = f.get("storagePath") != null ? f.get("storagePath").toString().trim().toUpperCase(Locale.ROOT) : fc.toUpperCase(Locale.ROOT);
                if (sp.matches("[A-Z0-9_]+") && physicalCols.contains(sp)) {
                    codeToCol.put(fc, sp);
                }
            }
            String targetCol = codeToCol.get(effCode);
            // 若目标列与全部过滤列均为合法物理列，则完全下推 SQL 聚合
            boolean canPureSql = ("COUNT".equals(mode) || targetCol != null);
            List<String> whereParts = new ArrayList<>();
            List<Object> extraArgs = new ArrayList<>();
            if (canPureSql && fieldFilters != null) {
                for (Map<String, Object> f : fieldFilters) {
                    String fCol = codeToCol.get(f.get("fieldCode") != null ? f.get("fieldCode").toString() : "");
                    if (fCol == null) { canPureSql = false; break; }
                    String op = f.get("op") != null ? f.get("op").toString().toUpperCase(Locale.ROOT) : "EQ";
                    Object exp = f.get("value");
                    switch (op) {
                        case "IS_EMPTY" -> whereParts.add("(" + fCol + " IS NULL OR TRIM(CAST(" + fCol + " AS VARCHAR)) = '')");
                        case "NOT_EMPTY" -> whereParts.add("(" + fCol + " IS NOT NULL AND TRIM(CAST(" + fCol + " AS VARCHAR)) <> '')");
                        case "EQ" -> { whereParts.add("TRIM(CAST(" + fCol + " AS VARCHAR)) = ?"); extraArgs.add(exp != null ? exp.toString().trim() : ""); }
                        case "NEQ" -> { whereParts.add("(" + fCol + " IS NULL OR TRIM(CAST(" + fCol + " AS VARCHAR)) <> ?)"); extraArgs.add(exp != null ? exp.toString().trim() : ""); }
                        default -> canPureSql = false;
                    }
                    if (!canPureSql) break;
                }
            }
            if (canPureSql) {
                String extraWhere = whereParts.isEmpty() ? "" : (" AND " + String.join(" AND ", whereParts));
                long[] totalCount = {0L};
                long[] nonNullCount = {0L};
                BigDecimal[] totalSum = {BigDecimal.ZERO};
                for (int i = 0; i < relIds.size(); i += 500) {
                    List<Long> chunk = relIds.subList(i, Math.min(i + 500, relIds.size()));
                    String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
                    List<Object> params = new ArrayList<>(chunk);
                    params.add(bk);
                    params.add(periodKey);
                    params.addAll(extraArgs);
                    String selectExpr = "COUNT".equals(mode)
                            ? "COUNT(1) AS CNT, 0 AS NON_NULL_CNT, 0 AS SUM_VAL"
                            : "COUNT(1) AS CNT, COUNT(" + targetCol + ") AS NON_NULL_CNT, SUM(" + targetCol + ") AS SUM_VAL";
                    String sql = "SELECT " + selectExpr + " FROM " + table +
                            " WHERE REL_UNIT_GID IN (" + ph + ") AND BLOCK_KEY = ? AND PERIOD_KEY = ?" + extraWhere;
                    jdbcTemplate.query(sql, rs -> {
                        totalCount[0] += rs.getLong("CNT");
                        nonNullCount[0] += rs.getLong("NON_NULL_CNT");
                        BigDecimal s = rs.getBigDecimal("SUM_VAL");
                        if (s != null) totalSum[0] = totalSum[0].add(s);
                    }, params.toArray());
                }
                if ("COUNT".equals(mode)) {
                    return new AggResult(BigDecimal.valueOf(totalCount[0]), (int) Math.min(totalCount[0], Integer.MAX_VALUE));
                }
                if (nonNullCount[0] == 0) {
                    BigDecimal emptyVal = "ZERO".equalsIgnoreCase(String.valueOf(nullStrategy.getOrDefault("sumEmpty", "NULL")))
                            ? BigDecimal.ZERO : null;
                    return new AggResult(emptyVal, (int) Math.min(totalCount[0], Integer.MAX_VALUE));
                }
                return new AggResult(totalSum[0], (int) Math.min(totalCount[0], Integer.MAX_VALUE));
            }
        }

        // DTL_JSON 或含复杂条件过滤的实体明细：纯 COUNT 无筛选走 SQL，其余走 O(1) 内存流式聚合
        if ("DTL_JSON".equals(storageMode) && "COUNT".equals(mode) && (fieldFilters == null || fieldFilters.isEmpty())) {
            long totalCount = 0;
            for (int i = 0; i < relIds.size(); i += 500) {
                List<Long> chunk = relIds.subList(i, Math.min(i + 500, relIds.size()));
                String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
                List<Object> params = new ArrayList<>(chunk);
                params.add(bk);
                params.add(periodKey);
                Long c = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID IN (" + ph + ") AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                        Long.class, params.toArray());
                if (c != null) totalCount += c;
            }
            return new AggResult(BigDecimal.valueOf(totalCount), (int) Math.min(totalCount, Integer.MAX_VALUE));
        }

        long[] matched = {0L};
        long[] nonNulls = {0L};
        BigDecimal[] sum = {BigDecimal.ZERO};
        if ("DTL_JSON".equals(storageMode)) {
            for (int i = 0; i < relIds.size(); i += 500) {
                List<Long> chunk = relIds.subList(i, Math.min(i + 500, relIds.size()));
                String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
                List<Object> params = new ArrayList<>(chunk);
                params.add(bk);
                params.add(periodKey);
                jdbcTemplate.query(
                        "SELECT DATA_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID IN (" + ph + ") AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                        rs -> {
                            Map<String, Object> vals = JsonCodec.parseMapExact(rs.getString("DATA_JSON"));
                            if (fieldFilters != null && !fieldFilters.isEmpty() && !matchesFieldFilters(vals, fieldFilters)) return;
                            matched[0]++;
                            if ("SUM".equals(mode)) {
                                BigDecimal v = parseNumericOrThrow(vals.get(effCode),
                                        "数据块 [" + blockDef.get("blockName") + "] 字段 [" + effCode + "]");
                                if (v != null) {
                                    nonNulls[0]++;
                                    sum[0] = sum[0].add(v);
                                }
                            }
                        }, params.toArray());
            }
        } else {
            for (ScopedInstance inst : active) {
                for (var row : cache.rows(inst.relGid(), blockDef, periodKey)) {
                    Map<String, Object> vals = (Map<String, Object>) row.getOrDefault("values", Map.of());
                    if (fieldFilters != null && !fieldFilters.isEmpty() && !matchesFieldFilters(vals, fieldFilters)) continue;
                    matched[0]++;
                    if ("SUM".equals(mode)) {
                        BigDecimal v = parseNumericOrThrow(vals.get(effCode),
                                "数据块 [" + blockDef.get("blockName") + "] 字段 [" + effCode + "]");
                        if (v != null) {
                            nonNulls[0]++;
                            sum[0] = sum[0].add(v);
                        }
                    }
                }
            }
        }
        if ("COUNT".equals(mode)) {
            return new AggResult(BigDecimal.valueOf(matched[0]), (int) Math.min(matched[0], Integer.MAX_VALUE));
        }
        if (nonNulls[0] == 0) {
            BigDecimal emptyVal = "ZERO".equalsIgnoreCase(String.valueOf(nullStrategy.getOrDefault("sumEmpty", "NULL")))
                    ? BigDecimal.ZERO : null;
            return new AggResult(emptyVal, (int) Math.min(matched[0], Integer.MAX_VALUE));
        }
        return new AggResult(sum[0], (int) Math.min(matched[0], Integer.MAX_VALUE));
    }
}
