package com.pipeline.report.module.query.infra;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import com.pipeline.report.adapter.port.OrgNode;

import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.shared.jdbc.BatchQuery;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.module.approval.facade.QualificationSnapshot;
import com.pipeline.report.module.template.facade.EntityCatalogMeta;
import com.pipeline.report.module.template.facade.TemplateFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 工作台与查询报表受控只读 SQL 投影（严守 Q4：仅执行 SELECT 只读查询，零写操作；强制经 OrgPort 校验管辖单位范围）。
 */
// @feature query-material @rule M11
@Repository
@RequiredArgsConstructor
public class WorkspaceQueryProjection {

    private static final Pattern ENTITY_TABLE_RE = Pattern.compile("^OOS_PC_[A-Z0-9_]+$");

    private final JdbcTemplate jdbcTemplate;
    private final OrgPort orgAdapter;
    private final OrgPort orgPort;
    private final TemplateFacade templateFacade;
    private final PeriodResolver periodResolver;

    public record MaterialRow(Map<String, Object> item, QualificationSnapshot snapshot) {}

    public record MaterialBlocks(List<Map<String, Object>> blocks, boolean queryOnly, boolean hasFetchPlan) {
        public static final MaterialBlocks EMPTY = new MaterialBlocks(List.of(), false, false);
    }

    public record ManageableScope(Set<String> allowedIds, Map<String, String> compNameMap) {}

    public record CopyMeta(Object copiedFromRelUnitGid, Object copiedFromVersionName) {}

    /** 解析当前用户可管辖单位集合（含自身及全部下级）。 */
    public ManageableScope resolveManageableScope(String operatorCompId) {
        List<OrgNode> manageable = orgAdapter.listSelfAndDescendants(operatorCompId);
        Set<String> allowedIds = new LinkedHashSet<>();
        Map<String, String> compNameMap = new LinkedHashMap<>();
        for (OrgNode n : manageable) {
            allowedIds.add(n.getCompId());
            compNameMap.put(n.getCompId(), n.getCompName());
        }
        return new ManageableScope(allowedIds, compNameMap);
    }

    /** 校验目标单位集合全部处于当前用户管辖范围内，越权抛出 FORBIDDEN。 */
    public void verifyManageable(String operatorCompId, Collection<String> targetComps, Set<String> allowedIds) {
        for (String cid : targetComps) {
            if (!allowedIds.contains(cid) || !orgPort.isSelfOrDescendant(operatorCompId, cid)) {
                throw new BizException("FORBIDDEN", "无权查看非管辖单位数据: " + cid);
            }
        }
    }

    /** 查询指定单位集合下的资料实例列表（按单位与目录排序）。 */
    public List<MaterialRow> findMaterialsForComps(Long taskGid, Long dataVersionGid, List<String> targetComps,
                                                   Map<String, String> compNameMap, String operatorCompId) {
        if (targetComps.isEmpty()) return List.of();
        String inPlaceholders = String.join(",", Collections.nCopies(targetComps.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(taskGid);
        args.add(dataVersionGid);
        args.addAll(targetComps);

        return jdbcTemplate.query(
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
                    QualificationSnapshot snapshot = QualificationSnapshot.read(rs);
                    boolean override = rs.getInt("FREEZE_OVERRIDE") == 1;
                    boolean frozen = rs.getInt("INST_FROZEN") == 1 || (rs.getInt("VER_FROZEN") == 1 && !override);
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("relUnitGid", snapshot.relUnitGid());
                    m.put("taskGid", rs.getLong("TASK_GID"));
                    m.put("dataVersionGid", rs.getLong("DATA_VERSION_GID"));
                    m.put("sourceIndexGid", rs.getLong("SOURCE_INDEX_GID"));
                    m.put("costMonitorId", rs.getString("COST_MONITOR_ID"));
                    m.put("materialName", rs.getString("PRJ_NAME"));
                    m.put("labelName", rs.getString("LABEL_NAME"));
                    m.put("sourceCompId", rs.getString("SOURCE_COMP_ID"));
                    m.put("sourceCompName", compNameMap.getOrDefault(rs.getString("SOURCE_COMP_ID"), rs.getString("SOURCE_COMP_ID")));
                    m.put("tmplVersionGid", snapshot.tmplVersionGid());
                    m.put("tmplName", rs.getString("TMPL_NAME"));
                    m.put("versionNo", rs.getInt("VERSION_NO"));
                    m.put("dataRev", snapshot.dataRev());
                    m.put("bindingRev", snapshot.bindingRev());
                    m.put("processNode", rs.getString("PROCESS_NODE"));
                    m.put("reportBasis", rs.getString("REPORT_BASIS"));
                    m.put("roundNo", rs.getInt("ROUND_NO"));
                    m.put("businessState", snapshot.businessState());
                    m.put("uploadNum", rs.getInt("UPLOAD_NUM"));
                    m.put("repoTime", rs.getTimestamp("REPO_TIME") != null ? rs.getTimestamp("REPO_TIME").toInstant() : null);
                    m.put("returnReason", rs.getString("RETURN_REASON"));
                    m.put("effectiveFrozen", frozen);
                    m.put("freezeOverride", override);
                    m.put("delegatedFill", !operatorCompId.equals(rs.getString("SOURCE_COMP_ID")));
                    return new MaterialRow(m, snapshot);
                }, args.toArray());
    }

    /** 查询严格下级单位的资料实例（供上级虚拟穿透行聚合）。 */
    public List<MaterialRow> findChildMaterialsForComps(Long taskGid, Long dataVersionGid, List<String> strictDescendants) {
        if (strictDescendants.isEmpty()) return List.of();
        String descPlaceholders = String.join(",", Collections.nCopies(strictDescendants.size(), "?"));
        List<Object> descArgs = new ArrayList<>();
        descArgs.add(taskGid);
        descArgs.add(dataVersionGid);
        descArgs.addAll(strictDescendants);

        return jdbcTemplate.query(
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
                    QualificationSnapshot snapshot = QualificationSnapshot.read(rs);
                    Map<String, Object> cm = new LinkedHashMap<>();
                    cm.put("relUnitGid", snapshot.relUnitGid());
                    cm.put("sourceIndexGid", rs.getLong("SOURCE_INDEX_GID"));
                    cm.put("costMonitorId", rs.getString("COST_MONITOR_ID"));
                    cm.put("materialName", rs.getString("PRJ_NAME"));
                    cm.put("labelName", rs.getString("LABEL_NAME"));
                    cm.put("sourceCompId", rs.getString("SOURCE_COMP_ID"));
                    cm.put("tmplVersionGid", snapshot.tmplVersionGid());
                    cm.put("tmplName", rs.getString("TMPL_NAME"));
                    cm.put("versionNo", rs.getInt("VERSION_NO"));
                    return new MaterialRow(cm, snapshot);
                }, descArgs.toArray());
    }

    /** 批量加载各模板版本的块摘要及取数计划清单。 */
    public Map<Long, MaterialBlocks> loadMaterialBlocks(Collection<Long> versionIds) {
        if (versionIds == null || versionIds.isEmpty()) return Map.of();
        record BlockId(long version, String key) {}
        Map<BlockId, List<Map<String, Object>>> plans = new HashMap<>();
        BatchQuery.forEach(new NamedParameterJdbcTemplate(jdbcTemplate), """
                SELECT TMPL_VERSION_GID, BLOCK_KEY, PLAN_KEY, PLAN_NAME FROM OOS_PC_RPT_FETCH_PLAN
                WHERE TMPL_VERSION_GID IN (:ids) ORDER BY FETCH_PLAN_GID
                """, versionIds, Map.of(), rs -> {
            BlockId id = new BlockId(rs.getLong("TMPL_VERSION_GID"), rs.getString("BLOCK_KEY"));
            plans.computeIfAbsent(id, k -> new ArrayList<>())
                    .add(Map.of("planKey", rs.getString("PLAN_KEY"), "planName", rs.getString("PLAN_NAME")));
        });
        Map<Long, List<Map<String, Object>>> byVersion = new HashMap<>();
        BatchQuery.forEach(new NamedParameterJdbcTemplate(jdbcTemplate), """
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

    /** 最近一次进入当前节点的退回意见。 */
    public Map<String, Object> findLatestReject(Long relUnitGid, String processNode) {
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

    /** 读取绑定级 SOURCE_POLICY_JSON（AT67 展示页签排序）。 */
    public Map<String, Object> findBindingSourcePolicy(Long bindingGid) {
        if (bindingGid == null) return Map.of();
        String policyJson = jdbcTemplate.queryForObject(
                "SELECT SOURCE_POLICY_JSON FROM OOS_PC_RPT_TASK_BINDING WHERE BINDING_GID = ?",
                String.class, bindingGid);
        return JsonCodec.parseMap(policyJson);
    }

    /** 读取资料目录名称 PRJ_NAME。 */
    public String findMaterialName(Long sourceIndexGid) {
        return jdbcTemplate.queryForObject(
                "SELECT PRJ_NAME FROM OOS_PC_SOURCE_INDEX WHERE SOURCE_INDEX_GID = ?",
                String.class, sourceIndexGid);
    }

    /** 只读投影当前监审数据版本在模板各块上的强制锁定取数路由（CR-004 / AT79）。 */
    public Map<String, Map<String, Object>> findLockedFetchRoutes(Long dataVersionGid, Long tmplGid) {
        if (dataVersionGid == null || tmplGid == null) return Map.of();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT p.PROFILE_GID, p.PROFILE_CODE, p.PROFILE_NAME, i.TMPL_GID, i.BLOCK_KEY, i.PLAN_KEY, " +
                "i.EXTRA_PARAMS_JSON " +
                "FROM OOS_PC_RPT_VERSION_EXT ve " +
                "JOIN OOS_PC_RPT_FETCH_PROFILE p ON ve.FETCH_PROFILE_GID = p.PROFILE_GID AND p.IS_ENABLED = 1 " +
                "JOIN OOS_PC_RPT_FETCH_PROFILE_ITEM i ON p.PROFILE_GID = i.PROFILE_GID AND i.TMPL_GID = ? " +
                "WHERE ve.DATA_VERSION_GID = ?",
                tmplGid, dataVersionGid);
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            String blockKey = String.valueOf(r.get("BLOCK_KEY"));
            Map<String, Object> route = new LinkedHashMap<>();
            route.put("lockedByProfile", true);
            route.put("profileGid", ((Number) r.get("PROFILE_GID")).longValue());
            route.put("profileCode", String.valueOf(r.get("PROFILE_CODE")));
            route.put("profileName", String.valueOf(r.get("PROFILE_NAME")));
            route.put("tmplGid", ((Number) r.get("TMPL_GID")).longValue());
            route.put("blockKey", blockKey);
            route.put("planKey", r.get("PLAN_KEY") != null ? r.get("PLAN_KEY").toString() : null);
            Map<String, Object> extra = JsonCodec.parseMap(r.get("EXTRA_PARAMS_JSON"));
            route.put("extraParams", extra != null ? extra : Map.of());
            out.put(blockKey, route);
        }
        return out;
    }

    /** 查询同资料可管辖单位实例列表（支持填报页单位单选切换 / 多选查看）。 */
    public List<Map<String, Object>> findSiblingInstances(Long taskGid, Long dataVersionGid, Long sourceIndexGid,
                                                          Map<String, String> manageableNameMap, String operatorCompId) {
        return jdbcTemplate.query(
                "SELECT u.REL_UNIT_GID, u.SOURCE_COMP_ID, r.PROCESS_NODE " +
                "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                "JOIN OOS_PC_RPT_TASK_BINDING b ON b.TASK_GID=u.TASK_GID AND b.SOURCE_INDEX_GID=u.SOURCE_INDEX_GID " +
                "JOIN OOS_PC_RPT_MATERIAL_SCOPE m ON m.BINDING_GID=b.BINDING_GID AND m.SOURCE_COMP_ID=u.SOURCE_COMP_ID AND m.IS_ACTIVE=1 " +
                "JOIN OOS_PC_AUDIT_TASK_SCOPE s ON s.TASK_GID=u.TASK_GID AND s.SOURCE_COMP_ID=u.SOURCE_COMP_ID " +
                "AND s.IS_PUBLISH=1 AND s.IS_DELETE=0 AND s.IS_LOCKED=0 " +
                "LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON u.CURRENT_ROUND_GID = r.ROUND_GID " +
                "WHERE u.TASK_GID = ? AND u.DATA_VERSION_GID = ? AND u.SOURCE_INDEX_GID = ? ORDER BY u.SOURCE_COMP_ID",
                (rs, i) -> {
                    String cid = rs.getString("SOURCE_COMP_ID");
                    if (!manageableNameMap.containsKey(cid)) return null;
                    Map<String, Object> sm = new LinkedHashMap<>();
                    sm.put("relUnitGid", rs.getLong("REL_UNIT_GID"));
                    sm.put("compId", cid);
                    sm.put("compName", manageableNameMap.get(cid));
                    sm.put("processNode", rs.getString("PROCESS_NODE"));
                    sm.put("delegatedFill", !operatorCompId.equals(cid));
                    return sm;
                }, taskGid, dataVersionGid, sourceIndexGid
        ).stream().filter(Objects::nonNull).toList();
    }

    /** 查询最近一次取数提交时间。 */
    public Instant findLastFetchTime(Long relUnitGid) {
        List<Timestamp> fetchTimes = jdbcTemplate.queryForList(
                "SELECT LAST_UP_TIME FROM OOS_PC_RPT_EXECUTION WHERE REL_UNIT_GID = ? AND EXEC_KIND = 'FETCH' AND EXEC_STATE = 'COMMITTED' ORDER BY LAST_UP_TIME DESC LIMIT 1",
                Timestamp.class, relUnitGid);
        return fetchTimes.isEmpty() ? null : fetchTimes.get(0).toInstant();
    }

    /** 查询版本复制来源元信息。 */
    public Optional<CopyMeta> findCopyMeta(Long relUnitGid) {
        List<Map<String, Object>> copyMeta = jdbcTemplate.queryForList(
                "SELECT u.COPIED_FROM_REL_UNIT_GID, pv.SETTLE_VERSION_NAME " +
                "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                "LEFT JOIN OOS_PC_SOURCE_IND_REL_UNIT pu ON u.COPIED_FROM_REL_UNIT_GID = pu.REL_UNIT_GID " +
                "LEFT JOIN OOS_PC_AUDIT_DATA_VERSION pv ON pu.DATA_VERSION_GID = pv.DATA_VERSION_GID " +
                "WHERE u.REL_UNIT_GID = ?", relUnitGid);
        if (copyMeta.isEmpty() || copyMeta.get(0).get("COPIED_FROM_REL_UNIT_GID") == null) {
            return Optional.empty();
        }
        return Optional.of(new CopyMeta(copyMeta.get(0).get("COPIED_FROM_REL_UNIT_GID"), copyMeta.get(0).get("SETTLE_VERSION_NAME")));
    }

    /** 校验整组选中单位同属一份有效资料，禁止将不同资料的单位范围拼接。 */
    // @feature query-material @rule AT102
    public boolean coversQueryScope(long task, long version, long template, Long material, List<String> units) {
        if (units.isEmpty()) return false;
        String slots = String.join(",", java.util.Collections.nCopies(units.size(), "?"));
        List<Object> args = new ArrayList<>(List.of(task, version, template));
        if (material != null) args.add(material);
        args.addAll(units);
        args.add(units.size());
        String sql = """
                SELECT u.SOURCE_INDEX_GID FROM OOS_PC_SOURCE_IND_REL_UNIT u
                JOIN OOS_PC_AUDIT_TASKS t ON t.TASK_GID=u.TASK_GID
                JOIN OOS_PC_AUDIT_TASK_SCOPE s ON s.TASK_GID=u.TASK_GID AND s.SOURCE_COMP_ID=u.SOURCE_COMP_ID
                JOIN OOS_PC_RPT_TASK_BINDING b ON b.TASK_GID=u.TASK_GID AND b.SOURCE_INDEX_GID=u.SOURCE_INDEX_GID
                JOIN OOS_PC_RPT_MATERIAL_SCOPE m ON m.BINDING_GID=b.BINDING_GID AND m.SOURCE_COMP_ID=u.SOURCE_COMP_ID
                WHERE u.TASK_GID=? AND u.DATA_VERSION_GID=? AND u.TMPL_VERSION_GID=?
                AND t.IS_ENABLED=1 AND t.IS_DELETE=0 AND t.ARCHIVAL_STATUS=0
                AND s.IS_PUBLISH=1 AND s.IS_DELETE=0 AND s.IS_LOCKED=0 AND m.IS_ACTIVE=1
                AND b.BINDING_STATE='READY' AND b.TMPL_VERSION_GID=u.TMPL_VERSION_GID AND b.BINDING_REV=u.BINDING_REV
                """ + (material == null ? "" : " AND u.SOURCE_INDEX_GID=? ")
                + " AND u.SOURCE_COMP_ID IN (" + slots + ") GROUP BY u.SOURCE_INDEX_GID HAVING COUNT(DISTINCT u.SOURCE_COMP_ID)=?";
        return !jdbcTemplate.queryForList(sql, Long.class, args.toArray()).isEmpty();
    }

    /** 查询指定单位对应的资料实例主键。 */
    public Optional<Long> findRelUnitGidByComp(Long taskGid, Long dataVersionGid, Long sourceIndexGid, String compId) {
        List<Long> rels = jdbcTemplate.queryForList(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE TASK_GID = ? AND DATA_VERSION_GID = ? AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                Long.class, taskGid, dataVersionGid, sourceIndexGid, compId);
        return rels.isEmpty() ? Optional.empty() : Optional.of(rels.get(0));
    }

    /** 查询多单位实例的修订元信息（relUnitGid -> {compId, dataRev, bindingRev}）。 */
    public Map<String, Map<String, Object>> findUnitRevs(Long taskGid, Long dataVersionGid, Long sourceIndexGid, List<String> targets) {
        Map<String, Map<String, Object>> unitRevs = new LinkedHashMap<>();
        for (String cid : targets) {
            List<Map<String, Object>> metaRows = jdbcTemplate.queryForList(
                    "SELECT REL_UNIT_GID, DATA_REV, BINDING_REV FROM OOS_PC_SOURCE_IND_REL_UNIT " +
                    "WHERE TASK_GID = ? AND DATA_VERSION_GID = ? AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                    taskGid, dataVersionGid, sourceIndexGid, cid);
            if (!metaRows.isEmpty()) {
                Map<String, Object> mr = metaRows.get(0);
                unitRevs.put(String.valueOf(mr.get("REL_UNIT_GID")), Map.of(
                        "compId", cid,
                        "dataRev", ((Number) mr.get("DATA_REV")).intValue(),
                        "bindingRev", ((Number) mr.get("BINDING_REV")).intValue()
                ));
            }
        }
        return unitRevs;
    }

    /** 只读加载单个数据块的业务行（维度块 / JSON 明细块 / 目录白名单实体明细块）。 */
    public Map<String, Object> loadBlockRows(Long relUnitGid, Map<String, Object> block, String periodKey, int page, int pageSize) {
        String effPeriod = periodKey;
        if (effPeriod == null || effPeriod.isBlank() || PeriodResolver.LEGACY_PERIOD_KEY.equalsIgnoreCase(effPeriod)) {
            effPeriod = periodResolver.defaultPeriod(periodResolver.resolve(relUnitGid));
        }
        if ("DIMENSION".equals(block.get("tableType"))) {
            return loadDimensionRows(relUnitGid, block, effPeriod);
        }
        if ("DTL_JSON".equals(block.get("storageMode"))) {
            return loadDtlJsonRows(relUnitGid, block, effPeriod, page, pageSize);
        }
        if ("ENTITY".equals(block.get("storageMode"))) {
            return loadEntityRows(relUnitGid, block, effPeriod, page, pageSize);
        }
        return Map.of("rows", List.of(), "total", 0, "pageNum", page, "page", page, "pageSize", pageSize);
    }

    /** 统计各数据块在当前期间下的行数。 */
    public Map<String, Integer> countBlockRows(Long relUnitGid, List<Map<String, Object>> blocks, String periodKey) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, List<String>> keysByTable = new HashMap<>();
        for (Map<String, Object> block : blocks) {
            String key = String.valueOf(block.get("blockKey"));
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
        keysByTable.forEach((table, keys) -> BatchQuery.forEach(new NamedParameterJdbcTemplate(jdbcTemplate),
                "SELECT BLOCK_KEY, COUNT(1) AS ROW_COUNT FROM " + table +
                " WHERE REL_UNIT_GID = :rel AND PERIOD_KEY = :period AND BLOCK_KEY IN (:ids) GROUP BY BLOCK_KEY",
                keys, Map.of("rel", relUnitGid, "period", periodKey),
                rs -> counts.put(rs.getString("BLOCK_KEY"), rs.getInt("ROW_COUNT"))));
        return counts;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadDimensionRows(Long relUnitGid, Map<String, Object> block, String periodKey) {
        String bk = String.valueOf(block.get("blockKey"));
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
            row.put("saved", sr != null);
            Map<String, Object> values = sr != null ? new LinkedHashMap<>(JsonCodec.parseMap(sr.get("DATA_JSON"))) : new LinkedHashMap<>();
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
            row.put("valueStates", sr != null ? JsonCodec.parseMap(sr.get("VALUE_STATE_JSON")) : new LinkedHashMap<>());
            row.put("lineage", sr != null ? JsonCodec.parseMap(sr.get("LINEAGE_JSON")) : new LinkedHashMap<>());
            merged.add(row);
        }
        return Map.of("rows", merged, "total", merged.size(), "pageNum", 1, "page", 1, "pageSize", merged.size());
    }

    private Map<String, Object> loadDtlJsonRows(Long relUnitGid, Map<String, Object> block, String periodKey, int page, int pageSize) {
        String bk = String.valueOf(block.get("blockKey"));
        long offset = Math.max(0L, (long) (Math.max(1, page) - 1) * Math.max(1, pageSize));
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
                    m.put("values", JsonCodec.parseMap(rs.getString("DATA_JSON")));
                    m.put("valueStates", JsonCodec.parseMap(rs.getString("VALUE_STATE_JSON")));
                    m.put("lineage", JsonCodec.parseMap(rs.getString("LINEAGE_JSON")));
                    return m;
                },
                relUnitGid, bk, periodKey, pageSize, offset);
        return Map.of("rows", rows, "total", total == null ? 0 : total, "pageNum", page, "page", page, "pageSize", pageSize);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadEntityRows(Long relUnitGid, Map<String, Object> block, String periodKey, int page, int pageSize) {
        String bk = String.valueOf(block.get("blockKey"));
        String table = resolveEntityTable(block);
        long offset = Math.max(0L, (long) (Math.max(1, page) - 1) * Math.max(1, pageSize));
        Integer total = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                Integer.class, relUnitGid, bk, periodKey);
        List<Map<String, Object>> raw = normalizeUpperKeys(jdbcTemplate.queryForList(
                "SELECT * FROM " + table + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ? ORDER BY CRE_TIME ASC, RECORD_KEY ASC LIMIT ? OFFSET ?",
                relUnitGid, bk, periodKey, pageSize, offset));
        List<Map<String, Object>> fields = (List<Map<String, Object>>) block.get("fields");
        requireEntityColumns(table, fields.stream().map(WorkspaceQueryProjection::entityColumn).toList());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> r : raw) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (Map<String, Object> f : fields) {
                String code = String.valueOf(f.get("fieldCode"));
                String col = entityColumn(f);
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
            m.put("valueStates", JsonCodec.parseMap(r.get("VALUE_STATE_JSON")));
            m.put("lineage", JsonCodec.parseMap(r.get("LINEAGE_JSON")));
            rows.add(m);
        }
        return Map.of("rows", rows, "total", total == null ? 0 : total, "pageNum", page, "page", page, "pageSize", pageSize);
    }

    private static String entityColumn(Map<String, Object> field) {
        Object sp = field.get("storagePath");
        String col = (sp != null && !sp.toString().isBlank())
                ? sp.toString()
                : String.valueOf(field.get("fieldCode"));
        return col.trim().toUpperCase(Locale.ROOT);
    }

    private static List<Map<String, Object>> normalizeUpperKeys(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) return List.of();
        List<Map<String, Object>> normalized = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : r.entrySet()) {
                if (entry.getKey() != null) {
                    copy.put(entry.getKey().toUpperCase(Locale.ROOT), entry.getValue());
                }
            }
            normalized.add(copy);
        }
        return normalized;
    }

    private String resolveEntityTable(Map<String, Object> block) {
        Object resGidObj = block.get("resourceGid");
        if (resGidObj != null && !resGidObj.toString().isBlank()) {
            long gid = Long.parseLong(resGidObj.toString());
            Optional<EntityCatalogMeta> catalogOpt = templateFacade.findEntityCatalogByGid(gid);
            if (catalogOpt.isPresent()) {
                EntityCatalogMeta catalog = catalogOpt.get();
                if (!catalog.enabled()) {
                    throw new BizException("ENTITY_CATALOG_DISABLED",
                            "实体目录 [" + gid + "] 已禁用（IS_ENABLED=0），该数据块不可填报、保存或发布");
                }
                return requireEntityTable(catalog.table());
            }
            String legacy = legacyEntityTableByGid(gid);
            if (legacy != null) return requireEntityTable(legacy);
        }
        String bt = String.valueOf(block.getOrDefault("businessType", ""));
        String legacy = legacyEntityTableByBusinessType(bt);
        if (legacy != null) return requireEntityTable(legacy);
        throw new BizException("CONTEXT_MISMATCH", "无法识别实体数据块对应的物理表，请检查 resourceGid/businessType 配置: " + bt);
    }

    private String requireEntityTable(String table) {
        String normalized = table == null ? "" : table.trim().toUpperCase(Locale.ROOT);
        if (!ENTITY_TABLE_RE.matcher(normalized).matches()) {
            throw new BizException("CONTEXT_MISMATCH", "实体目录表名不合法: " + table);
        }
        EntityCatalogMeta meta = catalog(normalized);
        if (!meta.enabled()) {
            throw new BizException("ENTITY_CATALOG_DISABLED", "实体目录已禁用: " + normalized);
        }
        Integer exists = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM INFORMATION_SCHEMA.COLUMNS WHERE LOWER(TABLE_NAME) = LOWER(?)",
                Integer.class, normalized);
        if (exists == null || exists == 0) {
            throw new BizException("CONTEXT_MISMATCH", "实体物理表不存在: " + normalized);
        }
        return normalized;
    }

    private void requireEntityColumns(String table, Collection<String> columns) {
        EntityCatalogMeta catalog = catalog(table);
        Set<String> allowed = new HashSet<>();
        for (Map<String, Object> column : catalog.columns()) {
            String code = Objects.toString(column.get("code"), "").toUpperCase(Locale.ROOT);
            if (code.matches("[A-Z][A-Z0-9_]*")) allowed.add(code);
        }
        for (String column : columns) {
            if (!allowed.contains(column)) {
                throw new BizException("SCHEMA_MISMATCH", "实体表 [" + table + "] 未登记业务列 [" + column + "]");
            }
        }
    }

    private EntityCatalogMeta catalog(String table) {
        if (table == null || !ENTITY_TABLE_RE.matcher(table).matches()) {
            throw new BizException("CONTEXT_MISMATCH", "实体目录表名不合法: " + table);
        }
        return templateFacade.findEntityCatalogByTable(table)
                .filter(meta -> table.equalsIgnoreCase(meta.table()))
                .orElseThrow(() -> new BizException("CONTEXT_MISMATCH", "未登记实体目录: " + table));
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

    private static boolean rawAggregationEnabled(String tableType, String aggJson, String blockJson) {
        if (!"DIMENSION".equals(tableType)) return false;
        if (!Boolean.TRUE.equals(JsonCodec.parseMap(aggJson).get("enabled"))) return false;
        Object reportInfo = JsonCodec.parseMap(blockJson).get("reportInfo");
        return !(reportInfo instanceof Map<?, ?> info && Boolean.TRUE.equals(info.get("presetTable")));
    }
}
