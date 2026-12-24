package com.pipeline.report.module.approval.facade;

import com.pipeline.report.shared.jdbc.JsonCodec;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;

/** 跨模块批量评估取数资格的不可变输入快照。 */
public record QualificationSnapshot(
        long relUnitGid,
        Long roundGid,
        String roundState,
        String processNode,
        long tmplVersionGid,
        int bindingRev,
        int dataRev,
        String businessState,
        Map<String, Object> blockState
) {
    public static QualificationSnapshot read(ResultSet rs) throws SQLException {
        return new QualificationSnapshot(
                rs.getLong("REL_UNIT_GID"),
                rs.getObject("CURRENT_ROUND_GID") == null ? null : rs.getLong("CURRENT_ROUND_GID"),
                rs.getString("ROUND_STATE"),
                Objects.requireNonNullElse(rs.getString("PROCESS_NODE"), "DRAFT"),
                rs.getLong("TMPL_VERSION_GID"),
                rs.getInt("BINDING_REV"),
                rs.getInt("DATA_REV"),
                rs.getString("BUSINESS_STATE"),
                JsonCodec.parseMapExact(rs.getString("BLOCK_STATE_JSON"))
        );
    }
}
