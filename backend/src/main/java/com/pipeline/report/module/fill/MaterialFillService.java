package com.pipeline.report.module.fill;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.common.*;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.module.approval.ApprovalService.QualificationContext;
import com.pipeline.report.module.approval.ApprovalService;
import com.pipeline.report.module.fetch.FetchProfileService;
import com.pipeline.report.module.fill.application.*;
import com.pipeline.report.module.fill.domain.CellConstraintValidator;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;
import com.pipeline.report.module.fill.facade.InstanceLockPolicy;
import com.pipeline.report.module.fill.infra.EntityDataRepository;
import com.pipeline.report.module.job.AuditLogService;
import com.pipeline.report.module.task.PeriodResolver;
import com.pipeline.report.module.task.TaskBindingService;
import com.pipeline.report.module.template.TemplateService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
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

    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final WriteGuardService writeGuard;
    @Autowired private FillInstanceFacade instances;
    private final TemplateService templateService;
    private final ApprovalService approvalService;
    private final OrgAdapter orgAdapter;
    private final MenuAuthAdapter authAdapter;
    private final AuditLogService auditLogService;
    private final TaskBindingService taskBindingService;
    private final FetchProfileService fetchProfileService;
    private final PeriodResolver periodResolver;

    @Autowired private SaveBlockUseCase single;
    @Autowired private SaveMultiOrgUseCase multi;
    @Autowired private InstanceStateUseCase state;
    @Autowired private FillDataFacade data;
    @Autowired private EntityDataRepository entities;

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
                m.put("periodCompleteness", summarizePeriodCompleteness(periodInfo, ctx.blockState()));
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
    public Map<String, Object> saveMultiOrgBlockData(Long relUnitGid, String blockKey, Map<String, Object> req) {
        return multi.saveMultiOrgBlockData(relUnitGid, blockKey, req);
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

    // @feature fill-workspace @rule AT66
    private WriteGuardService.InstanceContext lockedContext(long id, boolean includeParents, InstanceLockPolicy policy) {
        var locked = instances.lockInstances(List.of(id), includeParents, policy);
        return new WriteGuardService.InstanceContext(locked.snapshot(id));
    }

    /**
     * 复核并沿用复制版本的当前汇总值与人工调整（F-09）。
     */
    public Map<String, Object> reviewCopiedAggregation(Long relUnitGid) {
        return state.reviewCopiedAggregation(relUnitGid);
    }

    /**
     * 分块保存业务数据（F03～F06 / F09 / AT09 / AT22 / AT37 / AT64 / AT67）。
     * 规范值实际变化才递增 DATA_REV；任一受审块实际改数使整表原资格失效并通知上级待更新。
     */
    // @feature fill-workspace @rule AT70
    public Map<String, Object> saveBlockData(Long relUnitGid, String blockKey, Map<String, Object> req) {
        return single.saveBlockData(relUnitGid, blockKey, req);
    }

    /** 取数、汇总、计算及已校验的 Excel 回导共用正常的写入守卫和修订流程。 */
    // @feature fill-workspace @rule AT70
    public Map<String, Object> saveGeneratedBlockData(Long relUnitGid, String blockKey, Map<String, Object> req) {
        // 旧取数与回导入口已按真实来源完成锁后复核。计算与汇总沿用原代填豁免。
        return data.saveGeneratedBlockData(relUnitGid, blockKey, req, ChangeOrigin.FORMULA_CALC);
    }

    public Map<String, Object> setBusinessState(Long relUnitGid, String businessState, Integer expectedDataRev) {
        return state.setBusinessState(relUnitGid, businessState, expectedDataRev);
    }

    public Map<String, Object> setSingleFreeze(Long relUnitGid, boolean freeze) {
        return state.setSingleFreeze(relUnitGid, freeze);
    }

    /**
     * 已办结单表重开（A12 模式 A：高权限独立动作，必填原因，立即作废原办结轮次与取数资格并退回初始填报 DRAFT）。
     */
    @Transactional
    public Map<String, Object> reopenCompleted(Long relUnitGid, String reason) {
        var ctx = lockedContext(relUnitGid, false, InstanceLockPolicy.active("REOPEN_FROZEN"));
        if (reason == null || reason.isBlank()) {
            throw new BizException("VALIDATION_ERROR", "已办结单表重开必须填写重开原因");
        }
        if (ctx.isQueryOnly()) {
            throw new BizException("FORBIDDEN", "查询类资料不参与审批流转，不支持已办结重开");
        }
        if (!"COMPLETED".equals(ctx.getProcessNode())) {
            throw new BizException("VALIDATION_ERROR", "仅已办结（COMPLETED）的报表支持“已办结重开”；当前节点为 [" + ctx.getProcessNode() + "]，若被冻结请使用“单表解冻”");
        }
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
        instances.applyReopenFreezeOverride(relUnitGid, ctx.getCurrentRoundGid(), newRoundGid);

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
        return data.hasAnyBusinessData(relUnitGid);
    }

    public Map<String, Object> loadBlockRows(Long relUnitGid, Map<String, Object> block, String periodKey, int page, int pageSize) {
        return data.loadBlockRows(relUnitGid, block, periodKey, page, pageSize);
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

    public String resolveEntityTable(Map<String, Object> block) {
        return entities.resolveEntityTable(block);
    }

    public String resolveEntityPk(String table) {
        return entities.resolveEntityPk(table);
    }

    public static Map<String, Map<String, Object>> itemsByKey(Map<String, Object> block) {
        return CellConstraintValidator.itemsByKey(block);
    }

    public static Map<String, Object> cellConfigOf(Map<String, Object> field, Map<String, Object> item) {
        return CellConstraintValidator.cellConfigOf(field, item);
    }

    public static String cellDataType(Map<String, Object> field, Map<String, Object> item) {
        return CellConstraintValidator.cellDataType(field, item);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> effectiveBlockStates(Map<String, Object> rawStates, List<Map<String, Object>> blocks,
                                                     String periodKey, String defaultPeriodKey) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            Map<String, Object> st = com.pipeline.report.kernel.period.PeriodResolver.readBlockState(rawStates, bk, periodKey, defaultPeriodKey);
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
    private Map<String, String> summarizePeriodCompleteness(Map<String, Object> periodInfo, Map<String, Object> rawStates) {
        Map<String, String> summary = new LinkedHashMap<>();
        for (Object item : (List<?>) periodInfo.get("periods")) {
            String period = String.valueOf(((Map<?, ?>) item).get("periodKey"));
            boolean incomplete = false;
            boolean anyState = false;
            for (Map.Entry<String, Object> entry : rawStates.entrySet()) {
                if (!entry.getKey().endsWith(com.pipeline.report.kernel.period.PeriodResolver.scopedBlockKey("", period).substring(1))) continue;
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
