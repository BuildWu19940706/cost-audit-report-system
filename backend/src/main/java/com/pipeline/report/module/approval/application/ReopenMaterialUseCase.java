package com.pipeline.report.module.approval.application;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.module.approval.domain.ApprovalStateMachine;
import com.pipeline.report.module.approval.infra.ApprovalActionRepository;
import com.pipeline.report.module.approval.infra.ApprovalRoundRepository;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 已办结单表重开用例（A12 模式 A）：
 * 持锁短事务内按序锁实例 → 校验任务/绑定/状态与原因 → CAS 失效旧轮次并追加 REOPEN_RESET 动作 →
 * 新建下一序号 DRAFT 轮次 → 调 {@link FillInstanceFacade#applyReopenFreezeOverride} 豁免冻结。
 */
// @feature approval @rule A12
@Service
@RequiredArgsConstructor
public class ReopenMaterialUseCase {

    private final FillInstanceFacade instances;
    private final WriteGuardService writeGuard;
    private final ApprovalRoundRepository roundRepository;
    private final ApprovalActionRepository actionRepository;
    private final SnowflakeIdGenerator idGenerator;
    private final AuditLogService auditLogService;

    // @feature approval @rule A12
    @Transactional
    public Map<String, Object> reopenCompleted(Long relUnitGid, String reason) {
        InstanceSnapshot snap = instances.lockReadable(List.of(relUnitGid), false, "REOPEN_FROZEN").get(relUnitGid);
        writeGuard.requireTaskAndBindingActive(snap);
        String trimmedReason = ApprovalStateMachine.validateReopenTransition(snap.processNode(), snap.queryOnly(), reason);

        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        // 1. 原子 CAS 关闭旧办结轮次为 INVALIDATED，并追加 REOPEN_RESET 审批动作保证历史链完整
        int roundUpdated = roundRepository.invalidateRound(
                snap.currentRoundGid(), snap.roundRev(), ApprovalStateMachine.NODE_COMPLETED, now, user);
        if (roundUpdated == 0) {
            throw new BizException("REV_CONFLICT", "审批轮次已被并发变更，请刷新后重试", null, true);
        }

        Map<String, Object> auditSnap = Map.of(
                "tmplVersionGid", snap.tmplVersionGid(),
                "bindingRev", snap.bindingRev(),
                "dataRev", snap.dataRev(),
                "businessState", snap.businessState()
        );
        actionRepository.appendAction(
                idGenerator.nextId(), snap.currentRoundGid(), relUnitGid,
                "REOPEN-" + UUID.randomUUID(), JsonCodec.sha256(auditSnap),
                "REOPEN_RESET", ApprovalStateMachine.NODE_COMPLETED, ApprovalStateMachine.NODE_DRAFT,
                user, now, trimmedReason, JsonCodec.toJson(auditSnap));

        // 2. 新建下一序号 DRAFT 轮次
        int nextNo = roundRepository.nextRoundNo(relUnitGid);
        long newRoundGid = idGenerator.nextId();
        roundRepository.insertRound(
                newRoundGid, relUnitGid, nextNo, null,
                ApprovalStateMachine.NODE_DRAFT, ApprovalStateMachine.ROUND_OPEN, "{}", now, user);

        // 3. 若整版本已冻结则自动附带单表豁免（FREEZE_OVERRIDE=1）以便继续修改并重提
        boolean freezeOverride = snap.versionFrozen();
        instances.applyReopenFreezeOverride(relUnitGid, snap.currentRoundGid(), newRoundGid);

        auditLogService.record(snap.taskGid(), relUnitGid, null, "COMPLETED_REOPEN", String.valueOf(relUnitGid),
                null, null,
                Map.of("oldNode", ApprovalStateMachine.NODE_COMPLETED, "oldRoundGid", snap.currentRoundGid()),
                Map.of("newNode", ApprovalStateMachine.NODE_DRAFT, "newRoundGid", newRoundGid,
                        "freezeOverride", freezeOverride, "reason", trimmedReason),
                "已办结单表重开并退回初始填报：" + trimmedReason);

        return Map.of(
                "relUnitGid", relUnitGid,
                "effectiveFrozen", false,
                "freezeOverride", freezeOverride,
                "processNode", ApprovalStateMachine.NODE_DRAFT,
                "newRoundGid", newRoundGid,
                "reason", trimmedReason
        );
    }
}
