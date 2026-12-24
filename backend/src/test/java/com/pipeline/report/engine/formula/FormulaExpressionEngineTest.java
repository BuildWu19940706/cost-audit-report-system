package com.pipeline.report.engine.formula;

import com.pipeline.report.shared.error.BizException;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FormulaExpressionEngineTest {
    @Test
    void collectsOnlyVariablesAndRejectsMalformedExpressions() {
        assertEquals(Set.of("type", "amount"), FormulaExpressionEngine.collectIdentifiers(
                "IF(type = 'PIPELINE', ABS(amount), 0)"));
        assertThrows(BizException.class, () -> FormulaExpressionEngine.validateSyntax("IF(1)"));
    }
}
