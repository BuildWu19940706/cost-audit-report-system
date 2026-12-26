package com.pipeline.report.module.template.infra;

import com.fasterxml.jackson.core.type.TypeReference;
import com.pipeline.report.engine.grid.HeaderAssembler;
import com.pipeline.report.module.template.domain.TemplateCheckContext;
import com.pipeline.report.module.template.facade.EntityCatalogMeta;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.jdbc.BatchQuery;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.GidCodec;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 模板定义子表仓储：唯一负责 {@code OOS_PC_RPT_TMPL_BLOCK}、{@code OOS_PC_RPT_DIM_FIELD}、
 * {@code OOS_PC_RPT_DTL_FIELD}、{@code OOS_PC_RPT_BOUND_FIELD}、{@code OOS_PC_RPT_DIM_ITEM}、
 * {@code OOS_PC_RPT_RULE}、{@code OOS_PC_RPT_FETCH_PLAN} 的 DML 写入（匹配 table_ownership.json）。
 */
// @feature template-designer @rule M03
@Repository
@RequiredArgsConstructor
public class TemplateDefinitionRepository {

    private static final Pattern ENTITY_TABLE_NAME = Pattern.compile("^OOS_PC_[A-Z0-9_]+$");

    private final JdbcTemplate jdbcTemplate;
    private final NamedParameterJdbcTemplate namedJdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;

    public record BlockMeta(String type, String storageMode) {}
    public record PresetBlockRow(long gid, long versionGid, String key, String storageMode,
                                 String blockConfig, String aggConfig) {}
    public record EnabledResourceCatalog(
            Set<String> validEnumCodes,
            Set<String> validResourceCodes,
            Map<String, Map<String, Object>> resourceContractsByCode) {}

    /** 事务外预规范化装配完成的整版写库载荷：短事务内仅执行确定性 SQL 落库。 */
    public record PreparedVersionBlocks(List<PreparedBlock> blocks) {}

    public record PreparedBlock(
            String blockKey, String blockName, String tableType, String storageMode,
            String businessType, Long resourceGid, int sortNo,
            String blockConfigJson, String aggConfigJson, String layoutJson,
            List<PreparedField> fields,
            List<PreparedDimItem> dimItems,
            List<PreparedRule> rules,
            List<PreparedFetchPlan> fetchPlans
    ) {}

    public record PreparedField(
            String fieldKey, String fieldCode, String fieldName, String dataType,
            int sortNo, String roleOrStoragePath, String physicalSchemaJson, String fieldConfigJson
    ) {}

    public record PreparedDimItem(
            String itemKey, String itemCode, int sortNo, String itemAttrJson, String cellConfigJson
    ) {}

    public record PreparedRule(
            String ruleKey, String ruleName, String rulePurpose, String targetJson,
            String expressionJson, String inputsJson, String ruleConfigJson, String aggMode, int sortNo
    ) {}

    public record PreparedFetchPlan(
            String planKey, String planName, Long resourceGid, String writeStrategy, String emptyPolicy,
            String paramsJson, String matchFieldsJson, String mappingsJson, String scopeJson,
            String planConfigJson, int isDefault
    ) {}

    public record FetchPlanRouteDetail(
            String blockKey, String planKey, Long resourceGid, String resourceCode,
            boolean resourceEnabled, String writeStrategy, String emptyPolicy, String mappingsJson
    ) {}

    public Map<Long, List<BlockMeta>> listBlockMetaByVersions(Collection<?> versionGids) {
        Map<Long, List<BlockMeta>> blocksByVersion = new HashMap<>();
        BatchQuery.forEach(namedJdbcTemplate,
                "SELECT TMPL_VERSION_GID, TABLE_TYPE, STORAGE_MODE FROM OOS_PC_RPT_TMPL_BLOCK " +
                "WHERE TMPL_VERSION_GID IN (:ids) ORDER BY TMPL_VERSION_GID, SORT_NO",
                versionGids, Map.of(),
                rs -> blocksByVersion.computeIfAbsent(rs.getLong("TMPL_VERSION_GID"), k -> new ArrayList<>())
                        .add(new BlockMeta(rs.getString("TABLE_TYPE"), rs.getString("STORAGE_MODE"))));
        return blocksByVersion;
    }

    public Map<Long, Integer> countFieldsByVersions(Collection<?> versionGids) {
        Map<Long, Integer> fieldCounts = new HashMap<>();
        for (String table : List.of("OOS_PC_RPT_DIM_FIELD", "OOS_PC_RPT_DTL_FIELD", "OOS_PC_RPT_BOUND_FIELD")) {
            BatchQuery.forEach(namedJdbcTemplate,
                    "SELECT TMPL_VERSION_GID, COUNT(1) AS CNT FROM " + table +
                    " WHERE TMPL_VERSION_GID IN (:ids) GROUP BY TMPL_VERSION_GID", versionGids, Map.of(),
                    rs -> fieldCounts.merge(rs.getLong("TMPL_VERSION_GID"), rs.getInt("CNT"), Integer::sum));
        }
        return fieldCounts;
    }

    public Map<Long, Integer> countBindingsByTemplates(Collection<?> tmplGids) {
        Map<Long, Integer> out = new HashMap<>();
        BatchQuery.forEach(namedJdbcTemplate,
                "SELECT v.TMPL_GID, COUNT(1) AS CNT FROM OOS_PC_RPT_TASK_BINDING b " +
                "JOIN OOS_PC_RPT_TMPL_VERSION v ON b.TMPL_VERSION_GID = v.TMPL_VERSION_GID " +
                "WHERE v.TMPL_GID IN (:ids) GROUP BY v.TMPL_GID",
                tmplGids, Map.of(),
                rs -> out.put(rs.getLong("TMPL_GID"), rs.getInt("CNT")));
        return out;
    }

    public Map<Long, Integer> countProfileRefsByTemplates(Collection<?> tmplGids) {
        Map<Long, Integer> out = new HashMap<>();
        BatchQuery.forEach(namedJdbcTemplate,
                "SELECT TMPL_GID, COUNT(1) AS CNT FROM OOS_PC_RPT_FETCH_PROFILE_ITEM " +
                "WHERE TMPL_GID IN (:ids) GROUP BY TMPL_GID",
                tmplGids, Map.of(),
                rs -> out.put(rs.getLong("TMPL_GID"), rs.getInt("CNT")));
        return out;
    }

    public List<String> findBlockTableTypes(Long tmplVersionGid) {
        return jdbcTemplate.queryForList(
                "SELECT TABLE_TYPE FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ?",
                String.class, tmplVersionGid);
    }

    public List<String> findBoundMaterialNames(Long tmplGid) {
        return jdbcTemplate.query(
                "SELECT b.SOURCE_INDEX_GID, idx.PRJ_NAME, idx.COST_MONITOR_ID FROM OOS_PC_RPT_TASK_BINDING b " +
                "JOIN OOS_PC_RPT_TMPL_VERSION v ON b.TMPL_VERSION_GID = v.TMPL_VERSION_GID " +
                "LEFT JOIN OOS_PC_SOURCE_INDEX idx ON idx.SOURCE_INDEX_GID = b.SOURCE_INDEX_GID " +
                "WHERE v.TMPL_GID = ? ORDER BY idx.COST_MONITOR_ID",
                (rs, i) -> {
                    String name = rs.getString("PRJ_NAME");
                    if (name != null && !name.isBlank()) return name.trim();
                    String code = rs.getString("COST_MONITOR_ID");
                    return code != null && !code.isBlank() ? "资料 " + code.trim() : "资料#" + rs.getLong("SOURCE_INDEX_GID");
                }, tmplGid);
    }

    public List<String> findFetchProfileReferrers(Long tmplGid) {
        return jdbcTemplate.query(
                "SELECT i.PROFILE_GID, i.BLOCK_KEY, p.PROFILE_NAME FROM OOS_PC_RPT_FETCH_PROFILE_ITEM i " +
                "LEFT JOIN OOS_PC_RPT_FETCH_PROFILE p ON p.PROFILE_GID = i.PROFILE_GID " +
                "WHERE i.TMPL_GID = ? ORDER BY i.BLOCK_KEY",
                (rs, i) -> {
                    String name = rs.getString("PROFILE_NAME");
                    String label = name != null && !name.isBlank() ? name.trim() : "取数方案#" + rs.getLong("PROFILE_GID");
                    String blockKey = rs.getString("BLOCK_KEY");
                    return blockKey != null && !blockKey.isBlank() ? label + "（块 " + blockKey.trim() + "）" : label;
                }, tmplGid);
    }

    public List<String> findFetchProfileReferrersForPlan(Long tmplGid, String blockKey, String planKey) {
        return jdbcTemplate.query(
                "SELECT p.PROFILE_GID, p.PROFILE_NAME, i.BLOCK_KEY " +
                "FROM OOS_PC_RPT_FETCH_PROFILE_ITEM i " +
                "LEFT JOIN OOS_PC_RPT_FETCH_PROFILE p ON p.PROFILE_GID = i.PROFILE_GID " +
                "WHERE i.TMPL_GID = ? AND i.BLOCK_KEY = ? AND i.PLAN_KEY = ? ORDER BY i.PROFILE_GID",
                (rs, i) -> {
                    String name = rs.getString("PROFILE_NAME");
                    String label = name != null && !name.isBlank() ? name.trim() : "取数方案#" + rs.getLong("PROFILE_GID");
                    String bk = rs.getString("BLOCK_KEY");
                    return bk != null && !bk.isBlank() ? label + "（块 " + bk.trim() + "）" : label;
                }, tmplGid, blockKey, planKey);
    }

    public List<TemplateCheckContext.RoutedFetchPlanRef> findRoutedFetchPlansByTemplate(Long tmplGid) {
        return jdbcTemplate.query(
                "SELECT i.BLOCK_KEY, i.PLAN_KEY, p.PROFILE_GID, p.PROFILE_NAME " +
                "FROM OOS_PC_RPT_FETCH_PROFILE_ITEM i " +
                "LEFT JOIN OOS_PC_RPT_FETCH_PROFILE p ON p.PROFILE_GID = i.PROFILE_GID " +
                "WHERE i.TMPL_GID = ? ORDER BY i.BLOCK_KEY, i.PLAN_KEY, i.PROFILE_GID",
                (rs, i) -> new TemplateCheckContext.RoutedFetchPlanRef(
                        rs.getLong("PROFILE_GID"),
                        rs.getString("PROFILE_NAME"),
                        rs.getString("BLOCK_KEY"),
                        rs.getString("PLAN_KEY")
                ), tmplGid);
    }

    public List<Map<String, String>> listFetchPlanKeys(Long verGid) {
        return jdbcTemplate.query(
                "SELECT BLOCK_KEY, PLAN_KEY FROM OOS_PC_RPT_FETCH_PLAN WHERE TMPL_VERSION_GID = ?",
                (rs, i) -> Map.of("blockKey", rs.getString("BLOCK_KEY"), "planKey", rs.getString("PLAN_KEY")),
                verGid);
    }

    /** 读取指定版本全部取数规则的路由关键指纹（含关联接口资源启用态、策略与映射）。 */
    public List<FetchPlanRouteDetail> listFetchPlanRouteDetails(Long verGid) {
        return jdbcTemplate.query(
                "SELECT p.BLOCK_KEY, p.PLAN_KEY, p.RESOURCE_GID, r.RESOURCE_CODE, r.IS_ENABLED, " +
                "p.WRITE_STRATEGY, p.EMPTY_POLICY, p.MAPPINGS_JSON " +
                "FROM OOS_PC_RPT_FETCH_PLAN p LEFT JOIN OOS_PC_RPT_RESOURCE r ON p.RESOURCE_GID = r.RESOURCE_GID " +
                "WHERE p.TMPL_VERSION_GID = ? ORDER BY p.BLOCK_KEY, p.PLAN_KEY",
                (rs, i) -> new FetchPlanRouteDetail(
                        rs.getString("BLOCK_KEY"),
                        rs.getString("PLAN_KEY"),
                        rs.getObject("RESOURCE_GID") != null ? rs.getLong("RESOURCE_GID") : null,
                        rs.getString("RESOURCE_CODE"),
                        rs.getObject("IS_ENABLED") != null && rs.getInt("IS_ENABLED") == 1,
                        rs.getString("WRITE_STRATEGY"),
                        rs.getString("EMPTY_POLICY"),
                        rs.getString("MAPPINGS_JSON")
                ), verGid);
    }

    public boolean existsBlock(Long verGid, String blockKey) {
        Integer cnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ?",
                Integer.class, verGid, blockKey);
        return cnt != null && cnt > 0;
    }

    public boolean existsFetchPlan(Long verGid, String blockKey, String planKey) {
        Integer cnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_FETCH_PLAN WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? AND PLAN_KEY = ?",
                Integer.class, verGid, blockKey, planKey);
        return cnt != null && cnt > 0;
    }

    public Map<Long, List<String>> findExternalTemplateRefs() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT t.TMPL_NAME, r.RULE_KEY, r.RULE_NAME, r.EXPRESSION_JSON FROM OOS_PC_RPT_RULE r " +
                "JOIN OOS_PC_RPT_TMPL_VERSION v ON v.TMPL_VERSION_GID = r.TMPL_VERSION_GID " +
                "JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID " +
                "WHERE r.EXPRESSION_JSON IS NOT NULL");
        Map<Long, Map<String, String>> refs = new HashMap<>();
        for (Map<String, Object> row : rows) {
            Object json = row.get("EXPRESSION_JSON");
            if (json == null || json.toString().isBlank()) continue;
            Map<String, Object> expr;
            try {
                expr = JsonCodec.parseMap(json.toString());
            } catch (RuntimeException ignored) {
                continue;
            }
            if (!(expr.get("sources") instanceof List<?> sources)) continue;
            Set<Long> seen = new HashSet<>();
            String ruleIdentity = describeRuleIdentity(row);
            String consumer = describeConsumer(row);
            for (Object sObj : sources) {
                if (!(sObj instanceof Map<?, ?> sm) || !"EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))) continue;
                Object gidObj = sm.get("sourceTmplGid");
                if (gidObj == null || gidObj.toString().isBlank()) continue;
                long gid;
                try {
                    gid = Long.parseLong(gidObj.toString().trim());
                } catch (NumberFormatException ignored) {
                    continue;
                }
                if (seen.add(gid)) {
                    refs.computeIfAbsent(gid, k -> new LinkedHashMap<>()).putIfAbsent(ruleIdentity, consumer);
                }
            }
        }
        Map<Long, List<String>> consumersByTemplate = new HashMap<>();
        refs.forEach((gid, byRule) -> consumersByTemplate.put(gid, new ArrayList<>(byRule.values())));
        return consumersByTemplate;
    }

    public Set<Long> findPublishedExternalTargets(Long tmplGid) {
        List<Long> latestVers = jdbcTemplate.queryForList(
                "SELECT LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ? AND LATEST_VERSION_GID IS NOT NULL",
                Long.class, tmplGid);
        if (latestVers.isEmpty()) return Set.of();
        List<String> exprJsons = jdbcTemplate.queryForList(
                "SELECT EXPRESSION_JSON FROM OOS_PC_RPT_RULE WHERE TMPL_VERSION_GID = ?",
                String.class, latestVers.get(0));
        Set<Long> out = new LinkedHashSet<>();
        for (String ej : exprJsons) {
            Map<String, Object> expr = JsonCodec.parseMap(ej);
            if (expr.get("sources") instanceof List<?> srcs) {
                for (Object sObj : srcs) {
                    if (sObj instanceof Map<?, ?> sm && "EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))
                            && sm.get("sourceTmplGid") != null && !sm.get("sourceTmplGid").toString().isBlank()) {
                        out.add(Long.parseLong(sm.get("sourceTmplGid").toString().trim()));
                    }
                }
            }
        }
        return out;
    }

    public EnabledResourceCatalog loadEnabledResources() {
        Set<String> validEnumCodes = new HashSet<>();
        Set<String> validResourceCodes = new HashSet<>();
        Map<String, Map<String, Object>> resourceContractsByCode = new LinkedHashMap<>();
        for (Map<String, Object> rr : jdbcTemplate.queryForList(
                "SELECT RESOURCE_CODE, RESOURCE_KIND, CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE IS_ENABLED = 1")) {
            String rc = String.valueOf(rr.get("RESOURCE_CODE"));
            validResourceCodes.add(rc);
            Map<String, Object> c = JsonCodec.parseMap(rr.get("CONTRACT_JSON"));
            Map<String, Object> contract = new LinkedHashMap<>(c);
            contract.put("resourceKind", rr.get("RESOURCE_KIND"));
            resourceContractsByCode.put(rc, contract);
            if ("ENUM_DICT".equals(rr.get("RESOURCE_KIND"))) {
                validEnumCodes.add(rc);
                if (c.get("aliases") instanceof List<?> als) {
                    for (Object a : als) {
                        if (a != null) validEnumCodes.add(a.toString());
                    }
                }
            }
        }
        return new EnabledResourceCatalog(validEnumCodes, validResourceCodes, resourceContractsByCode);
    }

    public List<EntityCatalogMeta> listEntityDataCatalogs() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT RESOURCE_GID, RESOURCE_CODE, IMPLEMENTATION_REF, CONTRACT_JSON, IS_ENABLED " +
                "FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_KIND = 'ENTITY_CATALOG' ORDER BY RESOURCE_GID");
        Map<String, EntityCatalogMeta> byTable = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            EntityCatalogMeta catalog = toEntityCatalogMeta(row);
            if (catalog == null || !ENTITY_TABLE_NAME.matcher(catalog.table()).matches()) continue;
            byTable.putIfAbsent(catalog.table(), catalog);
        }
        return List.copyOf(byTable.values());
    }

    public Optional<EntityCatalogMeta> findEntityCatalogByGid(Long resourceGid) {
        if (resourceGid == null) return Optional.empty();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT RESOURCE_GID, RESOURCE_CODE, IMPLEMENTATION_REF, CONTRACT_JSON, IS_ENABLED " +
                "FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = ? AND RESOURCE_KIND = 'ENTITY_CATALOG'",
                resourceGid);
        return rows.isEmpty() ? Optional.empty() : Optional.of(toEntityCatalogMeta(rows.get(0)));
    }

    public Optional<EntityCatalogMeta> findEntityCatalogByTable(String table) {
        if (table == null || table.isBlank()) return Optional.empty();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT RESOURCE_GID, RESOURCE_CODE, IMPLEMENTATION_REF, CONTRACT_JSON, IS_ENABLED " +
                "FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_KIND = 'ENTITY_CATALOG' " +
                "AND UPPER(IMPLEMENTATION_REF) = ? ORDER BY IS_ENABLED DESC, RESOURCE_GID ASC LIMIT 1",
                table.trim().toUpperCase(Locale.ROOT));
        return rows.isEmpty() ? Optional.empty() : Optional.of(toEntityCatalogMeta(rows.get(0)));
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> loadEntityCatalogFields(Long resourceGid, String businessType) {
        Long catalogGid = resolveEntityCatalogGid(resourceGid, businessType);
        if (catalogGid == null) {
            throw new BizException("CONTEXT_MISMATCH", "实体数据块未绑定实体目录（resourceGid/businessType 均未识别）");
        }
        EntityCatalogMeta catalog = findEntityCatalogByGid(catalogGid)
                .orElseThrow(() -> new BizException("CONTEXT_MISMATCH", "实体目录不存在: " + catalogGid));
        if (!catalog.enabled()) {
            throw new BizException("ENTITY_CATALOG_DISABLED", "实体目录已禁用（IS_ENABLED=0），不可新建模板或保存: " + catalogGid);
        }
        List<Map<String, Object>> fields = new ArrayList<>();
        for (Map<String, Object> c : catalog.columns()) {
            String code = String.valueOf(c.get("code")).toUpperCase(Locale.ROOT);
            boolean visible = c.get("defaultVisible") == null || Boolean.TRUE.equals(c.get("defaultVisible"));
            boolean exportable = c.get("defaultExportable") == null || Boolean.TRUE.equals(c.get("defaultExportable"));
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("fieldKey", "FK_ENT_" + code);
            f.put("fieldCode", code);
            f.put("fieldName", c.getOrDefault("name", code));
            f.put("dataType", c.getOrDefault("type", "TEXT"));
            f.put("storagePath", code);
            f.put("catalogCode", code);
            f.put("dictCode", c.get("dictCode"));
            f.put("maxLength", c.get("maxLength"));
            f.put("precision", c.get("precision"));
            f.put("scale", c.get("scale"));
            f.put("visible", visible);
            f.put("editable", true);
            f.put("exportable", exportable);
            f.put("physicalLocked", true);
            fields.add(f);
        }
        return fields;
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> loadBlocks(Long tmplVersionGid) {
        return jdbcTemplate.query(
                "SELECT TMPL_BLOCK_GID, BLOCK_KEY, BLOCK_NAME, TABLE_TYPE, STORAGE_MODE, BUSINESS_TYPE, " +
                "RESOURCE_GID, SORT_NO, BLOCK_CONFIG_JSON, AGG_CONFIG_JSON, LAYOUT_JSON " +
                "FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ? ORDER BY SORT_NO, TMPL_BLOCK_GID",
                (rs, i) -> {
                    String bKey = rs.getString("BLOCK_KEY");
                    String tableType = rs.getString("TABLE_TYPE");
                    String storageMode = rs.getString("STORAGE_MODE");
                    Map<String, Object> blkCfg = JsonCodec.parseMap(rs.getString("BLOCK_CONFIG_JSON"));
                    Map<String, Object> b = new LinkedHashMap<>();
                    b.put("tmplBlockGid", rs.getLong("TMPL_BLOCK_GID"));
                    b.put("blockKey", bKey);
                    b.put("blockName", rs.getString("BLOCK_NAME"));
                    b.put("tableType", tableType);
                    b.put("storageMode", storageMode);
                    b.put("businessType", rs.getString("BUSINESS_TYPE"));
                    b.put("resourceGid", rs.getObject("RESOURCE_GID") != null ? rs.getLong("RESOURCE_GID") : null);
                    b.put("sortNo", rs.getInt("SORT_NO"));
                    b.put("matchFields", blkCfg.getOrDefault("matchFields", List.of()));
                    Map<String, Object> reportInfoMap = blkCfg.get("reportInfo") instanceof Map<?, ?> rm
                            ? new LinkedHashMap<>((Map<String, Object>) rm) : new LinkedHashMap<>();
                    boolean isPresetTable = Boolean.TRUE.equals(reportInfoMap.get("presetTable"));
                    Map<String, Object> aggMap = new LinkedHashMap<>(JsonCodec.parseMap(rs.getString("AGG_CONFIG_JSON")));
                    aggMap.put("forbidden", isPresetTable);
                    if (isPresetTable) {
                        aggMap.put("enabled", false);
                    }
                    b.put("unitAggregation", aggMap);
                    b.put("reportInfo", reportInfoMap);
                    Map<String, Object> loadedQueryCfg = blkCfg.get("queryConfig") instanceof Map<?, ?> rawQc
                            ? new LinkedHashMap<>((Map<String, Object>) rawQc)
                            : new LinkedHashMap<>(defaultQueryConfig(tableType));
                    if ("DETAIL".equals(tableType)) {
                        normalizeDetailQueryConfig(loadedQueryCfg);
                    }
                    b.put("queryConfig", loadedQueryCfg);
                    b.put("queryInterface", blkCfg.getOrDefault("queryInterface", Map.of(
                            "resourceCode", "",
                            "paramMappings", List.of(),
                            "resultMappings", List.of()
                    )));
                    b.put("layout", JsonCodec.parseMap(rs.getString("LAYOUT_JSON")));

                    List<Map<String, Object>> fields = loadBlockFields(tmplVersionGid, bKey, tableType, storageMode);
                    b.put("fields", fields);
                    b.put("assembledHeader", HeaderAssembler.assemble(fields, false));
                    b.put("exportHeader", HeaderAssembler.assemble(fields, true));
                    if ("DIMENSION".equals(tableType)) {
                        b.put("items", loadDimItems(tmplVersionGid, bKey));
                    } else {
                        b.put("items", List.of());
                    }
                    b.put("rules", loadRules(tmplVersionGid, bKey));
                    b.put("fetchPlans", loadFetchPlans(tmplVersionGid, bKey));
                    return b;
                }, tmplVersionGid);
    }

    public List<Map<String, Object>> loadBlockFields(Long verGid, String blockKey, String tableType, String storageMode) {
        String sql;
        if ("DIMENSION".equals(tableType)) {
            sql = "SELECT FIELD_KEY, FIELD_CODE, FIELD_NAME, DATA_TYPE, SORT_NO, FIELD_ROLE AS ROLE_OR_PATH, FIELD_CONFIG_JSON " +
                  "FROM OOS_PC_RPT_DIM_FIELD WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? ORDER BY SORT_NO";
        } else if ("DTL_JSON".equals(storageMode)) {
            sql = "SELECT FIELD_KEY, FIELD_CODE, FIELD_NAME, DATA_TYPE, SORT_NO, NULL AS ROLE_OR_PATH, FIELD_CONFIG_JSON " +
                  "FROM OOS_PC_RPT_DTL_FIELD WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? ORDER BY SORT_NO";
        } else {
            sql = "SELECT FIELD_KEY, FIELD_CODE, FIELD_NAME, DATA_TYPE, SORT_NO, STORAGE_PATH AS ROLE_OR_PATH, FIELD_CONFIG_JSON " +
                  "FROM OOS_PC_RPT_BOUND_FIELD WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? ORDER BY SORT_NO";
        }
        return jdbcTemplate.query(sql, (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("fieldKey", rs.getString("FIELD_KEY"));
            m.put("fieldCode", rs.getString("FIELD_CODE"));
            m.put("fieldName", rs.getString("FIELD_NAME"));
            m.put("dataType", rs.getString("DATA_TYPE"));
            m.put("sortNo", rs.getInt("SORT_NO"));
            if ("DIMENSION".equals(tableType)) {
                m.put("role", rs.getString("ROLE_OR_PATH"));
            } else if (!"DTL_JSON".equals(storageMode)) {
                m.put("storagePath", rs.getString("ROLE_OR_PATH"));
                m.put("physicalLocked", true);
            }
            m.putAll(JsonCodec.parseMap(rs.getString("FIELD_CONFIG_JSON")));
            return m;
        }, verGid, blockKey);
    }

    public List<Map<String, Object>> loadDimItems(Long verGid, String blockKey) {
        return jdbcTemplate.query(
                "SELECT ITEM_KEY, ITEM_CODE, SORT_NO, ITEM_ATTR_JSON, CELL_CONFIG_JSON " +
                "FROM OOS_PC_RPT_DIM_ITEM WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? ORDER BY SORT_NO",
                (rs, i) -> {
                    Map<String, Object> attrs = JsonCodec.parseMap(rs.getString("ITEM_ATTR_JSON"));
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("itemKey", rs.getString("ITEM_KEY"));
                    m.put("itemCode", rs.getString("ITEM_CODE"));
                    m.put("itemName", attrs.getOrDefault("itemName", ""));
                    m.put("sortNo", rs.getInt("SORT_NO"));
                    m.put("attrs", attrs);
                    m.put("cellConfig", JsonCodec.parseMap(rs.getString("CELL_CONFIG_JSON")));
                    return m;
                }, verGid, blockKey);
    }

    public List<Map<String, Object>> loadRules(Long verGid, String blockKey) {
        return jdbcTemplate.query(
                "SELECT RULE_GID, RULE_KEY, RULE_NAME, RULE_PURPOSE, TARGET_JSON, EXPRESSION_JSON, " +
                "INPUTS_JSON, AGGREGATION_MODE, RULE_CONFIG_JSON, SORT_NO " +
                "FROM OOS_PC_RPT_RULE WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? ORDER BY SORT_NO",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("ruleGid", rs.getLong("RULE_GID"));
                    m.put("ruleKey", rs.getString("RULE_KEY"));
                    m.put("ruleName", rs.getString("RULE_NAME"));
                    m.put("rulePurpose", rs.getString("RULE_PURPOSE"));
                    m.put("target", JsonCodec.parseMap(rs.getString("TARGET_JSON")));
                    m.put("expression", JsonCodec.parseMap(rs.getString("EXPRESSION_JSON")));
                    m.put("sourceFilters", JsonCodec.fromJson(rs.getString("INPUTS_JSON"), new TypeReference<List<Map<String, Object>>>() {}));
                    m.put("aggPhase", rs.getString("AGGREGATION_MODE"));
                    m.put("config", JsonCodec.parseMap(rs.getString("RULE_CONFIG_JSON")));
                    m.put("sortNo", rs.getInt("SORT_NO"));
                    return m;
                }, verGid, blockKey);
    }

    public List<Map<String, Object>> loadFetchPlans(Long verGid, String blockKey) {
        return jdbcTemplate.query(
                "SELECT p.FETCH_PLAN_GID, p.PLAN_KEY, p.PLAN_NAME, p.RESOURCE_GID, r.RESOURCE_CODE, r.RESOURCE_NAME, " +
                "p.WRITE_STRATEGY, p.EMPTY_POLICY, p.IS_DEFAULT, p.PARAMS_JSON, p.MATCH_FIELDS_JSON, p.MAPPINGS_JSON, p.SCOPE_JSON, p.PLAN_CONFIG_JSON " +
                "FROM OOS_PC_RPT_FETCH_PLAN p LEFT JOIN OOS_PC_RPT_RESOURCE r ON p.RESOURCE_GID = r.RESOURCE_GID " +
                "WHERE p.TMPL_VERSION_GID = ? AND p.BLOCK_KEY = ? ORDER BY p.IS_DEFAULT DESC, p.FETCH_PLAN_GID",
                (rs, i) -> {
                    Map<String, Object> planCfg = JsonCodec.parseMap(rs.getString("PLAN_CONFIG_JSON"));
                    Map<String, Object> scopeObj = JsonCodec.parseMap(rs.getString("SCOPE_JSON"));
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("fetchPlanGid", rs.getLong("FETCH_PLAN_GID"));
                    m.put("planKey", rs.getString("PLAN_KEY"));
                    m.put("planName", rs.getString("PLAN_NAME"));
                    m.put("resourceGid", rs.getLong("RESOURCE_GID"));
                    m.put("resourceCode", rs.getString("RESOURCE_CODE"));
                    m.put("resourceName", rs.getString("RESOURCE_NAME"));
                    m.put("writeStrategy", rs.getString("WRITE_STRATEGY"));
                    m.put("emptyPolicy", rs.getString("EMPTY_POLICY"));
                    m.put("sourceType", planCfg.getOrDefault("sourceType", "MID_API"));
                    m.put("pageSize", planCfg.getOrDefault("pageSize", 500));
                    m.put("paramMappings", planCfg.getOrDefault("paramMappings", List.of()));
                    m.put("isDefault", rs.getInt("IS_DEFAULT") == 1);
                    m.put("scopeMode", scopeObj.getOrDefault("scopeMode", "ALL"));
                    m.put("scopeFilters", scopeObj.getOrDefault("scopeFilters", List.of()));
                    m.put("params", JsonCodec.parseMap(rs.getString("PARAMS_JSON")));
                    m.put("keyFields", JsonCodec.fromJson(rs.getString("MATCH_FIELDS_JSON"), new TypeReference<List<String>>() {}));
                    m.put("mappings", JsonCodec.fromJson(rs.getString("MAPPINGS_JSON"), new TypeReference<List<Map<String, Object>>>() {}));
                    return m;
                }, verGid, blockKey);
    }

    public void deleteVersionContent(Long tmplVersionGid) {
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_FETCH_PLAN WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_RULE WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_DIM_ITEM WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_DIM_FIELD WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_DTL_FIELD WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_BOUND_FIELD WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
    }

    /**
     * 事务外规范化装配：完成实体目录对齐、字段/项目/规则/取数规则校验与全部 JSON 序列化，
     * 产出确定性 {@link PreparedVersionBlocks}，供短事务纯 SQL 落库使用。
     */
    // @feature template-designer @rule AT88
    @SuppressWarnings("unchecked")
    public PreparedVersionBlocks prepareVersionBlocks(List<Map<String, Object>> blocks) {
        List<PreparedBlock> preparedBlocks = new ArrayList<>(blocks.size());
        int sortNo = 1;
        for (Map<String, Object> b : blocks) {
            String blockKey = b.get("blockKey") != null && !b.get("blockKey").toString().isBlank()
                    ? b.get("blockKey").toString().trim() : ("BLK_" + sortNo);
            String blockName = b.get("blockName") != null ? b.get("blockName").toString() : blockKey;
            String tableType = b.get("tableType") != null ? b.get("tableType").toString() : "DIMENSION";
            String storageMode = b.get("storageMode") != null ? b.get("storageMode").toString()
                    : ("DIMENSION".equals(tableType) ? "DIM_JSON" : ("QUERY".equals(tableType) ? "QUERY_ONLY" : "DTL_JSON"));
            String businessType = b.get("businessType") != null ? b.get("businessType").toString() : tableType;
            Long resourceGid = b.get("resourceGid") != null && !b.get("resourceGid").toString().isBlank()
                    ? Long.parseLong(b.get("resourceGid").toString()) : null;

            Object mfObj = b.get("matchFields");
            List<String> matchFields = mfObj instanceof List<?> l
                    ? l.stream().map(Object::toString).toList() : List.of();

            Map<String, Object> blkCfg = new LinkedHashMap<>();
            blkCfg.put("matchFields", matchFields);
            blkCfg.put("reportInfo", normalizeReportInfo(tableType, b.get("reportInfo")));
            if (b.get("queryConfig") instanceof Map<?, ?> qcMap) {
                Map<String, Object> qc = new LinkedHashMap<>();
                qcMap.forEach((k, v) -> qc.put(String.valueOf(k), v));
                normalizeBlockQueryConfig(tableType, qc);
                blkCfg.put("queryConfig", qc);
            } else if ("DETAIL".equals(tableType)) {
                Map<String, Object> qc = new LinkedHashMap<>(defaultQueryConfig(tableType));
                normalizeBlockQueryConfig(tableType, qc);
                blkCfg.put("queryConfig", qc);
            } else if ("DIMENSION".equals(tableType)) {
                Map<String, Object> qc = new LinkedHashMap<>(defaultQueryConfig(tableType));
                normalizeBlockQueryConfig(tableType, qc);
                blkCfg.put("queryConfig", qc);
            }
            if (b.get("queryInterface") != null) {
                blkCfg.put("queryInterface", b.get("queryInterface"));
            }

            Map<String, Object> aggCfg = b.get("unitAggregation") instanceof Map<?, ?> am
                    ? new LinkedHashMap<>((Map<String, Object>) am) : new LinkedHashMap<>(Map.of("enabled", false));
            boolean isPresetBlk = b.get("reportInfo") instanceof Map<?, ?> rm && Boolean.TRUE.equals(rm.get("presetTable"));
            aggCfg.put("forbidden", isPresetBlk);

            List<Map<String, Object>> rawFields = (List<Map<String, Object>>) b.getOrDefault("fields", List.of());
            List<PreparedField> preparedFields = prepareBlockFields(tableType, storageMode, resourceGid, businessType, rawFields);

            List<PreparedDimItem> preparedItems = "DIMENSION".equals(tableType)
                    ? prepareDimItems((List<Map<String, Object>>) b.getOrDefault("items", List.of()))
                    : List.of();
            List<PreparedRule> preparedRules = prepareRules((List<Map<String, Object>>) b.getOrDefault("rules", List.of()));
            List<PreparedFetchPlan> preparedPlans = prepareFetchPlans(
                    blockKey, (List<Map<String, Object>>) b.getOrDefault("fetchPlans", List.of()));

            preparedBlocks.add(new PreparedBlock(
                    blockKey, blockName, tableType, storageMode, businessType, resourceGid, sortNo++,
                    JsonCodec.toJson(blkCfg),
                    JsonCodec.toJson(aggCfg),
                    JsonCodec.toJson(b.getOrDefault("layout", Map.of())),
                    preparedFields, preparedItems, preparedRules, preparedPlans
            ));
        }
        return new PreparedVersionBlocks(List.copyOf(preparedBlocks));
    }

    /**
     * 短事务纯 SQL 落库：仅基于事务外预装配好的 {@link PreparedVersionBlocks} 执行确定性
     * {@code DELETE} 与 {@code INSERT}，不在持锁事务内执行规范化、实体目录查询或 JSON 序列化。
     */
    // @feature template-designer @rule AT88
    public void replaceVersionBlocks(Long tmplVersionGid, PreparedVersionBlocks prepared, String user, Timestamp now) {
        deleteVersionContent(tmplVersionGid);
        for (PreparedBlock pb : prepared.blocks()) {
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_TMPL_BLOCK (TMPL_BLOCK_GID, TMPL_VERSION_GID, BLOCK_KEY, BLOCK_NAME, " +
                    "TABLE_TYPE, STORAGE_MODE, BUSINESS_TYPE, RESOURCE_GID, SORT_NO, BLOCK_CONFIG_JSON, " +
                    "AGG_CONFIG_JSON, LAYOUT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), tmplVersionGid, pb.blockKey(), pb.blockName(), pb.tableType(),
                    pb.storageMode(), pb.businessType(), pb.resourceGid(), pb.sortNo(),
                    pb.blockConfigJson(), pb.aggConfigJson(), pb.layoutJson(), now, user, now, user);

            insertPreparedFields(tmplVersionGid, pb, user, now);
            insertPreparedDimItems(tmplVersionGid, pb, user, now);
            insertPreparedRules(tmplVersionGid, pb, user, now);
            insertPreparedFetchPlans(tmplVersionGid, pb, user, now);
        }
    }

    public void writeVersionBlocks(Long tmplVersionGid, List<Map<String, Object>> blocks, String user, Timestamp now) {
        replaceVersionBlocks(tmplVersionGid, prepareVersionBlocks(blocks), user, now);
    }

    private List<PreparedField> prepareBlockFields(String tableType, String storageMode, Long resourceGid,
                                                   String businessType, List<Map<String, Object>> fields) {
        if ("ENTITY".equals(storageMode)) {
            fields = normalizeEntityFields(resourceGid, businessType, fields);
        }
        List<PreparedField> out = new ArrayList<>(fields.size());
        int sortNo = 1;
        for (Map<String, Object> f : fields) {
            String fieldKey = f.get("fieldKey") != null && !f.get("fieldKey").toString().isBlank()
                    ? f.get("fieldKey").toString() : ("FK_" + UUID.randomUUID().toString().substring(0, 8));
            String fieldCode = reqString(f, "fieldCode", "字段编码不能为空");
            String fieldName = f.get("fieldName") != null ? f.get("fieldName").toString() : fieldCode;
            String dataType = f.get("dataType") != null ? f.get("dataType").toString() : "TEXT";

            Map<String, Object> constraint = new LinkedHashMap<>();
            if (f.get("maxLength") != null) constraint.put("maxLength", f.get("maxLength"));
            if (f.get("precision") != null) constraint.put("precision", f.get("precision"));
            if (f.get("scale") != null) constraint.put("scale", f.get("scale"));
            if (f.get("saveScale") != null) constraint.put("saveScale", f.get("saveScale"));
            if (f.get("dictCode") != null) constraint.put("dictCode", f.get("dictCode"));
            if (f.get("enumCode") != null) constraint.put("enumCode", f.get("enumCode"));
            if (f.get("required") != null) constraint.put("required", f.get("required"));
            if (f.get("defaultValue") != null) constraint.put("defaultValue", f.get("defaultValue"));
            if (f.get("role") != null) constraint.put("role", f.get("role"));
            if (f.get("minValue") != null) constraint.put("minValue", f.get("minValue"));
            if (f.get("maxValue") != null) constraint.put("maxValue", f.get("maxValue"));
            if (f.get("dateFormat") != null) constraint.put("dateFormat", f.get("dateFormat"));
            if (f.get("defaultPurpose") != null) constraint.put("defaultPurpose", f.get("defaultPurpose"));
            if (f.get("fixedItem") != null) constraint.put("fixedItem", f.get("fixedItem"));

            Map<String, Object> display = new LinkedHashMap<>();
            display.put("headerPath", f.getOrDefault("headerPath", ""));
            display.put("visible", f.getOrDefault("visible", true));
            display.put("editable", f.getOrDefault("editable", !Boolean.TRUE.equals(f.get("readonly"))));
            display.put("readonly", f.getOrDefault("readonly", Boolean.FALSE.equals(f.get("editable"))));
            display.put("exportable", f.getOrDefault("exportable", true));
            display.put("queryable", f.getOrDefault("queryable", false));
            display.put("queryMode", normalizeQueryMode(f.get("queryMode")));
            display.put("displayFormat", f.getOrDefault("displayFormat", "PLAIN"));
            display.put("displayScale", f.getOrDefault("displayScale", 2));
            display.put("unit", f.getOrDefault("unit", ""));
            display.put("formulaOverridable", f.getOrDefault("formulaOverridable", false));

            Map<String, Object> fieldConfig = new LinkedHashMap<>();
            fieldConfig.putAll(constraint);
            fieldConfig.putAll(display);

            String roleOrPath = "DIMENSION".equals(tableType)
                    ? (f.get("role") != null ? f.get("role").toString() : "DATA")
                    : ("DTL_JSON".equals(storageMode) ? null
                    : (f.get("storagePath") != null ? f.get("storagePath").toString() : fieldCode));

            out.add(new PreparedField(
                    fieldKey, fieldCode, fieldName, dataType, sortNo++, roleOrPath,
                    JsonCodec.toJson(constraint), JsonCodec.toJson(fieldConfig)
            ));
        }
        return List.copyOf(out);
    }

    private List<PreparedDimItem> prepareDimItems(List<Map<String, Object>> items) {
        List<PreparedDimItem> out = new ArrayList<>(items.size());
        int sortNo = 1;
        for (Map<String, Object> it : items) {
            String itemKey = it.get("itemKey") != null && !it.get("itemKey").toString().isBlank()
                    ? it.get("itemKey").toString() : ("IK_" + UUID.randomUUID().toString().substring(0, 8));
            String itemCode = reqString(it, "itemCode", "项目编码不能为空");
            Map<String, Object> attrs = new LinkedHashMap<>();
            if (it.get("attrs") instanceof Map<?, ?> m) {
                m.forEach((k, v) -> attrs.put(String.valueOf(k), v));
            }
            if (it.get("itemName") != null) {
                attrs.put("itemName", it.get("itemName"));
            }
            attrs.remove("itemCode");
            out.add(new PreparedDimItem(
                    itemKey, itemCode, sortNo++,
                    JsonCodec.toJson(attrs),
                    JsonCodec.toJson(it.getOrDefault("cellConfig", Map.of()))
            ));
        }
        return List.copyOf(out);
    }

    private List<PreparedRule> prepareRules(List<Map<String, Object>> rules) {
        List<PreparedRule> out = new ArrayList<>(rules.size());
        int sortNo = 1;
        for (Map<String, Object> r : rules) {
            String ruleKey = r.get("ruleKey") != null && !r.get("ruleKey").toString().isBlank()
                    ? r.get("ruleKey").toString() : ("RK_" + UUID.randomUUID().toString().substring(0, 8));
            out.add(new PreparedRule(
                    ruleKey,
                    String.valueOf(r.getOrDefault("ruleName", ruleKey)),
                    String.valueOf(r.getOrDefault("rulePurpose", "CALC")),
                    JsonCodec.toJson(r.getOrDefault("target", Map.of())),
                    JsonCodec.toJson(r.getOrDefault("expression", Map.of())),
                    JsonCodec.toJson(r.getOrDefault("sourceFilters", List.of())),
                    JsonCodec.toJson(r.getOrDefault("config", Map.of())),
                    String.valueOf(r.getOrDefault("aggPhase", "RECALCULATE")),
                    sortNo++
            ));
        }
        return List.copyOf(out);
    }

    private List<PreparedFetchPlan> prepareFetchPlans(String blockKey, List<Map<String, Object>> plans) {
        if (plans.isEmpty()) return List.of();
        Set<String> seenKeys = new LinkedHashSet<>();
        Set<String> defaultKeys = new LinkedHashSet<>();
        for (Map<String, Object> p : plans) {
            String planKey = p.get("planKey") != null ? p.get("planKey").toString().trim() : "";
            if (planKey.isBlank()) {
                throw new BizException("VALIDATION_ERROR", "取数规则编码不能为空（数据块 " + blockKey + "）");
            }
            if (!seenKeys.add(planKey)) {
                throw new BizException("DUPLICATE_KEY", "同一数据块内取数规则编码重复: " + planKey);
            }
            Object flag = p.get("isDefault");
            boolean isDefault = flag instanceof Boolean b ? b
                    : flag != null && ("1".equals(flag.toString().trim()) || "true".equalsIgnoreCase(flag.toString().trim()));
            if (isDefault) defaultKeys.add(planKey);
        }
        if (defaultKeys.isEmpty()) {
            defaultKeys.add(plans.get(0).get("planKey").toString().trim());
        } else if (defaultKeys.size() > 1) {
            throw new BizException("VALIDATION_ERROR", "同一数据块只能设置一条默认取数规则（数据块 " + blockKey + "）");
        }

        List<PreparedFetchPlan> out = new ArrayList<>(plans.size());
        for (Map<String, Object> p : plans) {
            String planKey = p.get("planKey").toString().trim();
            Long resourceGid = p.get("resourceGid") != null && !p.get("resourceGid").toString().isBlank()
                    ? Long.parseLong(p.get("resourceGid").toString()) : 8201L;
            Map<String, Object> planCfg = new LinkedHashMap<>();
            planCfg.put("sourceType", p.getOrDefault("sourceType", "MID_API"));
            planCfg.put("pageSize", p.getOrDefault("pageSize", 500));
            planCfg.put("paramMappings", p.getOrDefault("paramMappings", List.of()));
            Map<String, Object> scopeObj = new LinkedHashMap<>();
            scopeObj.put("scopeMode", p.getOrDefault("scopeMode", "ALL"));
            scopeObj.put("scopeFilters", p.getOrDefault("scopeFilters", List.of()));
            out.add(new PreparedFetchPlan(
                    planKey,
                    String.valueOf(p.getOrDefault("planName", planKey)),
                    resourceGid,
                    String.valueOf(p.getOrDefault("writeStrategy", "FIELD_UPDATE")),
                    String.valueOf(p.getOrDefault("emptyPolicy", "KEEP")),
                    JsonCodec.toJson(p.getOrDefault("params", Map.of())),
                    JsonCodec.toJson(p.getOrDefault("keyFields", List.of())),
                    JsonCodec.toJson(p.getOrDefault("mappings", List.of())),
                    JsonCodec.toJson(scopeObj),
                    JsonCodec.toJson(planCfg),
                    defaultKeys.contains(planKey) ? 1 : 0
            ));
        }
        return List.copyOf(out);
    }

    private void insertPreparedFields(Long verGid, PreparedBlock pb, String user, Timestamp now) {
        for (PreparedField f : pb.fields()) {
            if ("DIMENSION".equals(pb.tableType())) {
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_DIM_FIELD (DIM_FIELD_GID, TMPL_VERSION_GID, BLOCK_KEY, FIELD_KEY, " +
                        "FIELD_CODE, FIELD_NAME, DATA_TYPE, SORT_NO, FIELD_CONFIG_JSON, FIELD_ROLE, " +
                        "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        idGenerator.nextId(), verGid, pb.blockKey(), f.fieldKey(), f.fieldCode(), f.fieldName(),
                        f.dataType(), f.sortNo(), f.fieldConfigJson(), f.roleOrStoragePath(), now, user, now, user);
            } else if ("DTL_JSON".equals(pb.storageMode())) {
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_DTL_FIELD (DTL_FIELD_GID, TMPL_VERSION_GID, BLOCK_KEY, FIELD_KEY, " +
                        "FIELD_CODE, FIELD_NAME, DATA_TYPE, SORT_NO, FIELD_CONFIG_JSON, " +
                        "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        idGenerator.nextId(), verGid, pb.blockKey(), f.fieldKey(), f.fieldCode(), f.fieldName(),
                        f.dataType(), f.sortNo(), f.fieldConfigJson(), now, user, now, user);
            } else {
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_BOUND_FIELD (BOUND_FIELD_GID, TMPL_VERSION_GID, BLOCK_KEY, FIELD_KEY, " +
                        "FIELD_CODE, FIELD_NAME, DATA_TYPE, STORAGE_PATH, SORT_NO, PHYSICAL_SCHEMA_JSON, FIELD_CONFIG_JSON, " +
                        "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        idGenerator.nextId(), verGid, pb.blockKey(), f.fieldKey(), f.fieldCode(), f.fieldName(),
                        f.dataType(), f.roleOrStoragePath(), f.sortNo(), f.physicalSchemaJson(), f.fieldConfigJson(),
                        now, user, now, user);
            }
        }
    }

    private void insertPreparedDimItems(Long verGid, PreparedBlock pb, String user, Timestamp now) {
        for (PreparedDimItem it : pb.dimItems()) {
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_DIM_ITEM (DIM_ITEM_GID, TMPL_VERSION_GID, BLOCK_KEY, ITEM_KEY, ITEM_CODE, " +
                    "SORT_NO, ITEM_ATTR_JSON, CELL_CONFIG_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), verGid, pb.blockKey(), it.itemKey(), it.itemCode(), it.sortNo(),
                    it.itemAttrJson(), it.cellConfigJson(), now, user, now, user);
        }
    }

    private void insertPreparedRules(Long verGid, PreparedBlock pb, String user, Timestamp now) {
        for (PreparedRule r : pb.rules()) {
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_RULE (RULE_GID, TMPL_VERSION_GID, BLOCK_KEY, RULE_KEY, RULE_NAME, RULE_PURPOSE, " +
                    "TARGET_JSON, EXPRESSION_JSON, INPUTS_JSON, RULE_CONFIG_JSON, AGGREGATION_MODE, SORT_NO, " +
                    "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), verGid, pb.blockKey(), r.ruleKey(), r.ruleName(), r.rulePurpose(),
                    r.targetJson(), r.expressionJson(), r.inputsJson(), r.ruleConfigJson(), r.aggMode(), r.sortNo(),
                    now, user, now, user);
        }
    }

    private void insertPreparedFetchPlans(Long verGid, PreparedBlock pb, String user, Timestamp now) {
        for (PreparedFetchPlan p : pb.fetchPlans()) {
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_FETCH_PLAN (FETCH_PLAN_GID, TMPL_VERSION_GID, BLOCK_KEY, PLAN_KEY, PLAN_NAME, " +
                    "RESOURCE_GID, WRITE_STRATEGY, EMPTY_POLICY, PARAMS_JSON, MATCH_FIELDS_JSON, MAPPINGS_JSON, SCOPE_JSON, " +
                    "PLAN_CONFIG_JSON, IS_DEFAULT, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), verGid, pb.blockKey(), p.planKey(), p.planName(), p.resourceGid(),
                    p.writeStrategy(), p.emptyPolicy(), p.paramsJson(), p.matchFieldsJson(), p.mappingsJson(),
                    p.scopeJson(), p.planConfigJson(), p.isDefault(), now, user, now, user);
        }
    }

    public void insertBlock(Long tmplVersionGid, String blockKey, String blockName, String tableType,
                            String storageMode, String businessType, Long resourceGid, int sortNo,
                            Object blkCfg, Object aggCfg, Object layout, String user, Timestamp now) {
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_TMPL_BLOCK (TMPL_BLOCK_GID, TMPL_VERSION_GID, BLOCK_KEY, BLOCK_NAME, " +
                "TABLE_TYPE, STORAGE_MODE, BUSINESS_TYPE, RESOURCE_GID, SORT_NO, BLOCK_CONFIG_JSON, " +
                "AGG_CONFIG_JSON, LAYOUT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                idGenerator.nextId(), tmplVersionGid, blockKey, blockName, tableType, storageMode, businessType,
                resourceGid, sortNo, JsonCodec.toJson(blkCfg), JsonCodec.toJson(aggCfg), JsonCodec.toJson(layout),
                now, user, now, user);
    }

    public void saveBlockFields(Long verGid, String blockKey, String tableType, String storageMode, Long resourceGid,
                                String businessType, List<Map<String, Object>> fields, String user, Timestamp now) {
        if ("ENTITY".equals(storageMode)) {
            fields = normalizeEntityFields(resourceGid, businessType, fields);
        }
        int sortNo = 1;
        for (Map<String, Object> f : fields) {
            String fieldKey = f.get("fieldKey") != null && !f.get("fieldKey").toString().isBlank()
                    ? f.get("fieldKey").toString() : ("FK_" + UUID.randomUUID().toString().substring(0, 8));
            String fieldCode = reqString(f, "fieldCode", "字段编码不能为空");
            String fieldName = f.get("fieldName") != null ? f.get("fieldName").toString() : fieldCode;
            String dataType = f.get("dataType") != null ? f.get("dataType").toString() : "TEXT";

            Map<String, Object> constraint = new LinkedHashMap<>();
            if (f.get("maxLength") != null) constraint.put("maxLength", f.get("maxLength"));
            if (f.get("precision") != null) constraint.put("precision", f.get("precision"));
            if (f.get("scale") != null) constraint.put("scale", f.get("scale"));
            if (f.get("saveScale") != null) constraint.put("saveScale", f.get("saveScale"));
            if (f.get("dictCode") != null) constraint.put("dictCode", f.get("dictCode"));
            if (f.get("enumCode") != null) constraint.put("enumCode", f.get("enumCode"));
            if (f.get("required") != null) constraint.put("required", f.get("required"));
            if (f.get("defaultValue") != null) constraint.put("defaultValue", f.get("defaultValue"));
            if (f.get("role") != null) constraint.put("role", f.get("role"));
            if (f.get("minValue") != null) constraint.put("minValue", f.get("minValue"));
            if (f.get("maxValue") != null) constraint.put("maxValue", f.get("maxValue"));
            if (f.get("dateFormat") != null) constraint.put("dateFormat", f.get("dateFormat"));
            if (f.get("defaultPurpose") != null) constraint.put("defaultPurpose", f.get("defaultPurpose"));
            if (f.get("fixedItem") != null) constraint.put("fixedItem", f.get("fixedItem"));

            Map<String, Object> display = new LinkedHashMap<>();
            display.put("headerPath", f.getOrDefault("headerPath", ""));
            display.put("visible", f.getOrDefault("visible", true));
            display.put("editable", f.getOrDefault("editable", !Boolean.TRUE.equals(f.get("readonly"))));
            display.put("readonly", f.getOrDefault("readonly", Boolean.FALSE.equals(f.get("editable"))));
            display.put("exportable", f.getOrDefault("exportable", true));
            display.put("queryable", f.getOrDefault("queryable", false));
            display.put("queryMode", normalizeQueryMode(f.get("queryMode")));
            display.put("displayFormat", f.getOrDefault("displayFormat", "PLAIN"));
            display.put("displayScale", f.getOrDefault("displayScale", 2));
            display.put("unit", f.getOrDefault("unit", ""));
            display.put("formulaOverridable", f.getOrDefault("formulaOverridable", false));

            Map<String, Object> fieldConfig = new LinkedHashMap<>();
            fieldConfig.putAll(constraint);
            fieldConfig.putAll(display);

            if ("DIMENSION".equals(tableType)) {
                String fieldRole = f.get("role") != null ? f.get("role").toString() : "DATA";
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_DIM_FIELD (DIM_FIELD_GID, TMPL_VERSION_GID, BLOCK_KEY, FIELD_KEY, " +
                        "FIELD_CODE, FIELD_NAME, DATA_TYPE, SORT_NO, FIELD_CONFIG_JSON, FIELD_ROLE, " +
                        "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        idGenerator.nextId(), verGid, blockKey, fieldKey, fieldCode, fieldName, dataType, sortNo++,
                        JsonCodec.toJson(fieldConfig), fieldRole, now, user, now, user);
            } else if ("DTL_JSON".equals(storageMode)) {
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_DTL_FIELD (DTL_FIELD_GID, TMPL_VERSION_GID, BLOCK_KEY, FIELD_KEY, " +
                        "FIELD_CODE, FIELD_NAME, DATA_TYPE, SORT_NO, FIELD_CONFIG_JSON, " +
                        "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        idGenerator.nextId(), verGid, blockKey, fieldKey, fieldCode, fieldName, dataType, sortNo++,
                        JsonCodec.toJson(fieldConfig), now, user, now, user);
            } else {
                String storagePath = f.get("storagePath") != null ? f.get("storagePath").toString() : fieldCode;
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_BOUND_FIELD (BOUND_FIELD_GID, TMPL_VERSION_GID, BLOCK_KEY, FIELD_KEY, " +
                        "FIELD_CODE, FIELD_NAME, DATA_TYPE, STORAGE_PATH, SORT_NO, PHYSICAL_SCHEMA_JSON, FIELD_CONFIG_JSON, " +
                        "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        idGenerator.nextId(), verGid, blockKey, fieldKey, fieldCode, fieldName, dataType, storagePath,
                        sortNo++, JsonCodec.toJson(constraint), JsonCodec.toJson(fieldConfig), now, user, now, user);
            }
        }
    }

    public void saveDimItems(Long verGid, String blockKey, List<Map<String, Object>> items, String user, Timestamp now) {
        int sortNo = 1;
        for (Map<String, Object> it : items) {
            String itemKey = it.get("itemKey") != null && !it.get("itemKey").toString().isBlank()
                    ? it.get("itemKey").toString() : ("IK_" + UUID.randomUUID().toString().substring(0, 8));
            String itemCode = reqString(it, "itemCode", "项目编码不能为空");
            Map<String, Object> attrs = new LinkedHashMap<>();
            if (it.get("attrs") instanceof Map<?, ?> m) {
                m.forEach((k, v) -> attrs.put(String.valueOf(k), v));
            }
            if (it.get("itemName") != null) {
                attrs.put("itemName", it.get("itemName"));
            }
            attrs.remove("itemCode");
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_DIM_ITEM (DIM_ITEM_GID, TMPL_VERSION_GID, BLOCK_KEY, ITEM_KEY, ITEM_CODE, " +
                    "SORT_NO, ITEM_ATTR_JSON, CELL_CONFIG_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), verGid, blockKey, itemKey, itemCode, sortNo++,
                    JsonCodec.toJson(attrs), JsonCodec.toJson(it.getOrDefault("cellConfig", Map.of())),
                    now, user, now, user);
        }
    }

    public void saveRules(Long verGid, String blockKey, List<Map<String, Object>> rules, String user, Timestamp now) {
        int sortNo = 1;
        for (Map<String, Object> r : rules) {
            String ruleKey = r.get("ruleKey") != null && !r.get("ruleKey").toString().isBlank()
                    ? r.get("ruleKey").toString() : ("RK_" + UUID.randomUUID().toString().substring(0, 8));
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_RULE (RULE_GID, TMPL_VERSION_GID, BLOCK_KEY, RULE_KEY, RULE_NAME, RULE_PURPOSE, " +
                    "TARGET_JSON, EXPRESSION_JSON, INPUTS_JSON, RULE_CONFIG_JSON, AGGREGATION_MODE, SORT_NO, " +
                    "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), verGid, blockKey, ruleKey,
                    r.getOrDefault("ruleName", ruleKey),
                    r.getOrDefault("rulePurpose", "CALC"),
                    JsonCodec.toJson(r.getOrDefault("target", Map.of())),
                    JsonCodec.toJson(r.getOrDefault("expression", Map.of())),
                    JsonCodec.toJson(r.getOrDefault("sourceFilters", List.of())),
                    JsonCodec.toJson(r.getOrDefault("config", Map.of())),
                    r.getOrDefault("aggPhase", "RECALCULATE"),
                    sortNo++, now, user, now, user);
        }
    }

    public void saveFetchPlans(Long verGid, String blockKey, List<Map<String, Object>> plans, String user, Timestamp now) {
        if (plans.isEmpty()) return;
        Set<String> seenKeys = new LinkedHashSet<>();
        Set<String> defaultKeys = new LinkedHashSet<>();
        for (Map<String, Object> p : plans) {
            String planKey = p.get("planKey") != null ? p.get("planKey").toString().trim() : "";
            if (planKey.isBlank()) {
                throw new BizException("VALIDATION_ERROR", "取数规则编码不能为空（数据块 " + blockKey + "）");
            }
            if (!seenKeys.add(planKey)) {
                throw new BizException("DUPLICATE_KEY", "同一数据块内取数规则编码重复: " + planKey);
            }
            Object flag = p.get("isDefault");
            boolean isDefault = flag instanceof Boolean b ? b
                    : flag != null && ("1".equals(flag.toString().trim()) || "true".equalsIgnoreCase(flag.toString().trim()));
            if (isDefault) defaultKeys.add(planKey);
        }
        if (defaultKeys.isEmpty()) {
            defaultKeys.add(plans.get(0).get("planKey").toString().trim());
        } else if (defaultKeys.size() > 1) {
            throw new BizException("VALIDATION_ERROR", "同一数据块只能设置一条默认取数规则（数据块 " + blockKey + "）");
        }

        for (Map<String, Object> p : plans) {
            String planKey = p.get("planKey").toString().trim();
            Long resourceGid = p.get("resourceGid") != null && !p.get("resourceGid").toString().isBlank()
                    ? Long.parseLong(p.get("resourceGid").toString()) : 8201L;
            Map<String, Object> planCfg = new LinkedHashMap<>();
            planCfg.put("sourceType", p.getOrDefault("sourceType", "MID_API"));
            planCfg.put("pageSize", p.getOrDefault("pageSize", 500));
            planCfg.put("paramMappings", p.getOrDefault("paramMappings", List.of()));
            Map<String, Object> scopeObj = new LinkedHashMap<>();
            scopeObj.put("scopeMode", p.getOrDefault("scopeMode", "ALL"));
            scopeObj.put("scopeFilters", p.getOrDefault("scopeFilters", List.of()));
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_FETCH_PLAN (FETCH_PLAN_GID, TMPL_VERSION_GID, BLOCK_KEY, PLAN_KEY, PLAN_NAME, " +
                    "RESOURCE_GID, WRITE_STRATEGY, EMPTY_POLICY, PARAMS_JSON, MATCH_FIELDS_JSON, MAPPINGS_JSON, SCOPE_JSON, " +
                    "PLAN_CONFIG_JSON, IS_DEFAULT, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), verGid, blockKey, planKey,
                    p.getOrDefault("planName", planKey),
                    resourceGid,
                    p.getOrDefault("writeStrategy", "FIELD_UPDATE"),
                    p.getOrDefault("emptyPolicy", "KEEP"),
                    JsonCodec.toJson(p.getOrDefault("params", Map.of())),
                    JsonCodec.toJson(p.getOrDefault("keyFields", List.of())),
                    JsonCodec.toJson(p.getOrDefault("mappings", List.of())),
                    JsonCodec.toJson(scopeObj),
                    JsonCodec.toJson(planCfg), defaultKeys.contains(planKey) ? 1 : 0, now, user, now, user);
        }
    }

    /** 显式幂等修复用：锁定待补齐表 4-3 / 4-9 的草稿维度块。 */
    public List<PresetBlockRow> lockDraftPresetBlocks(boolean table49) {
        String templateFilter = table49
                ? "t.TMPL_CODE IN ('COST_0e182f78_S25', 'S25', 'T_4_9') OR t.TMPL_NAME LIKE '%4-9%社会保险%'"
                : "t.TMPL_CODE IN ('COST_0e182f78_S19', 'S19', 'T_4_3') OR t.TMPL_NAME LIKE '%4-3%'";
        return jdbcTemplate.query(
                "SELECT b.TMPL_BLOCK_GID, b.TMPL_VERSION_GID, b.BLOCK_KEY, b.STORAGE_MODE, " +
                "b.BLOCK_CONFIG_JSON, b.AGG_CONFIG_JSON FROM OOS_PC_RPT_TMPL_BLOCK b " +
                "WHERE b.TABLE_TYPE = 'DIMENSION' AND EXISTS (SELECT 1 FROM OOS_PC_RPT_TMPL_VERSION v " +
                "JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID " +
                "WHERE v.TMPL_VERSION_GID = b.TMPL_VERSION_GID AND v.VERSION_STATE = 'DRAFT' AND (" + templateFilter + ")) " +
                "ORDER BY b.TMPL_BLOCK_GID FOR UPDATE",
                (rs, i) -> new PresetBlockRow(
                        rs.getLong("TMPL_BLOCK_GID"),
                        rs.getLong("TMPL_VERSION_GID"),
                        rs.getString("BLOCK_KEY"),
                        rs.getString("STORAGE_MODE"),
                        rs.getString("BLOCK_CONFIG_JSON"),
                        rs.getString("AGG_CONFIG_JSON")));
    }

    public List<Map<String, Object>> findDimItemsByCode(long versionGid, String blockKey, String itemCode) {
        return jdbcTemplate.query(
                "SELECT ITEM_KEY, ITEM_CODE FROM OOS_PC_RPT_DIM_ITEM " +
                "WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? AND ITEM_CODE = ?",
                (rs, i) -> Map.of("itemKey", rs.getString("ITEM_KEY"), "itemCode", rs.getString("ITEM_CODE")),
                versionGid, blockKey, itemCode);
    }

    public void prependDimItem(long versionGid, String blockKey, Map<String, Object> item, Timestamp now) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_DIM_ITEM SET SORT_NO = SORT_NO + 1 WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ?",
                versionGid, blockKey);
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_DIM_ITEM (DIM_ITEM_GID, TMPL_VERSION_GID, BLOCK_KEY, ITEM_KEY, ITEM_CODE, " +
                "SORT_NO, ITEM_ATTR_JSON, CELL_CONFIG_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, ?, ?, 1, ?, ?, ?, 'system', ?, 'system')",
                idGenerator.nextId(), versionGid, blockKey, item.get("itemKey"), item.get("itemCode"),
                JsonCodec.toJson(item.get("attrs")), JsonCodec.toJson(item.get("cellConfig")), now, now);
    }

    public void updateBlockConfigs(long blockGid, Map<String, Object> blockConfig, Map<String, Object> aggConfig, Timestamp now) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TMPL_BLOCK SET BLOCK_CONFIG_JSON = ?, AGG_CONFIG_JSON = ?, LAST_UP_TIME = ?, " +
                "LS_MODIFIER = 'system' WHERE TMPL_BLOCK_GID = ?",
                JsonCodec.toJson(blockConfig), JsonCodec.toJson(aggConfig), now, blockGid);
    }

    public List<Map<String, Object>> normalizeEntityFields(Long resourceGid, String businessType,
                                                           List<Map<String, Object>> fields) {
        List<Map<String, Object>> catalog = loadEntityCatalogFields(resourceGid, businessType);
        Map<String, Map<String, Object>> catalogByCode = new LinkedHashMap<>();
        for (Map<String, Object> c : catalog) {
            catalogByCode.put(String.valueOf(c.get("fieldCode")).toUpperCase(Locale.ROOT), c);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        List<String> unknown = new ArrayList<>();
        for (Map<String, Object> f : fields) {
            String code = String.valueOf(f.get("fieldCode") == null ? "" : f.get("fieldCode")).trim().toUpperCase(Locale.ROOT);
            Map<String, Object> c = catalogByCode.get(code);
            if (c == null) {
                unknown.add(code);
                continue;
            }
            if (!used.add(code)) {
                throw new BizException("ENTITY_FIELD_DUPLICATE", "实体字段编码重复: " + code);
            }
            Map<String, Object> merged = new LinkedHashMap<>();
            merged.put("fieldKey", f.get("fieldKey"));
            merged.put("fieldCode", code);
            merged.put("fieldName", f.get("fieldName") != null ? f.get("fieldName") : c.get("fieldName"));
            merged.put("dataType", c.get("dataType"));
            merged.put("storagePath", code);
            merged.put("catalogCode", code);
            merged.put("dictCode", c.get("dictCode"));
            merged.put("maxLength", c.get("maxLength"));
            merged.put("precision", c.get("precision"));
            merged.put("scale", c.get("scale"));
            for (String key : List.of("headerPath", "visible", "exportable", "queryable", "queryMode", "formulaOverridable")) {
                if (f.containsKey(key)) merged.put(key, f.get(key));
            }
            merged.put("editable", c.get("editable"));
            merged.put("readonly", !Boolean.TRUE.equals(c.get("editable")));
            merged.put("required", f.get("required") != null ? f.get("required") : false);
            merged.put("displayFormat", f.get("displayFormat") != null ? f.get("displayFormat") : "PLAIN");
            merged.put("displayScale", f.get("displayScale") != null ? f.get("displayScale")
                    : ("NUMBER".equals(c.get("dataType")) && c.get("scale") != null ? c.get("scale") : 2));
            merged.put("saveScale", f.get("saveScale") != null ? f.get("saveScale") : 6);
            merged.put("unit", f.get("unit") != null ? f.get("unit") : "");
            merged.putIfAbsent("visible", true);
            merged.putIfAbsent("exportable", c.get("exportable"));
            merged.putIfAbsent("queryable", false);
            merged.put("queryMode", normalizeQueryMode(merged.get("queryMode")));
            out.add(merged);
        }
        if (!unknown.isEmpty()) {
            throw new BizException("ENTITY_FIELD_UNKNOWN", "实体字段编码不在目录物理列中: " + String.join(", ", unknown));
        }
        for (Map<String, Object> c : catalog) {
            String code = String.valueOf(c.get("fieldCode")).toUpperCase(Locale.ROOT);
            if (used.contains(code)) continue;
            Map<String, Object> f = new LinkedHashMap<>(c);
            f.put("headerPath", "");
            f.put("queryable", false);
            f.put("queryMode", "EQ");
            f.put("required", false);
            out.add(f);
        }
        return out;
    }

    public static Map<String, Object> defaultQueryConfig(String tableType) {
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("allowMultiOrgSelect", false);
        cfg.put("pagination", !"DIMENSION".equals(tableType));
        cfg.put("multiple", false);
        cfg.put("pageSizes", "QUERY".equals(tableType) ? List.of(20, 50, 200, 500) : List.of(20, 50, 200, 500, 1000));
        cfg.put("defaultPageSize", 50);
        cfg.put("fixedParams", List.of());
        return cfg;
    }

    /**
     * 按块类型规范化块级 queryConfig（CR-026）：
     * - DIMENSION 强制单选（allowMultiOrgSelect=false），移除 showReportingOrgColumn；
     * - DETAIL 保留显式 Boolean 的 showReportingOrgColumn，缺失/null 不写该键（以区分未配置与显式 false）；
     * - QUERY 独立使用 multiple 与 pagination。
     */
    public static void normalizeBlockQueryConfig(String tableType, Map<String, Object> config) {
        if ("DIMENSION".equals(tableType)) {
            config.put("allowMultiOrgSelect", false);
            config.put("multiple", false);
            config.put("pagination", false);
            config.remove("showReportingOrgColumn");
            return;
        }
        if ("DETAIL".equals(tableType)) {
            normalizeDetailQueryConfig(config);
            Object rawShowOrg = config.get("showReportingOrgColumn");
            if (rawShowOrg instanceof Boolean) {
                config.put("showReportingOrgColumn", rawShowOrg);
            } else {
                config.remove("showReportingOrgColumn");
            }
            return;
        }
        if ("QUERY".equals(tableType)) {
            config.remove("showReportingOrgColumn");
            if (!(config.get("multiple") instanceof Boolean)) {
                config.put("multiple", Boolean.TRUE.equals(config.get("allowMultiOrgSelect")));
            }
            config.put("allowMultiOrgSelect", Boolean.TRUE.equals(config.get("multiple")));
        }
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> normalizeReportInfo(String tableType, Object rawReportInfo) {
        Map<String, Object> info = rawReportInfo instanceof Map<?, ?> m
                ? new LinkedHashMap<>((Map<String, Object>) m) : new LinkedHashMap<>();
        if ("DIMENSION".equals(tableType) && info.get("exportOptions") instanceof Map<?, ?> eo) {
            Map<String, Object> opts = new LinkedHashMap<>((Map<String, Object>) eo);
            opts.remove("showRowNo");
            if (opts.isEmpty()) {
                info.remove("exportOptions");
            } else {
                info.put("exportOptions", opts);
            }
        }
        return info;
    }

    public static String resolveExcelImportPolicy(Map<?, ?> queryConfig) {
        if (queryConfig != null) {
            Object raw = queryConfig.get("excelImportPolicy");
            if (raw != null) {
                String val = raw.toString().trim().toUpperCase(Locale.ROOT);
                if ("FULL".equals(val) || "UPDATE_ONLY".equals(val) || "DISABLED".equals(val)) {
                    return val;
                }
            }
            if (Boolean.FALSE.equals(queryConfig.get("allowExcelImport"))) {
                return "DISABLED";
            }
        }
        return "FULL";
    }

    public static void normalizeDetailQueryConfig(Map<String, Object> config) {
        config.put("allowManualAdd", !Boolean.FALSE.equals(config.get("allowManualAdd")));
        String policy = resolveExcelImportPolicy(config);
        config.put("excelImportPolicy", policy);
        config.put("allowExcelImport", !"DISABLED".equals(policy));
    }

    public static String normalizeQueryMode(Object raw) {
        String mode = raw == null ? "" : raw.toString().trim().toUpperCase(Locale.ROOT);
        return switch (mode) {
            case "LIKE", "FUZZY" -> "LIKE";
            case "RANGE" -> "RANGE";
            case "IN" -> "IN";
            case "NONE" -> "NONE";
            default -> "EQ";
        };
    }

    private Long resolveEntityCatalogGid(Long resourceGid, String businessType) {
        if (resourceGid != null) return resourceGid;
        String bt = businessType == null ? "" : businessType.trim();
        if ("ACCOUNT_ENTITY".equalsIgnoreCase(bt)) return 8001L;
        if ("SPECIAL_ASSET".equalsIgnoreCase(bt)) return 8002L;
        if ("SPECIAL_VOUCHER".equalsIgnoreCase(bt)) return 8003L;
        return null;
    }

    @SuppressWarnings("unchecked")
    private EntityCatalogMeta toEntityCatalogMeta(Map<String, Object> row) {
        String table = String.valueOf(row.get("IMPLEMENTATION_REF") == null ? "" : row.get("IMPLEMENTATION_REF"))
                .trim().toUpperCase(Locale.ROOT);
        Map<String, Object> contract = JsonCodec.parseMap(row.get("CONTRACT_JSON"));
        Object pk = contract.get("pk");
        Object colsObj = contract.get("columns");
        List<Map<String, Object>> cols = colsObj instanceof List<?> l
                ? l.stream().filter(Map.class::isInstance).map(o -> (Map<String, Object>) o).toList()
                : List.of();
        return new EntityCatalogMeta(
                GidCodec.toLong(row.get("RESOURCE_GID")),
                String.valueOf(row.get("RESOURCE_CODE")),
                table,
                pk == null ? null : String.valueOf(pk).trim().toUpperCase(Locale.ROOT),
                row.get("IS_ENABLED") != null && ((Number) row.get("IS_ENABLED")).intValue() == 1,
                cols
        );
    }

    private static String describeRuleIdentity(Map<String, Object> ruleRow) {
        String tmplName = ruleRow.get("TMPL_NAME") != null ? ruleRow.get("TMPL_NAME").toString().trim() : "";
        Object ruleKey = ruleRow.get("RULE_KEY");
        if (ruleKey != null && !ruleKey.toString().isBlank()) return tmplName + "|" + ruleKey.toString().trim();
        return describeConsumer(ruleRow);
    }

    private static String describeConsumer(Map<String, Object> ruleRow) {
        String tmplName = ruleRow.get("TMPL_NAME") != null ? ruleRow.get("TMPL_NAME").toString().trim() : "";
        String ruleName = ruleRow.get("RULE_NAME") != null ? ruleRow.get("RULE_NAME").toString().trim() : "";
        if (!tmplName.isEmpty() && !ruleName.isEmpty()) return tmplName + " / " + ruleName;
        if (!tmplName.isEmpty()) return tmplName;
        return ruleName.isEmpty() ? "未命名规则" : ruleName;
    }

    private static String reqString(Map<String, Object> m, String k, String errMsg) {
        Object v = m.get(k);
        if (v == null || v.toString().isBlank()) {
            throw new BizException("VALIDATION_ERROR", errMsg);
        }
        return v.toString().trim();
    }
}
