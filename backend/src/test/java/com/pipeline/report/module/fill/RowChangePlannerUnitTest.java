package com.pipeline.report.module.fill;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.module.fill.domain.RowChangePlanner;
import org.junit.jupiter.api.Test;

import java.util.*;

import static com.pipeline.report.module.fill.domain.RowChangePlanner.Operation.*;
import static org.junit.jupiter.api.Assertions.*;

class RowChangePlannerUnitTest {
    @Test
    void sameFetchKeepsManualOverrideAndRevision() {
        var plan = RowChangePlanner.plan(7, Map.of("a", "0"), Map.of("a", "MANUAL_OVERRIDE"),
                Map.of("a", "0"), Map.of("a", "FETCHED"), false, false);
        assertEquals(UNCHANGED, plan.operation());
        assertEquals(7, plan.rowRev());
        assertEquals("MANUAL_OVERRIDE", plan.states().get("a"));
    }

    @Test
    void blankIsNotZeroAndDeleteRequiresAnExistingRow() {
        assertEquals(UNCHANGED, RowChangePlanner.plan(0, Map.of(), Map.of(),
                Collections.singletonMap("a", null), Map.of(), true, false).operation());
        assertEquals(INSERT, RowChangePlanner.plan(0, Map.of(), Map.of(),
                Map.of("a", "0"), Map.of(), true, false).operation());
        assertEquals(UPDATE, RowChangePlanner.plan(1, Map.of("a", "0"), Map.of(),
                Collections.singletonMap("a", null), Map.of(), true, false).operation());
        assertEquals(DELETE, RowChangePlanner.delete(1).operation());
        assertEquals(UNCHANGED, RowChangePlanner.delete(0).operation());
    }

    @Test
    void clientCannotForgeSystemStateOrOverridePermission() {
        Map<String, Object> field = Map.of("fieldKey", "A", "readonly", true, "formulaOverridable", true);
        var fields = Map.of("a", field);
        var states = new LinkedHashMap<String, Object>(Map.of("a", "CALCULATED"));
        assertEquals("READONLY_CELL", assertThrows(BizException.class, () ->
                RowChangePlanner.protect(fields, null, null, Map.of(), Map.of(), Map.of("a", 1),
                        states, Set.of(), true, false)).getCode());
        assertThrows(BizException.class, () -> RowChangePlanner.protect(fields, null, null, Map.of(),
                Map.of(), Map.of("a", 1), states, Set.of("*:a"), true, false));
        var result = RowChangePlanner.protect(fields, null, null, Map.of(), Map.of(),
                Map.of("a", 1), states, Set.of("*:a"), true, true);
        assertEquals("MANUAL_OVERRIDE", result.get("a"));
        assertEquals("CALCULATED", states.get("a"));
    }

    @Test
    void completeRowChecksRequiredAndExactBounds() {
        var fields = Map.of("a", Map.<String, Object>of("required", true, "dataType", "NUMBER",
                "precision", 18, "scale", 2, "minValue", "0", "maxValue", "1234567890123456.78"));
        for (String value : List.of("", "-1", "0.001", "1234567890123456.79", "abc", "1234567890123456.78")) {
            var issues = com.pipeline.report.module.fill.domain.CellConstraintValidator.validateRowConstraints(
                    Map.of("blockKey", "D"), fields, new HashMap<>(),
                    List.of(Map.of("values", Map.of("a", value))), Map.of(), true);
            assertEquals(value.endsWith(".78"), issues.isEmpty(), value);
        }
    }

    @Test
    void manualOverrideRequiresPermissionEvenWhenClientClaimsAnOrdinaryCell() {
        var fields = Map.of("a", Map.<String, Object>of("fieldKey", "A"));
        assertThrows(BizException.class, () -> RowChangePlanner.protect(fields, null, null,
                Map.of(), Map.of(), Map.of("a", "10"), Map.of("a", "MANUAL_OVERRIDE"), Set.of(), true, false));
        var echoed = RowChangePlanner.protect(fields, null, null, Map.of("a", "10"), Map.of("a", "MANUAL_OVERRIDE"),
                Map.of("a", "10"), Map.of("a", "MANUAL_OVERRIDE"), Set.of(), true, false);
        assertEquals("MANUAL_OVERRIDE", echoed.get("a"));
    }
}
