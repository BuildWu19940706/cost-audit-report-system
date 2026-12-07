package com.pipeline.report.adapter;

import com.pipeline.report.common.BizException;
import com.pipeline.report.common.CurrentUser;
import com.pipeline.report.common.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
@RequiredArgsConstructor
public class MockMenuAuthAdapter implements MenuAuthAdapter {

    private final JdbcTemplate jdbcTemplate;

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

    public void requireMenu(String menuCode) {
        CurrentUser user = UserContext.require();
        if (!user.hasMenu(menuCode)) {
            throw new BizException("FORBIDDEN", "当前账号缺少操作菜单权限: " + menuCode);
        }
    }

    /**
     * 三岗互斥检查：
     * 1. 审核节点（MGMT_AUDIT / LEGAL_AUDIT）须具备 AUDITOR / ADMIN 岗位，禁止纯填报员或复核员越岗代审；
     * 2. 复核节点（MGMT_REVIEW / LEGAL_REVIEW）须具备 REVIEWER / ADMIN 岗位，且不能与本轮提报人/审核人相同。
     */
    @Override
    public void checkReviewerExclusion(String actionNode, String submitterUsername, String auditorUsername) {
        CurrentUser current = UserContext.require();
        if ("MGMT_AUDIT".equals(actionNode) || "LEGAL_AUDIT".equals(actionNode)) {
            if (!current.hasRole("AUDITOR") && !current.hasRole("ADMIN")) {
                throw new BizException("FORBIDDEN", "当前岗位无初审/审核权限（需具备 AUDITOR 岗位），禁止越岗代审");
            }
        } else if ("MGMT_REVIEW".equals(actionNode) || "LEGAL_REVIEW".equals(actionNode)) {
            if (!current.hasRole("REVIEWER") && !current.hasRole("ADMIN")) {
                throw new BizException("FORBIDDEN", "当前岗位无复核权限");
            }
            if (current.getUsername().equals(submitterUsername) || current.getUsername().equals(auditorUsername)) {
                throw new BizException("FORBIDDEN", "复核岗位与填报/审核人员互斥，不能复核本人提报或审核的资料");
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
