package com.pipeline.report.module.calc.domain;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.engine.formula.RuleDependencyGraph;

import java.util.*;

public final class CalculationOrder {
    private CalculationOrder() {}

    // @feature calc-validate @rule C08
    public static List<Map<String, Object>> targets(List<Map<String, Object>> blocks, List<String> periods,
                                                     String period, String key, String phase) {
        var order = RuleDependencyGraph.periodOrder(blocks, periods);
        Map<String, Map<String, Object>> byNode = new LinkedHashMap<>();
        for (var block : blocks) byNode.put(block.get("blockKey") + "@" + period, block);
        return resolveTargetBlocks(order.stream().map(byNode::get).filter(Objects::nonNull).toList(), key, phase);
    }

    private record InBlockDep(String fieldCode, Set<String> itemKeys, boolean recordSet) {}

    /**
     * 对单个数据块内的 CALC 规则执行 Kahn 拓扑排序（AT08）。
     * <p>
     * 依赖边分为两类：本行横向字段引用（目标行范围存在交集）与跨行 {@code RECORD_SET} 纵向汇总；
     * 对于未显式限定 {@code itemKeys} 的全行纵向汇总，通过 {@code (producer != i) && "*".equals(prodTargetItem)} 豁免自身对自身的伪自环；
     * 排序结果少于规则总数时说明块内存在循环依赖，直接抛出 {@code CIRCULAR_DEPENDENCY}。
     */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> topoOrderRulesInBlock(List<Map<String, Object>> rules,
                                                            Map<String, Object> fieldCodeByKey) {
        // C08/AT08：单条规则同样可能是自引用（目标字段作为自身来源），不能因规则数量少而跳过自环检测
        if (rules.isEmpty()) return rules;
        int n = rules.size();
        Map<String, List<Integer>> producersByField = new HashMap<>();
        List<String> targetItems = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Map<String, Object> t = (Map<String, Object>) rules.get(i).get("target");
            String fk = t != null && t.get("fieldKey") != null ? t.get("fieldKey").toString() : "";
            String fc = t != null && t.get("fieldCode") != null ? t.get("fieldCode").toString()
                    : String.valueOf(fieldCodeByKey.getOrDefault(fk, fk));
            String ik = t != null && t.get("itemKey") != null && !t.get("itemKey").toString().isBlank()
                    ? t.get("itemKey").toString() : "*";
            targetItems.add(ik);
            if (!fc.isBlank()) {
                producersByField.computeIfAbsent(fc, k -> new ArrayList<>()).add(i);
            }
        }

        List<Set<Integer>> adj = new ArrayList<>(n);
        int[] inDegree = new int[n];
        for (int i = 0; i < n; i++) adj.add(new LinkedHashSet<>());

        for (int i = 0; i < n; i++) {
            Map<String, Object> expr = (Map<String, Object>) rules.get(i).get("expression");
            List<InBlockDep> deps = extractInBlockDeps(expr, fieldCodeByKey);
            String curTargetItem = targetItems.get(i);
            for (InBlockDep dep : deps) {
                for (int producer : producersByField.getOrDefault(dep.fieldCode(), List.of())) {
                    String prodTargetItem = targetItems.get(producer);
                    if (dep.recordSet()) {
                        // 纵向聚合（RECORD_SET）：仅当 producer 的目标行命中聚合源行集合时才建立依赖边
                        boolean hitsProducer;
                        if (!dep.itemKeys().isEmpty()) {
                            hitsProducer = "*".equals(prodTargetItem) || dep.itemKeys().contains(prodTargetItem);
                        } else {
                            // 未指定源项目集时默认对其他行汇总：若目标是单行且 producer 是本规则本身，不算自环
                            hitsProducer = (producer != i) && "*".equals(prodTargetItem);
                        }
                        if (!hitsProducer) continue;
                        if (producer == i) {
                            throw new BizException("CIRCULAR_DEPENDENCY",
                                    "计算规则 [" + rules.get(i).get("ruleName") + "] 的纵向聚合范围包含了自身目标行，存在自引用循环依赖");
                        }
                    } else {
                        // 本行字段引用：仅当行范围交集非空时建立依赖边
                        boolean rowOverlap = "*".equals(curTargetItem) || "*".equals(prodTargetItem)
                                || curTargetItem.equals(prodTargetItem);
                        if (!rowOverlap) continue;
                        if (producer == i) {
                            throw new BizException("CIRCULAR_DEPENDENCY",
                                    "计算规则 [" + rules.get(i).get("ruleName") + "] 存在自引用循环依赖");
                        }
                    }
                    if (adj.get(producer).add(i)) {
                        inDegree[i]++;
                    }
                }
            }
        }

        Deque<Integer> queue = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            if (inDegree[i] == 0) queue.add(i);
        }
        List<Map<String, Object>> ordered = new ArrayList<>(n);
        while (!queue.isEmpty()) {
            int u = queue.poll();
            ordered.add(rules.get(u));
            for (int v : adj.get(u)) {
                inDegree[v]--;
                if (inDegree[v] == 0) queue.add(v);
            }
        }
        if (ordered.size() != n) {
            throw new BizException("CIRCULAR_DEPENDENCY", "本数据块内存在循环依赖的计算公式，请检查规则配置后重试");
        }
        return ordered;
    }

    /**
     * 提取单条块内规则 AST 所依赖的字段与行范围（区分普通本行引用与 {@code RECORD_SET} 纵向汇总引用），
     * 供 {@link #topoOrderRulesInBlock} 构造块内 DAG。
     */
    @SuppressWarnings("unchecked")
    private static List<InBlockDep> extractInBlockDeps(Map<String, Object> node, Map<String, Object> fieldCodeByKey) {
        List<InBlockDep> deps = new ArrayList<>();
        if (node == null) return deps;
        String type = String.valueOf(node.get("type"));
        switch (type) {
            case "FIELD_REF" -> {
                String fk = node.get("fieldKey") != null ? node.get("fieldKey").toString() : "";
                String fc = String.valueOf(fieldCodeByKey.getOrDefault(fk, fk));
                if (!fc.isBlank()) deps.add(new InBlockDep(fc, Set.of(), false));
            }
            case "BIN_OP" -> {
                deps.addAll(extractInBlockDeps((Map<String, Object>) node.get("left"), fieldCodeByKey));
                deps.addAll(extractInBlockDeps((Map<String, Object>) node.get("right"), fieldCodeByKey));
            }
            case "FUNC" -> {
                if (node.get("args") instanceof List<?> args) {
                    for (Object a : args) {
                        if (a instanceof Map<?, ?> am) {
                            deps.addAll(extractInBlockDeps((Map<String, Object>) am, fieldCodeByKey));
                        }
                    }
                }
            }
            case "EXPR_TEXT" -> {
                Set<String> sourceAliases = new HashSet<>();
                if (node.get("sources") instanceof List<?> srcs) {
                    for (Object sObj : srcs) {
                        if (!(sObj instanceof Map<?, ?> sm)) continue;
                        if (sm.get("alias") != null) sourceAliases.add(sm.get("alias").toString());
                        String kind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
                        if ("CURRENT_RECORD".equals(kind) || "RECORD_SET".equals(kind)) {
                            String fc = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : "";
                            if (fc.isBlank() && sm.get("fieldKey") != null) {
                                fc = String.valueOf(fieldCodeByKey.getOrDefault(sm.get("fieldKey").toString(), ""));
                            }
                            if (!fc.isBlank()) {
                                Set<String> itemKeys = new LinkedHashSet<>();
                                if (sm.get("itemKeys") instanceof List<?> iks) {
                                    for (Object ik : iks) {
                                        if (ik != null && !ik.toString().isBlank()) itemKeys.add(ik.toString());
                                    }
                                }
                                if (sm.get("itemKey") != null && !sm.get("itemKey").toString().isBlank()) {
                                    itemKeys.add(sm.get("itemKey").toString());
                                }
                                deps.add(new InBlockDep(fc, itemKeys, "RECORD_SET".equals(kind)));
                            }
                        }
                    }
                }
                // 同时扫描表达式文本中直接引用的本行字段名（跳过已作为来源变量别名的标识符）
                String text = node.get("text") != null ? node.get("text").toString() : "";
                for (Object fcObj : fieldCodeByKey.values()) {
                    String fc = String.valueOf(fcObj);
                    if (!fc.isBlank() && !sourceAliases.contains(fc)
                            && text.matches(".*\\b" + java.util.regex.Pattern.quote(fc) + "\\b.*")) {
                        deps.add(new InBlockDep(fc, Set.of(), false));
                    }
                }
            }
            default -> {}
        }
        return deps;
    }
    /**
     * 解析本次计算目标块。
     * <p>
     * 未指定块时按拓扑顺序整表计算；指定块时仅计算该块，
     * 但在汇总后重算阶段（{@code RECALCULATE}）扩展到依赖该块的其它块（反向依赖闭包），
     * 无关块不参与，避免汇总联动覆盖无关块的人工值（BUG-004 / H10）。
     */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> resolveTargetBlocks(List<Map<String, Object>> blocks, String blockKey, String phaseFilter) {
        if (blockKey == null || blockKey.isBlank()) {
            return blocks;
        }
        if (!"RECALCULATE".equals(phaseFilter)) {
            return blocks.stream().filter(b -> blockKey.equals(b.get("blockKey"))).toList();
        }
        Map<String, Set<String>> deps = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            Set<String> d = new LinkedHashSet<>();
            for (Map<String, Object> r : (List<Map<String, Object>>) b.getOrDefault("rules", List.of())) {
                if (!"CALC".equals(r.get("rulePurpose"))) continue;
                if (!phaseFilter.equals(r.get("aggPhase"))) continue;
                collectCrossBlockDeps((Map<String, Object>) r.get("expression"), bk, d);
            }
            deps.put(bk, d);
        }
        Set<String> scope = new LinkedHashSet<>();
        scope.add(blockKey);
        boolean grown = true;
        while (grown) {
            grown = false;
            for (Map.Entry<String, Set<String>> e : deps.entrySet()) {
                if (scope.contains(e.getKey())) continue;
                if (!Collections.disjoint(e.getValue(), scope)) {
                    scope.add(e.getKey());
                    grown = true;
                }
            }
        }
        return blocks.stream()
                .filter(b -> scope.contains(String.valueOf(b.get("blockKey"))))
                .toList();
    }
    @SuppressWarnings("unchecked")
    private static void collectCrossBlockDeps(Map<String, Object> expr, String selfBlockKey, Set<String> out) {
        if (expr == null) return;
        String type = String.valueOf(expr.getOrDefault("type", ""));
        if ("EXPR_TEXT".equals(type) && expr.get("sources") instanceof List<?> srcs) {
            for (Object sObj : srcs) {
                if (sObj instanceof Map<?, ?> sm && "OTHER_BLOCK".equals(sm.get("sourceKind")) && sm.get("sourceBlockKey") != null) {
                    String depBk = sm.get("sourceBlockKey").toString();
                    if (!depBk.isBlank() && !depBk.equals(selfBlockKey)) out.add(depBk);
                }
            }
        } else if ("FIELD_REF".equals(type) && expr.get("blockKey") != null) {
            String depBk = expr.get("blockKey").toString();
            if (!depBk.isBlank() && !depBk.equals(selfBlockKey)) out.add(depBk);
        } else if ("BIN_OP".equals(type)) {
            collectCrossBlockDeps((Map<String, Object>) expr.get("left"), selfBlockKey, out);
            collectCrossBlockDeps((Map<String, Object>) expr.get("right"), selfBlockKey, out);
        } else if ("FUNC".equals(type) && expr.get("args") instanceof List<?> args) {
            for (Object a : args) {
                if (a instanceof Map<?, ?> m) {
                    collectCrossBlockDeps((Map<String, Object>) m, selfBlockKey, out);
                }
            }
        }
    }
}
