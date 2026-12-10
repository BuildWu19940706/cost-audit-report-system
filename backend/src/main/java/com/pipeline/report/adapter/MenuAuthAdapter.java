package com.pipeline.report.adapter;

import com.pipeline.report.common.CurrentUser;

import java.util.List;
import java.util.Set;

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
     * - 审核节点（MGMT_AUDIT / LEGAL_AUDIT）：须具备审核/填报/管理岗位；**不**比对提报人（填报与审核可兼任）；
     * - 复核节点（MGMT_REVIEW / LEGAL_REVIEW）：须具备复核/管理岗位，且不能出现在 {@code excludedActors}
     *   （本轮全部提报人与审核人）中。
     *
     * @param excludedActors 本轮 {@code SUBMIT} / {@code PASS} 动作的全部操作人；审核节点忽略该参数
     */
    void checkReviewerExclusion(String actionNode, Set<String> excludedActors);
}
