package com.pipeline.report.module.approval;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.*;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.kernel.guard.InstanceBusinessDataPort;
import com.pipeline.report.kernel.guard.InstanceLockPort;
import com.pipeline.report.kernel.period.PeriodResolver;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ApprovalService {

    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final WriteGuardService writeGuard;
    private final MenuAuthAdapter authAdapter;
    private final InstanceLockPort instances;
    // 工作台查询仍依赖审批资格。延迟获取填报实现，避免构造期循环依赖。
    private final ObjectProvider<InstanceBusinessDataPort> fillDataFacade;
    private final AuditLogService auditLogService;
    private final PeriodResolver periodResolver;

    @Data
    @Builder
    @AllArgsConstructor
    public static class QualificationResult {
        private boolean qualified;
        private String reason;
        private Long passActionGid;
        private String qualifiedNode;
    }

    /** 取数资格只依赖当前轮次、绑定修订与受审数据快照。 */
    public record QualificationContext(long relUnitGid, Long roundGid, String roundState, String processNode,
                                       long tmplVersionGid, int bindingRev, int dataRev, String businessState,
                                       Map<String, Object> blockState) {
        public static QualificationContext read(ResultSet rs) throws SQLException {
            return new QualificationContext(rs.getLong("REL_UNIT_GID"), rs.getObject("CURRENT_ROUND_GID") == null ? null : rs.getLong("CURRENT_ROUND_GID"),
                    rs.getString("ROUND_STATE"), Objects.requireNonNullElse(rs.getString("PROCESS_NODE"), "DRAFT"),
                    rs.getLong("TMPL_VERSION_GID"), rs.getInt("BINDING_REV"), rs.getInt("DATA_REV"),
                    rs.getString("BUSINESS_STATE"), JsonUtils.parseMap(rs.getString("BLOCK_STATE_JSON")));
        }
    }

    /**
     * 派生整表取数资格（A09 / A10 / AT14 / AT22 / F01）。
     * 绝不读取可手工篡改的布尔字段，严格核对当前轮次真实 PASS 动作与当前全块修订快照。
     */
    public QualificationResult evaluateQualification(Long relUnitGid) {
        WriteGuardService.InstanceContext ctx = writeGuard.loadContext(relUnitGid);
        QualificationContext snapshot = new QualificationContext(relUnitGid, ctx.getCurrentRoundGid(), ctx.getRoundState(),
                ctx.getProcessNode(), ctx.getTmplVersionGid(), ctx.getBindingRev(), ctx.getDataRev(),
                ctx.getBusinessState(), ctx.getBlockState());
        return evaluateQualifications(List.of(snapshot)).get(relUnitGid);
    }

    private record PassAction(long id, String fromNode, String snapshotJson) {}

    public Map<Long, QualificationResult> evaluateQualifications(Collection<QualificationContext> contexts) {
        Map<Long, PassAction> passes = new HashMap<>();
        BatchQuery.forEach(jdbcTemplate, """
                SELECT a.ROUND_GID, a.ACTION_GID, a.FROM_NODE, a.REVIEWED_SNAPSHOT_JSON
                FROM OOS_PC_RPT_APPROVAL_ACTION a
                JOIN (SELECT ROUND_GID, MAX(ACTION_GID) AS ACTION_GID FROM OOS_PC_RPT_APPROVAL_ACTION
                      WHERE ROUND_GID IN (:ids) AND ACTION_TYPE = 'PASS' AND FROM_NODE IN ('MGMT_REVIEW', 'LEGAL_AUDIT')
                      GROUP BY ROUND_GID) latest ON latest.ACTION_GID = a.ACTION_GID
                """, contexts.stream().map(QualificationContext::roundGid).toList(), Map.of(),
                rs -> passes.put(rs.getLong("ROUND_GID"), new PassAction(rs.getLong("ACTION_GID"),
                        rs.getString("FROM_NODE"), rs.getString("REVIEWED_SNAPSHOT_JSON"))));
        Map<Long, QualificationResult> results = new HashMap<>();
        for (QualificationContext ctx : contexts) {
            results.put(ctx.relUnitGid(), evaluateQualification(ctx, passes.get(ctx.roundGid())));
        }
        return results;
    }

    private QualificationResult evaluateQualification(QualificationContext ctx, PassAction pass) {
        if (ctx.roundGid() == null) {
            return QualificationResult.builder().qualified(false).reason("无有效审批轮次").build();
        }
        if ("INVALIDATED".equals(ctx.roundState())) {
            return QualificationResult.builder().qualified(false).reason("当前审批轮次已失效").build();
        }

        // 不完整汇总草稿绝对不具备取数资格
        for (Object v : ctx.blockState().values()) {
            if (v instanceof Map<?, ?> m && "INCOMPLETE".equals(m.get("completeness"))) {
                return QualificationResult.builder().qualified(false).reason("汇总结果不完整").build();
            }
        }

        if (pass == null) {
            String reason = switch (ctx.processNode()) {
                case "DRAFT", "MGMT_FILL" -> "未提报";
                case "MGMT_AUDIT" -> "管理审核中（尚未到达合格节点）";
                case "MGMT_REVIEW" -> "管理复核中（尚未通过）";
                case "LEGAL_FILL" -> "法人填报中（无有效审批凭据）";
                case "LEGAL_AUDIT" -> "法人审核中（尚未通过）";
                default -> "未取得取数资格";
            };
            return QualificationResult.builder().qualified(false).reason(reason).build();
        }

        Map<String, Object> snap = JsonUtils.parseMap(pass.snapshotJson());
        long snapTmplVer = snap.get("tmplVersionGid") != null ? Long.parseLong(snap.get("tmplVersionGid").toString()) : -1;
        int snapBindingRev = snap.get("bindingRev") != null ? Integer.parseInt(snap.get("bindingRev").toString()) : -1;
        int snapDataRev = snap.get("dataRev") != null ? Integer.parseInt(snap.get("dataRev").toString()) : -1;
        String snapBizState = String.valueOf(snap.getOrDefault("businessState", ""));

        if (snapTmplVer != ctx.tmplVersionGid() || snapBindingRev != ctx.bindingRev()) {
            return QualificationResult.builder().qualified(false).reason("模板绑定版本已变更，原凭据失效").build();
        }
        if (snapDataRev != ctx.dataRev() || !snapBizState.equals(ctx.businessState())) {
            return QualificationResult.builder().qualified(false).reason("受审块数据或无业务声明已修改，原取数资格已失效，需重新审核恢复").build();
        }

        return QualificationResult.builder()
                .qualified(true)
                .reason("已取得有效取数资格(" + pass.fromNode() + "通过)")
                .passActionGid(pass.id())
                .qualifiedNode(pass.fromNode())
                .build();
    }

    /**
     * 整表提报（A01～A08 / AT12 / AT15 / 用户确认：提报必须有数据或已显式声明无相关业务）。
     */
    // @feature approval @rule AT65
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> submit(Long relUnitGid, String reportBasis, Integer expectedDataRev,
                                      boolean ignoredHasData, String requestId) {
        instances.lockReadable(List.of(relUnitGid), false, "REPORT_FILL");
        String reqId = (requestId != null && !requestId.isBlank()) ? requestId : ("SUB-" + UUID.randomUUID());
        Map<String, Object> reqBody = Map.of(
                "op", "SUBMIT",
                "relUnitGid", relUnitGid,
                "reportBasis", reportBasis != null ? reportBasis.toUpperCase() : "MANAGEMENT"
        );
        String reqHash = JsonUtils.sha256(reqBody);

        // 幂等检查必须在节点可写校验之前：防止首次提报成功后因网络超时重放被误判 NODE_READONLY
        List<Map<String, Object>> existed = jdbcTemplate.queryForList(
                "SELECT ACTION_GID, TO_NODE, REQUEST_HASH FROM OOS_PC_RPT_APPROVAL_ACTION WHERE REL_UNIT_GID = ? AND REQUEST_ID = ?",
                relUnitGid, reqId);
        if (!existed.isEmpty()) {
            String prevHash = String.valueOf(existed.get(0).get("REQUEST_HASH"));
            if (!reqHash.equals(prevHash)) {
                throw new BizException("IDEMPOTENT_CONFLICT", "幂等请求ID [" + reqId + "] 已使用且参数不一致，拒绝重放");
            }
            return Map.of("relUnitGid", relUnitGid, "processNode", existed.get(0).get("TO_NODE"), "idempotent", true);
        }

        WriteGuardService.InstanceContext ctx = writeGuard.requireWritable(relUnitGid, "REPORT_FILL", expectedDataRev, null);

        // 1. 跨单位汇总不完整草稿禁止提报（AT12 / H05）
        for (Map.Entry<String, Object> e : ctx.getBlockState().entrySet()) {
            if (e.getValue() instanceof Map<?, ?> m && "INCOMPLETE".equals(((Map<String, Object>) m).get("completeness"))) {
                throw new BizException("SOURCE_INCOMPLETE", "数据块 [" + e.getKey() + "] 为不完整汇总草稿，补齐并重新汇总后方可提报");
            }
        }

        // 2. 用户确认（AT65）：提报必须有数据，或已显式声明“无相关业务”
        boolean hasData = fillDataFacade.getObject().hasAnyBusinessData(relUnitGid);
        if (!"NO_BUSINESS".equals(ctx.getBusinessState()) && !hasData) {
            throw new BizException("VALIDATION_ERROR", "当前资料尚未填报任何业务数据；若本期无相关业务，请先显式声明“无相关业务”后再提报");
        }

        // 3. 提报校验开关检查（A08 / AT15）：遍历模板全部非查询块，防止空 BLOCK_STATE_JSON 绕过强校验
        if (ctx.isRequireValidation() && !"NO_BUSINESS".equals(ctx.getBusinessState())) {
            List<String> requiredBlocks = jdbcTemplate.queryForList(
                    "SELECT BLOCK_KEY FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ? AND TABLE_TYPE <> 'QUERY'",
                    String.class, ctx.getTmplVersionGid());
            var mp = periodResolver.resolve(relUnitGid);
            String defaultPeriod = periodResolver.defaultPeriod(mp);
            for (String bk : requiredBlocks) {
                for (String period : periodResolver.allowedPeriods(mp)) {
                    Map<String, Object> m = PeriodResolver.readBlockState(ctx.getBlockState(), bk, period, defaultPeriod);
                    if (m.isEmpty()) {
                        throw new BizException("VALIDATION_ERROR",
                                "本报表已开启提报前强校验，请先对期间 [" + period + "] 数据块 [" + bk + "] 执行整表校验并全部通过后再提报");
                    }
                    String vs = String.valueOf(m.getOrDefault("validationStatus", "UNKNOWN"));
                    Object vRev = m.get("validatedDataRev");
                    if (!"PASSED".equals(vs) || vRev == null || Integer.parseInt(vRev.toString()) != ctx.getDataRev()) {
                        throw new BizException("VALIDATION_ERROR",
                                "本报表已开启提报前强校验，请先对期间 [" + period + "] 数据块 [" + bk + "] 执行整表校验并全部通过后再提报");
                    }
                }
            }
        }

        // 4. 确定口径与目标审批节点
        String fromNode = ctx.getProcessNode();
        String effectiveBasis = ctx.getReportBasis();
        String toNode;
        if ("DRAFT".equals(fromNode)) {
            effectiveBasis = (reportBasis != null && "LEGAL".equalsIgnoreCase(reportBasis)) ? "LEGAL" : "MANAGEMENT";
            toNode = "LEGAL".equals(effectiveBasis) ? "LEGAL_AUDIT" : "MGMT_AUDIT";
        } else if ("MGMT_FILL".equals(fromNode)) {
            effectiveBasis = "MANAGEMENT";
            toNode = "MGMT_AUDIT";
        } else if ("LEGAL_FILL".equals(fromNode)) {
            effectiveBasis = effectiveBasis != null ? effectiveBasis : "LEGAL";
            toNode = "LEGAL_AUDIT";
        } else {
            throw new BizException("NODE_READONLY", "当前节点不允许提报: " + fromNode);
        }

        CurrentUser user = UserContext.require();
        Timestamp now = Timestamp.from(Instant.now());
        Map<String, Object> snap = buildAuditSnapshot(ctx);

        int roundUpdated = jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_APPROVAL_ROUND SET REPORT_BASIS = ?, PROCESS_NODE = ?, ROUND_REV = ROUND_REV + 1, " +
                "SNAPSHOT_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE ROUND_GID = ? AND ROUND_REV = ? AND PROCESS_NODE = ?",
                effectiveBasis, toNode, JsonUtils.toJson(snap), now, user.getUsername(),
                ctx.getCurrentRoundGid(), ctx.getRoundRev(), fromNode);
        if (roundUpdated == 0) {
            throw new BizException("REV_CONFLICT", "审批状态已被并发更新，请刷新后重试", null, true);
        }

        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_APPROVAL_ACTION (ACTION_GID, ROUND_GID, REL_UNIT_GID, REQUEST_ID, REQUEST_HASH, " +
                "ACTION_TYPE, FROM_NODE, TO_NODE, ACTOR, ACTED_AT, REASON, REVIEWED_SNAPSHOT_JSON, POLICY_SNAPSHOT_JSON) " +
                "VALUES (?, ?, ?, ?, ?, 'SUBMIT', ?, ?, ?, ?, ?, ?, '{}')",
                idGenerator.nextId(), ctx.getCurrentRoundGid(), relUnitGid, reqId, reqHash,
                fromNode, toNode, user.getUsername(), now, "整表提报(" + effectiveBasis + ")", JsonUtils.toJson(snap));

        jdbcTemplate.update(
                "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET REPORT_STATUS = 1, UPLOAD_NUM = COALESCE(UPLOAD_NUM, 0) + 1, " +
                "REPO_TIME = ?, DEAL_USER = ?, RETURN_REASON = NULL, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                now, user.getUserId(), now, user.getUsername(), relUnitGid);

        auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "APPROVAL_SUBMIT", String.valueOf(relUnitGid),
                null, null, Map.of("node", fromNode), Map.of("node", toNode, "basis", effectiveBasis), "整表提报");
        return Map.of("relUnitGid", relUnitGid, "fromNode", fromNode, "processNode", toNode, "reportBasis", effectiveBasis);
    }

    /**
     * 整表审核/复核（PASS / RETURN，含三岗互斥与 F01 退回持久失效屏障）。
     */
    @Transactional
    public Map<String, Object> review(Long relUnitGid, String actionType, String reason, String expectedNode, String requestId) {
        var ctx = new WriteGuardService.InstanceContext(
                instances.lockReadable(List.of(relUnitGid), false, "APPROVAL_CENTER").get(relUnitGid));
        if (ctx.isQueryOnly()) {
            throw new BizException("FORBIDDEN", "查询类资料不参与审核流转，禁止执行审核操作");
        }
        CurrentUser user = UserContext.require();

        writeGuard.requireTaskAndBindingActive(ctx);
        if (ctx.isEffectiveFrozen()) {
            throw new BizException("FROZEN", "当前资料已冻结，禁止审批流转");
        }
        String reqId = (requestId != null && !requestId.isBlank()) ? requestId : ("REV-" + UUID.randomUUID());
        Map<String, Object> reqBody = Map.of(
                "op", "REVIEW",
                "relUnitGid", relUnitGid,
                "actionType", actionType != null ? actionType.toUpperCase() : "",
                "reason", reason != null ? reason : ""
        );
        String reqHash = JsonUtils.sha256(reqBody);
        List<Map<String, Object>> existed = jdbcTemplate.queryForList(
                "SELECT TO_NODE, REQUEST_HASH FROM OOS_PC_RPT_APPROVAL_ACTION WHERE REL_UNIT_GID = ? AND REQUEST_ID = ?",
                relUnitGid, reqId);
        if (!existed.isEmpty()) {
            String prevHash = String.valueOf(existed.get(0).get("REQUEST_HASH"));
            if (!reqHash.equals(prevHash)) {
                throw new BizException("IDEMPOTENT_CONFLICT", "幂等请求ID [" + reqId + "] 已使用且参数不一致，拒绝重放");
            }
            return Map.of("relUnitGid", relUnitGid, "processNode", existed.get(0).get("TO_NODE"), "idempotent", true);
        }

        String fromNode = ctx.getProcessNode();
        if (expectedNode != null && !expectedNode.equals(fromNode)) {
            throw new BizException("REV_CONFLICT", "审批节点已发生变化（当前为 " + fromNode + "），请刷新后重试", null, true);
        }
        if (!Set.of("MGMT_AUDIT", "MGMT_REVIEW", "LEGAL_AUDIT", "LEGAL_REVIEW").contains(fromNode)) {
            throw new BizException("NODE_READONLY", "当前节点 [" + fromNode + "] 不处于待审核/复核状态");
        }

        // 三岗互斥校验：复核节点比对本轮全部提报人与审核人（一轮可能有两段提报与两段审核；排除 MGMT_REVIEW 复核动作以免三岗在法人复核死锁）
        Set<String> roundParticipants = new HashSet<>(jdbcTemplate.queryForList(
                "SELECT DISTINCT ACTOR FROM OOS_PC_RPT_APPROVAL_ACTION " +
                "WHERE ROUND_GID = ? " +
                "AND (ACTION_TYPE = 'SUBMIT' " +
                "OR (ACTION_TYPE = 'PASS' AND FROM_NODE IN ('MGMT_AUDIT', 'LEGAL_AUDIT')))",
                String.class, ctx.getCurrentRoundGid()));
        authAdapter.checkReviewerExclusion(fromNode, roundParticipants);

        Timestamp now = Timestamp.from(Instant.now());
        Map<String, Object> snap = buildAuditSnapshot(ctx);

        if ("PASS".equalsIgnoreCase(actionType)) {
            String toNode = switch (fromNode) {
                case "MGMT_AUDIT" -> "MGMT_REVIEW";
                case "MGMT_REVIEW" -> "LEGAL_FILL";
                case "LEGAL_AUDIT" -> "LEGAL_REVIEW";
                case "LEGAL_REVIEW" -> "COMPLETED";
                default -> throw new BizException("NODE_READONLY", "非法流转节点");
            };
            String nextRoundState = "COMPLETED".equals(toNode) ? "CLOSED" : "OPEN";

            int roundUpdated = jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_APPROVAL_ROUND SET PROCESS_NODE = ?, ROUND_STATE = ?, ROUND_REV = ROUND_REV + 1, " +
                    "SNAPSHOT_JSON = ?, CLOSED_AT = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                    "WHERE ROUND_GID = ? AND ROUND_REV = ? AND PROCESS_NODE = ?",
                    toNode, nextRoundState, JsonUtils.toJson(snap), "CLOSED".equals(nextRoundState) ? now : null,
                    now, user.getUsername(), ctx.getCurrentRoundGid(), ctx.getRoundRev(), fromNode);
            if (roundUpdated == 0) {
                throw new BizException("REV_CONFLICT", "审批状态已被他人并发办理，请刷新后重试", null, true);
            }

            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_APPROVAL_ACTION (ACTION_GID, ROUND_GID, REL_UNIT_GID, REQUEST_ID, REQUEST_HASH, " +
                    "ACTION_TYPE, FROM_NODE, TO_NODE, ACTOR, ACTED_AT, REASON, REVIEWED_SNAPSHOT_JSON, POLICY_SNAPSHOT_JSON) " +
                    "VALUES (?, ?, ?, ?, ?, 'PASS', ?, ?, ?, ?, ?, ?, '{}')",
                    idGenerator.nextId(), ctx.getCurrentRoundGid(), relUnitGid, reqId, reqHash,
                    fromNode, toNode, user.getUsername(), now, reason != null ? reason : "审核通过", JsonUtils.toJson(snap));

            int auditStatusSummary = Set.of("LEGAL_FILL", "LEGAL_REVIEW", "COMPLETED").contains(toNode) ? 1 : 0;
            jdbcTemplate.update(
                    "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET AUDIT_STATUS = ?, AUDIT_TIME = ?, APPRROVE_USER = ?, " +
                    "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                    auditStatusSummary, now, user.getUserId(), now, user.getUsername(), relUnitGid);

            auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "APPROVAL_PASS", String.valueOf(relUnitGid),
                    null, null, Map.of("node", fromNode), Map.of("node", toNode), reason != null ? reason : "整表审核通过");
            return Map.of("relUnitGid", relUnitGid, "fromNode", fromNode, "processNode", toNode,
                    "qualification", evaluateQualification(relUnitGid));
        } else if ("RETURN".equalsIgnoreCase(actionType)) {
            if (reason == null || reason.isBlank()) {
                throw new BizException("VALIDATION_ERROR", "退回整表时必须填写退回原因");
            }
            String returnToNode = fromNode.startsWith("MGMT") ? "MGMT_FILL" : "LEGAL_FILL";

            // F01 退回持久失效屏障：CAS 失效旧轮次，并在同事务新建下一序号无 PASS 的 OPEN 轮次
            int roundUpdated = jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_APPROVAL_ROUND SET ROUND_STATE = 'INVALIDATED', CLOSED_AT = ?, ROUND_REV = ROUND_REV + 1, " +
                    "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE ROUND_GID = ? AND ROUND_REV = ? AND PROCESS_NODE = ?",
                    now, now, user.getUsername(), ctx.getCurrentRoundGid(), ctx.getRoundRev(), fromNode);
            if (roundUpdated == 0) {
                throw new BizException("REV_CONFLICT", "审批状态已被他人并发办理，请刷新后重试", null, true);
            }

            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_APPROVAL_ACTION (ACTION_GID, ROUND_GID, REL_UNIT_GID, REQUEST_ID, REQUEST_HASH, " +
                    "ACTION_TYPE, FROM_NODE, TO_NODE, ACTOR, ACTED_AT, REASON, REVIEWED_SNAPSHOT_JSON, POLICY_SNAPSHOT_JSON) " +
                    "VALUES (?, ?, ?, ?, ?, 'RETURN', ?, ?, ?, ?, ?, ?, '{}')",
                    idGenerator.nextId(), ctx.getCurrentRoundGid(), relUnitGid, reqId, reqHash,
                    fromNode, returnToNode, user.getUsername(), now, reason, JsonUtils.toJson(snap));

            Integer maxNo = jdbcTemplate.queryForObject(
                    "SELECT COALESCE(MAX(ROUND_NO), 0) FROM OOS_PC_RPT_APPROVAL_ROUND WHERE REL_UNIT_GID = ?",
                    Integer.class, relUnitGid);
            long newRoundGid = idGenerator.nextId();
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_APPROVAL_ROUND (ROUND_GID, REL_UNIT_GID, ROUND_NO, REPORT_BASIS, PROCESS_NODE, " +
                    "ROUND_STATE, ROUND_REV, SNAPSHOT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, ?, 'OPEN', 1, '{}', ?, ?, ?, ?)",
                    newRoundGid, relUnitGid, (maxNo == null ? 0 : maxNo) + 1, ctx.getReportBasis(), returnToNode,
                    now, user.getUsername(), now, user.getUsername());

            jdbcTemplate.update(
                    "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET CURRENT_ROUND_GID = ?, REPORT_STATUS = 0, AUDIT_STATUS = 0, " +
                    "RETURN_REASON = ?, AUDIT_TIME = ?, APPRROVE_USER = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                    newRoundGid, reason, now, user.getUserId(), now, user.getUsername(), relUnitGid);

            auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "APPROVAL_RETURN", String.valueOf(relUnitGid),
                    null, null, Map.of("node", fromNode), Map.of("node", returnToNode, "reason", reason), "整表退回并失效旧轮次");
            return Map.of("relUnitGid", relUnitGid, "fromNode", fromNode, "processNode", returnToNode,
                    "qualification", evaluateQualification(relUnitGid));
        } else {
            throw new BizException("VALIDATION_ERROR", "不支持的审批动作: " + actionType);
        }
    }

    /**
     * 撤回（A13 / Q12 用户确认：下一节点尚未办理时允许撤回，未改数保留已有有效凭据）。
     */
    @Transactional
    public Map<String, Object> withdraw(Long relUnitGid, String requestId) {
        var ctx = new WriteGuardService.InstanceContext(
                instances.lockReadable(List.of(relUnitGid), false, "WITHDRAW").get(relUnitGid));
        if (ctx.isQueryOnly()) {
            throw new BizException("FORBIDDEN", "查询类资料不参与提报审批，禁止执行撤回操作");
        }
        CurrentUser user = UserContext.require();
        writeGuard.requireTaskAndBindingActive(ctx);
        if (ctx.isEffectiveFrozen()) {
            throw new BizException("FROZEN", "当前资料已冻结，禁止撤回");
        }

        String reqId = (requestId != null && !requestId.isBlank()) ? requestId : ("WDR-" + UUID.randomUUID());
        String reqHash = JsonUtils.sha256(Map.of("op", "WITHDRAW", "relUnitGid", relUnitGid));
        List<Map<String, Object>> existed = jdbcTemplate.queryForList(
                "SELECT TO_NODE, REQUEST_HASH FROM OOS_PC_RPT_APPROVAL_ACTION WHERE REL_UNIT_GID = ? AND REQUEST_ID = ?",
                relUnitGid, reqId);
        if (!existed.isEmpty()) {
            if (!reqHash.equals(String.valueOf(existed.get(0).get("REQUEST_HASH")))) {
                throw new BizException("IDEMPOTENT_CONFLICT", "幂等请求ID [" + reqId + "] 已使用且参数不一致，拒绝重放");
            }
            return Map.of("relUnitGid", relUnitGid, "processNode", existed.get(0).get("TO_NODE"), "idempotent", true);
        }

        String fromNode = ctx.getProcessNode();
        String toNode;
        if ("MGMT_AUDIT".equals(fromNode)) {
            Integer roundNo = jdbcTemplate.queryForObject(
                    "SELECT ROUND_NO FROM OOS_PC_RPT_APPROVAL_ROUND WHERE ROUND_GID = ?", Integer.class, ctx.getCurrentRoundGid());
            toNode = (roundNo != null && roundNo > 1) ? "MGMT_FILL" : "DRAFT";
        } else if ("LEGAL_AUDIT".equals(fromNode)) {
            Integer roundNo = jdbcTemplate.queryForObject(
                    "SELECT ROUND_NO FROM OOS_PC_RPT_APPROVAL_ROUND WHERE ROUND_GID = ?", Integer.class, ctx.getCurrentRoundGid());
            Integer legalFillCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_APPROVAL_ACTION WHERE ROUND_GID = ? AND (FROM_NODE = 'LEGAL_FILL' OR TO_NODE = 'LEGAL_FILL')",
                    Integer.class, ctx.getCurrentRoundGid());
            QualificationResult qual = evaluateQualification(relUnitGid);
            toNode = (qual.isQualified() || "MANAGEMENT".equals(ctx.getReportBasis())
                    || (roundNo != null && roundNo > 1) || (legalFillCount != null && legalFillCount > 0))
                    ? "LEGAL_FILL" : "DRAFT";
        } else {
            throw new BizException("NODE_READONLY", "仅当处于待管理审核(MGMT_AUDIT)或待法人审核(LEGAL_AUDIT)且审批人尚未办理时允许撤回；当前节点: " + fromNode);
        }

        Timestamp now = Timestamp.from(Instant.now());
        Map<String, Object> snap = buildAuditSnapshot(ctx);

        int roundUpdated = jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_APPROVAL_ROUND SET PROCESS_NODE = ?, REPORT_BASIS = ?, ROUND_REV = ROUND_REV + 1, " +
                "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE ROUND_GID = ? AND ROUND_REV = ? AND PROCESS_NODE = ?",
                toNode, "DRAFT".equals(toNode) ? null : ctx.getReportBasis(), now, user.getUsername(),
                ctx.getCurrentRoundGid(), ctx.getRoundRev(), fromNode);
        if (roundUpdated == 0) {
            throw new BizException("REV_CONFLICT", "审批节点已被并发办理，无法撤回，请刷新后查看", null, true);
        }

        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_APPROVAL_ACTION (ACTION_GID, ROUND_GID, REL_UNIT_GID, REQUEST_ID, REQUEST_HASH, " +
                "ACTION_TYPE, FROM_NODE, TO_NODE, ACTOR, ACTED_AT, REASON, REVIEWED_SNAPSHOT_JSON, POLICY_SNAPSHOT_JSON) " +
                "VALUES (?, ?, ?, ?, ?, 'WITHDRAW', ?, ?, ?, ?, '用户撤回提报', ?, '{}')",
                idGenerator.nextId(), ctx.getCurrentRoundGid(), relUnitGid, reqId, reqHash,
                fromNode, toNode, user.getUsername(), now, JsonUtils.toJson(snap));

        jdbcTemplate.update(
                "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET REPORT_STATUS = 0, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                now, user.getUsername(), relUnitGid);

        auditLogService.record(ctx.getTaskGid(), relUnitGid, null, "APPROVAL_WITHDRAW", String.valueOf(relUnitGid),
                null, null, Map.of("node", fromNode), Map.of("node", toNode), "撤回提报");
        return Map.of("relUnitGid", relUnitGid, "fromNode", fromNode, "processNode", toNode,
                "qualification", evaluateQualification(relUnitGid));
    }

    public List<Map<String, Object>> listApprovalHistory(Long relUnitGid) {
        writeGuard.requireReadable(relUnitGid);
        return jdbcTemplate.query(
                "SELECT a.ACTION_GID, a.ROUND_GID, r.ROUND_NO, r.ROUND_STATE, a.ACTION_TYPE, a.FROM_NODE, a.TO_NODE, " +
                "a.REASON, a.ACTOR, a.ACTED_AT " +
                "FROM OOS_PC_RPT_APPROVAL_ACTION a JOIN OOS_PC_RPT_APPROVAL_ROUND r ON a.ROUND_GID = r.ROUND_GID " +
                "WHERE a.REL_UNIT_GID = ? ORDER BY a.ACTION_GID DESC",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("actionGid", rs.getLong("ACTION_GID"));
                    m.put("roundGid", rs.getLong("ROUND_GID"));
                    m.put("roundNo", rs.getInt("ROUND_NO"));
                    m.put("roundState", rs.getString("ROUND_STATE"));
                    m.put("actionType", rs.getString("ACTION_TYPE"));
                    m.put("fromNode", rs.getString("FROM_NODE"));
                    m.put("toNode", rs.getString("TO_NODE"));
                    m.put("reason", rs.getString("REASON"));
                    m.put("operator", rs.getString("ACTOR"));
                    m.put("operatedAt", rs.getTimestamp("ACTED_AT") != null ? rs.getTimestamp("ACTED_AT").toInstant() : null);
                    return m;
                },
                relUnitGid
        );
    }

    private Map<String, Object> buildAuditSnapshot(WriteGuardService.InstanceContext ctx) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("tmplVersionGid", ctx.getTmplVersionGid());
        snap.put("bindingRev", ctx.getBindingRev());
        snap.put("dataRev", ctx.getDataRev());
        snap.put("businessState", ctx.getBusinessState());
        snap.put("blockStates", ctx.getBlockState());
        return snap;
    }
}
