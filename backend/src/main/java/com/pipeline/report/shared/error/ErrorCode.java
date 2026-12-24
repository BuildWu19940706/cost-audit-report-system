package com.pipeline.report.shared.error;

import org.springframework.http.HttpStatus;

/**
 * 强类型错误码枚举（内部号段防重 + 对外 JSON {@code code} 字符串 100% 兼容既有契约）。
 *
 * <p>号段约定（蓝图 3.2.2）：</p>
 * <ul>
 *   <li>{@code 1000~1999} 认证授权（401/403）；</li>
 *   <li>{@code 2000~2999} 参数与资源校验（400/404）；</li>
 *   <li>{@code 3000~3999} 并发、节点与冻结冲突（409）；</li>
 *   <li>{@code 4000~4999} 业务状态阻断（400/409）；</li>
 *   <li>{@code 5000~5999} 执行、暂存与外部接口（400）；</li>
 *   <li>{@code 9000~9999} 未预期故障（500）。</li>
 * </ul>
 */
public enum ErrorCode {
    // ---- 1000~1999 认证授权 ----
    UNAUTHORIZED(1001, "UNAUTHORIZED", HttpStatus.UNAUTHORIZED, false),
    FORBIDDEN(1002, "FORBIDDEN", HttpStatus.FORBIDDEN, false),
    PROXY_FILL_FORBIDDEN(1003, "PROXY_FILL_FORBIDDEN", HttpStatus.FORBIDDEN, false),

    // ---- 2000~2999 参数与资源校验 ----
    VALIDATION_ERROR(2001, "VALIDATION_ERROR", HttpStatus.BAD_REQUEST, false),
    NOT_FOUND(2002, "NOT_FOUND", HttpStatus.NOT_FOUND, false),
    PERIOD_REQUIRED(2003, "PERIOD_REQUIRED", HttpStatus.BAD_REQUEST, false),
    PERIOD_NOT_ALLOWED(2004, "PERIOD_NOT_ALLOWED", HttpStatus.BAD_REQUEST, false),
    PERIOD_TYPE_UNSUPPORTED(2005, "PERIOD_TYPE_UNSUPPORTED", HttpStatus.BAD_REQUEST, false),
    CONFIG_REQUIRED(2006, "CONFIG_REQUIRED", HttpStatus.BAD_REQUEST, false),
    CONTEXT_MISMATCH(2007, "CONTEXT_MISMATCH", HttpStatus.BAD_REQUEST, false),

    // ---- 3000~3999 并发、节点与冻结冲突 ----
    REV_CONFLICT(3001, "REV_CONFLICT", HttpStatus.CONFLICT, true),
    BINDING_CHANGED(3002, "BINDING_CHANGED", HttpStatus.CONFLICT, true),
    FROZEN(3003, "FROZEN", HttpStatus.CONFLICT, false),
    NODE_READONLY(3004, "NODE_READONLY", HttpStatus.CONFLICT, false),
    IDEMPOTENT_CONFLICT(3005, "IDEMPOTENT_CONFLICT", HttpStatus.CONFLICT, false),
    DUPLICATE_KEY(3006, "DUPLICATE_KEY", HttpStatus.CONFLICT, false),

    // ---- 4000~4999 业务状态阻断 ----
    SOURCE_INCOMPLETE(4001, "SOURCE_INCOMPLETE", HttpStatus.BAD_REQUEST, false),
    SOURCE_NOT_QUALIFIED(4002, "SOURCE_NOT_QUALIFIED", HttpStatus.BAD_REQUEST, false),
    CIRCULAR_DEPENDENCY(4003, "CIRCULAR_DEPENDENCY", HttpStatus.BAD_REQUEST, false),
    REBUILD_GUARD_FAILED(4004, "REBUILD_GUARD_FAILED", HttpStatus.BAD_REQUEST, false),

    // ---- 5000~5999 执行、暂存与外部接口 ----
    FETCH_FAILED(5001, "FETCH_FAILED", HttpStatus.BAD_REQUEST, false),
    FETCH_INCOMPLETE(5002, "FETCH_INCOMPLETE", HttpStatus.BAD_REQUEST, false),
    PREVIEW_EXPIRED(5003, "PREVIEW_EXPIRED", HttpStatus.BAD_REQUEST, false),
    STAGE_CORRUPTED(5004, "STAGE_CORRUPTED", HttpStatus.BAD_REQUEST, false),
    IMPORT_FAILED(5005, "IMPORT_FAILED", HttpStatus.BAD_REQUEST, false),

    // ---- 9000~9999 未预期故障 ----
    INTERNAL_ERROR(9001, "INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR, false);

    private final int numericCode;
    private final String code;
    private final HttpStatus status;
    private final boolean retryable;

    ErrorCode(int numericCode, String code, HttpStatus status, boolean retryable) {
        this.numericCode = numericCode;
        this.code = code;
        this.status = status;
        this.retryable = retryable;
    }

    public int numericCode() {
        return numericCode;
    }

    public String code() {
        return code;
    }

    public HttpStatus status() {
        return status;
    }

    public boolean retryable() {
        return retryable;
    }

    /**
     * 按对外字符串查表：精确匹配枚举常量；历史别名 {@code EXPIRED} 兼容映射到 {@link #PREVIEW_EXPIRED}；
     * 未命中（存量散落错误码，如 {@code LIMIT_EXCEEDED} / {@code TMPL_REFERENCED} 等）兜底为
     * {@link #VALIDATION_ERROR}（HTTP 400），与原硬编码 switch 的 {@code default -> 400} 行为一致。
     */
    public static ErrorCode fromCode(String code) {
        if (code == null || code.isBlank()) {
            return VALIDATION_ERROR;
        }
        for (ErrorCode ec : values()) {
            if (ec.code.equals(code)) {
                return ec;
            }
        }
        if ("EXPIRED".equals(code)) {
            return PREVIEW_EXPIRED;
        }
        return VALIDATION_ERROR;
    }
}
