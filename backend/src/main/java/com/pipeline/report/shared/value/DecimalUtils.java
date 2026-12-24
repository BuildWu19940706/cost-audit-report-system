package com.pipeline.report.shared.value;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;

/**
 * 十进制金额工具：全程 {@link BigDecimal}，严禁 {@code double}。
 */
public final class DecimalUtils {
    private DecimalUtils() {}

    public static BigDecimal parse(Object value) {
        if (value == null) return null;
        if (value instanceof BigDecimal bd) return bd;
        if (value instanceof Number n) return new BigDecimal(n.toString());
        String s = value.toString().trim();
        if (s.isEmpty()) return null;
        return new BigDecimal(s);
    }

    public static String toCanonicalString(BigDecimal bd) {
        if (bd == null) return null;
        BigDecimal stripped = bd.stripTrailingZeros();
        if (stripped.scale() < 0) {
            stripped = stripped.setScale(0, RoundingMode.UNNECESSARY);
        }
        return stripped.toPlainString();
    }

    public static boolean exceedsConstraint(BigDecimal bd, Integer precision, Integer scale) {
        if (bd == null) return false;
        BigDecimal stripped = bd.stripTrailingZeros();
        int actualScale = Math.max(stripped.scale(), 0);
        if (scale != null && actualScale > scale) {
            return true;
        }
        if (precision != null) {
            int maxIntDigits = precision - (scale != null ? scale : 0);
            int intDigits = stripped.precision() - stripped.scale();
            if (intDigits > maxIntDigits) {
                return true;
            }
        }
        return false;
    }

    public static String formatDisplay(Object rawValue, String displayFormat, Integer displayScale) {
        BigDecimal bd = parse(rawValue);
        if (bd == null) return "";
        int sc = displayScale != null ? displayScale : 2;
        if ("PERCENT".equalsIgnoreCase(displayFormat)) {
            BigDecimal pct = bd.multiply(BigDecimal.valueOf(100)).setScale(sc, RoundingMode.HALF_UP);
            return pct.toPlainString() + "%";
        }
        if ("THOUSANDS".equalsIgnoreCase(displayFormat)) {
            StringBuilder pattern = new StringBuilder("#,##0");
            if (sc > 0) {
                pattern.append(".").append("0".repeat(sc));
            }
            DecimalFormat df = new DecimalFormat(pattern.toString());
            df.setRoundingMode(RoundingMode.HALF_UP);
            return df.format(bd);
        }
        return bd.setScale(sc, RoundingMode.HALF_UP).toPlainString();
    }
}
