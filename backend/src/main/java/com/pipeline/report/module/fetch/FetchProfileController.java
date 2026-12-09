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

    /** 查询取数方案列表。 */
    @GetMapping
    public ApiResponse<List<Map<String, Object>>> listProfiles() {
        return ApiResponse.ok(fetchProfileService.listProfiles());
    }

    /** 查询可供路由配置的模板数据块及其默认/候选接口目录。 */
    @GetMapping("/template-blocks")
    public ApiResponse<List<Map<String, Object>>> listTemplateBlockCandidates() {
        return ApiResponse.ok(fetchProfileService.listTemplateBlockCandidates());
    }

    /** 查询取数方案详情及全部模板块路由明细。 */
    @GetMapping("/{profileGid}")
    public ApiResponse<Map<String, Object>> getProfile(@PathVariable Long profileGid) {
        return ApiResponse.ok(fetchProfileService.getProfileDetail(profileGid));
    }

    /** 新建取数方案及其模板块接口路由。 */
    @PostMapping
    public ApiResponse<Map<String, Object>> createProfile(@RequestBody Map<String, Object> req) {
        return ApiResponse.ok(fetchProfileService.createProfile(req));
    }

    /** 更新取数方案及路由明细。 */
    @PutMapping("/{profileGid}")
    public ApiResponse<Map<String, Object>> updateProfile(
            @PathVariable Long profileGid,
            @RequestBody Map<String, Object> req) {
        return ApiResponse.ok(fetchProfileService.updateProfile(profileGid, req));
    }

    /** 删除未绑定数据版本的取数方案。 */
    @DeleteMapping("/{profileGid}")
    public ApiResponse<Map<String, Object>> deleteProfile(@PathVariable Long profileGid) {
        return ApiResponse.ok(fetchProfileService.deleteProfile(profileGid));
    }
}
