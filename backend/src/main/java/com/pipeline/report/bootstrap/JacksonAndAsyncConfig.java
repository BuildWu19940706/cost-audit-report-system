package com.pipeline.report.bootstrap;

import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 应用装配层 Jackson / 异步线程池配置（由原 {@code common.WebConfig} 拆迁而来）。
 *
 * <p>{@link #longToStringCustomizer()}：所有 19 位 Long/NUMERIC(19) ID 序列化为字符串，
 * 防止前端 JS Number 精度丢失，序列化约定统一来自 {@link JsonCodec}。</p>
 */
@Configuration
public class JacksonAndAsyncConfig {

    @Bean
    public SnowflakeIdGenerator snowflakeIdGenerator() {
        return new SnowflakeIdGenerator();
    }


    @Bean
    public Jackson2ObjectMapperBuilderCustomizer longToStringCustomizer() {
        return JsonCodec::configure;
    }

    /**
     * 为 @Async 异步大明细任务提供有界线程池，避免并发任务无限创建线程或挤占系统资源。
     */
    @Bean(name = "taskExecutor")
    public TaskExecutor reportTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("report-async-");
        executor.initialize();
        return executor;
    }
}
