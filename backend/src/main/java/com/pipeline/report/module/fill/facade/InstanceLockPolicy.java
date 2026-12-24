package com.pipeline.report.module.fill.facade;

import com.pipeline.report.kernel.guard.ChangeOrigin;

import java.util.Map;
import java.util.Objects;

/** READABLE 留给幂等回放，ACTIVE 允许冻结、解冻及重开自行断言节点，数据变更必须走 WRITABLE。 */
public record InstanceLockPolicy(String menuCode, Guard guard, ChangeOrigin origin,
                                 Map<Long, Integer> expectedDataRevById, Map<Long, Integer> expectedBindingRevById) {
    public enum Guard { READABLE, ACTIVE, WRITABLE }

    public InstanceLockPolicy {
        Objects.requireNonNull(menuCode);
        Objects.requireNonNull(guard);
        if (guard == Guard.WRITABLE) Objects.requireNonNull(origin);
        expectedDataRevById = Map.copyOf(expectedDataRevById);
        expectedBindingRevById = Map.copyOf(expectedBindingRevById);
    }

    public static InstanceLockPolicy readable(String menuCode) {
        return new InstanceLockPolicy(menuCode, Guard.READABLE, null, Map.of(), Map.of());
    }

    public static InstanceLockPolicy active(String menuCode) {
        return new InstanceLockPolicy(menuCode, Guard.ACTIVE, null, Map.of(), Map.of());
    }

    public static InstanceLockPolicy writable(long id, ChangeOrigin origin, Integer dataRev, Integer bindingRev) {
        return new InstanceLockPolicy("REPORT_FILL", Guard.WRITABLE, origin,
                dataRev == null ? Map.of() : Map.of(id, dataRev),
                bindingRev == null ? Map.of() : Map.of(id, bindingRev));
    }
}
