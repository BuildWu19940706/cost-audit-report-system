package com.pipeline.report.common;

import com.pipeline.report.shared.error.ErrorCode;

import java.util.List;

/**
 * 过渡委托：承接存量 48 类对 {@code common.BizException} 的引用，异常语义（错误码、HTTP 状态、
 * retryable）委托至 {@link com.pipeline.report.shared.error.BizException}，并以
 * {@code List<common.ValidationIssue>} 协变重写 {@link #getIssues()} 保持存量类型兼容。
 */
public class BizException extends com.pipeline.report.shared.error.BizException {

    private final List<ValidationIssue> issues;

    public BizException(String code, String message) {
        this(code, message, null);
    }

    public BizException(String code, String message, List<ValidationIssue> issues) {
        this(code, message, issues, ErrorCode.fromCode(code).retryable());
    }

    public BizException(String code, String message, List<ValidationIssue> issues, boolean retryable) {
        super(code, message, issues, retryable);
        this.issues = issues;
    }

    @Override
    public List<ValidationIssue> getIssues() {
        return issues;
    }
}
