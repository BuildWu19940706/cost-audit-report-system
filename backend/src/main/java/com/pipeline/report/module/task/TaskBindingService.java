package com.pipeline.report.module.task;

import com.pipeline.report.module.task.application.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.*;

/** 仅供旧调用方过渡，T20 删除。 */
@Deprecated
@Service
@RequiredArgsConstructor
public class TaskBindingService {
    private final BindingUseCase bindings;
    private final RebindMigrationUseCase migrations;

    public void ensureDefaultQueryMaterial(Long taskGid) {
        bindings.ensureDefaultQueryMaterial(taskGid);
    }

    public List<Map<String, Object>> listTaskBindings(Long taskGid) {
        return bindings.listTaskBindings(taskGid);
    }

    public Map<String, Object> registerNewMaterial(Long taskGid, String costMonitorId, String materialName,
                                                   String labelName, Long tmplVersionGid,
                                                   List<String> scopeCompIds, Boolean requireValidation) {
        return bindings.registerNewMaterial(taskGid, costMonitorId, materialName, labelName, tmplVersionGid, scopeCompIds, requireValidation);
    }

    public Map<String, Object> registerNewMaterial(Long taskGid, String costMonitorId, String materialName,
                                                   String labelName, Long tmplVersionGid,
                                                   List<String> scopeCompIds, Boolean requireValidation, Boolean allowProxyFill) {
        return bindings.registerNewMaterial(taskGid, costMonitorId, materialName, labelName, tmplVersionGid, scopeCompIds, requireValidation, allowProxyFill);
    }

    public Map<String, Object> createInitialBinding(Long taskGid, Long sourceIndexGid, Long tmplVersionGid,
                                                    List<String> scopeCompIds, Boolean requireValidation) {
        return bindings.createInitialBinding(taskGid, sourceIndexGid, tmplVersionGid, scopeCompIds, requireValidation);
    }

    public Map<String, Object> createInitialBinding(Long taskGid, Long sourceIndexGid, Long tmplVersionGid,
                                                    List<String> scopeCompIds, Boolean requireValidation, Boolean allowProxyFill) {
        return bindings.createInitialBinding(taskGid, sourceIndexGid, tmplVersionGid, scopeCompIds, requireValidation, allowProxyFill);
    }

    public Map<String, Object> updateBindingConfig(Long bindingGid, List<String> scopeCompIds, Boolean requireValidation) {
        return bindings.updateBindingConfig(bindingGid, scopeCompIds, requireValidation);
    }

    public Map<String, Object> updateBindingConfig(Long bindingGid, List<String> scopeCompIds, Boolean requireValidation, Boolean allowProxyFill) {
        return bindings.updateBindingConfig(bindingGid, scopeCompIds, requireValidation, allowProxyFill);
    }

    public Map<String, Object> updateBindingConfig(Long bindingGid, List<String> scopeCompIds, Boolean requireValidation,
                                                   Boolean allowProxyFill, Boolean isComAnn) {
        return bindings.updateBindingConfig(bindingGid, scopeCompIds, requireValidation, allowProxyFill, isComAnn);
    }

    public Map<String, Object> updateDisplayOrder(Long bindingGid, List<String> blockOrder) {
        return bindings.updateDisplayOrder(bindingGid, blockOrder);
    }

    public Map<String, Object> previewRebind(Long bindingGid, Long targetVersionGid) {
        return migrations.previewRebind(bindingGid, targetVersionGid);
    }

    public Map<String, Object> adoptMigration(Long bindingGid, Long migrationGid, String requestId) {
        return migrations.adoptMigration(bindingGid, migrationGid, requestId);
    }
}
