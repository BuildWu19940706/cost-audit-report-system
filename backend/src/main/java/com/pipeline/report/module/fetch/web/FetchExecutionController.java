package com.pipeline.report.module.fetch.web;

import com.fasterxml.jackson.annotation.JsonValue;

import com.pipeline.report.shared.api.ApiResponse;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.module.fetch.application.BatchFetchUseCase;
import com.pipeline.report.module.fetch.application.BatchFetchUseCase.BatchFetchItem;
import com.pipeline.report.module.fetch.application.FetchCommitUseCase;
import com.pipeline.report.module.fetch.application.FetchCommitUseCase.DispatchOutcome;
import com.pipeline.report.module.fetch.application.FetchPreviewUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 外部接口取数执行控制器（承接原 MaterialController 的取数预检/提交/批量取数端点，URL 100% 兼容，严守 ARCH-05）。
 */
// @feature fetch @rule AT84
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class FetchExecutionController {

    private final FetchPreviewUseCase fetchPreviewUseCase;
    private final FetchCommitUseCase fetchCommitUseCase;
    private final BatchFetchUseCase batchFetchUseCase;

    public record PreviewFetchRequest(
            String blockKey,
            String planKey,
            String periodKey,
            Map<String, Object> params,
            String resourceCode,
            Boolean directCommit,
            String requestId
    ) {}

    public record CommitFetchRequest(String requestId) {}

    public record BatchFetchItemRequest(
            Long relUnitGid,
            String blockKey,
            String blockName,
            String materialName,
            String planKey,
            String periodKey,
            String resourceCode,
            Map<String, Object> params
    ) {}

    public record BatchFetchRequest(
            String periodKey,
            List<BatchFetchItemRequest> items
    ) {}

    /** 预检并暂存外部接口取数结果（AT79：规则缺省回退默认规则或方案锁定规则；明细直存按阈值自动同步/异步提交）。 */
    // @feature fetch @rule AT84
    @PostMapping("/materials/{relUnitGid}/fetch/preview")
    public ApiResponse<FetchPreview> previewFetch(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) PreviewFetchRequest req) {
        if (req == null || req.blockKey() == null || req.blockKey().isBlank()) {
            throw new BizException("VALIDATION_ERROR", "取数预检必须指定 blockKey");
        }
        String blockKey = req.blockKey().trim();
        String planKey = req.planKey() != null && !req.planKey().isBlank() ? req.planKey().trim() : null;
        String periodKey = req.periodKey();
        Map<String, Object> params = req.params() != null ? req.params() : Map.of();
        String resourceCode = req.resourceCode();

        Map<String, Object> preview = fetchPreviewUseCase.previewFetch(
                relUnitGid, blockKey, planKey, periodKey, params, resourceCode);

        // CR-010 K23：维度块预览后确认；明细块直存经 AsyncTaskDispatcher 按阈值自动分流同步/异步
        boolean directCommit = Boolean.TRUE.equals(req.directCommit()) && "DETAIL".equals(preview.get("tableType"));
        if (!directCommit) {
            return ApiResponse.ok(new FetchPreview(preview));
        }
        long execGid = ((Number) preview.get("execGid")).longValue();
        long taskGid = ((Number) preview.get("taskGid")).longValue();
        String requestId = req.requestId() != null ? req.requestId() : "DIRECT-" + execGid;
        int sourceRows = preview.get("sourceRowCount") != null ? ((Number) preview.get("sourceRowCount")).intValue() : 0;

        DispatchOutcome outcome = fetchCommitUseCase.dispatchCommit(taskGid, relUnitGid, execGid, sourceRows, requestId);
        preview.put("status", outcome.status());
        if (outcome.asyncJobGid() != null) {
            preview.put("asyncJobGid", outcome.asyncJobGid());
        } else {
            preview.put("saveResult", outcome.saveResult());
        }
        return ApiResponse.ok(new FetchPreview(preview));
    }

    @PostMapping("/executions/{execGid}/commit")
    public ApiResponse<FetchCommitResult> commitFetch(
            @PathVariable Long execGid,
            @RequestBody(required = false) CommitFetchRequest req) {
        String requestId = req != null ? req.requestId() : null;
        return ApiResponse.ok(FetchCommitResult.from(fetchCommitUseCase.commitFetch(execGid, requestId)));
    }

    /**
     * 批量接口取数（P1-03：接收并透传 periodKey，按块预检并经阈值调度提交，逐项返回状态与作业号）。
     */
    // @feature fetch @rule AT84
    @PostMapping("/materials/batch-fetch")
    public ApiResponse<BatchFetchResult> batchFetch(@RequestBody(required = false) BatchFetchRequest req) {
        String defaultPeriodKey = req != null ? req.periodKey() : null;
        List<BatchFetchItem> items = req == null || req.items() == null
                ? List.of()
                : req.items().stream()
                .map(it -> new BatchFetchItem(
                        it.relUnitGid(),
                        it.blockKey(),
                        it.blockName(),
                        it.materialName(),
                        it.planKey(),
                        it.periodKey(),
                        it.resourceCode(),
                        it.params()
                ))
                .toList();
        return ApiResponse.ok(BatchFetchResult.from(batchFetchUseCase.executeBatch(defaultPeriodKey, items)));
    }

    public record FetchPreview(@JsonValue Map<String, Object> fields) {}

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record FetchCommitResult(Long execGid, String status, Boolean idempotent, Object saveResult) {
        static FetchCommitResult from(Map<String, Object> data) {
            return new FetchCommitResult(
                    (Long) data.get("execGid"), (String) data.get("status"),
                    (Boolean) data.get("idempotent"), data.get("saveResult"));
        }
    }

    public record BatchFetchResult(int total, int successCount, List<?> results) {
        static BatchFetchResult from(Map<String, Object> data) {
            return new BatchFetchResult(
                    (int) data.get("total"), (int) data.get("successCount"),
                    (List<?>) data.get("results"));
        }
    }
}
