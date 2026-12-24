package com.pipeline.report.module.calc.domain;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.engine.formula.AstEvaluator;
import com.pipeline.report.shared.value.DecimalUtils;

import java.math.BigDecimal;
import java.util.*;

import static com.pipeline.report.module.calc.domain.SourceValues.*;

/** 一个规则的纯内存输入。同行和同表来源保留行引用，后继规则可以读取前驱的计算结果。 */
@SuppressWarnings("unchecked")
public final class FormulaInputs {
    private record Source(Map<?, ?> spec, Map<String, Object> block, List<Map<String, Object>> rows,
                          AggResult fixed, List<String> units, Long template, String name) {}
    private final List<Source> sources = new ArrayList<>();
    private final Map<Map<?, ?>, List<Map<String, Object>>> saved = new IdentityHashMap<>();
    private final String compId;
    private final BlockIndex index;

    /** 同块各规则共享索引，行值引用随前驱的计算结果更新。 */
    public static final class BlockIndex {
        private final Map<String, String> codes = new HashMap<>();
        private final Map<String, Map<String, Object>> items = new HashMap<>();
        private final String name;

        public BlockIndex(Map<String, Object> block, List<Map<String, Object>> rows) {
            name = String.valueOf(block.get("blockName"));
            for (var field : (List<Map<String, Object>>) block.get("fields")) {
                codes.put(String.valueOf(field.get("fieldKey")), String.valueOf(field.get("fieldCode")));
            }
            for (var row : rows) {
                if (row.get("itemKey") != null) items.put(row.get("itemKey").toString(), (Map<String, Object>) row.get("values"));
            }
        }
    }

    public FormulaInputs(String compId, BlockIndex index) {
        this.compId = compId;
        this.index = index;
    }

    public Map<Map<?, ?>, List<Map<String, Object>>> savedRows() { return saved; }

    public void local(Map<?, ?> spec, Map<String, Object> block, List<Map<String, Object>> rows) {
        sources.add(new Source(spec, block, rows, null, List.of(compId), null, null));
    }

    public void fixed(Map<?, ?> spec, Map<String, Object> block, AggResult result, List<String> units, Long template, String name) {
        sources.add(new Source(spec, block, null, result, units, template, name));
    }

    // @feature calc-validate @rule C10
    public BigDecimal evaluate(Map<String, Object> expr, Map<String, Object> row, Map<String, Object> strategy,
                               List<Map<String, Object>> traces) {
        Map<Map<?, ?>, BigDecimal> values = new IdentityHashMap<>();
        var current = (Map<String, Object>) row.get("values");
        for (var source : sources) {
            var sm = source.spec();
            String alias = sm.get("alias") != null ? sm.get("alias").toString().trim() : "";
            if (alias.isBlank()) continue;
            String srcKind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
            String orgScope = sm.get("orgScope") != null && !sm.get("orgScope").toString().isBlank()
                    ? sm.get("orgScope").toString().trim().toUpperCase(Locale.ROOT) : "SELF";
            String fieldCode = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : "";
            String fieldKey = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
            String aggMode = sm.get("aggMode") != null ? sm.get("aggMode").toString() : "SUM";
            List<String> itemKeys = sm.get("itemKeys") instanceof List<?> l ? l.stream().map(Object::toString).toList() : List.of();
            List<Map<String, Object>> fieldFilters = sm.get("fieldFilters") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
            AggResult result = source.fixed();
            if ("CURRENT_RECORD".equals(srcKind)) {
                if (traces == null) continue;
                BigDecimal value = null;
                try { value = DecimalUtils.parse(current.get(fieldCode)); }
                catch (NumberFormatException ignored) { /* 文本可用于条件判断 */ }
                result = new AggResult(value, 1);
                aggMode = "SINGLE";
                orgScope = "SELF";
            } else if (result == null) {
                var candidates = source.rows();
                if ("RECORD_SET".equals(srcKind) && traces == null) {
                    candidates = candidates.stream().filter(r -> !isCurrentRow(r, row)).toList();
                }
                result = aggregateSourceRowsWithCount(candidates, source.block(), fieldKey, fieldCode, itemKeys,
                        fieldFilters, aggMode, strategy, alias);
            }
            values.put(sm, result.value());
            if (traces != null) {
                var block = source.block();
                traces.add(buildSourceTrace(alias, srcKind, orgScope, source.template(), source.name(),
                        String.valueOf(block.get("blockKey")), String.valueOf(block.get("blockName")),
                        fieldKey, fieldCode, resolveFieldName(block, fieldKey, fieldCode), aggMode, result.value(),
                        result.matchedRowCount(), itemKeys, fieldFilters, source.units()));
            }
        }
        var snapshot = new AstEvaluator.Snapshot(current, index.codes, index.items, values, saved);
        try {
            return AstEvaluator.evaluate(expr, snapshot, strategy);
        } catch (com.pipeline.report.shared.error.BizException error) {
            throw new BizException(error.getCode(), "数据块 [" + index.name + "] " + error.getMessage(), null, error.isRetryable());
        }
    }
}
