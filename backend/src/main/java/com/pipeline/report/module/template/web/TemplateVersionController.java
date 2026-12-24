package com.pipeline.report.module.template.web;

import com.fasterxml.jackson.annotation.JsonValue;

import com.pipeline.report.shared.api.ValidationIssue;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.web.dto.PublishTemplateRequest;
import com.pipeline.report.module.template.web.dto.SaveDraftRequest;
import com.pipeline.report.shared.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 模板版本、草稿保存、定义校验与两段式发布 REST 控制器（URL 与响应体 100% 兼容既有契约，遵守 ARCH-05）。
 */
// @feature template-publish @rule M18
@RestController
@RequestMapping("/api/v1/templates")
@RequiredArgsConstructor
public class TemplateVersionController {

    private final TemplateDraftService draftService;
    private final TemplatePublishService publishService;

    @GetMapping("/{tmplGid}/versions")
    public ApiResponse<List<Map<String, Object>>> versions(@PathVariable Long tmplGid) {
        return ApiResponse.ok(draftService.listVersions(tmplGid));
    }

    @PostMapping("/{tmplGid}/new-draft")
    public ApiResponse<VersionDetail> newDraft(
            @PathVariable Long tmplGid,
            @RequestParam(required = false) Long fromVersionGid) {
        return ApiResponse.ok(new VersionDetail(draftService.createDraftFromPublished(tmplGid, fromVersionGid)));
    }

    @GetMapping("/versions/{tmplVersionGid}")
    public ApiResponse<VersionDetail> versionDetail(@PathVariable Long tmplVersionGid) {
        return ApiResponse.ok(new VersionDetail(draftService.getVersionDetail(tmplVersionGid)));
    }

    // @feature template-designer @rule AT88
    @PutMapping("/versions/{tmplVersionGid}/draft")
    public ApiResponse<VersionDetail> saveDraft(
            @PathVariable Long tmplVersionGid,
            @RequestBody SaveDraftRequest req) {
        return ApiResponse.ok(new VersionDetail(draftService.saveDraft(tmplVersionGid, req != null ? req.toMap() : Map.of())));
    }

    // @feature template-designer @rule M19
    @PostMapping("/versions/{tmplVersionGid}/check")
    public ApiResponse<List<ValidationIssue>> check(@PathVariable Long tmplVersionGid) {
        return ApiResponse.ok(draftService.checkDraft(tmplVersionGid));
    }

    // @feature template-publish @rule AT02
    @PostMapping("/versions/{tmplVersionGid}/publish")
    public ApiResponse<VersionDetail> publish(
            @PathVariable Long tmplVersionGid,
            @RequestBody(required = false) PublishTemplateRequest req) {
        Integer draftRev = req != null ? req.expectedDraftRev() : null;
        String requestId = req != null ? req.requestId() : null;
        return ApiResponse.ok(new VersionDetail(publishService.publishDraft(tmplVersionGid, draftRev, requestId)));
    }

    public record VersionDetail(@JsonValue Map<String, Object> fields) {}
}
