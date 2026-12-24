package com.pipeline.report.module.template.infra;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.pipeline.report.shared.value.GidCodec;
import com.pipeline.report.shared.jdbc.BatchQuery;
import com.pipeline.report.module.template.facade.TemplateFacade.BindingSummary;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.*;

/**
 * 模板主档仓储：唯一负责 {@code OOS_PC_RPT_TEMPLATE} 的 DML 写入（匹配 table_ownership.json）。
 */
// @feature template-designer @rule M01
@Repository
@RequiredArgsConstructor
public class TemplateRepository {

    private final JdbcTemplate jdbcTemplate;

    public long count() {
        Long cnt = jdbcTemplate.queryForObject("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE", Long.class);
        return cnt == null ? 0L : cnt;
    }

    public List<Map<String, Object>> listTemplates(String keyword, String scopeType, Long ownerTaskGid) {
        StringBuilder sql = new StringBuilder(
                "SELECT t.TMPL_GID, t.TMPL_CODE, t.TMPL_NAME, t.SCOPE_TYPE, t.OWNER_TASK_GID, " +
                "t.LATEST_VERSION_GID, t.COPIED_FROM_VERSION_GID, t.TEMPLATE_REV, t.LAST_UP_TIME, " +
                "(SELECT MAX(v.VERSION_NO) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'PUBLISHED') AS LATEST_VER_NO, " +
                "(SELECT MAX(v.PUBLISHED_AT) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'PUBLISHED') AS LATEST_PUB_AT, " +
                "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'DRAFT') AS DRAFT_VER_GID, " +
                "(SELECT COUNT(1) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'PUBLISHED') AS PUBLISHED_COUNT " +
                "FROM OOS_PC_RPT_TEMPLATE t WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND (LOWER(t.TMPL_CODE) LIKE ? OR LOWER(t.TMPL_NAME) LIKE ?)");
            String like = "%" + keyword.trim().toLowerCase() + "%";
            args.add(like);
            args.add(like);
        }
        if (scopeType != null && !scopeType.isBlank()) {
            sql.append(" AND t.SCOPE_TYPE = ?");
            args.add(scopeType);
        }
        if (ownerTaskGid != null) {
            sql.append(" AND (t.SCOPE_TYPE = 'COMMON' OR t.OWNER_TASK_GID = ?)");
            args.add(ownerTaskGid);
        }
        sql.append(" ORDER BY t.LAST_UP_TIME DESC, t.TMPL_GID DESC");

        return jdbcTemplate.query(sql.toString(), (rs, i) -> {
            long tmplGid = rs.getLong("TMPL_GID");
            Long latestVerGid = rs.getObject("LATEST_VERSION_GID") != null ? rs.getLong("LATEST_VERSION_GID") : null;
            Long draftVerGid = rs.getObject("DRAFT_VER_GID") != null ? rs.getLong("DRAFT_VER_GID") : null;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("tmplGid", tmplGid);
            m.put("tmplCode", rs.getString("TMPL_CODE"));
            m.put("tmplName", rs.getString("TMPL_NAME"));
            m.put("scopeType", rs.getString("SCOPE_TYPE"));
            m.put("ownerTaskGid", rs.getObject("OWNER_TASK_GID") != null ? rs.getLong("OWNER_TASK_GID") : null);
            m.put("latestVersionGid", latestVerGid);
            m.put("latestVersionNo", rs.getObject("LATEST_VER_NO") != null ? rs.getInt("LATEST_VER_NO") : null);
            m.put("latestPublishedAt", rs.getTimestamp("LATEST_PUB_AT") != null ? rs.getTimestamp("LATEST_PUB_AT").toInstant() : null);
            m.put("draftVersionGid", draftVerGid);
            m.put("publishedCount", rs.getInt("PUBLISHED_COUNT"));
            m.put("templateRev", rs.getInt("TEMPLATE_REV"));
            m.put("lastUpTime", rs.getTimestamp("LAST_UP_TIME") != null ? rs.getTimestamp("LAST_UP_TIME").toInstant() : null);
            return m;
        }, args.toArray());
    }

    public Optional<Map<String, Object>> findBasicByGid(Long tmplGid) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT TMPL_GID, TMPL_CODE, TMPL_NAME, SCOPE_TYPE, OWNER_TASK_GID, LATEST_VERSION_GID " +
                "FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?", tmplGid);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public Optional<Long> findLatestVersionGidByCode(String tmplCode) {
        List<Long> existed = jdbcTemplate.queryForList(
                "SELECT LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = ? AND LATEST_VERSION_GID IS NOT NULL",
                Long.class, tmplCode);
        return existed.isEmpty() ? Optional.empty() : Optional.of(existed.get(0));
    }

    public Long findLatestVersionGid(Long tmplGid) {
        List<Long> rows = jdbcTemplate.queryForList(
                "SELECT LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?",
                Long.class, tmplGid);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Optional<Map<String, Object>> findTemplateMetaByVersionGid(Long verGid) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT t.TMPL_GID, t.TMPL_NAME, t.SCOPE_TYPE, t.OWNER_TASK_GID " +
                "FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID " +
                "WHERE v.TMPL_VERSION_GID = ?", verGid);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public boolean existsCodeInScope(String code, String scopeType, Long ownerTaskGid, Long excludeGid) {
        Integer cnt;
        if ("COMMON".equals(scopeType)) {
            if (excludeGid == null) {
                cnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = ? AND SCOPE_TYPE = 'COMMON'",
                        Integer.class, code);
            } else {
                cnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = ? AND SCOPE_TYPE = 'COMMON' AND TMPL_GID <> ?",
                        Integer.class, code, excludeGid);
            }
        } else {
            if (excludeGid == null) {
                cnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = ? AND SCOPE_TYPE = 'TASK' AND OWNER_TASK_GID = ?",
                        Integer.class, code, ownerTaskGid);
            } else {
                cnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = ? AND SCOPE_TYPE = 'TASK' AND OWNER_TASK_GID = ? AND TMPL_GID <> ?",
                        Integer.class, code, ownerTaskGid, excludeGid);
            }
        }
        return cnt != null && cnt > 0;
    }

    public void insert(long tmplGid, String tmplCode, String tmplName, String scopeType,
                       Long ownerTaskGid, Long copiedFromVerGid, Timestamp now, String user) {
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_TEMPLATE (TMPL_GID, TMPL_CODE, TMPL_NAME, SCOPE_TYPE, OWNER_TASK_GID, " +
                "LATEST_VERSION_GID, COPIED_FROM_VERSION_GID, TEMPLATE_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, ?, ?, NULL, ?, 1, ?, ?, ?, ?)",
                tmplGid, tmplCode, tmplName, scopeType, ownerTaskGid, copiedFromVerGid, now, user, now, user);
    }

    public void updateName(long tmplGid, String tmplName, Timestamp now, String user) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TEMPLATE SET TMPL_NAME = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE TMPL_GID = ?",
                tmplName, now, user, tmplGid);
    }

    public void updateLatestVersion(long tmplGid, long latestVersionGid, Timestamp now, String user) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TEMPLATE SET LATEST_VERSION_GID = ?, TEMPLATE_REV = TEMPLATE_REV + 1, " +
                "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE TMPL_GID = ?",
                latestVersionGid, now, user, tmplGid);
    }

    public void updateLatestVersionDirect(long tmplGid, long latestVersionGid) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TEMPLATE SET LATEST_VERSION_GID = ? WHERE TMPL_GID = ?",
                latestVersionGid, tmplGid);
    }

    public void deleteByGid(long tmplGid) {
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?", tmplGid);
    }

    public Map<Long, Long> findLatestVersionGids(Collection<Long> tmplGids) {
        Map<Long, Long> out = new LinkedHashMap<>();
        if (tmplGids == null || tmplGids.isEmpty()) {
            return out;
        }
        for (Long gid : tmplGids) {
            if (gid == null) continue;
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT TMPL_GID, LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?", gid);
            if (!rows.isEmpty()) {
                out.put(GidCodec.toLong(rows.get(0).get("TMPL_GID")),
                        GidCodec.toLong(rows.get(0).get("LATEST_VERSION_GID")));
            }
        }
        return out;
    }

    /** 按 TMPL_GID 去重升序锁定模板主表行，消除并发互引发布成环与最新版本指针漂移。 */
    public Map<Long, Long> lockTemplatesForUpdateInOrder(Collection<Long> tmplGids) {
        Map<Long, Long> out = new LinkedHashMap<>();
        if (tmplGids == null || tmplGids.isEmpty()) {
            return out;
        }
        TreeSet<Long> ordered = new TreeSet<>();
        for (Long gid : tmplGids) {
            if (gid != null) {
                ordered.add(gid);
            }
        }
        for (Long gid : ordered) {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT TMPL_GID, LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ? FOR UPDATE", gid);
            if (!rows.isEmpty()) {
                out.put(GidCodec.toLong(rows.get(0).get("TMPL_GID")),
                        GidCodec.toLong(rows.get(0).get("LATEST_VERSION_GID")));
            }
        }
        return out;
    }

    public List<Long> listAllTemplateGidsOrdered() {
        return jdbcTemplate.queryForList(
                "SELECT TMPL_GID FROM OOS_PC_RPT_TEMPLATE ORDER BY TMPL_CODE, TMPL_GID", Long.class);
    }

    public Set<String> listAllTemplateCodes() {
        return new HashSet<>(jdbcTemplate.queryForList("SELECT TMPL_CODE FROM OOS_PC_RPT_TEMPLATE", String.class));
    }

    public Map<Long, String> loadTemplateCodeByGid() {
        Map<Long, String> map = new HashMap<>();
        jdbcTemplate.query("SELECT TMPL_GID, TMPL_CODE FROM OOS_PC_RPT_TEMPLATE", rs -> {
            map.put(rs.getLong("TMPL_GID"), rs.getString("TMPL_CODE"));
        });
        return map;
    }

    public Optional<Map<String, Object>> findExportVersionMeta(Long tmplGid) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT LATEST_VERSION_GID, " +
                        "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'DRAFT') AS DRAFT_VER_GID " +
                        "FROM OOS_PC_RPT_TEMPLATE t WHERE t.TMPL_GID = ?", tmplGid);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public Optional<Map<String, Object>> findExistingWithDraft(String tmplCode, String scopeType, Long ownerTaskGid) {
        List<Map<String, Object>> rows;
        if ("COMMON".equals(scopeType)) {
            rows = jdbcTemplate.queryForList(
                    "SELECT TMPL_GID, TMPL_NAME, LATEST_VERSION_GID, " +
                            "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'DRAFT') AS DRAFT_VER_GID " +
                            "FROM OOS_PC_RPT_TEMPLATE t WHERE t.TMPL_CODE = ? AND t.SCOPE_TYPE = 'COMMON'",
                    tmplCode);
        } else {
            rows = jdbcTemplate.queryForList(
                    "SELECT TMPL_GID, TMPL_NAME, LATEST_VERSION_GID, " +
                            "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'DRAFT') AS DRAFT_VER_GID " +
                            "FROM OOS_PC_RPT_TEMPLATE t WHERE t.TMPL_CODE = ? AND t.SCOPE_TYPE = 'TASK' AND t.OWNER_TASK_GID = ?",
                    tmplCode, ownerTaskGid);
        }
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    // @feature binding @rule S05
    public Map<Long, BindingSummary> bindingSummaries(List<Long> versions) {
        Map<Long, List<String>> names = new HashMap<>();
        Set<Long> fillVersions = new HashSet<>();
        BatchQuery.forEach(new NamedParameterJdbcTemplate(jdbcTemplate), """
                SELECT TMPL_VERSION_GID, BLOCK_NAME, TABLE_TYPE FROM OOS_PC_RPT_TMPL_BLOCK
                WHERE TMPL_VERSION_GID IN (:ids) ORDER BY TMPL_VERSION_GID, SORT_NO
                """, versions, Map.of(), rs -> {
            long version = rs.getLong("TMPL_VERSION_GID");
            names.computeIfAbsent(version, k -> new ArrayList<>()).add(rs.getString("BLOCK_NAME"));
            if (!"QUERY".equals(rs.getString("TABLE_TYPE"))) fillVersions.add(version);
        });
        Map<Long, BindingSummary> result = new HashMap<>();
        BatchQuery.forEach(new NamedParameterJdbcTemplate(jdbcTemplate), """
                SELECT v.TMPL_VERSION_GID, v.TMPL_GID, v.VERSION_NO, t.TMPL_CODE, t.TMPL_NAME,
                       t.LATEST_VERSION_GID, lv.VERSION_NO AS LATEST_VER_NO
                FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t ON v.TMPL_GID = t.TMPL_GID
                LEFT JOIN OOS_PC_RPT_TMPL_VERSION lv ON t.LATEST_VERSION_GID = lv.TMPL_VERSION_GID
                WHERE v.TMPL_VERSION_GID IN (:ids)
                """, versions, Map.of(), rs -> {
            long version = rs.getLong("TMPL_VERSION_GID");
            var blocks = names.getOrDefault(version, List.of());
            result.put(version, new BindingSummary(rs.getLong("TMPL_GID"), rs.getString("TMPL_CODE"),
                    rs.getString("TMPL_NAME"), rs.getInt("VERSION_NO"), GidCodec.toLong(rs.getObject("LATEST_VERSION_GID")),
                    rs.getObject("LATEST_VER_NO") == null ? null : rs.getInt("LATEST_VER_NO"), blocks,
                    !blocks.isEmpty() && !fillVersions.contains(version)));
        });
        return Map.copyOf(result);
    }
}
