package com.pipeline.report.module.template.web.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 跨环境模板配置包预检与导入请求 DTO（同时兼容多模板包与单模板定义格式）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ConfigBundleImportRequest(
        String schemaFormat,
        String schemaVersion,
        List<Map<String, Object>> templates,
        String tmplCode,
        String tmplName,
        String scopeType,
        Map<String, Object> manifest,
        List<Map<String, Object>> blocks
) {
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        if (schemaFormat != null) m.put("schemaFormat", schemaFormat);
        if (schemaVersion != null) m.put("schemaVersion", schemaVersion);
        if (templates != null) m.put("templates", templates);
        if (tmplCode != null) m.put("tmplCode", tmplCode);
        if (tmplName != null) m.put("tmplName", tmplName);
        if (scopeType != null) m.put("scopeType", scopeType);
        if (manifest != null) m.put("manifest", manifest);
        if (blocks != null) m.put("blocks", blocks);
        return m;
    }
}
