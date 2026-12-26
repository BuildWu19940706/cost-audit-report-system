package com.pipeline.report.adapter.port;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 机构查询防腐端口（ArchUnit ARCH-01：仅依赖 JDK / shared / adapter.port）。
 *
 * <p>业务代码统一经本端口获取机构名称、编码、层级与排序，严禁直查 {@code SYS_MOCK_*}。
 * </p>
 */
public interface OrgPort {
    List<OrgNode> listAllActiveOrgs();

    OrgNode getOrg(String compId);

    List<OrgNode> listSelfAndDescendants(String compId);

    List<OrgNode> listDirectChildren(String parentCompId);


    /**
     * 按机构 ID 集合批量查询机构（含排序号），返回 {@code compId -> OrgNode}。
     * 用于业务范围 {@code SOURCE_COMP_ID} 关联机构名称/编码/层级/排序。
     */
    Map<String, OrgNode> findByCompIds(Collection<String> compIds);

    /** 判断 {@code targetCompId} 是否等于 {@code operatorCompId} 或为其下级单位。 */
    boolean isSelfOrDescendant(String operatorCompId, String targetCompId);

    /** 检查同次选中的单位集合中是否存在上下级包含关系，返回冲突对描述列表。 */
    List<String> detectAncestorDescendantConflicts(List<String> compIds);
}
