package com.pipeline.report.kernel.asyncjob;

import com.pipeline.report.kernel.execution.ExecutionLedgerService;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Component
public class AsyncJobRecoveryRunner implements ApplicationRunner {
    private final AsyncJobRepository jobs;
    private final ExecutionLedgerService ledger;
    private final Map<String, AsyncTaskHandler<?, ?>> handlers;

    public AsyncJobRecoveryRunner(AsyncJobRepository jobs, ExecutionLedgerService ledger,
                                  List<AsyncTaskHandler<?, ?>> handlers) {
        this.jobs = jobs;
        this.ledger = ledger;
        this.handlers = handlers.stream().collect(Collectors.toUnmodifiableMap(AsyncTaskHandler::jobType, Function.identity()));
    }

    @Override
    public void run(ApplicationArguments args) {
        recoverOrphanJobs();
    }

    // @feature job-audit @rule T07
    public void recoverOrphanJobs() {
        for (AsyncJobRepository.Orphan job : jobs.findOrphans()) {
            Optional<String> state = resolve(job).flatMap(ledger::findExecutionState);
            if (state.filter("COMMITTED"::equals).isPresent()) {
                jobs.complete(job.jobGid(), null);
            } else {
                jobs.fail(job.jobGid(), "服务重启中断，请重新发起提交");
            }
        }
    }

    private Optional<Long> resolve(AsyncJobRepository.Orphan job) {
        Map<String, Object> payload;
        try {
            payload = JsonCodec.parseMapExact(job.payloadJson());
        } catch (IllegalStateException ex) {
            log.warn("作业 {} 的持久化参数无法解析", job.jobGid());
            return Optional.empty();
        }
        Optional<Long> fallback = AsyncTaskHandler.executionGid(payload);
        AsyncTaskHandler<?, ?> handler = handlers.get(job.jobType());
        if (handler == null) return fallback;
        try {
            return handler.resolveExecutionGid(payload).or(() -> fallback);
        } catch (RuntimeException ex) {
            log.warn("作业 {} 的处理器无法解析参数，改用约定的 execGid", job.jobGid());
            return fallback;
        }
    }
}
