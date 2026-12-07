package com.pipeline.report.module.excel;

import com.pipeline.report.module.template.HeaderAssembler;

import java.util.*;
import java.util.regex.Pattern;

public final class DynamicHeaderExportResolver {
    private static final Set<String> PLACEHOLDERS = Set.of("—", "——", "--", "-", "……", "...");
    private static final Set<String> META_ROLES = Set.of("ITEM_CODE", "ITEM_NAME", "FIXED_ITEM");

    private DynamicHeaderExportResolver() {}

    public record ResolvedBlockExport(List<Map<String, Object>> resolvedFields,
                                      List<Map<String, Object>> resolvedRows, boolean applied) {}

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

    static boolean isMeaningfulValue(Object value) {
        if (value == null) return false;
        String name = value.toString().trim();
        return !name.isBlank() && !PLACEHOLDERS.contains(name);
    }

    private static boolean isFixedMetaColumn(Map<String, Object> field) {
        return META_ROLES.contains(String.valueOf(field.get("role"))) || Boolean.TRUE.equals(field.get("fixedItem"));
    }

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
                leaf.put("_headerGroupKeyPath", HeaderAssembler.parseHeaderPath(field.get("headerPath")));
                result.add(leaf);
            } else if (!hideEmpty || populated.contains(code)) {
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
            if (name == null && hideEmpty && group.stream().noneMatch(f -> populated.contains(f.get("fieldCode")))) continue;

            int last = path.size() - 1;
            String oldName = path.get(last);
            List<String> displayPath = new ArrayList<>(path);
            if (name != null) displayPath.set(last, name);
            Pattern prefix = Pattern.compile("^" + Pattern.quote(oldName) + "\\s*[/／]\\s*(?=\\S)");
            for (Map<String, Object> field : group) {
                Map<String, Object> leaf = new LinkedHashMap<>(field);
                leaf.put("headerPath", displayPath);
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
