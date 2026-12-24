package com.pipeline.report.module.aggregate.application;

import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.common.BizException;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.module.aggregate.application.AggregateResults.*;
import com.pipeline.report.module.aggregate.infra.AggregateReadProjection;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.template.facade.TemplateFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class AggregateCandidateUseCase {
    private final WriteGuardService guard;
    private final TemplateFacade templates;
    private final OrgAdapter organizations;
    private final OrgPort orgPort;
    private final AggregateReadProjection projection;
    private final ApprovalFacade approvals;

    // @feature aggregate @rule AT12
    public Candidates listAggregationCandidates(Long id, String blockKey) {
        var target = guard.requireReadable(id);
        dimensionBlock(target, blockKey);
        var descendants = descendants(target);
        var contexts = projection.loadSourceContexts(target, descendants.keySet());
        var qualifications = approvals.evaluateQualifications(contexts.values());
        List<Candidate> candidates = new ArrayList<>();
        List<String> direct = new ArrayList<>();
        for (var org : descendants.values()) {
            String cid = org.getCompId();
            boolean child = target.sourceCompId().equals(org.getParentCompId());
            if (child) direct.add(cid);
            var source = contexts.get(cid);
            var qualification = source == null ? null : qualifications.get(source.relUnitGid());
            boolean qualified = qualification != null && qualification.qualified();
            candidates.add(new Candidate(cid, org.getCompName(), org.getParentCompId(), org.getOrgLevel(), child,
                    source == null ? null : source.relUnitGid(), qualified,
                    source == null ? "NOT_CONFIGURED" : source.processNode(),
                    qualification == null ? "未纳入本资料编报范围" : qualified ? "具备取数资格" : qualification.reason()));
        }
        return new Candidates(LocalDate.now().toString(), direct, candidates);
    }

    // @feature aggregate @rule AT63
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Map<String, String> selectDescendants(InstanceSnapshot target, List<String> selected) {
        var subtree = descendants(target);
        var ids = selected == null || selected.isEmpty()
                ? subtree.keySet().stream().filter(cid -> target.sourceCompId().equals(subtree.get(cid).getParentCompId())).toList()
                : selected.stream().filter(cid -> !target.sourceCompId().equals(cid)).distinct().toList();
        if (ids.isEmpty()) throw new BizException("VALIDATION_ERROR", "未选择任何下级来源单位");
        var conflicts = orgPort.detectAncestorDescendantConflicts(ids);
        if (!conflicts.isEmpty()) {
            throw new BizException("HIERARCHY_CONFLICT", "同次汇总禁止同时选择存在上下级关系的单位：" + String.join("；", conflicts));
        }
        Map<String, String> names = new LinkedHashMap<>();
        for (String cid : ids) {
            if (!subtree.containsKey(cid)) {
                organizations.getOrg(cid);
                throw new BizException("FORBIDDEN", "所选单位不是当前汇总单位的下级: " + cid);
            }
            names.put(cid, subtree.get(cid).getCompName());
        }
        return names;
    }

    // OrgPort 尚无全子树枚举，候选必须包含未纳入任务范围的下级。
    private Map<String, OrgAdapter.OrgNode> descendants(InstanceSnapshot target) {
        Map<String, OrgAdapter.OrgNode> result = new LinkedHashMap<>();
        for (var org : organizations.listSelfAndDescendants(target.sourceCompId())) {
            if (!org.getCompId().equals(target.sourceCompId())) result.put(org.getCompId(), org);
        }
        return result;
    }

    // @feature aggregate @rule AT74
    Map<String, Object> dimensionBlock(InstanceSnapshot target, String key) {
        if (target.queryOnly()) throw new BizException("FORBIDDEN", "查询类资料不支持跨单位汇总");
        var block = templates.getVersionDefinition(target.tmplVersionGid()).blocks().stream()
                .filter(b -> Objects.equals(key, b.get("blockKey"))).findFirst()
                .orElseThrow(() -> new BizException("NOT_FOUND", "数据块不存在: " + key));
        if ("DETAIL".equals(block.get("tableType"))) {
            throw new BizException("FORBIDDEN", "明细数据块禁止跨单位物理归集落库，请使用多单位穿透查看或规则跨单位聚合");
        }
        if (!"DIMENSION".equals(block.get("tableType"))) {
            throw new BizException("FORBIDDEN", "查询类数据块不支持跨单位汇总");
        }
        return block;
    }
}
