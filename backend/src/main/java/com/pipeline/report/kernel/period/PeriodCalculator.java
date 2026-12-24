package com.pipeline.report.kernel.period;

import com.pipeline.report.engine.period.PeriodRuleCalculator;
import java.util.List;

/** 装载任务期间上下文，纯年度计算统一由引擎负责。 */
public interface PeriodCalculator {
    MaterialPeriod resolve(long relUnitGid);

    MaterialPeriod resolveByTaskAndIndex(long taskGid, long sourceIndexGid);

    default List<String> allowedPeriods(MaterialPeriod period) {
        return rules(period).allowedPeriods();
    }

    default String defaultPeriod(MaterialPeriod period) {
        return rules(period).defaultPeriod();
    }

    String normalize(MaterialPeriod period, String requested, boolean requireExplicit);

    private static PeriodRuleCalculator rules(MaterialPeriod period) {
        return new PeriodRuleCalculator(period.periodType(), period.startYear(), period.endYear(), period.split());
    }
}
