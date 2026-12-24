package com.pipeline.report;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.engine.formula.FormulaExpressionEngine;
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

    // 覆盖规则：C10 / Q07 / BUG-002（加减空值语义：双空按 0，单空按 0 参与，来源空白不改写）
    @Test
    void additionAndSubtractionTreatBlankOperandsAsZeroIncludingBothSidesBlank() {
        Map<String, Object> rawEnv = new LinkedHashMap<>();
        rawEnv.put("a", null);
        rawEnv.put("b", null);
        Map<String, Object> nullStrategy = Map.of("mulNull", "NULL");

        assertEquals(0, BigDecimal.ZERO.compareTo(
                FormulaExpressionEngine.evaluateNumeric("a + b", Map.of(), rawEnv, nullStrategy)));
        assertEquals(0, BigDecimal.ZERO.compareTo(
                FormulaExpressionEngine.evaluateNumeric("a - b", Map.of(), rawEnv, nullStrategy)));

        Map<String, Object> onlyA = new LinkedHashMap<>();
        onlyA.put("a", "5");
        onlyA.put("b", null);
        assertEquals(0, new BigDecimal("5").compareTo(
                FormulaExpressionEngine.evaluateNumeric("a + b", Map.of(), onlyA, nullStrategy)));
        assertEquals(0, new BigDecimal("5").compareTo(
                FormulaExpressionEngine.evaluateNumeric("a - b", Map.of(), onlyA, nullStrategy)));
        assertEquals(0, BigDecimal.ZERO.compareTo(
                FormulaExpressionEngine.evaluateNumeric("b + a - a + b", Map.of(), onlyA, nullStrategy)));

        // 嵌套括号与负数：((a + b) - (a - b)) 双空应为 0
        assertEquals(0, BigDecimal.ZERO.compareTo(FormulaExpressionEngine.evaluateNumeric(
                "((a + b) - (a - b))", Map.of(), rawEnv, nullStrategy)));
        Map<String, Object> negative = new LinkedHashMap<>();
        negative.put("a", "-3");
        negative.put("b", null);
        assertEquals(0, new BigDecimal("-3").compareTo(
                FormulaExpressionEngine.evaluateNumeric("a + b", Map.of(), negative, nullStrategy)));
        assertEquals(0, new BigDecimal("3").compareTo(
                FormulaExpressionEngine.evaluateNumeric("0 - (a + b)", Map.of(), negative, nullStrategy)));
    }

    // 覆盖规则：C10 / Q07 / BUG-002 / BUG-003（比例空值与除零为空；文本参与数值运算必须定位报错）
    @Test
    void divisionKeepsEmptyAndNonNumericOperandsRaiseLocatedErrorInsteadOfZero() {
        Map<String, Object> nullStrategy = Map.of("mulNull", "NULL");
        Map<String, Object> blank = new LinkedHashMap<>();
        blank.put("a", null);
        blank.put("b", null);
        assertNull(FormulaExpressionEngine.evaluateNumeric("a / b", Map.of(), blank, nullStrategy));

        Map<String, Object> numeratorOnly = new LinkedHashMap<>();
        numeratorOnly.put("a", "10");
        numeratorOnly.put("b", null);
        assertNull(FormulaExpressionEngine.evaluateNumeric("a / b", Map.of(), numeratorOnly, nullStrategy));

        Map<String, Object> zeroDenominator = new LinkedHashMap<>();
        zeroDenominator.put("a", "10");
        zeroDenominator.put("b", "0");
        assertNull(FormulaExpressionEngine.evaluateNumeric("a / b", Map.of(), zeroDenominator, nullStrategy));

        Map<String, Object> text = new LinkedHashMap<>();
        text.put("a", "管道资产");
        text.put("b", "5");
        BizException addEx = assertThrows(BizException.class,
                () -> FormulaExpressionEngine.evaluateNumeric("a + b", Map.of(), text, nullStrategy));
        assertEquals("VALIDATION_ERROR", addEx.getCode());
        assertTrue(addEx.getMessage().contains("管道资产"), "错误信息必须包含非数值内容: " + addEx.getMessage());

        BizException divEx = assertThrows(BizException.class,
                () -> FormulaExpressionEngine.evaluateNumeric("b / a", Map.of(), text, nullStrategy));
        assertTrue(divEx.getMessage().contains("管道资产"), "除法非数值错误也必须可定位: " + divEx.getMessage());

        // IF 文本条件仍可正常工作，不受数值严格化影响
        assertEquals(0, new BigDecimal("1").compareTo(FormulaExpressionEngine.evaluateNumeric(
                "IF(a == '管道资产', 1, 0)", Map.of(), text, nullStrategy)));
    }
}
