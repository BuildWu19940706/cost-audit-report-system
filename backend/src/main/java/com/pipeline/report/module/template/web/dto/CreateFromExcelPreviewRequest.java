package com.pipeline.report.module.template.web.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 根据标准 Excel 预检结果批量创建模板草稿请求 DTO。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CreateFromExcelPreviewRequest(
        Long ownerTaskGid,
        List<Map<String, Object>> templates
) {
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        if (ownerTaskGid != null) m.put("ownerTaskGid", ownerTaskGid);
        if (templates != null) m.put("templates", templates);
        return m;
    }
}
