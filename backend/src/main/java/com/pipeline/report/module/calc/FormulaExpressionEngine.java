package com.pipeline.report.module.calc;

import com.pipeline.report.shared.error.BizException;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;

/** 保留旧调用方捕获的异常子类。 */
// @feature calc-validate @rule AT76
public final class FormulaExpressionEngine {
    private FormulaExpressionEngine() {}

    public static void validateSyntax(String expr) {
        collectIdentifiers(expr);
    }

    public static Set<String> collectIdentifiers(String expr) {
        try {
            return com.pipeline.report.engine.formula.FormulaExpressionEngine.collectIdentifiers(expr);
        } catch (BizException ex) {
            throw new com.pipeline.report.common.BizException(ex.getCode(), ex.getMessage());
        }
    }

    public static BigDecimal evaluateNumeric(String expr, Map<String, BigDecimal> numEnv,
                                             Map<String, Object> rawEnv, Map<String, Object> nullStrategy) {
        try {
            return com.pipeline.report.engine.formula.FormulaExpressionEngine.evaluateNumeric(
                    expr, numEnv, rawEnv, nullStrategy);
        } catch (BizException ex) {
            throw new com.pipeline.report.common.BizException(ex.getCode(), ex.getMessage());
        }
    }
}
