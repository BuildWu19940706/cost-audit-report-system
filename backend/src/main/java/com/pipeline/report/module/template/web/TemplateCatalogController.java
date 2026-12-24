package com.pipeline.report.module.template.web;

import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.web.dto.CreateCustomTypeRequest;
import com.pipeline.report.module.template.web.dto.CreateTemplateRequest;
import com.pipeline.report.shared.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 模板主档、发布总览与自定义报表类型 REST 控制器（URL 与响应体 100% 兼容既有契约，遵守 ARCH-05）。
 */
// @feature template-designer @rule M01
@RestController
@RequestMapping("/api/v1/templates")
@RequiredArgsConstructor
public class TemplateCatalogController {

    private final TemplateCatalogService catalogService;

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String scopeType,
            @RequestParam(required = false) String tableType,
            @RequestParam(required = false) Long ownerTaskGid) {
        return ApiResponse.ok(catalogService.listTemplates(keyword, scopeType, tableType, ownerTaskGid));
    }

    @GetMapping("/count")
    public ApiResponse<Map<String, Object>> count() {
        return ApiResponse.ok(Map.of("count", catalogService.countTemplates()));
    }

    // @feature template-publish @rule M17
    @GetMapping("/publish-overview")
    public ApiResponse<Map<String, Object>> publishOverview() {
        return ApiResponse.ok(catalogService.getPublishOverview());
    }

    @GetMapping("/types")
    public ApiResponse<List<Map<String, Object>>> listTypes() {
        return ApiResponse.ok(catalogService.listCustomTypes());
    }

    @PostMapping("/types")
    public ApiResponse<Map<String, Object>> createType(@RequestBody CreateCustomTypeRequest req) {
        return ApiResponse.ok(catalogService.createCustomType(req != null ? req.toMap() : Map.of()));
    }

    @DeleteMapping("/types/{typeGid}")
    public ApiResponse<Map<String, Object>> deleteType(@PathVariable Long typeGid) {
        catalogService.deleteCustomType(typeGid);
        return ApiResponse.ok(Map.of("deleted", true));
    }

    @PostMapping
    public ApiResponse<Map<String, Object>> create(@RequestBody CreateTemplateRequest req) {
        return ApiResponse.ok(catalogService.createTemplate(req != null ? req.toMap() : Map.of()));
    }

    /**
     * 删除未被引用的模板（CR-008 / M33）：被任务绑定、取数方案路由或外部模板规则引用时拒绝。
     */
    // @feature template-designer @rule M33
    @DeleteMapping("/{tmplGid:\\d+}")
    public ApiResponse<Map<String, Object>> deleteTemplate(@PathVariable Long tmplGid) {
        return ApiResponse.ok(catalogService.deleteTemplate(tmplGid));
    }
}
