package com.pipeline.report.adapter.port;

import java.util.Map;

/**
 * 外部接口取数防腐端口（ArchUnit ARCH-01：仅依赖 JDK / shared / adapter.port）。
 */
public interface ExternalFetchPort {

    /** 分页拉取外部接口数据。 */
    FetchPageResponse fetchPage(String resourceCode, Map<String, Object> params, int pageNo, int pageSize);
}
