package com.pipeline.report.module.excel;

import com.pipeline.report.common.ApiResponse;
import com.pipeline.report.common.JsonUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ExcelController {

    private final ExcelService excelService;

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
        var filters = compIds != null && compIds.size() > 1 ? JsonUtils.parseFilters(filtersJson) : Map.<String, Object>of();
        return workbookResponse(excelService.exportMaterial(relUnitGid, periodKey, exportMode, blockKey, compIds, filters, singleBlock, blankTemplate),
                "report_" + relUnitGid + ".xlsx");
    }

    public record MergedExportRequest(List<Long> relUnitGids, String periodKey) {}

    @PostMapping("/materials/export-merged")
    public ResponseEntity<byte[]> exportMerged(@RequestBody MergedExportRequest request) {
        return workbookResponse(excelService.exportMergedPresentation(request.relUnitGids(), request.periodKey()),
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
    @SuppressWarnings("unchecked")
    public ResponseEntity<byte[]> exportQueryExcel(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) Map<String, Object> req) {
        Map<String, Object> body = req != null ? req : Map.of();
        String blockKey = body.get("blockKey") != null ? body.get("blockKey").toString() : null;
        List<String> compIds = body.get("compIds") instanceof List<?> list
                ? list.stream().map(Object::toString).toList() : null;
        Map<String, Object> filters = (Map<String, Object>) body.getOrDefault("filters", Map.of());
        Object pNumObj = body.get("pageNum") != null ? body.get("pageNum") : body.get("pageNo");
        int pageNum = pNumObj != null ? Math.max(1, Integer.parseInt(pNumObj.toString())) : 1;
        int pageSize = body.get("pageSize") != null ? Math.max(1, Math.min(Integer.parseInt(body.get("pageSize").toString()), 5000)) : 20;
        byte[] bytes = excelService.exportQueryReport(relUnitGid, blockKey, compIds, filters, pageNum, pageSize);
        return workbookResponse(bytes, "query_report_" + relUnitGid + ".xlsx");
    }

    @PostMapping(value = "/materials/{relUnitGid}/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Map<String, Object>> previewImport(
            @PathVariable Long relUnitGid,
            @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) String detailImportMode,
            @RequestParam(required = false) List<String> keyFields,
            @RequestParam(required = false) String targetBlockKey,
            @RequestParam(required = false) String periodKey) throws Exception {
        return ApiResponse.ok(excelService.previewImport(relUnitGid, file.getBytes(), detailImportMode, keyFields, targetBlockKey, periodKey));
    }

    @PostMapping("/import-executions/{execGid}/commit")
    public ApiResponse<Map<String, Object>> commitImport(@PathVariable Long execGid) {
        return ApiResponse.ok(excelService.commitImport(execGid));
    }
}
