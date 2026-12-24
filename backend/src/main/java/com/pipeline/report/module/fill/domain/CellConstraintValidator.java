package com.pipeline.report.module.fill.domain;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.api.ValidationIssue;
import com.pipeline.report.shared.value.DecimalUtils;


import java.math.BigDecimal;
import java.util.*;

// @feature fill-workspace @rule AT37
public final class CellConstraintValidator {
    private CellConstraintValidator() {}

    /** 布尔入参兼容 true/false、1/0、是/否（无法识别的非空输入返回 null，由约束校验拦截，避免静默转 false）。 */
    public static Boolean tryParseBooleanFlag(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Boolean b) return b;
        if (raw instanceof Number n) {
            BigDecimal bd = RowChangePlanner.parseQuietly(n);
            if (bd == null) return null;
            if (bd.compareTo(BigDecimal.ONE) == 0) return Boolean.TRUE;
            if (bd.compareTo(BigDecimal.ZERO) == 0) return Boolean.FALSE;
            return null;
        }
        String s = raw.toString().trim();
        if (s.isEmpty()) return null;
        if ("1".equals(s) || "true".equalsIgnoreCase(s) || "是".equals(s)) return Boolean.TRUE;
        if ("0".equals(s) || "false".equalsIgnoreCase(s) || "否".equals(s)) return Boolean.FALSE;
        return null;
    }

    /** 布尔入参兼容 true/false、1/0、是/否（前端下拉提交 true/false，目录口径按 1 是 0 否）。 */
    public static boolean parseBooleanFlag(Object raw) {
        Boolean parsed = tryParseBooleanFlag(raw);
        if (parsed != null) return parsed;
        throw new BizException("VALIDATION_ERROR", "布尔值不合法（支持 true/false、1/0、是/否）: " + raw);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Map<String, Object>> itemsByKey(Map<String, Object> block) {
        Map<String, Map<String, Object>> indexed = new HashMap<>();
        for (Map<String, Object> item : (List<Map<String, Object>>) block.getOrDefault("items", List.of())) {
            indexed.put(String.valueOf(item.get("itemKey")), item);
        }
        return indexed;
    }

    /** A dimension item can explicitly store text (e.g. a place name) in a numeric column. */
    public static Map<String, Object> cellConfigOf(Map<String, Object> field, Map<String, Object> item) {
        if (item != null && item.get("cellConfig") instanceof Map<?, ?> config) {
            Object cell = config.get(field.get("fieldKey"));
            if (cell == null) cell = config.get(field.get("fieldCode"));
            if (cell instanceof Map<?, ?> cfg) {
                Map<String, Object> res = new LinkedHashMap<>();
                cfg.forEach((k, v) -> res.put(String.valueOf(k), v));
                return res;
            }
        }
        return Map.of();
    }

    public static String cellDataType(Map<String, Object> field, Map<String, Object> item) {
        Map<String, Object> cfg = cellConfigOf(field, item);
        if (cfg.get("dataType") != null && !cfg.get("dataType").toString().isBlank()) {
            return cfg.get("dataType").toString();
        }
        return String.valueOf(field.getOrDefault("dataType", "TEXT"));
    }

    public static Map<String, Object> normalizeRowValues(Map<String, Map<String, Object>> fieldByCode,
                                                   Map<String, Object> item, Map<String, Object> raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : raw.entrySet()) {
            Map<String, Object> f = fieldByCode.get(e.getKey());
            if (f == null) continue;
            Object v = e.getValue();
            if (v == null || (v instanceof String s && s.isBlank())) {
                out.put(e.getKey(), null);
                continue;
            }
            String dt = cellDataType(f, item);
            if ("NUMBER".equals(dt)) {
                out.put(e.getKey(), DecimalUtils.toCanonicalString(DecimalUtils.parse(v)));
            } else if ("BOOLEAN".equals(dt)) {
                Boolean parsed = tryParseBooleanFlag(v);
                out.put(e.getKey(), parsed != null ? parsed : v.toString());
            } else {
                out.put(e.getKey(), v.toString());
            }
        }
        return out;
    }

    // @feature fill-workspace @rule AT37
    @SuppressWarnings("unchecked")
    public static List<ValidationIssue> validateRowConstraints(Map<String, Object> block,
                                                         Map<String, Map<String, Object>> fieldByCode,
                                                         Map<String, Map<String, Object>> itemsByKey,
                                                         List<Map<String, Object>> rows,
                                                         Map<String, Set<String>> dictionaries, boolean complete) {
        List<ValidationIssue> issues = new ArrayList<>();
        String bk = String.valueOf(block.get("blockKey"));
        for (Map<String, Object> r : rows) {
            Map<String, Object> item = r.get("itemKey") == null ? null : itemsByKey.get(r.get("itemKey"));
            String recId = r.get("itemKey") != null ? r.get("itemKey").toString() : String.valueOf(r.getOrDefault("recordKey", ""));
            Map<String, Object> vals = (Map<String, Object>) r.getOrDefault("values", Map.of());
            // 暂存允许不完整补丁，必填在完整行校验时判断。
            if (complete) {
                fieldByCode.forEach((code, field) -> {
                    if (Boolean.TRUE.equals(field.get("required")) && Objects.toString(vals.get(code), "").isBlank()) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("VALIDATION_ERROR")
                                .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(field.get("fieldKey")))
                                .message("字段 [" + field.get("fieldName") + "] 必填").build());
                    }
                });
            }
            for (Map.Entry<String, Object> e : vals.entrySet()) {
                Map<String, Object> f = fieldByCode.get(e.getKey());
                if (f == null || e.getValue() == null || e.getValue().toString().isBlank()) continue;
                String dt = cellDataType(f, item);
                if ("NUMBER".equals(dt)) {
                    try {
                        BigDecimal bd = DecimalUtils.parse(e.getValue());
                        Integer prec = f.get("precision") != null ? Integer.valueOf(f.get("precision").toString()) : null;
                        Integer scale = f.get("scale") != null ? Integer.valueOf(f.get("scale").toString())
                                : (f.get("saveScale") != null ? Integer.valueOf(f.get("saveScale").toString()) : null);
                        if ((f.get("minValue") != null && bd.compareTo(DecimalUtils.parse(f.get("minValue"))) < 0)
                                || (f.get("maxValue") != null && bd.compareTo(DecimalUtils.parse(f.get("maxValue"))) > 0)) {
                            issues.add(ValidationIssue.builder().severity("BLOCKING").code("TYPE_CONSTRAINT")
                                    .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(f.get("fieldKey")))
                                    .message("字段 [" + f.get("fieldName") + "] 数值超出范围").build());
                        }
                        if (DecimalUtils.exceedsConstraint(bd, prec, scale)) {
                            issues.add(ValidationIssue.builder().severity("BLOCKING").code("TYPE_CONSTRAINT")
                                    .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(f.get("fieldKey")))
                                    .message("字段 [" + f.get("fieldName") + "] 数值超出位数或保存精度限制: " + e.getValue()).build());
                        }
                    } catch (Exception ex) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("TYPE_CONSTRAINT")
                                .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(f.get("fieldKey")))
                                .message("字段 [" + f.get("fieldName") + "] 必须为合法数字: " + e.getValue() + " (" + ex.getClass().getSimpleName() + ":" + ex.getMessage() + ")").build());
                    }
                } else if ("TEXT".equals(dt) && f.get("maxLength") != null) {
                    int maxLen = Integer.parseInt(f.get("maxLength").toString());
                    if (e.getValue().toString().length() > maxLen) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("TYPE_CONSTRAINT")
                                .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(f.get("fieldKey")))
                                .message("字段 [" + f.get("fieldName") + "] 长度超出上限 " + maxLen).build());
                    }
                } else if ("DATE".equals(dt)) {
                    String s = e.getValue().toString().trim();
                    if (!isValidDateText(s)) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("TYPE_CONSTRAINT")
                                .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(f.get("fieldKey")))
                                .message("字段 [" + f.get("fieldName") + "] 日期格式不合法（支持 yyyy-MM-dd / yyyy-MM / yyyy）: " + s).build());
                    }
                } else if ("BOOLEAN".equals(dt)) {
                    if (tryParseBooleanFlag(e.getValue()) == null) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("VALIDATION_ERROR")
                                .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(f.get("fieldKey")))
                                .message("字段 [" + f.get("fieldName") + "] 布尔值不合法（支持 true/false、1/0、是/否）: " + e.getValue()).build());
                    }
                } else if ("ENUM".equals(dt)) {
                    String enumCode = cellEnumCode(f, item);
                    if (!enumCode.isBlank()) {
                        Set<String> allowed = dictionaries.getOrDefault(enumCode, Set.of());
                        String s = e.getValue().toString().trim();
                        if (!allowed.isEmpty() && !allowed.contains(s)) {
                            issues.add(ValidationIssue.builder().severity("BLOCKING").code("TYPE_CONSTRAINT")
                                    .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(f.get("fieldKey")))
                                    .message("字段 [" + f.get("fieldName") + "] 值 [" + s + "] 不在枚举字典 [" + enumCode + "] 允许范围内").build());
                        }
                    }
                }
            }
        }
        return issues;
    }

    public static boolean isValidDateText(String s) {
        if (s.matches("^\\d{4}$")) return true;
        if (s.matches("^\\d{4}[-/]\\d{2}$")) {
            int m = Integer.parseInt(s.substring(5, 7));
            return m >= 1 && m <= 12;
        }
        if (s.matches("^\\d{4}[-/]\\d{2}[-/]\\d{2}$")) {
            try {
                java.time.LocalDate.parse(s.replace('/', '-'));
                return true;
            } catch (Exception e) {
                return false;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    public static String cellEnumCode(Map<String, Object> f, Map<String, Object> item) {
        if (item != null && item.get("cellConfig") instanceof Map<?, ?> cc) {
            Object ovObj = cc.get(String.valueOf(f.get("fieldKey")));
            if (ovObj instanceof Map<?, ?> ov && ov.get("enumCode") != null && !ov.get("enumCode").toString().isBlank()) {
                return ov.get("enumCode").toString().trim();
            }
        }
        if (f.get("enumCode") != null && !f.get("enumCode").toString().isBlank()) return f.get("enumCode").toString().trim();
        if (f.get("dictCode") != null && !f.get("dictCode").toString().isBlank()) return f.get("dictCode").toString().trim();
        return "";
    }
}
