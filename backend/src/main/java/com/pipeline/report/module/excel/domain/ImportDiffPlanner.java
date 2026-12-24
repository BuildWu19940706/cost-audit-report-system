package com.pipeline.report.module.excel.domain;

import com.pipeline.report.shared.error.BizException;

import java.util.*;

import static com.pipeline.report.module.excel.domain.ExcelBlockRules.editableFieldCodes;

/** 只读快照与文件行。删除与新增分别表达，避免清空当期误复用旧主键。 */
public final class ImportDiffPlanner {
    private ImportDiffPlanner() {}

    public record Change(String operation, String recordKey, Map<String, Object> payload) {}

    // @feature excel-io @rule AT72
    @SuppressWarnings("unchecked")
    public static List<Change> plan(String mode, Map<String, Object> block, List<Map<String, Object>> columns,
                                    List<String> keys, List<Map<String, Object>> current, List<Map<String, Object>> file) {
        String bk = String.valueOf(block.get("blockKey"));
        Set<String> editable = editableFieldCodes(block);
        Map<String, Map<String, Object>> existing = new LinkedHashMap<>();
        Map<String, String> byBusinessKey = new HashMap<>();
        boolean sync = "SYNC_KEYS".equals(mode);
        for (var row : current) {
            String id = String.valueOf(row.get("recordKey"));
            existing.put(id, values(row));
            if (sync && !keys.isEmpty()) {
                String key = buildCompositeBizKey(values(row), keys);
                if (key != null) byBusinessKey.putIfAbsent(key, id);
            }
        }
        Set<String> carry = new HashSet<>();
        List<Change> result = new ArrayList<>();
        if ("REPLACE_PERIOD".equals(mode)) {
            Set<Object> included = new HashSet<>();
            columns.forEach(c -> included.add(c.get("fieldCode")));
            for (var field : (List<Map<String, Object>>) block.getOrDefault("fields", List.of())) {
                String code = Objects.toString(field.get("fieldCode"), "");
                if (included.contains(code) && !editable.contains(code)
                        && !Set.of("ITEM_CODE", "ITEM_NAME", "FIXED_ITEM").contains(Objects.toString(field.get("role"), ""))) {
                    carry.add(code);
                }
            }
            existing.keySet().forEach(id -> result.add(delete(id)));
        }
        Set<String> matched = new HashSet<>();
        Set<String> businessKeys = new HashSet<>();
        for (int index = 0; index < file.size(); index++) {
            var row = file.get(index);
            int rowIdx = index + 1;
            String id = Objects.toString(row.get("recordKey"), null);
            Map<String, Object> filtered = new LinkedHashMap<>(values(row));
            filtered.keySet().retainAll(editable);
            switch (mode) {
                case "UPDATE_ONLY" -> {
                    id = Objects.toString(id, "").trim();
                    if (id.isEmpty()) throw new BizException("VALIDATION_ERROR",
                            "第 " + rowIdx + " 行为新增行（缺少隐藏行主键），当前明细块禁止通过 Excel 导入新增");
                    if (!matched.add(id)) throw new BizException("DUPLICATE_KEY",
                            "上传 Excel 中块 [" + bk + "] 存在重复的行主键 [" + id + "]，禁止复制已有行导入");
                    if (!existing.containsKey(id)) throw new BizException("VALIDATION_ERROR",
                            "第 " + rowIdx + " 行的记录 [" + id + "] 在当前数据中不存在或已被删除，无法覆盖更新");
                }
                case "REPLACE_PERIOD" -> {
                    var previous = existing.get(id);
                    if (previous != null) {
                        for (String code : carry) if (previous.containsKey(code)) filtered.put(code, previous.get(code));
                    }
                    id = null;
                }
                case "APPEND" -> id = null;
                case "SYNC_KEYS" -> {
                    if (keys.isEmpty()) {
                        if (!existing.containsKey(id) || !matched.add(id)) id = null;
                    } else {
                        String key = buildCompositeBizKey(values(row), keys);
                        if (key == null) throw new BizException("VALIDATION_ERROR",
                                "按主键同步模式(SYNC_KEYS)下，块 [" + bk + "] 第 " + rowIdx + " 行缺少必填业务主键字段: " + keys);
                        if (!businessKeys.add(key)) throw new BizException("DUPLICATE_KEY",
                                "上传 Excel 中块 [" + bk + "] 存在重复的业务主键 [" + key + "]，拒绝同步导入");
                        id = byBusinessKey.get(key);
                        if (id == null) keys.forEach(k -> filtered.put(k, values(row).get(k)));
                        else matched.add(id);
                    }
                }
                default -> throw new BizException("VALIDATION_ERROR", "不支持的明细标准导入模式: " + mode);
            }
            result.add(id == null ? new Change("INSERT", null, Map.of("values", filtered))
                    : new Change("UPDATE", id, Map.of("recordKey", id, "values", filtered)));
        }
        if (sync) for (String id : existing.keySet()) if (!matched.contains(id)) result.add(delete(id));
        return List.copyOf(result);
    }

    private static Change delete(String id) {
        return new Change("DELETE", id, Map.of("recordKey", id));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> values(Map<String, Object> row) {
        return (Map<String, Object>) row.getOrDefault("values", Map.of());
    }

    private static String buildCompositeBizKey(Map<String, Object> values, List<String> keyFields) {
        if (values == null || keyFields.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keyFields.size(); i++) {
            Object v = values.get(keyFields.get(i));
            if (v == null || v.toString().trim().isEmpty()) {
                return null;
            }
            if (i > 0) sb.append("||");
            sb.append(v.toString().trim());
        }
        return sb.toString();
    }
}
