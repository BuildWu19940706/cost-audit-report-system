package com.pipeline.report.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class BatchQuery {
    private static final int BATCH_SIZE = 500;

    private BatchQuery() {}

    /** 按去重后的标识分批查询，空集合无需访问数据库。 */
    public static void forEach(JdbcTemplate jdbc, String sql, Collection<?> ids, Map<String, ?> parameters,
                               RowCallbackHandler handler) {
        if (ids == null || ids.isEmpty()) return;
        List<?> keys = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (keys.isEmpty()) return;
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(jdbc);
        for (int start = 0; start < keys.size(); start += BATCH_SIZE) {
            MapSqlParameterSource args = new MapSqlParameterSource(parameters);
            args.addValue("ids", keys.subList(start, Math.min(start + BATCH_SIZE, keys.size())));
            namedJdbc.query(sql, args, handler);
        }
    }
}
