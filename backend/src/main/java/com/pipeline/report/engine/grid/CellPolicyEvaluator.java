package com.pipeline.report.engine.grid;

import java.util.Map;

/** 仅判定模板约束。调用方负责比对旧值、鉴权及写入状态。 */
// @feature template-designer @rule R57
public final class CellPolicyEvaluator {
    private CellPolicyEvaluator() {}

    public record Policy(String dataType, boolean editable, Object defaultValue,
                         boolean formula, boolean requiresOverridePermission) {
        public boolean acceptsManualValue(Object value) {
            return acceptsManualValue(value, false);
        }

        public boolean acceptsManualValue(Object value, boolean hasOverridePermission) {
            if (formula) return requiresOverridePermission && hasOverridePermission;
            return editable || value == null || defaultValue != null && defaultValue.toString().equals(value.toString());
        }
    }

    // @feature template-designer @rule R57
    public static Policy evaluate(Map<String, Object> field, Map<String, Object> item, boolean formulaTarget) {
        Map<?, ?> cells = item != null && item.get("cellConfig") instanceof Map<?, ?> map ? map : Map.of();
        String key = String.valueOf(field.get("fieldKey"));
        Map<?, ?> cell = cells.get(key) instanceof Map<?, ?> config ? config : Map.of();
        // 保存约束按字段键匹配。仅类型解析兼容历史字段编码。
        Object byCode = field.get("fieldCode") == null ? null : cells.get(field.get("fieldCode"));
        Object type = cells.get(key) == null && byCode instanceof Map<?, ?> fallback
                ? fallback.get("dataType") : cell.get("dataType");
        String dataType = type == null || type.toString().isBlank()
                ? String.valueOf(field.getOrDefault("dataType", "TEXT")) : type.toString();
        Object preset = cell.get("defaultValue") != null ? cell.get("defaultValue") : field.get("defaultValue");
        boolean readonly = Boolean.TRUE.equals(cell.get("readonly")) || "FIXED_TEXT".equals(cell.get("kind"))
                || cell.isEmpty() && (Boolean.TRUE.equals(field.get("readonly")) || Boolean.FALSE.equals(field.get("editable")));
        boolean exempt = "ITEM_CODE".equals(field.get("role")) || "ITEM_NAME".equals(field.get("role"));
        boolean formula = formulaTarget || "RESULT".equals(cell.get("kind"));
        boolean overridable = Boolean.TRUE.equals(cell.get("allowManualOverride"))
                || Boolean.TRUE.equals(field.get("formulaOverridable"));
        return new Policy(dataType, !formula && (!readonly || exempt), preset, formula, formula && overridable);
    }
}
