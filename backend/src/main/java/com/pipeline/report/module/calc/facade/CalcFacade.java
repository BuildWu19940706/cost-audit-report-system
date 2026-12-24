package com.pipeline.report.module.calc.facade;

import java.util.Map;

/** 汇总联动使用调用方事务，独立校验从事务外发起。 */
public interface CalcFacade {
    Map<String, Object> executeCalculateInLockedTx(Long id, String block, String period, String phase, boolean force, Integer rev);

    default Map<String, Object> executeCalculateInLockedTx(Long id, String block, String period, String phase, boolean force) {
        return executeCalculateInLockedTx(id, block, period, phase, force, null);
    }

    Map<String, Object> executeValidate(Long id, String period);
}
