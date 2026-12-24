package com.pipeline.report.module.fill.infra;

import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class MaterialInstanceRepository {
    private final JdbcTemplate jdbc;

    // @feature write-guard @rule AT18
    public boolean lock(long id) {
        return !jdbc.queryForList("SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ? FOR UPDATE",
                Long.class, id).isEmpty();
    }

    // @feature aggregate @rule AT64
    public void markParentsStale(long sourceId, Set<Long> locked, String actor, Timestamp now) {
        Map<Long, Set<String>> blocks = new TreeMap<>();
        jdbc.query("""
                SELECT DISTINCT e.REL_UNIT_GID, e.BLOCK_KEY FROM OOS_PC_RPT_EXEC_SOURCE s
                  JOIN OOS_PC_RPT_EXECUTION e ON e.EXEC_GID = s.EXEC_GID
                 WHERE s.SOURCE_REL_UNIT_GID = ? AND e.EXEC_STATE = 'COMMITTED' AND e.REL_UNIT_GID IS NOT NULL
                """, rs -> {
            long parent = rs.getLong(1);
            if (locked.contains(parent)) blocks.computeIfAbsent(parent, k -> new HashSet<>()).add(rs.getString(2));
        }, sourceId);
        blocks.forEach((parent, keys) -> {
            String raw = jdbc.queryForObject("SELECT BLOCK_STATE_JSON FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?",
                    String.class, parent);
            Map<String, Object> states = JsonCodec.parseMapExact(raw);
            if (markStale(states, keys)) {
                // 只合并待更新标记，保留上级原值、修订和已有审批资格。
                jdbc.update("""
                        UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ?
                         WHERE REL_UNIT_GID = ?
                        """, JsonCodec.toJson(states), now, actor, parent);
            }
        });
    }

    private boolean markStale(Map<String, Object> states, Set<String> blocks) {
        boolean changed = false;
        for (var entry : states.entrySet()) {
            if (!(entry.getValue() instanceof Map<?, ?> state) || Boolean.TRUE.equals(state.get("dependencyStale"))) continue;
            // 末年旧扁平键与各期间键必须同时更新。
            String key = entry.getKey();
            if (!blocks.contains(null) && !blocks.contains(key)
                    && blocks.stream().noneMatch(b -> key.startsWith(b + PeriodResolver.SCOPE_SEPARATOR))) continue;
            var copy = new LinkedHashMap<Object, Object>(state);
            copy.put("dependencyStale", true);
            entry.setValue(copy);
            changed = true;
        }
        return changed;
    }
}
