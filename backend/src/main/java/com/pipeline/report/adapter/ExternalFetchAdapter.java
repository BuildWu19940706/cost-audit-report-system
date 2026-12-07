package com.pipeline.report.adapter;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

public interface ExternalFetchAdapter {

    FetchPageResponse fetchPage(String resourceCode, Map<String, Object> params, int pageNo, int pageSize);

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    class FetchPageResponse {
        private boolean success;
        private String sourceBatch;
        private String errorMessage;
        private int pageNo;
        private int totalPages;
        private int totalCount;
        private boolean hasMore;
        private List<String> expectedFields;
        private List<Map<String, Object>> rows;
    }
}
