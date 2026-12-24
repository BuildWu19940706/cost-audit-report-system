package com.pipeline.report.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * 校验问题（BLOCKING / WARNING / INFO）。
 *
 * <p>过渡层保留类：字段语义与 {@link com.pipeline.report.shared.api.ValidationIssue} 一致。
 * 因存量代码在流式（{@code stream().map(builder).toList()}）上下文中使用 {@code builder()},
 * 需保持非泛型 {@code @Builder}，故暂以独立值对象承接，随 Wave 迁移再逐步替换为 shared 实现。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ValidationIssue {
    private String severity; // BLOCKING, WARNING, INFO
    private String code;
    private String blockKey;
    private String periodKey;
    private String itemKey;
    private String recordKey;
    private String fieldKey;
    private String compId;
    private String message;

    // CR-004 / AT78：校验规则溯源元数据（供前端公式拆解与来源报表数据联查预览）
    private String ruleKey;
    private String ruleName;
    private String expressionText;
    private String operator;
    private String actualValue;
    private String expectedValue;
    private String diffValue;
    private String tolerance;
    private List<Map<String, Object>> sources;
}
