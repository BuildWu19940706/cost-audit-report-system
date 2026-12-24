package com.pipeline.report.module.fetch.web;

import com.pipeline.report.common.ApiResponse;
import com.pipeline.report.module.fetch.application.FetchProfileUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 取数方案路由管理控制器（CR-004 / AT79，URL 100% 兼容，严守 ARCH-05）。
 */
// @feature fetch @rule AT79
@RestController
@RequestMapping("/api/v1/fetch-profiles")
@RequiredArgsConstructor
public class FetchProfileController {

    private final FetchProfileUseCase fetchProfileUseCase;

    public record FetchProfileItemRequest(
            Object tmplGid,
            String blockKey,
            String planKey,
            Map<String, Object> extraParams
    ) {}

    public record SaveFetchProfileRequest(
            String profileCode,
            String profileName,
            String description,
            Object enabled,
            List<FetchProfileItemRequest> items
    ) {
        Map<String, Object> toUseCaseMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            if (profileCode != null) out.put("profileCode", profileCode);
            if (profileName != null) out.put("profileName", profileName);
            if (description != null) out.put("description", description);
            if (enabled != null) out.put("enabled", enabled);
            if (items != null) {
                List<Map<String, Object>> mapped = new ArrayList<>(items.size());
                for (FetchProfileItemRequest it : items) {
                    Map<String, Object> itemMap = new LinkedHashMap<>();
                    if (it != null) {
                        if (it.tmplGid() != null) itemMap.put("tmplGid", it.tmplGid());
                        if (it.blockKey() != null) itemMap.put("blockKey", it.blockKey());
                        if (it.planKey() != null) itemMap.put("planKey", it.planKey());
                        if (it.extraParams() != null) itemMap.put("extraParams", it.extraParams());
                    }
                    mapped.add(itemMap);
                }
                out.put("items", mapped);
            }
            return out;
        }
    }

    /** 查询取数方案列表。 */
    @GetMapping
    public ApiResponse<List<Map<String, Object>>> listProfiles() {
        return ApiResponse.ok(fetchProfileUseCase.listProfiles());
    }

    /** 查询可供路由配置的模板数据块及其默认/候选接口目录。 */
    @GetMapping("/template-blocks")
    public ApiResponse<List<Map<String, Object>>> listTemplateBlockCandidates() {
        return ApiResponse.ok(fetchProfileUseCase.listTemplateBlockCandidates());
    }

    /** 查询取数方案详情及全部模板块路由明细。 */
    @GetMapping("/{profileGid}")
    public ApiResponse<Map<String, Object>> getProfile(@PathVariable Long profileGid) {
        return ApiResponse.ok(fetchProfileUseCase.getProfileDetail(profileGid));
    }

    /** 新建取数方案及其模板块接口路由。 */
    @PostMapping
    public ApiResponse<Map<String, Object>> createProfile(@RequestBody(required = false) SaveFetchProfileRequest req) {
        return ApiResponse.ok(fetchProfileUseCase.createProfile(req != null ? req.toUseCaseMap() : Map.of()));
    }

    /** 更新取数方案及路由明细。 */
    @PutMapping("/{profileGid}")
    public ApiResponse<Map<String, Object>> updateProfile(
            @PathVariable Long profileGid,
            @RequestBody(required = false) SaveFetchProfileRequest req) {
        return ApiResponse.ok(fetchProfileUseCase.updateProfile(profileGid, req != null ? req.toUseCaseMap() : Map.of()));
    }

    /** 删除未绑定数据版本的取数方案。 */
    @DeleteMapping("/{profileGid}")
    public ApiResponse<Map<String, Object>> deleteProfile(@PathVariable Long profileGid) {
        return ApiResponse.ok(fetchProfileUseCase.deleteProfile(profileGid));
    }
}
