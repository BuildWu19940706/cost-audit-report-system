package com.pipeline.report.shared.value;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * 19 位 GID 精确编解码：把 JDBC 返回的主键精确转为 {@link Long} 或 {@link String}，全程调用
 * {@code longValueExact()}，杜绝 19 位 NUMERIC(19) 主键在浮点/截断转换中精度丢失。
 */
public final class GidCodec {
    private GidCodec() {}

    /**
     * 精确转 Long（可空）。
     *
     * <p>仅接受精确整数类型：{@link Long}/{@link Integer}/{@link Short}/{@link Byte} 直接取
     * {@code longValue()}；{@link BigDecimal} / {@link BigInteger} 调 {@code longValueExact()}
     * （超出 Long 范围或含非零小数抛异常）；{@link String} 调 {@code Long.parseLong(s.trim())}；
     * {@link Float}/{@link Double} 及任何未列明类型一律拒绝，严禁对任意 {@link Number}
     * 盲调 {@code longValue()} 静默截断。</p>
     */
    public static Long toLong(Object value) {
        if (value == null) return null;
        if (value instanceof Long l) {
            return l;
        }
        if (value instanceof Integer i) {
            return i.longValue();
        }
        if (value instanceof Short s) {
            return s.longValue();
        }
        if (value instanceof Byte b) {
            return b.longValue();
        }
        if (value instanceof BigDecimal bd) {
            return bd.longValueExact();
        }
        if (value instanceof BigInteger bi) {
            return bi.longValueExact();
        }
        if (value instanceof String s) {
            String t = s.trim();
            if (t.isEmpty()) return null;
            return Long.parseLong(t);
        }
        throw new IllegalArgumentException(
                "GID 必须为精确整数类型，拒绝 " + value.getClass().getSimpleName()
                        + "（可能丢失精度或含小数）: " + value);
    }

    /** 精确转十进制字符串（可空）；与 {@link #toLong(Object)} 同源，杜绝精度丢失。 */
    public static String toPlainString(Object value) {
        Long l = toLong(value);
        return l == null ? null : l.toString();
    }
}
