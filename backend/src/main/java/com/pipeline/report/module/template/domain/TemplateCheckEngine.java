package com.pipeline.report.module.template.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * 模板定义纯内存校验引擎：串联 4 个分项纯校验器（结构、AST/DAG、取数方案、实体绑定），
 * 零 Spring / JDBC / POI / UserContext 依赖（ARCH-02）。
 */
// @feature template-designer @rule M19
public final class TemplateCheckEngine {

    private final BlockStructureValidator blockStructureValidator = new BlockStructureValidator();
    private final EntityBindingValidator entityBindingValidator = new EntityBindingValidator();
    private final RuleAstAndDagValidator ruleAstAndDagValidator = new RuleAstAndDagValidator();
    private final FetchPlanValidator fetchPlanValidator = new FetchPlanValidator();

    /**
     * 对预加载的模板上下文执行全量纯内存校验。
     */
    // @feature template-designer @rule M19
    public List<ValidationIssue> check(TemplateCheckContext ctx) {
        List<ValidationIssue> issues = new ArrayList<>();
        issues.addAll(blockStructureValidator.validate(ctx));
        if (ctx.blocks().isEmpty()) {
            return List.copyOf(issues);
        }
        issues.addAll(entityBindingValidator.validate(ctx));
        issues.addAll(ruleAstAndDagValidator.validate(ctx));
        issues.addAll(fetchPlanValidator.validate(ctx));
        return List.copyOf(issues);
    }
}
