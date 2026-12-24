package com.pipeline.report.module.template;

import com.pipeline.report.common.ApiResponse;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 极薄测试兼容桥接（非 HTTP 控制器，零路由注册）：
 * <p>全部 HTTP 端点已迁至 {@code web/{TemplateCatalogController,TemplateVersionController,TemplateImportController}}，
 * 仅因白名单外既有测试 {@code RouteAHardeningTest} 直接注入本类并调用 {@link #count()} 而暂留至 Wave 3 Contract 清零。</p>
 */
@Deprecated
@Component("legacyTemplateController")
@RequiredArgsConstructor
public class TemplateController {

    private final TemplateCatalogService catalogService;

    public ApiResponse<Map<String, Object>> count() {
        return ApiResponse.ok(Map.of("count", catalogService.countTemplates()));
    }
}
