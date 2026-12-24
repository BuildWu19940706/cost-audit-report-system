package com.pipeline.report.adapter;

import com.pipeline.report.adapter.port.ExternalFetchPort;

import java.util.List;
import java.util.Map;

/**
 * 外部接口取数过渡兼容接口（Wave 1）。
 *
 * <p>继承防腐端口 {@link ExternalFetchPort}，保留嵌套 {@link FetchPageResponse} 值对象以维持
 * 存量代码（{@code ExternalFetchAdapter.FetchPageResponse}）与并行票 T07 的无痛编译。
 * 嵌套值对象协变覆盖端口层的 {@link com.pipeline.report.adapter.port.FetchPageResponse}，
 * 由 {@code adapter.mock.MockExternalFetchAdapter} 同时满足两套接口。Wave 3 删除本接口后
 * 统一迁移至端口层值对象。</p>
 */
public interface ExternalFetchAdapter extends ExternalFetchPort {

    /**
     * 过渡兼容嵌套值对象：继承端口层 {@link com.pipeline.report.adapter.port.FetchPageResponse}
     * 的字段与 getter/setter，仅补充存量 {@code builder()} 契约（返回嵌套类型）。
     */
    class FetchPageResponse extends com.pipeline.report.adapter.port.FetchPageResponse {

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

    @Override
    FetchPageResponse fetchPage(String resourceCode, Map<String, Object> params, int pageNo, int pageSize);
}
