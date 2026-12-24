package com.pipeline.report.module.query;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 过渡兼容委托壳（保留旧包路径供 Wave 3 T15 切换至 {@link com.pipeline.report.module.query.facade.QueryFacade} 前的调用方与既有测试平滑运行）。
 */
// @feature query-material @rule M11
@Service
public class QueryReportService {

    private final com.pipeline.report.module.query.application.QueryReportService delegate;

    public QueryReportService(
            @Qualifier("queryReportApplicationService")
            com.pipeline.report.module.query.application.QueryReportService delegate) {
        this.delegate = delegate;
    }

    public Map<String, Object> executeMaterialQuery(Long relUnitGid, String blockKey, List<String> compIds,
                                                    Map<String, Object> filters, int pageNo, int pageSize) {
        return delegate.executeMaterialQuery(relUnitGid, blockKey, compIds, filters, pageNo, pageSize);
    }

    public Map<String, Object> executeMaterialQuery(Long relUnitGid, String blockKey, List<String> compIds,
                                                    Map<String, Object> filters, int pageNo, int pageSize, boolean includeAllRows) {
        return delegate.executeMaterialQuery(relUnitGid, blockKey, compIds, filters, pageNo, pageSize, includeAllRows);
    }

    public Map<String, Object> executeTemplateQuery(Long tmplVersionGid, Object taskGid, Object dataVersionGid,
                                                    Map<String, Object> filters, int pageNo, int pageSize) {
        return delegate.executeTemplateQuery(tmplVersionGid, taskGid, dataVersionGid, filters, pageNo, pageSize);
    }

    public Map<String, Object> executeTemplateQuery(Long tmplVersionGid, Object taskGid, Object dataVersionGid,
                                                    Map<String, Object> filters, int pageNo, int pageSize, boolean includeAllRows) {
        return delegate.executeTemplateQuery(tmplVersionGid, taskGid, dataVersionGid, filters, pageNo, pageSize, includeAllRows);
    }

    public Path exportQueryCsvToTempFile(Long relUnitGid, String blockKey, List<String> compIds, Map<String, Object> filters) {
        return delegate.exportQueryCsvToTempFile(relUnitGid, blockKey, compIds, filters);
    }
}
