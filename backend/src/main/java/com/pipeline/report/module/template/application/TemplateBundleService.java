package com.pipeline.report.module.template.application;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.common.BizException;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.module.template.domain.BundlePlanner;
import com.pipeline.report.module.template.domain.T1BlockMapper;
import com.pipeline.report.module.template.infra.CatalogResourceRepository;
import com.pipeline.report.module.template.infra.TemplateDefinitionRepository;
import com.pipeline.report.module.template.infra.TemplateRepository;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.value.GidCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;

/**
 * 模板配置包导出、只读预检与短事务原子导入应用服务。
 * <ul>
 *   <li>预检纯内存规划、零数据库写入；</li>
 *   <li>正式导入在事务外完成结构解析与拓扑规划，在 {@link TransactionTemplate} 短事务内原子提交或全量回滚。</li>
 * </ul>
 */
// @feature template-bundle @rule AT94
@Service
@RequiredArgsConstructor
public class TemplateBundleService {

    private final MenuAuthPort authPort;
    private final AuditLogService auditLogService;
    private final TemplateRepository templateRepository;
    private final CatalogResourceRepository catalogResourceRepository;
    private final TemplateDefinitionRepository definitionRepository;
    private final TemplateCatalogService catalogService;
    private final TemplateDraftService draftService;
    private final TransactionTemplate transactionTemplate;

    /**
     * 一键导出单个或多个模板配置包（完全去环境物理 ID 耦合，可直接导入其他环境草稿）。
     */
    // @feature template-bundle @rule AT94
    public Map<String, Object> exportConfigBundle(List<Long> tmplGids, List<Long> tmplVersionGids, String sourceMode) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        String effMode = (sourceMode != null && !sourceMode.isBlank()) ? sourceMode.trim().toUpperCase(Locale.ROOT) : "PREFER_PUBLISHED";
        List<Long> targetVersionGids = new ArrayList<>();

        if (tmplVersionGids != null && !tmplVersionGids.isEmpty()) {
            targetVersionGids.addAll(tmplVersionGids);
        } else {
            List<Long> ids = (tmplGids == null || tmplGids.isEmpty())
                    ? templateRepository.listAllTemplateGidsOrdered() : tmplGids;
            for (Long tmplGid : ids) {
                Long verGid = resolveExportVersionGid(tmplGid, effMode);
                if (verGid != null) {
                    targetVersionGids.add(verGid);
                }
            }
        }
        if (targetVersionGids.isEmpty()) {
            throw new BizException("NOT_FOUND", "未找到可导出的模板版本，请确认已选择至少一个模板");
        }

        Map<Long, String> resourceCodeByGid = catalogResourceRepository.loadAllResourceCodeByGid();
        Map<Long, String> tmplCodeByGid = templateRepository.loadTemplateCodeByGid();
        List<Map<String, Object>> portableList = new ArrayList<>();
        for (Long verGid : targetVersionGids) {
            Map<String, Object> detail = draftService.getVersionDetail(verGid);
            Map<String, Object> portable = BundlePlanner.toPortableTemplate(detail, resourceCodeByGid, tmplCodeByGid);
            portable.put("contentHash", BundlePlanner.computeCanonicalFingerprint(portable));
            portableList.add(portable);
        }

        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("schemaFormat", BundlePlanner.CONFIG_BUNDLE_FORMAT);
        bundle.put("schemaVersion", BundlePlanner.CONFIG_BUNDLE_VERSION);
        bundle.put("exportedAt", Instant.now().toString());
        bundle.put("exportedBy", UserContext.require().getUsername());
        bundle.put("sourceMode", effMode);
        bundle.put("templateCount", portableList.size());
        bundle.put("templates", portableList);
        return bundle;
    }

    /** 提供标准模板配置包样例 JSON（纯内存）。 */
    public Map<String, Object> getSampleConfigBundle() {
        return BundlePlanner.buildSampleConfigBundle();
    }

    /**
     * 跨环境模板配置导入预检（纯只读、零事务、零数据库写入）。
     */
    // @feature template-bundle @rule AT94
    public Map<String, Object> previewConfigBundleImport(Map<String, Object> bundle, Long ownerTaskGid) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        List<Map<String, Object>> sortedTemplates = prepareSortedTemplates(bundle);
        return evaluateOrApply(sortedTemplates, ownerTaskGid, false);
    }

    /**
     * 跨环境模板配置一键导入并应用到草稿（事务外解析排序 → 短事务原子提交/回滚，绝不自动发布）。
     */
    // @feature template-bundle @rule AT94
    public Map<String, Object> importConfigBundleToDraft(Map<String, Object> bundle, Long ownerTaskGid) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        // 阶段 A（事务外）：解析、兼容 T1 转换与包内依赖拓扑排序/成环检测
        List<Map<String, Object>> sortedTemplates = prepareSortedTemplates(bundle);
        // 阶段 B（短事务）：原子落库与审计，任一模板校验失败整包回滚
        return transactionTemplate.execute(status -> evaluateOrApply(sortedTemplates, ownerTaskGid, true));
    }

    public String computeCanonicalFingerprint(Map<String, Object> portableTmpl) {
        return BundlePlanner.computeCanonicalFingerprint(portableTmpl);
    }

    private List<Map<String, Object>> prepareSortedTemplates(Map<String, Object> bundle) {
        if (bundle == null || bundle.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "模板配置包不能为空");
        }
        List<Map<String, Object>> incomingTemplates = extractPortableTemplates(bundle);
        if (incomingTemplates.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "配置包中未包含任何有效模板定义");
        }
        return BundlePlanner.sortTemplatesByDependency(incomingTemplates);
    }

    private Map<String, Object> evaluateOrApply(List<Map<String, Object>> incomingTemplates,
                                                Long ownerTaskGid, boolean apply) {
        Map<String, Long> resourceGidByCode = catalogResourceRepository.loadEnabledResourceGidByCode();
        Map<Long, String> resourceCodeByGid = catalogResourceRepository.loadAllResourceCodeByGid();
        Map<Long, String> tmplCodeByGid = templateRepository.loadTemplateCodeByGid();
        Map<String, Long> tmplGidByCode = new HashMap<>();
        tmplCodeByGid.forEach((k, v) -> tmplGidByCode.put(v, k));

        List<Map<String, Object>> itemResults = new ArrayList<>();
        int createdTemplateCount = 0;
        int createdDraftCount = 0;
        int updatedDraftCount = 0;
        int skippedNoChangeCount = 0;
        int dependencyBlockedCount = 0;
        int errorCount = 0;
        Set<String> satisfiedTmplCodes = new HashSet<>();

        for (Map<String, Object> rawTmpl : incomingTemplates) {
            String tmplCode = rawTmpl.get("tmplCode") != null ? rawTmpl.get("tmplCode").toString().trim() : "";
            String scopeType = rawTmpl.get("scopeType") != null ? rawTmpl.get("scopeType").toString().trim().toUpperCase(Locale.ROOT) : "COMMON";
            Long effOwnerTask = "TASK".equals(scopeType) ? ownerTaskGid : null;

            BundlePlanner.ExistingTemplateSnapshot existing = loadExistingSnapshot(
                    tmplCode, scopeType, effOwnerTask, resourceCodeByGid, tmplCodeByGid);

            BundlePlanner.PlannedTemplateItem plan = BundlePlanner.planTemplate(
                    rawTmpl, ownerTaskGid, resourceGidByCode, resourceCodeByGid,
                    tmplGidByCode, tmplCodeByGid, satisfiedTmplCodes, existing);

            if (plan.error() || plan.dependencyBlocked()) {
                if (plan.dependencyBlocked()) {
                    dependencyBlockedCount++;
                } else {
                    errorCount++;
                }
                Map<String, Object> errItem = new LinkedHashMap<>();
                errItem.put("tmplCode", plan.tmplCode());
                errItem.put("tmplName", plan.tmplName());
                errItem.put("action", plan.action());
                errItem.put("summary", plan.summary());
                errItem.put("issues", plan.issues());
                itemResults.add(errItem);
                continue;
            }

            Long existingTmplGid = plan.existingTmplGid();
            Long resultingDraftVerGid = plan.draftVersionGid();

            switch (plan.action()) {
                case "CREATED_TEMPLATE" -> {
                    createdTemplateCount++;
                    if (apply) {
                        Map<String, Object> manifest = plan.manifest();
                        Map<String, Object> createReq = new LinkedHashMap<>();
                        createReq.put("tmplCode", plan.tmplCode());
                        createReq.put("tmplName", plan.tmplName());
                        createReq.put("scopeType", plan.scopeType());
                        createReq.put("ownerTaskGid", plan.ownerTaskGid());
                        createReq.put("reportTitle", manifest.getOrDefault("reportTitle", plan.tmplName()));
                        createReq.put("unitInfo", manifest.getOrDefault("unitInfo", "单位：万元"));
                        createReq.put("instructions", manifest.getOrDefault("instructions", ""));
                        createReq.put("blocks", plan.resolvedBlocks());
                        Map<String, Object> created = catalogService.createTemplate(createReq);
                        resultingDraftVerGid = GidCodec.toLong(created.get("tmplVersionGid"));
                        existingTmplGid = GidCodec.toLong(created.get("tmplGid"));
                        Map<String, Object> saveReq = new LinkedHashMap<>();
                        saveReq.put("expectedDraftRev", created.get("draftRev"));
                        saveReq.put("manifest", manifest);
                        saveReq.put("blocks", plan.resolvedBlocks());
                        draftService.saveDraft(resultingDraftVerGid, saveReq);
                        tmplGidByCode.put(plan.tmplCode(), existingTmplGid);
                        tmplCodeByGid.put(existingTmplGid, plan.tmplCode());
                    }
                }
                case "SKIPPED_NO_CHANGE" -> skippedNoChangeCount++;
                case "UPDATED_DRAFT" -> {
                    updatedDraftCount++;
                    if (apply) {
                        Map<String, Object> curDraft = draftService.getVersionDetail(plan.draftVersionGid());
                        Map<String, Object> saveReq = new LinkedHashMap<>();
                        saveReq.put("expectedDraftRev", curDraft.get("draftRev"));
                        saveReq.put("manifest", plan.manifest());
                        saveReq.put("blocks", plan.resolvedBlocks());
                        draftService.saveDraft(plan.draftVersionGid(), saveReq);
                    }
                }
                case "CREATED_DRAFT" -> {
                    createdDraftCount++;
                    if (apply) {
                        Map<String, Object> newDraft = draftService.createDraftFromPublished(
                                plan.existingTmplGid(), plan.latestVersionGid());
                        resultingDraftVerGid = GidCodec.toLong(newDraft.get("tmplVersionGid"));
                        Map<String, Object> saveReq = new LinkedHashMap<>();
                        saveReq.put("expectedDraftRev", newDraft.get("draftRev"));
                        saveReq.put("manifest", plan.manifest());
                        saveReq.put("blocks", plan.resolvedBlocks());
                        draftService.saveDraft(resultingDraftVerGid, saveReq);
                    }
                }
                default -> throw new BizException("INTERNAL_ERROR", "未知的配置包动作: " + plan.action());
            }

            satisfiedTmplCodes.add(plan.tmplCode());
            Map<String, Object> resItem = new LinkedHashMap<>();
            resItem.put("tmplGid", existingTmplGid);
            resItem.put("tmplCode", plan.tmplCode());
            resItem.put("tmplName", plan.tmplName());
            resItem.put("blockCount", plan.resolvedBlocks().size());
            resItem.put("action", plan.action());
            resItem.put("draftVersionGid", resultingDraftVerGid);
            resItem.put("summary", plan.summary());
            resItem.put("issues", List.of());
            itemResults.add(resItem);
        }

        if (apply && errorCount > 0) {
            throw new BizException("VALIDATION_ERROR",
                    "配置包存在 " + errorCount + " 张模板校验失败，已回滚本次导入，请先修正后重试");
        }

        if (apply) {
            auditLogService.record(ownerTaskGid, null, null, "TEMPLATE_BUNDLE_IMPORT",
                    "BUNDLE_" + incomingTemplates.size(), null, null, null,
                    Map.of("total", incomingTemplates.size(),
                            "createdTemplateCount", createdTemplateCount,
                            "createdDraftCount", createdDraftCount,
                            "updatedDraftCount", updatedDraftCount,
                            "skippedNoChangeCount", skippedNoChangeCount,
                            "dependencyBlockedCount", dependencyBlockedCount),
                    "跨环境导入模板配置包并应用至草稿");
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("applied", apply);
        resp.put("total", incomingTemplates.size());
        resp.put("createdTemplateCount", createdTemplateCount);
        resp.put("createdDraftCount", createdDraftCount);
        resp.put("updatedDraftCount", updatedDraftCount);
        resp.put("skippedNoChangeCount", skippedNoChangeCount);
        resp.put("dependencyBlockedCount", dependencyBlockedCount);
        resp.put("errorCount", errorCount);
        resp.put("canImport", errorCount == 0);
        resp.put("items", itemResults);
        return resp;
    }

    private BundlePlanner.ExistingTemplateSnapshot loadExistingSnapshot(
            String tmplCode, String scopeType, Long effOwnerTask,
            Map<Long, String> resourceCodeByGid, Map<Long, String> tmplCodeByGid) {
        if (tmplCode.isBlank() || ("TASK".equals(scopeType) && effOwnerTask == null)) {
            return null;
        }
        Optional<Map<String, Object>> exOpt = templateRepository.findExistingWithDraft(tmplCode, scopeType, effOwnerTask);
        if (exOpt.isEmpty()) {
            return null;
        }
        Map<String, Object> ex = exOpt.get();
        Long existingTmplGid = GidCodec.toLong(ex.get("TMPL_GID"));
        String existingName = Objects.toString(ex.get("TMPL_NAME"), "");
        Long draftVerGid = GidCodec.toLong(ex.get("DRAFT_VER_GID"));
        Long latestVerGid = GidCodec.toLong(ex.get("LATEST_VERSION_GID"));
        Long baselineVerGid = draftVerGid != null ? draftVerGid : latestVerGid;
        String baseHash = null;
        if (baselineVerGid != null) {
            Map<String, Object> baseDetail = draftService.getVersionDetail(baselineVerGid);
            Map<String, Object> basePortable = BundlePlanner.toPortableTemplate(
                    baseDetail, resourceCodeByGid, tmplCodeByGid);
            baseHash = BundlePlanner.computeCanonicalFingerprint(basePortable);
        }
        return new BundlePlanner.ExistingTemplateSnapshot(existingTmplGid, existingName, latestVerGid, draftVerGid, baseHash);
    }

    private Long resolveExportVersionGid(Long tmplGid, String sourceMode) {
        Optional<Map<String, Object>> metaOpt = templateRepository.findExportVersionMeta(tmplGid);
        if (metaOpt.isEmpty()) return null;
        Map<String, Object> meta = metaOpt.get();
        Long latest = GidCodec.toLong(meta.get("LATEST_VERSION_GID"));
        Long draft = GidCodec.toLong(meta.get("DRAFT_VER_GID"));
        if ("PREFER_DRAFT".equals(sourceMode)) {
            return draft != null ? draft : latest;
        }
        if ("LATEST_PUBLISHED".equals(sourceMode)) {
            if (latest == null) {
                throw new BizException("VALIDATION_ERROR", "模板 " + tmplGid + " 尚无已发布版本，请切换为“优先导出当前草稿”或先发布");
            }
            return latest;
        }
        return latest != null ? latest : draft;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> extractPortableTemplates(Map<String, Object> bundle) {
        if (bundle.get("templates") instanceof List<?> list) {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> m)) continue;
                Map<String, Object> tm = (Map<String, Object>) m;
                if (tm.get("versions") instanceof List<?> vers && !vers.isEmpty() && tm.get("blocks") == null) {
                    Map<String, Object> v0 = (Map<String, Object>) vers.get(0);
                    String code = tm.get("id") != null ? tm.get("id").toString() : String.valueOf(tm.getOrDefault("code", ""));
                    String name = tm.get("name") != null ? tm.get("name").toString() : code;
                    List<Map<String, Object>> blks = T1BlockMapper.buildBlocksFromT1(
                            code, name, v0, definitionRepository::loadEntityCatalogFields);
                    Map<String, Object> converted = new LinkedHashMap<>();
                    converted.put("tmplCode", code);
                    converted.put("tmplName", name);
                    converted.put("scopeType", "COMMON");
                    converted.put("manifest", Map.of(
                            "tmplCode", code,
                            "tmplName", name,
                            "reportTitle", v0.getOrDefault("reportTitle", name),
                            "unitInfo", v0.getOrDefault("unitInfo", "单位：万元"),
                            "instructions", v0.getOrDefault("instructions", "")
                    ));
                    converted.put("blocks", blks);
                    out.add(converted);
                } else {
                    out.add(tm);
                }
            }
            return out;
        }
        if (bundle.get("tmplCode") != null && bundle.get("blocks") instanceof List<?>) {
            return List.of(bundle);
        }
        return List.of();
    }
}
