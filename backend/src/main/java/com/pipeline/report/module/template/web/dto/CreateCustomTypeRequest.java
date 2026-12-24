package com.pipeline.report.module.template.web.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 新建自定义报表类型请求 DTO。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CreateCustomTypeRequest(
        String typeCode,
        String typeName,
        String tableType,
        String storageMode,
        Long resourceGid,
        String description
) {
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        if (typeCode != null) m.put("typeCode", typeCode);
        if (typeName != null) m.put("typeName", typeName);
        if (tableType != null) m.put("tableType", tableType);
        if (storageMode != null) m.put("storageMode", storageMode);
        if (resourceGid != null) m.put("resourceGid", resourceGid);
        if (description != null) m.put("description", description);
        return m;
    }
}
