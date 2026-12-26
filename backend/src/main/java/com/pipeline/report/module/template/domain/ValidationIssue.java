package com.pipeline.report.module.template.domain;

/**
 * 模板纯领域校验问题值对象（零框架/零 JDBC 依赖，遵守 ARCH-02）。
 */
// @feature template-designer @rule M19
public record ValidationIssue(
        String severity,
        String code,
        String blockKey,
        String itemKey,
        String fieldKey,
        String ruleKey,
        String ruleName,
        String message
) {
    public static final String SEVERITY_BLOCKING = "BLOCKING";
    public static final String SEVERITY_WARNING = "WARNING";

    public boolean isBlocking() {
        return SEVERITY_BLOCKING.equals(severity);
    }

    public static ValidationIssue blocking(String code, String message) {
        return new ValidationIssue(SEVERITY_BLOCKING, code, null, null, null, null, null, message);
    }

    public static ValidationIssue blocking(String code, String blockKey, String message) {
        return new ValidationIssue(SEVERITY_BLOCKING, code, blockKey, null, null, null, null, message);
    }

    public static ValidationIssue blockingField(String code, String blockKey, String fieldKey, String message) {
        return new ValidationIssue(SEVERITY_BLOCKING, code, blockKey, null, fieldKey, null, null, message);
    }

    public static ValidationIssue blockingItem(String code, String blockKey, String itemKey, String message) {
        return new ValidationIssue(SEVERITY_BLOCKING, code, blockKey, itemKey, null, null, null, message);
    }

    public static ValidationIssue blockingRule(String code, String blockKey, String itemKey, String fieldKey,
                                               String ruleKey, String ruleName, String message) {
        return new ValidationIssue(SEVERITY_BLOCKING, code, blockKey, itemKey, fieldKey, ruleKey, ruleName, message);
    }

    public static ValidationIssue warning(String code, String blockKey, String message) {
        return new ValidationIssue(SEVERITY_WARNING, code, blockKey, null, null, null, null, message);
    }

    public static ValidationIssue warningRule(String code, String blockKey, String fieldKey,
                                              String ruleKey, String ruleName, String message) {
        return new ValidationIssue(SEVERITY_WARNING, code, blockKey, null, fieldKey, ruleKey, ruleName, message);
    }
}
