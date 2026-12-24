package com.pipeline.report.module.template;

import com.pipeline.report.common.ValidationIssue;
import com.pipeline.report.module.template.application.TemplateBundleService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplateExcelImportService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.domain.BundlePlanner;
import com.pipeline.report.module.template.domain.DefinitionCanonicalizer;
import com.pipeline.report.module.template.facade.EntityCatalogMeta;
import com.pipeline.report.module.template.infra.TemplateDefinitionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 模板服务极薄向后兼容委托门面（零 SQL、零事务，保留至 Wave 3 Contract 清零）。
 * <p>全部业务逻辑已拆分至 {@code application/{TemplateCatalogService,TemplateDraftService,
 * TemplatePublishService,TemplateBundleService,TemplateExcelImportService}}。</p>
 */
@Service
@RequiredArgsConstructor
public class TemplateService {

    public static final String CONFIG_BUNDLE_FORMAT = BundlePlanner.CONFIG_BUNDLE_FORMAT;
    public static final String CONFIG_BUNDLE_VERSION = BundlePlanner.CONFIG_BUNDLE_VERSION;

    private final TemplateCatalogService catalogService;
    private final TemplateDraftService draftService;
    private final TemplatePublishService publishService;
    private final TemplateBundleService bundleService;
    private final TemplateExcelImportService excelImportService;

    public long countTemplates() {
        return catalogService.countTemplates();
    }

    public List<Map<String, Object>> listTemplates(String keyword, String scopeType, String tableType, Long ownerTaskGid) {
        return catalogService.listTemplates(keyword, scopeType, tableType, ownerTaskGid);
    }

    public List<Map<String, Object>> listTemplates(String keyword, String scopeType, Long ownerTaskGid) {
        return catalogService.listTemplates(keyword, scopeType, null, ownerTaskGid);
    }

    public Map<String, Object> getPublishOverview() {
        return catalogService.getPublishOverview();
    }

    public List<Map<String, Object>> listCustomTypes() {
        return catalogService.listCustomTypes();
    }

    public Map<String, Object> createCustomType(Map<String, Object> req) {
        return catalogService.createCustomType(req);
    }

    public void deleteCustomType(Long typeGid) {
        catalogService.deleteCustomType(typeGid);
    }

    public boolean isQueryOnlyVersion(Long tmplVersionGid) {
        return catalogService.isQueryOnlyVersion(tmplVersionGid);
    }

    /** 显式幂等修复方法（P2-01：已从 ApplicationReadyEvent 启动链路剥离）。 */
    public void ensureTable49PresetStructure() {
        catalogService.ensureTable49PresetStructure();
    }

    public Long ensureDefaultQueryTemplate() {
        return catalogService.ensureDefaultQueryTemplate();
    }

    public List<Map<String, Object>> listVersions(Long tmplGid) {
        return draftService.listVersions(tmplGid);
    }

    public Map<String, Object> createTemplate(Map<String, Object> req) {
        return catalogService.createTemplate(req);
    }

    // @feature template-designer @rule M33
    public Map<String, Object> deleteTemplate(Long tmplGid) {
        return catalogService.deleteTemplate(tmplGid);
    }

    public List<String> fetchProfileReferrersForRebuild(Long tmplGid) {
        return catalogService.fetchProfileReferrers(tmplGid);
    }

    public Map<String, Object> createDraftFromPublished(Long tmplGid, Long fromVersionGid) {
        return draftService.createDraftFromPublished(tmplGid, fromVersionGid);
    }

    public Map<String, Object> getVersionDetail(Long tmplVersionGid) {
        return draftService.getVersionDetail(tmplVersionGid);
    }

    public Map<String, Object> saveDraft(Long tmplVersionGid, Map<String, Object> req) {
        return draftService.saveDraft(tmplVersionGid, req);
    }

    public List<ValidationIssue> checkDraft(Long tmplVersionGid) {
        return draftService.checkDraft(tmplVersionGid);
    }

    public Map<String, Object> publishDraft(Long tmplVersionGid, Integer expectedDraftRev, String requestId) {
        return publishService.publishDraft(tmplVersionGid, expectedDraftRev, requestId);
    }

    // @feature template-designer @rule AT72
    public static String resolveExcelImportPolicy(Map<?, ?> queryConfig) {
        return TemplateDefinitionRepository.resolveExcelImportPolicy(queryConfig);
    }

    // @feature template-designer @rule AT89
    public List<Map<String, Object>> listEntityDataCatalogs() {
        return catalogService.listEntityDataCatalogs().stream().map(EntityCatalogMeta::toLegacyMap).toList();
    }

    // @feature template-designer @rule AT89
    public Map<String, Object> findEntityCatalogByGid(Long resourceGid) {
        return catalogService.findEntityCatalogByGid(resourceGid).map(EntityCatalogMeta::toLegacyMap).orElse(null);
    }

    // @feature template-designer @rule AT89
    public Map<String, Object> findEntityCatalogByTable(String table) {
        return catalogService.findEntityCatalogByTable(table).map(EntityCatalogMeta::toLegacyMap).orElse(null);
    }

    public Map<String, Object> importT1Templates(boolean autoPublish) {
        return excelImportService.importT1Templates(autoPublish);
    }

    public Map<String, Object> exportConfigBundle(List<Long> tmplGids, List<Long> tmplVersionGids, String sourceMode) {
        return bundleService.exportConfigBundle(tmplGids, tmplVersionGids, sourceMode);
    }

    public Map<String, Object> getSampleConfigBundle() {
        return bundleService.getSampleConfigBundle();
    }

    public Map<String, Object> previewConfigBundleImport(Map<String, Object> bundle, Long ownerTaskGid) {
        return bundleService.previewConfigBundleImport(bundle, ownerTaskGid);
    }

    public Map<String, Object> importConfigBundleToDraft(Map<String, Object> bundle, Long ownerTaskGid) {
        return bundleService.importConfigBundleToDraft(bundle, ownerTaskGid);
    }

    public String computeCanonicalFingerprint(Map<String, Object> portableTmpl) {
        return bundleService.computeCanonicalFingerprint(portableTmpl);
    }

    /** 兼容既有测试反射调用，委托至纯领域 {@link DefinitionCanonicalizer#canonicalize(Object)}。 */
    @SuppressWarnings("unused")
    private Object canonicalizeForHash(Object val) {
        return DefinitionCanonicalizer.canonicalize(val);
    }
}
