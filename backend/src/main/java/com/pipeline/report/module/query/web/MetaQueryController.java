package com.pipeline.report.module.query.web;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.common.ApiResponse;
import com.pipeline.report.common.CurrentUser;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.template.facade.TemplateFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * 系统元数据与身份组织只读查询控制器（承接原 SystemMetaController 全部端点，改调 TemplateFacade 消除 Controller 直查 SQL，清零 ARCH-05）。
 */
// @feature query-material @rule G01
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class MetaQueryController {

    private final MenuAuthAdapter authAdapter;
    private final OrgAdapter orgAdapter;
    private final TemplateFacade templateFacade;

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
        return ApiResponse.ok(templateFacade.listEnabledResources(kind));
    }

    /**
     * 标准枚举字典目录（统一经 TemplateFacade 读取 OOS_PC_RPT_RESOURCE 中已启用的 ENUM_DICT，兼容别名编码）。
     */
    @GetMapping("/meta/enums")
    public ApiResponse<List<Map<String, Object>>> listEnums() {
        return ApiResponse.ok(templateFacade.listEnabledEnumDicts());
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
