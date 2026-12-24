package com.pipeline.report.shared.jdbc;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Map;

/**
 * 轻量 JDBC 方言辅助：读取 {@code report.db-dialect}（消除死配置），按方言收口 NUMERIC(19) 可空主键
 * 精确提取、JSONB/CLOB 参数绑定与物理列大小写探测，避免在业务 Service 中散布数据库产品分支。
 */
@Component
public class JdbcDialectHelper {

    private final boolean gaussDb;

    public JdbcDialectHelper(@Value("${report.db-dialect:h2}") String dbDialect) {
        String normalized = dbDialect == null || dbDialect.isBlank() ? "h2" : dbDialect.trim().toLowerCase(Locale.ROOT);
        this.gaussDb = "gaussdb".equals(normalized);
    }

    /** 是否为 openGauss / GaussDB 方言（否则视为 h2）。 */
    public boolean isGaussDb() {
        return gaussDb;
    }

    /** 精确读取 NUMERIC(19) 可空主键为 Long（调用 {@link BigDecimal#longValueExact()}，杜绝精度丢失）。 */
    public Long getNullableLong(ResultSet rs, String column) throws SQLException {
        BigDecimal bd = rs.getBigDecimal(column);
        return bd == null ? null : bd.longValueExact();
    }

    /**
     * JSONB/CLOB 参数绑定值：gaussdb 的 JSONB 列由 pgjdbc 按字符串绑定后转 jsonb，h2 的 CLOB 同理；
     * 空值统一回退为 {@code "{}"}，保持写入一致性。
     */
    public Object bindJsonParameter(String json) {
        if (json == null || json.isBlank()) return "{}";
        return json;
    }

    /**
     * JSON 列的 SQL 表达式（含方言类型转换）：gaussdb 追加 {@code ::jsonb} 强制类型，h2 保持原列名
     * （CLOB 无需转换）。用于 UPDATE/INSERT 语句中需显式指定 JSON 列类型时。
     */
    public String jsonCastExpression(String column) {
        return gaussDb ? column + "::jsonb" : column;
    }

    /** 物理列大小写探测：在 {@code queryForList} 产出的行 Map 中按大小写不敏感查找列值。 */
    public Object valueIgnoreCase(Map<String, Object> row, String column) {
        if (row == null || column == null) return null;
        if (row.containsKey(column)) return row.get(column);
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (column.equalsIgnoreCase(e.getKey())) return e.getValue();
        }
        return null;
    }

    /** 物理列大小写探测：在结果集元数据中按大小写不敏感解析实际列名，未命中返回 null。 */
    public String resolveColumnName(ResultSetMetaData meta, String column) throws SQLException {
        if (meta == null || column == null) return null;
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            String label = meta.getColumnLabel(i);
            if (label != null && column.equalsIgnoreCase(label)) return label;
            String name = meta.getColumnName(i);
            if (name != null && column.equalsIgnoreCase(name)) return name;
        }
        return null;
    }
}
