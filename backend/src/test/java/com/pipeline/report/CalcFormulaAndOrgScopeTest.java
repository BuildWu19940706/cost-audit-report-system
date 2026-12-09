package com.pipeline.report;

import com.pipeline.report.common.BizException;
import com.pipeline.report.module.calc.FormulaExpressionEngine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-004 受限公式引擎（AT76）单元测试：IF 嵌套、逻辑/比较、空值/数学函数、文本/枚举比较与语法预检。
 */
class CalcFormulaAndOrgScopeTest {

    @Test
    void supportsIfNestedLogicalComparisonAndMathFunctions() {
        Map<String, BigDecimal> numEnv = new LinkedHashMap<>();
        numEnv.put("A", new BigDecimal("100"));
        numEnv.put("B", BigDecimal.ZERO);
        numEnv.put("C", null);
        // 模拟 CURRENT_RECORD 中非数值列在 numEnv 为 null 但在 rawEnv 有值
        numEnv.put("assetType", null);

        Map<String, Object> rawEnv = new LinkedHashMap<>();
        rawEnv.put("A", "100");
        rawEnv.put("B", "0");
        rawEnv.put("C", null);
        rawEnv.put("assetType", "管道");
        rawEnv.put("enumCode", "01");

        BigDecimal r1 = FormulaExpressionEngine.evaluateNumeric("IF(B > 0, A / B, 0)", numEnv, rawEnv, Map.of("mulNull", "NULL"));
        assertEquals(0, BigDecimal.ZERO.compareTo(r1));

        BigDecimal r2 = FormulaExpressionEngine.evaluateNumeric(
                "IF(assetType == '管道' && A >= 50, ROUND(A * 0.055, 2), NVL(C, 1))", numEnv, rawEnv, Map.of("mulNull", "NULL"));
        assertEquals(0, new BigDecimal("5.50").compareTo(r2));

        BigDecimal r3 = FormulaExpressionEngine.evaluateNumeric(
                "IF(ISNULL(C), MAX(ABS(-12), MIN(20, 15)), 0)", numEnv, rawEnv, Map.of("mulNull", "NULL"));
        assertEquals(0, new BigDecimal("15").compareTo(r3));

        // 枚举字符串前导零精确比较（'01' != '001'）
        BigDecimal r4 = FormulaExpressionEngine.evaluateNumeric(
                "IF(enumCode == '001', 1, IF(enumCode == '01', 2, 0))", numEnv, rawEnv, Map.of());
        assertEquals(0, new BigDecimal("2").compareTo(r4));

        // IF 短路求值：未命中分支包含越界 ROUND 不触发异常
        BigDecimal r5 = FormulaExpressionEngine.evaluateNumeric(
                "IF(A > 0, 10, ROUND(A, 99))", numEnv, rawEnv, Map.of());
        assertEquals(0, new BigDecimal("10").compareTo(r5));
    }

    @Test
    void syntaxValidationRejectsUnbalancedTrailingOpsAndUnknownFunctions() {
        assertDoesNotThrow(() -> FormulaExpressionEngine.validateSyntax("IF(A > 0, ROUND(A / B, 2), 0)"));
        assertThrows(BizException.class, () -> FormulaExpressionEngine.validateSyntax("IF(A > 0, 1"));
        assertThrows(BizException.class, () -> FormulaExpressionEngine.validateSyntax("EVAL(A)"));
        assertThrows(BizException.class, () -> FormulaExpressionEngine.validateSyntax("A + "));
        assertThrows(BizException.class, () -> FormulaExpressionEngine.validateSyntax("10 *"));
    }
}
