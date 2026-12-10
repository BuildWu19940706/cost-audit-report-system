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

    /**
     * 将字段的 {@code headerPath} 解析为多级表头路径段列表。
     * 支持列表与字符串两种输入；字符串**仅**支持 {@code /} 作为层级分隔符（与前端 {@code utils/headerTree.ts} 一致），
     * 并通过 {@code \/} 转义保留表头标题中字面意义的斜杠。{@code >} 与 {@code |} 视为普通字符，不再切分层级。
     */
    public static List<String> parseHeaderPath(Object rawPath) {
        if (rawPath == null) return List.of();
        if (rawPath instanceof List<?> list) {
            return list.stream().filter(Objects::nonNull).map(Object::toString)
                    .map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
        List<String> segments = new ArrayList<>();
        String path = rawPath.toString();
        StringBuilder segment = new StringBuilder();
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '\\' && i + 1 < path.length() && path.charAt(i + 1) == '/') {
                segment.append('/');
                i++;
            } else if (c == '/') {
                if (!segment.toString().isBlank()) segments.add(segment.toString().trim());
                segment.setLength(0);
            } else {
                segment.append(c);
            }
        }
        if (!segment.toString().isBlank()) segments.add(segment.toString().trim());
        return segments;
    }

    /**
     * 将有序字段列表装配为多级合并表头结构（供前端渲染与 Excel 导出共用）。
     * <p>
     * 若字段携带 {@code _headerGroupKeyPath}（由 {@code DynamicHeaderExportResolver} 注入），
     * 则使用该原始路径作为相邻分组合并边界键，使展示文案与合并边界解耦。
     *
     * @param fields    数据块字段定义列表
     * @param forExport {@code true} 按 {@code exportable} 过滤（导出用），{@code false} 按 {@code visible} 过滤（前端用）
     */
    public static AssembledHeader assemble(List<Map<String, Object>> fields, boolean forExport) {
        List<Map<String, Object>> filtered = fields.stream()
                .filter(f -> {
                    if (forExport) {
                        Object exp = f.get("exportable");
                        return exp == null || Boolean.TRUE.equals(exp);
                    } else {
                        Object vis = f.get("visible");
                        return vis == null || Boolean.TRUE.equals(vis);
                    }
                })
                .toList();

        List<List<String>> paths = new ArrayList<>();
        List<List<String>> keyPaths = new ArrayList<>();
        List<String> leafTitles = new ArrayList<>();
        List<String> leafKeys = new ArrayList<>();
        int maxUpperDepth = 0;

        for (Map<String, Object> f : filtered) {
            List<String> segments = parseHeaderPath(f.get("headerPath"));
            List<String> keys = f.containsKey("_headerGroupKeyPath")
                    ? parseHeaderPath(f.get("_headerGroupKeyPath")) : segments;
            keyPaths.add(keys.size() == segments.size() ? keys : segments);
            maxUpperDepth = Math.max(maxUpperDepth, segments.size());
            paths.add(segments);
            leafTitles.add(f.get("fieldName") != null ? f.get("fieldName").toString() : "");
            leafKeys.add(f.get("fieldKey") != null ? f.get("fieldKey").toString() : "");
        }

        List<List<HeaderGroup>> levels = new ArrayList<>();
        for (int lvl = 0; lvl < maxUpperDepth; lvl++) {
            List<HeaderGroup> levelGroups = new ArrayList<>();
            int idx = 0;
            while (idx < paths.size()) {
                List<String> curPath = paths.get(idx);
                if (lvl >= curPath.size()) {
                    idx++;
                    continue;
                }
                List<String> curPrefix = keyPaths.get(idx).subList(0, lvl + 1);
                String caption = curPath.get(lvl);
                int start = idx;
                int span = 1;
                while (idx + span < paths.size()) {
                    List<String> nextPath = keyPaths.get(idx + span);
                    if (lvl < nextPath.size() && nextPath.subList(0, lvl + 1).equals(curPrefix)) {
                        span++;
                    } else {
                        break;
                    }
                }
                levelGroups.add(HeaderGroup.builder()
                        .caption(caption)
                        .startIndex(start)
                        .colSpan(span)
                        .build());
                idx += span;
            }
            levels.add(levelGroups);
        }

        return AssembledHeader.builder()
                .depth(maxUpperDepth + 1)
                .groupLevels(levels)
                .leafTitles(leafTitles)
                .leafFieldKeys(leafKeys)
                .build();
    }
}
