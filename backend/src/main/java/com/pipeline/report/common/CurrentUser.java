package com.pipeline.report.common;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Set;

/**
 * 当前登录用户身份快照。过渡层保留类，字段语义与
 * {@link com.pipeline.report.shared.identity.CurrentUser} 一致，并提供双向转换，
 * 使 {@link UserContext} 与 {@link com.pipeline.report.shared.identity.UserContext}
 * 共享同一底层 ThreadLocal。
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

    /** 转为共享层值对象。 */
    public com.pipeline.report.shared.identity.CurrentUser toShared() {
        return com.pipeline.report.shared.identity.CurrentUser.builder()
                .userId(userId)
                .username(username)
                .displayName(displayName)
                .compId(compId)
                .roles(roles)
                .menus(menus)
                .build();
    }

    /** 从共享层值对象还原（可空）。 */
    public static CurrentUser fromShared(com.pipeline.report.shared.identity.CurrentUser shared) {
        if (shared == null) return null;
        return CurrentUser.builder()
                .userId(shared.getUserId())
                .username(shared.getUsername())
                .displayName(shared.getDisplayName())
                .compId(shared.getCompId())
                .roles(shared.getRoles())
                .menus(shared.getMenus())
                .build();
    }
}
