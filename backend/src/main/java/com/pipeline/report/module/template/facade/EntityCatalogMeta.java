package com.pipeline.report.module.template.facade;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 实体数据目录不可变快照，供跨模块读取物理表名、主键及列契约，屏蔽底层 JDBC Map 细节。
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
    public EntityCatalogMeta {
        columns = columns == null ? List.of() : List.copyOf(columns.stream()
                .map(col -> col == null ? Map.<String, Object>of() : Collections.unmodifiableMap(new LinkedHashMap<>(col)))
                .toList());
    }

    /** 转换为既有 Map 契约结构（供渐进迁移期兼容调用方使用）。 */
    public Map<String, Object> toLegacyMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("resourceGid", resourceGid);
        out.put("resourceCode", resourceCode);
        out.put("table", table);
        out.put("pk", pk);
        out.put("enabled", enabled);
        out.put("columns", columns);
        return out;
    }
}
