package com.pipeline.report.module.task.application;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.adapter.port.OrgNode;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import com.pipeline.report.shared.value.GidCodec;
import com.pipeline.report.kernel.audit.AuditTrailService;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.fetch.facade.FetchProfileFacade;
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
public class RebindMigrationUseCase {
    private final TaskRepository tasks;
    private final TaskBindingRepository links;
    private final MaterialScopeRepository scopesRepo;
    private final MigrationRepository migrations;
    private final OrgPort orgPort;
    private final MenuAuthPort authAdapter;
    private final SnowflakeIdGenerator idGenerator;
    private final AuditTrailService auditLogService;
    private final TemplateFacade templateService;
    private final FetchProfileFacade fetchProfileService;
    private final FillInstanceFacade instancesFacade;
    private final FillDataFacade data;
    private final ApprovalFacade approval;
    private final BindingRules bindingRules;

    /**
     * 换版影响预检（S05～S07 / AT17 / AT61 / CR-009：冻结实例与取数规则缺失均默认阻断换版）。
     */
    // @feature fetch @rule AT83
    @Transactional
    public Map<String, Object> previewRebind(Long bindingGid, Long targetVersionGid) {
        authAdapter.requireMenu("TASK_SETTING");
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        Map<String, Object> binding = links.find(bindingGid);
        Long taskGid = ((Number) binding.get("TASK_GID")).longValue();
        Long sourceIndexGid = ((Number) binding.get("SOURCE_INDEX_GID")).longValue();
        Long fromVersionGid = ((Number) binding.get("TMPL_VERSION_GID")).longValue();
        int bindingRev = ((Number) binding.get("BINDING_REV")).intValue();

        bindingRules.verifyLatestPublishedVersionForTask(taskGid, targetVersionGid);
        bindingRules.verifyNoMixedQueryBlocks(targetVersionGid);
        if (fromVersionGid.equals(targetVersionGid)) {
            throw new BizException("VALIDATION_ERROR", "目标版本与当前绑定版本一致，无需换版");
        }
        boolean fromQueryOnly = templateService.isQueryOnlyVersion(fromVersionGid);
        boolean toQueryOnly = templateService.isQueryOnlyVersion(targetVersionGid);
        if (fromQueryOnly != toQueryOnly) {
            throw new BizException("VALIDATION_ERROR", "查询类资料与填报类资料严格隔离，禁止跨类换版");
        }

        // 比较新旧版本结构差异（基于稳定 BLOCK_KEY / FIELD_KEY / ITEM_KEY）
        Map<String, Object> fromDef = templateService.getVersionDefinition(fromVersionGid).toLegacyMap();
        Map<String, Object> toDef = templateService.getVersionDefinition(targetVersionGid).toLegacyMap();
        Map<String, Object> diff = computeSchemaDiff(fromDef, toDef);

        // 枚举该任务该资料下所有数据版本 × 所有单位实例，检查冻结状态（查询类资料无填报数据与审批，跳过冻结阻断）
        List<Map<String, Object>> instances = links.previewInstances(taskGid, sourceIndexGid);

        List<Map<String, Object>> frozenBlockers = new ArrayList<>();
        Set<Long> affectedVersions = new LinkedHashSet<>();
        Set<String> affectedVersionNames = new LinkedHashSet<>();
        Set<String> affectedComps = new LinkedHashSet<>();
        int approvalResetCount = 0;

        for (Map<String, Object> inst : instances) {
            affectedVersions.add(((Number) inst.get("DATA_VERSION_GID")).longValue());
            affectedVersionNames.add(String.valueOf(inst.getOrDefault("SETTLE_VERSION_NAME", inst.get("DATA_VERSION_GID"))));
            affectedComps.add(String.valueOf(inst.get("SOURCE_COMP_ID")));
            if (!fromQueryOnly) {
                String node = String.valueOf(inst.getOrDefault("PROCESS_NODE", "DRAFT"));
                if (!"DRAFT".equals(node)) {
                    approvalResetCount++;
                }
                boolean instFrozen = ((Number) inst.get("INST_FROZEN")).intValue() == 1;
                boolean verFrozen = ((Number) inst.get("VER_FROZEN")).intValue() == 1;
                boolean override = ((Number) inst.get("FREEZE_OVERRIDE")).intValue() == 1;
                if (instFrozen || (verFrozen && !override)) {
                    frozenBlockers.add(Map.of(
                            "relUnitGid", GidCodec.toLong(inst.get("REL_UNIT_GID")),
                            "dataVersionGid", GidCodec.toLong(inst.get("DATA_VERSION_GID")),
                            "versionName", inst.getOrDefault("SETTLE_VERSION_NAME", ""),
                            "sourceCompId", inst.get("SOURCE_COMP_ID"),
                            "reason", instFrozen ? "单表已冻结" : "所属监审数据版本已整体冻结（未单独重开）"
                    ));
                }
            }
        }
        // CR-009：目标版本必须保留已绑定取数方案引用的规则，否则换版后取数会找不到规则
        Long targetTmplGid = toDef.get("tmplGid") != null ? ((Number) toDef.get("tmplGid")).longValue() : null;
        var ruleRefBlockers = fetchProfileService.rebindBlockers(targetTmplGid, taskGid, targetVersionGid);

        // P0-04：清零 SYS_MOCK_ORG 直连，机构名称/排序经 OrgPort#findByCompIds 显式按 sortNo + compId 排序
        Comparator<OrgNode> orgOrder = Comparator.comparingInt(OrgNode::getSortNo)
                .thenComparing(n -> Objects.toString(n.getCompId(), ""));
        List<String> scopeOrgNames = affectedComps.isEmpty() ? List.of()
                : orgPort.findByCompIds(affectedComps).values().stream()
                        .sorted(orgOrder).map(OrgNode::getCompName).toList();
        List<String> applicableCompIds = scopesRepo.active(bindingGid);
        List<String> applicableOrgNames = orgPort.findByCompIds(applicableCompIds).values().stream()
                .sorted(orgOrder).map(OrgNode::getCompName).toList();

        long migrationGid = idGenerator.nextId();
        boolean canAdopt = frozenBlockers.isEmpty() && ruleRefBlockers.isEmpty();

        Map<String, Object> scopeSnapshot = new LinkedHashMap<>();
        scopeSnapshot.put("fromVersionNo", fromDef.get("versionNo"));
        scopeSnapshot.put("toVersionNo", toDef.get("versionNo"));
        scopeSnapshot.put("affectedVersionCount", affectedVersions.size());
        scopeSnapshot.put("affectedCompCount", affectedComps.size());
        scopeSnapshot.put("affectedInstanceCount", instances.size());
        scopeSnapshot.put("approvalResetCount", approvalResetCount);
        scopeSnapshot.put("frozenBlockers", frozenBlockers);
        scopeSnapshot.put("ruleRefBlockers", ruleRefBlockers);
        scopeSnapshot.put("instances", instances.stream().map(i -> Map.of(
                "relUnitGid", GidCodec.toLong(i.get("REL_UNIT_GID")),
                "dataRev", i.get("DATA_REV")
        )).toList());

        String state = canAdopt ? "PREVIEWED" : (frozenBlockers.isEmpty() ? "BLOCKED_INCOMPATIBLE" : "BLOCKED_FROZEN");
        migrations.insert(migrationGid, bindingGid, fromVersionGid, targetVersionGid, bindingRev,
                state, scopeSnapshot, diff, now, user);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("migrationGid", migrationGid);
        result.put("bindingGid", bindingGid);
        result.put("expectedBindingRev", bindingRev);
        result.put("fromVersionGid", fromVersionGid);
        result.put("fromVersionNo", fromDef.get("versionNo"));
        result.put("toVersionGid", targetVersionGid);
        result.put("toVersionNo", toDef.get("versionNo"));
        result.put("canAdopt", canAdopt);
        result.put("frozenBlockers", frozenBlockers);
        result.put("ruleRefBlockers", ruleRefBlockers);
        result.put("affectedVersionCount", affectedVersions.size());
        result.put("affectedVersionNames", new ArrayList<>(affectedVersionNames));
        result.put("affectedCompCount", affectedComps.size());
        result.put("scopeOrgNames", scopeOrgNames);
        result.put("applicableOrgNames", applicableOrgNames);
        result.put("affectedInstanceCount", instances.size());
        result.put("approvalResetCount", approvalResetCount);
        result.put("queryOnly", fromQueryOnly);
        result.put("diff", diff);
        result.put("riskSummary", !canAdopt
                ? (frozenBlockers.isEmpty()
                ? String.format("检测到 %d 项取数方案路由在目标版本中缺少对应取数规则，已阻断换版。请先在目标版本保留同名规则或调整取数方案路由。", ruleRefBlockers.size())
                : String.format("检测到 %d 份实例处于冻结状态（含整版本冻结），已阻断换版。请先解冻或单独重开目标报表后再执行换版。", frozenBlockers.size()))
                : (fromQueryOnly
                ? String.format("确认换版将把只读查询模板由 V%s 切换为 V%s，涉及 %d 个数据版本、%d 家单位、共 %d 份查询资料；查询表不保存填报业务数据，不触发数据迁移与审批重置。",
                fromDef.get("versionNo"), toDef.get("versionNo"), affectedVersions.size(), affectedComps.size(), instances.size())
                : String.format("确认换版将把 V%s 切换为 V%s，涉及 %d 个数据版本、%d 家单位、共 %d 份实例；删除字段值将移除并留审计，类型变化字段值将清空，所有受影响资料的审批状态将重置为草稿需重新提报审核。",
                fromDef.get("versionNo"), toDef.get("versionNo"), affectedVersions.size(), affectedComps.size(), instances.size())));
        return result;
    }

    /**
     * 确认执行统一换版迁移（AT17 / AT61）。
     */
    // @feature binding @rule AT61
    @Transactional
    public Map<String, Object> adoptMigration(Long bindingGid, Long migrationGid, String requestId) {
        authAdapter.requireMenu("TASK_SETTING");
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        Long taskGid = GidCodec.toLong(links.find(bindingGid).get("TASK_GID"));
        tasks.lock(taskGid);
        Map<String, Object> mig = migrations.find(migrationGid, bindingGid);
        if ("COMMITTED".equals(mig.get("JOB_STATE"))) {
            return Map.of("migrationGid", migrationGid, "status", "COMMITTED", "idempotent", true);
        }
        if ("BLOCKED_FROZEN".equals(mig.get("JOB_STATE"))) {
            throw new BizException("FROZEN", "该换版预检存在已冻结数据版本或单表，已被阻断；请先解冻或单表重开后重新预检");
        }
        if ("BLOCKED_INCOMPATIBLE".equals(mig.get("JOB_STATE"))) {
            throw new BizException("FETCH_PLAN_MISSING",
                    "该换版预检存在取数方案规则缺失的阻断项，已被阻断；请在目标版本保留同名规则或调整取数方案后重新预检");
        }

        var binding = links.lock(bindingGid);
        Long sourceIndexGid = ((Number) binding.get("SOURCE_INDEX_GID")).longValue();
        int curBindingRev = ((Number) binding.get("BINDING_REV")).intValue();
        int expBindingRev = ((Number) mig.get("EXPECTED_BINDING_REV")).intValue();
        if (curBindingRev != expBindingRev || !"READY".equals(binding.get("BINDING_STATE"))
                || !Objects.equals(GidCodec.toLong(binding.get("TMPL_VERSION_GID")), GidCodec.toLong(mig.get("FROM_VERSION_GID")))) {
            throw new BizException("BINDING_CHANGED", "绑定修订已变化，请重新预检", null, true);
        }

        Long fromVersionGid = ((Number) mig.get("FROM_VERSION_GID")).longValue();
        Long toVersionGid = ((Number) mig.get("TO_VERSION_GID")).longValue();
        // 二次核对目标仍是最新已发布版（S05）且不跨类换版
        bindingRules.verifyLatestPublishedVersionForTask(taskGid, toVersionGid);
        bindingRules.verifyNoMixedQueryBlocks(toVersionGid);
        boolean queryOnly = templateService.isQueryOnlyVersion(toVersionGid);
        if (templateService.isQueryOnlyVersion(fromVersionGid) != queryOnly) {
            throw new BizException("VALIDATION_ERROR", "查询类资料与填报类资料严格隔离，禁止跨类换版");
        }

        var target = templateService.getVersionDefinition(toVersionGid);
        if (!fetchProfileService.rebindBlockers(target.tmplGid(), taskGid, toVersionGid).isEmpty()) {
            throw new BizException("FETCH_PROFILE_INCOMPATIBLE", "取数方案已变化，请重新预检");
        }
        // 锁定绑定状态为 PREPARING（带 CAS 校验）
        int prepUpdated = links.prepare(now, user, bindingGid, curBindingRev);
        if (prepUpdated == 0) {
            throw new BizException("BINDING_CHANGED", "绑定修订已并发变更，请重新预检", null, true);
        }

        var ids = instancesFacade.lockForRebind(taskGid, sourceIndexGid, fromVersionGid, curBindingRev);
        int newBindingRev = curBindingRev + 1;
        Map<Long, Long> rounds = new LinkedHashMap<>();
        if (!queryOnly) {
            for (long id : ids) rounds.put(id, approval.resetRound(id, user));
        }
        for (long id : ids) {
            if (!queryOnly) data.migrateVersionRows(id, fromVersionGid, toVersionGid);
            instancesFacade.adoptVersion(id, fromVersionGid, toVersionGid, curBindingRev, rounds.get(id));
        }
        int migratedCount = ids.size();

        // 统一切换任务资料绑定
        links.adopt(toVersionGid, newBindingRev, now, user, bindingGid);
        migrations.commit(now, user, migrationGid);

        auditLogService.record(taskGid, null, null, "TEMPLATE_MIGRATION", String.valueOf(migrationGid),
                null, null, Map.of("fromVersionGid", mig.get("FROM_VERSION_GID")),
                Map.of("toVersionGid", toVersionGid, "migratedInstances", migratedCount, "queryOnly", queryOnly),
                queryOnly ? "查询类资料轻量换版（无数据迁移与审批重置）" : "执行统一换版迁移并重置审批为草稿");

        return Map.of(
                "migrationGid", migrationGid,
                "bindingGid", bindingGid,
                "tmplVersionGid", toVersionGid,
                "bindingRev", newBindingRev,
                "migratedInstances", migratedCount,
                "queryOnly", queryOnly,
                "status", "COMMITTED"
        );
    }

    private static String entityResourceSignature(Map<String, Object> block) {
        if (block == null) return "";
        Object resGid = block.get("resourceGid");
        if (resGid == null) resGid = block.get("entityResourceGid");
        if (resGid != null && !resGid.toString().isBlank()) {
            return "GID:" + resGid.toString().trim();
        }
        return "BT:" + String.valueOf(block.getOrDefault("businessType", "")).trim().toUpperCase(Locale.ROOT);
    }

    /**
     * 基于稳定身份 {@code fieldKey} 比对新旧模板版本的字段结构差异（AT17 / AT61）：
     * 识别改码（同 fieldKey 不同 fieldCode，保留原值）、删除字段（移除并留审计）、数据类型变更（清空待补）与新增字段。
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> computeSchemaDiff(Map<String, Object> fromDef, Map<String, Object> toDef) {
        Map<String, Map<String, Object>> fromBlocks = new LinkedHashMap<>();
        for (Map<String, Object> b : (List<Map<String, Object>>) fromDef.get("blocks")) {
            fromBlocks.put(String.valueOf(b.get("blockKey")), b);
        }
        Map<String, Object> blockDiffs = new LinkedHashMap<>();
        List<String> summaryNotes = new ArrayList<>();
        List<String> removedBlocks = new ArrayList<>();
        List<String> addedBlocks = new ArrayList<>();

        for (Map<String, Object> tb : (List<Map<String, Object>>) toDef.get("blocks")) {
            String bk = String.valueOf(tb.get("blockKey"));
            Map<String, Object> fb = fromBlocks.get(bk);
            if (fb == null) {
                addedBlocks.add(bk);
                summaryNotes.add("新增数据块: " + tb.get("blockName"));
                continue;
            }
            String oldTableType = String.valueOf(fb.getOrDefault("tableType", ""));
            String newTableType = String.valueOf(tb.getOrDefault("tableType", ""));
            String oldStorageMode = String.valueOf(fb.getOrDefault("storageMode", ""));
            String newStorageMode = String.valueOf(tb.getOrDefault("storageMode", ""));
            boolean storageChanged = !oldTableType.equals(newTableType)
                    || !oldStorageMode.equals(newStorageMode)
                    || ("ENTITY".equals(oldStorageMode)
                    && !entityResourceSignature(fb).equals(entityResourceSignature(tb)));
            if (storageChanged) {
                List<String> oldCodes = new ArrayList<>();
                for (Map<String, Object> f : (List<Map<String, Object>>) fb.getOrDefault("fields", List.of())) {
                    oldCodes.add(String.valueOf(f.get("fieldCode")));
                }
                List<String> newCodes = new ArrayList<>();
                for (Map<String, Object> f : (List<Map<String, Object>>) tb.getOrDefault("fields", List.of())) {
                    newCodes.add(String.valueOf(f.get("fieldCode")));
                }
                Map<String, Object> storageDiff = new LinkedHashMap<>();
                storageDiff.put("storageChanged", true);
                storageDiff.put("blockName", fb.get("blockName"));
                storageDiff.put("tableType", oldTableType);
                storageDiff.put("storageMode", oldStorageMode);
                storageDiff.put("newTableType", newTableType);
                storageDiff.put("newStorageMode", newStorageMode);
                storageDiff.put("renamedCodeMap", Map.of());
                storageDiff.put("removedCodes", oldCodes);
                storageDiff.put("typeChangedCodes", List.of());
                storageDiff.put("addedCodes", newCodes);
                blockDiffs.put(bk, storageDiff);
                removedBlocks.add(bk);
                addedBlocks.add(bk);
                summaryNotes.add("[" + bk + "] 存储模式或绑定实体变更（" + oldTableType + "/" + oldStorageMode
                        + " -> " + newTableType + "/" + newStorageMode + "）：旧表数据将清空并按新块重建");
                continue;
            }
            Map<String, Map<String, Object>> oldFieldsByKey = new LinkedHashMap<>();
            for (Map<String, Object> f : (List<Map<String, Object>>) fb.get("fields")) {
                oldFieldsByKey.put(String.valueOf(f.get("fieldKey")), f);
            }
            Map<String, Map<String, Object>> newFieldsByKey = new LinkedHashMap<>();
            for (Map<String, Object> f : (List<Map<String, Object>>) tb.get("fields")) {
                newFieldsByKey.put(String.valueOf(f.get("fieldKey")), f);
            }

            Map<String, String> renamedCodeMap = new LinkedHashMap<>();
            List<String> removedCodes = new ArrayList<>();
            List<String> typeChangedCodes = new ArrayList<>();
            List<String> addedCodes = new ArrayList<>();

            for (Map.Entry<String, Map<String, Object>> e : oldFieldsByKey.entrySet()) {
                String fk = e.getKey();
                Map<String, Object> of = e.getValue();
                Map<String, Object> nf = newFieldsByKey.get(fk);
                String oldCode = String.valueOf(of.get("fieldCode"));
                if (nf == null) {
                    removedCodes.add(oldCode);
                    summaryNotes.add("[" + bk + "] 删除字段 " + of.get("fieldName") + "(" + oldCode + ")：原值将移除并留审计");
                } else {
                    String newCode = String.valueOf(nf.get("fieldCode"));
                    if (!oldCode.equals(newCode)) {
                        renamedCodeMap.put(oldCode, newCode);
                        summaryNotes.add("[" + bk + "] 字段改码 " + oldCode + " -> " + newCode + "：按稳定身份保留原值");
                    }
                    if (!String.valueOf(of.get("dataType")).equals(String.valueOf(nf.get("dataType")))) {
                        typeChangedCodes.add(newCode);
                        summaryNotes.add("[" + bk + "] 字段类型变更 " + nf.get("fieldName") + "(" + of.get("dataType") + "->" + nf.get("dataType") + ")：原值将清空待补");
                    }
                }
            }
            for (Map.Entry<String, Map<String, Object>> e : newFieldsByKey.entrySet()) {
                if (!oldFieldsByKey.containsKey(e.getKey())) {
                    String newCode = String.valueOf(e.getValue().get("fieldCode"));
                    addedCodes.add(newCode);
                    summaryNotes.add("[" + bk + "] 新增字段 " + e.getValue().get("fieldName") + "(" + newCode + ")：按默认值初始化");
                }
            }
            blockDiffs.put(bk, Map.of(
                    "renamedCodeMap", renamedCodeMap,
                    "removedCodes", removedCodes,
                    "typeChangedCodes", typeChangedCodes,
                    "addedCodes", addedCodes
            ));
        }

        // BUG-006：差异集合取新旧版本并集——旧版存在、新版不存在的整块必须进入预检并清值留痕
        for (Map.Entry<String, Map<String, Object>> e : fromBlocks.entrySet()) {
            String bk = e.getKey();
            if (blockDiffs.containsKey(bk)) continue;
            Map<String, Object> fb = e.getValue();
            List<String> removedCodes = new ArrayList<>();
            for (Map<String, Object> f : (List<Map<String, Object>>) fb.getOrDefault("fields", List.of())) {
                removedCodes.add(String.valueOf(f.get("fieldCode")));
            }
            Map<String, Object> removedDiff = new LinkedHashMap<>();
            removedDiff.put("blockRemoved", true);
            removedDiff.put("blockName", fb.get("blockName"));
            removedDiff.put("tableType", fb.get("tableType"));
            removedDiff.put("storageMode", fb.get("storageMode"));
            removedDiff.put("renamedCodeMap", Map.of());
            removedDiff.put("removedCodes", removedCodes);
            removedDiff.put("typeChangedCodes", List.of());
            removedDiff.put("addedCodes", List.of());
            blockDiffs.put(bk, removedDiff);
            removedBlocks.add(bk);
            summaryNotes.add("[" + bk + "] 删除数据块 " + fb.get("blockName") + "：整块数据将清空并留审计");
        }
        return Map.of("blocks", blockDiffs, "notes", summaryNotes, "removedBlocks", removedBlocks, "addedBlocks", addedBlocks);
    }
}
