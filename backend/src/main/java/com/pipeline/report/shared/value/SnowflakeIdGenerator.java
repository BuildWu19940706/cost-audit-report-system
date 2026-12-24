package com.pipeline.report.shared.value;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 19 位 NUMERIC(19) 分布式 ID 生成器（时间递增，兼容 Snowflake 风格且在单机并发下零冲突）。
 *
 * <p>本类为纯算法实现，Spring Bean 装配由过渡层 {@code common.SnowflakeIdGenerator} 承接，
 * 保证全工程仅存在一个 ID 生成器实例。</p>
 */
public class SnowflakeIdGenerator {
    private static final long BASE = 1000000000000000000L;
    private final AtomicLong seq = new AtomicLong(System.currentTimeMillis() * 100000L % 800000000000000000L + BASE);

    public long nextId() {
        return seq.incrementAndGet();
    }
}
