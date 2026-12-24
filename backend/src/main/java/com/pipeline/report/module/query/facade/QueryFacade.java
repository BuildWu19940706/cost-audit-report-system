package com.pipeline.report.module.query.facade;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * {@code module.query} 跨模块公开契约（供 {@code module.excel} 导出查询类工作簿等只读消费）。
 */
// @feature query-material @rule M11
public interface QueryFacade {

    /** 按资料实例执行只读查询（支持单单位/多单位与筛选，includeAllRows=true 仅限服务端内部导出通道）。 */
    Map<String, Object> executeMaterialQuery(Long relUnitGid, String blockKey, List<String> compIds,
                                             Map<String, Object> filters, int pageNo, int pageSize, boolean includeAllRows);

    /** 按模板版本执行动态查询报表。 */
    Map<String, Object> executeTemplateQuery(Long tmplVersionGid, Object taskGid, Object dataVersionGid,
                                             Map<String, Object> filters, int pageNo, int pageSize, boolean includeAllRows);

    /** 查询资料全量 CSV 受控导出到临时文件（超限抛 VALIDATION_ERROR）。 */
    Path exportQueryCsvToTempFile(Long relUnitGid, String blockKey, List<String> compIds, Map<String, Object> filters);
}
