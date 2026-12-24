package com.pipeline.report.module.template.application;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.module.template.domain.DefinitionCanonicalizer;
import com.pipeline.report.module.template.domain.FetchPlanValidator;
import com.pipeline.report.module.template.domain.TemplateCheckContext;
import com.pipeline.report.module.template.domain.TemplateCheckEngine;
import com.pipeline.report.module.template.domain.ValidationIssue;
import com.pipeline.report.module.template.infra.TemplateDefinitionRepository;
import com.pipeline.report.module.template.infra.TemplateRepository;
import com.pipeline.report.module.template.infra.TemplateVersionRepository;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * 模板两段式防竞态发布应用服务（M18 / F02 / AT02 / AT24）：
 * <ol>
 *   <li><b>阶段 A（事务外）</b>：菜单鉴权 → 同 {@code requestId} 幂等快路径 → 预加载上下文并运行纯内存
 *       {@link TemplateCheckEngine} 全量校验，同时采集全部外部依赖（含传递依赖）版本集合与已绑定取数方案完整路由签名快照；</li>
 *   <li><b>阶段 B（{@link TransactionTemplate} 短事务）</b>：将 {@code 本版本 TMPL_VERSION_GID ∪ 外部依赖 TMPL_VERSION_GID}
 *       去重并按升序一次性 {@code SELECT ... FOR UPDATE} 加行锁（防互引成环与死锁）→ 锁后重验幂等、{@code DRAFT_REV}、
 *       外部依赖版本/传递边与取数方案路由签名均未发生并发漂移 → 计算基于 {@link DefinitionCanonicalizer} + {@link JsonCodec}
 *       的 {@code BigDecimal} 确定性定义哈希 → CAS 更新为 {@code PUBLISHED} 并推进主档指针与写审计日志。</li>
 * </ol>
 */
// @feature template-publish @rule M18
@Service
@RequiredArgsConstructor
public class TemplatePublishService {

    private final TemplateRepository templateRepository;
    private final TemplateVersionRepository versionRepository;
    private final TemplateDefinitionRepository definitionRepository;
    private final TemplateDraftService draftService;
    private final MenuAuthPort authPort;
    private final AuditLogService auditLogService;
    private final TransactionTemplate transactionTemplate;

    private final TemplateCheckEngine checkEngine = new TemplateCheckEngine();
    private final FetchPlanValidator fetchPlanValidator = new FetchPlanValidator();

    /**
     * 幂等发布完整模板版本。
     */
    // @feature template-publish @rule AT02
    public Map<String, Object> publishDraft(Long tmplVersionGid, Integer expectedDraftRev, String requestId) {
        return publishDraftWithHook(tmplVersionGid, expectedDraftRev, requestId, null);
    }

    /**
     * 两段式发布核心实现；{@code afterPrecheckHook} 仅用于接缝测试在阶段 A 校验通过后、阶段 B 持锁前注入并发交错。
     */
    public Map<String, Object> publishDraftWithHook(Long tmplVersionGid, Integer expectedDraftRev,
                                                    String requestId, Runnable afterPrecheckHook) {
        authPort.requireMenu("TEMPLATE_PUBLISH");
        String user = UserContext.require().getUsername();
        String reqId = (requestId != null && !requestId.isBlank()) ? requestId : ("PUB-" + UUID.randomUUID());

        // 阶段 A（事务外）：版本初查、幂等快路径、全量纯内存校验与依赖/路由快照采集
        TemplateVersionRepository.VersionLockRow initialVer = versionRepository.findVersionStateRow(tmplVersionGid)
                .orElseThrow(() -> new BizException("NOT_FOUND", "模板版本不存在: " + tmplVersionGid));
        long tmplGid = initialVer.tmplGid();
        String reqHash = JsonCodec.sha256(Map.of(
                "tmplVersionGid", tmplVersionGid,
                "expectedDraftRev", expectedDraftRev == null ? -1 : expectedDraftRev));

        Optional<TemplateVersionRepository.PublishedRequestRecord> preIdempotent =
                versionRepository.findPublishedByRequestId(tmplGid, reqId);
        if (preIdempotent.isPresent()) {
            return verifyAndReplayIdempotent(preIdempotent.get(), reqHash);
        }

        if (!"DRAFT".equals(initialVer.versionState())) {
            throw new BizException("FORBIDDEN", "当前版本不是草稿，无法重复发布");
        }
        int precheckRev = initialVer.draftRev();
        if (expectedDraftRev != null && expectedDraftRev != precheckRev) {
            throw new BizException("REV_CONFLICT", "草稿修订已过期，请刷新后重新检查并发布", null, true);
        }

        Map<String, Object> precheckDetail = draftService.getVersionDetail(tmplVersionGid);
        TemplateCheckContext precheckCtx = draftService.buildCheckContext(precheckDetail, false);
        assertCheckPassed(checkEngine.check(precheckCtx));
        String precheckRouteSignature = verifyAndSnapshotRoutedFetchPlans(tmplVersionGid, tmplGid);

        // 收集本版本涉及的全部外部依赖（含传递依赖）的模板→最新已发布版本映射与传递边
        Map<Long, Long> precheckExtVersions = new LinkedHashMap<>();
        precheckCtx.externalTemplates().forEach((extGid, snap) -> precheckExtVersions.put(extGid, snap.latestVersionGid()));
        Map<Long, Set<Long>> precheckExtEdges = precheckCtx.externalTemplateEdges();

        // 构造待加行锁的模板主表 GID（本模板 ∪ 外部依赖模板）与版本 GID 集合，后续严格按升序一次性 FOR UPDATE
        Set<Long> tmplGidsToLock = new TreeSet<>();
        tmplGidsToLock.add(tmplGid);
        tmplGidsToLock.addAll(precheckExtVersions.keySet());

        Set<Long> versionGidsToLock = new LinkedHashSet<>();
        versionGidsToLock.add(tmplVersionGid);
        for (Long extVerGid : precheckExtVersions.values()) {
            if (extVerGid != null) {
                versionGidsToLock.add(extVerGid);
            }
        }

        if (afterPrecheckHook != null) {
            afterPrecheckHook.run();
        }

        // 阶段 B（短事务）：先按升序锁相关模板主表、再按升序锁版本行 → 锁后二次复验 → 计算 BigDecimal 哈希并 CAS 发布
        Long publishedVerGid = transactionTemplate.execute(status -> {
            Map<Long, Long> lockedLatestByTmpl = templateRepository.lockTemplatesForUpdateInOrder(tmplGidsToLock);
            Map<Long, TemplateVersionRepository.VersionLockRow> lockedRows =
                    versionRepository.lockVersionsForUpdateInOrder(versionGidsToLock);
            TemplateVersionRepository.VersionLockRow locked = lockedRows.get(tmplVersionGid);
            if (locked == null) {
                throw new BizException("NOT_FOUND", "模板版本不存在: " + tmplVersionGid);
            }

            // 锁后重查同 requestId 幂等记录（处理多线程并发携带同一 requestId 发布）
            Optional<TemplateVersionRepository.PublishedRequestRecord> lockedIdemp =
                    versionRepository.findPublishedByRequestId(tmplGid, reqId);
            if (lockedIdemp.isPresent()) {
                return verifyIdempotentGid(lockedIdemp.get(), reqHash);
            }

            if (!"DRAFT".equals(locked.versionState())) {
                throw new BizException("REV_CONFLICT", "模板草稿已被并发修改或已发布，请刷新重试", null, true);
            }
            if (locked.draftRev() != precheckRev) {
                throw new BizException("REV_CONFLICT", "模板草稿在发布校验期间被并发修改，请刷新后重试", null, true);
            }

            // 锁后重验外部依赖版本（含传递依赖）处于合法已发布态且未发生并发漂移或互引成环
            if (!precheckExtVersions.isEmpty()) {
                for (Map.Entry<Long, Long> entry : precheckExtVersions.entrySet()) {
                    Long extTmplGid = entry.getKey();
                    Long extVerGid = entry.getValue();
                    if (!Objects.equals(lockedLatestByTmpl.get(extTmplGid), extVerGid)) {
                        throw new BizException("REV_CONFLICT", "外部依赖模板已发布新版本，请刷新后重新校验并发布", null, true);
                    }
                    if (extVerGid == null) continue;
                    TemplateVersionRepository.VersionLockRow extLocked = lockedRows.get(extVerGid);
                    if (extLocked == null || !"PUBLISHED".equals(extLocked.versionState())) {
                        throw new BizException("REV_CONFLICT", "外部依赖模板版本状态已变更，请刷新后重新校验并发布", null, true);
                    }
                }
                for (Map.Entry<Long, Set<Long>> edgeEntry : precheckExtEdges.entrySet()) {
                    Set<Long> currentTargets = definitionRepository.findPublishedExternalTargets(edgeEntry.getKey());
                    if (!Objects.equals(edgeEntry.getValue(), currentTargets)) {
                        throw new BizException("REV_CONFLICT", "外部依赖模板的传递引用关系发生并发变更，请刷新后重试", null, true);
                    }
                }
            }

            // 锁后重验已绑定取数方案路由存在性及其完整路由签名快照未发生并发漂移
            String lockedRouteSignature = verifyAndSnapshotRoutedFetchPlans(tmplVersionGid, tmplGid);
            if (!Objects.equals(precheckRouteSignature, lockedRouteSignature)) {
                throw new BizException("REV_CONFLICT", "已绑定取数方案路由或接口资源状态在发布期间发生变更，请刷新后重新校验并发布", null, true);
            }

            Map<String, Object> snapshot = draftService.getVersionDetail(tmplVersionGid);
            String defHash = computeDefinitionHash(snapshot);
            Timestamp now = Timestamp.from(Instant.now());

            int pubUpdated = versionRepository.casPublish(
                    tmplVersionGid, defHash, reqId, reqHash, precheckRev, now, user);
            if (pubUpdated == 0) {
                Optional<TemplateVersionRepository.PublishedRequestRecord> concurrent =
                        versionRepository.findPublishedByRequestId(tmplGid, reqId);
                if (concurrent.isPresent()) {
                    return verifyIdempotentGid(concurrent.get(), reqHash);
                }
                throw new BizException("REV_CONFLICT", "模板草稿已被并发修改或已发布，请刷新重试", null, true);
            }

            templateRepository.updateLatestVersion(tmplGid, tmplVersionGid, now, user);
            auditLogService.record(null, null, null, "TEMPLATE_PUBLISH", String.valueOf(tmplVersionGid),
                    null, null, null, Map.of("tmplGid", tmplGid, "definitionHash", defHash), "发布模板不可变版本");
            return tmplVersionGid;
        });

        return draftService.getVersionDetail(publishedVerGid);
    }

    /**
     * 基于 {@link DefinitionCanonicalizer}（{@code BigDecimal#stripTrailingZeros}，零浮点）与
     * {@link JsonCodec#sha256(Object)} 计算确定性定义快照哈希。
     */
    // @feature template-publish @rule M18
    public String computeDefinitionHash(Map<String, Object> snapshot) {
        return JsonCodec.sha256(DefinitionCanonicalizer.canonicalize(snapshot));
    }

    private void assertCheckPassed(List<ValidationIssue> issues) {
        List<com.pipeline.report.shared.api.ValidationIssue> blocking = issues.stream()
                .filter(ValidationIssue::isBlocking)
                .map(TemplateDraftService::toApiIssue)
                .toList();
        if (!blocking.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "模板发布检查未通过，请解决阻断项后再发布", blocking);
        }
    }

    /**
     * 校验已绑定取数方案路由的目标数据块/规则均存在，并产出包含路由项、目标取数规则策略、映射与接口资源启用态的确定性签名快照。
     */
    private String verifyAndSnapshotRoutedFetchPlans(Long verGid, Long tmplGid) {
        List<TemplateCheckContext.RoutedFetchPlanRef> refs = definitionRepository.findRoutedFetchPlansByTemplate(tmplGid);
        List<TemplateDefinitionRepository.FetchPlanRouteDetail> routeDetails =
                definitionRepository.listFetchPlanRouteDetails(verGid);

        if (!refs.isEmpty()) {
            Map<String, Set<String>> planKeysByBlock = new LinkedHashMap<>();
            for (TemplateCheckContext.RoutedFetchPlanRef ref : refs) {
                if (ref.blockKey() != null && definitionRepository.existsBlock(verGid, ref.blockKey())) {
                    planKeysByBlock.computeIfAbsent(ref.blockKey(), k -> new LinkedHashSet<>());
                }
            }
            for (TemplateDefinitionRepository.FetchPlanRouteDetail d : routeDetails) {
                planKeysByBlock.computeIfAbsent(d.blockKey(), k -> new LinkedHashSet<>()).add(d.planKey());
            }

            List<ValidationIssue> missingIssues = fetchPlanValidator.validateRoutedPlans(planKeysByBlock, refs);
            if (!missingIssues.isEmpty()) {
                List<String> missingMsgs = missingIssues.stream().map(ValidationIssue::message).toList();
                throw new BizException("FETCH_PLAN_MISSING",
                        "模板发布被阻断：取数方案路由引用的规则在待发布版本中不存在 "
                                + TemplateDraftService.summarizeRefs(missingMsgs)
                                + "；请保留同名规则，或先在取数方案中调整路由后再发布");
            }
        }

        Map<String, Object> sigPayload = new LinkedHashMap<>();
        sigPayload.put("routedRefs", refs.stream().map(r -> Map.of(
                "profileGid", r.profileGid() != null ? r.profileGid() : -1L,
                "blockKey", r.blockKey() != null ? r.blockKey() : "",
                "planKey", r.planKey() != null ? r.planKey() : ""
        )).toList());
        sigPayload.put("planDetails", routeDetails.stream().map(d -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("blockKey", d.blockKey());
            m.put("planKey", d.planKey());
            m.put("resourceGid", d.resourceGid());
            m.put("resourceCode", d.resourceCode());
            m.put("resourceEnabled", d.resourceEnabled());
            m.put("writeStrategy", d.writeStrategy());
            m.put("emptyPolicy", d.emptyPolicy());
            m.put("mappingsJson", d.mappingsJson());
            return m;
        }).toList());
        return JsonCodec.sha256(DefinitionCanonicalizer.canonicalize(sigPayload));
    }

    private Map<String, Object> verifyAndReplayIdempotent(
            TemplateVersionRepository.PublishedRequestRecord rec, String reqHash) {
        return draftService.getVersionDetail(verifyIdempotentGid(rec, reqHash));
    }

    private Long verifyIdempotentGid(TemplateVersionRepository.PublishedRequestRecord rec, String reqHash) {
        if (!Objects.equals(reqHash, rec.publishRequestHash())) {
            throw new BizException("DUPLICATE_KEY", "相同的发布请求ID携带了不同参数，已拒绝");
        }
        return rec.tmplVersionGid();
    }
}
