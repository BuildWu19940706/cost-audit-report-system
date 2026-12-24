package com.pipeline.report.module.template;

import com.fasterxml.jackson.core.type.TypeReference;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.JsonUtils;
import com.pipeline.report.common.ValidationIssue;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.domain.DefinitionCanonicalizer;
import com.pipeline.report.module.template.facade.EntityCatalogMeta;
import com.pipeline.report.module.template.infra.TemplateDefinitionRepository;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

/**
 * 模板服务兼容薄门面：
 * <p>主档、草稿、纯内存校验引擎、两段式发布与实体目录查询已拆解至
 * {@code application/{TemplateCatalogService,TemplateDraftService,TemplatePublishService}}，
 * 本类保留既有公开方法签名委托转发，确保下游模块、T11/T12 及既有测试零破坏；
 * T1 导入与配置包导出导入暂留本类待 T11 迁出。</p>
 */
@Service
@RequiredArgsConstructor
public class TemplateService {

    /** 默认初始化为横向预置表（预置列）的参考表标识，后续均可在草稿中通过 presetTable 开关动态调整 */
    private static final Set<String> DEFAULT_PRESET_TABLE_CODES = Set.of(
            "COST_0e182f78_S19", "COST_0e182f78_S25", "COST_0e182f78_S32",
            "S19", "S25", "S32", "T_4_3", "T_4_9", "T_4_16"
    );

    private static final Set<String> TABLE_4_3_CODES = Set.of("COST_0e182f78_S19", "S19", "T_4_3");
    private static final Set<String> TABLE_4_9_CODES = Set.of("COST_0e182f78_S25", "S25", "T_4_9");

    private final JdbcTemplate jdbcTemplate;
    private final MenuAuthPort authAdapter;
    private final AuditLogService auditLogService;
    private final TemplateCatalogService catalogService;
    private final TemplateDraftService draftService;
    private final TemplatePublishService publishService;
    private final TemplateDefinitionRepository definitionRepository;

    @Value("${report.t1-template-path:}")
    private String t1TemplatePath;

    // =========================================================================
    // 核心主档 / 草稿 / 校验 / 发布薄门面委托
    // =========================================================================

    public long countTemplates() {
        return catalogService.countTemplates();
    }

    public List<Map<String, Object>> listTemplates(String keyword, String scopeType, String tableType, Long ownerTaskGid) {
        return catalogService.listTemplates(keyword, scopeType, tableType, ownerTaskGid);
    }

    public List<Map<String, Object>> listTemplates(String keyword, String scopeType, Long ownerTaskGid) {
        return catalogService.listTemplates(keyword, scopeType, null, ownerTaskGid);
    }

    public Map<String, Object> getPublishOverview() {
        return catalogService.getPublishOverview();
    }

    public List<Map<String, Object>> listCustomTypes() {
        return catalogService.listCustomTypes();
    }

    public Map<String, Object> createCustomType(Map<String, Object> req) {
        return catalogService.createCustomType(req);
    }

    public void deleteCustomType(Long typeGid) {
        catalogService.deleteCustomType(typeGid);
    }

    public boolean isQueryOnlyVersion(Long tmplVersionGid) {
        return catalogService.isQueryOnlyVersion(tmplVersionGid);
    }

    /** 显式幂等修复方法（P2-01：已从 ApplicationReadyEvent 启动链路剥离）。 */
    public void ensureTable49PresetStructure() {
        catalogService.ensureTable49PresetStructure();
    }

    public Long ensureDefaultQueryTemplate() {
        return catalogService.ensureDefaultQueryTemplate();
    }

    public List<Map<String, Object>> listVersions(Long tmplGid) {
        return draftService.listVersions(tmplGid);
    }

    public Map<String, Object> createTemplate(Map<String, Object> req) {
        return catalogService.createTemplate(req);
    }

    // @feature template-designer @rule M33
    public Map<String, Object> deleteTemplate(Long tmplGid) {
        return catalogService.deleteTemplate(tmplGid);
    }

    public List<String> fetchProfileReferrersForRebuild(Long tmplGid) {
        return catalogService.fetchProfileReferrers(tmplGid);
    }

    public Map<String, Object> createDraftFromPublished(Long tmplGid, Long fromVersionGid) {
        return draftService.createDraftFromPublished(tmplGid, fromVersionGid);
    }

    public Map<String, Object> getVersionDetail(Long tmplVersionGid) {
        return draftService.getVersionDetail(tmplVersionGid);
    }

    public Map<String, Object> saveDraft(Long tmplVersionGid, Map<String, Object> req) {
        return draftService.saveDraft(tmplVersionGid, req);
    }

    public List<ValidationIssue> checkDraft(Long tmplVersionGid) {
        return draftService.checkDraft(tmplVersionGid);
    }

    public Map<String, Object> publishDraft(Long tmplVersionGid, Integer expectedDraftRev, String requestId) {
        return publishService.publishDraft(tmplVersionGid, expectedDraftRev, requestId);
    }

    // @feature template-designer @rule AT72
    public static String resolveExcelImportPolicy(Map<?, ?> queryConfig) {
        return TemplateDefinitionRepository.resolveExcelImportPolicy(queryConfig);
    }

    // @feature template-designer @rule AT89
    public List<Map<String, Object>> listEntityDataCatalogs() {
        return catalogService.listEntityDataCatalogs().stream().map(EntityCatalogMeta::toLegacyMap).toList();
    }

    // @feature template-designer @rule AT89
    public Map<String, Object> findEntityCatalogByGid(Long resourceGid) {
        return catalogService.findEntityCatalogByGid(resourceGid).map(EntityCatalogMeta::toLegacyMap).orElse(null);
    }

    // @feature template-designer @rule AT89
    public Map<String, Object> findEntityCatalogByTable(String table) {
        return catalogService.findEntityCatalogByTable(table).map(EntityCatalogMeta::toLegacyMap).orElse(null);
    }

    private List<Map<String, Object>> loadEntityCatalogFields(Long resourceGid, String businessType) {
        return definitionRepository.loadEntityCatalogFields(resourceGid, businessType);
    }

    private static String normalizeQueryMode(Object raw) {
        return TemplateDefinitionRepository.normalizeQueryMode(raw);
    }

    private Map<String, Object> defaultTable43DynamicHeaderExport(List<Map<String, Object>> items) {
        return defaultDynamicHeaderExport(items, "ASSET_NAME", "", "LEAF_HEADER", false);
    }

    private Map<String, Object> defaultTable49DynamicHeaderExport(List<Map<String, Object>> items) {
        return defaultDynamicHeaderExport(items, "PLACE_NAME", "IK_PLACE_NAME", "GROUP_HEADER", true);
    }

    private Map<String, Object> defaultDynamicHeaderExport(List<Map<String, Object>> items, String sourceCode,
                                                            String fallbackKey, String target, boolean stripPrefix) {
        String sourceKey = items.stream().filter(it -> sourceCode.equals(it.get("itemCode")))
                .map(it -> Objects.toString(it.get("itemKey"), "")).filter(key -> !key.isBlank())
                .findFirst().orElse(fallbackKey);
        return Map.of("enabled", true, "sourceItemKey", sourceKey, "sourceItemCode", sourceCode,
                "replaceTarget", target, "stripLeafGroupPrefix", stripPrefix, "hideSourceRow", true,
                "emptySlotPolicy", "HIDE_EMPTY_COLUMNS");
    }

    private boolean isFixedItemField(Map<String, Object> field) {
        String role = Objects.toString(field.get("role"), "");
        return Set.of("ITEM_CODE", "ITEM_NAME", "FIXED_ITEM").contains(role) || Boolean.TRUE.equals(field.get("fixedItem"));
    }

    private Map<String, Object> buildTable49PlaceNameItem(List<Map<String, Object>> fields) {
        Map<String, Object> cellConfig = new LinkedHashMap<>();
        // 按上层表头分组收集非固定数据列
        Map<String, List<Map<String, Object>>> groups = new LinkedHashMap<>();
        List<Map<String, Object>> standalone = new ArrayList<>();
        for (Map<String, Object> f : fields) {
            if (isFixedItemField(f)) {
                continue;
            }
            String hp = normalizeHeaderPathString(f.get("headerPath"));
            if (!hp.isEmpty()) {
                groups.computeIfAbsent(hp, k -> new ArrayList<>()).add(f);
            } else {
                standalone.add(f);
            }
        }
        for (List<Map<String, Object>> cols : groups.values()) {
            for (int i = 0; i < cols.size(); i++) {
                String fk = String.valueOf(cols.get(i).get("fieldKey"));
                if (i == 0) {
                    cellConfig.put(fk, buildCellCfg("INPUT", "TEXT", false, ""));
                } else {
                    cellConfig.put(fk, buildCellCfg("FIXED_TEXT", "TEXT", true, "—"));
                }
            }
        }
        for (Map<String, Object> f : standalone) {
            if ("NUMBER".equals(String.valueOf(f.get("dataType")))) {
                cellConfig.put(String.valueOf(f.get("fieldKey")), buildCellCfg("FIXED_TEXT", "TEXT", true, "—"));
            }
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("itemKey", "IK_PLACE_NAME");
        item.put("itemCode", "PLACE_NAME");
        item.put("itemName", "主要社保缴纳地");
        item.put("attrs", Map.of("itemName", "主要社保缴纳地"));
        item.put("cellConfig", cellConfig);
        return item;
    }

    private String normalizeHeaderPathString(Object hp) {
        if (hp == null) return "";
        if (hp instanceof List<?> l) {
            return l.stream().map(x -> x == null ? "" : x.toString().trim()).filter(s -> !s.isEmpty()).reduce((a, b) -> a + "/" + b).orElse("");
        }
        return hp.toString().trim();
    }

    private Map<String, Object> buildCellCfg(String kind, String dataType, boolean readonly, String defaultValue) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("kind", kind);
        c.put("dataType", dataType);
        c.put("readonly", readonly);
        c.put("required", false);
        c.put("allowManualOverride", false);
        c.put("displayFormat", "PLAIN");
        c.put("displayScale", 2);
        c.put("unit", "");
        c.put("defaultValue", defaultValue);
        return c;
    }

    /**
     * 导入交接包中的 36 张 T1 成本调查表模板配置（含 37 个数据块，支持重复安全导入）。
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> importT1Templates(boolean autoPublish) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        Path path = Path.of(t1TemplatePath);
        if (!Files.exists(path)) {
            throw new BizException("NOT_FOUND", "未找到 T1 模板配置文件，请检查服务端配置");
        }
        try {
            Map<String, Object> root = JsonUtils.fromJson(Files.readString(path), new TypeReference<>() {});
            List<Map<String, Object>> templates = (List<Map<String, Object>>) root.get("templates");
            int imported = 0;
            int skipped = 0;
            for (Map<String, Object> t : templates) {
                String code = String.valueOf(t.get("id"));
                String name = String.valueOf(t.get("name"));
                Integer exists = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = ? AND SCOPE_TYPE = 'COMMON'",
                        Integer.class, code);
                if (exists != null && exists > 0) {
                    skipped++;
                    continue;
                }
                List<Map<String, Object>> vers = (List<Map<String, Object>>) t.get("versions");
                Map<String, Object> v0 = (vers != null && !vers.isEmpty()) ? vers.get(0) : Map.of();

                List<Map<String, Object>> blocksPayload = buildBlocksFromT1(code, name, t, v0);
                Map<String, Object> createReq = new LinkedHashMap<>();
                createReq.put("tmplCode", code);
                createReq.put("tmplName", name);
                createReq.put("scopeType", "COMMON");
                createReq.put("reportTitle", v0.getOrDefault("reportTitle", name));
                createReq.put("unitInfo", v0.getOrDefault("unitInfo", "单位：万元"));
                createReq.put("instructions", v0.getOrDefault("instructions", ""));
                createReq.put("blocks", blocksPayload);

                Map<String, Object> created = createTemplate(createReq);
                Long verGid = ((Number) created.get("tmplVersionGid")).longValue();
                Map<String, Object> saveReq = new LinkedHashMap<>();
                saveReq.put("expectedDraftRev", created.get("draftRev"));
                saveReq.put("manifest", created.get("manifest"));
                saveReq.put("blocks", blocksPayload);
                Map<String, Object> saved = saveDraft(verGid, saveReq);

                if (autoPublish) {
                    publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "T1_IMPORT_" + code);
                }
                imported++;
            }
            return Map.of("imported", imported, "skipped", skipped, "total", templates.size());
        } catch (BizException be) {
            throw be;
        } catch (Exception e) {
            throw new BizException("IMPORT_FAILED", "解析或导入 T1 模板失败: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> buildBlocksFromT1(String tmplCode, String tmplName, Map<String, Object> t, Map<String, Object> v0) {
        Object rawBlocksObj = v0.get("blocks");
        List<Map<String, Object>> result = new ArrayList<>();
        if (rawBlocksObj instanceof List<?> rawBlocks && !rawBlocks.isEmpty()) {
            int idx = 1;
            for (Object item : rawBlocks) {
                if (!(item instanceof Map<?, ?> m)) continue;
                Map<String, Object> r = (Map<String, Object>) m;
                String bk = r.get("blockCode") != null ? r.get("blockCode").toString()
                        : (r.get("blockId") != null ? r.get("blockId").toString() : ("BLK_" + idx));
                String bn = r.get("name") != null ? r.get("name").toString() : (tmplName + "-块" + idx);
                result.add(convertSingleT1Block(tmplCode, bk, bn, r));
                idx++;
            }
        }
        if (result.isEmpty()) {
            result.add(convertSingleT1Block(tmplCode,
                    v0.get("blockCode") != null ? v0.get("blockCode").toString() : "BLK_MAIN",
                    tmplName, v0));
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> convertSingleT1Block(String tmplCode, String blockKey, String blockName, Map<String, Object> src) {
        String rawTableType = src.get("tableType") != null ? src.get("tableType").toString() : "DIMENSION";
        String rawReportType = src.get("reportType") != null ? src.get("reportType").toString() : rawTableType;
        String tableType = "DETAIL".equalsIgnoreCase(rawTableType) ? "DETAIL"
                : ("QUERY".equalsIgnoreCase(rawTableType) ? "QUERY" : "DIMENSION");
        String storageMode;
        Long resourceGid = null;
        if ("DIMENSION".equals(tableType)) {
            storageMode = "DIM_JSON";
        } else if ("QUERY".equals(tableType)) {
            storageMode = "QUERY_ONLY";
        } else if ("ACCOUNT_ENTITY".equalsIgnoreCase(rawReportType)) {
            storageMode = "ENTITY";
            resourceGid = 8001L;
        } else if ("SPECIAL_ASSET".equalsIgnoreCase(rawReportType)) {
            storageMode = "ENTITY";
            resourceGid = 8002L;
        } else if ("SPECIAL_VOUCHER".equalsIgnoreCase(rawReportType)) {
            storageMode = "ENTITY";
            resourceGid = 8003L;
        } else {
            storageMode = "DTL_JSON";
        }

        List<Map<String, Object>> rawFields = (List<Map<String, Object>>) src.getOrDefault("fields", List.of());
        List<Map<String, Object>> fields = new ArrayList<>();
        Set<String> usedCodes = new HashSet<>();
        int fIdx = 1;
        if ("DIMENSION".equals(tableType)) {
            fields.add(Map.of(
                    "fieldKey", "FK_ITEM_CODE",
                    "fieldCode", "itemCode",
                    "fieldName", "项目编码",
                    "dataType", "TEXT",
                    "role", "ITEM_CODE",
                    "visible", true,
                    "editable", false,
                    "exportable", true
            ));
            fields.add(Map.of(
                    "fieldKey", "FK_ITEM_NAME",
                    "fieldCode", "itemName",
                    "fieldName", "项目名称",
                    "dataType", "TEXT",
                    "role", "ITEM_NAME",
                    "visible", true,
                    "editable", false,
                    "exportable", true
            ));
            usedCodes.add("itemCode");
            usedCodes.add("itemName");
        }

        Map<String, String> fieldCodeByKey = new LinkedHashMap<>();
        // CR-012：实体明细块不再沿用 T1 的 COL_* 列编码，统一按实体目录物理列生成
        if ("ENTITY".equals(storageMode)) {
            fields.addAll(buildEntityFieldsFromT1(resourceGid, rawReportType, rawFields));
        }
        List<Map<String, Object>> loopFields = "ENTITY".equals(storageMode) ? List.of() : rawFields;
        for (Map<String, Object> rf : loopFields) {
            String fCode = rf.get("code") != null ? rf.get("code").toString().trim() : ("col_" + fIdx);
            if (fCode.isEmpty() || Set.of("REL_UNIT_GID", "TASK_GID", "DATA_VERSION_GID", "RECORD_KEY").contains(fCode.toUpperCase())) {
                fCode = "biz_" + fCode + "_" + fIdx;
            }
            if (!usedCodes.add(fCode)) {
                fCode = fCode + "_" + fIdx;
                usedCodes.add(fCode);
            }
            String fKey = rf.get("fieldKey") != null && !rf.get("fieldKey").toString().isBlank()
                    ? rf.get("fieldKey").toString().trim()
                    : (rf.get("fieldId") != null && !rf.get("fieldId").toString().isBlank()
                    ? rf.get("fieldId").toString().trim() : ("FK_" + fIdx));
            String fName = rf.get("name") != null ? rf.get("name").toString() : fCode;
            String dType = rf.get("type") != null ? rf.get("type").toString().toUpperCase() : "TEXT";
            if (!Set.of("TEXT", "NUMBER", "BOOLEAN", "DATE", "ENUM").contains(dType)) {
                dType = "TEXT";
            }
            boolean editable;
            if (rf.containsKey("editable") && rf.get("editable") != null) {
                editable = Boolean.TRUE.equals(rf.get("editable"));
            } else if (rf.containsKey("readonly") && rf.get("readonly") != null) {
                editable = !Boolean.TRUE.equals(rf.get("readonly"));
            } else {
                editable = true;
            }
            boolean exportable = rf.containsKey("exportable") && rf.get("exportable") != null
                    ? Boolean.TRUE.equals(rf.get("exportable"))
                    : (!rf.containsKey("exported") || Boolean.TRUE.equals(rf.get("exported")));

            String displayFormat = "PLAIN";
            int displayScale = 2;
            if (rf.get("display") instanceof Map<?, ?> dispMap) {
                Object fmt = dispMap.get("format");
                if (fmt != null) {
                    String fs = fmt.toString().toUpperCase();
                    if ("PERCENT".equals(fs) || "THOUSANDS".equals(fs) || "PLAIN".equals(fs)) {
                        displayFormat = fs;
                    }
                }
                if (dispMap.get("scale") instanceof Number n) {
                    displayScale = n.intValue();
                }
            } else {
                if (rf.get("displayFormat") != null) {
                    displayFormat = rf.get("displayFormat").toString();
                }
                if (rf.get("displayScale") instanceof Number n) {
                    displayScale = n.intValue();
                } else if (rf.get("precision") instanceof Number n) {
                    displayScale = n.intValue();
                }
            }

            Object rawHeaderPath = rf.get("headerPath");
            if (rawHeaderPath == null) rawHeaderPath = rf.get("upperHeader");
            String headerPathStr = "";
            if (rawHeaderPath instanceof List<?> hpList) {
                headerPathStr = hpList.stream()
                        .filter(Objects::nonNull)
                        .map(Object::toString)
                        .filter(s -> !s.isBlank())
                        .map(s -> s.replace("/", "\\/"))
                        .reduce((a, b) -> a + "/" + b)
                        .orElse("");
            } else if (rawHeaderPath != null) {
                headerPathStr = rawHeaderPath.toString();
            }

            Map<String, Object> f = new LinkedHashMap<>();
            f.put("fieldKey", fKey);
            f.put("fieldCode", fCode);
            f.put("fieldName", fName);
            f.put("dataType", dType);
            if (Boolean.TRUE.equals(rf.get("fixedItem"))) {
                f.put("role", "FIXED_ITEM");
            }
            f.put("headerPath", headerPathStr);
            f.put("visible", rf.getOrDefault("visible", true));
            f.put("editable", editable);
            f.put("readonly", !editable);
            f.put("required", rf.getOrDefault("required", false));
            f.put("exportable", exportable);
            f.put("displayFormat", displayFormat);
            f.put("displayScale", displayScale);
            f.put("saveScale", rf.getOrDefault("saveScale", 6));
            f.put("storagePath", rf.getOrDefault("storagePath", rf.getOrDefault("physicalColumn", fCode)));
            fields.add(f);
            fieldCodeByKey.put(fKey, fCode);
            fIdx++;
        }

        List<Map<String, Object>> rawItems = (List<Map<String, Object>>) src.getOrDefault("items", List.of());
        List<Map<String, Object>> items = new ArrayList<>();
        Set<String> usedICodes = new HashSet<>();
        int iIdx = 1;
        for (Map<String, Object> ri : rawItems) {
            String iCode = ri.get("code") != null && !ri.get("code").toString().isBlank()
                    ? ri.get("code").toString().trim() : String.format("%03d", iIdx);
            if (!usedICodes.add(iCode)) {
                iCode = iCode + "_" + iIdx;
                usedICodes.add(iCode);
            }
            String iKey = ri.get("id") != null && !ri.get("id").toString().isBlank()
                    ? ri.get("id").toString().trim()
                    : (ri.get("itemId") != null && !ri.get("itemId").toString().isBlank()
                    ? ri.get("itemId").toString().trim() : ("IK_" + iIdx));

            Map<String, Object> attrs = new LinkedHashMap<>();
            if (ri.get("attributes") instanceof Map<?, ?> attrMap) {
                attrMap.forEach((k, v) -> attrs.put(String.valueOf(k), v));
            }
            if (ri.get("attrs") instanceof Map<?, ?> attrMap2) {
                attrMap2.forEach((k, v) -> attrs.put(String.valueOf(k), v));
            }

            Map<String, Object> cellConfig = new LinkedHashMap<>();
            if (ri.get("cellConfig") instanceof Map<?, ?> ccMap) {
                ccMap.forEach((k, v) -> cellConfig.put(String.valueOf(k), v));
            }
            if (ri.get("cellOverrides") instanceof Map<?, ?> coMap) {
                coMap.forEach((k, v) -> {
                    if (v instanceof Map<?, ?> ov) {
                        Map<String, Object> normOv = new LinkedHashMap<>();
                        if (ov.get("kind") != null) normOv.put("kind", ov.get("kind"));
                        if (ov.get("type") != null) normOv.put("dataType", ov.get("type").toString().toUpperCase());
                        if (ov.get("dataType") != null) normOv.put("dataType", ov.get("dataType").toString().toUpperCase());
                        if (ov.containsKey("readonly")) normOv.put("readonly", Boolean.TRUE.equals(ov.get("readonly")));
                        if (ov.containsKey("required")) normOv.put("required", Boolean.TRUE.equals(ov.get("required")));
                        if (ov.containsKey("defaultValue")) normOv.put("defaultValue", ov.get("defaultValue"));
                        if (ov.get("precision") instanceof Number n) normOv.put("displayScale", n.intValue());
                        if (ov.get("displayScale") instanceof Number n) normOv.put("displayScale", n.intValue());
                        if (ov.get("displayFormat") != null) normOv.put("displayFormat", ov.get("displayFormat"));
                        if (ov.get("enumCode") != null) normOv.put("enumCode", ov.get("enumCode"));
                        if (ov.containsKey("allowManualOverride")) normOv.put("allowManualOverride", Boolean.TRUE.equals(ov.get("allowManualOverride")));
                        cellConfig.put(String.valueOf(k), normOv);
                    }
                });
            }
            if (ri.get("defaults") instanceof Map<?, ?> defMap) {
                defMap.forEach((k, v) -> {
                    String keyStr = String.valueOf(k);
                    Map<String, Object> existing = cellConfig.get(keyStr) instanceof Map<?, ?> em
                            ? new LinkedHashMap<>((Map<String, Object>) em) : new LinkedHashMap<>();
                    existing.putIfAbsent("defaultValue", v);
                    cellConfig.put(keyStr, existing);
                });
            }

            Map<String, Object> it = new LinkedHashMap<>();
            it.put("itemKey", iKey);
            it.put("itemCode", iCode);
            it.put("itemName", ri.getOrDefault("name", "项目" + iIdx));
            it.put("attrs", attrs);
            it.put("cellConfig", cellConfig);
            items.add(it);
            iIdx++;
        }

        if ("DIMENSION".equals(tableType) && TABLE_4_9_CODES.contains(tmplCode)
                && items.stream().noneMatch(it -> "PLACE_NAME".equals(it.get("itemCode")))) {
            items.add(0, buildTable49PlaceNameItem(fields));
        }

        List<Map<String, Object>> convertedRules = convertT1ExpressionRules(src, fieldCodeByKey);

        boolean isPreset = DEFAULT_PRESET_TABLE_CODES.contains(tmplCode);
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("blockKey", blockKey);
        b.put("blockName", blockName);
        b.put("tableType", tableType);
        b.put("storageMode", storageMode);
        b.put("businessType", rawReportType);
        b.put("resourceGid", resourceGid);
        b.put("matchFields", "DIMENSION".equals(tableType) && !items.isEmpty() ? List.of("itemCode") : List.of());
        b.put("unitAggregation", Map.of("enabled", false, "forbidden", isPreset, "fields", List.of()));
        Map<String, Object> reportInfo = new LinkedHashMap<>();
        reportInfo.put("title", src.getOrDefault("reportTitle", blockName));
        reportInfo.put("unitInfo", src.getOrDefault("unitInfo", "单位：万元"));
        reportInfo.put("instructions", src.getOrDefault("instructions", ""));
        reportInfo.put("presetTable", isPreset);
        reportInfo.put("allowColumnExpansion", isPreset);
        if ("DIMENSION".equals(tableType)) {
            if (TABLE_4_3_CODES.contains(tmplCode)) {
                reportInfo.put("dynamicHeaderExport", defaultTable43DynamicHeaderExport(items));
            } else if (TABLE_4_9_CODES.contains(tmplCode)) {
                reportInfo.put("dynamicHeaderExport", defaultTable49DynamicHeaderExport(items));
            }
        }
        b.put("reportInfo", reportInfo);
        b.put("fields", fields);
        b.put("items", items);
        b.put("rules", convertedRules);
        b.put("fetchPlans", List.of());
        return b;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> convertT1ExpressionRules(Map<String, Object> src, Map<String, String> fieldCodeByKey) {
        Object rawRulesObj = src.get("expressionRules");
        if (!(rawRulesObj instanceof List<?> rawList) || rawList.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> converted = new ArrayList<>();
        int rIdx = 1;
        for (Object item : rawList) {
            if (!(item instanceof Map<?, ?> rm)) continue;
            Map<String, Object> r = (Map<String, Object>) rm;
            String rawPurpose = String.valueOf(r.getOrDefault("purpose", "CALCULATE")).toUpperCase();
            String purpose = "VALIDATE".equals(rawPurpose) ? "VALIDATE" : "CALC";
            String ruleKey = r.get("ruleKey") != null ? r.get("ruleKey").toString().trim() : ("RK_T1_" + rIdx);
            String ruleName = r.get("name") != null ? r.get("name").toString().trim() : ruleKey;

            Map<String, Object> rawTarget = r.get("target") instanceof Map<?, ?> tm ? (Map<String, Object>) tm : Map.of();
            String targetItemKey = rawTarget.get("itemRef") != null ? rawTarget.get("itemRef").toString() : "*";
            String targetFieldKey = rawTarget.get("fieldRef") != null ? rawTarget.get("fieldRef").toString() : "";
            String targetFieldCode = fieldCodeByKey.getOrDefault(targetFieldKey, targetFieldKey);
            if (targetFieldKey.isBlank()) continue;

            String exprText = r.get("expression") != null ? r.get("expression").toString().trim() : "";
            String skipAlias = null;
            if ("VALIDATE".equals(purpose) && exprText.contains("=")) {
                String[] parts = exprText.split("=", 2);
                skipAlias = parts[0].trim();
                exprText = parts[1].trim();
            }

            List<Map<String, Object>> sources = new ArrayList<>();
            if (r.get("inputs") instanceof List<?> rawInputs) {
                for (Object inObj : rawInputs) {
                    if (!(inObj instanceof Map<?, ?> im)) continue;
                    String alias = im.get("alias") != null ? im.get("alias").toString().trim() : "";
                    if (alias.isBlank() || (skipAlias != null && skipAlias.equals(alias))) continue;
                    String kind = im.get("kind") != null ? im.get("kind").toString().trim() : "CURRENT_RECORD";
                    String fRef = im.get("fieldRef") != null ? im.get("fieldRef").toString().trim() : "";
                    String fCode = fieldCodeByKey.getOrDefault(fRef, fRef);
                    Map<String, Object> sMap = new LinkedHashMap<>();
                    sMap.put("alias", alias);
                    sMap.put("sourceKind", kind);
                    sMap.put("fieldKey", fRef);
                    sMap.put("fieldCode", fCode);
                    sMap.put("aggMode", "SUM");
                    if (im.get("itemRefs") instanceof List<?> irefs) {
                        sMap.put("itemKeys", irefs.stream().map(Object::toString).toList());
                    } else {
                        sMap.put("itemKeys", List.of());
                    }
                    sMap.put("fieldFilters", List.of());
                    sources.add(sMap);
                }
            }

            Map<String, Object> targetMap = new LinkedHashMap<>();
            targetMap.put("itemKey", targetItemKey);
            targetMap.put("fieldKey", targetFieldKey);
            targetMap.put("fieldCode", targetFieldCode);

            Map<String, Object> exprMap = new LinkedHashMap<>();
            exprMap.put("type", "EXPR_TEXT");
            exprMap.put("text", exprText);
            exprMap.put("sources", sources);

            Map<String, Object> cfg = new LinkedHashMap<>();
            String level = r.get("level") != null ? r.get("level").toString().toUpperCase() : "BLOCKING";
            cfg.put("severity", "ERROR".equals(level) ? "BLOCKING" : level);
            if (r.get("message") != null) cfg.put("message", r.get("message").toString());
            if (r.get("scale") instanceof Number n) cfg.put("scale", n.intValue());
            cfg.put("tolerance", "0.01");

            Map<String, Object> ruleObj = new LinkedHashMap<>();
            ruleObj.put("ruleKey", ruleKey);
            ruleObj.put("ruleName", ruleName);
            ruleObj.put("rulePurpose", purpose);
            ruleObj.put("target", targetMap);
            ruleObj.put("expression", exprMap);
            ruleObj.put("sourceFilters", List.of());
            ruleObj.put("aggPhase", "RECALCULATE");
            ruleObj.put("config", cfg);
            converted.add(ruleObj);
            rIdx++;
        }
        return converted;
    }


    /**
     * CR-012：T1 实体明细块按 T1 字段顺序生成，字段编码取目录物理列；
     * 目录中 T1 未出现的列追加到末尾并默认隐藏。
     */
    // @feature template-designer @rule AT85
    private List<Map<String, Object>> buildEntityFieldsFromT1(Long resourceGid, String businessType,
                                                              List<Map<String, Object>> rawFields) {
        List<Map<String, Object>> catalog = loadEntityCatalogFields(resourceGid, businessType);
        Map<String, Map<String, Object>> catalogByCode = entityCatalogByCode(catalog);
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Map<String, Object> rf : rawFields) {
            String rawCode = rf.get("catalogCode") != null && !rf.get("catalogCode").toString().isBlank()
                    ? rf.get("catalogCode").toString()
                    : (rf.get("code") != null ? rf.get("code").toString() : "");
            String code = rawCode.trim().toUpperCase();
            Map<String, Object> c = catalogByCode.get(code);
            if (c == null) {
                throw new BizException("ENTITY_FIELD_UNKNOWN",
                        "T1 实体字段编码 [" + rawCode + "] 不在实体目录物理列中，请先核对目录映射");
            }
            if (!used.add(code)) {
                throw new BizException("ENTITY_FIELD_DUPLICATE", "T1 实体字段编码重复: " + code);
            }
            String fKey = rf.get("fieldKey") != null && !rf.get("fieldKey").toString().isBlank()
                    ? rf.get("fieldKey").toString() : ("FK_ENT_" + code);
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("fieldKey", fKey);
            f.put("fieldCode", code);
            f.put("fieldName", rf.get("name") != null ? rf.get("name") : c.get("fieldName"));
            f.put("dataType", c.get("dataType"));
            f.put("storagePath", code);
            f.put("catalogCode", code);
            f.put("dictCode", c.get("dictCode"));
            f.put("maxLength", c.get("maxLength"));
            f.put("precision", c.get("precision"));
            f.put("scale", c.get("scale"));
            f.put("headerPath", rf.getOrDefault("headerPath", ""));
            f.put("visible", rf.getOrDefault("visible", Boolean.TRUE.equals(c.get("visible"))));
            f.put("editable", c.get("editable"));
            f.put("readonly", !Boolean.TRUE.equals(c.get("editable")));
            f.put("required", rf.getOrDefault("required", false));
            f.put("exportable", rf.getOrDefault("exportable", c.get("exportable")));
            f.put("queryable", rf.getOrDefault("queryable", false));
            f.put("queryMode", normalizeQueryMode(rf.get("queryMode")));
            f.put("displayFormat", rf.getOrDefault("displayFormat", "PLAIN"));
            f.put("displayScale", rf.get("displayScale") != null ? rf.get("displayScale")
                    : ("NUMBER".equals(c.get("dataType")) && c.get("scale") != null ? c.get("scale") : 2));
            f.put("saveScale", rf.getOrDefault("saveScale", 6));
            out.add(f);
        }
        appendMissingCatalogFields(catalog, used, out, false);
        return out;
    }

    /** 实体目录按物理列编码索引。 */
    private Map<String, Map<String, Object>> entityCatalogByCode(List<Map<String, Object>> catalog) {
        Map<String, Map<String, Object>> byCode = new LinkedHashMap<>();
        for (Map<String, Object> c : catalog) {
            byCode.put(String.valueOf(c.get("fieldCode")).toUpperCase(), c);
        }
        return byCode;
    }

    /** 目录中草稿未出现的列追加到末尾；T1 构建时默认隐藏（保持 T1 可见列口径）。 */
    private void appendMissingCatalogFields(List<Map<String, Object>> catalog, Set<String> used,
                                            List<Map<String, Object>> out) {
        appendMissingCatalogFields(catalog, used, out, false);
    }

    /**
     * CR-016：目录新增列在保存时套用目录默认可见性（{@code useCatalogVisibility=true}）；
     * T1 构建路径仍强制隐藏，避免改变已交付模板的可见列。
     */
    private void appendMissingCatalogFields(List<Map<String, Object>> catalog, Set<String> used,
                                            List<Map<String, Object>> out, boolean useCatalogVisibility) {
        for (Map<String, Object> c : catalog) {
            String code = String.valueOf(c.get("fieldCode")).toUpperCase();
            if (used.contains(code)) continue;
            Map<String, Object> f = new LinkedHashMap<>(c);
            if (!useCatalogVisibility) {
                f.put("visible", false);
            }
            f.put("headerPath", "");
            f.put("queryable", false);
            f.put("queryMode", "EQ");
            f.put("required", false);
            out.add(f);
        }
    }

    // =========================================================================
    // WP7: 跨环境模板配置一键导出 / 预检 / 一键导入应用至草稿（无变动不生成草稿）
    // =========================================================================

    public static final String CONFIG_BUNDLE_FORMAT = "PIPELINE_TMPL_BUNDLE_V1";
    public static final String CONFIG_BUNDLE_VERSION = "1.0";

    /**
     * 一键导出单个或多个模板配置包（完全去环境物理 ID 耦合，可直接导入其他环境草稿）。
     */
    public Map<String, Object> exportConfigBundle(List<Long> tmplGids, List<Long> tmplVersionGids, String sourceMode) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        String effMode = (sourceMode != null && !sourceMode.isBlank()) ? sourceMode.trim().toUpperCase() : "PREFER_PUBLISHED";
        List<Long> targetVersionGids = new ArrayList<>();

        if (tmplVersionGids != null && !tmplVersionGids.isEmpty()) {
            targetVersionGids.addAll(tmplVersionGids);
        } else {
            List<Long> ids = tmplGids;
            if (ids == null || ids.isEmpty()) {
                ids = jdbcTemplate.queryForList(
                        "SELECT TMPL_GID FROM OOS_PC_RPT_TEMPLATE ORDER BY TMPL_CODE, TMPL_GID", Long.class);
            }
            for (Long tmplGid : ids) {
                Long verGid = resolveExportVersionGid(tmplGid, effMode);
                if (verGid != null) {
                    targetVersionGids.add(verGid);
                }
            }
        }
        if (targetVersionGids.isEmpty()) {
            throw new BizException("NOT_FOUND", "未找到可导出的模板版本，请确认已选择至少一个模板");
        }

        Map<Long, String> resourceCodeByGid = loadResourceCodeMap();
        Map<Long, String> tmplCodeByGid = loadTemplateCodeMap();
        List<Map<String, Object>> portableList = new ArrayList<>();
        for (Long verGid : targetVersionGids) {
            Map<String, Object> detail = getVersionDetail(verGid);
            Map<String, Object> portable = toPortableTemplate(detail, resourceCodeByGid, tmplCodeByGid);
            portable.put("contentHash", computeCanonicalFingerprint(portable));
            portableList.add(portable);
        }

        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("schemaFormat", CONFIG_BUNDLE_FORMAT);
        bundle.put("schemaVersion", CONFIG_BUNDLE_VERSION);
        bundle.put("exportedAt", Instant.now().toString());
        bundle.put("exportedBy", UserContext.require().getUsername());
        bundle.put("sourceMode", effMode);
        bundle.put("templateCount", portableList.size());
        bundle.put("templates", portableList);
        return bundle;
    }

    /**
     * 提供标准模板配置包样例 JSON，便于实施人员对照补充后续其他报表模板。
     */
    public Map<String, Object> getSampleConfigBundle() {
        Map<String, Object> dimFieldCode = new LinkedHashMap<>();
        dimFieldCode.put("fieldKey", "FK_ITEM_CODE");
        dimFieldCode.put("fieldCode", "itemCode");
        dimFieldCode.put("fieldName", "项目编码");
        dimFieldCode.put("dataType", "TEXT");
        dimFieldCode.put("role", "ITEM_CODE");
        dimFieldCode.put("visible", true);
        dimFieldCode.put("editable", false);
        dimFieldCode.put("exportable", true);

        Map<String, Object> dimFieldName = new LinkedHashMap<>();
        dimFieldName.put("fieldKey", "FK_ITEM_NAME");
        dimFieldName.put("fieldCode", "itemName");
        dimFieldName.put("fieldName", "项目名称");
        dimFieldName.put("dataType", "TEXT");
        dimFieldName.put("role", "ITEM_NAME");
        dimFieldName.put("visible", true);
        dimFieldName.put("editable", false);
        dimFieldName.put("exportable", true);

        Map<String, Object> f2024 = new LinkedHashMap<>();
        f2024.put("fieldKey", "FK_VAL_2024");
        f2024.put("fieldCode", "val2024");
        f2024.put("fieldName", "2024年");
        f2024.put("dataType", "NUMBER");
        f2024.put("headerPath", "管输成本/年度金额");
        f2024.put("visible", true);
        f2024.put("editable", true);
        f2024.put("exportable", true);
        f2024.put("displayFormat", "THOUSANDS");
        f2024.put("displayScale", 2);
        f2024.put("saveScale", 6);

        Map<String, Object> f2025 = new LinkedHashMap<>();
        f2025.put("fieldKey", "FK_VAL_2025");
        f2025.put("fieldCode", "val2025");
        f2025.put("fieldName", "2025年");
        f2025.put("dataType", "NUMBER");
        f2025.put("headerPath", "管输成本/年度金额");
        f2025.put("visible", true);
        f2025.put("editable", true);
        f2025.put("exportable", true);
        f2025.put("displayFormat", "THOUSANDS");
        f2025.put("displayScale", 2);
        f2025.put("saveScale", 6);

        Map<String, Object> fTotal = new LinkedHashMap<>();
        fTotal.put("fieldKey", "FK_TOTAL");
        fTotal.put("fieldCode", "totalAmt");
        fTotal.put("fieldName", "两年合计");
        fTotal.put("dataType", "NUMBER");
        fTotal.put("visible", true);
        fTotal.put("editable", false);
        fTotal.put("exportable", true);
        fTotal.put("displayFormat", "THOUSANDS");
        fTotal.put("displayScale", 2);
        fTotal.put("saveScale", 6);

        Map<String, Object> item1 = new LinkedHashMap<>();
        item1.put("itemKey", "IK_01");
        item1.put("itemCode", "01");
        item1.put("itemName", "一、材料费");
        item1.put("attrs", Map.of("itemName", "一、材料费"));
        item1.put("cellConfig", Map.of());

        Map<String, Object> item2 = new LinkedHashMap<>();
        item2.put("itemKey", "IK_02");
        item2.put("itemCode", "02");
        item2.put("itemName", "二、修理费");
        item2.put("attrs", Map.of("itemName", "二、修理费"));
        item2.put("cellConfig", Map.of());

        Map<String, Object> calcRule = new LinkedHashMap<>();
        calcRule.put("ruleKey", "RK_SAMPLE_TOTAL");
        calcRule.put("ruleName", "两年合计自动计算");
        calcRule.put("rulePurpose", "CALC");
        calcRule.put("target", Map.of("itemKey", "*", "fieldKey", "FK_TOTAL", "fieldCode", "totalAmt"));
        calcRule.put("expression", Map.of(
                "type", "EXPR_TEXT",
                "text", "v24 + v25",
                "sources", List.of(
                        Map.of("alias", "v24", "sourceKind", "CURRENT_RECORD", "fieldKey", "FK_VAL_2024", "fieldCode", "val2024", "aggMode", "SUM", "itemKeys", List.of(), "fieldFilters", List.of()),
                        Map.of("alias", "v25", "sourceKind", "CURRENT_RECORD", "fieldKey", "FK_VAL_2025", "fieldCode", "val2025", "aggMode", "SUM", "itemKeys", List.of(), "fieldFilters", List.of())
                )
        ));
        calcRule.put("sourceFilters", List.of());
        calcRule.put("aggPhase", "RECALCULATE");
        calcRule.put("config", Map.of("scale", 2));

        Map<String, Object> dimBlock = new LinkedHashMap<>();
        dimBlock.put("blockKey", "BLK_SUMMARY");
        dimBlock.put("blockName", "成本汇总维度块");
        dimBlock.put("tableType", "DIMENSION");
        dimBlock.put("storageMode", "DIM_JSON");
        dimBlock.put("businessType", "DIMENSION");
        dimBlock.put("resourceCode", null);
        dimBlock.put("matchFields", List.of("itemCode"));
        dimBlock.put("unitAggregation", Map.of("enabled", true, "forbidden", false, "fields", List.of("val2024", "val2025")));
        dimBlock.put("reportInfo", Map.of("title", "自定义成本汇总示范表", "unitInfo", "单位：万元", "instructions", "按年度填写，合计自动计算", "presetTable", false));
        dimBlock.put("fields", List.of(dimFieldCode, dimFieldName, f2024, f2025, fTotal));
        dimBlock.put("items", List.of(item1, item2));
        dimBlock.put("rules", List.of(calcRule));
        dimBlock.put("fetchPlans", List.of());

        Map<String, Object> dtlBlock = new LinkedHashMap<>();
        dtlBlock.put("blockKey", "BLK_DETAIL");
        dtlBlock.put("blockName", "合同明细块");
        dtlBlock.put("tableType", "DETAIL");
        dtlBlock.put("storageMode", "DTL_JSON");
        dtlBlock.put("businessType", "DETAIL_JSON");
        dtlBlock.put("resourceCode", null);
        dtlBlock.put("matchFields", List.of());
        dtlBlock.put("unitAggregation", Map.of("enabled", false, "forbidden", false, "fields", List.of()));
        dtlBlock.put("reportInfo", Map.of("title", "合同明细表", "unitInfo", "单位：万元", "instructions", "逐笔登记合同明细", "presetTable", false));
        Map<String, Object> dtlAmountField = new LinkedHashMap<>();
        dtlAmountField.put("fieldKey", "FK_AMOUNT");
        dtlAmountField.put("fieldCode", "amount");
        dtlAmountField.put("fieldName", "合同金额");
        dtlAmountField.put("dataType", "NUMBER");
        dtlAmountField.put("visible", true);
        dtlAmountField.put("editable", true);
        dtlAmountField.put("required", true);
        dtlAmountField.put("exportable", true);
        dtlAmountField.put("displayFormat", "THOUSANDS");
        dtlAmountField.put("displayScale", 2);
        dtlAmountField.put("saveScale", 6);
        dtlBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_CONTRACT_NO", "fieldCode", "contractNo", "fieldName", "合同编号", "dataType", "TEXT", "visible", true, "editable", true, "required", true, "exportable", true),
                dtlAmountField,
                Map.of("fieldKey", "FK_REMARK", "fieldCode", "remark", "fieldName", "备注", "dataType", "TEXT", "visible", true, "editable", true, "required", false, "exportable", true)
        ));
        dtlBlock.put("items", List.of());
        dtlBlock.put("rules", List.of());
        dtlBlock.put("fetchPlans", List.of());

        Map<String, Object> sampleTmpl = new LinkedHashMap<>();
        sampleTmpl.put("tmplCode", "SAMPLE_COST_MULTI_01");
        sampleTmpl.put("tmplName", "标准模板配置示范表（多块）");
        sampleTmpl.put("scopeType", "COMMON");
        sampleTmpl.put("manifest", Map.of(
                "tmplCode", "SAMPLE_COST_MULTI_01",
                "tmplName", "标准模板配置示范表（多块）",
                "reportTitle", "标准模板配置示范表（多块）",
                "unitInfo", "单位：万元",
                "instructions", "此文件为标准模板配置导入契约样例，可直接通过模板中心导入草稿并发布"
        ));
        sampleTmpl.put("blocks", List.of(dimBlock, dtlBlock));
        sampleTmpl.put("contentHash", computeCanonicalFingerprint(sampleTmpl));

        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("schemaFormat", CONFIG_BUNDLE_FORMAT);
        bundle.put("schemaVersion", CONFIG_BUNDLE_VERSION);
        bundle.put("exportedAt", Instant.now().toString());
        bundle.put("exportedBy", "system");
        bundle.put("templateCount", 1);
        bundle.put("templates", List.of(sampleTmpl));
        return bundle;
    }

    /**
     * 跨环境模板配置导入预检（只读不写库，逐模板判断无变动跳过/新建草稿/派生草稿/更新草稿）。
     */
    public Map<String, Object> previewConfigBundleImport(Map<String, Object> bundle, Long ownerTaskGid) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        return evaluateOrApplyBundle(bundle, ownerTaskGid, false);
    }

    /**
     * 跨环境模板配置一键导入并应用到草稿（无变动不生成草稿；有变动生成或更新草稿；绝不自动发布）。
     */
    @Transactional
    public Map<String, Object> importConfigBundleToDraft(Map<String, Object> bundle, Long ownerTaskGid) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        return evaluateOrApplyBundle(bundle, ownerTaskGid, true);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> evaluateOrApplyBundle(Map<String, Object> bundle, Long ownerTaskGid, boolean apply) {
        if (bundle == null || bundle.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "模板配置包不能为空");
        }
        List<Map<String, Object>> incomingTemplates = extractPortableTemplates(bundle);
        if (incomingTemplates.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "配置包中未包含任何有效模板定义");
        }
        // 包内模板可能互相引用（A 的规则引用 B），先按 sourceTmplCode 依赖排序，被引用者优先导入
        incomingTemplates = sortTemplatesByDependency(incomingTemplates);

        Map<String, Long> resourceGidByCode = loadResourceGidByCodeMap();
        Map<Long, String> resourceCodeByGid = loadResourceCodeMap();
        Map<Long, String> tmplCodeByGid = loadTemplateCodeMap();
        Map<String, Long> tmplGidByCode = new HashMap<>();
        tmplCodeByGid.forEach((k, v) -> tmplGidByCode.put(v, k));

        List<Map<String, Object>> itemResults = new ArrayList<>();
        int createdTemplateCount = 0;
        int createdDraftCount = 0;
        int updatedDraftCount = 0;
        int skippedNoChangeCount = 0;
        int dependencyBlockedCount = 0;
        int errorCount = 0;
        // 已确定在导入后存在的模板编码（目标环境已有或本包已成功处理），用于判断包内前向引用是否可达
        Set<String> satisfiedTmplCodes = new HashSet<>();

        for (Map<String, Object> rawTmpl : incomingTemplates) {
            String tmplCode = rawTmpl.get("tmplCode") != null ? rawTmpl.get("tmplCode").toString().trim() : "";
            String tmplName = rawTmpl.get("tmplName") != null ? rawTmpl.get("tmplName").toString().trim() : tmplCode;
            String scopeType = rawTmpl.get("scopeType") != null ? rawTmpl.get("scopeType").toString().trim().toUpperCase() : "COMMON";
            Long effOwnerTask = "TASK".equals(scopeType) ? ownerTaskGid : null;

            List<String> itemIssues = new ArrayList<>();
            List<String> dependencyIssues = new ArrayList<>();
            if ("TASK".equals(scopeType) && effOwnerTask == null) {
                itemIssues.add("该模板作用域为任务专用(TASK)，导入前请先在页面顶部选定所属监审任务，禁止静默降级为公共模板");
            }
            if (tmplCode.isBlank()) {
                itemIssues.add("缺少模板编码 tmplCode");
            }
            List<Map<String, Object>> rawBlocks = rawTmpl.get("blocks") instanceof List<?> bl
                    ? (List<Map<String, Object>>) bl : List.of();
            if (rawBlocks.isEmpty()) {
                itemIssues.add("模板至少需要包含一个数据块 blocks");
            }

            // 解析逻辑资源码 -> 本环境物理 resourceGid
            List<Map<String, Object>> resolvedBlocks = new ArrayList<>();
            for (Map<String, Object> rb : rawBlocks) {
                Map<String, Object> cb = deepCopyMap(rb);
                String resCode = cb.get("resourceCode") != null ? cb.get("resourceCode").toString().trim() : "";
                if (!resCode.isBlank()) {
                    Long rGid = resourceGidByCode.get(resCode);
                    if (rGid == null) {
                        itemIssues.add("数据块 [" + cb.get("blockKey") + "] 引用的资源编码不存在: " + resCode);
                    } else {
                        cb.put("resourceGid", rGid);
                    }
                } else if ("ENTITY".equals(cb.get("storageMode")) && cb.get("resourceGid") == null) {
                    itemIssues.add("实体数据块 [" + cb.get("blockKey") + "] 缺少 resourceCode");
                }

                if (cb.get("fetchPlans") instanceof List<?> fps) {
                    List<Map<String, Object>> newFps = new ArrayList<>();
                    for (Object fpObj : fps) {
                        if (!(fpObj instanceof Map<?, ?> fm)) continue;
                        Map<String, Object> fp = deepCopyMap((Map<String, Object>) fm);
                        String fpResCode = fp.get("resourceCode") != null ? fp.get("resourceCode").toString().trim() : "";
                        if (!fpResCode.isBlank()) {
                            Long rGid = resourceGidByCode.get(fpResCode);
                            if (rGid == null) {
                                itemIssues.add("取数方案 [" + fp.get("planKey") + "] 引用的接口资源编码不存在: " + fpResCode);
                            } else {
                                fp.put("resourceGid", rGid);
                            }
                        }
                        newFps.add(fp);
                    }
                    cb.put("fetchPlans", newFps);
                }

                if (cb.get("rules") instanceof List<?> rls) {
                    List<Map<String, Object>> newRls = new ArrayList<>();
                    for (Object rObj : rls) {
                        if (!(rObj instanceof Map<?, ?> rm)) continue;
                        Map<String, Object> r = deepCopyMap((Map<String, Object>) rm);
                        if (r.get("expression") instanceof Map<?, ?> em && em.get("sources") instanceof List<?> srcs) {
                            for (Object sObj : srcs) {
                                if (sObj instanceof Map<?, ?> sm && "EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))) {
                                    Map<String, Object> sMap = (Map<String, Object>) sm;
                                    String srcTmplCode = sMap.get("sourceTmplCode") != null ? sMap.get("sourceTmplCode").toString().trim() : "";
                                    if (!srcTmplCode.isBlank() && tmplGidByCode.containsKey(srcTmplCode)) {
                                        sMap.put("sourceTmplGid", tmplGidByCode.get(srcTmplCode));
                                    } else if (!srcTmplCode.isBlank() && !satisfiedTmplCodes.contains(srcTmplCode)) {
                                        String ruleName = String.valueOf(r.getOrDefault("ruleName", r.getOrDefault("ruleKey", "")));
                                        dependencyIssues.add("MISSING_DEPENDENCY: 模板 [" + tmplCode + "] 的规则 [" + ruleName
                                                + "] 引用的模板 [" + srcTmplCode + "] 在目标环境与本配置包中均不存在");
                                    }
                                }
                            }
                        }
                        newRls.add(r);
                    }
                    cb.put("rules", newRls);
                }
                resolvedBlocks.add(cb);
            }

            if (!itemIssues.isEmpty() || !dependencyIssues.isEmpty()) {
                boolean onlyDependency = itemIssues.isEmpty();
                if (onlyDependency) {
                    dependencyBlockedCount++;
                } else {
                    errorCount++;
                }
                List<String> allIssues = new ArrayList<>(itemIssues);
                allIssues.addAll(dependencyIssues);
                Map<String, Object> errItem = new LinkedHashMap<>();
                errItem.put("tmplCode", tmplCode);
                errItem.put("tmplName", tmplName);
                errItem.put("action", onlyDependency ? "BLOCKED_MISSING_DEPENDENCY" : "ERROR");
                errItem.put("summary", String.join("；", allIssues));
                errItem.put("issues", allIssues);
                itemResults.add(errItem);
                continue;
            }

            Map<String, Object> normalizedIncoming = normalizePortableForFingerprint(tmplCode, tmplName, scopeType,
                    rawTmpl.get("manifest") instanceof Map<?, ?> mm ? (Map<String, Object>) mm : Map.of(),
                    resolvedBlocks, resourceCodeByGid, tmplCodeByGid);
            String incomingHash = computeCanonicalFingerprint(normalizedIncoming);

            // 查找本环境已有模板
            List<Map<String, Object>> existingList;
            if ("COMMON".equals(scopeType)) {
                existingList = jdbcTemplate.queryForList(
                        "SELECT TMPL_GID, TMPL_NAME, LATEST_VERSION_GID, " +
                        "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'DRAFT') AS DRAFT_VER_GID " +
                        "FROM OOS_PC_RPT_TEMPLATE t WHERE t.TMPL_CODE = ? AND t.SCOPE_TYPE = 'COMMON'",
                        tmplCode);
            } else {
                existingList = jdbcTemplate.queryForList(
                        "SELECT TMPL_GID, TMPL_NAME, LATEST_VERSION_GID, " +
                        "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'DRAFT') AS DRAFT_VER_GID " +
                        "FROM OOS_PC_RPT_TEMPLATE t WHERE t.TMPL_CODE = ? AND t.SCOPE_TYPE = 'TASK' AND t.OWNER_TASK_GID = ?",
                        tmplCode, effOwnerTask);
            }

            String action;
            String summary;
            Long resultingDraftVerGid = null;
            Long existingTmplGid = null;

            if (existingList.isEmpty()) {
                action = "CREATED_TEMPLATE";
                summary = "目标环境不存在该模板，将新建模板并生成 V1 草稿（不自动发布）";
                createdTemplateCount++;
                if (apply) {
                    Map<String, Object> manifest = buildImportManifest(tmplCode, tmplName, rawTmpl);
                    Map<String, Object> createReq = new LinkedHashMap<>();
                    createReq.put("tmplCode", tmplCode);
                    createReq.put("tmplName", tmplName);
                    createReq.put("scopeType", scopeType);
                    createReq.put("ownerTaskGid", effOwnerTask);
                    createReq.put("reportTitle", manifest.getOrDefault("reportTitle", tmplName));
                    createReq.put("unitInfo", manifest.getOrDefault("unitInfo", "单位：万元"));
                    createReq.put("instructions", manifest.getOrDefault("instructions", ""));
                    createReq.put("blocks", resolvedBlocks);
                    Map<String, Object> created = createTemplate(createReq);
                    resultingDraftVerGid = ((Number) created.get("tmplVersionGid")).longValue();
                    existingTmplGid = ((Number) created.get("tmplGid")).longValue();
                    Map<String, Object> saveReq = new LinkedHashMap<>();
                    saveReq.put("expectedDraftRev", created.get("draftRev"));
                    saveReq.put("manifest", manifest);
                    saveReq.put("blocks", resolvedBlocks);
                    saveDraft(resultingDraftVerGid, saveReq);
                    tmplGidByCode.put(tmplCode, existingTmplGid);
                    tmplCodeByGid.put(existingTmplGid, tmplCode);
                }
            } else {
                Map<String, Object> ex = existingList.get(0);
                existingTmplGid = ((Number) ex.get("TMPL_GID")).longValue();
                Long draftVerGid = ex.get("DRAFT_VER_GID") != null ? ((Number) ex.get("DRAFT_VER_GID")).longValue() : null;
                Long latestVerGid = ex.get("LATEST_VERSION_GID") != null ? ((Number) ex.get("LATEST_VERSION_GID")).longValue() : null;
                Long baselineVerGid = draftVerGid != null ? draftVerGid : latestVerGid;

                boolean sameAsBaseline = false;
                if (baselineVerGid != null) {
                    Map<String, Object> baseDetail = getVersionDetail(baselineVerGid);
                    Map<String, Object> basePortable = toPortableTemplate(baseDetail, resourceCodeByGid, tmplCodeByGid);
                    String baseHash = computeCanonicalFingerprint(basePortable);
                    sameAsBaseline = incomingHash.equals(baseHash);
                }

                if (sameAsBaseline) {
                    action = "SKIPPED_NO_CHANGE";
                    summary = draftVerGid != null
                            ? "与当前已有草稿配置完全一致，无变动已跳过"
                            : "与当前最新发布版配置完全一致，无变动，不生成草稿";
                    resultingDraftVerGid = draftVerGid;
                    skippedNoChangeCount++;
                } else if (draftVerGid != null) {
                    action = "UPDATED_DRAFT";
                    summary = "检测到配置变动，将覆盖更新现有未发布草稿（不影响历史发布版）";
                    resultingDraftVerGid = draftVerGid;
                    updatedDraftCount++;
                    if (apply) {
                        Map<String, Object> manifest = buildImportManifest(tmplCode, tmplName, rawTmpl);
                        Map<String, Object> curDraft = getVersionDetail(draftVerGid);
                        Map<String, Object> saveReq = new LinkedHashMap<>();
                        saveReq.put("expectedDraftRev", curDraft.get("draftRev"));
                        saveReq.put("manifest", manifest);
                        saveReq.put("blocks", resolvedBlocks);
                        saveDraft(draftVerGid, saveReq);
                    }
                } else {
                    action = "CREATED_DRAFT";
                    summary = "检测到配置变动，将基于最新发布版派生新草稿（待核验后手动发布）";
                    createdDraftCount++;
                    if (apply) {
                        Map<String, Object> newDraft = createDraftFromPublished(existingTmplGid, latestVerGid);
                        resultingDraftVerGid = ((Number) newDraft.get("tmplVersionGid")).longValue();
                        Map<String, Object> manifest = buildImportManifest(tmplCode, tmplName, rawTmpl);
                        Map<String, Object> saveReq = new LinkedHashMap<>();
                        saveReq.put("expectedDraftRev", newDraft.get("draftRev"));
                        saveReq.put("manifest", manifest);
                        saveReq.put("blocks", resolvedBlocks);
                        saveDraft(resultingDraftVerGid, saveReq);
                    }
                }
            }

            satisfiedTmplCodes.add(tmplCode);
            Map<String, Object> resItem = new LinkedHashMap<>();
            resItem.put("tmplGid", existingTmplGid);
            resItem.put("tmplCode", tmplCode);
            resItem.put("tmplName", tmplName);
            resItem.put("blockCount", resolvedBlocks.size());
            resItem.put("action", action);
            resItem.put("draftVersionGid", resultingDraftVerGid);
            resItem.put("summary", summary);
            resItem.put("issues", List.of());
            itemResults.add(resItem);
        }

        if (apply && errorCount > 0) {
            throw new BizException("VALIDATION_ERROR",
                    "配置包存在 " + errorCount + " 张模板校验失败，已回滚本次导入，请先修正后重试");
        }

        if (apply) {
            auditLogService.record(ownerTaskGid, null, null, "TEMPLATE_BUNDLE_IMPORT",
                    "BUNDLE_" + incomingTemplates.size(), null, null, null,
                    Map.of("total", incomingTemplates.size(),
                            "createdTemplateCount", createdTemplateCount,
                            "createdDraftCount", createdDraftCount,
                            "updatedDraftCount", updatedDraftCount,
                            "skippedNoChangeCount", skippedNoChangeCount,
                            "dependencyBlockedCount", dependencyBlockedCount),
                    "跨环境导入模板配置包并应用至草稿");
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("applied", apply);
        resp.put("total", incomingTemplates.size());
        resp.put("createdTemplateCount", createdTemplateCount);
        resp.put("createdDraftCount", createdDraftCount);
        resp.put("updatedDraftCount", updatedDraftCount);
        resp.put("skippedNoChangeCount", skippedNoChangeCount);
        resp.put("dependencyBlockedCount", dependencyBlockedCount);
        resp.put("errorCount", errorCount);
        resp.put("canImport", errorCount == 0);
        resp.put("items", itemResults);
        return resp;
    }

    /**
     * 按包内 {@code sourceTmplCode} 依赖关系对模板做拓扑排序，保证被引用模板先导入。
     * <p>仅包内编码参与排序；引用目标环境已有模板不构成包内依赖。存在环时抛 {@code CIRCULAR_DEPENDENCY}。
     */
    // @feature template-designer
    private List<Map<String, Object>> sortTemplatesByDependency(List<Map<String, Object>> templates) {
        Map<String, Integer> orderByCode = new LinkedHashMap<>();
        for (int i = 0; i < templates.size(); i++) {
            String code = Objects.toString(templates.get(i).get("tmplCode"), "").trim();
            if (!code.isBlank()) orderByCode.putIfAbsent(code, i);
        }
        if (orderByCode.size() <= 1) return templates;

        List<Map<String, Object>> remaining = new ArrayList<>(templates);
        List<Map<String, Object>> ordered = new ArrayList<>(templates.size());
        Set<String> emittedCodes = new HashSet<>();
        while (!remaining.isEmpty()) {
            boolean progressed = false;
            for (int i = 0; i < remaining.size(); i++) {
                Map<String, Object> tmpl = remaining.get(i);
                Set<String> deps = collectPackageDependencies(tmpl, orderByCode.keySet());
                deps.removeAll(emittedCodes);
                if (deps.isEmpty()) {
                    ordered.add(tmpl);
                    String code = Objects.toString(tmpl.get("tmplCode"), "").trim();
                    if (!code.isBlank()) emittedCodes.add(code);
                    remaining.remove(i);
                    progressed = true;
                    i--;
                }
            }
            if (!progressed) {
                List<String> cycleCodes = remaining.stream()
                        .map(t -> Objects.toString(t.get("tmplCode"), "")).toList();
                throw new BizException("CIRCULAR_DEPENDENCY",
                        "配置包模板存在循环依赖，无法确定导入顺序: " + String.join(" -> ", cycleCodes));
            }
        }
        return ordered;
    }

    /** 收集单个模板对包内其他模板编码的直接依赖（仅 EXTERNAL_TEMPLATE 来源且编码属于本包）。 */
    // @feature template-designer
    private Set<String> collectPackageDependencies(Map<String, Object> tmpl, Set<String> packageCodes) {
        Set<String> deps = new LinkedHashSet<>();
        if (!(tmpl.get("blocks") instanceof List<?> blocks)) return deps;
        for (Object bObj : blocks) {
            if (!(bObj instanceof Map<?, ?> block)) continue;
            if (!(block.get("rules") instanceof List<?> rules)) continue;
            for (Object rObj : rules) {
                if (!(rObj instanceof Map<?, ?> rule)) continue;
                if (!(rule.get("expression") instanceof Map<?, ?> expr)) continue;
                if (!(expr.get("sources") instanceof List<?> sources)) continue;
                for (Object sObj : sources) {
                    if (!(sObj instanceof Map<?, ?> source)) continue;
                    if (!"EXTERNAL_TEMPLATE".equals(source.get("sourceKind"))) continue;
                    String code = Objects.toString(source.get("sourceTmplCode"), "").trim();
                    if (!code.isBlank() && packageCodes.contains(code)) deps.add(code);
                }
            }
        }
        return deps;
    }

    private Long resolveExportVersionGid(Long tmplGid, String sourceMode) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT LATEST_VERSION_GID, " +
                "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'DRAFT') AS DRAFT_VER_GID " +
                "FROM OOS_PC_RPT_TEMPLATE t WHERE t.TMPL_GID = ?", tmplGid);
        if (rows.isEmpty()) return null;
        Long latest = rows.get(0).get("LATEST_VERSION_GID") != null ? ((Number) rows.get(0).get("LATEST_VERSION_GID")).longValue() : null;
        Long draft = rows.get(0).get("DRAFT_VER_GID") != null ? ((Number) rows.get(0).get("DRAFT_VER_GID")).longValue() : null;
        if ("PREFER_DRAFT".equals(sourceMode)) {
            return draft != null ? draft : latest;
        }
        if ("LATEST_PUBLISHED".equals(sourceMode)) {
            if (latest == null) {
                throw new BizException("VALIDATION_ERROR", "模板 " + tmplGid + " 尚无已发布版本，请切换为“优先导出当前草稿”或先发布");
            }
            return latest;
        }
        return latest != null ? latest : draft;
    }

    private Map<Long, String> loadResourceCodeMap() {
        Map<Long, String> map = new HashMap<>();
        jdbcTemplate.query("SELECT RESOURCE_GID, RESOURCE_CODE FROM OOS_PC_RPT_RESOURCE", rs -> {
            map.put(rs.getLong("RESOURCE_GID"), rs.getString("RESOURCE_CODE"));
        });
        return map;
    }

    private Map<String, Long> loadResourceGidByCodeMap() {
        Map<String, Long> map = new HashMap<>();
        jdbcTemplate.query("SELECT RESOURCE_GID, RESOURCE_CODE FROM OOS_PC_RPT_RESOURCE WHERE IS_ENABLED = 1", rs -> {
            map.put(rs.getString("RESOURCE_CODE"), rs.getLong("RESOURCE_GID"));
        });
        return map;
    }

    private Map<Long, String> loadTemplateCodeMap() {
        Map<Long, String> map = new HashMap<>();
        jdbcTemplate.query("SELECT TMPL_GID, TMPL_CODE FROM OOS_PC_RPT_TEMPLATE", rs -> {
            map.put(rs.getLong("TMPL_GID"), rs.getString("TMPL_CODE"));
        });
        return map;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toPortableTemplate(Map<String, Object> detail,
                                                   Map<Long, String> resourceCodeByGid,
                                                   Map<Long, String> tmplCodeByGid) {
        String tmplCode = String.valueOf(detail.get("tmplCode"));
        String tmplName = String.valueOf(detail.get("tmplName"));
        String scopeType = String.valueOf(detail.getOrDefault("scopeType", "COMMON"));
        Map<String, Object> manifest = detail.get("manifest") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        List<Map<String, Object>> blocks = detail.get("blocks") instanceof List<?> bl
                ? (List<Map<String, Object>>) bl : List.of();
        Map<String, Object> portable = normalizePortableForFingerprint(
                tmplCode, tmplName, scopeType, manifest, blocks, resourceCodeByGid, tmplCodeByGid);
        portable.put("sourceVersionNo", detail.get("versionNo"));
        portable.put("sourceVersionState", detail.get("versionState"));
        return portable;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> normalizePortableForFingerprint(String tmplCode, String tmplName, String scopeType,
                                                                Map<String, Object> rawManifest,
                                                                List<Map<String, Object>> rawBlocks,
                                                                Map<Long, String> resourceCodeByGid,
                                                                Map<Long, String> tmplCodeByGid) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("tmplCode", tmplCode);
        manifest.put("tmplName", tmplName);
        manifest.put("reportTitle", rawManifest.getOrDefault("reportTitle", tmplName));
        manifest.put("unitInfo", rawManifest.getOrDefault("unitInfo", "单位：万元"));
        manifest.put("instructions", rawManifest.getOrDefault("instructions", ""));

        List<Map<String, Object>> normBlocks = new ArrayList<>();
        for (Map<String, Object> b : rawBlocks) {
            Map<String, Object> nb = new LinkedHashMap<>();
            String tableType = String.valueOf(b.getOrDefault("tableType", "DIMENSION"));
            String storageMode = String.valueOf(b.getOrDefault("storageMode",
                    "DIMENSION".equals(tableType) ? "DIM_JSON" : ("QUERY".equals(tableType) ? "QUERY_ONLY" : "DTL_JSON")));
            nb.put("blockKey", String.valueOf(b.getOrDefault("blockKey", "BLK_MAIN")));
            nb.put("blockName", String.valueOf(b.getOrDefault("blockName", nb.get("blockKey"))));
            nb.put("tableType", tableType);
            nb.put("storageMode", storageMode);
            nb.put("businessType", String.valueOf(b.getOrDefault("businessType", tableType)));

            String resCode = b.get("resourceCode") != null && !b.get("resourceCode").toString().isBlank()
                    ? b.get("resourceCode").toString().trim()
                    : (b.get("resourceGid") != null ? resourceCodeByGid.get(Long.parseLong(b.get("resourceGid").toString())) : null);
            nb.put("resourceCode", resCode);
            nb.put("matchFields", b.get("matchFields") instanceof List<?> mf ? mf.stream().map(Object::toString).toList() : List.of());

            Map<String, Object> agg = b.get("unitAggregation") instanceof Map<?, ?> am
                    ? new LinkedHashMap<>((Map<String, Object>) am) : new LinkedHashMap<>(Map.of("enabled", false));
            nb.put("unitAggregation", agg);
            nb.put("reportInfo", b.get("reportInfo") instanceof Map<?, ?> rm ? new LinkedHashMap<>((Map<String, Object>) rm) : Map.of());
            if (b.get("queryConfig") instanceof Map<?, ?> qm) {
                nb.put("queryConfig", new LinkedHashMap<>((Map<String, Object>) qm));
            }
            if (b.get("queryInterface") instanceof Map<?, ?> qim) {
                nb.put("queryInterface", new LinkedHashMap<>((Map<String, Object>) qim));
            }
            if (b.get("layout") instanceof Map<?, ?> lm && !lm.isEmpty()) {
                nb.put("layout", new LinkedHashMap<>((Map<String, Object>) lm));
            }

            List<Map<String, Object>> normFields = new ArrayList<>();
            if (b.get("fields") instanceof List<?> fl) {
                for (Object fo : fl) {
                    if (!(fo instanceof Map<?, ?> fm)) continue;
                    Map<String, Object> nf = deepCopyMap((Map<String, Object>) fm);
                    nf.remove("sortNo");
                    nf.remove("physicalLocked");
                    normFields.add(nf);
                }
            }
            nb.put("fields", normFields);

            List<Map<String, Object>> normItems = new ArrayList<>();
            if ("DIMENSION".equals(tableType) && b.get("items") instanceof List<?> il) {
                for (Object io : il) {
                    if (!(io instanceof Map<?, ?> im)) continue;
                    Map<String, Object> ni = new LinkedHashMap<>();
                    ni.put("itemKey", im.get("itemKey"));
                    ni.put("itemCode", im.get("itemCode"));
                    ni.put("itemName", im.get("itemName"));
                    Map<String, Object> attrs = im.get("attrs") instanceof Map<?, ?> am ? new LinkedHashMap<>((Map<String, Object>) am) : new LinkedHashMap<>();
                    if (im.get("itemName") != null) attrs.put("itemName", im.get("itemName"));
                    attrs.remove("itemCode");
                    ni.put("attrs", attrs);
                    ni.put("cellConfig", im.get("cellConfig") instanceof Map<?, ?> cm ? deepCopyMap((Map<String, Object>) cm) : Map.of());
                    normItems.add(ni);
                }
            }
            nb.put("items", normItems);

            List<Map<String, Object>> normRules = new ArrayList<>();
            if (b.get("rules") instanceof List<?> rl) {
                for (Object ro : rl) {
                    if (!(ro instanceof Map<?, ?> rm)) continue;
                    Map<String, Object> nr = deepCopyMap((Map<String, Object>) rm);
                    nr.remove("ruleGid");
                    nr.remove("sortNo");
                    if (nr.get("expression") instanceof Map<?, ?> em && em.get("sources") instanceof List<?> srcs) {
                        for (Object so : srcs) {
                            if (so instanceof Map<?, ?> sm && "EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))) {
                                Map<String, Object> sMap = (Map<String, Object>) sm;
                                if (sMap.get("sourceTmplGid") != null && (sMap.get("sourceTmplCode") == null || sMap.get("sourceTmplCode").toString().isBlank())) {
                                    String sc = tmplCodeByGid.get(Long.parseLong(sMap.get("sourceTmplGid").toString()));
                                    if (sc != null) sMap.put("sourceTmplCode", sc);
                                }
                                sMap.remove("sourceTmplGid");
                            }
                        }
                    }
                    normRules.add(nr);
                }
            }
            nb.put("rules", normRules);

            List<Map<String, Object>> normPlans = new ArrayList<>();
            if (b.get("fetchPlans") instanceof List<?> pl) {
                for (Object po : pl) {
                    if (!(po instanceof Map<?, ?> pm)) continue;
                    Map<String, Object> np = deepCopyMap((Map<String, Object>) pm);
                    String fpResCode = np.get("resourceCode") != null && !np.get("resourceCode").toString().isBlank()
                            ? np.get("resourceCode").toString().trim()
                            : (np.get("resourceGid") != null ? resourceCodeByGid.get(Long.parseLong(np.get("resourceGid").toString())) : null);
                    np.put("resourceCode", fpResCode);
                    np.remove("fetchPlanGid");
                    np.remove("resourceGid");
                    np.remove("resourceName");
                    normPlans.add(np);
                }
            }
            nb.put("fetchPlans", normPlans);
            normBlocks.add(nb);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tmplCode", tmplCode);
        out.put("tmplName", tmplName);
        out.put("scopeType", scopeType);
        out.put("manifest", manifest);
        out.put("blocks", normBlocks);
        return out;
    }


    public String computeCanonicalFingerprint(Map<String, Object> portableTmpl) {
        Map<String, Object> core = new LinkedHashMap<>();
        core.put("tmplCode", portableTmpl.get("tmplCode"));
        core.put("tmplName", portableTmpl.get("tmplName"));
        core.put("scopeType", portableTmpl.getOrDefault("scopeType", "COMMON"));
        core.put("manifest", portableTmpl.getOrDefault("manifest", Map.of()));
        core.put("blocks", portableTmpl.getOrDefault("blocks", List.of()));
        return JsonCodec.sha256(canonicalizeForHash(core));
    }

    /** 兼容既有测试反射调用，委托至纯领域 {@link DefinitionCanonicalizer#canonicalize(Object)}。 */
    private Object canonicalizeForHash(Object val) {
        return DefinitionCanonicalizer.canonicalize(val);
    }

    private List<Map<String, Object>> extractPortableTemplates(Map<String, Object> bundle) {
        if (bundle.get("templates") instanceof List<?> list) {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> m)) continue;
                Map<String, Object> tm = (Map<String, Object>) m;
                if (tm.get("versions") instanceof List<?> vers && !vers.isEmpty() && tm.get("blocks") == null) {
                    // 兼容 T1 交接包格式
                    Map<String, Object> v0 = (Map<String, Object>) vers.get(0);
                    String code = tm.get("id") != null ? tm.get("id").toString() : String.valueOf(tm.getOrDefault("code", ""));
                    String name = tm.get("name") != null ? tm.get("name").toString() : code;
                    List<Map<String, Object>> blks = buildBlocksFromT1(code, name, tm, v0);
                    Map<String, Object> converted = new LinkedHashMap<>();
                    converted.put("tmplCode", code);
                    converted.put("tmplName", name);
                    converted.put("scopeType", "COMMON");
                    converted.put("manifest", Map.of(
                            "tmplCode", code,
                            "tmplName", name,
                            "reportTitle", v0.getOrDefault("reportTitle", name),
                            "unitInfo", v0.getOrDefault("unitInfo", "单位：万元"),
                            "instructions", v0.getOrDefault("instructions", "")
                    ));
                    converted.put("blocks", blks);
                    out.add(converted);
                } else {
                    out.add(tm);
                }
            }
            return out;
        }
        if (bundle.get("tmplCode") != null && bundle.get("blocks") instanceof List<?>) {
            return List.of(bundle);
        }
        return List.of();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> buildImportManifest(String tmplCode, String tmplName, Map<String, Object> rawTmpl) {
        Map<String, Object> manifest = rawTmpl.get("manifest") instanceof Map<?, ?> mm
                ? new LinkedHashMap<>((Map<String, Object>) mm) : new LinkedHashMap<>();
        manifest.put("tmplCode", tmplCode);
        manifest.put("tmplName", tmplName);
        manifest.putIfAbsent("reportTitle", tmplName);
        manifest.putIfAbsent("unitInfo", "单位：万元");
        manifest.putIfAbsent("instructions", "");
        return manifest;
    }


    private Map<String, Object> deepCopyMap(Map<String, Object> src) {
        return JsonUtils.parseMap(JsonUtils.toJson(src));
    }
}
