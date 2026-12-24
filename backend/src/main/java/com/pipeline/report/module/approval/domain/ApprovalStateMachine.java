package com.pipeline.report.module.approval.domain;
import com.pipeline.report.shared.identity.UserContext;

import com.pipeline.report.shared.error.BizException;

import java.util.Set;

/**
 * 整表审批纯领域状态机（零 Spring / JDBC / UserContext 依赖，严守 ARCH-02）。
 * 集中声明合法节点、可写节点集、管理/法人口径转移矩阵、三岗互斥、撤回与已办结重开规则。
 */
// @feature approval @rule A01
public final class ApprovalStateMachine {

    public static final String NODE_DRAFT = "DRAFT";
    public static final String NODE_MGMT_FILL = "MGMT_FILL";
    public static final String NODE_MGMT_AUDIT = "MGMT_AUDIT";
    public static final String NODE_MGMT_REVIEW = "MGMT_REVIEW";
    public static final String NODE_LEGAL_FILL = "LEGAL_FILL";
    public static final String NODE_LEGAL_AUDIT = "LEGAL_AUDIT";
    public static final String NODE_LEGAL_REVIEW = "LEGAL_REVIEW";
    public static final String NODE_COMPLETED = "COMPLETED";

    public static final String BASIS_MANAGEMENT = "MANAGEMENT";
    public static final String BASIS_LEGAL = "LEGAL";

    public static final String ROUND_OPEN = "OPEN";
    public static final String ROUND_CLOSED = "CLOSED";
    public static final String ROUND_INVALIDATED = "INVALIDATED";

    public static final Set<String> ALL_NODES = Set.of(
            NODE_DRAFT, NODE_MGMT_FILL, NODE_MGMT_AUDIT, NODE_MGMT_REVIEW,
            NODE_LEGAL_FILL, NODE_LEGAL_AUDIT, NODE_LEGAL_REVIEW, NODE_COMPLETED
    );

    public static final Set<String> WRITABLE_NODES = Set.of(
            NODE_DRAFT, NODE_MGMT_FILL, NODE_LEGAL_FILL
    );

    public static final Set<String> REVIEWABLE_NODES = Set.of(
            NODE_MGMT_AUDIT, NODE_MGMT_REVIEW, NODE_LEGAL_AUDIT, NODE_LEGAL_REVIEW
    );

    public static final Set<String> AUDIT_NODES = Set.of(
            NODE_MGMT_AUDIT, NODE_LEGAL_AUDIT
    );

    public static final Set<String> REVIEW_NODES = Set.of(
            NODE_MGMT_REVIEW, NODE_LEGAL_REVIEW
    );

    public static final Set<String> WITHDRAWABLE_NODES = Set.of(
            NODE_MGMT_AUDIT, NODE_LEGAL_AUDIT
    );

    public static final Set<String> QUALIFYING_PASS_NODES = Set.of(
            NODE_MGMT_REVIEW, NODE_LEGAL_AUDIT
    );

    public static final Set<String> AUDIT_STATUS_PASSED_NODES = Set.of(
            NODE_LEGAL_FILL, NODE_LEGAL_REVIEW, NODE_COMPLETED
    );

    private ApprovalStateMachine() {}

    public record SubmitTransition(String effectiveBasis, String toNode) {}

    public record ReviewTransition(String actionType, String toNode, String nextRoundState,
                                   boolean auditedSummary, boolean invalidatesRound, String normalizedReason) {}

    public record WithdrawTransition(String toNode, String nextReportBasis) {}

    public static boolean isValidNode(String node) {
        return node != null && ALL_NODES.contains(node);
    }

    public static boolean isWritableNode(String node) {
        return node != null && WRITABLE_NODES.contains(node);
    }

    public static boolean isReviewableNode(String node) {
        return node != null && REVIEWABLE_NODES.contains(node);
    }

    /** 解析整表提报状态转移（A01~A07）。 */
    // @feature approval @rule A04
    public static SubmitTransition resolveSubmitTransition(String fromNode, String requestedBasis, String currentBasis) {
        if (NODE_DRAFT.equals(fromNode)) {
            String effectiveBasis = (requestedBasis != null && BASIS_LEGAL.equalsIgnoreCase(requestedBasis))
                    ? BASIS_LEGAL : BASIS_MANAGEMENT;
            String toNode = BASIS_LEGAL.equals(effectiveBasis) ? NODE_LEGAL_AUDIT : NODE_MGMT_AUDIT;
            return new SubmitTransition(effectiveBasis, toNode);
        }
        if (NODE_MGMT_FILL.equals(fromNode)) {
            return new SubmitTransition(BASIS_MANAGEMENT, NODE_MGMT_AUDIT);
        }
        if (NODE_LEGAL_FILL.equals(fromNode)) {
            String effectiveBasis = currentBasis != null ? currentBasis : BASIS_LEGAL;
            return new SubmitTransition(effectiveBasis, NODE_LEGAL_AUDIT);
        }
        throw new BizException("NODE_READONLY", "当前节点不允许提报: " + fromNode);
    }

    /** 解析审核/复核状态转移（PASS / RETURN，含 F01 退回轮次失效语义）。 */
    // @feature approval @rule A05
    public static ReviewTransition resolveReviewTransition(String fromNode, String actionType,
                                                           String reason, String expectedNode) {
        if (expectedNode != null && !expectedNode.equals(fromNode)) {
            throw new BizException("REV_CONFLICT", "审批节点已发生变化（当前为 " + fromNode + "），请刷新后重试", null, true);
        }
        if (!REVIEWABLE_NODES.contains(fromNode)) {
            throw new BizException("NODE_READONLY", "当前节点 [" + fromNode + "] 不处于待审核/复核状态");
        }
        if ("PASS".equalsIgnoreCase(actionType)) {
            String toNode = switch (fromNode) {
                case NODE_MGMT_AUDIT -> NODE_MGMT_REVIEW;
                case NODE_MGMT_REVIEW -> NODE_LEGAL_FILL;
                case NODE_LEGAL_AUDIT -> NODE_LEGAL_REVIEW;
                case NODE_LEGAL_REVIEW -> NODE_COMPLETED;
                default -> throw new BizException("NODE_READONLY", "非法流转节点");
            };
            String nextRoundState = NODE_COMPLETED.equals(toNode) ? ROUND_CLOSED : ROUND_OPEN;
            boolean audited = AUDIT_STATUS_PASSED_NODES.contains(toNode);
            return new ReviewTransition("PASS", toNode, nextRoundState, audited, false,
                    reason != null ? reason : "审核通过");
        }
        if ("RETURN".equalsIgnoreCase(actionType)) {
            if (reason == null || reason.isBlank()) {
                throw new BizException("VALIDATION_ERROR", "退回整表时必须填写退回原因");
            }
            String returnToNode = fromNode.startsWith("MGMT") ? NODE_MGMT_FILL : NODE_LEGAL_FILL;
            return new ReviewTransition("RETURN", returnToNode, ROUND_INVALIDATED, false, true, reason);
        }
        throw new BizException("VALIDATION_ERROR", "不支持的审批动作: " + actionType);
    }

    /** 判定动作是否计入本轮复核互斥人员集合（统计 SUBMIT 与初审 PASS，排除 MGMT_REVIEW 避免三岗死锁）。 */
    // @feature approval @rule A06
    public static boolean countsTowardReviewExclusion(String actionType, String fromNode) {
        if ("SUBMIT".equals(actionType)) {
            return true;
        }
        return "PASS".equals(actionType) && AUDIT_NODES.contains(fromNode);
    }

    /** 判定当前操作人在指定审批节点是否触发三岗互斥。 */
    public static boolean isParticipantExcludedFromReview(String actionNode, String actorUsername,
                                                          Set<String> roundSubmitAndAuditActors) {
        if (!REVIEW_NODES.contains(actionNode)) {
            return false;
        }
        return actorUsername != null && roundSubmitAndAuditActors != null
                && roundSubmitAndAuditActors.contains(actorUsername);
    }

    /** 纯领域三岗互斥与节点岗位权限校验（填报与初审可兼任，复核排除本轮全部提报人与初审通过人）。 */
    // @feature approval @rule A06
    public static void validateThreeRoleExclusion(String actionNode, String actorUsername,
                                                  Set<String> actorRoles, Set<String> roundSubmitAndAuditActors) {
        Set<String> roles = actorRoles != null ? actorRoles : Set.of();
        if (AUDIT_NODES.contains(actionNode)) {
            if (!roles.contains("AUDITOR") && !roles.contains("ADMIN")) {
                throw new BizException("FORBIDDEN", "当前岗位无初审/审核权限（需具备 AUDITOR 岗位），禁止越岗代审");
            }
        } else if (REVIEW_NODES.contains(actionNode)) {
            if (!roles.contains("REVIEWER") && !roles.contains("ADMIN")) {
                throw new BizException("FORBIDDEN", "当前岗位无复核权限");
            }
            if (isParticipantExcludedFromReview(actionNode, actorUsername, roundSubmitAndAuditActors)) {
                throw new BizException("FORBIDDEN", "复核岗位与填报/审核人员互斥，不能复核本轮本人提报或审核的资料");
            }
        }
    }

    /** 解析撤回转移（仅 MGMT_AUDIT / LEGAL_AUDIT 允许撤回）。 */
    // @feature approval @rule A13
    public static WithdrawTransition resolveWithdrawTransition(String fromNode, Integer roundNo,
                                                               String reportBasis, boolean qualified,
                                                               boolean hasLegalFillHistory) {
        String toNode;
        if (NODE_MGMT_AUDIT.equals(fromNode)) {
            toNode = (roundNo != null && roundNo > 1) ? NODE_MGMT_FILL : NODE_DRAFT;
        } else if (NODE_LEGAL_AUDIT.equals(fromNode)) {
            toNode = (qualified || BASIS_MANAGEMENT.equals(reportBasis)
                    || (roundNo != null && roundNo > 1) || hasLegalFillHistory)
                    ? NODE_LEGAL_FILL : NODE_DRAFT;
        } else {
            throw new BizException("NODE_READONLY",
                    "仅当处于待管理审核(MGMT_AUDIT)或待法人审核(LEGAL_AUDIT)且审批人尚未办理时允许撤回；当前节点: " + fromNode);
        }
        String nextBasis = NODE_DRAFT.equals(toNode) ? null : reportBasis;
        return new WithdrawTransition(toNode, nextBasis);
    }

    /** 校验已办结单表重开（COMPLETED -> DRAFT，必填原因，查询资料禁止重开）。 */
    // @feature approval @rule A12
    public static String validateReopenTransition(String currentNode, boolean queryOnly, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new BizException("VALIDATION_ERROR", "已办结单表重开必须填写重开原因");
        }
        if (queryOnly) {
            throw new BizException("FORBIDDEN", "查询类资料不参与审批流转，不支持已办结重开");
        }
        if (!NODE_COMPLETED.equals(currentNode)) {
            throw new BizException("VALIDATION_ERROR",
                    "仅已办结（COMPLETED）的报表支持“已办结重开”；当前节点为 [" + currentNode + "]，若被冻结请使用“单表解冻”");
        }
        return reason.trim();
    }
}
