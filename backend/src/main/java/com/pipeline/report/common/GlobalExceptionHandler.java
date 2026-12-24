package com.pipeline.report.common;

/**
 * 过渡委托：全局异常处理已下沉至 {@link com.pipeline.report.shared.error.GlobalExceptionHandler}
 * （唯一 {@code @RestControllerAdvice}）。本类保留仅用于兼容旧包名引用，不再注册任何 Bean，
 * 避免重复 {@code @RestControllerAdvice} 导致异常处理器冲突。
 */
public class GlobalExceptionHandler extends com.pipeline.report.shared.error.GlobalExceptionHandler {
}
