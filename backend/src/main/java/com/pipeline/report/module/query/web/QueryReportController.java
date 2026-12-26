package com.pipeline.report.module.query.web;

import com.fasterxml.jackson.annotation.JsonValue;
import com.pipeline.report.adapter.port.FetchPageResponse;
import com.pipeline.report.module.query.application.QueryReportService;
import com.pipeline.report.shared.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * 动态查询报表控制器（承接原 JobAndAuditController 的 /query-reports/* 端点，严守 ARCH-05 零 SQL/零事务）。
 */
// @feature query-material @rule M11 @rule AT102
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class QueryReportController {

    private final QueryReportService queryReportService;

    /**
     * 查询报表直查接口（强制校验 compId/compCode 与 compIds/compCodes 集合权限，并复核返回行单位归属）。
     */
    @PostMapping("/query-reports/search")
    public ApiResponse<FetchPageResponse> searchQueryReport(@RequestBody SearchRequest req) {
        int pageNum = Math.max(1, resolvePageNum(req.pageNum(), req.pageNo(), req.page()));
        int rawPageSize = req.pageSize() != null ? req.pageSize() : 20;
        int pageSize = Math.max(1, Math.min(rawPageSize, 500));
        return ApiResponse.ok(queryReportService.searchDirect(req.resourceCode(), req.params(), pageNum, pageSize));
    }

    /**
     * 模板驱动的动态查询报表执行（支持多单位 compIds、联合分页与行级授权复核）。
     */
    @PostMapping("/query-reports/execute-template")
    public ApiResponse<TemplateQueryResult> executeQueryTemplate(
            @RequestBody TemplateQueryRequest req) {
        Long tmplVersionGid = req.tmplVersionGid();
        Map<String, Object> filters = req.filters() == null ? Map.of() : req.filters();
        int pageNum = Math.max(1, resolvePageNum(req.pageNum(), req.pageNo(), req.page()));
        int rawPageSize = req.pageSize() != null ? req.pageSize() : 20;
        int pageSize = Math.max(1, Math.min(rawPageSize, 500));
        return ApiResponse.ok(new TemplateQueryResult(queryReportService.executeTemplateQuery(
                tmplVersionGid, req.taskGid(), req.dataVersionGid(), req.compIds(), filters, pageNum, pageSize, false)));
    }

    public record SearchRequest(String resourceCode, Map<String, Object> params, Integer pageNum,
                                Integer pageNo, Integer page, Integer pageSize) {}
    public record TemplateQueryRequest(Long tmplVersionGid, Long taskGid, Long dataVersionGid,
                                       List<String> compIds, Map<String, Object> filters, Integer pageNum,
                                       Integer pageNo, Integer page, Integer pageSize) {}

    private int resolvePageNum(Integer pageNum, Integer pageNo, Integer page) {
        if (pageNum != null) return pageNum;
        if (pageNo != null) return pageNo;
        return page == null ? 1 : page;
    }

    public record TemplateQueryResult(@JsonValue Map<String, Object> fields) {}
}
