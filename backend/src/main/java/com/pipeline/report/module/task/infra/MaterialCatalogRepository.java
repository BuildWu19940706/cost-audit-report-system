package com.pipeline.report.module.task.infra;

import com.pipeline.report.shared.identity.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class MaterialCatalogRepository {
    private final JdbcTemplate jdbcTemplate;

    public Integer defaultCount(Long taskGid) {
        return jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_SOURCE_INDEX WHERE TASK_GID = ? AND COST_MONITOR_ID = 'Q-01'",
                    Integer.class, taskGid);
    }

    public void insertDefault(Long sourceIndexGid, Long taskGid, Timestamp now, String user) {
        jdbcTemplate.update(
                    "INSERT INTO OOS_PC_SOURCE_INDEX (SOURCE_INDEX_GID, TASK_GID, COST_MONITOR_ID, PRJ_NAME, LABEL_NAME, " +
                    "IS_NOT_CLCT, COMP_ID, CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME) " +
                    "VALUES (?, ?, 'Q-01', '受托运维收入查询', '201 查询报表', 0, 'ORG_HQ', ?, ?, ?, ?)",
                    sourceIndexGid, taskGid, now, user, user, now
            );
    }

    public void insert(Long sourceIndexGid, Long taskGid, String costMonitorId, String materialName, String labelName, String defaultLabel, Timestamp now, String user) {
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_SOURCE_INDEX (SOURCE_INDEX_GID, TASK_GID, COST_MONITOR_ID, PRJ_NAME, LABEL_NAME, " +
                "IS_NOT_CLCT, COMP_ID, CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME) " +
                "VALUES (?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?)",
                sourceIndexGid, taskGid, costMonitorId.trim(), materialName.trim(),
                (labelName != null && !labelName.isBlank()) ? labelName.trim() : defaultLabel,
                UserContext.require().getCompId(), now, user, user, now
        );
    }

    public void split(boolean newValue, Timestamp now, String user, Long sourceIndexGid) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_SOURCE_INDEX SET IS_COM_ANN = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE SOURCE_INDEX_GID = ?",
                newValue ? 1 : 0, now, user, sourceIndexGid);
    }

    public boolean currentIsComAnn(Long sourceIndexGid) {
        List<Integer> flags = jdbcTemplate.queryForList(
                "SELECT IS_COM_ANN FROM OOS_PC_SOURCE_INDEX WHERE SOURCE_INDEX_GID = ?", Integer.class, sourceIndexGid);
        return !flags.isEmpty() && flags.get(0) != null && flags.get(0) == 1;
    }

    public boolean belongsToTask(long task, long index) {
        return !jdbcTemplate.queryForList("SELECT SOURCE_INDEX_GID FROM OOS_PC_SOURCE_INDEX WHERE TASK_GID = ? AND SOURCE_INDEX_GID = ?",
                Long.class, task, index).isEmpty();
    }
}
