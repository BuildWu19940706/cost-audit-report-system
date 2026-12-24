package com.pipeline.report.module.approval.application;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.BizException;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.kernel.guard.ApprovalInstancePort;
import com.pipeline.report.kernel.guard.ApprovalInstancePort.*;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.InstanceBusinessDataPort;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.module.approval.domain.ApprovalStateMachine;
import com.pipeline.report.module.approval.domain.QualificationEvaluator;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.approval.facade.ApprovalQualification;
import com.pipeline.report.module.approval.facade.QualificationSnapshot;
import com.pipeline.report.module.approval.infra.ApprovalActionRepository;
import com.pipeline.report.module.approval.infra.ApprovalRoundRepository;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * 整表审批应用用例与对外 Facade 实现：
 * 提报、审核/复核、撤回、历史查询、批量办理、取数资格评估与轮次初始化/重置。
 */
// @feature approval @rule A01
@Slf4j
@Service
@RequiredArgsConstructor
public class ApprovalUseCase implements ApprovalFacade {

    private final ApprovalRoundRepository roundRepository;
    private final ApprovalActionRepository actionRepository;
    private final SnowflakeIdGenerator idGenerator;
    private final WriteGuardService writeGuard;
    private final MenuAuthAdapter authAdapter;
    private final ApprovalInstancePort instances;
    // 工作台查询在 T14 迁出前仍依赖审批资格，延迟获取填报实现避免构造期循环依赖。
    private final ObjectProvider<InstanceBusinessDataPort> fillDataFacade;
    private final AuditLogService auditLogService;
    private final PeriodResolver periodResolver;
    private final PlatformTransactionManager transactionManager;

    @Override
    public ApprovalQualification evaluateQualification(long relUnitGid) {
        InstanceSnapshot ctx = writeGuard.loadFreshSnapshot(relUnitGid);
        QualificationSnapshot snapshot = new QualificationSnapshot(
                relUnitGid, ctx.currentRoundGid(), ctx.roundState(), ctx.processNode(),
                ctx.tmplVersionGid(), ctx.bindingRev(), ctx.dataRev(), ctx.businessState(), ctx.blockState());
        return evaluateQualifications(List.of(snapshot)).get(relUnitGid);
    }

    // @feature approval @rule AT14
    @Override
    public Map<Long, ApprovalQualification> evaluateQualifications(Collection<QualificationSnapshot> snapshots) {
        if (snapshots == null || snapshots.isEmpty()) {
            return Map.of();
        }
        Map<Long, ApprovalActionRepository.PassActionRecord> passes = actionRepository.findLatestQualifyingPassByRounds(
                snapshots.stream().map(QualificationSnapshot::roundGid).toList());
        Map<Long, ApprovalQualification> results = new HashMap<>();
        for (QualificationSnapshot ctx : snapshots) {
            ApprovalActionRepository.PassActionRecord pass = passes.get(ctx.roundGid());
            QualificationEvaluator.PassActionSnapshot passSnap = toPassSnapshot(pass);
            QualificationEvaluator.QualificationDecision decision = QualificationEvaluator.evaluate(
                    new QualificationEvaluator.QualificationInput(
                            ctx.roundGid(), ctx.roundState(), ctx.processNode(),
                            ctx.tmplVersionGid(), ctx.bindingRev(), ctx.dataRev(),
                            ctx.businessState(), ctx.blockState()),
                    passSnap);
            results.put(ctx.relUnitGid(), new ApprovalQualification(
                    decision.qualified(), decision.reason(), decision.passActionGid(), decision.qualifiedNode()));
        }
        return results;
    }

    @Override
    @Transactional
    public long initializeRound(long relUnitGid, String actor) {
        long roundGid = idGenerator.nextId();
        Timestamp now = Timestamp.from(Instant.now());
        roundRepository.insertRound(roundGid, relUnitGid, 1, null,
                ApprovalStateMachine.NODE_DRAFT, ApprovalStateMachine.ROUND_OPEN, "{}", now, actor);
        return roundGid;
    }

    @Override
    @Transactional
    public long resetRound(long relUnitGid, String actor) {
        Timestamp now = Timestamp.from(Instant.now());
        var current = instances.lockReadable(List.of(relUnitGid), false, "TASK_SETTING").get(relUnitGid);
        if (!"PREPARING".equals(current.bindingState()) || current.queryOnly() || current.effectiveFrozen()) {
            throw new BizException("BINDING_CHANGED", "实例不满足换版重置条件");
        }
        // 已完成轮次也必须归档，避免换版后沿用旧审批资格。
        if (current.currentRoundGid() != null && roundRepository.invalidateRound(current.currentRoundGid(),
                current.roundRev(), current.processNode(), now, actor) != 1) {
            throw new BizException("REV_CONFLICT", "审批轮次已变化，请重新预检");
        }
        int nextNo = roundRepository.nextRoundNo(relUnitGid);
        long newRoundGid = idGenerator.nextId();
        roundRepository.insertRound(newRoundGid, relUnitGid, nextNo, null,
                ApprovalStateMachine.NODE_DRAFT, ApprovalStateMachine.ROUND_OPEN, "{}", now, actor);
        return newRoundGid;
    }

    /**
     * 整表提报（A01~A08 / AT12 / AT15 / AT65）：
     * 持锁短事务内复验节点/冻结/修订，调用 {@link InstanceBusinessDataPort#hasAnyBusinessData} 核验业务数据，
     * 通过 {@link ApprovalInstancePort#updateApprovalPointer} 更新实例摘要。
     */
    // @feature approval @rule AT65
    public Map<String, Object> submit(Long relUnitGid, String reportBasis, Integer expectedDataRev, String requestId) {
        return new TransactionTemplate(transactionManager).execute(status ->
                doSubmit(relUnitGid, reportBasis, expectedDataRev, requestId));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> doSubmit(Long relUnitGid, String reportBasis, Integer expectedDataRev, String requestId) {
        instances.lockReadable(List.of(relUnitGid), false, "REPORT_FILL");
        String reqId = (requestId != null && !requestId.isBlank()) ? requestId : ("SUB-" + UUID.randomUUID());
        Map<String, Object> reqBody = Map.of(
                "op", "SUBMIT",
                "relUnitGid", relUnitGid,
                "reportBasis", reportBasis != null ? reportBasis.toUpperCase() : ApprovalStateMachine.BASIS_MANAGEMENT
        );
        String reqHash = JsonCodec.sha256(reqBody);

        // 幂等检查必须在节点可写校验之前：防止首次提报成功后因网络超时重放被误判 NODE_READONLY
        Optional<ApprovalActionRepository.IdempotentActionRecord> existed = actionRepository.findByRequestId(relUnitGid, reqId);
        if (existed.isPresent()) {
            if (!reqHash.equals(existed.get().requestHash())) {
                throw new BizException("IDEMPOTENT_CONFLICT", "幂等请求ID [" + reqId + "] 已使用且参数不一致，拒绝重放");
            }
            return Map.of("relUnitGid", relUnitGid, "processNode", existed.get().toNode(), "idempotent", true);
        }

        // 提报不触发 AT80 上级代填拦截，但必须经持锁后全量可写复核（节点/冻结/绑定/修订）
        InstanceSnapshot ctx = writeGuard.requireWritable(relUnitGid, "REPORT_FILL", ChangeOrigin.FORMULA_CALC, expectedDataRev, null);

        // 1. 跨单位汇总不完整草稿禁止提报（AT12 / H05）
        for (Map.Entry<String, Object> e : ctx.blockState().entrySet()) {
            if (e.getValue() instanceof Map<?, ?> m && "INCOMPLETE".equals(((Map<String, Object>) m).get("completeness"))) {
                throw new BizException("SOURCE_INCOMPLETE", "数据块 [" + e.getKey() + "] 为不完整汇总草稿，补齐并重新汇总后方可提报");
            }
        }

        // 2. AT65：持锁复核业务数据存在性，禁止空表且未声明无相关业务时提报
        boolean hasData = fillDataFacade.getObject().hasAnyBusinessData(relUnitGid);
        if (!"NO_BUSINESS".equals(ctx.businessState()) && !hasData) {
            throw new BizException("VALIDATION_ERROR", "当前资料尚未填报任何业务数据；若本期无相关业务，请先显式声明“无相关业务”后再提报");
        }

        // 3. 提报校验开关检查（A08 / AT15）：遍历模板全部非查询块 × 合法期间
        if (ctx.requireValidation() && !"NO_BUSINESS".equals(ctx.businessState())) {
            List<String> requiredBlocks = roundRepository.findRequiredNonQueryBlockKeys(ctx.tmplVersionGid());
            var mp = periodResolver.resolve(relUnitGid);
            String defaultPeriod = periodResolver.defaultPeriod(mp);
            Map<String, Object> blockState = ctx.blockState();
            for (String bk : requiredBlocks) {
                for (String period : periodResolver.allowedPeriods(mp)) {
                    Map<String, Object> m = PeriodResolver.readBlockState(blockState, bk, period, defaultPeriod);
                    if (m.isEmpty()) {
                        throw new BizException("VALIDATION_ERROR",
                                "本报表已开启提报前强校验，请先对期间 [" + period + "] 数据块 [" + bk + "] 执行整表校验并全部通过后再提报");
                    }
                    String vs = String.valueOf(m.getOrDefault("validationStatus", "UNKNOWN"));
                    Object vRev = m.get("validatedDataRev");
                    if (!"PASSED".equals(vs) || vRev == null || Integer.parseInt(vRev.toString()) != ctx.dataRev()) {
                        throw new BizException("VALIDATION_ERROR",
                                "本报表已开启提报前强校验，请先对期间 [" + period + "] 数据块 [" + bk + "] 执行整表校验并全部通过后再提报");
                    }
                }
            }
        }

        // 4. 状态机解析口径与目标审批节点
        String fromNode = ctx.processNode();
        ApprovalStateMachine.SubmitTransition transition =
                ApprovalStateMachine.resolveSubmitTransition(fromNode, reportBasis, ctx.reportBasis());

        CurrentUser user = UserContext.require();
        Timestamp now = Timestamp.from(Instant.now());
        String snapJson = JsonCodec.toJson(buildAuditSnapshot(ctx));

        int roundUpdated = roundRepository.updateOnSubmit(
                ctx.currentRoundGid(), ctx.roundRev(), fromNode,
                transition.effectiveBasis(), transition.toNode(), snapJson, now, user.getUsername());
        if (roundUpdated == 0) {
            throw new BizException("REV_CONFLICT", "审批状态已被并发更新，请刷新后重试", null, true);
        }

        actionRepository.appendAction(
                idGenerator.nextId(), ctx.currentRoundGid(), relUnitGid, reqId, reqHash,
                "SUBMIT", fromNode, transition.toNode(), user.getUsername(), now,
                "整表提报(" + transition.effectiveBasis() + ")", snapJson);

        instances.updateApprovalPointer(relUnitGid, ctx.currentRoundGid(), new Submitted());

        auditLogService.record(ctx.taskGid(), relUnitGid, null, "APPROVAL_SUBMIT", String.valueOf(relUnitGid),
                null, null, Map.of("node", fromNode),
                Map.of("node", transition.toNode(), "basis", transition.effectiveBasis()), "整表提报");
        return Map.of(
                "relUnitGid", relUnitGid,
                "fromNode", fromNode,
                "processNode", transition.toNode(),
                "reportBasis", transition.effectiveBasis()
        );
    }

    /**
     * 整表审核/复核（PASS / RETURN，含三岗互斥与 F01 退回持久失效屏障）。
     */
    // @feature approval @rule A05
    public Map<String, Object> review(Long relUnitGid, String actionType, String reason, String expectedNode, String requestId) {
        return new TransactionTemplate(transactionManager).execute(status ->
                doReview(relUnitGid, actionType, reason, expectedNode, requestId));
    }

    private Map<String, Object> doReview(Long relUnitGid, String actionType, String reason, String expectedNode, String requestId) {
        InstanceSnapshot ctx = instances.lockReadable(List.of(relUnitGid), false, "APPROVAL_CENTER").get(relUnitGid);
        if (ctx.queryOnly()) {
            throw new BizException("FORBIDDEN", "查询类资料不参与审核流转，禁止执行审核操作");
        }
        CurrentUser user = UserContext.require();

        writeGuard.requireTaskAndBindingActive(ctx);
        if (ctx.effectiveFrozen()) {
            throw new BizException("FROZEN", "当前资料已冻结，禁止审批流转");
        }
        String reqId = (requestId != null && !requestId.isBlank()) ? requestId : ("REV-" + UUID.randomUUID());
        Map<String, Object> reqBody = Map.of(
                "op", "REVIEW",
                "relUnitGid", relUnitGid,
                "actionType", actionType != null ? actionType.toUpperCase() : "",
                "reason", reason != null ? reason : ""
        );
        String reqHash = JsonCodec.sha256(reqBody);
        Optional<ApprovalActionRepository.IdempotentActionRecord> existed = actionRepository.findByRequestId(relUnitGid, reqId);
        if (existed.isPresent()) {
            if (!reqHash.equals(existed.get().requestHash())) {
                throw new BizException("IDEMPOTENT_CONFLICT", "幂等请求ID [" + reqId + "] 已使用且参数不一致，拒绝重放");
            }
            return Map.of("relUnitGid", relUnitGid, "processNode", existed.get().toNode(), "idempotent", true);
        }

        String fromNode = ctx.processNode();
        ApprovalStateMachine.ReviewTransition transition =
                ApprovalStateMachine.resolveReviewTransition(fromNode, actionType, reason, expectedNode);

        // 三岗互斥校验：复核节点比对本轮全部提报人与初审通过人
        Set<String> roundParticipants = actionRepository.findSubmitAndAuditActors(ctx.currentRoundGid());
        authAdapter.checkReviewerExclusion(fromNode, roundParticipants);

        Timestamp now = Timestamp.from(Instant.now());
        String snapJson = JsonCodec.toJson(buildAuditSnapshot(ctx));

        if (!transition.invalidatesRound()) {
            int roundUpdated = roundRepository.updateOnPass(
                    ctx.currentRoundGid(), ctx.roundRev(), fromNode,
                    transition.toNode(), transition.nextRoundState(), snapJson,
                    ApprovalStateMachine.ROUND_CLOSED.equals(transition.nextRoundState()) ? now : null,
                    now, user.getUsername());
            if (roundUpdated == 0) {
                throw new BizException("REV_CONFLICT", "审批状态已被他人并发办理，请刷新后重试", null, true);
            }

            actionRepository.appendAction(
                    idGenerator.nextId(), ctx.currentRoundGid(), relUnitGid, reqId, reqHash,
                    "PASS", fromNode, transition.toNode(), user.getUsername(), now,
                    transition.normalizedReason(), snapJson);

            instances.updateApprovalPointer(relUnitGid, ctx.currentRoundGid(), new Passed(transition.auditedSummary()));

            auditLogService.record(ctx.taskGid(), relUnitGid, null, "APPROVAL_PASS", String.valueOf(relUnitGid),
                    null, null, Map.of("node", fromNode), Map.of("node", transition.toNode()),
                    reason != null ? reason : "整表审核通过");
            return Map.of(
                    "relUnitGid", relUnitGid,
                    "fromNode", fromNode,
                    "processNode", transition.toNode(),
                    "qualification", evaluateQualification(relUnitGid)
            );
        } else {
            // F01 退回持久失效屏障：CAS 失效旧轮次，并在同事务新建下一序号无 PASS 的 OPEN 轮次
            int roundUpdated = roundRepository.invalidateRound(
                    ctx.currentRoundGid(), ctx.roundRev(), fromNode, now, user.getUsername());
            if (roundUpdated == 0) {
                throw new BizException("REV_CONFLICT", "审批状态已被他人并发办理，请刷新后重试", null, true);
            }

            actionRepository.appendAction(
                    idGenerator.nextId(), ctx.currentRoundGid(), relUnitGid, reqId, reqHash,
                    "RETURN", fromNode, transition.toNode(), user.getUsername(), now,
                    transition.normalizedReason(), snapJson);

            int nextNo = roundRepository.nextRoundNo(relUnitGid);
            long newRoundGid = idGenerator.nextId();
            roundRepository.insertRound(
                    newRoundGid, relUnitGid, nextNo, ctx.reportBasis(), transition.toNode(),
                    ApprovalStateMachine.ROUND_OPEN, "{}", now, user.getUsername());

            instances.updateApprovalPointer(relUnitGid, ctx.currentRoundGid(),
                    new Returned(newRoundGid, transition.normalizedReason()));

            auditLogService.record(ctx.taskGid(), relUnitGid, null, "APPROVAL_RETURN", String.valueOf(relUnitGid),
                    null, null, Map.of("node", fromNode),
                    Map.of("node", transition.toNode(), "reason", transition.normalizedReason()), "整表退回并失效旧轮次");
            return Map.of(
                    "relUnitGid", relUnitGid,
                    "fromNode", fromNode,
                    "processNode", transition.toNode(),
                    "qualification", evaluateQualification(relUnitGid)
            );
        }
    }

    /**
     * 撤回（A13 / Q12：下一节点尚未办理时允许撤回，未改数保留已有有效凭据）。
     */
    // @feature approval @rule A13
    public Map<String, Object> withdraw(Long relUnitGid, String requestId) {
        return new TransactionTemplate(transactionManager).execute(status ->
                doWithdraw(relUnitGid, requestId));
    }

    private Map<String, Object> doWithdraw(Long relUnitGid, String requestId) {
        InstanceSnapshot ctx = instances.lockReadable(List.of(relUnitGid), false, "WITHDRAW").get(relUnitGid);
        if (ctx.queryOnly()) {
            throw new BizException("FORBIDDEN", "查询类资料不参与提报审批，禁止执行撤回操作");
        }
        CurrentUser user = UserContext.require();
        writeGuard.requireTaskAndBindingActive(ctx);
        if (ctx.effectiveFrozen()) {
            throw new BizException("FROZEN", "当前资料已冻结，禁止撤回");
        }

        String reqId = (requestId != null && !requestId.isBlank()) ? requestId : ("WDR-" + UUID.randomUUID());
        String reqHash = JsonCodec.sha256(Map.of("op", "WITHDRAW", "relUnitGid", relUnitGid));
        Optional<ApprovalActionRepository.IdempotentActionRecord> existed = actionRepository.findByRequestId(relUnitGid, reqId);
        if (existed.isPresent()) {
            if (!reqHash.equals(existed.get().requestHash())) {
                throw new BizException("IDEMPOTENT_CONFLICT", "幂等请求ID [" + reqId + "] 已使用且参数不一致，拒绝重放");
            }
            return Map.of("relUnitGid", relUnitGid, "processNode", existed.get().toNode(), "idempotent", true);
        }

        String fromNode = ctx.processNode();
        Integer roundNo = ApprovalStateMachine.WITHDRAWABLE_NODES.contains(fromNode)
                ? roundRepository.findRoundNo(ctx.currentRoundGid()) : null;
        boolean hasLegalFillHistory = ApprovalStateMachine.NODE_LEGAL_AUDIT.equals(fromNode)
                && actionRepository.countLegalFillHistory(ctx.currentRoundGid()) > 0;
        boolean qualified = ApprovalStateMachine.NODE_LEGAL_AUDIT.equals(fromNode)
                && evaluateQualification(relUnitGid).qualified();

        ApprovalStateMachine.WithdrawTransition transition = ApprovalStateMachine.resolveWithdrawTransition(
                fromNode, roundNo, ctx.reportBasis(), qualified, hasLegalFillHistory);

        Timestamp now = Timestamp.from(Instant.now());
        String snapJson = JsonCodec.toJson(buildAuditSnapshot(ctx));

        int roundUpdated = roundRepository.updateOnWithdraw(
                ctx.currentRoundGid(), ctx.roundRev(), fromNode,
                transition.toNode(), transition.nextReportBasis(), now, user.getUsername());
        if (roundUpdated == 0) {
            throw new BizException("REV_CONFLICT", "审批节点已被并发办理，无法撤回，请刷新后查看", null, true);
        }

        actionRepository.appendAction(
                idGenerator.nextId(), ctx.currentRoundGid(), relUnitGid, reqId, reqHash,
                "WITHDRAW", fromNode, transition.toNode(), user.getUsername(), now,
                "用户撤回提报", snapJson);

        instances.updateApprovalPointer(relUnitGid, ctx.currentRoundGid(), new Withdrawn());

        auditLogService.record(ctx.taskGid(), relUnitGid, null, "APPROVAL_WITHDRAW", String.valueOf(relUnitGid),
                null, null, Map.of("node", fromNode), Map.of("node", transition.toNode()), "撤回提报");
        return Map.of(
                "relUnitGid", relUnitGid,
                "fromNode", fromNode,
                "processNode", transition.toNode(),
                "qualification", evaluateQualification(relUnitGid)
        );
    }

    // @feature approval @rule A01
    public List<Map<String, Object>> listApprovalHistory(Long relUnitGid) {
        writeGuard.requireReadable(relUnitGid);
        return actionRepository.listHistoryByRelUnitGid(relUnitGid);
    }

    /** 批量整表提报（A13 / Q15：按资料去重，逐实例独立原子提交，返回成功/失败明细）。 */
    // @feature approval @rule A13
    public Map<String, Object> batchSubmit(Collection<Long> relUnitGids, String reportBasis) {
        Set<Long> uniqueIds = new LinkedHashSet<>(relUnitGids != null ? relUnitGids : List.of());
        String basis = reportBasis != null ? reportBasis : ApprovalStateMachine.BASIS_MANAGEMENT;
        List<Map<String, Object>> results = new ArrayList<>();
        int ok = 0;
        for (Long id : uniqueIds) {
            try {
                submit(id, basis, null, null);
                results.add(Map.of("relUnitGid", id, "success", true, "message", "整张资料提报成功"));
                ok++;
            } catch (BizException be) {
                results.add(Map.of("relUnitGid", id, "success", false, "message", be.getMessage()));
            } catch (Exception ex) {
                log.error("Batch submit failed for relUnitGid={}", id, ex);
                results.add(Map.of("relUnitGid", id, "success", false, "message", "提报发生内部异常，请联系管理员"));
            }
        }
        return Map.of(
                "total", uniqueIds.size(),
                "successCount", ok,
                "failCount", uniqueIds.size() - ok,
                "results", results
        );
    }

    /** 批量审核（A13 / Q15：按资料去重，逐实例独立原子提交，返回成功与失败逐项明细）。 */
    // @feature approval @rule A13
    public Map<String, Object> batchReview(Collection<Long> relUnitGids, String actionType, String reason) {
        Set<Long> uniqueIds = new LinkedHashSet<>(relUnitGids != null ? relUnitGids : List.of());
        List<Map<String, Object>> succeeded = new ArrayList<>();
        List<Map<String, Object>> failed = new ArrayList<>();
        for (Long id : uniqueIds) {
            try {
                succeeded.add(review(id, actionType, reason, null, null));
            } catch (BizException be) {
                failed.add(Map.of("relUnitGid", id, "code", be.getCode(), "message", be.getMessage()));
            }
        }
        return Map.of("total", uniqueIds.size(), "succeeded", succeeded, "failed", failed);
    }

    private QualificationEvaluator.PassActionSnapshot toPassSnapshot(ApprovalActionRepository.PassActionRecord pass) {
        if (pass == null) {
            return null;
        }
        Map<String, Object> snap = JsonCodec.parseMapExact(pass.snapshotJson());
        long snapTmplVer = snap.get("tmplVersionGid") != null ? Long.parseLong(snap.get("tmplVersionGid").toString()) : -1L;
        int snapBindingRev = snap.get("bindingRev") != null ? Integer.parseInt(snap.get("bindingRev").toString()) : -1;
        int snapDataRev = snap.get("dataRev") != null ? Integer.parseInt(snap.get("dataRev").toString()) : -1;
        String snapBizState = String.valueOf(snap.getOrDefault("businessState", ""));
        return new QualificationEvaluator.PassActionSnapshot(
                pass.actionGid(), pass.fromNode(), snapTmplVer, snapBindingRev, snapDataRev, snapBizState);
    }

    private Map<String, Object> buildAuditSnapshot(InstanceSnapshot ctx) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("tmplVersionGid", ctx.tmplVersionGid());
        snap.put("bindingRev", ctx.bindingRev());
        snap.put("dataRev", ctx.dataRev());
        snap.put("businessState", ctx.businessState());
        snap.put("blockStates", ctx.blockState());
        return snap;
    }
}
