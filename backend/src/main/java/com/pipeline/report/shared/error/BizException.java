package com.pipeline.report.shared.error;

import lombok.Getter;

import java.util.List;

/**
 * 业务异常：业务规则拒绝时抛出，由 {@link GlobalExceptionHandler} 统一转成 {@code ApiResponse}。
 *
 * <p>同时支持强类型 {@link ErrorCode} 构造与兼容的字符串 {@code code} 构造，保证对外
 * {@code code} 字符串与 HTTP 状态 100% 兼容既有契约。</p>
 *
 * <p>{@code issues} 采用 {@code List<?>} 宽松类型，使过渡层 {@code common.BizException}
 * 能以 {@code List<common.ValidationIssue>} 协变重写 {@link #getIssues()}，保持存量类型兼容。</p>
 */
@Getter
public class BizException extends RuntimeException {
    private final ErrorCode errorCode;
    private final String code;
    private final List<?> issues;
    private final boolean retryable;

    public BizException(ErrorCode errorCode, String message) {
        this(errorCode, message, null);
    }

    public BizException(ErrorCode errorCode, String message, List<?> issues) {
        super(message);
        this.errorCode = errorCode;
        this.code = errorCode.code();
        this.issues = issues;
        this.retryable = errorCode.retryable();
    }

    public BizException(String code, String message) {
        this(code, message, null);
    }

    public BizException(String code, String message, List<?> issues) {
        this(code, message, issues, ErrorCode.fromCode(code).retryable());
    }

    public BizException(String code, String message, List<?> issues, boolean retryable) {
        super(message);
        this.errorCode = ErrorCode.fromCode(code);
        this.code = code;
        this.issues = issues;
        this.retryable = retryable;
    }
}
