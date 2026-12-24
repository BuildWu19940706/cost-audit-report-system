package com.pipeline.report.module.aggregate.web;

import com.pipeline.report.common.ApiResponse;
import com.pipeline.report.module.aggregate.UnitAggregationService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 单位汇总控制器（承接原 MaterialController 的汇总候选/预检/执行端点，URL 100% 兼容，严守 ARCH-05）。
 */
// @feature aggregate
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class AggregateController {

    private final UnitAggregationService aggregationService;

    @GetMapping("/materials/{relUnitGid}/aggregate/candidates")
    public ApiResponse<Map<String, Object>> listAggregateCandidates(
            @PathVariable Long relUnitGid,
            @RequestParam(required = false) String blockKey) {
        return ApiResponse.ok(aggregationService.listAggregationCandidates(relUnitGid, blockKey));
    }

    @PostMapping("/materials/{relUnitGid}/aggregate/preview")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> previewAggregate(
            @PathVariable Long relUnitGid,
            @RequestBody Map<String, Object> req) {
        String blockKey = req.get("blockKey").toString();
        String periodKey = req.get("periodKey") != null ? req.get("periodKey").toString() : "TASK_PERIOD";
        List<String> compIds = (List<String>) req.get("selectedCompIds");
        return ApiResponse.ok(aggregationService.previewAggregate(relUnitGid, blockKey, periodKey, compIds));
    }

    @PostMapping("/materials/{relUnitGid}/aggregate/execute")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> executeAggregate(
            @PathVariable Long relUnitGid,
            @RequestBody Map<String, Object> req) {
        String blockKey = req.get("blockKey").toString();
        String periodKey = req.get("periodKey") != null ? req.get("periodKey").toString() : "TASK_PERIOD";
        List<String> compIds = (List<String>) req.get("selectedCompIds");
        boolean allowIncomplete = Boolean.TRUE.equals(req.get("allowIncomplete"));
        String requestId = req.get("requestId") != null ? req.get("requestId").toString() : null;
        return ApiResponse.ok(aggregationService.executeAggregate(relUnitGid, blockKey, periodKey, compIds, allowIncomplete, requestId));
    }
}
