package com.pipeline.report.module.job;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.ApiResponse;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.CurrentUser;
import com.pipeline.report.common.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class JobAndAuditController {

    private final AuditLogService auditLogService;
    private final AsyncJobService asyncJobService;
    private final MenuAuthAdapter authAdapter;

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
        return ApiResponse.ok(asyncJobService.listJobs(taskGid));
    }

    @GetMapping("/jobs/{jobGid}")
    public ApiResponse<Map<String, Object>> getJob(@PathVariable Long jobGid) {
        requireJobAccess();
        return ApiResponse.ok(asyncJobService.getJob(jobGid));
    }

    private void requireJobAccess() {
        CurrentUser u = UserContext.require();
        if (!u.hasMenu("AUDIT_LOG") && !u.hasMenu("REPORT_FILL")) {
            throw new BizException("FORBIDDEN", "当前账号缺少查看异步作业权限");
        }
    }
}
