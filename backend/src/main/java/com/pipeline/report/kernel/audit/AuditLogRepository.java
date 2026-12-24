package com.pipeline.report.kernel.audit;

import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class AuditLogRepository {
    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;

    // @feature job-audit @rule T07
    void append(Long taskGid, Long relUnitGid, Long execGid, String objectType, String objectKey,
                String blockKey, String fieldKey, Object beforeVal, Object afterVal, String reason,
                String periodKey, String actor) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_CHANGE_LOG (CHANGE_GID, TASK_GID, REL_UNIT_GID, EXEC_GID, OBJECT_TYPE, OBJECT_KEY, " +
                "BLOCK_KEY, FIELD_KEY, CHANGE_TYPE, BEFORE_JSON, AFTER_JSON, ACTOR, ACTED_AT, REASON, PERIOD_KEY) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                idGenerator.nextId(),
                taskGid != null ? taskGid : 0L,
                relUnitGid,
                execGid,
                objectType,
                objectKey,
                blockKey,
                fieldKey,
                objectType,
                beforeVal != null ? JsonCodec.toJson(beforeVal) : null,
                afterVal != null ? JsonCodec.toJson(afterVal) : null,
                actor,
                now,
                reason,
                periodKey
        );
    }

    List<String> owners(long relUnitGid) {
        return jdbcTemplate.queryForList(
                "SELECT SOURCE_COMP_ID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?",
                String.class, relUnitGid);
    }

    List<Map<String, Object>> query(Long taskGid, Long relUnitGid, String objectType, String keyword, int limit,
                                    List<String> manageableCompIds, boolean isGlobalAdmin, CurrentUser user) {
        StringBuilder sql = new StringBuilder(
                "SELECT l.CHANGE_GID, l.TASK_GID, l.REL_UNIT_GID, l.EXEC_GID, l.OBJECT_TYPE, l.OBJECT_KEY, l.BLOCK_KEY, l.FIELD_KEY, " +
                "l.CHANGE_TYPE, l.BEFORE_JSON, l.AFTER_JSON, l.ACTOR, l.ACTED_AT, l.REASON " +
                "FROM OOS_PC_RPT_CHANGE_LOG l " +
                "LEFT JOIN OOS_PC_SOURCE_IND_REL_UNIT u ON l.REL_UNIT_GID = u.REL_UNIT_GID WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (user != null) {
            if (!manageableCompIds.isEmpty()) {
                String placeholders = String.join(",", Collections.nCopies(manageableCompIds.size(), "?"));
                if (isGlobalAdmin) {
                    sql.append(" AND (l.REL_UNIT_GID IS NULL OR u.SOURCE_COMP_ID IN (").append(placeholders).append("))");
                } else {
                    sql.append(" AND ((l.REL_UNIT_GID IS NOT NULL AND u.SOURCE_COMP_ID IN (").append(placeholders).append(")) OR (l.REL_UNIT_GID IS NULL AND l.ACTOR = ?))");
                }
                args.addAll(manageableCompIds);
                if (!isGlobalAdmin) {
                    args.add(user.getUsername());
                }
            } else if (isGlobalAdmin) {
                // 可管辖组织为空时（如所属组织停用）仍保持 Fail-Closed，仅允许查看无单位归属的系统级日志
                sql.append(" AND l.REL_UNIT_GID IS NULL");
            } else {
                sql.append(" AND l.REL_UNIT_GID IS NULL AND l.ACTOR = ?");
                args.add(user.getUsername());
            }
        }
        if (taskGid != null) {
            sql.append(" AND l.TASK_GID = ?");
            args.add(taskGid);
        }
        if (relUnitGid != null) {
            sql.append(" AND l.REL_UNIT_GID = ?");
            args.add(relUnitGid);
        }
        if (objectType != null && !objectType.isBlank()) {
            sql.append(" AND l.OBJECT_TYPE = ?");
            args.add(objectType);
        }
        if (keyword != null && !keyword.isBlank()) {
            String escaped = keyword.trim().toLowerCase()
                    .replace("\\", "\\\\")
                    .replace("%", "\\%")
                    .replace("_", "\\_");
            sql.append(" AND (LOWER(l.OBJECT_TYPE) LIKE ? ESCAPE '\\' OR LOWER(COALESCE(l.REASON, '')) LIKE ? ESCAPE '\\' " +
                       "OR LOWER(COALESCE(l.ACTOR, '')) LIKE ? ESCAPE '\\' OR LOWER(COALESCE(l.OBJECT_KEY, '')) LIKE ? ESCAPE '\\' " +
                       "OR LOWER(COALESCE(l.BLOCK_KEY, '')) LIKE ? ESCAPE '\\')");
            String like = "%" + escaped + "%";
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
        }
        sql.append(" ORDER BY l.ACTED_AT DESC LIMIT ?");
        args.add(Math.min(Math.max(limit, 1), 200));

        return jdbcTemplate.query(sql.toString(), (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("changeGid", rs.getLong("CHANGE_GID"));
            m.put("taskGid", rs.getLong("TASK_GID"));
            m.put("relUnitGid", rs.getObject("REL_UNIT_GID") != null ? rs.getLong("REL_UNIT_GID") : null);
            m.put("execGid", rs.getObject("EXEC_GID") != null ? rs.getLong("EXEC_GID") : null);
            m.put("objectType", rs.getString("OBJECT_TYPE"));
            m.put("objectKey", rs.getString("OBJECT_KEY"));
            m.put("blockKey", rs.getString("BLOCK_KEY"));
            m.put("fieldKey", rs.getString("FIELD_KEY"));
            m.put("before", JsonCodec.parseMap(rs.getString("BEFORE_JSON")));
            m.put("after", JsonCodec.parseMap(rs.getString("AFTER_JSON")));
            m.put("reason", rs.getString("REASON"));
            m.put("operator", rs.getString("ACTOR"));
            m.put("operatedAt", rs.getTimestamp("ACTED_AT") != null ? rs.getTimestamp("ACTED_AT").toInstant() : null);
            return m;
        }, args.toArray());
    }
}
