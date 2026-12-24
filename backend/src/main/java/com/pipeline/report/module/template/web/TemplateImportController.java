package com.pipeline.report.module.template.web;

import com.pipeline.report.module.template.application.TemplateBundleService;
import com.pipeline.report.module.template.application.TemplateExcelImportService;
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
    public ApiResponse<Map<String, Object>> importT1(@RequestParam(defaultValue = "false") boolean autoPublish) {
        return ApiResponse.ok(excelImportService.importT1Templates(autoPublish));
    }

    /** 一键导出单个或多个模板配置包（用于跨环境测试->生产迁移）。 */
    @PostMapping("/config-bundle/export")
    public ApiResponse<Map<String, Object>> exportConfigBundle(@RequestBody(required = false) Map<String, Object> req) {
        Map<String, Object> body = req != null ? req : Map.of();
        List<Long> tmplGids = body.get("tmplGids") instanceof List<?> l
                ? l.stream().map(x -> Long.parseLong(x.toString())).toList() : null;
        List<Long> tmplVersionGids = body.get("tmplVersionGids") instanceof List<?> l
                ? l.stream().map(x -> Long.parseLong(x.toString())).toList() : null;
        String sourceMode = body.get("sourceMode") != null ? body.get("sourceMode").toString() : "PREFER_PUBLISHED";
        return ApiResponse.ok(bundleService.exportConfigBundle(tmplGids, tmplVersionGids, sourceMode));
    }

    /** 下载标准模板配置导入契约样例 JSON（用于后续补充新表参考）。 */
    @GetMapping("/config-bundle/sample")
    public ApiResponse<Map<String, Object>> getSampleConfigBundle() {
        return ApiResponse.ok(bundleService.getSampleConfigBundle());
    }

    /** 跨环境模板配置包导入预检（纯只读零写入，逐模板展示无变动跳过 / 新增草稿 / 派生或更新草稿）。 */
    @PostMapping("/config-bundle/preview")
    public ApiResponse<Map<String, Object>> previewConfigBundle(
            @RequestBody Map<String, Object> bundle,
            @RequestParam(required = false) Long ownerTaskGid) {
        return ApiResponse.ok(bundleService.previewConfigBundleImport(bundle, ownerTaskGid));
    }

    /** 跨环境模板配置包一键导入并应用到草稿（无变动不生成草稿，绝不自动发布）。 */
    @PostMapping("/config-bundle/import")
    public ApiResponse<Map<String, Object>> importConfigBundle(
            @RequestBody Map<String, Object> bundle,
            @RequestParam(required = false) Long ownerTaskGid) {
        return ApiResponse.ok(bundleService.importConfigBundleToDraft(bundle, ownerTaskGid));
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
    public ApiResponse<Map<String, Object>> previewImportExcel(@RequestPart("file") MultipartFile file) throws Exception {
        return ApiResponse.ok(excelImportService.previewExcel(file.getOriginalFilename(), file.getBytes()));
    }

    /** 根据标准 Excel 预检结果一键生成模板草稿（支持单模板多块及多模板批量导入）。 */
    @PostMapping("/import-excel/create")
    public ApiResponse<Map<String, Object>> createFromExcelPreview(@RequestBody Map<String, Object> req) {
        return ApiResponse.ok(excelImportService.createTemplatesFromPreview(req));
    }
}
