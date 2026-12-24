package com.pipeline.report.module.template;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 向后兼容薄委托：保留原包路径与 {@code catalogPath} 字段供既有测试（如 Cr016EntityCatalogSyncTest）编译与反射覆写，
 * 启动自动同步与全部逻辑已迁至 {@link com.pipeline.report.module.template.application.EntityCatalogSyncService}。
 */
@Deprecated
@Service("legacyEntityCatalogSyncService")
@RequiredArgsConstructor
public class EntityCatalogSyncService {

    public static final String RESOURCE_KIND = com.pipeline.report.module.template.application.EntityCatalogSyncService.RESOURCE_KIND;
    public static final String RESOURCE_VERSION = com.pipeline.report.module.template.application.EntityCatalogSyncService.RESOURCE_VERSION;
    public static final String MODIFIER = com.pipeline.report.module.template.application.EntityCatalogSyncService.MODIFIER;
    public static final String AUDIT_EVENT = com.pipeline.report.module.template.application.EntityCatalogSyncService.AUDIT_EVENT;

    private final com.pipeline.report.module.template.application.EntityCatalogSyncService delegate;

    @Value("${report.entity-catalog-path:}")
    private String catalogPath;

    public Map<String, Object> lastSyncResult() {
        return delegate.lastSyncResult();
    }

    public Map<String, Object> sync() {
        return delegate.syncFromPath(this.catalogPath);
    }
}
