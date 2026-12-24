package com.pipeline.report.adapter.mock;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.CurrentUser;
import com.pipeline.report.common.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 演示/本地菜单权限适配器：仅 {@code local} / {@code demo} Profile 加载（ARCH-06）。
 * 同时实现防腐端口 {@link MenuAuthPort} 与过渡兼容接口 {@link MenuAuthAdapter}。
 */
@Component
@Profile({"local", "demo"})
@RequiredArgsConstructor
public class MockMenuAuthAdapter implements MenuAuthPort, MenuAuthAdapter {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public CurrentUser loadUserByUsername(String username) {
        List<CurrentUser> users = jdbcTemplate.query(
                "SELECT USER_ID, USERNAME, DISPLAY_NAME, COMP_ID, ROLE_CODES, MENU_CODES " +
                "FROM SYS_MOCK_USER WHERE USERNAME = ? AND IS_ENABLED = 1",
                (rs, rowNum) -> CurrentUser.builder()
                        .userId(rs.getLong("USER_ID"))
                        .username(rs.getString("USERNAME"))
                        .displayName(rs.getString("DISPLAY_NAME"))
                        .compId(rs.getString("COMP_ID"))
                        .roles(splitSet(rs.getString("ROLE_CODES")))
                        .menus(splitSet(rs.getString("MENU_CODES")))
                        .build(),
                username
        );
        if (users.isEmpty()) {
            throw new BizException("FORBIDDEN", "用户不存在或已禁用: " + username);
        }
        return users.get(0);
    }

    @Override
    public List<CurrentUser> listAllUsers() {
        return jdbcTemplate.query(
                "SELECT USER_ID, USERNAME, DISPLAY_NAME, COMP_ID, ROLE_CODES, MENU_CODES " +
                "FROM SYS_MOCK_USER WHERE IS_ENABLED = 1 ORDER BY USER_ID",
                (rs, rowNum) -> CurrentUser.builder()
                        .userId(rs.getLong("USER_ID"))
                        .username(rs.getString("USERNAME"))
                        .displayName(rs.getString("DISPLAY_NAME"))
                        .compId(rs.getString("COMP_ID"))
                        .roles(splitSet(rs.getString("ROLE_CODES")))
                        .menus(splitSet(rs.getString("MENU_CODES")))
                        .build()
        );
    }

    @Override
    public void requireMenu(String menuCode) {
        CurrentUser user = UserContext.require();
        if (!user.hasMenu(menuCode)) {
            throw new BizException("FORBIDDEN", "当前账号缺少操作菜单权限: " + menuCode);
        }
    }

    /**
     * 三岗互斥检查：
     * 1. 审核节点（MGMT_AUDIT / LEGAL_AUDIT）须具备 AUDITOR / ADMIN 岗位，禁止纯填报员或复核员越岗代审；
     *    需求口径：填报与审核可兼任，审核节点不比对提报人。
     * 2. 复核节点（MGMT_REVIEW / LEGAL_REVIEW）须具备 REVIEWER / ADMIN 岗位，且不能是本轮任何提报人或审核人。
     */
    @Override
    public void checkReviewerExclusion(String actionNode, Set<String> excludedActors) {
        CurrentUser current = UserContext.require();
        if ("MGMT_AUDIT".equals(actionNode) || "LEGAL_AUDIT".equals(actionNode)) {
            if (!current.hasRole("AUDITOR") && !current.hasRole("ADMIN")) {
                throw new BizException("FORBIDDEN", "当前岗位无初审/审核权限（需具备 AUDITOR 岗位），禁止越岗代审");
            }
        } else if ("MGMT_REVIEW".equals(actionNode) || "LEGAL_REVIEW".equals(actionNode)) {
            if (!current.hasRole("REVIEWER") && !current.hasRole("ADMIN")) {
                throw new BizException("FORBIDDEN", "当前岗位无复核权限");
            }
            if (excludedActors != null && excludedActors.contains(current.getUsername())) {
                throw new BizException("FORBIDDEN", "复核岗位与填报/审核人员互斥，不能复核本轮本人提报或审核的资料");
            }
        }
    }

    private Set<String> splitSet(String csv) {
        if (csv == null || csv.isBlank()) return Set.of();
        Set<String> set = new LinkedHashSet<>();
        for (String s : csv.split(",")) {
            if (!s.isBlank()) set.add(s.trim());
        }
        return set;
    }
}
