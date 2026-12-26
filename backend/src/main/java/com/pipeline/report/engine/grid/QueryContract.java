package com.pipeline.report.engine.grid;

import java.util.*;

/** 发布和执行使用同一份查询参数映射和筛选能力定义。 */
// @feature query-material @rule AT101 @rule AT102
public record QueryContract(Set<String> supportedModes, Set<String> filterableFields,
                            Map<String, String> targetToSourceField, boolean validOrgMapping) {
    public static final Set<String> RESERVED = Set.of("compCodes", "compCode", "compId", "compIds",
            "taskGid", "dataVersionGid", "filters", "sortBy", "sourceBatch");

    public static boolean validOrgParam(String name) {
        return !name.isBlank() && ("compCodes".equals(name) || !RESERVED.contains(name));
    }

    public static QueryContract parse(Map<String, Object> contract, Map<String, Object> qi) {
        String orgParam = Objects.toString(contract.get("multiOrgParam"), "").trim();
        int mappings = 0;
        boolean valid = validOrgParam(orgParam);
        if (qi.get("paramMappings") instanceof List<?> params) {
            for (Object item : params) {
                if (!(item instanceof Map<?, ?> pm)) continue;
                String type = Objects.toString(pm.get("sourceType"), "").trim().toUpperCase(Locale.ROOT);
                String name = Objects.toString(pm.get("paramName"), "").trim();
                if ("CTX_ORGS".equals(type)) {
                    mappings++;
                    valid &= orgParam.equals(name);
                } else if (orgParam.equals(name) || "compCodes".equals(name)
                        || "filters".equals(name) || "sortBy".equals(name) || "sourceBatch".equals(name)) {
                    valid = false;
                }
            }
        }
        Set<String> supportedModes = new HashSet<>(List.of("EQ", "LIKE", "RANGE", "IN"));
        if (contract.get("supportedFilterModes") instanceof List<?> smList && !smList.isEmpty()) {
            supportedModes.clear();
            for (Object sm : smList) {
                if (sm != null && !sm.toString().isBlank()) {
                    supportedModes.add(sm.toString().trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        Set<String> filterableFields = new HashSet<>();
        if (contract.get("filterableFields") instanceof List<?> ffList) {
            for (Object ff : ffList) {
                if (ff != null && !ff.toString().isBlank()) {
                    filterableFields.add(ff.toString().trim());
                }
            }
        }
        Map<String, String> targetToSourceField = new LinkedHashMap<>();
        if (qi.get("resultMappings") instanceof List<?> rms) {
            for (Object rmObj : rms) {
                if (!(rmObj instanceof Map<?, ?> rm)) continue;
                String sf = Objects.toString(rm.get("sourceField"), "").trim();
                String tf = Objects.toString(rm.get("targetField"), "").trim();
                if (!sf.isEmpty() && !tf.isEmpty()) {
                    targetToSourceField.put(tf, sf);
                }
            }
        }

        return new QueryContract(Set.copyOf(supportedModes), Set.copyOf(filterableFields),
                Map.copyOf(targetToSourceField), valid && mappings == 1);
    }

    public static String sortBy(Map<String, Object> contract) {
        String org = Objects.toString(contract.get("rowOrgCodeField"), "").trim();
        String key = Objects.toString(contract.get("rowUniqueKeyField"), "").trim();
        if (key.isEmpty()) key = Objects.toString(contract.get("uniqueKeyField"), "").trim();
        if (key.isEmpty() && contract.get("returnFields") instanceof List<?> fields && fields.contains("contractNo")) {
            key = "contractNo";
        }
        return key.isEmpty() ? org + ":ASC" : org + ":ASC," + key + ":ASC";
    }
}
