package com.pipeline.report.module.job;

import com.pipeline.report.common.CurrentUser;
import com.pipeline.report.kernel.asyncjob.AsyncJobQueryService;
import com.pipeline.report.kernel.asyncjob.AsyncJobRepository;
import com.pipeline.report.kernel.asyncjob.AsyncTaskDispatcher;
import com.pipeline.report.shared.identity.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
public class AsyncJobService {
    private final AsyncJobRepository jobs;
    private final AsyncJobQueryService queries;
    private final AsyncTaskDispatcher dispatcher;

    public Long createJob(Long taskGid, Long relUnitGid, String jobType, int totalRows, Map<String, Object> payload) {
        return jobs.create(taskGid, relUnitGid, jobType, totalRows, payload, UserContext.require()).jobGid();
    }

    public void runAsync(Long jobGid, CurrentUser callerSnapshot, Supplier<Map<String, Object>> task) {
        dispatcher.runAsync(jobGid, callerSnapshot.toShared(), task);
    }

    public Map<String, Object> getJob(Long jobGid) {
        return queries.getJob(jobGid);
    }

    public List<Map<String, Object>> listJobs(Long taskGid) {
        return queries.listJobs(taskGid);
    }
}
