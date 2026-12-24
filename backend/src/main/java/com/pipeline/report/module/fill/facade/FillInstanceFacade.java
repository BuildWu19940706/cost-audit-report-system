package com.pipeline.report.module.fill.facade;

import com.pipeline.report.kernel.guard.InstanceLockPort;

import java.sql.Timestamp;
import java.util.Collection;

/** 调用方须处于写事务，首个写入前一次传齐目标。锁持续至事务结束。 */
public interface FillInstanceFacade extends InstanceLockPort {
    LockedInstanceContext lockInstances(Collection<Long> targetRelUnitGids, boolean includeDependentParents,
                                         InstanceLockPolicy policy);

    void markDependentParentsStale(long sourceId, String actor, Timestamp now);
}
