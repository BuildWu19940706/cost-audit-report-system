package com.pipeline.report.module.query.web;

import com.fasterxml.jackson.annotation.JsonValue;

import com.pipeline.report.shared.api.ApiResponse;
import com.pipeline.report.shared.jdbc.JsonCodec;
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
    public ApiResponse<MaterialList> listMaterials(
            @RequestParam Long taskGid,
            @RequestParam Long dataVersionGid,
            @RequestParam(required = false) List<String> compIds,
            @RequestParam(defaultValue = "false") boolean excludeQuery) {
        return ApiResponse.ok(MaterialList.from(workspaceQueryService.listMaterials(taskGid, dataVersionGid, compIds, excludeQuery)));
    }

    /**
     * 查询类资料穿透后的只读查询接口（支持单单位、页内多单位、动态条件与分页）。
     */
    @PostMapping("/materials/{relUnitGid}/query")
    public ApiResponse<MaterialQueryResult> queryMaterial(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) MaterialQueryRequest req) {
        String blockKey = req == null ? null : req.blockKey();
        List<String> compIds = req == null ? null : req.compIds();
        Map<String, Object> filters = req == null || req.filters() == null ? Map.of() : req.filters();
        int pageNum = req == null ? 1 : req.effectivePage();
        int rawPageSize = req == null || req.pageSize() == null ? 20 : req.pageSize();
        int pageSize = Math.max(1, Math.min(rawPageSize, 500));
        // 对外查询接口固定 includeAllRows=false，全量行仅限服务端内部导出通道使用，防 OOM
        return ApiResponse.ok(new MaterialQueryResult(queryReportService.executeMaterialQuery(relUnitGid, blockKey, compIds, filters, pageNum, pageSize, false)));
    }

    /**
     * 查询类资料普通 CSV 受控导出（支持 ALL / FILTERED / CURRENT_PAGE 与页快照一致性，AT103/AT105/AT106）。
     */
    // @feature query-material @rule AT103 @rule AT105 @rule AT106
    @PostMapping("/materials/{relUnitGid}/query/export-csv")
    public ResponseEntity<StreamingResponseBody> exportQueryCsv(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) MaterialQueryRequest req) {
        String blockKey = req == null ? null : req.blockKey();
        List<String> compIds = req == null ? null : req.compIds();
        Map<String, Object> filters = req == null || req.filters() == null ? Map.of() : req.filters();
        String exportScope = req == null ? "FILTERED" : req.exportScope();
        int pageNum = req == null ? 1 : req.effectivePage();
        int pageSize = req == null || req.pageSize() == null ? 500 : Math.max(1, Math.min(req.pageSize(), 500));
        String pageSnapshotId = req == null ? null : req.pageSnapshotId();
        Path temp = queryReportService.exportQueryCsvToTempFile(
                relUnitGid, blockKey, compIds, filters, exportScope, pageNum, pageSize, pageSnapshotId);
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

    // @feature fill-workspace @rule AT91
    @GetMapping("/materials/{relUnitGid}")
    public ApiResponse<MaterialDetail> getMaterial(
            @PathVariable Long relUnitGid,
            @RequestParam(required = false) String blockKey,
            @RequestParam(required = false) String periodKey,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(required = false) Integer page,
            @RequestParam(defaultValue = "100") int pageSize,
            @RequestParam(required = false) String filtersJson) {
        int effPageNum = pageNum != null ? pageNum : (page != null ? page : 1);
        int safePageSize = Math.max(1, Math.min(pageSize, 10000));
        return ApiResponse.ok(new MaterialDetail(workspaceQueryService.getMaterialDetail(
                relUnitGid, blockKey, periodKey, effPageNum, safePageSize, JsonCodec.parseFilters(filtersJson))));
    }

    @GetMapping("/materials/{relUnitGid}/all-blocks")
    public ApiResponse<MaterialDetail> getAllBlocks(
            @PathVariable Long relUnitGid,
            @RequestParam(required = false) String periodKey) {
        return ApiResponse.ok(new MaterialDetail(workspaceQueryService.getAllBlocksPreview(relUnitGid, periodKey)));
    }

    @GetMapping("/materials/{relUnitGid}/multi-org-data")
    public ApiResponse<MultiOrgPage> getMultiOrgData(
            @PathVariable Long relUnitGid,
            @RequestParam String blockKey,
            @RequestParam(required = false) String periodKey,
            @RequestParam(required = false) List<String> compIds,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String filtersJson) {
        Integer safePageSize = pageSize != null ? Math.max(1, Math.min(pageSize, 10000)) : null;
        return ApiResponse.ok(MultiOrgPage.from(workspaceQueryService.getMultiOrgBlockData(relUnitGid, blockKey, periodKey, compIds,
                JsonCodec.parseFilters(filtersJson), pageNum, safePageSize)));
    }

    public record MaterialQueryRequest(String blockKey, List<String> compIds, Map<String, Object> filters,
                                       Integer pageNum, Integer pageNo, Integer page, Integer pageSize,
                                       String exportScope, String pageSnapshotId) {
        int effectivePage() {
            if (pageNum != null) return pageNum;
            if (pageNo != null) return pageNo;
            return page == null ? 1 : page;
        }
    }

    public record MaterialList(boolean multiCompReadOnly, List<?> selectedCompIds, List<?> items) {
        static MaterialList from(Map<String, Object> data) {
            return new MaterialList(
                    (boolean) data.get("multiCompReadOnly"),
                    (List<?>) data.get("selectedCompIds"),
                    (List<?>) data.get("items"));
        }
    }

    public record MaterialQueryResult(@JsonValue Map<String, Object> fields) {}

    public record MaterialDetail(@JsonValue Map<String, Object> fields) {}

    public record MultiOrgPage(boolean multiOrgReadOnly, List<?> selectedCompIds, int total,
                               int pageNum, int pageSize, List<?> rows,
                               Map<?,?> unitRevs, String pageSnapshotId) {
        static MultiOrgPage from(Map<String, Object> data) {
            return new MultiOrgPage(
                    (boolean) data.get("multiOrgReadOnly"), (List<?>) data.get("selectedCompIds"),
                    (int) data.get("total"), (int) data.get("pageNum"),
                    (int) data.get("pageSize"), (List<?>) data.get("rows"),
                    (Map<?,?>) data.get("unitRevs"),
                    data.get("pageSnapshotId") == null ? null : String.valueOf(data.get("pageSnapshotId")));
        }
    }
}
