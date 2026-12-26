package com.pipeline.report.module.template.domain;

import com.pipeline.report.engine.grid.QueryContract;
import com.pipeline.report.engine.grid.BlockDisplayPolicy;
import com.pipeline.report.engine.grid.HeaderAssembler;

import java.util.*;

/**
 * 分项纯校验器 1：块类型、列/项编码唯一、汇总开关、查询配置、动态表头路径与单元格配置一致性校验。
 */
// @feature template-designer @rule M19
public final class BlockStructureValidator {

    private static final Set<String> RESERVED_DTL_CODES = Set.of(
            "REL_UNIT_GID", "TASK_GID", "DATA_VERSION_GID", "RECORD_KEY"
    );
    private static final Set<String> FIXED_ITEM_ROLES = Set.of("ITEM_CODE", "ITEM_NAME", "FIXED_ITEM");

    @SuppressWarnings("unchecked")
    public List<ValidationIssue> validate(TemplateCheckContext ctx) {
        List<ValidationIssue> issues = new ArrayList<>();
        List<Map<String, Object>> blocks = ctx.blocks();
        if (blocks.isEmpty()) {
            issues.add(ValidationIssue.blocking("NO_BLOCKS", "模板至少包含一个数据块"));
            return issues;
        }

        boolean hasQueryBlock = blocks.stream().anyMatch(b -> "QUERY".equals(b.get("tableType")));
        boolean hasFillBlock = blocks.stream().anyMatch(b -> !"QUERY".equals(b.get("tableType")));
        if (hasQueryBlock && hasFillBlock) {
            issues.add(ValidationIssue.blocking("MIXED_QUERY_BLOCK",
                    "查询表数据块不能与维度/明细填报数据块混装在同一模板中，请拆分建表"));
        }

        Set<String> blockKeys = new HashSet<>();
        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            String tableType = String.valueOf(b.get("tableType"));
            String storageMode = String.valueOf(b.get("storageMode"));
            if (!blockKeys.add(bk)) {
                issues.add(ValidationIssue.blocking("DUPLICATE_BLOCK", bk, "数据块编码重复: " + bk));
            }

            Map<String, Object> agg = (Map<String, Object>) b.get("unitAggregation");
            Map<String, Object> rInfo = (Map<String, Object>) b.getOrDefault("reportInfo", Map.of());
            boolean isPreset = Boolean.TRUE.equals(rInfo.get("presetTable"));
            boolean aggEnabled = agg != null && Boolean.TRUE.equals(agg.get("enabled"));
            if (aggEnabled) {
                if (!"DIMENSION".equals(tableType)) {
                    issues.add(ValidationIssue.blocking("DETAIL_AGG_FORBIDDEN", bk,
                            "明细或查询数据块禁止开启跨单位物理归集汇总，请使用多单位穿透查看或规则跨单位聚合"));
                } else if (isPreset || Boolean.TRUE.equals(agg.get("forbidden"))) {
                    issues.add(ValidationIssue.blocking("AGG_FORBIDDEN", bk,
                            "当前数据块已开启预置表/预置列模式，不能同时开启跨单位维度汇总开关"));
                }
            }

            Map<String, Object> qCfg = (Map<String, Object>) b.getOrDefault("queryConfig", Map.of());
            validateQueryConfig(bk, tableType, qCfg, issues);

            List<Map<String, Object>> fields = (List<Map<String, Object>>) b.get("fields");
            if ("DIMENSION".equals(tableType) && Boolean.TRUE.equals(qCfg.get("allowMultiOrgSelect"))) {
                issues.add(ValidationIssue.blocking("DIMENSION_MULTI_ORG_FORBIDDEN", bk,
                        "维度数据块禁止开启多单位查看，请保持单单位查看配置"));
            }
            if ("QUERY".equals(tableType)) {
                validateQueryBlockContract(bk, b, qCfg, fields, ctx, issues);
            }
            if (BlockDisplayPolicy.isEntityDetail(b)
                    && BlockDisplayPolicy.isMultiOrgAllowed(b)
                    && !BlockDisplayPolicy.hasVisibleBusinessOrgField(b)) {
                issues.add(ValidationIssue.warning("ENTITY_MISSING_VISIBLE_ORG_FIELD", bk,
                        "自定义明细已启用多单位查看，当前无可见业务单位列，建议配置业务单位字段"));
            }

            List<Map<String, Object>> items = (List<Map<String, Object>>) b.get("items");
            if (rInfo.get("dynamicHeaderExport") instanceof Map<?, ?> config && Boolean.TRUE.equals(config.get("enabled"))) {
                checkDynamicHeaderExport(bk, tableType, isPreset, config, fields, items, issues);
            }

            if (fields == null || fields.isEmpty()) {
                issues.add(ValidationIssue.blocking("NO_FIELDS", bk, "数据块未配置任何字段"));
                continue;
            }

            Set<String> fCodes = new HashSet<>();
            Set<String> fKeys = new HashSet<>();
            boolean hasItemCodeRole = false;
            for (Map<String, Object> f : fields) {
                String fk = String.valueOf(f.get("fieldKey"));
                String fc = String.valueOf(f.get("fieldCode"));
                if (!fKeys.add(fk)) {
                    issues.add(ValidationIssue.blockingField("DUP_FIELD_KEY", bk, fk, "字段内部身份重复: " + fk));
                }
                if (!fCodes.add(fc)) {
                    issues.add(ValidationIssue.blockingField("DUP_FIELD_CODE", bk, fk, "字段业务编码重复: " + fc));
                }
                if ("ITEM_CODE".equals(f.get("role")) || "itemCode".equals(fc) || "ITEM_CODE".equalsIgnoreCase(fc)) {
                    hasItemCodeRole = true;
                }
                if ("DTL_JSON".equals(storageMode) && RESERVED_DTL_CODES.contains(fc.toUpperCase(Locale.ROOT))) {
                    issues.add(ValidationIssue.blockingField("RESERVED_SYSTEM_CODE", bk, fk,
                            "公共JSON明细业务字段不能占用系统保留编码: " + fc));
                }
                if ("ENUM".equals(f.get("dataType"))) {
                    String ec = f.get("enumCode") != null && !f.get("enumCode").toString().isBlank()
                            ? f.get("enumCode").toString().trim()
                            : (f.get("dictCode") != null ? f.get("dictCode").toString().trim() : "");
                    if (ec.isEmpty()) {
                        issues.add(ValidationIssue.blockingField("MISSING_ENUM_CODE", bk, fk,
                                "枚举字段 [" + f.get("fieldName") + "] 未绑定枚举字典编码"));
                    } else if (!ctx.validEnumCodes().contains(ec)) {
                        issues.add(ValidationIssue.blockingField("INVALID_ENUM_CODE", bk, fk,
                                "枚举字段 [" + f.get("fieldName") + "] 绑定的枚举字典不存在或未启用: " + ec));
                    }
                }
            }

            if (aggEnabled && "DIMENSION".equals(tableType) && !isPreset) {
                Set<String> resolvedAggFieldKeys = resolveAggFieldKeys(agg, fields);
                if (resolvedAggFieldKeys.isEmpty()) {
                    issues.add(ValidationIssue.blocking("MISSING_AGG_FIELDS", bk,
                            "已启用跨单位维度汇总，但尚未选择任何有效的参与汇总数值字段"));
                }
            }

            if ("DIMENSION".equals(tableType) && items != null && !items.isEmpty()) {
                if (!hasItemCodeRole) {
                    issues.add(ValidationIssue.blocking("MISSING_ITEM_CODE_FIELD", bk,
                            "包含固定项目的维度块不能删除项目编码角色字段"));
                }
                Set<String> iCodes = new HashSet<>();
                Set<String> iKeys = new HashSet<>();
                for (Map<String, Object> it : items) {
                    String ik = String.valueOf(it.get("itemKey"));
                    String ic = String.valueOf(it.get("itemCode"));
                    if (!iKeys.add(ik)) {
                        issues.add(ValidationIssue.blockingItem("DUP_ITEM_KEY", bk, ik, "项目稳定身份重复: " + ik));
                    }
                    if (!iCodes.add(ic)) {
                        issues.add(ValidationIssue.blockingItem("DUP_ITEM_CODE", bk, ik, "项目编码重复: " + ic));
                    }
                }
            }
        }
        return issues;
    }

    static Set<String> resolveAggFieldKeys(Map<String, Object> agg, List<Map<String, Object>> fields) {
        Set<String> resolved = new HashSet<>();
        if (agg == null || fields == null) {
            return resolved;
        }
        Map<String, String> codeToKey = new HashMap<>();
        Set<String> numberFieldKeys = new HashSet<>();
        for (Map<String, Object> f : fields) {
            String fk = String.valueOf(f.get("fieldKey"));
            String fc = String.valueOf(f.get("fieldCode"));
            codeToKey.put(fc, fk);
            if ("NUMBER".equals(f.get("dataType"))) {
                numberFieldKeys.add(fk);
            }
        }
        if (agg.get("fields") instanceof List<?> aggFList) {
            for (Object af : aggFList) {
                if (af == null) continue;
                String raw = af.toString().trim();
                if (raw.isEmpty()) continue;
                String fk = numberFieldKeys.contains(raw) ? raw : codeToKey.get(raw);
                if (fk != null && numberFieldKeys.contains(fk)) {
                    resolved.add(fk);
                }
            }
        }
        return resolved;
    }

    private void validateQueryConfig(String bk, String tableType, Map<String, Object> qCfg,
                                     List<ValidationIssue> issues) {
        if (qCfg.get("fixedParams") instanceof List<?> fps) {
            Set<String> seenFp = new HashSet<>();
            for (Object fpObj : fps) {
                if (!(fpObj instanceof Map<?, ?> fp)) continue;
                String pKey = fp.get("paramKey") != null ? fp.get("paramKey").toString().trim() : "";
                String pVal = fp.get("value") != null ? fp.get("value").toString().trim() : "";
                if (pKey.isEmpty() || pVal.isEmpty()) {
                    issues.add(ValidationIssue.blocking("INVALID_FIXED_PARAM", bk,
                            "固定查询参数必须填写参数名称和固定值"));
                } else if (!seenFp.add(pKey)) {
                    issues.add(ValidationIssue.blocking("DUP_FIXED_PARAM", bk,
                            "固定查询参数名称重复: " + pKey));
                }
            }
        }
        if (!"DIMENSION".equals(tableType) && Boolean.TRUE.equals(qCfg.get("pagination"))) {
            List<Integer> sizes = new ArrayList<>();
            boolean badSize = false;
            if (qCfg.get("pageSizes") instanceof List<?> psList) {
                Set<Integer> uniq = new HashSet<>();
                for (Object sObj : psList) {
                    try {
                        int n = Integer.parseInt(String.valueOf(sObj));
                        if (n < 1 || n > ("QUERY".equals(tableType) ? 500 : 10000) || !uniq.add(n)) {
                            badSize = true;
                        } else {
                            sizes.add(n);
                        }
                    } catch (Exception ex) {
                        badSize = true;
                    }
                }
            }
            int defSize = 0;
            if (qCfg.get("defaultPageSize") != null) {
                try {
                    defSize = Integer.parseInt(String.valueOf(qCfg.get("defaultPageSize")));
                } catch (Exception ex) {
                    badSize = true;
                }
            }
            if (badSize || sizes.isEmpty() || !sizes.contains(defSize)) {
                issues.add(ValidationIssue.blocking("INVALID_PAGE_SIZE", bk,
                        "分页档位须为正整数且不可重复，查询块最多 500 条、明细最多 10000 条，默认值须包含在档位中"));
            }
        }
    }

    private void checkDynamicHeaderExport(String blockKey, String tableType, boolean preset, Map<?, ?> config,
                                          List<Map<String, Object>> fields, List<Map<String, Object>> items,
                                          List<ValidationIssue> issues) {
        if (!"DIMENSION".equals(tableType) || !preset) {
            issues.add(ValidationIssue.blocking("INVALID_DYNAMIC_HEADER_EXPORT", blockKey,
                    "替换表头合并导出仅适用于已开启预置表的维度数据块"));
        }
        String sourceKey = Objects.toString(config.get("sourceItemKey"), "").trim();
        String sourceCode = Objects.toString(config.get("sourceItemCode"), "").trim();
        if (items == null || items.stream().noneMatch(it ->
                (!sourceKey.isEmpty() && sourceKey.equals(it.get("itemKey"))) ||
                        (!sourceCode.isEmpty() && sourceCode.equals(it.get("itemCode"))))) {
            issues.add(ValidationIssue.blocking("MISSING_HEADER_SOURCE_ITEM", blockKey,
                    "请从当前数据块的固定项目中选择表头名称标识行"));
        }
        Object target = config.get("replaceTarget");
        if (!"LEAF_HEADER".equals(target) && !"GROUP_HEADER".equals(target)) {
            issues.add(ValidationIssue.blocking("INVALID_HEADER_REPLACE_TARGET", blockKey,
                    "请选择末级列头或上层分组头作为替换目标"));
        } else if ("GROUP_HEADER".equals(target) && (fields == null || fields.stream()
                .noneMatch(f -> !isFixedItemField(f) && !HeaderAssembler.parseHeaderPath(f.get("headerPath")).isEmpty()))) {
            issues.add(ValidationIssue.blocking("MISSING_HEADER_GROUP_PATH", blockKey,
                    "替换上层分组头需要至少一列业务字段配置上层表头路径"));
        }
    }

    @SuppressWarnings("unchecked")
    private void validateQueryBlockContract(String bk, Map<String, Object> block, Map<String, Object> qCfg,
                                            List<Map<String, Object>> fields, TemplateCheckContext ctx,
                                            List<ValidationIssue> issues) {
        if (Boolean.FALSE.equals(qCfg.get("pagination"))) {
            issues.add(ValidationIssue.blocking("QUERY_PAGINATION_REQUIRED", bk,
                    "查询表必须开启中台联合分页（pagination=true），不支持关闭分页全量拉取"));
        }
        Map<String, Object> qi = block.get("queryInterface") instanceof Map<?, ?> qm
                ? (Map<String, Object>) qm : Map.of();
        String qResCode = qi.get("resourceCode") != null ? qi.get("resourceCode").toString().trim() : "";
        if (qResCode.isEmpty()) {
            issues.add(ValidationIssue.blocking("MISSING_QUERY_INTERFACE", bk,
                    "查询表数据块发布前必须先在「查询接口配置」中绑定有效接口资源"));
            return;
        }
        if (!ctx.validResourceCodes().contains(qResCode)) {
            issues.add(ValidationIssue.blocking("INVALID_QUERY_INTERFACE", bk,
                    "查询表绑定的接口资源编码不存在或未启用: " + qResCode));
            return;
        }

        Map<String, Object> contract = ctx.resourceContractsByCode().get(qResCode);
        if (contract == null || contract.isEmpty()) {
            issues.add(ValidationIssue.blocking("QUERY_CONTRACT_MISSING", bk,
                    "查询接口资源 [" + qResCode + "] 缺少契约配置，请升级为支持中台多单位联合分页的查询资源"));
            return;
        }

        if (!"QUERY_API".equals(contract.get("resourceKind"))) {
            issues.add(ValidationIssue.blocking("QUERY_RESOURCE_KIND", bk, "查询模板必须绑定 QUERY_API 类型的资源"));
        }
        if (!Boolean.TRUE.equals(contract.get("supportsPaging"))) {
            issues.add(ValidationIssue.blocking("QUERY_RESOURCE_NO_PAGING", bk,
                    "查询接口资源 [" + qResCode + "] 不支持中台分页能力（supportsPaging!=true），请升级查询资源"));
        }
        String multiOrgParam = contract.get("multiOrgParam") != null
                ? contract.get("multiOrgParam").toString().trim() : "";
        if (!Boolean.TRUE.equals(contract.get("supportsMultiOrg")) || multiOrgParam.isEmpty()) {
            issues.add(ValidationIssue.blocking("QUERY_RESOURCE_NO_MULTI_ORG", bk,
                    "查询接口资源 [" + qResCode + "] 不支持多单位联合编码数组参数（supportsMultiOrg/multiOrgParam 缺失），请升级为联合分页查询资源"));
        }
        String rowOrgCodeField = contract.get("rowOrgCodeField") != null
                ? contract.get("rowOrgCodeField").toString().trim() : "";
        if (rowOrgCodeField.isEmpty()) {
            issues.add(ValidationIssue.blocking("QUERY_RESOURCE_NO_ROW_ORG_ID", bk,
                    "查询接口资源 [" + qResCode + "] 未声明稳定行级单位授权标识字段（rowOrgCodeField）"));
        }

        QueryContract caps = QueryContract.parse(contract, qi);
        if (!caps.validOrgMapping()) {
            issues.add(ValidationIssue.blocking("QUERY_MISSING_CTX_ORGS_MAPPING", bk,
                    "须且仅须将契约单位参数 " + multiOrgParam + " 映射到 CTX_ORGS，禁止覆盖筛选和排序"));
        }

        Set<String> protectedParamNames = new HashSet<>(QueryContract.RESERVED);
        if (!multiOrgParam.isEmpty()) {
            protectedParamNames.add(multiOrgParam);
        }
        if (qCfg.get("fixedParams") instanceof List<?> fps) {
            for (Object fpObj : fps) {
                if (!(fpObj instanceof Map<?, ?> fp)) continue;
                String pKey = Objects.toString(fp.get("paramKey"), "").trim();
                if (!pKey.isEmpty() && protectedParamNames.contains(pKey)) {
                    issues.add(ValidationIssue.blocking("QUERY_FIXED_PARAM_RESERVED", bk,
                            "固定查询参数 [" + pKey + "] 不得覆盖系统控制或单位授权参数"));
                }
            }
        }

        var supportedModes = caps.supportedModes();
        var filterableFields = caps.filterableFields();
        var targetToSourceField = caps.targetToSourceField();

        if (fields != null) {
            for (Map<String, Object> f : fields) {
                if (!Boolean.TRUE.equals(f.get("queryable"))) continue;
                String mode = f.get("queryMode") == null ? "EQ" : f.get("queryMode").toString().trim().toUpperCase(Locale.ROOT);
                if ("NONE".equals(mode)) continue;
                String fk = Objects.toString(f.get("fieldKey"), "");
                String fc = Objects.toString(f.get("fieldCode"), "");
                String sourceField = targetToSourceField.getOrDefault(fc, fc);
                if (!supportedModes.contains(mode)) {
                    issues.add(ValidationIssue.blockingField("QUERY_FILTER_NOT_PUSHABLE", bk, fk,
                            "查询字段 [" + f.get("fieldName") + "] 的匹配方式 [" + mode + "] 不受接口契约下推支持"));
                } else if (!filterableFields.isEmpty() && !filterableFields.contains(sourceField) && !filterableFields.contains(fc)) {
                    issues.add(ValidationIssue.blockingField("QUERY_FILTER_NOT_PUSHABLE", bk, fk,
                            "查询字段 [" + f.get("fieldName") + "]（来源 " + sourceField + "）不在接口可下推筛选字段白名单中"));
                }
            }
        }

        // 单位列未映射或隐藏时给出非阻断提醒，允许发布（AT98）
        String rowOrgNameField = contract.get("rowOrgNameField") != null
                ? contract.get("rowOrgNameField").toString().trim() : "";
        boolean hasVisibleOrgColumn = false;
        if (fields != null) {
            for (Map<String, Object> f : fields) {
                if (!BlockDisplayPolicy.isFieldVisible(f)) continue;
                String fc = Objects.toString(f.get("fieldCode"), "").trim();
                String sf = qi.get("resultMappings") instanceof List<?> mappings && !mappings.isEmpty()
                        ? targetToSourceField.get(fc) : fc;
                if ((!rowOrgCodeField.isEmpty() && rowOrgCodeField.equals(sf))
                        || (!rowOrgNameField.isEmpty() && rowOrgNameField.equals(sf))) {
                    hasVisibleOrgColumn = true;
                    break;
                }
            }
        }
        if (!hasVisibleOrgColumn) {
            issues.add(ValidationIssue.warning("QUERY_MISSING_VISIBLE_ORG_FIELD", bk,
                    "查询表未映射可见的业务单位列，页面与普通导出不会自动附加系统编报单位列（允许继续发布）"));
        }
    }

    private static boolean isFixedItemField(Map<String, Object> field) {
        String role = Objects.toString(field.get("role"), "");
        return FIXED_ITEM_ROLES.contains(role) || Boolean.TRUE.equals(field.get("fixedItem"));
    }
}
