package com.pipeline.report.module.template.web.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 保存模板草稿请求 DTO。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SaveDraftRequest(
        Integer expectedDraftRev,
        Map<String, Object> manifest,
        List<Map<String, Object>> blocks
) {
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        if (expectedDraftRev != null) m.put("expectedDraftRev", expectedDraftRev);
        if (manifest != null) m.put("manifest", manifest);
        if (blocks != null) m.put("blocks", blocks);
        return m;
    }
}
