package com.pipeline.report.engine.formula;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.value.DecimalUtils;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.*;

// @feature calc-validate @rule C10
public final class AstEvaluator {
    private AstEvaluator() {}

    private static final MathContext MC = new MathContext(18, RoundingMode.HALF_UP);
    private static final int MAX_EXPR_DEPTH = 64;
    private static final int MIN_ROUND_SCALE = -6;
    private static final int MAX_ROUND_SCALE = 18;

    // @feature calc-validate @rule C10
    public static BigDecimal evaluate(Map<String, Object> node) {
        return evaluate(node, Map.of(), Map.of());
    }

    public static BigDecimal evaluate(Map<String, Object> node, Map<String, Object> values,
                                      Map<String, Object> nullStrategy) {
        return evaluate(node, new Snapshot(values, Map.of(), Map.of(), Map.of(), Map.of()), nullStrategy);
    }

    /**
     * 由调用方提供当前行和各项目的值映射。跨块、跨单位、跨表来源按完整来源配置匹配，
     * SOURCE_AGG 按节点提供已保存的平铺候选行。缺少快照与快照中无匹配行含义不同。
     */
    public record Snapshot(Map<String, Object> values, Map<String, String> fieldCodeByKey,
                           Map<String, Map<String, Object>> valuesByItem,
                           Map<Map<?, ?>, BigDecimal> sourceValues,
                           Map<Map<?, ?>, List<Map<String, Object>>> sourceRows) {}

    // @feature calc-validate @rule AT76
    public static BigDecimal evaluate(Map<String, Object> node, Snapshot snapshot, Map<String, Object> nullStrategy) {
        return evalAst(node, snapshot, nullStrategy == null ? Map.of() : nullStrategy, 0);
    }

    private static BigDecimal evalAst(Map<String, Object> node, Snapshot snapshot,
                                      Map<String, Object> nullStrategy, int depth) {
        if (node == null) return null;
        if (depth > MAX_EXPR_DEPTH) {
            throw new BizException("VALIDATION_ERROR", "公式 AST 嵌套深度超过上限(" + MAX_EXPR_DEPTH + ")");
        }
        String type = String.valueOf(node.get("type"));
        switch (type) {
            case "CONST":
                return parseNumericOrThrow(node.get("value"), "公式常量");
            case "FIELD_REF": {
                String key = String.valueOf(node.get("fieldKey"));
                String code = snapshot.fieldCodeByKey().getOrDefault(key, String.valueOf(node.getOrDefault("fieldCode", key)));
                String item = Objects.toString(node.get("itemKey"), "CURRENT");
                var row = "CURRENT".equals(item) ? snapshot.values() : snapshot.valuesByItem().get(item);
                if (row == null) throw new BizException("VALIDATION_ERROR", "计算引用项目不存在: " + item);
                return parseNumericOrThrow(row.get(code), "字段 [" + code + "]");
            }
            case "SOURCE_AGG":
                return aggregate(node, snapshot, nullStrategy);
            case "BIN_OP":
                return binary(node, snapshot, nullStrategy, depth);
            case "FUNC":
                return function(node, snapshot, nullStrategy, depth);
            case "EXPR_TEXT":
                return expression(node, snapshot, nullStrategy);
            default:
                throw new BizException("VALIDATION_ERROR", "不支持的表达式节点类型: " + type);
        }
    }

    @SuppressWarnings("unchecked")
    private static BigDecimal aggregate(Map<String, Object> node, Snapshot snapshot,
                                                Map<String, Object> nullStrategy) {
        String srcFieldCode = String.valueOf(node.get("sourceFieldCode"));
        String aggMode = String.valueOf(node.getOrDefault("aggMode", "SINGLE")); // SINGLE or SUM
        List<String> filterItemKeys = node.get("itemKeys") instanceof List<?> l
                ? l.stream().map(Object::toString).toList() : List.of();
        List<Map<String, Object>> fieldFilters = node.get("fieldFilters") instanceof List<?> l
                ? (List<Map<String, Object>>) l : List.of();

        var candidateRows = snapshot.sourceRows().get(node);
        if (candidateRows == null) throw new BizException("CONFIG_REQUIRED", "缺少跨表来源快照: " + srcFieldCode);
        List<BigDecimal> matched = new ArrayList<>();
        for (Map<String, Object> r : candidateRows) {
            if (!filterItemKeys.isEmpty() && !filterItemKeys.contains(String.valueOf(r.get("__itemKey")))) {
                continue;
            }
            if (!matchesFieldFilters(r, fieldFilters)) continue;
            BigDecimal v = parseNumericOrThrow(r.get(srcFieldCode), "来源字段 [" + srcFieldCode + "]");
            matched.add(v);
        }
        if ("SINGLE".equalsIgnoreCase(aggMode)) {
            if (matched.size() > 1) {
                throw new BizException("DUPLICATE_KEY", "单值跨表取数匹配到多条记录(" + matched.size() + "条)，禁止任取第一条");
            }
            return matched.isEmpty() ? null : matched.get(0);
        } else {
            List<BigDecimal> nonNulls = matched.stream().filter(Objects::nonNull).toList();
            if (nonNulls.isEmpty()) {
                String sumEmpty = String.valueOf(nullStrategy.getOrDefault("sumEmpty", "NULL"));
                return "ZERO".equalsIgnoreCase(sumEmpty) ? BigDecimal.ZERO : null;
            }
            BigDecimal sum = BigDecimal.ZERO;
            for (BigDecimal b : nonNulls) sum = sum.add(b);
            return sum;
        }
    }

    @SuppressWarnings("unchecked")
    private static BigDecimal binary(Map<String, Object> node, Snapshot snapshot,
                                             Map<String, Object> nullStrategy, int depth) {
        String op = String.valueOf(node.get("op"));
        BigDecimal l = evalAst((Map<String, Object>) node.get("left"), snapshot, nullStrategy, depth + 1);
        BigDecimal r = evalAst((Map<String, Object>) node.get("right"), snapshot, nullStrategy, depth + 1);
        return switch (op) {
            case "+" -> {
                // C10 已确认：普通加减未填来源按 0 参与运算，双侧皆空同样得 0
                yield (l == null ? BigDecimal.ZERO : l).add(r == null ? BigDecimal.ZERO : r);
            }
            case "-" -> {
                yield (l == null ? BigDecimal.ZERO : l).subtract(r == null ? BigDecimal.ZERO : r);
            }
            case "*" -> {
                // Q07 规则级空值开关（默认 NULL，表4-14 缺值为空）
                if (l == null || r == null) {
                    String mulNull = String.valueOf(nullStrategy.getOrDefault("mulNull", "NULL"));
                    if ("ZERO".equalsIgnoreCase(mulNull)) {
                        yield (l == null ? BigDecimal.ZERO : l).multiply(r == null ? BigDecimal.ZERO : r);
                    }
                    yield null;
                }
                yield l.multiply(r);
            }
            case "/" -> {
                // C10 / AT08 已确认：比例计算分子或分母未填、分母为 0 结果为空；分子正常 0 且分母非 0 结果为 0
                if (l == null || r == null || r.compareTo(BigDecimal.ZERO) == 0) {
                    yield null;
                }
                yield l.divide(r, MC);
            }
            default -> throw new BizException("VALIDATION_ERROR", "不支持的运算符: " + op);
        };
    }

    @SuppressWarnings("unchecked")
    private static BigDecimal function(Map<String, Object> node, Snapshot snapshot,
                                               Map<String, Object> nullStrategy, int depth) {
        String fn = String.valueOf(node.get("name")).toUpperCase(Locale.ROOT);
        List<Map<String, Object>> args = (List<Map<String, Object>>) node.getOrDefault("args", List.of());
        List<BigDecimal> vals = new ArrayList<>();
        for (Map<String, Object> a : args) {
            vals.add(evalAst(a, snapshot, nullStrategy, depth + 1));
        }
        return switch (fn) {
            case "ABS" -> vals.isEmpty() || vals.get(0) == null ? null : vals.get(0).abs();
            case "ROUND" -> {
                if (vals.isEmpty() || vals.get(0) == null) yield null;
                int sc = vals.size() > 1 && vals.get(1) != null ? vals.get(1).intValue() : 2;
                if (sc < MIN_ROUND_SCALE || sc > MAX_ROUND_SCALE) {
                    throw new BizException("VALIDATION_ERROR", "ROUND 小数位超出允许范围 [" + MIN_ROUND_SCALE + ", " + MAX_ROUND_SCALE + "]: " + sc);
                }
                yield vals.get(0).setScale(sc, RoundingMode.HALF_UP);
            }
            case "MAX" -> vals.stream().filter(Objects::nonNull).max(BigDecimal::compareTo).orElse(null);
            case "MIN" -> vals.stream().filter(Objects::nonNull).min(BigDecimal::compareTo).orElse(null);
            default -> throw new BizException("VALIDATION_ERROR", "未登记的计算函数: " + fn);
        };
    }

    private static BigDecimal expression(Map<String, Object> node, Snapshot snapshot,
                                                 Map<String, Object> nullStrategy) {
        String text = Objects.toString(node.get("text"), "").trim();
        if (text.isBlank()) return null;
        Map<String, Object> values = snapshot.values();
        Map<String, Object> raw = new LinkedHashMap<>(values);
        if (node.get("sources") instanceof List<?> sources) {
            for (Object source : sources) {
                if (!(source instanceof Map<?, ?> ref)) continue;
                String alias = Objects.toString(ref.get("alias"), "").trim();
                if (alias.isBlank()) continue;
                String kind = Objects.toString(ref.get("sourceKind"), "CURRENT_RECORD");
                if ("CURRENT_RECORD".equals(kind)) {
                    raw.put(alias, values.get(Objects.toString(ref.get("fieldCode"), "")));
                } else if (Set.of("RECORD_SET", "OTHER_BLOCK", "EXTERNAL_TEMPLATE").contains(kind)) {
                    if (!snapshot.sourceValues().containsKey(ref)) {
                        throw new BizException("CONFIG_REQUIRED", "缺少来源变量快照: " + alias);
                    }
                    raw.put(alias, snapshot.sourceValues().get(ref));
                } else {
                    throw new BizException("VALIDATION_ERROR", "不支持的来源变量类型: " + kind);
                }
            }
        }
        Map<String, BigDecimal> numbers = new LinkedHashMap<>();
        raw.forEach((key, value) -> {
            try {
                numbers.put(key, DecimalUtils.parse(value));
            } catch (NumberFormatException ignored) {
                // 文本和枚举仅供条件判断。
            }
        });
        return FormulaExpressionEngine.evaluateNumeric(text, numbers, raw, nullStrategy);
    }

    private static BigDecimal parseNumericOrThrow(Object raw, String context) {
        try {
            return DecimalUtils.parse(raw);
        } catch (NumberFormatException ex) {
            throw new BizException("VALIDATION_ERROR", context + " 的值 [" + raw + "] 不是有效数值，不能参与数值计算");
        }
    }

    private static boolean matchesFieldFilters(Map<String, Object> row, List<Map<String, Object>> filters) {
        for (Map<String, Object> f : filters) {
            String col = f.get("fieldCode") != null ? f.get("fieldCode").toString() : "";
            if (col.isBlank()) continue;
            String op = f.get("op") != null ? f.get("op").toString().toUpperCase(Locale.ROOT) : "EQ";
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
