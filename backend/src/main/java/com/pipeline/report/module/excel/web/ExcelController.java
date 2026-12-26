package com.pipeline.report.module.excel.web;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.pipeline.report.module.excel.application.*;
import com.pipeline.report.shared.api.ApiResponse;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.jdbc.JsonCodec;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ExcelController {

    private final ExportWorkbookUseCase exports;
    private final StageImportUseCase stage;
    private final CommitImportUseCase commit;

    public record QueryExportRequest(String blockKey, List<String> compIds, Map<String, Object> filters,
                                     Integer pageNum, Integer pageNo, Integer pageSize,
                                     String exportScope, String pageSnapshotId) {}

    public record NormalBlockExportRequest(String format, String scope, String periodKey,
                                           List<String> compIds, Map<String, Object> filters,
                                           Integer pageNum, Integer pageSize, String pageSnapshotId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PreviewResponse(Long execGid, Long relUnitGid, String periodKey, String detailImportMode,
            List<String> keyFields, boolean multiOrgUpdateOnly, int totalRows, int insertCount, int updateCount,
            int deleteCount, int unchangedCount, Integer affectedUnitCount, List<Map<String, Object>> affectedUnits,
            List<Map<String, Object>> clearedFields, List<Map<String, Object>> ignoredFields,
            List<Map<String, Object>> blocks) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CommitResponse(Long execGid, String status, Boolean idempotent, Integer totalUpserted,
                                 Integer totalDeleted, Integer affectedUnitCount, Integer dataRev) {}

    public record LegacyExportSelection(List<String> compIds) {}

    // JSON 与表单分开绑定。Optional 兼容带 JSON 请求头的空请求体，保留 consumes 对无请求头调用的区分。
    // @feature excel-io @rule AT102 @rule AT103
    @PostMapping(value = "/materials/{relUnitGid}/export", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> exportExcelJson(
            @PathVariable Long relUnitGid,
            @RequestParam(defaultValue = "TASK_PERIOD") String periodKey,
            @RequestParam(defaultValue = "STANDARD") String exportMode,
            @RequestParam(required = false) String blockKey,
            @RequestParam(required = false) List<String> compIds,
            @RequestParam(required = false) String filtersJson,
            @RequestParam(defaultValue = "false") boolean singleBlock,
            @RequestParam(defaultValue = "false") boolean blankTemplate,
            @RequestBody Optional<LegacyExportSelection> selection) {
        List<String> bodyIds = selection.map(LegacyExportSelection::compIds).orElse(null);
        if (bodyIds != null) {
            if (compIds != null && !compIds.equals(bodyIds)) {
                throw new BizException("VALIDATION_ERROR", "导出参数与请求体中的单位选择不一致");
            }
            compIds = bodyIds;
        }
        return exportExcel(relUnitGid, periodKey, exportMode, blockKey, compIds, filtersJson, singleBlock, blankTemplate);
    }

    // @feature excel-io @rule AT102 @rule AT103
    @PostMapping("/materials/{relUnitGid}/export")
    public ResponseEntity<byte[]> exportExcel(
            @PathVariable Long relUnitGid,
            @RequestParam(defaultValue = "TASK_PERIOD") String periodKey,
            @RequestParam(defaultValue = "STANDARD") String exportMode,
            @RequestParam(required = false) String blockKey,
            @RequestParam(required = false) List<String> compIds,
            @RequestParam(required = false) String filtersJson,
            @RequestParam(defaultValue = "false") boolean singleBlock,
            @RequestParam(defaultValue = "false") boolean blankTemplate) {
        if (compIds != null && compIds.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "导出单位列表不能为空");
        }
        var filters = singleBlock && compIds != null && compIds.size() > 1
                ? JsonCodec.parseFilters(filtersJson) : Map.<String, Object>of();
        return workbookResponse(exports.exportMaterial(relUnitGid, periodKey, exportMode, blockKey, compIds, filters, singleBlock, blankTemplate),
                "report_" + relUnitGid + ".xlsx");
    }

    /**
     * 数据块普通导出统一入口（ALL / FILTERED / CURRENT_PAGE × EXCEL / CSV，CR-026）。
     */
    // @feature excel-io @rule AT103 @rule AT104 @rule AT105 @rule AT106
    @PostMapping("/materials/{relUnitGid}/blocks/{blockKey}/export")
    public void exportBlockNormal(
            @PathVariable Long relUnitGid,
            @PathVariable String blockKey,
            @RequestBody(required = false) NormalBlockExportRequest req,
            HttpServletResponse response) throws IOException {
        var body = req == null
                ? new NormalBlockExportRequest("EXCEL", "ALL", "TASK_PERIOD", null, null, 1, 50, null)
                : req;
        String format = body.format() == null || body.format().isBlank() ? "EXCEL" : body.format().trim().toUpperCase(Locale.ROOT);
        try (var data = exports.openBlockExport(
                relUnitGid, blockKey, format, body.scope(), body.periodKey(),
                body.compIds(), body.filters() == null ? Map.of() : body.filters(),
                body.pageNum(), body.pageSize(), body.pageSnapshotId())) {
            boolean csv = "CSV".equals(format);
            String filename = "block_" + blockKey + "_" + relUnitGid + (csv ? ".csv" : ".xlsx");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename*=UTF-8''" + URLEncoder.encode(filename, StandardCharsets.UTF_8));
            response.setContentType(csv ? "text/csv;charset=UTF-8"
                    : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            data.transferTo(response.getOutputStream());
        }
    }

    public record MergedExportRequest(List<Long> relUnitGids, String periodKey) {}

    @PostMapping("/materials/export-merged")
    public ResponseEntity<byte[]> exportMerged(@RequestBody MergedExportRequest request) {
        return workbookResponse(exports.exportMergedPresentation(request.relUnitGids(), request.periodKey()),
                "merged_report.xlsx");
    }

    private ResponseEntity<byte[]> workbookResponse(byte[] bytes, String filename) {
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }

    @PostMapping("/materials/{relUnitGid}/query/export")
    public ResponseEntity<byte[]> exportQueryExcel(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) QueryExportRequest req) {
        var body = req == null ? new QueryExportRequest(null, null, null, null, null, null, "FILTERED", null) : req;
        Integer page = body.pageNum() == null ? body.pageNo() : body.pageNum();
        int pageNum = page == null ? 1 : Math.max(1, page);
        int size = body.pageSize() == null ? 20 : Math.max(1, Math.min(body.pageSize(), 500));
        byte[] bytes = exports.exportQueryReport(relUnitGid, body.blockKey(), body.compIds(),
                body.filters() == null ? Map.of() : body.filters(),
                body.exportScope(), pageNum, size, body.pageSnapshotId());
        return workbookResponse(bytes, "query_report_" + relUnitGid + ".xlsx");
    }

    @PostMapping(value = "/materials/{relUnitGid}/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<PreviewResponse> previewImport(
            @PathVariable Long relUnitGid,
            @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) String detailImportMode,
            @RequestParam(required = false) List<String> keyFields,
            @RequestParam(required = false) String targetBlockKey,
            @RequestParam(required = false) String periodKey) throws Exception {
        var result = stage.previewImport(relUnitGid, file.getBytes(), detailImportMode, keyFields, targetBlockKey, periodKey);
        return ApiResponse.ok(JsonCodec.storageMapper().convertValue(result, PreviewResponse.class));
    }

    @PostMapping("/import-executions/{execGid}/commit")
    public ApiResponse<CommitResponse> commitImport(@PathVariable Long execGid) {
        return ApiResponse.ok(JsonCodec.storageMapper().convertValue(commit.commitImport(execGid), CommitResponse.class));
    }
}
