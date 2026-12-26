package com.pipeline.report.module.template.domain;
import com.pipeline.report.shared.identity.UserContext;

import com.pipeline.report.shared.error.BizException;

import java.util.*;
import java.util.function.BiFunction;

/**
 * T1 交接包与标准 Excel 导模纯领域映射器（严守 ARCH-02 / ARCH-07）：
 * <ul>
 *   <li>零 Spring / JDBC / POI / UserContext / Repository / double 依赖；</li>
 *   <li>承接 T1 模板结构映射、表 4-3 / 表 4-9 预置动态表头与社保缴纳地行映射、实体目录列对齐及标准 Excel 块构建。</li>
 * </ul>
 */
// @feature template-excel-import @rule AT85
public final class T1BlockMapper {

    /** 默认初始化为横向预置表（预置列）的参考表标识，后续均可在草稿中通过 presetTable 开关动态调整。 */
    private static final Set<String> DEFAULT_PRESET_TABLE_CODES = Set.of(
            "COST_0e182f78_S19", "COST_0e182f78_S25", "COST_0e182f78_S32",
            "S19", "S25", "S32", "T_4_3", "T_4_9", "T_4_16"
    );

    private static final Set<String> TABLE_4_3_CODES = Set.of("COST_0e182f78_S19", "S19", "T_4_3");
    private static final Set<String> TABLE_4_9_CODES = Set.of("COST_0e182f78_S25", "S25", "T_4_9");

    private T1BlockMapper() {}

    public record NormalizedReportType(String importCode, String tableType, String storageMode, String businessType) {
    }

    /**
     * 将单张 T1 模板版本定义转换为系统块结构清单。
     *
     * @param entityCatalogLoader 实体目录物理列只读加载回调 {@code (resourceGid, businessType) -> catalogFields}
     */
    // @feature template-excel-import @rule AT85
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> buildBlocksFromT1(
            String tmplCode, String tmplName, Map<String, Object> v0,
            BiFunction<Long, String, List<Map<String, Object>>> entityCatalogLoader) {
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
                result.add(convertSingleT1Block(tmplCode, bk, bn, r, entityCatalogLoader));
                idx++;
            }
        }
        if (result.isEmpty()) {
            result.add(convertSingleT1Block(tmplCode,
                    v0.get("blockCode") != null ? v0.get("blockCode").toString() : "BLK_MAIN",
                    tmplName, v0, entityCatalogLoader));
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> convertSingleT1Block(
            String tmplCode, String blockKey, String blockName, Map<String, Object> src,
            BiFunction<Long, String, List<Map<String, Object>>> entityCatalogLoader) {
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
        if ("ENTITY".equals(storageMode)) {
            List<Map<String, Object>> catalog = entityCatalogLoader.apply(resourceGid, rawReportType);
            fields.addAll(buildEntityFieldsFromT1(catalog, rawFields));
        }
        List<Map<String, Object>> loopFields = "ENTITY".equals(storageMode) ? List.of() : rawFields;
        for (Map<String, Object> rf : loopFields) {
            String fCode = rf.get("code") != null ? rf.get("code").toString().trim() : ("col_" + fIdx);
            if (fCode.isEmpty() || Set.of("REL_UNIT_GID", "TASK_GID", "DATA_VERSION_GID", "RECORD_KEY").contains(fCode.toUpperCase(Locale.ROOT))) {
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
            String dType = rf.get("type") != null ? rf.get("type").toString().toUpperCase(Locale.ROOT) : "TEXT";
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
                    String fs = fmt.toString().toUpperCase(Locale.ROOT);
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
                        if (ov.get("type") != null) normOv.put("dataType", ov.get("type").toString().toUpperCase(Locale.ROOT));
                        if (ov.get("dataType") != null) normOv.put("dataType", ov.get("dataType").toString().toUpperCase(Locale.ROOT));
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

    /**
     * CR-012：T1 实体明细块按 T1 字段顺序生成，字段编码取目录物理列；目录中 T1 未出现的列追加到末尾并默认隐藏。
     */
    // @feature template-designer @rule AT85
    public static List<Map<String, Object>> buildEntityFieldsFromT1(
            List<Map<String, Object>> catalog, List<Map<String, Object>> rawFields) {
        Map<String, Map<String, Object>> catalogByCode = new LinkedHashMap<>();
        for (Map<String, Object> c : catalog) {
            catalogByCode.put(String.valueOf(c.get("fieldCode")).toUpperCase(Locale.ROOT), c);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Map<String, Object> rf : rawFields) {
            String rawCode = rf.get("catalogCode") != null && !rf.get("catalogCode").toString().isBlank()
                    ? rf.get("catalogCode").toString()
                    : (rf.get("code") != null ? rf.get("code").toString() : "");
            String code = rawCode.trim().toUpperCase(Locale.ROOT);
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
        for (Map<String, Object> c : catalog) {
            String code = String.valueOf(c.get("fieldCode")).toUpperCase(Locale.ROOT);
            if (used.contains(code)) continue;
            Map<String, Object> f = new LinkedHashMap<>(c);
            f.put("visible", false);
            f.put("headerPath", "");
            f.put("queryable", false);
            f.put("queryMode", "EQ");
            f.put("required", false);
            out.add(f);
        }
        return out;
    }

    /** 标准 Excel 预检通过后构造持久化数据块结构。 */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> buildPersistedExcelBlock(Map<String, Object> raw, int seq) {
        String rawType = String.valueOf(raw.getOrDefault("importTypeCode", raw.getOrDefault("tableType", "")));
        NormalizedReportType nt = normalizeReportType(rawType);
        if (nt == null) {
            throw new BizException("UNSUPPORTED_TABLE_TYPE",
                    "不支持通过 Excel 导入该报表类型（" + rawType + "），仅支持 DIMENSION / DETAIL_JSON / QUERY，实体明细表请直接新建引用内部字段");
        }

        String blockKey = String.valueOf(raw.getOrDefault("blockKey", "BLK_" + seq)).trim();
        String blockName = String.valueOf(raw.getOrDefault("blockName", blockKey)).trim();

        List<Map<String, Object>> rawFields = raw.get("fields") instanceof List<?> fl
                ? (List<Map<String, Object>>) fl : List.of();
        List<Map<String, Object>> fields = new ArrayList<>();
        Set<String> usedCodes = new HashSet<>();
        List<String> aggFieldCodes = new ArrayList<>();

        if ("DIMENSION".equals(nt.tableType())) {
            fields.add(Map.of(
                    "fieldKey", "FK_ITEM_CODE", "fieldCode", "itemCode", "fieldName", "项目编码",
                    "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false, "exportable", true
            ));
            fields.add(Map.of(
                    "fieldKey", "FK_ITEM_NAME", "fieldCode", "itemName", "fieldName", "项目名称",
                    "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false, "exportable", true
            ));
            usedCodes.add("itemCode");
            usedCodes.add("itemName");
        }

        int idx = 1;
        for (Map<String, Object> rf : rawFields) {
            String fCode = String.valueOf(rf.getOrDefault("fieldCode", "col_" + idx)).trim();
            if (fCode.isEmpty() || !usedCodes.add(fCode)) continue;

            String fKey = rf.get("fieldKey") != null && !rf.get("fieldKey").toString().isBlank()
                    ? rf.get("fieldKey").toString().trim() : ("FK_" + fCode.toUpperCase(Locale.ROOT));
            boolean isQuery = "QUERY".equals(nt.tableType());
            boolean editable = !isQuery && Boolean.TRUE.equals(rf.getOrDefault("editable", true));

            Map<String, Object> f = new LinkedHashMap<>();
            f.put("fieldKey", fKey);
            f.put("fieldCode", fCode);
            f.put("fieldName", rf.getOrDefault("fieldName", fCode));
            f.put("dataType", rf.getOrDefault("dataType", "TEXT"));
            if ("ENUM".equals(f.get("dataType"))) {
                Object ec = rf.get("enumCode") != null ? rf.get("enumCode") : rf.get("dictCode");
                if (ec != null && !ec.toString().isBlank()) {
                    f.put("enumCode", ec.toString().trim());
                    f.put("dictCode", ec.toString().trim());
                }
            }
            f.put("headerPath", rf.getOrDefault("headerPath", ""));
            f.put("visible", rf.getOrDefault("visible", true));
            f.put("editable", editable);
            f.put("readonly", !editable);
            f.put("required", !isQuery && Boolean.TRUE.equals(rf.getOrDefault("required", false)));
            f.put("exportable", rf.getOrDefault("exportable", true));
            f.put("displayFormat", rf.getOrDefault("displayFormat", "PLAIN"));
            f.put("displayScale", rf.getOrDefault("displayScale", "NUMBER".equals(f.get("dataType")) ? 2 : 0));
            f.put("saveScale", rf.getOrDefault("saveScale", "NUMBER".equals(f.get("dataType")) ? 6 : 0));
            if (isQuery) {
                boolean queryable = Boolean.TRUE.equals(rf.get("queryable"));
                f.put("queryable", queryable);
                if (queryable && rf.get("queryMode") != null) {
                    f.put("queryMode", rf.get("queryMode"));
                }
            }
            if (!isQuery && Boolean.TRUE.equals(rf.get("aggregatable")) && "NUMBER".equals(f.get("dataType"))) {
                aggFieldCodes.add(fCode);
            }
            fields.add(f);
            idx++;
        }

        List<Map<String, Object>> items = "DIMENSION".equals(nt.tableType()) && raw.get("items") instanceof List<?> il
                ? (List<Map<String, Object>>) il : List.of();

        boolean enableUnitAgg = !"QUERY".equals(nt.tableType()) && Boolean.TRUE.equals(raw.get("enableUnitAgg"));
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("blockKey", blockKey);
        b.put("blockName", blockName);
        b.put("tableType", nt.tableType());
        b.put("storageMode", nt.storageMode());
        b.put("businessType", nt.businessType());
        b.put("matchFields", "DIMENSION".equals(nt.tableType()) ? List.of("itemCode") : List.of());
        b.put("unitAggregation", Map.of(
                "enabled", enableUnitAgg && !aggFieldCodes.isEmpty(),
                "forbidden", "QUERY".equals(nt.tableType()),
                "fields", aggFieldCodes
        ));
        b.put("reportInfo", Map.of(
                "title", raw.getOrDefault("reportTitle", blockName),
                "unitInfo", raw.getOrDefault("unitInfo", "单位：万元"),
                "instructions", raw.getOrDefault("instructions", ""),
                "presetTable", false
        ));
        if ("DIMENSION".equals(nt.tableType())) {
            b.put("queryConfig", Map.of(
                    "allowMultiOrgSelect", false,
                    "pagination", false,
                    "multiple", false,
                    "pageSizes", List.of(20, 50, 200, 500, 1000),
                    "defaultPageSize", 50,
                    "fixedParams", List.of()
            ));
        } else if ("QUERY".equals(nt.tableType())) {
            b.put("queryConfig", Map.of(
                    "pagination", true,
                    "multiple", true,
                    "allowMultiOrgSelect", true,
                    "pageSizes", List.of(20, 50, 200, 500),
                    "defaultPageSize", 20,
                    "fixedParams", List.of()
            ));
            String qResCode = raw.get("queryResourceCode") != null ? raw.get("queryResourceCode").toString().trim() : "";
            if (!qResCode.isEmpty()) {
                List<Map<String, Object>> rMaps = new ArrayList<>();
                for (Map<String, Object> f : fields) {
                    String fc = String.valueOf(f.get("fieldCode"));
                    rMaps.add(Map.of("sourceField", fc, "targetField", fc));
                }
                b.put("queryInterface", Map.of(
                        "resourceCode", qResCode,
                        "paramMappings", List.of(Map.of("paramName", "compCodes", "sourceType", "CTX_ORGS", "fieldCode", "")),
                        "resultMappings", rMaps
                ));
            }
        }
        b.put("fields", fields);
        b.put("items", items);
        b.put("rules", List.of());
        b.put("fetchPlans", List.of());
        return b;
    }

    public static NormalizedReportType normalizeReportType(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String u = raw.trim().toUpperCase(Locale.ROOT);
        if ("DIMENSION".equals(u) || "DIM_JSON".equals(u) || "维度表".equals(raw.trim())) {
            return new NormalizedReportType("DIMENSION", "DIMENSION", "DIM_JSON", "DIMENSION");
        }
        if ("DETAIL_JSON".equals(u) || "DTL_JSON".equals(u) || "DETAIL".equals(u) || "公共明细表".equals(raw.trim())) {
            return new NormalizedReportType("DETAIL_JSON", "DETAIL", "DTL_JSON", "DETAIL_JSON");
        }
        if ("QUERY".equals(u) || "QUERY_ONLY".equals(u) || "查询表".equals(raw.trim())) {
            return new NormalizedReportType("QUERY", "QUERY", "QUERY_ONLY", "QUERY");
        }
        return null;
    }

    public static boolean isEntityTypeAttempt(String raw) {
        if (raw == null) return false;
        String u = raw.trim().toUpperCase(Locale.ROOT);
        return u.contains("ENTITY") || raw.contains("实体") || u.startsWith("DTL_ENTITY");
    }

    public static Map<String, Object> buildTable49PlaceNameItem(List<Map<String, Object>> fields) {
        Map<String, Object> cellConfig = new LinkedHashMap<>();
        Map<String, List<Map<String, Object>>> groups = new LinkedHashMap<>();
        List<Map<String, Object>> standalone = new ArrayList<>();
        for (Map<String, Object> f : fields) {
            if (isFixedItemField(f)) continue;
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

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> convertT1ExpressionRules(Map<String, Object> src, Map<String, String> fieldCodeByKey) {
        Object rawRulesObj = src.get("expressionRules");
        if (!(rawRulesObj instanceof List<?> rawList) || rawList.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> converted = new ArrayList<>();
        int rIdx = 1;
        for (Object item : rawList) {
            if (!(item instanceof Map<?, ?> rm)) continue;
            Map<String, Object> r = (Map<String, Object>) rm;
            String rawPurpose = String.valueOf(r.getOrDefault("purpose", "CALCULATE")).toUpperCase(Locale.ROOT);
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
            String level = r.get("level") != null ? r.get("level").toString().toUpperCase(Locale.ROOT) : "BLOCKING";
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

    private static Map<String, Object> defaultTable43DynamicHeaderExport(List<Map<String, Object>> items) {
        return defaultDynamicHeaderExport(items, "ASSET_NAME", "", "LEAF_HEADER", false);
    }

    private static Map<String, Object> defaultTable49DynamicHeaderExport(List<Map<String, Object>> items) {
        return defaultDynamicHeaderExport(items, "PLACE_NAME", "IK_PLACE_NAME", "GROUP_HEADER", true);
    }

    private static Map<String, Object> defaultDynamicHeaderExport(List<Map<String, Object>> items, String sourceCode,
                                                                  String fallbackKey, String target, boolean stripPrefix) {
        String sourceKey = items.stream().filter(it -> sourceCode.equals(it.get("itemCode")))
                .map(it -> Objects.toString(it.get("itemKey"), "")).filter(key -> !key.isBlank())
                .findFirst().orElse(fallbackKey);
        return Map.of("enabled", true, "sourceItemKey", sourceKey, "sourceItemCode", sourceCode,
                "replaceTarget", target, "stripLeafGroupPrefix", stripPrefix, "hideSourceRow", true,
                "emptySlotPolicy", "HIDE_EMPTY_COLUMNS");
    }

    private static boolean isFixedItemField(Map<String, Object> field) {
        String role = Objects.toString(field.get("role"), "");
        return Set.of("ITEM_CODE", "ITEM_NAME", "FIXED_ITEM").contains(role) || Boolean.TRUE.equals(field.get("fixedItem"));
    }

    private static String normalizeHeaderPathString(Object hp) {
        if (hp == null) return "";
        if (hp instanceof List<?> l) {
            return l.stream().map(x -> x == null ? "" : x.toString().trim()).filter(s -> !s.isEmpty())
                    .reduce((a, b) -> a + "/" + b).orElse("");
        }
        return hp.toString().trim();
    }

    private static Map<String, Object> buildCellCfg(String kind, String dataType, boolean readonly, String defaultValue) {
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

    private static String normalizeQueryMode(Object raw) {
        String mode = raw == null ? "EQ" : raw.toString().trim().toUpperCase(Locale.ROOT);
        return Set.of("EQ", "LIKE", "RANGE", "IN").contains(mode) ? mode : "EQ";
    }
}
