package com.pipeline.report.module.template.web.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * 导出跨环境模板配置包请求 DTO。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ExportConfigBundleRequest(
        List<Long> tmplGids,
        List<Long> tmplVersionGids,
        String sourceMode
) {
    public String effectiveSourceMode() {
        return (sourceMode != null && !sourceMode.isBlank()) ? sourceMode : "PREFER_PUBLISHED";
    }
}
