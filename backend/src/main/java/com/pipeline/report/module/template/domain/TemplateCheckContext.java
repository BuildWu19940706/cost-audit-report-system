package com.pipeline.report.module.template.domain;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 模板纯领域校验上下文：所有元数据由应用层在事务外预加载为不可变快照传入，
 * 领域校验引擎全程纯内存计算，零数据库与框架依赖（ARCH-02）。
 */
// @feature template-designer @rule M19
public record TemplateCheckContext(
        Long tmplGid,
        String scopeType,
        Long ownerTaskGid,
        List<Map<String, Object>> blocks,
        Set<String> validEnumCodes,
        Set<String> validResourceCodes,
        Map<String, Map<String, Object>> resourceContractsByCode,
        Map<Long, ExternalTemplateSnapshot> externalTemplates,
        Map<Long, Set<Long>> externalTemplateEdges,
        Map<String, EntityCatalogSnapshot> entityCatalogByBlock,
        Map<String, String> entityCatalogErrorByBlock,
        List<RoutedFetchPlanRef> routedFetchPlans
) {
    public TemplateCheckContext(
            Long tmplGid,
            String scopeType,
            Long ownerTaskGid,
            List<Map<String, Object>> blocks,
            Set<String> validEnumCodes,
            Set<String> validResourceCodes,
            Map<Long, ExternalTemplateSnapshot> externalTemplates,
            Map<Long, Set<Long>> externalTemplateEdges,
            Map<String, EntityCatalogSnapshot> entityCatalogByBlock,
            Map<String, String> entityCatalogErrorByBlock,
            List<RoutedFetchPlanRef> routedFetchPlans
    ) {
        this(tmplGid, scopeType, ownerTaskGid, blocks, validEnumCodes, validResourceCodes, Map.of(),
                externalTemplates, externalTemplateEdges, entityCatalogByBlock, entityCatalogErrorByBlock, routedFetchPlans);
    }

    public TemplateCheckContext {
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
        validEnumCodes = validEnumCodes == null ? Set.of() : Set.copyOf(validEnumCodes);
        validResourceCodes = validResourceCodes == null ? Set.of() : Set.copyOf(validResourceCodes);
        resourceContractsByCode = resourceContractsByCode == null ? Map.of() : Map.copyOf(resourceContractsByCode);
        externalTemplates = externalTemplates == null ? Map.of() : Map.copyOf(externalTemplates);
        externalTemplateEdges = externalTemplateEdges == null ? Map.of() : Map.copyOf(externalTemplateEdges);
        entityCatalogByBlock = entityCatalogByBlock == null ? Map.of() : Map.copyOf(entityCatalogByBlock);
        entityCatalogErrorByBlock = entityCatalogErrorByBlock == null ? Map.of() : Map.copyOf(entityCatalogErrorByBlock);
        routedFetchPlans = routedFetchPlans == null ? List.of() : List.copyOf(routedFetchPlans);
    }

    /** 外部被引用模板的只读快照。 */
    public record ExternalTemplateSnapshot(
            Long tmplGid,
            String tmplName,
            String scopeType,
            Long ownerTaskGid,
            Long latestVersionGid,
            List<Map<String, Object>> blocks
    ) {
        public ExternalTemplateSnapshot {
            blocks = blocks == null ? List.of() : List.copyOf(blocks);
        }
    }

    /** 实体块绑定的目录物理列只读快照。 */
    public record EntityCatalogSnapshot(
            Long resourceGid,
            String table,
            boolean enabled,
            List<Map<String, Object>> fields
    ) {
        public EntityCatalogSnapshot {
            fields = fields == null ? List.of() : List.copyOf(fields);
        }
    }

    /** 已绑定取数方案对该模板的路由引用快照（用于发布与路由一致性校验）。 */
    public record RoutedFetchPlanRef(
            Long profileGid,
            String profileName,
            String blockKey,
            String planKey
    ) {
    }
}
