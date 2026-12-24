package com.pipeline.report.module.fill.facade;

import com.pipeline.report.kernel.guard.ApprovalInstancePort;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** withLockedInstances 可新建或加入事务，其余方法须在写事务中调用。首次加锁时一次传齐目标。 */
public interface FillInstanceFacade extends ApprovalInstancePort {
    LockedInstanceContext lockInstances(Collection<Long> targetRelUnitGids, boolean includeDependentParents,
                                         InstanceLockPolicy policy);

    void markDependentParentsStale(long sourceId, String actor, Timestamp now);

    // @feature fill-workspace @rule AT09
    <T> T withLockedInstances(Collection<Long> targets, InstanceLockPolicy policy,
                              java.util.function.Function<LockedInstanceContext, T> action);

    int bumpRevisionAndMergeBlockState(long id, String blockKey, String periodKey);

    /** 仅允许合并血缘或校验元数据，校验修订由持锁实例提供。 */
    record BlockMetadata(String blockKey, String periodKey, List<Map<String, Object>> lineage,
                         Boolean passed, Integer issueCount) {
        public BlockMetadata {
            if ((lineage == null) == (passed == null) || (passed == null) != (issueCount == null)) {
                throw new IllegalArgumentException("须指定血缘或完整校验结果");
            }
            if (lineage != null) lineage = List.copyOf(lineage);
        }
    }

    Map<String, Object> mergeBlockStatesWithoutRevBump(long id, Collection<BlockMetadata> updates);

    // @feature aggregate @rule AT84
    void recordAggregationBlockState(long id, String block, String period, String defaultPeriod,
            long execGid, List<Map<String, Object>> missing);

    record CreatedInstance(long id, boolean created, boolean queryOnly) {}

    CreatedInstance ensureInstance(long task, long version, long index, String company, long template, int rev);

    List<Long> lockVersion(long task, long version, boolean resetOverrides);

    CreatedInstance copyInstance(long source, long targetVersion);

    void attachInitialRound(long id, long round);

    List<Long> lockForRebind(long task, long index, long from, int revision);

    void adoptVersion(long id, long from, long to, int revision, Long round);
}
