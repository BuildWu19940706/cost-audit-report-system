package com.pipeline.report.module.task;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/** 保留旧期间类型及静态调用方式。 */
@Service
@RequiredArgsConstructor
public class PeriodResolver {
    private final com.pipeline.report.kernel.period.PeriodResolver delegate;

    public static final String PERIOD_TYPE_YEAR = com.pipeline.report.kernel.period.PeriodResolver.PERIOD_TYPE_YEAR;
    public static final String LEGACY_PERIOD_KEY = com.pipeline.report.kernel.period.PeriodResolver.LEGACY_PERIOD_KEY;
    public static final String SCOPE_SEPARATOR = com.pipeline.report.kernel.period.PeriodResolver.SCOPE_SEPARATOR;

    /** 资料实例的期间上下文。 */
    public record MaterialPeriod(long relUnitGid, long taskGid, long sourceIndexGid,
                                 String periodType, int startYear, int endYear, boolean split) {
        private static MaterialPeriod from(com.pipeline.report.kernel.period.MaterialPeriod mp) {
            return new MaterialPeriod(mp.relUnitGid(), mp.taskGid(), mp.sourceIndexGid(), mp.periodType(),
                    mp.startYear(), mp.endYear(), mp.split());
        }

        private com.pipeline.report.kernel.period.MaterialPeriod toKernel() {
            return new com.pipeline.report.kernel.period.MaterialPeriod(relUnitGid, taskGid, sourceIndexGid,
                    periodType, startYear, endYear, split);
        }
    }

    public MaterialPeriod resolve(long relUnitGid) {
        return MaterialPeriod.from(delegate.resolve(relUnitGid));
    }

    public MaterialPeriod resolveByTaskAndIndex(long taskGid, long sourceIndexGid) {
        return MaterialPeriod.from(delegate.resolveByTaskAndIndex(taskGid, sourceIndexGid));
    }

    public List<String> allowedPeriods(MaterialPeriod mp) {
        return delegate.allowedPeriods(mp.toKernel());
    }

    public String defaultPeriod(MaterialPeriod mp) {
        return delegate.defaultPeriod(mp.toKernel());
    }

    public String normalize(MaterialPeriod mp, String requested, boolean requireExplicit) {
        return delegate.normalize(mp.toKernel(), requested, requireExplicit);
    }

    public String normalizeForWrite(long relUnitGid, String requested) {
        return delegate.normalizeForWrite(relUnitGid, requested);
    }

    public String normalizeForRead(long relUnitGid, String requested) {
        return delegate.normalizeForRead(relUnitGid, requested);
    }

    public Map<String, Object> describe(MaterialPeriod mp) {
        return delegate.describe(mp.toKernel());
    }

    public static String periodKeyOf(int year) {
        return com.pipeline.report.kernel.period.PeriodResolver.periodKeyOf(year);
    }

    public static int yearOf(String periodKey) {
        return com.pipeline.report.kernel.period.PeriodResolver.yearOf(periodKey);
    }

    public static List<String> resolveRelativePeriods(List<String> allowed, String current, String mode) {
        return com.pipeline.report.kernel.period.PeriodResolver.resolveRelativePeriods(allowed, current, mode);
    }

    public static String scopedBlockKey(String blockKey, String periodKey) {
        return com.pipeline.report.kernel.period.PeriodResolver.scopedBlockKey(blockKey, periodKey);
    }

    public static Map<String, Object> readBlockState(Map<String, Object> allStates, String blockKey,
                                                     String periodKey, String defaultPeriodKey) {
        return com.pipeline.report.kernel.period.PeriodResolver.readBlockState(allStates, blockKey, periodKey, defaultPeriodKey);
    }

    public static void writeBlockState(Map<String, Object> allStates, String blockKey, String periodKey,
                                       Map<String, Object> state, String defaultPeriodKey) {
        com.pipeline.report.kernel.period.PeriodResolver.writeBlockState(allStates, blockKey, periodKey, state, defaultPeriodKey);
    }
}
