package com.pipeline.report.module.fill;

import com.pipeline.report.common.ApiResponse;
import com.pipeline.report.common.JsonUtils;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.aggregate.UnitAggregationService;
import com.pipeline.report.module.approval.ApprovalService;
import com.pipeline.report.module.calc.CalcAndValidateService;
import com.pipeline.report.module.fetch.FetchExecutionService;
import com.pipeline.report.module.job.AsyncJobService;
import com.pipeline.report.module.query.QueryReportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

@Slf4j
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class MaterialController {

    private final MaterialFillService fillService;
    private final ApprovalService approvalService;
    private final CalcAndValidateService calcService;
    private final FetchExecutionService fetchService;
    private final UnitAggregationService aggregationService;
    private final QueryReportService queryReportService;
    private final AsyncJobService asyncJobService;

    @GetMapping("/materials")
    public ApiResponse<Map<String, Object>> listMaterials(
            @RequestParam Long taskGid,
            @RequestParam Long dataVersionGid,
            @RequestParam(required = false) List<String> compIds,
            @RequestParam(defaultValue = "false") boolean excludeQuery) {
        return ApiResponse.ok(fillService.listMaterials(taskGid, dataVersionGid, compIds, excludeQuery));
    }

    /**
     * 查询类资料穿透后的只读查询接口（支持单单位、页内多单位、动态条件与分页）。
     */
    @PostMapping("/materials/{relUnitGid}/query")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> queryMaterial(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) Map<String, Object> req) {
        Map<String, Object> body = req != null ? req : Map.of();
        String blockKey = body.get("blockKey") != null ? body.get("blockKey").toString() : null;
        List<String> compIds = body.get("compIds") instanceof List<?> list
                ? list.stream().map(Object::toString).toList() : null;
        Map<String, Object> filters = (Map<String, Object>) body.getOrDefault("filters", Map.of());
        int pageNum = body.get("pageNum") != null ? Integer.parseInt(body.get("pageNum").toString())
                : (body.get("pageNo") != null ? Integer.parseInt(body.get("pageNo").toString())
                : (body.get("page") != null ? Integer.parseInt(body.get("page").toString()) : 1));
        int rawPageSize = body.get("pageSize") != null ? Integer.parseInt(body.get("pageSize").toString()) : 20;
        int pageSize = Math.max(1, Math.min(rawPageSize, 500));
        // 对外查询接口固定 includeAllRows=false，全量行仅限服务端内部导出通道使用，防 OOM
        return ApiResponse.ok(queryReportService.executeMaterialQuery(relUnitGid, blockKey, compIds, filters, pageNum, pageSize, false));
    }

    /**
     * 查询类资料全量 CSV 受控导出（封堵 P0-02 静默少行）：复用管辖单位过滤/多单位开关/筛选，边拉取边写临时文件并实时计数，
     * 超限在发送响应头前抛出 VALIDATION_ERROR（HTTP 400）；未超限经 StreamingResponseBody 流式写出 UTF-8 BOM CSV 并在 finally 删除临时文件。
     */
    // @feature query-material
    @PostMapping("/materials/{relUnitGid}/query/export-csv")
    @SuppressWarnings("unchecked")
    public ResponseEntity<StreamingResponseBody> exportQueryCsv(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) Map<String, Object> req) {
        Map<String, Object> body = req != null ? req : Map.of();
        String blockKey = body.get("blockKey") != null ? body.get("blockKey").toString() : null;
        List<String> compIds = body.get("compIds") instanceof List<?> list
                ? list.stream().map(Object::toString).toList() : null;
        Map<String, Object> filters = (Map<String, Object>) body.getOrDefault("filters", Map.of());
        Path temp = queryReportService.exportQueryCsvToTempFile(relUnitGid, blockKey, compIds, filters);
        String encoded = URLEncoder.encode("query_report_" + relUnitGid + ".csv", StandardCharsets.UTF_8);
        StreamingResponseBody stream = outputStream -> {
            try (InputStream in = Files.newInputStream(temp)) {
                in.transferTo(outputStream);
            } finally {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                }
            }
        };
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(stream);
    }

    @GetMapping("/materials/{relUnitGid}")
    public ApiResponse<Map<String, Object>> getMaterial(
            @PathVariable Long relUnitGid,
            @RequestParam(required = false) String blockKey,
            @RequestParam(required = false) String periodKey,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(required = false) Integer page,
            @RequestParam(defaultValue = "100") int pageSize) {
        int effPageNum = pageNum != null ? pageNum : (page != null ? page : 1);
        int safePageSize = Math.max(1, Math.min(pageSize, 10000));
        return ApiResponse.ok(fillService.getMaterialDetail(relUnitGid, blockKey, periodKey, effPageNum, safePageSize));
    }

    @GetMapping("/materials/{relUnitGid}/all-blocks")
    public ApiResponse<Map<String, Object>> getAllBlocks(
            @PathVariable Long relUnitGid,
            @RequestParam(required = false) String periodKey) {
        return ApiResponse.ok(fillService.getAllBlocksPreview(relUnitGid, periodKey));
    }

    @GetMapping("/materials/{relUnitGid}/multi-org-data")
    public ApiResponse<Map<String, Object>> getMultiOrgData(
            @PathVariable Long relUnitGid,
            @RequestParam String blockKey,
            @RequestParam(required = false) String periodKey,
            @RequestParam(required = false) List<String> compIds,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String filtersJson) {
        Integer safePageSize = pageSize != null ? Math.max(1, Math.min(pageSize, 10000)) : null;
        return ApiResponse.ok(fillService.getMultiOrgBlockData(relUnitGid, blockKey, periodKey, compIds,
                JsonUtils.parseFilters(filtersJson), pageNum, safePageSize));
    }

    @PostMapping("/materials/{relUnitGid}/review-copied-aggregation")
    public ApiResponse<Map<String, Object>> reviewCopiedAggregation(@PathVariable Long relUnitGid) {
        return ApiResponse.ok(fillService.reviewCopiedAggregation(relUnitGid));
    }

    @GetMapping("/materials/{relUnitGid}/aggregate/candidates")
    public ApiResponse<Map<String, Object>> listAggregateCandidates(
            @PathVariable Long relUnitGid,
            @RequestParam(required = false) String blockKey) {
        return ApiResponse.ok(aggregationService.listAggregationCandidates(relUnitGid, blockKey));
    }

    @PatchMapping("/materials/{relUnitGid}/blocks/{blockKey}")
    public ApiResponse<Map<String, Object>> saveBlock(
            @PathVariable Long relUnitGid,
            @PathVariable String blockKey,
            @RequestBody Map<String, Object> req) {
        return ApiResponse.ok(fillService.saveBlockData(relUnitGid, blockKey, req));
    }

    // @feature fill-workspace @rule AT73
    @PatchMapping("/materials/{relUnitGid}/blocks/{blockKey}/multi-org-save")
    public ApiResponse<Map<String, Object>> saveMultiOrgBlock(
            @PathVariable Long relUnitGid,
            @PathVariable String blockKey,
            @RequestBody Map<String, Object> req) {
        return ApiResponse.ok(fillService.saveMultiOrgBlockData(relUnitGid, blockKey, req));
    }

    @PostMapping("/materials/{relUnitGid}/business-state")
    public ApiResponse<Map<String, Object>> setBusinessState(
            @PathVariable Long relUnitGid,
            @RequestBody Map<String, Object> req) {
        String state = req.get("businessState").toString();
        Integer expRev = req.get("expectedDataRev") != null ? Integer.parseInt(req.get("expectedDataRev").toString()) : null;
        return ApiResponse.ok(fillService.setBusinessState(relUnitGid, state, expRev));
    }

    @PostMapping("/materials/{relUnitGid}/freeze")
    public ApiResponse<Map<String, Object>> freeze(@PathVariable Long relUnitGid) {
        return ApiResponse.ok(fillService.setSingleFreeze(relUnitGid, true));
    }

    @PostMapping("/materials/{relUnitGid}/unfreeze")
    public ApiResponse<Map<String, Object>> unfreeze(@PathVariable Long relUnitGid) {
        return ApiResponse.ok(fillService.setSingleFreeze(relUnitGid, false));
    }

    @PostMapping("/materials/{relUnitGid}/reopen")
    public ApiResponse<Map<String, Object>> reopen(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) Map<String, Object> req) {
        String reason = req != null && req.get("reason") != null ? req.get("reason").toString() : null;
        return ApiResponse.ok(fillService.reopenCompleted(relUnitGid, reason));
    }

    @PostMapping("/materials/{relUnitGid}/calculate")
    public ApiResponse<Map<String, Object>> calculate(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) Map<String, Object> req) {
        String blockKey = req != null && req.get("blockKey") != null ? req.get("blockKey").toString() : null;
        String periodKey = req != null && req.get("periodKey") != null ? req.get("periodKey").toString() : "TASK_PERIOD";
        Integer expDataRev = req != null && req.get("expectedDataRev") != null ? Integer.parseInt(req.get("expectedDataRev").toString()) : null;
        boolean force = req != null && Boolean.TRUE.equals(req.get("forceOverwriteManual"));
        return ApiResponse.ok(calcService.executeCalculate(relUnitGid, blockKey, periodKey, null, force, expDataRev));
    }

    @PostMapping("/materials/{relUnitGid}/validate")
    public ApiResponse<Map<String, Object>> validate(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) Map<String, Object> req) {
        String periodKey = req != null && req.get("periodKey") != null ? req.get("periodKey").toString() : "TASK_PERIOD";
        return ApiResponse.ok(calcService.validateMaterial(relUnitGid, periodKey));
    }

    /** 分页联查校验不通过规则涉及的来源报表与下级明细数据（AT78）。 */
    // @feature calc-validate @rule AT78
    @PostMapping("/materials/{relUnitGid}/validate/source-preview")
    public ApiResponse<Map<String, Object>> previewValidationSource(
            @PathVariable Long relUnitGid,
            @RequestBody Map<String, Object> req) {
        return ApiResponse.ok(calcService.previewValidationSource(relUnitGid, req));
    }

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
            long jobGid = asyncJobService.createJob(((Number) preview.get("taskGid")).longValue(), relUnitGid,
                    "FETCH_COMMIT", sourceRows, Map.of("execGid", execGid, "blockKey", blockKey, "periodKey", String.valueOf(preview.get("rowPeriodKey"))));
            asyncJobService.runAsync(jobGid, UserContext.require(), () -> fetchService.commitFetch(execGid, requestId));
            preview.put("status", "ASYNC");
            preview.put("asyncJobGid", jobGid);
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

    @PostMapping("/materials/{relUnitGid}/submit")
    public ApiResponse<Map<String, Object>> submit(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) Map<String, Object> req) {
        String basis = req != null && req.get("reportBasis") != null ? req.get("reportBasis").toString() : "MANAGEMENT";
        Integer expRev = req != null && req.get("expectedDataRev") != null ? Integer.parseInt(req.get("expectedDataRev").toString()) : null;
        String reqId = req != null && req.get("requestId") != null ? req.get("requestId").toString() : null;
        boolean hasData = fillService.hasAnyBusinessData(relUnitGid);
        return ApiResponse.ok(approvalService.submit(relUnitGid, basis, expRev, hasData, reqId));
    }

    @PostMapping("/materials/{relUnitGid}/review")
    public ApiResponse<Map<String, Object>> review(
            @PathVariable Long relUnitGid,
            @RequestBody Map<String, Object> req) {
        String actionType = req.get("actionType").toString();
        String reason = req.get("reason") != null ? req.get("reason").toString() : null;
        String expectedNode = req.get("expectedNode") != null ? req.get("expectedNode").toString() : null;
        String requestId = req.get("requestId") != null ? req.get("requestId").toString() : null;
        return ApiResponse.ok(approvalService.review(relUnitGid, actionType, reason, expectedNode, requestId));
    }

    @PostMapping("/materials/{relUnitGid}/withdraw")
    public ApiResponse<Map<String, Object>> withdraw(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) Map<String, Object> req) {
        String requestId = req != null && req.get("requestId") != null ? req.get("requestId").toString() : null;
        return ApiResponse.ok(approvalService.withdraw(relUnitGid, requestId));
    }

    @GetMapping("/materials/{relUnitGid}/approval-history")
    public ApiResponse<List<Map<String, Object>>> approvalHistory(@PathVariable Long relUnitGid) {
        return ApiResponse.ok(approvalService.listApprovalHistory(relUnitGid));
    }

    /**
     * 批量提报 / 批量审核（A13 / Q15：按资料去重，逐实例独立原子提交，返回成功与失败逐项明细）。
     */
    @PostMapping("/materials/batch-review")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> batchReview(@RequestBody Map<String, Object> req) {
        List<Object> rawIds = (List<Object>) req.getOrDefault("relUnitGids", List.of());
        String actionType = req.get("actionType").toString();
        String reason = req.get("reason") != null ? req.get("reason").toString() : null;
        Set<Long> uniqueIds = new LinkedHashSet<>();
        for (Object o : rawIds) uniqueIds.add(Long.parseLong(o.toString()));

        List<Map<String, Object>> succeeded = new ArrayList<>();
        List<Map<String, Object>> failed = new ArrayList<>();
        for (Long id : uniqueIds) {
            try {
                succeeded.add(approvalService.review(id, actionType, reason, null, null));
            } catch (BizException be) {
                failed.add(Map.of("relUnitGid", id, "code", be.getCode(), "message", be.getMessage()));
            }
        }
        return ApiResponse.ok(Map.of("total", uniqueIds.size(), "succeeded", succeeded, "failed", failed));
    }

    /**
     * 批量整表提报（F-02：逐资料原子提报，返回成功/失败逐项明细）。
     */
    @PostMapping("/materials/batch-submit")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> batchSubmit(@RequestBody Map<String, Object> req) {
        List<Object> rawIds = (List<Object>) req.getOrDefault("relUnitGids", List.of());
        String basis = req.get("reportBasis") != null ? req.get("reportBasis").toString() : "MANAGEMENT";
        Set<Long> uniqueIds = new LinkedHashSet<>();
        for (Object o : rawIds) uniqueIds.add(Long.parseLong(o.toString()));

        List<Map<String, Object>> results = new ArrayList<>();
        int ok = 0;
        for (Long id : uniqueIds) {
            try {
                boolean hasData = fillService.hasAnyBusinessData(id);
                approvalService.submit(id, basis, null, hasData, null);
                results.add(Map.of("relUnitGid", id, "success", true, "message", "整张资料提报成功"));
                ok++;
            } catch (BizException be) {
                results.add(Map.of("relUnitGid", id, "success", false, "message", be.getMessage()));
            } catch (Exception ex) {
                log.error("Batch submit failed for relUnitGid={}", id, ex);
                results.add(Map.of("relUnitGid", id, "success", false, "message", "提报发生内部异常，请联系管理员"));
            }
        }
        return ApiResponse.ok(Map.of("total", uniqueIds.size(), "successCount", ok, "failCount", uniqueIds.size() - ok, "results", results));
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
