package com.pipeline.report.module.fill.facade;

import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.InstanceSnapshot;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** withLockedInstances 可新建或加入事务，其余方法须在写事务中调用。首次加锁时一次传齐目标。 */
public interface FillInstanceFacade {
    /** 参与调用方事务，先鉴权再按序锁定，返回锁后可读快照。办理或写入仍须复核对应策略。 */
    Map<Long, InstanceSnapshot> lockReadable(Collection<Long> targetIds, boolean includeDependentParents, String menuCode);

    /** 按执行预检留存的目标与修订锁后复核。 */
    Map<Long, InstanceSnapshot> lockWritable(String menuCode, ChangeOrigin origin,
                                              Map<Long, Integer> dataRevs, Map<Long, Integer> bindingRevs);


    void applyReopenFreezeOverride(long id, long previousRound, long newRound);

    sealed interface ApprovalChange permits Submitted, Passed, Returned, Withdrawn {}

    record Submitted() implements ApprovalChange {}

    record Passed(boolean audited) implements ApprovalChange {}

    record Returned(long newRound, String reason) implements ApprovalChange {}

    record Withdrawn() implements ApprovalChange {}

    /** 审批方先在同事务处理轮次与动作，再按原指针更新实例摘要。 */
    void updateApprovalPointer(long id, long expectedRound, ApprovalChange change);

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
