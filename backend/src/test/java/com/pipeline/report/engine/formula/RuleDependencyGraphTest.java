package com.pipeline.report.engine.formula;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RuleDependencyGraphTest {
    private static Map<String, Object> block(String key, String dependency, String period) {
        var source = Map.of("sourceKind", "OTHER_BLOCK", "sourceBlockKey", dependency,
                "sourcePeriod", period, "fieldCode", "v");
        var expression = Map.of("type", "EXPR_TEXT", "sources", List.of(source));
        var rule = Map.of("rulePurpose", "CALC", "target", Map.of("fieldKey", "K", "itemKey", "CURRENT"),
                "expression", expression);
        return Map.of("blockKey", key, "fields", List.of(Map.of("fieldKey", "K", "fieldCode", "v")),
                "rules", List.of(rule));
    }

    @Test
    void staticTargetsResolveFieldCodesAndIgnoreNonCalculatedInputs() {
        var blocks = List.of(block("C", "B", "CURRENT"), block("B", "A", "CURRENT"));
        assertEquals(List.of("B:*:K", "C:*:K"), RuleDependencyGraph.templateOrder(blocks));
    }

    @Test
    void g4OffsetCycleExcludesUnrelatedPrefixAndClosesOnFirstRepeatedNode() {
        var blocks = List.of(block("C", "A", "CURRENT"), block("A", "B", "OFFSET:1"), block("B", "A", "OFFSET:-1"));
        var error = assertThrows(com.pipeline.report.shared.error.BizException.class,
                () -> RuleDependencyGraph.periodOrder(blocks, List.of("YEAR:2023", "YEAR:2024")));
        assertEquals("CIRCULAR_DEPENDENCY", error.getCode());
        assertEquals("检出跨期循环依赖（块 × 期间）：A@YEAR:2023 → B@YEAR:2024 → A@YEAR:2023", error.getMessage());
    }

    @Test
    void acyclicOffsetsKeepIndependentPeriodsAndSkipOutOfRangeEdges() {
        var blocks = List.of(block("A", "B", "OFFSET:+1"), block("B", "A", "OFFSET:+1"));
        assertEquals(List.of("B@YEAR:2024", "A@YEAR:2023", "A@YEAR:2024", "B@YEAR:2023"),
                RuleDependencyGraph.periodOrder(blocks, List.of("YEAR:2023", "YEAR:2024")));
    }
}
