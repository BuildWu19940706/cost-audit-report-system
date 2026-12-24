package com.pipeline.report.module.template.web.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 发布模板版本请求 DTO。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PublishTemplateRequest(
        Integer expectedDraftRev,
        String requestId
) {
}
