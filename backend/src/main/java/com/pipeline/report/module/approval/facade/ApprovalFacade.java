package com.pipeline.report.module.approval.facade;

import java.util.Collection;
import java.util.Map;

/**
 * 审批域对外唯一契约，供 {@code query} / {@code task} / {@code aggregate} / {@code calc} 调用。
 */
// @feature approval @rule A09
public interface ApprovalFacade {

    ApprovalQualification evaluateQualification(long relUnitGid);

    Map<Long, ApprovalQualification> evaluateQualifications(Collection<QualificationSnapshot> snapshots);

    /** 为新建或版本复制后的资料实例初始化首轮 DRAFT/OPEN 轮次，返回新轮次 ROUND_GID。 */
    long initializeRound(long relUnitGid, String actor);

    /** 换版迁移时作废当前轮次（含已完成轮次）并创建下一序号 DRAFT/OPEN 轮次，返回新轮次 ROUND_GID。 */
    long resetRound(long relUnitGid, String actor);
}
