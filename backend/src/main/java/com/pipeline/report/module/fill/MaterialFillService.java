package com.pipeline.report.module.fill;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.common.*;
import com.pipeline.report.module.approval.ApprovalService;
import com.pipeline.report.module.approval.ApprovalService.QualificationContext;
import com.pipeline.report.module.fetch.FetchProfileService;
import com.pipeline.report.module.job.AuditLogService;
import com.pipeline.report.module.task.PeriodResolver;
import com.pipeline.report.module.task.TaskBindingService;
import com.pipeline.report.module.template.TemplateService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class MaterialFillService {

    /** CR-016：实体物理表名白名单格式（目录 IMPLEMENTATION_REF 不得拼接任意表名）。 */
    private static final java.util.regex.Pattern ENTITY_TABLE_RE = java.util.regex.Pattern.compile("^OOS_PC_[A-Z0-9_]+$");

    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final WriteGuardService writeGuard;
    private final TemplateService templateService;
    private final ApprovalService approvalService;
    private final OrgAdapter orgAdapter;
    private final MenuAuthAdapter authAdapter;
    private final AuditLogService auditLogService;
    private final TaskBindingService taskBindingService;
    private final FetchProfileService fetchProfileService;
    private final PeriodResolver periodResolver;

    /**
     * 数据编制列表（F01 / Q14：支持选择本单位及下级单位，多单位筛选时返回 multiCompReadOnly=true）。
     */
    public Map<String, Object> listMaterials(Long taskGid, Long dataVersionGid, List<String> compIds) {
        return listMaterials(taskGid, dataVersionGid, compIds, false);
    }

    public Map<String, Object> listMaterials(Long taskGid, Long dataVersionGid, List<String> compIds, boolean excludeQuery) {
        taskBindingService.ensureDefaultQueryMaterial(taskGid);
        CurrentUser user = UserContext.require();
        List<OrgAdapter.OrgNode> manageable = orgAdapter.listSelfAndDescendants(user.getCompId());
        Set<String> allowedIds = new LinkedHashSet<>();
        Map<String, String> compNameMap = new HashMap<>();
        for (OrgAdapter.OrgNode n : manageable) {
            allowedIds.add(n.getCompId());
            compNameMap.put(n.getCompId(), n.getCompName());
        }

        List<String> targetComps;
        if (compIds == null || compIds.isEmpty()) {
            targetComps = List.of(user.getCompId());
        } else {
            targetComps = new ArrayList<>();
            for (String c : compIds) {
                if (!allowedIds.contains(c)) {
                    throw new BizException("FORBIDDEN", "无权查看非管辖单位数据: " + c);
                }
                targetComps.add(c);
            }
        }
        boolean multiCompReadOnly = targetComps.size() > 1;

        String inPlaceholders = String.join(",", Collections.nCopies(targetComps.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(taskGid);
        args.add(dataVersionGid);
        args.addAll(targetComps);

        record MaterialRow(Map<String, Object> item, QualificationContext context) {}
        List<MaterialRow> materials = jdbcTemplate.query(
                "SELECT u.REL_UNIT_GID, u.TASK_GID, u.DATA_VERSION_GID, u.SOURCE_INDEX_GID, u.SOURCE_COMP_ID, " +
                "u.TMPL_VERSION_GID, u.BINDING_REV, u.DATA_REV, u.UPLOAD_NUM, u.REPO_TIME, u.AUDIT_TIME, u.RETURN_REASON, " +
                "u.IS_FROZEN AS INST_FROZEN, COALESCE(u.FREEZE_OVERRIDE, 0) AS FREEZE_OVERRIDE, " +
                "COALESCE(u.BUSINESS_STATE, 'HAS_DATA') AS BUSINESS_STATE, u.BLOCK_STATE_JSON, " +
                "idx.COST_MONITOR_ID, idx.PRJ_NAME, idx.LABEL_NAME, idx.CLOSE_DATE, " +
                "u.CURRENT_ROUND_GID, r.PROCESS_NODE, r.REPORT_BASIS, r.ROUND_NO, r.ROUND_STATE, " +
                "COALESCE(ve.IS_FROZEN, 0) AS VER_FROZEN, " +
                "v.VERSION_NO, t.TMPL_NAME " +
                "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                "JOIN OOS_PC_SOURCE_INDEX idx ON u.SOURCE_INDEX_GID = idx.SOURCE_INDEX_GID " +
                "JOIN OOS_PC_RPT_TASK_BINDING b ON b.TASK_GID = u.TASK_GID AND b.SOURCE_INDEX_GID = u.SOURCE_INDEX_GID " +
                "JOIN OOS_PC_RPT_MATERIAL_SCOPE s ON s.BINDING_GID = b.BINDING_GID " +
                "  AND s.SOURCE_COMP_ID = u.SOURCE_COMP_ID AND s.IS_ACTIVE = 1 " +
                "LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON u.CURRENT_ROUND_GID = r.ROUND_GID " +
                "LEFT JOIN OOS_PC_RPT_VERSION_EXT ve ON u.DATA_VERSION_GID = ve.DATA_VERSION_GID " +
                "LEFT JOIN OOS_PC_RPT_TMPL_VERSION v ON u.TMPL_VERSION_GID = v.TMPL_VERSION_GID " +
                "LEFT JOIN OOS_PC_RPT_TEMPLATE t ON v.TMPL_GID = t.TMPL_GID " +
                "WHERE u.TASK_GID = ? AND u.DATA_VERSION_GID = ? AND u.SOURCE_COMP_ID IN (" + inPlaceholders + ") " +
                "ORDER BY u.SOURCE_COMP_ID, idx.SOURCE_INDEX_GID",
                (rs, i) -> {
                    QualificationContext ctx = QualificationContext.read(rs);
                    boolean override = rs.getInt("FREEZE_OVERRIDE") == 1;
                    boolean frozen = rs.getInt("INST_FROZEN") == 1 || (rs.getInt("VER_FROZEN") == 1 && !override);
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("relUnitGid", ctx.relUnitGid());
                    m.put("taskGid", rs.getLong("TASK_GID"));
                    m.put("dataVersionGid", rs.getLong("DATA_VERSION_GID"));
                    m.put("sourceIndexGid", rs.getLong("SOURCE_INDEX_GID"));
                    m.put("costMonitorId", rs.getString("COST_MONITOR_ID"));
                    m.put("materialName", rs.getString("PRJ_NAME"));
                    m.put("labelName", rs.getString("LABEL_NAME"));
                    m.put("sourceCompId", rs.getString("SOURCE_COMP_ID"));
                    m.put("sourceCompName", compNameMap.getOrDefault(rs.getString("SOURCE_COMP_ID"), rs.getString("SOURCE_COMP_ID")));
                    m.put("tmplVersionGid", ctx.tmplVersionGid());
                    m.put("tmplName", rs.getString("TMPL_NAME"));
                    m.put("versionNo", rs.getInt("VERSION_NO"));
                    m.put("dataRev", ctx.dataRev());
                    m.put("bindingRev", ctx.bindingRev());
                    m.put("processNode", rs.getString("PROCESS_NODE"));
                    m.put("reportBasis", rs.getString("REPORT_BASIS"));
                    m.put("roundNo", rs.getInt("ROUND_NO"));
                    m.put("businessState", ctx.businessState());
                    m.put("uploadNum", rs.getInt("UPLOAD_NUM"));
                    m.put("repoTime", rs.getTimestamp("REPO_TIME") != null ? rs.getTimestamp("REPO_TIME").toInstant() : null);
                    m.put("returnReason", rs.getString("RETURN_REASON"));
                    m.put("effectiveFrozen", frozen);
                    m.put("freezeOverride", override);
                    m.put("delegatedFill", !user.getCompId().equals(rs.getString("SOURCE_COMP_ID")));
                    return new MaterialRow(m, ctx);
                }, args.toArray());

        Map<Long, MaterialBlocks> byVersion = loadMaterialBlocks(
                materials.stream().map(m -> m.context().tmplVersionGid()).toList());
        Map<Long, ApprovalService.QualificationResult> qualifications = approvalService.evaluateQualifications(
                materials.stream().map(MaterialRow::context)
                        .filter(ctx -> !byVersion.getOrDefault(ctx.tmplVersionGid(), MaterialBlocks.EMPTY).queryOnly())
                        .toList());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (MaterialRow material : materials) {
            QualificationContext ctx = material.context();
            MaterialBlocks blocks = byVersion.getOrDefault(ctx.tmplVersionGid(), MaterialBlocks.EMPTY);
            boolean queryOnly = blocks.queryOnly();
            if (queryOnly && excludeQuery) continue;
            Map<String, Object> m = material.item();
            if (m.get("labelName") == null || m.get("labelName").toString().isBlank()) {
                m.put("labelName", queryOnly ? "201 查询报表" : "101 调查表");
            }
            m.put("queryOnly", queryOnly);
            m.put("blockCount", blocks.blocks().size());
            m.put("blocks", blocks.blocks());
            m.put("hasFetchPlan", blocks.hasFetchPlan());
            if (!queryOnly) {
                PeriodResolver.MaterialPeriod mp = periodResolver.resolve(ctx.relUnitGid());
                Map<String, Object> periodInfo = periodResolver.describe(mp);
                m.put("isComAnn", periodInfo.get("isComAnn"));
                m.put("periodType", periodInfo.get("periodType"));
                m.put("periods", periodInfo.get("periods"));
                m.put("defaultPeriodKey", periodInfo.get("defaultPeriodKey"));
                m.put("periodCompleteness", summarizePeriodCompleteness(mp, ctx.blockState()));
            }
            if (queryOnly) {
                m.put("processNode", "QUERY_ONLY");
                m.put("reportBasis", null);
                m.put("roundNo", 0);
                m.put("uploadNum", 0);
                m.put("repoTime", null);
                m.put("returnReason", null);
                m.put("effectiveFrozen", false);
                m.put("freezeOverride", false);
            }
            ApprovalService.QualificationResult qual = qualifications.get(ctx.relUnitGid());
            m.put("qualified", !queryOnly && qual.isQualified());
            m.put("qualificationReason", queryOnly ? "只读查询" : qual.getReason());
            m.put("dependencyStale", !queryOnly && hasDependencyStale(ctx.blockState(), aggregatableBlockKeys(blocks.blocks())));
            m.put("incomplete", !queryOnly && hasIncompleteBlock(ctx.blockState()));
            m.put("virtualDrilldown", false);
            rows.add(m);
        }

        // CR-004 / AT75：仅在单选上级单位时生成虚拟穿透行（避免多选下级时与真实下级行重复）。
        // 虚拟行不创建本级物理实例，relUnitGid 复用首个下级实例以便进入工作台多单位合看，
        // 前端凭 virtualDrilldown=true 禁用本级批量提报/冻结并展示下级审核进度。
        // CR-011：虚拟行按表号并入普通实例行的排序位置，避免固定追加在列表末尾造成误解。
        if (targetComps.size() == 1) {
            String selectedComp = targetComps.get(0);
            List<String> strictDescendants = orgAdapter.listSelfAndDescendants(selectedComp).stream()
                    .map(OrgAdapter.OrgNode::getCompId)
                    .filter(cid -> !cid.equals(selectedComp) && allowedIds.contains(cid))
                    .toList();
            if (!strictDescendants.isEmpty()) {
                Set<Long> ownSourceIndices = new HashSet<>();
                for (Map<String, Object> r : rows) {
                    if (r.get("sourceIndexGid") instanceof Number n) {
                        ownSourceIndices.add(n.longValue());
                    }
                }
                String descPlaceholders = String.join(",", Collections.nCopies(strictDescendants.size(), "?"));
                List<Object> descArgs = new ArrayList<>();
                descArgs.add(taskGid);
                descArgs.add(dataVersionGid);
                descArgs.addAll(strictDescendants);

                List<MaterialRow> childMaterials = jdbcTemplate.query(
                        "SELECT u.REL_UNIT_GID, u.TASK_GID, u.DATA_VERSION_GID, u.SOURCE_INDEX_GID, u.SOURCE_COMP_ID, " +
                        "u.TMPL_VERSION_GID, u.BINDING_REV, u.DATA_REV, u.UPLOAD_NUM, u.REPO_TIME, u.AUDIT_TIME, u.RETURN_REASON, " +
                        "u.IS_FROZEN AS INST_FROZEN, COALESCE(u.FREEZE_OVERRIDE, 0) AS FREEZE_OVERRIDE, " +
                        "COALESCE(u.BUSINESS_STATE, 'HAS_DATA') AS BUSINESS_STATE, u.BLOCK_STATE_JSON, " +
                        "idx.COST_MONITOR_ID, idx.PRJ_NAME, idx.LABEL_NAME, idx.CLOSE_DATE, " +
                        "u.CURRENT_ROUND_GID, r.PROCESS_NODE, r.REPORT_BASIS, r.ROUND_NO, r.ROUND_STATE, " +
                        "COALESCE(ve.IS_FROZEN, 0) AS VER_FROZEN, " +
                        "v.VERSION_NO, t.TMPL_NAME " +
                        "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                        "JOIN OOS_PC_SOURCE_INDEX idx ON u.SOURCE_INDEX_GID = idx.SOURCE_INDEX_GID " +
                        "JOIN OOS_PC_RPT_TASK_BINDING b ON b.TASK_GID = u.TASK_GID AND b.SOURCE_INDEX_GID = u.SOURCE_INDEX_GID " +
                        "JOIN OOS_PC_RPT_MATERIAL_SCOPE s ON s.BINDING_GID = b.BINDING_GID " +
                        "  AND s.SOURCE_COMP_ID = u.SOURCE_COMP_ID AND s.IS_ACTIVE = 1 " +
                        "LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON u.CURRENT_ROUND_GID = r.ROUND_GID " +
                        "LEFT JOIN OOS_PC_RPT_VERSION_EXT ve ON u.DATA_VERSION_GID = ve.DATA_VERSION_GID " +
                        "LEFT JOIN OOS_PC_RPT_TMPL_VERSION v ON u.TMPL_VERSION_GID = v.TMPL_VERSION_GID " +
                        "LEFT JOIN OOS_PC_RPT_TEMPLATE t ON v.TMPL_GID = t.TMPL_GID " +
                        "WHERE u.TASK_GID = ? AND u.DATA_VERSION_GID = ? AND u.SOURCE_COMP_ID IN (" + descPlaceholders + ") " +
                        "ORDER BY idx.SOURCE_INDEX_GID, u.SOURCE_COMP_ID",
                        (rs, i) -> {
                            QualificationContext ctx = QualificationContext.read(rs);
                            Map<String, Object> cm = new LinkedHashMap<>();
                            cm.put("relUnitGid", ctx.relUnitGid());
                            cm.put("sourceIndexGid", rs.getLong("SOURCE_INDEX_GID"));
                            cm.put("costMonitorId", rs.getString("COST_MONITOR_ID"));
                            cm.put("materialName", rs.getString("PRJ_NAME"));
                            cm.put("labelName", rs.getString("LABEL_NAME"));
                            cm.put("sourceCompId", rs.getString("SOURCE_COMP_ID"));
                            cm.put("tmplVersionGid", ctx.tmplVersionGid());
                            cm.put("tmplName", rs.getString("TMPL_NAME"));
                            cm.put("versionNo", rs.getInt("VERSION_NO"));
                            return new MaterialRow(cm, ctx);
                        }, descArgs.toArray());

                Map<Long, List<MaterialRow>> groupedByIndex = new LinkedHashMap<>();
                for (MaterialRow cr : childMaterials) {
                    long sIdx = ((Number) cr.item().get("sourceIndexGid")).longValue();
                    if (!ownSourceIndices.contains(sIdx)) {
                        groupedByIndex.computeIfAbsent(sIdx, k -> new ArrayList<>()).add(cr);
                    }
                }
                if (!groupedByIndex.isEmpty()) {
                    List<Long> childVerIds = groupedByIndex.values().stream()
                            .flatMap(Collection::stream)
                            .map(cr -> cr.context().tmplVersionGid())
                            .distinct().toList();
                    Map<Long, MaterialBlocks> childByVersion = loadMaterialBlocks(childVerIds);
                    Map<Long, ApprovalService.QualificationResult> childQuals = approvalService.evaluateQualifications(
                            groupedByIndex.values().stream()
                                    .flatMap(Collection::stream)
                                    .map(MaterialRow::context)
                                    .filter(ctx -> !childByVersion.getOrDefault(ctx.tmplVersionGid(), MaterialBlocks.EMPTY).queryOnly())
                                    .toList());

                    for (Map.Entry<Long, List<MaterialRow>> ge : groupedByIndex.entrySet()) {
                        List<MaterialRow> group = ge.getValue();
                        MaterialRow first = group.get(0);
                        MaterialBlocks mb = childByVersion.getOrDefault(first.context().tmplVersionGid(), MaterialBlocks.EMPTY);
                        if (mb.queryOnly()) continue;
                        int childTotal = group.size();
                        int childQualified = 0;
                        List<String> childCompIds = new ArrayList<>();
                        for (MaterialRow cr : group) {
                            childCompIds.add(String.valueOf(cr.item().get("sourceCompId")));
                            ApprovalService.QualificationResult qr = childQuals.get(cr.context().relUnitGid());
                            if (qr != null && qr.isQualified()) childQualified++;
                        }
                        Map<String, Object> vm = new LinkedHashMap<>();
                        vm.put("relUnitGid", first.context().relUnitGid());
                        vm.put("taskGid", taskGid);
                        vm.put("dataVersionGid", dataVersionGid);
                        vm.put("sourceIndexGid", ge.getKey());
                        vm.put("costMonitorId", first.item().get("costMonitorId"));
                        vm.put("materialName", first.item().get("materialName"));
                        Object lbl = first.item().get("labelName");
                        vm.put("labelName", (lbl == null || lbl.toString().isBlank()) ? "101 调查表" : lbl);
                        vm.put("sourceCompId", selectedComp);
                        vm.put("sourceCompName", compNameMap.getOrDefault(selectedComp, selectedComp));
                        vm.put("tmplVersionGid", first.context().tmplVersionGid());
                        vm.put("tmplName", first.item().get("tmplName"));
                        vm.put("versionNo", first.item().get("versionNo"));
                        vm.put("dataRev", 0);
                        vm.put("bindingRev", first.context().bindingRev());
                        vm.put("processNode", "VIRTUAL_DRILLDOWN");
                        vm.put("reportBasis", null);
                        vm.put("roundNo", 0);
                        vm.put("businessState", "HAS_DATA");
                        vm.put("uploadNum", 0);
                        vm.put("effectiveFrozen", false);
                        vm.put("freezeOverride", false);
                        vm.put("delegatedFill", false);
                        vm.put("queryOnly", false);
                        vm.put("virtualDrilldown", true);
                        vm.put("drilldownParentCompId", selectedComp);
                        vm.put("childTotalCount", childTotal);
                        vm.put("childQualifiedCount", childQualified);
                        vm.put("childCompIds", childCompIds);
                        vm.put("blockCount", mb.blocks().size());
                        vm.put("blocks", mb.blocks());
                        vm.put("hasFetchPlan", false);
                        vm.put("qualified", childTotal > 0 && childQualified == childTotal);
                        vm.put("qualificationReason", "下级填报（已审核 " + childQualified + "/" + childTotal + " 家）");
                        vm.put("dependencyStale", false);
                        vm.put("incomplete", false);
                        insertByCostMonitorId(rows, vm);
                    }
                }
            }
        }

        return Map.of(
                "multiCompReadOnly", multiCompReadOnly,
                "selectedCompIds", targetComps,
                "items", rows
        );
    }

    // @feature fill-workspace @rule AT75
    private void insertByCostMonitorId(List<Map<String, Object>> rows, Map<String, Object> row) {
        Object rawCode = row.get("costMonitorId");
        if (rawCode == null || rawCode.toString().isBlank()) {
            rows.add(row);
            return;
        }
        String code = rawCode.toString();
        for (int i = 0; i < rows.size(); i++) {
            Object current = rows.get(i).get("costMonitorId");
            if (current == null || current.toString().isBlank()) continue;
            if (compareCostMonitorId(current.toString(), code) > 0) {
                rows.add(i, row);
                return;
            }
        }
        rows.add(row);
    }

    private static int compareCostMonitorId(String left, String right) {
        Long leftNo = leadingNumber(left);
        Long rightNo = leadingNumber(right);
        if (leftNo != null && rightNo != null && !leftNo.equals(rightNo)) {
            return Long.compare(leftNo, rightNo);
        }
        return left.compareToIgnoreCase(right);
    }

    private static Long leadingNumber(String code) {
        int end = 0;
        while (end < code.length() && Character.isDigit(code.charAt(end))) end++;
        if (end == 0) return null;
        try {
            return Long.parseLong(code.substring(0, end));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private record MaterialBlocks(List<Map<String, Object>> blocks, boolean queryOnly, boolean hasFetchPlan) {
        private static final MaterialBlocks EMPTY = new MaterialBlocks(List.of(), false, false);
    }

    private Map<Long, MaterialBlocks> loadMaterialBlocks(Collection<Long> versionIds) {
        record BlockId(long version, String key) {}
        Map<BlockId, List<Map<String, Object>>> plans = new HashMap<>();
        BatchQuery.forEach(jdbcTemplate, """
                SELECT TMPL_VERSION_GID, BLOCK_KEY, PLAN_KEY, PLAN_NAME FROM OOS_PC_RPT_FETCH_PLAN
                WHERE TMPL_VERSION_GID IN (:ids) ORDER BY FETCH_PLAN_GID
                """, versionIds, Map.of(), rs -> {
            BlockId id = new BlockId(rs.getLong("TMPL_VERSION_GID"), rs.getString("BLOCK_KEY"));
            plans.computeIfAbsent(id, k -> new ArrayList<>())
                    .add(Map.of("planKey", rs.getString("PLAN_KEY"), "planName", rs.getString("PLAN_NAME")));
        });
        Map<Long, List<Map<String, Object>>> byVersion = new HashMap<>();
        BatchQuery.forEach(jdbcTemplate, """
                SELECT TMPL_VERSION_GID, BLOCK_KEY, BLOCK_NAME, TABLE_TYPE, AGG_CONFIG_JSON, BLOCK_CONFIG_JSON
                FROM OOS_PC_RPT_TMPL_BLOCK
                WHERE TMPL_VERSION_GID IN (:ids) ORDER BY TMPL_VERSION_GID, SORT_NO
                """, versionIds, Map.of(), rs -> {
            long version = rs.getLong("TMPL_VERSION_GID");
            String key = rs.getString("BLOCK_KEY");
            Map<String, Object> block = new LinkedHashMap<>();
            block.put("blockKey", key);
            block.put("blockName", rs.getString("BLOCK_NAME"));
            block.put("tableType", rs.getString("TABLE_TYPE"));
            block.put("fetchPlans", plans.getOrDefault(new BlockId(version, key), List.of()));
            block.put("unitAggregationEnabled", rawAggregationEnabled(rs.getString("TABLE_TYPE"),
                    rs.getString("AGG_CONFIG_JSON"), rs.getString("BLOCK_CONFIG_JSON")));
            byVersion.computeIfAbsent(version, k -> new ArrayList<>()).add(block);
        });
        Map<Long, MaterialBlocks> result = new HashMap<>();
        byVersion.forEach((version, blocks) -> result.put(version, new MaterialBlocks(blocks,
                blocks.stream().allMatch(b -> "QUERY".equals(b.get("tableType"))),
                blocks.stream().anyMatch(b -> !((List<?>) b.get("fetchPlans")).isEmpty()))));
        return result;
    }

    private Map<String, Object> latestReject(Long relUnitGid, String processNode) {
        // 退回动作记在旧轮次。仅展示最近一次进入当前节点的退回，避免正常转入法人填报时回显旧意见。
        return jdbcTemplate.query("""
                SELECT FROM_NODE, TO_NODE, ACTOR, REASON, ACTED_AT FROM (
                    SELECT ACTION_TYPE, FROM_NODE, TO_NODE, ACTOR, REASON, ACTED_AT
                    FROM OOS_PC_RPT_APPROVAL_ACTION
                    WHERE REL_UNIT_GID = ? AND TO_NODE = ?
                    ORDER BY ACTION_GID DESC LIMIT 1
                ) last_action WHERE ACTION_TYPE IN ('RETURN', 'REJECT')
                """, rs -> {
            if (!rs.next()) return null;
            Map<String, Object> feedback = new LinkedHashMap<>();
            feedback.put("fromNode", rs.getString("FROM_NODE"));
            feedback.put("toNode", rs.getString("TO_NODE"));
            feedback.put("actor", rs.getString("ACTOR"));
            feedback.put("comment", rs.getString("REASON"));
            feedback.put("actedAt", rs.getTimestamp("ACTED_AT").toInstant());
            return feedback;
        }, relUnitGid, processNode);
    }

    /**
     * 进入资料填报页（F02～F05 / AT67：按绑定级展示排序返回页签）。
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> getMaterialDetail(Long relUnitGid, String blockKey, String periodKey, int page, int pageSize) {
        WriteGuardService.InstanceContext ctx = writeGuard.requireReadable(relUnitGid);
        Map<String, Object> tmplDef = templateService.getVersionDetail(ctx.getTmplVersionGid());
        List<Map<String, Object>> blocks = new ArrayList<>((List<Map<String, Object>>) tmplDef.get("blocks"));

        // AT67：应用绑定级纯展示页签排序
        if (ctx.getBindingGid() != null) {
            String policyJson = jdbcTemplate.queryForObject(
                    "SELECT SOURCE_POLICY_JSON FROM OOS_PC_RPT_TASK_BINDING WHERE BINDING_GID = ?",
                    String.class, ctx.getBindingGid());
            Map<String, Object> policy = JsonUtils.parseMap(policyJson);
            if (policy.get("displayBlockOrder") instanceof List<?> orderList && !orderList.isEmpty()) {
                Map<String, Integer> orderIdx = new HashMap<>();
                for (int i = 0; i < orderList.size(); i++) {
                    orderIdx.put(String.valueOf(orderList.get(i)), i);
                }
                blocks.sort(Comparator.comparingInt(b -> orderIdx.getOrDefault(String.valueOf(b.get("blockKey")), 999)));
                tmplDef.put("blocks", blocks);
            }
        }

        String activeBlockKey = (blockKey != null && !blockKey.isBlank())
                ? blockKey : (blocks.isEmpty() ? null : String.valueOf(blocks.get(0).get("blockKey")));
        Map<String, Object> activeBlock = blocks.stream()
                .filter(b -> Objects.equals(b.get("blockKey"), activeBlockKey))
                .findFirst().orElse(blocks.isEmpty() ? null : blocks.get(0));

        PeriodResolver.MaterialPeriod periodContext = periodResolver.resolve(relUnitGid);
        String effPeriod = periodResolver.normalize(periodContext, periodKey, false);
        boolean queryOnly = ctx.isQueryOnly();
        Map<String, Object> blockRows = (!queryOnly && activeBlock != null)
                ? loadBlockRows(relUnitGid, activeBlock, effPeriod, page, pageSize)
                : Map.of("rows", List.of(), "total", 0);

        ApprovalService.QualificationResult qual = queryOnly
                ? ApprovalService.QualificationResult.builder().qualified(false).reason("只读查询").build()
                : approvalService.evaluateQualification(relUnitGid);
        String materialName = jdbcTemplate.queryForObject(
                "SELECT PRJ_NAME FROM OOS_PC_SOURCE_INDEX WHERE SOURCE_INDEX_GID = ?",
                String.class, ctx.getSourceIndexGid());
        OrgAdapter.OrgNode org = orgAdapter.getOrg(ctx.getSourceCompId());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("relUnitGid", ctx.getRelUnitGid());
        res.put("taskGid", ctx.getTaskGid());
        res.put("dataVersionGid", ctx.getDataVersionGid());
        res.put("sourceIndexGid", ctx.getSourceIndexGid());
        res.put("materialName", materialName);
        res.put("sourceCompId", ctx.getSourceCompId());
        res.put("sourceCompName", org.getCompName());
        res.put("tmplVersionGid", ctx.getTmplVersionGid());
        res.put("queryOnly", queryOnly);
        res.put("bindingGid", ctx.getBindingGid());
        res.put("bindingRev", ctx.getBindingRev());
        res.put("dataRev", ctx.getDataRev());
        res.put("processNode", queryOnly ? "QUERY_ONLY" : ctx.getProcessNode());
        boolean fillNode = "MGMT_FILL".equals(ctx.getProcessNode()) || "LEGAL_FILL".equals(ctx.getProcessNode());
        res.put("latestReject", !queryOnly && fillNode ? latestReject(relUnitGid, ctx.getProcessNode()) : null);
        res.put("reportBasis", queryOnly ? null : ctx.getReportBasis());
        res.put("roundRev", ctx.getRoundRev());
        res.put("effectiveFrozen", !queryOnly && ctx.isEffectiveFrozen());
        res.put("versionFrozen", ctx.isVersionFrozen());
        res.put("instanceFrozen", !queryOnly && ctx.isInstanceFrozen());
        res.put("freezeOverride", !queryOnly && ctx.isFreezeOverride());
        res.put("requireValidation", !queryOnly && ctx.isRequireValidation());
        res.put("allowProxyFill", ctx.isAllowProxyFill());
        res.put("delegatedFill", !UserContext.require().getCompId().equals(ctx.getSourceCompId()));
        res.put("businessState", ctx.getBusinessState());
        res.put("qualified", qual.isQualified());
        res.put("qualificationReason", qual.getReason());
        res.put("writable", !queryOnly && !ctx.isEffectiveFrozen() && WriteGuardService.WRITABLE_NODES.contains(ctx.getProcessNode()));
        // CR-004 / AT79：附带当前监审数据版本在各数据块上的强制锁定取数路由
        Long tmplGid = tmplDef.get("tmplGid") != null ? ((Number) tmplDef.get("tmplGid")).longValue() : null;
        Map<String, Map<String, Object>> lockedFetchRoutes =
                fetchProfileService.listLockedRoutesForTemplate(ctx.getDataVersionGid(), tmplGid);
        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            if (lockedFetchRoutes.containsKey(bk)) {
                b.put("lockedFetchRoute", lockedFetchRoutes.get(bk));
            }
        }
        res.put("lockedFetchRoutes", lockedFetchRoutes);
        res.put("blockStates", effectiveBlockStates(ctx.getBlockState(), blocks, effPeriod,
                periodResolver.defaultPeriod(periodContext)));
        res.put("periodBlockStates", ctx.getBlockState());
        res.put("template", tmplDef);
        res.put("activeBlockKey", activeBlockKey);
        res.put("periodKey", effPeriod);
        Map<String, Object> periodInfo = periodResolver.describe(periodContext);
        res.put("period", periodInfo);
        res.put("periodType", periodInfo.get("periodType"));
        res.put("isComAnn", periodInfo.get("isComAnn"));
        res.put("periods", periodInfo.get("periods"));
        res.put("defaultPeriodKey", periodInfo.get("defaultPeriodKey"));
        res.put("data", blockRows);

        // 页签行数统计（F-07，查询类由实时查询接口返回条数）
        res.put("blockRowCounts", queryOnly ? Map.of() : countBlockRows(relUnitGid, blocks, effPeriod));

        // 可管辖单位同资料实例列表（支持填报页单位单选切换 / 多选查看）
        CurrentUser curUser = UserContext.require();
        List<OrgAdapter.OrgNode> manageable = orgAdapter.listSelfAndDescendants(curUser.getCompId());
        Map<String, String> nameMap = new LinkedHashMap<>();
        for (OrgAdapter.OrgNode o : manageable) nameMap.put(o.getCompId(), o.getCompName());
        List<Map<String, Object>> siblings = jdbcTemplate.query(
                "SELECT u.REL_UNIT_GID, u.SOURCE_COMP_ID, r.PROCESS_NODE " +
                "FROM OOS_PC_SOURCE_IND_REL_UNIT u LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON u.CURRENT_ROUND_GID = r.ROUND_GID " +
                "WHERE u.TASK_GID = ? AND u.DATA_VERSION_GID = ? AND u.SOURCE_INDEX_GID = ? ORDER BY u.SOURCE_COMP_ID",
                (rs, i) -> {
                    String cid = rs.getString("SOURCE_COMP_ID");
                    if (!nameMap.containsKey(cid)) return null;
                    Map<String, Object> sm = new LinkedHashMap<>();
                    sm.put("relUnitGid", rs.getLong("REL_UNIT_GID"));
                    sm.put("compId", cid);
                    sm.put("compName", nameMap.get(cid));
                    sm.put("processNode", rs.getString("PROCESS_NODE"));
                    sm.put("delegatedFill", !curUser.getCompId().equals(cid));
                    return sm;
                }, ctx.getTaskGid(), ctx.getDataVersionGid(), ctx.getSourceIndexGid()
        ).stream().filter(Objects::nonNull).toList();
        res.put("siblingInstances", siblings);

        // 最近取数时间（F-07）与复制汇总复核状态（F-09），查询类无需展示
        if (!queryOnly) {
            List<Timestamp> fetchTimes = jdbcTemplate.queryForList(
                    "SELECT LAST_UP_TIME FROM OOS_PC_RPT_EXECUTION WHERE REL_UNIT_GID = ? AND EXEC_KIND = 'FETCH' AND EXEC_STATE = 'COMMITTED' ORDER BY LAST_UP_TIME DESC LIMIT 1",
                    Timestamp.class, relUnitGid);
            res.put("lastFetchTime", fetchTimes.isEmpty() ? null : fetchTimes.get(0).toInstant());

            List<Map<String, Object>> copyMeta = jdbcTemplate.queryForList(
                    "SELECT u.COPIED_FROM_REL_UNIT_GID, pv.SETTLE_VERSION_NAME " +
                    "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                    "LEFT JOIN OOS_PC_SOURCE_IND_REL_UNIT pu ON u.COPIED_FROM_REL_UNIT_GID = pu.REL_UNIT_GID " +
                    "LEFT JOIN OOS_PC_AUDIT_DATA_VERSION pv ON pu.DATA_VERSION_GID = pv.DATA_VERSION_GID " +
                    "WHERE u.REL_UNIT_GID = ?", relUnitGid);
            if (!copyMeta.isEmpty() && copyMeta.get(0).get("COPIED_FROM_REL_UNIT_GID") != null) {
                res.put("copiedFromRelUnitGid", copyMeta.get(0).get("COPIED_FROM_REL_UNIT_GID"));
                res.put("copiedFromVersionName", copyMeta.get(0).get("SETTLE_VERSION_NAME"));
                res.put("copiedAggregationReviewed", Boolean.TRUE.equals(ctx.getBlockState().get("_copiedAggregationReviewed")));
            }
        }
        return res;
    }

    /**
     * 填报页内多单位只读查看数据（当模板配置允许填报页单位多选时调用）。
     */
    public Map<String, Object> getMultiOrgBlockData(Long relUnitGid, String blockKey, String periodKey, List<String> compIds) {
        return getMultiOrgBlockData(relUnitGid, blockKey, periodKey, compIds, Map.of(), 1, 5000);
    }

    // @feature fill-workspace @rule AT68
    public Map<String, Object> getMultiOrgBlockData(Long relUnitGid, String blockKey, String periodKey, List<String> compIds,
                                                    Map<String, Object> filters, Integer pageNum, Integer pageSize) {
        var ctx = writeGuard.requireReadable(relUnitGid);
        List<String> targets = selectedCompanies(ctx, compIds);
        var rows = loadMultiOrgFilteredRows(ctx, blockKey, periodKey, targets, filters);
        int page = pageNum == null ? 1 : Math.max(1, pageNum);
        int size = pageSize == null ? 50 : pageSize <= 0 ? 10000 : Math.min(10000, pageSize);
        int start = (int) Math.min(rows.size(), (long) (page - 1) * size);
        int end = start + Math.min(size, rows.size() - start);
        Map<String, Map<String, Object>> unitRevs = new LinkedHashMap<>();
        for (String cid : targets) {
            List<Map<String, Object>> metaRows = jdbcTemplate.queryForList(
                    "SELECT REL_UNIT_GID, DATA_REV, BINDING_REV FROM OOS_PC_SOURCE_IND_REL_UNIT " +
                    "WHERE TASK_GID = ? AND DATA_VERSION_GID = ? AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                    ctx.getTaskGid(), ctx.getDataVersionGid(), ctx.getSourceIndexGid(), cid);
            if (!metaRows.isEmpty()) {
                Map<String, Object> mr = metaRows.get(0);
                unitRevs.put(String.valueOf(mr.get("REL_UNIT_GID")), Map.of(
                        "compId", cid,
                        "dataRev", ((Number) mr.get("DATA_REV")).intValue(),
                        "bindingRev", ((Number) mr.get("BINDING_REV")).intValue()
                ));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("multiOrgReadOnly", targets.size() > 1);
        out.put("selectedCompIds", targets);
        out.put("total", rows.size());
        out.put("pageNum", page);
        out.put("pageSize", size);
        out.put("rows", rows.subList(start, end));
        out.put("unitRevs", unitRevs);
        return out;
    }

    /**
     * 多单位协同编辑保存（支持修改与删除已有数据，严禁新增行；任一涉改单位不可写或版本冲突则整次原子回滚）。
     */
    // @feature fill-workspace @rule AT73
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> saveMultiOrgBlockData(Long relUnitGid, String blockKey, Map<String, Object> req) {
        WriteGuardService.InstanceContext rootCtx = writeGuard.requireReadable(relUnitGid);
        Map<String, Object> tmplDef = templateService.getVersionDetail(rootCtx.getTmplVersionGid());
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        Map<String, Object> block = blocks.stream()
                .filter(b -> blockKey.equals(b.get("blockKey")))
                .findFirst()
                .orElseThrow(() -> new BizException("CONTEXT_MISMATCH", "数据块不存在于当前采用模板中: " + blockKey));
        if (!(block.get("queryConfig") instanceof Map<?, ?> qc && Boolean.TRUE.equals(qc.get("allowMultiOrgSelect")))) {
            throw new BizException("VALIDATION_ERROR", "当前数据块未开启多单位查看，不支持多单位保存");
        }
        if ("QUERY".equals(block.get("tableType"))) {
            throw new BizException("FORBIDDEN", "查询块为只读视图，禁止写入");
        }

        CurrentUser curUser = UserContext.require();
        Map<String, String> allowedNames = new LinkedHashMap<>();
        for (OrgAdapter.OrgNode o : orgAdapter.listSelfAndDescendants(curUser.getCompId())) {
            allowedNames.put(o.getCompId(), o.getCompName());
        }

        String periodKey = periodResolver.normalizeForWrite(rootCtx.getRelUnitGid(),
                req.get("periodKey") != null ? req.get("periodKey").toString() : null);
        List<Map<String, Object>> units = req.get("units") instanceof List<?> list
                ? (List<Map<String, Object>>) list : List.of();
        record ValidatedUnitSave(long targetUnitGid, String compName, Map<String, Object> savePayload) {}
        List<ValidatedUnitSave> validatedUnits = new ArrayList<>();

        // 第一阶段：全量前置校验所有涉改单位的归属、管辖权、可写性、乐观锁与禁新增，任一失败零写入
        for (Map<String, Object> unitReq : units) {
            if (unitReq.get("relUnitGid") == null) continue;
            long targetUnitGid = Long.parseLong(unitReq.get("relUnitGid").toString());
            List<Map<String, Object>> uRows = unitReq.get("rows") instanceof List<?> rl ? (List<Map<String, Object>>) rl : List.of();
            List<String> uDelKeys = unitReq.get("deleteRecordKeys") instanceof List<?> dl
                    ? dl.stream().filter(Objects::nonNull).map(Object::toString).filter(s -> !s.isBlank()).toList()
                    : List.of();
            if (uRows.isEmpty() && uDelKeys.isEmpty()) continue;

            WriteGuardService.InstanceContext unitCtx = writeGuard.loadContext(targetUnitGid);
            if (!Objects.equals(unitCtx.getTaskGid(), rootCtx.getTaskGid())
                    || !Objects.equals(unitCtx.getDataVersionGid(), rootCtx.getDataVersionGid())
                    || !Objects.equals(unitCtx.getSourceIndexGid(), rootCtx.getSourceIndexGid())) {
                throw new BizException("CONTEXT_MISMATCH", "目标单位实例不属于当前监审任务或资料版本: " + targetUnitGid);
            }
            if (!allowedNames.containsKey(unitCtx.getSourceCompId())) {
                throw new BizException("FORBIDDEN", "无权修改非管辖单位数据: " + unitCtx.getSourceCompId());
            }
            String compName = allowedNames.getOrDefault(unitCtx.getSourceCompId(), unitCtx.getSourceCompId());
            Integer expDataRev = unitReq.get("expectedDataRev") != null ? Integer.parseInt(unitReq.get("expectedDataRev").toString()) : null;
            Integer expBindingRev = unitReq.get("expectedBindingRev") != null ? Integer.parseInt(unitReq.get("expectedBindingRev").toString()) : null;
            try {
                writeGuard.requireWritable(targetUnitGid, "REPORT_FILL", expDataRev, expBindingRev, true);
                if ("DETAIL".equals(block.get("tableType"))) {
                    uDelKeys = validateExistingDetailRows(targetUnitGid, block, periodKey, uRows, uDelKeys);
                }
            } catch (BizException ex) {
                throw new BizException(ex.getCode(),
                        "单位「" + compName + "」保存失败：" + ex.getMessage(),
                        ex.getIssues(), ex.isRetryable());
            }

            Map<String, Object> savePayload = new LinkedHashMap<>();
            savePayload.put("periodKey", periodKey);
            savePayload.put("rows", uRows);
            savePayload.put("deleteRecordKeys", uDelKeys);
            if (expDataRev != null) savePayload.put("expectedDataRev", expDataRev);
            if (expBindingRev != null) savePayload.put("expectedBindingRev", expBindingRev);
            validatedUnits.add(new ValidatedUnitSave(targetUnitGid, compName, savePayload));
        }

        // 第二阶段：全部校验通过后按单位依次落库
        int totalUpserted = 0;
        int totalDeleted = 0;
        int affectedUnits = 0;
        Map<String, Object> updatedUnitRevs = new LinkedHashMap<>();
        for (ValidatedUnitSave vu : validatedUnits) {
            try {
                Map<String, Object> saved = saveBlockData(vu.targetUnitGid(), blockKey, vu.savePayload(), true, true);
                totalUpserted += ((Number) saved.getOrDefault("upsertedCount", 0)).intValue();
                totalDeleted += ((Number) saved.getOrDefault("deletedCount", 0)).intValue();
                affectedUnits++;
                updatedUnitRevs.put(String.valueOf(vu.targetUnitGid()), saved.get("dataRev"));
            } catch (BizException ex) {
                throw new BizException(ex.getCode(),
                        "单位「" + vu.compName() + "」保存失败：" + ex.getMessage(),
                        ex.getIssues(), ex.isRetryable());
            }
        }
        return Map.of(
                "affectedUnits", affectedUnits,
                "upsertedCount", totalUpserted,
                "deletedCount", totalDeleted,
                "unitDataRevs", updatedUnitRevs
        );
    }

    // @feature fill-workspace @rule AT68
    public List<Map<String, Object>> loadMultiOrgFilteredRows(Long relUnitGid, String blockKey, String periodKey,
                                                              List<String> compIds, Map<String, Object> filters) {
        var ctx = writeGuard.requireReadable(relUnitGid);
        return loadMultiOrgFilteredRows(ctx, blockKey, periodKey, selectedCompanies(ctx, compIds), filters);
    }

    private List<String> selectedCompanies(WriteGuardService.InstanceContext ctx, List<String> compIds) {
        if (compIds == null || compIds.isEmpty()) return List.of(ctx.getSourceCompId());
        return compIds.stream().distinct().toList();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadMultiOrgFilteredRows(WriteGuardService.InstanceContext ctx, String blockKey,
                                                               String periodKey, List<String> targetComps, Map<String, Object> filters) {
        Map<String, Object> tmplDef = templateService.getVersionDetail(ctx.getTmplVersionGid());
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        Map<String, Object> block = blocks.stream()
                .filter(b -> blockKey.equals(b.get("blockKey")))
                .findFirst().orElseThrow(() -> new BizException("NOT_FOUND", "数据块不存在: " + blockKey));

        CurrentUser curUser = UserContext.require();
        Map<String, String> allowedNames = new LinkedHashMap<>();
        for (OrgAdapter.OrgNode o : orgAdapter.listSelfAndDescendants(curUser.getCompId())) {
            allowedNames.put(o.getCompId(), o.getCompName());
        }
        for (String c : targetComps) {
            if (!allowedNames.containsKey(c)) {
                throw new BizException("FORBIDDEN", "无权查看非管辖单位数据: " + c);
            }
        }
        String effPeriod = periodResolver.normalize(periodResolver.resolve(ctx.getRelUnitGid()), periodKey, false);
        List<Map<String, Object>> mergedRows = new ArrayList<>();
        var fields = (List<Map<String, Object>>) block.getOrDefault("fields", List.of());
        for (String cid : targetComps) {
            List<Long> rels = jdbcTemplate.queryForList(
                    "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE TASK_GID = ? AND DATA_VERSION_GID = ? AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                    Long.class, ctx.getTaskGid(), ctx.getDataVersionGid(), ctx.getSourceIndexGid(), cid);
            if (rels.isEmpty()) continue;
            Map<String, Object> loaded = loadBlockRows(rels.get(0), block, effPeriod, 1, Integer.MAX_VALUE);
            List<Map<String, Object>> rows = (List<Map<String, Object>>) loaded.getOrDefault("rows", List.of());
            for (Map<String, Object> r : rows) {
                if (filters != null && !filters.isEmpty() && !matchesFilters((Map<?, ?>) r.get("values"), fields, filters)) continue;
                Map<String, Object> copy = new LinkedHashMap<>(r);
                copy.put("sourceCompId", cid);
                copy.put("sourceCompName", allowedNames.get(cid));
                copy.put("relUnitGid", rels.get(0));
                mergedRows.add(copy);
            }
        }
        return mergedRows;
    }

    private boolean matchesFilters(Map<?, ?> values, List<Map<String, Object>> fields, Map<String, Object> filters) {
        for (var field : fields) {
            String code = String.valueOf(field.get("fieldCode"));
            Object value = values.get(code);
            if ("RANGE".equals(field.get("queryMode"))) {
                String min = Objects.toString(filters.get(code + "_min"), "").trim();
                String max = Objects.toString(filters.get(code + "_max"), "").trim();
                if (min.isEmpty() && max.isEmpty()) continue;
                try {
                    BigDecimal number = DecimalUtils.parse(value);
                    if (number == null) return false;
                    if (!min.isEmpty() && number.compareTo(new BigDecimal(min)) < 0) return false;
                    if (!max.isEmpty() && number.compareTo(new BigDecimal(max)) > 0) return false;
                } catch (NumberFormatException invalidNumber) {
                    return false;
                }
            } else {
                String filter = Objects.toString(filters.get(code), "");
                if (filter.isEmpty()) continue;
                String actual = Objects.toString(value, "");
                if ("LIKE".equals(field.get("queryMode"))) {
                    if (!actual.toLowerCase(Locale.ROOT).contains(filter.toLowerCase(Locale.ROOT))) return false;
                } else if (!actual.equals(filter)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 一次返回整张资料全部数据块及业务数据（供审核中心弹窗直审 A-01 与调查表组合预览 F-02 使用）。
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> getAllBlocksPreview(Long relUnitGid, String periodKey) {
        Map<String, Object> detail = getMaterialDetail(relUnitGid, null, periodKey, 1, 200);
        Map<String, Object> tmplDef = (Map<String, Object>) detail.get("template");
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        String effPeriod = String.valueOf(detail.get("periodKey"));
        Map<String, Object> blockDataMap = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            blockDataMap.put(bk, loadBlockRows(relUnitGid, b, effPeriod, 1, 500));
        }
        detail.put("allBlocksData", blockDataMap);
        return detail;
    }

    /**
     * 复核并沿用复制版本的当前汇总值与人工调整（F-09）。
     */
    @Transactional
    public Map<String, Object> reviewCopiedAggregation(Long relUnitGid) {
        WriteGuardService.InstanceContext ctx = writeGuard.requireWritable(relUnitGid, "REPORT_FILL", null, null, true);
        Map<String, Object> bState = new LinkedHashMap<>(ctx.getBlockState());
        bState.put("_copiedAggregationReviewed", true);
        bState.put("_copiedAggregationReviewedAt", Instant.now().toString());
        bState.put("_copiedAggregationReviewedBy", UserContext.require().getUsername());
        jdbcTemplate.update(
                "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                JsonUtils.toJson(bState), Timestamp.from(Instant.now()), UserContext.require().getUsername(), relUnitGid);
        auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "COPIED_AGG_REVIEW", String.valueOf(relUnitGid),
                null, null, null, Map.of("reviewed", true), "复核并沿用复制版本当前汇总值及人工调整");
        return Map.of("relUnitGid", relUnitGid, "copiedAggregationReviewed", true);
    }

    /**
     * 分块保存业务数据（F03～F06 / F09 / AT09 / AT22 / AT37 / AT64 / AT67）。
     * 规范值实际变化才递增 DATA_REV；任一受审块实际改数使整表原资格失效并通知上级待更新。
     */
    // @feature fill-workspace @rule AT70
    @Transactional
    public Map<String, Object> saveBlockData(Long relUnitGid, String blockKey, Map<String, Object> req) {
        return saveBlockData(relUnitGid, blockKey, req, true, false);
    }

    /** 取数、汇总、计算及已校验的 Excel 回导共用正常的写入守卫和修订流程。 */
    // @feature fill-workspace @rule AT70
    @Transactional
    public Map<String, Object> saveGeneratedBlockData(Long relUnitGid, String blockKey, Map<String, Object> req) {
        return saveBlockData(relUnitGid, blockKey, req, false, false);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> saveBlockData(Long relUnitGid, String blockKey, Map<String, Object> req,
                                              boolean manualSave, boolean forbidDetailInsert) {
        Integer expectedDataRev = req.get("expectedDataRev") != null ? Integer.parseInt(req.get("expectedDataRev").toString()) : null;
        Integer expectedBindingRev = req.get("expectedBindingRev") != null ? Integer.parseInt(req.get("expectedBindingRev").toString()) : null;
        WriteGuardService.InstanceContext ctx = writeGuard.requireWritable(relUnitGid, "REPORT_FILL", expectedDataRev, expectedBindingRev, manualSave);

        Map<String, Object> tmplDef = templateService.getVersionDetail(ctx.getTmplVersionGid());
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        Map<String, Object> block = blocks.stream()
                .filter(b -> blockKey.equals(b.get("blockKey")))
                .findFirst()
                .orElseThrow(() -> new BizException("CONTEXT_MISMATCH", "数据块不存在于当前采用模板中: " + blockKey));

        String tableType = String.valueOf(block.get("tableType"));
        String storageMode = String.valueOf(block.get("storageMode"));
        if ("QUERY".equals(tableType)) {
            throw new BizException("FORBIDDEN", "查询块为只读视图，禁止写入");
        }

        String periodKey = periodResolver.normalizeForWrite(relUnitGid,
                req.get("periodKey") != null ? req.get("periodKey").toString() : null);
        List<Map<String, Object>> fields = (List<Map<String, Object>>) block.get("fields");
        Map<String, Map<String, Object>> fieldByCode = new LinkedHashMap<>();
        for (Map<String, Object> f : fields) {
            fieldByCode.put(String.valueOf(f.get("fieldCode")), f);
        }

        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        boolean anyChanged = false;
        int upsertedCount = 0;
        int deletedCount = 0;

        List<Map<String, Object>> rows = (List<Map<String, Object>>) req.getOrDefault("rows", List.of());
        List<String> deleteRecordKeys = (List<String>) req.getOrDefault("deleteRecordKeys", List.of());

        // 无相关业务资料恒不得有数据，所有写入路径（人工保存/取数/计算/汇总/回导）统一在落库收口拦截；零变更请求放行（CR-006 4.4）
        if ("NO_BUSINESS".equals(ctx.getBusinessState())
                && (hasIncomingDataValues(rows) || ("DETAIL".equals(tableType) && !rows.isEmpty()))) {
            throw new BizException("FORBIDDEN", "当前资料已声明无相关业务，禁止写入数据；如需填报请先撤销声明");
        }

        if ("DETAIL".equals(tableType) && (forbidDetailInsert
                || (manualSave && block.get("queryConfig") instanceof Map<?, ?> config
                && Boolean.FALSE.equals(config.get("allowManualAdd"))))) {
            deleteRecordKeys = validateExistingDetailRows(relUnitGid, block, periodKey, rows, deleteRecordKeys);
        }

        // 字段类型与物理长度/精度校验（AT37）
        Map<String, Map<String, Object>> itemsByKey = itemsByKey(block);
        List<ValidationIssue> constraintIssues = validateRowConstraints(block, fieldByCode, itemsByKey, rows);
        if (!constraintIssues.isEmpty()) {
            ValidationIssue first = constraintIssues.get(0);
            if ("VALIDATION_ERROR".equals(first.getCode())) {
                throw new BizException("VALIDATION_ERROR", first.getMessage(), constraintIssues);
            }
            throw new BizException("TYPE_CONSTRAINT", "存在超出字段类型或物理约束的值，保存已取消：" + first.getMessage(), constraintIssues);
        }

        // 收集本块 CALC 公式目标格集合（itemKey:fieldCode 或 *:fieldCode），用于服务端防护人工绕过公式覆盖权限
        Set<String> formulaTargets = collectCalcTargets(block, fieldByCode);

        if ("DIMENSION".equals(tableType)) {
            Map<String, Set<String>> changedFieldsByItem = new LinkedHashMap<>();
            Set<String> explicitlyOverriddenCells = new HashSet<>();
            for (Map<String, Object> r : rows) {
                String itemKey = String.valueOf(r.get("itemKey"));
                if (!itemsByKey.isEmpty() && !itemsByKey.containsKey(itemKey)) {
                    // 表4-3 / 表4-16 等预置表或维度表：普通填报不能新增模板外项目（F03 / Q19）
                    throw new BizException("CAPACITY_EXCEEDED", "项目 [" + itemKey + "] 不在当前模板预置项目中，如容量不足请联系管理员发布新版扩容");
                }
                String dimKey = r.get("dimKey") != null ? r.get("dimKey").toString() : "DEFAULT";
                Map<String, Object> itemDef = itemsByKey.get(itemKey);
                Map<String, Object> incomingValues = normalizeRowValues(fieldByCode, itemDef, (Map<String, Object>) r.getOrDefault("values", Map.of()));
                Map<String, Object> incomingStates = new LinkedHashMap<>((Map<String, Object>) r.getOrDefault("valueStates", Map.of()));
                incomingStates.forEach((k, v) -> {
                    if ("MANUAL_OVERRIDE".equals(v)) {
                        explicitlyOverriddenCells.add(itemKey + ":" + k);
                    }
                });

                List<Map<String, Object>> existed = jdbcTemplate.queryForList(
                        "SELECT DIM_DATA_GID, RECORD_KEY, DATA_JSON, VALUE_STATE_JSON, ROW_REV FROM OOS_PC_RPT_DIM_DATA " +
                        "WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND ITEM_KEY = ? AND PERIOD_KEY = ? AND DIM_KEY = ?",
                        relUnitGid, blockKey, itemKey, periodKey, dimKey);
                Map<String, Object> oldDataForGuard = existed.isEmpty() ? Map.of() : JsonUtils.parseMap(existed.get(0).get("DATA_JSON"));
                Map<String, Object> oldStatesForGuard = existed.isEmpty() ? Map.of() : JsonUtils.parseMap(existed.get(0).get("VALUE_STATE_JSON"));

                // 检查公式人工覆盖权限（C11）：仅当本次确实新产生或改写人工覆盖值时才校验菜单权限，
                // 原样回传历史 MANUAL_OVERRIDE 的回显状态不应要求普通填报人具备 OVERRIDE_FORMULA。
                boolean requiresOverrideMenu = incomingStates.entrySet().stream().anyMatch(st -> {
                    if (!"MANUAL_OVERRIDE".equals(st.getValue())) return false;
                    boolean alreadyOverridden = "MANUAL_OVERRIDE".equals(oldStatesForGuard.get(st.getKey()));
                    boolean valueChanged = !isValueEquivalent(oldDataForGuard.get(st.getKey()), incomingValues.get(st.getKey()));
                    return !alreadyOverridden || valueChanged;
                });
                if (requiresOverrideMenu) {
                    authAdapter.requireMenu("OVERRIDE_FORMULA");
                }
                enforceCellWriteProtection(fieldByCode, itemDef, itemKey, oldDataForGuard, oldStatesForGuard, incomingValues, incomingStates, formulaTargets, manualSave);

                if (existed.isEmpty()) {
                    if (!hasIncomingDataValues(List.of(Map.of("values", incomingValues)))) {
                        // 未落库的合成行（默认值/空行）不造空记录，避免 CLEAR_FIELDS 触发 DATA_REV 与待更新（CR-006 4.15）
                        continue;
                    }
                    Map<String, Object> cleanInsertData = filterNonNullValues(incomingValues);
                    Map<String, Object> insertStates = mergeValueStates(null, null, incomingValues, incomingStates,
                            manualSave, Boolean.TRUE.equals(r.get("forceState")));
                    String recKey = "DIM_" + itemKey + "_" + periodKey + "_" + dimKey;
                    jdbcTemplate.update(
                            "INSERT INTO OOS_PC_RPT_DIM_DATA (DIM_DATA_GID, REL_UNIT_GID, BLOCK_KEY, RECORD_KEY, ITEM_KEY, PERIOD_KEY, " +
                            "DIM_KEY, DIMENSION_JSON, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, '{}', ?, ?, '{}', 1, ?, ?, ?, ?)",
                            idGenerator.nextId(), relUnitGid, blockKey, recKey, itemKey, periodKey, dimKey,
                            JsonUtils.toJson(cleanInsertData), JsonUtils.toJson(insertStates), now, user, now, user);
                    changedFieldsByItem.computeIfAbsent(itemKey, k -> new LinkedHashSet<>()).addAll(cleanInsertData.keySet());
                    anyChanged = true;
                    upsertedCount++;
                    auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "DIM_SAVE", recKey, blockKey, null, null, cleanInsertData, "维度填报新增", periodKey);
                } else {
                    Map<String, Object> ex = existed.get(0);
                    Map<String, Object> oldData = JsonUtils.parseMap(ex.get("DATA_JSON"));
                    Map<String, Object> oldStates = JsonUtils.parseMap(ex.get("VALUE_STATE_JSON"));
                    Map<String, Object> mergedData = mergeRowData(oldData, incomingValues);
                    Map<String, Object> mergedStates = mergeValueStates(oldData, oldStates, incomingValues, incomingStates,
                            manualSave, Boolean.TRUE.equals(r.get("forceState")));
                    Set<String> changedFields = new LinkedHashSet<>();
                    for (Map.Entry<String, Object> e : incomingValues.entrySet()) {
                        if (!isValueEquivalent(oldData.get(e.getKey()), e.getValue())) {
                            changedFields.add(e.getKey());
                        }
                    }
                    if (!changedFields.isEmpty()) {
                        changedFieldsByItem.computeIfAbsent(itemKey, k -> new LinkedHashSet<>()).addAll(changedFields);
                        invalidateStaleManualOverrides(block, fieldByCode, itemKey, changedFields, incomingStates, mergedStates);
                    }
                    if (!JsonUtils.toJson(oldData).equals(JsonUtils.toJson(mergedData))
                            || !JsonUtils.toJson(oldStates).equals(JsonUtils.toJson(mergedStates))) {
                        Object expRowRevObj = r.get("expectedRowRev");
                        int updated;
                        if (expRowRevObj != null) {
                            int expRowRev = Integer.parseInt(expRowRevObj.toString());
                            updated = jdbcTemplate.update(
                                    "UPDATE OOS_PC_RPT_DIM_DATA SET DATA_JSON = ?, VALUE_STATE_JSON = ?, ROW_REV = ROW_REV + 1, " +
                                    "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE DIM_DATA_GID = ? AND ROW_REV = ?",
                                    JsonUtils.toJson(mergedData), JsonUtils.toJson(mergedStates), now, user,
                                    ((Number) ex.get("DIM_DATA_GID")).longValue(), expRowRev);
                        } else {
                            updated = jdbcTemplate.update(
                                    "UPDATE OOS_PC_RPT_DIM_DATA SET DATA_JSON = ?, VALUE_STATE_JSON = ?, ROW_REV = ROW_REV + 1, " +
                                    "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE DIM_DATA_GID = ?",
                                    JsonUtils.toJson(mergedData), JsonUtils.toJson(mergedStates), now, user,
                                    ((Number) ex.get("DIM_DATA_GID")).longValue());
                        }
                        if (updated == 0) {
                            throw new BizException("REV_CONFLICT", "行 [" + itemKey + "] 已被其他用户并发修改，请刷新后重试", null, true);
                        }
                        anyChanged = true;
                        upsertedCount++;
                        auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "DIM_SAVE",
                                String.valueOf(ex.get("RECORD_KEY")), blockKey, null, oldData, mergedData, "维度填报修改", periodKey);
                    }
                }
            }
            if (!changedFieldsByItem.isEmpty()) {
                invalidateCrossRowManualOverrides(relUnitGid, block, periodKey, fieldByCode,
                        changedFieldsByItem, explicitlyOverriddenCells, now, user);
            }
        } else if ("DTL_JSON".equals(storageMode)) {
            for (String delKey : deleteRecordKeys) {
                int del = jdbcTemplate.update(
                        "DELETE FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ? AND RECORD_KEY = ?",
                        relUnitGid, blockKey, periodKey, delKey);
                if (del > 0) {
                    anyChanged = true;
                    deletedCount += del;
                    auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "DTL_DELETE", delKey, blockKey, null, null, null, "删除明细行", periodKey);
                }
            }
            Integer maxSort = jdbcTemplate.queryForObject(
                    "SELECT COALESCE(MAX(SORT_NO), 0) FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                    Integer.class, relUnitGid, blockKey, periodKey);
            int sortIdx = (maxSort != null ? maxSort : 0) + 1;
            List<String> recordKeys = rows.stream().map(r -> {
                Object key = r.get("recordKey");
                return key != null && !key.toString().isBlank() ? key.toString() : "REC_" + UUID.randomUUID().toString().substring(0, 12);
            }).toList();
            record DetailRow(long id, String dataJson, String statesJson) {}
            Map<String, DetailRow> existing = new HashMap<>();
            BatchQuery.forEach(jdbcTemplate, """
                    SELECT RECORD_KEY, DTL_DATA_GID, DATA_JSON, VALUE_STATE_JSON FROM OOS_PC_RPT_DTL_DATA
                    WHERE REL_UNIT_GID = :rel AND BLOCK_KEY = :block AND PERIOD_KEY = :period AND RECORD_KEY IN (:ids)
                    """, recordKeys, Map.of("rel", relUnitGid, "block", blockKey, "period", periodKey),
                    rs -> existing.put(rs.getString("RECORD_KEY"), new DetailRow(rs.getLong("DTL_DATA_GID"),
                            rs.getString("DATA_JSON"), rs.getString("VALUE_STATE_JSON"))));
            List<Object[]> inserts = new ArrayList<>();
            Set<String> pendingKeys = new HashSet<>();
            for (int index = 0; index < rows.size(); index++) {
                Map<String, Object> r = rows.get(index);
                String recKey = recordKeys.get(index);
                Map<String, Object> incomingValues = normalizeRowValues(fieldByCode, null, (Map<String, Object>) r.getOrDefault("values", Map.of()));
                Map<String, Object> incomingStates = new LinkedHashMap<>((Map<String, Object>) r.getOrDefault("valueStates", Map.of()));
                boolean forceState = Boolean.TRUE.equals(r.get("forceState"));
                DetailRow row = existing.get(recKey);
                Map<String, Object> oldData = row == null ? Map.of() : JsonUtils.parseMap(row.dataJson());
                Map<String, Object> oldStates = row == null ? Map.of() : JsonUtils.parseMap(row.statesJson());
                if (manualSave) {
                    boolean requiresOverrideMenu = incomingStates.entrySet().stream().anyMatch(st -> {
                        if (!"MANUAL_OVERRIDE".equals(st.getValue())) return false;
                        boolean alreadyOverridden = "MANUAL_OVERRIDE".equals(oldStates.get(st.getKey()));
                        boolean valueChanged = !isValueEquivalent(oldData.get(st.getKey()), incomingValues.get(st.getKey()));
                        return !alreadyOverridden || valueChanged;
                    });
                    if (requiresOverrideMenu) {
                        authAdapter.requireMenu("OVERRIDE_FORMULA");
                    }
                    // 明细块单元格写保护仅在人工保存生效；取数/计算/汇总/回导按各自规则写入（CR-006 4.5）
                    enforceCellWriteProtection(fieldByCode, null, null, oldData, oldStates,
                            incomingValues, incomingStates, formulaTargets, true);
                }
                if (row == null) {
                    if (!hasIncomingDataValues(List.of(Map.of("values", incomingValues)))) {
                        throw new BizException("VALIDATION_ERROR", "明细块新增行至少须填写一个业务字段，禁止插入纯空明细行");
                    }
                    long id = idGenerator.nextId();
                    Map<String, Object> cleanInsertData = filterNonNullValues(incomingValues);
                    Map<String, Object> rowStates = mergeValueStates(null, null, incomingValues, incomingStates, manualSave, forceState);
                    String dataJson = JsonUtils.toJson(cleanInsertData);
                    String statesJson = JsonUtils.toJson(rowStates);
                    inserts.add(new Object[]{id, relUnitGid, blockKey, recKey, periodKey, sortIdx++,
                            dataJson, statesJson, now, user, now, user});
                    existing.put(recKey, new DetailRow(id, dataJson, statesJson));
                    pendingKeys.add(recKey);
                    if (inserts.size() >= 500) {
                        insertDetailRows(inserts);
                        pendingKeys.clear();
                    }
                    anyChanged = true;
                    upsertedCount++;
                    auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "DTL_SAVE", recKey, blockKey, null, null, cleanInsertData, "明细填报新增", periodKey);
                } else {
                    Map<String, Object> merged = mergeRowData(oldData, incomingValues);
                    Map<String, Object> mergedStates = mergeValueStates(oldData, oldStates, incomingValues, incomingStates, manualSave, forceState);
                    String mergedJson = JsonUtils.toJson(merged);
                    String mergedStatesJson = JsonUtils.toJson(mergedStates);
                    if (!JsonUtils.toJson(oldData).equals(mergedJson)
                            || !JsonUtils.toJson(oldStates).equals(mergedStatesJson)) {
                        // 同一请求重复编辑刚新增的行时，先落库以保留逐行乐观锁和审计顺序。
                        if (pendingKeys.contains(recKey)) {
                            insertDetailRows(inserts);
                            pendingKeys.clear();
                        }
                        Object expRowRevObj = r.get("expectedRowRev");
                        int updated;
                        if (expRowRevObj != null) {
                            int expRowRev = Integer.parseInt(expRowRevObj.toString());
                            updated = jdbcTemplate.update(
                                    "UPDATE OOS_PC_RPT_DTL_DATA SET DATA_JSON = ?, VALUE_STATE_JSON = ?, ROW_REV = ROW_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                                    "WHERE DTL_DATA_GID = ? AND ROW_REV = ?",
                                    mergedJson, mergedStatesJson, now, user, row.id(), expRowRev);
                        } else {
                            updated = jdbcTemplate.update(
                                    "UPDATE OOS_PC_RPT_DTL_DATA SET DATA_JSON = ?, VALUE_STATE_JSON = ?, ROW_REV = ROW_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                                    "WHERE DTL_DATA_GID = ?",
                                    mergedJson, mergedStatesJson, now, user, row.id());
                        }
                        if (updated == 0) {
                            throw new BizException("REV_CONFLICT", "明细行 [" + recKey + "] 已被其他用户并发修改，请刷新后重试", null, true);
                        }
                        existing.put(recKey, new DetailRow(row.id(), mergedJson, mergedStatesJson));
                        anyChanged = true;
                        upsertedCount++;
                        auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "DTL_SAVE", recKey, blockKey, null, oldData, merged, "明细填报修改", periodKey);
                    }
                }
            }
            insertDetailRows(inserts);
        } else if ("ENTITY".equals(storageMode)) {
            int[] entityCounts = saveEntityRows(ctx, block, fields, periodKey, rows, deleteRecordKeys, user, now,
                    fieldByCode, formulaTargets, manualSave);
            upsertedCount += entityCounts[0];
            deletedCount += entityCounts[1];
            anyChanged = (upsertedCount > 0 || deletedCount > 0);
        }

        int newDataRev = ctx.getDataRev();
        if (anyChanged) {
            newDataRev = bumpInstanceRevisionAndNotifyParents(ctx, blockKey, periodKey, user, now);
        }
        return Map.of(
                "relUnitGid", relUnitGid,
                "blockKey", blockKey,
                "changed", anyChanged,
                "upsertedCount", upsertedCount,
                "deletedCount", deletedCount,
                "dataRev", newDataRev
        );
    }

    /** 锁定本次修改的已有记录，防止校验后并发删除将更新变成新增。 */
    // @feature fill-workspace @rule AT70
    private List<String> validateExistingDetailRows(Long relUnitGid, Map<String, Object> block, String periodKey,
                                                    List<Map<String, Object>> rows, List<String> deleteKeys) {
        Set<String> editKeys = new HashSet<>();
        for (Map<String, Object> row : rows) {
            Object key = row.get("recordKey");
            if (key == null || key.toString().isBlank()) {
                throw new BizException("VALIDATION_ERROR", "模板已禁止该明细块手动新增明细行");
            }
            editKeys.add(key.toString());
        }
        Set<String> requestedKeys = new TreeSet<>(editKeys);
        deleteKeys.stream().filter(Objects::nonNull).forEach(requestedKeys::add);
        String table = "ENTITY".equals(block.get("storageMode")) ? resolveEntityTable(block) : "OOS_PC_RPT_DTL_DATA";
        Set<String> existing = new HashSet<>();
        BatchQuery.forEach(jdbcTemplate, "SELECT RECORD_KEY FROM " + table +
                        " WHERE REL_UNIT_GID = :rel AND BLOCK_KEY = :block AND PERIOD_KEY = :period" +
                        " AND RECORD_KEY IN (:ids) ORDER BY RECORD_KEY FOR UPDATE",
                requestedKeys, Map.of("rel", relUnitGid, "block", block.get("blockKey"), "period", periodKey),
                rs -> existing.add(rs.getString("RECORD_KEY")));
        // 保存流程先删后写。同一主键既删除又更新，会导致重新插入。
        if (!existing.containsAll(editKeys) || !Collections.disjoint(editKeys, deleteKeys)) {
            throw new BizException("VALIDATION_ERROR", "模板已禁止该明细块手动新增明细行");
        }
        return deleteKeys.stream().filter(existing::contains).toList();
    }

    private void insertDetailRows(List<Object[]> inserts) {
        if (inserts.isEmpty()) return;
        jdbcTemplate.batchUpdate("""
                INSERT INTO OOS_PC_RPT_DTL_DATA (DTL_DATA_GID, REL_UNIT_GID, BLOCK_KEY, RECORD_KEY, PERIOD_KEY, SORT_NO,
                    DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, '{}', 1, ?, ?, ?, ?)
                """, inserts);
        inserts.clear();
    }

    /**
     * 显式声明或取消“无相关业务”（AT65 确认口径：提报必须有数据或显式声明无相关业务）。
     */
    @Transactional
    public Map<String, Object> setBusinessState(Long relUnitGid, String businessState, Integer expectedDataRev) {
        if (!Set.of("HAS_DATA", "NO_BUSINESS").contains(businessState)) {
            throw new BizException("VALIDATION_ERROR", "非法的业务声明状态: " + businessState);
        }
        WriteGuardService.InstanceContext ctx = writeGuard.requireWritable(relUnitGid, "REPORT_FILL", expectedDataRev, null, true);
        if ("NO_BUSINESS".equals(businessState) && hasAnyBusinessData(relUnitGid)) {
            throw new BizException("VALIDATION_ERROR", "当前资料已填报业务数据，不能掩盖已有数据声明无相关业务；请先清空数据或直接提报");
        }
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        int newRev = ctx.getDataRev() + 1;
        int updated = jdbcTemplate.update(
                "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BUSINESS_STATE = ?, DATA_REV = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE REL_UNIT_GID = ? AND DATA_REV = ?",
                businessState, newRev, now, user, relUnitGid, ctx.getDataRev());
        if (updated == 0) {
            throw new BizException("REV_CONFLICT", "数据已被其他用户并发更新，请刷新重试", null, true);
        }
        markDependentParentsStale(relUnitGid, user, now);
        auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "BUSINESS_STATE", String.valueOf(relUnitGid),
                null, null, Map.of("businessState", ctx.getBusinessState()), Map.of("businessState", businessState), "变更无业务声明");
        return Map.of("relUnitGid", relUnitGid, "businessState", businessState, "dataRev", newRev);
    }

    /**
     * 单表冻结与单表解冻（A12 模式 A：纯物理锁，绝不自动作废已办结轮次或改变审批节点与取数资格）。
     */
    @Transactional
    public Map<String, Object> setSingleFreeze(Long relUnitGid, boolean freeze) {
        authAdapter.requireMenu(freeze ? "VERSION_MANAGE" : "REOPEN_FROZEN");
        WriteGuardService.InstanceContext ctx = writeGuard.requireReadable(relUnitGid);
        if (ctx.isQueryOnly()) {
            throw new BizException("FORBIDDEN", "查询类资料仅支持只读查询与导出，不支持冻结或解冻操作");
        }
        // G01/AT66：冻结与解冻属状态办理动作，仍须满足任务有效、范围下发未锁定、资料在编报范围内且绑定可用
        writeGuard.requireTaskAndBindingActive(ctx);
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        if (freeze) {
            jdbcTemplate.update(
                    "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET IS_FROZEN = 1, FREEZE_OVERRIDE = 0, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                    now, user, relUnitGid);
            auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "SINGLE_FREEZE", String.valueOf(relUnitGid),
                    null, null, Map.of("frozen", ctx.isEffectiveFrozen()), Map.of("frozen", true), "单表冻结");
            return Map.of("relUnitGid", relUnitGid, "effectiveFrozen", true, "freezeOverride", false, "processNode", ctx.getProcessNode());
        } else {
            // 纯单表解冻：仅解除物理冻结锁，保留原审批节点与取数资格（已办结表仍保持 COMPLETED 只读）
            jdbcTemplate.update(
                    "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET IS_FROZEN = 0, FREEZE_OVERRIDE = 1, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                    now, user, relUnitGid);
            auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "SINGLE_UNFREEZE", String.valueOf(relUnitGid),
                    null, null, Map.of("frozen", ctx.isEffectiveFrozen(), "processNode", ctx.getProcessNode()),
                    Map.of("frozen", false, "freezeOverride", true, "processNode", ctx.getProcessNode()),
                    "单表解冻（纯物理锁解除，不改变审批节点与取数资格）");
            return Map.of("relUnitGid", relUnitGid, "effectiveFrozen", false, "freezeOverride", true, "processNode", ctx.getProcessNode());
        }
    }

    /**
     * 已办结单表重开（A12 模式 A：高权限独立动作，必填原因，立即作废原办结轮次与取数资格并退回初始填报 DRAFT）。
     */
    @Transactional
    public Map<String, Object> reopenCompleted(Long relUnitGid, String reason) {
        authAdapter.requireMenu("REOPEN_FROZEN");
        if (reason == null || reason.isBlank()) {
            throw new BizException("VALIDATION_ERROR", "已办结单表重开必须填写重开原因");
        }
        WriteGuardService.InstanceContext ctx = writeGuard.requireReadable(relUnitGid);
        if (ctx.isQueryOnly()) {
            throw new BizException("FORBIDDEN", "查询类资料不参与审批流转，不支持已办结重开");
        }
        if (!"COMPLETED".equals(ctx.getProcessNode())) {
            throw new BizException("VALIDATION_ERROR", "仅已办结（COMPLETED）的报表支持“已办结重开”；当前节点为 [" + ctx.getProcessNode() + "]，若被冻结请使用“单表解冻”");
        }
        // G01/AT66：重开会作废历史办结轮次，必须限制在任务有效、范围未锁定且仍在编报范围内的资料上执行
        writeGuard.requireTaskAndBindingActive(ctx);
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        // 1. 原子 CAS 关闭旧办结轮次为 INVALIDATED，并写入 REOPEN_RESET 审批动作保证历史链完整
        int roundUpdated = jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_APPROVAL_ROUND SET ROUND_STATE = 'INVALIDATED', CLOSED_AT = ?, ROUND_REV = ROUND_REV + 1, " +
                "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE ROUND_GID = ? AND ROUND_REV = ? AND PROCESS_NODE = 'COMPLETED'",
                now, now, user, ctx.getCurrentRoundGid(), ctx.getRoundRev());
        if (roundUpdated == 0) {
            throw new BizException("REV_CONFLICT", "审批轮次已被并发变更，请刷新后重试", null, true);
        }

        Map<String, Object> snap = Map.of(
                "tmplVersionGid", ctx.getTmplVersionGid(),
                "bindingRev", ctx.getBindingRev(),
                "dataRev", ctx.getDataRev(),
                "businessState", ctx.getBusinessState()
        );
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_APPROVAL_ACTION (ACTION_GID, ROUND_GID, REL_UNIT_GID, REQUEST_ID, REQUEST_HASH, " +
                "ACTION_TYPE, FROM_NODE, TO_NODE, ACTOR, ACTED_AT, REASON, REVIEWED_SNAPSHOT_JSON, POLICY_SNAPSHOT_JSON) " +
                "VALUES (?, ?, ?, ?, ?, 'REOPEN_RESET', 'COMPLETED', 'DRAFT', ?, ?, ?, ?, '{}')",
                idGenerator.nextId(), ctx.getCurrentRoundGid(), relUnitGid, "REOPEN-" + UUID.randomUUID(),
                JsonUtils.sha256(snap), user, now, reason.trim(), JsonUtils.toJson(snap));

        // 2. 新建下一序号 DRAFT 轮次
        Integer maxNo = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(ROUND_NO), 0) FROM OOS_PC_RPT_APPROVAL_ROUND WHERE REL_UNIT_GID = ?",
                Integer.class, relUnitGid);
        long newRoundGid = idGenerator.nextId();
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_APPROVAL_ROUND (ROUND_GID, REL_UNIT_GID, ROUND_NO, REPORT_BASIS, PROCESS_NODE, " +
                "ROUND_STATE, ROUND_REV, SNAPSHOT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, NULL, 'DRAFT', 'OPEN', 1, '{}', ?, ?, ?, ?)",
                newRoundGid, relUnitGid, (maxNo == null ? 0 : maxNo) + 1, now, user, now, user);

        // 3. 若整版本已冻结则自动附带单表豁免（FREEZE_OVERRIDE=1）以便能继续修改并重提
        int freezeOverride = ctx.isVersionFrozen() ? 1 : 0;
        jdbcTemplate.update(
                "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET IS_FROZEN = 0, FREEZE_OVERRIDE = ?, CURRENT_ROUND_GID = ?, " +
                "REPORT_STATUS = 0, AUDIT_STATUS = 0, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                freezeOverride, newRoundGid, now, user, relUnitGid);

        auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "COMPLETED_REOPEN", String.valueOf(relUnitGid),
                null, null,
                Map.of("oldNode", "COMPLETED", "oldRoundGid", ctx.getCurrentRoundGid()),
                Map.of("newNode", "DRAFT", "newRoundGid", newRoundGid, "freezeOverride", freezeOverride == 1, "reason", reason.trim()),
                "已办结单表重开并退回初始填报：" + reason.trim());

        return Map.of(
                "relUnitGid", relUnitGid,
                "effectiveFrozen", false,
                "freezeOverride", freezeOverride == 1,
                "processNode", "DRAFT",
                "newRoundGid", newRoundGid,
                "reason", reason.trim()
        );
    }

    // @feature fill-workspace @rule AT89
    public boolean hasAnyBusinessData(Long relUnitGid) {
        Integer c1 = jdbcTemplate.queryForObject("SELECT COUNT(1) FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ?", Integer.class, relUnitGid);
        if (c1 != null && c1 > 0) {
            List<String> jsons = jdbcTemplate.queryForList("SELECT DATA_JSON FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ?", String.class, relUnitGid);
            for (String j : jsons) {
                Map<String, Object> m = JsonUtils.parseMap(j);
                for (Object v : m.values()) {
                    if (v != null && !v.toString().isBlank()) return true;
                }
            }
        }
        Integer c2 = jdbcTemplate.queryForObject("SELECT COUNT(1) FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ?", Integer.class, relUnitGid);
        if (c2 != null && c2 > 0) return true;
        // CR-016：实体表清单统一来自实体目录（遍历全部 ENTITY_CATALOG，忽略 IS_ENABLED，避免漏检历史数据）
        for (Map<String, Object> catalog : templateService.listEntityDataCatalogs()) {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM " + catalog.get("table") + " WHERE REL_UNIT_GID = ?", Integer.class, relUnitGid);
            if (count != null && count > 0) return true;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    public int bumpInstanceRevisionAndNotifyParents(WriteGuardService.InstanceContext ctx, String blockKey,
                                                    String periodKey, String user, Timestamp now) {
        // BLOCK_STATE_JSON 为读-改-写结构：先加行锁重读，避免用请求开始时的快照覆盖并发写入的
        // completeness（汇总）、dependencyStale（下级改数）与校验状态
        List<String> lockedStates = jdbcTemplate.queryForList(
                "SELECT BLOCK_STATE_JSON FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ? FOR UPDATE",
                String.class, ctx.getRelUnitGid());
        Map<String, Object> bStates = new LinkedHashMap<>(
                lockedStates.isEmpty() ? ctx.getBlockState() : JsonUtils.parseMap(lockedStates.get(0)));
        String defaultPeriod = periodResolver.defaultPeriod(periodResolver.resolve(ctx.getRelUnitGid()));
        Map<String, Object> bs = new LinkedHashMap<>(
                (Map<String, Object>) PeriodResolver.readBlockState(bStates, blockKey, periodKey, defaultPeriod));
        int bRev = bs.get("dataRev") != null ? Integer.parseInt(bs.get("dataRev").toString()) + 1 : 2;
        bs.put("dataRev", bRev);
        bs.put("fillStatus", "IN_PROGRESS");
        bs.put("validationStatus", "UNKNOWN");
        PeriodResolver.writeBlockState(bStates, blockKey, periodKey, bs, defaultPeriod);

        int newDataRev = ctx.getDataRev() + 1;
        int updated = jdbcTemplate.update(
                "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET DATA_REV = ?, BLOCK_STATE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE REL_UNIT_GID = ? AND DATA_REV = ?",
                newDataRev, JsonUtils.toJson(bStates), now, user, ctx.getRelUnitGid(), ctx.getDataRev()
        );
        if (updated == 0) {
            throw new BizException("REV_CONFLICT", "数据已被其他用户并发更新，请刷新后重试", null, true);
        }
        // AT64：下级改数后，标记曾经汇总引用本实例的上级实例为“待更新”，保留上级原值与已有资格
        markDependentParentsStale(ctx.getRelUnitGid(), user, now);
        return newDataRev;
    }

    @SuppressWarnings("unchecked")
    public void markDependentParentsStale(Long sourceRelUnitGid, String user, Timestamp now) {
        List<Map<String, Object>> parentExecs = jdbcTemplate.queryForList(
                "SELECT DISTINCT e.REL_UNIT_GID, e.BLOCK_KEY FROM OOS_PC_RPT_EXEC_SOURCE es " +
                "JOIN OOS_PC_RPT_EXECUTION e ON es.EXEC_GID = e.EXEC_GID " +
                "WHERE es.SOURCE_REL_UNIT_GID = ? AND e.EXEC_STATE = 'COMMITTED' AND e.REL_UNIT_GID IS NOT NULL",
                sourceRelUnitGid);
        for (Map<String, Object> pe : parentExecs) {
            long parentRelId = ((Number) pe.get("REL_UNIT_GID")).longValue();
            String bk = pe.get("BLOCK_KEY") != null ? pe.get("BLOCK_KEY").toString() : null;
            List<String> bsList = jdbcTemplate.queryForList(
                    "SELECT BLOCK_STATE_JSON FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ? FOR UPDATE",
                    String.class, parentRelId);
            if (bsList.isEmpty()) continue;
            Map<String, Object> bStates = JsonUtils.parseMap(bsList.get(0));
            if (bk != null && bStates.get(bk) instanceof Map<?, ?> m) {
                Map<String, Object> sub = new LinkedHashMap<>((Map<String, Object>) m);
                sub.put("dependencyStale", true);
                bStates.put(bk, sub);
            }
            // CR-010 K15：块状态按块×期间存，标记需同时覆盖该块全部期间键，避免只改旧扁平键导致读不到
            for (Map.Entry<String, Object> entry : new ArrayList<>(bStates.entrySet())) {
                String key = entry.getKey();
                if (bk != null && !key.equals(bk) && !key.startsWith(bk + PeriodResolver.SCOPE_SEPARATOR)) continue;
                if (entry.getValue() instanceof Map<?, ?> m) {
                    Map<String, Object> sub = new LinkedHashMap<>((Map<String, Object>) m);
                    sub.put("dependencyStale", true);
                    bStates.put(key, sub);
                }
            }
            // 注意：不递增上级 DATA_REV，从而严格落实 AT64（保留上级原汇总值、人工调整及已有审批资格）
            jdbcTemplate.update(
                    "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                    JsonUtils.toJson(bStates), now, user, parentRelId);
        }
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> loadBlockRows(Long relUnitGid, Map<String, Object> block, String periodKey, int page, int pageSize) {
        // 旧 TASK_PERIOD 入参按末年别名读取；显式年份期间原样读取，非本年期间自然为空
        if (periodKey == null || periodKey.isBlank() || PeriodResolver.LEGACY_PERIOD_KEY.equalsIgnoreCase(periodKey)) {
            periodKey = periodResolver.defaultPeriod(periodResolver.resolve(relUnitGid));
        }
        String bk = String.valueOf(block.get("blockKey"));
        String tableType = String.valueOf(block.get("tableType"));
        String storageMode = String.valueOf(block.get("storageMode"));
        long offset = Math.max(0L, (long) (Math.max(1, page) - 1) * Math.max(1, pageSize));

        if ("DIMENSION".equals(tableType)) {
            List<Map<String, Object>> items = (List<Map<String, Object>>) block.getOrDefault("items", List.of());
            List<Map<String, Object>> savedRows = jdbcTemplate.queryForList(
                    "SELECT ITEM_KEY, RECORD_KEY, DIM_KEY, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV " +
                    "FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                    relUnitGid, bk, periodKey);
            Map<String, Map<String, Object>> byItem = new HashMap<>();
            for (Map<String, Object> sr : savedRows) {
                byItem.put(String.valueOf(sr.get("ITEM_KEY")), sr);
            }
            List<Map<String, Object>> fields = (List<Map<String, Object>>) block.getOrDefault("fields", List.of());
            Map<String, String> fieldCodeByKey = new HashMap<>();
            for (Map<String, Object> f : fields) {
                if (f.get("fieldKey") != null && f.get("fieldCode") != null) {
                    fieldCodeByKey.put(String.valueOf(f.get("fieldKey")), String.valueOf(f.get("fieldCode")));
                }
            }
            List<Map<String, Object>> merged = new ArrayList<>();
            for (Map<String, Object> it : items) {
                String ik = String.valueOf(it.get("itemKey"));
                Map<String, Object> sr = byItem.get(ik);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("itemKey", ik);
                row.put("itemCode", it.get("itemCode"));
                row.put("itemName", it.get("itemName"));
                row.put("cellConfig", it.get("cellConfig"));
                row.put("recordKey", sr != null ? sr.get("RECORD_KEY") : ("DIM_" + ik + "_" + periodKey + "_DEFAULT"));
                row.put("rowRev", sr != null ? sr.get("ROW_REV") : 0);
                // 显式区分"已落库行"与"模板合成行"，供取数清理动作与保存兜底判定（CR-006 4.15）
                row.put("saved", sr != null);
                Map<String, Object> values = sr != null ? new LinkedHashMap<>(JsonUtils.parseMap(sr.get("DATA_JSON"))) : new LinkedHashMap<>();
                // 若未填值且单元格配置存在非空默认值（如表 4-16 105 行预置文字），回填默认展示值
                if (it.get("cellConfig") instanceof Map<?, ?> ccMap) {
                    for (Map.Entry<?, ?> entry : ccMap.entrySet()) {
                        if (entry.getValue() instanceof Map<?, ?> cfg && cfg.get("defaultValue") != null
                                && !cfg.get("defaultValue").toString().isBlank()) {
                            String rawKey = String.valueOf(entry.getKey());
                            String fc = fieldCodeByKey.getOrDefault(rawKey, rawKey);
                            if (!values.containsKey(fc) || values.get(fc) == null) {
                                values.put(fc, cfg.get("defaultValue"));
                            }
                        }
                    }
                }
                row.put("values", values);
                row.put("valueStates", sr != null ? JsonUtils.parseMap(sr.get("VALUE_STATE_JSON")) : new LinkedHashMap<>());
                row.put("lineage", sr != null ? JsonUtils.parseMap(sr.get("LINEAGE_JSON")) : new LinkedHashMap<>());
                merged.add(row);
            }
            return Map.of("rows", merged, "total", merged.size(), "pageNum", 1, "page", 1, "pageSize", merged.size());
        } else if ("DTL_JSON".equals(storageMode)) {
            Integer total = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                    Integer.class, relUnitGid, bk, periodKey);
            List<Map<String, Object>> rows = jdbcTemplate.query(
                    "SELECT RECORD_KEY, PERIOD_KEY, SORT_NO, DATA_JSON, VALUE_STATE_JSON, LINEAGE_JSON, ROW_REV " +
                    "FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ? " +
                    "ORDER BY SORT_NO, DTL_DATA_GID LIMIT ? OFFSET ?",
                    (rs, i) -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("recordKey", rs.getString("RECORD_KEY"));
                        m.put("periodKey", rs.getString("PERIOD_KEY"));
                        m.put("sortNo", rs.getInt("SORT_NO"));
                        m.put("rowRev", rs.getInt("ROW_REV"));
                        m.put("saved", true);
                        m.put("values", JsonUtils.parseMap(rs.getString("DATA_JSON")));
                        m.put("valueStates", JsonUtils.parseMap(rs.getString("VALUE_STATE_JSON")));
                        m.put("lineage", JsonUtils.parseMap(rs.getString("LINEAGE_JSON")));
                        return m;
                    },
                    relUnitGid, bk, periodKey, pageSize, offset);
            return Map.of("rows", rows, "total", total == null ? 0 : total, "pageNum", page, "page", page, "pageSize", pageSize);
        } else if ("ENTITY".equals(storageMode)) {
            return loadEntityRows(relUnitGid, block, periodKey, page, pageSize);
        }
        return Map.of("rows", List.of(), "total", 0, "pageNum", page, "page", page, "pageSize", pageSize);
    }

    private Map<String, Integer> countBlockRows(Long relUnitGid, List<Map<String, Object>> blocks, String periodKey) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, List<String>> keysByTable = new HashMap<>();
        for (Map<String, Object> block : blocks) {
            String key = String.valueOf(block.get("blockKey"));
            // 维度页签展示全部模板项目，包括尚未填报的行。
            if ("DIMENSION".equals(block.get("tableType"))) {
                counts.put(key, ((List<?>) block.getOrDefault("items", List.of())).size());
                continue;
            }
            counts.put(key, 0);
            String table = switch (String.valueOf(block.get("storageMode"))) {
                case "DTL_JSON" -> "OOS_PC_RPT_DTL_DATA";
                case "ENTITY" -> resolveEntityTable(block);
                default -> null;
            };
            if (table != null) keysByTable.computeIfAbsent(table, k -> new ArrayList<>()).add(key);
        }
        keysByTable.forEach((table, keys) -> BatchQuery.forEach(jdbcTemplate,
                "SELECT BLOCK_KEY, COUNT(1) AS ROW_COUNT FROM " + table +
                " WHERE REL_UNIT_GID = :rel AND PERIOD_KEY = :period AND BLOCK_KEY IN (:ids) GROUP BY BLOCK_KEY",
                keys, Map.of("rel", relUnitGid, "period", periodKey),
                rs -> counts.put(rs.getString("BLOCK_KEY"), rs.getInt("ROW_COUNT"))));
        return counts;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadEntityRows(Long relUnitGid, Map<String, Object> block, String periodKey, int page, int pageSize) {
        String bk = String.valueOf(block.get("blockKey"));
        String table = resolveEntityTable(block);
        long offset = Math.max(0L, (long) (Math.max(1, page) - 1) * Math.max(1, pageSize));
        Integer total = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                Integer.class, relUnitGid, bk, periodKey);
        List<Map<String, Object>> raw = jdbcTemplate.queryForList(
                "SELECT * FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ? ORDER BY CRE_TIME ASC, RECORD_KEY ASC LIMIT ? OFFSET ?",
                relUnitGid, bk, periodKey, pageSize, offset);
        List<Map<String, Object>> fields = (List<Map<String, Object>>) block.get("fields");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> r : raw) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (Map<String, Object> f : fields) {
                String code = String.valueOf(f.get("fieldCode"));
                String col = String.valueOf(f.getOrDefault("storagePath", code)).toUpperCase();
                if (r.containsKey(col)) {
                    values.put(code, r.get(col));
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("recordKey", r.get("RECORD_KEY"));
            m.put("periodKey", r.get("PERIOD_KEY"));
            m.put("rowRev", r.get("ROW_REV"));
            m.put("saved", true);
            m.put("values", values);
            m.put("valueStates", JsonUtils.parseMap(r.get("VALUE_STATE_JSON")));
            m.put("lineage", JsonUtils.parseMap(r.get("LINEAGE_JSON")));
            rows.add(m);
        }
        return Map.of("rows", rows, "total", total == null ? 0 : total, "pageNum", page, "page", page, "pageSize", pageSize);
    }

    /** 按列名忽略大小写读取行值（H2 与大写化的 openGauss 列标签差异）。 */
    private static Object readColumnIgnoreCase(Map<String, Object> row, String column) {
        if (row == null) return null;
        if (row.containsKey(column)) return row.get(column);
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(column)) return e.getValue();
        }
        return null;
    }

    private int[] saveEntityRows(WriteGuardService.InstanceContext ctx, Map<String, Object> block, List<Map<String, Object>> fields,
                                 String periodKey, List<Map<String, Object>> rows, List<String> deleteRecordKeys,
                                 String user, Timestamp now, Map<String, Map<String, Object>> fieldByCode,
                                 Set<String> formulaTargets, boolean manualSave) {
        String bk = String.valueOf(block.get("blockKey"));
        String table = resolveEntityTable(block);
        String pkCol = resolveEntityPk(table);
        int upserted = 0;
        int deleted = 0;

        for (String delKey : deleteRecordKeys) {
            int del = jdbcTemplate.update(
                    "DELETE FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ? AND RECORD_KEY = ?",
                    ctx.getRelUnitGid(), bk, periodKey, delKey);
            if (del > 0) {
                deleted += del;
                auditLogService.record(ctx.getTaskGid(), ctx.getRelUnitGid(), null, "ENTITY_DELETE", delKey, bk, null,
                        Map.of("table", table, "recordKey", delKey), null, "删除实体明细行", periodKey);
            }
        }

        // 获取实体表实际物理列集合与列类型（必须使用 ResultSetExtractor，否则 WHERE 1=0 返回 0 行时 RowCallbackHandler 不会执行）
        Map<String, String> physicalColTypes = jdbcTemplate.query("SELECT * FROM " + table + " WHERE 1=0", rs -> {
            Map<String, String> cols = new LinkedHashMap<>();
            int cc = rs.getMetaData().getColumnCount();
            for (int i = 1; i <= cc; i++) {
                cols.put(rs.getMetaData().getColumnName(i).toUpperCase(), rs.getMetaData().getColumnTypeName(i).toUpperCase());
            }
            return cols;
        });
        if (physicalColTypes == null) {
            physicalColTypes = Map.of();
        }
        Set<String> physicalCols = physicalColTypes.keySet();
        Set<String> sysCols = Set.of("REL_UNIT_GID", "TASK_GID", "TASK_ID", "DATA_VERSION_GID", "RECORD_KEY", "BLOCK_KEY", "PERIOD_KEY",
                "ROW_REV", "VALUE_STATE_JSON", "LINEAGE_JSON", "CRE_TIME", "FOUNDER", "LAST_UP_TIME", "LS_MODIFIER", pkCol);

        for (Map<String, Object> r : rows) {
            String recKey = r.get("recordKey") != null && !r.get("recordKey").toString().isBlank()
                    ? r.get("recordKey").toString() : ("ENT_" + UUID.randomUUID().toString().substring(0, 12));
            Map<String, Object> rawValues = (Map<String, Object>) r.getOrDefault("values", Map.of());
            Map<String, Object> values = normalizeRowValues(fieldByCode, null, rawValues);
            Map<String, Object> incomingStates = new LinkedHashMap<>((Map<String, Object>) r.getOrDefault("valueStates", Map.of()));
            boolean forceState = Boolean.TRUE.equals(r.get("forceState"));

            Map<String, Object> colVals = new LinkedHashMap<>();
            for (Map<String, Object> f : fields) {
                String code = String.valueOf(f.get("fieldCode"));
                if (!values.containsKey(code)) continue;
                String phys = String.valueOf(f.getOrDefault("storagePath", code)).toUpperCase();
                if (sysCols.contains(phys)) continue;
                if (!physicalCols.contains(phys)) {
                    throw new BizException("SCHEMA_MISMATCH",
                            "实体表 [" + table + "] 不存在物理列 [" + phys + "]（字段 " + code + "），已阻止静默丢数，请核对实体目录映射");
                }
                colVals.put(phys, convertEntityColumnValue(f, values.get(code), physicalColTypes.get(phys)));
            }

            List<Map<String, Object>> existed = jdbcTemplate.queryForList(
                    "SELECT * FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ? AND RECORD_KEY = ?",
                    ctx.getRelUnitGid(), bk, periodKey, recKey);
            Map<String, Object> oldData = new LinkedHashMap<>();
            Map<String, Object> oldStates;
            if (!existed.isEmpty()) {
                Map<String, Object> exRow = existed.get(0);
                for (Map<String, Object> f : fields) {
                    String code = String.valueOf(f.get("fieldCode"));
                    String phys = String.valueOf(f.getOrDefault("storagePath", code)).toUpperCase();
                    Object rawOld = readColumnIgnoreCase(exRow, phys);
                    if ("BOOLEAN".equals(cellDataType(f, null)) && rawOld != null) {
                        Boolean parsedOld = tryParseBooleanFlag(rawOld);
                        oldData.put(code, parsedOld != null ? parsedOld : rawOld);
                    } else {
                        oldData.put(code, rawOld);
                    }
                }
                Object oldStatesRaw = readColumnIgnoreCase(exRow, "VALUE_STATE_JSON");
                oldStates = oldStatesRaw == null ? Map.of() : JsonUtils.parseMap(oldStatesRaw);
            } else {
                oldStates = Map.of();
            }
            if (manualSave) {
                boolean requiresOverrideMenu = incomingStates.entrySet().stream().anyMatch(st -> {
                    if (!"MANUAL_OVERRIDE".equals(st.getValue())) return false;
                    boolean alreadyOverridden = "MANUAL_OVERRIDE".equals(oldStates.get(st.getKey()));
                    boolean valueChanged = !sameCellValue(oldData.get(st.getKey()), values.get(st.getKey()));
                    return !alreadyOverridden || valueChanged;
                });
                if (requiresOverrideMenu) {
                    authAdapter.requireMenu("OVERRIDE_FORMULA");
                }
                // 实体块单元格写保护仅在人工保存生效；取数/计算/汇总/回导不受影响（CR-006 4.5）
                enforceCellWriteProtection(fieldByCode, null, null, oldData, oldStates,
                        values, incomingStates, formulaTargets, true);
            }
            if (existed.isEmpty()) {
                if (!hasIncomingDataValues(List.of(Map.of("values", values)))) {
                    throw new BizException("VALIDATION_ERROR", "明细块新增行至少须填写一个业务字段，禁止插入纯空明细行");
                }
                Map<String, Object> rowStates = mergeValueStates(null, null, values, incomingStates, manualSave, forceState);
                Map<String, Object> ins = new LinkedHashMap<>();
                ins.put(pkCol, idGenerator.nextId());
                if (physicalCols.contains("TASK_GID")) ins.put("TASK_GID", ctx.getTaskGid());
                if (physicalCols.contains("TASK_ID")) ins.put("TASK_ID", ctx.getTaskGid());
                if (physicalCols.contains("DATA_VERSION_GID")) ins.put("DATA_VERSION_GID", ctx.getDataVersionGid());
                ins.put("REL_UNIT_GID", ctx.getRelUnitGid());
                ins.put("BLOCK_KEY", bk);
                ins.put("RECORD_KEY", recKey);
                ins.put("PERIOD_KEY", periodKey);
                ins.put("ROW_REV", 1);
                ins.put("VALUE_STATE_JSON", JsonUtils.toJson(rowStates));
                ins.put("LINEAGE_JSON", "{}");
                if (physicalCols.contains("CRE_TIME")) ins.put("CRE_TIME", now);
                if (physicalCols.contains("FOUNDER")) ins.put("FOUNDER", user);
                if (physicalCols.contains("LAST_UP_TIME")) ins.put("LAST_UP_TIME", now);
                if (physicalCols.contains("LS_MODIFIER")) ins.put("LS_MODIFIER", user);
                ins.putAll(colVals);

                List<String> cols = new ArrayList<>(ins.keySet());
                String colSql = String.join(", ", cols);
                String phSql = String.join(", ", Collections.nCopies(cols.size(), "?"));
                jdbcTemplate.update("INSERT INTO " + table + " (" + colSql + ") VALUES (" + phSql + ")",
                        cols.stream().map(ins::get).toArray());
                upserted++;
                auditLogService.record(ctx.getTaskGid(), ctx.getRelUnitGid(), null, "ENTITY_SAVE", recKey, bk, null,
                        null, colVals, "实体明细新增", periodKey);
            } else {
                Map<String, Object> curRow = existed.get(0);
                Map<String, Object> oldSubset = new LinkedHashMap<>();
                boolean rowDiff = false;
                for (Map.Entry<String, Object> e : colVals.entrySet()) {
                    Object ov = readColumnIgnoreCase(curRow, e.getKey());
                    oldSubset.put(e.getKey(), ov);
                    if (!entityValuesEqual(ov, e.getValue())) {
                        rowDiff = true;
                    }
                }
                Map<String, Object> mergedStates = mergeValueStates(oldData, oldStates, values, incomingStates, manualSave, forceState);
                String mergedStatesJson = JsonUtils.toJson(mergedStates);
                boolean statesDiff = !JsonUtils.toJson(oldStates).equals(mergedStatesJson);
                if (!rowDiff && !statesDiff) continue;

                List<String> sets = new ArrayList<>();
                List<Object> params = new ArrayList<>();
                for (Map.Entry<String, Object> e : colVals.entrySet()) {
                    sets.add(e.getKey() + " = ?");
                    params.add(e.getValue());
                }
                if (physicalCols.contains("VALUE_STATE_JSON")) {
                    sets.add("VALUE_STATE_JSON = ?");
                    params.add(mergedStatesJson);
                }
                sets.add("ROW_REV = ROW_REV + 1");
                if (physicalCols.contains("LAST_UP_TIME")) {
                    sets.add("LAST_UP_TIME = ?");
                    params.add(now);
                }
                if (physicalCols.contains("LS_MODIFIER")) {
                    sets.add("LS_MODIFIER = ?");
                    params.add(user);
                }
                params.add(((Number) readColumnIgnoreCase(curRow, pkCol)).longValue());
                String whereClause = " WHERE " + pkCol + " = ?";
                if (r.get("expectedRowRev") != null) {
                    whereClause += " AND ROW_REV = ?";
                    params.add(Integer.parseInt(r.get("expectedRowRev").toString()));
                }
                int updated = jdbcTemplate.update("UPDATE " + table + " SET " + String.join(", ", sets) + whereClause, params.toArray());
                if (updated == 0) {
                    throw new BizException("REV_CONFLICT", "实体明细行 [" + recKey + "] 已被其他用户并发修改，请刷新后重试", null, true);
                }
                upserted++;
                auditLogService.record(ctx.getTaskGid(), ctx.getRelUnitGid(), null, "ENTITY_SAVE", recKey, bk, null,
                        oldSubset, colVals, "实体明细修改", periodKey);
            }
        }
        return new int[]{upserted, deleted};
    }

    private boolean entityValuesEqual(Object a, Object b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        if (a instanceof Number && b instanceof Number) {
            java.math.BigDecimal da = DecimalUtils.parse(a);
            java.math.BigDecimal db = DecimalUtils.parse(b);
            return da != null && db != null && da.compareTo(db) == 0;
        }
        return String.valueOf(a).equals(String.valueOf(b));
    }

    // @feature fill-workspace @rule AT89
    /**
     * CR-016：实体块 → 物理表改为读目录 IMPLEMENTATION_REF。
     * <p>校验表名格式、information_schema 存在性与 IS_ENABLED=1；目录行缺失时保留 8001~8003
     * 与 businessType 兜底以兼容历史块。目录被禁用时直接报错，不再静默回退。
     */
    public String resolveEntityTable(Map<String, Object> block) {
        Object resGidObj = block.get("resourceGid");
        if (resGidObj != null && !resGidObj.toString().isBlank()) {
            long gid = Long.parseLong(resGidObj.toString());
            Map<String, Object> catalog = templateService.findEntityCatalogByGid(gid);
            if (catalog != null) {
                if (!Boolean.TRUE.equals(catalog.get("enabled"))) {
                    throw new BizException("ENTITY_CATALOG_DISABLED",
                            "实体目录 [" + gid + "] 已禁用（IS_ENABLED=0），该数据块不可填报、保存或发布");
                }
                return requireEntityTable(String.valueOf(catalog.get("table")));
            }
            String legacy = legacyEntityTableByGid(gid);
            if (legacy != null) return requireEntityTable(legacy);
        }
        String bt = String.valueOf(block.getOrDefault("businessType", ""));
        String legacy = legacyEntityTableByBusinessType(bt);
        if (legacy != null) return requireEntityTable(legacy);
        throw new BizException("CONTEXT_MISMATCH", "无法识别实体数据块对应的物理表，请检查 resourceGid/businessType 配置: " + bt);
    }

    /** 表名格式 + information_schema 存在性校验，拒绝任何非目录登记的物理表。 */
    private String requireEntityTable(String table) {
        String normalized = table == null ? "" : table.trim().toUpperCase(Locale.ROOT);
        if (!ENTITY_TABLE_RE.matcher(normalized).matches()) {
            throw new BizException("CONTEXT_MISMATCH", "实体目录表名不合法: " + table);
        }
        Integer exists = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM INFORMATION_SCHEMA.COLUMNS WHERE LOWER(TABLE_NAME) = LOWER(?)",
                Integer.class, normalized);
        if (exists == null || exists == 0) {
            throw new BizException("CONTEXT_MISMATCH", "实体物理表不存在: " + normalized);
        }
        return normalized;
    }

    private static String legacyEntityTableByGid(long gid) {
        if (gid == 8001L) return "OOS_PC_ACCOUNT_ENTITY_REL";
        if (gid == 8002L) return "OOS_PC_SPEC_ASSET_CARD";
        if (gid == 8003L) return "OOS_PC_AUDIT_SPEC_CERTS";
        return null;
    }

    private static String legacyEntityTableByBusinessType(String businessType) {
        String bt = businessType == null ? "" : businessType.trim();
        if ("ACCOUNT_ENTITY".equalsIgnoreCase(bt)) return "OOS_PC_ACCOUNT_ENTITY_REL";
        if ("SPECIAL_ASSET".equalsIgnoreCase(bt)) return "OOS_PC_SPEC_ASSET_CARD";
        if ("SPECIAL_VOUCHER".equalsIgnoreCase(bt)) return "OOS_PC_AUDIT_SPEC_CERTS";
        return null;
    }

    // @feature fill-workspace @rule AT89
    /** CR-016：实体主键从目录 CONTRACT_JSON.pk 读取，未登记则报明确错误。 */
    public String resolveEntityPk(String table) {
        Map<String, Object> catalog = templateService.findEntityCatalogByTable(table);
        Object pk = catalog == null ? null : catalog.get("pk");
        if (pk == null || String.valueOf(pk).isBlank()) {
            throw new BizException("CONTEXT_MISMATCH",
                    "实体表 [" + table + "] 未登记实体目录或目录缺少主键 pk，无法定位物理主键");
        }
        return String.valueOf(pk).trim().toUpperCase(Locale.ROOT);
    }

    private Object convertEntityColumnValue(Map<String, Object> field, Object raw, String columnTypeName) {
        if (raw == null || raw.toString().isBlank()) return null;
        String type = String.valueOf(field.getOrDefault("dataType", "TEXT"));
        if ("NUMBER".equals(type)) return DecimalUtils.parse(raw);
        if ("BOOLEAN".equals(type)) {
            // CR-012：布尔统一按“1 是 / 0 否”落库；字符型物理列存 '1'/'0'，数值型存 1/0
            boolean yes = parseBooleanFlag(raw);
            boolean characterColumn = columnTypeName != null
                    && (columnTypeName.contains("CHAR") || columnTypeName.contains("TEXT") || columnTypeName.contains("CLOB"));
            if (characterColumn) return yes ? "1" : "0";
            return yes ? 1 : 0;
        }
        return raw.toString();
    }

    /** 布尔入参兼容 true/false、1/0、是/否（无法识别的非空输入返回 null，由约束校验拦截，避免静默转 false）。 */
    private static Boolean tryParseBooleanFlag(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Boolean b) return b;
        if (raw instanceof Number n) {
            BigDecimal bd = parseQuietly(n);
            if (bd == null) return null;
            if (bd.compareTo(BigDecimal.ONE) == 0) return Boolean.TRUE;
            if (bd.compareTo(BigDecimal.ZERO) == 0) return Boolean.FALSE;
            return null;
        }
        String s = raw.toString().trim();
        if (s.isEmpty()) return null;
        if ("1".equals(s) || "true".equalsIgnoreCase(s) || "是".equals(s)) return Boolean.TRUE;
        if ("0".equals(s) || "false".equalsIgnoreCase(s) || "否".equals(s)) return Boolean.FALSE;
        return null;
    }

    /** 布尔入参兼容 true/false、1/0、是/否（前端下拉提交 true/false，目录口径按 1 是 0 否）。 */
    private static boolean parseBooleanFlag(Object raw) {
        Boolean parsed = tryParseBooleanFlag(raw);
        if (parsed != null) return parsed;
        throw new BizException("VALIDATION_ERROR", "布尔值不合法（支持 true/false、1/0、是/否）: " + raw);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Map<String, Object>> itemsByKey(Map<String, Object> block) {
        Map<String, Map<String, Object>> indexed = new HashMap<>();
        for (Map<String, Object> item : (List<Map<String, Object>>) block.getOrDefault("items", List.of())) {
            indexed.put(String.valueOf(item.get("itemKey")), item);
        }
        return indexed;
    }

    /** A dimension item can explicitly store text (e.g. a place name) in a numeric column. */
    public static Map<String, Object> cellConfigOf(Map<String, Object> field, Map<String, Object> item) {
        if (item != null && item.get("cellConfig") instanceof Map<?, ?> config) {
            Object cell = config.get(field.get("fieldKey"));
            if (cell == null) cell = config.get(field.get("fieldCode"));
            if (cell instanceof Map<?, ?> cfg) {
                Map<String, Object> res = new LinkedHashMap<>();
                cfg.forEach((k, v) -> res.put(String.valueOf(k), v));
                return res;
            }
        }
        return Map.of();
    }

    public static String cellDataType(Map<String, Object> field, Map<String, Object> item) {
        Map<String, Object> cfg = cellConfigOf(field, item);
        if (cfg.get("dataType") != null && !cfg.get("dataType").toString().isBlank()) {
            return cfg.get("dataType").toString();
        }
        return String.valueOf(field.getOrDefault("dataType", "TEXT"));
    }

    private Map<String, Object> normalizeRowValues(Map<String, Map<String, Object>> fieldByCode,
                                                   Map<String, Object> item, Map<String, Object> raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : raw.entrySet()) {
            Map<String, Object> f = fieldByCode.get(e.getKey());
            if (f == null) continue;
            Object v = e.getValue();
            if (v == null || (v instanceof String s && s.isBlank())) {
                out.put(e.getKey(), null);
                continue;
            }
            String dt = cellDataType(f, item);
            if ("NUMBER".equals(dt)) {
                out.put(e.getKey(), DecimalUtils.toCanonicalString(DecimalUtils.parse(v)));
            } else if ("BOOLEAN".equals(dt)) {
                Boolean parsed = tryParseBooleanFlag(v);
                out.put(e.getKey(), parsed != null ? parsed : v.toString());
            } else {
                out.put(e.getKey(), v.toString());
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<ValidationIssue> validateRowConstraints(Map<String, Object> block,
                                                         Map<String, Map<String, Object>> fieldByCode,
                                                         Map<String, Map<String, Object>> itemsByKey,
                                                         List<Map<String, Object>> rows) {
        List<ValidationIssue> issues = new ArrayList<>();
        String bk = String.valueOf(block.get("blockKey"));
        for (Map<String, Object> r : rows) {
            Map<String, Object> item = itemsByKey.get(r.get("itemKey"));
            String recId = r.get("itemKey") != null ? r.get("itemKey").toString() : String.valueOf(r.getOrDefault("recordKey", ""));
            Map<String, Object> vals = (Map<String, Object>) r.getOrDefault("values", Map.of());
            for (Map.Entry<String, Object> e : vals.entrySet()) {
                Map<String, Object> f = fieldByCode.get(e.getKey());
                if (f == null || e.getValue() == null || e.getValue().toString().isBlank()) continue;
                String dt = cellDataType(f, item);
                if ("NUMBER".equals(dt)) {
                    try {
                        BigDecimal bd = DecimalUtils.parse(e.getValue());
                        Integer prec = f.get("precision") != null ? Integer.valueOf(f.get("precision").toString()) : null;
                        Integer scale = f.get("scale") != null ? Integer.valueOf(f.get("scale").toString())
                                : (f.get("saveScale") != null ? Integer.valueOf(f.get("saveScale").toString()) : null);
                        if (DecimalUtils.exceedsConstraint(bd, prec, scale)) {
                            issues.add(ValidationIssue.builder().severity("BLOCKING").code("TYPE_CONSTRAINT")
                                    .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(f.get("fieldKey")))
                                    .message("字段 [" + f.get("fieldName") + "] 数值超出位数或保存精度限制: " + e.getValue()).build());
                        }
                    } catch (Exception ex) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("TYPE_CONSTRAINT")
                                .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(f.get("fieldKey")))
                                .message("字段 [" + f.get("fieldName") + "] 必须为合法数字: " + e.getValue() + " (" + ex.getClass().getSimpleName() + ":" + ex.getMessage() + ")").build());
                    }
                } else if ("TEXT".equals(dt) && f.get("maxLength") != null) {
                    int maxLen = Integer.parseInt(f.get("maxLength").toString());
                    if (e.getValue().toString().length() > maxLen) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("TYPE_CONSTRAINT")
                                .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(f.get("fieldKey")))
                                .message("字段 [" + f.get("fieldName") + "] 长度超出上限 " + maxLen).build());
                    }
                } else if ("DATE".equals(dt)) {
                    String s = e.getValue().toString().trim();
                    if (!isValidDateText(s)) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("TYPE_CONSTRAINT")
                                .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(f.get("fieldKey")))
                                .message("字段 [" + f.get("fieldName") + "] 日期格式不合法（支持 yyyy-MM-dd / yyyy-MM / yyyy）: " + s).build());
                    }
                } else if ("BOOLEAN".equals(dt)) {
                    if (tryParseBooleanFlag(e.getValue()) == null) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("VALIDATION_ERROR")
                                .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(f.get("fieldKey")))
                                .message("字段 [" + f.get("fieldName") + "] 布尔值不合法（支持 true/false、1/0、是/否）: " + e.getValue()).build());
                    }
                } else if ("ENUM".equals(dt)) {
                    String enumCode = cellEnumCode(f, item);
                    if (!enumCode.isBlank()) {
                        Set<String> allowed = loadAllowedEnumValues(enumCode);
                        String s = e.getValue().toString().trim();
                        if (!allowed.isEmpty() && !allowed.contains(s)) {
                            issues.add(ValidationIssue.builder().severity("BLOCKING").code("TYPE_CONSTRAINT")
                                    .blockKey(bk).recordKey(recId).fieldKey(String.valueOf(f.get("fieldKey")))
                                    .message("字段 [" + f.get("fieldName") + "] 值 [" + s + "] 不在枚举字典 [" + enumCode + "] 允许范围内").build());
                        }
                    }
                }
            }
        }
        return issues;
    }

    private static final java.util.regex.Pattern EXPR_IDENT_PATTERN = java.util.regex.Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    /** 过滤新增行中的 null 键值，避免原无值字段落库为显式 null 键。 */
    private static Map<String, Object> filterNonNullValues(Map<String, Object> incomingValues) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (incomingValues == null) return out;
        for (Map.Entry<String, Object> e : incomingValues.entrySet()) {
            if (e.getValue() != null) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /** 合并已有行数据：原无该键（或原已为 null）且新值为 null 时不新增 null 键，仅对已有非空值置 null 清空。 */
    private static Map<String, Object> mergeRowData(Map<String, Object> oldData, Map<String, Object> incomingValues) {
        Map<String, Object> merged = oldData == null ? new LinkedHashMap<>() : new LinkedHashMap<>(oldData);
        if (incomingValues == null) return merged;
        for (Map.Entry<String, Object> e : incomingValues.entrySet()) {
            String key = e.getKey();
            Object newVal = e.getValue();
            if (newVal == null) {
                Object oldVal = merged.get(key);
                if (oldVal != null && !(oldVal instanceof String s && s.isBlank())) {
                    merged.put(key, null);
                }
            } else {
                merged.put(key, newVal);
            }
        }
        return merged;
    }

    /**
     * 合并单行字段值状态（DIMENSION / DTL_JSON / ENTITY 共用）。
     */
    // @feature fill-workspace @rule AT09
    private Map<String, Object> mergeValueStates(Map<String, Object> oldData,
                                                 Map<String, Object> oldStates,
                                                 Map<String, Object> incomingValues,
                                                 Map<String, Object> incomingStates,
                                                 boolean manualSave) {
        return mergeValueStates(oldData, oldStates, incomingValues, incomingStates, manualSave, false);
    }

    private Map<String, Object> mergeValueStates(Map<String, Object> oldData,
                                                 Map<String, Object> oldStates,
                                                 Map<String, Object> incomingValues,
                                                 Map<String, Object> incomingStates,
                                                 boolean manualSave,
                                                 boolean forceState) {
        Map<String, Object> mergedStates = oldStates == null ? new LinkedHashMap<>() : new LinkedHashMap<>(oldStates);
        if (incomingValues == null) return mergedStates;
        boolean isNewRow = oldData == null;
        Map<String, Object> safeOld = oldData == null ? Map.of() : oldData;
        Map<String, Object> safeIncomingStates = incomingStates == null ? Map.of() : incomingStates;

        for (Map.Entry<String, Object> e : incomingValues.entrySet()) {
            String key = e.getKey();
            Object newVal = e.getValue();
            Object oldVal = safeOld.get(key);
            boolean hadOldVal = oldVal != null && !(oldVal instanceof String s && s.isBlank());
            boolean changed = isNewRow ? (newVal != null) : !isValueEquivalent(oldVal, newVal);

            if (newVal == null) {
                if (!isNewRow && hadOldVal) {
                    mergedStates.put(key, "CLEARED");
                }
                continue;
            }

            if (safeIncomingStates.containsKey(key) && safeIncomingStates.get(key) != null) {
                String incomingState = String.valueOf(safeIncomingStates.get(key));
                // A10/T07：系统来源（取数/计算/汇总）实际改数才刷新状态；值未变时保留原状态，
                // 避免同值取数把 MANUAL/MANUAL_OVERRIDE 抹成 FETCHED 并因状态差异递增 DATA_REV、作废取数资格
                boolean systemState = Set.of("FETCHED", "CALCULATED", "AGGREGATED").contains(incomingState);
                if (isNewRow || changed || forceState || !systemState || mergedStates.get(key) == null) {
                    mergedStates.put(key, incomingState);
                }
            } else if (isNewRow || changed) {
                mergedStates.put(key, manualSave ? "MANUAL" : "FETCHED");
            }
        }
        return mergedStates;
    }

    /**
     * 比较新旧单元格值是否等价：均可解析为数字时按 {@link BigDecimal#compareTo} 比较，
     * 避免 JSON 反序列化类型差异（如 {@code Integer(100)} 与 {@code "100.00"}）误判为已变更。
     */
    private boolean isValueEquivalent(Object oldVal, Object newVal) {
        if (Objects.equals(oldVal, newVal)) return true;
        if (oldVal == null || newVal == null) return false;
        try {
            BigDecimal oldNum = DecimalUtils.parse(oldVal);
            BigDecimal newNum = DecimalUtils.parse(newVal);
            if (oldNum != null && newNum != null) {
                return oldNum.compareTo(newNum) == 0;
            }
        } catch (NumberFormatException ignored) {
            // 非数值文本按字符串比较
        }
        return Objects.equals(oldVal.toString(), newVal.toString());
    }

    /**
     * 清除本行因上游输入字段变更而过期的 {@code MANUAL_OVERRIDE} 标记（C11 / AT09）。
     * <p>
     * 仅清除状态标记而不直接清空原值，以便后续公式重算能够覆盖过期人工值；
     * 采用固定点迭代沿本行公式链（如 {@code A -> B -> C}）传递扩散；
     * 若本次保存同时显式提交了目标列的 {@code MANUAL_OVERRIDE}，则尊重本次人工覆写不予清除。
     */
    // @feature fill-workspace @rule AT09
    @SuppressWarnings("unchecked")
    private void invalidateStaleManualOverrides(Map<String, Object> block,
                                                Map<String, Map<String, Object>> fieldByCode,
                                                String itemKey,
                                                Set<String> changedFields,
                                                Map<String, Object> incomingStates,
                                                Map<String, Object> mergedStates) {
        String currentBlockKey = String.valueOf(block.getOrDefault("blockKey", ""));
        Map<String, String> codeByKey = new HashMap<>();
        fieldByCode.forEach((fc, f) -> codeByKey.put(String.valueOf(f.get("fieldKey")), fc));
        List<Map<String, Object>> rules = (List<Map<String, Object>>) block.getOrDefault("rules", List.of());

        Set<String> affectedFields = new LinkedHashSet<>(changedFields);
        boolean expanded = true;
        while (expanded) {
            expanded = false;
            for (Map<String, Object> rule : rules) {
                if (!"CALC".equals(rule.get("rulePurpose"))) continue;
                Map<String, Object> target = (Map<String, Object>) rule.get("target");
                if (target == null) continue;
                String tgtItem = target.get("itemKey") != null && !target.get("itemKey").toString().isBlank()
                        ? target.get("itemKey").toString() : "*";
                if (!"*".equals(tgtItem) && !"CURRENT".equals(tgtItem) && !itemKey.equals(tgtItem)) continue;
                String tgtFk = target.get("fieldKey") != null ? target.get("fieldKey").toString() : "";
                String tgtFc = target.get("fieldCode") != null ? target.get("fieldCode").toString() : codeByKey.getOrDefault(tgtFk, tgtFk);
                if (tgtFc.isBlank()) continue;

                Set<String> inputFields = new HashSet<>();
                collectRuleInputFields((Map<String, Object>) rule.get("expression"), currentBlockKey, codeByKey, fieldByCode, inputFields);
                boolean hit = false;
                for (String aff : affectedFields) {
                    if (!aff.equals(tgtFc) && inputFields.contains(aff)) {
                        hit = true;
                        break;
                    }
                }
                if (!hit) continue;
                if (affectedFields.add(tgtFc)) {
                    expanded = true;
                }
                if ("MANUAL_OVERRIDE".equals(mergedStates.get(tgtFc))
                        && !"MANUAL_OVERRIDE".equals(incomingStates.get(tgtFc))) {
                    mergedStates.remove(tgtFc);
                }
            }
        }
    }

    /**
     * 处理同块内跨行汇总/跨行引用公式的 {@code MANUAL_OVERRIDE} 失效联动（AT09 核心场景：修改明细项后清除合计行的人工覆盖）。
     */
    // @feature fill-workspace @rule AT09
    @SuppressWarnings("unchecked")
    private void invalidateCrossRowManualOverrides(Long relUnitGid,
                                                   Map<String, Object> block,
                                                   String periodKey,
                                                   Map<String, Map<String, Object>> fieldByCode,
                                                   Map<String, Set<String>> changedFieldsByItem,
                                                   Set<String> explicitlyOverriddenCells,
                                                   Timestamp now,
                                                   String user) {
        String currentBlockKey = String.valueOf(block.getOrDefault("blockKey", ""));
        Map<String, String> codeByKey = new HashMap<>();
        fieldByCode.forEach((fc, f) -> codeByKey.put(String.valueOf(f.get("fieldKey")), fc));
        List<Map<String, Object>> rules = (List<Map<String, Object>>) block.getOrDefault("rules", List.of());

        Map<String, Set<String>> fieldsToInvalidateByItem = new LinkedHashMap<>();
        for (Map<String, Object> rule : rules) {
            if (!"CALC".equals(rule.get("rulePurpose"))) continue;
            Map<String, Object> target = (Map<String, Object>) rule.get("target");
            if (target == null) continue;
            String tgtItem = target.get("itemKey") != null && !target.get("itemKey").toString().isBlank()
                    ? target.get("itemKey").toString() : "*";
            if ("*".equals(tgtItem) || "CURRENT".equals(tgtItem)) continue;
            String tgtFk = target.get("fieldKey") != null ? target.get("fieldKey").toString() : "";
            String tgtFc = target.get("fieldCode") != null ? target.get("fieldCode").toString() : codeByKey.getOrDefault(tgtFk, tgtFk);
            if (tgtFc.isBlank() || explicitlyOverriddenCells.contains(tgtItem + ":" + tgtFc)) continue;

            if (isRuleAffectedByCrossRowChanges((Map<String, Object>) rule.get("expression"), currentBlockKey,
                    tgtItem, codeByKey, fieldByCode, changedFieldsByItem)) {
                fieldsToInvalidateByItem.computeIfAbsent(tgtItem, k -> new LinkedHashSet<>()).add(tgtFc);
            }
        }
        if (fieldsToInvalidateByItem.isEmpty()) return;

        for (Map.Entry<String, Set<String>> entry : fieldsToInvalidateByItem.entrySet()) {
            String tgtItem = entry.getKey();
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT DIM_DATA_GID, VALUE_STATE_JSON FROM OOS_PC_RPT_DIM_DATA " +
                    "WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND ITEM_KEY = ? AND PERIOD_KEY = ?",
                    relUnitGid, currentBlockKey, tgtItem, periodKey);
            for (Map<String, Object> row : rows) {
                Map<String, Object> states = new LinkedHashMap<>(JsonUtils.parseMap(row.get("VALUE_STATE_JSON")));
                boolean modified = false;
                for (String fc : entry.getValue()) {
                    if ("MANUAL_OVERRIDE".equals(states.get(fc))) {
                        states.remove(fc);
                        modified = true;
                    }
                }
                if (modified) {
                    jdbcTemplate.update(
                            "UPDATE OOS_PC_RPT_DIM_DATA SET VALUE_STATE_JSON = ?, ROW_REV = ROW_REV + 1, " +
                            "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE DIM_DATA_GID = ?",
                            JsonUtils.toJson(states), now, user, ((Number) row.get("DIM_DATA_GID")).longValue());
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private boolean isRuleAffectedByCrossRowChanges(Map<String, Object> expr,
                                                    String currentBlockKey,
                                                    String tgtItem,
                                                    Map<String, String> codeByKey,
                                                    Map<String, Map<String, Object>> fieldByCode,
                                                    Map<String, Set<String>> changedFieldsByItem) {
        if (expr == null) return false;
        String type = String.valueOf(expr.getOrDefault("type", ""));
        if ("AGG_RANGE".equals(type)) {
            String fk = expr.get("fieldKey") != null ? expr.get("fieldKey").toString() : "";
            String fc = expr.get("fieldCode") != null ? expr.get("fieldCode").toString() : codeByKey.getOrDefault(fk, fk);
            Set<String> srcItems = new HashSet<>();
            if (expr.get("itemKeys") instanceof List<?> iks) {
                iks.forEach(o -> srcItems.add(String.valueOf(o)));
            }
            for (Map.Entry<String, Set<String>> ce : changedFieldsByItem.entrySet()) {
                if (ce.getKey().equals(tgtItem)) continue;
                if ((srcItems.isEmpty() || srcItems.contains(ce.getKey())) && ce.getValue().contains(fc)) {
                    return true;
                }
            }
            return false;
        } else if ("FIELD_REF".equals(type)) {
            Object bk = expr.get("blockKey");
            if (bk != null && !bk.toString().isBlank() && !currentBlockKey.equals(bk.toString())) return false;
            String refItem = expr.get("itemKey") != null ? expr.get("itemKey").toString() : "";
            if (refItem.isBlank() || "CURRENT".equals(refItem) || "*".equals(refItem) || refItem.equals(tgtItem)) return false;
            String fk = expr.get("fieldKey") != null ? expr.get("fieldKey").toString() : "";
            String fc = expr.get("fieldCode") != null ? expr.get("fieldCode").toString() : codeByKey.getOrDefault(fk, fk);
            return changedFieldsByItem.getOrDefault(refItem, Set.of()).contains(fc);
        } else if ("BIN_OP".equals(type)) {
            return isRuleAffectedByCrossRowChanges((Map<String, Object>) expr.get("left"), currentBlockKey, tgtItem, codeByKey, fieldByCode, changedFieldsByItem)
                    || isRuleAffectedByCrossRowChanges((Map<String, Object>) expr.get("right"), currentBlockKey, tgtItem, codeByKey, fieldByCode, changedFieldsByItem);
        } else if ("FUNC".equals(type) && expr.get("args") instanceof List<?> args) {
            for (Object a : args) {
                if (a instanceof Map<?, ?> m && isRuleAffectedByCrossRowChanges((Map<String, Object>) m, currentBlockKey, tgtItem, codeByKey, fieldByCode, changedFieldsByItem)) {
                    return true;
                }
            }
            return false;
        } else if ("EXPR_TEXT".equals(type) && expr.get("sources") instanceof List<?> sources) {
            for (Object s : sources) {
                if (!(s instanceof Map<?, ?> sm)) continue;
                String srcKind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
                if ("EXTERNAL_TEMPLATE".equals(srcKind) || ("OTHER_BLOCK".equals(srcKind)
                        && sm.get("sourceBlockKey") != null && !currentBlockKey.equals(sm.get("sourceBlockKey").toString()))) {
                    continue;
                }
                String fk = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
                String fc = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : codeByKey.getOrDefault(fk, fk);
                Set<String> srcItems = new HashSet<>();
                if (sm.get("itemKeys") instanceof List<?> iks) {
                    iks.forEach(o -> srcItems.add(String.valueOf(o)));
                }
                if ("RECORD_SET".equals(srcKind) || !srcItems.isEmpty()) {
                    for (Map.Entry<String, Set<String>> ce : changedFieldsByItem.entrySet()) {
                        if (ce.getKey().equals(tgtItem)) continue;
                        if ((srcItems.isEmpty() || srcItems.contains(ce.getKey())) && ce.getValue().contains(fc)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * 递归提取本块计算规则表达式直接引用的本块字段编码（兼容 FIELD_REF / BIN_OP / FUNC / EXPR_TEXT 四种 AST 形态，过滤跨块引用）。
     */
    @SuppressWarnings("unchecked")
    private void collectRuleInputFields(Map<String, Object> expr,
                                        String currentBlockKey,
                                        Map<String, String> codeByKey,
                                        Map<String, Map<String, Object>> fieldByCode,
                                        Set<String> out) {
        if (expr == null) return;
        String type = String.valueOf(expr.getOrDefault("type", ""));
        if ("FIELD_REF".equals(type)) {
            Object bk = expr.get("blockKey");
            if (bk != null && !bk.toString().isBlank() && !currentBlockKey.equals(bk.toString())) return;
            String fk = expr.get("fieldKey") != null ? expr.get("fieldKey").toString() : "";
            String fc = expr.get("fieldCode") != null ? expr.get("fieldCode").toString() : codeByKey.getOrDefault(fk, fk);
            if (!fc.isBlank()) out.add(fc);
        } else if ("BIN_OP".equals(type)) {
            collectRuleInputFields((Map<String, Object>) expr.get("left"), currentBlockKey, codeByKey, fieldByCode, out);
            collectRuleInputFields((Map<String, Object>) expr.get("right"), currentBlockKey, codeByKey, fieldByCode, out);
        } else if ("FUNC".equals(type) && expr.get("args") instanceof List<?> args) {
            for (Object a : args) {
                if (a instanceof Map<?, ?> m) {
                    collectRuleInputFields((Map<String, Object>) m, currentBlockKey, codeByKey, fieldByCode, out);
                }
            }
        } else if ("EXPR_TEXT".equals(type)) {
            if (expr.get("sources") instanceof List<?> sources) {
                for (Object s : sources) {
                    if (s instanceof Map<?, ?> sm) {
                        String srcKind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
                        if ("EXTERNAL_TEMPLATE".equals(srcKind)) continue;
                        if ("OTHER_BLOCK".equals(srcKind) && sm.get("sourceBlockKey") != null
                                && !currentBlockKey.equals(sm.get("sourceBlockKey").toString())) {
                            continue;
                        }
                        String fk = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
                        String fc = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : codeByKey.getOrDefault(fk, fk);
                        if (!fc.isBlank()) out.add(fc);
                    }
                }
            }
            if (expr.get("text") != null) {
                var matcher = EXPR_IDENT_PATTERN.matcher(expr.get("text").toString());
                while (matcher.find()) {
                    String token = matcher.group();
                    if (fieldByCode.containsKey(token)) out.add(token);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Set<String> collectCalcTargets(Map<String, Object> block, Map<String, Map<String, Object>> fieldByCode) {
        Set<String> targets = new HashSet<>();
        Map<String, String> codeByKey = new HashMap<>();
        for (Map<String, Object> f : fieldByCode.values()) {
            codeByKey.put(String.valueOf(f.get("fieldKey")), String.valueOf(f.get("fieldCode")));
        }
        if (block.get("rules") instanceof List<?> rules) {
            for (Object ro : rules) {
                if (!(ro instanceof Map<?, ?> rm)) continue;
                if (!"CALC".equals(rm.get("rulePurpose"))) continue;
                if (rm.get("target") instanceof Map<?, ?> tm) {
                    String fk = tm.get("fieldKey") != null ? tm.get("fieldKey").toString() : "";
                    String fc = tm.get("fieldCode") != null ? tm.get("fieldCode").toString() : codeByKey.getOrDefault(fk, "");
                    String ik = tm.get("itemKey") != null && !tm.get("itemKey").toString().isBlank() ? tm.get("itemKey").toString() : "*";
                    if (!fc.isBlank()) {
                        targets.add(ik + ":" + fc);
                    }
                }
            }
        }
        return targets;
    }

    /**
     * 判断本次提交是否含有待落库的业务数据（null 与空白视为无值）。
     */
    // @feature fill-workspace @rule AT65
    private boolean hasIncomingDataValues(List<Map<String, Object>> rows) {
        for (Map<String, Object> row : rows) {
            if (!(row.get("values") instanceof Map<?, ?> values)) continue;
            for (Object v : values.values()) {
                if (v == null) continue;
                if (v instanceof String s && s.isBlank()) continue;
                return true;
            }
        }
        return false;
    }

    /**
     * 单元格级写保护门禁（AT44），按四类规则依次放行或拦截：
     * <ol>
     *   <li>值未变化放行；非人工保存（取数/计算/汇总/回导）命中系统级状态（{@code CALCULATED / CALC / FETCHED / AGGREGATED}）直接放行；</li>
     *   <li>公式计算目标格（模板规则目标、历史计算态或单元格配置 {@code RESULT}）：仅当具备 {@code OVERRIDE_FORMULA} 权限且允许覆盖时放行，并强制写入 {@code MANUAL_OVERRIDE} 状态；</li>
     *   <li>只读或固定文本格（{@code FIXED_TEXT / readonly / editable=false}）：仅允许回传 {@code null} 或预设默认值（兼容 Excel 回导带回“—”），其余篡改抛 {@code READONLY_CELL}；</li>
     *   <li>普通可编辑单元格：放行。</li>
     * </ol>
     */
    @SuppressWarnings("unchecked")
    // @feature fill-workspace @rule AT44
    private void enforceCellWriteProtection(Map<String, Map<String, Object>> fieldByCode,
                                            Map<String, Object> itemDef, String itemKey,
                                            Map<String, Object> oldData, Map<String, Object> oldStates,
                                            Map<String, Object> incomingValues, Map<String, Object> incomingStates,
                                            Set<String> formulaTargets, boolean manualSave) {
        Map<String, Object> cellConfigs = (itemDef != null && itemDef.get("cellConfig") instanceof Map<?, ?> cc)
                ? (Map<String, Object>) cc : Map.of();
        for (Map.Entry<String, Object> entry : incomingValues.entrySet()) {
            String fc = entry.getKey();
            Object newVal = entry.getValue();
            Object oldVal = oldData.get(fc);
            // 实体块的旧值取自物理列（BigDecimal / Integer 等），前端回传的是 JSON 值，必须按规范文本比较
            if (sameCellValue(oldVal, newVal)) continue;
            // 系统级写入（公式计算/接口取数/跨单位汇总）放行；人工保存不得据客户端回传的系统状态放行
            String inState = incomingStates.get(fc) != null ? incomingStates.get(fc).toString() : "";
            if (!manualSave && Set.of("CALCULATED", "CALC", "FETCHED", "AGGREGATED").contains(inState)) continue;

            Map<String, Object> f = fieldByCode.get(fc);
            if (f == null) continue;
            String fk = String.valueOf(f.get("fieldKey"));
            Map<String, Object> ov = cellConfigs.get(fk) instanceof Map<?, ?> om ? (Map<String, Object>) om : Map.of();
            String ovKind = ov.get("kind") != null ? ov.get("kind").toString() : "";
            boolean isFormulaTarget = formulaTargets.contains("*:" + fc) || formulaTargets.contains(itemKey + ":" + fc)
                    || "CALCULATED".equals(oldStates.get(fc)) || "CALC".equals(oldStates.get(fc)) || "RESULT".equals(ovKind);
            boolean allowOverride = Boolean.TRUE.equals(ov.get("allowManualOverride")) || Boolean.TRUE.equals(f.get("formulaOverridable"));

            if (isFormulaTarget) {
                // 是否允许人工覆盖以模板单元格配置为准：客户端回传 MANUAL_OVERRIDE 不能绕过 allowManualOverride
                if (allowOverride) {
                    authAdapter.requireMenu("OVERRIDE_FORMULA");
                    incomingStates.put(fc, "MANUAL_OVERRIDE");
                    continue;
                }
                throw new BizException("FORBIDDEN", "字段 [" + f.get("fieldName") + "] 为公式计算单元格，无人工覆盖权限禁止直接篡改");
            }

            boolean cellReadonly = Boolean.TRUE.equals(ov.get("readonly")) || "FIXED_TEXT".equals(ovKind)
                    || (ov.isEmpty() && (Boolean.TRUE.equals(f.get("readonly")) || Boolean.FALSE.equals(f.get("editable"))));
            boolean roleExempt = "ITEM_CODE".equals(f.get("role")) || "ITEM_NAME".equals(f.get("role"));
            if (cellReadonly && !roleExempt) {
                // 允许原样回传固定文本的预设默认值（如 Excel 回导带回 "—" 或空值）
                Object defVal = ov.get("defaultValue") != null ? ov.get("defaultValue") : f.get("defaultValue");
                if (newVal == null || (defVal != null && Objects.equals(String.valueOf(newVal), String.valueOf(defVal)))) {
                    continue;
                }
                throw new BizException("READONLY_CELL", "单元格 [" + f.get("fieldName") + "] 为只读或固定文本，禁止修改");
            }
        }
    }

    /**
     * 单元格值是否等价：数据库原始值（{@code BigDecimal} / 数值列）与前端回传的 JSON 值
     * （字符串 / 整数 / 小数）按规范化文本比较，避免同一数值因类型不同被误判为篡改。
     */
    private static boolean sameCellValue(Object oldVal, Object newVal) {
        if (Objects.equals(oldVal, newVal)) return true;
        if (oldVal == null || newVal == null) return false;
        // 一侧是数值时按数值等价比较，兼容库内 NUMERIC 100 与前端回传 "100.00"；纯文本列不做数值化
        if (oldVal instanceof Number || newVal instanceof Number) {
            BigDecimal left = parseQuietly(oldVal);
            BigDecimal right = parseQuietly(newVal);
            if (left != null && right != null) return left.compareTo(right) == 0;
        }
        return canonicalCellValue(oldVal).equals(canonicalCellValue(newVal));
    }

    /** 数值解析失败返回 null（文本值），用于单元格等价比较。 */
    private static BigDecimal parseQuietly(Object v) {
        try {
            return DecimalUtils.parse(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 单元格值规范文本：数值统一 canonical 字符串，其余 toString 后去首尾空白。 */
    private static String canonicalCellValue(Object v) {
        if (v instanceof BigDecimal bd) return DecimalUtils.toCanonicalString(bd);
        if (v instanceof Number n) {
            BigDecimal parsed = DecimalUtils.parse(n);
            return parsed != null ? DecimalUtils.toCanonicalString(parsed) : n.toString().trim();
        }
        return v.toString().trim();
    }

    private boolean isValidDateText(String s) {
        if (s.matches("^\\d{4}$")) return true;
        if (s.matches("^\\d{4}[-/]\\d{2}$")) {
            int m = Integer.parseInt(s.substring(5, 7));
            return m >= 1 && m <= 12;
        }
        if (s.matches("^\\d{4}[-/]\\d{2}[-/]\\d{2}$")) {
            try {
                java.time.LocalDate.parse(s.replace('/', '-'));
                return true;
            } catch (Exception e) {
                return false;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private String cellEnumCode(Map<String, Object> f, Map<String, Object> item) {
        if (item != null && item.get("cellConfig") instanceof Map<?, ?> cc) {
            Object ovObj = cc.get(String.valueOf(f.get("fieldKey")));
            if (ovObj instanceof Map<?, ?> ov && ov.get("enumCode") != null && !ov.get("enumCode").toString().isBlank()) {
                return ov.get("enumCode").toString().trim();
            }
        }
        if (f.get("enumCode") != null && !f.get("enumCode").toString().isBlank()) return f.get("enumCode").toString().trim();
        if (f.get("dictCode") != null && !f.get("dictCode").toString().isBlank()) return f.get("dictCode").toString().trim();
        return "";
    }

    @SuppressWarnings("unchecked")
    private Set<String> loadAllowedEnumValues(String enumCode) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT RESOURCE_CODE, CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_KIND = 'ENUM_DICT' AND IS_ENABLED = 1");
        Set<String> allowed = new HashSet<>();
        for (Map<String, Object> r : rows) {
            String code = String.valueOf(r.get("RESOURCE_CODE"));
            Map<String, Object> contract = JsonUtils.parseMap(r.get("CONTRACT_JSON"));
            boolean matched = code.equals(enumCode);
            if (!matched && contract.get("aliases") instanceof List<?> aliases) {
                matched = aliases.stream().anyMatch(a -> enumCode.equals(String.valueOf(a)));
            }
            if (matched && contract.get("items") instanceof List<?> items) {
                for (Object io : items) {
                    if (io instanceof Map<?, ?> im) {
                        if (im.get("key") != null) allowed.add(im.get("key").toString());
                        if (im.get("value") != null) allowed.add(im.get("value").toString());
                        if (im.get("label") != null) allowed.add(im.get("label").toString());
                    }
                }
                break;
            }
        }
        return allowed;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> effectiveBlockStates(Map<String, Object> rawStates, List<Map<String, Object>> blocks,
                                                     String periodKey, String defaultPeriodKey) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            Map<String, Object> st = PeriodResolver.readBlockState(rawStates, bk, periodKey, defaultPeriodKey);
            if (st.isEmpty()) continue;
            // CR-015：未启用跨单位汇总的块不存在“汇总待更新”语义，历史遗留标记不再下发
            if (Boolean.TRUE.equals(st.get("dependencyStale")) && !blockSupportsAggregation(b)) {
                st = new LinkedHashMap<>(st);
                st.put("dependencyStale", false);
            }
            out.put(bk, st);
        }
        return out;
    }

    /** CR-015：块当前配置是否真正支持跨单位汇总（维度表 + 已启用 + 非预置表）。 */
    // @feature fill-workspace
    private static boolean blockSupportsAggregation(Map<String, Object> block) {
        Object listFlag = block.get("unitAggregationEnabled");
        if (listFlag != null) return Boolean.TRUE.equals(listFlag);
        if (!"DIMENSION".equals(String.valueOf(block.get("tableType")))) return false;
        if (!(block.get("unitAggregation") instanceof Map<?, ?> agg)) return false;
        if (!Boolean.TRUE.equals(agg.get("enabled")) || Boolean.TRUE.equals(agg.get("forbidden"))) return false;
        return !(block.get("reportInfo") instanceof Map<?, ?> info && Boolean.TRUE.equals(info.get("presetTable")));
    }

    /** 列表场景直接从模板块配置列读取，避免为每个实例再查一次模板详情。 */
    // @feature fill-workspace
    private static boolean rawAggregationEnabled(String tableType, String aggJson, String blockJson) {
        if (!"DIMENSION".equals(tableType)) return false;
        if (!Boolean.TRUE.equals(JsonUtils.parseMap(aggJson).get("enabled"))) return false;
        Object reportInfo = JsonUtils.parseMap(blockJson).get("reportInfo");
        return !(reportInfo instanceof Map<?, ?> info && Boolean.TRUE.equals(info.get("presetTable")));
    }

    private static Set<String> aggregatableBlockKeys(List<Map<String, Object>> blocks) {
        Set<String> keys = new HashSet<>();
        for (Map<String, Object> b : blocks) {
            if (blockSupportsAggregation(b)) keys.add(String.valueOf(b.get("blockKey")));
        }
        return keys;
    }

    /** 列表页按各期间展示完成度：任一块不完整即 INCOMPLETE，全部有状态为 COMPLETE，否则 EMPTY。 */
    private Map<String, String> summarizePeriodCompleteness(PeriodResolver.MaterialPeriod mp, Map<String, Object> rawStates) {
        Map<String, String> summary = new LinkedHashMap<>();
        for (String period : periodResolver.allowedPeriods(mp)) {
            boolean incomplete = false;
            boolean anyState = false;
            for (Map.Entry<String, Object> entry : rawStates.entrySet()) {
                if (!entry.getKey().endsWith(PeriodResolver.scopedBlockKey("", period).substring(1))) continue;
                if (entry.getValue() instanceof Map<?, ?> m) {
                    anyState = true;
                    if ("INCOMPLETE".equals(String.valueOf(m.get("completeness")))) incomplete = true;
                }
            }
            summary.put(period, incomplete ? "INCOMPLETE" : (anyState ? "COMPLETE" : "EMPTY"));
        }
        return summary;
    }

    @SuppressWarnings("unchecked")
    private boolean hasDependencyStale(Map<String, Object> bState, Set<String> aggregatableBlockKeys) {
        for (Map.Entry<String, Object> entry : bState.entrySet()) {
            String stateKey = entry.getKey();
            int scopeAt = stateKey.indexOf(PeriodResolver.SCOPE_SEPARATOR);
            String blockKey = scopeAt > 0 ? stateKey.substring(0, scopeAt) : stateKey;
            // CR-015：只有当前仍支持跨单位汇总的块才读取待更新标记
            if (!aggregatableBlockKeys.contains(blockKey)) continue;
            if (entry.getValue() instanceof Map<?, ?> m && Boolean.TRUE.equals(((Map<String, Object>) m).get("dependencyStale"))) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private boolean hasIncompleteBlock(Map<String, Object> bState) {
        for (Object v : bState.values()) {
            if (v instanceof Map<?, ?> m && "INCOMPLETE".equals(((Map<String, Object>) m).get("completeness"))) {
                return true;
            }
        }
        return false;
    }
}
