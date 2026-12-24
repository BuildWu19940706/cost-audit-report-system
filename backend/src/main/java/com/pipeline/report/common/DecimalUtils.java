package com.pipeline.report.common;

import java.math.BigDecimal;

/**
 * 过渡委托：全部静态方法委托至 {@link com.pipeline.report.shared.value.DecimalUtils}。
 */
public final class DecimalUtils {
    private DecimalUtils() {}

    public static BigDecimal parse(Object value) {
        return com.pipeline.report.shared.value.DecimalUtils.parse(value);
    }

    public static String toCanonicalString(BigDecimal bd) {
        return com.pipeline.report.shared.value.DecimalUtils.toCanonicalString(bd);
    }

    public static boolean exceedsConstraint(BigDecimal bd, Integer precision, Integer scale) {
        return com.pipeline.report.shared.value.DecimalUtils.exceedsConstraint(bd, precision, scale);
    }

    public static String formatDisplay(Object rawValue, String displayFormat, Integer displayScale) {
        return com.pipeline.report.shared.value.DecimalUtils.formatDisplay(rawValue, displayFormat, displayScale);
    }
}
