package com.pipeline.report.module.template;

import com.pipeline.report.common.ApiResponse;
import com.pipeline.report.common.ValidationIssue;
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

@RestController
@RequestMapping("/api/v1/templates")
@RequiredArgsConstructor
public class TemplateController {

    private final TemplateService templateService;
    private final TemplateExcelImportService excelImportService;
    private final TemplateRebuildService rebuildService;

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String scopeType,
            @RequestParam(required = false) String tableType,
            @RequestParam(required = false) Long ownerTaskGid) {
        return ApiResponse.ok(templateService.listTemplates(keyword, scopeType, tableType, ownerTaskGid));
    }

    @GetMapping("/count")
    public ApiResponse<Map<String, Object>> count() {
        return ApiResponse.ok(Map.of("count", templateService.countTemplates()));
    }

    @GetMapping("/publish-overview")
    public ApiResponse<Map<String, Object>> publishOverview() {
        return ApiResponse.ok(templateService.getPublishOverview());
    }

    @GetMapping("/types")
    public ApiResponse<List<Map<String, Object>>> listTypes() {
        return ApiResponse.ok(templateService.listCustomTypes());
    }

    @PostMapping("/types")
    public ApiResponse<Map<String, Object>> createType(@RequestBody Map<String, Object> req) {
        return ApiResponse.ok(templateService.createCustomType(req));
    }

    @DeleteMapping("/types/{typeGid}")
    public ApiResponse<Map<String, Object>> deleteType(@PathVariable Long typeGid) {
        templateService.deleteCustomType(typeGid);
        return ApiResponse.ok(Map.of("deleted", true));
    }

    @PostMapping
    public ApiResponse<Map<String, Object>> create(@RequestBody Map<String, Object> req) {
        return ApiResponse.ok(templateService.createTemplate(req));
    }

    /**
     * 删除未被引用的模板（CR-008 / M33）：被任务绑定、取数方案路由或外部模板规则引用时拒绝。
     */
    // @feature template-designer @rule M33
    @DeleteMapping("/{tmplGid}")
    public ApiResponse<Map<String, Object>> deleteTemplate(@PathVariable Long tmplGid) {
        return ApiResponse.ok(templateService.deleteTemplate(tmplGid));
    }

    @PostMapping("/import-t1")
    public ApiResponse<Map<String, Object>> importT1(@RequestParam(defaultValue = "false") boolean autoPublish) {
        return ApiResponse.ok(templateService.importT1Templates(autoPublish));
    }

    /**
     * CR-012 一次性重建实体明细模板与 11 张资料绑定。
     * <p>{@code dryRun=true}（默认）只输出计数、守卫与快照，不写库；显式传 false 才在单事务内执行。
     */
    // @feature template-designer @rule AT85
    @PostMapping("/rebuild-entity-templates")
    public ApiResponse<Map<String, Object>> rebuildEntityTemplates(
            @RequestParam(defaultValue = "true") boolean dryRun) {
        return ApiResponse.ok(dryRun ? rebuildService.dryRun() : rebuildService.execute());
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

    @GetMapping("/{tmplGid}/versions")
    public ApiResponse<List<Map<String, Object>>> versions(@PathVariable Long tmplGid) {
        return ApiResponse.ok(templateService.listVersions(tmplGid));
    }

    @PostMapping("/{tmplGid}/new-draft")
    public ApiResponse<Map<String, Object>> newDraft(
            @PathVariable Long tmplGid,
            @RequestParam(required = false) Long fromVersionGid) {
        return ApiResponse.ok(templateService.createDraftFromPublished(tmplGid, fromVersionGid));
    }

    @GetMapping("/versions/{tmplVersionGid}")
    public ApiResponse<Map<String, Object>> versionDetail(@PathVariable Long tmplVersionGid) {
        return ApiResponse.ok(templateService.getVersionDetail(tmplVersionGid));
    }

    @PutMapping("/versions/{tmplVersionGid}/draft")
    public ApiResponse<Map<String, Object>> saveDraft(
            @PathVariable Long tmplVersionGid,
            @RequestBody Map<String, Object> req) {
        return ApiResponse.ok(templateService.saveDraft(tmplVersionGid, req));
    }

    @PostMapping("/versions/{tmplVersionGid}/check")
    public ApiResponse<List<ValidationIssue>> check(@PathVariable Long tmplVersionGid) {
        return ApiResponse.ok(templateService.checkDraft(tmplVersionGid));
    }

    @PostMapping("/versions/{tmplVersionGid}/publish")
    public ApiResponse<Map<String, Object>> publish(
            @PathVariable Long tmplVersionGid,
            @RequestBody(required = false) Map<String, Object> req) {
        Integer draftRev = req != null && req.get("expectedDraftRev") != null
                ? Integer.parseInt(req.get("expectedDraftRev").toString()) : null;
        String requestId = req != null && req.get("requestId") != null
                ? req.get("requestId").toString() : null;
        return ApiResponse.ok(templateService.publishDraft(tmplVersionGid, draftRev, requestId));
    }
}
