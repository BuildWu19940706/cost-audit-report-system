package com.pipeline.report.shared.value;

import java.util.*;

/** 递归复制报表 JSON 集合，保留空值和字段顺序。 */
// @feature excel-io @rule AT106
public final class ImmutableData {
    private ImmutableData() {}

    public static List<Map<String, Object>> deepCopyRows(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) return List.of();
        List<Map<String, Object>> copied = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            copied.add(deepCopyMap(r));
        }
        return List.copyOf(copied);
    }

    public static Map<String, Object> deepCopyMap(Map<String, Object> src) {
        if (src == null || src.isEmpty()) return Map.of();
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : src.entrySet()) {
            out.put(e.getKey(), deepCopyValue(e.getValue()));
        }
        return Collections.unmodifiableMap(out);
    }

    private static Object deepCopyValue(Object v) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> copy = new LinkedHashMap<>();
            m.forEach((k, val) -> copy.put(String.valueOf(k), deepCopyValue(val)));
            return Collections.unmodifiableMap(copy);
        }
        if (v instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(deepCopyValue(item));
            }
            return Collections.unmodifiableList(copy);
        }
        return v;
    }
}
