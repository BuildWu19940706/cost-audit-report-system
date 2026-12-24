package com.pipeline.report.module.template.facade;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@code module.template} 跨模块唯一公开契约。
 *
 * <p>下游模块（task / fill / fetch / calc / aggregate / excel / query / ops）只读消费模板结构与实体目录，
 * 严禁直接访问 {@code module.template} 内部应用服务与仓储。</p>
 */
// @feature template-designer @rule M18
public interface TemplateFacade {

    /** 读取指定模板版本的不可变完整结构快照。 */
    TemplateDefinition getVersionDefinition(Long tmplVersionGid);

    /** 判断模板版本是否为纯查询类模板（全部数据块均为 QUERY）。 */
    boolean isQueryOnlyVersion(Long tmplVersionGid);

    /** 列出全部实体数据目录元数据（按物理表去重）。 */
    List<EntityCatalogMeta> listEntityDataCatalogs();

    /** 按资源号查询实体数据目录（含启用状态）。 */
    Optional<EntityCatalogMeta> findEntityCatalogByGid(Long resourceGid);

    /** 按物理表名查询实体数据目录（优先启用行）。 */
    Optional<EntityCatalogMeta> findEntityCatalogByTable(String table);

    /** 查询引用指定模板的取数方案路由描述（供运维守卫检查）。 */
    List<String> fetchProfileReferrers(Long tmplGid);

    /** 查询已启用的目录资源清单（供 module.query 承接 /api/v1/resources，消除跨模块直查 OOS_PC_RPT_RESOURCE）。 */
    List<Map<String, Object>> listEnabledResources(String kind);

    /** 查询已启用的标准枚举字典清单（含别名编码，供 module.query 承接 /api/v1/meta/enums）。 */
    List<Map<String, Object>> listEnabledEnumDicts();

    Long ensureDefaultQueryTemplate();

    Long latestPublishedVersion(Long tmplGid);

    record BindingSummary(long tmplGid, String tmplCode, String tmplName, int versionNo,
                          Long latestVersionGid, Integer latestVersionNo, List<String> blockNames, boolean queryOnly) {
        public BindingSummary {
            blockNames = List.copyOf(blockNames);
        }
    }

    Map<Long, BindingSummary> bindingSummaries(List<Long> versions);
}
