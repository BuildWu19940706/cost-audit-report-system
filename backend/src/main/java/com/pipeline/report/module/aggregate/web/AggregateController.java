package com.pipeline.report.module.aggregate.web;

import com.pipeline.report.module.aggregate.application.*;
import com.pipeline.report.module.aggregate.application.AggregateResults.*;
import com.pipeline.report.shared.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

// @feature aggregate
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class AggregateController {
    private final AggregateCandidateUseCase candidates;
    private final AggregatePreviewUseCase previews;
    private final ExecuteAggregateUseCase executions;

    public record PreviewRequest(String blockKey, String periodKey, List<String> selectedCompIds) {}
    public record ExecuteRequest(String blockKey, String periodKey, List<String> selectedCompIds,
                                 Boolean allowIncomplete, String requestId) {}

    @GetMapping("/materials/{relUnitGid}/aggregate/candidates")
    public ApiResponse<Candidates> listAggregateCandidates(
            @PathVariable Long relUnitGid, @RequestParam(required = false) String blockKey) {
        return ApiResponse.ok(candidates.listAggregationCandidates(relUnitGid, blockKey));
    }

    @PostMapping("/materials/{relUnitGid}/aggregate/preview")
    public ApiResponse<Preview> previewAggregate(@PathVariable Long relUnitGid, @RequestBody PreviewRequest req) {
        return ApiResponse.ok(previews.previewAggregate(relUnitGid, req.blockKey(), req.periodKey(), req.selectedCompIds()));
    }

    @PostMapping("/materials/{relUnitGid}/aggregate/execute")
    public ApiResponse<Execution> executeAggregate(@PathVariable Long relUnitGid, @RequestBody ExecuteRequest req) {
        return ApiResponse.ok(executions.executeAggregate(relUnitGid, req.blockKey(), req.periodKey(),
                req.selectedCompIds(), Boolean.TRUE.equals(req.allowIncomplete()), req.requestId()));
    }
}
