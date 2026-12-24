package com.pipeline.report.module.fetch.infra;

import com.pipeline.report.module.fetch.facade.FetchProfileFacade.LockedRoute;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.*;

/**
 * 取数方案与路由项单一仓储（唯一允许对 {@code OOS_PC_RPT_FETCH_PROFILE} / {@code OOS_PC_RPT_FETCH_PROFILE_ITEM} 执行 DML）。
 */
// @feature fetch @rule AT79
@Repository
@RequiredArgsConstructor
public class FetchProfileRepository {

    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;

    public List<Map<String, Object>> listProfiles() {
        return jdbcTemplate.query(
                "SELECT p.PROFILE_GID, p.PROFILE_CODE, p.PROFILE_NAME, p.DESCRIPTION, p.IS_ENABLED, " +
                        "p.CRE_TIME, p.FOUNDER, p.LAST_UP_TIME, p.LS_MODIFIER, " +
                        "(SELECT COUNT(1) FROM OOS_PC_RPT_FETCH_PROFILE_ITEM i WHERE i.PROFILE_GID = p.PROFILE_GID) AS ITEM_COUNT, " +
                        "(SELECT COUNT(1) FROM OOS_PC_RPT_VERSION_EXT ve WHERE ve.FETCH_PROFILE_GID = p.PROFILE_GID) AS BOUND_VERSION_COUNT " +
                        "FROM OOS_PC_RPT_FETCH_PROFILE p ORDER BY p.PROFILE_GID DESC",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("profileGid", rs.getLong("PROFILE_GID"));
                    m.put("profileCode", rs.getString("PROFILE_CODE"));
                    m.put("profileName", rs.getString("PROFILE_NAME"));
                    m.put("description", rs.getString("DESCRIPTION"));
                    m.put("enabled", rs.getInt("IS_ENABLED") == 1);
                    m.put("itemCount", rs.getInt("ITEM_COUNT"));
                    m.put("boundVersionCount", rs.getInt("BOUND_VERSION_COUNT"));
                    m.put("founder", rs.getString("FOUNDER"));
                    m.put("creTime", rs.getTimestamp("CRE_TIME") != null ? rs.getTimestamp("CRE_TIME").toInstant() : null);
                    m.put("lastUpTime", rs.getTimestamp("LAST_UP_TIME") != null ? rs.getTimestamp("LAST_UP_TIME").toInstant() : null);
                    return m;
                }
        );
    }

    public Optional<Map<String, Object>> findProfileHeader(long profileGid) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT PROFILE_GID, PROFILE_CODE, PROFILE_NAME, DESCRIPTION, IS_ENABLED, CRE_TIME, FOUNDER, LAST_UP_TIME " +
                        "FROM OOS_PC_RPT_FETCH_PROFILE WHERE PROFILE_GID = ?", profileGid);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public List<Map<String, Object>> findProfileItemsWithTemplate(long profileGid) {
        return jdbcTemplate.query(
                "SELECT i.PROFILE_ITEM_GID, i.PROFILE_GID, i.TMPL_GID, t.TMPL_CODE, t.TMPL_NAME, " +
                        "i.BLOCK_KEY, i.PLAN_KEY, i.EXTRA_PARAMS_JSON " +
                        "FROM OOS_PC_RPT_FETCH_PROFILE_ITEM i " +
                        "LEFT JOIN OOS_PC_RPT_TEMPLATE t ON i.TMPL_GID = t.TMPL_GID " +
                        "WHERE i.PROFILE_GID = ? ORDER BY i.TMPL_GID, i.BLOCK_KEY",
                (rs, idx) -> {
                    Map<String, Object> it = new LinkedHashMap<>();
                    it.put("profileItemGid", rs.getLong("PROFILE_ITEM_GID"));
                    it.put("tmplGid", rs.getLong("TMPL_GID"));
                    it.put("tmplCode", rs.getString("TMPL_CODE"));
                    it.put("tmplName", rs.getString("TMPL_NAME"));
                    it.put("blockKey", rs.getString("BLOCK_KEY"));
                    it.put("planKey", rs.getString("PLAN_KEY"));
                    it.put("extraParams", JsonCodec.parseMap(rs.getString("EXTRA_PARAMS_JSON")));
                    return it;
                },
                profileGid
        );
    }

    public List<Map<String, Object>> findProfileItemKeys(long profileGid) {
        return jdbcTemplate.queryForList(
                "SELECT TMPL_GID, BLOCK_KEY, PLAN_KEY FROM OOS_PC_RPT_FETCH_PROFILE_ITEM WHERE PROFILE_GID = ?",
                profileGid);
    }

    public boolean existsByCode(String code) {
        Integer cnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_FETCH_PROFILE WHERE PROFILE_CODE = ?", Integer.class, code);
        return cnt != null && cnt > 0;
    }

    public boolean existsById(long profileGid) {
        Integer cnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_FETCH_PROFILE WHERE PROFILE_GID = ?", Integer.class, profileGid);
        return cnt != null && cnt > 0;
    }

    public int countBoundVersions(long profileGid) {
        Integer cnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_VERSION_EXT WHERE FETCH_PROFILE_GID = ?", Integer.class, profileGid);
        return cnt != null ? cnt : 0;
    }

    public long insertProfile(String code, String name, String desc, boolean enabled, String actor, Timestamp now) {
        long profileGid = idGenerator.nextId();
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_FETCH_PROFILE (PROFILE_GID, PROFILE_CODE, PROFILE_NAME, DESCRIPTION, IS_ENABLED, " +
                        "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                profileGid, code, name, desc, enabled ? 1 : 0, now, actor, now, actor);
        return profileGid;
    }

    public void updateProfile(long profileGid, String name, String desc, boolean enabled, String actor, Timestamp now) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_FETCH_PROFILE SET PROFILE_NAME = ?, DESCRIPTION = ?, IS_ENABLED = ?, " +
                        "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE PROFILE_GID = ?",
                name, desc, enabled ? 1 : 0, now, actor, profileGid);
    }

    public void deleteProfileItems(long profileGid) {
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_FETCH_PROFILE_ITEM WHERE PROFILE_GID = ?", profileGid);
    }

    public int deleteProfile(long profileGid) {
        return jdbcTemplate.update("DELETE FROM OOS_PC_RPT_FETCH_PROFILE WHERE PROFILE_GID = ?", profileGid);
    }

    public void insertProfileItem(long profileGid, long tmplGid, String blockKey, String planKey,
                                  Map<?, ?> extraParams, String actor, Timestamp now) {
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_FETCH_PROFILE_ITEM (PROFILE_ITEM_GID, PROFILE_GID, TMPL_GID, BLOCK_KEY, " +
                        "PLAN_KEY, EXTRA_PARAMS_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                idGenerator.nextId(), profileGid, tmplGid, blockKey, planKey,
                JsonCodec.toJson(extraParams), now, actor, now, actor);
    }

    public List<Map<String, Object>> listTemplatesWithVersions() {
        return jdbcTemplate.queryForList(
                "SELECT t.TMPL_GID, t.TMPL_CODE, t.TMPL_NAME, " +
                        "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'PUBLISHED') AS PUB_VER_GID, " +
                        "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID) AS LATEST_VER_GID, " +
                        "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'DRAFT') AS DRAFT_VER_GID " +
                        "FROM OOS_PC_RPT_TEMPLATE t ORDER BY t.TMPL_CODE");
    }

    public Optional<Map<String, Object>> findTemplateVersionMeta(long tmplVersionGid) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT VERSION_NO, VERSION_STATE FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?",
                tmplVersionGid);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public List<Map<String, Object>> listTemplateBlocks(long tmplVersionGid) {
        return jdbcTemplate.queryForList(
                "SELECT BLOCK_KEY, BLOCK_NAME, TABLE_TYPE FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ? ORDER BY SORT_NO",
                tmplVersionGid);
    }

    public int countFetchPlansInVersion(long tmplVersionGid, String blockKey) {
        Integer cnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_FETCH_PLAN WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ?",
                Integer.class, tmplVersionGid, blockKey);
        return cnt != null ? cnt : 0;
    }

    public Long resolveEffectiveVersionGid(long tmplGid) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT COALESCE(" +
                        "  (SELECT MAX(v1.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v1 " +
                        "    WHERE v1.TMPL_GID = ? AND v1.VERSION_STATE = 'PUBLISHED'), " +
                        "  (SELECT MAX(v2.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v2 WHERE v2.TMPL_GID = ?)" +
                        ") AS VER_GID", tmplGid, tmplGid);
        if (rows.isEmpty() || rows.get(0).get("VER_GID") == null) return null;
        return ((Number) rows.get(0).get("VER_GID")).longValue();
    }

    public List<Map<String, Object>> loadRulesInVersion(long verGid, String blockKey) {
        return jdbcTemplate.query(
                "SELECT p.PLAN_KEY, p.PLAN_NAME, p.WRITE_STRATEGY, p.IS_DEFAULT, " +
                        "r.RESOURCE_CODE, r.RESOURCE_NAME " +
                        "FROM OOS_PC_RPT_FETCH_PLAN p " +
                        "LEFT JOIN OOS_PC_RPT_RESOURCE r ON r.RESOURCE_GID = p.RESOURCE_GID " +
                        "WHERE p.TMPL_VERSION_GID = ? AND p.BLOCK_KEY = ? " +
                        "ORDER BY p.IS_DEFAULT DESC, p.FETCH_PLAN_GID",
                (rs, i) -> {
                    Map<String, Object> rule = new LinkedHashMap<>();
                    rule.put("planKey", rs.getString("PLAN_KEY"));
                    rule.put("planName", rs.getString("PLAN_NAME"));
                    rule.put("writeStrategy", rs.getString("WRITE_STRATEGY"));
                    rule.put("isDefault", rs.getInt("IS_DEFAULT") == 1);
                    rule.put("resourceCode", rs.getString("RESOURCE_CODE"));
                    rule.put("resourceName", rs.getString("RESOURCE_NAME") != null
                            ? rs.getString("RESOURCE_NAME") : rs.getString("RESOURCE_CODE"));
                    return rule;
                },
                verGid, blockKey);
    }

    public List<Map<String, Object>> findMissingRuleBindings(long profileGid, long tmplGid, String blockKey, String planKey) {
        return jdbcTemplate.queryForList(
                "SELECT v.VERSION_NO, idx.PRJ_NAME, idx.COST_MONITOR_ID " +
                        "FROM OOS_PC_RPT_TASK_BINDING b " +
                        "JOIN OOS_PC_RPT_TMPL_VERSION v ON b.TMPL_VERSION_GID = v.TMPL_VERSION_GID " +
                        "LEFT JOIN OOS_PC_SOURCE_INDEX idx ON idx.SOURCE_INDEX_GID = b.SOURCE_INDEX_GID " +
                        "WHERE v.TMPL_GID = ? " +
                        "AND b.TASK_GID IN (SELECT dv.TASK_GID FROM OOS_PC_RPT_VERSION_EXT e " +
                        "  JOIN OOS_PC_AUDIT_DATA_VERSION dv ON dv.DATA_VERSION_GID = e.DATA_VERSION_GID " +
                        "  WHERE e.FETCH_PROFILE_GID = ?) " +
                        "AND NOT EXISTS (SELECT 1 FROM OOS_PC_RPT_FETCH_PLAN p " +
                        "  WHERE p.TMPL_VERSION_GID = b.TMPL_VERSION_GID AND p.BLOCK_KEY = ? AND p.PLAN_KEY = ?) " +
                        "ORDER BY v.VERSION_NO DESC",
                tmplGid, profileGid, blockKey, planKey);
    }

    public List<Map<String, Object>> findMissingRuleBindingsInVersion(long dataVersionGid, long tmplGid, String blockKey, String planKey) {
        return jdbcTemplate.queryForList(
                "SELECT v.VERSION_NO, idx.PRJ_NAME, idx.COST_MONITOR_ID " +
                        "FROM OOS_PC_RPT_TASK_BINDING b " +
                        "JOIN OOS_PC_RPT_TMPL_VERSION v ON b.TMPL_VERSION_GID = v.TMPL_VERSION_GID " +
                        "LEFT JOIN OOS_PC_SOURCE_INDEX idx ON idx.SOURCE_INDEX_GID = b.SOURCE_INDEX_GID " +
                        "JOIN OOS_PC_AUDIT_DATA_VERSION dv ON dv.TASK_GID = b.TASK_GID " +
                        "WHERE dv.DATA_VERSION_GID = ? AND v.TMPL_GID = ? " +
                        "AND NOT EXISTS (SELECT 1 FROM OOS_PC_RPT_FETCH_PLAN p " +
                        "  WHERE p.TMPL_VERSION_GID = b.TMPL_VERSION_GID AND p.BLOCK_KEY = ? AND p.PLAN_KEY = ?) " +
                        "ORDER BY v.VERSION_NO DESC",
                dataVersionGid, tmplGid, blockKey, planKey);
    }

    public Optional<LockedRoute> findLockedRoute(long dataVersionGid, long tmplGid, String blockKey) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT p.PROFILE_GID, p.PROFILE_CODE, p.PROFILE_NAME, i.TMPL_GID, i.BLOCK_KEY, i.PLAN_KEY, " +
                        "i.EXTRA_PARAMS_JSON " +
                        "FROM OOS_PC_RPT_VERSION_EXT ve " +
                        "JOIN OOS_PC_RPT_FETCH_PROFILE p ON ve.FETCH_PROFILE_GID = p.PROFILE_GID AND p.IS_ENABLED = 1 " +
                        "JOIN OOS_PC_RPT_FETCH_PROFILE_ITEM i ON p.PROFILE_GID = i.PROFILE_GID AND i.TMPL_GID = ? AND i.BLOCK_KEY = ? " +
                        "WHERE ve.DATA_VERSION_GID = ?",
                tmplGid, blockKey, dataVersionGid);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(toLockedRoute(rows.get(0)));
    }

    public List<LockedRoute> findLockedRoutesForTemplate(long dataVersionGid, long tmplGid) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT p.PROFILE_GID, p.PROFILE_CODE, p.PROFILE_NAME, i.TMPL_GID, i.BLOCK_KEY, i.PLAN_KEY, " +
                        "i.EXTRA_PARAMS_JSON " +
                        "FROM OOS_PC_RPT_VERSION_EXT ve " +
                        "JOIN OOS_PC_RPT_FETCH_PROFILE p ON ve.FETCH_PROFILE_GID = p.PROFILE_GID AND p.IS_ENABLED = 1 " +
                        "JOIN OOS_PC_RPT_FETCH_PROFILE_ITEM i ON p.PROFILE_GID = i.PROFILE_GID AND i.TMPL_GID = ? " +
                        "WHERE ve.DATA_VERSION_GID = ?",
                tmplGid, dataVersionGid);
        List<LockedRoute> out = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            out.add(toLockedRoute(r));
        }
        return out;
    }

    private static LockedRoute toLockedRoute(Map<String, Object> r) {
        return new LockedRoute(
                ((Number) r.get("PROFILE_GID")).longValue(),
                String.valueOf(r.get("PROFILE_CODE")),
                String.valueOf(r.get("PROFILE_NAME")),
                ((Number) r.get("TMPL_GID")).longValue(),
                String.valueOf(r.get("BLOCK_KEY")),
                r.get("PLAN_KEY") != null ? r.get("PLAN_KEY").toString() : null,
                JsonCodec.parseMap(r.get("EXTRA_PARAMS_JSON"))
        );
    }

    // @feature fetch @rule AT83
    public List<String> rebindBlockers(Long targetTmplGid, Long taskGid, Long targetVersionGid) {
        return jdbcTemplate.query(
                "SELECT p.PROFILE_NAME, i.BLOCK_KEY, i.PLAN_KEY " +
                "FROM OOS_PC_RPT_VERSION_EXT ve " +
                "JOIN OOS_PC_AUDIT_DATA_VERSION dv ON dv.DATA_VERSION_GID = ve.DATA_VERSION_GID " +
                "JOIN OOS_PC_RPT_FETCH_PROFILE p ON ve.FETCH_PROFILE_GID = p.PROFILE_GID AND p.IS_ENABLED = 1 " +
                "JOIN OOS_PC_RPT_FETCH_PROFILE_ITEM i ON i.PROFILE_GID = p.PROFILE_GID AND i.TMPL_GID = ? " +
                "WHERE dv.TASK_GID = ? AND (" +
                "  NOT EXISTS (SELECT 1 FROM OOS_PC_RPT_TMPL_BLOCK b " +
                "    WHERE b.TMPL_VERSION_GID = ? AND b.BLOCK_KEY = i.BLOCK_KEY)" +
                "  OR NOT EXISTS (SELECT 1 FROM OOS_PC_RPT_FETCH_PLAN fp " +
                "    WHERE fp.TMPL_VERSION_GID = ? AND fp.BLOCK_KEY = i.BLOCK_KEY AND fp.PLAN_KEY = i.PLAN_KEY))",
                (rs, i) -> {
                    String profileName = rs.getString("PROFILE_NAME");
                    String planKey = rs.getString("PLAN_KEY");
                    return (profileName != null && !profileName.isBlank() ? profileName.trim() : "取数方案")
                            + "（块 " + rs.getString("BLOCK_KEY") + " · 规则 "
                            + (planKey != null && !planKey.isBlank() ? planKey : "未绑定") + "）";
                }, targetTmplGid, taskGid, targetVersionGid, targetVersionGid);
    }
}
