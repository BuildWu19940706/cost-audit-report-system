package com.pipeline.report.module.template.web;

import com.fasterxml.jackson.annotation.JsonValue;

import com.pipeline.report.module.template.application.TemplateBundleService;
import com.pipeline.report.module.template.application.TemplateExcelImportService;
import com.pipeline.report.module.template.web.dto.ConfigBundleImportRequest;
import com.pipeline.report.module.template.web.dto.CreateFromExcelPreviewRequest;
import com.pipeline.report.module.template.web.dto.ExportConfigBundleRequest;
import com.pipeline.report.shared.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * 模板导入导出控制器：承接 T1 导模、跨环境配置包导入导出与标准 Excel 建表导模全部端点（URL 100% 兼容，遵守 ARCH-05）。
 */
// @feature template-bundle @rule AT94
// @feature template-excel-import @rule AT95
@RestController
@RequestMapping("/api/v1/templates")
@RequiredArgsConstructor
public class TemplateImportController {

    private final TemplateBundleService bundleService;
    private final TemplateExcelImportService excelImportService;

    @PostMapping("/import-t1")
    public ApiResponse<T1ImportResult> importT1(@RequestParam(defaultValue = "false") boolean autoPublish) {
        return ApiResponse.ok(T1ImportResult.from(excelImportService.importT1Templates(autoPublish)));
    }

    /** 一键导出单个或多个模板配置包（用于跨环境测试->生产迁移）。 */
    @PostMapping("/config-bundle/export")
    public ApiResponse<ConfigBundle> exportConfigBundle(@RequestBody(required = false) ExportConfigBundleRequest req) {
        ExportConfigBundleRequest body = req != null ? req : new ExportConfigBundleRequest(null, null, "PREFER_PUBLISHED");
        return ApiResponse.ok(new ConfigBundle(bundleService.exportConfigBundle(
                body.tmplGids(), body.tmplVersionGids(), body.effectiveSourceMode())));
    }

    /** 下载标准模板配置导入契约样例 JSON（用于后续补充新表参考）。 */
    @GetMapping("/config-bundle/sample")
    public ApiResponse<ConfigBundle> getSampleConfigBundle() {
        return ApiResponse.ok(new ConfigBundle(bundleService.getSampleConfigBundle()));
    }

    /** 跨环境模板配置包导入预检（纯只读零写入，逐模板展示无变动跳过 / 新增草稿 / 派生或更新草稿）。 */
    @PostMapping("/config-bundle/preview")
    public ApiResponse<BundlePreview> previewConfigBundle(
            @RequestBody ConfigBundleImportRequest bundle,
            @RequestParam(required = false) Long ownerTaskGid) {
        return ApiResponse.ok(new BundlePreview(bundleService.previewBundle(bundle != null ? bundle.toMap() : Map.of(), ownerTaskGid)));
    }

    /** 跨环境模板配置包一键导入并应用到草稿（无变动不生成草稿，绝不自动发布）。 */
    @PostMapping("/config-bundle/import")
    public ApiResponse<BundleImportResult> importConfigBundle(
            @RequestBody ConfigBundleImportRequest bundle,
            @RequestParam(required = false) Long ownerTaskGid) {
        return ApiResponse.ok(new BundleImportResult(bundleService.applyBundle(bundle != null ? bundle.toMap() : Map.of(), ownerTaskGid)));
    }

    /** 下载标准 Excel 建表导入模板（仅支持维度表、公共明细表、查询表；实体明细表直接新建引用内部字段）。 */
    @GetMapping("/import-excel/standard-template")
    public ResponseEntity<byte[]> downloadStandardImportTemplate() {
        byte[] bytes = excelImportService.generateStandardTemplateWorkbook();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("报表模板标准导入模板.xlsx", StandardCharsets.UTF_8)
                .build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    /** 标准 Excel 建表模板强校验预检（事务外解析，错误精准定位至 Sheet + 行号 + 列名）。 */
    @PostMapping(value = "/import-excel/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<ExcelPreview> previewImportExcel(@RequestPart("file") MultipartFile file) throws Exception {
        return ApiResponse.ok(new ExcelPreview(excelImportService.previewExcel(file.getOriginalFilename(), file.getBytes())));
    }

    /** 根据标准 Excel 预检结果一键生成模板草稿（支持单模板多块及多模板批量导入）。 */
    @PostMapping("/import-excel/create")
    public ApiResponse<ExcelCreationResult> createFromExcelPreview(@RequestBody CreateFromExcelPreviewRequest req) {
        return ApiResponse.ok(ExcelCreationResult.from(excelImportService.createTemplatesFromPreview(req != null ? req.toMap() : Map.of())));
    }

    public record T1ImportResult(int imported, int skipped, int total) {
        static T1ImportResult from(Map<String, Object> data) {
            return new T1ImportResult(
                    (int) data.get("imported"), (int) data.get("skipped"),
                    (int) data.get("total"));
        }
    }

    public record ConfigBundle(@JsonValue Map<String, Object> fields) {}

    public record BundlePreview(@JsonValue Map<String, Object> fields) {}

    public record BundleImportResult(@JsonValue Map<String, Object> fields) {}

    public record ExcelPreview(@JsonValue Map<String, Object> fields) {}

    public record ExcelCreationResult(int createdCount, List<?> created) {
        static ExcelCreationResult from(Map<String, Object> data) {
            return new ExcelCreationResult(
                    (int) data.get("createdCount"), (List<?>) data.get("created"));
        }
    }
}
