package com.pipeline.report.module.template.domain;

import java.util.*;

/**
 * 分项纯校验器 4：实体明细块与实体数据目录物理列一致性校验（AT85，纯内存无 DB 读写）。
 */
// @feature template-designer @rule AT85
public final class EntityBindingValidator {

    @SuppressWarnings("unchecked")
    public List<ValidationIssue> validate(TemplateCheckContext ctx) {
        List<ValidationIssue> issues = new ArrayList<>();
        for (Map<String, Object> b : ctx.blocks()) {
            String bk = String.valueOf(b.get("blockKey"));
            String storageMode = String.valueOf(b.get("storageMode"));
            if (!"ENTITY".equals(storageMode)) {
                continue;
            }
            List<Map<String, Object>> fields = (List<Map<String, Object>>) b.get("fields");
            if (fields == null || fields.isEmpty()) {
                continue;
            }
            String catalogError = ctx.entityCatalogErrorByBlock().get(bk);
            TemplateCheckContext.EntityCatalogSnapshot catalog = ctx.entityCatalogByBlock().get(bk);
            if (catalogError != null) {
                issues.add(ValidationIssue.blocking("ENTITY_CATALOG_MISSING", bk,
                        "实体块未绑定可用实体目录: " + catalogError));
                continue;
            }
            if (catalog == null || !catalog.enabled()) {
                issues.add(ValidationIssue.blocking("ENTITY_CATALOG_MISSING", bk,
                        "实体块未绑定可用实体目录"));
                continue;
            }

            Map<String, Map<String, Object>> catalogByCode = new LinkedHashMap<>();
            for (Map<String, Object> c : catalog.fields()) {
                catalogByCode.put(String.valueOf(c.get("fieldCode")).toUpperCase(Locale.ROOT), c);
            }

            Set<String> fieldCodes = new LinkedHashSet<>();
            for (Map<String, Object> f : fields) {
                String code = String.valueOf(f.get("fieldCode") == null ? "" : f.get("fieldCode"))
                        .trim().toUpperCase(Locale.ROOT);
                String fieldKey = String.valueOf(f.get("fieldKey"));
                Map<String, Object> c = catalogByCode.get(code);
                if (c == null) {
                    issues.add(ValidationIssue.blockingField("ENTITY_FIELD_UNKNOWN", bk, fieldKey,
                            "实体字段编码不是目录物理列: " + f.get("fieldCode")));
                    continue;
                }
                fieldCodes.add(code);
                String expectType = String.valueOf(c.get("dataType"));
                String actualType = String.valueOf(f.get("dataType"));
                if (!expectType.equalsIgnoreCase(actualType)) {
                    issues.add(ValidationIssue.blockingField("ENTITY_TYPE_MISMATCH", bk, fieldKey,
                            "实体字段 [" + code + "] 类型必须以目录为准（应为 " + expectType + "，当前 " + actualType + "）"));
                }
                String storagePath = String.valueOf(f.get("storagePath") == null ? "" : f.get("storagePath"))
                        .toUpperCase(Locale.ROOT);
                if (!code.equals(storagePath)) {
                    issues.add(ValidationIssue.blockingField("ENTITY_STORAGE_MISMATCH", bk, fieldKey,
                            "实体字段 [" + code + "] 存储路径必须是同名物理列，当前为 " + storagePath));
                }
            }

            for (String code : catalogByCode.keySet()) {
                if (!fieldCodes.contains(code)) {
                    issues.add(ValidationIssue.blocking("ENTITY_COLUMNS_MISSING", bk,
                            "实体块缺少目录物理列: " + code));
                }
            }
        }
        return issues;
    }
}
