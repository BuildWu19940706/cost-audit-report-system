package com.pipeline.report.module.template.infra;

import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.GidCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.*;

/**
 * 模板版本仓储：唯一负责 {@code OOS_PC_RPT_TMPL_VERSION} 的 DML 写入（匹配 table_ownership.json）。
 */
// @feature template-publish @rule M18
@Repository
@RequiredArgsConstructor
public class TemplateVersionRepository {

    private final JdbcTemplate jdbcTemplate;

    public record VersionLockRow(
            long tmplVersionGid,
            long tmplGid,
            String versionState,
            int draftRev,
            String publishRequestId,
            String publishRequestHash
    ) {}

    public record PublishedRequestRecord(long tmplVersionGid, String publishRequestHash) {}

    public List<Map<String, Object>> listByTemplate(Long tmplGid) {
        return jdbcTemplate.query(
                "SELECT TMPL_VERSION_GID, TMPL_GID, VERSION_NO, VERSION_STATE, DRAFT_REV, DEFINITION_HASH, " +
                "PUBLISHED_AT, PUBLISHED_BY, LAST_UP_TIME " +
                "FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID = ? ORDER BY VERSION_NO DESC",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("tmplVersionGid", rs.getLong("TMPL_VERSION_GID"));
                    m.put("tmplGid", rs.getLong("TMPL_GID"));
                    m.put("versionNo", rs.getInt("VERSION_NO"));
                    m.put("versionState", rs.getString("VERSION_STATE"));
                    m.put("draftRev", rs.getInt("DRAFT_REV"));
                    m.put("definitionHash", rs.getString("DEFINITION_HASH"));
                    m.put("publishedAt", rs.getTimestamp("PUBLISHED_AT") != null ? rs.getTimestamp("PUBLISHED_AT").toInstant() : null);
                    m.put("publishedBy", rs.getString("PUBLISHED_BY"));
                    return m;
                }, tmplGid);
    }

    public List<Map<String, Object>> listPublishOverviewDrafts() {
        return jdbcTemplate.query(
                "SELECT v.TMPL_VERSION_GID, v.TMPL_GID, v.VERSION_NO, v.DRAFT_REV, v.LAST_UP_TIME, " +
                "t.TMPL_CODE, t.TMPL_NAME, t.SCOPE_TYPE, t.LATEST_VERSION_GID, " +
                "(SELECT lv.VERSION_NO FROM OOS_PC_RPT_TMPL_VERSION lv WHERE lv.TMPL_VERSION_GID = t.LATEST_VERSION_GID) AS LATEST_VER_NO, " +
                "(SELECT COUNT(1) FROM OOS_PC_RPT_TMPL_BLOCK b WHERE b.TMPL_VERSION_GID = v.TMPL_VERSION_GID) AS BLOCK_COUNT, " +
                "(SELECT COUNT(1) FROM OOS_PC_RPT_DIM_ITEM i WHERE i.TMPL_VERSION_GID = v.TMPL_VERSION_GID) AS ITEM_COUNT " +
                "FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t ON v.TMPL_GID = t.TMPL_GID " +
                "WHERE v.VERSION_STATE = 'DRAFT' ORDER BY v.LAST_UP_TIME DESC",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("tmplVersionGid", rs.getLong("TMPL_VERSION_GID"));
                    m.put("tmplGid", rs.getLong("TMPL_GID"));
                    m.put("tmplCode", rs.getString("TMPL_CODE"));
                    m.put("tmplName", rs.getString("TMPL_NAME"));
                    m.put("scopeType", rs.getString("SCOPE_TYPE"));
                    m.put("versionNo", rs.getInt("VERSION_NO"));
                    m.put("draftRev", rs.getInt("DRAFT_REV"));
                    m.put("latestVersionNo", rs.getObject("LATEST_VER_NO") != null ? rs.getInt("LATEST_VER_NO") : null);
                    m.put("blockCount", rs.getInt("BLOCK_COUNT"));
                    m.put("itemCount", rs.getInt("ITEM_COUNT"));
                    m.put("lastUpTime", rs.getTimestamp("LAST_UP_TIME") != null ? rs.getTimestamp("LAST_UP_TIME").toInstant() : null);
                    return m;
                });
    }

    public List<Map<String, Object>> listPublishOverviewPublished() {
        return jdbcTemplate.query(
                "SELECT v.TMPL_VERSION_GID, v.TMPL_GID, v.VERSION_NO, v.PUBLISHED_AT, v.PUBLISHED_BY, " +
                "t.TMPL_CODE, t.TMPL_NAME, t.SCOPE_TYPE, t.LATEST_VERSION_GID, " +
                "(SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING b WHERE b.TMPL_VERSION_GID = v.TMPL_VERSION_GID) AS BOUND_COUNT " +
                "FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t ON v.TMPL_GID = t.TMPL_GID " +
                "WHERE v.VERSION_STATE = 'PUBLISHED' ORDER BY v.PUBLISHED_AT DESC, v.TMPL_VERSION_GID DESC",
                (rs, i) -> {
                    long verGid = rs.getLong("TMPL_VERSION_GID");
                    Long latestGid = rs.getObject("LATEST_VERSION_GID") != null ? rs.getLong("LATEST_VERSION_GID") : null;
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("tmplVersionGid", verGid);
                    m.put("tmplGid", rs.getLong("TMPL_GID"));
                    m.put("tmplCode", rs.getString("TMPL_CODE"));
                    m.put("tmplName", rs.getString("TMPL_NAME"));
                    m.put("scopeType", rs.getString("SCOPE_TYPE"));
                    m.put("versionNo", rs.getInt("VERSION_NO"));
                    m.put("isLatest", latestGid != null && latestGid == verGid);
                    m.put("boundCount", rs.getInt("BOUND_COUNT"));
                    m.put("publishedAt", rs.getTimestamp("PUBLISHED_AT") != null ? rs.getTimestamp("PUBLISHED_AT").toInstant() : null);
                    m.put("publishedBy", rs.getString("PUBLISHED_BY"));
                    return m;
                });
    }

    public Optional<Map<String, Object>> findVersionDetailHeader(Long tmplVersionGid) {
        List<Map<String, Object>> vers = jdbcTemplate.query(
                "SELECT v.TMPL_VERSION_GID, v.TMPL_GID, v.VERSION_NO, v.VERSION_STATE, v.DRAFT_REV, v.DEFINITION_HASH, " +
                "v.MANIFEST_JSON, v.PUBLISHED_AT, v.PUBLISHED_BY, " +
                "t.TMPL_CODE, t.TMPL_NAME, t.SCOPE_TYPE, t.OWNER_TASK_GID, t.LATEST_VERSION_GID " +
                "FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t ON v.TMPL_GID = t.TMPL_GID " +
                "WHERE v.TMPL_VERSION_GID = ?",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("tmplVersionGid", rs.getLong("TMPL_VERSION_GID"));
                    m.put("tmplGid", rs.getLong("TMPL_GID"));
                    m.put("tmplCode", rs.getString("TMPL_CODE"));
                    m.put("tmplName", rs.getString("TMPL_NAME"));
                    m.put("scopeType", rs.getString("SCOPE_TYPE"));
                    m.put("ownerTaskGid", rs.getObject("OWNER_TASK_GID") != null ? rs.getLong("OWNER_TASK_GID") : null);
                    m.put("versionNo", rs.getInt("VERSION_NO"));
                    m.put("versionState", rs.getString("VERSION_STATE"));
                    m.put("readOnly", !"DRAFT".equals(rs.getString("VERSION_STATE")));
                    m.put("draftRev", rs.getInt("DRAFT_REV"));
                    m.put("definitionHash", rs.getString("DEFINITION_HASH"));
                    m.put("manifest", JsonCodec.parseMap(rs.getString("MANIFEST_JSON")));
                    m.put("publishedAt", rs.getTimestamp("PUBLISHED_AT") != null ? rs.getTimestamp("PUBLISHED_AT").toInstant() : null);
                    m.put("publishedBy", rs.getString("PUBLISHED_BY"));
                    return m;
                }, tmplVersionGid);
        return vers.isEmpty() ? Optional.empty() : Optional.of(vers.get(0));
    }

    public Optional<VersionLockRow> findVersionStateRow(Long tmplVersionGid) {
        List<VersionLockRow> rows = jdbcTemplate.query(
                "SELECT TMPL_VERSION_GID, TMPL_GID, VERSION_STATE, DRAFT_REV, PUBLISH_REQUEST_ID, PUBLISH_REQUEST_HASH " +
                "FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?",
                (rs, i) -> new VersionLockRow(
                        rs.getLong("TMPL_VERSION_GID"),
                        rs.getLong("TMPL_GID"),
                        rs.getString("VERSION_STATE"),
                        rs.getInt("DRAFT_REV"),
                        rs.getString("PUBLISH_REQUEST_ID"),
                        rs.getString("PUBLISH_REQUEST_HASH")
                ), tmplVersionGid);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /** 短事务行锁：锁定指定模板版本行防止与草稿保存/并发发布产生竞态。 */
    public Optional<VersionLockRow> lockVersionForUpdate(Long tmplVersionGid) {
        List<VersionLockRow> rows = jdbcTemplate.query(
                "SELECT TMPL_VERSION_GID, TMPL_GID, VERSION_STATE, DRAFT_REV, PUBLISH_REQUEST_ID, PUBLISH_REQUEST_HASH " +
                "FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ? FOR UPDATE",
                (rs, i) -> new VersionLockRow(
                        rs.getLong("TMPL_VERSION_GID"),
                        rs.getLong("TMPL_GID"),
                        rs.getString("VERSION_STATE"),
                        rs.getInt("DRAFT_REV"),
                        rs.getString("PUBLISH_REQUEST_ID"),
                        rs.getString("PUBLISH_REQUEST_HASH")
                ), tmplVersionGid);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /**
     * 按 {@code TMPL_VERSION_GID} 升序去重加行锁（兼容 H2 与 openGauss），
     * 消除本版本与外部依赖版本并发发布时的互引成环与死锁风险。
     */
    public Map<Long, VersionLockRow> lockVersionsForUpdateInOrder(Collection<Long> versionGids) {
        if (versionGids == null || versionGids.isEmpty()) {
            return Map.of();
        }
        List<Long> sorted = versionGids.stream().filter(Objects::nonNull).distinct().sorted().toList();
        Map<Long, VersionLockRow> locked = new LinkedHashMap<>();
        for (Long gid : sorted) {
            lockVersionForUpdate(gid).ifPresent(row -> locked.put(gid, row));
        }
        return locked;
    }

    public Optional<PublishedRequestRecord> findPublishedByRequestId(Long tmplGid, String requestId) {
        List<PublishedRequestRecord> rows = jdbcTemplate.query(
                "SELECT TMPL_VERSION_GID, PUBLISH_REQUEST_HASH FROM OOS_PC_RPT_TMPL_VERSION " +
                "WHERE TMPL_GID = ? AND PUBLISH_REQUEST_ID = ? AND VERSION_STATE = 'PUBLISHED'",
                (rs, i) -> new PublishedRequestRecord(rs.getLong("TMPL_VERSION_GID"), rs.getString("PUBLISH_REQUEST_HASH")),
                tmplGid, requestId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public String findVersionState(Long tmplVersionGid) {
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT VERSION_STATE FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?",
                String.class, tmplVersionGid);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Optional<Long> findLatestDraftGid(Long tmplGid) {
        List<Long> rows = jdbcTemplate.queryForList(
                "SELECT TMPL_VERSION_GID FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID = ? AND VERSION_STATE = 'DRAFT' ORDER BY VERSION_NO DESC LIMIT 1",
                Long.class, tmplGid);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public int findMaxVersionNo(Long tmplGid) {
        Integer max = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(VERSION_NO), 0) FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID = ?",
                Integer.class, tmplGid);
        return max == null ? 0 : max;
    }

    public String findManifestJson(Long tmplVersionGid) {
        return jdbcTemplate.queryForObject(
                "SELECT MANIFEST_JSON FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?",
                String.class, tmplVersionGid);
    }

    public List<Long> listVersionGidsByTemplate(Long tmplGid) {
        return jdbcTemplate.queryForList(
                "SELECT TMPL_VERSION_GID FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID = ?",
                Long.class, tmplGid);
    }

    public void insertDraft(long verGid, long tmplGid, int versionNo, String manifestJson, Timestamp now, String user) {
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_TMPL_VERSION (TMPL_VERSION_GID, TMPL_GID, VERSION_NO, VERSION_STATE, DRAFT_REV, " +
                "DEFINITION_HASH, MANIFEST_JSON, LAYOUT_RESOURCE_GID, PUBLISH_REQUEST_ID, PUBLISH_REQUEST_HASH, " +
                "PUBLISHED_AT, PUBLISHED_BY, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, 'DRAFT', 1, NULL, ?, NULL, NULL, NULL, NULL, NULL, ?, ?, ?, ?)",
                verGid, tmplGid, versionNo, manifestJson, now, user, now, user);
    }

    public void insertPublishedDirect(long verGid, long tmplGid, int versionNo, String definitionHash,
                                      String manifestJson, Timestamp now, String user) {
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_TMPL_VERSION (TMPL_VERSION_GID, TMPL_GID, VERSION_NO, VERSION_STATE, DRAFT_REV, " +
                "DEFINITION_HASH, MANIFEST_JSON, PUBLISHED_AT, PUBLISHED_BY, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, 'PUBLISHED', 1, ?, ?, ?, ?, ?, ?, ?, ?)",
                verGid, tmplGid, versionNo, definitionHash, manifestJson, now, user, now, user, now, user);
    }

    public int updateDraftManifestAndBumpRev(long tmplVersionGid, String manifestJson, int expectedDraftRev,
                                             Timestamp now, String user) {
        return jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TMPL_VERSION SET MANIFEST_JSON = ?, DRAFT_REV = DRAFT_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE TMPL_VERSION_GID = ? AND VERSION_STATE = 'DRAFT' AND DRAFT_REV = ?",
                manifestJson, now, user, tmplVersionGid, expectedDraftRev);
    }

    public int bumpDraftRev(long tmplVersionGid, int expectedDraftRev, Timestamp now, String user) {
        return jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TMPL_VERSION SET DRAFT_REV = DRAFT_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE TMPL_VERSION_GID = ? AND VERSION_STATE = 'DRAFT' AND DRAFT_REV = ?",
                now, user, tmplVersionGid, expectedDraftRev);
    }

    public void updateManifestOnly(long tmplVersionGid, String manifestJson, Timestamp now, String user) {
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TMPL_VERSION SET MANIFEST_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE TMPL_VERSION_GID = ?",
                manifestJson, now, user, tmplVersionGid);
    }

    public int casPublish(long tmplVersionGid, String defHash, String reqId, String reqHash,
                          int expectedDraftRev, Timestamp now, String user) {
        return jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TMPL_VERSION SET VERSION_STATE = 'PUBLISHED', DEFINITION_HASH = ?, " +
                "PUBLISH_REQUEST_ID = ?, PUBLISH_REQUEST_HASH = ?, PUBLISHED_AT = ?, PUBLISHED_BY = ?, " +
                "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE TMPL_VERSION_GID = ? AND VERSION_STATE = 'DRAFT' AND DRAFT_REV = ?",
                defHash, reqId, reqHash, now, user, now, user, tmplVersionGid, expectedDraftRev);
    }

    public void deleteByTemplate(long tmplGid) {
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID = ?", tmplGid);
    }

    public Map<String, Object> findTmplAndState(Long verGid) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT TMPL_GID, VERSION_STATE FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?", verGid);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tmplGid", GidCodec.toLong(row.get("TMPL_GID")));
        out.put("versionState", String.valueOf(row.get("VERSION_STATE")));
        return out;
    }
}
