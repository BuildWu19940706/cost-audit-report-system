package com.pipeline.report.shared.value;

import java.math.BigDecimal;

/**
 * 19 位 GID 精确编解码：把 JDBC 返回的 {@link BigDecimal} / {@link Number} / {@link String}
 * 主键精确转为 {@link Long} 或 {@link String}，全程调用 {@link BigDecimal#longValueExact()}，
 * 杜绝 19 位 NUMERIC(19) 主键在浮点转换中精度丢失。
 */
public final class GidCodec {
    private GidCodec() {}

    /** 精确转 Long（可空）；非整数或超出 Long 范围时抛 ArithmeticException，绝不静默丢精度。 */
    public static Long toLong(Object value) {
        if (value == null) return null;
        if (value instanceof BigDecimal bd) {
            return bd.longValueExact();
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        String s = value.toString().trim();
        if (s.isEmpty()) return null;
        return new BigDecimal(s).longValueExact();
    }

    /** 精确转十进制字符串（可空）；与 {@link #toLong(Object)} 同源，杜绝精度丢失。 */
    public static String toPlainString(Object value) {
        Long l = toLong(value);
        return l == null ? null : l.toString();
    }
}
