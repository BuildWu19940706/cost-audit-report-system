package com.pipeline.report.kernel.guard;

// Wave 2 T13 过渡桥接：待 T14 切断 fill->approval 存量引用后由 approval 直连 fill.facade 并在 T20 清理
public interface ApprovalInstancePort extends InstanceLockPort {

    void applyReopenFreezeOverride(long id, long previousRound, long newRound);

    sealed interface ApprovalChange permits Submitted, Passed, Returned, Withdrawn {}

    record Submitted() implements ApprovalChange {}

    record Passed(boolean audited) implements ApprovalChange {}

    record Returned(long newRound, String reason) implements ApprovalChange {}

    record Withdrawn() implements ApprovalChange {}

    /** 审批方先在同事务处理轮次与动作，再按原指针更新实例摘要。 */
    void updateApprovalPointer(long id, long expectedRound, ApprovalChange change);
}
