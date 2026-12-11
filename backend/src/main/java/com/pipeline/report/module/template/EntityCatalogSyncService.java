package com.pipeline.report.module.template;

import com.fasterxml.jackson.core.type.TypeReference;
import com.pipeline.report.common.JsonUtils;
import com.pipeline.report.common.SnowflakeIdGenerator;
import com.pipeline.report.module.job.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/**
 * CR-016：实体明细目录配置化同步。
 * <p>以 classpath 下的 {@code entity-catalogs.json}（可由 {@code report.entity-catalog-path} 覆盖为外部文件）
 * 为唯一权威来源，启动时把每条目录声明 upsert 到 {@code OOS_PC_RPT_RESOURCE}（RESOURCE_KIND=ENTITY_CATALOG，
 * RESOURCE_VERSION 固定 1.0）与 {@code OOS_PC_RPT_CUSTOM_TYPE}。
 * <p>文件即全集：库中未被文件声明的目录，被模板块/报表类型引用时保留启用并告警，否则置为 IS_ENABLED=0。
 * 校验硬失败（物理表/列/主键缺失、结构错误）整条跳过且目录行与报表类型行一起跳过；软告警只记录不阻断。
 * 同步结果只保留在内存并通过 {@code GET /api/v1/entity-catalogs/sync-status} 暴露，另写一条审计日志。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Order(Ordered.LOWEST_PRECEDENCE)
public class EntityCatalogSyncService implements ApplicationRunner {

    public static final String RESOURCE_KIND = "ENTITY_CATALOG";
    public static final String RESOURCE_VERSION = "1.0";
    public static final String MODIFIER = "catalog-sync";
    public static final String AUDIT_EVENT = "ENTITY_CATALOG_SYNC";

    private static final Pattern TABLE_RE = Pattern.compile("^OOS_PC_[A-Z0-9_]+$");
    private static final Pattern COLUMN_RE = Pattern.compile("^[A-Z][A-Z0-9_]*$");
    private static final Set<String> KNOWN_TYPES = Set.of("TEXT", "NUMBER", "DATE", "BOOLEAN", "ENUM");
    private static final String DEFAULT_CLASSPATH = "entity-catalogs.json";

    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final AuditLogService auditLogService;

    @Value("${report.entity-catalog-path:}")
    private String catalogPath;

    /** 最近一次同步结果（只放内存，不落表）。 */
    private volatile Map<String, Object> lastResult = Map.of("status", "NOT_SYNCED");

    @Override
    public void run(ApplicationArguments args) {
        try {
            Map<String, Object> result = sync();
            log.info("[CR-016] 实体目录同步完成：APPLIED {}，SKIPPED {}，保留 {}，禁用 {}",
                    result.get("applied"), result.get("skipped"), result.get("retainedCount"), result.get("disabledCount"));
        } catch (Exception e) {
            log.error("[CR-016] 实体目录同步失败，保留上一次结果", e);
            lastResult = Map.of("status", "FAILED", "error", String.valueOf(e.getMessage()));
        }
    }

    public Map<String, Object> lastSyncResult() {
        return lastResult;
    }

    // @feature template-designer @rule AT89
    /**
     * 执行一次全量同步。返回结果包含每条目录状态、保留/禁用清单、文件与库 diff。
     */
    public synchronized Map<String, Object> sync() {
        long startedAt = System.currentTimeMillis();
        Instant nowInstant = Instant.now();
        Timestamp now = Timestamp.from(nowInstant);

        List<Map<String, Object>> dbRowsBefore = jdbcTemplate.queryForList(
                "SELECT RESOURCE_GID, RESOURCE_CODE, IS_ENABLED FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_KIND = ?",
                RESOURCE_KIND);
        Map<String, Long> dbGidByCode = new LinkedHashMap<>();
        Map<Long, String> dbCodeByGid = new LinkedHashMap<>();
        for (Map<String, Object> row : dbRowsBefore) {
            String code = String.valueOf(row.get("RESOURCE_CODE")).toUpperCase(Locale.ROOT);
            long gid = ((Number) row.get("RESOURCE_GID")).longValue();
            dbGidByCode.put(code, gid);
            dbCodeByGid.put(gid, code);
        }

        String filePath;
        Map<String, Object> root;
        try {
            filePath = resolveFilePath();
            root = readCatalogFile(filePath);
        } catch (Exception e) {
            Map<String, Object> failed = new LinkedHashMap<>();
            failed.put("status", "FAILED");
            failed.put("syncedAt", nowInstant.toString());
            failed.put("filePath", catalogPath == null ? "classpath:" + DEFAULT_CLASSPATH : catalogPath);
            failed.put("error", String.valueOf(e.getMessage()));
            lastResult = failed;
            return failed;
        }

        List<Map<String, Object>> entries = castList(root.get("catalogs"));
        List<Map<String, Object>> reports = new ArrayList<>();
        Set<String> fileCodes = new LinkedHashSet<>();
        validateStructure(entries, reports, fileCodes);

        int applied = 0;
        int skipped = 0;
        for (int i = 0; i < entries.size(); i++) {
            Map<String, Object> entry = entries.get(i);
            Map<String, Object> report = reports.get(i);
            if (!"PENDING".equals(report.get("status"))) {
                skipped++;
                continue;
            }
            Map<String, Object> outcome = applyEntry(entry, report, dbGidByCode, dbCodeByGid, now);
            if ("APPLIED".equals(outcome.get("status"))) {
                applied++;
            } else {
                skipped++;
            }
        }

        // 全量语义：文件未声明但库中存在的目录，被引用则保留启用并告警，否则禁用
        List<Map<String, Object>> retained = new ArrayList<>();
        List<Map<String, Object>> disabled = new ArrayList<>();
        Map<Long, Integer> enabledByGid = new LinkedHashMap<>();
        for (Map<String, Object> row : dbRowsBefore) {
            enabledByGid.put(((Number) row.get("RESOURCE_GID")).longValue(),
                    ((Number) row.get("IS_ENABLED")).intValue());
        }
        for (Map<String, Object> row : dbRowsBefore) {
            long gid = ((Number) row.get("RESOURCE_GID")).longValue();
            String code = String.valueOf(row.get("RESOURCE_CODE")).toUpperCase(Locale.ROOT);
            if (fileCodes.contains(code)) continue;
            List<String> refs = catalogRefs(gid);
            if (!refs.isEmpty()) {
                if (enabledByGid.getOrDefault(gid, 1) != 1) {
                    setEnabled(gid, 1, now);
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("resourceGid", gid);
                item.put("resourceCode", code);
                item.put("level", "ERROR");
                item.put("reason", "目录未在 entity-catalogs.json 中声明，但已被引用，保留 IS_ENABLED=1");
                item.put("refs", refs);
                retained.add(item);
            } else {
                if (enabledByGid.getOrDefault(gid, 1) != 0) {
                    setEnabled(gid, 0, now);
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("resourceGid", gid);
                item.put("resourceCode", code);
                item.put("reason", "目录未在 entity-catalogs.json 中声明且无引用，已置 IS_ENABLED=0");
                disabled.add(item);
            }
        }

        List<String> missingInFile = new ArrayList<>();
        for (String code : dbGidByCode.keySet()) {
            if (!fileCodes.contains(code)) missingInFile.add(code);
        }
        List<String> extraInFile = new ArrayList<>();
        for (String code : fileCodes) {
            if (!dbGidByCode.containsKey(code)) extraInFile.add(code);
        }
        Map<String, Object> diff = new LinkedHashMap<>();
        diff.put("missingInFile", missingInFile);
        diff.put("extraInFile", extraInFile);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "SYNCED");
        result.put("syncedAt", nowInstant.toString());
        result.put("filePath", filePath);
        result.put("fileVersion", root.get("version"));
        result.put("catalogs", reports);
        result.put("applied", applied);
        result.put("skipped", skipped);
        result.put("retained", retained);
        result.put("retainedCount", retained.size());
        result.put("disabled", disabled);
        result.put("disabledCount", disabled.size());
        result.put("diff", diff);
        result.put("elapsedMs", System.currentTimeMillis() - startedAt);

        lastResult = result;
        recordAudit(filePath, result);
        return result;
    }

    // ------------------------------------------------------------------ 文件与结构自检

    private String resolveFilePath() {
        if (catalogPath == null || catalogPath.isBlank()) return "classpath:" + DEFAULT_CLASSPATH;
        String p = catalogPath.trim();
        if (p.startsWith("classpath:")) return p;
        Path abs = Path.of(p).toAbsolutePath().normalize();
        if (!Files.exists(abs)) throw new IllegalStateException("实体目录文件不存在: " + abs);
        return abs.toString();
    }

    private Map<String, Object> readCatalogFile(String filePath) throws IOException {
        String json;
        if (filePath.startsWith("classpath:")) {
            String resource = filePath.substring("classpath:".length());
            ClassPathResource cp = new ClassPathResource(resource);
            try (InputStream in = cp.getInputStream()) {
                json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } else {
            json = Files.readString(Path.of(filePath), StandardCharsets.UTF_8);
        }
        Map<String, Object> root = JsonUtils.fromJson(json, new TypeReference<>() {
        });
        if (root == null || !(root.get("catalogs") instanceof List<?>)) {
            throw new IllegalStateException("实体目录文件缺少 catalogs 数组: " + filePath);
        }
        return root;
    }

    // @feature template-designer @rule AT89
    /**
     * 结构自检：重复编码/资源号、表名格式、未知类型、重复列编码都整条跳过并记录原因。
     * 返回全局结构问题（仅用于日志与结果提示）。
     */
    private void validateStructure(List<Map<String, Object>> entries, List<Map<String, Object>> reports,
                                   Set<String> fileCodes) {
        Map<String, Integer> codeCount = new HashMap<>();
        Map<Long, Integer> gidCount = new HashMap<>();
        Map<String, Integer> typeCount = new HashMap<>();
        for (Map<String, Object> e : entries) {
            String code = str(e, "resourceCode");
            if (!code.isBlank()) codeCount.merge(code.toUpperCase(Locale.ROOT), 1, Integer::sum);
            Long gid = longOrNull(e.get("resourceGid"));
            if (gid != null) gidCount.merge(gid, 1, Integer::sum);
            String typeCode = str(e, "typeCode");
            if (!typeCode.isBlank()) typeCount.merge(typeCode.toUpperCase(Locale.ROOT), 1, Integer::sum);
        }
        for (int i = 0; i < entries.size(); i++) {
            Map<String, Object> e = entries.get(i);
            Map<String, Object> report = new LinkedHashMap<>();
            List<String> warnings = new ArrayList<>();
            report.put("resourceGid", longOrNull(e.get("resourceGid")));
            report.put("resourceCode", str(e, "resourceCode").toUpperCase(Locale.ROOT));
            report.put("table", str(e, "table").toUpperCase(Locale.ROOT));
            report.put("warnings", warnings);
            reports.add(report);

            List<String> errors = new ArrayList<>();
            String code = str(e, "resourceCode").toUpperCase(Locale.ROOT);
            // 文件声明过的编码（含结构非法条目）都算“已声明”，全量语义不得改写其库内状态
            if (!code.isBlank()) fileCodes.add(code);
            Long gid = longOrNull(e.get("resourceGid"));
            String table = str(e, "table").toUpperCase(Locale.ROOT);
            String pk = str(e, "pk").toUpperCase(Locale.ROOT);
            String typeCode = str(e, "typeCode").toUpperCase(Locale.ROOT);
            if (code.isBlank()) errors.add("resourceCode 不能为空");
            if (gid == null) errors.add("resourceGid 必须为数字");
            if (!TABLE_RE.matcher(table).matches()) errors.add("物理表名不合法: " + table);
            if (pk.isBlank()) errors.add("pk 不能为空");
            if (typeCode.isBlank()) errors.add("typeCode 不能为空");
            if (codeCount.getOrDefault(code, 0) > 1) errors.add("resourceCode 重复: " + code);
            if (gid != null && gidCount.getOrDefault(gid, 0) > 1) errors.add("resourceGid 重复: " + gid);
            if (typeCount.getOrDefault(typeCode, 0) > 1) errors.add("typeCode 重复: " + typeCode);

            List<Map<String, Object>> columns = e.get("columns") instanceof List<?> l ? castList(l) : List.of();
            if (columns.isEmpty()) errors.add("columns 不能为空");
            Set<String> seenCols = new HashSet<>();
            for (Map<String, Object> c : columns) {
                String colCode = str(c, "code").toUpperCase(Locale.ROOT);
                String type = str(c, "type").toUpperCase(Locale.ROOT);
                if (!COLUMN_RE.matcher(colCode).matches()) {
                    errors.add("列编码不合法: " + str(c, "code"));
                } else if (!seenCols.add(colCode)) {
                    errors.add("列编码重复: " + colCode);
                }
                if (!KNOWN_TYPES.contains(type)) {
                    errors.add("列 [" + colCode + "] 类型未知: " + str(c, "type"));
                }
            }
            if (!errors.isEmpty()) {
                report.put("status", "SKIPPED");
                report.put("reason", String.join("；", errors));
            } else {
                report.put("status", "PENDING");
            }
        }
    }

    // ------------------------------------------------------------------ 单条目录落库

    // @feature template-designer @rule AT89
    private Map<String, Object> applyEntry(Map<String, Object> entry, Map<String, Object> report,
                                           Map<String, Long> dbGidByCode, Map<Long, String> dbCodeByGid,
                                           Timestamp now) {
        long gid = longOrNull(entry.get("resourceGid"));
        String code = str(entry, "resourceCode").toUpperCase(Locale.ROOT);
        String name = str(entry, "resourceName");
        String table = str(entry, "table").toUpperCase(Locale.ROOT);
        String pk = str(entry, "pk").toUpperCase(Locale.ROOT);
        String typeCode = str(entry, "typeCode").toUpperCase(Locale.ROOT);
        String typeName = str(entry, "typeName");
        String description = str(entry, "description");

        // 主键一经登记不可变：按编码查到的库内资源号必须一致
        Long existingGid = dbGidByCode.get(code);
        if (existingGid != null && existingGid != gid) {
            return skip(report, "库中 RESOURCE_CODE=" + code + " 已登记 RESOURCE_GID=" + existingGid
                    + "，与文件声明的 " + gid + " 不一致（主键不可静默变更）");
        }
        String gidOwner = dbCodeByGid.get(gid);
        if (gidOwner != null && !gidOwner.equals(code)) {
            return skip(report, "文件声明的 resourceGid=" + gid + " 已被库中其他目录 [" + gidOwner + "] 占用");
        }

        Map<String, ColumnInfo> physical = probeTable(table);
        if (physical.isEmpty()) {
            return skip(report, "物理表不存在或不可读: " + table);
        }
        if (!physical.containsKey(pk)) {
            return skip(report, "物理表 [" + table + "] 不存在主键列 [" + pk + "]");
        }
        List<Map<String, Object>> declared = castList(entry.get("columns"));
        List<String> missing = new ArrayList<>();
        for (Map<String, Object> c : declared) {
            String col = str(c, "code").toUpperCase(Locale.ROOT);
            if (!physical.containsKey(col)) missing.add(col);
        }
        if (!missing.isEmpty()) {
            return skip(report, "物理表 [" + table + "] 缺少列: " + String.join(", ", missing));
        }

        @SuppressWarnings("unchecked")
        List<String> warnings = (List<String>) report.get("warnings");
        validateSoft(declared, physical, warnings);

        List<Map<String, Object>> newColumns = new ArrayList<>();
        Set<String> newCodes = new LinkedHashSet<>();
        for (Map<String, Object> c : declared) {
            String col = str(c, "code").toUpperCase(Locale.ROOT);
            newCodes.add(col);
            newColumns.add(normalizeColumn(c, col));
        }

        // 两阶段删列：文件删列但存量模板仍引用时保留该列，不写入删除结果
        List<Map<String, Object>> existingColumns = new ArrayList<>();
        if (existingGid != null) {
            List<String> existingJson = jdbcTemplate.queryForList(
                    "SELECT CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = ? AND RESOURCE_KIND = ?",
                    String.class, existingGid, RESOURCE_KIND);
            if (!existingJson.isEmpty()) {
                Map<String, Object> oldContract = JsonUtils.parseMap(existingJson.get(0));
                existingColumns = oldContract.get("columns") instanceof List<?> l ? castList(l) : List.of();
            }
        }
        for (Map<String, Object> old : existingColumns) {
            String oldCode = str(old, "code").toUpperCase(Locale.ROOT);
            if (oldCode.isBlank() || newCodes.contains(oldCode)) continue;
            List<String> refs = columnRefs(gid, oldCode);
            if (!refs.isEmpty()) {
                newColumns.add(new LinkedHashMap<>(old));
                newCodes.add(oldCode);
                warnings.add("列 [" + oldCode + "] 已从文件删除但仍被引用（" + String.join(", ", refs) + "），保留该列");
            }
        }

        Map<String, Object> contract = new LinkedHashMap<>();
        contract.put("table", table);
        contract.put("pk", pk);
        contract.put("columns", newColumns);
        String contractJson = JsonUtils.toJson(contract);
        String hash = JsonUtils.sha256(contract);

        boolean changed;
        if (existingGid != null) {
            List<Map<String, Object>> current = jdbcTemplate.queryForList(
                    "SELECT RESOURCE_NAME, IMPLEMENTATION_REF, CONTENT_HASH, IS_ENABLED FROM OOS_PC_RPT_RESOURCE " +
                            "WHERE RESOURCE_GID = ? AND RESOURCE_KIND = ?",
                    existingGid, RESOURCE_KIND);
            Map<String, Object> row = current.isEmpty() ? Map.of() : current.get(0);
            boolean sameContent = hash.equals(str(row, "CONTENT_HASH"))
                    && name.equals(str(row, "RESOURCE_NAME"))
                    && table.equals(str(row, "IMPLEMENTATION_REF"))
                    && row.get("IS_ENABLED") != null && ((Number) row.get("IS_ENABLED")).intValue() == 1;
            if (sameContent) {
                changed = false;
            } else {
                int updated = jdbcTemplate.update(
                        "UPDATE OOS_PC_RPT_RESOURCE SET RESOURCE_NAME = ?, IMPLEMENTATION_REF = ?, CONTRACT_JSON = ?, " +
                                "CONTENT_HASH = ?, IS_ENABLED = 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                                "WHERE RESOURCE_KIND = ? AND RESOURCE_CODE = ? AND RESOURCE_VERSION = ?",
                        name, table, contractJson, hash, now, MODIFIER, RESOURCE_KIND, code, RESOURCE_VERSION);
                changed = updated > 0;
                if (updated == 0) {
                    changed = insertResource(gid, code, name, table, contractJson, hash, now);
                }
            }
        } else {
            changed = insertResource(gid, code, name, table, contractJson, hash, now);
        }

        boolean typeChanged = upsertCustomType(typeCode, typeName, description, gid, now);

        report.put("status", "APPLIED");
        report.put("changed", changed || typeChanged);
        report.put("typeCode", typeCode);
        report.put("columnCount", newColumns.size());
        if (!changed && !typeChanged) {
            report.put("reason", "内容未变化，跳过写库");
        }
        return report;
    }

    private Map<String, Object> skip(Map<String, Object> report, String reason) {
        report.put("status", "SKIPPED");
        report.put("reason", reason);
        return report;
    }

    private boolean insertResource(long gid, String code, String name, String table, String contractJson,
                                   String hash, Timestamp now) {
        try {
            int inserted = jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_RESOURCE (RESOURCE_GID, RESOURCE_CODE, RESOURCE_VERSION, RESOURCE_KIND, " +
                            "RESOURCE_NAME, IMPLEMENTATION_REF, CONTRACT_JSON, CONTENT_HASH, IS_ENABLED, " +
                            "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?)",
                    gid, code, RESOURCE_VERSION, RESOURCE_KIND, name, table, contractJson, hash,
                    now, MODIFIER, now, MODIFIER);
            return inserted > 0;
        } catch (DataIntegrityViolationException e) {
            // 多实例并发：另一实例已插入同一自然键，回退为原地更新
            log.warn("[CR-016] 目录 [{}] 并发插入冲突，回退更新: {}", code, e.getMessage());
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_RESOURCE SET RESOURCE_NAME = ?, IMPLEMENTATION_REF = ?, CONTRACT_JSON = ?, " +
                            "CONTENT_HASH = ?, IS_ENABLED = 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                            "WHERE RESOURCE_KIND = ? AND RESOURCE_CODE = ? AND RESOURCE_VERSION = ?",
                    name, table, contractJson, hash, now, MODIFIER, RESOURCE_KIND, code, RESOURCE_VERSION);
            return true;
        }
    }

    private boolean upsertCustomType(String typeCode, String typeName, String description, long resourceGid, Timestamp now) {
        List<Map<String, Object>> current = jdbcTemplate.queryForList(
                "SELECT TYPE_GID, TYPE_NAME, TABLE_TYPE, STORAGE_MODE, RESOURCE_GID, DESCRIPTION " +
                        "FROM OOS_PC_RPT_CUSTOM_TYPE WHERE TYPE_CODE = ?", typeCode);
        if (!current.isEmpty()) {
            Map<String, Object> row = current.get(0);
            boolean same = typeName.equals(str(row, "TYPE_NAME"))
                    && "DETAIL".equals(str(row, "TABLE_TYPE"))
                    && "ENTITY".equals(str(row, "STORAGE_MODE"))
                    && row.get("RESOURCE_GID") != null
                    && ((Number) row.get("RESOURCE_GID")).longValue() == resourceGid
                    && Objects.equals(description, str(row, "DESCRIPTION"));
            if (same) return false;
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_CUSTOM_TYPE SET TYPE_NAME = ?, TABLE_TYPE = 'DETAIL', STORAGE_MODE = 'ENTITY', " +
                            "RESOURCE_GID = ?, DESCRIPTION = ?, IS_BUILTIN = 1 WHERE TYPE_CODE = ?",
                    typeName, resourceGid, description, typeCode);
            return true;
        }
        try {
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_CUSTOM_TYPE (TYPE_GID, TYPE_CODE, TYPE_NAME, TABLE_TYPE, STORAGE_MODE, " +
                            "RESOURCE_GID, DESCRIPTION, IS_BUILTIN, CRE_TIME, FOUNDER) " +
                            "VALUES (?, ?, ?, 'DETAIL', 'ENTITY', ?, ?, 1, ?, ?)",
                    idGenerator.nextId(), typeCode, typeName, resourceGid, description, now, MODIFIER);
            return true;
        } catch (DataIntegrityViolationException e) {
            log.warn("[CR-016] 报表类型 [{}] 并发插入冲突，回退更新: {}", typeCode, e.getMessage());
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_CUSTOM_TYPE SET TYPE_NAME = ?, TABLE_TYPE = 'DETAIL', STORAGE_MODE = 'ENTITY', " +
                            "RESOURCE_GID = ?, DESCRIPTION = ?, IS_BUILTIN = 1 WHERE TYPE_CODE = ?",
                    typeName, resourceGid, description, typeCode);
            return true;
        }
    }

    private void setEnabled(long gid, int enabled, Timestamp now) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_RESOURCE SET IS_ENABLED = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                        "WHERE RESOURCE_GID = ? AND RESOURCE_KIND = ?",
                enabled, now, MODIFIER, gid, RESOURCE_KIND);
    }

    // ------------------------------------------------------------------ 列校验与探测

    /**
     * information_schema 探测物理列；openGauss 返回 'character varying'，H2 返回 'CHARACTER VARYING'，
     * 统一按 upper + lower 归一比较。
     */
    private Map<String, ColumnInfo> probeTable(String table) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT COLUMN_NAME, DATA_TYPE, CHARACTER_MAXIMUM_LENGTH, NUMERIC_PRECISION, NUMERIC_SCALE " +
                        "FROM INFORMATION_SCHEMA.COLUMNS " +
                        "WHERE LOWER(TABLE_NAME) = LOWER(?) " +
                        "AND LOWER(TABLE_SCHEMA) NOT IN ('information_schema', 'pg_catalog', 'sys')",
                table);
        Map<String, ColumnInfo> columns = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String name = str(row, "COLUMN_NAME").toUpperCase(Locale.ROOT);
            if (name.isBlank()) continue;
            columns.putIfAbsent(name, new ColumnInfo(
                    name,
                    str(row, "DATA_TYPE").toLowerCase(Locale.ROOT),
                    intOrNull(row.get("CHARACTER_MAXIMUM_LENGTH")),
                    intOrNull(row.get("NUMERIC_PRECISION")),
                    intOrNull(row.get("NUMERIC_SCALE"))));
        }
        return columns;
    }

    private void validateSoft(List<Map<String, Object>> declared, Map<String, ColumnInfo> physical, List<String> warnings) {
        for (Map<String, Object> c : declared) {
            String col = str(c, "code").toUpperCase(Locale.ROOT);
            ColumnInfo info = physical.get(col);
            if (info == null) continue;
            String type = str(c, "type").toUpperCase(Locale.ROOT);
            String physicalFamily = familyOf(info.dataType);
            String declaredFamily = "ENUM".equals(type) ? "TEXT" : type;
            if (physicalFamily != null && !physicalFamily.equals(declaredFamily)) {
                warnings.add("列 [" + col + "] 类型族不一致：目录 " + type + "，物理 " + info.dataType);
                continue;
            }
            Integer maxLength = intOrNull(c.get("maxLength"));
            if ("TEXT".equals(declaredFamily) && maxLength != null && info.charLength != null
                    && maxLength > info.charLength) {
                warnings.add("列 [" + col + "] maxLength " + maxLength + " 超过物理长度 " + info.charLength);
            }
            Integer precision = intOrNull(c.get("precision"));
            if ("NUMBER".equals(declaredFamily) && precision != null && info.precision != null
                    && info.precision > 0 && precision > info.precision) {
                warnings.add("列 [" + col + "] precision " + precision + " 超过物理精度 " + info.precision);
            }
            Integer scale = intOrNull(c.get("scale"));
            if ("NUMBER".equals(declaredFamily) && scale != null && info.scale != null && scale > info.scale) {
                warnings.add("列 [" + col + "] scale " + scale + " 超过物理小数位 " + info.scale);
            }
            String dictCode = str(c, "dictCode");
            if (!dictCode.isBlank()) {
                Integer dictCount = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = ? AND RESOURCE_KIND = 'ENUM_DICT'",
                        Integer.class, dictCode);
                if (dictCount == null || dictCount == 0) {
                    warnings.add("列 [" + col + "] dictCode [" + dictCode + "] 在 ENUM_DICT 中不存在");
                }
            }
        }
    }

    private static String familyOf(String dataType) {
        if (dataType == null) return null;
        if (dataType.contains("char") || dataType.contains("text") || dataType.contains("clob")) return "TEXT";
        if (dataType.contains("int") || dataType.contains("numeric") || dataType.contains("decimal")
                || dataType.contains("real") || dataType.contains("double") || dataType.contains("float")
                || dataType.contains("number")) return "NUMBER";
        if (dataType.contains("timestamp") || dataType.contains("date") || dataType.contains("time")) return "DATE";
        if (dataType.contains("bool")) return "BOOLEAN";
        return null;
    }

    /** 目录列规范化：固定键顺序，deprecated 列强制 defaultVisible=false，空值键不写入。 */
    private static Map<String, Object> normalizeColumn(Map<String, Object> raw, String code) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("code", code);
        c.put("name", raw.get("name") == null ? code : String.valueOf(raw.get("name")));
        c.put("type", str(raw, "type").toUpperCase(Locale.ROOT));
        putIfPresent(c, "maxLength", raw.get("maxLength"));
        putIfPresent(c, "precision", raw.get("precision"));
        putIfPresent(c, "scale", raw.get("scale"));
        putIfPresent(c, "dictCode", raw.get("dictCode"));
        boolean deprecated = Boolean.TRUE.equals(raw.get("deprecated"));
        boolean visible = !deprecated && !Boolean.FALSE.equals(raw.get("defaultVisible"));
        c.put("defaultVisible", visible);
        c.put("defaultExportable", !Boolean.FALSE.equals(raw.get("defaultExportable")));
        if (deprecated) c.put("deprecated", true);
        return c;
    }

    private static void putIfPresent(Map<String, Object> target, String key, Object value) {
        if (value != null && !String.valueOf(value).isBlank()) target.put(key, value);
    }

    // ------------------------------------------------------------------ 引用检查

    private List<String> catalogRefs(long gid) {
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
        for (String type : types) refs.add("TYPE:" + type);
        return refs;
    }

    private List<String> columnRefs(long gid, String columnCode) {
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

    private void recordAudit(String filePath, Map<String, Object> result) {
        try {
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("applied", result.get("applied"));
            after.put("skipped", result.get("skipped"));
            after.put("retained", result.get("retainedCount"));
            after.put("disabled", result.get("disabledCount"));
            after.put("diff", result.get("diff"));
            auditLogService.record(null, null, null, AUDIT_EVENT, filePath, null, null,
                    null, after, "实体明细目录配置化同步（CR-016）");
        } catch (Exception e) {
            log.warn("[CR-016] 目录同步审计日志写入失败: {}", e.getMessage());
        }
    }

    // ------------------------------------------------------------------ 辅助

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> castList(Object raw) {
        return raw == null ? new ArrayList<>() : (List<Map<String, Object>>) raw;
    }

    private static String str(Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static Long longOrNull(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v == null || String.valueOf(v).isBlank()) return null;
        try {
            return Long.parseLong(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return null;
        }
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

    private record ColumnInfo(String name, String dataType, Integer charLength, Integer precision, Integer scale) {
    }
}
