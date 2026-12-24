package com.pipeline.report.module.job;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.kernel.asyncjob.AsyncJobQueryService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.api.ApiResponse;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class JobAndAuditController {

    private final AuditLogService auditLogService;
    private final AsyncJobQueryService asyncJobQueryService;
    private final MenuAuthPort authAdapter;

    @GetMapping("/audit-logs")
    public ApiResponse<List<Map<String, Object>>> listAuditLogs(
            @RequestParam(required = false) Long taskGid,
            @RequestParam(required = false) Long relUnitGid,
            @RequestParam(required = false) String objectType,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "100") int limit) {
        authAdapter.requireMenu("AUDIT_LOG");
        return ApiResponse.ok(auditLogService.queryLogs(taskGid, relUnitGid, objectType, keyword, limit));
    }

    @GetMapping("/jobs")
    public ApiResponse<List<Map<String, Object>>> listJobs(@RequestParam(required = false) Long taskGid) {
        requireJobAccess();
        return ApiResponse.ok(asyncJobQueryService.listJobs(taskGid));
    }

    @GetMapping("/jobs/{jobGid}")
    public ApiResponse<JobDetail> getJob(@PathVariable Long jobGid) {
        requireJobAccess();
        return ApiResponse.ok(JobDetail.from(asyncJobQueryService.getJob(jobGid)));
    }

    private void requireJobAccess() {
        CurrentUser u = UserContext.require();
        if (!u.hasMenu("AUDIT_LOG") && !u.hasMenu("REPORT_FILL")) {
            throw new BizException("FORBIDDEN", "当前账号缺少查看异步作业权限");
        }
    }

    public record JobDetail(Long jobGid, Long taskGid, Long relUnitGid, String jobType,
                            String jobState, int totalRows,
                            int processedRows, int progressPct,
                            Object result, String errorMessage,
                            Instant startedAt, Instant finishedAt,
                            String founder) {
        static JobDetail from(Map<String, Object> data) {
            return new JobDetail(
                    (Long) data.get("jobGid"), (Long) data.get("taskGid"),
                    (Long) data.get("relUnitGid"),
                    (String) data.get("jobType"),
                    (String) data.get("jobState"),
                    (int) data.get("totalRows"),
                    (int) data.get("processedRows"),
                    (int) data.get("progressPct"), data.get("result"),
                    (String) data.get("errorMessage"),
                    (Instant) data.get("startedAt"),
                    (Instant) data.get("finishedAt"),
                    (String) data.get("founder"));
        }
    }
}
