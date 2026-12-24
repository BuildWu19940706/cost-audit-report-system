package com.pipeline.report.shared.error;

import com.pipeline.report.shared.api.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Map;
import java.util.UUID;

/**
 * 全局异常统一处理（唯一 {@code @RestControllerAdvice}）。
 *
 * <p>业务异常按 {@link ErrorCode#status()} 与 {@link ErrorCode#retryable()} 统一返回，彻底消除
 * 硬编码 switch；未预期异常对外隐藏堆栈并返回 {@code traceId}（与 {@code context.traceId} 及服务端
 * 日志关联定位），绝不外泄异常细节。</p>
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> handleBiz(BizException ex) {
        ErrorCode errorCode = ex.getErrorCode();
        HttpStatus status = errorCode != null ? errorCode.status() : HttpStatus.BAD_REQUEST;
        log.warn("Business exception [{}]: {}", ex.getCode(), ex.getMessage());
        return ResponseEntity.status(status)
                .body(ApiResponse.error(ex.getCode(), ex.getMessage(), ex.getIssues(), ex.isRetryable()));
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ApiResponse<Void>> handleNotFound(Exception ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error(ErrorCode.NOT_FOUND.code(), "请求的资源或接口路径不存在", null, false));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotAllowed(HttpRequestMethodNotSupportedException ex) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(ApiResponse.error(ErrorCode.VALIDATION_ERROR.code(), "不支持的请求方法: " + ex.getMethod(), null, false));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleOther(Exception ex) {
        String traceId = UUID.randomUUID().toString();
        log.error("Unhandled server exception [traceId={}]: {}", traceId, ex.getMessage(), ex);
        ApiResponse<Void> body = ApiResponse.error(
                ErrorCode.INTERNAL_ERROR.code(), "系统处理请求时发生内部异常，请联系管理员并提供 traceId", null, false);
        body.setContext(Map.of("traceId", traceId));
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
    }
}
