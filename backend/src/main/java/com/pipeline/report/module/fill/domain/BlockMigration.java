package com.pipeline.report.module.fill.domain;

import java.util.*;

// @feature fill-workspace @rule AT09
public final class BlockMigration {
    private final Map<String, String> renamed = new LinkedHashMap<>();
    private final Set<String> removed = new HashSet<>();
    private final Set<String> cleared = new HashSet<>();
    private final Map<String, String> columnSources = new LinkedHashMap<>();
    private final Set<String> oldColumns = new LinkedHashSet<>();
    private final Set<String> newColumns = new LinkedHashSet<>();

    @SuppressWarnings("unchecked")
    public BlockMigration(Map<String, Object> from, Map<String, Object> to) {
        var byKey = new HashMap<Object, Map<String, Object>>();
        for (var field : (List<Map<String, Object>>) to.get("fields")) {
            byKey.put(field.get("fieldKey"), field);
            newColumns.add(column(field));
        }
        for (var field : (List<Map<String, Object>>) from.get("fields")) {
            var next = byKey.get(field.get("fieldKey"));
            String code = field.get("fieldCode").toString();
            oldColumns.add(column(field));
            if (next == null) {
                removed.add(code);
                continue;
            }
            String target = next.get("fieldCode").toString();
            renamed.put(code, target);
            if (!Objects.equals(field.get("dataType"), next.get("dataType"))) {
                cleared.add(target);
                columnSources.put(column(next), null);
            } else {
                columnSources.put(column(next), column(field));
            }
        }
    }

    private static String column(Map<String, Object> field) {
        Object sp = field.get("storagePath");
        String col = (sp != null && !sp.toString().isBlank())
                ? sp.toString()
                : String.valueOf(field.get("fieldCode"));
        return col.trim().toUpperCase(Locale.ROOT);
    }

    public Set<String> columns() {
        var all = new LinkedHashSet<>(oldColumns);
        all.addAll(newColumns);
        return all;
    }

    public Map<String, Object> remap(Map<String, Object> source, boolean data) {
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach((key, value) -> {
            if (removed.contains(key)) return;
            String target = renamed.getOrDefault(key, key);
            if (!cleared.contains(target)) result.put(target, value);
            else if (data) result.put(target, null);
        });
        return result;
    }

    /** 先读原行，再统一写入，交换列时不会读到刚改过的新值。 */
    public Map<String, Object> physicalValues(Map<String, Object> row) {
        var values = new LinkedHashMap<String, Object>();
        for (String column : oldColumns) {
            if (!newColumns.contains(column)) values.put(column, null);
        }
        columnSources.forEach((target, source) -> {
            if (!target.equals(source)) values.put(target, source == null ? null : row.get(source));
        });
        return values;
    }
}
