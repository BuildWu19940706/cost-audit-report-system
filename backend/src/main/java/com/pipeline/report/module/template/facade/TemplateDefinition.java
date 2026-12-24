package com.pipeline.report.module.template.facade;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模板版本不可变结构快照，跨模块统一消费该契约而非底层 JDBC Map。
 */
// @feature template-designer @rule M18
public record TemplateDefinition(
        Long tmplVersionGid,
        Long tmplGid,
        String tmplCode,
        String tmplName,
        String scopeType,
        Long ownerTaskGid,
        int versionNo,
        String versionState,
        boolean readOnly,
        int draftRev,
        String definitionHash,
        Map<String, Object> manifest,
        Instant publishedAt,
        String publishedBy,
        List<Map<String, Object>> blocks
) {
    public TemplateDefinition {
        manifest = manifest == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(manifest));
        blocks = blocks == null ? List.of() : List.copyOf(blocks.stream()
                .map(b -> b == null ? Map.<String, Object>of() : Collections.unmodifiableMap(new LinkedHashMap<>(b)))
                .toList());
    }

    public boolean isPublished() {
        return "PUBLISHED".equals(versionState);
    }

    public boolean isQueryOnly() {
        return !blocks.isEmpty() && blocks.stream().allMatch(b -> "QUERY".equals(b.get("tableType")));
    }

    /** 转换为既有版本详情 Map 结构（浅复制外层可变映射供兼容调用方使用）。 */
    public Map<String, Object> toLegacyMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tmplVersionGid", tmplVersionGid);
        m.put("tmplGid", tmplGid);
        m.put("tmplCode", tmplCode);
        m.put("tmplName", tmplName);
        m.put("scopeType", scopeType);
        m.put("ownerTaskGid", ownerTaskGid);
        m.put("versionNo", versionNo);
        m.put("versionState", versionState);
        m.put("readOnly", readOnly);
        m.put("draftRev", draftRev);
        m.put("definitionHash", definitionHash);
        m.put("manifest", new LinkedHashMap<>(manifest));
        m.put("publishedAt", publishedAt);
        m.put("publishedBy", publishedBy);
        m.put("blocks", blocks.stream().map(b -> (Map<String, Object>) new LinkedHashMap<>(b)).toList());
        return m;
    }
}
