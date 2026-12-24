package com.pipeline.report.engine.formula;

import com.pipeline.report.engine.period.PeriodRuleCalculator;
import com.pipeline.report.shared.error.BizException;

import java.util.*;

/** 边由计算目标指向来源，按依赖优先的顺序返回计算节点。 */
// @feature calc-validate @rule C08
public final class RuleDependencyGraph {
    private RuleDependencyGraph() {}

    // @feature calc-validate @rule C08
    @SuppressWarnings("unchecked")
    public static List<String> templateOrder(List<Map<String, Object>> blocks) {
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (var block : blocks) byKey.put(String.valueOf(block.get("blockKey")), block);
        Map<String, Set<String>> deps = new LinkedHashMap<>();
        for (var block : blocks) {
            String key = String.valueOf(block.get("blockKey"));
            for (var rule : (List<Map<String, Object>>) block.getOrDefault("rules", List.of())) {
                if (!"CALC".equals(rule.get("rulePurpose")) || !(rule.get("target") instanceof Map<?, ?> target)) continue;
                String node = key + ":" + normalizeItemKey(target.get("itemKey")) + ":" + target.get("fieldKey");
                var expr = (Map<String, Object>) rule.get("expression");
                deps.computeIfAbsent(node, ignored -> new LinkedHashSet<>()).addAll(extractRuleDeps(key, expr, byKey));
            }
        }
        return order(deps, "检出模板规则循环依赖：");
    }

    private static String normalizeItemKey(Object raw) {
        String value = raw != null ? raw.toString().trim() : "";
        return value.isEmpty() || "CURRENT".equals(value) ? "*" : value;
    }

    @SuppressWarnings("unchecked")
    private static Set<String> extractRuleDeps(String defaultBlock, Map<String, Object> expr, Map<String, Map<String, Object>> blockByKey) {
        Set<String> deps = new LinkedHashSet<>();
        if (expr == null) return deps;
        String type = String.valueOf(expr.get("type"));
        if ("EXPR_TEXT".equals(type) && expr.get("sources") instanceof List<?> srcs) {
            for (Object sObj : srcs) {
                if (!(sObj instanceof Map<?, ?> sm)) continue;
                String srcKind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
                if ("EXTERNAL_TEMPLATE".equals(srcKind)) continue;
                String srcBk = "OTHER_BLOCK".equals(srcKind) && sm.get("sourceBlockKey") != null
                        ? sm.get("sourceBlockKey").toString() : defaultBlock;
                String fc = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : "";
                String fk = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
                if (fk.isBlank() && blockByKey.containsKey(srcBk)) {
                    List<Map<String, Object>> fs = (List<Map<String, Object>>) blockByKey.get(srcBk).getOrDefault("fields", List.of());
                    for (Map<String, Object> f : fs) {
                        if (fc.equals(String.valueOf(f.get("fieldCode")))) {
                            fk = String.valueOf(f.get("fieldKey"));
                            break;
                        }
                    }
                }
                if (fk.isBlank()) fk = fc;
                if (sm.get("itemKeys") instanceof List<?> iks && !iks.isEmpty()) {
                    for (Object ik : iks) {
                        deps.add(srcBk + ":" + ik + ":" + fk);
                    }
                } else {
                    deps.add(srcBk + ":*:" + fk);
                }
            }
        } else if ("FIELD_REF".equals(type)) {
            String bk = expr.get("blockKey") != null ? expr.get("blockKey").toString() : defaultBlock;
            String ik = normalizeItemKey(expr.get("itemKey"));
            String fk = String.valueOf(expr.get("fieldKey"));
            deps.add(bk + ":" + ik + ":" + fk);
        } else if ("BIN_OP".equals(type)) {
            deps.addAll(extractRuleDeps(defaultBlock, (Map<String, Object>) expr.get("left"), blockByKey));
            deps.addAll(extractRuleDeps(defaultBlock, (Map<String, Object>) expr.get("right"), blockByKey));
        } else if ("FUNC".equals(type) && expr.get("args") instanceof List<?> args) {
            for (Object a : args) {
                if (a instanceof Map<?, ?> m) {
                    deps.addAll(extractRuleDeps(defaultBlock, (Map<String, Object>) m, blockByKey));
                }
            }
        }
        return deps;
    }

    private record PeriodSourceRef(String blockKey, String sourcePeriod) {}

    // @feature calc-validate @rule AT84
    @SuppressWarnings("unchecked")
    public static List<String> periodOrder(List<Map<String, Object>> blocks, List<String> periods) {
        Map<String, Set<String>> deps = new LinkedHashMap<>();
        Set<String> knownBlocks = new HashSet<>();
        for (var block : blocks) knownBlocks.add(String.valueOf(block.get("blockKey")));
        for (var block : blocks) {
            if ("QUERY".equals(block.get("tableType"))) continue;
            String key = String.valueOf(block.get("blockKey"));
            List<PeriodSourceRef> refs = new ArrayList<>();
            for (var rule : (List<Map<String, Object>>) block.getOrDefault("rules", List.of())) {
                if ("CALC".equals(rule.get("rulePurpose"))) {
                    collectPeriodSourceRefs((Map<String, Object>) rule.get("expression"), refs);
                }
            }
            for (String period : periods) {
                var sources = deps.computeIfAbsent(key + "@" + period, ignored -> new LinkedHashSet<>());
                for (var ref : refs) {
                    if (!knownBlocks.contains(ref.blockKey()) || ref.blockKey().isBlank() || ref.blockKey().equals(key)) continue;
                    for (String source : PeriodRuleCalculator.resolveRelativePeriods(periods, period, ref.sourcePeriod())) {
                        sources.add(ref.blockKey() + "@" + source);
                    }
                }
            }
        }
        return order(deps, "检出跨期循环依赖（块 × 期间）：");
    }

    @SuppressWarnings("unchecked")
    private static void collectPeriodSourceRefs(Map<String, Object> expr, List<PeriodSourceRef> out) {
        if (expr == null) return;
        String type = String.valueOf(expr.getOrDefault("type", ""));
        if ("EXPR_TEXT".equals(type) && expr.get("sources") instanceof List<?> srcs) {
            for (Object sObj : srcs) {
                if (sObj instanceof Map<?, ?> sm && "OTHER_BLOCK".equals(sm.get("sourceKind"))
                        && sm.get("sourceBlockKey") != null) {
                    String mode = sm.get("sourcePeriod") != null ? sm.get("sourcePeriod").toString() : "CURRENT";
                    out.add(new PeriodSourceRef(sm.get("sourceBlockKey").toString(), mode));
                }
            }
        } else if ("FIELD_REF".equals(type) && expr.get("blockKey") != null) {
            out.add(new PeriodSourceRef(expr.get("blockKey").toString(), "CURRENT"));
        } else if ("BIN_OP".equals(type)) {
            collectPeriodSourceRefs((Map<String, Object>) expr.get("left"), out);
            collectPeriodSourceRefs((Map<String, Object>) expr.get("right"), out);
        } else if ("FUNC".equals(type) && expr.get("args") instanceof List<?> args) {
            for (Object a : args) {
                if (a instanceof Map<?, ?> m) collectPeriodSourceRefs((Map<String, Object>) m, out);
            }
        }
    }

    private record Frame(String node, Iterator<String> sources) {}

    private static List<String> order(Map<String, Set<String>> deps, String message) {
        Set<String> done = new LinkedHashSet<>();
        Set<String> path = new LinkedHashSet<>();
        Deque<Frame> stack = new ArrayDeque<>();
        for (String root : deps.keySet()) {
            if (done.contains(root)) continue;
            path.add(root);
            stack.push(new Frame(root, deps.get(root).iterator()));
            while (!stack.isEmpty()) {
                var frame = stack.peek();
                if (!frame.sources().hasNext()) {
                    done.add(frame.node());
                    path.remove(frame.node());
                    stack.pop();
                    continue;
                }
                String source = frame.sources().next();
                if (!deps.containsKey(source) || done.contains(source)) continue;
                if (!path.add(source)) {
                    // 只输出回边起点至当前节点的闭环，排除通往环的无关前缀。
                    var cycle = path.stream().dropWhile(node -> !node.equals(source)).toList();
                    throw new BizException("CIRCULAR_DEPENDENCY", message + String.join(" → ", cycle) + " → " + source);
                }
                stack.push(new Frame(source, deps.get(source).iterator()));
            }
        }
        return List.copyOf(done);
    }
}
