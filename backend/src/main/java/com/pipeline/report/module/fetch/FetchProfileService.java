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
 * 取数方案路由管理服务（CR-004 / AT79）。
 * 三层解耦：模板块配置多个候选取数接口（共享字段映射）→ 独立取数方案按 (TMPL_GID, BLOCK_KEY) 绑定目标接口 →
 * 监审数据版本绑定取数方案并在运行时强制锁定该版本方案指定的接口。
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
            String resourceCode,
            String resourceName,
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
            m.put("resourceCode", resourceCode);
            m.put("resourceName", resourceName != null ? resourceName : resourceCode);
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
                "i.BLOCK_KEY, i.PLAN_KEY, i.RESOURCE_CODE, " +
                "(SELECT r.RESOURCE_NAME FROM OOS_PC_RPT_RESOURCE r WHERE r.RESOURCE_CODE = i.RESOURCE_CODE ORDER BY r.IS_ENABLED DESC, r.RESOURCE_GID DESC LIMIT 1) AS RESOURCE_NAME, " +
                "i.EXTRA_PARAMS_JSON " +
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
                    it.put("resourceCode", rs.getString("RESOURCE_CODE"));
                    it.put("resourceName", rs.getString("RESOURCE_NAME") != null ? rs.getString("RESOURCE_NAME") : rs.getString("RESOURCE_CODE"));
                    it.put("extraParams", JsonUtils.parseMap(rs.getString("EXTRA_PARAMS_JSON")));
                    return it;
                },
                profileGid
        );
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
        List<Map<String, Object>> allResources = jdbcTemplate.queryForList(
                "SELECT RESOURCE_GID, RESOURCE_CODE, RESOURCE_NAME, RESOURCE_KIND FROM OOS_PC_RPT_RESOURCE ORDER BY RESOURCE_CODE");
        Map<String, String> resNameMap = new LinkedHashMap<>();
        for (Map<String, Object> r : allResources) {
            resNameMap.put(String.valueOf(r.get("RESOURCE_CODE")), String.valueOf(r.get("RESOURCE_NAME")));
        }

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
                List<Map<String, Object>> plans = jdbcTemplate.queryForList(
                        "SELECT p.PLAN_KEY, p.PLAN_NAME, p.RESOURCE_GID, r.RESOURCE_CODE, r.RESOURCE_NAME, p.PLAN_CONFIG_JSON " +
                        "FROM OOS_PC_RPT_FETCH_PLAN p LEFT JOIN OOS_PC_RPT_RESOURCE r ON p.RESOURCE_GID = r.RESOURCE_GID " +
                        "WHERE p.TMPL_VERSION_GID = ? AND p.BLOCK_KEY = ? ORDER BY p.FETCH_PLAN_GID",
                        verGid, blockKey);

                // 未配置取数规则的块不再静默丢弃：仍返回并标记 routable=false，前端置灰并说明原因，
                // 避免新建取数方案时下拉只剩"无数据"却没有任何可操作提示。
                int draftPlanCount = 0;
                Object draftVersionNo = null;
                if (plans.isEmpty() && draftVerGid != null && draftVerGid != verGid) {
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

                Set<String> candidateCodes = new LinkedHashSet<>();
                String defaultResourceCode = null;
                String defaultPlanKey = null;
                for (Map<String, Object> p : plans) {
                    String rc = p.get("RESOURCE_CODE") != null ? p.get("RESOURCE_CODE").toString() : null;
                    if (defaultResourceCode == null && rc != null) {
                        defaultResourceCode = rc;
                        defaultPlanKey = String.valueOf(p.get("PLAN_KEY"));
                    }
                    if (rc != null && !rc.isBlank()) candidateCodes.add(rc);
                    Map<String, Object> cfg = JsonUtils.parseMap(p.get("PLAN_CONFIG_JSON"));
                    if (cfg.get("candidateResources") instanceof List<?> cands) {
                        for (Object co : cands) {
                            if (co instanceof Map<?, ?> cm && cm.get("resourceCode") != null) {
                                String cc = cm.get("resourceCode").toString().trim();
                                if (!cc.isBlank()) candidateCodes.add(cc);
                            } else if (co != null && !co.toString().isBlank()) {
                                candidateCodes.add(co.toString().trim());
                            }
                        }
                    }
                }
                List<Map<String, Object>> candidates = new ArrayList<>();
                for (String cc : candidateCodes) {
                    candidates.add(Map.of(
                            "resourceCode", cc,
                            "resourceName", resNameMap.getOrDefault(cc, cc),
                            "isDefault", cc.equals(defaultResourceCode)
                    ));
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
                entry.put("planCount", plans.size());
                entry.put("routable", !plans.isEmpty());
                entry.put("draftPlanCount", draftPlanCount);
                entry.put("draftVersionNo", draftVersionNo);
                entry.put("defaultPlanKey", defaultPlanKey);
                entry.put("defaultResourceCode", defaultResourceCode);
                entry.put("candidateResources", candidates);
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

    private void replaceProfileItems(Long profileGid, List<Map<String, Object>> items, String user, Timestamp now) {
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_FETCH_PROFILE_ITEM WHERE PROFILE_GID = ?", profileGid);
        Set<String> dedup = new HashSet<>();
        for (Map<String, Object> it : items) {
            if (it.get("tmplGid") == null || it.get("blockKey") == null || it.get("resourceCode") == null) {
                throw new BizException("VALIDATION_ERROR", "取数方案路由项必须包含模板(tmplGid)、数据块(blockKey)和取数接口(resourceCode)");
            }
            long tmplGid;
            try {
                tmplGid = Long.parseLong(it.get("tmplGid").toString().trim());
            } catch (NumberFormatException e) {
                throw new BizException("VALIDATION_ERROR", "模板 ID 格式非法: " + it.get("tmplGid"));
            }
            String blockKey = it.get("blockKey").toString().trim();
            String resourceCode = it.get("resourceCode").toString().trim();
            if (blockKey.isBlank() || resourceCode.isBlank()) {
                throw new BizException("VALIDATION_ERROR", "数据块标识与取数接口编码不能为空");
            }
            String key = tmplGid + "#" + blockKey;
            if (!dedup.add(key)) {
                throw new BizException("DUPLICATE_ITEM", "同一取数方案内不能为相同模板数据块重复配置路由: " + key);
            }
            Integer resExists = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = ?", Integer.class, resourceCode);
            if (resExists == null || resExists == 0) {
                throw new BizException("NOT_FOUND", "取数接口资源未注册: " + resourceCode);
            }
            Set<String> allowedBlockResources = loadAllowedResourcesForTemplateBlock(tmplGid, blockKey);
            if (!allowedBlockResources.contains(resourceCode)) {
                throw new BizException("VALIDATION_ERROR",
                        "接口 [" + resourceCode + "] 不在模板数据块 [" + blockKey
                                + "] 取数规则配置的默认/候选接口范围内，请先在模板设计器中配置后再选择");
            }
            String planKey = it.get("planKey") != null && !it.get("planKey").toString().isBlank()
                    ? it.get("planKey").toString().trim() : null;
            Map<?, ?> extraMap = it.get("extraParams") instanceof Map<?, ?> m ? m : Map.of();
            for (Object ek : extraMap.keySet()) {
                if (Set.of("taskGid", "dataVersionGid", "compId", "compCode").contains(String.valueOf(ek))) {
                    throw new BizException("VALIDATION_ERROR", "附加参数禁止覆盖系统保留上下文参数: " + ek);
                }
            }
            Object extra = extraMap;

            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_FETCH_PROFILE_ITEM (PROFILE_ITEM_GID, PROFILE_GID, TMPL_GID, BLOCK_KEY, " +
                    "PLAN_KEY, RESOURCE_CODE, EXTRA_PARAMS_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), profileGid, tmplGid, blockKey, planKey, resourceCode,
                    JsonUtils.toJson(extra), now, user, now, user);
        }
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
                "i.RESOURCE_CODE, " +
                "(SELECT r.RESOURCE_NAME FROM OOS_PC_RPT_RESOURCE r WHERE r.RESOURCE_CODE = i.RESOURCE_CODE ORDER BY r.IS_ENABLED DESC, r.RESOURCE_GID DESC LIMIT 1) AS RESOURCE_NAME, " +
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
                String.valueOf(r.get("RESOURCE_CODE")),
                r.get("RESOURCE_NAME") != null ? r.get("RESOURCE_NAME").toString() : String.valueOf(r.get("RESOURCE_CODE")),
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
                "i.RESOURCE_CODE, " +
                "(SELECT r.RESOURCE_NAME FROM OOS_PC_RPT_RESOURCE r WHERE r.RESOURCE_CODE = i.RESOURCE_CODE ORDER BY r.IS_ENABLED DESC, r.RESOURCE_GID DESC LIMIT 1) AS RESOURCE_NAME, " +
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
                    String.valueOf(r.get("RESOURCE_CODE")),
                    r.get("RESOURCE_NAME") != null ? r.get("RESOURCE_NAME").toString() : String.valueOf(r.get("RESOURCE_CODE")),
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
     * 解析指定模板数据块允许被取数方案路由选用的接口集合（优先读取最新已发布版本，尚无发布版时回退最新草稿版本）。
     */
    private Set<String> loadAllowedResourcesForTemplateBlock(Long tmplGid, String blockKey) {
        List<Map<String, Object>> verRows = jdbcTemplate.queryForList(
                "SELECT " +
                "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = ? AND v.VERSION_STATE = 'PUBLISHED') AS PUB_VER_GID, " +
                "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = ?) AS LATEST_VER_GID",
                tmplGid, tmplGid);
        if (verRows.isEmpty()) return Set.of();
        Object verObj = verRows.get(0).get("PUB_VER_GID") != null ? verRows.get(0).get("PUB_VER_GID") : verRows.get(0).get("LATEST_VER_GID");
        if (verObj == null) return Set.of();
        long verGid = ((Number) verObj).longValue();

        List<Map<String, Object>> plans = jdbcTemplate.queryForList(
                "SELECT r.RESOURCE_CODE, p.PLAN_CONFIG_JSON " +
                "FROM OOS_PC_RPT_FETCH_PLAN p LEFT JOIN OOS_PC_RPT_RESOURCE r ON p.RESOURCE_GID = r.RESOURCE_GID " +
                "WHERE p.TMPL_VERSION_GID = ? AND p.BLOCK_KEY = ?",
                verGid, blockKey);
        Set<String> allowed = new LinkedHashSet<>();
        for (Map<String, Object> pl : plans) {
            if (pl.get("RESOURCE_CODE") != null && !pl.get("RESOURCE_CODE").toString().isBlank()) {
                allowed.add(pl.get("RESOURCE_CODE").toString().trim());
            }
            Map<String, Object> cfg = JsonUtils.parseMap(pl.get("PLAN_CONFIG_JSON"));
            if (cfg.get("candidateResources") instanceof List<?> cands) {
                for (Object co : cands) {
                    if (co instanceof Map<?, ?> cm && cm.get("resourceCode") != null) {
                        String cc = cm.get("resourceCode").toString().trim();
                        if (!cc.isBlank()) allowed.add(cc);
                    } else if (co != null && !co.toString().isBlank()) {
                        allowed.add(co.toString().trim());
                    }
                }
            }
        }
        return allowed;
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
