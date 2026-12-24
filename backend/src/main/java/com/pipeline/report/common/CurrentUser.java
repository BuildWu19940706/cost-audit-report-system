package com.pipeline.report.common;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Set;

/**
 * 当前登录用户身份快照。过渡层保留类，字段语义与
 * {@link com.pipeline.report.shared.identity.CurrentUser} 一致。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CurrentUser {
    private Long userId;
    private String username;
    private String displayName;
    private String compId;
    private Set<String> roles;
    private Set<String> menus;

    public boolean hasMenu(String menuCode) {
        return menus != null && menus.contains(menuCode);
    }

    public boolean hasRole(String roleCode) {
        return roles != null && roles.contains(roleCode);
    }
}
