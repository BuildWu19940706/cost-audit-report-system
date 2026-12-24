package com.pipeline.report.module.template.facade;

import java.time.Instant;
import java.util.*;

/**
 * 模板版本深不可变结构快照，跨模块统一消费该契约而非底层 JDBC Map。
 * 所有嵌套 {@code Map}/{@code List}/{@code Set} 均在构造期递归冻结，彻底防止快照污染。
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
    @SuppressWarnings("unchecked")
    public TemplateDefinition {
        manifest = manifest == null ? Map.of() : (Map<String, Object>) EntityCatalogMeta.deepFreeze(manifest);
        blocks = blocks == null ? List.of() : (List<Map<String, Object>>) EntityCatalogMeta.deepFreeze(blocks);
    }

    public boolean isPublished() {
        return "PUBLISHED".equals(versionState);
    }

    public boolean isQueryOnly() {
        return !blocks.isEmpty() && blocks.stream().allMatch(b -> "QUERY".equals(b.get("tableType")));
    }

    /** 转换为既有版本详情 Map 结构（深拷贝可变副本，确保外部修改不影响本快照）。 */
    @SuppressWarnings("unchecked")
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
        m.put("manifest", EntityCatalogMeta.deepUnfreeze(manifest));
        m.put("publishedAt", publishedAt);
        m.put("publishedBy", publishedBy);
        m.put("blocks", EntityCatalogMeta.deepUnfreeze(blocks));
        return m;
    }
}
