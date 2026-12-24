package com.pipeline.report.module.query.web;

import com.pipeline.report.common.ApiResponse;
import com.pipeline.report.common.JsonUtils;
import com.pipeline.report.module.query.application.QueryReportService;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import lombok.RequiredArgsConstructor;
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
import java.util.List;
import java.util.Map;

/**
 * 工作台只读查询控制器（承接原 MaterialController 的全部读端点与查询类资料查询/导出端点，严守 ARCH-05 零 SQL/零事务）。
 */
// @feature query-material @rule AT68
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class WorkspaceQueryController {

    private final WorkspaceQueryService workspaceQueryService;
    private final QueryReportService queryReportService;

    @GetMapping("/materials")
    public ApiResponse<Map<String, Object>> listMaterials(
            @RequestParam Long taskGid,
            @RequestParam Long dataVersionGid,
            @RequestParam(required = false) List<String> compIds,
            @RequestParam(defaultValue = "false") boolean excludeQuery) {
        return ApiResponse.ok(workspaceQueryService.listMaterials(taskGid, dataVersionGid, compIds, excludeQuery));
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
     * 查询类资料全量 CSV 受控导出（封堵 P0-02 静默少行）。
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
        return ApiResponse.ok(workspaceQueryService.getMaterialDetail(relUnitGid, blockKey, periodKey, effPageNum, safePageSize));
    }

    @GetMapping("/materials/{relUnitGid}/all-blocks")
    public ApiResponse<Map<String, Object>> getAllBlocks(
            @PathVariable Long relUnitGid,
            @RequestParam(required = false) String periodKey) {
        return ApiResponse.ok(workspaceQueryService.getAllBlocksPreview(relUnitGid, periodKey));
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
        return ApiResponse.ok(workspaceQueryService.getMultiOrgBlockData(relUnitGid, blockKey, periodKey, compIds,
                JsonUtils.parseFilters(filtersJson), pageNum, safePageSize));
    }
}
