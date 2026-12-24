package com.pipeline.report.module.fetch.web;

import com.pipeline.report.common.ApiResponse;
import com.pipeline.report.common.BizException;
import com.pipeline.report.kernel.asyncjob.AsyncJobRepository;
import com.pipeline.report.kernel.asyncjob.AsyncTaskDispatcher;
import com.pipeline.report.kernel.asyncjob.JobContext;
import com.pipeline.report.module.fetch.FetchExecutionService;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 外部接口取数执行控制器（承接原 MaterialController 的取数预检/提交/批量取数端点，URL 100% 兼容，严守 ARCH-05）。
 */
// @feature fetch @rule AT84
@Slf4j
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class FetchExecutionController {

    private final FetchExecutionService fetchService;
    private final AsyncJobRepository asyncJobRepository;
    private final AsyncTaskDispatcher asyncTaskDispatcher;

    /** 预检并暂存外部接口取数结果（AT79：规则缺省回退默认规则或方案锁定规则）。 */
    // @feature fetch @rule AT84
    @PostMapping("/materials/{relUnitGid}/fetch/preview")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> previewFetch(
            @PathVariable Long relUnitGid,
            @RequestBody Map<String, Object> req) {
        if (req == null || req.get("blockKey") == null || req.get("blockKey").toString().isBlank()) {
            throw new BizException("VALIDATION_ERROR", "取数预检必须指定 blockKey");
        }
        String blockKey = req.get("blockKey").toString().trim();
        // 工作台不再选择规则：planKey 可省略，由方案锁定规则或块默认规则解析
        String planKey = req.get("planKey") != null && !req.get("planKey").toString().isBlank()
                ? req.get("planKey").toString().trim() : null;
        String periodKey = req.get("periodKey") != null ? req.get("periodKey").toString() : null;
        Map<String, Object> params = (Map<String, Object>) req.getOrDefault("params", Map.of());
        String resourceCode = req.get("resourceCode") != null ? req.get("resourceCode").toString() : null;
        Map<String, Object> preview = fetchService.previewFetch(relUnitGid, blockKey, planKey, periodKey, params, resourceCode);
        // CR-010 K23：维度块预览后确认；明细块直接原子提交，超过 5000 行转异步作业
        boolean directCommit = Boolean.TRUE.equals(req.get("directCommit")) && "DETAIL".equals(preview.get("tableType"));
        if (!directCommit) {
            return ApiResponse.ok(preview);
        }
        long execGid = ((Number) preview.get("execGid")).longValue();
        String requestId = req.get("requestId") != null ? req.get("requestId").toString() : "DIRECT-" + execGid;
        int sourceRows = preview.get("sourceRowCount") != null ? ((Number) preview.get("sourceRowCount")).intValue() : 0;
        if (sourceRows > 5000) {
            CurrentUser actor = UserContext.require();
            JobContext job = asyncJobRepository.create(((Number) preview.get("taskGid")).longValue(), relUnitGid,
                    "FETCH_COMMIT", sourceRows,
                    Map.of("execGid", execGid, "blockKey", blockKey, "periodKey", String.valueOf(preview.get("rowPeriodKey"))),
                    actor);
            asyncTaskDispatcher.runAsync(job.jobGid(), actor, () -> fetchService.commitFetch(execGid, requestId));
            preview.put("status", "ASYNC");
            preview.put("asyncJobGid", job.jobGid());
        } else {
            Map<String, Object> committed = fetchService.commitFetch(execGid, requestId);
            preview.put("status", "COMMITTED");
            preview.put("saveResult", committed.get("saveResult"));
        }
        return ApiResponse.ok(preview);
    }

    @PostMapping("/executions/{execGid}/commit")
    public ApiResponse<Map<String, Object>> commitFetch(
            @PathVariable Long execGid,
            @RequestBody(required = false) Map<String, Object> req) {
        String requestId = req != null && req.get("requestId") != null ? req.get("requestId").toString() : null;
        return ApiResponse.ok(fetchService.commitFetch(execGid, requestId));
    }

    /**
     * 批量接口取数（F-02：按用户选择的每块方案逐块预检并提交，返回逐块结果）。
     */
    @PostMapping("/materials/batch-fetch")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> batchFetch(@RequestBody Map<String, Object> req) {
        List<Map<String, Object>> items = (List<Map<String, Object>>) req.getOrDefault("items", List.of());
        List<Map<String, Object>> results = new ArrayList<>();
        int ok = 0;
        for (Map<String, Object> it : items) {
            Long relUnitGid = Long.parseLong(it.get("relUnitGid").toString());
            String blockKey = String.valueOf(it.get("blockKey"));
            String blockName = String.valueOf(it.getOrDefault("blockName", blockKey));
            String materialName = String.valueOf(it.getOrDefault("materialName", String.valueOf(relUnitGid)));
            String planKey = it.get("planKey") != null && !it.get("planKey").toString().isBlank()
                    ? it.get("planKey").toString() : null;
            try {
                String resourceCode = it.get("resourceCode") != null ? it.get("resourceCode").toString() : null;
                Map<String, Object> preview = fetchService.previewFetch(relUnitGid, blockKey, planKey, null, Map.of(), resourceCode);
                Long execGid = ((Number) preview.get("execGid")).longValue();
                fetchService.commitFetch(execGid, null);
                results.add(Map.of("relUnitGid", relUnitGid, "materialName", materialName, "blockName", blockName, "success", true,
                        "message", "取数成功（新增 " + preview.get("insertCount") + " / 更新 " + preview.get("updateCount") + "）"));
                ok++;
            } catch (BizException be) {
                results.add(Map.of("relUnitGid", relUnitGid, "materialName", materialName, "blockName", blockName, "success", false,
                        "message", be.getMessage()));
            } catch (Exception ex) {
                log.error("Batch fetch failed for relUnitGid={}, blockKey={}", relUnitGid, blockKey, ex);
                results.add(Map.of("relUnitGid", relUnitGid, "materialName", materialName, "blockName", blockName, "success", false,
                        "message", "取数发生内部异常，请联系管理员"));
            }
        }
        return ApiResponse.ok(Map.of("total", items.size(), "successCount", ok, "results", results));
    }
}
