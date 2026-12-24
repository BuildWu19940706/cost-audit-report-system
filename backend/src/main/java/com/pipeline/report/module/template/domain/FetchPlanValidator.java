package com.pipeline.report.module.template.domain;

import java.util.*;

/**
 * 分项纯校验器 3：取数方案/映射/规则路由一致性校验（纯内存，零 DB 读写）。
 */
// @feature template-designer @rule AT83
public final class FetchPlanValidator {

    @SuppressWarnings("unchecked")
    public List<ValidationIssue> validate(TemplateCheckContext ctx) {
        List<ValidationIssue> issues = new ArrayList<>();
        Map<String, Set<String>> planKeysByBlock = new LinkedHashMap<>();

        for (Map<String, Object> b : ctx.blocks()) {
            String bk = String.valueOf(b.get("blockKey"));
            Set<String> planKeys = new LinkedHashSet<>();
            planKeysByBlock.put(bk, planKeys);

            Object plansObj = b.get("fetchPlans");
            if (!(plansObj instanceof List<?> plans) || plans.isEmpty()) {
                continue;
            }
            int defaultCount = 0;
            for (Object po : plans) {
                if (!(po instanceof Map<?, ?> p)) continue;
                String planKey = p.get("planKey") != null ? p.get("planKey").toString().trim() : "";
                if (planKey.isBlank()) {
                    issues.add(ValidationIssue.blocking("INVALID_FETCH_PLAN_KEY", bk,
                            "取数规则编码不能为空（数据块 " + bk + "）"));
                    continue;
                }
                if (!planKeys.add(planKey)) {
                    issues.add(ValidationIssue.blocking("DUP_FETCH_PLAN_KEY", bk,
                            "同一数据块内取数规则编码重复: " + planKey));
                }
                Object flag = p.get("isDefault");
                boolean isDefault = flag instanceof Boolean bool ? bool
                        : flag != null && ("1".equals(flag.toString().trim()) || "true".equalsIgnoreCase(flag.toString().trim()));
                if (isDefault) {
                    defaultCount++;
                }
                String resCode = p.get("resourceCode") != null ? p.get("resourceCode").toString().trim() : "";
                if (!resCode.isEmpty() && !ctx.validResourceCodes().isEmpty() && !ctx.validResourceCodes().contains(resCode)) {
                    issues.add(ValidationIssue.blocking("INVALID_FETCH_RESOURCE", bk,
                            "取数规则 [" + planKey + "] 绑定的接口资源编码不存在或未启用: " + resCode));
                }
            }
            if (defaultCount > 1) {
                issues.add(ValidationIssue.blocking("MULTI_DEFAULT_FETCH_PLAN", bk,
                        "同一数据块只能设置一条默认取数规则（数据块 " + bk + "）"));
            }
        }

        // 已绑定取数方案路由一致性检查（仅当上下文提供了已绑定路由列表时执行）
        issues.addAll(validateRoutedPlans(planKeysByBlock, ctx.routedFetchPlans()));
        return issues;
    }

    /**
     * 校验已绑定取数方案路由引用的每个 {@code (blockKey, planKey)} 在目标版本中均存在。
     */
    public List<ValidationIssue> validateRoutedPlans(Map<String, Set<String>> planKeysByBlock,
                                                     List<TemplateCheckContext.RoutedFetchPlanRef> routedPlans) {
        if (routedPlans == null || routedPlans.isEmpty()) {
            return List.of();
        }
        List<ValidationIssue> issues = new ArrayList<>();
        for (TemplateCheckContext.RoutedFetchPlanRef ref : routedPlans) {
            if (ref.planKey() == null || ref.planKey().isBlank()) {
                continue;
            }
            String label = (ref.profileName() != null && !ref.profileName().isBlank()
                    ? ref.profileName() : "取数方案#" + ref.profileGid())
                    + "（块 " + ref.blockKey() + " · 规则 " + ref.planKey() + "）";
            Set<String> blockPlans = planKeysByBlock.get(ref.blockKey());
            if (blockPlans == null) {
                issues.add(ValidationIssue.blocking("FETCH_PLAN_MISSING", ref.blockKey(),
                        label + "：目标版本缺少该数据块"));
            } else if (!blockPlans.contains(ref.planKey())) {
                issues.add(ValidationIssue.blocking("FETCH_PLAN_MISSING", ref.blockKey(),
                        label + "：目标版本缺少该取数规则"));
            }
        }
        return issues;
    }
}
