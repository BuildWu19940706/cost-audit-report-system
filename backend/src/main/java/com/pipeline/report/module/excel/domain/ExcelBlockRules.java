package com.pipeline.report.module.excel.domain;

import com.pipeline.report.shared.error.BizException;

import java.util.*;

public final class ExcelBlockRules {
    private ExcelBlockRules() {}

    public static final String WHOLE_REPORT_IMPORT_DISABLED_MESSAGE =
            "整表导出文件不支持回导。请进入对应数据块，下载标准回导文件后再上传。";

    public static final String SINGLE_BLOCK_IMPORT_MESSAGE =
            "当前数据块仅支持回导由本块导出的标准回导文件，请先在本块下载标准回导文件后再回导";
    @SuppressWarnings("unchecked")
    public static Map<String, Map<String, Object>> templateBlocksByKey(Map<String, Object> tmplDef) {
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (Map<String, Object> block : (List<Map<String, Object>>) tmplDef.get("blocks")) {
            byKey.put(String.valueOf(block.get("blockKey")), block);
        }
        return byKey;
    }

    // @feature excel-io @rule AT71
    public static Map<String, Object> requireFillBlock(Map<String, Map<String, Object>> blockByKey, String blockKey) {
        Map<String, Object> block = blockByKey.get(blockKey);
        if (block == null || "QUERY".equals(block.get("tableType"))) {
            throw new BizException("VALIDATION_ERROR", "请选择当前模板中的填报数据块：" + blockKey);
        }
        return block;
    }

    // @feature excel-io @rule AT72
    public static String resolveExcelImportPolicy(Map<String, Object> block) {
        if (!"DETAIL".equals(block.get("tableType"))) {
            return "FULL";
        }
        if (block.get("queryConfig") instanceof Map<?, ?> cfg) {
            String policy = Objects.toString(cfg.get("excelImportPolicy"), "").trim().toUpperCase(Locale.ROOT);
            if (Set.of("FULL", "UPDATE_ONLY", "DISABLED").contains(policy)) return policy;
            if (Boolean.FALSE.equals(cfg.get("allowExcelImport"))) return "DISABLED";
        }
        return "FULL";
    }

    // @feature excel-io @rule AT71 @rule AT72
    public static void checkExcelImportAllowed(Map<String, Object> block, boolean targeted, String detailMode) {
        if (!"DETAIL".equals(block.get("tableType"))) return;
        String policy = resolveExcelImportPolicy(block);
        if ("DISABLED".equals(policy)) {
            String message = targeted ? "模板已禁止该明细块 Excel 导入" : "模板已禁止明细块「" + block.get("blockName") + "」Excel 导入";
            throw new BizException("VALIDATION_ERROR", message);
        }
        if ("UPDATE_ONLY".equals(policy) && detailMode != null && !"UPDATE_ONLY".equals(detailMode)) {
            String message = targeted
                    ? "该明细块仅允许覆盖更新已有行（UPDATE_ONLY），不支持新增、替换或追加导入"
                    : "明细块「" + block.get("blockName") + "」仅允许覆盖更新已有行（UPDATE_ONLY），不支持 " + detailMode + " 导入";
            throw new BizException("VALIDATION_ERROR", message);
        }
    }

    // @feature excel-io @rule AT71 @rule AT72 @rule AT108 @rule AT109
    public static Set<String> validateImportBlocks(Map<String, Map<String, Object>> blockByKey,
                                                     List<Map<String, Object>> blocks, String targetBlockKey, String detailMode) {
        if (targetBlockKey == null || targetBlockKey.isBlank()) {
            throw new BizException("VALIDATION_ERROR", WHOLE_REPORT_IMPORT_DISABLED_MESSAGE);
        }
        if (blocks == null || blocks.size() != 1 || !targetBlockKey.equals(blocks.get(0).get("blockKey"))) {
            throw new BizException("VALIDATION_ERROR", SINGLE_BLOCK_IMPORT_MESSAGE);
        }
        Set<String> keys = new LinkedHashSet<>();
        for (Map<String, Object> entry : blocks) {
            String key = String.valueOf(entry.get("blockKey"));
            Map<String, Object> block = blockByKey.get(key);
            if (block == null || "QUERY".equals(block.get("tableType"))
                    || !Objects.equals(block.get("tableType"), entry.get("tableType")) || !keys.add(key)) {
                throw new BizException("VALIDATION_ERROR", "Excel 数据块与当前模板不符：" + key);
            }
            checkExcelImportAllowed(block, true, detailMode);
        }
        return keys;
    }

    /**
     * 筛选数据块中允许人工编辑且非公式计算目标的字段编码集合（排除固定项目列、只读列及 CALC 规则目标列）。
     * 用于多单位合并导出/回导（UPDATE_ONLY）时的行级指纹计算范围限定。
     */
    @SuppressWarnings("unchecked")
    // @feature excel-io @rule AT72
    public static Set<String> editableFieldCodes(Map<String, Object> tmplBlock) {
        Set<String> calcTargetKeys = new HashSet<>();
        Set<String> calcTargetCodes = new HashSet<>();
        for (Map<String, Object> rule : (List<Map<String, Object>>) tmplBlock.getOrDefault("rules", List.of())) {
            if ("CALC".equals(rule.get("rulePurpose"))) {
                if (rule.get("target") instanceof Map<?, ?> target) {
                    if (target.get("fieldKey") != null) calcTargetKeys.add(String.valueOf(target.get("fieldKey")));
                    if (target.get("fieldCode") != null) calcTargetCodes.add(String.valueOf(target.get("fieldCode")));
                }
                if (rule.get("targetFieldKey") != null) calcTargetKeys.add(String.valueOf(rule.get("targetFieldKey")));
                if (rule.get("targetFieldCode") != null) calcTargetCodes.add(String.valueOf(rule.get("targetFieldCode")));
            }
        }
        Set<String> editable = new LinkedHashSet<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) tmplBlock.getOrDefault("fields", List.of())) {
            String role = f.get("role") != null ? f.get("role").toString() : "";
            if ("ITEM_CODE".equals(role) || "ITEM_NAME".equals(role) || "FIXED_ITEM".equals(role)) continue;
            if (Boolean.FALSE.equals(f.get("editable")) || Boolean.TRUE.equals(f.get("readonly")) || Boolean.TRUE.equals(f.get("fixedItem"))) {
                continue;
            }
            String fk = f.get("fieldKey") != null ? String.valueOf(f.get("fieldKey")) : "";
            String fc = f.get("fieldCode") != null ? String.valueOf(f.get("fieldCode")) : "";
            if (calcTargetKeys.contains(fk) || calcTargetCodes.contains(fc)) continue;
            if (!fc.isBlank()) editable.add(fc);
        }
        return editable;
    }
}
