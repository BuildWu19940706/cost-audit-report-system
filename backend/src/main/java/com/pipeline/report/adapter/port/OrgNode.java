package com.pipeline.report.adapter.port;

import java.util.List;

/**
 * 机构节点值对象（防腐端口层，ARCH-01：仅依赖 JDK，不含 Lombok/Spring）。
 * 供 {@link OrgPort} 在内存中关联机构名称、编码、层级与排序号。
 */
public class OrgNode {

    private String compId;
    private String compCode;
    private String compName;
    private String parentCompId;
    private Integer orgLevel;
    private String orgPath;
    private String financeOrgCode;
    /** 展示排序号（源自 SYS_MOCK_ORG.SORT_NO 或真实机构源的对应排序）。 */
    private Integer sortNo;
    private List<OrgNode> children;

    public OrgNode() {
    }

    public String getCompId() {
        return compId;
    }

    public void setCompId(String compId) {
        this.compId = compId;
    }

    public String getCompCode() {
        return compCode;
    }

    public void setCompCode(String compCode) {
        this.compCode = compCode;
    }

    public String getCompName() {
        return compName;
    }

    public void setCompName(String compName) {
        this.compName = compName;
    }

    public String getParentCompId() {
        return parentCompId;
    }

    public void setParentCompId(String parentCompId) {
        this.parentCompId = parentCompId;
    }

    public Integer getOrgLevel() {
        return orgLevel;
    }

    public void setOrgLevel(Integer orgLevel) {
        this.orgLevel = orgLevel;
    }

    public String getOrgPath() {
        return orgPath;
    }

    public void setOrgPath(String orgPath) {
        this.orgPath = orgPath;
    }

    public String getFinanceOrgCode() {
        return financeOrgCode;
    }

    public void setFinanceOrgCode(String financeOrgCode) {
        this.financeOrgCode = financeOrgCode;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }

    public List<OrgNode> getChildren() {
        return children;
    }

    public void setChildren(List<OrgNode> children) {
        this.children = children;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private final OrgNode node = new OrgNode();

        public Builder compId(String v) {
            node.compId = v;
            return this;
        }

        public Builder compCode(String v) {
            node.compCode = v;
            return this;
        }

        public Builder compName(String v) {
            node.compName = v;
            return this;
        }

        public Builder parentCompId(String v) {
            node.parentCompId = v;
            return this;
        }

        public Builder orgLevel(Integer v) {
            node.orgLevel = v;
            return this;
        }

        public Builder orgPath(String v) {
            node.orgPath = v;
            return this;
        }

        public Builder financeOrgCode(String v) {
            node.financeOrgCode = v;
            return this;
        }

        public Builder sortNo(Integer v) {
            node.sortNo = v;
            return this;
        }

        public Builder children(List<OrgNode> v) {
            node.children = v;
            return this;
        }

        public OrgNode build() {
            return node;
        }
    }
}
