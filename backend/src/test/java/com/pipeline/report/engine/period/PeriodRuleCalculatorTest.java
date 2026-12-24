package com.pipeline.report.engine.period;

import com.pipeline.report.shared.error.BizException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PeriodRuleCalculatorTest {
    @Test
    void splitRequiresExplicitWriteWhileWholeUsesLastYear() {
        var split = new PeriodRuleCalculator("YEAR", 2023, 2025, true);
        var whole = new PeriodRuleCalculator(null, 2023, 2025, false);
        assertEquals(List.of("YEAR:2023", "YEAR:2024", "YEAR:2025"), split.allowedPeriods());
        assertEquals(List.of("YEAR:2025"), whole.allowedPeriods());
        assertEquals("YEAR:2025", split.normalize("TASK_PERIOD", true));
        assertEquals("YEAR:2025", whole.normalize(null, true));
        assertEquals("PERIOD_REQUIRED", assertThrows(BizException.class, () -> split.normalize("", true)).getCode());
        assertThrows(BizException.class, () -> whole.normalize("YEAR:2024", false));
        assertThrows(BizException.class, () -> new PeriodRuleCalculator("MONTH", 2023, 2025, true));
    }

    @Test
    void offsetsUseSourcePositionsAndReadEmptyOutsideRange() {
        var years = List.of("YEAR:2023", "YEAR:2024");
        assertEquals(List.of("YEAR:2024"), PeriodRuleCalculator.resolveRelativePeriods(years, "YEAR:2023", "OFFSET:+1"));
        assertEquals(List.of("YEAR:2023"), PeriodRuleCalculator.resolveRelativePeriods(years, "YEAR:2024", "OFFSET:-1"));
        assertEquals(List.of(), PeriodRuleCalculator.resolveRelativePeriods(years, "YEAR:2023", "OFFSET:-1"));
        assertThrows(BizException.class, () -> PeriodRuleCalculator.resolveRelativePeriods(years, "YEAR:2023", "OFFSET:x"));
    }
}
