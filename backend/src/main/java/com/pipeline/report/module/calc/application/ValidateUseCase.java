package com.pipeline.report.module.calc.application;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.WritePolicy;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.api.ValidationIssue;
import com.pipeline.report.kernel.guard.*;
import com.pipeline.report.kernel.period.*;
import com.pipeline.report.module.calc.infra.CalcSnapshotLoader.*;
import com.pipeline.report.module.calc.infra.CalcSnapshotLoader;
import com.pipeline.report.module.fill.facade.*;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.value.DecimalUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

import static com.pipeline.report.module.calc.domain.SourceValues.*;

@Service
@RequiredArgsConstructor
public class ValidateUseCase {
    private final EvaluationBoundary evaluation;
    private final WriteGuardService writeGuard;
    private final TemplateFacade templateService;
    private final PeriodResolver periodResolver;
    private final CalcSnapshotLoader loader;
    private final FillInstanceFacade instances;

    // @feature calc-validate @rule C14
    public Map<String, Object> executeValidate(Long relUnitGid, String period) {
        InstanceSnapshot ctx = writeGuard.requireReadable(relUnitGid);
        if (ctx.queryOnly()) {
            throw new BizException("FORBIDDEN", "查询类资料仅支持只读查询与导出，不支持整表校验");
        }
        var blocks = templateService.getVersionDefinition(ctx.tmplVersionGid()).blocks();
        // CR-010 K12：整表校验遍历资料全部合法期间（整期仅末年，分份全部年份）
        MaterialPeriod periodContext = periodResolver.resolve(relUnitGid);
        List<String> periods = periodResolver.allowedPeriods(periodContext);
        String defaultPeriod = periodResolver.defaultPeriod(periodContext);
        List<FillInstanceFacade.BlockMetadata> metadata = new ArrayList<>();
        Map<Object, Map<String, Object>> children = new LinkedHashMap<>();

        Map<String, Map<String, Object>> allBlocksMap = new LinkedHashMap<>();
        for (Map<String, Object> ab : blocks) {
            allBlocksMap.put(String.valueOf(ab.get("blockKey")), ab);
        }
        List<ValidationIssue> allIssues = new ArrayList<>();
        Map<String, Object> blockStates = new LinkedHashMap<>(ctx.blockState());

        for (String effPeriod : periods) {
            Snapshot cache = loader.open(ctx, effPeriod);
            cache.prepare(blocks, allBlocksMap, "VALIDATE", null, false);
            cache.unverifiedChildrenList().forEach(child -> children.put(child.get("compId"), child));
            Set<Long> sources = new HashSet<>();
            for (var block : blocks) {
                var state = PeriodResolver.readBlockState(blockStates, String.valueOf(block.get("blockKey")), effPeriod, defaultPeriod);
                if (state.get("lineage") instanceof List<?> refs) {
                    for (Object ref : refs) {
                        if (ref instanceof Map<?, ?> m && m.get("sourceRelUnitGid") != null)
                            sources.add(Long.parseLong(m.get("sourceRelUnitGid").toString()));
                    }
                }
            }
            cache.loadRevisions(sources);
            var states = blockStates;
            evaluation.evaluate(() -> {
                validatePeriod(ctx, blocks, cache, effPeriod, defaultPeriod, states, metadata, allIssues);
                return null;
            });
        }

        long blockingCount = allIssues.stream().filter(i -> isBlockingSeverity(i.getSeverity())).count();
        boolean passed = blockingCount == 0;
        // 仅当实例当前未冻结、处于可写节点、具备 REPORT_FILL 写权限且任务/绑定处于有效活跃状态时才持久化更新校验元数据；
        // 只读/冻结/审核中或已归档锁定场景仅返回内存校验结果，不执行写库（M-01）
        boolean persisted = false;
        if (!ctx.effectiveFrozen()
                && WritePolicy.WRITABLE_NODES.contains(ctx.processNode())
                && UserContext.require().hasMenu("REPORT_FILL")) {
            boolean taskActive = true;
            try {
                writeGuard.requireTaskAndBindingActive(ctx);
            } catch (BizException ignored) {
                taskActive = false;
            }
            if (taskActive) {
                var policy = InstanceLockPolicy.writable(relUnitGid, ChangeOrigin.FORMULA_CALC, ctx.dataRev(), ctx.bindingRev());
                blockStates = instances.withLockedInstances(List.of(relUnitGid), policy, locked -> {
                    if (locked.snapshot(relUnitGid).tmplVersionGid() != ctx.tmplVersionGid()) {
                        throw new BizException("BINDING_CHANGED", "校验期间模板已换版");
                    }
                    return instances.mergeBlockStatesWithoutRevBump(relUnitGid, metadata);
                });
                persisted = true;
            }
        }

        Map<String, Object> valRet = new LinkedHashMap<>();
        valRet.put("relUnitGid", relUnitGid);
        valRet.put("dataRev", ctx.dataRev());
        valRet.put("passed", passed);
        valRet.put("persisted", persisted);
        valRet.put("blockStates", blockStates);
        valRet.put("blockingCount", blockingCount);
        valRet.put("issueCount", allIssues.size());
        valRet.put("issues", allIssues);
        valRet.put("unverifiedChildCount", children.size());
        valRet.put("unverifiedChildren", List.copyOf(children.values()));
        return valRet;
    }

    private boolean isBlockingSeverity(String severity) {
        if (severity == null) return false;
        String s = severity.trim().toUpperCase();
        return "BLOCKING".equals(s) || "ERROR".equals(s);
    }

    private String normalizeCompareOp(Object rawOp) {
        if (rawOp == null || rawOp.toString().isBlank()) return "=";
        String s = rawOp.toString().trim().toUpperCase(Locale.ROOT);
        return switch (s) {
            case "=", "==", "EQ" -> "=";
            case "!=", "<>", "NEQ" -> "!=";
            case ">", "GT" -> ">";
            case ">=", "GTE" -> ">=";
            case "<", "LT" -> "<";
            case "<=", "LTE" -> "<=";
            default -> "=";
        };
    }

    /**
     * 按校验规则比较符与容差判断实际值与核对值是否满足勾稽关系（AT77）。
     * <p>
     * 容差方向约束：
     * <ul>
     *   <li>{@code =}：绝对差值 {@code |actual - expected| <= tolerance}（一方为空时按另一方绝对值在容差内判定）</li>
     *   <li>{@code !=}：绝对差值 {@code |actual - expected| > tolerance}</li>
     *   <li>{@code >=}：{@code actual + tolerance >= expected}；{@code <=}：{@code actual - tolerance <= expected}</li>
     *   <li>{@code >} / {@code <}：严格不等（任一方为空直接判定不通过）</li>
     * </ul>
     */
    // @feature calc-validate @rule AT77
    private boolean matchesCompareOperator(BigDecimal actual, BigDecimal expected, String op, BigDecimal tolerance) {
        if ("=".equals(op)) {
            if (actual == null && expected == null) return true;
            if (actual != null && expected != null) {
                return actual.subtract(expected).abs().compareTo(tolerance) <= 0;
            }
            BigDecimal nonNullVal = actual != null ? actual : expected;
            return nonNullVal.abs().compareTo(tolerance) <= 0;
        }
        if ("!=".equals(op)) {
            if (actual == null && expected == null) return false;
            if (actual != null && expected != null) {
                return actual.subtract(expected).abs().compareTo(tolerance) > 0;
            }
            BigDecimal nonNullVal = actual != null ? actual : expected;
            return nonNullVal.abs().compareTo(tolerance) > 0;
        }
        if (actual == null || expected == null) {
            return false;
        }
        return switch (op) {
            case ">" -> actual.compareTo(expected) > 0;
            case ">=" -> actual.add(tolerance).compareTo(expected) >= 0;
            case "<" -> actual.compareTo(expected) < 0;
            case "<=" -> actual.subtract(tolerance).compareTo(expected) <= 0;
            default -> false;
        };
    }

    // @feature calc-validate @rule AT78
    @SuppressWarnings("unchecked")
    private void validatePeriod(InstanceSnapshot ctx, List<Map<String, Object>> blocks, Snapshot cache,
                                String effPeriod, String defaultPeriod, Map<String, Object> blockStates,
                                List<FillInstanceFacade.BlockMetadata> metadata, List<ValidationIssue> allIssues) {
        for (Map<String, Object> block : blocks) {
            String bk = String.valueOf(block.get("blockKey"));
            String tableType = String.valueOf(block.get("tableType"));
            if ("QUERY".equals(tableType)) continue;

            Map<String, Object> reportInfo = (Map<String, Object>) block.getOrDefault("reportInfo", Map.of());
            boolean isPresetTable = Boolean.TRUE.equals(reportInfo.get("presetTable"));
            List<Map<String, Object>> fields = (List<Map<String, Object>>) block.get("fields");
            List<Map<String, Object>> rows = cache.loadedRows(block);

            Map<String, Map<String, Object>> rowByItemKey = new LinkedHashMap<>();
            for (Map<String, Object> r : rows) {
                if (r.get("itemKey") != null) rowByItemKey.put(String.valueOf(r.get("itemKey")), r);
            }

            List<ValidationIssue> blockIssues = new ArrayList<>();

            // 1. 必填字段校验（预置表及只读/分节固定文本单元格自动跳过，避免 SECTION 分节行必填死锁）
            Map<String, Map<String, Object>> itemCellConfigByKey = new HashMap<>();
            if (block.get("items") instanceof List<?> blkItems) {
                for (Object io : blkItems) {
                    if (io instanceof Map<?, ?> im && im.get("itemKey") != null && im.get("cellConfig") instanceof Map<?, ?> cc) {
                        itemCellConfigByKey.put(String.valueOf(im.get("itemKey")), (Map<String, Object>) cc);
                    }
                }
            }
            if (!isPresetTable && !"NO_BUSINESS".equals(ctx.businessState())) {
                for (Map<String, Object> r : rows) {
                    Map<String, Object> vals = (Map<String, Object>) r.getOrDefault("values", Map.of());
                    String rowItemKey = r.get("itemKey") != null ? r.get("itemKey").toString() : null;
                    Map<String, Object> rowCellCfg = rowItemKey != null ? itemCellConfigByKey.getOrDefault(rowItemKey, Map.of()) : Map.of();
                    for (Map<String, Object> f : fields) {
                        if (!Boolean.TRUE.equals(f.get("required"))) continue;
                        if (Set.of("ITEM_CODE", "ITEM_NAME").contains(String.valueOf(f.get("role")))) continue;
                        if (Boolean.TRUE.equals(f.get("readonly")) || Boolean.FALSE.equals(f.get("editable"))) continue;
                        String fk = String.valueOf(f.get("fieldKey"));
                        Object cellOvObj = rowCellCfg.get(fk);
                        if (cellOvObj instanceof Map<?, ?> cellOv) {
                            String kind = String.valueOf(cellOv.get("kind"));
                            if (Boolean.TRUE.equals(cellOv.get("readonly")) || "FIXED_TEXT".equals(kind) || "RESULT".equals(kind)) {
                                continue;
                            }
                        }
                        String fc = String.valueOf(f.get("fieldCode"));
                        Object v = vals.get(fc);
                        if (v == null || v.toString().isBlank()) {
                            blockIssues.add(ValidationIssue.builder()
                                    .severity("BLOCKING").code("REQUIRED_MISSING")
                                    .blockKey(bk).periodKey(effPeriod)
                                    .itemKey(rowItemKey)
                                    .recordKey(r.get("recordKey") != null ? r.get("recordKey").toString() : null)
                                    .fieldKey(fk)
                                    .message("必填字段 [" + f.get("fieldName") + "] 未填写")
                                    .build());
                        }
                    }
                }
            }

            // 2. 一致性勾稽校验规则（rulePurpose = VALIDATE，不改写企业原值）
            List<Map<String, Object>> rules = (List<Map<String, Object>>) block.getOrDefault("rules", List.of());
            for (Map<String, Object> rule : rules) {
                if (!"VALIDATE".equals(rule.get("rulePurpose"))) continue;
                Map<String, Object> target = (Map<String, Object>) rule.get("target");
                Map<String, Object> expr = (Map<String, Object>) rule.get("expression");
                Map<String, Object> config = (Map<String, Object>) rule.getOrDefault("config", Map.of());
                String severity = String.valueOf(config.getOrDefault("severity", "BLOCKING"));
                String operator = normalizeCompareOp(config.get("operator"));
                BigDecimal tolerance = config.get("tolerance") != null && !config.get("tolerance").toString().isBlank()
                        ? DecimalUtils.parse(config.get("tolerance")) : new BigDecimal("0.01");
                if (tolerance == null) tolerance = new BigDecimal("0.01");
                tolerance = tolerance.abs();

                Map<String, Object> nullStrategy = config.get("nullStrategy") instanceof Map<?, ?> m
                        ? (Map<String, Object>) m : Map.of();

                if (target != null && target.get("fieldKey") != null) {
                    String ik = target.get("itemKey") != null ? String.valueOf(target.get("itemKey")) : "*";
                    String fk = String.valueOf(target.get("fieldKey"));
                    String fc = resolveEffectiveFieldCode(block, fk, String.valueOf(target.getOrDefault("fieldCode", fk)));
                    List<Map<String, Object>> checkRows = ("DIMENSION".equals(tableType) && !"*".equals(ik))
                            ? (rowByItemKey.containsKey(ik) ? List.of(rowByItemKey.get(ik)) : List.of())
                            : rows;
                    String exprText = expr != null && expr.get("text") != null ? expr.get("text").toString() : "";
                    for (Map<String, Object> row : checkRows) {
                        BigDecimal actual = parseNumericOrThrow(((Map<String, Object>) row.getOrDefault("values", Map.of())).get(fc),
                                "数据块 [" + bk + "] 字段 [" + fc + "]");
                        List<Map<String, Object>> sourceTraces = new ArrayList<>();
                        // VALIDATE 口径：保留含本行，AT77/78 期望值不得变化（CR-006 4.2）
                        BigDecimal expected = cache.inputs(rule).evaluate(expr, row, nullStrategy, sourceTraces);
                        boolean passedCheck = matchesCompareOperator(actual, expected, operator, tolerance);
                        if (!passedCheck) {
                            String customMsg = config.get("message") != null && !config.get("message").toString().isBlank()
                                    ? config.get("message").toString() + "：" : "";
                            String actualStr = actual != null ? actual.toPlainString() : "空";
                            String expectedStr = expected != null ? expected.toPlainString() : "空";
                            String diffStr = (actual != null && expected != null)
                                    ? actual.subtract(expected).stripTrailingZeros().toPlainString() : null;
                            blockIssues.add(ValidationIssue.builder()
                                    .severity(severity).code("RECONCILE_MISMATCH")
                                    .blockKey(bk).periodKey(effPeriod)
                                    .itemKey(row.get("itemKey") != null ? row.get("itemKey").toString() : null)
                                    .recordKey(row.get("recordKey") != null ? row.get("recordKey").toString() : null)
                                    .fieldKey(fk)
                                    .compId(ctx.sourceCompId())
                                    .ruleKey(rule.get("ruleKey") != null ? rule.get("ruleKey").toString() : null)
                                    .ruleName(rule.get("ruleName") != null ? rule.get("ruleName").toString() : null)
                                    .expressionText(exprText)
                                    .operator(operator)
                                    .actualValue(actualStr)
                                    .expectedValue(expectedStr)
                                    .diffValue(diffStr)
                                    .tolerance(tolerance.toPlainString())
                                    .sources(sourceTraces.isEmpty() ? null : sourceTraces)
                                    .message(customMsg + "勾稽校验 [" + rule.get("ruleName") + "] 不通过：填报值(" + actualStr + ") 未满足 " + operator + " 核对值(" + expectedStr + ")")
                                    .build());
                        }
                    }
                }
            }

            Map<String, Object> bs = new LinkedHashMap<>(
                    (Map<String, Object>) PeriodResolver.readBlockState(blockStates, bk, effPeriod, defaultPeriod));
            // CR-010 K20：来源期间修订变化时提示过期，但不阻断（只读已保存值，不自动跨期重算）
            if (bs.get("lineage") instanceof List<?> lineageRefs) {
                for (Object o : lineageRefs) {
                    if (!(o instanceof Map<?, ?> ref) || ref.get("sourceRelUnitGid") == null) continue;
                    long srcRel = Long.parseLong(ref.get("sourceRelUnitGid").toString());
                    Integer curRev = cache.revision(srcRel);
                    int recorded = ref.get("dataRev") != null ? ((Number) ref.get("dataRev")).intValue() : 0;
                    if (curRev != null && curRev != recorded) {
                        blockIssues.add(ValidationIssue.builder()
                                .severity("WARNING").code("LINEAGE_STALE")
                                .blockKey(bk).periodKey(effPeriod)
                                .message("来源资料（实例 " + srcRel + "，块 " + ref.get("blockKey")
                                        + "，期间 " + ref.get("periodKey") + "）已变更，建议重算")
                                .build());
                    }
                }
            }
            allIssues.addAll(blockIssues);
            boolean blockPassed = blockIssues.stream().noneMatch(i -> isBlockingSeverity(i.getSeverity()));
            bs.put("validationStatus", blockPassed ? "PASSED" : "FAILED");
            bs.put("validatedDataRev", ctx.dataRev());
            metadata.add(new FillInstanceFacade.BlockMetadata(bk, effPeriod, null, blockPassed, blockIssues.size()));
            bs.put("issueCount", blockIssues.size());
            PeriodResolver.writeBlockState(blockStates, bk, effPeriod, bs, defaultPeriod);
        }
    }
}
