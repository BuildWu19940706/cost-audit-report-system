package com.pipeline.report.module.fetch.application;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.module.fetch.facade.FetchProfileFacade;
import com.pipeline.report.module.fetch.infra.FetchProfileRepository;
import com.pipeline.report.shared.identity.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * 取数方案路由管理用例（CR-009 / AT79 / AT83），同时作为 {@link FetchProfileFacade} 的唯一实现。
 */
// @feature fetch @rule AT79
@Service
@RequiredArgsConstructor
public class FetchProfileUseCase implements FetchProfileFacade {

    private final FetchProfileRepository repository;
    private final MenuAuthPort authPort;
    private final AuditLogService auditLogService;

    // @feature fetch @rule AT79
    public List<Map<String, Object>> listProfiles() {
        authPort.requireMenu("VERSION_MANAGE");
        return repository.listProfiles();
    }

    // @feature fetch @rule AT79
    public Map<String, Object> getProfileDetail(Long profileGid) {
        authPort.requireMenu("VERSION_MANAGE");
        Map<String, Object> r = repository.findProfileHeader(profileGid)
                .orElseThrow(() -> new BizException("NOT_FOUND", "取数方案不存在: " + profileGid));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("profileGid", ((Number) r.get("PROFILE_GID")).longValue());
        out.put("profileCode", r.get("PROFILE_CODE"));
        out.put("profileName", r.get("PROFILE_NAME"));
        out.put("description", r.get("DESCRIPTION"));
        out.put("enabled", ((Number) r.get("IS_ENABLED")).intValue() == 1);
        out.put("founder", r.get("FOUNDER"));

        List<Map<String, Object>> items = repository.findProfileItemsWithTemplate(profileGid);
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

    // @feature fetch @rule AT79
    public List<Map<String, Object>> listTemplateBlockCandidates() {
        authPort.requireMenu("VERSION_MANAGE");
        List<Map<String, Object>> templates = repository.listTemplatesWithVersions();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> t : templates) {
            Object verObj = t.get("PUB_VER_GID") != null ? t.get("PUB_VER_GID") : t.get("LATEST_VER_GID");
            if (verObj == null) continue;
            long verGid = ((Number) verObj).longValue();
            long tmplGid = ((Number) t.get("TMPL_GID")).longValue();
            Long draftVerGid = t.get("DRAFT_VER_GID") != null ? ((Number) t.get("DRAFT_VER_GID")).longValue() : null;

            Optional<Map<String, Object>> verOpt = repository.findTemplateVersionMeta(verGid);
            if (verOpt.isEmpty()) continue;
            String versionState = String.valueOf(verOpt.get().get("VERSION_STATE"));
            Object versionNo = verOpt.get().get("VERSION_NO");

            List<Map<String, Object>> blocks = repository.listTemplateBlocks(verGid);
            for (Map<String, Object> b : blocks) {
                String blockKey = String.valueOf(b.get("BLOCK_KEY"));
                List<Map<String, Object>> rules = repository.loadRulesInVersion(verGid, blockKey);

                int draftPlanCount = 0;
                Object draftVersionNo = null;
                if (rules.isEmpty() && draftVerGid != null && draftVerGid != verGid) {
                    draftPlanCount = repository.countFetchPlansInVersion(draftVerGid, blockKey);
                    if (draftPlanCount > 0) {
                        draftVersionNo = repository.findTemplateVersionMeta(draftVerGid)
                                .map(m -> m.get("VERSION_NO"))
                                .orElse(null);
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

    // @feature fetch @rule AT79
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> createProfile(Map<String, Object> req) {
        authPort.requireMenu("VERSION_MANAGE");
        String code = reqString(req, "profileCode", "取数方案编码不能为空");
        String name = reqString(req, "profileName", "取数方案名称不能为空");
        String desc = req.get("description") != null ? req.get("description").toString() : "";
        validateProfileLengths(code, name, desc);
        boolean enabled = parseEnabled(req.get("enabled"));

        if (repository.existsByCode(code)) {
            throw new BizException("DUPLICATE_CODE", "取数方案编码已存在: " + code);
        }

        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        long profileGid = repository.insertProfile(code, name, desc, enabled, user, now);

        List<Map<String, Object>> items = req.get("items") instanceof List<?> list
                ? (List<Map<String, Object>>) list : List.of();
        replaceProfileItems(profileGid, items, user, now);

        auditLogService.record(null, null, null, "FETCH_PROFILE_CREATE", String.valueOf(profileGid),
                null, null, null, Map.of("profileCode", code, "profileName", name, "itemCount", items.size()),
                "新建取数方案：" + name);
        return getProfileDetail(profileGid);
    }

    // @feature fetch @rule AT79
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> updateProfile(Long profileGid, Map<String, Object> req) {
        authPort.requireMenu("VERSION_MANAGE");
        if (!repository.existsById(profileGid)) {
            throw new BizException("NOT_FOUND", "取数方案不存在: " + profileGid);
        }
        String name = reqString(req, "profileName", "取数方案名称不能为空");
        String desc = req.get("description") != null ? req.get("description").toString() : "";
        validateProfileLengths("OK", name, desc);
        boolean enabled = parseEnabled(req.get("enabled"));
        if (!enabled) {
            int bound = repository.countBoundVersions(profileGid);
            if (bound > 0) {
                throw new BizException("IN_USE", "该取数方案已被 " + bound + " 个监审数据版本绑定，请先解除绑定后再停用");
            }
        }
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());

        repository.updateProfile(profileGid, name, desc, enabled, user, now);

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

    // @feature fetch @rule AT79
    @Transactional
    public Map<String, Object> deleteProfile(Long profileGid) {
        authPort.requireMenu("VERSION_MANAGE");
        int bound = repository.countBoundVersions(profileGid);
        if (bound > 0) {
            throw new BizException("IN_USE", "该取数方案已被 " + bound + " 个监审数据版本绑定，请先解除绑定后再删除");
        }
        repository.deleteProfileItems(profileGid);
        int deleted = repository.deleteProfile(profileGid);
        if (deleted == 0) {
            throw new BizException("NOT_FOUND", "取数方案不存在: " + profileGid);
        }
        auditLogService.record(null, null, null, "FETCH_PROFILE_DELETE", String.valueOf(profileGid),
                null, null, null, Map.of("deleted", true), "删除取数方案");
        return Map.of("deleted", true, "profileGid", profileGid);
    }

    // @feature fetch @rule AT79, AT83
    @Override
    public void assertProfileCompatibleWithDataVersion(Long profileGid, Long dataVersionGid) {
        if (profileGid == null || dataVersionGid == null) return;
        List<Map<String, Object>> items = repository.findProfileItemKeys(profileGid);
        for (Map<String, Object> item : items) {
            if (item.get("PLAN_KEY") == null || item.get("PLAN_KEY").toString().isBlank()) {
                throw new BizException("FETCH_PROFILE_INCOMPATIBLE",
                        "取数方案中的路由项未绑定取数规则（块 " + item.get("BLOCK_KEY") + "），请先在方案配置中补选规则");
            }
            long tmplGid = ((Number) item.get("TMPL_GID")).longValue();
            String blockKey = String.valueOf(item.get("BLOCK_KEY"));
            String planKey = item.get("PLAN_KEY").toString();
            List<Map<String, Object>> missing = repository.findMissingRuleBindingsInVersion(dataVersionGid, tmplGid, blockKey, planKey);
            if (!missing.isEmpty()) {
                throw new BizException("FETCH_PROFILE_INCOMPATIBLE", describeMissingRuleBindings(planKey, missing));
            }
        }
    }

    // @feature fetch @rule AT79
    @Override
    public Optional<LockedRoute> resolveLockedRoute(Long dataVersionGid, Long tmplGid, String blockKey) {
        if (dataVersionGid == null || tmplGid == null || blockKey == null || blockKey.isBlank()) {
            return Optional.empty();
        }
        return repository.findLockedRoute(dataVersionGid, tmplGid, blockKey);
    }

    // @feature fetch @rule AT79
    @Override
    public Map<String, Map<String, Object>> listLockedRoutesForTemplate(Long dataVersionGid, Long tmplGid) {
        if (dataVersionGid == null || tmplGid == null) return Map.of();
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (LockedRoute route : repository.findLockedRoutesForTemplate(dataVersionGid, tmplGid)) {
            out.put(route.blockKey(), route.toMap());
        }
        return out;
    }

    private void replaceProfileItems(long profileGid, List<Map<String, Object>> items, String user, Timestamp now) {
        repository.deleteProfileItems(profileGid);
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

            repository.insertProfileItem(profileGid, tmplGid, blockKey, planKey, extraMap, user, now);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("tmplGid", tmplGid);
            item.put("blockKey", blockKey);
            item.put("planKey", planKey);
            normalized.add(item);
        }
        ensureRulesExistInBoundVersions(profileGid, normalized);
    }

    private void ensureRulesExistInBoundVersions(long profileGid, List<Map<String, Object>> items) {
        for (Map<String, Object> item : items) {
            long tmplGid = ((Number) item.get("tmplGid")).longValue();
            String blockKey = String.valueOf(item.get("blockKey"));
            String planKey = String.valueOf(item.get("planKey"));
            List<Map<String, Object>> missing = repository.findMissingRuleBindings(profileGid, tmplGid, blockKey, planKey);
            if (!missing.isEmpty()) {
                throw new BizException("FETCH_PROFILE_INCOMPATIBLE", describeMissingRuleBindings(planKey, missing));
            }
        }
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

    private Map<String, Object> findRuleInEffectiveVersion(Long tmplGid, String blockKey, String planKey) {
        if (tmplGid == null || blockKey == null || blockKey.isBlank() || planKey == null || planKey.isBlank()) {
            return null;
        }
        Long verGid = repository.resolveEffectiveVersionGid(tmplGid);
        if (verGid == null) return null;
        for (Map<String, Object> rule : repository.loadRulesInVersion(verGid, blockKey)) {
            if (planKey.equals(rule.get("planKey"))) return rule;
        }
        return null;
    }

    private void validateProfileLengths(String code, String name, String desc) {
        if (code.length() > 64) throw new BizException("VALIDATION_ERROR", "取数方案编码长度不能超过 64 字符");
        if (name.length() > 200) throw new BizException("VALIDATION_ERROR", "取数方案名称长度不能超过 200 字符");
        if (desc.length() > 1000) throw new BizException("VALIDATION_ERROR", "取数方案说明长度不能超过 1000 字符");
    }

    private boolean parseEnabled(Object raw) {
        if (raw == null) return true;
        if (raw instanceof Boolean b) return b;
        if (raw instanceof Number n) return n.intValue() != 0;
        String s = raw.toString().trim();
        return "true".equalsIgnoreCase(s) || "1".equals(s);
    }

    private String reqString(Map<String, Object> map, String key, String errMsg) {
        Object v = map != null ? map.get(key) : null;
        if (v == null || v.toString().isBlank()) {
            throw new BizException("VALIDATION_ERROR", errMsg);
        }
        return v.toString().trim();
    }

    @Override
    public String requireEnabledName(Long profileGid, boolean copying) {
        var profile = repository.findProfileHeader(profileGid);
        if (profile.isEmpty() || ((Number) profile.get().get("IS_ENABLED")).intValue() != 1) {
            if (copying) throw new BizException("NOT_FOUND", "指定的取数方案不存在或已停用: " + profileGid);
            if (profile.isEmpty()) throw new BizException("NOT_FOUND", "取数方案不存在: " + profileGid);
            throw new BizException("VALIDATION_ERROR", "取数方案已停用，无法绑定至数据版本");
        }
        return String.valueOf(profile.get().get("PROFILE_NAME"));
    }

    @Override
    public List<String> rebindBlockers(Long template, Long task, Long version) {
        return repository.rebindBlockers(template, task, version);
    }
}
