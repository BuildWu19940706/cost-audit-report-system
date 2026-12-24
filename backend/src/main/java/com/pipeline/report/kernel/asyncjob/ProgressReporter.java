package com.pipeline.report.kernel.asyncjob;

@FunctionalInterface
public interface ProgressReporter {
    ProgressReporter NOOP = (processed, total, stageMsg) -> {};

    void report(int processedRows, int totalRows, String stageMsg);
}
