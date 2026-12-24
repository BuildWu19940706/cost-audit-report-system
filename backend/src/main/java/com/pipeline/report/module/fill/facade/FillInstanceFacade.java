package com.pipeline.report.module.fill.facade;

import com.pipeline.report.kernel.guard.InstanceLockPort;

import java.sql.Timestamp;
import java.util.Collection;

/** withLockedInstances 可新建或加入事务，其余方法须在写事务中调用。首次加锁时一次传齐目标。 */
public interface FillInstanceFacade extends InstanceLockPort {
    LockedInstanceContext lockInstances(Collection<Long> targetRelUnitGids, boolean includeDependentParents,
                                         InstanceLockPolicy policy);

    void markDependentParentsStale(long sourceId, String actor, Timestamp now);

    // @feature fill-workspace @rule AT09
    <T> T withLockedInstances(Collection<Long> targets, InstanceLockPolicy policy,
                              java.util.function.Function<LockedInstanceContext, T> action);

    int bumpRevisionAndMergeBlockState(long id, String blockKey, String periodKey);

    void applyReopenFreezeOverride(long id, long previousRound, long newRound);

    sealed interface ApprovalChange permits Submitted, Passed, Returned, Withdrawn {}
    record Submitted() implements ApprovalChange {}
    record Passed(boolean audited) implements ApprovalChange {}
    record Returned(long newRound, String reason) implements ApprovalChange {}
    record Withdrawn() implements ApprovalChange {}

    /** 审批方先在同事务处理轮次与动作，再按原指针更新实例摘要。 */
    void updateApprovalPointer(long id, long expectedRound, ApprovalChange change);
}
