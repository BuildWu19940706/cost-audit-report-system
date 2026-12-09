package com.pipeline.report.module.fetch;

import com.pipeline.report.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 取数方案路由管理控制器（CR-004 / AT79）。
 */
@RestController
@RequestMapping("/api/v1/fetch-profiles")
@RequiredArgsConstructor
public class FetchProfileController {

    private final FetchProfileService fetchProfileService;

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> listProfiles() {
        return ApiResponse.ok(fetchProfileService.listProfiles());
    }

    @GetMapping("/template-blocks")
    public ApiResponse<List<Map<String, Object>>> listTemplateBlockCandidates() {
        return ApiResponse.ok(fetchProfileService.listTemplateBlockCandidates());
    }

    @GetMapping("/{profileGid}")
    public ApiResponse<Map<String, Object>> getProfile(@PathVariable Long profileGid) {
        return ApiResponse.ok(fetchProfileService.getProfileDetail(profileGid));
    }

    @PostMapping
    public ApiResponse<Map<String, Object>> createProfile(@RequestBody Map<String, Object> req) {
        return ApiResponse.ok(fetchProfileService.createProfile(req));
    }

    @PutMapping("/{profileGid}")
    public ApiResponse<Map<String, Object>> updateProfile(
            @PathVariable Long profileGid,
            @RequestBody Map<String, Object> req) {
        return ApiResponse.ok(fetchProfileService.updateProfile(profileGid, req));
    }

    @DeleteMapping("/{profileGid}")
    public ApiResponse<Map<String, Object>> deleteProfile(@PathVariable Long profileGid) {
        return ApiResponse.ok(fetchProfileService.deleteProfile(profileGid));
    }
}
