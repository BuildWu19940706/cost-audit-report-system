package com.pipeline.report.module.fill.domain;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.value.DecimalUtils;
import com.pipeline.report.engine.grid.CellPolicyEvaluator;

import java.math.BigDecimal;
import java.util.*;

// @feature fill-workspace @rule AT09
public final class RowChangePlanner {
    private RowChangePlanner() {}

    public enum Operation { INSERT, UPDATE, DELETE, UNCHANGED }
    public record Plan(Operation operation, int rowRev, Map<String, Object> values, Map<String, Object> states) {}

    // @feature fill-workspace @rule AT09
    public static Plan plan(int revision, Map<String, Object> oldData, Map<String, Object> oldStates,
                            Map<String, Object> incoming, Map<String, Object> states, boolean manual, boolean force) {
        boolean insert = revision == 0;
        var values = insert ? filterNonNullValues(incoming) : mergeRowData(oldData, incoming);
        var merged = mergeValueStates(insert ? null : oldData, oldStates, incoming, states, manual, force);
        if (insert ? values.isEmpty() : values.equals(oldData) && merged.equals(oldStates)) {
            return new Plan(Operation.UNCHANGED, revision, oldData, oldStates);
        }
        return new Plan(insert ? Operation.INSERT : Operation.UPDATE, revision + 1, values, merged);
    }

    /** 过滤新增行中的 null 键值，避免原无值字段落库为显式 null 键。 */
    private static Map<String, Object> filterNonNullValues(Map<String, Object> incomingValues) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (incomingValues == null) return out;
        for (Map.Entry<String, Object> e : incomingValues.entrySet()) {
            if (e.getValue() != null) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /** 合并已有行数据：原无该键（或原已为 null）且新值为 null 时不新增 null 键，仅对已有非空值置 null 清空。 */
    private static Map<String, Object> mergeRowData(Map<String, Object> oldData, Map<String, Object> incomingValues) {
        Map<String, Object> merged = oldData == null ? new LinkedHashMap<>() : new LinkedHashMap<>(oldData);
        if (incomingValues == null) return merged;
        for (Map.Entry<String, Object> e : incomingValues.entrySet()) {
            String key = e.getKey();
            Object newVal = e.getValue();
            if (newVal == null) {
                Object oldVal = merged.get(key);
                if (oldVal != null && !(oldVal instanceof String s && s.isBlank())) {
                    merged.put(key, null);
                }
            } else {
                merged.put(key, newVal);
            }
        }
        return merged;
    }
    public static Map<String, Object> mergeValueStates(Map<String, Object> oldData,
                                                 Map<String, Object> oldStates,
                                                 Map<String, Object> incomingValues,
                                                 Map<String, Object> incomingStates,
                                                 boolean manualSave,
                                                 boolean forceState) {
        Map<String, Object> mergedStates = oldStates == null ? new LinkedHashMap<>() : new LinkedHashMap<>(oldStates);
        if (incomingValues == null) return mergedStates;
        boolean isNewRow = oldData == null;
        Map<String, Object> safeOld = oldData == null ? Map.of() : oldData;
        Map<String, Object> safeIncomingStates = incomingStates == null ? Map.of() : incomingStates;

        for (Map.Entry<String, Object> e : incomingValues.entrySet()) {
            String key = e.getKey();
            Object newVal = e.getValue();
            Object oldVal = safeOld.get(key);
            boolean hadOldVal = oldVal != null && !(oldVal instanceof String s && s.isBlank());
            boolean changed = isNewRow ? (newVal != null) : !isValueEquivalent(oldVal, newVal);

            if (newVal == null) {
                if (!isNewRow && hadOldVal) {
                    mergedStates.put(key, "CLEARED");
                }
                continue;
            }

            if (safeIncomingStates.containsKey(key) && safeIncomingStates.get(key) != null) {
                String incomingState = String.valueOf(safeIncomingStates.get(key));
                // A10/T07：系统来源（取数/计算/汇总）实际改数才刷新状态；值未变时保留原状态，
                // 避免同值取数把 MANUAL/MANUAL_OVERRIDE 抹成 FETCHED 并因状态差异递增 DATA_REV、作废取数资格
                boolean systemState = Set.of("FETCHED", "CALCULATED", "AGGREGATED").contains(incomingState);
                if (isNewRow || changed || forceState || !systemState || mergedStates.get(key) == null) {
                    mergedStates.put(key, incomingState);
                }
            } else if (isNewRow || changed) {
                mergedStates.put(key, manualSave ? "MANUAL" : "FETCHED");
            }
        }
        return mergedStates;
    }

    /**
     * 比较新旧单元格值是否等价：均可解析为数字时按 {@link BigDecimal#compareTo} 比较，
     * 避免 JSON 反序列化类型差异（如 {@code Integer(100)} 与 {@code "100.00"}）误判为已变更。
     */
    public static boolean isValueEquivalent(Object oldVal, Object newVal) {
        if (Objects.equals(oldVal, newVal)) return true;
        if (oldVal == null || newVal == null) return false;
        try {
            BigDecimal oldNum = DecimalUtils.parse(oldVal);
            BigDecimal newNum = DecimalUtils.parse(newVal);
            if (oldNum != null && newNum != null) {
                return oldNum.compareTo(newNum) == 0;
            }
        } catch (NumberFormatException ignored) {
            // 非数值文本按字符串比较
        }
        return Objects.equals(oldVal.toString(), newVal.toString());
    }

    // @feature fill-workspace @rule F04
    public static Plan delete(int revision) {
        return new Plan(revision == 0 ? Operation.UNCHANGED : Operation.DELETE, revision, Map.of(), Map.of());
    }

    // @feature fill-workspace @rule AT44
    public static Map<String, Object> protect(Map<String, Map<String, Object>> fieldByCode,
            Map<String, Object> itemDef, String itemKey, Map<String, Object> oldData, Map<String, Object> oldStates,
            Map<String, Object> incomingValues, Map<String, Object> states, Set<String> formulaTargets,
            boolean manualSave, boolean canOverride) {
        var incomingStates = new LinkedHashMap<>(states);
        if (!canOverride) {
            for (var entry : states.entrySet()) {
                String key = entry.getKey();
                if ("MANUAL_OVERRIDE".equals(entry.getValue()) && (!"MANUAL_OVERRIDE".equals(oldStates.get(key))
                        || !isValueEquivalent(oldData.get(key), incomingValues.get(key)))) {
                    throw new BizException("FORBIDDEN", "当前账号缺少操作菜单权限: OVERRIDE_FORMULA");
                }
            }
        }
        for (Map.Entry<String, Object> entry : incomingValues.entrySet()) {
            String fc = entry.getKey();
            Object newVal = entry.getValue();
            Object oldVal = oldData.get(fc);
            // 实体块的旧值取自物理列（BigDecimal / Integer 等），前端回传的是 JSON 值，必须按规范文本比较
            if (sameCellValue(oldVal, newVal)) continue;
            // 系统级写入（公式计算/接口取数/跨单位汇总）放行；人工保存不得据客户端回传的系统状态放行
            String inState = incomingStates.get(fc) != null ? incomingStates.get(fc).toString() : "";
            if (!manualSave && Set.of("CALCULATED", "CALC", "FETCHED", "AGGREGATED").contains(inState)) continue;

            Map<String, Object> f = fieldByCode.get(fc);
            if (f == null) continue;
            boolean target = formulaTargets.contains("*:" + fc) || formulaTargets.contains(itemKey + ":" + fc)
                    || "CALCULATED".equals(oldStates.get(fc)) || "CALC".equals(oldStates.get(fc));
            var policy = CellPolicyEvaluator.evaluate(f, itemDef, target);
            if (!policy.acceptsManualValue(newVal, canOverride)) {
                if (policy.formula()) {
                    throw new BizException("FORBIDDEN", "字段 [" + f.get("fieldName") + "] 为公式计算单元格，无人工覆盖权限禁止直接篡改");
                }
                throw new BizException("READONLY_CELL", "单元格 [" + f.get("fieldName") + "] 为只读或固定文本，禁止修改");
            }
            if (policy.formula()) incomingStates.put(fc, "MANUAL_OVERRIDE");
        }
        return incomingStates;
    }

    /**
     * 单元格值是否等价：数据库原始值（{@code BigDecimal} / 数值列）与前端回传的 JSON 值
     * （字符串 / 整数 / 小数）按规范化文本比较，避免同一数值因类型不同被误判为篡改。
     */
    public static boolean sameCellValue(Object oldVal, Object newVal) {
        if (Objects.equals(oldVal, newVal)) return true;
        if (oldVal == null || newVal == null) return false;
        // 一侧是数值时按数值等价比较，兼容库内 NUMERIC 100 与前端回传 "100.00"；纯文本列不做数值化
        if (oldVal instanceof Number || newVal instanceof Number) {
            BigDecimal left = parseQuietly(oldVal);
            BigDecimal right = parseQuietly(newVal);
            if (left != null && right != null) return left.compareTo(right) == 0;
        }
        return canonicalCellValue(oldVal).equals(canonicalCellValue(newVal));
    }

    /** 数值解析失败返回 null（文本值），用于单元格等价比较。 */
    static BigDecimal parseQuietly(Object v) {
        try {
            return DecimalUtils.parse(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 单元格值规范文本：数值统一 canonical 字符串，其余 toString 后去首尾空白。 */
    private static String canonicalCellValue(Object v) {
        if (v instanceof BigDecimal bd) return DecimalUtils.toCanonicalString(bd);
        if (v instanceof Number n) {
            BigDecimal parsed = DecimalUtils.parse(n);
            return parsed != null ? DecimalUtils.toCanonicalString(parsed) : n.toString().trim();
        }
        return v.toString().trim();
    }
    private static final java.util.regex.Pattern EXPR_IDENT_PATTERN = java.util.regex.Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    /**
     * 清除本行因上游输入字段变更而过期的 {@code MANUAL_OVERRIDE} 标记（C11 / AT09）。
     * <p>
     * 仅清除状态标记而不直接清空原值，以便后续公式重算能够覆盖过期人工值；
     * 采用固定点迭代沿本行公式链（如 {@code A -> B -> C}）传递扩散；
     * 若本次保存同时显式提交了目标列的 {@code MANUAL_OVERRIDE}，则尊重本次人工覆写不予清除。
     */
    // @feature fill-workspace @rule AT09
    @SuppressWarnings("unchecked")
    public static void invalidateStaleManualOverrides(Map<String, Object> block,
                                                Map<String, Map<String, Object>> fieldByCode,
                                                String itemKey,
                                                Set<String> changedFields,
                                                Map<String, Object> incomingStates,
                                                Map<String, Object> mergedStates) {
        String currentBlockKey = String.valueOf(block.getOrDefault("blockKey", ""));
        Map<String, String> codeByKey = new HashMap<>();
        fieldByCode.forEach((fc, f) -> codeByKey.put(String.valueOf(f.get("fieldKey")), fc));
        List<Map<String, Object>> rules = (List<Map<String, Object>>) block.getOrDefault("rules", List.of());

        Set<String> affectedFields = new LinkedHashSet<>(changedFields);
        boolean expanded = true;
        while (expanded) {
            expanded = false;
            for (Map<String, Object> rule : rules) {
                if (!"CALC".equals(rule.get("rulePurpose"))) continue;
                Map<String, Object> target = (Map<String, Object>) rule.get("target");
                if (target == null) continue;
                String tgtItem = target.get("itemKey") != null && !target.get("itemKey").toString().isBlank()
                        ? target.get("itemKey").toString() : "*";
                if (!"*".equals(tgtItem) && !"CURRENT".equals(tgtItem) && !itemKey.equals(tgtItem)) continue;
                String tgtFk = target.get("fieldKey") != null ? target.get("fieldKey").toString() : "";
                String tgtFc = target.get("fieldCode") != null ? target.get("fieldCode").toString() : codeByKey.getOrDefault(tgtFk, tgtFk);
                if (tgtFc.isBlank()) continue;

                Set<String> inputFields = new HashSet<>();
                collectRuleInputFields((Map<String, Object>) rule.get("expression"), currentBlockKey, codeByKey, fieldByCode, inputFields);
                boolean hit = false;
                for (String aff : affectedFields) {
                    if (!aff.equals(tgtFc) && inputFields.contains(aff)) {
                        hit = true;
                        break;
                    }
                }
                if (!hit) continue;
                if (affectedFields.add(tgtFc)) {
                    expanded = true;
                }
                if ("MANUAL_OVERRIDE".equals(mergedStates.get(tgtFc))
                        && !"MANUAL_OVERRIDE".equals(incomingStates.get(tgtFc))) {
                    mergedStates.remove(tgtFc);
                }
            }
        }
    }

    // @feature fill-workspace @rule AT09
    @SuppressWarnings("unchecked")
    public static Map<String, Set<String>> crossRowInvalidations(Map<String, Object> block,
            Map<String, Map<String, Object>> fieldByCode, Map<String, Set<String>> changedFieldsByItem,
            Set<String> explicitlyOverriddenCells) {
        String currentBlockKey = String.valueOf(block.getOrDefault("blockKey", ""));
        Map<String, String> codeByKey = new HashMap<>();
        fieldByCode.forEach((fc, f) -> codeByKey.put(String.valueOf(f.get("fieldKey")), fc));
        List<Map<String, Object>> rules = (List<Map<String, Object>>) block.getOrDefault("rules", List.of());

        Map<String, Set<String>> fieldsToInvalidateByItem = new LinkedHashMap<>();
        for (Map<String, Object> rule : rules) {
            if (!"CALC".equals(rule.get("rulePurpose"))) continue;
            Map<String, Object> target = (Map<String, Object>) rule.get("target");
            if (target == null) continue;
            String tgtItem = target.get("itemKey") != null && !target.get("itemKey").toString().isBlank()
                    ? target.get("itemKey").toString() : "*";
            if ("*".equals(tgtItem) || "CURRENT".equals(tgtItem)) continue;
            String tgtFk = target.get("fieldKey") != null ? target.get("fieldKey").toString() : "";
            String tgtFc = target.get("fieldCode") != null ? target.get("fieldCode").toString() : codeByKey.getOrDefault(tgtFk, tgtFk);
            if (tgtFc.isBlank() || explicitlyOverriddenCells.contains(tgtItem + ":" + tgtFc)) continue;

            if (isRuleAffectedByCrossRowChanges((Map<String, Object>) rule.get("expression"), currentBlockKey,
                    tgtItem, codeByKey, fieldByCode, changedFieldsByItem)) {
                fieldsToInvalidateByItem.computeIfAbsent(tgtItem, k -> new LinkedHashSet<>()).add(tgtFc);
            }
        }
        return fieldsToInvalidateByItem;
    }

    @SuppressWarnings("unchecked")
    private static boolean isRuleAffectedByCrossRowChanges(Map<String, Object> expr,
                                                    String currentBlockKey,
                                                    String tgtItem,
                                                    Map<String, String> codeByKey,
                                                    Map<String, Map<String, Object>> fieldByCode,
                                                    Map<String, Set<String>> changedFieldsByItem) {
        if (expr == null) return false;
        String type = String.valueOf(expr.getOrDefault("type", ""));
        if ("AGG_RANGE".equals(type)) {
            String fk = expr.get("fieldKey") != null ? expr.get("fieldKey").toString() : "";
            String fc = expr.get("fieldCode") != null ? expr.get("fieldCode").toString() : codeByKey.getOrDefault(fk, fk);
            Set<String> srcItems = new HashSet<>();
            if (expr.get("itemKeys") instanceof List<?> iks) {
                iks.forEach(o -> srcItems.add(String.valueOf(o)));
            }
            for (Map.Entry<String, Set<String>> ce : changedFieldsByItem.entrySet()) {
                if (ce.getKey().equals(tgtItem)) continue;
                if ((srcItems.isEmpty() || srcItems.contains(ce.getKey())) && ce.getValue().contains(fc)) {
                    return true;
                }
            }
            return false;
        } else if ("FIELD_REF".equals(type)) {
            Object bk = expr.get("blockKey");
            if (bk != null && !bk.toString().isBlank() && !currentBlockKey.equals(bk.toString())) return false;
            String refItem = expr.get("itemKey") != null ? expr.get("itemKey").toString() : "";
            if (refItem.isBlank() || "CURRENT".equals(refItem) || "*".equals(refItem) || refItem.equals(tgtItem)) return false;
            String fk = expr.get("fieldKey") != null ? expr.get("fieldKey").toString() : "";
            String fc = expr.get("fieldCode") != null ? expr.get("fieldCode").toString() : codeByKey.getOrDefault(fk, fk);
            return changedFieldsByItem.getOrDefault(refItem, Set.of()).contains(fc);
        } else if ("BIN_OP".equals(type)) {
            return isRuleAffectedByCrossRowChanges((Map<String, Object>) expr.get("left"), currentBlockKey, tgtItem, codeByKey, fieldByCode, changedFieldsByItem)
                    || isRuleAffectedByCrossRowChanges((Map<String, Object>) expr.get("right"), currentBlockKey, tgtItem, codeByKey, fieldByCode, changedFieldsByItem);
        } else if ("FUNC".equals(type) && expr.get("args") instanceof List<?> args) {
            for (Object a : args) {
                if (a instanceof Map<?, ?> m && isRuleAffectedByCrossRowChanges((Map<String, Object>) m, currentBlockKey, tgtItem, codeByKey, fieldByCode, changedFieldsByItem)) {
                    return true;
                }
            }
            return false;
        } else if ("EXPR_TEXT".equals(type) && expr.get("sources") instanceof List<?> sources) {
            for (Object s : sources) {
                if (!(s instanceof Map<?, ?> sm)) continue;
                String srcKind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
                if ("EXTERNAL_TEMPLATE".equals(srcKind) || ("OTHER_BLOCK".equals(srcKind)
                        && sm.get("sourceBlockKey") != null && !currentBlockKey.equals(sm.get("sourceBlockKey").toString()))) {
                    continue;
                }
                String fk = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
                String fc = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : codeByKey.getOrDefault(fk, fk);
                Set<String> srcItems = new HashSet<>();
                if (sm.get("itemKeys") instanceof List<?> iks) {
                    iks.forEach(o -> srcItems.add(String.valueOf(o)));
                }
                if ("RECORD_SET".equals(srcKind) || !srcItems.isEmpty()) {
                    for (Map.Entry<String, Set<String>> ce : changedFieldsByItem.entrySet()) {
                        if (ce.getKey().equals(tgtItem)) continue;
                        if ((srcItems.isEmpty() || srcItems.contains(ce.getKey())) && ce.getValue().contains(fc)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * 递归提取本块计算规则表达式直接引用的本块字段编码（兼容 FIELD_REF / BIN_OP / FUNC / EXPR_TEXT 四种 AST 形态，过滤跨块引用）。
     */
    @SuppressWarnings("unchecked")
    private static void collectRuleInputFields(Map<String, Object> expr,
                                        String currentBlockKey,
                                        Map<String, String> codeByKey,
                                        Map<String, Map<String, Object>> fieldByCode,
                                        Set<String> out) {
        if (expr == null) return;
        String type = String.valueOf(expr.getOrDefault("type", ""));
        if ("FIELD_REF".equals(type)) {
            Object bk = expr.get("blockKey");
            if (bk != null && !bk.toString().isBlank() && !currentBlockKey.equals(bk.toString())) return;
            String fk = expr.get("fieldKey") != null ? expr.get("fieldKey").toString() : "";
            String fc = expr.get("fieldCode") != null ? expr.get("fieldCode").toString() : codeByKey.getOrDefault(fk, fk);
            if (!fc.isBlank()) out.add(fc);
        } else if ("BIN_OP".equals(type)) {
            collectRuleInputFields((Map<String, Object>) expr.get("left"), currentBlockKey, codeByKey, fieldByCode, out);
            collectRuleInputFields((Map<String, Object>) expr.get("right"), currentBlockKey, codeByKey, fieldByCode, out);
        } else if ("FUNC".equals(type) && expr.get("args") instanceof List<?> args) {
            for (Object a : args) {
                if (a instanceof Map<?, ?> m) {
                    collectRuleInputFields((Map<String, Object>) m, currentBlockKey, codeByKey, fieldByCode, out);
                }
            }
        } else if ("EXPR_TEXT".equals(type)) {
            if (expr.get("sources") instanceof List<?> sources) {
                for (Object s : sources) {
                    if (s instanceof Map<?, ?> sm) {
                        String srcKind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
                        if ("EXTERNAL_TEMPLATE".equals(srcKind)) continue;
                        if ("OTHER_BLOCK".equals(srcKind) && sm.get("sourceBlockKey") != null
                                && !currentBlockKey.equals(sm.get("sourceBlockKey").toString())) {
                            continue;
                        }
                        String fk = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
                        String fc = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : codeByKey.getOrDefault(fk, fk);
                        if (!fc.isBlank()) out.add(fc);
                    }
                }
            }
            if (expr.get("text") != null) {
                var matcher = EXPR_IDENT_PATTERN.matcher(expr.get("text").toString());
                while (matcher.find()) {
                    String token = matcher.group();
                    if (fieldByCode.containsKey(token)) out.add(token);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    public static Set<String> collectCalcTargets(Map<String, Object> block, Map<String, Map<String, Object>> fieldByCode) {
        Set<String> targets = new HashSet<>();
        Map<String, String> codeByKey = new HashMap<>();
        for (Map<String, Object> f : fieldByCode.values()) {
            codeByKey.put(String.valueOf(f.get("fieldKey")), String.valueOf(f.get("fieldCode")));
        }
        if (block.get("rules") instanceof List<?> rules) {
            for (Object ro : rules) {
                if (!(ro instanceof Map<?, ?> rm)) continue;
                if (!"CALC".equals(rm.get("rulePurpose"))) continue;
                if (rm.get("target") instanceof Map<?, ?> tm) {
                    String fk = tm.get("fieldKey") != null ? tm.get("fieldKey").toString() : "";
                    String fc = tm.get("fieldCode") != null ? tm.get("fieldCode").toString() : codeByKey.getOrDefault(fk, "");
                    String ik = tm.get("itemKey") != null && !tm.get("itemKey").toString().isBlank() ? tm.get("itemKey").toString() : "*";
                    if (!fc.isBlank()) {
                        targets.add(ik + ":" + fc);
                    }
                }
            }
        }
        return targets;
    }

    /**
     * 判断本次提交是否含有待落库的业务数据（null 与空白视为无值）。
     */
    // @feature fill-workspace @rule AT65
    public static boolean hasIncomingDataValues(List<Map<String, Object>> rows) {
        for (Map<String, Object> row : rows) {
            if (!(row.get("values") instanceof Map<?, ?> values)) continue;
            for (Object v : values.values()) {
                if (v == null) continue;
                if (v instanceof String s && s.isBlank()) continue;
                return true;
            }
        }
        return false;
    }
}
