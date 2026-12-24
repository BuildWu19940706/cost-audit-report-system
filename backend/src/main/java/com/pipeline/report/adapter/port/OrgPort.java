package com.pipeline.report.adapter.port;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 机构查询防腐端口（ArchUnit ARCH-01：仅依赖 JDK / shared / adapter.port）。
 *
 * <p>业务代码统一经本端口获取机构名称、编码、层级与排序，严禁直查 {@code SYS_MOCK_*}。
 * 原 {@code adapter.OrgAdapter} 作为过渡兼容接口并行保留（返回其嵌套 {@code OrgNode}），
 * 两者在 {@code isSelfOrDescendant} / {@code detectAncestorDescendantConflicts} 上签名一致，
 * 由 {@code adapter.mock.MockOrgAdapter} 同时实现。</p>
 */
public interface OrgPort {

    /**
     * 按机构编码集合批量查询机构（含排序号），返回 {@code compId -> OrgNode}。
     * 用于业务范围 {@code SOURCE_COMP_ID} 关联机构名称/编码/层级/排序。
     */
    Map<String, OrgNode> findByCompIds(Collection<String> compIds);

    /** 判断 {@code targetCompId} 是否等于 {@code operatorCompId} 或为其下级单位。 */
    boolean isSelfOrDescendant(String operatorCompId, String targetCompId);

    /** 检查同次选中的单位集合中是否存在上下级包含关系，返回冲突对描述列表。 */
    List<String> detectAncestorDescendantConflicts(List<String> compIds);
}
