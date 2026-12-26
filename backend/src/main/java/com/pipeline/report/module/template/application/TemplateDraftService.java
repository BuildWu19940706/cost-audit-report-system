package com.pipeline.report.module.template.application;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.engine.grid.HeaderAssembler;
import com.pipeline.report.module.template.domain.TemplateCheckContext;
import com.pipeline.report.module.template.domain.TemplateCheckEngine;
import com.pipeline.report.module.template.domain.ValidationIssue;
import com.pipeline.report.module.template.facade.TemplateDefinition;
import com.pipeline.report.module.template.infra.TemplateDefinitionRepository;
import com.pipeline.report.module.template.infra.TemplateRepository;
import com.pipeline.report.module.template.infra.TemplateVersionRepository;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.GidCodec;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * 模板草稿与定义校验应用服务：
 * <ul>
 *   <li>草稿整版保存采用“事务外规范化校验 + {@link TransactionTemplate} 短事务持锁原子写库”；</li>
 *   <li>发布前校验将元数据预加载到 {@link TemplateCheckContext} 后交由纯内存 {@link TemplateCheckEngine} 执行；</li>
 *   <li>对外提供强类型不可变 {@link TemplateDefinition} 及兼容 Map 视图。</li>
 * </ul>
 */
// @feature template-designer @rule M19
@Service
@RequiredArgsConstructor
public class TemplateDraftService {

    private final TemplateRepository templateRepository;
    private final TemplateVersionRepository versionRepository;
    private final TemplateDefinitionRepository definitionRepository;
    private final SnowflakeIdGenerator idGenerator;
    private final MenuAuthPort authPort;
    private final AuditLogService auditLogService;
    private final TransactionTemplate transactionTemplate;

    private final TemplateCheckEngine checkEngine = new TemplateCheckEngine();

    private final Map<Long, List<Map<String, Object>>> publishedBlocks = Collections.synchronizedMap(
            new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, List<Map<String, Object>>> eldest) {
                    return size() > 256;
                }
            });

    public void evictPublishedCache(Collection<Long> versionGids) {
        if (versionGids != null && !versionGids.isEmpty()) {
            publishedBlocks.keySet().removeAll(versionGids);
        }
    }

    public List<Map<String, Object>> listVersions(Long tmplGid) {
        return versionRepository.listByTemplate(tmplGid);
    }

    /**
     * 基于已发布版本创建新的调整草稿（M18 / AT24：历史版本只读不可直接改写）。
     */
    // @feature template-publish @rule M18
    public Map<String, Object> createDraftFromPublished(Long tmplGid, Long fromVersionGid) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        String user = UserContext.require().getUsername();
        Long draftGid = transactionTemplate.execute(status -> {
            Optional<Long> existingDraft = versionRepository.findLatestDraftGid(tmplGid);
            if (existingDraft.isPresent()) {
                return existingDraft.get();
            }
            Long sourceVerGid = fromVersionGid != null ? fromVersionGid : templateRepository.findLatestVersionGid(tmplGid);
            if (sourceVerGid == null) {
                throw new BizException("NOT_FOUND", "模板暂无已发布版本可作为草稿起点");
            }
            Map<String, Object> sourceVer = versionRepository.findTmplAndState(sourceVerGid);
            if (!Objects.equals(sourceVer.get("tmplGid"), tmplGid)
                    || !"PUBLISHED".equals(sourceVer.get("versionState"))) {
                throw new BizException("VALIDATION_ERROR", "草稿起点必须是本模板的已发布版本: " + sourceVerGid);
            }
            int nextVerNo = versionRepository.findMaxVersionNo(tmplGid) + 1;
            String manifestJson = versionRepository.findManifestJson(sourceVerGid);

            long newVerGid = idGenerator.nextId();
            Timestamp now = Timestamp.from(Instant.now());
            versionRepository.insertDraft(newVerGid, tmplGid, nextVerNo, manifestJson, now, user);
            copyVersionContent(sourceVerGid, newVerGid, user, null);
            return newVerGid;
        });
        return getVersionDetail(draftGid);
    }

    /**
     * 读取模板某版本完整定义（兼容既有 Map 契约，发布态定义走共享 LRU 缓存并深拷贝返回）。
     */
    // @feature template-designer @rule M18
    public Map<String, Object> getVersionDetail(Long tmplVersionGid) {
        Map<String, Object> ver = versionRepository.findVersionDetailHeader(tmplVersionGid)
                .orElseThrow(() -> new BizException("NOT_FOUND", "模板版本不存在: " + tmplVersionGid));

        boolean published = "PUBLISHED".equals(ver.get("versionState"));
        List<Map<String, Object>> cached = published ? publishedBlocks.get(tmplVersionGid) : null;
        if (cached != null) {
            ver.put("blocks", copyDefinition(cached));
            return ver;
        }
        List<Map<String, Object>> blocks = definitionRepository.loadBlocks(tmplVersionGid);
        if (published && !TransactionSynchronizationManager.isActualTransactionActive()) {
            publishedBlocks.put(tmplVersionGid, blocks);
            ver.put("blocks", copyDefinition(blocks));
            return ver;
        }
        ver.put("blocks", blocks);
        return ver;
    }

    /**
     * 读取模板版本不可变强类型结构快照（供 {@code TemplateFacade} 跨模块消费）。
     */
    // @feature template-designer @rule M18
    @SuppressWarnings("unchecked")
    public TemplateDefinition getVersionDefinition(Long tmplVersionGid) {
        Map<String, Object> d = getVersionDetail(tmplVersionGid);
        return new TemplateDefinition(
                GidCodec.toLong(d.get("tmplVersionGid")),
                GidCodec.toLong(d.get("tmplGid")),
                String.valueOf(d.get("tmplCode")),
                String.valueOf(d.get("tmplName")),
                String.valueOf(d.get("scopeType")),
                GidCodec.toLong(d.get("ownerTaskGid")),
                ((Number) d.get("versionNo")).intValue(),
                String.valueOf(d.get("versionState")),
                Boolean.TRUE.equals(d.get("readOnly")),
                ((Number) d.get("draftRev")).intValue(),
                d.get("definitionHash") != null ? String.valueOf(d.get("definitionHash")) : null,
                d.get("manifest") instanceof Map<?, ?> mm ? (Map<String, Object>) mm : Map.of(),
                d.get("publishedAt") instanceof Instant ins ? ins : null,
                d.get("publishedBy") != null ? String.valueOf(d.get("publishedBy")) : null,
                d.get("blocks") instanceof List<?> bl ? (List<Map<String, Object>>) bl : List.of()
        );
    }

    /**
     * 保存模板草稿（M03～M32 / AT21 / AT23 / AT24 / AT34～AT36）：
     * 事务外规范化与前置判重，{@link TransactionTemplate} 短事务行锁校验 {@code DRAFT_REV} 原子替换整版草稿。
     */
    // @feature template-designer @rule AT88
    @SuppressWarnings("unchecked")
    public Map<String, Object> saveDraft(Long tmplVersionGid, Map<String, Object> req) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        String user = UserContext.require().getUsername();

        // 阶段 A（事务外）：入参解析、规则编码块内唯一性检查
        Integer expectedDraftRev = req.get("expectedDraftRev") != null
                ? Integer.parseInt(req.get("expectedDraftRev").toString()) : null;
        Object manifestObj = req.get("manifest");
        String manifestJson = manifestObj != null ? JsonCodec.toJson(manifestObj) : null;
        String newTmplName = (manifestObj instanceof Map<?, ?> mm && mm.get("tmplName") != null
                && !mm.get("tmplName").toString().isBlank())
                ? mm.get("tmplName").toString().trim() : null;

        List<Map<String, Object>> blocks = (List<Map<String, Object>>) req.get("blocks");
        TemplateDefinitionRepository.PreparedVersionBlocks preparedBlocks = null;
        if (blocks != null) {
            if (blocks.isEmpty()) {
                throw new BizException("VALIDATION_ERROR", "模板至少需要保留一个数据块");
            }
            ensureRuleKeysUniquePerBlock(blocks);
            // 事务外完成块/字段/固定项/规则/取数规则全部规范化与 JSON 序列化（含实体目录只读对齐）
            preparedBlocks = definitionRepository.prepareVersionBlocks(blocks);
        }
        final TemplateDefinitionRepository.PreparedVersionBlocks finalPreparedBlocks = preparedBlocks;

        // 阶段 B（短事务）：FOR UPDATE 锁版本行、校验 DRAFT_REV 与被引用取数规则、纯 SQL 落库
        transactionTemplate.executeWithoutResult(status -> {
            TemplateVersionRepository.VersionLockRow verRow = versionRepository.lockVersionForUpdate(tmplVersionGid)
                    .orElseThrow(() -> new BizException("NOT_FOUND", "模板版本不存在: " + tmplVersionGid));
            if (!"DRAFT".equals(verRow.versionState())) {
                throw new BizException("FORBIDDEN", "已发布的历史模板版本只读，禁止直接保存或覆盖；请新建调整草稿发布新版");
            }
            int curDraftRev = verRow.draftRev();
            if (expectedDraftRev != null && expectedDraftRev != curDraftRev) {
                throw new BizException("REV_CONFLICT", "模板草稿已被他人修改，请刷新后重试", null, true);
            }

            Timestamp now = Timestamp.from(Instant.now());
            int verUpdated;
            if (manifestJson != null) {
                verUpdated = versionRepository.updateDraftManifestAndBumpRev(
                        tmplVersionGid, manifestJson, curDraftRev, now, user);
                if (verUpdated == 0) {
                    throw new BizException("REV_CONFLICT", "模板草稿已被他人并发修改或已发布，请刷新后重试", null, true);
                }
                if (newTmplName != null) {
                    templateRepository.updateName(verRow.tmplGid(), newTmplName, now, user);
                }
            } else {
                verUpdated = versionRepository.bumpDraftRev(tmplVersionGid, curDraftRev, now, user);
                if (verUpdated == 0) {
                    throw new BizException("REV_CONFLICT", "模板草稿已被他人并发修改或已发布，请刷新后重试", null, true);
                }
            }

            if (finalPreparedBlocks != null) {
                ensureReferencedRuleKeysKept(tmplVersionGid, verRow.tmplGid(), blocks);
                definitionRepository.replaceVersionBlocks(tmplVersionGid, finalPreparedBlocks, user, now);
            }

            auditLogService.record(null, null, null, "TEMPLATE_SAVE", String.valueOf(tmplVersionGid),
                    null, null, null, Map.of("tmplVersionGid", tmplVersionGid, "blockCount", blocks != null ? blocks.size() : 0),
                    "保存模板草稿");
        });

        return getVersionDetail(tmplVersionGid);
    }

    /**
     * 发布前全量定义检查（纯内存 {@link TemplateCheckEngine}，零数据库写入）。
     */
    // @feature template-designer @rule M19
    public List<ValidationIssue> checkDraftDomain(Long tmplVersionGid) {
        requireTemplateViewMenu();
        Map<String, Object> detail = getVersionDetail(tmplVersionGid);
        TemplateCheckContext ctx = buildCheckContext(detail, false);
        return checkEngine.check(ctx);
    }

    /**
     * 兼容既有 {@code shared.api.ValidationIssue} 契约的检查入口。
     */
    // @feature template-designer @rule M19
    public List<com.pipeline.report.shared.api.ValidationIssue> checkDraft(Long tmplVersionGid) {
        return checkDraftDomain(tmplVersionGid).stream().map(TemplateDraftService::toApiIssue).toList();
    }

    /**
     * 预加载发布前校验所需的只读元数据快照，供纯领域 {@link TemplateCheckEngine} 无数据库执行。
     */
    @SuppressWarnings("unchecked")
    public TemplateCheckContext buildCheckContext(Map<String, Object> detail, boolean includeRoutedFetchPlans) {
        Long curTmplGid = GidCodec.toLong(detail.get("tmplGid"));
        String curScopeType = String.valueOf(detail.getOrDefault("scopeType", "COMMON"));
        Long curOwnerTaskGid = GidCodec.toLong(detail.get("ownerTaskGid"));
        List<Map<String, Object>> blocks = detail.get("blocks") instanceof List<?> bl
                ? (List<Map<String, Object>>) bl : List.of();

        TemplateDefinitionRepository.EnabledResourceCatalog resources = definitionRepository.loadEnabledResources();

        // 预加载所有被规则引用的外部模板快照及可达边（用于纯内存外部成环检测）
        Set<Long> directExtGids = collectDirectExternalTemplateGids(blocks);
        Map<Long, TemplateCheckContext.ExternalTemplateSnapshot> externalTemplates = new LinkedHashMap<>();
        Map<Long, Set<Long>> externalEdges = new LinkedHashMap<>();
        for (Long extGid : directExtGids) {
            if (Objects.equals(extGid, curTmplGid)) continue;
            templateRepository.findBasicByGid(extGid).ifPresent(ext -> {
                Long latestVer = GidCodec.toLong(ext.get("LATEST_VERSION_GID"));
                List<Map<String, Object>> extBlocks = List.of();
                if (latestVer != null) {
                    Map<String, Object> extDef = getVersionDetail(latestVer);
                    if (extDef.get("blocks") instanceof List<?> ebl) {
                        extBlocks = (List<Map<String, Object>>) ebl;
                    }
                }
                externalTemplates.put(extGid, new TemplateCheckContext.ExternalTemplateSnapshot(
                        extGid,
                        String.valueOf(ext.get("TMPL_NAME")),
                        String.valueOf(ext.get("SCOPE_TYPE")),
                        GidCodec.toLong(ext.get("OWNER_TASK_GID")),
                        latestVer,
                        extBlocks
                ));
            });
        }
        // 广度遍历外部模板已发布版本的传递依赖图，填充纯内存边集并同步补齐传递依赖模板快照
        Deque<Long> queue = new ArrayDeque<>(directExtGids);
        Set<Long> visited = new HashSet<>();
        while (!queue.isEmpty()) {
            Long node = queue.poll();
            if (node == null || Objects.equals(node, curTmplGid) || !visited.add(node)) continue;
            if (!externalTemplates.containsKey(node)) {
                templateRepository.findBasicByGid(node).ifPresent(ext -> {
                    Long latestVer = GidCodec.toLong(ext.get("LATEST_VERSION_GID"));
                    externalTemplates.put(node, new TemplateCheckContext.ExternalTemplateSnapshot(
                            node,
                            String.valueOf(ext.get("TMPL_NAME")),
                            String.valueOf(ext.get("SCOPE_TYPE")),
                            GidCodec.toLong(ext.get("OWNER_TASK_GID")),
                            latestVer,
                            List.of()
                    ));
                });
            }
            Set<Long> nexts = definitionRepository.findPublishedExternalTargets(node);
            externalEdges.put(node, nexts);
            for (Long next : nexts) {
                if (!visited.contains(next) && !Objects.equals(next, curTmplGid)) {
                    queue.add(next);
                }
            }
        }

        // 预加载实体块目录物理列快照
        Map<String, TemplateCheckContext.EntityCatalogSnapshot> entityCatalogByBlock = new LinkedHashMap<>();
        Map<String, String> entityCatalogErrorByBlock = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            if (!"ENTITY".equals(b.get("storageMode"))) continue;
            String bk = String.valueOf(b.get("blockKey"));
            Long resourceGid = GidCodec.toLong(b.get("resourceGid"));
            String businessType = b.get("businessType") == null ? null : b.get("businessType").toString();
            try {
                List<Map<String, Object>> catFields = definitionRepository.loadEntityCatalogFields(resourceGid, businessType);
                entityCatalogByBlock.put(bk, new TemplateCheckContext.EntityCatalogSnapshot(
                        resourceGid, null, true, catFields));
            } catch (BizException ex) {
                entityCatalogErrorByBlock.put(bk, ex.getMessage());
            }
        }

        List<TemplateCheckContext.RoutedFetchPlanRef> routedPlans = includeRoutedFetchPlans && curTmplGid != null
                ? definitionRepository.findRoutedFetchPlansByTemplate(curTmplGid)
                : List.of();

        return new TemplateCheckContext(
                curTmplGid,
                curScopeType,
                curOwnerTaskGid,
                blocks,
                resources.validEnumCodes(),
                resources.validResourceCodes(),
                resources.resourceContractsByCode(),
                externalTemplates,
                externalEdges,
                entityCatalogByBlock,
                entityCatalogErrorByBlock,
                routedPlans
        );
    }

    /** 供跨模板复制与草稿派生共用：复制源版本内容至目标草稿版本。 */
    // @feature template-publish @rule M02
    @SuppressWarnings("unchecked")
    public void copyVersionContent(Long fromVerGid, Long toVerGid, String user, Map<String, Object> overrideManifest) {
        Map<String, Object> src = getVersionDetail(fromVerGid);
        Timestamp now = Timestamp.from(Instant.now());
        if (overrideManifest != null) {
            Map<String, Object> mergedManifest = new LinkedHashMap<>();
            if (src.get("manifest") instanceof Map<?, ?> srcManifest) {
                srcManifest.forEach((k, v) -> mergedManifest.put(String.valueOf(k), v));
            }
            mergedManifest.putAll(overrideManifest);
            mergedManifest.putIfAbsent("unitInfo", "单位：万元");
            mergedManifest.putIfAbsent("instructions", "");
            versionRepository.updateManifestOnly(toVerGid, JsonCodec.toJson(mergedManifest), now, user);
        }
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) src.get("blocks");
        if (blocks != null && !blocks.isEmpty()) {
            definitionRepository.writeVersionBlocks(toVerGid, blocks, user, now);
        }
    }

    public static com.pipeline.report.shared.api.ValidationIssue toApiIssue(ValidationIssue issue) {
        return com.pipeline.report.shared.api.ValidationIssue.builder()
                .severity(issue.severity())
                .code(issue.code())
                .blockKey(issue.blockKey())
                .itemKey(issue.itemKey())
                .fieldKey(issue.fieldKey())
                .ruleKey(issue.ruleKey())
                .ruleName(issue.ruleName())
                .message(issue.message())
                .build();
    }

    private void requireTemplateViewMenu() {
        CurrentUser u = UserContext.require();
        if (!u.hasMenu("TEMPLATE_DESIGN") && !u.hasMenu("TEMPLATE_PUBLISH")) {
            throw new BizException("FORBIDDEN", "当前账号缺少模板设计或模板发布查看权限");
        }
    }

    private void ensureRuleKeysUniquePerBlock(List<Map<String, Object>> blocks) {
        for (Map<String, Object> b : blocks) {
            if (!(b.get("rules") instanceof List<?> rules)) continue;
            String blockKey = b.get("blockKey") != null ? b.get("blockKey").toString().trim() : "";
            String blockLabel = blockKey.isEmpty() ? "当前数据块" : blockKey;
            Set<String> seen = new HashSet<>();
            for (Object ro : rules) {
                if (!(ro instanceof Map<?, ?> rule) || rule.get("ruleKey") == null) continue;
                String ruleKey = rule.get("ruleKey").toString().trim();
                if (ruleKey.isEmpty()) continue;
                if (!seen.add(ruleKey)) {
                    throw new BizException("DUPLICATE_KEY", "同一数据块内规则编码重复: " + blockLabel + " / " + ruleKey);
                }
            }
        }
    }

    private void ensureReferencedRuleKeysKept(Long verGid, Long tmplGid, List<Map<String, Object>> blocks) {
        List<Map<String, String>> existing = definitionRepository.listFetchPlanKeys(verGid);
        Set<String> requested = new HashSet<>();
        for (int i = 0; i < blocks.size(); i++) {
            Map<String, Object> b = blocks.get(i);
            String blockKey = b.get("blockKey") != null && !b.get("blockKey").toString().isBlank()
                    ? b.get("blockKey").toString().trim() : ("BLK_" + (i + 1));
            if (b.get("fetchPlans") instanceof List<?> plans) {
                for (Object o : plans) {
                    if (o instanceof Map<?, ?> pm && pm.get("planKey") != null && !pm.get("planKey").toString().isBlank()) {
                        requested.add(blockKey + "#" + pm.get("planKey").toString().trim());
                    }
                }
            }
        }
        for (Map<String, String> row : existing) {
            String blockKey = row.get("blockKey");
            String planKey = row.get("planKey");
            if (requested.contains(blockKey + "#" + planKey)) continue;
            List<String> referrers = definitionRepository.findFetchProfileReferrersForPlan(tmplGid, blockKey, planKey);
            if (!referrers.isEmpty()) {
                throw new BizException("FETCH_PLAN_REFERENCED",
                        "取数规则 [" + planKey + "]（块 " + blockKey + "）已被取数方案 " + summarizeRefs(referrers)
                                + " 引用，不能改名或删除；请先在取数方案中改选规则或移除该路由项");
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Set<Long> collectDirectExternalTemplateGids(List<Map<String, Object>> blocks) {
        Set<Long> out = new LinkedHashSet<>();
        for (Map<String, Object> b : blocks) {
            if (!(b.get("rules") instanceof List<?> rules)) continue;
            for (Object ro : rules) {
                if (!(ro instanceof Map<?, ?> r)) continue;
                if (!(r.get("expression") instanceof Map<?, ?> expr)) continue;
                if (!(expr.get("sources") instanceof List<?> srcs)) continue;
                for (Object so : srcs) {
                    if (so instanceof Map<?, ?> sm && "EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))
                            && sm.get("sourceTmplGid") != null && !sm.get("sourceTmplGid").toString().isBlank()) {
                        out.add(Long.parseLong(sm.get("sourceTmplGid").toString().trim()));
                    }
                }
            }
        }
        return out;
    }

    private Object copyDefinition(Object value) {
        if (value instanceof Map<?, ?> source) {
            Map<Object, Object> copy = new LinkedHashMap<>();
            source.forEach((key, item) -> copy.put(key, copyDefinition(item)));
            return copy;
        }
        if (value instanceof List<?> source) {
            List<Object> copy = new ArrayList<>(source.size());
            source.forEach(item -> copy.add(copyDefinition(item)));
            return copy;
        }
        if (value instanceof HeaderAssembler.AssembledHeader header) {
            return JsonCodec.storageMapper().convertValue(header, HeaderAssembler.AssembledHeader.class);
        }
        return value;
    }

    static String summarizeRefs(List<String> refs) {
        List<String> head = refs.size() <= 3 ? refs : refs.subList(0, 3);
        return "[" + String.join("、", head) + (refs.size() > 3 ? " 等 " + refs.size() + " 项" : "") + "]";
    }
}
