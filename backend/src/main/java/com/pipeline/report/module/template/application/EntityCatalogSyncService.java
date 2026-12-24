package com.pipeline.report.module.template.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.module.template.infra.CatalogResourceRepository;
import com.pipeline.report.module.template.infra.CustomTypeRepository;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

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
 * CR-016：实体明细目录配置化同步应用服务。
 * <ul>
 *   <li>以 {@code entity-catalogs.json}（可由 {@code report.entity-catalog-path} 覆盖）为唯一权威源；</li>
 *   <li>写 {@code OOS_PC_RPT_RESOURCE} 唯一经 {@link CatalogResourceRepository}；</li>
 *   <li>写 {@code OOS_PC_RPT_CUSTOM_TYPE} 唯一经 {@link CustomTypeRepository}；</li>
 *   <li>单条目录落库使用 {@link TransactionTemplate} 短事务，文件读取与物理表探测在事务外执行。</li>
 * </ul>
 */
// @feature template-designer @rule AT89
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

    private final CatalogResourceRepository catalogResourceRepository;
    private final CustomTypeRepository customTypeRepository;
    private final AuditLogService auditLogService;
    private final TransactionTemplate transactionTemplate;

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

    /** 使用当前配置路径执行一次全量同步。 */
    // @feature template-designer @rule AT89
    public synchronized Map<String, Object> sync() {
        return syncFromPath(this.catalogPath);
    }

    /** 使用指定路径（为空时回落 classpath 默认文件）执行一次全量同步。 */
    // @feature template-designer @rule AT89
    public synchronized Map<String, Object> syncFromPath(String effectiveCatalogPath) {
        long startedAt = System.currentTimeMillis();
        Instant nowInstant = Instant.now();
        Timestamp now = Timestamp.from(nowInstant);

        List<Map<String, Object>> dbRowsBefore = catalogResourceRepository.findByKind(RESOURCE_KIND);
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
            filePath = resolveFilePath(effectiveCatalogPath);
            root = readCatalogFile(filePath);
        } catch (Exception e) {
            Map<String, Object> failed = new LinkedHashMap<>();
            failed.put("status", "FAILED");
            failed.put("syncedAt", nowInstant.toString());
            failed.put("filePath", effectiveCatalogPath == null ? "classpath:" + DEFAULT_CLASSPATH : effectiveCatalogPath);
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
            List<String> refs = catalogResourceRepository.findCatalogRefs(gid);
            if (!refs.isEmpty()) {
                if (enabledByGid.getOrDefault(gid, 1) != 1) {
                    transactionTemplate.executeWithoutResult(st ->
                            catalogResourceRepository.setEnabled(gid, RESOURCE_KIND, 1, now, MODIFIER));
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
                    transactionTemplate.executeWithoutResult(st ->
                            catalogResourceRepository.setEnabled(gid, RESOURCE_KIND, 0, now, MODIFIER));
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

    private String resolveFilePath(String effectivePath) {
        if (effectivePath == null || effectivePath.isBlank()) return "classpath:" + DEFAULT_CLASSPATH;
        String p = effectivePath.trim();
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
        Map<String, Object> root = JsonCodec.fromJson(json, new TypeReference<>() {});
        if (root == null || !(root.get("catalogs") instanceof List<?>)) {
            throw new IllegalStateException("实体目录文件缺少 catalogs 数组: " + filePath);
        }
        return root;
    }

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
        for (Map<String, Object> e : entries) {
            Map<String, Object> report = new LinkedHashMap<>();
            List<String> warnings = new ArrayList<>();
            report.put("resourceGid", longOrNull(e.get("resourceGid")));
            report.put("resourceCode", str(e, "resourceCode").toUpperCase(Locale.ROOT));
            report.put("table", str(e, "table").toUpperCase(Locale.ROOT));
            report.put("warnings", warnings);
            reports.add(report);

            List<String> errors = new ArrayList<>();
            String code = str(e, "resourceCode").toUpperCase(Locale.ROOT);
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

        Long existingGid = dbGidByCode.get(code);
        if (existingGid != null && existingGid != gid) {
            return skip(report, "库中 RESOURCE_CODE=" + code + " 已登记 RESOURCE_GID=" + existingGid
                    + "，与文件声明的 " + gid + " 不一致（主键不可静默变更）");
        }
        String gidOwner = dbCodeByGid.get(gid);
        if (gidOwner != null && !gidOwner.equals(code)) {
            return skip(report, "文件声明的 resourceGid=" + gid + " 已被库中其他目录 [" + gidOwner + "] 占用");
        }

        // 事务外探测物理表结构
        Map<String, CatalogResourceRepository.PhysicalColumnInfo> physical = catalogResourceRepository.probePhysicalTable(table);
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

        List<Map<String, Object>> existingColumns = new ArrayList<>();
        if (existingGid != null) {
            Optional<String> existingJson = catalogResourceRepository.findContractJson(existingGid, RESOURCE_KIND);
            if (existingJson.isPresent()) {
                Map<String, Object> oldContract = JsonCodec.parseMap(existingJson.get());
                existingColumns = oldContract.get("columns") instanceof List<?> l ? castList(l) : List.of();
            }
        }
        for (Map<String, Object> old : existingColumns) {
            String oldCode = str(old, "code").toUpperCase(Locale.ROOT);
            if (oldCode.isBlank() || newCodes.contains(oldCode)) continue;
            List<String> refs = catalogResourceRepository.findColumnRefs(gid, oldCode);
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
        String contractJson = JsonCodec.toJson(contract);
        String hash = JsonCodec.sha256(contract);

        // 单条目录短事务原子落库：OOS_PC_RPT_RESOURCE + OOS_PC_RPT_CUSTOM_TYPE
        boolean[] flags = transactionTemplate.execute(status -> {
            boolean resChanged;
            long actualResourceGid = gid;
            if (existingGid != null) {
                Map<String, Object> row = catalogResourceRepository
                        .findSummaryForSync(existingGid, RESOURCE_KIND).orElse(Map.of());
                boolean sameContent = hash.equals(str(row, "CONTENT_HASH"))
                        && name.equals(str(row, "RESOURCE_NAME"))
                        && table.equals(str(row, "IMPLEMENTATION_REF"))
                        && row.get("IS_ENABLED") != null && ((Number) row.get("IS_ENABLED")).intValue() == 1;
                if (sameContent) {
                    resChanged = false;
                    actualResourceGid = existingGid;
                } else {
                    CatalogResourceRepository.UpsertResult up = catalogResourceRepository.upsertResource(
                            gid, code, RESOURCE_VERSION, RESOURCE_KIND, name, table, contractJson, hash, now, MODIFIER);
                    resChanged = up.changed();
                    actualResourceGid = up.resourceGid();
                }
            } else {
                CatalogResourceRepository.UpsertResult up = catalogResourceRepository.upsertResource(
                        gid, code, RESOURCE_VERSION, RESOURCE_KIND, name, table, contractJson, hash, now, MODIFIER);
                resChanged = up.changed();
                actualResourceGid = up.resourceGid();
            }
            boolean typeChanged = customTypeRepository.upsertBuiltinEntityType(
                    typeCode, typeName, description, actualResourceGid, now, MODIFIER);
            return new boolean[]{resChanged, typeChanged};
        });
        boolean changed = flags != null && flags[0];
        boolean typeChanged = flags != null && flags[1];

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

    private void validateSoft(List<Map<String, Object>> declared,
                              Map<String, CatalogResourceRepository.PhysicalColumnInfo> physical,
                              List<String> warnings) {
        for (Map<String, Object> c : declared) {
            String col = str(c, "code").toUpperCase(Locale.ROOT);
            CatalogResourceRepository.PhysicalColumnInfo info = physical.get(col);
            if (info == null) continue;
            String type = str(c, "type").toUpperCase(Locale.ROOT);
            String physicalFamily = familyOf(info.dataType());
            String declaredFamily = "ENUM".equals(type) ? "TEXT" : type;
            if (physicalFamily != null && !physicalFamily.equals(declaredFamily)) {
                warnings.add("列 [" + col + "] 类型族不一致：目录 " + type + "，物理 " + info.dataType());
                continue;
            }
            Integer maxLength = intOrNull(c.get("maxLength"));
            if ("TEXT".equals(declaredFamily) && maxLength != null && info.charLength() != null
                    && maxLength > info.charLength()) {
                warnings.add("列 [" + col + "] maxLength " + maxLength + " 超过物理长度 " + info.charLength());
            }
            Integer precision = intOrNull(c.get("precision"));
            if ("NUMBER".equals(declaredFamily) && precision != null && info.precision() != null
                    && info.precision() > 0 && precision > info.precision()) {
                warnings.add("列 [" + col + "] precision " + precision + " 超过物理精度 " + info.precision());
            }
            Integer scale = intOrNull(c.get("scale"));
            if ("NUMBER".equals(declaredFamily) && scale != null && info.scale() != null && scale > info.scale()) {
                warnings.add("列 [" + col + "] scale " + scale + " 超过物理小数位 " + info.scale());
            }
            String dictCode = str(c, "dictCode");
            if (!dictCode.isBlank() && !catalogResourceRepository.existsEnumDict(dictCode)) {
                warnings.add("列 [" + col + "] dictCode [" + dictCode + "] 在 ENUM_DICT 中不存在");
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
}
