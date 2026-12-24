package com.pipeline.report.common;

import org.springframework.stereotype.Component;

/**
 * 过渡委托：ID 生成算法委托至 {@link com.pipeline.report.shared.value.SnowflakeIdGenerator}。
 * 本类保留 {@code @Component} 装配，保证全工程仅存在一个 ID 生成器 Bean（避免双实例序列碰撞）。
 */
@Component
public class SnowflakeIdGenerator extends com.pipeline.report.shared.value.SnowflakeIdGenerator {
}
