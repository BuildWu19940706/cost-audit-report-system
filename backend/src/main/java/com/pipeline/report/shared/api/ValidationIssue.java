package com.pipeline.report.shared.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * 校验问题（BLOCKING / WARNING / INFO），跨模板校验、计算校验与取数预检共用。
 * 纯技术值对象，零业务依赖。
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
