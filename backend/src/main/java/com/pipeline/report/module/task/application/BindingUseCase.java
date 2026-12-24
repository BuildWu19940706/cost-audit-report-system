package com.pipeline.report.module.task.application;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import com.pipeline.report.kernel.audit.AuditTrailService;
import com.pipeline.report.kernel.period.PeriodCalculator;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.task.infra.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class BindingUseCase {
    private final TaskRepository tasks;
    private final TaskScopeRepository taskScopes;
    private final DataVersionRepository versions;
    private final MaterialCatalogRepository catalog;
    private final TaskBindingRepository links;
    private final MaterialScopeRepository scopesRepo;
    private final MenuAuthPort authAdapter;
    private final SnowflakeIdGenerator idGenerator;
    private final AuditTrailService auditLogService;
    private final TemplateFacade templateService;
    private final PeriodCalculator periodCalculator;
    private final FillInstanceFacade instancesFacade;
    private final FillDataFacade data;
    private final ApprovalFacade approval;
    private final BindingRules bindingRules;

    /**
     * 确保默认监审任务(1001)下自动登记一条内置的「受托运维收入查询」资料（表号 Q-01），开箱即可穿透体验。
     */
    @Transactional
    public void ensureDefaultQueryMaterial(Long taskGid) {
        authAdapter.requireMenu("TASK_SETTING");
        if (taskGid == null || taskGid != 1001L) return;
        if (catalog.defaultCount(taskGid) > 0) return;
        tasks.lock(taskGid);
        Integer exists = catalog.defaultCount(taskGid);
        if (exists != null && exists > 0) return;

        Integer taskExists = tasks.count(taskGid);
        if (taskExists == null || taskExists == 0) return;

        Long queryVerGid = templateService.ensureDefaultQueryTemplate();
        if (queryVerGid == null) return;

        long sourceIndexGid = idGenerator.nextId();
        long bindingGid = idGenerator.nextId();
        Timestamp now = Timestamp.from(Instant.now());
        String user = "system";

        catalog.insertDefault(sourceIndexGid, taskGid, now, user);
        links.insertDefault(bindingGid, taskGid, sourceIndexGid, queryVerGid, now, user);
        List<String> compIds = taskScopes.companies(taskGid);
        updateMaterialScopesInternal(taskGid, bindingGid, sourceIndexGid, queryVerGid, 1, compIds, user, now);
    }

    @Transactional
    public List<Map<String, Object>> listTaskBindings(Long taskGid) {
        authAdapter.requireMenu("TASK_SETTING");
        ensureDefaultQueryMaterial(taskGid);
        var bindings = links.list(taskGid);
        var scopes = scopesRepo.byBinding(bindings.stream().map(m -> m.get("bindingGid")).toList());
        var summaries = templateService.bindingSummaries(bindings.stream().map(m -> (Long) m.get("tmplVersionGid")).toList());
        for (Map<String, Object> binding : bindings) {
            Long version = (Long) binding.get("tmplVersionGid");
            var meta = version == null ? null : summaries.get(version);
            Long latest = meta == null ? null : meta.latestVersionGid();
            binding.put("tmplGid", meta == null ? null : meta.tmplGid());
            binding.put("tmplCode", meta == null ? null : meta.tmplCode());
            binding.put("tmplName", meta == null ? null : meta.tmplName());
            binding.put("versionNo", meta == null ? null : meta.versionNo());
            binding.put("latestVersionGid", latest);
            binding.put("latestVersionNo", meta == null ? null : meta.latestVersionNo());
            binding.put("hasNewerVersion", latest != null && !latest.equals(version));
            List<String> blockNames = meta == null ? List.of() : meta.blockNames();
            boolean queryOnly = meta != null && meta.queryOnly();
            binding.put("queryOnly", queryOnly);
            binding.put("requireValidation", !queryOnly && Boolean.TRUE.equals(binding.get("requireValidation")));
            binding.put("scopeCompIds", scopes.getOrDefault(binding.get("bindingGid"), List.of()));
            binding.put("blockNames", blockNames);
            binding.put("blockCount", blockNames.size());
            if (binding.get("bindingGid") != null) {
                binding.put("hasBusinessData", data.hasMaterialData(taskGid, (Long) binding.get("sourceIndexGid"), null));
            } else {
                binding.put("hasBusinessData", false);
            }
        }
        return bindings;
    }
    /**
     * 新增报送资料目录项并绑定已发布模板（S-01，支持普通填报模板及只读查询表模板）。
     */
    @Transactional
    public Map<String, Object> registerNewMaterial(Long taskGid, String costMonitorId, String materialName,
                                                   String labelName, Long tmplVersionGid,
                                                   List<String> scopeCompIds, Boolean requireValidation) {
        return registerNewMaterial(taskGid, costMonitorId, materialName, labelName, tmplVersionGid, scopeCompIds, requireValidation, null);
    }

    @Transactional
    public Map<String, Object> registerNewMaterial(Long taskGid, String costMonitorId, String materialName,
                                                   String labelName, Long tmplVersionGid,
                                                   List<String> scopeCompIds, Boolean requireValidation, Boolean allowProxyFill) {
        authAdapter.requireMenu("TASK_SETTING");
        if (costMonitorId == null || costMonitorId.isBlank() || materialName == null || materialName.isBlank()) {
            throw new BizException("VALIDATION_ERROR", "资料编码与资料名称不能为空");
        }
        bindingRules.verifyNoMixedQueryBlocks(tmplVersionGid);
        boolean queryOnly = templateService.isQueryOnlyVersion(tmplVersionGid);
        long sourceIndexGid = idGenerator.nextId();
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        String defaultLabel = queryOnly ? "201 查询报表" : "101 调查表";
        catalog.insert(sourceIndexGid, taskGid, costMonitorId, materialName, labelName, defaultLabel, now, user);
        Map<String, Object> bindRes = createInitialBinding(taskGid, sourceIndexGid, tmplVersionGid, scopeCompIds, !queryOnly && Boolean.TRUE.equals(requireValidation), allowProxyFill);
        Map<String, Object> res = new LinkedHashMap<>(bindRes);
        res.put("sourceIndexGid", sourceIndexGid);
        res.put("costMonitorId", costMonitorId.trim());
        res.put("materialName", materialName.trim());
        res.put("queryOnly", queryOnly);
        return res;
    }

    /**
     * 报送设置首次绑定模板并设置编报单位（S02～S04 / Q14 首次绑定同样强制选目标模板最新已发布版本）。
     */
    // @feature binding @rule S04
    @Transactional
    public Map<String, Object> createInitialBinding(Long taskGid, Long sourceIndexGid, Long tmplVersionGid,
                                                    List<String> scopeCompIds, Boolean requireValidation) {
        return createInitialBinding(taskGid, sourceIndexGid, tmplVersionGid, scopeCompIds, requireValidation, null);
    }

    // @feature binding @rule S04
    @Transactional
    public Map<String, Object> createInitialBinding(Long taskGid, Long sourceIndexGid, Long tmplVersionGid,
                                                    List<String> scopeCompIds, Boolean requireValidation, Boolean allowProxyFill) {
        authAdapter.requireMenu("TASK_SETTING");
        String user = UserContext.require().getUsername();
        tasks.lock(taskGid);
        if (!catalog.belongsToTask(taskGid, sourceIndexGid)) {
            throw new BizException("NOT_FOUND", "该任务下不存在指定资料");
        }
        Timestamp now = Timestamp.from(Instant.now());

        bindingRules.verifyLatestPublishedVersionForTask(taskGid, tmplVersionGid);
        bindingRules.verifyNoMixedQueryBlocks(tmplVersionGid);
        boolean queryOnly = templateService.isQueryOnlyVersion(tmplVersionGid);

        Integer existing = links.count(taskGid, sourceIndexGid);
        if (existing != null && existing > 0) {
            throw new BizException("DUPLICATE_KEY", "该资料已绑定模板，如需切换版本请使用换版预检与确认流程");
        }

        long bindingGid = idGenerator.nextId();
        int reqVal = (!queryOnly && Boolean.TRUE.equals(requireValidation)) ? 1 : 0;
        int proxyFill = (allowProxyFill == null || Boolean.TRUE.equals(allowProxyFill)) ? 1 : 0;
        links.insert(bindingGid, taskGid, sourceIndexGid, tmplVersionGid, reqVal, proxyFill, now, user);

        List<String> compIds = (scopeCompIds != null && !scopeCompIds.isEmpty())
                ? scopeCompIds
                : taskScopes.companies(taskGid);

        updateMaterialScopesInternal(taskGid, bindingGid, sourceIndexGid, tmplVersionGid, 1, compIds, user, now);

        auditLogService.record(taskGid, null, null, "TASK_BINDING", String.valueOf(bindingGid), null, null,
                null, Map.of("sourceIndexGid", sourceIndexGid, "tmplVersionGid", tmplVersionGid, "scopeCompIds", compIds, "queryOnly", queryOnly),
                queryOnly ? "报送设置首次绑定查询表模板并初始化查询实例" : "报送设置首次绑定模板并初始化实例");
        return Map.of("bindingGid", bindingGid, "tmplVersionGid", tmplVersionGid, "bindingRev", 1, "scopeCompIds", compIds, "queryOnly", queryOnly);
    }

    @Transactional
    public Map<String, Object> updateBindingConfig(Long bindingGid, List<String> scopeCompIds, Boolean requireValidation) {
        return updateBindingConfig(bindingGid, scopeCompIds, requireValidation, null);
    }

    @Transactional
    public Map<String, Object> updateBindingConfig(Long bindingGid, List<String> scopeCompIds, Boolean requireValidation, Boolean allowProxyFill) {
        return updateBindingConfig(bindingGid, scopeCompIds, requireValidation, allowProxyFill, null);
    }

    /**
     * 报送设置变更（CR-010 K10/K27）：除既有开关外支持资料级 {@code IS_COM_ANN} 非对称切换。
     * 整期→分份允许（末年数据原地作为末年份，前端二次确认）；分份→整期存在非末年数据则阻断。
     */
    @Transactional
    public Map<String, Object> updateBindingConfig(Long bindingGid, List<String> scopeCompIds, Boolean requireValidation,
                                                   Boolean allowProxyFill, Boolean isComAnn) {
        authAdapter.requireMenu("TASK_SETTING");
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        // S06/S08：先锁绑定行并拒绝换版迁移中的配置变更，避免与 adoptMigration 并发产生旧版本实例或漏复制实例
        tasks.lock(((Number) links.find(bindingGid).get("TASK_GID")).longValue());
        Map<String, Object> b = links.lock(bindingGid);
        if (!"READY".equals(String.valueOf(b.get("BINDING_STATE")))) {
            throw new BizException("BINDING_CHANGED", "该资料正在执行模板换版迁移，请稍后再调整报送设置", null, true);
        }
        Long taskGid = ((Number) b.get("TASK_GID")).longValue();
        Long sourceIndexGid = ((Number) b.get("SOURCE_INDEX_GID")).longValue();
        Long tmplVersionGid = ((Number) b.get("TMPL_VERSION_GID")).longValue();
        int bindingRev = ((Number) b.get("BINDING_REV")).intValue();
        boolean queryOnly = templateService.isQueryOnlyVersion(tmplVersionGid);

        if (requireValidation != null && !queryOnly) {
            links.validation(requireValidation, now, user, bindingGid);
        }
        if (allowProxyFill != null && !queryOnly) {
            links.proxy(allowProxyFill, now, user, bindingGid);
        }
        if (isComAnn != null) {
            applyIsComAnnSwitch(taskGid, sourceIndexGid, isComAnn, user, now);
        }
        if (scopeCompIds != null) {
            updateMaterialScopesInternal(taskGid, bindingGid, sourceIndexGid, tmplVersionGid, bindingRev, scopeCompIds, user, now);
        }
        return Map.of("bindingGid", bindingGid, "updated", true, "queryOnly", queryOnly,
                "isComAnn", catalog.currentIsComAnn(sourceIndexGid));
    }

    /** 资料级“是否按周期分份”非对称切换（CR-010 K10）。 */
    private void applyIsComAnnSwitch(Long taskGid, Long sourceIndexGid, boolean newValue, String user, Timestamp now) {
        boolean current = catalog.currentIsComAnn(sourceIndexGid);
        if (current == newValue) return;
        var mp = periodCalculator.resolveByTaskAndIndex(taskGid, sourceIndexGid);
        if (!newValue) {
            // 分份→整期：存在非末年业务数据则阻断，避免数据失去归属期间
            String lastPeriod = periodCalculator.defaultPeriod(mp);
            if (data.hasMaterialData(taskGid, sourceIndexGid, lastPeriod)) {
                throw new BizException("PERIOD_SPLIT_BLOCKED",
                        "该资料在非末年期间已存在业务数据，不能切回整期；请先清空非末年数据或保持按周期分份");
            }
        }
        catalog.split(newValue, now, user, sourceIndexGid);
        // K27：不递增 BINDING_REV，仅记审计
        auditLogService.record(taskGid, null, null, "IS_COM_ANN", String.valueOf(sourceIndexGid), null, null,
                Map.of("isComAnn", current), Map.of("isComAnn", newValue),
                newValue ? "整期切换为按周期分份（末年数据原地保留为末年份）" : "按周期分份切换为整期");
    }


    /**
     * 同绑定版本内纯展示调整（如页签顺序）沿用原审批，不递增受审 DATA_REV（AT67）。
     */
    @Transactional
    public Map<String, Object> updateDisplayOrder(Long bindingGid, List<String> blockOrder) {
        authAdapter.requireMenu("TASK_SETTING");
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        Map<String, Object> b = links.policy(bindingGid);
        Map<String, Object> policy = JsonCodec.parseMap(b.get("SOURCE_POLICY_JSON"));
        List<String> oldOrder = (List<String>) policy.get("displayBlockOrder");
        policy.put("displayBlockOrder", blockOrder);

        links.updatePolicy(policy, now, user, bindingGid);
        auditLogService.record(((Number) b.get("TASK_GID")).longValue(), null, null, "DISPLAY_ORDER",
                String.valueOf(bindingGid), null, null, Map.of("order", oldOrder == null ? List.of() : oldOrder),
                Map.of("order", blockOrder), "纯展示页签排序调整（沿用原审批）");
        return Map.of("bindingGid", bindingGid, "displayBlockOrder", blockOrder, "approvalPreserved", true);
    }

    @SuppressWarnings("unchecked")
    private void updateMaterialScopesInternal(Long taskGid, Long bindingGid, Long sourceIndexGid, Long tmplVersionGid,
                                              int bindingRev, List<String> compIds, String user, Timestamp now) {
        // 移除编报单位前置校验：审批中的资料移出范围会导致轮次既不能通过也不能退回（CR-006 4.7）
        Set<String> keptComps = new LinkedHashSet<>(compIds);
        List<String> removedComps = scopesRepo.active(bindingGid).stream()
                .filter(c -> !keptComps.contains(c))
                .distinct()
                .toList();
        if (!removedComps.isEmpty()) {
            assertUnitsRemovable(taskGid, sourceIndexGid, removedComps);
        }

        scopesRepo.deactivate(now, user, bindingGid);
        List<Long> dataVersionGids = versions.ids(taskGid);

        for (String compId : new LinkedHashSet<>(compIds)) {
            Integer inTask = taskScopes.count(taskGid, compId);
            if (inTask == null || inTask == 0) {
                throw new BizException("VALIDATION_ERROR", "编报单位不在本任务范围内: " + compId);
            }
            Integer existsScope = scopesRepo.count(bindingGid, compId);
            if (existsScope != null && existsScope > 0) {
                scopesRepo.restore(now, user, bindingGid, compId);
            } else {
                scopesRepo.insert(bindingGid, compId, now, user);
            }

            // 为每个数据版本自动初始化缺失的资料实例与首审批轮次
            for (Long dvGid : dataVersionGids) {
                var instance = instancesFacade.ensureInstance(taskGid, dvGid, sourceIndexGid, compId, tmplVersionGid, bindingRev);
                if (instance.created()) {
                    long round = approval.initializeRound(instance.id(), user);
                    instancesFacade.attachInitialRound(instance.id(), round);
                }
            }
        }
    }

    /**
     * 移除编报单位前置校验：任一实例当前轮次不在 {@code DRAFT} / {@code COMPLETED}，整次拒绝并明示原因。
     * 数据本身不删，只停用范围；重新加入范围时由 {@link #updateMaterialScopesInternal} 复位。
     */
    // @feature fill-workspace @rule AT44
    private void assertUnitsRemovable(Long taskGid, Long sourceIndexGid, List<String> removedComps) {
        var blocked = scopesRepo.blocked(taskGid, sourceIndexGid, removedComps);
        if (blocked.isEmpty()) return;
        Set<String> comps = new LinkedHashSet<>();
        for (Map<String, Object> row : blocked) comps.add(String.valueOf(row.get("SOURCE_COMP_ID")));
        throw new BizException("VALIDATION_ERROR",
                "单位 " + String.join("、", comps) + " 存在审批中的资料（当前节点 " + blocked.get(0).get("PROCESS_NODE")
                        + "），请先撤回或退回该单位资料后再移出编报范围");
    }
}
