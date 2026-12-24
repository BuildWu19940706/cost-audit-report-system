package com.pipeline.report.module.template;

import com.pipeline.report.common.ApiResponse;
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
 * 过渡控制器：仅暂留 T1 导入、配置包导入导出与标准 Excel 导模端点，待 T11 迁入独立导入控制器后移除。
 * 主档/类型与版本/草稿/校验/发布端点已迁至 {@code web.TemplateCatalogController} 与 {@code web.TemplateVersionController}。
 */
@RestController
@RequestMapping("/api/v1/templates")
@RequiredArgsConstructor
public class TemplateController {

    private final TemplateService templateService;
    private final TemplateExcelImportService excelImportService;

    /** 兼容既有测试对旧控制器的直接 Java 调用（不注册 HTTP 映射，HTTP 路由归属 TemplateCatalogController）。 */
    public ApiResponse<Map<String, Object>> count() {
        return ApiResponse.ok(Map.of("count", templateService.countTemplates()));
    }

    @PostMapping("/import-t1")
    public ApiResponse<Map<String, Object>> importT1(@RequestParam(defaultValue = "false") boolean autoPublish) {
        return ApiResponse.ok(templateService.importT1Templates(autoPublish));
    }

    /**
     * 一键导出单个或多个模板配置包（用于跨环境测试->生产迁移）。
     */
    @PostMapping("/config-bundle/export")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> exportConfigBundle(@RequestBody(required = false) Map<String, Object> req) {
        Map<String, Object> body = req != null ? req : Map.of();
        List<Long> tmplGids = body.get("tmplGids") instanceof List<?> l
                ? l.stream().map(x -> Long.parseLong(x.toString())).toList() : null;
        List<Long> tmplVersionGids = body.get("tmplVersionGids") instanceof List<?> l
                ? l.stream().map(x -> Long.parseLong(x.toString())).toList() : null;
        String sourceMode = body.get("sourceMode") != null ? body.get("sourceMode").toString() : "PREFER_PUBLISHED";
        return ApiResponse.ok(templateService.exportConfigBundle(tmplGids, tmplVersionGids, sourceMode));
    }

    /**
     * 下载标准模板配置导入契约样例 JSON（用于后续补充新表参考）。
     */
    @GetMapping("/config-bundle/sample")
    public ApiResponse<Map<String, Object>> getSampleConfigBundle() {
        return ApiResponse.ok(templateService.getSampleConfigBundle());
    }

    /**
     * 跨环境模板配置包导入预检（只读，逐模板展示无变动跳过 / 新增草稿 / 派生或更新草稿）。
     */
    @PostMapping("/config-bundle/preview")
    public ApiResponse<Map<String, Object>> previewConfigBundle(
            @RequestBody Map<String, Object> bundle,
            @RequestParam(required = false) Long ownerTaskGid) {
        return ApiResponse.ok(templateService.previewConfigBundleImport(bundle, ownerTaskGid));
    }

    /**
     * 下载标准 Excel 建表导入模板（仅支持维度表、公共明细表、查询表；实体明细表直接新建引用内部字段）。
     */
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

    /**
     * 标准 Excel 建表模板强校验预检（不猜测结构，空行安全跳过，错误精准定位至 Sheet + 行号 + 列名）。
     */
    @PostMapping(value = "/import-excel/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Map<String, Object>> previewImportExcel(@RequestPart("file") MultipartFile file) throws Exception {
        return ApiResponse.ok(excelImportService.previewExcel(file.getOriginalFilename(), file.getBytes()));
    }

    /**
     * 根据标准 Excel 预检结果一键生成模板草稿（支持单模板多块及多模板批量导入）。
     */
    @PostMapping("/import-excel/create")
    public ApiResponse<Map<String, Object>> createFromExcelPreview(@RequestBody Map<String, Object> req) {
        return ApiResponse.ok(excelImportService.createTemplatesFromPreview(req));
    }

    /**
     * 跨环境模板配置包一键导入并应用到草稿（无变动不生成草稿，绝不自动发布）。
     */
    @PostMapping("/config-bundle/import")
    public ApiResponse<Map<String, Object>> importConfigBundle(
            @RequestBody Map<String, Object> bundle,
            @RequestParam(required = false) Long ownerTaskGid) {
        return ApiResponse.ok(templateService.importConfigBundleToDraft(bundle, ownerTaskGid));
    }
}
