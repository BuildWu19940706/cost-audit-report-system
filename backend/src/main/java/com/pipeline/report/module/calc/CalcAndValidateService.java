package com.pipeline.report.module.calc;

import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.common.*;
import com.pipeline.report.module.approval.ApprovalService;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.task.PeriodResolver;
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
    private static final int MAX_PREVIEW_ROWS = 2000;
    private static final int MIN_ROUND_SCALE = -6;
    private static final int MAX_ROUND_SCALE = 18;

    private final JdbcTemplate jdbcTemplate;
    private final WriteGuardService writeGuard;
    private final TemplateService templateService;
    private final MaterialFillService fillService;
    private final OrgAdapter orgAdapter;
    private final ApprovalService approvalService;
    private final PeriodResolver periodResolver;

    /**
     * 执行本表/跨行/同单位跨表公式计算（C01～C13 / AT04～AT09）。
     * @param phaseFilter 可选：为空执行全部计算规则；跨单位汇总后传 "RECALCULATE" 仅执行汇总后重算规则。
     */
    @Transactional
    public Map<String, Object> executeCalculate(Long relUnitGid, String blockKey, String periodKey,
                                                String phaseFilter, boolean forceOverwriteManual) {
        return executeCalculate(relUnitGid, blockKey, periodKey, phaseFilter, forceOverwriteManual, null);
    }

    /**
     * 执行本表/跨行/跨块/跨单位公式计算（C01～C13 / AT04～AT09 / AT75～AT76）。
     *
     * @param relUnitGid           目标资料实例主键
     * @param blockKey             指定数据块标识；为空时按块间依赖拓扑顺序执行整表计算
     * @param periodKey            期间键（为空时默认 {@code TASK_PERIOD}）
     * @param phaseFilter          汇总阶段过滤（如 {@code RECALCULATE}）；为空执行全部计算规则
     * @param forceOverwriteManual 是否强制覆盖人工调整单元格
     * @param expectedDataRev      可选乐观锁版本号
     * @return 执行统计、最新修订号及方案 A 实时穿透涉及的未审核下级清单
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> executeCalculate(Long relUnitGid, String blockKey, String periodKey,
                                                String phaseFilter, boolean forceOverwriteManual, Integer expectedDataRev) {
        WriteGuardService.InstanceContext ctx = writeGuard.requireWritable(relUnitGid, "REPORT_FILL", expectedDataRev, null);
        Map<String, Object> tmplDef = templateService.getVersionDetail(ctx.getTmplVersionGid());
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        PeriodResolver.MaterialPeriod periodContext = periodResolver.resolve(relUnitGid);
        String effPeriod = periodResolver.normalize(periodContext, periodKey, false);
        CalcContextCache cache = new CalcContextCache(ctx, effPeriod);

        // CR-010 K21：拓扑节点扩为“块 × 期间”，跨期引用同样检出环（先于块级排序，优先给出期间定位）
        validateCrossPeriodCycles(blocks, periodResolver.allowedPeriods(periodContext));
        List<Map<String, Object>> targetBlocks = resolveTargetBlocks(blocks, blockKey, phaseFilter);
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
                fillService.saveGeneratedBlockData(relUnitGid, bk, saveReq);
                cache.invalidate(relUnitGid, bk);
                anyChanged = true;
            }
            if (!cache.lineage.isEmpty()) {
                persistBlockLineage(relUnitGid, bk, effPeriod, cache.lineage.values());
            }
        }

        WriteGuardService.InstanceContext after = writeGuard.loadContext(relUnitGid);
        Map<String, Object> ret = new LinkedHashMap<>();
        ret.put("relUnitGid", relUnitGid);
        ret.put("evaluatedRules", evaluatedRules);
        ret.put("updatedCells", updatedCells);
        ret.put("changed", anyChanged);
        ret.put("dataRev", after.getDataRev());
        ret.put("unverifiedChildCount", cache.unverifiedChildren.size());
        ret.put("unverifiedChildren", cache.unverifiedChildrenList());
        return ret;
    }

    /** 把本次计算引用的来源期间修订写入块状态 lineage（CR-010 K20），不递增 DATA_REV。 */
    @SuppressWarnings("unchecked")
    private void persistBlockLineage(Long relUnitGid, String blockKey, String periodKey, Collection<Map<String, Object>> refs) {
        List<String> locked = jdbcTemplate.queryForList(
                "SELECT BLOCK_STATE_JSON FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ? FOR UPDATE",
                String.class, relUnitGid);
        Map<String, Object> allStates = new LinkedHashMap<>(
                locked.isEmpty() ? Map.of() : JsonUtils.parseMap(locked.get(0)));
        PeriodResolver.MaterialPeriod mp = periodResolver.resolve(relUnitGid);
        String defaultPeriod = periodResolver.defaultPeriod(mp);
        Map<String, Object> bs = new LinkedHashMap<>(
                (Map<String, Object>) PeriodResolver.readBlockState(allStates, blockKey, periodKey, defaultPeriod));
        bs.put("lineage", new ArrayList<>(refs));
        PeriodResolver.writeBlockState(allStates, blockKey, periodKey, bs, defaultPeriod);
        jdbcTemplate.update(
                "UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE REL_UNIT_GID = ?",
                JsonUtils.toJson(allStates), Timestamp.from(Instant.now()), UserContext.require().getUsername(), relUnitGid);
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
        // C08/AT08：单条规则同样可能是自引用（目标字段作为自身来源），不能因规则数量少而跳过自环检测
        if (rules.isEmpty()) return rules;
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
        // CR-010 K12：整表校验遍历资料全部合法期间（整期仅末年，分份全部年份）
        PeriodResolver.MaterialPeriod periodContext = periodResolver.resolve(relUnitGid);
        List<String> periods = periodResolver.allowedPeriods(periodContext);
        String defaultPeriod = periodResolver.defaultPeriod(periodContext);
        CalcContextCache cache = null;

        Map<String, Map<String, Object>> allBlocksMap = new LinkedHashMap<>();
        for (Map<String, Object> ab : blocks) {
            allBlocksMap.put(String.valueOf(ab.get("blockKey")), ab);
        }
        List<ValidationIssue> allIssues = new ArrayList<>();
        Map<String, Object> blockStates = new LinkedHashMap<>(ctx.getBlockState());

        for (String effPeriod : periods) {
        cache = new CalcContextCache(ctx, effPeriod);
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
                    String fc = String.valueOf(fieldCodeByKey.getOrDefault(fk, target.getOrDefault("fieldCode", fk)));
                    List<Map<String, Object>> checkRows = ("DIMENSION".equals(tableType) && !"*".equals(ik))
                            ? (rowByItemKey.containsKey(ik) ? List.of(rowByItemKey.get(ik)) : List.of())
                            : rows;
                    String exprText = expr != null && expr.get("text") != null ? expr.get("text").toString() : "";
                    for (Map<String, Object> row : checkRows) {
                        BigDecimal actual = DecimalUtils.parse(((Map<String, Object>) row.getOrDefault("values", Map.of())).get(fc));
                        List<Map<String, Object>> sourceTraces = new ArrayList<>();
                        // VALIDATE 口径：保留含本行，AT77/78 期望值不得变化（CR-006 4.2）
                        BigDecimal expected = evalAst(expr, cache, block, allBlocksMap, row, rowByItemKey, fieldCodeByKey, nullStrategy, 0, sourceTraces, false);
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
                                    .compId(ctx.getSourceCompId())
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
                    long srcRel = ((Number) ref.get("sourceRelUnitGid")).longValue();
                    Integer curRev = jdbcTemplate.queryForObject(
                            "SELECT DATA_REV FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?", Integer.class, srcRel);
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
            bs.put("validatedDataRev", ctx.getDataRev());
            bs.put("issueCount", blockIssues.size());
            PeriodResolver.writeBlockState(blockStates, bk, effPeriod, bs, defaultPeriod);
        }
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
                List<String> validationKeys = List.of("validatedDataRev", "validationStatus", "blockingCount", "warningCount");
                for (Map.Entry<String, Object> entry : blockStates.entrySet()) {
                    if (entry.getValue() instanceof Map<?, ?> computedBs) {
                        // 以计算态为底，保留最新并发写入的非校验字段（completeness/dependencyStale/fillStatus）
                        Map<String, Object> mergedBs = new LinkedHashMap<>((Map<String, Object>) computedBs);
                        if (latestStates.get(entry.getKey()) instanceof Map<?, ?> curBs) {
                            for (Map.Entry<?, ?> cur : curBs.entrySet()) {
                                if (!validationKeys.contains(String.valueOf(cur.getKey()))) {
                                    mergedBs.put(String.valueOf(cur.getKey()), cur.getValue());
                                }
                            }
                        }
                        for (String key : validationKeys) {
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

        Map<String, Object> valRet = new LinkedHashMap<>();
        valRet.put("relUnitGid", relUnitGid);
        valRet.put("dataRev", ctx.getDataRev());
        valRet.put("passed", passed);
        valRet.put("persisted", persisted);
        valRet.put("blockStates", blockStates);
        valRet.put("blockingCount", blockingCount);
        valRet.put("issueCount", allIssues.size());
        valRet.put("issues", allIssues);
        valRet.put("unverifiedChildCount", cache.unverifiedChildren.size());
        valRet.put("unverifiedChildren", cache.unverifiedChildrenList());
        return valRet;
    }

    private boolean isBlockingSeverity(String severity) {
        if (severity == null) return false;
        String s = severity.trim().toUpperCase();
        return "BLOCKING".equals(s) || "ERROR".equals(s);
    }

    private record BlockRowsKey(long relGid, String blockKey, String periodKey) {}
    private record ExternalSource(long relGid, Map<String, Object> definition, boolean noBusiness) {}
    private record ExternalBinding(long sourceIndexGid, long latestVerGid, String prjName, Map<String, Object> definition) {}
    private record ScopedInstance(long relGid, String compId, String compName, long tmplVersionGid, boolean noBusiness, boolean qualified) {}
    private record AggResult(BigDecimal value, int matchedRowCount) {}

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

    /** 每次计算或校验独享同一任务、单位、版本和期间的来源快照。 */
    @RequiredArgsConstructor
    private class CalcContextCache {
        private final WriteGuardService.InstanceContext ctx;
        private final String periodKey;
        private final Map<BlockRowsKey, List<Map<String, Object>>> blockRows = new HashMap<>();
        private final Map<BlockRowsKey, List<Map<String, Object>>> savedRows = new HashMap<>();
        private final Map<Long, ExternalSource> externalSources = new HashMap<>();
        private final Map<Long, ExternalBinding> externalBindings = new HashMap<>();
        private final Map<Long, Long> sourceInstances = new HashMap<>();
        private final Map<String, String> unverifiedChildren = new LinkedHashMap<>();
        private final Map<String, Map<String, Object>> lineage = new LinkedHashMap<>();
        private List<OrgAdapter.OrgNode> subtreeCache;

        /** 记录来源期间修订，供 LINEAGE_JSON（块状态内）新鲜度比对（CR-010 K20）。 */
        void recordLineage(long sourceRelGid, String blockKey, String sourcePeriod) {
            Integer rev = jdbcTemplate.queryForObject(
                    "SELECT DATA_REV FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?", Integer.class, sourceRelGid);
            Map<String, Object> ref = new LinkedHashMap<>();
            ref.put("sourceRelUnitGid", sourceRelGid);
            ref.put("blockKey", blockKey);
            ref.put("periodKey", sourcePeriod);
            ref.put("dataRev", rev == null ? 0 : rev);
            lineage.put(sourceRelGid + "|" + blockKey + "|" + sourcePeriod, ref);
        }

        List<Map<String, Object>> unverifiedChildrenList() {
            List<Map<String, Object>> list = new ArrayList<>();
            unverifiedChildren.forEach((cid, cname) -> list.add(Map.of("compId", cid, "compName", cname)));
            return list;
        }

        List<OrgAdapter.OrgNode> subtree() {
            if (subtreeCache == null) {
                subtreeCache = orgAdapter.listSelfAndDescendants(ctx.getSourceCompId());
            }
            return subtreeCache;
        }

        // @feature calc-validate @rule AT75
        List<String> resolveTargetCompIds(String orgScope) {
            String scope = orgScope == null || orgScope.isBlank() ? "SELF" : orgScope.trim().toUpperCase(Locale.ROOT);
            if ("SELF".equals(scope)) {
                return List.of(ctx.getSourceCompId());
            }
            List<OrgAdapter.OrgNode> nodes = subtree();
            if ("SELF_AND_DESCENDANTS".equals(scope)) {
                return nodes.stream().map(OrgAdapter.OrgNode::getCompId).toList();
            }
            if ("DIRECT_CHILDREN".equals(scope)) {
                // 严格按组织树物理直属下一级，不跳级穿透
                return nodes.stream()
                        .filter(n -> ctx.getSourceCompId().equals(n.getParentCompId()))
                        .map(OrgAdapter.OrgNode::getCompId)
                        .toList();
            }
            if ("LEAF_DESCENDANTS".equals(scope)) {
                Set<String> parentIds = new HashSet<>();
                for (OrgAdapter.OrgNode n : nodes) {
                    if (n.getParentCompId() != null) parentIds.add(n.getParentCompId());
                }
                List<String> leaves = nodes.stream()
                        .filter(n -> !parentIds.contains(n.getCompId()))
                        .map(OrgAdapter.OrgNode::getCompId)
                        .toList();
                return leaves.isEmpty() ? List.of(ctx.getSourceCompId()) : leaves;
            }
            return List.of(ctx.getSourceCompId());
        }

        ExternalBinding loadExternalBinding(long extTmplGid, String extTmplName) {
            return externalBindings.computeIfAbsent(extTmplGid, gid -> {
                List<Map<String, Object>> boundRows = jdbcTemplate.queryForList(
                        "SELECT b.SOURCE_INDEX_GID, b.TMPL_VERSION_GID, idx.PRJ_NAME " +
                        "FROM OOS_PC_RPT_TASK_BINDING b " +
                        "JOIN OOS_PC_RPT_TMPL_VERSION v ON b.TMPL_VERSION_GID = v.TMPL_VERSION_GID " +
                        "LEFT JOIN OOS_PC_SOURCE_INDEX idx ON b.SOURCE_INDEX_GID = idx.SOURCE_INDEX_GID " +
                        "WHERE b.TASK_GID = ? AND v.TMPL_GID = ?",
                        ctx.getTaskGid(), gid);
                if (boundRows.isEmpty()) {
                    throw new BizException("CONFIG_REQUIRED", "来源外部表 [" + extTmplName + "] 尚未在当前监审任务中配置报送");
                }
                if (boundRows.size() > 1) {
                    throw new BizException("DUPLICATE_KEY", "来源外部表 [" + extTmplName + "] 在当前任务中被多张资料重复绑定，存在取数多义性");
                }
                long srcIdxGid = ((Number) boundRows.get(0).get("SOURCE_INDEX_GID")).longValue();
                long verGid = ((Number) boundRows.get(0).get("TMPL_VERSION_GID")).longValue();
                String prjName = boundRows.get(0).get("PRJ_NAME") != null ? boundRows.get(0).get("PRJ_NAME").toString() : extTmplName;
                return new ExternalBinding(srcIdxGid, verGid, prjName, templateService.getVersionDetail(verGid));
            });
        }

        List<ScopedInstance> resolveScopedInstances(long sourceIndexGid, String orgScope) {
            List<String> targetComps = resolveTargetCompIds(orgScope);
            if (targetComps.isEmpty()) return List.of();
            Map<String, String> nameMap = new HashMap<>();
            for (OrgAdapter.OrgNode n : subtree()) {
                nameMap.put(n.getCompId(), n.getCompName());
            }
            String inPh = String.join(",", Collections.nCopies(targetComps.size(), "?"));
            List<Object> args = new ArrayList<>();
            args.add(ctx.getTaskGid());
            args.add(ctx.getDataVersionGid());
            args.add(sourceIndexGid);
            args.addAll(targetComps);
            record RawScoped(long relId, String compId, String compName, ApprovalService.QualificationContext qCtx) {}
            List<RawScoped> rawList = new ArrayList<>();
            jdbcTemplate.query(
                    "SELECT u.REL_UNIT_GID, u.SOURCE_COMP_ID, u.TMPL_VERSION_GID, u.BINDING_REV, u.DATA_REV, " +
                    "u.CURRENT_ROUND_GID, COALESCE(u.BUSINESS_STATE, 'HAS_DATA') AS BUSINESS_STATE, u.BLOCK_STATE_JSON, " +
                    "COALESCE(r.PROCESS_NODE, 'DRAFT') AS PROCESS_NODE, r.ROUND_STATE " +
                    "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                    "LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON u.CURRENT_ROUND_GID = r.ROUND_GID " +
                    "WHERE u.TASK_GID = ? AND u.DATA_VERSION_GID = ? AND u.SOURCE_INDEX_GID = ? " +
                    "AND u.SOURCE_COMP_ID IN (" + inPh + ") ORDER BY u.SOURCE_COMP_ID",
                    rs -> {
                        ApprovalService.QualificationContext qCtx = ApprovalService.QualificationContext.read(rs);
                        String cid = rs.getString("SOURCE_COMP_ID");
                        rawList.add(new RawScoped(qCtx.relUnitGid(), cid, nameMap.getOrDefault(cid, cid), qCtx));
                    }, args.toArray());
            // 统一复用 ApprovalService 派生真实取数资格，避免硬编码节点名导致已通过管理复核的 LEGAL_FILL 下级被误报未审核
            Map<Long, ApprovalService.QualificationResult> qualMap = rawList.isEmpty()
                    ? Map.of()
                    : approvalService.evaluateQualifications(rawList.stream().map(RawScoped::qCtx).toList());
            List<ScopedInstance> result = new ArrayList<>(rawList.size());
            for (RawScoped raw : rawList) {
                boolean noBiz = "NO_BUSINESS".equals(raw.qCtx().businessState());
                ApprovalService.QualificationResult qr = qualMap.get(raw.relId());
                boolean qualified = qr != null && qr.isQualified();
                if (!raw.compId().equals(ctx.getSourceCompId()) && !noBiz && !qualified) {
                    unverifiedChildren.put(raw.compId(), raw.compName());
                }
                result.add(new ScopedInstance(raw.relId(), raw.compId(), raw.compName(), raw.qCtx().tmplVersionGid(), noBiz, qualified));
            }
            return result;
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows(long relGid, Map<String, Object> block) {
            return rows(relGid, block, periodKey);
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows(long relGid, Map<String, Object> block, String readPeriod) {
            BlockRowsKey key = new BlockRowsKey(relGid, String.valueOf(block.get("blockKey")), readPeriod);
            return blockRows.computeIfAbsent(key, k -> (List<Map<String, Object>>)
                    fillService.loadBlockRows(relGid, block, readPeriod, 1, 50000).get("rows"));
        }

        /**
         * 按来源相对周期解析读取期间（CR-010 K18/K19）。
         * CURRENT 为当前期间；LAST/FIRST/OFFSET:n 相对当前期间在来源资料合法集合中的位置；
         * ALL 返回全部合法期间，仅允许 SUM/COUNT。来源为整期而当前非末年时返回当前期间以读取空值（K17）。
         */
        List<String> sourcePeriods(long sourceRelGid, String mode) {
            PeriodResolver.MaterialPeriod sourcePeriod = periodResolver.resolve(sourceRelGid);
            List<String> allowed = periodResolver.allowedPeriods(sourcePeriod);
            return PeriodResolver.resolveRelativePeriods(allowed, periodKey, mode);
        }

        /**
         * CR-010 K17/K18：相对周期与全周期仅允许“整期资料引用分份来源”；
         * 分份→分份、分份→整期严格同期间。
         */
        void requireRelativePeriodAllowed(long sourceRelGid, String mode) {
            if (mode == null || mode.isBlank() || "CURRENT".equalsIgnoreCase(mode.trim())) return;
            PeriodResolver.MaterialPeriod target = periodResolver.resolve(ctx.getRelUnitGid());
            PeriodResolver.MaterialPeriod source = periodResolver.resolve(sourceRelGid);
            if (target.split() || !source.split()) {
                throw new BizException("VALIDATION_ERROR",
                        "来源期间 [" + mode + "] 仅允许整期资料引用分份来源；分份资料之间及分份引用整期必须同期间");
            }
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
                    }, key.relGid(), key.blockKey(), key.periodKey());
            jdbcTemplate.query(
                    "SELECT RECORD_KEY, DATA_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                    rs -> {
                        Map<String, Object> r = JsonUtils.parseMap(rs.getString("DATA_JSON"));
                        r.put("__recordKey", rs.getString("RECORD_KEY"));
                        candidateRows.add(r);
                    }, key.relGid(), key.blockKey(), key.periodKey());
            return candidateRows;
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

        void invalidate(long relGid, String blockKey) {
            BlockRowsKey key = new BlockRowsKey(relGid, blockKey, periodKey);
            blockRows.remove(key);
            savedRows.remove(key);
        }
    }

    /**
     * 判断聚合源行是否为当前求值行，供 CALC 纵向汇总剔除本行使用。
     * 维度块按 {@code itemKey} 对齐，明细块按 {@code recordKey} 对齐。
     */
    // @feature calc-validate @rule C11
    private boolean isCurrentRow(Map<String, Object> row, Map<String, Object> curRow) {
        if (row == null || curRow == null) return false;
        Object curItemKey = curRow.get("itemKey");
        if (curItemKey != null) {
            Object itemKey = row.get("itemKey");
            return itemKey != null && curItemKey.toString().equals(itemKey.toString());
        }
        Object curRecordKey = curRow.get("recordKey");
        if (curRecordKey != null) {
            Object recordKey = row.get("recordKey");
            return recordKey != null && curRecordKey.toString().equals(recordKey.toString());
        }
        return row == curRow;
    }

    /**
     * 统一求值公式 AST 节点，支持 7 类节点：{@code CONST}、{@code EXPR_TEXT}、{@code FIELD_REF}、
     * {@code BIN_OP}、{@code AGG_RANGE}、{@code CROSS_TABLE} 与 {@code FUNC}（ABS/ROUND/MAX/MIN）。
     * <p>
     * 空值策略：加减按 0 参与（双侧皆空同样得 0），乘法按 {@code nullStrategy.mulNull}（默认 NULL，配 ZERO 按 0），
     * 除零或引用外部 {@code NO_BUSINESS} 表统一返回 {@code null}；非数值文本按块/字段定位报错且不补 0；
     * 强制校验递归深度与 ROUND 小数位上限。
     */
    @SuppressWarnings("unchecked")
    private BigDecimal evalAst(Map<String, Object> node, CalcContextCache cache,
                               Map<String, Object> curBlock, Map<String, Map<String, Object>> allBlocksMap,
                               Map<String, Object> curRow,
                               Map<String, Map<String, Object>> rowByItemKey, Map<String, Object> fieldCodeByKey,
                               Map<String, Object> nullStrategy) {
        // CALC 口径：纵向汇总必须排除当前行，否则本行会被重复计入合计（CR-006 4.2）
        return evalAst(node, cache, curBlock, allBlocksMap, curRow, rowByItemKey, fieldCodeByKey, nullStrategy, 0, null, true);
    }

    @SuppressWarnings("unchecked")
    private BigDecimal evalAst(Map<String, Object> node, CalcContextCache cache,
                               Map<String, Object> curBlock, Map<String, Map<String, Object>> allBlocksMap,
                               Map<String, Object> curRow,
                               Map<String, Map<String, Object>> rowByItemKey, Map<String, Object> fieldCodeByKey,
                               Map<String, Object> nullStrategy, int depth, List<Map<String, Object>> sourceTraces,
                               boolean excludeCurrentRow) {
        if (node == null) return null;
        if (depth > MAX_EXPR_DEPTH) {
            throw new BizException("VALIDATION_ERROR", "公式 AST 嵌套深度超过上限(" + MAX_EXPR_DEPTH + ")");
        }
        String type = String.valueOf(node.get("type"));
        switch (type) {
            case "CONST":
                return parseNumericOrThrow(node.get("value"), "公式常量");
            case "EXPR_TEXT": {
                String exprText = node.get("text") != null ? node.get("text").toString().trim() : "";
                if (exprText.isBlank()) return null;
                Map<String, BigDecimal> env = new LinkedHashMap<>();
                Map<String, Object> rawEnv = new LinkedHashMap<>();
                Map<String, Object> curVals = (Map<String, Object>) curRow.getOrDefault("values", Map.of());
                curVals.forEach((k, v) -> {
                    rawEnv.put(k, v);
                    try {
                        env.put(k, DecimalUtils.parse(v));
                    } catch (Exception ignored) {
                        // 非数值列保留在 rawEnv 中供 IF 文本/枚举条件判断使用
                    }
                });
                if (node.get("sources") instanceof List<?> srcs) {
                    for (Object sObj : srcs) {
                        if (!(sObj instanceof Map<?, ?> sm)) continue;
                        String alias = sm.get("alias") != null ? sm.get("alias").toString().trim() : "";
                        if (alias.isBlank()) continue;
                        String srcKind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
                        String orgScope = sm.get("orgScope") != null && !sm.get("orgScope").toString().isBlank()
                                ? sm.get("orgScope").toString().trim().toUpperCase(Locale.ROOT) : "SELF";
                        String fieldCode = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : "";
                        String fieldKey = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
                        String aggMode = sm.get("aggMode") != null ? sm.get("aggMode").toString() : "SUM";
                        List<String> itemKeys = sm.get("itemKeys") instanceof List<?> l ? l.stream().map(Object::toString).toList() : List.of();
                        List<Map<String, Object>> fieldFilters = sm.get("fieldFilters") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();

                        switch (srcKind) {
                            case "CURRENT_RECORD" -> {
                                Object rawVal = curVals.get(fieldCode);
                                rawEnv.put(alias, rawVal);
                                BigDecimal numVal = null;
                                try { numVal = DecimalUtils.parse(rawVal); } catch (Exception ignored) {}
                                env.put(alias, numVal);
                                if (sourceTraces != null) {
                                    sourceTraces.add(buildSourceTrace(alias, srcKind, "SELF", null, null,
                                            String.valueOf(curBlock.get("blockKey")), String.valueOf(curBlock.get("blockName")),
                                            fieldKey, fieldCode, resolveFieldName(curBlock, fieldKey, fieldCode),
                                            "SINGLE", numVal, 1, itemKeys, fieldFilters, List.of(cache.ctx.getSourceCompId())));
                                }
                            }
                            case "RECORD_SET" -> {
                                AggResult res;
                                List<String> compIds;
                                if ("SELF".equals(orgScope)) {
                                    Collection<Map<String, Object>> curBlockRows = !rowByItemKey.isEmpty()
                                            ? rowByItemKey.values()
                                            : cache.rows(cache.ctx.getRelUnitGid(), curBlock);
                                    if (excludeCurrentRow) {
                                        // 仅 CALC 剔除本行；VALIDATE 保留含本行口径（AT77/78 期望值不得变化）
                                        curBlockRows = curBlockRows.stream()
                                                .filter(row -> !isCurrentRow(row, curRow))
                                                .toList();
                                    }
                                    res = aggregateSourceRowsWithCount(curBlockRows, curBlock, fieldKey, fieldCode, itemKeys, fieldFilters, aggMode, nullStrategy, alias);
                                    compIds = List.of(cache.ctx.getSourceCompId());
                                } else {
                                    List<ScopedInstance> insts = cache.resolveScopedInstances(cache.ctx.getSourceIndexGid(), orgScope);
                                    res = aggregateAcrossInstances(insts, curBlock, cache, fieldKey, fieldCode, itemKeys, fieldFilters, aggMode, nullStrategy, alias, cache.periodKey);
                                    compIds = insts.stream().map(ScopedInstance::compId).toList();
                                }
                                env.put(alias, res.value());
                                if (sourceTraces != null) {
                                    sourceTraces.add(buildSourceTrace(alias, srcKind, orgScope, null, null,
                                            String.valueOf(curBlock.get("blockKey")), String.valueOf(curBlock.get("blockName")),
                                            fieldKey, fieldCode, resolveFieldName(curBlock, fieldKey, fieldCode),
                                            aggMode, res.value(), res.matchedRowCount(), itemKeys, fieldFilters, compIds));
                                }
                            }
                            case "OTHER_BLOCK" -> {
                                String srcBk = sm.get("sourceBlockKey") != null ? sm.get("sourceBlockKey").toString() : "";
                                Map<String, Object> otherBlk = allBlocksMap != null ? allBlocksMap.get(srcBk) : null;
                                if (otherBlk == null) {
                                    throw new BizException("NOT_FOUND", "计算来源本表其他数据块不存在: " + srcBk);
                                }
                                String sourcePeriodMode = resolveSourcePeriodMode(sm);
                                cache.requireRelativePeriodAllowed(cache.ctx.getRelUnitGid(), sourcePeriodMode);
                                if ("ALL".equals(sourcePeriodMode) && !Set.of("SUM", "COUNT").contains(aggMode.toUpperCase(Locale.ROOT))) {
                                    throw new BizException("VALIDATION_ERROR", "来源变量 [" + alias + "] 使用全周期 ALL 时仅支持 SUM/COUNT 汇总");
                                }
                                AggResult res;
                                List<String> compIds;
                                if ("SELF".equals(orgScope)) {
                                    List<String> srcPeriods = cache.sourcePeriods(cache.ctx.getRelUnitGid(), sourcePeriodMode);
                                    res = aggregateOverPeriods(cache.ctx.getRelUnitGid(), srcPeriods, otherBlk, cache, fieldKey, fieldCode, itemKeys,
                                            fieldFilters, aggMode, nullStrategy, alias, "SELF".equals(orgScope) ? null : orgScope);
                                    compIds = List.of(cache.ctx.getSourceCompId());
                                } else {
                                    List<ScopedInstance> insts = cache.resolveScopedInstances(cache.ctx.getSourceIndexGid(), orgScope);
                                    res = aggregateOverInstancesAndPeriods(insts, otherBlk, cache, fieldKey, fieldCode, itemKeys,
                                            fieldFilters, aggMode, nullStrategy, alias, sourcePeriodMode);
                                    compIds = insts.stream().map(ScopedInstance::compId).toList();
                                }
                                env.put(alias, res.value());
                                if (sourceTraces != null) {
                                    sourceTraces.add(buildSourceTrace(alias, srcKind, orgScope, null, null,
                                            srcBk, String.valueOf(otherBlk.get("blockName")),
                                            fieldKey, fieldCode, resolveFieldName(otherBlk, fieldKey, fieldCode),
                                            aggMode, res.value(), res.matchedRowCount(), itemKeys, fieldFilters, compIds));
                                }
                            }
                            case "EXTERNAL_TEMPLATE" -> {
                                Object extIdObj = sm.get("sourceTmplGid");
                                if (extIdObj == null || extIdObj.toString().isBlank()) {
                                    throw new BizException("CONFIG_REQUIRED", "规则来源变量 [" + alias + "] 尚未配置外部模板");
                                }
                                Long extTmplGid = Long.parseLong(extIdObj.toString());
                                String extTmplName = sm.get("sourceTmplName") != null ? sm.get("sourceTmplName").toString() : String.valueOf(extTmplGid);
                                String srcBk = sm.get("sourceBlockKey") != null ? sm.get("sourceBlockKey").toString() : "";

                                AggResult res;
                                List<String> compIds;
                                Map<String, Object> extBlk;
                                String sourcePeriodMode = resolveSourcePeriodMode(sm);
                                if ("ALL".equals(sourcePeriodMode) && !Set.of("SUM", "COUNT").contains(aggMode.toUpperCase(Locale.ROOT))) {
                                    throw new BizException("VALIDATION_ERROR", "来源变量 [" + alias + "] 使用全周期 ALL 时仅支持 SUM/COUNT 汇总");
                                }
                                if ("SELF".equals(orgScope)) {
                                    ExternalSource source = cache.externalSources.computeIfAbsent(extTmplGid,
                                            gid -> cache.loadExternalSource(gid, extTmplName));
                                    cache.requireRelativePeriodAllowed(source.relGid(), sourcePeriodMode);
                                    Map<String, Object> extDef = source.definition();
                                    List<Map<String, Object>> extBlocks = (List<Map<String, Object>>) extDef.getOrDefault("blocks", List.of());
                                    extBlk = extBlocks.stream()
                                            .filter(eb -> srcBk.isBlank() || srcBk.equals(eb.get("blockKey")))
                                            .findFirst()
                                            .orElseThrow(() -> new BizException("NOT_FOUND", "外部表 [" + extTmplName + "] 缺少数据块: " + srcBk));
                                    List<String> srcPeriods = source.noBusiness()
                                            ? List.of() : cache.sourcePeriods(source.relGid(), sourcePeriodMode);
                                    res = aggregateOverPeriods(source.relGid(), srcPeriods, extBlk, cache, fieldKey, fieldCode, itemKeys,
                                            fieldFilters, aggMode, nullStrategy, alias, null);
                                    compIds = List.of(cache.ctx.getSourceCompId());
                                } else {
                                    // 跨单位穿透：本级无需拥有外部表实例，直接按任务绑定穿透下辖实例（AT75）
                                    ExternalBinding binding = cache.loadExternalBinding(extTmplGid, extTmplName);
                                    List<Map<String, Object>> extBlocks = (List<Map<String, Object>>) binding.definition().getOrDefault("blocks", List.of());
                                    extBlk = extBlocks.stream()
                                            .filter(eb -> srcBk.isBlank() || srcBk.equals(eb.get("blockKey")))
                                            .findFirst()
                                            .orElseThrow(() -> new BizException("NOT_FOUND", "外部表 [" + extTmplName + "] 缺少数据块: " + srcBk));
                                    List<ScopedInstance> insts = cache.resolveScopedInstances(binding.sourceIndexGid(), orgScope);
                                    res = aggregateOverInstancesAndPeriods(insts, extBlk, cache, fieldKey, fieldCode, itemKeys,
                                            fieldFilters, aggMode, nullStrategy, alias, sourcePeriodMode);
                                    compIds = insts.stream().map(ScopedInstance::compId).toList();
                                }
                                env.put(alias, res.value());
                                if (sourceTraces != null) {
                                    sourceTraces.add(buildSourceTrace(alias, srcKind, orgScope, extTmplGid, extTmplName,
                                            String.valueOf(extBlk.get("blockKey")), String.valueOf(extBlk.get("blockName")),
                                            fieldKey, fieldCode, resolveFieldName(extBlk, fieldKey, fieldCode),
                                            aggMode, res.value(), res.matchedRowCount(), itemKeys, fieldFilters, compIds));
                                }
                            }
                            default -> throw new BizException("VALIDATION_ERROR", "不支持的来源变量类型: " + srcKind);
                        }
                    }
                }
                return FormulaExpressionEngine.evaluateNumeric(exprText, env, rawEnv, nullStrategy);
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
                return parseNumericOrThrow(vals.get(fc),
                        "数据块 [" + curBlock.get("blockName") + "] 字段 [" + fc + "]");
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
                BlockRowsKey sourceKey = new BlockRowsKey(srcRelGid, srcBlockKey, cache.periodKey);
                List<Map<String, Object>> candidateRows = cache.savedRows.computeIfAbsent(sourceKey, cache::loadSavedRows);

                List<BigDecimal> matched = new ArrayList<>();
                for (Map<String, Object> r : candidateRows) {
                    if (!filterItemKeys.isEmpty() && !filterItemKeys.contains(String.valueOf(r.get("__itemKey")))) {
                        continue;
                    }
                    if (!matchesFieldFilters(r, fieldFilters)) continue;
                    BigDecimal v = parseNumericOrThrow(r.get(srcFieldCode), "来源字段 [" + srcFieldCode + "]");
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
                BigDecimal l = evalAst((Map<String, Object>) node.get("left"), cache, curBlock, allBlocksMap, curRow, rowByItemKey, fieldCodeByKey, nullStrategy, depth + 1, null, excludeCurrentRow);
                BigDecimal r = evalAst((Map<String, Object>) node.get("right"), cache, curBlock, allBlocksMap, curRow, rowByItemKey, fieldCodeByKey, nullStrategy, depth + 1, null, excludeCurrentRow);
                return switch (op) {
                    case "+" -> {
                        // C10 已确认：普通加减未填来源按 0 参与运算，双侧皆空同样得 0
                        yield (l == null ? BigDecimal.ZERO : l).add(r == null ? BigDecimal.ZERO : r);
                    }
                    case "-" -> {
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
                    vals.add(evalAst(a, cache, curBlock, allBlocksMap, curRow, rowByItemKey, fieldCodeByKey, nullStrategy, depth + 1, null, excludeCurrentRow));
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
     * 解析本次计算目标块。
     * <p>
     * 未指定块时按拓扑顺序整表计算；指定块时仅计算该块，
     * 但在汇总后重算阶段（{@code RECALCULATE}）扩展到依赖该块的其它块（反向依赖闭包），
     * 无关块不参与，避免汇总联动覆盖无关块的人工值（BUG-004 / H10）。
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> resolveTargetBlocks(List<Map<String, Object>> blocks, String blockKey, String phaseFilter) {
        if (blockKey == null || blockKey.isBlank()) {
            return topoOrderBlocks(blocks);
        }
        if (!"RECALCULATE".equals(phaseFilter)) {
            return blocks.stream().filter(b -> blockKey.equals(b.get("blockKey"))).toList();
        }
        Map<String, Set<String>> deps = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            Set<String> d = new LinkedHashSet<>();
            for (Map<String, Object> r : (List<Map<String, Object>>) b.getOrDefault("rules", List.of())) {
                if (!"CALC".equals(r.get("rulePurpose"))) continue;
                if (!phaseFilter.equals(r.get("aggPhase"))) continue;
                collectCrossBlockDeps((Map<String, Object>) r.get("expression"), bk, d);
            }
            deps.put(bk, d);
        }
        Set<String> scope = new LinkedHashSet<>();
        scope.add(blockKey);
        boolean grown = true;
        while (grown) {
            grown = false;
            for (Map.Entry<String, Set<String>> e : deps.entrySet()) {
                if (scope.contains(e.getKey())) continue;
                if (!Collections.disjoint(e.getValue(), scope)) {
                    scope.add(e.getKey());
                    grown = true;
                }
            }
        }
        return topoOrderBlocks(blocks).stream()
                .filter(b -> scope.contains(String.valueOf(b.get("blockKey"))))
                .toList();
    }

    /**
     * 按本模板内跨块依赖（同时覆盖 EXPR_TEXT.sources 与 AST FIELD_REF/BIN_OP/FUNC 节点）对数据块做拓扑排序，确保被依赖块先计算。
     */
    private record PeriodSourceRef(String blockKey, String sourcePeriod) {}

    /**
     * 块 × 期间拓扑环检测（CR-010 K21）。节点为 {@code blockKey@YEAR:yyyy}，
     * 每个期间的块依赖本块规则引用的其他块；相对周期先解析为具体期间，再参与环检测。
     */
    // @feature calc-validate @rule AT84
    @SuppressWarnings("unchecked")
    private void validateCrossPeriodCycles(List<Map<String, Object>> blocks, List<String> periods) {
        if (periods.isEmpty()) return;
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            byKey.put(String.valueOf(b.get("blockKey")), b);
        }
        Map<String, Set<String>> deps = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            if ("QUERY".equals(String.valueOf(b.get("tableType")))) continue;
            List<PeriodSourceRef> refs = new ArrayList<>();
            for (Map<String, Object> r : (List<Map<String, Object>>) b.getOrDefault("rules", List.of())) {
                if (!"CALC".equals(r.get("rulePurpose"))) continue;
                collectPeriodSourceRefs((Map<String, Object>) r.get("expression"), refs);
            }
            for (PeriodSourceRef ref : refs) {
                if (ref.blockKey() == null || ref.blockKey().isBlank() || ref.blockKey().equals(bk)) continue;
                if (!byKey.containsKey(ref.blockKey())) continue;
                for (String targetPeriod : periods) {
                    for (String sourcePeriod : PeriodResolver.resolveRelativePeriods(periods, targetPeriod, ref.sourcePeriod())) {
                        deps.computeIfAbsent(nodeKey(bk, targetPeriod), k -> new LinkedHashSet<>())
                                .add(nodeKey(ref.blockKey(), sourcePeriod));
                    }
                }
            }
        }
        Set<String> visited = new HashSet<>();
        Set<String> visiting = new LinkedHashSet<>();
        for (String node : deps.keySet()) {
            visitPeriodNode(node, deps, visited, visiting);
        }
    }

    private void visitPeriodNode(String node, Map<String, Set<String>> deps, Set<String> visited, Set<String> visiting) {
        if (visited.contains(node)) return;
        if (visiting.contains(node)) {
            throw new BizException("CIRCULAR_DEPENDENCY", "检出跨期循环依赖（块 × 期间）：" + String.join(" → ", visiting) + " → " + node);
        }
        visiting.add(node);
        for (String dep : deps.getOrDefault(node, Set.of())) {
            visitPeriodNode(dep, deps, visited, visiting);
        }
        visiting.remove(node);
        visited.add(node);
    }

    private static String nodeKey(String blockKey, String periodKey) {
        return blockKey + "@" + periodKey;
    }

    private static List<String> resolveRelativePeriods(List<String> periods, String current, String mode) {
        return PeriodResolver.resolveRelativePeriods(periods, current, mode);
    }

    @SuppressWarnings("unchecked")
    private void collectPeriodSourceRefs(Map<String, Object> expr, List<PeriodSourceRef> out) {
        if (expr == null) return;
        String type = String.valueOf(expr.getOrDefault("type", ""));
        if ("EXPR_TEXT".equals(type) && expr.get("sources") instanceof List<?> srcs) {
            for (Object sObj : srcs) {
                if (sObj instanceof Map<?, ?> sm && "OTHER_BLOCK".equals(sm.get("sourceKind"))
                        && sm.get("sourceBlockKey") != null) {
                    String mode = sm.get("sourcePeriod") != null ? sm.get("sourcePeriod").toString() : "CURRENT";
                    out.add(new PeriodSourceRef(sm.get("sourceBlockKey").toString(), mode));
                }
            }
        } else if ("FIELD_REF".equals(type) && expr.get("blockKey") != null) {
            out.add(new PeriodSourceRef(expr.get("blockKey").toString(), "CURRENT"));
        } else if ("BIN_OP".equals(type)) {
            collectPeriodSourceRefs((Map<String, Object>) expr.get("left"), out);
            collectPeriodSourceRefs((Map<String, Object>) expr.get("right"), out);
        } else if ("FUNC".equals(type) && expr.get("args") instanceof List<?> args) {
            for (Object a : args) {
                if (a instanceof Map<?, ?> m) collectPeriodSourceRefs((Map<String, Object>) m, out);
            }
        }
    }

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
    private Map<String, Object> buildSourceTrace(String alias, String sourceKind, String orgScope,
                                                 Long sourceTmplGid, String sourceTmplName,
                                                 String sourceBlockKey, String sourceBlockName,
                                                 String fieldKey, String fieldCode, String fieldName,
                                                 String aggMode, BigDecimal computedVal, int matchedRowCount,
                                                 List<String> itemKeys, List<Map<String, Object>> fieldFilters,
                                                 List<String> targetCompIds) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("alias", alias);
        m.put("sourceKind", sourceKind);
        m.put("orgScope", orgScope);
        if (sourceTmplGid != null) m.put("sourceTmplGid", sourceTmplGid);
        if (sourceTmplName != null) m.put("sourceTmplName", sourceTmplName);
        m.put("sourceBlockKey", sourceBlockKey);
        m.put("sourceBlockName", sourceBlockName);
        m.put("fieldKey", fieldKey);
        m.put("fieldCode", fieldCode);
        m.put("fieldName", fieldName);
        List<String> labelParts = new ArrayList<>();
        if (sourceTmplName != null && !sourceTmplName.isBlank()) labelParts.add(sourceTmplName);
        if (sourceBlockName != null && !sourceBlockName.isBlank()) labelParts.add(sourceBlockName);
        if (fieldName != null && !fieldName.isBlank()) labelParts.add(fieldName);
        String sourceLabel = labelParts.isEmpty() ? sourceKind : String.join(" · ", labelParts);
        String computedText = computedVal != null ? computedVal.stripTrailingZeros().toPlainString() : "空";
        m.put("sourceLabel", sourceLabel);
        m.put("aggMode", aggMode);
        m.put("computedValue", computedText);
        m.put("evaluatedValue", computedText);
        m.put("matchedRowCount", matchedRowCount);
        m.put("itemKeys", itemKeys);
        m.put("fieldFilters", fieldFilters);
        m.put("targetCompIds", targetCompIds);
        return m;
    }

    @SuppressWarnings("unchecked")
    private String resolveFieldName(Map<String, Object> blockDef, String fieldKey, String fieldCode) {
        if (blockDef == null) return fieldCode;
        for (Map<String, Object> f : (List<Map<String, Object>>) blockDef.getOrDefault("fields", List.of())) {
            if ((fieldKey != null && !fieldKey.isBlank() && fieldKey.equals(String.valueOf(f.get("fieldKey"))))
                    || (fieldCode != null && fieldCode.equals(String.valueOf(f.get("fieldCode"))))) {
                return f.get("fieldName") != null ? f.get("fieldName").toString() : fieldCode;
            }
        }
        return fieldCode;
    }

    @SuppressWarnings("unchecked")
    private String resolveEffectiveFieldCode(Map<String, Object> blockDef, String fieldKey, String fieldCode) {
        if (fieldKey != null && !fieldKey.isBlank() && blockDef != null) {
            for (Map<String, Object> f : (List<Map<String, Object>>) blockDef.getOrDefault("fields", List.of())) {
                if (fieldKey.equals(String.valueOf(f.get("fieldKey")))) {
                    return String.valueOf(f.get("fieldCode"));
                }
            }
        }
        return fieldCode;
    }

    /**
     * 跨单位聚合取数（AT75）：对明细块 SUM / COUNT 下推至数据库 SQL 聚合或流式聚合，避免大明细全量拉内存。
     */
    @SuppressWarnings("unchecked")
    /** 读取来源变量配置的期间模式：CURRENT/LAST/FIRST/OFFSET:n/ALL，缺省 CURRENT（CR-010 K18/K19）。 */
    private static String resolveSourcePeriodMode(Map<?, ?> sourceSpec) {
        Object raw = sourceSpec.get("sourcePeriod");
        if (raw == null || raw.toString().isBlank()) return "CURRENT";
        String mode = raw.toString().trim().toUpperCase(Locale.ROOT);
        if (mode.startsWith("OFFSET")) return "OFFSET:" + mode.substring("OFFSET".length()).replace(":", "").trim();
        return mode;
    }

    private AggResult aggregateOverPeriods(long sourceRelGid, List<String> periods, Map<String, Object> blockDef,
                                           CalcContextCache cache, String fieldKey, String fieldCode,
                                           List<String> itemKeys, List<Map<String, Object>> fieldFilters,
                                           String aggMode, Map<String, Object> nullStrategy, String alias, String orgScope) {
        if (periods.isEmpty()) return emptyAggregate(aggMode, nullStrategy);
        List<AggResult> parts = new ArrayList<>();
        for (String p : periods) {
            cache.recordLineage(sourceRelGid, String.valueOf(blockDef.get("blockKey")), p);
            parts.add(aggregateSourceRowsWithCount(cache.rows(sourceRelGid, blockDef, p),
                    blockDef, fieldKey, fieldCode, itemKeys, fieldFilters, aggMode, nullStrategy, alias));
        }
        return foldAggregates(parts, aggMode, nullStrategy);
    }

    private AggResult aggregateOverInstancesAndPeriods(List<ScopedInstance> instances, Map<String, Object> blockDef,
                                                       CalcContextCache cache, String fieldKey, String fieldCode,
                                                       List<String> itemKeys, List<Map<String, Object>> fieldFilters,
                                                       String aggMode, Map<String, Object> nullStrategy,
                                                       String alias, String sourcePeriodMode) {
        if (instances.isEmpty()) return emptyAggregate(aggMode, nullStrategy);
        cache.requireRelativePeriodAllowed(instances.get(0).relGid(), sourcePeriodMode);
        // 以来源资料首个实例解析合法期间集合；同模板同资料形态的实例集合一致
        List<String> periods = cache.sourcePeriods(instances.get(0).relGid(), sourcePeriodMode);
        if (periods.isEmpty()) return emptyAggregate(aggMode, nullStrategy);
        List<AggResult> parts = new ArrayList<>();
        for (String p : periods) {
            for (ScopedInstance inst : instances) {
                cache.recordLineage(inst.relGid(), String.valueOf(blockDef.get("blockKey")), p);
            }
            parts.add(aggregateAcrossInstances(instances, blockDef, cache, fieldKey, fieldCode, itemKeys,
                    fieldFilters, aggMode, nullStrategy, alias, p));
        }
        return foldAggregates(parts, aggMode, nullStrategy);
    }

    private AggResult emptyAggregate(String aggMode, Map<String, Object> nullStrategy) {
        String mode = aggMode != null ? aggMode.toUpperCase(Locale.ROOT) : "SUM";
        if ("COUNT".equals(mode)) return new AggResult(BigDecimal.ZERO, 0);
        BigDecimal emptyVal = "ZERO".equalsIgnoreCase(String.valueOf(nullStrategy.getOrDefault("sumEmpty", "NULL")))
                ? BigDecimal.ZERO : null;
        return new AggResult(emptyVal, 0);
    }

    private AggResult foldAggregates(List<AggResult> parts, String aggMode, Map<String, Object> nullStrategy) {
        String mode = aggMode != null ? aggMode.toUpperCase(Locale.ROOT) : "SUM";
        if ("COUNT".equals(mode)) {
            long count = parts.stream().mapToLong(AggResult::matchedRowCount).sum();
            return new AggResult(BigDecimal.valueOf(count), (int) Math.min(count, Integer.MAX_VALUE));
        }
        BigDecimal sum = null;
        int matched = 0;
        for (AggResult part : parts) {
            matched += part.matchedRowCount();
            if (part.value() != null) sum = sum == null ? part.value() : sum.add(part.value());
        }
        if (sum == null) return emptyAggregate(mode, nullStrategy);
        return new AggResult(sum, matched);
    }

    private AggResult aggregateAcrossInstances(List<ScopedInstance> instances, Map<String, Object> blockDef,
                                               CalcContextCache cache, String fieldKey, String fieldCode,
                                               List<String> itemKeys, List<Map<String, Object>> fieldFilters,
                                               String aggMode, Map<String, Object> nullStrategy, String alias,
                                               String readPeriod) {
        List<ScopedInstance> active = instances.stream().filter(i -> !i.noBusiness()).toList();
        String mode = aggMode != null ? aggMode.toUpperCase(Locale.ROOT) : "SUM";
        if (active.isEmpty()) {
            if ("COUNT".equals(mode)) return new AggResult(BigDecimal.ZERO, 0);
            BigDecimal emptyVal = "ZERO".equalsIgnoreCase(String.valueOf(nullStrategy.getOrDefault("sumEmpty", "NULL")))
                    ? BigDecimal.ZERO : null;
            return new AggResult(emptyVal, 0);
        }

        // 大明细跨单位 SUM / COUNT 下推数据库 SQL / 流式聚合（AT75）
        if ("DETAIL".equals(blockDef.get("tableType")) && ("SUM".equals(mode) || "COUNT".equals(mode))) {
            return aggregateScopedDetailSql(active, blockDef, readPeriod, fieldKey, fieldCode, fieldFilters, mode, nullStrategy);
        }

        List<Map<String, Object>> allRows = new ArrayList<>();
        for (ScopedInstance inst : active) {
            allRows.addAll(cache.rows(inst.relGid(), blockDef, readPeriod));
        }
        return aggregateSourceRowsWithCount(allRows, blockDef, fieldKey, fieldCode, itemKeys, fieldFilters, mode, nullStrategy, alias);
    }

    @SuppressWarnings("unchecked")
    private AggResult aggregateScopedDetailSql(List<ScopedInstance> active, Map<String, Object> blockDef,
                                               String periodKey, String fieldKey, String fieldCode,
                                               List<Map<String, Object>> fieldFilters, String mode,
                                               Map<String, Object> nullStrategy) {
        String bk = String.valueOf(blockDef.get("blockKey"));
        String storageMode = String.valueOf(blockDef.getOrDefault("storageMode", "DTL_JSON"));
        String effCode = resolveEffectiveFieldCode(blockDef, fieldKey, fieldCode);
        List<Long> relIds = active.stream().map(ScopedInstance::relGid).toList();

        if ("ENTITY".equals(storageMode)) {
            String table = fillService.resolveEntityTable(blockDef);
            Set<String> physicalCols = jdbcTemplate.query("SELECT * FROM " + table + " WHERE 1=0", rs -> {
                Set<String> cols = new HashSet<>();
                int cc = rs.getMetaData().getColumnCount();
                for (int i = 1; i <= cc; i++) {
                    cols.add(rs.getMetaData().getColumnName(i).toUpperCase(Locale.ROOT));
                }
                return cols;
            });
            if (physicalCols == null) physicalCols = Set.of();
            Map<String, String> codeToCol = new HashMap<>();
            for (Map<String, Object> f : (List<Map<String, Object>>) blockDef.getOrDefault("fields", List.of())) {
                String fc = String.valueOf(f.get("fieldCode"));
                String sp = f.get("storagePath") != null ? f.get("storagePath").toString().trim().toUpperCase(Locale.ROOT) : fc.toUpperCase(Locale.ROOT);
                if (sp.matches("[A-Z0-9_]+") && physicalCols.contains(sp)) {
                    codeToCol.put(fc, sp);
                }
            }
            String targetCol = codeToCol.get(effCode);
            // 若目标列与全部过滤列均为合法物理列，则完全下推 SQL 聚合
            boolean canPureSql = ("COUNT".equals(mode) || targetCol != null);
            List<String> whereParts = new ArrayList<>();
            List<Object> extraArgs = new ArrayList<>();
            if (canPureSql && fieldFilters != null) {
                for (Map<String, Object> f : fieldFilters) {
                    String fCol = codeToCol.get(f.get("fieldCode") != null ? f.get("fieldCode").toString() : "");
                    if (fCol == null) { canPureSql = false; break; }
                    String op = f.get("op") != null ? f.get("op").toString().toUpperCase(Locale.ROOT) : "EQ";
                    Object exp = f.get("value");
                    switch (op) {
                        case "IS_EMPTY" -> whereParts.add("(" + fCol + " IS NULL OR TRIM(CAST(" + fCol + " AS VARCHAR)) = '')");
                        case "NOT_EMPTY" -> whereParts.add("(" + fCol + " IS NOT NULL AND TRIM(CAST(" + fCol + " AS VARCHAR)) <> '')");
                        case "EQ" -> { whereParts.add("TRIM(CAST(" + fCol + " AS VARCHAR)) = ?"); extraArgs.add(exp != null ? exp.toString().trim() : ""); }
                        case "NEQ" -> { whereParts.add("(" + fCol + " IS NULL OR TRIM(CAST(" + fCol + " AS VARCHAR)) <> ?)"); extraArgs.add(exp != null ? exp.toString().trim() : ""); }
                        default -> canPureSql = false;
                    }
                    if (!canPureSql) break;
                }
            }
            if (canPureSql) {
                String extraWhere = whereParts.isEmpty() ? "" : (" AND " + String.join(" AND ", whereParts));
                long[] totalCount = {0L};
                long[] nonNullCount = {0L};
                BigDecimal[] totalSum = {BigDecimal.ZERO};
                for (int i = 0; i < relIds.size(); i += 500) {
                    List<Long> chunk = relIds.subList(i, Math.min(i + 500, relIds.size()));
                    String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
                    List<Object> params = new ArrayList<>(chunk);
                    params.add(bk);
                    params.add(periodKey);
                    params.addAll(extraArgs);
                    String selectExpr = "COUNT".equals(mode)
                            ? "COUNT(1) AS CNT, 0 AS NON_NULL_CNT, 0 AS SUM_VAL"
                            : "COUNT(1) AS CNT, COUNT(" + targetCol + ") AS NON_NULL_CNT, SUM(" + targetCol + ") AS SUM_VAL";
                    String sql = "SELECT " + selectExpr + " FROM " + table +
                            " WHERE REL_UNIT_GID IN (" + ph + ") AND BLOCK_KEY = ? AND PERIOD_KEY = ?" + extraWhere;
                    jdbcTemplate.query(sql, rs -> {
                        totalCount[0] += rs.getLong("CNT");
                        nonNullCount[0] += rs.getLong("NON_NULL_CNT");
                        BigDecimal s = rs.getBigDecimal("SUM_VAL");
                        if (s != null) totalSum[0] = totalSum[0].add(s);
                    }, params.toArray());
                }
                if ("COUNT".equals(mode)) {
                    return new AggResult(BigDecimal.valueOf(totalCount[0]), (int) Math.min(totalCount[0], Integer.MAX_VALUE));
                }
                if (nonNullCount[0] == 0) {
                    BigDecimal emptyVal = "ZERO".equalsIgnoreCase(String.valueOf(nullStrategy.getOrDefault("sumEmpty", "NULL")))
                            ? BigDecimal.ZERO : null;
                    return new AggResult(emptyVal, (int) Math.min(totalCount[0], Integer.MAX_VALUE));
                }
                return new AggResult(totalSum[0], (int) Math.min(totalCount[0], Integer.MAX_VALUE));
            }
        }

        // DTL_JSON 或含复杂条件过滤的实体明细：纯 COUNT 无筛选走 SQL，其余走 O(1) 内存流式聚合
        if ("DTL_JSON".equals(storageMode) && "COUNT".equals(mode) && (fieldFilters == null || fieldFilters.isEmpty())) {
            long totalCount = 0;
            for (int i = 0; i < relIds.size(); i += 500) {
                List<Long> chunk = relIds.subList(i, Math.min(i + 500, relIds.size()));
                String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
                List<Object> params = new ArrayList<>(chunk);
                params.add(bk);
                params.add(periodKey);
                Long c = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID IN (" + ph + ") AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                        Long.class, params.toArray());
                if (c != null) totalCount += c;
            }
            return new AggResult(BigDecimal.valueOf(totalCount), (int) Math.min(totalCount, Integer.MAX_VALUE));
        }

        long[] matched = {0L};
        long[] nonNulls = {0L};
        BigDecimal[] sum = {BigDecimal.ZERO};
        if ("DTL_JSON".equals(storageMode)) {
            for (int i = 0; i < relIds.size(); i += 500) {
                List<Long> chunk = relIds.subList(i, Math.min(i + 500, relIds.size()));
                String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
                List<Object> params = new ArrayList<>(chunk);
                params.add(bk);
                params.add(periodKey);
                jdbcTemplate.query(
                        "SELECT DATA_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID IN (" + ph + ") AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                        rs -> {
                            Map<String, Object> vals = JsonUtils.parseMap(rs.getString("DATA_JSON"));
                            if (fieldFilters != null && !fieldFilters.isEmpty() && !matchesFieldFilters(vals, fieldFilters)) return;
                            matched[0]++;
                            if ("SUM".equals(mode)) {
                                BigDecimal v = parseNumericOrThrow(vals.get(effCode),
                                        "数据块 [" + blockDef.get("blockName") + "] 字段 [" + effCode + "]");
                                if (v != null) {
                                    nonNulls[0]++;
                                    sum[0] = sum[0].add(v);
                                }
                            }
                        }, params.toArray());
            }
        } else {
            for (ScopedInstance inst : active) {
                Map<String, Object> loaded = fillService.loadBlockRows(inst.relGid(), blockDef, periodKey, 1, 100000);
                for (Map<String, Object> row : (List<Map<String, Object>>) loaded.getOrDefault("rows", List.of())) {
                    Map<String, Object> vals = (Map<String, Object>) row.getOrDefault("values", Map.of());
                    if (fieldFilters != null && !fieldFilters.isEmpty() && !matchesFieldFilters(vals, fieldFilters)) continue;
                    matched[0]++;
                    if ("SUM".equals(mode)) {
                        BigDecimal v = parseNumericOrThrow(vals.get(effCode),
                                "数据块 [" + blockDef.get("blockName") + "] 字段 [" + effCode + "]");
                        if (v != null) {
                            nonNulls[0]++;
                            sum[0] = sum[0].add(v);
                        }
                    }
                }
            }
        }
        if ("COUNT".equals(mode)) {
            return new AggResult(BigDecimal.valueOf(matched[0]), (int) Math.min(matched[0], Integer.MAX_VALUE));
        }
        if (nonNulls[0] == 0) {
            BigDecimal emptyVal = "ZERO".equalsIgnoreCase(String.valueOf(nullStrategy.getOrDefault("sumEmpty", "NULL")))
                    ? BigDecimal.ZERO : null;
            return new AggResult(emptyVal, (int) Math.min(matched[0], Integer.MAX_VALUE));
        }
        return new AggResult(sum[0], (int) Math.min(matched[0], Integer.MAX_VALUE));
    }

    /**
     * 校验不通过规则来源数据联查分页预览（AT78）。
     * <p>
     * 安全与性能约束：
     * <ul>
     *   <li>通过 {@link WriteGuardService#requireReadable(Long)} 统一鉴权，并校验请求来源必须真实存在于当前模板的校验规则定义中，防止任意跨表探测。</li>
     *   <li>兼容前端嵌套 {@code req.source} 与顶层平铺传参、兼容 {@code pageNum}/{@code page}；每行返回扁平化业务字段值并附带单位与审核标记。</li>
     *   <li>设置 {@value #MAX_PREVIEW_ROWS} 行采集上限（超出置 {@code truncated=true}），避免下级大明细预览引发 JVM 堆内存溢出。</li>
     * </ul>
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> previewValidationSource(Long relUnitGid, Map<String, Object> req) {
        WriteGuardService.InstanceContext ctx = writeGuard.requireReadable(relUnitGid);
        Map<String, Object> body = req != null ? req : Map.of();
        Map<String, Object> srcMap = body.get("source") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : body;

        String effPeriod = body.get("periodKey") != null && !body.get("periodKey").toString().isBlank()
                ? periodResolver.normalizeForRead(relUnitGid, body.get("periodKey").toString().trim())
                : periodResolver.normalizeForRead(relUnitGid, null);
        String sourceKind = srcMap.get("sourceKind") != null && !srcMap.get("sourceKind").toString().isBlank()
                ? srcMap.get("sourceKind").toString().trim() : "RECORD_SET";
        String orgScope = srcMap.get("orgScope") != null && !srcMap.get("orgScope").toString().isBlank()
                ? srcMap.get("orgScope").toString().trim().toUpperCase(Locale.ROOT) : "SELF";
        String sourceBlockKey = srcMap.get("sourceBlockKey") != null ? srcMap.get("sourceBlockKey").toString().trim() : "";
        if (sourceBlockKey.isBlank() && body.get("blockKey") != null) {
            sourceBlockKey = body.get("blockKey").toString().trim();
        }
        String fieldKey = srcMap.get("fieldKey") != null ? srcMap.get("fieldKey").toString().trim() : "";
        String fieldCode = srcMap.get("fieldCode") != null ? srcMap.get("fieldCode").toString().trim() : "";
        List<String> itemKeys = srcMap.get("itemKeys") instanceof List<?> l ? l.stream().map(Object::toString).toList() : List.of();
        List<Map<String, Object>> fieldFilters = srcMap.get("fieldFilters") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();

        int page = safeParseInt(body.get("pageNum") != null ? body.get("pageNum") : body.get("page"), 1, 1, 10000, "pageNum");
        int pageSize = safeParseInt(body.get("pageSize"), 50, 1, 200, "pageSize");

        Map<String, Object> curTmplDef = templateService.getVersionDetail(ctx.getTmplVersionGid());
        // 安全校验：仅允许预览当前模板校验规则实际引用的来源表与范围，阻断任意跨表探测
        String reqTmplGidStr = srcMap.get("sourceTmplGid") != null ? srcMap.get("sourceTmplGid").toString().trim() : "";
        validateDeclaredValidationSource(curTmplDef, sourceKind, reqTmplGidStr, sourceBlockKey, orgScope);

        CalcContextCache cache = new CalcContextCache(ctx, effPeriod);
        Map<String, Object> targetBlock;
        String tmplName;
        List<ScopedInstance> instances;

        if ("EXTERNAL_TEMPLATE".equals(sourceKind)) {
            if (reqTmplGidStr.isBlank()) {
                throw new BizException("VALIDATION_ERROR", "缺少外部来源模板参数 sourceTmplGid");
            }
            long extTmplGid = safeParseLong(reqTmplGidStr, "sourceTmplGid");
            String extName = srcMap.get("sourceTmplName") != null ? srcMap.get("sourceTmplName").toString() : String.valueOf(extTmplGid);
            ExternalBinding binding = cache.loadExternalBinding(extTmplGid, extName);
            tmplName = binding.prjName();
            List<Map<String, Object>> extBlocks = (List<Map<String, Object>>) binding.definition().getOrDefault("blocks", List.of());
            String finalSourceBlockKey = sourceBlockKey;
            targetBlock = extBlocks.stream()
                    .filter(eb -> finalSourceBlockKey.isBlank() || finalSourceBlockKey.equals(eb.get("blockKey")))
                    .findFirst()
                    .orElseThrow(() -> new BizException("NOT_FOUND", "外部来源数据块不存在: " + finalSourceBlockKey));
            instances = cache.resolveScopedInstances(binding.sourceIndexGid(), orgScope);
        } else {
            tmplName = String.valueOf(curTmplDef.getOrDefault("tmplName", ""));
            List<Map<String, Object>> blocks = (List<Map<String, Object>>) curTmplDef.getOrDefault("blocks", List.of());
            String finalSourceBlockKey = sourceBlockKey;
            targetBlock = blocks.stream()
                    .filter(b -> finalSourceBlockKey.isBlank() || finalSourceBlockKey.equals(b.get("blockKey")))
                    .findFirst()
                    .orElseThrow(() -> new BizException("NOT_FOUND", "来源数据块不存在: " + finalSourceBlockKey));
            instances = cache.resolveScopedInstances(ctx.getSourceIndexGid(), orgScope);
        }

        String effCode = resolveEffectiveFieldCode(targetBlock, fieldKey, fieldCode);
        List<Map<String, Object>> matchedRows = new ArrayList<>();
        BigDecimal summarySum = BigDecimal.ZERO;
        boolean hasAnyNum = false;
        boolean truncated = false;
        int perInstLimit = Math.min(MAX_PREVIEW_ROWS + 1, 5000);
        for (ScopedInstance inst : instances) {
            if (inst.noBusiness()) continue;
            if (matchedRows.size() >= MAX_PREVIEW_ROWS) {
                truncated = true;
                break;
            }
            Map<String, Object> loaded = fillService.loadBlockRows(inst.relGid(), targetBlock, effPeriod, 1, perInstLimit);
            for (Map<String, Object> row : (List<Map<String, Object>>) loaded.getOrDefault("rows", List.of())) {
                if (!itemKeys.isEmpty()) {
                    String ik = row.get("itemKey") != null ? row.get("itemKey").toString() : "";
                    if (!itemKeys.contains(ik)) continue;
                }
                Map<String, Object> vals = (Map<String, Object>) row.getOrDefault("values", Map.of());
                if (!fieldFilters.isEmpty() && !matchesFieldFilters(vals, fieldFilters)) continue;
                BigDecimal v = DecimalUtils.parse(vals.get(effCode));
                if (v != null) {
                    summarySum = summarySum.add(v);
                    hasAnyNum = true;
                }
                if (matchedRows.size() >= MAX_PREVIEW_ROWS) {
                    truncated = true;
                    break;
                }
                // 扁平化展开业务字段值，直接适配前端动态列渲染 row[col.fieldCode]，同时保留行键与单位元数据
                Map<String, Object> flatRow = new LinkedHashMap<>();
                flatRow.putAll(vals);
                if (row.get("itemCode") != null) flatRow.putIfAbsent("itemCode", row.get("itemCode"));
                if (row.get("itemName") != null) flatRow.putIfAbsent("itemName", row.get("itemName"));
                flatRow.put("itemKey", row.get("itemKey"));
                flatRow.put("recordKey", row.get("recordKey"));
                flatRow.put("_compId", inst.compId());
                flatRow.put("_compName", inst.compName());
                flatRow.put("_qualified", inst.qualified());
                matchedRows.add(flatRow);
            }
        }

        int total = matchedRows.size();
        int from = Math.min((page - 1) * pageSize, total);
        int to = Math.min(from + pageSize, total);
        List<Map<String, Object>> pageRows = matchedRows.subList(from, to);

        List<Map<String, Object>> cols = new ArrayList<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) targetBlock.getOrDefault("fields", List.of())) {
            cols.add(Map.of(
                    "fieldKey", String.valueOf(f.get("fieldKey")),
                    "fieldCode", String.valueOf(f.get("fieldCode")),
                    "fieldName", String.valueOf(f.getOrDefault("fieldName", f.get("fieldCode"))),
                    "dataType", String.valueOf(f.getOrDefault("dataType", "TEXT")),
                    "highlight", effCode.equals(String.valueOf(f.get("fieldCode")))
            ));
        }

        Map<String, Object> ret = new LinkedHashMap<>();
        ret.put("tmplName", tmplName);
        ret.put("blockKey", targetBlock.get("blockKey"));
        ret.put("blockName", targetBlock.get("blockName"));
        ret.put("tableType", targetBlock.get("tableType"));
        ret.put("fieldCode", effCode);
        ret.put("fieldName", resolveFieldName(targetBlock, fieldKey, effCode));
        ret.put("orgScope", orgScope);
        ret.put("total", total);
        ret.put("page", page);
        ret.put("pageSize", pageSize);
        ret.put("truncated", truncated);
        ret.put("summarySum", hasAnyNum ? summarySum.stripTrailingZeros().toPlainString() : null);
        ret.put("unverifiedChildCount", cache.unverifiedChildren.size());
        ret.put("unverifiedChildren", cache.unverifiedChildrenList());
        if (total == 0) {
            ret.put("emptyReason", "当前来源范围及筛选条件下无匹配数据行");
        }
        ret.put("columns", cols);
        ret.put("rows", pageRows);
        return ret;
    }

    @SuppressWarnings("unchecked")
    private void validateDeclaredValidationSource(Map<String, Object> tmplDef, String sourceKind,
                                                  String reqTmplGidStr, String sourceBlockKey, String orgScope) {
        if (!"EXTERNAL_TEMPLATE".equals(sourceKind) && "SELF".equals(orgScope)) {
            return;
        }
        for (Map<String, Object> b : (List<Map<String, Object>>) tmplDef.getOrDefault("blocks", List.of())) {
            for (Map<String, Object> r : (List<Map<String, Object>>) b.getOrDefault("rules", List.of())) {
                if (!"VALIDATE".equals(String.valueOf(r.getOrDefault("rulePurpose", "CALC")))) continue;
                Map<String, Object> expr = (Map<String, Object>) r.getOrDefault("expression", Map.of());
                for (Map<String, Object> s : (List<Map<String, Object>>) expr.getOrDefault("sources", List.of())) {
                    String sk = String.valueOf(s.getOrDefault("sourceKind", ""));
                    String sScope = s.get("orgScope") != null && !s.get("orgScope").toString().isBlank()
                            ? s.get("orgScope").toString().trim().toUpperCase(Locale.ROOT) : "SELF";
                    if (!sk.equals(sourceKind) || !sScope.equals(orgScope)) continue;
                    if ("EXTERNAL_TEMPLATE".equals(sourceKind)) {
                        String declTmpl = s.get("sourceTmplGid") != null ? s.get("sourceTmplGid").toString().trim() : "";
                        String declBlk = s.get("sourceBlockKey") != null ? s.get("sourceBlockKey").toString().trim() : "";
                        if (declTmpl.equals(reqTmplGidStr) && (declBlk.isBlank() || declBlk.equals(sourceBlockKey))) {
                            return;
                        }
                    } else {
                        String declBlk = s.get("sourceBlockKey") != null ? s.get("sourceBlockKey").toString().trim() : "";
                        if (declBlk.isBlank() || declBlk.equals(sourceBlockKey) || String.valueOf(b.get("blockKey")).equals(sourceBlockKey)) {
                            return;
                        }
                    }
                }
            }
        }
        throw new BizException("FORBIDDEN", "请求的来源范围未在当前模板的校验规则中声明，禁止越权预览");
    }

    private int safeParseInt(Object raw, int defaultVal, int min, int max, String paramName) {
        if (raw == null || raw.toString().isBlank()) return defaultVal;
        try {
            int v = Integer.parseInt(raw.toString().trim());
            return Math.min(max, Math.max(min, v));
        } catch (NumberFormatException ex) {
            throw new BizException("VALIDATION_ERROR", "分页参数 " + paramName + " 必须为有效整数");
        }
    }

    private long safeParseLong(String raw, String paramName) {
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            throw new BizException("VALIDATION_ERROR", "参数 " + paramName + " 必须为有效数字标识");
        }
    }

    /**
     * 数值上下文解析：非数值文本转为可定位业务错误，不静默补 0（C10 / BUG-003）。
     * 空值与空白保持空值语义由调用方按规则处理。
     */
    private BigDecimal parseNumericOrThrow(Object raw, String context) {
        try {
            return DecimalUtils.parse(raw);
        } catch (NumberFormatException ex) {
            throw new BizException("VALIDATION_ERROR", context + " 的值 [" + raw + "] 不是有效数值，不能参与数值计算");
        }
    }

    private AggResult aggregateSourceRowsWithCount(Collection<Map<String, Object>> rows, Map<String, Object> blockDef,
                                                   String fieldKey, String fieldCode, List<String> itemKeys,
                                                   List<Map<String, Object>> fieldFilters, String aggMode,
                                                   Map<String, Object> nullStrategy, String alias) {
        String effCode = resolveEffectiveFieldCode(blockDef, fieldKey, fieldCode);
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
            matchedValues.add(parseNumericOrThrow(vals.get(effCode),
                    "来源变量 [" + alias + "] 字段 [" + effCode + "]"));
        }
        String mode = aggMode != null ? aggMode.toUpperCase(Locale.ROOT) : "SUM";
        if ("COUNT".equals(mode)) {
            return new AggResult(BigDecimal.valueOf(matchedRowCount), matchedRowCount);
        }
        if ("SINGLE".equals(mode)) {
            if (matchedRowCount > 1) {
                throw new BizException("DUPLICATE_KEY", "来源变量 [" + alias + "] 单值取值匹配到 " + matchedRowCount + " 条记录，请补充筛选条件或改用求和(SUM)");
            }
            return new AggResult(matchedValues.isEmpty() ? null : matchedValues.get(0), matchedRowCount);
        }
        List<BigDecimal> nonNulls = matchedValues.stream().filter(Objects::nonNull).toList();
        if (nonNulls.isEmpty()) {
            BigDecimal emptyVal = "ZERO".equalsIgnoreCase(String.valueOf(nullStrategy.getOrDefault("sumEmpty", "NULL")))
                    ? BigDecimal.ZERO : null;
            return new AggResult(emptyVal, matchedRowCount);
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal b : nonNulls) sum = sum.add(b);
        return new AggResult(sum, matchedRowCount);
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

}
