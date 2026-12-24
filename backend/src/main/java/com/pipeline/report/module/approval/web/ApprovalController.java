package com.pipeline.report.module.approval.web;

import com.pipeline.report.common.ApiResponse;
import com.pipeline.report.module.approval.application.ApprovalUseCase;
import com.pipeline.report.module.approval.application.ReopenMaterialUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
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
    public ApiResponse<Map<String, Object>> submit(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) Map<String, Object> req) {
        String basis = req != null && req.get("reportBasis") != null ? req.get("reportBasis").toString() : "MANAGEMENT";
        Integer expRev = req != null && req.get("expectedDataRev") != null
                ? Integer.parseInt(req.get("expectedDataRev").toString()) : null;
        String reqId = req != null && req.get("requestId") != null ? req.get("requestId").toString() : null;
        return ApiResponse.ok(approvalUseCase.submit(relUnitGid, basis, expRev, reqId));
    }

    // @feature approval @rule A05
    @PostMapping("/materials/{relUnitGid}/review")
    public ApiResponse<Map<String, Object>> review(
            @PathVariable Long relUnitGid,
            @RequestBody Map<String, Object> req) {
        String actionType = req.get("actionType").toString();
        String reason = req.get("reason") != null ? req.get("reason").toString() : null;
        String expectedNode = req.get("expectedNode") != null ? req.get("expectedNode").toString() : null;
        String requestId = req.get("requestId") != null ? req.get("requestId").toString() : null;
        return ApiResponse.ok(approvalUseCase.review(relUnitGid, actionType, reason, expectedNode, requestId));
    }

    // @feature approval @rule A13
    @PostMapping("/materials/{relUnitGid}/withdraw")
    public ApiResponse<Map<String, Object>> withdraw(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) Map<String, Object> req) {
        String requestId = req != null && req.get("requestId") != null ? req.get("requestId").toString() : null;
        return ApiResponse.ok(approvalUseCase.withdraw(relUnitGid, requestId));
    }

    // @feature approval @rule A01
    @GetMapping("/materials/{relUnitGid}/approval-history")
    public ApiResponse<List<Map<String, Object>>> approvalHistory(@PathVariable Long relUnitGid) {
        return ApiResponse.ok(approvalUseCase.listApprovalHistory(relUnitGid));
    }

    // @feature approval @rule A12
    @PostMapping("/materials/{relUnitGid}/reopen")
    public ApiResponse<Map<String, Object>> reopen(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) Map<String, Object> req) {
        String reason = req != null && req.get("reason") != null ? req.get("reason").toString() : null;
        return ApiResponse.ok(reopenMaterialUseCase.reopenCompleted(relUnitGid, reason));
    }

    /** 批量审核（A13 / Q15：按资料去重，逐实例独立原子提交，返回成功与失败逐项明细）。 */
    // @feature approval @rule A13
    @PostMapping("/materials/batch-review")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> batchReview(@RequestBody Map<String, Object> req) {
        List<Long> ids = parseRelUnitGids((List<Object>) req.getOrDefault("relUnitGids", List.of()));
        String actionType = req.get("actionType").toString();
        String reason = req.get("reason") != null ? req.get("reason").toString() : null;
        return ApiResponse.ok(approvalUseCase.batchReview(ids, actionType, reason));
    }

    /** 批量整表提报（F-02：逐资料原子提报，返回成功/失败逐项明细）。 */
    // @feature approval @rule A13
    @PostMapping("/materials/batch-submit")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> batchSubmit(@RequestBody Map<String, Object> req) {
        List<Long> ids = parseRelUnitGids((List<Object>) req.getOrDefault("relUnitGids", List.of()));
        String basis = req.get("reportBasis") != null ? req.get("reportBasis").toString() : "MANAGEMENT";
        return ApiResponse.ok(approvalUseCase.batchSubmit(ids, basis));
    }

    private List<Long> parseRelUnitGids(List<Object> rawIds) {
        List<Long> ids = new ArrayList<>(rawIds.size());
        for (Object o : rawIds) {
            ids.add(Long.parseLong(o.toString()));
        }
        return ids;
    }
}
