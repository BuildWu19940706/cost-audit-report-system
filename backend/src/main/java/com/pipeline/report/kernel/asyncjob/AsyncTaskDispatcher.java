package com.pipeline.report.kernel.asyncjob;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;
import java.util.function.Supplier;

@Slf4j
@Service
public class AsyncTaskDispatcher {
    private final AsyncJobRepository jobs;
    private final PlatformTransactionManager transactions;
    private final TaskExecutor executor;
    private final int threshold;

    public AsyncTaskDispatcher(AsyncJobRepository jobs, PlatformTransactionManager transactions,
                               @Qualifier("taskExecutor") TaskExecutor executor,
                               @Value("${report.async-threshold-rows:5000}") int threshold) {
        this.jobs = jobs;
        this.transactions = transactions;
        this.executor = executor;
        this.threshold = threshold;
    }

    public record DispatchResult<R>(R result, Long asyncJobGid) {}

    // @feature job-audit @rule T07
    public <C, R> DispatchResult<R> dispatch(long taskGid, Long relUnitGid, long execGid, int sourceRows,
                                            C command, AsyncTaskHandler<C, R> handler) {
        if (sourceRows <= threshold) {
            return new DispatchResult<>(handler.execute(command, ProgressReporter.NOOP), null);
        }
        JobContext job = jobs.create(taskGid, relUnitGid, handler.jobType(), sourceRows,
                Map.of("execGid", execGid), UserContext.require());
        schedule(job, reporter -> handler.execute(command, reporter));
        return new DispatchResult<>(null, job.jobGid());
    }

    /** 旧入口分两步创建和投递，同样遵守提交边界与身份隔离。 */
    public void runAsync(long jobGid, CurrentUser actor, Supplier<Map<String, Object>> task) {
        schedule(jobs.pendingContext(jobGid, actor), ignored -> task.get());
    }

    private void schedule(JobContext job, Function<ProgressReporter, ?> task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submit(job, task);
                }
            });
        } else {
            submit(job, task);
        }
    }

    private void submit(JobContext job, Function<ProgressReporter, ?> task) {
        try {
            executor.execute(() -> run(job, task));
        } catch (RejectedExecutionException ex) {
            // afterCommit 时原事务资源仍绑定在当前线程，另开事务写回拒绝状态。
            TransactionTemplate tx = new TransactionTemplate(transactions);
            tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            tx.executeWithoutResult(status -> jobs.fail(job.jobGid(), "作业队列已满，请稍后重试"));
        }
    }

    private void run(JobContext job, Function<ProgressReporter, ?> task) {
        long id = job.jobGid();
        if (!jobs.start(id)) return;
        CurrentUser previous = UserContext.get();
        try {
            UserContext.set(job.actorSnapshot());
            ProgressReporter reporter = new ThrottledJobProgressReporter(id, jobs, transactions, System::nanoTime);
            jobs.complete(id, task.apply(reporter));
        } catch (BizException ex) {
            jobs.fail(id, ex.getMessage());
        } catch (Exception ex) {
            log.error("异步作业 {} 执行异常", id, ex);
            jobs.fail(id, "异步任务执行发生内部异常，请联系管理员查看服务端日志");
        } finally {
            if (previous == null) UserContext.clear();
            else UserContext.set(previous);
        }
    }
}
