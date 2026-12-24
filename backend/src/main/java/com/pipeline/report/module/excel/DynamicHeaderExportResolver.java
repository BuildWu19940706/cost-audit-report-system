package com.pipeline.report.module.excel;

import java.util.List;
import java.util.Map;

/** 兼容旧导出结果类型。 */
public final class DynamicHeaderExportResolver {
    private DynamicHeaderExportResolver() {}

    public record ResolvedBlockExport(List<Map<String, Object>> resolvedFields,
                                      List<Map<String, Object>> resolvedRows, boolean applied) {}

    public static ResolvedBlockExport resolve(Map<String, Object> block, List<Map<String, Object>> exportFields,
                                              List<Map<String, Object>> dataRows) {
        var result = com.pipeline.report.engine.grid.DynamicHeaderExportResolver.resolve(block, exportFields, dataRows);
        return new ResolvedBlockExport(result.resolvedFields(), result.resolvedRows(), result.applied());
    }

    static boolean isMeaningfulValue(Object value) {
        return com.pipeline.report.engine.grid.DynamicHeaderExportResolver.isMeaningfulValue(value);
    }
}
