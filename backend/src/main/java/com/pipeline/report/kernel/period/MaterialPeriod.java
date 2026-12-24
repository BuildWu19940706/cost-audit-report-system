package com.pipeline.report.kernel.period;

/** 资料实例的期间上下文。 */
public record MaterialPeriod(long relUnitGid, long taskGid, long sourceIndexGid,
                             String periodType, int startYear, int endYear, boolean split) {
}
