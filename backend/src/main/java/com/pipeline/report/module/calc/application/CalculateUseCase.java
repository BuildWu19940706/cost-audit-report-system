package com.pipeline.report.module.calc.application;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.kernel.guard.*;
import com.pipeline.report.kernel.period.*;
import com.pipeline.report.module.calc.infra.CalcSnapshotLoader.*;
import com.pipeline.report.module.calc.infra.CalcSnapshotLoader;
import com.pipeline.report.module.fill.facade.*;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.shared.value.DecimalUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

import static com.pipeline.report.module.calc.domain.CalculationOrder.*;

@Service
@RequiredArgsConstructor
public class CalculateUseCase {
    private final EvaluationBoundary evaluation;
    private final WriteGuardService writeGuard;
    private final TemplateFacade templateService;
    private final PeriodResolver periodResolver;
    private final CalcSnapshotLoader loader;
    private final FillDataFacade fillService;
    private final FillInstanceFacade instances;
    private static final int MIN_ROUND_SCALE = -6;
    private static final int MAX_ROUND_SCALE = 18;

    // @feature calc-validate @rule AT04
    public Map<String, Object> executeCalculate(Long id, String block, String period, String phase, boolean force, Integer rev) {
        return calculate(id, block, period, phase, force, rev);
    }

    /** 汇总重算须看见调用方已写入的未提交数据，并与其共同回滚。 */
    public Map<String, Object> executeCalculateInLockedTx(Long id, String block, String period, String phase, boolean force, Integer rev) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("联动重算须加入调用方事务");
        }
        return calculate(id, block, period, phase, force, rev);
    }

    private Map<String, Object> calculate(Long relUnitGid, String blockKey, String periodKey,
                                                String phaseFilter, boolean forceOverwriteManual, Integer expectedDataRev) {
        InstanceSnapshot ctx = writeGuard.requireWritable(relUnitGid, "REPORT_FILL", ChangeOrigin.FORMULA_CALC, expectedDataRev, null);
        var blocks = templateService.getVersionDefinition(ctx.tmplVersionGid()).blocks();
        MaterialPeriod periodContext = periodResolver.resolve(relUnitGid);
        String effPeriod = periodResolver.normalize(periodContext, periodKey, false);

        var periods = periodResolver.allowedPeriods(periodContext);
        var targetBlocks = evaluation.evaluate(() -> targets(blocks, periods, effPeriod, blockKey, phaseFilter));
        Snapshot cache = loader.open(ctx, effPeriod);
        Map<String, Map<String, Object>> allBlocksMap = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            allBlocksMap.put(String.valueOf(b.get("blockKey")), b);
        }

        cache.prepare(targetBlocks, allBlocksMap, "CALC", phaseFilter, forceOverwriteManual);
        var plan = evaluation.evaluate(() -> plan(targetBlocks, cache, effPeriod, phaseFilter, forceOverwriteManual));
        var policy = InstanceLockPolicy.writable(relUnitGid, ChangeOrigin.FORMULA_CALC, ctx.dataRev(), ctx.bindingRev());
        int revision = instances.withLockedInstances(List.of(relUnitGid), policy, locked -> {
            if (locked.snapshot(relUnitGid).tmplVersionGid() != ctx.tmplVersionGid()) {
                throw new BizException("BINDING_CHANGED", "计算期间模板已换版");
            }
            plan.patches().forEach((key, request) ->
                    fillService.saveGeneratedBlockData(relUnitGid, key, request, ChangeOrigin.FORMULA_CALC));
            if (!plan.metadata().isEmpty()) instances.mergeBlockStatesWithoutRevBump(relUnitGid, plan.metadata());
            return writeGuard.loadFreshSnapshot(relUnitGid).dataRev();
        });
        Map<String, Object> ret = new LinkedHashMap<>();
        ret.put("relUnitGid", relUnitGid);
        ret.put("evaluatedRules", plan.evaluatedRules());
        ret.put("updatedCells", plan.updatedCells());
        ret.put("changed", !plan.patches().isEmpty());
        ret.put("dataRev", revision);
        ret.put("unverifiedChildCount", cache.unverifiedChildrenList().size());
        ret.put("unverifiedChildren", cache.unverifiedChildrenList());
        return ret;
    }

    private record Plan(Map<String, Map<String, Object>> patches, List<FillInstanceFacade.BlockMetadata> metadata,
                        int evaluatedRules, int updatedCells) {}

    // @feature calc-validate @rule AT04
    @SuppressWarnings("unchecked")
    private Plan plan(List<Map<String, Object>> targetBlocks, Snapshot cache, String effPeriod,
                      String phaseFilter, boolean forceOverwriteManual) {
        int evaluatedRules = 0;
        Map<String, Map<String, Object>> patches = new TreeMap<>();
        List<FillInstanceFacade.BlockMetadata> metadata = new ArrayList<>();
        int updatedCells = 0;

        for (Map<String, Object> block : targetBlocks) {
            String bk = String.valueOf(block.get("blockKey"));
            String tableType = String.valueOf(block.get("tableType"));
            if ("QUERY".equals(tableType)) continue;
            List<Map<String, Object>> rules = (List<Map<String, Object>>) block.getOrDefault("rules", List.of());
            List<Map<String, Object>> rawCalcRules = rules.stream()
                    .filter(r -> "CALC".equals(r.get("rulePurpose")))
                    .filter(r -> phaseFilter == null || phaseFilter.equals(r.get("aggPhase")))
                    .toList();
            if (rawCalcRules.isEmpty()) continue;

            Map<String, Object> fieldCodeByKey = new HashMap<>();
            for (Map<String, Object> f : (List<Map<String, Object>>) block.get("fields")) {
                String fk = String.valueOf(f.get("fieldKey"));
                String fc = String.valueOf(f.get("fieldCode"));
                fieldCodeByKey.put(fk, fc);
            }
            // 按块内公式依赖进行 DAG 拓扑排序，检测循环依赖立即阻断回滚
            List<Map<String, Object>> calcRules = topoOrderRulesInBlock(rawCalcRules, fieldCodeByKey);

            var rows = cache.loadedRows(block);
            Map<String, Map<String, Object>> rowByItemKey = new LinkedHashMap<>();
            for (Map<String, Object> r : rows) {
                if (r.get("itemKey") != null) {
                    rowByItemKey.put(String.valueOf(r.get("itemKey")), r);
                }
            }

            // 合并同一行的多规则计算结果，避免同一行重复保存与多次审计
            Map<String, Map<String, Object>> mergedPatchByRow = new LinkedHashMap<>();
            for (Map<String, Object> rule : calcRules) {
                evaluatedRules++;
                Map<String, Object> target = (Map<String, Object>) rule.get("target");
                if (target == null) continue;
                String targetFieldKey = String.valueOf(target.get("fieldKey"));
                String targetFieldCode = String.valueOf(fieldCodeByKey.getOrDefault(targetFieldKey, target.getOrDefault("fieldCode", targetFieldKey)));
                String targetItemKey = target.get("itemKey") != null ? target.get("itemKey").toString() : "*";
                Map<String, Object> expr = (Map<String, Object>) rule.get("expression");
                Map<String, Object> config = (Map<String, Object>) rule.getOrDefault("config", Map.of());
                Map<String, Object> nullStrategy = config.get("nullStrategy") instanceof Map<?, ?> m
                        ? (Map<String, Object>) m : Map.of();

                List<Map<String, Object>> applyRows;
                if ("DIMENSION".equals(tableType) && !"*".equals(targetItemKey)) {
                    Map<String, Object> one = rowByItemKey.get(targetItemKey);
                    if (one == null) {
                        throw new BizException("VALIDATION_ERROR", "计算规则 [" + rule.get("ruleName") + "] 目标项目不存在: " + targetItemKey);
                    }
                    applyRows = List.of(one);
                } else {
                    applyRows = rows;
                }

                for (Map<String, Object> curRow : applyRows) {
                    Map<String, Object> states = (Map<String, Object>) curRow.getOrDefault("valueStates", Map.of());
                    if (!forceOverwriteManual && "MANUAL_OVERRIDE".equals(states.get(targetFieldCode))) {
                        continue;
                    }
                    BigDecimal val = cache.inputs(rule).evaluate(expr, curRow, nullStrategy, null);
                    Integer roundScale = config.get("scale") != null ? Integer.parseInt(config.get("scale").toString()) : null;
                    if (val != null && roundScale != null) {
                        if (roundScale < MIN_ROUND_SCALE || roundScale > MAX_ROUND_SCALE) {
                            throw new BizException("VALIDATION_ERROR", "公式小数位 scale 超出允许范围 [" + MIN_ROUND_SCALE + ", " + MAX_ROUND_SCALE + "]: " + roundScale);
                        }
                        val = val.setScale(roundScale, RoundingMode.HALF_UP);
                    }
                    String canonical = DecimalUtils.toCanonicalString(val);
                    Map<String, Object> curVals = (Map<String, Object>) curRow.get("values");
                    Object oldVal = curVals.get(targetFieldCode);
                    boolean forceRestoreManual = forceOverwriteManual && "MANUAL_OVERRIDE".equals(states.get(targetFieldCode));
                    if (!Objects.equals(oldVal == null ? null : oldVal.toString(), canonical) || forceRestoreManual) {
                        curVals.put(targetFieldCode, canonical);
                        String rowUid = curRow.get("itemKey") != null ? ("I:" + curRow.get("itemKey")) : ("R:" + curRow.get("recordKey"));
                        Map<String, Object> pr = mergedPatchByRow.computeIfAbsent(rowUid, k -> {
                            Map<String, Object> m = new LinkedHashMap<>();
                            if (curRow.get("itemKey") != null) m.put("itemKey", curRow.get("itemKey"));
                            if (curRow.get("recordKey") != null) m.put("recordKey", curRow.get("recordKey"));
                            m.put("values", new LinkedHashMap<String, Object>());
                            m.put("valueStates", new LinkedHashMap<String, Object>());
                            return m;
                        });
                        if (forceRestoreManual) {
                            pr.put("forceState", true);
                        }
                        ((Map<String, Object>) pr.get("values")).put(targetFieldCode, canonical == null ? "" : canonical);
                        ((Map<String, Object>) pr.get("valueStates")).put(targetFieldCode, "CALCULATED");
                        updatedCells++;
                    }
                }
            }

            if (!mergedPatchByRow.isEmpty()) {
                Map<String, Object> saveReq = new LinkedHashMap<>();
                saveReq.put("periodKey", effPeriod);
                saveReq.put("rows", new ArrayList<>(mergedPatchByRow.values()));
                patches.put(bk, saveReq);
            }
            var lineage = cache.lineage(bk);
            if (!lineage.isEmpty()) metadata.add(new FillInstanceFacade.BlockMetadata(bk, effPeriod, lineage, null, null));
        }

        return new Plan(patches, metadata, evaluatedRules, updatedCells);
    }
}
