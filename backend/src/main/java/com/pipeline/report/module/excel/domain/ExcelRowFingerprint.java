package com.pipeline.report.module.excel.domain;

import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.DecimalUtils;

import java.math.BigDecimal;
import java.util.*;

public final class ExcelRowFingerprint {
    private ExcelRowFingerprint() {}

    /**
     * 计算单行可编辑非公式字段的内容指纹（前 32 位 SHA-256），供多单位合并标准 Excel 回导差量判定使用。
     * <p>
     * 采用 {@code fieldCode=length:normalizedValue;} 的长度前缀编码，防止不同字段内容拼接产生哈希碰撞；
     * 数值字段经 {@link #normalizeForHash} 转规范字符串，消除 {@code 100} 与 {@code 100.00} 的格式差异。
     */
    // @feature excel-io @rule AT72
    public static String editableRowHash(List<Map<String, Object>> exportFields, Set<String> editableCodes, Map<String, Object> values) {
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> f : exportFields) {
            String fc = String.valueOf(f.get("fieldCode"));
            if (!editableCodes.contains(fc)) continue;
            Object raw = values != null ? values.get(fc) : null;
            String dt = String.valueOf(f.getOrDefault("dataType", "TEXT"));
            String norm = normalizeForHash(raw, dt);
            sb.append(fc).append('=').append(norm.length()).append(':').append(norm).append(';');
        }
        return JsonCodec.sha256(sb.toString()).substring(0, 32);
    }

    private static String normalizeForHash(Object raw, String dataType) {
        if (raw == null) return "";
        if ("NUMBER".equals(dataType)) {
            try {
                BigDecimal bd = DecimalUtils.parse(raw);
                if (bd != null) return DecimalUtils.toCanonicalString(bd);
            } catch (NumberFormatException ignored) {
                // 非数值文本（如 FIXED_TEXT "—"）回退为去空白原文本
            }
        }
        return raw.toString().trim();
    }
}
