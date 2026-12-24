package com.pipeline.report.adapter.port;

import java.util.Map;

/**
 * 外部接口取数防腐端口（ArchUnit ARCH-01：仅依赖 JDK / shared / adapter.port）。
 *
 * <p>原 {@code adapter.ExternalFetchAdapter} 作为过渡兼容接口继承本端口，
 * 其嵌套 {@code FetchPageResponse} 协变覆盖本端口返回值对象，
 * 由 {@code adapter.mock.MockExternalFetchAdapter} 实现。</p>
 */
public interface ExternalFetchPort {

    /** 分页拉取外部接口数据。 */
    FetchPageResponse fetchPage(String resourceCode, Map<String, Object> params, int pageNo, int pageSize);
}
