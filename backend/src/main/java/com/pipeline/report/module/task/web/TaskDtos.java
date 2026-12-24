package com.pipeline.report.module.task.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class TaskDtos {
    private TaskDtos() {}

    public record ScopePatch(Boolean published, Boolean locked) {}
    public record CopyRequest(String fromVersionGid, String calVersion, String versionName, String detailDesc,
                              String requestId, String fetchProfileGid) {}
    public record ProfileRequest(String fetchProfileGid) {}
    public record MaterialRequest(String costMonitorId, String materialName, String labelName, String tmplVersionGid,
                                  List<String> scopeCompIds, Boolean requireValidation, Boolean allowProxyFill) {}
    public record BindingRequest(String sourceIndexGid, String tmplVersionGid, List<String> scopeCompIds,
                                 Boolean requireValidation, Boolean allowProxyFill) {}
    public record BindingPatch(List<String> scopeCompIds, Boolean requireValidation, Boolean allowProxyFill, Boolean isComAnn) {}
    public record OrderRequest(List<String> blockOrder) {}
    public record PreviewRequest(String targetVersionGid) {}
    public record AdoptRequest(String migrationGid, String requestId) {}

    public record Task(Long taskGid, String taskTitle, int startYear, int endYear, String periodType,
                       boolean enabled, boolean archived, Instant stopDate) {}
    public record Scope(Long taskScopeGid, Long taskGid, String sourceCompId, boolean published, boolean locked,
                        String compCode, String compName, String parentCompId, int orgLevel) {}
    public record Updated(boolean updated) {}
    public record Version(Long dataVersionGid, Long taskGid, String calVersion, String versionName, String detailDesc,
                          boolean isDefault, boolean frozen, String copyState, Long copiedFromVersionGid,
                          String copiedFromVersionName, int instanceCount, int versionRev, Long fetchProfileGid,
                          String fetchProfileCode, String fetchProfileName, Instant creTime) {}
    public record CopyResult(Long dataVersionGid, String calVersion, String versionName, Long copiedFromVersionGid,
                             int copiedInstances, int copiedRows, String copyState) {}
    public record Profile(Long dataVersionGid, Long fetchProfileGid, String fetchProfileName) {}
    public record Freeze(Long dataVersionGid, boolean frozen) {}
    public record Material(Long sourceIndexGid, String costMonitorId, String materialName, Long bindingGid,
                           Long tmplVersionGid, int bindingRev, List<String> scopeCompIds, boolean queryOnly) {}
    public record Binding(Long sourceIndexGid, String costMonitorId, String materialName, String labelName,
                          Long bindingGid, Long tmplGid, String tmplCode, String tmplName, Long tmplVersionGid,
                          Integer versionNo, Long latestVersionGid, Integer latestVersionNo, boolean hasNewerVersion,
                          Integer bindingRev, String bindingState, boolean requireValidation, boolean allowProxyFill,
                          Map<String, Object> sourcePolicy, boolean isComAnn, boolean queryOnly, List<String> scopeCompIds,
                          List<String> blockNames, int blockCount, boolean hasBusinessData) {}
    public record Created(Long bindingGid, Long tmplVersionGid, int bindingRev, List<String> scopeCompIds, boolean queryOnly) {}
    public record Config(Long bindingGid, boolean updated, boolean queryOnly, boolean isComAnn) {}
    public record Order(Long bindingGid, List<String> displayBlockOrder, boolean approvalPreserved) {}
    public record FrozenBlocker(Long relUnitGid, Long dataVersionGid, String versionName, String sourceCompId, String reason) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BlockDiff(Boolean storageChanged, Boolean blockRemoved, String blockName, String tableType,
                            String storageMode, String newTableType, String newStorageMode, Map<String, String> renamedCodeMap,
                            List<String> removedCodes, List<String> typeChangedCodes, List<String> addedCodes) {}
    public record Diff(Map<String, BlockDiff> blocks, List<String> notes, List<String> removedBlocks, List<String> addedBlocks) {}
    public record Preview(Long migrationGid, Long bindingGid, int expectedBindingRev, Long fromVersionGid,
                          int fromVersionNo, Long toVersionGid, int toVersionNo, boolean canAdopt,
                          List<FrozenBlocker> frozenBlockers, List<String> ruleRefBlockers, int affectedVersionCount,
                          List<String> affectedVersionNames, int affectedCompCount, List<String> scopeOrgNames,
                          List<String> applicableOrgNames, int affectedInstanceCount, int approvalResetCount,
                          boolean queryOnly, Diff diff, String riskSummary) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Adopted(Long migrationGid, Long bindingGid, Long tmplVersionGid, Integer bindingRev,
                          Integer migratedInstances, Boolean queryOnly, String status, Boolean idempotent) {}
}
