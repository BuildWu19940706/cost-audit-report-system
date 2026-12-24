package com.pipeline.report.module.aggregate.application;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.module.aggregate.application.AggregateResults.*;
import com.pipeline.report.module.aggregate.infra.AggregateReadProjection;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.approval.facade.QualificationSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
@RequiredArgsConstructor
public class AggregatePreviewUseCase {
    private final WriteGuardService guard;
    private final PeriodResolver periods;
    private final AggregateCandidateUseCase candidates;
    private final AggregateReadProjection projection;
    private final ApprovalFacade approvals;

    record Plan(InstanceSnapshot target, String blockKey, Map<String, Object> block, String period,
                String defaultPeriod, Map<String, String> names, Map<String, QualificationSnapshot> sources) {}

    public Preview previewAggregate(Long id, String key, String period, List<String> selected) {
        var plan = prepare(id, key, period, selected);
        return evaluate(plan, plan.sources());
    }

    // @feature aggregate @rule AT63
    Plan prepare(Long id, String key, String period, List<String> selected) {
        var target = guard.requireWritable(id, "AGGREGATE_EXEC", ChangeOrigin.UNIT_AGGREGATE, null, null);
        var rules = periods.resolve(id);
        String normalized = periods.normalize(rules, period, false);
        var block = candidates.dimensionBlock(target, key);
        if (!(block.get("unitAggregation") instanceof Map<?, ?> config)
                || !Boolean.TRUE.equals(config.get("enabled")) || Boolean.TRUE.equals(config.get("forbidden"))
                || (block.get("reportInfo") instanceof Map<?, ?> info && Boolean.TRUE.equals(info.get("presetTable")))) {
            throw new BizException("FORBIDDEN", "当前维度表已开启预置列/预置表模式或未启用跨单位汇总，禁止执行跨单位维度汇总");
        }
        var names = candidates.selectDescendants(target, selected);
        return new Plan(target, key, block, normalized, periods.defaultPeriod(rules), names, sources(target, names.keySet()));
    }

    private Map<String, QualificationSnapshot> sources(InstanceSnapshot target, Collection<String> ids) {
        var members = projection.taskMembers(target.taskGid(), ids);
        for (String cid : ids) {
            if (!members.contains(cid)) throw new BizException("CONTEXT_MISMATCH", "所选单位不在当前监审任务范围内: " + cid);
        }
        return projection.loadSourceContexts(target, ids);
    }

    // @feature aggregate @rule AT12
    Preview recheckLocked(Plan plan) {
        var latest = sources(plan.target(), plan.names().keySet());
        for (String cid : plan.names().keySet()) {
            var before = plan.sources().get(cid);
            var now = latest.get(cid);
            if (before == null && now == null) continue;
            if (before == null || now == null || before.relUnitGid() != now.relUnitGid()
                    || before.dataRev() != now.dataRev() || before.bindingRev() != now.bindingRev()
                    || before.tmplVersionGid() != now.tmplVersionGid()) {
                throw new BizException("REV_CONFLICT", "汇总来源已变化，请重新预检: " + cid, null, true);
            }
        }
        return evaluate(plan, latest);
    }

    private Preview evaluate(Plan plan, Map<String, QualificationSnapshot> sources) {
        var qualifications = approvals.evaluateQualifications(sources.values());
        List<Eligible> eligible = new ArrayList<>();
        List<Missing> missing = new ArrayList<>();
        plan.names().forEach((cid, name) -> {
            var source = sources.get(cid);
            if (source == null) {
                missing.add(new Missing(cid, name, null, null, "该单位未纳入本资料编报范围或尚未初始化"));
                return;
            }
            var qualification = qualifications.get(source.relUnitGid());
            if (qualification.qualified()) {
                eligible.add(new Eligible(cid, name, source.relUnitGid(), source.dataRev(),
                        source.businessState(), qualification.qualifiedNode()));
            } else {
                missing.add(new Missing(cid, name, source.relUnitGid(), source.processNode(), qualification.reason()));
            }
        });
        String message = eligible.isEmpty()
                ? "本次无可汇总数据：所有选中单位均尚未取得有效取数资格。原金额、人工调整与备注将原样保留，不会生成空草稿。"
                : missing.isEmpty() ? "全部 " + eligible.size() + " 家来源单位已合格，可执行完整汇总。"
                : "共 " + eligible.size() + " 家合格、" + missing.size() + " 家暂不可用，可先保存不完整草稿（补齐并重新汇总后方可提报）。";
        return new Preview(plan.target().relUnitGid(), plan.blockKey(), plan.period(), plan.target().dataRev(),
                plan.target().bindingRev(), eligible.isEmpty(), missing.isEmpty(), eligible, missing, message);
    }
}
