package com.pipeline.report.engine.grid;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DynamicHeaderExportResolverTest {
    @Test
    void hidesUnnamedSlotsExceptWhenBodyContainsZero() {
        Map<String, Object> block = Map.of("tableType", "DIMENSION", "reportInfo", Map.of(
                "dynamicHeaderExport", Map.of("enabled", true, "sourceItemKey", "N", "replaceTarget", "LEAF_HEADER")));
        List<Map<String, Object>> fields = List.of(Map.of("fieldCode", "a", "fieldName", "原名"),
                Map.of("fieldCode", "b"), Map.of("fieldCode", "c"));
        Map<String, Object> body = Map.of("values", Map.of("b", 0));
        Map<String, Object> names = Map.of("itemKey", "N", "values", Map.of("a", " 新名 ", "c", "—"));
        var result = DynamicHeaderExportResolver.resolve(block, fields, List.of(names, body));
        assertEquals(List.of(body), result.resolvedRows());
        assertEquals(2, result.resolvedFields().size());
        assertEquals("新名", result.resolvedFields().get(0).get("fieldName"));
        assertEquals("b", result.resolvedFields().get(1).get("fieldCode"));
        assertFalse(DynamicHeaderExportResolver.resolve(block, fields, List.of(body)).applied());
    }
}
