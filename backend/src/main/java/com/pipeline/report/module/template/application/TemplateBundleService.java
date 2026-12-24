package com.pipeline.report.module.template.application;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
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
 *   <li>{@link #previewBundle}：纯只读、零事务、零数据库写入；</li>
 *   <li>{@link #applyBundle}：事务外完成目标态查询、指纹计算、拓扑排序与全量变更规划；
 *       进入 {@link TransactionTemplate} 短事务后仅按既定规划执行确定性写入与审计，任一错误即在事务外拒止或事务内全量回滚。</li>
 * </ul>
 */
// @feature template-bundle @rule AT94
@Service
@RequiredArgsConstructor
public class TemplateBundleService {

    private record BundlePlan(
            List<BundlePlanner.PlannedTemplateItem> items,
            int createdTemplateCount,
            int createdDraftCount,
            int updatedDraftCount,
            int skippedNoChangeCount,
            int dependencyBlockedCount,
            int errorCount) {
    }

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
        return previewBundle(bundle, ownerTaskGid);
    }

    /**
     * 纯只读预检入口（零事务、零数据库写入）。
     */
    // @feature template-bundle @rule AT94
    public Map<String, Object> previewBundle(Map<String, Object> bundle, Long ownerTaskGid) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        BundlePlan plan = buildBundlePlanOutsideTx(bundle, ownerTaskGid);
        List<Map<String, Object>> itemResults = new ArrayList<>(plan.items().size());
        for (BundlePlanner.PlannedTemplateItem item : plan.items()) {
            itemResults.add(toResponseItem(item, item.existingTmplGid(), item.draftVersionGid()));
        }
        return buildBundleResponse(false, plan, itemResults);
    }

    /**
     * 跨环境模板配置一键导入并应用到草稿（事务外规划 → 短事务确定性写入，绝不自动发布）。
     */
    // @feature template-bundle @rule AT94
    public Map<String, Object> importConfigBundleToDraft(Map<String, Object> bundle, Long ownerTaskGid) {
        return applyBundle(bundle, ownerTaskGid);
    }

    /**
     * 两段式应用入口：阶段 A 在事务外完成目标态查询、指纹计算与变更规划；阶段 B 仅在短事务内执行确定性写入。
     */
    // @feature template-bundle @rule AT94
    public Map<String, Object> applyBundle(Map<String, Object> bundle, Long ownerTaskGid) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        // 阶段 A（事务外）：提取、拓扑排序、读取既有目标态快照、计算指纹并产出确定性规划
        BundlePlan plan = buildBundlePlanOutsideTx(bundle, ownerTaskGid);
        if (plan.errorCount() > 0) {
            throw new BizException("VALIDATION_ERROR",
                    "配置包存在 " + plan.errorCount() + " 张模板校验失败，已回滚本次导入，请先修正后重试");
        }

        // 阶段 B（短事务）：仅按规划结果执行确定性写入与审计日志
        return transactionTemplate.execute(status -> {
            Map<String, Long> createdTmplGidByCode = new HashMap<>();
            List<Map<String, Object>> itemResults = new ArrayList<>(plan.items().size());

            for (BundlePlanner.PlannedTemplateItem item : plan.items()) {
                if (item.error() || item.dependencyBlocked()) {
                    itemResults.add(toResponseItem(item, null, null));
                    continue;
                }

                Long resultingTmplGid = item.existingTmplGid();
                Long resultingDraftVerGid = item.draftVersionGid();
                List<Map<String, Object>> blocksToPersist = patchIntraPackageRefs(item.resolvedBlocks(), createdTmplGidByCode);

                switch (item.action()) {
                    case "CREATED_TEMPLATE" -> {
                        Map<String, Object> manifest = item.manifest();
                        Map<String, Object> createReq = new LinkedHashMap<>();
                        createReq.put("tmplCode", item.tmplCode());
                        createReq.put("tmplName", item.tmplName());
                        createReq.put("scopeType", item.scopeType());
                        createReq.put("ownerTaskGid", item.ownerTaskGid());
                        createReq.put("reportTitle", manifest.getOrDefault("reportTitle", item.tmplName()));
                        createReq.put("unitInfo", manifest.getOrDefault("unitInfo", "单位：万元"));
                        createReq.put("instructions", manifest.getOrDefault("instructions", ""));
                        createReq.put("blocks", blocksToPersist);
                        Map<String, Object> created = catalogService.createTemplate(createReq);
                        resultingDraftVerGid = GidCodec.toLong(created.get("tmplVersionGid"));
                        resultingTmplGid = GidCodec.toLong(created.get("tmplGid"));
                        Map<String, Object> saveReq = new LinkedHashMap<>();
                        saveReq.put("expectedDraftRev", created.get("draftRev"));
                        saveReq.put("manifest", manifest);
                        saveReq.put("blocks", blocksToPersist);
                        draftService.saveDraft(resultingDraftVerGid, saveReq);
                        createdTmplGidByCode.put(item.tmplCode(), resultingTmplGid);
                    }
                    case "SKIPPED_NO_CHANGE" -> {
                        // 无变动，零写库
                    }
                    case "UPDATED_DRAFT" -> {
                        Map<String, Object> saveReq = new LinkedHashMap<>();
                        saveReq.put("expectedDraftRev", item.expectedDraftRev());
                        saveReq.put("manifest", item.manifest());
                        saveReq.put("blocks", blocksToPersist);
                        draftService.saveDraft(item.draftVersionGid(), saveReq);
                    }
                    case "CREATED_DRAFT" -> {
                        Map<String, Object> newDraft = draftService.createDraftFromPublished(
                                item.existingTmplGid(), item.latestVersionGid());
                        resultingDraftVerGid = GidCodec.toLong(newDraft.get("tmplVersionGid"));
                        Map<String, Object> saveReq = new LinkedHashMap<>();
                        saveReq.put("expectedDraftRev", newDraft.get("draftRev"));
                        saveReq.put("manifest", item.manifest());
                        saveReq.put("blocks", blocksToPersist);
                        draftService.saveDraft(resultingDraftVerGid, saveReq);
                    }
                    default -> throw new BizException("INTERNAL_ERROR", "未知的配置包动作: " + item.action());
                }

                itemResults.add(toResponseItem(item, resultingTmplGid, resultingDraftVerGid));
            }

            auditLogService.record(ownerTaskGid, null, null, "TEMPLATE_BUNDLE_IMPORT",
                    "BUNDLE_" + plan.items().size(), null, null, null,
                    Map.of("total", plan.items().size(),
                            "createdTemplateCount", plan.createdTemplateCount(),
                            "createdDraftCount", plan.createdDraftCount(),
                            "updatedDraftCount", plan.updatedDraftCount(),
                            "skippedNoChangeCount", plan.skippedNoChangeCount(),
                            "dependencyBlockedCount", plan.dependencyBlockedCount()),
                    "跨环境导入模板配置包并应用至草稿");

            return buildBundleResponse(true, plan, itemResults);
        });
    }

    public String computeCanonicalFingerprint(Map<String, Object> portableTmpl) {
        return BundlePlanner.computeCanonicalFingerprint(portableTmpl);
    }

    /** 事务外纯只读规划：完成提取、拓扑排序、既有基线快照读取、指纹比对与逐模板动作规划。 */
    private BundlePlan buildBundlePlanOutsideTx(Map<String, Object> bundle, Long ownerTaskGid) {
        if (bundle == null || bundle.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "模板配置包不能为空");
        }
        List<Map<String, Object>> incomingTemplates = extractPortableTemplates(bundle);
        if (incomingTemplates.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "配置包中未包含任何有效模板定义");
        }
        List<Map<String, Object>> sortedTemplates = BundlePlanner.sortTemplatesByDependency(incomingTemplates);

        Map<String, Long> resourceGidByCode = catalogResourceRepository.loadEnabledResourceGidByCode();
        Map<Long, String> resourceCodeByGid = catalogResourceRepository.loadAllResourceCodeByGid();
        Map<Long, String> tmplCodeByGid = templateRepository.loadTemplateCodeByGid();
        Map<String, Long> tmplGidByCode = new HashMap<>();
        tmplCodeByGid.forEach((k, v) -> tmplGidByCode.put(v, k));

        List<BundlePlanner.PlannedTemplateItem> plannedItems = new ArrayList<>(sortedTemplates.size());
        Set<String> satisfiedTmplCodes = new HashSet<>();
        int createdTemplateCount = 0;
        int createdDraftCount = 0;
        int updatedDraftCount = 0;
        int skippedNoChangeCount = 0;
        int dependencyBlockedCount = 0;
        int errorCount = 0;

        for (Map<String, Object> rawTmpl : sortedTemplates) {
            String tmplCode = rawTmpl.get("tmplCode") != null ? rawTmpl.get("tmplCode").toString().trim() : "";
            String scopeType = rawTmpl.get("scopeType") != null ? rawTmpl.get("scopeType").toString().trim().toUpperCase(Locale.ROOT) : "COMMON";
            Long effOwnerTask = "TASK".equals(scopeType) ? ownerTaskGid : null;

            BundlePlanner.ExistingTemplateSnapshot existing = loadExistingSnapshot(
                    tmplCode, scopeType, effOwnerTask, resourceCodeByGid, tmplCodeByGid);

            BundlePlanner.PlannedTemplateItem planItem = BundlePlanner.planTemplate(
                    rawTmpl, ownerTaskGid, resourceGidByCode, resourceCodeByGid,
                    tmplGidByCode, tmplCodeByGid, satisfiedTmplCodes, existing);
            plannedItems.add(planItem);

            if (planItem.dependencyBlocked()) {
                dependencyBlockedCount++;
            } else if (planItem.error()) {
                errorCount++;
            } else {
                satisfiedTmplCodes.add(planItem.tmplCode());
                switch (planItem.action()) {
                    case "CREATED_TEMPLATE" -> createdTemplateCount++;
                    case "CREATED_DRAFT" -> createdDraftCount++;
                    case "UPDATED_DRAFT" -> updatedDraftCount++;
                    case "SKIPPED_NO_CHANGE" -> skippedNoChangeCount++;
                    default -> {
                    }
                }
            }
        }

        return new BundlePlan(plannedItems, createdTemplateCount, createdDraftCount,
                updatedDraftCount, skippedNoChangeCount, dependencyBlockedCount, errorCount);
    }

    /** 在短事务落库阶段回填本包新创建模板的物理 {@code sourceTmplGid} 引用。 */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> patchIntraPackageRefs(List<Map<String, Object>> resolvedBlocks,
                                                            Map<String, Long> createdTmplGidByCode) {
        if (createdTmplGidByCode.isEmpty()) {
            return resolvedBlocks;
        }
        List<Map<String, Object>> patched = new ArrayList<>(resolvedBlocks.size());
        for (Map<String, Object> blk : resolvedBlocks) {
            Map<String, Object> copy = BundlePlanner.deepCopyMap(blk);
            if (copy.get("rules") instanceof List<?> rls) {
                for (Object rObj : rls) {
                    if (!(rObj instanceof Map<?, ?> rm)) continue;
                    if (rm.get("expression") instanceof Map<?, ?> em && em.get("sources") instanceof List<?> srcs) {
                        for (Object sObj : srcs) {
                            if (sObj instanceof Map<?, ?> sm && "EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))) {
                                Map<String, Object> sMap = (Map<String, Object>) sm;
                                String srcCode = sMap.get("sourceTmplCode") != null ? sMap.get("sourceTmplCode").toString().trim() : "";
                                Long newlyCreatedGid = createdTmplGidByCode.get(srcCode);
                                if (newlyCreatedGid != null) {
                                    sMap.put("sourceTmplGid", newlyCreatedGid);
                                }
                            }
                        }
                    }
                }
            }
            patched.add(copy);
        }
        return patched;
    }

    private Map<String, Object> toResponseItem(BundlePlanner.PlannedTemplateItem item,
                                               Long tmplGid, Long draftVerGid) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (item.error() || item.dependencyBlocked()) {
            out.put("tmplCode", item.tmplCode());
            out.put("tmplName", item.tmplName());
            out.put("action", item.action());
            out.put("summary", item.summary());
            out.put("issues", item.issues());
            return out;
        }
        out.put("tmplGid", tmplGid);
        out.put("tmplCode", item.tmplCode());
        out.put("tmplName", item.tmplName());
        out.put("blockCount", item.resolvedBlocks().size());
        out.put("action", item.action());
        out.put("draftVersionGid", draftVerGid);
        out.put("summary", item.summary());
        out.put("issues", List.of());
        return out;
    }

    private Map<String, Object> buildBundleResponse(boolean applied, BundlePlan plan,
                                                    List<Map<String, Object>> itemResults) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("applied", applied);
        resp.put("total", plan.items().size());
        resp.put("createdTemplateCount", plan.createdTemplateCount());
        resp.put("createdDraftCount", plan.createdDraftCount());
        resp.put("updatedDraftCount", plan.updatedDraftCount());
        resp.put("skippedNoChangeCount", plan.skippedNoChangeCount());
        resp.put("dependencyBlockedCount", plan.dependencyBlockedCount());
        resp.put("errorCount", plan.errorCount());
        resp.put("canImport", plan.errorCount() == 0);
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
        Integer draftRev = null;
        if (baselineVerGid != null) {
            Map<String, Object> baseDetail = draftService.getVersionDetail(baselineVerGid);
            if (draftVerGid != null && baseDetail.get("draftRev") instanceof Number n) {
                draftRev = n.intValue();
            }
            Map<String, Object> basePortable = BundlePlanner.toPortableTemplate(
                    baseDetail, resourceCodeByGid, tmplCodeByGid);
            baseHash = BundlePlanner.computeCanonicalFingerprint(basePortable);
        }
        return new BundlePlanner.ExistingTemplateSnapshot(
                existingTmplGid, existingName, latestVerGid, draftVerGid, draftRev, baseHash);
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
