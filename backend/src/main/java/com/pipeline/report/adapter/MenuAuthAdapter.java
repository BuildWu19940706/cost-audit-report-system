package com.pipeline.report.adapter;

import com.pipeline.report.common.CurrentUser;

import java.util.List;

/**
 * 菜单权限与岗位互斥适配端口（Port）。
 * 作为嵌入模块组件对接宿主系统时，宿主只需提供一个 MenuAuthAdapter Spring Bean 即可无缝替换内置 Mock 实现。
 */
public interface MenuAuthAdapter {

    CurrentUser loadUserByUsername(String username);

    List<CurrentUser> listAllUsers();

    void requireMenu(String menuCode);

    /**
     * 三岗互斥与节点岗位权限检查：
     * - 审核节点（MGMT_AUDIT / LEGAL_AUDIT）：须具备审核/填报/管理岗位；
     * - 复核节点（MGMT_REVIEW / LEGAL_REVIEW）：须具备复核/管理岗位，且与本轮提报人、审核人互斥。
     */
    void checkReviewerExclusion(String actionNode, String submitterUsername, String auditorUsername);
}
