package com.pipeline.report.kernel.asyncjob;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.LongSupplier;

/** 每个作业持有独立的节流状态，使用单调时钟，不受系统时间回拨影响。 */
public final class ThrottledJobProgressReporter implements ProgressReporter {
    private final long jobGid;
    private final AsyncJobRepository jobs;
    private final TransactionTemplate progressTx;
    private final LongSupplier nanoTime;
    private int lastRows;
    private long lastTime;

    public ThrottledJobProgressReporter(long jobGid, AsyncJobRepository jobs, PlatformTransactionManager transactions,
                                       LongSupplier nanoTime) {
        this.jobGid = jobGid;
        this.jobs = jobs;
        this.nanoTime = nanoTime;
        this.lastTime = nanoTime.getAsLong();
        progressTx = new TransactionTemplate(transactions);
        progressTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // @feature job-audit @rule T07
    @Override
    public synchronized void report(int processedRows, int totalRows, String stageMsg) {
        if (totalRows <= 0 || processedRows <= lastRows) return;
        int rows = Math.min(processedRows, totalRows);
        long now = nanoTime.getAsLong();
        if (rows <= lastRows || (rows < totalRows && rows - lastRows < 500 && now - lastTime < 1_000_000_000L)) {
            return;
        }
        int percent = (int) (100L * rows / totalRows);
        progressTx.executeWithoutResult(tx -> jobs.progress(jobGid, rows, percent));
        lastRows = rows;
        lastTime = now;
    }
}
