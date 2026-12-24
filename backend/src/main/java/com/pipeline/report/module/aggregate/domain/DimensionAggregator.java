package com.pipeline.report.module.aggregate.domain;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.value.DecimalUtils;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Stream;

/** 按固定项目对齐合格来源行，只生成参与汇总的单元格补丁。 */
public final class DimensionAggregator {
    private DimensionAggregator() {}

    // @feature aggregate @rule AT47
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> aggregate(Map<String, Object> block,
            Stream<Map<String, Object>> sourceRows, List<Map<String, Object>> targetRows) {
        Map<String, Object> aggCfg = (Map<String, Object>) block.getOrDefault("unitAggregation", Map.of());
        Map<String, String> keyToCode = new HashMap<>();
        Set<String> validFieldCodes = new HashSet<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) block.get("fields")) {
            String fk = String.valueOf(f.get("fieldKey"));
            String fc = String.valueOf(f.get("fieldCode"));
            keyToCode.put(fk, fc);
            validFieldCodes.add(fc);
        }
        // @feature aggregate @rule AT74
        // 统一将 unitAggregation.fields 中的 fieldKey（兼容历史 fieldCode）映射为 fieldCode；取消空列表全量数值列兜底
        List<String> aggFields = new ArrayList<>();
        if (aggCfg.get("fields") instanceof List<?> l) {
            for (Object itemObj : l) {
                if (itemObj == null) continue;
                String raw = itemObj.toString().trim();
                if (raw.isEmpty()) continue;
                String mapped = keyToCode.getOrDefault(raw, raw);
                if (validFieldCodes.contains(mapped) && !aggFields.contains(mapped)) {
                    aggFields.add(mapped);
                }
            }
        }
        if (aggFields.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "当前维度块未配置有效的参与汇总数值字段，请先在模板设计器中勾选参与汇总字段");
        }

        // 精确按单元格粒度排除被标记为汇总后重算（RECALCULATE）的目标，避免 SPECIFIED_ITEM 误伤整列基础行求和
        Set<String> recalcWholeColCodes = new HashSet<>();
        Map<String, Set<String>> recalcCellsByItem = new HashMap<>();
        for (Map<String, Object> r : (List<Map<String, Object>>) block.getOrDefault("rules", List.of())) {
            if ("CALC".equals(r.get("rulePurpose")) && "RECALCULATE".equals(r.get("aggPhase"))) {
                Map<String, Object> t = (Map<String, Object>) r.get("target");
                if (t != null) {
                    String fk = String.valueOf(t.get("fieldKey"));
                    String targetCode = keyToCode.getOrDefault(fk, String.valueOf(t.getOrDefault("fieldCode", fk)));
                    String targetItem = t.get("itemKey") != null ? t.get("itemKey").toString().trim() : "*";
                    if (targetItem.isEmpty() || "*".equals(targetItem) || "CURRENT".equals(targetItem)) {
                        recalcWholeColCodes.add(targetCode);
                    } else {
                        recalcCellsByItem.computeIfAbsent(targetItem, k -> new HashSet<>()).add(targetCode);
                    }
                }
            }
        }
        List<String> sumFields = aggFields.stream().filter(fc -> !recalcWholeColCodes.contains(fc)).toList();

        // 汇总所有合格且有数据的下级来源值（NO_BUSINESS 空来源不补零，不影响有值之和）
        Map<String, Map<String, BigDecimal>> sums = new LinkedHashMap<>();
        sourceRows.forEachOrdered(row -> {
            String ik = String.valueOf(row.get("itemKey"));
            Set<String> rowSkipCodes = recalcCellsByItem.getOrDefault(ik, Set.of());
            Map<String, Object> vals = (Map<String, Object>) row.getOrDefault("values", Map.of());
            for (String fc : sumFields) {
                if (rowSkipCodes.contains(fc)) continue;
                BigDecimal v = DecimalUtils.parse(vals.get(fc));
                if (v != null) {
                    sums.computeIfAbsent(ik, k -> new LinkedHashMap<>())
                        .merge(fc, v, BigDecimal::add);
                }
            }
        });

        // 只清除历史汇总值，保留人工调整与备注。
        Map<String, Map<String, Object>> oldTargetByItem = new HashMap<>();
        for (Map<String, Object> er : targetRows) {
            if (er.get("itemKey") != null) {
                oldTargetByItem.put(String.valueOf(er.get("itemKey")), er);
            }
        }
        List<Map<String, Object>> patchRows = new ArrayList<>();
        for (Map<String, Object> item : (List<Map<String, Object>>) block.getOrDefault("items", List.of())) {
            String ik = String.valueOf(item.get("itemKey"));
            Set<String> rowSkipCodes = recalcCellsByItem.getOrDefault(ik, Set.of());
            Map<String, Object> oldRow = oldTargetByItem.getOrDefault(ik, Map.of());
            Map<String, Object> oldVals = (Map<String, Object>) oldRow.getOrDefault("values", Map.of());
            Map<String, Object> oldStates = (Map<String, Object>) oldRow.getOrDefault("valueStates", Map.of());
            Map<String, Object> patchVals = new LinkedHashMap<>();
            Map<String, Object> patchStates = new LinkedHashMap<>();
            for (String fc : sumFields) {
                if (rowSkipCodes.contains(fc)) continue;
                if (sums.getOrDefault(ik, Map.of()).containsKey(fc)) {
                    patchVals.put(fc, DecimalUtils.toCanonicalString(sums.get(ik).get(fc)));
                    patchStates.put(fc, "AGGREGATED");
                } else if (oldVals.get(fc) != null && "AGGREGATED".equals(oldStates.get(fc))) {
                    patchVals.put(fc, null);
                    patchStates.put(fc, "CLEARED");
                }
            }
            if (!patchVals.isEmpty()) {
                patchRows.add(Map.of("itemKey", ik, "values", patchVals, "valueStates", patchStates));
            }
        }
        return patchRows;
    }
}
