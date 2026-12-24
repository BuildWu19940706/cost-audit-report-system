package com.pipeline.report.module.ops.web;

import com.fasterxml.jackson.annotation.JsonValue;

import com.pipeline.report.shared.api.ApiResponse;
import com.pipeline.report.module.ops.application.OfflineTemplateRebuildService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 离线运维模板重建端点（仅 {@code ops} Profile 加载，ARCH-06）。
 * 在线环境（local/demo/gaussdb）零注册，请求原路径返回 404。
 */
@RestController
@RequestMapping("/api/v1/templates")
@Profile("ops")
@RequiredArgsConstructor
public class OpsTemplateRebuildController {

    private final OfflineTemplateRebuildService rebuildService;

    /**
     * CR-012 一次性重建实体明细模板与 11 张资料绑定（仅离线维护窗口可用）。
     */
    @PostMapping("/rebuild-entity-templates")
    public ApiResponse<RebuildReport> rebuildEntityTemplates(
            @RequestParam(defaultValue = "true") boolean dryRun) {
        return ApiResponse.ok(new RebuildReport(dryRun ? rebuildService.dryRun() : rebuildService.execute()));
    }

    public record RebuildReport(@JsonValue Map<String, Object> fields) {}
}
