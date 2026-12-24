package com.pipeline.report.kernel.guard;

import java.util.Collection;
import java.util.Map;

// Wave 1 Expand 过渡桥接：待 Wave 2 T14 切断 fill->approval 存量引用后由 approval 直连 fill.facade 并在 T20 清理
public interface InstanceLockPort {
    /** 参与调用方事务，先鉴权再按序锁定，返回锁后可读快照。办理或写入仍须复核对应策略。 */
    Map<Long, InstanceSnapshot> lockReadable(Collection<Long> targetIds, boolean includeDependentParents, String menuCode);

    /** 按执行预检留存的目标与修订锁后复核。 */
    Map<Long, InstanceSnapshot> lockWritable(String menuCode, ChangeOrigin origin,
                                              Map<Long, Integer> dataRevs, Map<Long, Integer> bindingRevs);
}
