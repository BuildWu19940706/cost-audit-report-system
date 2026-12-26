package com.pipeline.report.engine.grid;

import java.util.*;

/**
 * 集中维护数据块类型、多单位选择、系统填报单位列、序号列、可见/导出列及分页序号的统一规则（CR-026）。
 * <p>纯领域引擎（ARCH-02）：零 Spring / JDBC / POI 依赖，供模板、填报、查询与导出各模块共享。</p>
 */
// @feature template-designer @rule AT96,AT97,AT98,AT99,AT104
public final class BlockDisplayPolicy {

    public static final String TABLE_TYPE_DIMENSION = "DIMENSION";
    public static final String TABLE_TYPE_DETAIL = "DETAIL";
    public static final String TABLE_TYPE_QUERY = "QUERY";

    public static final String STORAGE_ENTITY = "ENTITY";
    public static final String STORAGE_DTL_JSON = "DTL_JSON";

    public static final String UNSAVED_BLOCK_MESSAGE = "当前存在未保存的数据，请先保存后再操作。";

    private static final Set<String> BUSINESS_ORG_FIELD_CODES = Set.of(
            "COMP_NAME", "COMP_CODE", "ORG_NAME", "ORG_CODE",
            "UNIT_NAME", "UNIT_CODE", "COMPNAME", "COMPCODE",
            "ORGNAME", "ORGCODE", "UNITNAME", "UNITCODE"
    );

    private BlockDisplayPolicy() {
    }

    public static String tableType(Map<?, ?> block) {
        if (block == null || block.get("tableType") == null) {
            return TABLE_TYPE_DIMENSION;
        }
        return block.get("tableType").toString().trim().toUpperCase(Locale.ROOT);
    }

    public static String storageMode(Map<?, ?> block) {
        if (block == null || block.get("storageMode") == null) {
            return "";
        }
        return block.get("storageMode").toString().trim().toUpperCase(Locale.ROOT);
    }

    public static boolean isDimension(Map<?, ?> block) {
        return TABLE_TYPE_DIMENSION.equals(tableType(block));
    }

    public static boolean isDetail(Map<?, ?> block) {
        return TABLE_TYPE_DETAIL.equals(tableType(block));
    }

    public static boolean isQuery(Map<?, ?> block) {
        return TABLE_TYPE_QUERY.equals(tableType(block));
    }

    public static boolean isEntityDetail(Map<?, ?> block) {
        return isDetail(block) && STORAGE_ENTITY.equals(storageMode(block));
    }

    public static boolean isPublicDetail(Map<?, ?> block) {
        return isDetail(block) && !STORAGE_ENTITY.equals(storageMode(block));
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> queryConfig(Map<?, ?> block) {
        if (block != null && block.get("queryConfig") instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        return Map.of();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> reportInfo(Map<?, ?> block) {
        if (block != null && block.get("reportInfo") instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        return Map.of();
    }

    /**
     * 运行期判定数据块是否允许单位多选（AT96）：
     * - DIMENSION：永远 false（即使历史版本配置了 allowMultiOrgSelect=true，运行期也强制单选，不改写已发布定义）；
     * - DETAIL：沿用 queryConfig.allowMultiOrgSelect；
     * - QUERY：独立沿用 queryConfig.multiple（仅当旧模板缺少 multiple 键时兼容回退 allowMultiOrgSelect）。
     */
    public static boolean isMultiOrgAllowed(Map<?, ?> block) {
        if (isDimension(block)) {
            return false;
        }
        Map<String, Object> qc = queryConfig(block);
        if (isQuery(block)) {
            Object multiple = qc.get("multiple");
            if (multiple instanceof Boolean b) {
                return b;
            }
            return Boolean.TRUE.equals(qc.get("allowMultiOrgSelect"));
        }
        return Boolean.TRUE.equals(qc.get("allowMultiOrgSelect"));
    }

    /**
     * 判定明细块“多单位显示填报单位列”开关的有效值（AT97）：
     * - 非 DETAIL 块永远 false；
     * - 显式配置 Boolean 时以配置为准；
     * - 未配置（缺失或 null）时：ENTITY 缺省 false，DTL_JSON（公共明细）缺省 true。
     */
    public static boolean resolveShowReportingOrgColumn(Map<?, ?> block) {
        if (!isDetail(block)) {
            return false;
        }
        Object explicit = queryConfig(block).get("showReportingOrgColumn");
        if (explicit instanceof Boolean b) {
            return b;
        }
        return !isEntityDetail(block);
    }

    /**
     * 判定当前视图/普通导出是否展示系统“填报单位”列（AT97 / AT98）：
     * - 仅 DETAIL 块、允许单位多选、实际选择超过 1 家单位、且开关有效时返回 true；
     * - 维度与查询块永不附加系统填报单位列；
     * - 按所选单位数量判断，不随单页命中单位数变化。
     */
    public static boolean shouldDisplayReportingOrgColumn(Map<?, ?> block, int selectedOrgCount) {
        return isDetail(block)
                && isMultiOrgAllowed(block)
                && selectedOrgCount > 1
                && resolveShowReportingOrgColumn(block);
    }

    /**
     * 判定是否显示系统序号列（AT86 / AT99）：
     * - 维度块永远 false；
     * - 明细块与查询块按 reportInfo.exportOptions.showRowNo（缺省 false）。
     */
    public static boolean shouldShowRowNo(Map<?, ?> block) {
        if (isDimension(block)) {
            return false;
        }
        Map<String, Object> info = reportInfo(block);
        if (info.get("exportOptions") instanceof Map<?, ?> opts) {
            return Boolean.TRUE.equals(opts.get("showRowNo"));
        }
        return false;
    }

    /**
     * 计算当前页起始序号（1-based）：(pageNum - 1) * pageSize + 1。
     */
    public static int computeRowNoStart(int pageNum, int pageSize) {
        int safePage = Math.max(1, pageNum);
        int safeSize = Math.max(1, pageSize);
        return (safePage - 1) * safeSize + 1;
    }

    /**
     * 网格与普通本块导出使用的可见业务列（AT104）：仅看 visible != false，保持模板顺序。
     */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> visibleFields(Map<?, ?> block) {
        if (block == null || !(block.get("fields") instanceof List<?> raw)) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object obj : raw) {
            if (obj instanceof Map<?, ?> f && isFieldVisible(f)) {
                result.add((Map<String, Object>) f);
            }
        }
        return result;
    }

    /**
     * 整表导出使用的业务列（AT104 / AT107）：仅看 exportable != false，保持模板顺序。
     */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> exportableFields(Map<?, ?> block) {
        if (block == null || !(block.get("fields") instanceof List<?> raw)) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object obj : raw) {
            if (obj instanceof Map<?, ?> f && isFieldExportable(f)) {
                result.add((Map<String, Object>) f);
            }
        }
        return result;
    }

    public static boolean isFieldVisible(Map<?, ?> field) {
        return field != null && (field.get("visible") == null || Boolean.TRUE.equals(field.get("visible")));
    }

    public static boolean isFieldExportable(Map<?, ?> field) {
        return field != null && (field.get("exportable") == null || Boolean.TRUE.equals(field.get("exportable")));
    }

    /**
     * 判断块中是否存在可见的业务单位列（用于发布前非阻断提醒）。
     */
    public static boolean hasVisibleBusinessOrgField(Map<?, ?> block) {
        for (Map<String, Object> f : visibleFields(block)) {
            if (looksLikeBusinessOrgField(f)) {
                return true;
            }
        }
        return false;
    }

    public static boolean looksLikeBusinessOrgField(Map<?, ?> field) {
        if (field == null) {
            return false;
        }
        String code = Objects.toString(field.get("fieldCode"), "").trim().toUpperCase(Locale.ROOT);
        String storagePath = Objects.toString(field.get("storagePath"), "").trim().toUpperCase(Locale.ROOT);
        String name = Objects.toString(field.get("fieldName"), "").trim();
        if (BUSINESS_ORG_FIELD_CODES.contains(code) || BUSINESS_ORG_FIELD_CODES.contains(storagePath)) {
            return true;
        }
        return name.contains("单位") && !name.contains("计量单位");
    }
}
