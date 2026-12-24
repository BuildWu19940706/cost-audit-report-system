package com.pipeline.report.module.template.application;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.module.template.domain.DefinitionCanonicalizer;
import com.pipeline.report.module.template.domain.FetchPlanValidator;
import com.pipeline.report.module.template.domain.TemplateCheckContext;
import com.pipeline.report.module.template.domain.TemplateCheckEngine;
import com.pipeline.report.module.template.domain.ValidationIssue;
import com.pipeline.report.module.template.infra.TemplateDefinitionRepository;
import com.pipeline.report.module.template.infra.TemplateRepository;
import com.pipeline.report.module.template.infra.TemplateVersionRepository;
import com.pipeline.report.common.BizException;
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
 *       {@link TemplateCheckEngine} 全量校验与已绑定取数方案路由校验；</li>
 *   <li><b>阶段 B（{@link TransactionTemplate} 短事务）</b>：{@code SELECT ... FOR UPDATE} 锁定版本行 →
 *       复核幂等请求与 {@code DRAFT_REV} 未漂移 → 复核外部依赖版本与已绑定取数方案路由 →
 *       计算基于 {@link DefinitionCanonicalizer} + {@link JsonCodec} 的 {@code BigDecimal} 确定性定义哈希 →
 *       CAS 更新为 {@code PUBLISHED} 并推进主档最新指针与写审计日志。</li>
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
        authPort.requireMenu("TEMPLATE_PUBLISH");
        String user = UserContext.require().getUsername();
        String reqId = (requestId != null && !requestId.isBlank()) ? requestId : ("PUB-" + UUID.randomUUID());

        // 阶段 A（事务外）：版本初查、幂等快路径与全量纯内存校验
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
        assertRoutedFetchPlansPresent(tmplVersionGid, tmplGid);

        // 记录阶段 A 时点引用的外部模板已发布版本号，供阶段 B 持锁后核查并发漂移
        Map<Long, Long> precheckExtVersions = new LinkedHashMap<>();
        precheckCtx.externalTemplates().forEach((extGid, snap) -> precheckExtVersions.put(extGid, snap.latestVersionGid()));

        // 阶段 B（短事务）：FOR UPDATE 锁版本行、重验 DRAFT_REV / 外部依赖 / 取数路由、CAS 发布
        Long publishedVerGid = transactionTemplate.execute(status -> {
            TemplateVersionRepository.VersionLockRow locked = versionRepository.lockVersionForUpdate(tmplVersionGid)
                    .orElseThrow(() -> new BizException("NOT_FOUND", "模板版本不存在: " + tmplVersionGid));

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

            // 锁后重验外部依赖模板版本是否发生并发漂移
            if (!precheckExtVersions.isEmpty()) {
                Map<Long, Long> currentExtVersions = templateRepository.findLatestVersionGids(precheckExtVersions.keySet());
                if (!precheckExtVersions.equals(currentExtVersions)) {
                    Map<String, Object> freshDetail = draftService.getVersionDetail(tmplVersionGid);
                    TemplateCheckContext freshCtx = draftService.buildCheckContext(freshDetail, false);
                    assertCheckPassed(checkEngine.check(freshCtx));
                }
            }

            // 锁后重验已绑定取数方案路由未发生漂移
            assertRoutedFetchPlansPresent(tmplVersionGid, tmplGid);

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
        List<com.pipeline.report.common.ValidationIssue> blocking = issues.stream()
                .filter(ValidationIssue::isBlocking)
                .map(TemplateDraftService::toCommonIssue)
                .toList();
        if (!blocking.isEmpty()) {
            throw new com.pipeline.report.common.BizException(
                    "VALIDATION_ERROR", "模板发布检查未通过，请解决阻断项后再发布", blocking);
        }
    }

    private void assertRoutedFetchPlansPresent(Long verGid, Long tmplGid) {
        List<TemplateCheckContext.RoutedFetchPlanRef> refs = definitionRepository.findRoutedFetchPlansByTemplate(tmplGid);
        if (refs.isEmpty()) return;

        // 构造目标版本当前存在的块与取数规则集合，复用纯领域 FetchPlanValidator
        List<Map<String, String>> planRows = definitionRepository.listFetchPlanKeys(verGid);
        Map<String, Set<String>> planKeysByBlock = new LinkedHashMap<>();
        for (TemplateCheckContext.RoutedFetchPlanRef ref : refs) {
            if (ref.blockKey() != null && definitionRepository.existsBlock(verGid, ref.blockKey())) {
                planKeysByBlock.computeIfAbsent(ref.blockKey(), k -> new LinkedHashSet<>());
            }
        }
        for (Map<String, String> row : planRows) {
            planKeysByBlock.computeIfAbsent(row.get("blockKey"), k -> new LinkedHashSet<>()).add(row.get("planKey"));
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
