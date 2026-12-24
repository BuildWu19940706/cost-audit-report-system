package com.pipeline.report.module.task.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pipeline.report.shared.api.ApiResponse;
import com.pipeline.report.module.task.application.*;
import com.pipeline.report.module.task.web.TaskDtos.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class TaskController {
    private final TaskScopeUseCase tasks;
    private final DataVersionUseCase versions;
    private final BindingUseCase bindings;
    private final RebindMigrationUseCase migrations;
    private final ObjectMapper mapper;

    @GetMapping("/tasks")
    public ApiResponse<List<Task>> listTasks() {
        var result = tasks.listTasks();
        return ApiResponse.ok(result.stream().map(row -> mapper.convertValue(row, Task.class)).toList());
    }

    @GetMapping("/tasks/{taskGid}/scopes")
    public ApiResponse<List<Scope>> listScopes(@PathVariable Long taskGid) {
        var result = tasks.listTaskScopes(taskGid);
        return ApiResponse.ok(result.stream().map(row -> mapper.convertValue(row, Scope.class)).toList());
    }

    @PatchMapping("/tasks/{taskGid}/scopes/{compId}")
    public ApiResponse<Updated> updateScope(
            @PathVariable Long taskGid,
            @PathVariable String compId,
            @RequestBody ScopePatch req) {
        tasks.updateTaskScope(taskGid, compId, req.published(), req.locked());
        return ApiResponse.ok(new Updated(true));
    }

    @GetMapping("/tasks/{taskGid}/data-versions")
    public ApiResponse<List<Version>> listDataVersions(@PathVariable Long taskGid) {
        var result = versions.listDataVersions(taskGid);
        return ApiResponse.ok(result.stream().map(row -> mapper.convertValue(row, Version.class)).toList());
    }

    @PostMapping("/tasks/{taskGid}/data-versions/copy")
    public ApiResponse<CopyResult> copyDataVersion(
            @PathVariable Long taskGid,
            @RequestBody CopyRequest req) {
        var result = versions.copyDataVersion(taskGid, parseRequiredLong(req.fromVersionGid(), "fromVersionGid"),
                req.calVersion(), req.versionName(), req.detailDesc(), req.requestId(),
                parseOptionalLong(req.fetchProfileGid(), "fetchProfileGid"));
        return ApiResponse.ok(mapper.convertValue(result, CopyResult.class));
    }

    @PatchMapping("/data-versions/{dataVersionGid}/fetch-profile")
    public ApiResponse<Profile> bindFetchProfile(
            @PathVariable Long dataVersionGid,
            @RequestBody ProfileRequest req) {
        var result = versions.bindFetchProfile(dataVersionGid, parseOptionalLong(req.fetchProfileGid(), "fetchProfileGid"));
        return ApiResponse.ok(mapper.convertValue(result, Profile.class));
    }

    @PostMapping("/data-versions/{dataVersionGid}/freeze")
    public ApiResponse<Freeze> freezeVersion(@PathVariable Long dataVersionGid) {
        var result = versions.setVersionFreeze(dataVersionGid, true);
        return ApiResponse.ok(mapper.convertValue(result, Freeze.class));
    }

    @PostMapping("/data-versions/{dataVersionGid}/unfreeze")
    public ApiResponse<Freeze> unfreezeVersion(@PathVariable Long dataVersionGid) {
        var result = versions.setVersionFreeze(dataVersionGid, false);
        return ApiResponse.ok(mapper.convertValue(result, Freeze.class));
    }

    @PostMapping("/tasks/{taskGid}/materials")
    public ApiResponse<Material> registerMaterial(
            @PathVariable Long taskGid,
            @RequestBody MaterialRequest req) {
        var result = bindings.registerNewMaterial(taskGid, req.costMonitorId(), req.materialName(),
                req.labelName() == null ? "101 调查表" : req.labelName(), Long.parseLong(req.tmplVersionGid()),
                req.scopeCompIds(), req.requireValidation(), req.allowProxyFill());
        return ApiResponse.ok(mapper.convertValue(result, Material.class));
    }

    @GetMapping("/tasks/{taskGid}/bindings")
    public ApiResponse<List<Binding>> listBindings(@PathVariable Long taskGid) {
        var result = bindings.listTaskBindings(taskGid);
        return ApiResponse.ok(result.stream().map(row -> mapper.convertValue(row, Binding.class)).toList());
    }

    @PostMapping("/tasks/{taskGid}/bindings")
    public ApiResponse<Created> createBinding(
            @PathVariable Long taskGid,
            @RequestBody BindingRequest req) {
        var result = bindings.createInitialBinding(taskGid, Long.parseLong(req.sourceIndexGid()),
                Long.parseLong(req.tmplVersionGid()),
                req.scopeCompIds(), req.requireValidation(), req.allowProxyFill());
        return ApiResponse.ok(mapper.convertValue(result, Created.class));
    }

    @PatchMapping("/bindings/{bindingGid}")
    public ApiResponse<Config> updateBinding(
            @PathVariable Long bindingGid,
            @RequestBody BindingPatch req) {
        var result = bindings.updateBindingConfig(bindingGid, req.scopeCompIds(), req.requireValidation(),
                req.allowProxyFill(), req.isComAnn());
        return ApiResponse.ok(mapper.convertValue(result, Config.class));
    }

    @PatchMapping("/bindings/{bindingGid}/display-order")
    public ApiResponse<Order> updateDisplayOrder(
            @PathVariable Long bindingGid,
            @RequestBody OrderRequest req) {
        var result = bindings.updateDisplayOrder(bindingGid, req.blockOrder());
        return ApiResponse.ok(mapper.convertValue(result, Order.class));
    }

    @PostMapping("/bindings/{bindingGid}/preview")
    public ApiResponse<Preview> previewRebind(
            @PathVariable Long bindingGid,
            @RequestBody PreviewRequest req) {
        // 沿用绑定接口原有的非法 GID 异常契约（G5）。
        var result = migrations.previewRebind(bindingGid, Long.parseLong(req.targetVersionGid()));
        return ApiResponse.ok(mapper.convertValue(result, Preview.class));
    }

    @PostMapping("/bindings/{bindingGid}/adopt")
    public ApiResponse<Adopted> adoptRebind(
            @PathVariable Long bindingGid,
            @RequestBody AdoptRequest req) {
        var result = migrations.adoptMigration(bindingGid, Long.parseLong(req.migrationGid()), req.requestId());
        return ApiResponse.ok(mapper.convertValue(result, Adopted.class));
    }

    private Long parseRequiredLong(String val, String field) {
        Long parsed = parseOptionalLong(val, field);
        if (parsed == null) {
            throw new com.pipeline.report.shared.error.BizException("VALIDATION_ERROR", field + " 不能为空");
        }
        return parsed;
    }

    private Long parseOptionalLong(String val, String field) {
        if (val == null || val.isBlank()) return null;
        try {
            return Long.parseLong(val.trim());
        } catch (NumberFormatException e) {
            throw new com.pipeline.report.shared.error.BizException("VALIDATION_ERROR", field + " 格式非法: " + val);
        }
    }

}
