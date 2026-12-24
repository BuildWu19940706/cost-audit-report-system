package com.pipeline.report.engine.formula;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AstEvaluatorTest {
    private static Map<String, Object> constant(String value) {
        return Map.of("type", "CONST", "value", value);
    }

    private static Map<String, Object> binary(String op, String left, String right) {
        return Map.of("type", "BIN_OP", "op", op, "left", constant(left), "right", constant(right));
    }

    @Test
    void additionAndSubtractionTreatBlanksAsZeroWithoutLosingCents() {
        assertEquals("0", AstEvaluator.evaluate(binary("+", "", "")).toPlainString());
        assertEquals("-7", AstEvaluator.evaluate(binary("-", "", "7")).toPlainString());
        assertEquals("12345678901234567890.12",
                AstEvaluator.evaluate(binary("+", "12345678901234567890.11", "0.01")).toPlainString());
    }

    @Test
    void ratioDistinguishesMissingFromZeroAndMultiplicationHonorsStrategy() {
        assertNull(AstEvaluator.evaluate(binary("/", "", "3")));
        assertNull(AstEvaluator.evaluate(binary("/", "3", "")));
        assertNull(AstEvaluator.evaluate(binary("/", "3", "0.00")));
        assertEquals(0, AstEvaluator.evaluate(binary("/", "0", "3")).signum());
        assertEquals("0.333333333333333333", AstEvaluator.evaluate(binary("/", "1", "3")).toPlainString());
        assertNull(AstEvaluator.evaluate(binary("*", "", "3")));
        assertEquals(0, AstEvaluator.evaluate(binary("*", "", "3"), Map.of(), Map.of("mulNull", "ZERO")).signum());
    }

    @Test
    void nestedRoundUsesTextComparisonAndCurrentRecordAlias() {
        var expr = Map.of("type", "EXPR_TEXT", "text", "IF(kind = 'A' && n >= 10, n, 0)",
                "sources", List.of(Map.of("alias", "n", "fieldCode", "amount")));
        Map<String, Object> round = Map.of("type", "FUNC", "name", "ROUND", "args", List.of(expr));
        assertEquals("10.13", AstEvaluator.evaluate(round, Map.of("kind", "A", "amount", "10.125"), Map.of()).toPlainString());
        assertEquals(0, AstEvaluator.evaluate(round, Map.of("kind", "B", "amount", "10.125"), Map.of()).signum());
    }

    @Test
    void readsItemAndResolvedSourcesWithoutConflatingAnEmptySumWithZero() {
        Map<String, Object> ref = Map.of("type", "FIELD_REF", "fieldKey", "K", "itemKey", "I");
        Map<String, Object> sum = Map.of("type", "SOURCE_AGG", "aggMode", "SUM", "sourceFieldCode", "v");
        Map<String, Object> alias = Map.of("alias", "x", "sourceKind", "OTHER_BLOCK");
        var snapshot = new AstEvaluator.Snapshot(Map.of(), Map.of("K", "v"), Map.of("I", Map.of("v", "7")),
                Map.of(alias, new java.math.BigDecimal("2")), Map.of(sum, List.of()));
        assertEquals("7", AstEvaluator.evaluate(ref, snapshot, Map.of()).toPlainString());
        assertNull(AstEvaluator.evaluate(sum, snapshot, Map.of()));
        assertEquals(0, AstEvaluator.evaluate(sum, snapshot, Map.of("sumEmpty", "ZERO")).signum());
        assertEquals("4", AstEvaluator.evaluate(Map.of("type", "EXPR_TEXT", "sources", List.of(alias),
                "text", "x * 2"), snapshot, Map.of()).toPlainString());
    }
}
