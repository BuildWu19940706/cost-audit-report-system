package com.pipeline.report.module.template.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 模板定义确定性规范化器：按字典序排列 Map 键、过滤空值并以 {@link BigDecimal#stripTrailingZeros()}
 * 归一化全部数值（零浮点转换，严格遵守 ARCH-02 与 ARCH-07），保证发布快照哈希跨运行与跨表示完全确定。
 */
// @feature template-publish @rule M18
public final class DefinitionCanonicalizer {

    private DefinitionCanonicalizer() {}

    /**
     * 递归规范化任意定义结构为键序确定、数值零尾随的纯对象树。
     */
    // @feature template-publish @rule M18
    public static Object canonicalize(Object val) {
        if (val == null) {
            return null;
        }
        if (val instanceof Map<?, ?> m) {
            TreeMap<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getKey() == null) {
                    continue;
                }
                String k = String.valueOf(e.getKey());
                Object cv = canonicalize(e.getValue());
                if (cv != null) {
                    sorted.put(k, cv);
                }
            }
            return sorted;
        }
        if (val instanceof List<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            for (Object item : list) {
                out.add(canonicalize(item));
            }
            return out;
        }
        if (val instanceof Number n) {
            BigDecimal bd = (n instanceof BigDecimal b) ? b : new BigDecimal(n.toString());
            BigDecimal stripped = bd.stripTrailingZeros();
            // 统一 BigDecimal("0.00").stripTrailingZeros() 与 BigDecimal.ZERO 的规范字符串
            return stripped.compareTo(BigDecimal.ZERO) == 0 ? BigDecimal.ZERO : stripped;
        }
        return val;
    }
}
