package com.pipeline.report.common;

import lombok.Getter;

import java.util.List;

@Getter
public class BizException extends RuntimeException {
    private final String code;
    private final List<ValidationIssue> issues;
    private final boolean retryable;

    public BizException(String code, String message) {
        this(code, message, null, false);
    }

    public BizException(String code, String message, List<ValidationIssue> issues) {
        this(code, message, issues, false);
    }

    public BizException(String code, String message, List<ValidationIssue> issues, boolean retryable) {
        super(message);
        this.code = code;
        this.issues = issues;
        this.retryable = retryable;
    }
}
