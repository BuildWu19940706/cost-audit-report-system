package com.pipeline.report.module.job;

import com.pipeline.report.adapter.ExternalFetchAdapter;
import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.common.ApiResponse;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.CurrentUser;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.query.QueryReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class JobAndAuditController {

    private final AuditLogService auditLogService;
    private final AsyncJobService asyncJobService;
    private final ExternalFetchAdapter fetchAdapter;
    private final MenuAuthAdapter authAdapter;
    private final OrgAdapter orgAdapter;
    private final QueryReportService queryReportService;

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

    /**
     * 查询报表只读接口（强制校验并约束 compId/compCode 在当前用户管辖单位范围内，防止水平越权）。
     */
    @PostMapping("/query-reports/search")
    @SuppressWarnings("unchecked")
    public ApiResponse<ExternalFetchAdapter.FetchPageResponse> searchQueryReport(@RequestBody Map<String, Object> req) {
        authAdapter.requireMenu("QUERY_REPORT");
        String resourceCode = req.getOrDefault("resourceCode", "IF_MID_TRUST_REVENUE").toString();
        Map<String, Object> rawParams = (Map<String, Object>) req.getOrDefault("params", Map.of());
        Map<String, Object> safeParams = enforceManageableOrgParams(rawParams);
        int pageNum = Math.max(1, resolvePageNum(req));
        int rawPageSize = req.get("pageSize") != null ? Integer.parseInt(req.get("pageSize").toString()) : 20;
        int pageSize = Math.max(1, Math.min(rawPageSize, 500));
        return ApiResponse.ok(fetchAdapter.fetchPage(resourceCode, safeParams, pageNum, pageSize));
    }

    /**
     * 模板驱动的动态查询报表执行（支持 pageNum / pageSize 标准分页参数）。
     */
    @PostMapping("/query-reports/execute-template")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> executeQueryTemplate(
            @RequestBody Map<String, Object> req,
            @RequestParam(defaultValue = "false") boolean includeAllRows) {
        Long tmplVersionGid = Long.parseLong(req.get("tmplVersionGid").toString());
        Map<String, Object> filters = (Map<String, Object>) req.getOrDefault("filters", Map.of());
        int pageNum = Math.max(1, resolvePageNum(req));
        int rawPageSize = req.get("pageSize") != null ? Integer.parseInt(req.get("pageSize").toString()) : 20;
        int pageSize = Math.max(1, Math.min(rawPageSize, 500));
        return ApiResponse.ok(queryReportService.executeTemplateQuery(
                tmplVersionGid, req.get("taskGid"), req.get("dataVersionGid"), filters, pageNum, pageSize, includeAllRows));
    }

    private Map<String, Object> enforceManageableOrgParams(Map<String, Object> rawParams) {
        CurrentUser user = UserContext.require();
        List<OrgAdapter.OrgNode> manageable = orgAdapter.listSelfAndDescendants(user.getCompId());
        Set<String> allowedCompIds = new HashSet<>();
        Set<String> allowedCompCodes = new HashSet<>();
        for (OrgAdapter.OrgNode n : manageable) {
            if (n.getCompId() != null) allowedCompIds.add(n.getCompId());
            if (n.getCompCode() != null) allowedCompCodes.add(n.getCompCode());
        }
        Map<String, Object> safe = new LinkedHashMap<>(rawParams);
        if (safe.get("compId") != null && !safe.get("compId").toString().isBlank()) {
            String reqCompId = safe.get("compId").toString().trim();
            if (!allowedCompIds.contains(reqCompId)) {
                throw new BizException("FORBIDDEN", "无权查询非本单位及下属单位数据: " + reqCompId);
            }
        } else {
            safe.put("compId", user.getCompId());
        }
        if (safe.get("compCode") != null && !safe.get("compCode").toString().isBlank()) {
            String reqCompCode = safe.get("compCode").toString().trim();
            if (!allowedCompCodes.contains(reqCompCode)) {
                throw new BizException("FORBIDDEN", "无权查询非本单位及下属单位财务编码数据: " + reqCompCode);
            }
        } else {
            OrgAdapter.OrgNode selfOrg = orgAdapter.getOrg(user.getCompId());
            if (selfOrg != null && selfOrg.getCompCode() != null) {
                safe.put("compCode", selfOrg.getCompCode());
            }
        }
        return safe;
    }

    private int resolvePageNum(Map<String, Object> req) {
        if (req.get("pageNum") != null) return Integer.parseInt(req.get("pageNum").toString());
        if (req.get("pageNo") != null) return Integer.parseInt(req.get("pageNo").toString());
        if (req.get("page") != null) return Integer.parseInt(req.get("page").toString());
        return 1;
    }
}
