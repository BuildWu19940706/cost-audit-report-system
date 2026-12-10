package com.pipeline.report;

import com.pipeline.report.common.BizException;
import com.pipeline.report.module.calc.FormulaExpressionEngine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-004 受限公式引擎（AT76）单元测试：IF 嵌套、逻辑/比较、空值/数学函数、文本比较与语法预检。
 */
class CalcFormulaAndOrgScopeTest {

    @Test
    void supportsIfNestedLogicalComparisonAndMathFunctions() {
        Map<String, BigDecimal> numEnv = new LinkedHashMap<>();
        numEnv.put("A", new BigDecimal("100"));
        numEnv.put("B", BigDecimal.ZERO);
        numEnv.put("C", null);

        Map<String, Object> rawEnv = new LinkedHashMap<>();
        rawEnv.put("A", new BigDecimal("100"));
        rawEnv.put("B", BigDecimal.ZERO);
        rawEnv.put("C", null);
        rawEnv.put("assetType", "管道");

        Map<String, Object> nullStrategy = Map.of("mulNull", "NULL");

        BigDecimal r1 = FormulaExpressionEngine.evaluateNumeric("IF(B > 0, A / B, 0)", numEnv, rawEnv, nullStrategy);
        assertEquals(0, BigDecimal.ZERO.compareTo(r1));

        BigDecimal r2 = FormulaExpressionEngine.evaluateNumeric(
                "IF(assetType == '管道' && A >= 50, ROUND(A * 0.055, 2), NVL(C, 1))", numEnv, rawEnv, nullStrategy);
        assertEquals(0, new BigDecimal("5.50").compareTo(r2));

        BigDecimal r3 = FormulaExpressionEngine.evaluateNumeric(
                "IF(ISNULL(C), MAX(ABS(-12), MIN(20, 15)), 0)", numEnv, rawEnv, nullStrategy);
        assertEquals(0, new BigDecimal("15").compareTo(r3));
    }

    @Test
    void syntaxValidationRejectsUnbalancedAndUnknownFunctions() {
        assertDoesNotThrow(() -> FormulaExpressionEngine.validateSyntax("IF(A > 0, ROUND(A / B, 2), 0)"));
        assertThrows(BizException.class, () -> FormulaExpressionEngine.validateSyntax("IF(A > 0, 1"));
        assertThrows(BizException.class, () -> FormulaExpressionEngine.validateSyntax("EVAL(A)"));
    }
}
