package com.pipeline.report.module.fill.facade;

import com.pipeline.report.kernel.guard.InstanceBusinessDataPort;

/** 整表有数检查包含所有期间、明细及历史实体。提报方必须先持有实例锁。 */
public interface FillDataFacade extends InstanceBusinessDataPort {
    @Override
    boolean hasAnyBusinessData(Long relUnitGid);
}
