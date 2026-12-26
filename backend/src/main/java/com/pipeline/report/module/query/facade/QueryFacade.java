package com.pipeline.report.module.query.facade;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * {@code module.query} 跨模块公开契约（供 {@code module.excel} 导出查询类工作簿等只读消费）。
 */
// @feature query-material @rule M11 @rule AT100 @rule AT103 @rule AT106
public interface QueryFacade {

    /** 按资料实例执行单页中台联合分页查询（每次仅发一次业务分页请求）。 */
    Map<String, Object> executeMaterialQuery(Long relUnitGid, String blockKey, List<String> compIds,
                                             Map<String, Object> filters, int pageNo, int pageSize, boolean includeAllRows);

    /** 按模板版本执行动态查询报表。 */
    Map<String, Object> executeTemplateQuery(Long tmplVersionGid, Object taskGid, Object dataVersionGid,
                                             List<String> compIds, Map<String, Object> filters,
                                             int pageNo, int pageSize, boolean includeAllRows);

    default Map<String, Object> executeTemplateQuery(Long tmplVersionGid, Object taskGid, Object dataVersionGid,
                                                     Map<String, Object> filters, int pageNo, int pageSize, boolean includeAllRows) {
        return executeTemplateQuery(tmplVersionGid, taskGid, dataVersionGid, null, filters, pageNo, pageSize, includeAllRows);
    }

    /** 文件渲染所需的只读数据，嵌套单元格与字段配置不可被调用方修改。 */
    record QueryExportData(String title, Map<String, Object> block, List<Map<String, Object>> rows,
                           int selectedCount, int rowNoStart) {
        public QueryExportData {
            block = com.pipeline.report.shared.value.ImmutableData.deepCopyMap(block);
            rows = com.pipeline.report.shared.value.ImmutableData.deepCopyRows(rows);
        }
    }

    /** 按导出范围（ALL / FILTERED / CURRENT_PAGE）加载查询块导出数据与列元信息（供普通 Excel 导出复用）。 */
    QueryExportData loadQueryExportData(Long relUnitGid, String blockKey, List<String> compIds,
                                            Map<String, Object> filters, String exportScope,
                                            int pageNo, int pageSize, String pageSnapshotId);

    /** 查询资料受控 CSV 导出到临时文件（支持 ALL / FILTERED / CURRENT_PAGE 与快照一致性，超限抛 VALIDATION_ERROR）。 */
    Path exportQueryCsvToTempFile(Long relUnitGid, String blockKey, List<String> compIds,
                                  Map<String, Object> filters, String exportScope,
                                  int pageNo, int pageSize, String pageSnapshotId);

    default Path exportQueryCsvToTempFile(Long relUnitGid, String blockKey, List<String> compIds, Map<String, Object> filters) {
        return exportQueryCsvToTempFile(relUnitGid, blockKey, compIds, filters, "FILTERED", 1, 500, null);
    }
}
