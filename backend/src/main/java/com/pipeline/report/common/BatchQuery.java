package com.pipeline.report.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Collection;
import java.util.Map;

/**
 * 过渡委托：承接存量以 {@code JdbcTemplate} 为入参的调用，适配后委托至
 * {@link com.pipeline.report.shared.jdbc.BatchQuery}（避免 shared 层依赖 {@code JdbcTemplate}）。
 */
public final class BatchQuery {
    private BatchQuery() {}

    /** 按去重后的标识分批查询，空集合无需访问数据库。 */
    public static void forEach(JdbcTemplate jdbc, String sql, Collection<?> ids, Map<String, ?> parameters,
                               RowCallbackHandler handler) {
        com.pipeline.report.shared.jdbc.BatchQuery.forEach(
                new NamedParameterJdbcTemplate(jdbc), sql, ids, parameters, handler);
    }
}
