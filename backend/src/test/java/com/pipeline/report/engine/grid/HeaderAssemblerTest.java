package com.pipeline.report.engine.grid;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HeaderAssemblerTest {
    @Test
    void onlyConsecutiveFullPathsMergeAfterVisibilityFiltering() {
        List<Map<String, Object>> fields = List.of(
                Map.of("headerPath", "甲\\/乙/成本", "fieldKey", "a"),
                Map.of("headerPath", "丙/成本", "fieldKey", "b", "visible", false),
                Map.of("headerPath", List.of("甲/乙", "成本"), "fieldKey", "c"));
        var screen = HeaderAssembler.assemble(fields, false);
        assertEquals(List.of("a", "c"), screen.leafFieldKeys());
        assertEquals("甲/乙", screen.groupLevels().get(0).get(0).caption());
        assertEquals(2, screen.groupLevels().get(1).get(0).colSpan());
        assertEquals(3, HeaderAssembler.assemble(fields, true).groupLevels().get(1).size());
    }
}
