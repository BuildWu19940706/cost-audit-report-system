package com.pipeline.report.engine.formula;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.value.DecimalUtils;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.*;

/**
 * 安全受限公式表达式引擎（AT76）。
 * <p>
 * 支持：
 * <ul>
 *   <li>四则运算与括号：{@code + - * / ( )}（全程 {@link BigDecimal} 精确计算）</li>
 *   <li>比较与逻辑运算：{@code == = != <> > >= < <= && || !}</li>
 *   <li>条件与逻辑函数：{@code IF(cond, thenExpr, elseExpr)}、{@code AND(...)}、{@code OR(...)}、{@code NOT(x)}</li>
 *   <li>空值与数学函数：{@code ISNULL(x)}、{@code ISBLANK(x)}、{@code NVL(x, def)}、{@code COALESCE(...)}、{@code ABS(x)}、{@code ROUND(x, scale)}、{@code MAX(...)}、{@code MIN(...)}</li>
 *   <li>文本/枚举字面量：{@code 'PIPELINE'} 或 {@code "YES"}，可用于 {@code IF} 条件判断</li>
 * </ul>
 */
// @feature calc-validate @rule AT76
public final class FormulaExpressionEngine {

    private static final MathContext MC = MathContext.DECIMAL128;
    private static final int MAX_EXPR_DEPTH = 32;
    private static final int MAX_ROUND_SCALE = 18;

    private static final Set<String> SUPPORTED_FUNCTIONS = Set.of(
            "IF", "AND", "OR", "NOT",
            "ISNULL", "ISBLANK", "NVL", "COALESCE",
            "ABS", "ROUND", "MAX", "MIN"
    );

    private FormulaExpressionEngine() {}

    /**
     * 模板发布前语法预检：不依赖真实业务数据，校验括号匹配、非法字符、函数名与参数个数。
     */
    // @feature calc-validate @rule AT76
    public static void validateSyntax(String expr) {
        collectIdentifiers(expr);
    }

    /**
     * 语法预检并返回公式中引用的变量标识符（排除函数名与 {@code true/false/null}）。
     * 仅语法模式采集，字符串字面量内容不会被当作标识符。
     */
    // @feature calc-validate @rule AT76
    public static Set<String> collectIdentifiers(String expr) {
        if (expr == null || expr.isBlank()) return Set.of();
        Parser parser = new Parser(expr, Map.of(), Map.of(), Map.of(), true);
        parser.parseOr(0, true);
        parser.skipWs();
        if (parser.pos < expr.length()) {
            throw new BizException("VALIDATION_ERROR", "公式表达式包含无法识别的尾部字符: " + expr.substring(parser.pos));
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(parser.identifiers));
    }

    /**
     * 对表达式求值并返回数值结果（兼容历史纯四则运算与新 IF/函数表达式）。
     */
    // @feature calc-validate @rule AT76
    public static BigDecimal evaluateNumeric(String expr,
                                             Map<String, BigDecimal> numEnv,
                                             Map<String, Object> rawEnv,
                                             Map<String, Object> nullStrategy) {
        if (expr == null || expr.isBlank()) return null;
        Parser parser = new Parser(expr,
                numEnv != null ? numEnv : Map.of(),
                rawEnv != null ? rawEnv : Map.of(),
                nullStrategy != null ? nullStrategy : Map.of(),
                false);
        Object val = parser.parseOr(0, false);
        parser.skipWs();
        if (parser.pos < expr.length()) {
            throw new BizException("VALIDATION_ERROR", "公式表达式包含无法识别的字符: " + expr.substring(parser.pos));
        }
        return toNumber(val);
    }

    private static BigDecimal toNumber(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal bd) return bd;
        if (v instanceof Boolean b) return b ? BigDecimal.ONE : BigDecimal.ZERO;
        if (v instanceof Number n) return DecimalUtils.parse(n);
        try {
            return DecimalUtils.parse(v);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean toBoolean(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof BigDecimal bd) return bd.compareTo(BigDecimal.ZERO) != 0;
        String s = v.toString().trim();
        if (s.isEmpty() || "0".equals(s) || "false".equalsIgnoreCase(s)) return false;
        return true;
    }

    private static final class Parser {
        private final String s;
        private final Map<String, BigDecimal> numEnv;
        private final Map<String, Object> rawEnv;
        private final Map<String, Object> ns;
        private final boolean syntaxOnly;
        private final Set<String> identifiers = new LinkedHashSet<>();
        private int pos = 0;

        Parser(String s, Map<String, BigDecimal> numEnv, Map<String, Object> rawEnv,
               Map<String, Object> ns, boolean syntaxOnly) {
            this.s = s;
            this.numEnv = numEnv;
            this.rawEnv = rawEnv;
            this.ns = ns;
            this.syntaxOnly = syntaxOnly;
        }

        private void checkDepth(int depth) {
            if (depth > MAX_EXPR_DEPTH) {
                throw new BizException("VALIDATION_ERROR", "公式表达式嵌套深度超过上限(" + MAX_EXPR_DEPTH + ")");
            }
        }

        /**
         * 数值上下文严格转换：null/空白保持空值语义，非数值文本直接定位报错（C10 不补零、不静默丢弃）。
         */
        private BigDecimal requireNumber(Object v) {
            if (v == null) return null;
            if (v instanceof BigDecimal bd) return bd;
            if (v instanceof Boolean b) return b ? BigDecimal.ONE : BigDecimal.ZERO;
            if (v instanceof Number n) return DecimalUtils.parse(n);
            String text = v.toString().trim();
            if (text.isEmpty()) return null;
            try {
                return new BigDecimal(text);
            } catch (NumberFormatException ex) {
                throw new BizException("VALIDATION_ERROR",
                        "公式数值运算遇到非数值内容 [" + text + "]，表达式: " + s);
            }
        }

        private void skipWs() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        }

        private boolean match(String token) {
            skipWs();
            if (s.startsWith(token, pos)) {
                pos += token.length();
                return true;
            }
            return false;
        }

        private Object parseOr(int depth, boolean skipEval) {
            checkDepth(depth);
            Object left = parseAnd(depth, skipEval);
            while (match("||")) {
                boolean leftTrue = !skipEval && toBoolean(left);
                Object right = parseAnd(depth, skipEval || leftTrue);
                if (!skipEval) {
                    left = leftTrue || toBoolean(right);
                }
            }
            return left;
        }

        private Object parseAnd(int depth, boolean skipEval) {
            checkDepth(depth);
            Object left = parseCompare(depth, skipEval);
            while (match("&&")) {
                boolean leftTrue = !skipEval && toBoolean(left);
                Object right = parseCompare(depth, skipEval || !leftTrue);
                if (!skipEval) {
                    left = leftTrue && toBoolean(right);
                }
            }
            return left;
        }

        private Object parseCompare(int depth, boolean skipEval) {
            checkDepth(depth);
            Object left = parseAddSub(depth, skipEval);
            skipWs();
            String op = null;
            if (s.startsWith("==", pos)) { op = "=="; pos += 2; }
            else if (s.startsWith("!=", pos)) { op = "!="; pos += 2; }
            else if (s.startsWith("<>", pos)) { op = "!="; pos += 2; }
            else if (s.startsWith(">=", pos)) { op = ">="; pos += 2; }
            else if (s.startsWith("<=", pos)) { op = "<="; pos += 2; }
            else if (pos < s.length() && (s.charAt(pos) == '=' || s.charAt(pos) == '>' || s.charAt(pos) == '<')) {
                op = String.valueOf(s.charAt(pos));
                pos++;
            }
            if (op == null) return left;
            Object right = parseAddSub(depth, skipEval);
            if (skipEval) return Boolean.TRUE;
            return evalCompare(left, right, op);
        }

        private boolean evalCompare(Object left, Object right, String op) {
            if ("=".equals(op) || "==".equals(op)) {
                return valuesEqual(left, right);
            }
            if ("!=".equals(op)) {
                return !valuesEqual(left, right);
            }
            BigDecimal ln = toNumber(left);
            BigDecimal rn = toNumber(right);
            if (ln == null || rn == null) {
                return false;
            }
            int cmp = ln.compareTo(rn);
            return switch (op) {
                case ">" -> cmp > 0;
                case ">=" -> cmp >= 0;
                case "<" -> cmp < 0;
                case "<=" -> cmp <= 0;
                default -> false;
            };
        }

        private boolean valuesEqual(Object left, Object right) {
            if (left == null && right == null) return true;
            if (left == null || right == null) return false;
            if (left instanceof String ls && right instanceof String rs) {
                return ls.trim().equals(rs.trim());
            }
            if (left instanceof Boolean lb && right instanceof Boolean rb) {
                return lb.equals(rb);
            }
            BigDecimal ln = toNumber(left);
            BigDecimal rn = toNumber(right);
            if (ln != null && rn != null) {
                return ln.compareTo(rn) == 0;
            }
            return left.toString().trim().equals(right.toString().trim());
        }

        private Object parseAddSub(int depth, boolean skipEval) {
            checkDepth(depth);
            Object left = parseMulDiv(depth, skipEval);
            while (true) {
                skipWs();
                if (pos >= s.length()) break;
                char c = s.charAt(pos);
                if (c != '+' && c != '-') break;
                pos++;
                Object right = parseMulDiv(depth, skipEval);
                if (skipEval) continue;
                // C10：普通加减未填来源按 0 参与运算，双侧皆空同样得 0（不改写来源空白）
                BigDecimal l = requireNumber(left);
                BigDecimal r = requireNumber(right);
                if (c == '+') left = (l == null ? BigDecimal.ZERO : l).add(r == null ? BigDecimal.ZERO : r);
                else left = (l == null ? BigDecimal.ZERO : l).subtract(r == null ? BigDecimal.ZERO : r);
            }
            return left;
        }

        private Object parseMulDiv(int depth, boolean skipEval) {
            checkDepth(depth);
            Object left = parseUnary(depth, skipEval);
            while (true) {
                skipWs();
                if (pos >= s.length()) break;
                char c = s.charAt(pos);
                if (c != '*' && c != '/') break;
                pos++;
                Object right = parseUnary(depth, skipEval);
                if (skipEval) continue;
                BigDecimal l = requireNumber(left);
                BigDecimal r = requireNumber(right);
                if (c == '*') {
                    if (l == null || r == null) {
                        left = "ZERO".equalsIgnoreCase(String.valueOf(ns.getOrDefault("mulNull", "NULL")))
                                ? (l == null ? BigDecimal.ZERO : l).multiply(r == null ? BigDecimal.ZERO : r) : null;
                    } else {
                        left = l.multiply(r);
                    }
                } else {
                    if (l == null || r == null || r.compareTo(BigDecimal.ZERO) == 0) left = null;
                    else left = l.divide(r, MC);
                }
            }
            return left;
        }

        private Object parseUnary(int depth, boolean skipEval) {
            checkDepth(depth);
            skipWs();
            if (pos >= s.length()) {
                throw new BizException("VALIDATION_ERROR", "公式表达式不完整，缺少操作数");
            }
            char c = s.charAt(pos);
            if (c == '!') {
                pos++;
                Object v = parseUnary(depth + 1, skipEval);
                return skipEval ? Boolean.TRUE : !toBoolean(v);
            }
            if (c == '-' || c == '+') {
                pos++;
                Object v = parseUnary(depth + 1, skipEval);
                if (skipEval) return BigDecimal.ZERO;
                BigDecimal n = requireNumber(v);
                return (n != null && c == '-') ? n.negate() : n;
            }
            return parsePrimary(depth, skipEval);
        }

        private Object parsePrimary(int depth, boolean skipEval) {
            checkDepth(depth);
            skipWs();
            if (pos >= s.length()) {
                throw new BizException("VALIDATION_ERROR", "公式表达式不完整，缺少操作数");
            }
            char c = s.charAt(pos);
            if (c == '(') {
                pos++;
                Object v = parseOr(depth + 1, skipEval);
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ')') {
                    pos++;
                } else {
                    throw new BizException("VALIDATION_ERROR", "公式表达式缺少匹配的右括号 ')'");
                }
                return v;
            }
            if (c == '\'' || c == '"') {
                return parseStringLiteral(c);
            }
            if (Character.isDigit(c) || c == '.') {
                int start = pos;
                while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) pos++;
                String numStr = s.substring(start, pos);
                try {
                    return DecimalUtils.parse(numStr);
                } catch (Exception ex) {
                    throw new BizException("VALIDATION_ERROR", "公式数字字面量格式错误: " + numStr);
                }
            }
            int start = pos;
            while (pos < s.length() && (Character.isLetterOrDigit(s.charAt(pos)) || s.charAt(pos) == '_')) pos++;
            if (pos == start) {
                throw new BizException("VALIDATION_ERROR", "公式表达式包含非法字符: '" + c + "'");
            }
            String ident = s.substring(start, pos);
            skipWs();
            if (pos < s.length() && s.charAt(pos) == '(') {
                return parseFunctionCall(ident, depth + 1, skipEval);
            }
            if ("true".equalsIgnoreCase(ident)) return Boolean.TRUE;
            if ("false".equalsIgnoreCase(ident)) return Boolean.FALSE;
            if ("null".equalsIgnoreCase(ident)) return null;
            if (skipEval) {
                if (syntaxOnly) identifiers.add(ident);
                return BigDecimal.ONE;
            }
            BigDecimal numVal = numEnv.get(ident);
            if (numVal != null) {
                return numVal;
            }
            if (rawEnv.containsKey(ident)) {
                Object raw = rawEnv.get(ident);
                if (raw == null || raw.toString().isBlank()) return null;
                if (raw instanceof BigDecimal bd) return bd;
                if (raw instanceof Number n) return DecimalUtils.parse(n);
                return raw.toString();
            }
            return null;
        }

        private String parseStringLiteral(char quote) {
            pos++; // skip opening quote
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char ch = s.charAt(pos++);
                if (ch == '\\' && pos < s.length()) {
                    sb.append(s.charAt(pos++));
                } else if (ch == quote) {
                    return sb.toString();
                } else {
                    sb.append(ch);
                }
            }
            throw new BizException("VALIDATION_ERROR", "公式字符串字面量缺少结束引号 " + quote);
        }

        private Object parseFunctionCall(String name, int depth, boolean skipEval) {
            checkDepth(depth);
            String fn = name.toUpperCase(Locale.ROOT);
            if (!SUPPORTED_FUNCTIONS.contains(fn)) {
                throw new BizException("VALIDATION_ERROR", "不支持的公式函数: " + name + "（支持: " + String.join(", ", SUPPORTED_FUNCTIONS) + "）");
            }
            pos++; // skip '('
            List<Object> args = new ArrayList<>();
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ')') {
                pos++;
            } else {
                boolean ifCond = false;
                while (true) {
                    boolean argSkip = skipEval;
                    if ("IF".equals(fn) && !skipEval) {
                        if (args.size() == 1) argSkip = !ifCond;
                        else if (args.size() == 2) argSkip = ifCond;
                    }
                    Object argVal = parseOr(depth + 1, argSkip);
                    if ("IF".equals(fn) && args.isEmpty() && !skipEval) {
                        ifCond = toBoolean(argVal);
                    }
                    args.add(argVal);
                    skipWs();
                    if (pos < s.length() && s.charAt(pos) == ',') {
                        pos++;
                    } else if (pos < s.length() && s.charAt(pos) == ')') {
                        pos++;
                        break;
                    } else {
                        throw new BizException("VALIDATION_ERROR", "函数 " + name + " 缺少逗号或右括号 ')'");
                    }
                }
            }
            return evalFunction(fn, args, skipEval);
        }

        private Object evalFunction(String fn, List<Object> args, boolean skipEval) {
            switch (fn) {
                case "IF" -> {
                    if (args.size() != 3) {
                        throw new BizException("VALIDATION_ERROR", "IF 函数需要 3 个参数: IF(条件, 真值, 假值)");
                    }
                    if (skipEval) return BigDecimal.ZERO;
                    return toBoolean(args.get(0)) ? args.get(1) : args.get(2);
                }
                case "AND" -> {
                    if (args.isEmpty()) throw new BizException("VALIDATION_ERROR", "AND 函数至少需要 1 个参数");
                    if (skipEval) return Boolean.TRUE;
                    return args.stream().allMatch(FormulaExpressionEngine::toBoolean);
                }
                case "OR" -> {
                    if (args.isEmpty()) throw new BizException("VALIDATION_ERROR", "OR 函数至少需要 1 个参数");
                    if (skipEval) return Boolean.TRUE;
                    return args.stream().anyMatch(FormulaExpressionEngine::toBoolean);
                }
                case "NOT" -> {
                    if (args.size() != 1) throw new BizException("VALIDATION_ERROR", "NOT 函数需要 1 个参数");
                    if (skipEval) return Boolean.TRUE;
                    return !toBoolean(args.get(0));
                }
                case "ISNULL", "ISBLANK" -> {
                    if (args.size() != 1) throw new BizException("VALIDATION_ERROR", fn + " 函数需要 1 个参数");
                    if (skipEval) return Boolean.TRUE;
                    Object v = args.get(0);
                    return v == null || v.toString().isBlank();
                }
                case "NVL", "COALESCE" -> {
                    if (args.size() < 2) throw new BizException("VALIDATION_ERROR", fn + " 函数至少需要 2 个参数");
                    if (skipEval) return BigDecimal.ZERO;
                    for (Object a : args) {
                        if (a != null && !a.toString().isBlank()) return a;
                    }
                    return null;
                }
                case "ABS" -> {
                    if (args.size() != 1) throw new BizException("VALIDATION_ERROR", "ABS 函数需要 1 个参数");
                    if (skipEval) return BigDecimal.ZERO;
                    BigDecimal v = requireNumber(args.get(0));
                    return v == null ? null : v.abs();
                }
                case "ROUND" -> {
                    if (args.size() < 1 || args.size() > 2) throw new BizException("VALIDATION_ERROR", "ROUND 函数需要 1 或 2 个参数");
                    if (skipEval) return BigDecimal.ZERO;
                    BigDecimal v = requireNumber(args.get(0));
                    if (v == null) return null;
                    int sc = 2;
                    if (args.size() == 2) {
                        BigDecimal scNum = requireNumber(args.get(1));
                        if (scNum == null) {
                            throw new BizException("VALIDATION_ERROR", "ROUND 小数位参数必须为整数");
                        }
                        try {
                            sc = scNum.intValueExact();
                        } catch (ArithmeticException ex) {
                            throw new BizException("VALIDATION_ERROR", "ROUND 小数位参数必须为合法整数: " + scNum);
                        }
                    }
                    if (sc < 0 || sc > MAX_ROUND_SCALE) {
                        throw new BizException("VALIDATION_ERROR", "ROUND 小数位超出允许范围 [0, " + MAX_ROUND_SCALE + "]: " + sc);
                    }
                    return v.setScale(sc, RoundingMode.HALF_UP);
                }
                case "MAX" -> {
                    if (args.isEmpty()) throw new BizException("VALIDATION_ERROR", "MAX 函数至少需要 1 个参数");
                    if (skipEval) return BigDecimal.ZERO;
                    return args.stream().map(this::requireNumber).filter(Objects::nonNull)
                            .max(BigDecimal::compareTo).orElse(null);
                }
                case "MIN" -> {
                    if (args.isEmpty()) throw new BizException("VALIDATION_ERROR", "MIN 函数至少需要 1 个参数");
                    if (skipEval) return BigDecimal.ZERO;
                    return args.stream().map(this::requireNumber).filter(Objects::nonNull)
                            .min(BigDecimal::compareTo).orElse(null);
                }
                default -> throw new BizException("VALIDATION_ERROR", "不支持的函数: " + fn);
            }
        }
    }
}
