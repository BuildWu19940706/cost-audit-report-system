package com.pipeline.report.module.template.infra;

import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.*;

/**
 * 目录资源仓储：唯一负责 {@code OOS_PC_RPT_RESOURCE} 的 DML 写入与统一只读查询（匹配 table_ownership.json）。
 */
// @feature template-designer @rule AT89
@Repository
@RequiredArgsConstructor
public class CatalogResourceRepository {

    public record PhysicalColumnInfo(String name, String dataType, Integer charLength, Integer precision, Integer scale) {
    }

    public record EnabledResourceCatalog(Map<String, String> enumCanonicalByCode, Set<String> validResourceCodes) {
    }

    private final JdbcTemplate jdbcTemplate;

    public List<Map<String, Object>> findByKind(String resourceKind) {
        return jdbcTemplate.queryForList(
                "SELECT RESOURCE_GID, RESOURCE_CODE, IS_ENABLED FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_KIND = ?",
                resourceKind);
    }

    public Optional<String> findContractJson(long resourceGid, String resourceKind) {
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = ? AND RESOURCE_KIND = ?",
                String.class, resourceGid, resourceKind);
        return rows.isEmpty() ? Optional.empty() : Optional.ofNullable(rows.get(0));
    }

    public Optional<Map<String, Object>> findSummaryForSync(long resourceGid, String resourceKind) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT RESOURCE_NAME, IMPLEMENTATION_REF, CONTENT_HASH, IS_ENABLED FROM OOS_PC_RPT_RESOURCE " +
                        "WHERE RESOURCE_GID = ? AND RESOURCE_KIND = ?",
                resourceGid, resourceKind);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public int updateByNaturalKey(String resourceKind, String resourceCode, String resourceVersion,
                                  String resourceName, String implementationRef, String contractJson,
                                  String contentHash, Timestamp now, String modifier) {
        return jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_RESOURCE SET RESOURCE_NAME = ?, IMPLEMENTATION_REF = ?, CONTRACT_JSON = ?, " +
                        "CONTENT_HASH = ?, IS_ENABLED = 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                        "WHERE RESOURCE_KIND = ? AND RESOURCE_CODE = ? AND RESOURCE_VERSION = ?",
                resourceName, implementationRef, contractJson, contentHash, now, modifier,
                resourceKind, resourceCode, resourceVersion);
    }

    public record UpsertResult(long resourceGid, boolean changed) {
    }

    public Optional<Long> findGidByNaturalKey(String resourceKind, String resourceCode, String resourceVersion) {
        List<Long> rows = jdbcTemplate.queryForList(
                "SELECT RESOURCE_GID FROM OOS_PC_RPT_RESOURCE " +
                        "WHERE RESOURCE_KIND = ? AND RESOURCE_CODE = ? AND RESOURCE_VERSION = ?",
                Long.class, resourceKind, resourceCode, resourceVersion);
        return rows.isEmpty() ? Optional.empty() : Optional.ofNullable(rows.get(0));
    }

    /**
     * 双库安全 upsert（H2 + openGauss）：先按自然键 UPDATE，仅当受影响行数为 0 时再 INSERT，
     * 命中已有记录时回读库中真实 {@code RESOURCE_GID} 返回调用方绑定类型，
     * 严禁在 PostgreSQL/openGauss 事务内捕获唯一键异常后继续执行 SQL（避免 current transaction is aborted）。
     */
    public UpsertResult upsertResource(long gid, String resourceCode, String resourceVersion, String resourceKind,
                                       String resourceName, String implementationRef, String contractJson,
                                       String contentHash, Timestamp now, String modifier) {
        int updated = updateByNaturalKey(resourceKind, resourceCode, resourceVersion,
                resourceName, implementationRef, contractJson, contentHash, now, modifier);
        if (updated > 0) {
            long actualGid = findGidByNaturalKey(resourceKind, resourceCode, resourceVersion).orElse(gid);
            return new UpsertResult(actualGid, true);
        }
        int inserted = jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_RESOURCE (RESOURCE_GID, RESOURCE_CODE, RESOURCE_VERSION, RESOURCE_KIND, " +
                        "RESOURCE_NAME, IMPLEMENTATION_REF, CONTRACT_JSON, CONTENT_HASH, IS_ENABLED, " +
                        "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?)",
                gid, resourceCode, resourceVersion, resourceKind, resourceName, implementationRef,
                contractJson, contentHash, now, modifier, now, modifier);
        return new UpsertResult(gid, inserted > 0);
    }

    public void setEnabled(long gid, String resourceKind, int enabled, Timestamp now, String modifier) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_RESOURCE SET IS_ENABLED = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                        "WHERE RESOURCE_GID = ? AND RESOURCE_KIND = ?",
                enabled, now, modifier, gid, resourceKind);
    }

    public boolean existsEnumDict(String dictCode) {
        Integer cnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = ? AND RESOURCE_KIND = 'ENUM_DICT'",
                Integer.class, dictCode);
        return cnt != null && cnt > 0;
    }

    /**
     * information_schema 探测物理列；openGauss 返回小写类型名，H2 返回大写，统一归一比较。
     */
    public Map<String, PhysicalColumnInfo> probePhysicalTable(String table) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT COLUMN_NAME, DATA_TYPE, CHARACTER_MAXIMUM_LENGTH, NUMERIC_PRECISION, NUMERIC_SCALE " +
                        "FROM INFORMATION_SCHEMA.COLUMNS " +
                        "WHERE LOWER(TABLE_NAME) = LOWER(?) " +
                        "AND LOWER(TABLE_SCHEMA) NOT IN ('information_schema', 'pg_catalog', 'sys')",
                table);
        Map<String, PhysicalColumnInfo> columns = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String name = str(row, "COLUMN_NAME").toUpperCase(Locale.ROOT);
            if (name.isBlank()) continue;
            columns.putIfAbsent(name, new PhysicalColumnInfo(
                    name,
                    str(row, "DATA_TYPE").toLowerCase(Locale.ROOT),
                    intOrNull(row.get("CHARACTER_MAXIMUM_LENGTH")),
                    intOrNull(row.get("NUMERIC_PRECISION")),
                    intOrNull(row.get("NUMERIC_SCALE"))));
        }
        return columns;
    }

    public List<String> findCatalogRefs(long gid) {
        List<String> refs = new ArrayList<>();
        List<Map<String, Object>> blocks = jdbcTemplate.queryForList(
                "SELECT DISTINCT t.TMPL_CODE, v.VERSION_NO FROM OOS_PC_RPT_TMPL_BLOCK b " +
                        "JOIN OOS_PC_RPT_TMPL_VERSION v ON v.TMPL_VERSION_GID = b.TMPL_VERSION_GID " +
                        "JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID " +
                        "WHERE b.RESOURCE_GID = ? ORDER BY t.TMPL_CODE, v.VERSION_NO", gid);
        for (Map<String, Object> b : blocks) {
            refs.add(str(b, "TMPL_CODE") + "@V" + b.get("VERSION_NO"));
        }
        List<String> types = jdbcTemplate.queryForList(
                "SELECT TYPE_CODE FROM OOS_PC_RPT_CUSTOM_TYPE WHERE RESOURCE_GID = ?", String.class, gid);
        for (String type : types) {
            refs.add("TYPE:" + type);
        }
        return refs;
    }

    public List<String> findColumnRefs(long gid, String columnCode) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT DISTINCT t.TMPL_CODE, v.VERSION_NO FROM OOS_PC_RPT_BOUND_FIELD f " +
                        "JOIN OOS_PC_RPT_TMPL_BLOCK b ON b.TMPL_VERSION_GID = f.TMPL_VERSION_GID AND b.BLOCK_KEY = f.BLOCK_KEY " +
                        "JOIN OOS_PC_RPT_TMPL_VERSION v ON v.TMPL_VERSION_GID = b.TMPL_VERSION_GID " +
                        "JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID " +
                        "WHERE b.RESOURCE_GID = ? AND UPPER(f.FIELD_CODE) = ? ORDER BY t.TMPL_CODE, v.VERSION_NO",
                gid, columnCode.toUpperCase(Locale.ROOT));
        List<String> refs = new ArrayList<>();
        for (Map<String, Object> b : rows) {
            refs.add(str(b, "TMPL_CODE") + "@V" + b.get("VERSION_NO"));
        }
        return refs;
    }

    public Map<Long, String> loadAllResourceCodeByGid() {
        Map<Long, String> map = new HashMap<>();
        jdbcTemplate.query("SELECT RESOURCE_GID, RESOURCE_CODE FROM OOS_PC_RPT_RESOURCE", rs -> {
            map.put(rs.getLong("RESOURCE_GID"), rs.getString("RESOURCE_CODE"));
        });
        return map;
    }

    public Map<String, Long> loadEnabledResourceGidByCode() {
        Map<String, Long> map = new HashMap<>();
        jdbcTemplate.query("SELECT RESOURCE_GID, RESOURCE_CODE FROM OOS_PC_RPT_RESOURCE WHERE IS_ENABLED = 1", rs -> {
            map.put(rs.getString("RESOURCE_CODE"), rs.getLong("RESOURCE_GID"));
        });
        return map;
    }

    public EnabledResourceCatalog loadEnabledCatalogForExcelPreview() {
        Map<String, String> enumCanonicalByCode = new HashMap<>();
        Set<String> validResourceCodes = new HashSet<>();
        for (Map<String, Object> rr : jdbcTemplate.queryForList(
                "SELECT RESOURCE_CODE, RESOURCE_KIND, CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE IS_ENABLED = 1")) {
            String rc = String.valueOf(rr.get("RESOURCE_CODE"));
            validResourceCodes.add(rc);
            if ("ENUM_DICT".equals(rr.get("RESOURCE_KIND"))) {
                enumCanonicalByCode.put(rc, rc);
                Map<String, Object> c = JsonCodec.parseMap(rr.get("CONTRACT_JSON"));
                if (c.get("aliases") instanceof List<?> als) {
                    for (Object a : als) {
                        if (a != null) enumCanonicalByCode.put(a.toString(), rc);
                    }
                }
            }
        }
        return new EnabledResourceCatalog(enumCanonicalByCode, validResourceCodes);
    }

    /** 供 TemplateFacade 与后续 module.query.web.MetaQueryController 只读消费已启用资源清单。 */
    public List<Map<String, Object>> listEnabledResources(String kind) {
        StringBuilder sql = new StringBuilder(
                "SELECT RESOURCE_GID, RESOURCE_CODE, RESOURCE_VERSION, RESOURCE_KIND, RESOURCE_NAME, " +
                        "IMPLEMENTATION_REF, CONTRACT_JSON, CONTENT_HASH, IS_ENABLED FROM OOS_PC_RPT_RESOURCE WHERE IS_ENABLED = 1");
        List<Object> args = new ArrayList<>();
        if (kind != null && !kind.isBlank()) {
            sql.append(" AND RESOURCE_KIND = ?");
            args.add(kind);
        }
        sql.append(" ORDER BY RESOURCE_KIND, RESOURCE_CODE");
        return jdbcTemplate.query(sql.toString(), (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("resourceGid", rs.getLong("RESOURCE_GID"));
            m.put("resourceCode", rs.getString("RESOURCE_CODE"));
            m.put("resourceVersion", rs.getString("RESOURCE_VERSION"));
            m.put("resourceKind", rs.getString("RESOURCE_KIND"));
            m.put("resourceName", rs.getString("RESOURCE_NAME"));
            m.put("implementationRef", rs.getString("IMPLEMENTATION_REF"));
            m.put("contract", JsonCodec.parseMap(rs.getString("CONTRACT_JSON")));
            m.put("contentHash", rs.getString("CONTENT_HASH"));
            return m;
        }, args.toArray());
    }

    /** 供 TemplateFacade 与后续 module.query.web.MetaQueryController 只读消费标准枚举字典（含别名）。 */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> listEnabledEnumDicts() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT RESOURCE_CODE, RESOURCE_NAME, CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE " +
                        "WHERE RESOURCE_KIND = 'ENUM_DICT' AND IS_ENABLED = 1 ORDER BY RESOURCE_GID");
        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> seenCodes = new HashSet<>();
        for (Map<String, Object> r : rows) {
            String code = String.valueOf(r.get("RESOURCE_CODE"));
            String name = String.valueOf(r.get("RESOURCE_NAME"));
            Map<String, Object> contract = JsonCodec.parseMap(r.get("CONTRACT_JSON"));
            List<Map<String, Object>> rawItems = (List<Map<String, Object>>) contract.getOrDefault("items", List.of());
            List<Map<String, Object>> options = new ArrayList<>();
            for (Map<String, Object> it : rawItems) {
                Object val = it.get("key") != null ? it.get("key") : it.get("value");
                Object lbl = it.get("label") != null ? it.get("label") : val;
                if (val != null) {
                    options.add(Map.of("value", String.valueOf(val), "label", String.valueOf(lbl)));
                }
            }
            if (seenCodes.add(code)) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("code", code);
                entry.put("name", name);
                entry.put("options", options);
                result.add(entry);
            }
            if (contract.get("aliases") instanceof List<?> aliases) {
                for (Object al : aliases) {
                    String aliasCode = String.valueOf(al);
                    if (seenCodes.add(aliasCode)) {
                        Map<String, Object> aliasEntry = new LinkedHashMap<>();
                        aliasEntry.put("code", aliasCode);
                        aliasEntry.put("name", name);
                        aliasEntry.put("aliasOf", code);
                        aliasEntry.put("options", options);
                        result.add(aliasEntry);
                    }
                }
            }
        }
        return result;
    }

    private static String str(Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static Integer intOrNull(Object v) {
        if (v instanceof Number n) return n.intValue();
        if (v == null || String.valueOf(v).isBlank()) return null;
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
