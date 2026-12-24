package com.pipeline.report.engine.grid;

import java.util.*;
import java.util.regex.Pattern;

/**
 * 动态表头导出解析器（用于表 4-3 {@code GROUP_HEADER} 分组表头替换与表 4-9 {@code LEAF_HEADER} 叶列名替换）。
 * <p>
 * 当维度块在 {@code reportInfo.dynamicHeaderExport} 中启用动态表头时，从指定来源行提取用户填写的自定义名称，
 * 替换导出列标题并按策略隐藏空白槽位，同时保留原始分组路径（{@code _headerGroupKeyPath}）以防改名后相邻同名分组错误合并。
 */
// @feature excel-io @rule E01
public final class DynamicHeaderExportResolver {
    /** 视为“未填写有效名称”的常见占位符集合（不触发动态改名，受 hideEmpty 约束）。 */
    private static final Set<String> PLACEHOLDERS = Set.of("—", "——", "--", "-", "……", "...");
    private static final Set<String> META_ROLES = Set.of("ITEM_CODE", "ITEM_NAME", "FIXED_ITEM");

    private DynamicHeaderExportResolver() {}

    public record ResolvedBlockExport(List<Map<String, Object>> resolvedFields,
                                      List<Map<String, Object>> resolvedRows, boolean applied) {}

    // @feature excel-io @rule E01
    public static ResolvedBlockExport resolve(Map<String, Object> block, List<Map<String, Object>> exportFields,
                                              List<Map<String, Object>> dataRows) {
        if (!"DIMENSION".equals(block.get("tableType"))
                || !(block.get("reportInfo") instanceof Map<?, ?> info)
                || !(info.get("dynamicHeaderExport") instanceof Map<?, ?> config)
                || !Boolean.TRUE.equals(config.get("enabled"))) {
            return new ResolvedBlockExport(exportFields, dataRows, false);
        }
        Map<String, Object> source = findRow(dataRows, "itemKey", config.get("sourceItemKey"));
        if (source == null) source = findRow(dataRows, "itemCode", config.get("sourceItemCode"));
        if (source == null) return new ResolvedBlockExport(exportFields, dataRows, false);

        List<Map<String, Object>> body = new ArrayList<>();
        Set<Object> populated = new HashSet<>();
        for (Map<String, Object> row : dataRows) {
            if (row == source) continue;
            body.add(row);
            values(row).forEach((code, value) -> {
                if (value != null && !value.toString().isBlank()) populated.add(code);
            });
        }
        boolean hideEmpty = !"KEEP_TEMPLATE".equals(config.get("emptySlotPolicy"));
        List<Map<String, Object>> fields;
        if ("GROUP_HEADER".equals(config.get("replaceTarget"))) {
            fields = resolveGroups(exportFields, values(source), populated, hideEmpty,
                    !Boolean.FALSE.equals(config.get("stripLeafGroupPrefix")));
        } else if ("LEAF_HEADER".equals(config.get("replaceTarget"))) {
            fields = resolveLeaves(exportFields, source, populated, hideEmpty);
        } else {
            return new ResolvedBlockExport(exportFields, dataRows, false);
        }
        return new ResolvedBlockExport(fields, Boolean.FALSE.equals(config.get("hideSourceRow")) ? dataRows : body, true);
    }

    private static Map<String, Object> findRow(List<Map<String, Object>> rows, String key, Object expected) {
        if (expected == null || expected.toString().isBlank()) return null;
        return rows.stream().filter(row -> expected.equals(row.get(key))).findFirst().orElse(null);
    }

    private static Map<?, ?> values(Map<String, Object> row) {
        return row.get("values") instanceof Map<?, ?> map ? map : Map.of();
    }

    public static boolean isMeaningfulValue(Object value) {
        if (value == null) return false;
        String name = value.toString().trim();
        return !name.isBlank() && !PLACEHOLDERS.contains(name);
    }

    private static boolean isFixedMetaColumn(Map<String, Object> field) {
        return META_ROLES.contains(String.valueOf(field.get("role"))) || Boolean.TRUE.equals(field.get("fixedItem"));
    }

    /**
     * 判断叶列是否受保护（受保护列不参与动态改名，也不被 hideEmpty 隐藏）：
     * 1. 固定元数据列（ITEM_CODE/ITEM_NAME/FIXED_ITEM）；
     * 2. 来源行单元格配置为 FIXED_TEXT 或 readonly 的列；
     * 3. 未命名时的内置保护列（年度分组、运维资产名称、项目名称、备注）。
     */
    private static boolean isProtectedLeaf(Map<String, Object> field, Map<String, Object> source, boolean named) {
        if (isFixedMetaColumn(field)) return true;
        if (source.get("cellConfig") instanceof Map<?, ?> config) {
            Object cell = config.get(field.get("fieldKey"));
            if (cell == null) cell = config.get(field.get("fieldCode"));
            if (cell instanceof Map<?, ?> cfg && ("FIXED_TEXT".equals(cfg.get("kind"))
                    || Boolean.TRUE.equals(cfg.get("readonly")))) return true;
        }
        return !named && (List.of("年度").equals(HeaderAssembler.parseHeaderPath(field.get("headerPath")))
                || Set.of("运维资产名称", "项目名称", "备注").contains(String.valueOf(field.get("fieldName"))));
    }

    private static List<Map<String, Object>> resolveLeaves(List<Map<String, Object>> fields, Map<String, Object> source,
                                                            Set<Object> populated, boolean hideEmpty) {
        List<Map<String, Object>> result = new ArrayList<>();
        Map<?, ?> names = values(source);
        for (Map<String, Object> field : fields) {
            Object code = field.get("fieldCode");
            Object value = names.get(code);
            boolean named = isMeaningfulValue(value);
            if (isProtectedLeaf(field, source, named)) {
                result.add(field);
            } else if (named) {
                Map<String, Object> leaf = new LinkedHashMap<>(field);
                leaf.put("fieldName", value.toString().trim());
                // 保留原始分组键路径，避免动态改名后 HeaderAssembler 将原本不同的相邻分组错误合并
                leaf.put("_headerGroupKeyPath", HeaderAssembler.parseHeaderPath(field.get("headerPath")));
                result.add(leaf);
            } else if (!hideEmpty || populated.contains(code)) {
                // 即使开启 hideEmpty，只要正文行存在已填数据（populated）仍强制保留列以防导出丢数
                result.add(field);
            }
        }
        return result;
    }

    private static List<Map<String, Object>> resolveGroups(List<Map<String, Object>> fields, Map<?, ?> names,
                                                           Set<Object> populated, boolean hideEmpty, boolean stripPrefix) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (int start = 0; start < fields.size();) {
            Map<String, Object> first = fields.get(start);
            List<String> path = HeaderAssembler.parseHeaderPath(first.get("headerPath"));
            if (path.isEmpty() || isFixedMetaColumn(first)) {
                result.add(first);
                start++;
                continue;
            }
            int end = start + 1;
            while (end < fields.size() && !isFixedMetaColumn(fields.get(end))
                    && path.equals(HeaderAssembler.parseHeaderPath(fields.get(end).get("headerPath")))) {
                end++;
            }
            List<Map<String, Object>> group = fields.subList(start, end);
            start = end;
            String name = group.stream().map(f -> names.get(f.get("fieldCode")))
                    .filter(DynamicHeaderExportResolver::isMeaningfulValue)
                    .map(value -> value.toString().trim()).findFirst().orElse(null);
            // 仅当分组未命名且正文所有列均无数据时才允许隐藏，防止误隐含数据的分组列
            if (name == null && hideEmpty && group.stream().noneMatch(f -> populated.contains(f.get("fieldCode")))) continue;

            int last = path.size() - 1;
            String oldName = path.get(last);
            List<String> displayPath = new ArrayList<>(path);
            if (name != null) displayPath.set(last, name);
            Pattern prefix = Pattern.compile("^" + Pattern.quote(oldName) + "\\s*[/／]\\s*(?=\\S)");
            for (Map<String, Object> field : group) {
                Map<String, Object> leaf = new LinkedHashMap<>(field);
                leaf.put("headerPath", displayPath);
                // 以原始 path 作为分组边界键，确保相邻两个动态改名为同名的分组在表头中保持独立边界
                leaf.put("_headerGroupKeyPath", path);
                String title = String.valueOf(field.get("fieldName"));
                if (stripPrefix) leaf.put("fieldName", prefix.matcher(title).replaceFirst(""));
                else if (name != null) leaf.put("fieldName", title.replace(oldName, name));
                result.add(leaf);
            }
        }
        return result;
    }
}
