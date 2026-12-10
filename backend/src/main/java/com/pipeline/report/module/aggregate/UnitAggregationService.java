package com.pipeline.report.module.aggregate;

import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.common.*;
import com.pipeline.report.module.approval.ApprovalService;
import com.pipeline.report.module.approval.ApprovalService.QualificationContext;
import com.pipeline.report.module.calc.CalcAndValidateService;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.job.AuditLogService;
import com.pipeline.report.module.template.TemplateService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * 跨单位维度汇总与 H04 明细归集引擎（H01～H10 / AT12 / AT13 / AT45～AT47 / AT62～AT64）。
 */
@Service
@RequiredArgsConstructor
public class UnitAggregationService {

    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final WriteGuardService writeGuard;
    private final TemplateService templateService;
    private final MaterialFillService fillService;
    private final ApprovalService approvalService;
    private final CalcAndValidateService calcService;
    private final OrgAdapter orgAdapter;
    private final AuditLogService auditLogService;

    /**
     * 列出当前汇总单位的候选下级单位及其实时取数资格（F-08）。
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> listAggregationCandidates(Long targetRelUnitGid, String blockKey) {
        WriteGuardService.InstanceContext targetCtx = writeGuard.requireReadable(targetRelUnitGid);
        if (targetCtx.isQueryOnly()) {
            throw new BizException("FORBIDDEN", "查询类资料不支持跨单位汇总");
        }
        Map<String, Object> tmplDef = templateService.getVersionDetail(targetCtx.getTmplVersionGid());
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        Map<String, Object> block = blocks.stream()
                .filter(b -> blockKey.equals(b.get("blockKey")))
                .findFirst()
                .orElseThrow(() -> new BizException("NOT_FOUND", "数据块不存在: " + blockKey));
        String tableType = String.valueOf(block.get("tableType"));
        if ("DETAIL".equals(tableType)) {
            throw new BizException("FORBIDDEN", "明细数据块禁止跨单位物理归集落库，请使用多单位穿透查看或规则跨单位聚合");
        }
        if ("QUERY".equals(tableType)) {
            throw new BizException("FORBIDDEN", "查询类数据块不支持跨单位汇总");
        }
        List<OrgAdapter.OrgNode> descendants = orgAdapter.listSelfAndDescendants(targetCtx.getSourceCompId())
                .stream().filter(o -> !o.getCompId().equals(targetCtx.getSourceCompId())).toList();

        Map<String, QualificationContext> contexts = loadSourceContexts(targetCtx,
                descendants.stream().map(OrgAdapter.OrgNode::getCompId).toList());
        Map<Long, ApprovalService.QualificationResult> qualifications = approvalService.evaluateQualifications(contexts.values());
        List<Map<String, Object>> candidates = new ArrayList<>();
        List<String> directChildrenIds = new ArrayList<>();
        for (OrgAdapter.OrgNode org : descendants) {
            boolean isDirect = targetCtx.getSourceCompId().equals(org.getParentCompId());
            if (isDirect) directChildrenIds.add(org.getCompId());
            QualificationContext srcCtx = contexts.get(org.getCompId());
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("compId", org.getCompId());
            c.put("compName", org.getCompName());
            c.put("parentCompId", org.getParentCompId());
            c.put("orgLevel", org.getOrgLevel());
            c.put("isDirectChild", isDirect);
            if (srcCtx == null) {
                c.put("qualified", false);
                c.put("processNode", "NOT_CONFIGURED");
                c.put("reason", "未纳入本资料编报范围");
            } else {
                long srcRel = srcCtx.relUnitGid();
                ApprovalService.QualificationResult qual = qualifications.get(srcRel);
                c.put("relUnitGid", srcRel);
                c.put("qualified", qual.isQualified());
                c.put("processNode", srcCtx.processNode());
                c.put("reason", qual.isQualified() ? "具备取数资格" : qual.getReason());
            }
            candidates.add(c);
        }
        return Map.of(
                "effectiveDate", java.time.LocalDate.now().toString(),
                "directChildrenIds", directChildrenIds,
                "candidates", candidates
        );
    }

    /**
     * 跨单位汇总预检（检查当天组织树与上下级混选 AT63、禁用表拦截 AT45、逐单位取数资格 AT12 / AT62）。
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> previewAggregate(Long targetRelUnitGid, String blockKey, String periodKey, List<String> selectedCompIds) {
        WriteGuardService.InstanceContext targetCtx = writeGuard.requireWritable(targetRelUnitGid, "AGGREGATE_EXEC", null, null);
        Map<String, Object> tmplDef = templateService.getVersionDetail(targetCtx.getTmplVersionGid());
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        Map<String, Object> block = blocks.stream()
                .filter(b -> blockKey.equals(b.get("blockKey")))
                .findFirst()
                .orElseThrow(() -> new BizException("NOT_FOUND", "数据块不存在: " + blockKey));

        String tableType = String.valueOf(block.get("tableType"));
        // @feature aggregate @rule AT74
        if ("DETAIL".equals(tableType)) {
            throw new BizException("FORBIDDEN", "明细数据块禁止跨单位物理归集落库，请使用多单位穿透查看或规则跨单位聚合");
        }
        if ("QUERY".equals(tableType)) {
            throw new BizException("FORBIDDEN", "查询类数据块不支持跨单位汇总");
        }
        if ("DIMENSION".equals(tableType)) {
            Map<String, Object> aggCfg = (Map<String, Object>) block.getOrDefault("unitAggregation", Map.of());
            Map<String, Object> reportInfo = (Map<String, Object>) block.getOrDefault("reportInfo", Map.of());
            if (!Boolean.TRUE.equals(aggCfg.get("enabled"))
                    || Boolean.TRUE.equals(aggCfg.get("forbidden"))
                    || Boolean.TRUE.equals(reportInfo.get("presetTable"))) {
                throw new BizException("FORBIDDEN", "当前维度表已开启预置列/预置表模式或未启用跨单位汇总，禁止执行跨单位维度汇总");
            }
        }

        // 1. 确定参与汇总的下级单位清单（默认直属下级，支持指定单位，排除本单位）
        Map<String, OrgAdapter.OrgNode> subtree = new LinkedHashMap<>();
        for (OrgAdapter.OrgNode org : orgAdapter.listSelfAndDescendants(targetCtx.getSourceCompId())) {
            subtree.put(org.getCompId(), org);
        }
        List<String> candidateComps;
        if (selectedCompIds == null || selectedCompIds.isEmpty()) {
            candidateComps = subtree.values().stream().filter(org -> targetCtx.getSourceCompId().equals(org.getParentCompId()))
                    .map(OrgAdapter.OrgNode::getCompId).toList();
        } else {
            candidateComps = selectedCompIds.stream()
                    .filter(c -> !c.equals(targetCtx.getSourceCompId()))
                    .distinct().toList();
        }
        if (candidateComps.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "未选择任何下级来源单位");
        }

        // 2. AT63：用汇总当天组织关系校验上下级混选与任务/编报范围
        List<String> hierarchyConflicts = orgAdapter.detectAncestorDescendantConflicts(candidateComps);
        if (!hierarchyConflicts.isEmpty()) {
            throw new BizException("HIERARCHY_CONFLICT", "同次汇总禁止同时选择存在上下级关系的单位：" + String.join("；", hierarchyConflicts));
        }
        Set<String> inTask = new HashSet<>();
        BatchQuery.forEach(jdbcTemplate, """
                SELECT SOURCE_COMP_ID FROM OOS_PC_AUDIT_TASK_SCOPE
                WHERE TASK_GID = :task AND SOURCE_COMP_ID IN (:ids) AND IS_DELETE = 0
                """, candidateComps, Map.of("task", targetCtx.getTaskGid()), rs -> inTask.add(rs.getString("SOURCE_COMP_ID")));
        for (String cid : candidateComps) {
            if (!subtree.containsKey(cid)) {
                orgAdapter.getOrg(cid);
                throw new BizException("FORBIDDEN", "所选单位不是当前汇总单位的下级: " + cid);
            }
            if (!inTask.contains(cid)) {
                throw new BizException("CONTEXT_MISMATCH", "所选单位不在当前监审任务范围内: " + cid);
            }
        }

        // 3. 逐单位核验来源整表取数资格（AT12 / AT62）
        List<Map<String, Object>> eligibleSources = new ArrayList<>();
        List<Map<String, Object>> missingSources = new ArrayList<>();

        Map<String, QualificationContext> contexts = loadSourceContexts(targetCtx, candidateComps);
        Map<Long, ApprovalService.QualificationResult> qualifications = approvalService.evaluateQualifications(contexts.values());
        for (String cid : candidateComps) {
            OrgAdapter.OrgNode org = subtree.get(cid);
            QualificationContext srcCtx = contexts.get(cid);
            if (srcCtx == null) {
                missingSources.add(Map.of("compId", cid, "compName", org.getCompName(), "reason", "该单位未纳入本资料编报范围或尚未初始化"));
                continue;
            }
            long srcRelId = srcCtx.relUnitGid();
            ApprovalService.QualificationResult qual = qualifications.get(srcRelId);
            if (!qual.isQualified()) {
                missingSources.add(Map.of("compId", cid, "compName", org.getCompName(),
                        "relUnitGid", srcRelId, "processNode", srcCtx.processNode(), "reason", qual.getReason()));
            } else {
                eligibleSources.add(Map.of("compId", cid, "compName", org.getCompName(),
                        "relUnitGid", srcRelId, "dataRev", srcCtx.dataRev(),
                        "businessState", srcCtx.businessState(), "qualifiedNode", qual.getQualifiedNode()));
            }
        }

        boolean allUnavailable = eligibleSources.isEmpty();
        boolean complete = missingSources.isEmpty();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("targetRelUnitGid", targetRelUnitGid);
        result.put("blockKey", blockKey);
        result.put("periodKey", periodKey != null && !periodKey.isBlank() ? periodKey : "TASK_PERIOD");
        result.put("expectedDataRev", targetCtx.getDataRev());
        result.put("expectedBindingRev", targetCtx.getBindingRev());
        result.put("allUnavailable", allUnavailable);
        result.put("complete", complete);
        result.put("eligibleSources", eligibleSources);
        result.put("missingSources", missingSources);
        result.put("message", allUnavailable
                ? "本次无可汇总数据：所有选中单位均尚未取得有效取数资格。原金额、人工调整与备注将原样保留，不会生成空草稿。"
                : (complete ? "全部 " + eligibleSources.size() + " 家来源单位已合格，可执行完整汇总。"
                : "共 " + eligibleSources.size() + " 家合格、" + missingSources.size() + " 家暂不可用，可先保存不完整草稿（补齐并重新汇总后方可提报）。"));
        return result;
    }

    private Map<String, QualificationContext> loadSourceContexts(WriteGuardService.InstanceContext target,
                                                                 Collection<String> compIds) {
        Map<String, QualificationContext> result = new HashMap<>();
        BatchQuery.forEach(jdbcTemplate, """
                SELECT u.REL_UNIT_GID, u.SOURCE_COMP_ID, u.CURRENT_ROUND_GID, u.TMPL_VERSION_GID, u.BINDING_REV,
                       u.DATA_REV, COALESCE(u.BUSINESS_STATE, 'HAS_DATA') AS BUSINESS_STATE, u.BLOCK_STATE_JSON,
                       r.ROUND_STATE, r.PROCESS_NODE
                FROM OOS_PC_SOURCE_IND_REL_UNIT u
                LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON r.ROUND_GID = u.CURRENT_ROUND_GID
                WHERE u.TASK_GID = :task AND u.DATA_VERSION_GID = :version AND u.SOURCE_INDEX_GID = :source
                  AND u.SOURCE_COMP_ID IN (:ids)
                """, compIds, Map.of("task", target.getTaskGid(), "version", target.getDataVersionGid(),
                        "source", target.getSourceIndexGid()),
                rs -> result.put(rs.getString("SOURCE_COMP_ID"), QualificationContext.read(rs)));
        return result;
    }

    /**
     * 执行跨单位汇总并原子写入（支持维度汇总 + H04 明细归集）。
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> executeAggregate(Long targetRelUnitGid, String blockKey, String periodKey,
                                                List<String> selectedCompIds, boolean allowIncomplete, String requestId) {
        Map<String, Object> preview = previewAggregate(targetRelUnitGid, blockKey, periodKey, selectedCompIds);
        boolean allUnavailable = Boolean.TRUE.equals(preview.get("allUnavailable"));
        boolean complete = Boolean.TRUE.equals(preview.get("complete"));

        // AT62：全部来源暂不可用时，保留原表（金额/人工调整/备注）且首次不生成空草稿
        if (allUnavailable) {
            throw new BizException("SOURCE_NOT_QUALIFIED",
                    "本次无可汇总数据，原数据已完整保留（首次不生成空草稿）",
                    ((List<Map<String, Object>>) preview.get("missingSources")).stream()
                            .map(m -> ValidationIssue.builder()
                                    .severity("BLOCKING").code("SOURCE_NOT_QUALIFIED")
                                    .compId(String.valueOf(m.get("compId")))
                                    .message(m.get("compName") + "：" + m.get("reason")).build())
                            .toList());
        }
        if (!complete && !allowIncomplete) {
            throw new BizException("SOURCE_INCOMPLETE", "存在未合格来源单位，如需先存不完整草稿请显式确认允许不完整汇总");
        }

        WriteGuardService.InstanceContext targetCtx = writeGuard.requireWritable(
                targetRelUnitGid, "AGGREGATE_EXEC",
                ((Number) preview.get("expectedDataRev")).intValue(),
                ((Number) preview.get("expectedBindingRev")).intValue());

        Map<String, Object> tmplDef = templateService.getVersionDetail(targetCtx.getTmplVersionGid());
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        Map<String, Object> block = blocks.stream().filter(b -> blockKey.equals(b.get("blockKey"))).findFirst().orElseThrow();
        String tableType = String.valueOf(block.get("tableType"));
        String storageMode = String.valueOf(block.get("storageMode"));
        String effPeriod = String.valueOf(preview.get("periodKey"));

        List<Map<String, Object>> eligibleSources = (List<Map<String, Object>>) preview.get("eligibleSources");
        List<Map<String, Object>> missingSources = (List<Map<String, Object>>) preview.get("missingSources");
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        long execGid = idGenerator.nextId();
        String reqId = (requestId != null && !requestId.isBlank()) ? requestId : ("AGG-" + execGid);
        // 基于稳定请求参数计算幂等哈希，避免相同 requestId 跨资料/跨数据块重放返回错误结果
        String requestHash = JsonUtils.sha256(Map.of(
                "targetRelUnitGid", targetRelUnitGid,
                "blockKey", blockKey,
                "periodKey", effPeriod,
                "allowIncomplete", allowIncomplete
        ));
        if (requestId != null && !requestId.isBlank()) {
            List<Map<String, Object>> dup = jdbcTemplate.queryForList(
                    "SELECT EXEC_GID, REQUEST_HASH, RESULT_JSON FROM OOS_PC_RPT_EXECUTION " +
                    "WHERE TASK_GID = ? AND EXEC_KIND = 'AGGREGATE' AND REQUEST_ID = ?",
                    targetCtx.getTaskGid(), reqId);
            if (!dup.isEmpty()) {
                String prevHash = dup.get(0).get("REQUEST_HASH") != null ? dup.get(0).get("REQUEST_HASH").toString() : "";
                if (!prevHash.isBlank() && !requestHash.equals(prevHash)) {
                    throw new BizException("IDEMPOTENT_CONFLICT", "幂等请求ID [" + reqId + "] 已使用且汇总参数不一致，拒绝重放");
                }
                Map<String, Object> prevRes = JsonUtils.parseMap(dup.get(0).get("RESULT_JSON"));
                Map<String, Object> ret = new LinkedHashMap<>(prevRes);
                ret.put("execGid", ((Number) dup.get(0).get("EXEC_GID")).longValue());
                ret.put("idempotent", true);
                return ret;
            }
        }

        int writtenRows = 0;
        if ("DIMENSION".equals(tableType)) {
            writtenRows = aggregateDimensionBlock(targetCtx, block, effPeriod, eligibleSources, user, now);
        } else {
            throw new BizException("FORBIDDEN", "明细/查询数据块禁止跨单位物理归集落库，请使用多单位穿透查看或规则跨单位聚合");
        }

        // 登记执行记录与全部来源（含合格与缺失），供后续下级改数时触发 AT64 依赖待更新
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_EXECUTION (EXEC_GID, TASK_GID, REL_UNIT_GID, BLOCK_KEY, EXEC_KIND, REQUEST_ID, REQUEST_HASH, " +
                "EXEC_STATE, EXPECTED_CONTEXT_JSON, RUN_CONFIG_JSON, RESULT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, ?, 'AGGREGATE', ?, ?, 'COMMITTED', ?, '{}', ?, ?, ?, ?, ?)",
                execGid, targetCtx.getTaskGid(), targetRelUnitGid, blockKey, reqId, requestHash,
                JsonUtils.toJson(preview), JsonUtils.toJson(Map.of("writtenRows", writtenRows, "complete", complete)),
                now, user, now, user);

        for (Map<String, Object> es : eligibleSources) {
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_EXEC_SOURCE (EXEC_SOURCE_GID, EXEC_GID, SOURCE_KEY, SOURCE_REL_UNIT_GID, " +
                    "SOURCE_BLOCK_KEY, SOURCE_STATE, SOURCE_SNAPSHOT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, ?, 'INCLUDED', ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), execGid, String.valueOf(es.get("compId")),
                    ((Number) es.get("relUnitGid")).longValue(), blockKey, JsonUtils.toJson(es), now, user, now, user);
        }
        for (Map<String, Object> ms : missingSources) {
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_EXEC_SOURCE (EXEC_SOURCE_GID, EXEC_GID, SOURCE_KEY, SOURCE_REL_UNIT_GID, " +
                    "SOURCE_BLOCK_KEY, SOURCE_STATE, SOURCE_SNAPSHOT_JSON, MISSING_REASON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, ?, 'MISSING', ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), execGid, String.valueOf(ms.get("compId")),
                    ms.get("relUnitGid") != null ? ((Number) ms.get("relUnitGid")).longValue() : null,
                    blockKey, JsonUtils.toJson(ms), String.valueOf(ms.get("reason")), now, user, now, user);
        }

        // 更新目标块完整性状态并清除 dependencyStale（先 FOR UPDATE 行锁，防并发读-改-写覆盖 BLOCK_STATE_JSON）
        List<String> lockedBsList = jdbcTemplate.queryForList(
                "SELECT BLOCK_STATE_JSON FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ? FOR UPDATE",
                String.class, targetRelUnitGid);
        Map<String, Object> bStates = new LinkedHashMap<>(
                lockedBsList.isEmpty() ? Map.of() : JsonUtils.parseMap(lockedBsList.get(0)));
        Map<String, Object> bs = bStates.get(blockKey) instanceof Map<?, ?> m
                ? new LinkedHashMap<>((Map<String, Object>) m) : new LinkedHashMap<>();
        bs.put("completeness", complete ? "COMPLETE" : "INCOMPLETE");
        bs.put("dependencyStale", false);
        bs.put("lastAggExecGid", String.valueOf(execGid));
        bs.put("missingSources", missingSources);
        bStates.put(blockKey, bs);
        jdbcTemplate.update(
                "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                JsonUtils.toJson(bStates), now, user, targetRelUnitGid);

        // 维度汇总完成后按依赖拓扑联动执行整表（含跨块）被标记为 RECALCULATE 的派生公式（H10 / AT46 / AT74）
        if ("DIMENSION".equals(tableType)) {
            calcService.executeCalculate(targetRelUnitGid, null, effPeriod, "RECALCULATE", true);
        }

        auditLogService.record(targetCtx.getTaskGid(), targetRelUnitGid, execGid, "UNIT_AGGREGATE", String.valueOf(execGid),
                blockKey, null, null, Map.of("complete", complete, "included", eligibleSources.size(), "missing", missingSources.size()),
                complete ? "跨单位完整汇总" : "跨单位不完整汇总(草稿)");

        return Map.of(
                "execGid", execGid,
                "complete", complete,
                "writtenRows", writtenRows,
                "includedCount", eligibleSources.size(),
                "missingSources", missingSources,
                "dataRev", writeGuard.loadContext(targetRelUnitGid).getDataRev()
        );
    }

    /**
     * 维度表按固定项目对齐求和（仅聚合 unitAggregation.fields 指定的数值字段，保留目标未参与字段和备注 AT47）。
     */
    @SuppressWarnings("unchecked")
    private int aggregateDimensionBlock(WriteGuardService.InstanceContext targetCtx, Map<String, Object> block,
                                        String periodKey, List<Map<String, Object>> eligibleSources, String user, Timestamp now) {
        String bk = String.valueOf(block.get("blockKey"));
        Map<String, Object> aggCfg = (Map<String, Object>) block.getOrDefault("unitAggregation", Map.of());
        Map<String, String> keyToCode = new HashMap<>();
        Set<String> validFieldCodes = new HashSet<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) block.get("fields")) {
            String fk = String.valueOf(f.get("fieldKey"));
            String fc = String.valueOf(f.get("fieldCode"));
            keyToCode.put(fk, fc);
            validFieldCodes.add(fc);
        }
        // @feature aggregate @rule AT74
        // 统一将 unitAggregation.fields 中的 fieldKey（兼容历史 fieldCode）映射为 fieldCode；取消空列表全量数值列兜底
        List<String> aggFields = new ArrayList<>();
        if (aggCfg.get("fields") instanceof List<?> l) {
            for (Object itemObj : l) {
                if (itemObj == null) continue;
                String raw = itemObj.toString().trim();
                if (raw.isEmpty()) continue;
                String mapped = keyToCode.getOrDefault(raw, raw);
                if (validFieldCodes.contains(mapped) && !aggFields.contains(mapped)) {
                    aggFields.add(mapped);
                }
            }
        }
        if (aggFields.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "当前维度块未配置有效的参与汇总数值字段，请先在模板设计器中勾选参与汇总字段");
        }

        // 精确按单元格粒度排除被标记为汇总后重算（RECALCULATE）的目标，避免 SPECIFIED_ITEM 误伤整列基础行求和
        Set<String> recalcWholeColCodes = new HashSet<>();
        Map<String, Set<String>> recalcCellsByItem = new HashMap<>();
        for (Map<String, Object> r : (List<Map<String, Object>>) block.getOrDefault("rules", List.of())) {
            if ("CALC".equals(r.get("rulePurpose")) && "RECALCULATE".equals(r.get("aggPhase"))) {
                Map<String, Object> t = (Map<String, Object>) r.get("target");
                if (t != null) {
                    String fk = String.valueOf(t.get("fieldKey"));
                    String targetCode = keyToCode.getOrDefault(fk, String.valueOf(t.getOrDefault("fieldCode", fk)));
                    String targetItem = t.get("itemKey") != null ? t.get("itemKey").toString().trim() : "*";
                    if (targetItem.isEmpty() || "*".equals(targetItem) || "CURRENT".equals(targetItem)) {
                        recalcWholeColCodes.add(targetCode);
                    } else {
                        recalcCellsByItem.computeIfAbsent(targetItem, k -> new HashSet<>()).add(targetCode);
                    }
                }
            }
        }
        List<String> sumFields = aggFields.stream().filter(fc -> !recalcWholeColCodes.contains(fc)).toList();

        // 汇总所有合格且有数据的下级来源值（NO_BUSINESS 空来源不补零，不影响有值之和）
        Map<String, Map<String, BigDecimal>> sums = new LinkedHashMap<>();
        Map<String, Set<String>> hasValue = new HashMap<>();
        for (Map<String, Object> es : eligibleSources) {
            if ("NO_BUSINESS".equals(es.get("businessState"))) continue;
            long srcRelId = ((Number) es.get("relUnitGid")).longValue();
            Map<String, Object> loaded = fillService.loadBlockRows(srcRelId, block, periodKey, 1, 50000);
            for (Map<String, Object> row : (List<Map<String, Object>>) loaded.get("rows")) {
                String ik = String.valueOf(row.get("itemKey"));
                Set<String> rowSkipCodes = recalcCellsByItem.getOrDefault(ik, Set.of());
                Map<String, Object> vals = (Map<String, Object>) row.getOrDefault("values", Map.of());
                for (String fc : sumFields) {
                    if (rowSkipCodes.contains(fc)) continue;
                    BigDecimal v = DecimalUtils.parse(vals.get(fc));
                    if (v != null) {
                        sums.computeIfAbsent(ik, k -> new LinkedHashMap<>())
                            .merge(fc, v, BigDecimal::add);
                        hasValue.computeIfAbsent(ik, k -> new HashSet<>()).add(fc);
                    }
                }
            }
        }

        // 只更新参与汇总的字段，目标备注及其他未参与字段原样保留（AT47 / H08）；若原已汇总格的下级全被清空，则同步置空消除旧值残留
        Map<String, Object> existingTarget = fillService.loadBlockRows(targetCtx.getRelUnitGid(), block, periodKey, 1, 50000);
        Map<String, Map<String, Object>> oldTargetByItem = new HashMap<>();
        for (Map<String, Object> er : (List<Map<String, Object>>) existingTarget.get("rows")) {
            if (er.get("itemKey") != null) {
                oldTargetByItem.put(String.valueOf(er.get("itemKey")), er);
            }
        }
        List<Map<String, Object>> patchRows = new ArrayList<>();
        for (Map<String, Object> item : (List<Map<String, Object>>) block.getOrDefault("items", List.of())) {
            String ik = String.valueOf(item.get("itemKey"));
            Set<String> rowSkipCodes = recalcCellsByItem.getOrDefault(ik, Set.of());
            Map<String, Object> oldRow = oldTargetByItem.getOrDefault(ik, Map.of());
            Map<String, Object> oldVals = (Map<String, Object>) oldRow.getOrDefault("values", Map.of());
            Map<String, Object> oldStates = (Map<String, Object>) oldRow.getOrDefault("valueStates", Map.of());
            Map<String, Object> patchVals = new LinkedHashMap<>();
            Map<String, Object> patchStates = new LinkedHashMap<>();
            for (String fc : sumFields) {
                if (rowSkipCodes.contains(fc)) continue;
                if (hasValue.getOrDefault(ik, Set.of()).contains(fc)) {
                    patchVals.put(fc, DecimalUtils.toCanonicalString(sums.get(ik).get(fc)));
                    patchStates.put(fc, "AGGREGATED");
                } else if (oldVals.get(fc) != null && "AGGREGATED".equals(oldStates.get(fc))) {
                    patchVals.put(fc, null);
                    patchStates.put(fc, "CLEARED");
                }
            }
            if (!patchVals.isEmpty()) {
                patchRows.add(Map.of("itemKey", ik, "values", patchVals, "valueStates", patchStates));
            }
        }
        if (!patchRows.isEmpty()) {
            fillService.saveGeneratedBlockData(targetCtx.getRelUnitGid(), bk, Map.of(
                    "periodKey", periodKey,
                    "rows", patchRows
            ));
        }
        return patchRows.size();
    }

    /**
     * H04 明细表跨单位归集：按来源实例归集生成独立记录，保留直接来源，不跨单位按资产号/凭证号去重，重汇总按范围重建。
     */
    @SuppressWarnings("unchecked")
    private int aggregateDetailBlock(WriteGuardService.InstanceContext targetCtx, Map<String, Object> block,
                                     String storageMode, String periodKey, List<Map<String, Object>> eligibleSources,
                                     String user, Timestamp now) {
        String bk = String.valueOf(block.get("blockKey"));
        // 清理目标范围内既有归集明细并重建（AT13 / H08）
        Map<String, Object> existing = fillService.loadBlockRows(targetCtx.getRelUnitGid(), block, periodKey, 1, 100000);
        List<String> deleteKeys = ((List<Map<String, Object>>) existing.get("rows")).stream()
                .map(r -> String.valueOf(r.get("recordKey"))).toList();

        List<Map<String, Object>> insertRows = new ArrayList<>();
        for (Map<String, Object> es : eligibleSources) {
            if ("NO_BUSINESS".equals(es.get("businessState"))) continue;
            long srcRelId = ((Number) es.get("relUnitGid")).longValue();
            String srcCompId = String.valueOf(es.get("compId"));
            Map<String, Object> srcLoaded = fillService.loadBlockRows(srcRelId, block, periodKey, 1, 100000);
            for (Map<String, Object> sr : (List<Map<String, Object>>) srcLoaded.get("rows")) {
                // 不按资产号/凭证号去重，使用 来源单位+源记录身份 生成唯一目标记录身份（超 64 字符时确定性哈希防 VARCHAR(64) 截断）
                String rawRecKey = "AGG_" + srcCompId + "_" + sr.get("recordKey");
                String newRecKey = rawRecKey.length() <= 64
                        ? rawRecKey
                        : ("AGG_" + JsonUtils.sha256(rawRecKey).substring(0, 32));
                insertRows.add(Map.of(
                        "recordKey", newRecKey,
                        "values", sr.getOrDefault("values", Map.of())
                ));
            }
        }

        if (!deleteKeys.isEmpty() || !insertRows.isEmpty()) {
            fillService.saveGeneratedBlockData(targetCtx.getRelUnitGid(), bk, Map.of(
                    "periodKey", periodKey,
                    "deleteRecordKeys", deleteKeys,
                    "rows", insertRows
            ));
        }
        return insertRows.size();
    }
}
