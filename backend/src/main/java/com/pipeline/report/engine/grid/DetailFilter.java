package com.pipeline.report.engine.grid;

import com.pipeline.report.shared.value.DecimalUtils;
import java.math.BigDecimal;
import java.util.*;

/** 工作台、普通导出和多单位回导文件共用明细筛选语义。 */
public final class DetailFilter {
    private DetailFilter() {}

    // @feature fill-workspace @rule AT91 @rule AT103
    public static boolean matchesFilters(Map<?, ?> values, List<Map<String, Object>> fields, Map<String, Object> filters) {
        if (values == null) return false;
        for (var field : fields) {
            if (!Boolean.TRUE.equals(field.get("queryable"))) continue;
            String code = String.valueOf(field.get("fieldCode"));
            String mode = field.get("queryMode") == null ? "EQ" : field.get("queryMode").toString().trim().toUpperCase(Locale.ROOT);
            if ("NONE".equals(mode)) continue;
            Object value = values.get(code);
            if ("RANGE".equals(mode)) {
                String min = Objects.toString(filters.get(code + "_min"), "").trim();
                String max = Objects.toString(filters.get(code + "_max"), "").trim();
                if (min.isEmpty() && max.isEmpty()) continue;
                try {
                    BigDecimal number = DecimalUtils.parse(value);
                    if (number == null) return false;
                    if (!min.isEmpty() && number.compareTo(new BigDecimal(min)) < 0) return false;
                    if (!max.isEmpty() && number.compareTo(new BigDecimal(max)) > 0) return false;
                } catch (NumberFormatException invalidNumber) {
                    return false;
                }
            } else if ("IN".equals(mode)) {
                String raw = Objects.toString(filters.get(code), "").trim();
                if (raw.isEmpty()) continue;
                Set<String> allowed = new HashSet<>();
                for (String p : raw.split("[,，]")) {
                    if (!p.isBlank()) allowed.add(p.trim());
                }
                if (allowed.isEmpty()) continue;
                String actual = Objects.toString(value, "").trim();
                if (!allowed.contains(actual)) return false;
            } else {
                String filter = Objects.toString(filters.get(code), "");
                if (filter.isBlank()) continue;
                String actual = Objects.toString(value, "");
                if ("LIKE".equals(mode)) {
                    if (!actual.toLowerCase(Locale.ROOT).contains(filter.toLowerCase(Locale.ROOT))) return false;
                } else if (!actual.equals(filter)) {
                    return false;
                }
            }
        }
        return true;
    }
}
