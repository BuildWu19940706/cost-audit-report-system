package com.pipeline.report.module.task;

import com.pipeline.report.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class TaskController {

    private final TaskAndVersionService taskAndVersionService;
    private final TaskBindingService taskBindingService;

    @GetMapping("/tasks")
    public ApiResponse<List<Map<String, Object>>> listTasks() {
        return ApiResponse.ok(taskAndVersionService.listTasks());
    }

    @GetMapping("/tasks/{taskGid}/scopes")
    public ApiResponse<List<Map<String, Object>>> listScopes(@PathVariable Long taskGid) {
        return ApiResponse.ok(taskAndVersionService.listTaskScopes(taskGid));
    }

    @PatchMapping("/tasks/{taskGid}/scopes/{compId}")
    public ApiResponse<Map<String, Object>> updateScope(
            @PathVariable Long taskGid,
            @PathVariable String compId,
            @RequestBody Map<String, Object> req) {
        Boolean published = req.get("published") != null ? Boolean.valueOf(req.get("published").toString()) : null;
        Boolean locked = req.get("locked") != null ? Boolean.valueOf(req.get("locked").toString()) : null;
        taskAndVersionService.updateTaskScope(taskGid, compId, published, locked);
        return ApiResponse.ok(Map.of("updated", true));
    }

    @GetMapping("/tasks/{taskGid}/data-versions")
    public ApiResponse<List<Map<String, Object>>> listDataVersions(@PathVariable Long taskGid) {
        return ApiResponse.ok(taskAndVersionService.listDataVersions(taskGid));
    }

    @PostMapping("/tasks/{taskGid}/data-versions/copy")
    public ApiResponse<Map<String, Object>> copyDataVersion(
            @PathVariable Long taskGid,
            @RequestBody Map<String, Object> req) {
        Long fromVersionGid = parseRequiredLong(req.get("fromVersionGid"), "fromVersionGid");
        String newCode = req.get("calVersion").toString();
        String newName = req.get("versionName").toString();
        String desc = req.get("detailDesc") != null ? req.get("detailDesc").toString() : null;
        String requestId = req.get("requestId") != null ? req.get("requestId").toString() : null;
        Long fetchProfileGid = parseOptionalLong(req.get("fetchProfileGid"), "fetchProfileGid");
        return ApiResponse.ok(taskAndVersionService.copyDataVersion(taskGid, fromVersionGid, newCode, newName, desc, requestId, fetchProfileGid));
    }

    /** 绑定或解除监审数据版本的取数方案（AT79）。 */
    // @feature data-version @rule AT79
    @PatchMapping("/data-versions/{dataVersionGid}/fetch-profile")
    public ApiResponse<Map<String, Object>> bindFetchProfile(
            @PathVariable Long dataVersionGid,
            @RequestBody Map<String, Object> req) {
        Long fetchProfileGid = parseOptionalLong(req.get("fetchProfileGid"), "fetchProfileGid");
        return ApiResponse.ok(taskAndVersionService.bindFetchProfile(dataVersionGid, fetchProfileGid));
    }

    private Long parseRequiredLong(Object val, String field) {
        Long parsed = parseOptionalLong(val, field);
        if (parsed == null) {
            throw new com.pipeline.report.common.BizException("VALIDATION_ERROR", field + " 不能为空");
        }
        return parsed;
    }

    private Long parseOptionalLong(Object val, String field) {
        if (val == null || val.toString().isBlank()) return null;
        try {
            return Long.parseLong(val.toString().trim());
        } catch (NumberFormatException e) {
            throw new com.pipeline.report.common.BizException("VALIDATION_ERROR", field + " 格式非法: " + val);
        }
    }

    @PostMapping("/data-versions/{dataVersionGid}/freeze")
    public ApiResponse<Map<String, Object>> freezeVersion(@PathVariable Long dataVersionGid) {
        return ApiResponse.ok(taskAndVersionService.setVersionFreeze(dataVersionGid, true));
    }

    @PostMapping("/data-versions/{dataVersionGid}/unfreeze")
    public ApiResponse<Map<String, Object>> unfreezeVersion(@PathVariable Long dataVersionGid) {
        return ApiResponse.ok(taskAndVersionService.setVersionFreeze(dataVersionGid, false));
    }

    @GetMapping("/tasks/{taskGid}/org-transfers")
    public ApiResponse<List<Map<String, Object>>> listOrgTransfers(@PathVariable Long taskGid) {
        return ApiResponse.ok(taskAndVersionService.listOrgTransfers(taskGid));
    }

    @PostMapping("/tasks/{taskGid}/org-transfers")
    public ApiResponse<Map<String, Object>> recordOrgTransfer(
            @PathVariable Long taskGid,
            @RequestBody Map<String, Object> req) {
        String compId = req.get("compId").toString();
        String newParentCompId = req.get("newParentCompId").toString();
        String effectiveDate = req.get("effectiveDate") != null ? req.get("effectiveDate").toString() : null;
        String reason = req.get("reason") != null ? req.get("reason").toString() : null;
        return ApiResponse.ok(taskAndVersionService.recordOrgTransfer(taskGid, compId, newParentCompId, effectiveDate, reason));
    }

    @PostMapping("/tasks/{taskGid}/materials")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> registerMaterial(
            @PathVariable Long taskGid,
            @RequestBody Map<String, Object> req) {
        String costMonitorId = req.get("costMonitorId") != null ? req.get("costMonitorId").toString() : "";
        String materialName = req.get("materialName") != null ? req.get("materialName").toString() : "";
        String labelName = req.get("labelName") != null ? req.get("labelName").toString() : "101 调查表";
        Long tmplVersionGid = Long.parseLong(req.get("tmplVersionGid").toString());
        List<String> scopeCompIds = (List<String>) req.get("scopeCompIds");
        Boolean requireValidation = req.get("requireValidation") != null ? Boolean.valueOf(req.get("requireValidation").toString()) : false;
        Boolean allowProxyFill = req.get("allowProxyFill") != null ? Boolean.valueOf(req.get("allowProxyFill").toString()) : true;
        return ApiResponse.ok(taskBindingService.registerNewMaterial(taskGid, costMonitorId, materialName, labelName, tmplVersionGid, scopeCompIds, requireValidation, allowProxyFill));
    }

    @GetMapping("/tasks/{taskGid}/bindings")
    public ApiResponse<List<Map<String, Object>>> listBindings(@PathVariable Long taskGid) {
        return ApiResponse.ok(taskBindingService.listTaskBindings(taskGid));
    }

    @PostMapping("/tasks/{taskGid}/bindings")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> createBinding(
            @PathVariable Long taskGid,
            @RequestBody Map<String, Object> req) {
        Long sourceIndexGid = Long.parseLong(req.get("sourceIndexGid").toString());
        Long tmplVersionGid = Long.parseLong(req.get("tmplVersionGid").toString());
        List<String> scopeCompIds = (List<String>) req.get("scopeCompIds");
        Boolean requireValidation = req.get("requireValidation") != null ? Boolean.valueOf(req.get("requireValidation").toString()) : false;
        Boolean allowProxyFill = req.get("allowProxyFill") != null ? Boolean.valueOf(req.get("allowProxyFill").toString()) : true;
        return ApiResponse.ok(taskBindingService.createInitialBinding(taskGid, sourceIndexGid, tmplVersionGid, scopeCompIds, requireValidation, allowProxyFill));
    }

    @PatchMapping("/bindings/{bindingGid}")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> updateBinding(
            @PathVariable Long bindingGid,
            @RequestBody Map<String, Object> req) {
        List<String> scopeCompIds = (List<String>) req.get("scopeCompIds");
        Boolean requireValidation = req.get("requireValidation") != null ? Boolean.valueOf(req.get("requireValidation").toString()) : null;
        Boolean allowProxyFill = req.get("allowProxyFill") != null ? Boolean.valueOf(req.get("allowProxyFill").toString()) : null;
        return ApiResponse.ok(taskBindingService.updateBindingConfig(bindingGid, scopeCompIds, requireValidation, allowProxyFill));
    }

    @PatchMapping("/bindings/{bindingGid}/display-order")
    @SuppressWarnings("unchecked")
    public ApiResponse<Map<String, Object>> updateDisplayOrder(
            @PathVariable Long bindingGid,
            @RequestBody Map<String, Object> req) {
        List<String> blockOrder = (List<String>) req.get("blockOrder");
        return ApiResponse.ok(taskBindingService.updateDisplayOrder(bindingGid, blockOrder));
    }

    @PostMapping("/bindings/{bindingGid}/preview")
    public ApiResponse<Map<String, Object>> previewRebind(
            @PathVariable Long bindingGid,
            @RequestBody Map<String, Object> req) {
        Long targetVersionGid = Long.parseLong(req.get("targetVersionGid").toString());
        return ApiResponse.ok(taskBindingService.previewRebind(bindingGid, targetVersionGid));
    }

    @PostMapping("/bindings/{bindingGid}/adopt")
    public ApiResponse<Map<String, Object>> adoptRebind(
            @PathVariable Long bindingGid,
            @RequestBody Map<String, Object> req) {
        Long migrationGid = Long.parseLong(req.get("migrationGid").toString());
        String requestId = req.get("requestId") != null ? req.get("requestId").toString() : null;
        return ApiResponse.ok(taskBindingService.adoptMigration(bindingGid, migrationGid, requestId));
    }
}
