package com.pipeline.report.module.fetch;

import com.fasterxml.jackson.core.type.TypeReference;
import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.*;
import com.pipeline.report.module.job.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * 取数方案路由管理服务（CR-009 / AT79）。
 * 两层解耦：模板数据块的取数规则绑定唯一接口并声明默认规则 → 独立取数方案按 (TMPL_GID, BLOCK_KEY) 指定规则 →
 * 监审数据版本绑定取数方案并在运行时强制锁定该方案指定的规则；未绑定方案时按块默认规则执行。
 */
@Service
@RequiredArgsConstructor
public class FetchProfileService {

    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final MenuAuthAdapter authAdapter;
    private final AuditLogService auditLogService;

    public record LockedRoute(
            Long profileGid,
            String profileCode,
            String profileName,
            Long tmplGid,
            String blockKey,
            String planKey,
            Map<String, Object> extraParams
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("lockedByProfile", true);
            m.put("profileGid", profileGid);
            m.put("profileCode", profileCode);
            m.put("profileName", profileName);
            m.put("tmplGid", tmplGid);
            m.put("blockKey", blockKey);
            m.put("planKey", planKey);
            m.put("extraParams", extraParams != null ? extraParams : Map.of());
            return m;
        }
    }

    /**
     * 查询全部取数方案台账（含路由项数量与已绑定数据版本数）。
     */
    // @feature fetch @rule AT79
    public List<Map<String, Object>> listProfiles() {
        authAdapter.requireMenu("VERSION_MANAGE");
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

    /**
     * 查询单个取数方案主档及全部模板数据块路由明细（需具备版本管理权限）。
     */
    // @feature fetch @rule AT79
    public Map<String, Object> getProfileDetail(Long profileGid) {
        authAdapter.requireMenu("VERSION_MANAGE");
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT PROFILE_GID, PROFILE_CODE, PROFILE_NAME, DESCRIPTION, IS_ENABLED, CRE_TIME, FOUNDER, LAST_UP_TIME " +
                "FROM OOS_PC_RPT_FETCH_PROFILE WHERE PROFILE_GID = ?", profileGid);
        if (rows.isEmpty()) {
            throw new BizException("NOT_FOUND", "取数方案不存在: " + profileGid);
        }
        Map<String, Object> r = rows.get(0);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("profileGid", ((Number) r.get("PROFILE_GID")).longValue());
        out.put("profileCode", r.get("PROFILE_CODE"));
        out.put("profileName", r.get("PROFILE_NAME"));
        out.put("description", r.get("DESCRIPTION"));
        out.put("enabled", ((Number) r.get("IS_ENABLED")).intValue() == 1);
        out.put("founder", r.get("FOUNDER"));

        List<Map<String, Object>> items = jdbcTemplate.query(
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
                    it.put("extraParams", JsonUtils.parseMap(rs.getString("EXTRA_PARAMS_JSON")));
                    return it;
                },
                profileGid
        );
        // 路由项只存规则编码，规则名称与接口一律按生效版本联查；查不到即说明规则已失效，前端标红补选
        for (Map<String, Object> it : items) {
            long tmplGid = ((Number) it.get("tmplGid")).longValue();
            String blockKey = String.valueOf(it.get("blockKey"));
            String planKey = it.get("planKey") != null ? it.get("planKey").toString() : null;
            Map<String, Object> rule = findRuleInEffectiveVersion(tmplGid, blockKey, planKey);
            it.put("ruleFound", rule != null);
            it.put("planName", rule != null ? rule.get("planName") : null);
            it.put("resourceCode", rule != null ? rule.get("resourceCode") : null);
            it.put("resourceName", rule != null ? rule.get("resourceName") : null);
            it.put("writeStrategy", rule != null ? rule.get("writeStrategy") : null);
        }
        out.put("items", items);
        return out;
    }

    /**
     * 供取数方案配置页使用的模板数据块及候选接口目录（AT79）。
     */
    // @feature fetch @rule AT79
    public List<Map<String, Object>> listTemplateBlockCandidates() {
        authAdapter.requireMenu("VERSION_MANAGE");
        List<Map<String, Object>> templates = jdbcTemplate.queryForList(
                "SELECT t.TMPL_GID, t.TMPL_CODE, t.TMPL_NAME, " +
                "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'PUBLISHED') AS PUB_VER_GID, " +
                "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID) AS LATEST_VER_GID, " +
                "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'DRAFT') AS DRAFT_VER_GID " +
                "FROM OOS_PC_RPT_TEMPLATE t ORDER BY t.TMPL_CODE");

        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> t : templates) {
            Object verObj = t.get("PUB_VER_GID") != null ? t.get("PUB_VER_GID") : t.get("LATEST_VER_GID");
            if (verObj == null) continue;
            long verGid = ((Number) verObj).longValue();
            long tmplGid = ((Number) t.get("TMPL_GID")).longValue();
            Long draftVerGid = t.get("DRAFT_VER_GID") != null ? ((Number) t.get("DRAFT_VER_GID")).longValue() : null;

            List<Map<String, Object>> verRows = jdbcTemplate.queryForList(
                    "SELECT VERSION_NO, VERSION_STATE FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?", verGid);
            if (verRows.isEmpty()) continue;
            String versionState = String.valueOf(verRows.get(0).get("VERSION_STATE"));
            Object versionNo = verRows.get(0).get("VERSION_NO");

            List<Map<String, Object>> blocks = jdbcTemplate.queryForList(
                    "SELECT BLOCK_KEY, BLOCK_NAME, TABLE_TYPE FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ? ORDER BY SORT_NO",
                    verGid);
            for (Map<String, Object> b : blocks) {
                String blockKey = String.valueOf(b.get("BLOCK_KEY"));
                List<Map<String, Object>> rules = loadRulesInVersion(verGid, blockKey);

                // 未配置取数规则的块不再静默丢弃：仍返回并标记 routable=false，前端置灰并说明原因，
                // 避免新建取数方案时下拉只剩"无数据"却没有任何可操作提示。
                int draftPlanCount = 0;
                Object draftVersionNo = null;
                if (rules.isEmpty() && draftVerGid != null && draftVerGid != verGid) {
                    Integer cnt = jdbcTemplate.queryForObject(
                            "SELECT COUNT(1) FROM OOS_PC_RPT_FETCH_PLAN WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ?",
                            Integer.class, draftVerGid, blockKey);
                    draftPlanCount = cnt != null ? cnt : 0;
                    if (draftPlanCount > 0) {
                        List<Map<String, Object>> draftRows = jdbcTemplate.queryForList(
                                "SELECT VERSION_NO FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?", draftVerGid);
                        if (!draftRows.isEmpty()) draftVersionNo = draftRows.get(0).get("VERSION_NO");
                    }
                }

                String defaultPlanKey = null;
                String defaultResourceCode = null;
                for (Map<String, Object> rule : rules) {
                    if (Boolean.TRUE.equals(rule.get("isDefault"))) {
                        defaultPlanKey = String.valueOf(rule.get("planKey"));
                        defaultResourceCode = rule.get("resourceCode") != null ? rule.get("resourceCode").toString() : null;
                        break;
                    }
                }
                if (defaultPlanKey == null && !rules.isEmpty()) {
                    defaultPlanKey = String.valueOf(rules.get(0).get("planKey"));
                    defaultResourceCode = rules.get(0).get("resourceCode") != null ? rules.get(0).get("resourceCode").toString() : null;
                }
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("tmplGid", tmplGid);
                entry.put("tmplCode", t.get("TMPL_CODE"));
                entry.put("tmplName", t.get("TMPL_NAME"));
                entry.put("blockKey", blockKey);
                entry.put("blockName", b.get("BLOCK_NAME"));
                entry.put("tableType", b.get("TABLE_TYPE"));
                entry.put("tmplVersionGid", verGid);
                entry.put("versionNo", versionNo);
                entry.put("versionState", versionState);
                entry.put("planCount", rules.size());
                entry.put("routable", !rules.isEmpty());
                entry.put("draftPlanCount", draftPlanCount);
                entry.put("draftVersionNo", draftVersionNo);
                entry.put("defaultPlanKey", defaultPlanKey);
                entry.put("defaultResourceCode", defaultResourceCode);
                entry.put("rules", rules);
                result.add(entry);
            }
        }
        return result;
    }

    /**
     * 新建取数方案并原子保存模板数据块路由项（严格校验所选接口属于模板取数规则的默认/候选接口集合）。
     */
    // @feature fetch @rule AT79
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> createProfile(Map<String, Object> req) {
        authAdapter.requireMenu("VERSION_MANAGE");
        String code = reqString(req, "profileCode", "取数方案编码不能为空");
        String name = reqString(req, "profileName", "取数方案名称不能为空");
        String desc = req.get("description") != null ? req.get("description").toString() : "";
        validateProfileLengths(code, name, desc);
        boolean enabled = parseEnabled(req.get("enabled"));

        Integer dup = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_FETCH_PROFILE WHERE PROFILE_CODE = ?", Integer.class, code);
        if (dup != null && dup > 0) {
            throw new BizException("DUPLICATE_CODE", "取数方案编码已存在: " + code);
        }

        long profileGid = idGenerator.nextId();
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_FETCH_PROFILE (PROFILE_GID, PROFILE_CODE, PROFILE_NAME, DESCRIPTION, IS_ENABLED, " +
                "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                profileGid, code, name, desc, enabled ? 1 : 0, now, user, now, user);

        List<Map<String, Object>> items = req.get("items") instanceof List<?> list
                ? (List<Map<String, Object>>) list : List.of();
        replaceProfileItems(profileGid, items, user, now);

        auditLogService.record(null, null, null, "FETCH_PROFILE_CREATE", String.valueOf(profileGid),
                null, null, null, Map.of("profileCode", code, "profileName", name, "itemCount", items.size()),
                "新建取数方案：" + name);
        return getProfileDetail(profileGid);
    }

    /**
     * 更新取数方案名称、启用状态并可选原子替换路由项。
     */
    // @feature fetch @rule AT79
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> updateProfile(Long profileGid, Map<String, Object> req) {
        authAdapter.requireMenu("VERSION_MANAGE");
        Integer exists = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_FETCH_PROFILE WHERE PROFILE_GID = ?", Integer.class, profileGid);
        if (exists == null || exists == 0) {
            throw new BizException("NOT_FOUND", "取数方案不存在: " + profileGid);
        }
        String name = reqString(req, "profileName", "取数方案名称不能为空");
        String desc = req.get("description") != null ? req.get("description").toString() : "";
        validateProfileLengths("OK", name, desc);
        boolean enabled = parseEnabled(req.get("enabled"));
        if (!enabled) {
            Integer bound = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_VERSION_EXT WHERE FETCH_PROFILE_GID = ?", Integer.class, profileGid);
            if (bound != null && bound > 0) {
                throw new BizException("IN_USE", "该取数方案已被 " + bound + " 个监审数据版本绑定，请先解除绑定后再停用");
            }
        }
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_FETCH_PROFILE SET PROFILE_NAME = ?, DESCRIPTION = ?, IS_ENABLED = ?, " +
                "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE PROFILE_GID = ?",
                name, desc, enabled ? 1 : 0, now, user, profileGid);

        if (req.containsKey("items")) {
            List<Map<String, Object>> items = req.get("items") instanceof List<?> list
                    ? (List<Map<String, Object>>) list : List.of();
            replaceProfileItems(profileGid, items, user, now);
        }

        auditLogService.record(null, null, null, "FETCH_PROFILE_UPDATE", String.valueOf(profileGid),
                null, null, null, Map.of("profileName", name, "enabled", enabled),
                "更新取数方案：" + name);
        return getProfileDetail(profileGid);
    }

    /**
     * 删除取数方案；若已被任一监审数据版本绑定则抛出 IN_USE 拦截，防止悬空路由。
     */
    // @feature fetch @rule AT79
    @Transactional
    public Map<String, Object> deleteProfile(Long profileGid) {
        authAdapter.requireMenu("VERSION_MANAGE");
        Integer bound = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_VERSION_EXT WHERE FETCH_PROFILE_GID = ?", Integer.class, profileGid);
        if (bound != null && bound > 0) {
            throw new BizException("IN_USE", "该取数方案已被 " + bound + " 个监审数据版本绑定，请先解除绑定后再删除");
        }
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_FETCH_PROFILE_ITEM WHERE PROFILE_GID = ?", profileGid);
        int deleted = jdbcTemplate.update("DELETE FROM OOS_PC_RPT_FETCH_PROFILE WHERE PROFILE_GID = ?", profileGid);
        if (deleted == 0) {
            throw new BizException("NOT_FOUND", "取数方案不存在: " + profileGid);
        }
        auditLogService.record(null, null, null, "FETCH_PROFILE_DELETE", String.valueOf(profileGid),
                null, null, null, Map.of("deleted", true), "删除取数方案");
        return Map.of("deleted", true, "profileGid", profileGid);
    }

    /**
     * 原子替换方案路由项：只接收规则编码，接口与规则名称由规则联查；规则必须存在于模板生效版本。
     */
    private void replaceProfileItems(Long profileGid, List<Map<String, Object>> items, String user, Timestamp now) {
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_FETCH_PROFILE_ITEM WHERE PROFILE_GID = ?", profileGid);
        Set<String> dedup = new HashSet<>();
        List<Map<String, Object>> normalized = new ArrayList<>();
        for (Map<String, Object> it : items) {
            if (it.get("tmplGid") == null || it.get("blockKey") == null || it.get("planKey") == null) {
                throw new BizException("VALIDATION_ERROR", "取数方案路由项必须包含模板(tmplGid)、数据块(blockKey)和取数规则(planKey)");
            }
            long tmplGid;
            try {
                tmplGid = Long.parseLong(it.get("tmplGid").toString().trim());
            } catch (NumberFormatException e) {
                throw new BizException("VALIDATION_ERROR", "模板 ID 格式非法: " + it.get("tmplGid"));
            }
            String blockKey = it.get("blockKey").toString().trim();
            String planKey = it.get("planKey").toString().trim();
            if (blockKey.isBlank() || planKey.isBlank()) {
                throw new BizException("VALIDATION_ERROR", "数据块标识与取数规则编码不能为空");
            }
            String key = tmplGid + "#" + blockKey;
            if (!dedup.add(key)) {
                throw new BizException("DUPLICATE_ITEM", "同一取数方案内不能为相同模板数据块重复配置路由: " + key);
            }
            if (findRuleInEffectiveVersion(tmplGid, blockKey, planKey) == null) {
                throw new BizException("VALIDATION_ERROR",
                        "取数规则 [" + planKey + "] 不在模板 [" + tmplGid + "] 数据块 [" + blockKey
                                + "] 的生效版本中，请先在模板设计器配置该规则并发布");
            }
            Map<?, ?> extraMap = it.get("extraParams") instanceof Map<?, ?> m ? m : Map.of();
            for (Object ek : extraMap.keySet()) {
                if (Set.of("taskGid", "dataVersionGid", "compId", "compCode").contains(String.valueOf(ek))) {
                    throw new BizException("VALIDATION_ERROR", "附加参数禁止覆盖系统保留上下文参数: " + ek);
                }
            }

            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_FETCH_PROFILE_ITEM (PROFILE_ITEM_GID, PROFILE_GID, TMPL_GID, BLOCK_KEY, " +
                    "PLAN_KEY, EXTRA_PARAMS_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), profileGid, tmplGid, blockKey, planKey,
                    JsonUtils.toJson(extraMap), now, user, now, user);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("tmplGid", tmplGid);
            item.put("blockKey", blockKey);
            item.put("planKey", planKey);
            normalized.add(item);
        }
        ensureRulesExistInBoundVersions(profileGid, normalized);
    }

    /**
     * 方案路由项必须能被已绑定该方案的每个数据版本命中：任一资料采用中的模板版本缺少对应规则即阻断。
     */
    private void ensureRulesExistInBoundVersions(Long profileGid, List<Map<String, Object>> items) {
        for (Map<String, Object> item : items) {
            long tmplGid = ((Number) item.get("tmplGid")).longValue();
            String blockKey = String.valueOf(item.get("blockKey"));
            String planKey = String.valueOf(item.get("planKey"));
            List<Map<String, Object>> missing = findMissingRuleBindings(profileGid, tmplGid, blockKey, planKey);
            if (!missing.isEmpty()) {
                throw new BizException("FETCH_PROFILE_INCOMPATIBLE", describeMissingRuleBindings(planKey, missing));
            }
        }
    }

    /**
     * 绑定/换用方案前，校验该数据版本下全部资料采用中的模板版本都包含方案路由的规则。
     */
    // @feature fetch @rule AT79, AT83
    public void assertProfileCompatibleWithDataVersion(Long profileGid, Long dataVersionGid) {
        if (profileGid == null || dataVersionGid == null) return;
        List<Map<String, Object>> items = jdbcTemplate.queryForList(
                "SELECT TMPL_GID, BLOCK_KEY, PLAN_KEY FROM OOS_PC_RPT_FETCH_PROFILE_ITEM WHERE PROFILE_GID = ?",
                profileGid);
        for (Map<String, Object> item : items) {
            if (item.get("PLAN_KEY") == null || item.get("PLAN_KEY").toString().isBlank()) {
                throw new BizException("FETCH_PROFILE_INCOMPATIBLE",
                        "取数方案中的路由项未绑定取数规则（块 " + item.get("BLOCK_KEY") + "），请先在方案配置中补选规则");
            }
            long tmplGid = ((Number) item.get("TMPL_GID")).longValue();
            String blockKey = String.valueOf(item.get("BLOCK_KEY"));
            String planKey = item.get("PLAN_KEY").toString();
            List<Map<String, Object>> missing = findMissingRuleBindingsInVersion(dataVersionGid, tmplGid, blockKey, planKey);
            if (!missing.isEmpty()) {
                throw new BizException("FETCH_PROFILE_INCOMPATIBLE", describeMissingRuleBindings(planKey, missing));
            }
        }
    }

    /** 已绑定该方案的全部数据版本中，采用版本的模板缺少指定规则的资料清单（方案保存时校验）。 */
    private List<Map<String, Object>> findMissingRuleBindings(Long profileGid, long tmplGid, String blockKey, String planKey) {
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

    /** 指定数据版本下，采用版本的模板缺少指定规则的资料清单（绑定方案前校验）。 */
    private List<Map<String, Object>> findMissingRuleBindingsInVersion(Long dataVersionGid, long tmplGid, String blockKey, String planKey) {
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

    private String describeMissingRuleBindings(String planKey, List<Map<String, Object>> missing) {
        List<String> parts = new ArrayList<>();
        for (Map<String, Object> m : missing) {
            String material = m.get("PRJ_NAME") != null && !m.get("PRJ_NAME").toString().isBlank()
                    ? m.get("PRJ_NAME").toString().trim()
                    : (m.get("COST_MONITOR_ID") != null ? "资料 " + m.get("COST_MONITOR_ID") : "资料");
            parts.add(material + "（模板版本 V" + m.get("VERSION_NO") + "）");
            if (parts.size() >= 3) break;
        }
        return "取数规则 [" + planKey + "] 在下列资料采用中的模板版本里不存在，请先发布含该规则的版本并换版：" +
                String.join("、", parts) + (missing.size() > 3 ? " 等 " + missing.size() + " 项" : "");
    }

    /**
     * 解析指定监审数据版本 + 模板 + 数据块的强制锁定取数路由（AT79）。
     * 若数据版本未绑定取数方案或该模板块未在该方案中配置路由项，则返回 empty（沿用模板默认取数接口）。
     */
    // @feature fetch @rule AT79
    public Optional<LockedRoute> resolveLockedRoute(Long dataVersionGid, Long tmplGid, String blockKey) {
        if (dataVersionGid == null || tmplGid == null || blockKey == null || blockKey.isBlank()) {
            return Optional.empty();
        }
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
        Map<String, Object> r = rows.get(0);
        return Optional.of(new LockedRoute(
                ((Number) r.get("PROFILE_GID")).longValue(),
                String.valueOf(r.get("PROFILE_CODE")),
                String.valueOf(r.get("PROFILE_NAME")),
                ((Number) r.get("TMPL_GID")).longValue(),
                String.valueOf(r.get("BLOCK_KEY")),
                r.get("PLAN_KEY") != null ? r.get("PLAN_KEY").toString() : null,
                JsonUtils.parseMap(r.get("EXTRA_PARAMS_JSON"))
        ));
    }

    /**
     * 批量查询指定数据版本在某个模板下的所有块级锁定路由（供工作台展示锁定标签）。
     */
    // @feature fetch @rule AT79
    public Map<String, Map<String, Object>> listLockedRoutesForTemplate(Long dataVersionGid, Long tmplGid) {
        if (dataVersionGid == null || tmplGid == null) return Map.of();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT p.PROFILE_GID, p.PROFILE_CODE, p.PROFILE_NAME, i.TMPL_GID, i.BLOCK_KEY, i.PLAN_KEY, " +
                "i.EXTRA_PARAMS_JSON " +
                "FROM OOS_PC_RPT_VERSION_EXT ve " +
                "JOIN OOS_PC_RPT_FETCH_PROFILE p ON ve.FETCH_PROFILE_GID = p.PROFILE_GID AND p.IS_ENABLED = 1 " +
                "JOIN OOS_PC_RPT_FETCH_PROFILE_ITEM i ON p.PROFILE_GID = i.PROFILE_GID AND i.TMPL_GID = ? " +
                "WHERE ve.DATA_VERSION_GID = ?",
                tmplGid, dataVersionGid);
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            LockedRoute route = new LockedRoute(
                    ((Number) r.get("PROFILE_GID")).longValue(),
                    String.valueOf(r.get("PROFILE_CODE")),
                    String.valueOf(r.get("PROFILE_NAME")),
                    ((Number) r.get("TMPL_GID")).longValue(),
                    String.valueOf(r.get("BLOCK_KEY")),
                    r.get("PLAN_KEY") != null ? r.get("PLAN_KEY").toString() : null,
                    JsonUtils.parseMap(r.get("EXTRA_PARAMS_JSON"))
            );
            out.put(route.blockKey(), route.toMap());
        }
        return out;
    }

    private void validateProfileLengths(String code, String name, String desc) {
        if (code.length() > 64) throw new BizException("VALIDATION_ERROR", "取数方案编码长度不能超过 64 字符");
        if (name.length() > 200) throw new BizException("VALIDATION_ERROR", "取数方案名称长度不能超过 200 字符");
        if (desc.length() > 1000) throw new BizException("VALIDATION_ERROR", "取数方案说明长度不能超过 1000 字符");
    }

    /**
     * 解析模板的生效版本：优先最新已发布版本，尚无发布版时回退最新版本（与方案配置页口径一致）。
     */
    private Long resolveEffectiveVersionGid(Long tmplGid) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT COALESCE(" +
                "  (SELECT MAX(v1.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v1 " +
                "    WHERE v1.TMPL_GID = ? AND v1.VERSION_STATE = 'PUBLISHED'), " +
                "  (SELECT MAX(v2.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v2 WHERE v2.TMPL_GID = ?)" +
                ") AS VER_GID", tmplGid, tmplGid);
        if (rows.isEmpty() || rows.get(0).get("VER_GID") == null) return null;
        return ((Number) rows.get(0).get("VER_GID")).longValue();
    }

    /**
     * 查询指定模板版本下某个数据块的取数规则（含接口与默认标记），默认规则排在最前。
     */
    private List<Map<String, Object>> loadRulesInVersion(long verGid, String blockKey) {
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

    /**
     * 在模板生效版本中按编码查找取数规则；找不到返回 null（用于配置校验与失效提示）。
     */
    private Map<String, Object> findRuleInEffectiveVersion(Long tmplGid, String blockKey, String planKey) {
        if (tmplGid == null || blockKey == null || blockKey.isBlank() || planKey == null || planKey.isBlank()) {
            return null;
        }
        Long verGid = resolveEffectiveVersionGid(tmplGid);
        if (verGid == null) return null;
        List<Map<String, Object>> rows = loadRulesInVersion(verGid, blockKey);
        for (Map<String, Object> rule : rows) {
            if (planKey.equals(rule.get("planKey"))) return rule;
        }
        return null;
    }

    private boolean parseEnabled(Object raw) {
        if (raw == null) return true;
        if (raw instanceof Boolean b) return b;
        if (raw instanceof Number n) return n.intValue() != 0;
        String s = raw.toString().trim();
        return "true".equalsIgnoreCase(s) || "1".equals(s);
    }

    private String reqString(Map<String, Object> map, String key, String errMsg) {
        Object v = map.get(key);
        if (v == null || v.toString().isBlank()) {
            throw new BizException("VALIDATION_ERROR", errMsg);
        }
        return v.toString().trim();
    }
}
