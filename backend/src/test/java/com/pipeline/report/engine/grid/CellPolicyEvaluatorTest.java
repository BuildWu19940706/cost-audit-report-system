package com.pipeline.report.engine.grid;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CellPolicyEvaluatorTest {
    @Test
    void cellOverridesFieldAndProtectsFixedTextDefaults() {
        Map<String, Object> field = Map.of("fieldKey", "k", "fieldCode", "amount", "editable", false,
                "dataType", "NUMBER", "defaultValue", "0");
        Map<String, Object> item = Map.of("cellConfig", Map.of("k", Map.of(
                "kind", "FIXED_TEXT", "dataType", "TEXT", "defaultValue", "—")));
        var fixed = CellPolicyEvaluator.evaluate(field, item, false);
        assertEquals("TEXT", fixed.dataType());
        assertFalse(fixed.editable());
        assertTrue(fixed.acceptsManualValue(null));
        assertTrue(fixed.acceptsManualValue("—"));
        assertFalse(fixed.acceptsManualValue("0"));
        assertFalse(CellPolicyEvaluator.evaluate(field, null, false).editable());
        assertTrue(CellPolicyEvaluator.evaluate(field, Map.of("cellConfig", Map.of("k", Map.of("readonly", false))), false).editable());
    }

    @Test
    void formulaDefaultsCannotBypassOverridePermission() {
        var locked = CellPolicyEvaluator.evaluate(Map.of("defaultValue", "0"), null, true);
        assertFalse(locked.acceptsManualValue("0"));
        assertFalse(locked.acceptsManualValue(null));
        var result = CellPolicyEvaluator.evaluate(Map.of("fieldKey", "k"), Map.of("cellConfig",
                Map.of("k", Map.of("kind", "RESULT", "allowManualOverride", true))), false);
        assertTrue(result.requiresOverridePermission());
        assertFalse(result.acceptsManualValue("1"));
        assertTrue(result.acceptsManualValue("1", true));
        assertFalse(locked.acceptsManualValue("1", true));
    }
}
