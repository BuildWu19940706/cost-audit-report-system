package com.pipeline.report.module.approval.web;

import com.pipeline.report.shared.api.ApiResponse;
import com.pipeline.report.module.approval.application.ApprovalUseCase;
import com.pipeline.report.module.approval.application.ReopenMaterialUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.pipeline.report.module.approval.facade.ApprovalQualification;
import java.util.List;
import java.util.Map;

/**
 * 审批域 Web 控制器：承接原 MaterialController 的 7 个审批端点，URL / HTTP 方法 / 入出参 100% 兼容。
 * 严守 ARCH-05：零 SQL、零事务、零 Mock 依赖。
 */
// @feature approval @rule A01
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ApprovalController {

    private final ApprovalUseCase approvalUseCase;
    private final ReopenMaterialUseCase reopenMaterialUseCase;

    // @feature approval @rule AT65
    @PostMapping("/materials/{relUnitGid}/submit")
    public ApiResponse<ActionResult> submit(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) SubmitRequest req) {
        String basis = req == null || req.reportBasis() == null ? "MANAGEMENT" : req.reportBasis();
        return ApiResponse.ok(ActionResult.from(approvalUseCase.submit(relUnitGid, basis,
                req == null ? null : req.expectedDataRev(), req == null ? null : req.requestId())));
    }

    // @feature approval @rule A05
    @PostMapping("/materials/{relUnitGid}/review")
    public ApiResponse<ActionResult> review(
            @PathVariable Long relUnitGid,
            @RequestBody ReviewRequest req) {
        return ApiResponse.ok(ActionResult.from(approvalUseCase.review(relUnitGid, req.actionType(),
                req.reason(), req.expectedNode(), req.requestId())));
    }

    // @feature approval @rule A13
    @PostMapping("/materials/{relUnitGid}/withdraw")
    public ApiResponse<ActionResult> withdraw(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) WithdrawRequest req) {
        return ApiResponse.ok(ActionResult.from(approvalUseCase.withdraw(relUnitGid,
                req == null ? null : req.requestId())));
    }

    // @feature approval @rule A01
    @GetMapping("/materials/{relUnitGid}/approval-history")
    public ApiResponse<List<Map<String, Object>>> approvalHistory(@PathVariable Long relUnitGid) {
        return ApiResponse.ok(approvalUseCase.listApprovalHistory(relUnitGid));
    }

    // @feature approval @rule A12
    @PostMapping("/materials/{relUnitGid}/reopen")
    public ApiResponse<ReopenResult> reopen(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) ReopenRequest req) {
        var result = reopenMaterialUseCase.reopenCompleted(relUnitGid, req == null ? null : req.reason());
        return ApiResponse.ok(new ReopenResult((Long) result.get("relUnitGid"), (boolean) result.get("effectiveFrozen"),
                (boolean) result.get("freezeOverride"), (String) result.get("processNode"),
                (Long) result.get("newRoundGid"), (String) result.get("reason")));
    }

    /** 批量审核（A13 / Q15：按资料去重，逐实例独立原子提交，返回成功与失败逐项明细）。 */
    // @feature approval @rule A13
    @PostMapping("/materials/batch-review")
    public ApiResponse<BatchReviewResult> batchReview(@RequestBody BatchReviewRequest req) {
        var result = approvalUseCase.batchReview(req.relUnitGids(), req.actionType(), req.reason());
        return ApiResponse.ok(new BatchReviewResult((int) result.get("total"),
                (List<?>) result.get("succeeded"), (List<?>) result.get("failed")));
    }

    /** 批量整表提报（F-02：逐资料原子提报，返回成功/失败逐项明细）。 */
    // @feature approval @rule A13
    @PostMapping("/materials/batch-submit")
    public ApiResponse<BatchSubmitResult> batchSubmit(@RequestBody BatchSubmitRequest req) {
        String basis = req.reportBasis() == null ? "MANAGEMENT" : req.reportBasis();
        var result = approvalUseCase.batchSubmit(req.relUnitGids(), basis);
        return ApiResponse.ok(new BatchSubmitResult((int) result.get("total"), (int) result.get("successCount"),
                (int) result.get("failCount"), (List<?>) result.get("results")));
    }

    public record SubmitRequest(String reportBasis, Integer expectedDataRev, String requestId) {}
    public record ReviewRequest(String actionType, String reason, String expectedNode, String requestId) {}
    public record WithdrawRequest(String requestId) {}
    public record ReopenRequest(String reason) {}
    public record BatchSubmitRequest(List<Long> relUnitGids, String reportBasis) {}
    public record BatchReviewRequest(List<Long> relUnitGids, String actionType, String reason) {}

    // 幂等回放只返回实例、节点与幂等标记，其他键保持缺省。
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActionResult(Long relUnitGid, String fromNode, String processNode, String reportBasis,
                               ApprovalQualification qualification, Boolean idempotent) {
        static ActionResult from(Map<String, Object> result) {
            return new ActionResult((Long) result.get("relUnitGid"), (String) result.get("fromNode"),
                    (String) result.get("processNode"), (String) result.get("reportBasis"),
                    (ApprovalQualification) result.get("qualification"), (Boolean) result.get("idempotent"));
        }
    }

    public record ReopenResult(Long relUnitGid, boolean effectiveFrozen, boolean freezeOverride,
                               String processNode, Long newRoundGid, String reason) {}
    public record BatchSubmitResult(int total, int successCount, int failCount, List<?> results) {}
    public record BatchReviewResult(int total, List<?> succeeded, List<?> failed) {}
}
