package com.pipeline.report.adapter.port;

import java.util.Set;

/**
 * 菜单权限防腐端口（ArchUnit ARCH-01：仅依赖 JDK / shared / adapter.port）。
 *
 * <p>业务代码统一经本端口做菜单鉴权与三岗互斥检查，严禁直查 {@code SYS_MOCK_*}。
 * 原 {@code adapter.MenuAuthAdapter} 作为过渡兼容接口并行保留，两者在
 * {@code requireMenu} / {@code checkReviewerExclusion} 上签名一致，
 * 由 {@code adapter.mock.MockMenuAuthAdapter} 同时实现。</p>
 */
public interface MenuAuthPort {

    /** 校验当前登录账号具备指定菜单权限，否则抛 {@code FORBIDDEN}。 */
    void requireMenu(String menuCode);

    /** 审核/复核节点岗位权限与三岗互斥检查。 */
    void checkReviewerExclusion(String actionNode, Set<String> excludedActors);
}
