package com.pipeline.report.module.approval.domain;

import java.util.Map;

/**
 * 整表取数资格纯领域评估器（零 Spring / JDBC / UserContext 依赖，严守 ARCH-02）。
 * 严格依据真实 PASS 动作快照与当前修订、绑定修订、业务状态及块完整性派生资格。
 */
// @feature approval @rule AT14
public final class QualificationEvaluator {

    private QualificationEvaluator() {}

    public record QualificationInput(
            Long roundGid,
            String roundState,
            String processNode,
            long tmplVersionGid,
            int bindingRev,
            int dataRev,
            String businessState,
            Map<String, Object> blockState
    ) {}

    public record PassActionSnapshot(
            long actionGid,
            String fromNode,
            long tmplVersionGid,
            int bindingRev,
            int dataRev,
            String businessState
    ) {}

    public record QualificationDecision(
            boolean qualified,
            String reason,
            Long passActionGid,
            String qualifiedNode
    ) {
        public static QualificationDecision unqualified(String reason) {
            return new QualificationDecision(false, reason, null, null);
        }
    }

    /** 派生整表取数资格（A09 / A10 / AT14 / AT22 / F01）。 */
    // @feature approval @rule A09
    public static QualificationDecision evaluate(QualificationInput input, PassActionSnapshot pass) {
        if (input.roundGid() == null) {
            return QualificationDecision.unqualified("无有效审批轮次");
        }
        if (ApprovalStateMachine.ROUND_INVALIDATED.equals(input.roundState())) {
            return QualificationDecision.unqualified("当前审批轮次已失效");
        }

        // 不完整汇总草稿绝对不具备取数资格
        if (input.blockState() != null) {
            for (Object v : input.blockState().values()) {
                if (v instanceof Map<?, ?> m && "INCOMPLETE".equals(m.get("completeness"))) {
                    return QualificationDecision.unqualified("汇总结果不完整");
                }
            }
        }

        if (pass == null) {
            String node = input.processNode() != null ? input.processNode() : ApprovalStateMachine.NODE_DRAFT;
            String reason = switch (node) {
                case ApprovalStateMachine.NODE_DRAFT, ApprovalStateMachine.NODE_MGMT_FILL -> "未提报";
                case ApprovalStateMachine.NODE_MGMT_AUDIT -> "管理审核中（尚未到达合格节点）";
                case ApprovalStateMachine.NODE_MGMT_REVIEW -> "管理复核中（尚未通过）";
                case ApprovalStateMachine.NODE_LEGAL_FILL -> "法人填报中（无有效审批凭据）";
                case ApprovalStateMachine.NODE_LEGAL_AUDIT -> "法人审核中（尚未通过）";
                default -> "未取得取数资格";
            };
            return QualificationDecision.unqualified(reason);
        }

        if (pass.tmplVersionGid() != input.tmplVersionGid() || pass.bindingRev() != input.bindingRev()) {
            return QualificationDecision.unqualified("模板绑定版本已变更，原凭据失效");
        }
        if (pass.dataRev() != input.dataRev()
                || !String.valueOf(pass.businessState()).equals(String.valueOf(input.businessState()))) {
            return QualificationDecision.unqualified("受审块数据或无业务声明已修改，原取数资格已失效，需重新审核恢复");
        }

        return new QualificationDecision(
                true,
                "已取得有效取数资格(" + pass.fromNode() + "通过)",
                pass.actionGid(),
                pass.fromNode()
        );
    }
}
