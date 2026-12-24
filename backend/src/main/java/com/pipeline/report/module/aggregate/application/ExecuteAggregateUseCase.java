package com.pipeline.report.module.aggregate.application;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.api.ValidationIssue;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.kernel.execution.ExecutionLedgerService;
import com.pipeline.report.kernel.execution.ExecutionLedgerService.ExecutionSource;
import com.pipeline.report.kernel.execution.ExecutionLedgerService.NewExecution;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.module.aggregate.application.AggregatePreviewUseCase.Plan;
import com.pipeline.report.module.aggregate.application.AggregateResults.*;
import com.pipeline.report.module.aggregate.domain.DimensionAggregator;
import com.pipeline.report.module.aggregate.infra.AggregateReadProjection;
import com.pipeline.report.module.calc.facade.CalcFacade;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;
import com.pipeline.report.module.fill.facade.InstanceLockPolicy;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

import static com.pipeline.report.module.aggregate.application.AggregateResults.asMap;

@Service
@RequiredArgsConstructor
public class ExecuteAggregateUseCase {
    private final AggregatePreviewUseCase previews;
    private final AggregateReadProjection projection;
    private final FillInstanceFacade instances;
    private final FillDataFacade data;
    private final WriteGuardService guard;
    private final CalcFacade calc;
    private final ExecutionLedgerService ledger;
    private final AuditLogService audit;
    private final SnowflakeIdGenerator ids;

    // @feature aggregate @rule AT12
    public Execution executeAggregate(Long id, String block, String period, List<String> selected,
                                      boolean allowIncomplete, String requestId) {
        Plan plan = previews.prepare(id, block, period, selected);
        var targets = new TreeSet<Long>();
        targets.add(id);
        plan.sources().values().forEach(source -> targets.add(source.relUnitGid()));
        // 由填报域统一预查依赖上级并开启短事务。来源可处于审批只读态，仅目标升级为可写复核。
        return instances.withLockedInstances(targets, InstanceLockPolicy.readable("AGGREGATE_EXEC"), locked -> {
            var target = instances.lockWritable("AGGREGATE_EXEC", ChangeOrigin.UNIT_AGGREGATE,
                    Map.of(id, plan.target().dataRev()), Map.of(id, plan.target().bindingRev())).get(id);
            if (target.tmplVersionGid() != plan.target().tmplVersionGid()) {
                throw new BizException("BINDING_CHANGED", "汇总模板已变化，请重新预检", null, true);
            }
            var preview = previews.recheckLocked(plan);
            requireAvailable(preview, allowIncomplete);
            return apply(plan, preview, allowIncomplete, requestId);
        });
    }

    // @feature aggregate @rule AT62
    private void requireAvailable(Preview preview, boolean allowIncomplete) {
        if (preview.allUnavailable()) {
            throw new BizException("SOURCE_NOT_QUALIFIED", "本次无可汇总数据，原数据已完整保留（首次不生成空草稿）",
                    preview.missingSources().stream().map(m -> ValidationIssue.builder()
                            .severity("BLOCKING").code("SOURCE_NOT_QUALIFIED").compId(m.compId())
                            .message(m.compName() + "：" + m.reason()).build()).toList());
        }
        if (!preview.complete() && !allowIncomplete) {
            throw new BizException("SOURCE_INCOMPLETE", "存在未合格来源单位，如需先存不完整草稿请显式确认允许不完整汇总");
        }
    }

    // @feature aggregate @rule AT46
    private Execution apply(Plan plan, Preview preview, boolean allowIncomplete, String requestId) {
        long task = plan.target().taskGid();
        long id = plan.target().relUnitGid();
        String key = plan.blockKey();
        String period = plan.period();
        String hash = JsonCodec.sha256(Map.of("targetRelUnitGid", id, "blockKey", key,
                "periodKey", period, "allowIncomplete", allowIncomplete));
        if (requestId == null || requestId.isBlank()) {
            requestId = "AGG-" + ids.nextId();
        } else {
            var previous = projection.previous(task, requestId);
            if (previous.isPresent()) {
                var old = previous.get();
                if (old.hash() != null && !old.hash().isBlank() && !hash.equals(old.hash())) {
                    throw new BizException("IDEMPOTENT_CONFLICT", "幂等请求ID [" + requestId + "] 已使用且汇总参数不一致，拒绝重放");
                }
                return new Execution(old.execGid(), Boolean.TRUE.equals(old.result().get("complete")),
                        ((Number) old.result().get("writtenRows")).intValue(), null, null, null, true);
            }
        }

        var sources = preview.eligibleSources().stream().filter(s -> !"NO_BUSINESS".equals(s.businessState()))
                .flatMap(s -> rows(s.relUnitGid(), plan).stream());
        var patches = DimensionAggregator.aggregate(plan.block(), sources, rows(id, plan));
        if (!patches.isEmpty()) {
            data.saveGeneratedBlockData(id, key, Map.of("periodKey", period, "rows", patches,
                    "expectedDataRev", preview.expectedDataRev()), ChangeOrigin.UNIT_AGGREGATE);
        }
        long exec = ledger.createExecution(NewExecution.builder().taskGid(task).relUnitGid(id).blockKey(key)
                .periodKey(period).kind("AGGREGATE").requestId(requestId).requestHash(hash).state("COMMITTED")
                .expectedContext(asMap(preview)).runConfig(Map.of())
                .result(Map.of("writtenRows", patches.size(), "complete", preview.complete())).build());
        for (var s : preview.eligibleSources()) {
            ledger.addSource(exec, new ExecutionSource(s.compId(), s.relUnitGid(), key, "INCLUDED", asMap(s), null));
        }
        for (var s : preview.missingSources()) {
            ledger.addSource(exec, new ExecutionSource(s.compId(), s.relUnitGid(), key, "MISSING", asMap(s), s.reason()));
        }
        instances.recordAggregationBlockState(id, key, period, plan.defaultPeriod(), exec,
                preview.missingSources().stream().map(AggregateResults::asMap).toList());
        calc.executeCalculateInLockedTx(id, key, period, "RECALCULATE", false, guard.loadFreshSnapshot(id).dataRev());
        int included = preview.eligibleSources().size();
        audit.record(task, id, exec, "UNIT_AGGREGATE", String.valueOf(exec), key, null, null,
                Map.of("complete", preview.complete(), "included", included, "missing", preview.missingSources().size()),
                preview.complete() ? "跨单位完整汇总" : "跨单位不完整汇总(草稿)", period);
        return new Execution(exec, preview.complete(), patches.size(), included, preview.missingSources(),
                guard.loadFreshSnapshot(id).dataRev(), null);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> rows(long id, Plan plan) {
        return (List<Map<String, Object>>) data.loadBlockRows(id, plan.block(), plan.period(), 1, 50000).get("rows");
    }
}
