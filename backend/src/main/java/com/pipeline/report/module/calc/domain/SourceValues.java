package com.pipeline.report.module.calc.domain;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.value.DecimalUtils;

import java.math.BigDecimal;
import java.util.*;

/** 计算、校验和预览共用字段解析、筛选和十进制聚合口径。 */
@SuppressWarnings("unchecked")
public final class SourceValues {
    private SourceValues() {}

    public record AggResult(BigDecimal value, int matchedRowCount) {}
    /**
     * 判断聚合源行是否为当前求值行，供 CALC 纵向汇总剔除本行使用。
     * 维度块按 {@code itemKey} 对齐，明细块按 {@code recordKey} 对齐。
     */
    // @feature calc-validate @rule C11
    public static boolean isCurrentRow(Map<String, Object> row, Map<String, Object> curRow) {
        if (row == null || curRow == null) return false;
        Object curItemKey = curRow.get("itemKey");
        if (curItemKey != null) {
            Object itemKey = row.get("itemKey");
            return itemKey != null && curItemKey.toString().equals(itemKey.toString());
        }
        Object curRecordKey = curRow.get("recordKey");
        if (curRecordKey != null) {
            Object recordKey = row.get("recordKey");
            return recordKey != null && curRecordKey.toString().equals(recordKey.toString());
        }
        return row == curRow;
    }
    @SuppressWarnings("unchecked")
    public static Map<String, Object> buildSourceTrace(String alias, String sourceKind, String orgScope,
                                                 Long sourceTmplGid, String sourceTmplName,
                                                 String sourceBlockKey, String sourceBlockName,
                                                 String fieldKey, String fieldCode, String fieldName,
                                                 String aggMode, BigDecimal computedVal, int matchedRowCount,
                                                 List<String> itemKeys, List<Map<String, Object>> fieldFilters,
                                                 List<String> targetCompIds) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("alias", alias);
        m.put("sourceKind", sourceKind);
        m.put("orgScope", orgScope);
        if (sourceTmplGid != null) m.put("sourceTmplGid", sourceTmplGid);
        if (sourceTmplName != null) m.put("sourceTmplName", sourceTmplName);
        m.put("sourceBlockKey", sourceBlockKey);
        m.put("sourceBlockName", sourceBlockName);
        m.put("fieldKey", fieldKey);
        m.put("fieldCode", fieldCode);
        m.put("fieldName", fieldName);
        List<String> labelParts = new ArrayList<>();
        if (sourceTmplName != null && !sourceTmplName.isBlank()) labelParts.add(sourceTmplName);
        if (sourceBlockName != null && !sourceBlockName.isBlank()) labelParts.add(sourceBlockName);
        if (fieldName != null && !fieldName.isBlank()) labelParts.add(fieldName);
        String sourceLabel = labelParts.isEmpty() ? sourceKind : String.join(" · ", labelParts);
        String computedText = computedVal != null ? computedVal.stripTrailingZeros().toPlainString() : "空";
        m.put("sourceLabel", sourceLabel);
        m.put("aggMode", aggMode);
        m.put("computedValue", computedText);
        m.put("evaluatedValue", computedText);
        m.put("matchedRowCount", matchedRowCount);
        m.put("itemKeys", itemKeys);
        m.put("fieldFilters", fieldFilters);
        m.put("targetCompIds", targetCompIds);
        return m;
    }

    @SuppressWarnings("unchecked")
    public static String resolveFieldName(Map<String, Object> blockDef, String fieldKey, String fieldCode) {
        if (blockDef == null) return fieldCode;
        for (Map<String, Object> f : (List<Map<String, Object>>) blockDef.getOrDefault("fields", List.of())) {
            if ((fieldKey != null && !fieldKey.isBlank() && fieldKey.equals(String.valueOf(f.get("fieldKey"))))
                    || (fieldCode != null && fieldCode.equals(String.valueOf(f.get("fieldCode"))))) {
                return f.get("fieldName") != null ? f.get("fieldName").toString() : fieldCode;
            }
        }
        return fieldCode;
    }

    @SuppressWarnings("unchecked")
    public static String resolveEffectiveFieldCode(Map<String, Object> blockDef, String fieldKey, String fieldCode) {
        if (fieldKey != null && !fieldKey.isBlank() && blockDef != null) {
            for (Map<String, Object> f : (List<Map<String, Object>>) blockDef.getOrDefault("fields", List.of())) {
                if (fieldKey.equals(String.valueOf(f.get("fieldKey")))) {
                    return String.valueOf(f.get("fieldCode"));
                }
            }
        }
        return fieldCode;
    }

    /**
     * 数值上下文解析：非数值文本转为可定位业务错误，不静默补 0（C10 / BUG-003）。
     * 空值与空白保持空值语义由调用方按规则处理。
     */
    public static BigDecimal parseNumericOrThrow(Object raw, String context) {
        try {
            return DecimalUtils.parse(raw);
        } catch (NumberFormatException ex) {
            throw new BizException("VALIDATION_ERROR", context + " 的值 [" + raw + "] 不是有效数值，不能参与数值计算");
        }
    }

    public static AggResult aggregateSourceRowsWithCount(Collection<Map<String, Object>> rows, Map<String, Object> blockDef,
                                                   String fieldKey, String fieldCode, List<String> itemKeys,
                                                   List<Map<String, Object>> fieldFilters, String aggMode,
                                                   Map<String, Object> nullStrategy, String alias) {
        String effCode = resolveEffectiveFieldCode(blockDef, fieldKey, fieldCode);
        List<BigDecimal> matchedValues = new ArrayList<>();
        int matchedRowCount = 0;
        for (Map<String, Object> row : rows) {
            if (itemKeys != null && !itemKeys.isEmpty()) {
                String ik = row.get("itemKey") != null ? row.get("itemKey").toString() : "";
                if (!itemKeys.contains(ik)) continue;
            }
            Map<String, Object> vals = (Map<String, Object>) row.getOrDefault("values", Map.of());
            if (fieldFilters != null && !fieldFilters.isEmpty() && !matchesFieldFilters(vals, fieldFilters)) continue;
            matchedRowCount++;
            matchedValues.add(parseNumericOrThrow(vals.get(effCode),
                    "来源变量 [" + alias + "] 字段 [" + effCode + "]"));
        }
        String mode = aggMode != null ? aggMode.toUpperCase(Locale.ROOT) : "SUM";
        if ("COUNT".equals(mode)) {
            return new AggResult(BigDecimal.valueOf(matchedRowCount), matchedRowCount);
        }
        if ("SINGLE".equals(mode)) {
            if (matchedRowCount > 1) {
                throw new BizException("DUPLICATE_KEY", "来源变量 [" + alias + "] 单值取值匹配到 " + matchedRowCount + " 条记录，请补充筛选条件或改用求和(SUM)");
            }
            return new AggResult(matchedValues.isEmpty() ? null : matchedValues.get(0), matchedRowCount);
        }
        List<BigDecimal> nonNulls = matchedValues.stream().filter(Objects::nonNull).toList();
        if (nonNulls.isEmpty()) {
            BigDecimal emptyVal = "ZERO".equalsIgnoreCase(String.valueOf(nullStrategy.getOrDefault("sumEmpty", "NULL")))
                    ? BigDecimal.ZERO : null;
            return new AggResult(emptyVal, matchedRowCount);
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal b : nonNulls) sum = sum.add(b);
        return new AggResult(sum, matchedRowCount);
    }

    public static boolean matchesFieldFilters(Map<String, Object> row, List<Map<String, Object>> filters) {
        for (Map<String, Object> f : filters) {
            String col = f.get("fieldCode") != null ? f.get("fieldCode").toString() : "";
            if (col.isBlank()) continue;
            String op = f.get("op") != null ? f.get("op").toString().toUpperCase() : "EQ";
            Object expected = f.get("value");
            Object actual = row.get(col);
            String actualStr = actual == null ? null : actual.toString().trim();
            switch (op) {
                case "IS_EMPTY" -> {
                    if (actualStr != null && !actualStr.isEmpty()) return false;
                }
                case "NOT_EMPTY" -> {
                    if (actualStr == null || actualStr.isEmpty()) return false;
                }
                case "EQ" -> {
                    if (!Objects.equals(actualStr, expected == null ? null : expected.toString().trim())) return false;
                }
                case "NEQ" -> {
                    if (Objects.equals(actualStr, expected == null ? null : expected.toString().trim())) return false;
                }
                case "IN", "NOT_IN" -> {
                    List<String> list = expected instanceof List<?> l
                            ? l.stream().map(x -> x == null ? "" : x.toString().trim()).toList()
                            : (expected == null ? List.of() : Arrays.stream(expected.toString().split("[,，]")).map(String::trim).filter(s -> !s.isEmpty()).toList());
                    boolean hit = actualStr != null && list.contains(actualStr);
                    if ("IN".equals(op) && !hit) return false;
                    if ("NOT_IN".equals(op) && hit) return false;
                }
                case "GT", "GTE", "LT", "LTE" -> {
                    BigDecimal a = DecimalUtils.parse(actual);
                    BigDecimal e = DecimalUtils.parse(expected);
                    if (a == null || e == null) return false;
                    int cmp = a.compareTo(e);
                    if ("GT".equals(op) && cmp <= 0) return false;
                    if ("GTE".equals(op) && cmp < 0) return false;
                    if ("LT".equals(op) && cmp >= 0) return false;
                    if ("LTE".equals(op) && cmp > 0) return false;
                }
            }
        }
        return true;
    }
}
