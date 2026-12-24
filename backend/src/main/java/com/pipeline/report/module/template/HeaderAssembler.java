package com.pipeline.report.module.template;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.*;

/**
 * 多层表头组装器（M20 / M21 / AT25～AT28）。
 * 根据每个字段的 upperHeaderPath（如 "管输业务/2023年"）与末级 fieldName 组装：
 * - 各上层的合并分组对象数组（caption, startIndex, colSpan，0-based）
 * - 最末级全部叶列标题数组
 * 仅合并连续且完整祖先路径相同的列；页面可见列与导出列分别调用以保证索引不偏移。
 */
public final class HeaderAssembler {

    private HeaderAssembler() {}

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class HeaderGroup {
        private String caption;
        private int startIndex;
        private int colSpan;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AssembledHeader {
        private int depth;
        private List<List<HeaderGroup>> groupLevels;
        private List<String> leafTitles;
        private List<String> leafFieldKeys;
    }

    public static List<String> parseHeaderPath(Object rawPath) {
        return com.pipeline.report.engine.grid.HeaderAssembler.parseHeaderPath(rawPath);
    }

    public static AssembledHeader assemble(List<Map<String, Object>> fields, boolean forExport) {
        var header = com.pipeline.report.engine.grid.HeaderAssembler.assemble(fields, forExport);
        List<List<HeaderGroup>> levels = new ArrayList<>();
        for (var level : header.groupLevels()) {
            List<HeaderGroup> groups = new ArrayList<>();
            for (var group : level) {
                groups.add(new HeaderGroup(group.caption(), group.startIndex(), group.colSpan()));
            }
            levels.add(groups);
        }
        return new AssembledHeader(header.depth(), levels, header.leafTitles(), header.leafFieldKeys());
    }
}
