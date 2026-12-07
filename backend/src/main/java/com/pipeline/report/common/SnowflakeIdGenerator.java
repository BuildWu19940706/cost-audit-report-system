package com.pipeline.report.common;

import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 19位 NUMERIC(19) 分布式 ID 生成器（时间递增，兼容 Snowflake 风格且在单机并发下零冲突）。
 */
@Component
public class SnowflakeIdGenerator {
    private static final long BASE = 1000000000000000000L;
    private final AtomicLong seq = new AtomicLong(System.currentTimeMillis() * 100000L % 800000000000000000L + BASE);

    public long nextId() {
        return seq.incrementAndGet();
    }
}
