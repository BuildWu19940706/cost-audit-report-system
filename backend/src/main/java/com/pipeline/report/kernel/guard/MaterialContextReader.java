package com.pipeline.report.kernel.guard;

import com.pipeline.report.shared.error.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
@RequiredArgsConstructor
public class MaterialContextReader {
    private final JdbcTemplate jdbc;

    // @feature write-guard @rule AT66
    public InstanceSnapshot load(long relUnitGid) {
        List<InstanceSnapshot> rows = jdbc.query("""
                SELECT u.REL_UNIT_GID, u.TASK_GID, u.DATA_VERSION_GID, u.SOURCE_INDEX_GID, u.SOURCE_COMP_ID,
                       u.TMPL_VERSION_GID, u.BINDING_REV, u.DATA_REV, u.CURRENT_ROUND_GID, u.IS_FROZEN AS INST_FROZEN,
                       u.FREEZE_OVERRIDE, COALESCE(u.BUSINESS_STATE, 'HAS_DATA') AS BUSINESS_STATE, u.BLOCK_STATE_JSON,
                       r.PROCESS_NODE, r.ROUND_STATE, r.REPORT_BASIS, r.ROUND_REV, ve.IS_FROZEN AS VER_FROZEN,
                       b.BINDING_GID, b.BINDING_STATE, b.TMPL_VERSION_GID AS B_TMPL_VER, b.BINDING_REV AS B_REV,
                       b.REQUIRE_VALIDATION, b.ALLOW_PROXY_FILL,
                       (SELECT MIN(CASE WHEN x.TABLE_TYPE = 'QUERY' THEN 1 ELSE 0 END)
                          FROM OOS_PC_RPT_TMPL_BLOCK x WHERE x.TMPL_VERSION_GID = u.TMPL_VERSION_GID) AS QUERY_ONLY,
                       CASE WHEN EXISTS (SELECT 1 FROM OOS_PC_AUDIT_TASKS t WHERE t.TASK_GID = u.TASK_GID
                           AND t.IS_ENABLED = 1 AND t.IS_DELETE = 0 AND t.ARCHIVAL_STATUS = 0) THEN 1 ELSE 0 END AS TASK_ACTIVE,
                       CASE WHEN EXISTS (SELECT 1 FROM OOS_PC_AUDIT_TASK_SCOPE s WHERE s.TASK_GID = u.TASK_GID
                           AND s.SOURCE_COMP_ID = u.SOURCE_COMP_ID AND s.IS_PUBLISH = 1 AND s.IS_DELETE = 0
                           AND s.IS_LOCKED = 0) THEN 1 ELSE 0 END AS TASK_SCOPE_ACTIVE,
                       CASE WHEN EXISTS (SELECT 1 FROM OOS_PC_RPT_MATERIAL_SCOPE m WHERE m.BINDING_GID = b.BINDING_GID
                           AND m.SOURCE_COMP_ID = u.SOURCE_COMP_ID AND m.IS_ACTIVE = 1) THEN 1 ELSE 0 END AS MATERIAL_SCOPE_ACTIVE
                  FROM OOS_PC_SOURCE_IND_REL_UNIT u
                  LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON u.CURRENT_ROUND_GID = r.ROUND_GID
                  LEFT JOIN OOS_PC_RPT_VERSION_EXT ve ON u.DATA_VERSION_GID = ve.DATA_VERSION_GID
                  LEFT JOIN OOS_PC_RPT_TASK_BINDING b ON u.TASK_GID = b.TASK_GID AND u.SOURCE_INDEX_GID = b.SOURCE_INDEX_GID
                 WHERE u.REL_UNIT_GID = ?
                """, (rs, i) -> {
            boolean queryOnly = rs.getInt("QUERY_ONLY") == 1;
            return InstanceSnapshot.builder()
                    .relUnitGid(rs.getLong("REL_UNIT_GID"))
                    .taskGid(rs.getLong("TASK_GID"))
                    .dataVersionGid(rs.getLong("DATA_VERSION_GID"))
                    .sourceIndexGid(rs.getLong("SOURCE_INDEX_GID"))
                    .sourceCompId(rs.getString("SOURCE_COMP_ID"))
                    .tmplVersionGid(rs.getLong("TMPL_VERSION_GID"))
                    .bindingRev(rs.getInt("BINDING_REV"))
                    .dataRev(rs.getInt("DATA_REV"))
                    .currentRoundGid(rs.getObject("CURRENT_ROUND_GID") != null ? rs.getLong("CURRENT_ROUND_GID") : null)
                    .processNode(rs.getString("PROCESS_NODE") != null ? rs.getString("PROCESS_NODE") : "DRAFT")
                    .roundState(rs.getString("ROUND_STATE") != null ? rs.getString("ROUND_STATE") : "OPEN")
                    .reportBasis(rs.getString("REPORT_BASIS"))
                    .roundRev(rs.getObject("ROUND_REV") != null ? rs.getInt("ROUND_REV") : 1)
                    .instanceFrozen(rs.getInt("INST_FROZEN") == 1)
                    .versionFrozen(rs.getInt("VER_FROZEN") == 1)
                    .freezeOverride(rs.getInt("FREEZE_OVERRIDE") == 1)
                    .businessState(rs.getString("BUSINESS_STATE"))
                    .blockStateJson(rs.getString("BLOCK_STATE_JSON"))
                    .bindingGid(rs.getObject("BINDING_GID") != null ? rs.getLong("BINDING_GID") : null)
                    .bindingState(rs.getString("BINDING_STATE"))
                    .bindingTmplVersionGid(rs.getObject("B_TMPL_VER") != null ? rs.getLong("B_TMPL_VER") : null)
                    .latestBindingRev(rs.getObject("B_REV") != null ? rs.getInt("B_REV") : null)
                    .requireValidation(!queryOnly && rs.getInt("REQUIRE_VALIDATION") == 1)
                    .allowProxyFill(rs.getObject("ALLOW_PROXY_FILL") == null || rs.getInt("ALLOW_PROXY_FILL") == 1)
                    .queryOnly(queryOnly)
                    .taskActive(rs.getInt("TASK_ACTIVE") == 1)
                    .taskScopeActive(rs.getInt("TASK_SCOPE_ACTIVE") == 1)
                    .materialScopeActive(rs.getInt("MATERIAL_SCOPE_ACTIVE") == 1)
                    .build();
        }, relUnitGid);
        if (rows.isEmpty()) {
            throw new BizException("NOT_FOUND", "报表资料实例不存在: " + relUnitGid);
        }
        return rows.get(0);
    }
}
