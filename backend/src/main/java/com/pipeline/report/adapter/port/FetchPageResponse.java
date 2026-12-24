package com.pipeline.report.adapter.port;

import java.util.List;
import java.util.Map;

/**
 * 外部接口分页取数响应值对象（防腐端口层，ARCH-01：仅依赖 JDK，不含 Lombok/Spring）。
 */
public class FetchPageResponse {

    private boolean success;
    private String sourceBatch;
    private String errorMessage;
    private int pageNo;
    private int totalPages;
    private int totalCount;
    private boolean hasMore;
    private List<String> expectedFields;
    private List<Map<String, Object>> rows;

    public FetchPageResponse() {
    }

    public boolean isSuccess() {
        return success;
    }

    public void setSuccess(boolean success) {
        this.success = success;
    }

    public String getSourceBatch() {
        return sourceBatch;
    }

    public void setSourceBatch(String sourceBatch) {
        this.sourceBatch = sourceBatch;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public int getPageNo() {
        return pageNo;
    }

    public void setPageNo(int pageNo) {
        this.pageNo = pageNo;
    }

    public int getTotalPages() {
        return totalPages;
    }

    public void setTotalPages(int totalPages) {
        this.totalPages = totalPages;
    }

    public int getTotalCount() {
        return totalCount;
    }

    public void setTotalCount(int totalCount) {
        this.totalCount = totalCount;
    }

    public boolean isHasMore() {
        return hasMore;
    }

    public void setHasMore(boolean hasMore) {
        this.hasMore = hasMore;
    }

    public List<String> getExpectedFields() {
        return expectedFields;
    }

    public void setExpectedFields(List<String> expectedFields) {
        this.expectedFields = expectedFields;
    }

    public List<Map<String, Object>> getRows() {
        return rows;
    }

    public void setRows(List<Map<String, Object>> rows) {
        this.rows = rows;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private final FetchPageResponse resp = new FetchPageResponse();

        public Builder success(boolean v) {
            resp.setSuccess(v);
            return this;
        }

        public Builder sourceBatch(String v) {
            resp.setSourceBatch(v);
            return this;
        }

        public Builder errorMessage(String v) {
            resp.setErrorMessage(v);
            return this;
        }

        public Builder pageNo(int v) {
            resp.setPageNo(v);
            return this;
        }

        public Builder totalPages(int v) {
            resp.setTotalPages(v);
            return this;
        }

        public Builder totalCount(int v) {
            resp.setTotalCount(v);
            return this;
        }

        public Builder hasMore(boolean v) {
            resp.setHasMore(v);
            return this;
        }

        public Builder expectedFields(List<String> v) {
            resp.setExpectedFields(v);
            return this;
        }

        public Builder rows(List<Map<String, Object>> v) {
            resp.setRows(v);
            return this;
        }

        public FetchPageResponse build() {
            return resp;
        }
    }
}
