package com.pipeline.report.module.fill.facade;

import com.pipeline.report.kernel.guard.ApprovalInstancePort;

import java.sql.Timestamp;
import java.util.Collection;

/** withLockedInstances 可新建或加入事务，其余方法须在写事务中调用。首次加锁时一次传齐目标。 */
public interface FillInstanceFacade extends ApprovalInstancePort {
    LockedInstanceContext lockInstances(Collection<Long> targetRelUnitGids, boolean includeDependentParents,
                                         InstanceLockPolicy policy);

    void markDependentParentsStale(long sourceId, String actor, Timestamp now);

    // @feature fill-workspace @rule AT09
    <T> T withLockedInstances(Collection<Long> targets, InstanceLockPolicy policy,
                              java.util.function.Function<LockedInstanceContext, T> action);

    int bumpRevisionAndMergeBlockState(long id, String blockKey, String periodKey);
}
