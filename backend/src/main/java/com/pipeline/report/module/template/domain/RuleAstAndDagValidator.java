package com.pipeline.report.module.template.domain;

import com.pipeline.report.engine.formula.FormulaExpressionEngine;
import com.pipeline.report.engine.formula.RuleDependencyGraph;
import com.pipeline.report.shared.error.BizException;

import java.util.*;

/**
 * 分项纯校验器 2：规则公式 AST 语法、变量声明、跨块/跨外部模板引用、重复目标、范围重叠与 DAG 循环依赖校验。
 *
 * <p>直接复用纯算法引擎 {@link FormulaExpressionEngine} 与 {@link RuleDependencyGraph}，
 * 彻底切断 {@code module.template -> module.calc} 的跨模块依赖与包级循环。</p>
 */
// @feature template-designer @rule AT08
public final class RuleAstAndDagValidator {

    @SuppressWarnings("unchecked")
    public List<ValidationIssue> validate(TemplateCheckContext ctx) {
        List<ValidationIssue> issues = new ArrayList<>();
        List<Map<String, Object>> blocks = ctx.blocks();
        if (blocks.isEmpty()) {
            return issues;
        }

        Map<String, Map<String, Object>> blockByKey = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            blockByKey.put(String.valueOf(b.get("blockKey")), b);
        }

        Set<Long> referencedExternalTmpls = new LinkedHashSet<>();

        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            String tableType = String.valueOf(b.get("tableType"));
            List<Map<String, Object>> fields = (List<Map<String, Object>>) b.get("fields");
            if (fields == null || fields.isEmpty()) {
                continue;
            }
            Map<String, Object> agg = (Map<String, Object>) b.get("unitAggregation");
            Map<String, Object> rInfo = (Map<String, Object>) b.getOrDefault("reportInfo", Map.of());
            boolean isPreset = Boolean.TRUE.equals(rInfo.get("presetTable"));
            boolean aggEnabled = agg != null && Boolean.TRUE.equals(agg.get("enabled"));
            Set<String> resolvedAggFieldKeys = (aggEnabled && "DIMENSION".equals(tableType) && !isPreset)
                    ? BlockStructureValidator.resolveAggFieldKeys(agg, fields)
                    : Set.of();

            List<Map<String, Object>> rules = (List<Map<String, Object>>) b.get("rules");
            if (rules == null || rules.isEmpty()) {
                continue;
            }

            Set<String> calcTargets = new HashSet<>();
            Map<String, String> calcTargetRuleNames = new HashMap<>();
            Map<String, List<Map<String, Object>>> calcRulesByField = new LinkedHashMap<>();

            for (Map<String, Object> r : rules) {
                String rName = String.valueOf(r.getOrDefault("ruleName", r.get("ruleKey")));
                Map<String, Object> expr = (Map<String, Object>) r.get("expression");

                validateExpressionSyntaxAndIdentifiers(bk, rName, expr, fields, issues);
                validateSources(ctx, bk, rName, expr, blockByKey, referencedExternalTmpls, issues);

                if (!"CALC".equals(r.get("rulePurpose"))) {
                    continue;
                }
                Map<String, Object> target = (Map<String, Object>) r.get("target");
                if (target == null) {
                    continue;
                }
                if (aggEnabled && "DIMENSION".equals(tableType) && "SOURCE_SUM".equals(r.get("aggPhase"))) {
                    String tfk = target.get("fieldKey") != null ? target.get("fieldKey").toString() : "";
                    if (!tfk.isEmpty() && !resolvedAggFieldKeys.contains(tfk)) {
                        issues.add(ValidationIssue.blockingField("SOURCE_SUM_NOT_IN_AGG_FIELDS", bk, tfk,
                                "计算规则 [" + rName + "] 设置为「直接汇总来源值」，但其目标字段未勾选进「参与汇总字段」，跨单位汇总将漏算"));
                    }
                }
                String tgtItemNorm = normalizeItemKey(target.get("itemKey"));
                String targetFieldKey = String.valueOf(target.get("fieldKey"));
                String tNode = bk + ":" + tgtItemNorm + ":" + targetFieldKey;
                String ruleKey = r.get("ruleKey") != null ? r.get("ruleKey").toString() : null;
                if (!calcTargets.add(tNode)) {
                    String firstLabel = calcTargetRuleNames.getOrDefault(tNode, "未知规则");
                    issues.add(ValidationIssue.blockingRule("DUP_CALC_TARGET", bk, tgtItemNorm, targetFieldKey,
                            ruleKey, rName,
                            "存在重复计算目标: " + tNode + "（规则 [" + firstLabel + "] 与 [" + rName
                                    + "] 写同一单元格，按列表顺序后者覆盖前者）"));
                } else {
                    calcTargetRuleNames.put(tNode, rName);
                }

                String calcFieldKey = target.get("fieldKey") != null ? target.get("fieldKey").toString() : "";
                if (!"QUERY".equals(tableType) && !calcFieldKey.isBlank()) {
                    Map<String, Object> tracked = new LinkedHashMap<>();
                    tracked.put("itemKey", tgtItemNorm);
                    tracked.put("ruleKey", ruleKey);
                    tracked.put("ruleName", rName);
                    calcRulesByField.computeIfAbsent(calcFieldKey, k -> new ArrayList<>()).add(tracked);
                }

                Set<String> deps = extractRuleDeps(bk, expr, blockByKey);
                if (deps.contains(tNode)) {
                    issues.add(ValidationIssue.blocking("SELF_REF_RULE", bk, "计算规则存在自引用: " + rName));
                }
            }

            checkCalcScopeOverlap(bk, fields, calcRulesByField, issues);
        }

        // 整表跨块循环依赖检查：直接复用 engine.formula.RuleDependencyGraph
        try {
            RuleDependencyGraph.templateOrder(blocks);
        } catch (BizException ex) {
            if ("CIRCULAR_DEPENDENCY".equals(ex.getCode())) {
                issues.add(ValidationIssue.blocking("CYCLE_RULE",
                        "模板内（含跨数据块）计算规则存在循环依赖，禁止发布"));
            } else {
                throw ex;
            }
        }

        // 跨外部模板循环依赖检查（纯内存 DFS）
        if (ctx.tmplGid() != null) {
            for (Long extTmplGid : referencedExternalTmpls) {
                if (hasExternalTemplateCycle(ctx.tmplGid(), extTmplGid, ctx.externalTemplateEdges(), new HashSet<>())) {
                    issues.add(ValidationIssue.blocking("EXT_CYCLE_RULE",
                            "外部模板引用存在跨表循环依赖（模板间形成闭环），禁止发布"));
                    break;
                }
            }
        }

        return issues;
    }

    private void validateExpressionSyntaxAndIdentifiers(String bk, String rName, Map<String, Object> expr,
                                                        List<Map<String, Object>> fields,
                                                        List<ValidationIssue> issues) {
        if (expr == null || !"EXPR_TEXT".equals(expr.get("type"))
                || expr.get("text") == null || expr.get("text").toString().isBlank()) {
            return;
        }
        try {
            Set<String> usedIdentifiers = FormulaExpressionEngine.collectIdentifiers(expr.get("text").toString());
            Set<String> declaredAliases = new HashSet<>();
            if (expr.get("sources") instanceof List<?> declSrcs) {
                for (Object ds : declSrcs) {
                    if (ds instanceof Map<?, ?> dsm && dsm.get("alias") != null
                            && !dsm.get("alias").toString().isBlank()) {
                        declaredAliases.add(dsm.get("alias").toString().trim());
                    }
                }
            }
            Set<String> undeclared = new LinkedHashSet<>(usedIdentifiers);
            for (Map<String, Object> fd : fields) {
                if (fd.get("fieldCode") != null && !fd.get("fieldCode").toString().isBlank()) {
                    declaredAliases.add(fd.get("fieldCode").toString().trim());
                }
            }
            undeclared.removeAll(declaredAliases);
            if (!undeclared.isEmpty()) {
                issues.add(ValidationIssue.blocking("UNDECLARED_IDENTIFIER", bk,
                        "规则 [" + rName + "] 公式包含未声明的变量: " + String.join(", ", undeclared)
                                + "（已声明: " + (declaredAliases.isEmpty() ? "无" : String.join(", ", declaredAliases)) + "）"));
            }
        } catch (BizException ex) {
            issues.add(ValidationIssue.blocking("INVALID_FORMULA_SYNTAX", bk,
                    "规则 [" + rName + "] 公式语法错误：" + ex.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private void validateSources(TemplateCheckContext ctx, String bk, String rName, Map<String, Object> expr,
                                 Map<String, Map<String, Object>> blockByKey,
                                 Set<Long> referencedExternalTmpls,
                                 List<ValidationIssue> issues) {
        if (expr == null || !(expr.get("sources") instanceof List<?> srcs)) {
            return;
        }
        for (Object sObj : srcs) {
            if (!(sObj instanceof Map<?, ?> sm)) continue;
            String srcKind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
            if ("OTHER_BLOCK".equals(srcKind)) {
                String srcBk = sm.get("sourceBlockKey") != null ? sm.get("sourceBlockKey").toString() : "";
                if (srcBk.isBlank() || srcBk.equals(bk)) {
                    issues.add(ValidationIssue.blocking("INVALID_OTHER_BLOCK", bk,
                            "规则 [" + rName + "] 的“本表其他数据块”来源必须选择非当前数据块"));
                } else {
                    Map<String, Object> targetBlk = blockByKey.get(srcBk);
                    if (targetBlk == null) {
                        issues.add(ValidationIssue.blocking("MISSING_SOURCE_BLOCK", bk,
                                "规则 [" + rName + "] 引用的本表数据块不存在: " + srcBk));
                    } else if ("QUERY".equals(targetBlk.get("tableType"))) {
                        issues.add(ValidationIssue.blocking("QUERY_BLOCK_SOURCE", bk,
                                "规则 [" + rName + "] 不能引用查询类数据块: " + srcBk));
                    } else {
                        String fc = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : "";
                        String fk = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
                        List<Map<String, Object>> tFields = (List<Map<String, Object>>) targetBlk.getOrDefault("fields", List.of());
                        boolean fieldFound = tFields.stream().anyMatch(f ->
                                (!fk.isBlank() && fk.equals(String.valueOf(f.get("fieldKey")))) ||
                                        (!fc.isBlank() && fc.equals(String.valueOf(f.get("fieldCode")))));
                        if (!fieldFound) {
                            issues.add(ValidationIssue.blocking("MISSING_SOURCE_FIELD", bk,
                                    "规则 [" + rName + "] 在数据块 [" + srcBk + "] 中引用的字段不存在: " + fc));
                        }
                    }
                }
            } else if ("EXTERNAL_TEMPLATE".equals(srcKind)) {
                Object extIdObj = sm.get("sourceTmplGid");
                if (extIdObj == null || extIdObj.toString().isBlank()) {
                    issues.add(ValidationIssue.blocking("MISSING_EXT_TMPL", bk,
                            "规则 [" + rName + "] 尚未选择外部来源模板"));
                    continue;
                }
                Long extTmplGid = Long.parseLong(extIdObj.toString().trim());
                if (Objects.equals(extTmplGid, ctx.tmplGid())) {
                    issues.add(ValidationIssue.blocking("EXT_SELF_REF", bk,
                            "规则 [" + rName + "] 的外部来源模板不能选择当前模板自身，请使用本表其他数据块或本块记录集"));
                    continue;
                }
                TemplateCheckContext.ExternalTemplateSnapshot ext = ctx.externalTemplates().get(extTmplGid);
                if (ext == null) {
                    issues.add(ValidationIssue.blocking("MISSING_EXT_TMPL", bk,
                            "规则 [" + rName + "] 引用的外部模板不存在: " + extTmplGid));
                    continue;
                }
                String extName = ext.tmplName();
                if (ext.latestVersionGid() == null) {
                    issues.add(ValidationIssue.blocking("EXT_NOT_PUBLISHED", bk,
                            "规则 [" + rName + "] 引用的外部模板 [" + extName + "] 尚未发布"));
                    continue;
                }
                String curScopeType = ctx.scopeType() != null ? ctx.scopeType() : "COMMON";
                if ("COMMON".equals(curScopeType) && !"COMMON".equals(ext.scopeType())) {
                    issues.add(ValidationIssue.blocking("EXT_SCOPE_FORBIDDEN", bk,
                            "公共模板不能引用任务专用外部模板 [" + extName + "]"));
                    continue;
                }
                if ("TASK".equals(curScopeType) && "TASK".equals(ext.scopeType())
                        && !Objects.equals(ctx.ownerTaskGid(), ext.ownerTaskGid())) {
                    issues.add(ValidationIssue.blocking("EXT_SCOPE_FORBIDDEN", bk,
                            "任务专用模板不能跨任务引用其他任务的私有模板 [" + extName + "]"));
                    continue;
                }
                String srcBk = sm.get("sourceBlockKey") != null ? sm.get("sourceBlockKey").toString() : "";
                Map<String, Object> extBlk = ext.blocks().stream()
                        .filter(eb -> srcBk.equals(eb.get("blockKey"))).findFirst().orElse(null);
                if (extBlk == null) {
                    issues.add(ValidationIssue.blocking("MISSING_EXT_BLOCK", bk,
                            "规则 [" + rName + "] 引用的外部模板 [" + extName + "] 中不存在数据块: " + srcBk));
                } else if ("QUERY".equals(extBlk.get("tableType"))) {
                    issues.add(ValidationIssue.blocking("EXT_QUERY_FORBIDDEN", bk,
                            "规则 [" + rName + "] 不能引用外部查询类数据块"));
                } else {
                    String fc = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : "";
                    String fk = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
                    List<Map<String, Object>> extFields = (List<Map<String, Object>>) extBlk.getOrDefault("fields", List.of());
                    boolean fieldFound = extFields.stream().anyMatch(f ->
                            (!fk.isBlank() && fk.equals(String.valueOf(f.get("fieldKey")))) ||
                                    (!fc.isBlank() && fc.equals(String.valueOf(f.get("fieldCode")))));
                    if (!fieldFound) {
                        issues.add(ValidationIssue.blocking("MISSING_EXT_FIELD", bk,
                                "规则 [" + rName + "] 在外部模板 [" + extName + "] 数据块 [" + srcBk + "] 中引用的字段不存在: " + fc));
                    }
                }
                referencedExternalTmpls.add(extTmplGid);
            }
        }
    }

    private void checkCalcScopeOverlap(String blockKey, List<Map<String, Object>> fields,
                                       Map<String, List<Map<String, Object>>> calcRulesByField,
                                       List<ValidationIssue> issues) {
        for (Map.Entry<String, List<Map<String, Object>>> fieldEntry : calcRulesByField.entrySet()) {
            List<Map<String, Object>> fieldRules = fieldEntry.getValue();
            List<String> wildcardNames = new ArrayList<>();
            List<String> itemNames = new ArrayList<>();
            for (Map<String, Object> tracked : fieldRules) {
                String label = String.valueOf(tracked.get("ruleName"));
                if ("*".equals(tracked.get("itemKey"))) {
                    wildcardNames.add(label);
                } else {
                    itemNames.add(label);
                }
            }
            if (wildcardNames.isEmpty() || itemNames.isEmpty()) continue;
            Map<String, Object> latestRule = fieldRules.get(fieldRules.size() - 1);
            String fieldLabel = fields.stream()
                    .filter(fd -> fieldEntry.getKey().equals(String.valueOf(fd.get("fieldKey"))))
                    .map(fd -> String.valueOf(fd.getOrDefault("fieldName", fd.get("fieldCode"))))
                    .findFirst().orElse(fieldEntry.getKey());
            issues.add(ValidationIssue.warningRule("CALC_SCOPE_OVERLAP", blockKey, fieldEntry.getKey(),
                    latestRule.get("ruleKey") != null ? latestRule.get("ruleKey").toString() : null,
                    String.valueOf(latestRule.get("ruleName")),
                    "字段 [" + fieldLabel + "] 同时存在全列计算规则 [" + String.join("、", wildcardNames)
                            + "] 与指定项目计算规则 [" + String.join("、", itemNames)
                            + "]，按规则列表顺序后者覆盖前置，请确认覆盖方向"));
        }
    }

    private static String normalizeItemKey(Object raw) {
        String value = raw != null ? raw.toString().trim() : "";
        return value.isEmpty() || "CURRENT".equals(value) ? "*" : value;
    }

    @SuppressWarnings("unchecked")
    private static Set<String> extractRuleDeps(String defaultBlock, Map<String, Object> expr,
                                               Map<String, Map<String, Object>> blockByKey) {
        Set<String> deps = new HashSet<>();
        if (expr == null) return deps;
        String type = String.valueOf(expr.get("type"));
        if ("EXPR_TEXT".equals(type) && expr.get("sources") instanceof List<?> srcs) {
            for (Object sObj : srcs) {
                if (!(sObj instanceof Map<?, ?> sm)) continue;
                String srcKind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
                if ("EXTERNAL_TEMPLATE".equals(srcKind)) continue;
                String srcBk = "OTHER_BLOCK".equals(srcKind) && sm.get("sourceBlockKey") != null
                        ? sm.get("sourceBlockKey").toString() : defaultBlock;
                String fc = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : "";
                String fk = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
                if (fk.isBlank() && blockByKey != null && blockByKey.containsKey(srcBk)) {
                    List<Map<String, Object>> fs = (List<Map<String, Object>>) blockByKey.get(srcBk).getOrDefault("fields", List.of());
                    for (Map<String, Object> f : fs) {
                        if (fc.equals(String.valueOf(f.get("fieldCode")))) {
                            fk = String.valueOf(f.get("fieldKey"));
                            break;
                        }
                    }
                }
                if (fk.isBlank()) fk = fc;
                if (sm.get("itemKeys") instanceof List<?> iks && !iks.isEmpty()) {
                    for (Object ik : iks) {
                        deps.add(srcBk + ":" + ik + ":" + fk);
                    }
                } else {
                    deps.add(srcBk + ":*:" + fk);
                }
            }
        } else if ("FIELD_REF".equals(type)) {
            String bk = expr.get("blockKey") != null ? expr.get("blockKey").toString() : defaultBlock;
            String ik = normalizeItemKey(expr.get("itemKey"));
            String fk = String.valueOf(expr.get("fieldKey"));
            deps.add(bk + ":" + ik + ":" + fk);
        } else if ("BIN_OP".equals(type)) {
            deps.addAll(extractRuleDeps(defaultBlock, (Map<String, Object>) expr.get("left"), blockByKey));
            deps.addAll(extractRuleDeps(defaultBlock, (Map<String, Object>) expr.get("right"), blockByKey));
        } else if ("FUNC".equals(type) && expr.get("args") instanceof List<?> args) {
            for (Object a : args) {
                if (a instanceof Map<?, ?> m) {
                    deps.addAll(extractRuleDeps(defaultBlock, (Map<String, Object>) m, blockByKey));
                }
            }
        }
        return deps;
    }

    private static boolean hasExternalTemplateCycle(Long originTmplGid, Long currentTmplGid,
                                                    Map<Long, Set<Long>> edges, Set<Long> visited) {
        if (originTmplGid.equals(currentTmplGid)) return true;
        if (!visited.add(currentTmplGid)) return false;
        for (Long next : edges.getOrDefault(currentTmplGid, Set.of())) {
            if (hasExternalTemplateCycle(originTmplGid, next, edges, visited)) return true;
        }
        return false;
    }
}
