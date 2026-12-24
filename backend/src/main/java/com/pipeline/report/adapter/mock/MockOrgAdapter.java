package com.pipeline.report.adapter.mock;

import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.common.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 演示/本地机构适配器：仅 {@code local} / {@code demo} Profile 加载（ARCH-06）。
 * 同时实现防腐端口 {@link OrgPort} 与过渡兼容接口 {@link OrgAdapter}。
 */
@Component
@Profile({"local", "demo"})
@RequiredArgsConstructor
public class MockOrgAdapter implements OrgPort, OrgAdapter {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public List<OrgAdapter.OrgNode> listAllActiveOrgs() {
        return jdbcTemplate.query(
                "SELECT COMP_ID, COMP_CODE, COMP_NAME, PARENT_COMP_ID, ORG_LEVEL, ORG_PATH, FINANCE_ORG_CODE " +
                "FROM SYS_MOCK_ORG WHERE IS_ENABLED = 1 ORDER BY SORT_NO, COMP_ID",
                (rs, rowNum) -> OrgAdapter.OrgNode.builder()
                        .compId(rs.getString("COMP_ID"))
                        .compCode(rs.getString("COMP_CODE"))
                        .compName(rs.getString("COMP_NAME"))
                        .parentCompId(rs.getString("PARENT_COMP_ID"))
                        .orgLevel(rs.getInt("ORG_LEVEL"))
                        .orgPath(rs.getString("ORG_PATH"))
                        .financeOrgCode(rs.getString("FINANCE_ORG_CODE"))
                        .build()
        );
    }

    @Override
    public OrgAdapter.OrgNode getOrg(String compId) {
        List<OrgAdapter.OrgNode> list = jdbcTemplate.query(
                "SELECT COMP_ID, COMP_CODE, COMP_NAME, PARENT_COMP_ID, ORG_LEVEL, ORG_PATH, FINANCE_ORG_CODE " +
                "FROM SYS_MOCK_ORG WHERE COMP_ID = ? AND IS_ENABLED = 1",
                (rs, rowNum) -> OrgAdapter.OrgNode.builder()
                        .compId(rs.getString("COMP_ID"))
                        .compCode(rs.getString("COMP_CODE"))
                        .compName(rs.getString("COMP_NAME"))
                        .parentCompId(rs.getString("PARENT_COMP_ID"))
                        .orgLevel(rs.getInt("ORG_LEVEL"))
                        .orgPath(rs.getString("ORG_PATH"))
                        .financeOrgCode(rs.getString("FINANCE_ORG_CODE"))
                        .build(),
                compId
        );
        if (list.isEmpty()) {
            throw new BizException("NOT_FOUND", "组织单位不存在或已停用: " + compId);
        }
        return list.get(0);
    }

    @Override
    public List<OrgAdapter.OrgNode> listSelfAndDescendants(String compId) {
        OrgAdapter.OrgNode self = getOrg(compId);
        String prefix = self.getOrgPath() + "/";
        return listAllActiveOrgs().stream()
                .filter(o -> o.getCompId().equals(compId) || o.getOrgPath().startsWith(prefix))
                .toList();
    }

    @Override
    public boolean isSelfOrDescendant(String operatorCompId, String targetCompId) {
        if (operatorCompId == null || targetCompId == null) return false;
        if (operatorCompId.equals(targetCompId)) return true;
        OrgAdapter.OrgNode op = getOrg(operatorCompId);
        OrgAdapter.OrgNode target = getOrg(targetCompId);
        return target.getOrgPath().startsWith(op.getOrgPath() + "/");
    }

    @Override
    public List<OrgAdapter.OrgNode> listDirectChildren(String parentCompId) {
        return listAllActiveOrgs().stream()
                .filter(o -> parentCompId.equals(o.getParentCompId()))
                .toList();
    }

    @Override
    public List<String> detectAncestorDescendantConflicts(List<String> compIds) {
        if (compIds == null || compIds.size() < 2) return List.of();
        Map<String, OrgAdapter.OrgNode> active = new HashMap<>();
        for (OrgAdapter.OrgNode org : listAllActiveOrgs()) active.put(org.getCompId(), org);
        List<OrgAdapter.OrgNode> nodes = new ArrayList<>();
        for (String id : new LinkedHashSet<>(compIds)) {
            OrgAdapter.OrgNode org = active.get(id);
            if (org == null) throw new BizException("NOT_FOUND", "组织单位不存在或已停用: " + id);
            nodes.add(org);
        }
        List<String> conflicts = new ArrayList<>();
        for (int i = 0; i < nodes.size(); i++) {
            for (int j = i + 1; j < nodes.size(); j++) {
                OrgAdapter.OrgNode a = nodes.get(i);
                OrgAdapter.OrgNode b = nodes.get(j);
                if (b.getOrgPath().startsWith(a.getOrgPath() + "/")) {
                    conflicts.add(a.getCompName() + "(" + a.getCompId() + ") 与其下级 " + b.getCompName() + "(" + b.getCompId() + ") 不能同次混选");
                } else if (a.getOrgPath().startsWith(b.getOrgPath() + "/")) {
                    conflicts.add(b.getCompName() + "(" + b.getCompId() + ") 与其下级 " + a.getCompName() + "(" + a.getCompId() + ") 不能同次混选");
                }
            }
        }
        return conflicts;
    }

    @Override
    public Map<String, com.pipeline.report.adapter.port.OrgNode> findByCompIds(Collection<String> compIds) {
        if (compIds == null || compIds.isEmpty()) return Map.of();
        List<String> ids = new ArrayList<>(new LinkedHashSet<>(compIds));
        String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        List<com.pipeline.report.adapter.port.OrgNode> rows = jdbcTemplate.query(
                "SELECT COMP_ID, COMP_CODE, COMP_NAME, PARENT_COMP_ID, ORG_LEVEL, ORG_PATH, FINANCE_ORG_CODE, SORT_NO " +
                "FROM SYS_MOCK_ORG WHERE COMP_ID IN (" + placeholders + ") ORDER BY SORT_NO, COMP_ID",
                (rs, rowNum) -> com.pipeline.report.adapter.port.OrgNode.builder()
                        .compId(rs.getString("COMP_ID"))
                        .compCode(rs.getString("COMP_CODE"))
                        .compName(rs.getString("COMP_NAME"))
                        .parentCompId(rs.getString("PARENT_COMP_ID"))
                        .orgLevel(rs.getInt("ORG_LEVEL"))
                        .orgPath(rs.getString("ORG_PATH"))
                        .financeOrgCode(rs.getString("FINANCE_ORG_CODE"))
                        .sortNo(rs.getInt("SORT_NO"))
                        .build(),
                ids.toArray()
        );
        Map<String, com.pipeline.report.adapter.port.OrgNode> result = new java.util.LinkedHashMap<>();
        for (com.pipeline.report.adapter.port.OrgNode node : rows) {
            result.put(node.getCompId(), node);
        }
        return result;
    }
}
