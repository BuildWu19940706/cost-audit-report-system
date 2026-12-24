package com.pipeline.report.module.fill.application;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;

import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.module.fill.facade.*;
import com.pipeline.report.module.fill.infra.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

// @feature fill-workspace @rule AT09
@RequiredArgsConstructor
@Service
public class InstanceStateUseCase {
    private final FillInstanceFacade instances;
    private final MaterialInstanceRepository repository;
    private final AuditLogService auditLogService;
    private final BlockDataReader data;

    private InstanceSnapshot lockedContext(long id, boolean includeParents, InstanceLockPolicy policy) {
        var locked = instances.lockInstances(List.of(id), includeParents, policy);
        return locked.snapshot(id);
    }

    /**
     * 复核并沿用复制版本的当前汇总值与人工调整（F-09）。
     */
    @Transactional
    public Map<String, Object> reviewCopiedAggregation(Long relUnitGid) {
        var policy = InstanceLockPolicy.writable(relUnitGid, ChangeOrigin.MANUAL_FILL, null, null);
        var ctx = lockedContext(relUnitGid, false, policy);
        Map<String, Object> bState = new LinkedHashMap<>(ctx.blockState());
        bState.put("_copiedAggregationReviewed", true);
        bState.put("_copiedAggregationReviewedAt", Instant.now().toString());
        bState.put("_copiedAggregationReviewedBy", UserContext.require().getUsername());
        repository.review(relUnitGid, bState, UserContext.require().getUsername());
        auditLogService.record(ctx.taskGid(), relUnitGid, null, "COPIED_AGG_REVIEW", String.valueOf(relUnitGid),
                null, null, null, Map.of("reviewed", true), "复核并沿用复制版本当前汇总值及人工调整");
        return Map.of("relUnitGid", relUnitGid, "copiedAggregationReviewed", true);
    }

    /**
     * 显式声明或取消“无相关业务”（AT65 确认口径：提报必须有数据或显式声明无相关业务）。
     */
    @Transactional
    public Map<String, Object> setBusinessState(Long relUnitGid, String businessState, Integer expectedDataRev) {
        if (!Set.of("HAS_DATA", "NO_BUSINESS").contains(businessState)) {
            throw new BizException("VALIDATION_ERROR", "非法的业务声明状态: " + businessState);
        }
        var policy = InstanceLockPolicy.writable(relUnitGid, ChangeOrigin.MANUAL_FILL, expectedDataRev, null);
        var ctx = lockedContext(relUnitGid, true, policy);
        if ("NO_BUSINESS".equals(businessState) && data.hasAnyBusinessData(relUnitGid)) {
            throw new BizException("VALIDATION_ERROR", "当前资料已填报业务数据，不能掩盖已有数据声明无相关业务；请先清空数据或直接提报");
        }
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        int newRev = ctx.dataRev() + 1;
        int updated = repository.businessState(relUnitGid, businessState, newRev, now, user, ctx.dataRev());
        if (updated == 0) {
            throw new BizException("REV_CONFLICT", "数据已被其他用户并发更新，请刷新重试", null, true);
        }
        instances.markDependentParentsStale(relUnitGid, user, now);
        auditLogService.record(ctx.taskGid(), relUnitGid, null, "BUSINESS_STATE", String.valueOf(relUnitGid),
                null, null, Map.of("businessState", ctx.businessState()), Map.of("businessState", businessState), "变更无业务声明");
        return Map.of("relUnitGid", relUnitGid, "businessState", businessState, "dataRev", newRev);
    }

    /**
     * 单表冻结与单表解冻（A12 模式 A：纯物理锁，绝不自动作废已办结轮次或改变审批节点与取数资格）。
     */
    @Transactional
    public Map<String, Object> setSingleFreeze(Long relUnitGid, boolean freeze) {
        var policy = InstanceLockPolicy.active(freeze ? "VERSION_MANAGE" : "REOPEN_FROZEN");
        var ctx = lockedContext(relUnitGid, false, policy);
        if (ctx.queryOnly()) {
            throw new BizException("FORBIDDEN", "查询类资料仅支持只读查询与导出，不支持冻结或解冻操作");
        }
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        repository.freeze(relUnitGid, freeze, now, user);
        if (freeze) {
            auditLogService.record(ctx.taskGid(), relUnitGid, null, "SINGLE_FREEZE", String.valueOf(relUnitGid),
                    null, null, Map.of("frozen", ctx.effectiveFrozen()), Map.of("frozen", true), "单表冻结");
            return Map.of("relUnitGid", relUnitGid, "effectiveFrozen", true, "freezeOverride", false, "processNode", ctx.processNode());
        } else {
            // 纯单表解冻：仅解除物理冻结锁，保留原审批节点与取数资格（已办结表仍保持 COMPLETED 只读）
            auditLogService.record(ctx.taskGid(), relUnitGid, null, "SINGLE_UNFREEZE", String.valueOf(relUnitGid),
                    null, null, Map.of("frozen", ctx.effectiveFrozen(), "processNode", ctx.processNode()),
                    Map.of("frozen", false, "freezeOverride", true, "processNode", ctx.processNode()),
                    "单表解冻（纯物理锁解除，不改变审批节点与取数资格）");
            return Map.of("relUnitGid", relUnitGid, "effectiveFrozen", false, "freezeOverride", true, "processNode", ctx.processNode());
        }
    }
}
