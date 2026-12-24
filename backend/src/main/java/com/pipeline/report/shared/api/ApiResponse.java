package com.pipeline.report.shared.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * 统一 HTTP JSON 响应外壳。成功 {@code code = "OK"}，业务拒绝携带 {@code issues} 与 {@code retryable}。
 * 纯技术值对象，零业务依赖。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApiResponse<T> {
    private String code;
    private String message;
    private T data;
    private Map<String, Object> context;
    private List<?> issues;
    private Boolean retryable;

    public static <T> ApiResponse<T> ok(T data) {
        return ApiResponse.<T>builder().code("OK").message("success").data(data).build();
    }

    public static <T> ApiResponse<T> ok(String message, T data) {
        return ApiResponse.<T>builder().code("OK").message(message).data(data).build();
    }

    public static ApiResponse<Void> error(String code, String message, List<?> issues, boolean retryable) {
        return ApiResponse.<Void>builder()
                .code(code)
                .message(message)
                .issues(issues)
                .retryable(retryable)
                .build();
    }
}
