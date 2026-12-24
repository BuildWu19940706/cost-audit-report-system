package com.pipeline.report.module.task.infra;

import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class MigrationRepository {
    private final JdbcTemplate jdbcTemplate;

    public void insert(Long migrationGid, Long bindingGid, Long fromVersionGid, Long targetVersionGid, int bindingRev, String state,
                       Map<String, Object> scopeSnapshot, Map<String, Object> diff, Timestamp now, String user) {
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_MIGRATION (MIGRATION_GID, BINDING_GID, FROM_VERSION_GID, TO_VERSION_GID, " +
                "EXPECTED_BINDING_REV, JOB_STATE, SCOPE_SNAPSHOT_JSON, DECISIONS_JSON, RESULT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, '{}', ?, ?, ?, ?)",
                migrationGid, bindingGid, fromVersionGid, targetVersionGid, bindingRev,
                state,
                JsonCodec.toJson(scopeSnapshot), JsonCodec.toJson(diff), now, user, now, user
        );
    }

    public Map<String, Object> find(Long migrationGid, Long bindingGid) {
        return jdbcTemplate.queryForMap(
                "SELECT * FROM OOS_PC_RPT_MIGRATION WHERE MIGRATION_GID = ? AND BINDING_GID = ?",
                migrationGid, bindingGid);
    }

    public void commit(Timestamp now, String user, Long migrationGid) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_MIGRATION SET JOB_STATE = 'COMMITTED', LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE MIGRATION_GID = ?",
                now, user, migrationGid);
    }
}
