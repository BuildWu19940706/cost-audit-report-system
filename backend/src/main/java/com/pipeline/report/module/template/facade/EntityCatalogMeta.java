package com.pipeline.report.module.template.facade;

import java.util.*;

/**
 * 实体数据目录深不可变快照，供跨模块读取物理表名、主键及列契约，屏蔽底层 JDBC Map 细节。
 */
// @feature template-designer @rule AT89
public record EntityCatalogMeta(
        Long resourceGid,
        String resourceCode,
        String table,
        String pk,
        boolean enabled,
        List<Map<String, Object>> columns
) {
    @SuppressWarnings("unchecked")
    public EntityCatalogMeta {
        columns = columns == null ? List.of() : (List<Map<String, Object>>) deepFreeze(columns);
    }

    /** 转换为既有 Map 契约结构（供渐进迁移期兼容调用方使用）。 */
    public Map<String, Object> toLegacyMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("resourceGid", resourceGid);
        out.put("resourceCode", resourceCode);
        out.put("table", table);
        out.put("pk", pk);
        out.put("enabled", enabled);
        out.put("columns", deepUnfreeze(columns));
        return out;
    }

    static Object deepFreeze(Object value) {
        if (value == null) return null;
        if (value instanceof Map<?, ?> m) {
            Map<Object, Object> copy = new LinkedHashMap<>();
            m.forEach((k, v) -> copy.put(k, deepFreeze(v)));
            return Collections.unmodifiableMap(copy);
        }
        if (value instanceof List<?> l) {
            List<Object> copy = new ArrayList<>(l.size());
            for (Object item : l) {
                copy.add(deepFreeze(item));
            }
            return Collections.unmodifiableList(copy);
        }
        if (value instanceof Set<?> s) {
            Set<Object> copy = new LinkedHashSet<>();
            for (Object item : s) {
                copy.add(deepFreeze(item));
            }
            return Collections.unmodifiableSet(copy);
        }
        return value;
    }

    static Object deepUnfreeze(Object value) {
        if (value == null) return null;
        if (value instanceof Map<?, ?> m) {
            Map<Object, Object> copy = new LinkedHashMap<>();
            m.forEach((k, v) -> copy.put(k, deepUnfreeze(v)));
            return copy;
        }
        if (value instanceof List<?> l) {
            List<Object> copy = new ArrayList<>(l.size());
            for (Object item : l) {
                copy.add(deepUnfreeze(item));
            }
            return copy;
        }
        if (value instanceof Set<?> s) {
            Set<Object> copy = new LinkedHashSet<>();
            for (Object item : s) {
                copy.add(deepUnfreeze(item));
            }
            return copy;
        }
        return value;
    }
}
