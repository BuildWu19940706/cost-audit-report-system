package com.pipeline.report.module.task;

import com.fasterxml.jackson.core.type.TypeReference;
import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.adapter.port.OrgNode;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.common.*;
import com.pipeline.report.module.job.AuditLogService;
import com.pipeline.report.module.template.TemplateService;
import com.pipeline.report.shared.value.GidCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class TaskBindingService {

    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final MenuAuthAdapter authAdapter;
    private final TemplateService templateService;
    private final AuditLogService auditLogService;
    private final PeriodResolver periodResolver;
    @Autowired
    private OrgPort orgPort;

    /**
     * 确保默认监审任务(1001)下自动登记一条内置的「受托运维收入查询」资料（表号 Q-01），开箱即可穿透体验。
     */
    @SuppressWarnings("unchecked")
    public void ensureDefaultQueryMaterial(Long taskGid) {
        if (taskGid == null || taskGid != 1001L) return;
        try {
            Integer exists = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_SOURCE_INDEX WHERE TASK_GID = ? AND COST_MONITOR_ID = 'Q-01'",
                    Integer.class, taskGid);
            if (exists != null && exists > 0) return;

            Integer taskExists = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_AUDIT_TASKS WHERE TASK_GID = ? AND IS_DELETE = 0",
                    Integer.class, taskGid);
            if (taskExists == null || taskExists == 0) return;

            Long queryVerGid = templateService.ensureDefaultQueryTemplate();
            if (queryVerGid == null) return;

            long sourceIndexGid = idGenerator.nextId();
            long bindingGid = idGenerator.nextId();
            Timestamp now = Timestamp.from(Instant.now());
            String user = "system";

            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_SOURCE_INDEX (SOURCE_INDEX_GID, TASK_GID, COST_MONITOR_ID, PRJ_NAME, LABEL_NAME, " +
                    "IS_NOT_CLCT, COMP_ID, CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME) " +
                    "VALUES (?, ?, 'Q-01', '受托运维收入查询', '201 查询报表', 0, 'ORG_HQ', ?, ?, ?, ?)",
                    sourceIndexGid, taskGid, now, user, user, now
            );
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_TASK_BINDING (BINDING_GID, TASK_GID, SOURCE_INDEX_GID, TMPL_VERSION_GID, " +
                    "BINDING_REV, BINDING_STATE, REQUIRE_VALIDATION, SOURCE_POLICY_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, 1, 'READY', 0, '{}', ?, ?, ?, ?)",
                    bindingGid, taskGid, sourceIndexGid, queryVerGid, now, user, now, user
            );
            List<String> compIds = jdbcTemplate.queryForList(
                    "SELECT SOURCE_COMP_ID FROM OOS_PC_AUDIT_TASK_SCOPE WHERE TASK_GID = ? AND IS_DELETE = 0",
                    String.class, taskGid);
            updateMaterialScopesInternal(taskGid, bindingGid, sourceIndexGid, queryVerGid, 1, compIds, user, now);
        } catch (Exception ignored) {
            // 并发初始化忽略
        }
    }

    public List<Map<String, Object>> listTaskBindings(Long taskGid) {
        authAdapter.requireMenu("TASK_SETTING");
        ensureDefaultQueryMaterial(taskGid);
        List<Map<String, Object>> bindings = jdbcTemplate.query(
                "SELECT idx.SOURCE_INDEX_GID, idx.COST_MONITOR_ID, idx.PRJ_NAME, idx.LABEL_NAME, idx.CLOSE_DATE, idx.IS_NOT_CLCT, idx.IS_COM_ANN, " +
                "b.BINDING_GID, b.TMPL_VERSION_GID, b.BINDING_REV, b.BINDING_STATE, b.REQUIRE_VALIDATION, b.ALLOW_PROXY_FILL, b.SOURCE_POLICY_JSON, " +
                "v.TMPL_GID, v.VERSION_NO, t.TMPL_CODE, t.TMPL_NAME, t.LATEST_VERSION_GID, " +
                "(SELECT lv.VERSION_NO FROM OOS_PC_RPT_TMPL_VERSION lv WHERE lv.TMPL_VERSION_GID = t.LATEST_VERSION_GID) AS LATEST_VER_NO " +
                "FROM OOS_PC_SOURCE_INDEX idx " +
                "LEFT JOIN OOS_PC_RPT_TASK_BINDING b ON idx.TASK_GID = b.TASK_GID AND idx.SOURCE_INDEX_GID = b.SOURCE_INDEX_GID " +
                "LEFT JOIN OOS_PC_RPT_TMPL_VERSION v ON b.TMPL_VERSION_GID = v.TMPL_VERSION_GID " +
                "LEFT JOIN OOS_PC_RPT_TEMPLATE t ON v.TMPL_GID = t.TMPL_GID " +
                "WHERE idx.TASK_GID = ? ORDER BY idx.SOURCE_INDEX_GID",
                (rs, i) -> {
                    Long bindingGid = rs.getObject("BINDING_GID") != null ? rs.getLong("BINDING_GID") : null;
                    Long curVerGid = rs.getObject("TMPL_VERSION_GID") != null ? rs.getLong("TMPL_VERSION_GID") : null;
                    Long latestVerGid = rs.getObject("LATEST_VERSION_GID") != null ? rs.getLong("LATEST_VERSION_GID") : null;
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("sourceIndexGid", rs.getLong("SOURCE_INDEX_GID"));
                    m.put("costMonitorId", rs.getString("COST_MONITOR_ID"));
                    m.put("materialName", rs.getString("PRJ_NAME"));
                    m.put("labelName", rs.getString("LABEL_NAME"));
                    m.put("bindingGid", bindingGid);
                    m.put("tmplGid", rs.getObject("TMPL_GID") != null ? rs.getLong("TMPL_GID") : null);
                    m.put("tmplCode", rs.getString("TMPL_CODE"));
                    m.put("tmplName", rs.getString("TMPL_NAME"));
                    m.put("tmplVersionGid", curVerGid);
                    m.put("versionNo", rs.getObject("VERSION_NO") != null ? rs.getInt("VERSION_NO") : null);
                    m.put("latestVersionGid", latestVerGid);
                    m.put("latestVersionNo", rs.getObject("LATEST_VER_NO") != null ? rs.getInt("LATEST_VER_NO") : null);
                    m.put("hasNewerVersion", curVerGid != null && latestVerGid != null && !curVerGid.equals(latestVerGid));
                    m.put("bindingRev", rs.getObject("BINDING_REV") != null ? rs.getInt("BINDING_REV") : null);
                    m.put("bindingState", rs.getString("BINDING_STATE"));
                    m.put("requireValidation", rs.getInt("REQUIRE_VALIDATION") == 1);
                    m.put("allowProxyFill", rs.getObject("ALLOW_PROXY_FILL") == null || rs.getInt("ALLOW_PROXY_FILL") == 1);
                    m.put("sourcePolicy", JsonUtils.parseMap(rs.getString("SOURCE_POLICY_JSON")));
                    m.put("isComAnn", rs.getObject("IS_COM_ANN") != null && rs.getInt("IS_COM_ANN") == 1);
                    return m;
                },
                taskGid
        );
        Map<Long, List<String>> names = new HashMap<>();
        Set<Long> fillVersions = new HashSet<>();
        BatchQuery.forEach(jdbcTemplate, """
                SELECT TMPL_VERSION_GID, BLOCK_NAME, TABLE_TYPE FROM OOS_PC_RPT_TMPL_BLOCK
                WHERE TMPL_VERSION_GID IN (:ids) ORDER BY TMPL_VERSION_GID, SORT_NO
                """, bindings.stream().map(m -> m.get("tmplVersionGid")).toList(), Map.of(), rs -> {
            long version = rs.getLong("TMPL_VERSION_GID");
            names.computeIfAbsent(version, k -> new ArrayList<>()).add(rs.getString("BLOCK_NAME"));
            if (!"QUERY".equals(rs.getString("TABLE_TYPE"))) fillVersions.add(version);
        });
        Map<Long, List<String>> scopes = new HashMap<>();
        BatchQuery.forEach(jdbcTemplate, """
                SELECT BINDING_GID, SOURCE_COMP_ID FROM OOS_PC_RPT_MATERIAL_SCOPE
                WHERE BINDING_GID IN (:ids) AND IS_ACTIVE = 1 ORDER BY BINDING_GID, SOURCE_COMP_ID
                """, bindings.stream().map(m -> m.get("bindingGid")).toList(), Map.of(),
                rs -> scopes.computeIfAbsent(rs.getLong("BINDING_GID"), k -> new ArrayList<>()).add(rs.getString("SOURCE_COMP_ID")));
        for (Map<String, Object> binding : bindings) {
            Long version = (Long) binding.get("tmplVersionGid");
            List<String> blockNames = names.getOrDefault(version, List.of());
            boolean queryOnly = !blockNames.isEmpty() && !fillVersions.contains(version);
            binding.put("queryOnly", queryOnly);
            binding.put("requireValidation", !queryOnly && Boolean.TRUE.equals(binding.get("requireValidation")));
            binding.put("scopeCompIds", scopes.getOrDefault(binding.get("bindingGid"), List.of()));
            binding.put("blockNames", blockNames);
            binding.put("blockCount", blockNames.size());
            if (binding.get("bindingGid") != null) {
                binding.put("hasBusinessData", hasBusinessData(taskGid, (Long) binding.get("sourceIndexGid")));
            } else {
                binding.put("hasBusinessData", false);
            }
        }
        return bindings;
    }

    /** 该资料在当前任务下任一单位任一期间是否存在业务数据（分份开关切换阻断依据）。 */
    private boolean hasBusinessData(Long taskGid, Long sourceIndexGid) {
        for (String table : businessDataTables()) {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM " + table + " t JOIN OOS_PC_SOURCE_IND_REL_UNIT u ON u.REL_UNIT_GID = t.REL_UNIT_GID " +
                            "WHERE u.TASK_GID = ? AND u.SOURCE_INDEX_GID = ?",
                    Integer.class, taskGid, sourceIndexGid);
            if (count != null && count > 0) return true;
        }
        return false;
    }

    /** CR-016：业务数据表清单 = 维度/明细固定表 + 实体目录声明的物理表（与填报、复制共用同一来源）。 */
    private List<String> businessDataTables() {
        List<String> tables = new ArrayList<>(List.of("OOS_PC_RPT_DIM_DATA", "OOS_PC_RPT_DTL_DATA"));
        for (Map<String, Object> catalog : templateService.listEntityDataCatalogs()) {
            tables.add(String.valueOf(catalog.get("table")));
        }
        return tables;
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
        verifyNoMixedQueryBlocks(tmplVersionGid);
        boolean queryOnly = templateService.isQueryOnlyVersion(tmplVersionGid);
        long sourceIndexGid = idGenerator.nextId();
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        String defaultLabel = queryOnly ? "201 查询报表" : "101 调查表";
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_SOURCE_INDEX (SOURCE_INDEX_GID, TASK_GID, COST_MONITOR_ID, PRJ_NAME, LABEL_NAME, " +
                "IS_NOT_CLCT, COMP_ID, CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME) " +
                "VALUES (?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?)",
                sourceIndexGid, taskGid, costMonitorId.trim(), materialName.trim(),
                (labelName != null && !labelName.isBlank()) ? labelName.trim() : defaultLabel,
                UserContext.require().getCompId(), now, user, user, now
        );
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
    @Transactional
    public Map<String, Object> createInitialBinding(Long taskGid, Long sourceIndexGid, Long tmplVersionGid,
                                                    List<String> scopeCompIds, Boolean requireValidation) {
        return createInitialBinding(taskGid, sourceIndexGid, tmplVersionGid, scopeCompIds, requireValidation, null);
    }

    @Transactional
    public Map<String, Object> createInitialBinding(Long taskGid, Long sourceIndexGid, Long tmplVersionGid,
                                                    List<String> scopeCompIds, Boolean requireValidation, Boolean allowProxyFill) {
        authAdapter.requireMenu("TASK_SETTING");
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        verifyLatestPublishedVersionForTask(taskGid, tmplVersionGid);
        verifyNoMixedQueryBlocks(tmplVersionGid);
        boolean queryOnly = templateService.isQueryOnlyVersion(tmplVersionGid);

        Integer existing = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING WHERE TASK_GID = ? AND SOURCE_INDEX_GID = ?",
                Integer.class, taskGid, sourceIndexGid);
        if (existing != null && existing > 0) {
            throw new BizException("DUPLICATE_KEY", "该资料已绑定模板，如需切换版本请使用换版预检与确认流程");
        }

        long bindingGid = idGenerator.nextId();
        int reqVal = (!queryOnly && Boolean.TRUE.equals(requireValidation)) ? 1 : 0;
        int proxyFill = (allowProxyFill == null || Boolean.TRUE.equals(allowProxyFill)) ? 1 : 0;
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_TASK_BINDING (BINDING_GID, TASK_GID, SOURCE_INDEX_GID, TMPL_VERSION_GID, " +
                "BINDING_REV, BINDING_STATE, REQUIRE_VALIDATION, ALLOW_PROXY_FILL, SOURCE_POLICY_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, ?, 1, 'READY', ?, ?, '{}', ?, ?, ?, ?)",
                bindingGid, taskGid, sourceIndexGid, tmplVersionGid,
                reqVal, proxyFill, now, user, now, user
        );

        List<String> compIds = (scopeCompIds != null && !scopeCompIds.isEmpty())
                ? scopeCompIds
                : jdbcTemplate.queryForList(
                        "SELECT SOURCE_COMP_ID FROM OOS_PC_AUDIT_TASK_SCOPE WHERE TASK_GID = ? AND IS_DELETE = 0",
                        String.class, taskGid);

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
        Map<String, Object> b = jdbcTemplate.queryForMap(
                "SELECT TASK_GID, SOURCE_INDEX_GID, TMPL_VERSION_GID, BINDING_REV, BINDING_STATE FROM OOS_PC_RPT_TASK_BINDING " +
                "WHERE BINDING_GID = ? FOR UPDATE",
                bindingGid);
        if (!"READY".equals(String.valueOf(b.get("BINDING_STATE")))) {
            throw new BizException("BINDING_CHANGED", "该资料正在执行模板换版迁移，请稍后再调整报送设置", null, true);
        }
        Long taskGid = ((Number) b.get("TASK_GID")).longValue();
        Long sourceIndexGid = ((Number) b.get("SOURCE_INDEX_GID")).longValue();
        Long tmplVersionGid = ((Number) b.get("TMPL_VERSION_GID")).longValue();
        int bindingRev = ((Number) b.get("BINDING_REV")).intValue();
        boolean queryOnly = templateService.isQueryOnlyVersion(tmplVersionGid);

        if (requireValidation != null && !queryOnly) {
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_TASK_BINDING SET REQUIRE_VALIDATION = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE BINDING_GID = ?",
                    requireValidation ? 1 : 0, now, user, bindingGid
            );
        }
        if (allowProxyFill != null && !queryOnly) {
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_TASK_BINDING SET ALLOW_PROXY_FILL = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE BINDING_GID = ?",
                    allowProxyFill ? 1 : 0, now, user, bindingGid
            );
        }
        if (isComAnn != null) {
            applyIsComAnnSwitch(taskGid, sourceIndexGid, isComAnn, user, now);
        }
        if (scopeCompIds != null) {
            updateMaterialScopesInternal(taskGid, bindingGid, sourceIndexGid, tmplVersionGid, bindingRev, scopeCompIds, user, now);
        }
        return Map.of("bindingGid", bindingGid, "updated", true, "queryOnly", queryOnly,
                "isComAnn", currentIsComAnn(sourceIndexGid));
    }

    /** 资料级“是否按周期分份”非对称切换（CR-010 K10）。 */
    private void applyIsComAnnSwitch(Long taskGid, Long sourceIndexGid, boolean newValue, String user, Timestamp now) {
        boolean current = currentIsComAnn(sourceIndexGid);
        if (current == newValue) return;
        PeriodResolver.MaterialPeriod mp = periodResolver.resolveByTaskAndIndex(taskGid, sourceIndexGid);
        if (!newValue) {
            // 分份→整期：存在非末年业务数据则阻断，避免数据失去归属期间
            String lastPeriod = periodResolver.defaultPeriod(mp);
            for (String table : businessDataTables()) {
                Integer count = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM " + table + " t JOIN OOS_PC_SOURCE_IND_REL_UNIT u ON u.REL_UNIT_GID = t.REL_UNIT_GID " +
                                "WHERE u.TASK_GID = ? AND u.SOURCE_INDEX_GID = ? AND COALESCE(t.PERIOD_KEY, ?) <> ?",
                        Integer.class, taskGid, sourceIndexGid, lastPeriod, lastPeriod);
                if (count != null && count > 0) {
                    throw new BizException("PERIOD_SPLIT_BLOCKED",
                            "该资料在非末年期间已存在业务数据，不能切回整期；请先清空非末年数据或保持按周期分份");
                }
            }
        }
        jdbcTemplate.update(
                "UPDATE OOS_PC_SOURCE_INDEX SET IS_COM_ANN = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE SOURCE_INDEX_GID = ?",
                newValue ? 1 : 0, now, user, sourceIndexGid);
        // K27：不递增 BINDING_REV，仅记审计
        auditLogService.record(taskGid, null, null, "IS_COM_ANN", String.valueOf(sourceIndexGid), null, null,
                Map.of("isComAnn", current), Map.of("isComAnn", newValue),
                newValue ? "整期切换为按周期分份（末年数据原地保留为末年份）" : "按周期分份切换为整期");
    }

    private boolean currentIsComAnn(Long sourceIndexGid) {
        List<Integer> flags = jdbcTemplate.queryForList(
                "SELECT IS_COM_ANN FROM OOS_PC_SOURCE_INDEX WHERE SOURCE_INDEX_GID = ?", Integer.class, sourceIndexGid);
        return !flags.isEmpty() && flags.get(0) != null && flags.get(0) == 1;
    }

    /**
     * 同绑定版本内纯展示调整（如页签顺序）沿用原审批，不递增受审 DATA_REV（AT67）。
     */
    @Transactional
    public Map<String, Object> updateDisplayOrder(Long bindingGid, List<String> blockOrder) {
        authAdapter.requireMenu("TASK_SETTING");
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        Map<String, Object> b = jdbcTemplate.queryForMap(
                "SELECT TASK_GID, SOURCE_POLICY_JSON FROM OOS_PC_RPT_TASK_BINDING WHERE BINDING_GID = ?", bindingGid);
        Map<String, Object> policy = JsonUtils.parseMap(b.get("SOURCE_POLICY_JSON"));
        List<String> oldOrder = (List<String>) policy.get("displayBlockOrder");
        policy.put("displayBlockOrder", blockOrder);

        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TASK_BINDING SET SOURCE_POLICY_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE BINDING_GID = ?",
                JsonUtils.toJson(policy), now, user, bindingGid
        );
        auditLogService.record(((Number) b.get("TASK_GID")).longValue(), null, null, "DISPLAY_ORDER",
                String.valueOf(bindingGid), null, null, Map.of("order", oldOrder == null ? List.of() : oldOrder),
                Map.of("order", blockOrder), "纯展示页签排序调整（沿用原审批）");
        return Map.of("bindingGid", bindingGid, "displayBlockOrder", blockOrder, "approvalPreserved", true);
    }

    /**
     * 换版影响预检（S05～S07 / AT17 / AT61 / CR-009：冻结实例与取数规则缺失均默认阻断换版）。
     */
    // @feature fetch @rule AT83
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> previewRebind(Long bindingGid, Long targetVersionGid) {
        authAdapter.requireMenu("TASK_SETTING");
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        Map<String, Object> binding = jdbcTemplate.queryForMap(
                "SELECT BINDING_GID, TASK_GID, SOURCE_INDEX_GID, TMPL_VERSION_GID, BINDING_REV, BINDING_STATE " +
                "FROM OOS_PC_RPT_TASK_BINDING WHERE BINDING_GID = ?", bindingGid);
        Long taskGid = ((Number) binding.get("TASK_GID")).longValue();
        Long sourceIndexGid = ((Number) binding.get("SOURCE_INDEX_GID")).longValue();
        Long fromVersionGid = ((Number) binding.get("TMPL_VERSION_GID")).longValue();
        int bindingRev = ((Number) binding.get("BINDING_REV")).intValue();

        verifyLatestPublishedVersionForTask(taskGid, targetVersionGid);
        verifyNoMixedQueryBlocks(targetVersionGid);
        if (fromVersionGid.equals(targetVersionGid)) {
            throw new BizException("VALIDATION_ERROR", "目标版本与当前绑定版本一致，无需换版");
        }
        boolean fromQueryOnly = templateService.isQueryOnlyVersion(fromVersionGid);
        boolean toQueryOnly = templateService.isQueryOnlyVersion(targetVersionGid);
        if (fromQueryOnly != toQueryOnly) {
            throw new BizException("VALIDATION_ERROR", "查询类资料与填报类资料严格隔离，禁止跨类换版");
        }

        // 比较新旧版本结构差异（基于稳定 BLOCK_KEY / FIELD_KEY / ITEM_KEY）
        Map<String, Object> fromDef = templateService.getVersionDetail(fromVersionGid);
        Map<String, Object> toDef = templateService.getVersionDetail(targetVersionGid);
        Map<String, Object> diff = computeSchemaDiff(fromDef, toDef);

        // 枚举该任务该资料下所有数据版本 × 所有单位实例，检查冻结状态（查询类资料无填报数据与审批，跳过冻结阻断）
        List<Map<String, Object>> instances = jdbcTemplate.queryForList(
                "SELECT u.REL_UNIT_GID, u.DATA_VERSION_GID, u.SOURCE_COMP_ID, u.DATA_REV, u.IS_FROZEN AS INST_FROZEN, " +
                "COALESCE(u.FREEZE_OVERRIDE, 0) AS FREEZE_OVERRIDE, COALESCE(ve.IS_FROZEN, 0) AS VER_FROZEN, " +
                "dv.SETTLE_VERSION_NAME, r.PROCESS_NODE " +
                "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                "LEFT JOIN OOS_PC_RPT_VERSION_EXT ve ON u.DATA_VERSION_GID = ve.DATA_VERSION_GID " +
                "LEFT JOIN OOS_PC_AUDIT_DATA_VERSION dv ON u.DATA_VERSION_GID = dv.DATA_VERSION_GID " +
                "LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON u.CURRENT_ROUND_GID = r.ROUND_GID " +
                "WHERE u.TASK_GID = ? AND u.SOURCE_INDEX_GID = ? AND u.DATA_VERSION_GID IS NOT NULL",
                taskGid, sourceIndexGid);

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
        List<String> ruleRefBlockers = jdbcTemplate.query(
                "SELECT p.PROFILE_NAME, i.BLOCK_KEY, i.PLAN_KEY " +
                "FROM OOS_PC_RPT_VERSION_EXT ve " +
                "JOIN OOS_PC_AUDIT_DATA_VERSION dv ON dv.DATA_VERSION_GID = ve.DATA_VERSION_GID " +
                "JOIN OOS_PC_RPT_FETCH_PROFILE p ON ve.FETCH_PROFILE_GID = p.PROFILE_GID AND p.IS_ENABLED = 1 " +
                "JOIN OOS_PC_RPT_FETCH_PROFILE_ITEM i ON i.PROFILE_GID = p.PROFILE_GID AND i.TMPL_GID = ? " +
                "WHERE dv.TASK_GID = ? AND (" +
                "  NOT EXISTS (SELECT 1 FROM OOS_PC_RPT_TMPL_BLOCK b " +
                "    WHERE b.TMPL_VERSION_GID = ? AND b.BLOCK_KEY = i.BLOCK_KEY)" +
                "  OR NOT EXISTS (SELECT 1 FROM OOS_PC_RPT_FETCH_PLAN fp " +
                "    WHERE fp.TMPL_VERSION_GID = ? AND fp.BLOCK_KEY = i.BLOCK_KEY AND fp.PLAN_KEY = i.PLAN_KEY))",
                (rs, i) -> {
                    String profileName = rs.getString("PROFILE_NAME");
                    String planKey = rs.getString("PLAN_KEY");
                    return (profileName != null && !profileName.isBlank() ? profileName.trim() : "取数方案")
                            + "（块 " + rs.getString("BLOCK_KEY") + " · 规则 "
                            + (planKey != null && !planKey.isBlank() ? planKey : "未绑定") + "）";
                }, targetTmplGid, taskGid, targetVersionGid, targetVersionGid);

        // P0-04：清零 SYS_MOCK_ORG 直连，机构名称/排序经 OrgPort#findByCompIds 显式按 sortNo + compId 排序
        Comparator<OrgNode> orgOrder = Comparator.comparingInt(OrgNode::getSortNo)
                .thenComparing(n -> Objects.toString(n.getCompId(), ""));
        List<String> scopeOrgNames = affectedComps.isEmpty() ? List.of()
                : orgPort.findByCompIds(affectedComps).values().stream()
                        .sorted(orgOrder).map(OrgNode::getCompName).toList();
        List<String> applicableCompIds = jdbcTemplate.queryForList(
                "SELECT SOURCE_COMP_ID FROM OOS_PC_RPT_MATERIAL_SCOPE WHERE BINDING_GID = ? AND IS_ACTIVE = 1 ORDER BY SOURCE_COMP_ID",
                String.class, bindingGid);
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

        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_MIGRATION (MIGRATION_GID, BINDING_GID, FROM_VERSION_GID, TO_VERSION_GID, " +
                "EXPECTED_BINDING_REV, JOB_STATE, SCOPE_SNAPSHOT_JSON, DECISIONS_JSON, RESULT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, '{}', ?, ?, ?, ?)",
                migrationGid, bindingGid, fromVersionGid, targetVersionGid, bindingRev,
                canAdopt ? "PREVIEWED" : (frozenBlockers.isEmpty() ? "BLOCKED_INCOMPATIBLE" : "BLOCKED_FROZEN"),
                JsonUtils.toJson(scopeSnapshot), JsonUtils.toJson(diff), now, user, now, user
        );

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
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> adoptMigration(Long bindingGid, Long migrationGid, String requestId) {
        authAdapter.requireMenu("TASK_SETTING");
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        Map<String, Object> mig = jdbcTemplate.queryForMap(
                "SELECT * FROM OOS_PC_RPT_MIGRATION WHERE MIGRATION_GID = ? AND BINDING_GID = ?",
                migrationGid, bindingGid);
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

        Map<String, Object> binding = jdbcTemplate.queryForMap(
                "SELECT TASK_GID, SOURCE_INDEX_GID, TMPL_VERSION_GID, BINDING_REV, BINDING_STATE " +
                "FROM OOS_PC_RPT_TASK_BINDING WHERE BINDING_GID = ? FOR UPDATE", bindingGid);
        Long taskGid = ((Number) binding.get("TASK_GID")).longValue();
        // 获取任务级排他行锁，与 copyDataVersion 真正实现跨事务互斥，杜绝并发混版
        jdbcTemplate.queryForList("SELECT TASK_GID FROM OOS_PC_AUDIT_TASKS WHERE TASK_GID = ? FOR UPDATE", taskGid);

        Long sourceIndexGid = ((Number) binding.get("SOURCE_INDEX_GID")).longValue();
        int curBindingRev = ((Number) binding.get("BINDING_REV")).intValue();
        int expBindingRev = ((Number) mig.get("EXPECTED_BINDING_REV")).intValue();
        if (curBindingRev != expBindingRev) {
            throw new BizException("BINDING_CHANGED", "绑定修订已变化，请重新预检", null, true);
        }

        Long fromVersionGid = ((Number) mig.get("FROM_VERSION_GID")).longValue();
        Long toVersionGid = ((Number) mig.get("TO_VERSION_GID")).longValue();
        // 二次核对目标仍是最新已发布版（S05）且不跨类换版
        verifyLatestPublishedVersionForTask(taskGid, toVersionGid);
        verifyNoMixedQueryBlocks(toVersionGid);
        boolean queryOnly = templateService.isQueryOnlyVersion(toVersionGid);
        if (templateService.isQueryOnlyVersion(fromVersionGid) != queryOnly) {
            throw new BizException("VALIDATION_ERROR", "查询类资料与填报类资料严格隔离，禁止跨类换版");
        }

        // 锁定绑定状态为 PREPARING（带 CAS 校验）
        int prepUpdated = jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TASK_BINDING SET BINDING_STATE = 'PREPARING', LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE BINDING_GID = ? AND BINDING_REV = ?",
                now, user, bindingGid, curBindingRev);
        if (prepUpdated == 0) {
            throw new BizException("BINDING_CHANGED", "绑定修订已并发变更，请重新预检", null, true);
        }

        Map<String, Object> diff = JsonUtils.parseMap(mig.get("DECISIONS_JSON"));
        Map<String, Map<String, Object>> blockDecisions = (Map<String, Map<String, Object>>) diff.getOrDefault("blocks", Map.of());

        // 先对受影响实例主表行加排他锁（避免外连接 FOR UPDATE 在 openGauss/PostgreSQL 报错）
        jdbcTemplate.queryForList(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE TASK_GID = ? AND SOURCE_INDEX_GID = ? AND DATA_VERSION_GID IS NOT NULL FOR UPDATE",
                Long.class, taskGid, sourceIndexGid);

        List<Map<String, Object>> instances = jdbcTemplate.queryForList(
                "SELECT u.REL_UNIT_GID, u.DATA_REV, u.CURRENT_ROUND_GID, u.IS_FROZEN AS INST_FROZEN, " +
                "COALESCE(u.FREEZE_OVERRIDE, 0) AS FREEZE_OVERRIDE, COALESCE(ve.IS_FROZEN, 0) AS VER_FROZEN " +
                "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                "LEFT JOIN OOS_PC_RPT_VERSION_EXT ve ON u.DATA_VERSION_GID = ve.DATA_VERSION_GID " +
                "WHERE u.TASK_GID = ? AND u.SOURCE_INDEX_GID = ? AND u.DATA_VERSION_GID IS NOT NULL",
                taskGid, sourceIndexGid);

        int migratedCount = 0;
        int newBindingRev = curBindingRev + 1;
        Map<String, Object> toDef = templateService.getVersionDetail(toVersionGid);
        List<Map<String, Object>> toBlocks = (List<Map<String, Object>>) toDef.get("blocks");
        // BUG-006：实体块与整块删除需要旧版定义，差异集合按新旧并集处理
        Map<String, Object> fromDef = templateService.getVersionDetail(fromVersionGid);
        Map<String, Map<String, Object>> fromBlocks = new LinkedHashMap<>();
        for (Map<String, Object> fb : (List<Map<String, Object>>) fromDef.get("blocks")) {
            fromBlocks.put(String.valueOf(fb.get("blockKey")), fb);
        }

        for (Map<String, Object> inst : instances) {
            long relUnitGid = ((Number) inst.get("REL_UNIT_GID")).longValue();
            Map<String, Object> newBlockState = initBlockStateMap(toBlocks);
            if (queryOnly) {
                // 查询类资料不保存业务数据且不参与审批，仅切换模板绑定版本
                jdbcTemplate.update(
                        "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET TMPL_VERSION_GID = ?, BINDING_REV = ?, BLOCK_STATE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                        "WHERE REL_UNIT_GID = ?",
                        toVersionGid, newBindingRev, JsonUtils.toJson(newBlockState), now, user, relUnitGid
                );
                migratedCount++;
                continue;
            }

            boolean instFrozen = ((Number) inst.get("INST_FROZEN")).intValue() == 1;
            boolean verFrozen = ((Number) inst.get("VER_FROZEN")).intValue() == 1;
            boolean override = ((Number) inst.get("FREEZE_OVERRIDE")).intValue() == 1;
            if (instFrozen || (verFrozen && !override)) {
                throw new BizException("FROZEN", "执行换版前二次复核发现实例 " + inst.get("REL_UNIT_GID") + " 已冻结，事务已回滚");
            }

            // 迁移每个块的数据（按稳定 fieldKey 映射新 fieldCode，删除字段移除并审计，类型变更清空）
            for (Map<String, Object> tb : toBlocks) {
                String bk = String.valueOf(tb.get("blockKey"));
                String tableType = String.valueOf(tb.get("tableType"));
                String storageMode = String.valueOf(tb.get("storageMode"));
                Map<String, Object> bDiff = blockDecisions.get(bk);
                if (bDiff == null) continue;
                if (Boolean.TRUE.equals(bDiff.get("storageChanged"))) {
                    // 同 blockKey 跨存储模式或跨实体表换版：切入实体块前先校验新目录未禁用，再清理旧存储旧数据，禁止静默孤立旧表数据
                    if ("ENTITY".equals(storageMode)) {
                        resolveEntityTable(tb, false);
                    }
                    clearRemovedBlockRows(relUnitGid, bk, bDiff, fromBlocks.get(bk), taskGid, user, now);
                    continue;
                }

                Map<String, String> renameCodeMap = (Map<String, String>) bDiff.getOrDefault("renamedCodeMap", Map.of());
                List<String> removedCodes = (List<String>) bDiff.getOrDefault("removedCodes", List.of());
                List<String> clearedTypeCodes = (List<String>) bDiff.getOrDefault("typeChangedCodes", List.of());

                if ("DIMENSION".equals(tableType)) {
                    migrateJsonTable("OOS_PC_RPT_DIM_DATA", "DIM_DATA_GID", relUnitGid, bk, renameCodeMap, removedCodes, clearedTypeCodes, taskGid, user, now);
                } else if ("DTL_JSON".equals(storageMode)) {
                    migrateJsonTable("OOS_PC_RPT_DTL_DATA", "DTL_DATA_GID", relUnitGid, bk, renameCodeMap, removedCodes, clearedTypeCodes, taskGid, user, now);
                } else if ("ENTITY".equals(storageMode)) {
                    // BUG-006：实体块按稳定 fieldKey → 目录物理列映射迁移，删除列清空待补并留审计
                    Map<String, Object> fromBlock = fromBlocks.get(bk);
                    if (fromBlock != null) {
                        migrateEntityTable(relUnitGid, bk, fromBlock, tb, bDiff, taskGid, user, now);
                    }
                }
            }

            // BUG-006：新版删除的整块，采用后清空旧块数据并留审计（预检已列明）
            for (Map.Entry<String, Map<String, Object>> de : blockDecisions.entrySet()) {
                if (Boolean.TRUE.equals(de.getValue().get("blockRemoved"))) {
                    clearRemovedBlockRows(relUnitGid, de.getKey(), de.getValue(), fromBlocks.get(de.getKey()), taskGid, user, now);
                }
            }

            // 关闭旧审批轮次为 INVALIDATED 并新建 DRAFT 轮次（AT61：审批重置为草稿）
            Object oldRoundObj = inst.get("CURRENT_ROUND_GID");
            if (oldRoundObj != null) {
                jdbcTemplate.update(
                        "UPDATE OOS_PC_RPT_APPROVAL_ROUND SET ROUND_STATE = 'INVALIDATED', CLOSED_AT = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                        "WHERE ROUND_GID = ?",
                        now, now, user, ((Number) oldRoundObj).longValue()
                );
            }
            Integer maxRoundNo = jdbcTemplate.queryForObject(
                    "SELECT COALESCE(MAX(ROUND_NO), 0) FROM OOS_PC_RPT_APPROVAL_ROUND WHERE REL_UNIT_GID = ?",
                    Integer.class, relUnitGid);
            long newRoundGid = idGenerator.nextId();
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_APPROVAL_ROUND (ROUND_GID, REL_UNIT_GID, ROUND_NO, REPORT_BASIS, PROCESS_NODE, " +
                    "ROUND_STATE, ROUND_REV, SNAPSHOT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, NULL, 'DRAFT', 'OPEN', 1, '{}', ?, ?, ?, ?)",
                    newRoundGid, relUnitGid, (maxRoundNo == null ? 0 : maxRoundNo) + 1, now, user, now, user
            );

            // 更新实例模板绑定与块元数据
            jdbcTemplate.update(
                    "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET TMPL_VERSION_GID = ?, BINDING_REV = ?, DATA_REV = DATA_REV + 1, " +
                    "CURRENT_ROUND_GID = ?, REPORT_STATUS = 0, AUDIT_STATUS = 0, BLOCK_STATE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                    "WHERE REL_UNIT_GID = ?",
                    toVersionGid, newBindingRev, newRoundGid, JsonUtils.toJson(newBlockState), now, user, relUnitGid
            );
            migratedCount++;
        }

        // 统一切换任务资料绑定
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TASK_BINDING SET TMPL_VERSION_GID = ?, BINDING_REV = ?, BINDING_STATE = 'READY', " +
                "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE BINDING_GID = ?",
                toVersionGid, newBindingRev, now, user, bindingGid);
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_MIGRATION SET JOB_STATE = 'COMMITTED', LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE MIGRATION_GID = ?",
                now, user, migrationGid);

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

    private void migrateJsonTable(String table, String pkCol, long relUnitGid, String bk,
                                  Map<String, String> renameCodeMap, List<String> removedCodes, List<String> clearedTypeCodes,
                                  long taskGid, String user, Timestamp now) {
        if (renameCodeMap.isEmpty() && removedCodes.isEmpty() && clearedTypeCodes.isEmpty()) return;
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT " + pkCol + " AS PK_ID, RECORD_KEY, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON FROM " + table +
                " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ?",
                relUnitGid, bk);
        Set<String> removedSet = new HashSet<>(removedCodes);
        Set<String> clearedSet = new HashSet<>(clearedTypeCodes);
        for (Map<String, Object> r : rows) {
            Map<String, Object> oldData = JsonUtils.parseMapExact(r.get("DATA_JSON"));
            Map<String, Object> oldStates = JsonUtils.parseMapExact(r.get("VALUE_STATE_JSON"));
            Map<String, Object> oldLineage = JsonUtils.parseMapExact(r.get("LINEAGE_JSON"));

            Map<String, Object> newData = remapFieldKeyedMap(oldData, renameCodeMap, removedSet, clearedSet, true);
            Map<String, Object> newStates = remapFieldKeyedMap(oldStates, renameCodeMap, removedSet, clearedSet, false);
            Map<String, Object> newLineage = remapFieldKeyedMap(oldLineage, renameCodeMap, removedSet, clearedSet, false);

            if (!JsonUtils.toJson(oldData).equals(JsonUtils.toJson(newData))
                    || !JsonUtils.toJson(oldStates).equals(JsonUtils.toJson(newStates))
                    || !JsonUtils.toJson(oldLineage).equals(JsonUtils.toJson(newLineage))) {
                jdbcTemplate.update(
                        "UPDATE " + table + " SET DATA_JSON = ?, VALUE_STATE_JSON = ?, LINEAGE_JSON = ?, ROW_REV = ROW_REV + 1, " +
                        "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE " + pkCol + " = ?",
                        JsonUtils.toJson(newData), JsonUtils.toJson(newStates), JsonUtils.toJson(newLineage),
                        now, user, ((Number) r.get("PK_ID")).longValue());
                auditLogService.record(taskGid, relUnitGid, null, "MIGRATE_ROW", String.valueOf(r.get("RECORD_KEY")),
                        bk, null, oldData, newData, "模板换版兼容迁移（含状态与溯源同步）");
            }
        }
    }

    /**
     * 实体明细块换版迁移（BUG-006 / AT17 / AT61）：按稳定 {@code fieldKey} 映射到新版目录物理列。
     * <p>
     * 改码或列位移时搬移原值；删除字段与类型变更清空对应物理列；同步重写值与溯源键。
     */
    @SuppressWarnings("unchecked")
    private void migrateEntityTable(long relUnitGid, String bk, Map<String, Object> fromBlock, Map<String, Object> toBlock,
                                    Map<String, Object> bDiff, long taskGid, String user, Timestamp now) {
        String table = resolveEntityTable(toBlock, false);
        Map<String, Object> catalog = templateService.findEntityCatalogByTable(table);
        Object pkObj = catalog != null ? catalog.get("pk") : null;
        if (pkObj == null || pkObj.toString().isBlank()) {
            throw new BizException("CONTEXT_MISMATCH",
                    "实体表 [" + table + "] 未登记实体目录或目录缺少主键 pk，无法定位物理主键");
        }
        String pkCol = pkObj.toString().trim().toUpperCase(Locale.ROOT);
        if (!pkCol.matches("[A-Z][A-Z0-9_]*")) {
            throw new BizException("CONTEXT_MISMATCH", "实体表 [" + table + "] 主键列配置无效: " + pkCol);
        }
        Map<String, String> columns = jdbcTemplate.query("SELECT * FROM " + table + " WHERE 1=0", rs -> {
            Map<String, String> cols = new LinkedHashMap<>();
            for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                cols.put(rs.getMetaData().getColumnName(i).toUpperCase(Locale.ROOT),
                        rs.getMetaData().getColumnTypeName(i).toUpperCase(Locale.ROOT));
            }
            return cols;
        });
        if (columns == null) columns = Map.of();

        Map<String, String> renameCodeMap = (Map<String, String>) bDiff.getOrDefault("renamedCodeMap", Map.of());
        Set<String> removedSet = new HashSet<>((List<String>) bDiff.getOrDefault("removedCodes", List.of()));
        Set<String> clearedSet = new HashSet<>((List<String>) bDiff.getOrDefault("typeChangedCodes", List.of()));

        Map<String, Map<String, Object>> newByKey = new LinkedHashMap<>();
        Set<String> newColumns = new HashSet<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) toBlock.getOrDefault("fields", List.of())) {
            newByKey.put(String.valueOf(f.get("fieldKey")), f);
            newColumns.add(entityColumn(f));
        }

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ?", relUnitGid, bk);
        for (Map<String, Object> row : rows) {
            Map<String, Object> columnUpdates = new LinkedHashMap<>();
            Map<String, Object> oldValues = new LinkedHashMap<>();
            Map<String, Object> newValues = new LinkedHashMap<>();
            boolean changed = false;
            for (Map<String, Object> of : (List<Map<String, Object>>) fromBlock.getOrDefault("fields", List.of())) {
                String fk = String.valueOf(of.get("fieldKey"));
                String oldCode = String.valueOf(of.get("fieldCode"));
                String oldCol = entityColumn(of);
                Object oldVal = columns.containsKey(oldCol) ? readColumnIgnoreCase(row, oldCol) : null;
                oldValues.put(oldCode, oldVal);
                Map<String, Object> nf = newByKey.get(fk);
                if (nf == null) {
                    newValues.put(oldCode, null);
                    if (oldVal != null && columns.containsKey(oldCol) && !newColumns.contains(oldCol)) {
                        columnUpdates.put(oldCol, null);
                        changed = true;
                    }
                    continue;
                }
                String newCode = String.valueOf(nf.get("fieldCode"));
                String newCol = entityColumn(nf);
                if (!columns.containsKey(newCol)) {
                    // 目录物理列尚未同步时跳过，避免写入不存在列
                    newValues.put(newCode, oldVal);
                    continue;
                }
                boolean typeChanged = clearedSet.contains(newCode);
                if (typeChanged) {
                    newValues.put(newCode, null);
                    Object existingNewColVal = readColumnIgnoreCase(row, newCol);
                    if (oldVal != null || existingNewColVal != null) {
                        columnUpdates.put(newCol, null);
                        changed = true;
                    }
                    if (!oldCol.equals(newCol) && columns.containsKey(oldCol) && !newColumns.contains(oldCol)) {
                        columnUpdates.put(oldCol, null);
                        if (oldVal != null) {
                            changed = true;
                        }
                    }
                    continue;
                }
                newValues.put(newCode, oldVal);
                if (!oldCol.equals(newCol)) {
                    Object existingNewColVal = readColumnIgnoreCase(row, newCol);
                    columnUpdates.put(newCol, oldVal);
                    if (!Objects.equals(existingNewColVal, oldVal)) {
                        changed = true;
                    }
                    if (columns.containsKey(oldCol) && !newColumns.contains(oldCol)) {
                        columnUpdates.put(oldCol, null);
                        if (oldVal != null) {
                            changed = true;
                        }
                    }
                }
            }

            Map<String, Object> oldStates = JsonUtils.parseMap(readColumnIgnoreCase(row, "VALUE_STATE_JSON"));
            Map<String, Object> oldLineage = JsonUtils.parseMap(readColumnIgnoreCase(row, "LINEAGE_JSON"));
            Map<String, Object> newStates = remapFieldKeyedMap(oldStates, renameCodeMap, removedSet, clearedSet, false);
            Map<String, Object> newLineage = remapFieldKeyedMap(oldLineage, renameCodeMap, removedSet, clearedSet, false);
            boolean statesChanged = !JsonUtils.toJson(oldStates).equals(JsonUtils.toJson(newStates))
                    || !JsonUtils.toJson(oldLineage).equals(JsonUtils.toJson(newLineage));
            if (!changed && !statesChanged) continue;

            Object pkVal = readColumnIgnoreCase(row, pkCol);
            if (pkVal == null) {
                throw new BizException("CONTEXT_MISMATCH", "实体表 [" + table + "] 记录缺少物理主键值 [" + pkCol + "]");
            }
            StringBuilder sql = new StringBuilder("UPDATE " + table +
                    " SET ROW_REV = ROW_REV + 1, VALUE_STATE_JSON = ?, LINEAGE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ?");
            List<Object> args = new ArrayList<>();
            args.add(JsonUtils.toJson(newStates));
            args.add(JsonUtils.toJson(newLineage));
            args.add(now);
            args.add(user);
            for (Map.Entry<String, Object> cu : columnUpdates.entrySet()) {
                sql.append(", ").append(cu.getKey()).append(" = ?");
                args.add(cu.getValue());
            }
            sql.append(" WHERE ").append(pkCol).append(" = ?");
            args.add(pkVal);
            int updated = jdbcTemplate.update(sql.toString(), args.toArray());
            if (updated != 1) {
                throw new BizException("REV_CONFLICT",
                        "实体明细迁移更新异常，预期更新 1 行实际更新 " + updated + " 行（主键=" + pkVal + "）", null, true);
            }
            auditLogService.record(taskGid, relUnitGid, null, "MIGRATE_ENTITY_ROW", String.valueOf(row.get("RECORD_KEY")),
                    bk, null,
                    Map.of("table", table, "old", oldValues, "new", newValues),
                    Map.of("table", table, "changedColumns", new ArrayList<>(columnUpdates.keySet())),
                    "实体明细换版兼容迁移（按目录物理列映射）");
        }
    }

    /**
     * 新版删除整块时清空旧块数据并留审计（BUG-006）：仅处理维度 / 公共明细 / 实体明细，查询块无落库数据。
     */
    private void clearRemovedBlockRows(long relUnitGid, String bk, Map<String, Object> diff,
                                       Map<String, Object> fromBlock, long taskGid, String user, Timestamp now) {
        String tableType = String.valueOf(diff.getOrDefault("tableType", ""));
        String storageMode = String.valueOf(diff.getOrDefault("storageMode", ""));
        String table;
        if ("DIMENSION".equals(tableType)) {
            table = "OOS_PC_RPT_DIM_DATA";
        } else if ("DTL_JSON".equals(storageMode)) {
            table = "OOS_PC_RPT_DTL_DATA";
        } else if ("ENTITY".equals(storageMode) && fromBlock != null) {
            table = resolveEntityTable(fromBlock, true);
        } else {
            return;
        }
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ?",
                Integer.class, relUnitGid, bk);
        if (count == null || count == 0) return;
        jdbcTemplate.update("DELETE FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ?", relUnitGid, bk);
        auditLogService.record(taskGid, relUnitGid, null, "MIGRATE_BLOCK_DELETE", bk, bk, null,
                Map.of("table", table, "deletedRows", count, "blockName", String.valueOf(diff.getOrDefault("blockName", ""))),
                null, "模板换版删除整块，清空旧块数据");
    }

    /** 实体字段物理列名：优先 storagePath，缺省取 fieldCode（与填报读取一致）。 */
    private static String entityColumn(Map<String, Object> field) {
        Object sp = field.get("storagePath");
        String col = sp != null && !sp.toString().isBlank() ? sp.toString() : String.valueOf(field.get("fieldCode"));
        return col.trim().toUpperCase(Locale.ROOT);
    }

    /** 按列名忽略大小写读取行值（H2 与大写化 openGauss 列标签差异）。 */
    private static Object readColumnIgnoreCase(Map<String, Object> row, String column) {
        if (row == null) return null;
        if (row.containsKey(column)) return row.get(column);
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(column)) return e.getValue();
        }
        return null;
    }

    private static final java.util.regex.Pattern ENTITY_TABLE_RE = java.util.regex.Pattern.compile("^OOS_PC_[A-Z0-9_]+$");

    /**
     * 解析实体块物理表（与填报侧同口径：目录优先，历史 8001～8003 与 businessType 兜底）。
     *
     * @param allowDisabled 删除历史块等清理路径允许解析已禁用目录的物理表；正常写/迁入要求目录启用
     */
    // @feature binding @rule AT89
    private String resolveEntityTable(Map<String, Object> block, boolean allowDisabled) {
        Object resGidObj = block.get("resourceGid");
        if (resGidObj != null && !resGidObj.toString().isBlank()) {
            long gid = Long.parseLong(resGidObj.toString());
            Map<String, Object> catalog = templateService.findEntityCatalogByGid(gid);
            if (catalog != null) {
                if (!allowDisabled && !Boolean.TRUE.equals(catalog.get("enabled"))) {
                    throw new BizException("ENTITY_CATALOG_DISABLED",
                            "实体目录 [" + gid + "] 已禁用（IS_ENABLED=0），禁止向其迁移写入数据");
                }
                return validateEntityTableName(String.valueOf(catalog.get("table")));
            }
            String legacy = switch ((int) gid) {
                case 8001 -> "OOS_PC_ACCOUNT_ENTITY_REL";
                case 8002 -> "OOS_PC_SPEC_ASSET_CARD";
                case 8003 -> "OOS_PC_AUDIT_SPEC_CERTS";
                default -> null;
            };
            if (legacy != null) return validateEntityTableName(legacy);
        }
        String bt = String.valueOf(block.getOrDefault("businessType", "")).trim();
        if ("ACCOUNT_ENTITY".equalsIgnoreCase(bt)) return validateEntityTableName("OOS_PC_ACCOUNT_ENTITY_REL");
        if ("SPECIAL_ASSET".equalsIgnoreCase(bt)) return validateEntityTableName("OOS_PC_SPEC_ASSET_CARD");
        if ("SPECIAL_VOUCHER".equalsIgnoreCase(bt)) return validateEntityTableName("OOS_PC_AUDIT_SPEC_CERTS");
        throw new BizException("CONTEXT_MISMATCH", "无法识别实体数据块对应的物理表，请检查 resourceGid/businessType 配置: " + bt);
    }

    private static String validateEntityTableName(String table) {
        String normalized = table == null ? "" : table.trim().toUpperCase(Locale.ROOT);
        if (!ENTITY_TABLE_RE.matcher(normalized).matches()) {
            throw new BizException("CONTEXT_MISMATCH", "实体目录表名不合法: " + table);
        }
        return normalized;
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
     * 按换版差异映射重写以 {@code fieldCode} 为键的历史 JSON Map（AT17 / AT61）。
     *
     * @param source         原始 JSON Map（DATA_JSON 或 VALUE_STATE_JSON）
     * @param renameCodeMap  改码映射（oldCode -> newCode），保留原值
     * @param removedSet     已删除字段编码集合，直接移除
     * @param clearedSet     数据类型变更字段编码集合
     * @param nullOutCleared {@code true} 时对类型变更字段写入 {@code null}（用于 DATA_JSON 清空待补）；
     *                       {@code false} 时直接丢弃键（用于 VALUE_STATE_JSON 清除旧状态）
     */
    private Map<String, Object> remapFieldKeyedMap(Map<String, Object> source, Map<String, String> renameCodeMap,
                                                   Set<String> removedSet, Set<String> clearedSet, boolean nullOutCleared) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : source.entrySet()) {
            String key = e.getKey();
            if (removedSet.contains(key)) continue;
            String targetKey = renameCodeMap.getOrDefault(key, key);
            if (clearedSet.contains(targetKey)) {
                if (nullOutCleared) result.put(targetKey, null);
                continue;
            }
            result.put(targetKey, e.getValue());
        }
        return result;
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

    @SuppressWarnings("unchecked")
    private void updateMaterialScopesInternal(Long taskGid, Long bindingGid, Long sourceIndexGid, Long tmplVersionGid,
                                              int bindingRev, List<String> compIds, String user, Timestamp now) {
        // 移除编报单位前置校验：审批中的资料移出范围会导致轮次既不能通过也不能退回（CR-006 4.7）
        Set<String> keptComps = new LinkedHashSet<>(compIds);
        List<String> removedComps = jdbcTemplate.queryForList(
                        "SELECT SOURCE_COMP_ID FROM OOS_PC_RPT_MATERIAL_SCOPE WHERE BINDING_GID = ? AND IS_ACTIVE = 1",
                        String.class, bindingGid).stream()
                .filter(c -> !keptComps.contains(c))
                .distinct()
                .toList();
        if (!removedComps.isEmpty()) {
            assertUnitsRemovable(taskGid, sourceIndexGid, removedComps);
        }

        jdbcTemplate.update("UPDATE OOS_PC_RPT_MATERIAL_SCOPE SET IS_ACTIVE = 0, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE BINDING_GID = ?",
                now, user, bindingGid);
        Map<String, Object> tmplDef = templateService.getVersionDetail(tmplVersionGid);
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        List<Long> dataVersionGids = jdbcTemplate.queryForList(
                "SELECT DATA_VERSION_GID FROM OOS_PC_AUDIT_DATA_VERSION WHERE TASK_GID = ?", Long.class, taskGid);

        for (String compId : new LinkedHashSet<>(compIds)) {
            Integer inTask = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_AUDIT_TASK_SCOPE WHERE TASK_GID = ? AND SOURCE_COMP_ID = ? AND IS_DELETE = 0",
                    Integer.class, taskGid, compId);
            if (inTask == null || inTask == 0) {
                throw new BizException("VALIDATION_ERROR", "编报单位不在本任务范围内: " + compId);
            }
            Integer existsScope = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_MATERIAL_SCOPE WHERE BINDING_GID = ? AND SOURCE_COMP_ID = ?",
                    Integer.class, bindingGid, compId);
            if (existsScope != null && existsScope > 0) {
                jdbcTemplate.update(
                        "UPDATE OOS_PC_RPT_MATERIAL_SCOPE SET IS_ACTIVE = 1, SCOPE_REV = SCOPE_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                        "WHERE BINDING_GID = ? AND SOURCE_COMP_ID = ?",
                        now, user, bindingGid, compId);
            } else {
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_MATERIAL_SCOPE (MATERIAL_SCOPE_GID, BINDING_GID, SOURCE_COMP_ID, IS_ACTIVE, IS_REQUIRED, " +
                        "SCOPE_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, 1, 1, 1, ?, ?, ?, ?)",
                        idGenerator.nextId(), bindingGid, compId, now, user, now, user);
            }

            // 为每个数据版本自动初始化缺失的资料实例与首审批轮次
            for (Long dvGid : dataVersionGids) {
                ensureInstanceExists(taskGid, dvGid, sourceIndexGid, compId, tmplVersionGid, bindingRev, blocks, user, now);
            }
        }
    }

    /**
     * 移除编报单位前置校验：任一实例当前轮次不在 {@code DRAFT} / {@code COMPLETED}，整次拒绝并明示原因。
     * 数据本身不删，只停用范围；重新加入范围时由 {@link #updateMaterialScopesInternal} 复位。
     */
    // @feature fill-workspace @rule AT44
    private void assertUnitsRemovable(Long taskGid, Long sourceIndexGid, List<String> removedComps) {
        String placeholders = String.join(",", Collections.nCopies(removedComps.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(taskGid);
        args.add(sourceIndexGid);
        args.addAll(removedComps);
        List<Map<String, Object>> blocked = jdbcTemplate.queryForList(
                "SELECT u.SOURCE_COMP_ID, COALESCE(r.PROCESS_NODE, 'DRAFT') AS PROCESS_NODE " +
                        "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                        "LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON r.ROUND_GID = u.CURRENT_ROUND_GID " +
                        "WHERE u.TASK_GID = ? AND u.SOURCE_INDEX_GID = ? AND u.SOURCE_COMP_ID IN (" + placeholders + ") " +
                        "AND COALESCE(r.PROCESS_NODE, 'DRAFT') NOT IN ('DRAFT', 'COMPLETED')",
                args.toArray());
        if (blocked.isEmpty()) return;
        Set<String> comps = new LinkedHashSet<>();
        for (Map<String, Object> row : blocked) comps.add(String.valueOf(row.get("SOURCE_COMP_ID")));
        throw new BizException("VALIDATION_ERROR",
                "单位 " + String.join("、", comps) + " 存在审批中的资料（当前节点 " + blocked.get(0).get("PROCESS_NODE")
                        + "），请先撤回或退回该单位资料后再移出编报范围");
    }

    public Long ensureInstanceExists(Long taskGid, Long dataVersionGid, Long sourceIndexGid, String sourceCompId,
                                     Long tmplVersionGid, int bindingRev, List<Map<String, Object>> blocks,
                                     String user, Timestamp now) {
        List<Long> existed = jdbcTemplate.queryForList(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT " +
                "WHERE TASK_GID = ? AND DATA_VERSION_GID = ? AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                Long.class, taskGid, dataVersionGid, sourceIndexGid, sourceCompId);
        if (!existed.isEmpty()) {
            return existed.get(0);
        }
        long relUnitGid = idGenerator.nextId();
        long roundGid = idGenerator.nextId();
        Map<String, Object> blockState = initBlockStateMap(blocks);

        jdbcTemplate.update(
                "INSERT INTO OOS_PC_SOURCE_IND_REL_UNIT (REL_UNIT_GID, TASK_GID, SOURCE_INDEX_GID, SOURCE_COMP_ID, " +
                "REPORT_STATUS, UPLOAD_NUM, COMP_ID, CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME, AUDIT_STATUS, " +
                "DATA_VERSION_GID, TMPL_VERSION_GID, BINDING_REV, DATA_REV, CURRENT_ROUND_GID, IS_FROZEN, FREEZE_OVERRIDE, " +
                "BUSINESS_STATE, BLOCK_STATE_JSON) " +
                "VALUES (?, ?, ?, ?, 0, 0, ?, ?, ?, ?, ?, 0, ?, ?, ?, 1, NULL, 0, 0, 'HAS_DATA', ?)",
                relUnitGid, taskGid, sourceIndexGid, sourceCompId, user, now, user, user, now,
                dataVersionGid, tmplVersionGid, bindingRev, JsonUtils.toJson(blockState)
        );
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_APPROVAL_ROUND (ROUND_GID, REL_UNIT_GID, ROUND_NO, REPORT_BASIS, PROCESS_NODE, " +
                "ROUND_STATE, ROUND_REV, SNAPSHOT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, 1, NULL, 'DRAFT', 'OPEN', 1, '{}', ?, ?, ?, ?)",
                roundGid, relUnitGid, now, user, now, user
        );
        jdbcTemplate.update(
                "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET CURRENT_ROUND_GID = ? WHERE REL_UNIT_GID = ?",
                roundGid, relUnitGid
        );
        return relUnitGid;
    }

    private Map<String, Object> initBlockStateMap(List<Map<String, Object>> blocks) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (blocks != null) {
            for (Map<String, Object> b : blocks) {
                Map<String, Object> st = new LinkedHashMap<>();
                st.put("dataRev", 1);
                st.put("fillStatus", "NOT_STARTED");
                st.put("completeness", "COMPLETE");
                st.put("validationStatus", "UNKNOWN");
                st.put("dependencyStale", false);
                map.put(String.valueOf(b.get("blockKey")), st);
            }
        }
        return map;
    }

    private void verifyNoMixedQueryBlocks(Long tmplVersionGid) {
        List<String> types = jdbcTemplate.queryForList(
                "SELECT TABLE_TYPE FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ?",
                String.class, tmplVersionGid);
        boolean hasQuery = types.stream().anyMatch("QUERY"::equals);
        boolean hasNonQuery = types.stream().anyMatch(t -> !"QUERY".equals(t));
        if (hasQuery && hasNonQuery) {
            throw new BizException("VALIDATION_ERROR", "查询表数据块不能与填报数据块混装在同一模板中");
        }
    }

    private void verifyLatestPublishedVersionForTask(Long taskGid, Long tmplVersionGid) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT v.VERSION_STATE, t.SCOPE_TYPE, t.OWNER_TASK_GID, t.LATEST_VERSION_GID " +
                "FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t ON v.TMPL_GID = t.TMPL_GID " +
                "WHERE v.TMPL_VERSION_GID = ?", tmplVersionGid);
        if (rows.isEmpty()) {
            throw new BizException("NOT_FOUND", "目标模板版本不存在: " + tmplVersionGid);
        }
        Map<String, Object> r = rows.get(0);
        if (!"PUBLISHED".equals(r.get("VERSION_STATE"))) {
            throw new BizException("VALIDATION_ERROR", "只能绑定已发布的模板版本，草稿不能被任务采用");
        }
        if ("TASK".equals(r.get("SCOPE_TYPE")) && !taskGid.equals(((Number) r.get("OWNER_TASK_GID")).longValue())) {
            throw new BizException("FORBIDDEN", "该任务专用模板归属其他任务，当前任务不可采用");
        }
        Object latest = r.get("LATEST_VERSION_GID");
        if (latest == null || !tmplVersionGid.equals(((Number) latest).longValue())) {
            throw new BizException("BINDING_CHANGED", "只能选择目标模板的最新已发布版本，请刷新后重新选择");
        }
    }
}
