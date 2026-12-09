package com.pipeline.report;

import com.pipeline.report.module.calc.FormulaExpressionEngine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-004 受限公式引擎（AT76）单元测试：IF 嵌套、逻辑/比较、空值/数学函数与文本比较。
 */
class CalcFormulaAndOrgScopeTest {

    @Test
    void supportsIfNestedLogicalComparisonAndMathFunctions() {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("A", new BigDecimal("100"));
        vars.put("B", new BigDecimal("0"));
        vars.put("C", null);
        vars.put("assetType", "管道");

        BigDecimal r1 = FormulaExpressionEngine.evaluateNumeric("IF(B > 0, A / B, 0)", vars, "NULL");
        assertEquals(0, BigDecimal.ZERO.compareTo(r1));

        BigDecimal r2 = FormulaExpressionEngine.evaluateNumeric(
                "IF(assetType == '管道' && A >= 50, ROUND(A * 0.055, 2), NVL(C, 1))", vars, "NULL");
        assertEquals(0, new BigDecimal("5.50").compareTo(r2));

        BigDecimal r3 = FormulaExpressionEngine.evaluateNumeric(
                "IF(ISNULL(C), MAX(ABS(-12), MIN(20, 15)), 0)", vars, "NULL");
        assertEquals(0, new BigDecimal("15").compareTo(r3));
    }

    @Test
    void syntaxValidationRejectsUnbalancedAndUnknownFunctions() {
        assertNull(FormulaExpressionEngine.validateSyntax("IF(A > 0, ROUND(A / B, 2), 0)"));
        assertNotNull(FormulaExpressionEngine.validateSyntax("IF(A > 0, 1"));
        assertNotNull(FormulaExpressionEngine.validateSyntax("EVAL(A)"));
    }
}
