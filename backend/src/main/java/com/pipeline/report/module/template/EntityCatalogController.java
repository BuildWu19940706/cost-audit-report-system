package com.pipeline.report.module.template;

import com.pipeline.report.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * CR-016：实体明细目录配置化同步状态查询。
 */
// @feature template-designer @rule AT89
@RestController
@RequestMapping("/api/v1/entity-catalogs")
@RequiredArgsConstructor
public class EntityCatalogController {

    private final EntityCatalogSyncService syncService;

    @GetMapping("/sync-status")
    public ApiResponse<Map<String, Object>> syncStatus() {
        return ApiResponse.ok(syncService.lastSyncResult());
    }
}
