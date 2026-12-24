package com.pipeline.report.module.fill.facade;

import com.pipeline.report.kernel.guard.InstanceSnapshot;

import java.util.Map;
import java.util.Objects;

/** 只暴露本次已鉴权的目标，连带锁定的上级不授予读写权限。 */
public record LockedInstanceContext(Map<Long, InstanceSnapshot> targets) {
    public LockedInstanceContext {
        targets = Map.copyOf(targets);
    }

    public InstanceSnapshot snapshot(long id) {
        return Objects.requireNonNull(targets.get(id), "实例不在本次锁定的目标内");
    }
}
