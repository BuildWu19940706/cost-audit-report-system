package com.pipeline.report.module.template.web.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 创建模板（空白新建或从已发布版本复制）请求 DTO。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CreateTemplateRequest(
        String tmplCode,
        String tmplName,
        String scopeType,
        Long ownerTaskGid,
        Long copyFromVersionGid,
        String reportTitle,
        String unitInfo,
        String instructions,
        String tableType,
        String storageMode,
        String businessType,
        Long resourceGid,
        List<Map<String, Object>> blocks
) {
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        if (tmplCode != null) m.put("tmplCode", tmplCode);
        if (tmplName != null) m.put("tmplName", tmplName);
        if (scopeType != null) m.put("scopeType", scopeType);
        if (ownerTaskGid != null) m.put("ownerTaskGid", ownerTaskGid);
        if (copyFromVersionGid != null) m.put("copyFromVersionGid", copyFromVersionGid);
        if (reportTitle != null) m.put("reportTitle", reportTitle);
        if (unitInfo != null) m.put("unitInfo", unitInfo);
        if (instructions != null) m.put("instructions", instructions);
        if (tableType != null) m.put("tableType", tableType);
        if (storageMode != null) m.put("storageMode", storageMode);
        if (businessType != null) m.put("businessType", businessType);
        if (resourceGid != null) m.put("resourceGid", resourceGid);
        if (blocks != null) m.put("blocks", blocks);
        return m;
    }
}
