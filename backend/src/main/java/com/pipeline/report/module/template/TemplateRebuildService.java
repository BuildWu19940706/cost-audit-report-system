package com.pipeline.report.module.template;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.JsonUtils;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.job.AuditLogService;
import com.pipeline.report.module.task.TaskBindingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * CR-012 一次性重建：把实体明细模板从 T1 的 COL_* 列编码切换到实体表物理列。
 * <p>白名单 11 张模板重建（S04、S09～S16、S26、S27），S29 只删除不重建。
 * 执行前必须先 dry-run；守卫任一不满足整体中止；单事务内快照→删除→重导→重登记，失败整体回滚。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TemplateRebuildService {

    private static final String TMPL_CODE_PREFIX = "COST_0e182f78_";
    /** 需要重建的 11 张模板（顺序即重建后的资料顺序）。 */
    private static final List<String> REBUILD_SUFFIXES = List.of(
            "S04", "S09", "S10", "S11", "S12", "S13", "S14", "S15", "S16", "S26", "S27");
    /** 表4-13 已废弃：只删除、不重建、不再登记资料。 */
    private static final List<String> DISCARD_SUFFIXES = List.of("S29");

    /** CR-016：固定数据表；实体表由目录动态拼接（{@link #dataTables()}）。 */
    private static final List<String> FIXED_DATA_TABLES = List.of(
            "OOS_PC_RPT_DIM_DATA", "OOS_PC_RPT_DTL_DATA");

    private final JdbcTemplate jdbcTemplate;
    private final MenuAuthAdapter authAdapter;
    private final TemplateService templateService;
    private final TaskBindingService taskBindingService;
    private final AuditLogService auditLogService;

    /** CR-016：固定表 + 实体目录表动态拼接，避免目录新增表被重建守卫漏检。 */
    private List<String> dataTables() {
        List<String> tables = new ArrayList<>(FIXED_DATA_TABLES);
        for (Map<String, Object> catalog : templateService.listEntityDataCatalogs()) {
            tables.add(String.valueOf(catalog.get("table")));
        }
        return tables;
    }

    @Value("${report.rebuild-backup-dir:target/rebuild-backup}")
    private String backupDir;

    // @feature template-designer @rule AT85
    /** 只读预演：输出待删数量、守卫结果与 11 张资料快照，不写库。 */
    public Map<String, Object> dryRun() {
        requireAdmin();
        return analyze().toReport(true);
    }

    // @feature template-designer @rule AT85
    /** 一次性重建：守卫不满足整体中止，成功后才提交事务。 */
    @Transactional
    public Map<String, Object> execute() {
        requireAdmin();
        RebuildPlan plan = analyze();
        List<Map<String, Object>> failed = plan.failedGuards();
        if (!failed.isEmpty()) {
            String detail = failed.stream().map(g -> String.valueOf(g.get("message"))).collect(Collectors.joining("；"));
            throw new BizException("REBUILD_GUARD_FAILED", "重建守卫未通过，已整体中止（未删除任何数据）：" + detail);
        }

        Path backup = writeBackup(plan);
        log.info("[CR-012] 模板重建备份已写入 {}", backup);

        deleteMaterialsAndTemplates(plan);
        Map<String, Object> imported = templateService.importT1Templates(true);
        Map<String, Object> restored = restoreBindings(plan);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("dryRun", false);
        result.put("backupFile", backup.toString());
        result.put("imported", imported);
        result.put("restoredMaterials", restored.get("restoredMaterials"));
        result.put("discardedMaterialCodes", plan.discardedMaterialCodes);
        result.put("templates", plan.templates.size());
        result.put("deleted", plan.deleteCounts());
        result.put("guards", plan.guards);
        auditLogService.record(null, null, null, "TEMPLATE_REBUILD", "ENTITY_PHYSICALIZATION", null, null,
                plan.deleteCounts(), Map.of("imported", imported, "restoredMaterials", restored.get("restoredMaterials"),
                        "backupFile", backup.toString()),
                "一次性重建实体明细模板与资料绑定（CR-012）");
        return result;
    }

    private void requireAdmin() {
        authAdapter.requireMenu("TEMPLATE_PUBLISH");
        // 重建会重新登记资料与编报范围，需同时具备报送设置权限
        authAdapter.requireMenu("TASK_SETTING");
    }

    // ------------------------------------------------------------------ 分析

    private RebuildPlan analyze() {
        RebuildPlan plan = new RebuildPlan();
        plan.templates = jdbcTemplate.queryForList(
                "SELECT TMPL_GID, TMPL_CODE, TMPL_NAME FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE IN (" +
                        placeholders(plan.allCodes()) + ") ORDER BY TMPL_CODE", plan.allCodes().toArray());
        List<Long> tmplGids = plan.templates.stream().map(r -> ((Number) r.get("TMPL_GID")).longValue()).toList();
        if (tmplGids.isEmpty()) {
            throw new BizException("NOT_FOUND", "未找到待重建的 T1 模板，请先执行 T1 导入");
        }
        plan.versions = jdbcTemplate.queryForList(
                "SELECT TMPL_GID, TMPL_VERSION_GID FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID IN (" +
                        placeholders(tmplGids) + ")", tmplGids.toArray());
        List<Long> verGids = plan.versions.stream().map(r -> ((Number) r.get("TMPL_VERSION_GID")).longValue()).toList();
        plan.blocks = jdbcTemplate.queryForList(
                "SELECT * FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID IN (" + placeholders(verGids) + ")" +
                        " ORDER BY TMPL_VERSION_GID, SORT_NO", verGids.toArray());
        if (!verGids.isEmpty()) {
            List<Map<String, Object>> dimFields = jdbcTemplate.queryForList(
                    "SELECT * FROM OOS_PC_RPT_DIM_FIELD WHERE TMPL_VERSION_GID IN (" + placeholders(verGids) + ")",
                    verGids.toArray());
            List<Map<String, Object>> dtlFields = jdbcTemplate.queryForList(
                    "SELECT * FROM OOS_PC_RPT_DTL_FIELD WHERE TMPL_VERSION_GID IN (" + placeholders(verGids) + ")",
                    verGids.toArray());
            List<Map<String, Object>> boundFields = jdbcTemplate.queryForList(
                    "SELECT * FROM OOS_PC_RPT_BOUND_FIELD WHERE TMPL_VERSION_GID IN (" + placeholders(verGids) + ")",
                    verGids.toArray());
            plan.blockFields = new ArrayList<>();
            plan.blockFields.addAll(dimFields);
            plan.blockFields.addAll(dtlFields);
            plan.blockFields.addAll(boundFields);
        }

        plan.bindings = jdbcTemplate.queryForList(
                "SELECT b.BINDING_GID, b.TASK_GID, b.SOURCE_INDEX_GID, b.TMPL_VERSION_GID, b.REQUIRE_VALIDATION, " +
                        "b.ALLOW_PROXY_FILL, b.SOURCE_POLICY_JSON, idx.COST_MONITOR_ID, idx.PRJ_NAME, idx.LABEL_NAME, " +
                        "idx.IS_COM_ANN, idx.COMP_ID, t.TMPL_CODE " +
                        "FROM OOS_PC_RPT_TASK_BINDING b " +
                        "JOIN OOS_PC_RPT_TMPL_VERSION v ON v.TMPL_VERSION_GID = b.TMPL_VERSION_GID " +
                        "JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID " +
                        "LEFT JOIN OOS_PC_SOURCE_INDEX idx ON idx.SOURCE_INDEX_GID = b.SOURCE_INDEX_GID " +
                        "WHERE b.TMPL_VERSION_GID IN (" + placeholders(verGids) + ") ORDER BY idx.COST_MONITOR_ID",
                verGids.toArray());
        List<Long> bindingGids = plan.bindings.stream().map(r -> ((Number) r.get("BINDING_GID")).longValue()).toList();
        plan.sourceIndexGids = plan.bindings.stream()
                .map(r -> ((Number) r.get("SOURCE_INDEX_GID")).longValue()).distinct().toList();

        plan.scopes = bindingGids.isEmpty() ? List.of() : jdbcTemplate.queryForList(
                "SELECT BINDING_GID, SOURCE_COMP_ID, IS_ACTIVE, IS_REQUIRED FROM OOS_PC_RPT_MATERIAL_SCOPE " +
                        "WHERE BINDING_GID IN (" + placeholders(bindingGids) + ") ORDER BY SOURCE_COMP_ID",
                bindingGids.toArray());

        StringBuilder instSql = new StringBuilder(
                "SELECT REL_UNIT_GID, SOURCE_INDEX_GID, TMPL_VERSION_GID, CURRENT_ROUND_GID, IS_FROZEN, DATA_VERSION_GID " +
                        "FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE 1=1");
        List<Object> instArgs = new ArrayList<>();
        if (!plan.sourceIndexGids.isEmpty()) {
            instSql.append(" AND SOURCE_INDEX_GID IN (").append(placeholders(plan.sourceIndexGids)).append(")");
            instArgs.addAll(plan.sourceIndexGids);
        } else {
            instSql.append(" AND TMPL_VERSION_GID IN (").append(placeholders(verGids)).append(")");
            instArgs.addAll(verGids);
        }
        plan.instances = jdbcTemplate.queryForList(instSql.toString(), instArgs.toArray());
        plan.instanceGids = plan.instances.stream()
                .map(r -> ((Number) r.get("REL_UNIT_GID")).longValue()).distinct().toList();

        Set<Long> roundGids = plan.instances.stream()
                .filter(r -> r.get("CURRENT_ROUND_GID") != null)
                .map(r -> ((Number) r.get("CURRENT_ROUND_GID")).longValue()).collect(Collectors.toCollection(LinkedHashSet::new));
        plan.rounds = plan.instanceGids.isEmpty() ? List.of() : jdbcTemplate.queryForList(
                "SELECT ROUND_GID, REL_UNIT_GID, PROCESS_NODE, ROUND_STATE FROM OOS_PC_RPT_APPROVAL_ROUND " +
                        "WHERE REL_UNIT_GID IN (" + placeholders(plan.instanceGids) + ") ORDER BY REL_UNIT_GID, ROUND_NO",
                plan.instanceGids.toArray());
        Map<Long, String> roundNode = new HashMap<>();
        for (Map<String, Object> r : plan.rounds) {
            roundNode.put(((Number) r.get("ROUND_GID")).longValue(), String.valueOf(r.get("PROCESS_NODE")));
        }
        plan.currentRoundNotDraft = new ArrayList<>();
        for (Map<String, Object> i : plan.instances) {
            Object cur = i.get("CURRENT_ROUND_GID");
            if (cur == null) continue;
            String node = roundNode.get(((Number) cur).longValue());
            if (node != null && !"DRAFT".equalsIgnoreCase(node)) {
                plan.currentRoundNotDraft.add(((Number) i.get("REL_UNIT_GID")).longValue());
            }
        }
        plan.roundGids = roundGids;

        plan.dataRowCounts = new LinkedHashMap<>();
        for (String table : dataTables()) {
            int cnt = 0;
            if (!plan.instanceGids.isEmpty()) {
                Integer c = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM " + table + " WHERE REL_UNIT_GID IN (" + placeholders(plan.instanceGids) + ")",
                        Integer.class, plan.instanceGids.toArray());
                cnt = c == null ? 0 : c;
            }
            plan.dataRowCounts.put(table, cnt);
        }

        // 数据版本冻结守卫：任务下任一数据版本整版冻结即中止
        List<Long> taskGids = plan.bindings.stream()
                .map(r -> ((Number) r.get("TASK_GID")).longValue()).distinct().toList();
        plan.frozenVersions = taskGids.isEmpty() ? List.of() : jdbcTemplate.queryForList(
                "SELECT DISTINCT e.DATA_VERSION_GID FROM OOS_PC_RPT_VERSION_EXT e " +
                        "JOIN OOS_PC_AUDIT_DATA_VERSION d ON d.DATA_VERSION_GID = e.DATA_VERSION_GID " +
                        "WHERE d.TASK_GID IN (" + placeholders(taskGids) + ") AND e.IS_FROZEN = 1",
                taskGids.toArray());

        // 被其他模板规则/取数方案引用：同一重建集合内部的引用随整批删除，不算冲突
        Set<Long> rebuildGids = new HashSet<>(tmplGids);
        Map<Long, String> codeByGid = new HashMap<>();
        for (Map<String, Object> t : plan.templates) {
            codeByGid.put(((Number) t.get("TMPL_GID")).longValue(), String.valueOf(t.get("TMPL_CODE")));
        }
        plan.externalRefMessages = new ArrayList<>();
        plan.fetchProfileMessages = new ArrayList<>();
        List<Map<String, Object>> ruleRows = jdbcTemplate.queryForList(
                "SELECT r.EXPRESSION_JSON, r.RULE_KEY, v.TMPL_GID AS CONSUMER_GID, t.TMPL_NAME AS CONSUMER_NAME " +
                        "FROM OOS_PC_RPT_RULE r JOIN OOS_PC_RPT_TMPL_VERSION v ON v.TMPL_VERSION_GID = r.TMPL_VERSION_GID " +
                        "JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID WHERE r.EXPRESSION_JSON IS NOT NULL");
        Set<String> seenExternal = new HashSet<>();
        for (Map<String, Object> row : ruleRows) {
            long consumerGid = ((Number) row.get("CONSUMER_GID")).longValue();
            if (rebuildGids.contains(consumerGid)) continue;
            Map<String, Object> expr;
            try {
                expr = JsonUtils.parseMap(row.get("EXPRESSION_JSON"));
            } catch (RuntimeException ignored) {
                continue;
            }
            if (!(expr.get("sources") instanceof List<?> sources)) continue;
            for (Object sObj : sources) {
                if (!(sObj instanceof Map<?, ?> sm) || !"EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))
                        || sm.get("sourceTmplGid") == null) continue;
                long refGid = Long.parseLong(sm.get("sourceTmplGid").toString().trim());
                if (!rebuildGids.contains(refGid)) continue;
                String msg = codeByGid.getOrDefault(refGid, "模板#" + refGid) + " 被外部规则引用: "
                        + row.get("CONSUMER_NAME") + "（" + row.get("RULE_KEY") + "）";
                if (seenExternal.add(msg)) plan.externalRefMessages.add(msg);
            }
        }
        for (Long gid : tmplGids) {
            List<String> fp = templateService.fetchProfileReferrersForRebuild(gid);
            if (!fp.isEmpty()) {
                plan.fetchProfileMessages.add(codeByGid.getOrDefault(gid, "模板#" + gid)
                        + " 被取数方案引用: " + String.join("、", fp));
            }
        }

        // 资料快照（S29 不进重建，但仍进备份）
        plan.snapshots = new ArrayList<>();
        for (Map<String, Object> b : plan.bindings) {
            Map<String, Object> snap = new LinkedHashMap<>();
            Long bindingGid = ((Number) b.get("BINDING_GID")).longValue();
            Long sourceIndexGid = ((Number) b.get("SOURCE_INDEX_GID")).longValue();
            snap.put("bindingGid", bindingGid);
            snap.put("sourceIndexGid", sourceIndexGid);
            snap.put("taskGid", ((Number) b.get("TASK_GID")).longValue());
            snap.put("templateCode", b.get("TMPL_CODE"));
            snap.put("costMonitorId", b.get("COST_MONITOR_ID"));
            snap.put("materialName", b.get("PRJ_NAME"));
            snap.put("labelName", b.get("LABEL_NAME"));
            snap.put("bindingRev", b.get("BINDING_REV"));
            snap.put("bindingState", b.get("BINDING_STATE"));
            snap.put("requireValidation", b.get("REQUIRE_VALIDATION") != null && ((Number) b.get("REQUIRE_VALIDATION")).intValue() == 1);
            snap.put("allowProxyFill", b.get("ALLOW_PROXY_FILL") == null || ((Number) b.get("ALLOW_PROXY_FILL")).intValue() == 1);
            snap.put("isComAnn", b.get("IS_COM_ANN") != null && ((Number) b.get("IS_COM_ANN")).intValue() == 1);
            snap.put("sourceIndexCompId", b.get("COMP_ID"));
            snap.put("sourcePolicy", JsonUtils.parseMap(b.get("SOURCE_POLICY_JSON")));
            List<Map<String, Object>> scopeSnaps = new ArrayList<>();
            for (Map<String, Object> s : plan.scopes) {
                if (((Number) s.get("BINDING_GID")).longValue() != bindingGid) continue;
                Map<String, Object> sm = new LinkedHashMap<>();
                sm.put("compId", s.get("SOURCE_COMP_ID"));
                sm.put("active", s.get("IS_ACTIVE") != null && ((Number) s.get("IS_ACTIVE")).intValue() == 1);
                sm.put("required", s.get("IS_REQUIRED") != null && ((Number) s.get("IS_REQUIRED")).intValue() == 1);
                scopeSnaps.add(sm);
            }
            snap.put("scopeCompIds", scopeSnaps.stream().map(m -> String.valueOf(m.get("compId"))).toList());
            snap.put("scopes", scopeSnaps);
            snap.put("displayOrder", (snap.get("sourcePolicy") instanceof Map<?, ?> sp) ? sp.get("displayBlockOrder") : null);
            plan.snapshots.add(snap);
        }
        plan.discardedMaterialCodes = plan.snapshots.stream()
                .filter(s -> DISCARD_SUFFIXES.contains(suffixOf(String.valueOf(s.get("templateCode")))))
                .map(s -> String.valueOf(s.get("costMonitorId"))).toList();
        return plan;
    }

    private String templateLabel(Long gid) {
        List<String> codes = jdbcTemplate.queryForList(
                "SELECT TMPL_CODE FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?", String.class, gid);
        return codes.isEmpty() ? ("模板#" + gid) : codes.get(0);
    }

    // ------------------------------------------------------------------ 执行

    private void deleteMaterialsAndTemplates(RebuildPlan plan) {
        List<Long> instIds = plan.instanceGids;
        List<Long> bindingIds = plan.bindings.stream()
                .map(r -> ((Number) r.get("BINDING_GID")).longValue()).toList();
        List<Long> sourceIndexIds = plan.sourceIndexGids;
        List<Long> roundIds = plan.rounds.stream()
                .map(r -> ((Number) r.get("ROUND_GID")).longValue()).toList();

        if (!instIds.isEmpty()) {
            List<Long> execIds = jdbcTemplate.queryForList(
                    "SELECT EXEC_GID FROM OOS_PC_RPT_EXECUTION WHERE REL_UNIT_GID IN (" + placeholders(instIds) + ")",
                    Long.class, instIds.toArray());
            if (!execIds.isEmpty()) {
                jdbcTemplate.update("DELETE FROM OOS_PC_RPT_EXEC_STAGE WHERE EXEC_GID IN (" + placeholders(execIds) + ")",
                        execIds.toArray());
                jdbcTemplate.update("DELETE FROM OOS_PC_RPT_EXEC_SOURCE WHERE EXEC_GID IN (" + placeholders(execIds) + ")",
                        execIds.toArray());
            }
            jdbcTemplate.update("DELETE FROM OOS_PC_RPT_ASYNC_JOB WHERE REL_UNIT_GID IN (" + placeholders(instIds) + ")",
                    instIds.toArray());
            jdbcTemplate.update("DELETE FROM OOS_PC_RPT_EXECUTION WHERE REL_UNIT_GID IN (" + placeholders(instIds) + ")",
                    instIds.toArray());
            jdbcTemplate.update("DELETE FROM OOS_PC_RPT_APPROVAL_ACTION WHERE REL_UNIT_GID IN (" + placeholders(instIds) + ")",
                    instIds.toArray());
            jdbcTemplate.update("DELETE FROM OOS_PC_RPT_APPROVAL_ROUND WHERE REL_UNIT_GID IN (" + placeholders(instIds) + ")",
                    instIds.toArray());
            for (String table : dataTables()) {
                jdbcTemplate.update("DELETE FROM " + table + " WHERE REL_UNIT_GID IN (" + placeholders(instIds) + ")",
                        instIds.toArray());
            }
            jdbcTemplate.update("DELETE FROM OOS_PC_RPT_CHANGE_LOG WHERE REL_UNIT_GID IN (" + placeholders(instIds) + ")",
                    instIds.toArray());
            jdbcTemplate.update("DELETE FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID IN (" + placeholders(instIds) + ")",
                    instIds.toArray());
        }
        if (!roundIds.isEmpty()) {
            jdbcTemplate.update("DELETE FROM OOS_PC_RPT_APPROVAL_ACTION WHERE ROUND_GID IN (" + placeholders(roundIds) + ")",
                    roundIds.toArray());
        }
        if (!bindingIds.isEmpty()) {
            jdbcTemplate.update("DELETE FROM OOS_PC_RPT_MIGRATION WHERE BINDING_GID IN (" + placeholders(bindingIds) + ")",
                    bindingIds.toArray());
            jdbcTemplate.update("DELETE FROM OOS_PC_RPT_MATERIAL_SCOPE WHERE BINDING_GID IN (" + placeholders(bindingIds) + ")",
                    bindingIds.toArray());
            jdbcTemplate.update("DELETE FROM OOS_PC_RPT_TASK_BINDING WHERE BINDING_GID IN (" + placeholders(bindingIds) + ")",
                    bindingIds.toArray());
        }
        if (!sourceIndexIds.isEmpty()) {
            List<String> keys = sourceIndexIds.stream().map(String::valueOf).toList();
            jdbcTemplate.update("DELETE FROM OOS_PC_RPT_CHANGE_LOG WHERE OBJECT_KEY IN (" + placeholders(keys) + ")",
                    keys.toArray());
            jdbcTemplate.update("DELETE FROM OOS_PC_SOURCE_INDEX WHERE SOURCE_INDEX_GID IN (" + placeholders(sourceIndexIds) + ")",
                    sourceIndexIds.toArray());
        }
        // 模板定义按版本级联删除（复用 CR-008 的删除口径），S29 同样删除后不再登记
        for (Map<String, Object> t : plan.templates) {
            templateService.deleteTemplate(((Number) t.get("TMPL_GID")).longValue());
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> restoreBindings(RebuildPlan plan) {
        int restored = 0;
        for (Map<String, Object> snap : plan.snapshots) {
            String code = String.valueOf(snap.get("templateCode"));
            if (DISCARD_SUFFIXES.contains(suffixOf(code))) continue;
            List<Map<String, Object>> vers = jdbcTemplate.queryForList(
                    "SELECT v.TMPL_VERSION_GID FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t " +
                            "ON t.TMPL_GID = v.TMPL_GID WHERE t.TMPL_CODE = ? AND v.VERSION_STATE = 'PUBLISHED' " +
                            "ORDER BY v.VERSION_NO DESC", code);
            if (vers.isEmpty()) {
                throw new BizException("REBUILD_FAILED", "重建后未找到模板 " + code + " 的已发布版本");
            }
            Long verGid = ((Number) vers.get(0).get("TMPL_VERSION_GID")).longValue();
            Long taskGid = ((Number) snap.get("taskGid")).longValue();
            String materialName = snap.get("materialName") == null ? String.valueOf(snap.get("costMonitorId"))
                    : String.valueOf(snap.get("materialName"));
            List<String> compIds = (List<String>) snap.get("scopeCompIds");
            Map<String, Object> reg = taskBindingService.registerNewMaterial(taskGid,
                    String.valueOf(snap.get("costMonitorId")), materialName,
                    snap.get("labelName") == null ? null : String.valueOf(snap.get("labelName")),
                    verGid, compIds, Boolean.TRUE.equals(snap.get("requireValidation")),
                    Boolean.TRUE.equals(snap.get("allowProxyFill")));
            Long newSourceIndexGid = ((Number) reg.get("sourceIndexGid")).longValue();
            Long newBindingGid = ((Number) reg.get("bindingGid")).longValue();

            jdbcTemplate.update(
                    "UPDATE OOS_PC_SOURCE_INDEX SET IS_COM_ANN = ?, COMP_ID = COALESCE(?, COMP_ID), " +
                            "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE SOURCE_INDEX_GID = ?",
                    Boolean.TRUE.equals(snap.get("isComAnn")) ? 1 : 0,
                    snap.get("sourceIndexCompId") == null ? null : String.valueOf(snap.get("sourceIndexCompId")),
                    Timestamp.from(Instant.now()), UserContext.require().getUsername(), newSourceIndexGid);
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_TASK_BINDING SET SOURCE_POLICY_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                            "WHERE BINDING_GID = ?",
                    JsonUtils.toJson(snap.get("sourcePolicy") == null ? Map.of() : snap.get("sourcePolicy")),
                    Timestamp.from(Instant.now()), UserContext.require().getUsername(), newBindingGid);
            for (Map<String, Object> s : (List<Map<String, Object>>) snap.get("scopes")) {
                jdbcTemplate.update(
                        "UPDATE OOS_PC_RPT_MATERIAL_SCOPE SET IS_ACTIVE = ?, IS_REQUIRED = ?, LAST_UP_TIME = ?, " +
                                "LS_MODIFIER = ? WHERE BINDING_GID = ? AND SOURCE_COMP_ID = ?",
                        Boolean.TRUE.equals(s.get("active")) ? 1 : 0,
                        Boolean.TRUE.equals(s.get("required")) ? 1 : 0,
                        Timestamp.from(Instant.now()), UserContext.require().getUsername(), newBindingGid,
                        String.valueOf(s.get("compId")));
            }
            restored++;
        }
        return Map.of("restoredMaterials", restored);
    }

    private Path writeBackup(RebuildPlan plan) {
        try {
            Path dir = Path.of(backupDir).toAbsolutePath();
            Files.createDirectories(dir);
            Map<String, Object> backup = new LinkedHashMap<>();
            backup.put("generatedAt", Instant.now().toString());
            backup.put("templateCodes", plan.allCodes());
            backup.put("templates", plan.templates);
            backup.put("versions", plan.versions);
            backup.put("blocks", plan.blocks);
            backup.put("blockFields", plan.blockFields);
            backup.put("bindings", plan.snapshots);
            backup.put("instances", plan.instances);
            backup.put("rounds", plan.rounds);
            backup.put("dataRowCounts", plan.dataRowCounts);
            Path file = dir.resolve("template-rebuild-" + System.currentTimeMillis() + ".json");
            Files.writeString(file, JsonUtils.toJson(backup), StandardCharsets.UTF_8);
            return file;
        } catch (Exception e) {
            throw new BizException("REBUILD_FAILED", "重建前备份文件写入失败，已中止: " + e.getMessage());
        }
    }

    private static String suffixOf(String code) {
        if (code == null) return "";
        int idx = code.lastIndexOf('_');
        return idx >= 0 ? code.substring(idx + 1) : code;
    }

    private static String placeholders(Collection<?> args) {
        return args.stream().map(x -> "?").collect(Collectors.joining(","));
    }

    /** 分析结果：计数、守卫、快照与删除目标。 */
    private class RebuildPlan {
        List<Map<String, Object>> templates = List.of();
        List<Map<String, Object>> versions = List.of();
        List<Map<String, Object>> blocks = List.of();
        List<Map<String, Object>> blockFields = List.of();
        List<Map<String, Object>> bindings = List.of();
        List<Map<String, Object>> scopes = List.of();
        List<Map<String, Object>> instances = List.of();
        List<Map<String, Object>> rounds = List.of();
        List<Map<String, Object>> snapshots = new ArrayList<>();
        List<Long> sourceIndexGids = List.of();
        List<Long> instanceGids = List.of();
        Set<Long> roundGids = Set.of();
        Map<String, Integer> dataRowCounts = new LinkedHashMap<>();
        List<Map<String, Object>> frozenVersions = List.of();
        List<Long> currentRoundNotDraft = List.of();
        List<String> externalRefMessages = new ArrayList<>();
        List<String> fetchProfileMessages = new ArrayList<>();
        List<String> discardedMaterialCodes = new ArrayList<>();
        List<Map<String, Object>> guards = new ArrayList<>();

        List<String> allCodes() {
            List<String> codes = new ArrayList<>();
            for (String s : REBUILD_SUFFIXES) codes.add(TMPL_CODE_PREFIX + s);
            for (String s : DISCARD_SUFFIXES) codes.add(TMPL_CODE_PREFIX + s);
            return codes;
        }

        int dataRows() {
            return dataRowCounts.values().stream().mapToInt(Integer::intValue).sum();
        }

        List<Map<String, Object>> failedGuards() {
            buildGuards();
            return guards.stream().filter(g -> !Boolean.TRUE.equals(g.get("passed"))).toList();
        }

        void buildGuards() {
            guards.clear();
            addGuard("currentRoundDraft", currentRoundNotDraft.isEmpty(),
                    currentRoundNotDraft.isEmpty() ? "所有实例当前轮次均为草稿"
                            : "以下实例当前轮次不是草稿: " + currentRoundNotDraft);
            addGuard("noDataRows", dataRows() == 0,
                    dataRows() == 0 ? "维度表/JSON 明细表/实体表在该模板下均为 0 行"
                            : "以下数据表仍有数据行: " + dataRowCounts);
            addGuard("noExternalTemplateRefs", externalRefMessages.isEmpty(),
                    externalRefMessages.isEmpty() ? "无其他模板规则引用" : String.join("；", externalRefMessages));
            addGuard("noFetchProfileRefs", fetchProfileMessages.isEmpty(),
                    fetchProfileMessages.isEmpty() ? "无取数方案引用" : String.join("；", fetchProfileMessages));
            addGuard("dataVersionNotFrozen", frozenVersions.isEmpty(),
                    frozenVersions.isEmpty() ? "数据版本未冻结" : "存在已冻结数据版本: " + frozenVersions);
        }

        private void addGuard(String key, boolean passed, String message) {
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("key", key);
            g.put("passed", passed);
            g.put("message", message);
            guards.add(g);
        }

        Map<String, Object> deleteCounts() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("templates", templates.size());
            m.put("materials", sourceIndexGids.size());
            m.put("bindings", bindings.size());
            m.put("scopes", scopes.size());
            m.put("instances", instances.size());
            m.put("rounds", rounds.size());
            m.put("dataRows", dataRowCounts);
            return m;
        }

        Map<String, Object> toReport(boolean dryRun) {
            buildGuards();
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("dryRun", dryRun);
            report.put("templateCodes", allCodes());
            report.put("templates", templates);
            report.put("deleteCounts", deleteCounts());
            report.put("guards", guards);
            report.put("guardsPassed", guards.stream().allMatch(g -> Boolean.TRUE.equals(g.get("passed"))));
            List<Map<String, Object>> rebuildSnapshots = snapshots.stream()
                    .filter(s -> !DISCARD_SUFFIXES.contains(suffixOf(String.valueOf(s.get("templateCode")))))
                    .toList();
            report.put("rebuildSnapshots", rebuildSnapshots);
            report.put("discardSnapshots", snapshots.stream()
                    .filter(s -> DISCARD_SUFFIXES.contains(suffixOf(String.valueOf(s.get("templateCode")))))
                    .toList());
            return report;
        }
    }
}
