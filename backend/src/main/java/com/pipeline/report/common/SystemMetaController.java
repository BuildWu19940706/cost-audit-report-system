package com.pipeline.report.common;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.adapter.OrgAdapter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class SystemMetaController {

    private final MenuAuthAdapter authAdapter;
    private final OrgAdapter orgAdapter;
    private final JdbcTemplate jdbcTemplate;

    @Value("${report.security.expose-available-users:false}")
    private boolean exposeAvailableUsers;

    @GetMapping("/auth/me")
    public ApiResponse<Map<String, Object>> me() {
        CurrentUser u = UserContext.require();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("user", u);
        data.put("org", orgAdapter.getOrg(u.getCompId()));
        data.put("manageableOrgs", orgAdapter.listSelfAndDescendants(u.getCompId()));
        // 仅在本地演示模式开启时返回可切换账号列表，避免生产环境泄露账号与权限字典
        data.put("availableUsers", exposeAvailableUsers ? authAdapter.listAllUsers() : List.of());
        return ApiResponse.ok(data);
    }

    @GetMapping("/orgs/tree")
    public ApiResponse<List<OrgAdapter.OrgNode>> orgTree() {
        List<OrgAdapter.OrgNode> flat = orgAdapter.listAllActiveOrgs();
        Map<String, OrgAdapter.OrgNode> map = new LinkedHashMap<>();
        for (OrgAdapter.OrgNode n : flat) {
            n.setChildren(new ArrayList<>());
            map.put(n.getCompId(), n);
        }
        List<OrgAdapter.OrgNode> roots = new ArrayList<>();
        for (OrgAdapter.OrgNode n : flat) {
            if (n.getParentCompId() != null && map.containsKey(n.getParentCompId())) {
                map.get(n.getParentCompId()).getChildren().add(n);
            } else {
                roots.add(n);
            }
        }
        return ApiResponse.ok(roots);
    }

    @GetMapping("/orgs/manageable")
    public ApiResponse<List<OrgAdapter.OrgNode>> manageableOrgs() {
        CurrentUser u = UserContext.require();
        return ApiResponse.ok(orgAdapter.listSelfAndDescendants(u.getCompId()));
    }

    @GetMapping("/resources")
    public ApiResponse<List<Map<String, Object>>> listResources(@RequestParam(required = false) String kind) {
        String sql = "SELECT RESOURCE_GID, RESOURCE_CODE, RESOURCE_VERSION, RESOURCE_KIND, RESOURCE_NAME, " +
                     "IMPLEMENTATION_REF, CONTRACT_JSON, CONTENT_HASH, IS_ENABLED FROM OOS_PC_RPT_RESOURCE WHERE IS_ENABLED = 1";
        List<Object> args = new ArrayList<>();
        if (kind != null && !kind.isBlank()) {
            sql += " AND RESOURCE_KIND = ?";
            args.add(kind);
        }
        sql += " ORDER BY RESOURCE_KIND, RESOURCE_CODE";
        List<Map<String, Object>> list = jdbcTemplate.query(sql, (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("resourceGid", rs.getLong("RESOURCE_GID"));
            m.put("resourceCode", rs.getString("RESOURCE_CODE"));
            m.put("resourceVersion", rs.getString("RESOURCE_VERSION"));
            m.put("resourceKind", rs.getString("RESOURCE_KIND"));
            m.put("resourceName", rs.getString("RESOURCE_NAME"));
            m.put("implementationRef", rs.getString("IMPLEMENTATION_REF"));
            m.put("contract", JsonUtils.parseMap(rs.getString("CONTRACT_JSON")));
            m.put("contentHash", rs.getString("CONTENT_HASH"));
            return m;
        }, args.toArray());
        return ApiResponse.ok(list);
    }

    /**
     * 标准枚举字典目录（统一读取 OOS_PC_RPT_RESOURCE 中已启用的 ENUM_DICT，兼容别名编码）。
     */
    @GetMapping("/meta/enums")
    @SuppressWarnings("unchecked")
    public ApiResponse<List<Map<String, Object>>> listEnums() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT RESOURCE_CODE, RESOURCE_NAME, CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE " +
                "WHERE RESOURCE_KIND = 'ENUM_DICT' AND IS_ENABLED = 1 ORDER BY RESOURCE_GID");
        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> seenCodes = new HashSet<>();
        for (Map<String, Object> r : rows) {
            String code = String.valueOf(r.get("RESOURCE_CODE"));
            String name = String.valueOf(r.get("RESOURCE_NAME"));
            Map<String, Object> contract = JsonUtils.parseMap(r.get("CONTRACT_JSON"));
            List<Map<String, Object>> rawItems = (List<Map<String, Object>>) contract.getOrDefault("items", List.of());
            List<Map<String, Object>> options = new ArrayList<>();
            for (Map<String, Object> it : rawItems) {
                Object val = it.get("key") != null ? it.get("key") : it.get("value");
                Object lbl = it.get("label") != null ? it.get("label") : val;
                if (val != null) {
                    options.add(Map.of("value", String.valueOf(val), "label", String.valueOf(lbl)));
                }
            }
            if (seenCodes.add(code)) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("code", code);
                entry.put("name", name);
                entry.put("options", options);
                result.add(entry);
            }
            // 兼容前端历史简写编码别名（如 ASSET_TYPE -> DICT_ASSET_TYPE）
            if (contract.get("aliases") instanceof List<?> aliases) {
                for (Object al : aliases) {
                    String aliasCode = String.valueOf(al);
                    if (seenCodes.add(aliasCode)) {
                        Map<String, Object> aliasEntry = new LinkedHashMap<>();
                        aliasEntry.put("code", aliasCode);
                        aliasEntry.put("name", name);
                        aliasEntry.put("aliasOf", code);
                        aliasEntry.put("options", options);
                        result.add(aliasEntry);
                    }
                }
            }
        }
        return ApiResponse.ok(result);
    }

    /**
     * 明细表内置系统字段清单（用于模板设计器「存储配置」页签只读展示）。
     */
    @GetMapping("/meta/system-fields")
    public ApiResponse<List<Map<String, Object>>> listSystemFields() {
        List<Map<String, Object>> list = List.of(
                Map.of("code", "REL_UNIT_GID", "name", "资料实例主键", "type", "BIGINT", "desc", "系统维护，绑定任务+版本+资料+单位"),
                Map.of("code", "TASK_GID", "name", "监审任务ID", "type", "BIGINT", "desc", "系统上下文注入，不可由业务覆盖"),
                Map.of("code", "DATA_VERSION_GID", "name", "数据版本ID", "type", "BIGINT", "desc", "系统上下文注入，区分测算/上报版本"),
                Map.of("code", "BLOCK_KEY", "name", "数据块标识", "type", "VARCHAR(64)", "desc", "同资料多数据块隔离键"),
                Map.of("code", "RECORD_KEY", "name", "稳定记录主键", "type", "VARCHAR(128)", "desc", "行级稳定标识，用于同步更新与回导"),
                Map.of("code", "PERIOD_KEY", "name", "期间标识", "type", "VARCHAR(32)", "desc", "TASK_PERIOD 或年度期间键"),
                Map.of("code", "ROW_REV", "name", "行乐观锁修订号", "type", "INT", "desc", "行级并发冲突校验"),
                Map.of("code", "LAST_UP_TIME", "name", "最后修改时间", "type", "TIMESTAMPTZ", "desc", "系统审计时间戳")
        );
        return ApiResponse.ok(list);
    }
}
