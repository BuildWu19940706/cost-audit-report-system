package com.pipeline.report.module.calc;

import com.pipeline.report.common.*;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.template.TemplateService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CalcAndValidateService {

    private static final MathContext MC = new MathContext(18, RoundingMode.HALF_UP);
    private static final int MAX_EXPR_DEPTH = 64;
    private static final int MIN_ROUND_SCALE = -6;
    private static final int MAX_ROUND_SCALE = 18;

    private final JdbcTemplate jdbcTemplate;
    private final WriteGuardService writeGuard;
    private final TemplateService templateService;
    private final MaterialFillService fillService;

    /**
     * 执行本表/跨行/同单位跨表公式计算（C01～C13 / AT04～AT09）。
     * @param phaseFilter 可选：为空执行全部计算规则；跨单位汇总后传 "RECALCULATE" 仅执行汇总后重算规则。
     */
    @Transactional
    public Map<String, Object> executeCalculate(Long relUnitGid, String blockKey, String periodKey,
                                                String phaseFilter, boolean forceOverwriteManual) {
        return executeCalculate(relUnitGid, blockKey, periodKey, phaseFilter, forceOverwriteManual, null);
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> executeCalculate(Long relUnitGid, String blockKey, String periodKey,
                                                String phaseFilter, boolean forceOverwriteManual, Integer expectedDataRev) {
        WriteGuardService.InstanceContext ctx = writeGuard.requireWritable(relUnitGid, "REPORT_FILL", expectedDataRev, null);
        Map<String, Object> tmplDef = templateService.getVersionDetail(ctx.getTmplVersionGid());
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        String effPeriod = (periodKey != null && !periodKey.isBlank()) ? periodKey : "TASK_PERIOD";
        CalcContextCache cache = new CalcContextCache(ctx, effPeriod);

        List<Map<String, Object>> targetBlocks = (blockKey != null && !blockKey.isBlank())
                ? blocks.stream().filter(b -> blockKey.equals(b.get("blockKey"))).toList()
                : topoOrderBlocks(blocks);
        Map<String, Map<String, Object>> allBlocksMap = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            allBlocksMap.put(String.valueOf(b.get("blockKey")), b);
        }

        int evaluatedRules = 0;
        int updatedCells = 0;
        boolean anyChanged = false;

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
            Map<String, String> fieldKeyByCode = new HashMap<>();
            for (Map<String, Object> f : (List<Map<String, Object>>) block.get("fields")) {
                String fk = String.valueOf(f.get("fieldKey"));
                String fc = String.valueOf(f.get("fieldCode"));
                fieldCodeByKey.put(fk, fc);
                fieldKeyByCode.put(fc, fk);
            }
            // 按块内公式依赖进行 DAG 拓扑排序，检测循环依赖立即阻断回滚
            List<Map<String, Object>> calcRules = topoOrderRulesInBlock(rawCalcRules, fieldCodeByKey, fieldKeyByCode);

            Map<String, Object> loaded = fillService.loadBlockRows(relUnitGid, block, effPeriod, 1, 50000);
            List<Map<String, Object>> rows = (List<Map<String, Object>>) loaded.get("rows");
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
                    BigDecimal val = evalAst(expr, cache, block, allBlocksMap, curRow, rowByItemKey, fieldCodeByKey, nullStrategy);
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
                    if (!Objects.equals(oldVal == null ? null : oldVal.toString(), canonical)) {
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
                fillService.saveGeneratedBlockData(relUnitGid, bk, saveReq);
                cache.invalidate(relUnitGid, bk);
                anyChanged = true;
            }
        }

        WriteGuardService.InstanceContext after = writeGuard.loadContext(relUnitGid);
        return Map.of(
                "relUnitGid", relUnitGid,
                "evaluatedRules", evaluatedRules,
                "updatedCells", updatedCells,
                "changed", anyChanged,
                "dataRev", after.getDataRev()
        );
    }

    private record InBlockDep(String fieldCode, Set<String> itemKeys, boolean recordSet) {}

    /**
     * 对单个数据块内的 CALC 规则执行 Kahn 拓扑排序（AT08）。
     * <p>
     * 依赖边分为两类：本行横向字段引用（目标行范围存在交集）与跨行 {@code RECORD_SET} 纵向汇总；
     * 对于未显式限定 {@code itemKeys} 的全行纵向汇总，通过 {@code (producer != i) && "*".equals(prodTargetItem)} 豁免自身对自身的伪自环；
     * 排序结果少于规则总数时说明块内存在循环依赖，直接抛出 {@code CIRCULAR_DEPENDENCY}。
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> topoOrderRulesInBlock(List<Map<String, Object>> rules,
                                                            Map<String, Object> fieldCodeByKey,
                                                            Map<String, String> fieldKeyByCode) {
        if (rules.size() <= 1) return rules;
        int n = rules.size();
        Map<String, List<Integer>> producersByField = new HashMap<>();
        List<String> targetFields = new ArrayList<>(n);
        List<String> targetItems = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Map<String, Object> t = (Map<String, Object>) rules.get(i).get("target");
            String fk = t != null && t.get("fieldKey") != null ? t.get("fieldKey").toString() : "";
            String fc = t != null && t.get("fieldCode") != null ? t.get("fieldCode").toString()
                    : String.valueOf(fieldCodeByKey.getOrDefault(fk, fk));
            String ik = t != null && t.get("itemKey") != null && !t.get("itemKey").toString().isBlank()
                    ? t.get("itemKey").toString() : "*";
            targetFields.add(fc);
            targetItems.add(ik);
            if (!fc.isBlank()) {
                producersByField.computeIfAbsent(fc, k -> new ArrayList<>()).add(i);
            }
        }

        List<Set<Integer>> adj = new ArrayList<>(n);
        int[] inDegree = new int[n];
        for (int i = 0; i < n; i++) adj.add(new LinkedHashSet<>());

        for (int i = 0; i < n; i++) {
            Map<String, Object> expr = (Map<String, Object>) rules.get(i).get("expression");
            List<InBlockDep> deps = extractInBlockDeps(expr, fieldCodeByKey);
            String curTargetItem = targetItems.get(i);
            for (InBlockDep dep : deps) {
                for (int producer : producersByField.getOrDefault(dep.fieldCode(), List.of())) {
                    String prodTargetItem = targetItems.get(producer);
                    if (dep.recordSet()) {
                        // 纵向聚合（RECORD_SET）：仅当 producer 的目标行命中聚合源行集合时才建立依赖边
                        boolean hitsProducer;
                        if (!dep.itemKeys().isEmpty()) {
                            hitsProducer = "*".equals(prodTargetItem) || dep.itemKeys().contains(prodTargetItem);
                        } else {
                            // 未指定源项目集时默认对其他行汇总：若目标是单行且 producer 是本规则本身，不算自环
                            hitsProducer = (producer != i) && "*".equals(prodTargetItem);
                        }
                        if (!hitsProducer) continue;
                        if (producer == i) {
                            throw new BizException("CIRCULAR_DEPENDENCY",
                                    "计算规则 [" + rules.get(i).get("ruleName") + "] 的纵向聚合范围包含了自身目标行，存在自引用循环依赖");
                        }
                    } else {
                        // 本行字段引用：仅当行范围交集非空时建立依赖边
                        boolean rowOverlap = "*".equals(curTargetItem) || "*".equals(prodTargetItem)
                                || curTargetItem.equals(prodTargetItem);
                        if (!rowOverlap) continue;
                        if (producer == i) {
                            throw new BizException("CIRCULAR_DEPENDENCY",
                                    "计算规则 [" + rules.get(i).get("ruleName") + "] 存在自引用循环依赖");
                        }
                    }
                    if (adj.get(producer).add(i)) {
                        inDegree[i]++;
                    }
                }
            }
        }

        Deque<Integer> queue = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            if (inDegree[i] == 0) queue.add(i);
        }
        List<Map<String, Object>> ordered = new ArrayList<>(n);
        while (!queue.isEmpty()) {
            int u = queue.poll();
            ordered.add(rules.get(u));
            for (int v : adj.get(u)) {
                inDegree[v]--;
                if (inDegree[v] == 0) queue.add(v);
            }
        }
        if (ordered.size() != n) {
            throw new BizException("CIRCULAR_DEPENDENCY", "本数据块内存在循环依赖的计算公式，请检查规则配置后重试");
        }
        return ordered;
    }

    /**
     * 提取单条块内规则 AST 所依赖的字段与行范围（区分普通本行引用与 {@code RECORD_SET} 纵向汇总引用），
     * 供 {@link #topoOrderRulesInBlock} 构造块内 DAG。
     */
    @SuppressWarnings("unchecked")
    private List<InBlockDep> extractInBlockDeps(Map<String, Object> node, Map<String, Object> fieldCodeByKey) {
        List<InBlockDep> deps = new ArrayList<>();
        if (node == null) return deps;
        String type = String.valueOf(node.get("type"));
        switch (type) {
            case "FIELD_REF" -> {
                String fk = node.get("fieldKey") != null ? node.get("fieldKey").toString() : "";
                String fc = String.valueOf(fieldCodeByKey.getOrDefault(fk, fk));
                if (!fc.isBlank()) deps.add(new InBlockDep(fc, Set.of(), false));
            }
            case "BIN_OP" -> {
                deps.addAll(extractInBlockDeps((Map<String, Object>) node.get("left"), fieldCodeByKey));
                deps.addAll(extractInBlockDeps((Map<String, Object>) node.get("right"), fieldCodeByKey));
            }
            case "FUNC" -> {
                if (node.get("args") instanceof List<?> args) {
                    for (Object a : args) {
                        if (a instanceof Map<?, ?> am) {
                            deps.addAll(extractInBlockDeps((Map<String, Object>) am, fieldCodeByKey));
                        }
                    }
                }
            }
            case "EXPR_TEXT" -> {
                Set<String> sourceAliases = new HashSet<>();
                if (node.get("sources") instanceof List<?> srcs) {
                    for (Object sObj : srcs) {
                        if (!(sObj instanceof Map<?, ?> sm)) continue;
                        if (sm.get("alias") != null) sourceAliases.add(sm.get("alias").toString());
                        String kind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
                        if ("CURRENT_RECORD".equals(kind) || "RECORD_SET".equals(kind)) {
                            String fc = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : "";
                            if (fc.isBlank() && sm.get("fieldKey") != null) {
                                fc = String.valueOf(fieldCodeByKey.getOrDefault(sm.get("fieldKey").toString(), ""));
                            }
                            if (!fc.isBlank()) {
                                Set<String> itemKeys = new LinkedHashSet<>();
                                if (sm.get("itemKeys") instanceof List<?> iks) {
                                    for (Object ik : iks) {
                                        if (ik != null && !ik.toString().isBlank()) itemKeys.add(ik.toString());
                                    }
                                }
                                if (sm.get("itemKey") != null && !sm.get("itemKey").toString().isBlank()) {
                                    itemKeys.add(sm.get("itemKey").toString());
                                }
                                deps.add(new InBlockDep(fc, itemKeys, "RECORD_SET".equals(kind)));
                            }
                        }
                    }
                }
                // 同时扫描表达式文本中直接引用的本行字段名（跳过已作为来源变量别名的标识符）
                String text = node.get("text") != null ? node.get("text").toString() : "";
                for (Object fcObj : fieldCodeByKey.values()) {
                    String fc = String.valueOf(fcObj);
                    if (!fc.isBlank() && !sourceAliases.contains(fc)
                            && text.matches(".*\\b" + java.util.regex.Pattern.quote(fc) + "\\b.*")) {
                        deps.add(new InBlockDep(fc, Set.of(), false));
                    }
                }
            }
            default -> {}
        }
        return deps;
    }

    /**
     * 整表数据校验（M14 / C14 / AT15 / 用户确认：预置表不校验空位必填）。
     * 校验不改写企业业务值；通过后在 BLOCK_STATE_JSON 登记 validatedDataRev 供提报强校验开关核验。
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> validateMaterial(Long relUnitGid, String periodKey) {
        WriteGuardService.InstanceContext ctx = writeGuard.requireReadable(relUnitGid);
        if (ctx.isQueryOnly()) {
            throw new BizException("FORBIDDEN", "查询类资料仅支持只读查询与导出，不支持整表校验");
        }
        Map<String, Object> tmplDef = templateService.getVersionDetail(ctx.getTmplVersionGid());
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        String effPeriod = (periodKey != null && !periodKey.isBlank()) ? periodKey : "TASK_PERIOD";
        CalcContextCache cache = new CalcContextCache(ctx, effPeriod);

        Map<String, Map<String, Object>> allBlocksMap = new LinkedHashMap<>();
        for (Map<String, Object> ab : blocks) {
            allBlocksMap.put(String.valueOf(ab.get("blockKey")), ab);
        }
        List<ValidationIssue> allIssues = new ArrayList<>();
        Map<String, Object> blockStates = new LinkedHashMap<>(ctx.getBlockState());

        for (Map<String, Object> block : blocks) {
            String bk = String.valueOf(block.get("blockKey"));
            String tableType = String.valueOf(block.get("tableType"));
            if ("QUERY".equals(tableType)) continue;

            Map<String, Object> reportInfo = (Map<String, Object>) block.getOrDefault("reportInfo", Map.of());
            boolean isPresetTable = Boolean.TRUE.equals(reportInfo.get("presetTable"));
            List<Map<String, Object>> fields = (List<Map<String, Object>>) block.get("fields");
            List<Map<String, Object>> rows = cache.rows(relUnitGid, block);

            Map<String, Map<String, Object>> rowByItemKey = new LinkedHashMap<>();
            Map<String, Object> fieldCodeByKey = new HashMap<>();
            for (Map<String, Object> f : fields) {
                fieldCodeByKey.put(String.valueOf(f.get("fieldKey")), f.get("fieldCode"));
            }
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
            if (!isPresetTable && !"NO_BUSINESS".equals(ctx.getBusinessState())) {
                for (Map<String, Object> r : rows) {
                    Map<String, Object> vals = (Map<String, Object>) r.getOrDefault("values", Map.of());
                    String rowItemKey = r.get("itemKey") != null ? r.get("itemKey").toString() : null;
                    Map<String, Object> rowCellCfg = rowItemKey != null ? itemCellConfigByKey.getOrDefault(rowItemKey, Map.of()) : Map.of();
                    for (Map<String, Object> f : fields) {
                        if (!Boolean.TRUE.equals(f.get("required"))) continue;
                        if (Set.of("ITEM_CODE", "ITEM_NAME").contains(f.get("role"))) continue;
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
                BigDecimal tolerance = config.get("tolerance") != null ? DecimalUtils.parse(config.get("tolerance")) : new BigDecimal("0.01");

                Map<String, Object> nullStrategy = config.get("nullStrategy") instanceof Map<?, ?> m
                        ? (Map<String, Object>) m : Map.of();

                if (target != null && target.get("fieldKey") != null) {
                    String ik = target.get("itemKey") != null ? String.valueOf(target.get("itemKey")) : "*";
                    String fk = String.valueOf(target.get("fieldKey"));
                    String fc = String.valueOf(fieldCodeByKey.getOrDefault(fk, target.getOrDefault("fieldCode", fk)));
                    List<Map<String, Object>> checkRows = ("DIMENSION".equals(tableType) && !"*".equals(ik))
                            ? (rowByItemKey.containsKey(ik) ? List.of(rowByItemKey.get(ik)) : List.of())
                            : rows;
                    for (Map<String, Object> row : checkRows) {
                        BigDecimal actual = DecimalUtils.parse(((Map<String, Object>) row.getOrDefault("values", Map.of())).get(fc));
                        BigDecimal expected = evalAst(expr, cache, block, allBlocksMap, row, rowByItemKey, fieldCodeByKey, nullStrategy);
                        boolean bothNull = (actual == null && expected == null);
                        boolean mismatch = false;
                        if (!bothNull) {
                            if (actual != null && expected != null) {
                                mismatch = actual.subtract(expected).abs().compareTo(tolerance) > 0;
                            } else {
                                // 单侧为空、另一侧非空且偏离 0 超过容差时不得静默放行
                                BigDecimal nonNullVal = actual != null ? actual : expected;
                                mismatch = nonNullVal.abs().compareTo(tolerance) > 0;
                            }
                        }
                        if (mismatch) {
                            String customMsg = config.get("message") != null && !config.get("message").toString().isBlank()
                                    ? config.get("message").toString() + "：" : "";
                            String actualStr = actual != null ? actual.toPlainString() : "空";
                            String expectedStr = expected != null ? expected.toPlainString() : "空";
                            blockIssues.add(ValidationIssue.builder()
                                    .severity(severity).code("RECONCILE_MISMATCH")
                                    .blockKey(bk).periodKey(effPeriod)
                                    .itemKey(row.get("itemKey") != null ? row.get("itemKey").toString() : null)
                                    .recordKey(row.get("recordKey") != null ? row.get("recordKey").toString() : null)
                                    .fieldKey(fk)
                                    .message(customMsg + "勾稽校验 [" + rule.get("ruleName") + "] 不一致：企业填报值=" + actualStr + "，核对值=" + expectedStr)
                                    .build());
                        }
                    }
                }
            }

            allIssues.addAll(blockIssues);
            boolean blockPassed = blockIssues.stream().noneMatch(i -> isBlockingSeverity(i.getSeverity()));
            Map<String, Object> bs = blockStates.get(bk) instanceof Map<?, ?> m
                    ? new LinkedHashMap<>((Map<String, Object>) m) : new LinkedHashMap<>();
            bs.put("validationStatus", blockPassed ? "PASSED" : "FAILED");
            bs.put("validatedDataRev", ctx.getDataRev());
            bs.put("issueCount", blockIssues.size());
            blockStates.put(bk, bs);
        }

        long blockingCount = allIssues.stream().filter(i -> isBlockingSeverity(i.getSeverity())).count();
        boolean passed = blockingCount == 0;
        // 仅当实例当前未冻结、处于可写节点、具备 REPORT_FILL 写权限且任务/绑定处于有效活跃状态时才持久化更新校验元数据；
        // 只读/冻结/审核中或已归档锁定场景仅返回内存校验结果，不执行写库（M-01）
        boolean persisted = false;
        if (!ctx.isEffectiveFrozen()
                && WriteGuardService.WRITABLE_NODES.contains(ctx.getProcessNode())
                && UserContext.require().hasMenu("REPORT_FILL")) {
            boolean taskActive = true;
            try {
                writeGuard.requireTaskAndBindingActive(ctx);
            } catch (BizException ignored) {
                taskActive = false;
            }
            if (taskActive) {
                // 使用 FOR UPDATE 行锁重新读取最新 BLOCK_STATE_JSON 并仅合并校验字段，避免覆盖并发写入的 dependencyStale（M-07）
                List<String> lockedBs = jdbcTemplate.queryForList(
                        "SELECT BLOCK_STATE_JSON FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ? FOR UPDATE",
                        String.class, relUnitGid);
                Map<String, Object> latestStates = new LinkedHashMap<>(
                        lockedBs.isEmpty() ? Map.of() : JsonUtils.parseMap(lockedBs.get(0)));
                for (Map.Entry<String, Object> entry : blockStates.entrySet()) {
                    if (entry.getValue() instanceof Map<?, ?> computedBs) {
                        Map<String, Object> mergedBs = latestStates.get(entry.getKey()) instanceof Map<?, ?> curBs
                                ? new LinkedHashMap<>((Map<String, Object>) curBs) : new LinkedHashMap<>();
                        for (String key : List.of("validatedDataRev", "validationStatus", "blockingCount", "warningCount")) {
                            if (computedBs.containsKey(key)) {
                                mergedBs.put(key, computedBs.get(key));
                            }
                        }
                        latestStates.put(entry.getKey(), mergedBs);
                    }
                }
                jdbcTemplate.update(
                        "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ? WHERE REL_UNIT_GID = ?",
                        JsonUtils.toJson(latestStates), relUnitGid);
                blockStates = latestStates;
                persisted = true;
            }
        }

        return Map.of(
                "relUnitGid", relUnitGid,
                "dataRev", ctx.getDataRev(),
                "passed", passed,
                "persisted", persisted,
                "blockStates", blockStates,
                "blockingCount", blockingCount,
                "issueCount", allIssues.size(),
                "issues", allIssues
        );
    }

    private boolean isBlockingSeverity(String severity) {
        if (severity == null) return false;
        String s = severity.trim().toUpperCase();
        return "BLOCKING".equals(s) || "ERROR".equals(s);
    }

    private record BlockRowsKey(long relGid, String blockKey) {}
    private record ExternalSource(long relGid, Map<String, Object> definition, boolean noBusiness) {}

    /** 每次计算或校验独享同一任务、单位、版本和期间的来源快照。 */
    @RequiredArgsConstructor
    private class CalcContextCache {
        private final WriteGuardService.InstanceContext ctx;
        private final String periodKey;
        private final Map<BlockRowsKey, List<Map<String, Object>>> blockRows = new HashMap<>();
        private final Map<BlockRowsKey, List<Map<String, Object>>> savedRows = new HashMap<>();
        private final Map<Long, ExternalSource> externalSources = new HashMap<>();
        private final Map<Long, Long> sourceInstances = new HashMap<>();

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows(long relGid, Map<String, Object> block) {
            BlockRowsKey key = new BlockRowsKey(relGid, String.valueOf(block.get("blockKey")));
            return blockRows.computeIfAbsent(key, k -> (List<Map<String, Object>>)
                    fillService.loadBlockRows(relGid, block, periodKey, 1, 50000).get("rows"));
        }

        void invalidate(long relGid, String blockKey) {
            BlockRowsKey key = new BlockRowsKey(relGid, blockKey);
            blockRows.remove(key);
            savedRows.remove(key);
        }

        ExternalSource loadExternalSource(long extTmplGid, String extTmplName) {
            // 1. 按当前任务查找绑定了该外部模板的资料目录（选项A：未绑定直接明确报错）
            List<Map<String, Object>> boundRows = jdbcTemplate.queryForList(
                    "SELECT b.SOURCE_INDEX_GID, b.TMPL_VERSION_GID, idx.PRJ_NAME " +
                    "FROM OOS_PC_RPT_TASK_BINDING b " +
                    "JOIN OOS_PC_RPT_TMPL_VERSION v ON b.TMPL_VERSION_GID = v.TMPL_VERSION_GID " +
                    "LEFT JOIN OOS_PC_SOURCE_INDEX idx ON b.SOURCE_INDEX_GID = idx.SOURCE_INDEX_GID " +
                    "WHERE b.TASK_GID = ? AND v.TMPL_GID = ?",
                    ctx.getTaskGid(), extTmplGid);
            if (boundRows.isEmpty()) {
                throw new BizException("CONFIG_REQUIRED", "来源外部表 [" + extTmplName + "] 尚未在当前监审任务中配置报送");
            }
            if (boundRows.size() > 1) {
                throw new BizException("DUPLICATE_KEY", "来源外部表 [" + extTmplName + "] 在当前任务中被多张资料重复绑定，存在取数多义性");
            }
            Long extSourceIndexGid = ((Number) boundRows.get(0).get("SOURCE_INDEX_GID")).longValue();

            // 2. 按同任务 + 同数据版本 + 同编报单位定位唯一外部资料实例（选项A：未配置该单位直接明确报错）
            List<Map<String, Object>> instRows = jdbcTemplate.queryForList(
                    "SELECT REL_UNIT_GID, TMPL_VERSION_GID, COALESCE(BUSINESS_STATE, 'HAS_DATA') AS BUSINESS_STATE " +
                    "FROM OOS_PC_SOURCE_IND_REL_UNIT " +
                    "WHERE TASK_GID = ? AND DATA_VERSION_GID = ? AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                    ctx.getTaskGid(), ctx.getDataVersionGid(), extSourceIndexGid, ctx.getSourceCompId());
            if (instRows.isEmpty()) {
                throw new BizException("NOT_FOUND", "来源外部表 [" + extTmplName + "] 未对当前编报单位配置报送实例");
            }
            Long extRelGid = ((Number) instRows.get(0).get("REL_UNIT_GID")).longValue();
            Long extVerGid = ((Number) instRows.get(0).get("TMPL_VERSION_GID")).longValue();
            String extBizState = String.valueOf(instRows.get(0).get("BUSINESS_STATE"));
            return new ExternalSource(extRelGid, templateService.getVersionDetail(extVerGid), "NO_BUSINESS".equals(extBizState));
        }

        long loadSourceInstance(long sourceIndexGid) {
            List<Long> srcRels = jdbcTemplate.queryForList(
                    "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT " +
                    "WHERE TASK_GID = ? AND DATA_VERSION_GID = ? AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                    Long.class, ctx.getTaskGid(), ctx.getDataVersionGid(), sourceIndexGid, ctx.getSourceCompId());
            if (srcRels.isEmpty()) {
                throw new BizException("NOT_FOUND", "跨表取数来源报表实例不存在: sourceIndexGid=" + sourceIndexGid);
            }
            return srcRels.get(0);
        }

        List<Map<String, Object>> loadSavedRows(BlockRowsKey key) {
            // 读取来源表维度或明细已保存行
            List<Map<String, Object>> candidateRows = new ArrayList<>();
            jdbcTemplate.query(
                    "SELECT ITEM_KEY, DATA_JSON FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                    rs -> {
                        Map<String, Object> r = JsonUtils.parseMap(rs.getString("DATA_JSON"));
                        r.put("__itemKey", rs.getString("ITEM_KEY"));
                        candidateRows.add(r);
                    }, key.relGid(), key.blockKey(), periodKey);
            jdbcTemplate.query(
                    "SELECT RECORD_KEY, DATA_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                    rs -> {
                        Map<String, Object> r = JsonUtils.parseMap(rs.getString("DATA_JSON"));
                        r.put("__recordKey", rs.getString("RECORD_KEY"));
                        candidateRows.add(r);
                    }, key.relGid(), key.blockKey(), periodKey);
            return candidateRows;
        }
    }

    /**
     * 统一求值公式 AST 节点，支持 7 类节点：{@code CONST}、{@code EXPR_TEXT}、{@code FIELD_REF}、
     * {@code BIN_OP}、{@code AGG_RANGE}、{@code CROSS_TABLE} 与 {@code FUNC}（ABS/ROUND/MAX/MIN）。
     * <p>
     * 空值策略：加减按 0 参与（双空返回 null），乘法按 {@code nullStrategy.mulNull}（默认 NULL，配 ZERO 按 0），
     * 除零或引用外部 {@code NO_BUSINESS} 表统一返回 {@code null}；强制校验递归深度与 ROUND 小数位上限。
     */
    @SuppressWarnings("unchecked")
    private BigDecimal evalAst(Map<String, Object> node, CalcContextCache cache,
                               Map<String, Object> curBlock, Map<String, Map<String, Object>> allBlocksMap,
                               Map<String, Object> curRow,
                               Map<String, Map<String, Object>> rowByItemKey, Map<String, Object> fieldCodeByKey,
                               Map<String, Object> nullStrategy) {
        return evalAst(node, cache, curBlock, allBlocksMap, curRow, rowByItemKey, fieldCodeByKey, nullStrategy, 0);
    }

    @SuppressWarnings("unchecked")
    private BigDecimal evalAst(Map<String, Object> node, CalcContextCache cache,
                               Map<String, Object> curBlock, Map<String, Map<String, Object>> allBlocksMap,
                               Map<String, Object> curRow,
                               Map<String, Map<String, Object>> rowByItemKey, Map<String, Object> fieldCodeByKey,
                               Map<String, Object> nullStrategy, int depth) {
        if (node == null) return null;
        if (depth > MAX_EXPR_DEPTH) {
            throw new BizException("VALIDATION_ERROR", "公式 AST 嵌套深度超过上限(" + MAX_EXPR_DEPTH + ")");
        }
        String type = String.valueOf(node.get("type"));
        switch (type) {
            case "CONST":
                return DecimalUtils.parse(node.get("value"));
            case "EXPR_TEXT": {
                String exprText = node.get("text") != null ? node.get("text").toString().trim() : "";
                if (exprText.isBlank()) return null;
                Map<String, BigDecimal> env = new LinkedHashMap<>();
                Map<String, Object> curVals = (Map<String, Object>) curRow.getOrDefault("values", Map.of());
                curVals.forEach((k, v) -> {
                    try {
                        env.put(k, DecimalUtils.parse(v));
                    } catch (Exception ignored) {
                        // 非数值列（文本/日期/枚举）不参与算术表达式，忽略解析异常避免整表计算崩溃
                    }
                });
                if (node.get("sources") instanceof List<?> srcs) {
                    for (Object sObj : srcs) {
                        if (!(sObj instanceof Map<?, ?> sm)) continue;
                        String alias = sm.get("alias") != null ? sm.get("alias").toString().trim() : "";
                        if (alias.isBlank()) continue;
                        String srcKind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
                        String fieldCode = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : "";
                        String fieldKey = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
                        String aggMode = sm.get("aggMode") != null ? sm.get("aggMode").toString() : "SUM";
                        List<String> itemKeys = sm.get("itemKeys") instanceof List<?> l ? l.stream().map(Object::toString).toList() : List.of();
                        List<Map<String, Object>> fieldFilters = sm.get("fieldFilters") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();

                        switch (srcKind) {
                            case "CURRENT_RECORD" -> env.put(alias, DecimalUtils.parse(curVals.get(fieldCode)));
                            case "RECORD_SET" -> {
                                Collection<Map<String, Object>> curBlockRows = !rowByItemKey.isEmpty()
                                        ? rowByItemKey.values()
                                        : cache.rows(cache.ctx.getRelUnitGid(), curBlock);
                                env.put(alias, aggregateSourceRows(curBlockRows, curBlock, fieldKey, fieldCode, itemKeys, fieldFilters, aggMode, nullStrategy, alias));
                            }
                            case "OTHER_BLOCK" -> {
                                String srcBk = sm.get("sourceBlockKey") != null ? sm.get("sourceBlockKey").toString() : "";
                                Map<String, Object> otherBlk = allBlocksMap != null ? allBlocksMap.get(srcBk) : null;
                                if (otherBlk == null) {
                                    throw new BizException("NOT_FOUND", "计算来源本表其他数据块不存在: " + srcBk);
                                }
                                List<Map<String, Object>> otherRows = cache.rows(cache.ctx.getRelUnitGid(), otherBlk);
                                env.put(alias, aggregateSourceRows(otherRows, otherBlk, fieldKey, fieldCode, itemKeys, fieldFilters, aggMode, nullStrategy, alias));
                            }
                            case "EXTERNAL_TEMPLATE" -> {
                                Object extIdObj = sm.get("sourceTmplGid");
                                if (extIdObj == null || extIdObj.toString().isBlank()) {
                                    throw new BizException("CONFIG_REQUIRED", "规则来源变量 [" + alias + "] 尚未配置外部模板");
                                }
                                Long extTmplGid = Long.parseLong(extIdObj.toString());
                                String extTmplName = sm.get("sourceTmplName") != null ? sm.get("sourceTmplName").toString() : String.valueOf(extTmplGid);
                                String srcBk = sm.get("sourceBlockKey") != null ? sm.get("sourceBlockKey").toString() : "";

                                ExternalSource source = cache.externalSources.computeIfAbsent(extTmplGid,
                                        gid -> cache.loadExternalSource(gid, extTmplName));
                                Map<String, Object> extDef = source.definition();
                                List<Map<String, Object>> extBlocks = (List<Map<String, Object>>) extDef.getOrDefault("blocks", List.of());
                                Map<String, Object> extBlk = extBlocks.stream()
                                        .filter(eb -> srcBk.isBlank() || srcBk.equals(eb.get("blockKey")))
                                        .findFirst()
                                        .orElseThrow(() -> new BizException("NOT_FOUND", "外部表 [" + extTmplName + "] 缺少数据块: " + srcBk));

                                List<Map<String, Object>> extRows = source.noBusiness()
                                        ? List.of() : cache.rows(source.relGid(), extBlk);
                                env.put(alias, aggregateSourceRows(extRows, extBlk, fieldKey, fieldCode, itemKeys, fieldFilters, aggMode, nullStrategy, alias));
                            }
                            default -> throw new BizException("VALIDATION_ERROR", "不支持的来源变量类型: " + srcKind);
                        }
                    }
                }
                return evalSimpleExpr(exprText, env, nullStrategy);
            }
            case "FIELD_REF": {
                String fk = String.valueOf(node.get("fieldKey"));
                String fc = String.valueOf(fieldCodeByKey.getOrDefault(fk, node.getOrDefault("fieldCode", fk)));
                Object itemKeyObj = node.get("itemKey");
                Map<String, Object> row = (itemKeyObj == null || "CURRENT".equals(itemKeyObj.toString()))
                        ? curRow : rowByItemKey.get(itemKeyObj.toString());
                if (row == null) {
                    throw new BizException("VALIDATION_ERROR", "计算引用项目不存在: " + itemKeyObj);
                }
                Map<String, Object> vals = (Map<String, Object>) row.get("values");
                return DecimalUtils.parse(vals.get(fc));
            }
            case "SOURCE_AGG": {
                // C03 / C04 / C06 / AT06 / AT07：同任务、同数据版本、同单位、单一来源报表读取已保存值（可含草稿）
                Long sourceIndexGid = Long.parseLong(node.get("sourceIndexGid").toString());
                String srcBlockKey = String.valueOf(node.getOrDefault("sourceBlockKey", "BLK_MAIN"));
                String srcFieldCode = String.valueOf(node.get("sourceFieldCode"));
                String aggMode = String.valueOf(node.getOrDefault("aggMode", "SINGLE")); // SINGLE or SUM
                List<String> filterItemKeys = node.get("itemKeys") instanceof List<?> l
                        ? l.stream().map(Object::toString).toList() : List.of();
                List<Map<String, Object>> fieldFilters = node.get("fieldFilters") instanceof List<?> l
                        ? (List<Map<String, Object>>) l : List.of();

                long srcRelGid = cache.sourceInstances.computeIfAbsent(sourceIndexGid, cache::loadSourceInstance);
                BlockRowsKey sourceKey = new BlockRowsKey(srcRelGid, srcBlockKey);
                List<Map<String, Object>> candidateRows = cache.savedRows.computeIfAbsent(sourceKey, cache::loadSavedRows);

                List<BigDecimal> matched = new ArrayList<>();
                for (Map<String, Object> r : candidateRows) {
                    if (!filterItemKeys.isEmpty() && !filterItemKeys.contains(String.valueOf(r.get("__itemKey")))) {
                        continue;
                    }
                    if (!matchesFieldFilters(r, fieldFilters)) continue;
                    BigDecimal v = DecimalUtils.parse(r.get(srcFieldCode));
                    matched.add(v);
                }
                if ("SINGLE".equalsIgnoreCase(aggMode)) {
                    if (matched.size() > 1) {
                        throw new BizException("DUPLICATE_KEY", "单值跨表取数匹配到多条记录(" + matched.size() + "条)，禁止任取第一条");
                    }
                    return matched.isEmpty() ? null : matched.get(0);
                } else {
                    List<BigDecimal> nonNulls = matched.stream().filter(Objects::nonNull).toList();
                    if (nonNulls.isEmpty()) {
                        String sumEmpty = String.valueOf(nullStrategy.getOrDefault("sumEmpty", "NULL"));
                        return "ZERO".equalsIgnoreCase(sumEmpty) ? BigDecimal.ZERO : null;
                    }
                    BigDecimal sum = BigDecimal.ZERO;
                    for (BigDecimal b : nonNulls) sum = sum.add(b);
                    return sum;
                }
            }
            case "BIN_OP": {
                String op = String.valueOf(node.get("op"));
                BigDecimal l = evalAst((Map<String, Object>) node.get("left"), cache, curBlock, allBlocksMap, curRow, rowByItemKey, fieldCodeByKey, nullStrategy, depth + 1);
                BigDecimal r = evalAst((Map<String, Object>) node.get("right"), cache, curBlock, allBlocksMap, curRow, rowByItemKey, fieldCodeByKey, nullStrategy, depth + 1);
                return switch (op) {
                    case "+" -> {
                        // C10 已确认：普通加减未填来源按 0 参与运算（若两侧皆空仍按 0 或可配置）
                        if (l == null && r == null) yield null;
                        yield (l == null ? BigDecimal.ZERO : l).add(r == null ? BigDecimal.ZERO : r);
                    }
                    case "-" -> {
                        if (l == null && r == null) yield null;
                        yield (l == null ? BigDecimal.ZERO : l).subtract(r == null ? BigDecimal.ZERO : r);
                    }
                    case "*" -> {
                        // Q07 规则级空值开关（默认 NULL，表4-14 缺值为空）
                        if (l == null || r == null) {
                            String mulNull = String.valueOf(nullStrategy.getOrDefault("mulNull", "NULL"));
                            if ("ZERO".equalsIgnoreCase(mulNull)) {
                                yield (l == null ? BigDecimal.ZERO : l).multiply(r == null ? BigDecimal.ZERO : r);
                            }
                            yield null;
                        }
                        yield l.multiply(r);
                    }
                    case "/" -> {
                        // C10 / AT08 已确认：比例计算分子或分母未填、分母为 0 结果为空；分子正常 0 且分母非 0 结果为 0
                        if (l == null || r == null || r.compareTo(BigDecimal.ZERO) == 0) {
                            yield null;
                        }
                        yield l.divide(r, MC);
                    }
                    default -> throw new BizException("VALIDATION_ERROR", "不支持的运算符: " + op);
                };
            }
            case "FUNC": {
                String fn = String.valueOf(node.get("name")).toUpperCase();
                List<Map<String, Object>> args = (List<Map<String, Object>>) node.getOrDefault("args", List.of());
                List<BigDecimal> vals = new ArrayList<>();
                for (Map<String, Object> a : args) {
                    vals.add(evalAst(a, cache, curBlock, allBlocksMap, curRow, rowByItemKey, fieldCodeByKey, nullStrategy, depth + 1));
                }
                return switch (fn) {
                    case "ABS" -> vals.isEmpty() || vals.get(0) == null ? null : vals.get(0).abs();
                    case "ROUND" -> {
                        if (vals.isEmpty() || vals.get(0) == null) yield null;
                        int sc = vals.size() > 1 && vals.get(1) != null ? vals.get(1).intValue() : 2;
                        if (sc < MIN_ROUND_SCALE || sc > MAX_ROUND_SCALE) {
                            throw new BizException("VALIDATION_ERROR", "ROUND 小数位超出允许范围 [" + MIN_ROUND_SCALE + ", " + MAX_ROUND_SCALE + "]: " + sc);
                        }
                        yield vals.get(0).setScale(sc, RoundingMode.HALF_UP);
                    }
                    case "MAX" -> vals.stream().filter(Objects::nonNull).max(BigDecimal::compareTo).orElse(null);
                    case "MIN" -> vals.stream().filter(Objects::nonNull).min(BigDecimal::compareTo).orElse(null);
                    default -> throw new BizException("VALIDATION_ERROR", "未登记的计算函数: " + fn);
                };
            }
            default:
                throw new BizException("VALIDATION_ERROR", "不支持的表达式节点类型: " + type);
        }
    }

    /**
     * 按本模板内跨块依赖（同时覆盖 EXPR_TEXT.sources 与 AST FIELD_REF/BIN_OP/FUNC 节点）对数据块做拓扑排序，确保被依赖块先计算。
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> topoOrderBlocks(List<Map<String, Object>> blocks) {
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        Map<String, Set<String>> deps = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            byKey.put(bk, b);
            Set<String> d = new LinkedHashSet<>();
            for (Map<String, Object> r : (List<Map<String, Object>>) b.getOrDefault("rules", List.of())) {
                if (!"CALC".equals(r.get("rulePurpose"))) continue;
                collectCrossBlockDeps((Map<String, Object>) r.get("expression"), bk, d);
            }
            deps.put(bk, d);
        }
        List<Map<String, Object>> ordered = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        Set<String> visiting = new HashSet<>();
        for (String bk : byKey.keySet()) {
            visitBlockTopo(bk, byKey, deps, visited, visiting, ordered);
        }
        return ordered;
    }

    @SuppressWarnings("unchecked")
    private void collectCrossBlockDeps(Map<String, Object> expr, String selfBlockKey, Set<String> out) {
        if (expr == null) return;
        String type = String.valueOf(expr.getOrDefault("type", ""));
        if ("EXPR_TEXT".equals(type) && expr.get("sources") instanceof List<?> srcs) {
            for (Object sObj : srcs) {
                if (sObj instanceof Map<?, ?> sm && "OTHER_BLOCK".equals(sm.get("sourceKind")) && sm.get("sourceBlockKey") != null) {
                    String depBk = sm.get("sourceBlockKey").toString();
                    if (!depBk.isBlank() && !depBk.equals(selfBlockKey)) out.add(depBk);
                }
            }
        } else if ("FIELD_REF".equals(type) && expr.get("blockKey") != null) {
            String depBk = expr.get("blockKey").toString();
            if (!depBk.isBlank() && !depBk.equals(selfBlockKey)) out.add(depBk);
        } else if ("BIN_OP".equals(type)) {
            collectCrossBlockDeps((Map<String, Object>) expr.get("left"), selfBlockKey, out);
            collectCrossBlockDeps((Map<String, Object>) expr.get("right"), selfBlockKey, out);
        } else if ("FUNC".equals(type) && expr.get("args") instanceof List<?> args) {
            for (Object a : args) {
                if (a instanceof Map<?, ?> m) {
                    collectCrossBlockDeps((Map<String, Object>) m, selfBlockKey, out);
                }
            }
        }
    }

    /**
     * 三色 DFS 遍历数据块依赖图：{@code visiting} 表示当前递归栈中的灰节点，再次命中即存在跨块循环依赖，
     * 直接抛出 {@code CIRCULAR_DEPENDENCY}（AT08）；{@code visited} 表示已完成拓扑输出的白/黑节点。
     */
    private void visitBlockTopo(String bk, Map<String, Map<String, Object>> byKey, Map<String, Set<String>> deps,
                                Set<String> visited, Set<String> visiting, List<Map<String, Object>> ordered) {
        if (visiting.contains(bk)) {
            throw new BizException("CIRCULAR_DEPENDENCY", "模板数据块间存在循环依赖，无法执行计算: " + bk);
        }
        if (visited.contains(bk) || !byKey.containsKey(bk)) return;
        visiting.add(bk);
        for (String dep : deps.getOrDefault(bk, Set.of())) {
            visitBlockTopo(dep, byKey, deps, visited, visiting, ordered);
        }
        visiting.remove(bk);
        visited.add(bk);
        ordered.add(byKey.get(bk));
    }

    /**
     * 统一聚合来源记录集（支持当前块 / 本表其他数据块 / 外部已发布模板），解析稳定 fieldKey，支持 SINGLE / SUM / COUNT。
     */
    @SuppressWarnings("unchecked")
    private BigDecimal aggregateSourceRows(Collection<Map<String, Object>> rows, Map<String, Object> blockDef,
                                           String fieldKey, String fieldCode, List<String> itemKeys,
                                           List<Map<String, Object>> fieldFilters, String aggMode,
                                           Map<String, Object> nullStrategy, String alias) {
        String effCode = fieldCode;
        if (fieldKey != null && !fieldKey.isBlank() && blockDef != null) {
            for (Map<String, Object> f : (List<Map<String, Object>>) blockDef.getOrDefault("fields", List.of())) {
                if (fieldKey.equals(String.valueOf(f.get("fieldKey")))) {
                    effCode = String.valueOf(f.get("fieldCode"));
                    break;
                }
            }
        }
        List<BigDecimal> matchedValues = new ArrayList<>();
        int matchedRowCount = 0;
        for (Map<String, Object> row : rows) {
            if (itemKeys != null && !itemKeys.isEmpty()) {
                String ik = row.get("itemKey") != null ? row.get("itemKey").toString() : "";
                if (!itemKeys.contains(ik)) continue;
            }
            Map<String, Object> vals = (Map<String, Object>) row.getOrDefault("values", Map.of());
            if (fieldFilters != null && !fieldFilters.isEmpty() && !matchesFieldFilters(vals, fieldFilters)) continue;
            matchedRowCount++;
            matchedValues.add(DecimalUtils.parse(vals.get(effCode)));
        }
        String mode = aggMode != null ? aggMode.toUpperCase() : "SUM";
        if ("COUNT".equals(mode)) {
            return BigDecimal.valueOf(matchedRowCount);
        }
        if ("SINGLE".equals(mode)) {
            if (matchedRowCount > 1) {
                throw new BizException("DUPLICATE_KEY", "来源变量 [" + alias + "] 单值取值匹配到 " + matchedRowCount + " 条记录，请补充筛选条件或改用求和(SUM)");
            }
            return matchedValues.isEmpty() ? null : matchedValues.get(0);
        }
        List<BigDecimal> nonNulls = matchedValues.stream().filter(Objects::nonNull).toList();
        if (nonNulls.isEmpty()) {
            return "ZERO".equalsIgnoreCase(String.valueOf(nullStrategy.getOrDefault("sumEmpty", "NULL"))) ? BigDecimal.ZERO : null;
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal b : nonNulls) sum = sum.add(b);
        return sum;
    }

    private boolean matchesFieldFilters(Map<String, Object> row, List<Map<String, Object>> filters) {
        for (Map<String, Object> f : filters) {
            String col = f.get("fieldCode") != null ? f.get("fieldCode").toString() : "";
            if (col.isBlank()) continue;
            String op = f.get("op") != null ? f.get("op").toString().toUpperCase() : "EQ";
            Object expected = f.get("value");
            Object actual = row.get(col);
            String actualStr = actual == null ? null : actual.toString().trim();
            switch (op) {
                case "IS_EMPTY" -> {
                    if (actualStr != null && !actualStr.isEmpty()) return false;
                }
                case "NOT_EMPTY" -> {
                    if (actualStr == null || actualStr.isEmpty()) return false;
                }
                case "EQ" -> {
                    if (!Objects.equals(actualStr, expected == null ? null : expected.toString().trim())) return false;
                }
                case "NEQ" -> {
                    if (Objects.equals(actualStr, expected == null ? null : expected.toString().trim())) return false;
                }
                case "IN", "NOT_IN" -> {
                    List<String> list = expected instanceof List<?> l
                            ? l.stream().map(x -> x == null ? "" : x.toString().trim()).toList()
                            : (expected == null ? List.of() : Arrays.stream(expected.toString().split("[,，]")).map(String::trim).filter(s -> !s.isEmpty()).toList());
                    boolean hit = actualStr != null && list.contains(actualStr);
                    if ("IN".equals(op) && !hit) return false;
                    if ("NOT_IN".equals(op) && hit) return false;
                }
                case "GT", "GTE", "LT", "LTE" -> {
                    BigDecimal a = DecimalUtils.parse(actual);
                    BigDecimal e = DecimalUtils.parse(expected);
                    if (a == null || e == null) return false;
                    int cmp = a.compareTo(e);
                    if ("GT".equals(op) && cmp <= 0) return false;
                    if ("GTE".equals(op) && cmp < 0) return false;
                    if ("LT".equals(op) && cmp >= 0) return false;
                    if ("LTE".equals(op) && cmp > 0) return false;
                }
            }
        }
        return true;
    }

    /**
     * 递归下降解析四则受限表达式（支持变量、数字、括号与 + - * /，严格遵循规则空值策略，限制最大嵌套深度并拦截非法尾部字符）。
     */
    private BigDecimal evalSimpleExpr(String expr, Map<String, BigDecimal> env, Map<String, Object> nullStrategy) {
        int[] pos = {0};
        BigDecimal result = parseAddSub(expr, pos, env, nullStrategy, 0);
        skipWs(expr, pos);
        if (pos[0] < expr.length()) {
            throw new BizException("VALIDATION_ERROR", "公式表达式包含无法识别的字符: " + expr.substring(pos[0]));
        }
        return result;
    }

    private BigDecimal parseAddSub(String s, int[] pos, Map<String, BigDecimal> env, Map<String, Object> ns, int depth) {
        if (depth > MAX_EXPR_DEPTH) {
            throw new BizException("VALIDATION_ERROR", "公式表达式嵌套深度超过上限(" + MAX_EXPR_DEPTH + ")");
        }
        BigDecimal left = parseMulDiv(s, pos, env, ns, depth);
        while (true) {
            skipWs(s, pos);
            if (pos[0] >= s.length()) break;
            char c = s.charAt(pos[0]);
            if (c != '+' && c != '-') break;
            pos[0]++;
            BigDecimal right = parseMulDiv(s, pos, env, ns, depth);
            if (left == null && right == null) left = null;
            else if (c == '+') left = (left == null ? BigDecimal.ZERO : left).add(right == null ? BigDecimal.ZERO : right);
            else left = (left == null ? BigDecimal.ZERO : left).subtract(right == null ? BigDecimal.ZERO : right);
        }
        return left;
    }

    private BigDecimal parseMulDiv(String s, int[] pos, Map<String, BigDecimal> env, Map<String, Object> ns, int depth) {
        BigDecimal left = parsePrimary(s, pos, env, ns, depth);
        while (true) {
            skipWs(s, pos);
            if (pos[0] >= s.length()) break;
            char c = s.charAt(pos[0]);
            if (c != '*' && c != '/') break;
            pos[0]++;
            BigDecimal right = parsePrimary(s, pos, env, ns, depth);
            if (c == '*') {
                if (left == null || right == null) {
                    left = "ZERO".equalsIgnoreCase(String.valueOf(ns.getOrDefault("mulNull", "NULL")))
                            ? (left == null ? BigDecimal.ZERO : left).multiply(right == null ? BigDecimal.ZERO : right) : null;
                } else {
                    left = left.multiply(right);
                }
            } else {
                if (left == null || right == null || right.compareTo(BigDecimal.ZERO) == 0) left = null;
                else left = left.divide(right, MC);
            }
        }
        return left;
    }

    private BigDecimal parsePrimary(String s, int[] pos, Map<String, BigDecimal> env, Map<String, Object> ns, int depth) {
        if (depth > MAX_EXPR_DEPTH) {
            throw new BizException("VALIDATION_ERROR", "公式表达式嵌套深度超过上限(" + MAX_EXPR_DEPTH + ")");
        }
        skipWs(s, pos);
        if (pos[0] >= s.length()) return null;
        char c = s.charAt(pos[0]);
        if (c == '(') {
            pos[0]++;
            BigDecimal v = parseAddSub(s, pos, env, ns, depth + 1);
            skipWs(s, pos);
            if (pos[0] < s.length() && s.charAt(pos[0]) == ')') {
                pos[0]++;
            } else {
                throw new BizException("VALIDATION_ERROR", "公式表达式缺少匹配的右括号 ')'");
            }
            return v;
        }
        if (c == '-' || c == '+') {
            pos[0]++;
            BigDecimal v = parsePrimary(s, pos, env, ns, depth + 1);
            return (v != null && c == '-') ? v.negate() : v;
        }
        if (Character.isDigit(c) || c == '.') {
            int start = pos[0];
            while (pos[0] < s.length() && (Character.isDigit(s.charAt(pos[0])) || s.charAt(pos[0]) == '.')) pos[0]++;
            return DecimalUtils.parse(s.substring(start, pos[0]));
        }
        int start = pos[0];
        while (pos[0] < s.length() && (Character.isLetterOrDigit(s.charAt(pos[0])) || s.charAt(pos[0]) == '_')) pos[0]++;
        if (pos[0] == start) {
            throw new BizException("VALIDATION_ERROR", "公式表达式包含非法字符: '" + c + "'");
        }
        String ident = s.substring(start, pos[0]);
        return env.get(ident);
    }

    private void skipWs(String s, int[] pos) {
        while (pos[0] < s.length() && Character.isWhitespace(s.charAt(pos[0]))) pos[0]++;
    }
}
