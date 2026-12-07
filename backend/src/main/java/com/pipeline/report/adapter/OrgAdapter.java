package com.pipeline.report.adapter;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

public interface OrgAdapter {

    List<OrgNode> listAllActiveOrgs();

    OrgNode getOrg(String compId);

    /**
     * 获取当前单位及其全部下级单位（用于查询和上级代填下级单位数据）。
     */
    List<OrgNode> listSelfAndDescendants(String compId);

    /**
     * 判断 targetCompId 是否等于 operatorCompId 或为其下级单位。
     */
    boolean isSelfOrDescendant(String operatorCompId, String targetCompId);

    /**
     * 获取汇总当天的直属下级单位列表。
     */
    List<OrgNode> listDirectChildren(String parentCompId);

    /**
     * 检查同次汇总选中的单位集合中是否存在上下级包含关系（AT63）。
     * 返回冲突对描述列表；为空表示无上下级混选。
     */
    List<String> detectAncestorDescendantConflicts(List<String> compIds);

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    class OrgNode {
        private String compId;
        private String compCode;
        private String compName;
        private String parentCompId;
        private Integer orgLevel;
        private String orgPath;
        private String financeOrgCode;
        private List<OrgNode> children;
    }
}
