package com.pipeline.report.module.fetch.facade;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 取数方案路由对外门面（供 {@code module.task}、{@code module.query} 及本模块消费，遵循 ARCH-04）。
 */
// @feature fetch @rule AT79
public interface FetchProfileFacade {

    /**
     * 数据版本级强制锁定的取数规则路由快照。
     */
    record LockedRoute(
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
     * 解析指定监审数据版本 + 模板 + 数据块的强制锁定取数路由（AT79）。
     */
    Optional<LockedRoute> resolveLockedRoute(Long dataVersionGid, Long tmplGid, String blockKey);

    /**
     * 批量查询指定数据版本在某个模板下的全部块级锁定路由（供工作台展示锁定标签）。
     */
    Map<String, Map<String, Object>> listLockedRoutesForTemplate(Long dataVersionGid, Long tmplGid);

    /**
     * 绑定/换用取数方案前，校验该数据版本下全部资料采用中的模板版本都包含方案路由的规则（AT79 / AT83）。
     */
    void assertProfileCompatibleWithDataVersion(Long profileGid, Long dataVersionGid);

    String requireEnabledName(Long profileGid, boolean copying);

    java.util.List<String> rebindBlockers(Long template, Long task, Long version);
}
