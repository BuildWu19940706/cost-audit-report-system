package com.pipeline.report.module.query.web;

import com.fasterxml.jackson.annotation.JsonValue;

import com.pipeline.report.adapter.port.FetchPageResponse;
import com.pipeline.report.adapter.port.OrgNode;

import com.pipeline.report.adapter.port.ExternalFetchPort;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.shared.api.ApiResponse;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.QueryReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * 动态查询报表控制器（承接原 JobAndAuditController 的 /query-reports/* 端点，严守 ARCH-05 零 SQL/零事务）。
 */
// @feature query-material @rule M11
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class QueryReportController {

    private final ExternalFetchPort fetchAdapter;
    private final MenuAuthPort authAdapter;
    private final OrgPort orgAdapter;
    private final QueryReportService queryReportService;

    /**
     * 查询报表只读接口（强制校验并约束 compId/compCode 在当前用户管辖单位范围内，防止水平越权）。
     */
    @PostMapping("/query-reports/search")
    public ApiResponse<FetchPageResponse> searchQueryReport(@RequestBody SearchRequest req) {
        authAdapter.requireMenu("QUERY_REPORT");
        String resourceCode = req.resourceCode() == null ? "IF_MID_TRUST_REVENUE" : req.resourceCode();
        Map<String, Object> rawParams = req.params() == null ? Map.of() : req.params();
        Map<String, Object> safeParams = enforceManageableOrgParams(rawParams);
        int pageNum = Math.max(1, resolvePageNum(req.pageNum(), req.pageNo(), req.page()));
        int rawPageSize = req.pageSize() != null ? req.pageSize() : 20;
        int pageSize = Math.max(1, Math.min(rawPageSize, 500));
        return ApiResponse.ok(fetchAdapter.fetchPage(resourceCode, safeParams, pageNum, pageSize));
    }

    /**
     * 模板驱动的动态查询报表执行（支持 pageNum / pageSize 标准分页参数）。
     */
    @PostMapping("/query-reports/execute-template")
    public ApiResponse<TemplateQueryResult> executeQueryTemplate(
            @RequestBody TemplateQueryRequest req,
            @RequestParam(defaultValue = "false") boolean includeAllRows) {
        Long tmplVersionGid = req.tmplVersionGid();
        Map<String, Object> filters = req.filters() == null ? Map.of() : req.filters();
        int pageNum = Math.max(1, resolvePageNum(req.pageNum(), req.pageNo(), req.page()));
        int rawPageSize = req.pageSize() != null ? req.pageSize() : 20;
        int pageSize = Math.max(1, Math.min(rawPageSize, 500));
        return ApiResponse.ok(new TemplateQueryResult(queryReportService.executeTemplateQuery(
                tmplVersionGid, req.taskGid(), req.dataVersionGid(), filters, pageNum, pageSize, includeAllRows)));
    }

    private Map<String, Object> enforceManageableOrgParams(Map<String, Object> rawParams) {
        CurrentUser user = UserContext.require();
        List<OrgNode> manageable = orgAdapter.listSelfAndDescendants(user.getCompId());
        Set<String> allowedCompIds = new HashSet<>();
        Set<String> allowedCompCodes = new HashSet<>();
        for (OrgNode n : manageable) {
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
            OrgNode selfOrg = orgAdapter.getOrg(user.getCompId());
            if (selfOrg != null && selfOrg.getCompCode() != null) {
                safe.put("compCode", selfOrg.getCompCode());
            }
        }
        return safe;
    }

    public record SearchRequest(String resourceCode, Map<String, Object> params, Integer pageNum,
                                Integer pageNo, Integer page, Integer pageSize) {}
    public record TemplateQueryRequest(Long tmplVersionGid, Long taskGid, Long dataVersionGid,
                                       Map<String, Object> filters, Integer pageNum, Integer pageNo,
                                       Integer page, Integer pageSize) {}

    private int resolvePageNum(Integer pageNum, Integer pageNo, Integer page) {
        if (pageNum != null) return pageNum;
        if (pageNo != null) return pageNo;
        return page == null ? 1 : page;
    }

    public record TemplateQueryResult(@JsonValue Map<String, Object> fields) {}
}
