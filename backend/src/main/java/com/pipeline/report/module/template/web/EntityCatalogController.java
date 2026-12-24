package com.pipeline.report.module.template.web;

import com.fasterxml.jackson.annotation.JsonValue;

import com.pipeline.report.module.template.application.EntityCatalogSyncService;
import com.pipeline.report.shared.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * CR-016：实体明细目录配置化同步状态查询控制器（URL 100% 兼容，遵守 ARCH-05）。
 */
// @feature template-designer @rule AT89
@RestController
@RequestMapping("/api/v1/entity-catalogs")
@RequiredArgsConstructor
public class EntityCatalogController {

    private final EntityCatalogSyncService syncService;

    @GetMapping("/sync-status")
    public ApiResponse<SyncStatus> syncStatus() {
        return ApiResponse.ok(new SyncStatus(syncService.lastSyncResult()));
    }

    public record SyncStatus(@JsonValue Map<String, Object> fields) {}
}
