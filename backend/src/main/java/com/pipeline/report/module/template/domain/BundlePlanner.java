package com.pipeline.report.module.template.domain;
import com.pipeline.report.shared.identity.UserContext;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.jdbc.JsonCodec;

import java.time.Instant;
import java.util.*;

/**
 * 模板配置包纯内存规划器（严守 ARCH-02 / ARCH-07）：
 * <ul>
 *   <li>零 Spring / JDBC / POI / UserContext / Repository / double 依赖；</li>
 *   <li>负责包内依赖拓扑排序与成环检测、跨环境可移植结构归一化、确定性内容指纹、单模板变更动作规划与契约样例生成。</li>
 * </ul>
 */
// @feature template-bundle @rule AT94
public final class BundlePlanner {

    public static final String CONFIG_BUNDLE_FORMAT = "PIPELINE_TMPL_BUNDLE_V1";
    public static final String CONFIG_BUNDLE_VERSION = "1.0";

    private BundlePlanner() {}

    /** 目标环境已有模板的只读快照（用于纯内存差异规划与乐观锁版本透传）。 */
    public record ExistingTemplateSnapshot(Long tmplGid, String tmplName, Long latestVersionGid,
                                           Long draftVersionGid, Integer draftRev, String baselineFingerprint) {
    }

    /** 单张模板的纯内存规划结果。 */
    public record PlannedTemplateItem(
            String tmplCode,
            String tmplName,
            String scopeType,
            Long ownerTaskGid,
            String action,
            String summary,
            List<String> issues,
            boolean dependencyBlocked,
            boolean error,
            Long existingTmplGid,
            Long latestVersionGid,
            Long draftVersionGid,
            Integer expectedDraftRev,
            Map<String, Object> manifest,
            List<Map<String, Object>> resolvedBlocks) {
    }

    /**
     * 按包内 {@code sourceTmplCode} 依赖关系对模板做拓扑排序，保证被引用模板先导入。
     * <p>仅包内编码参与排序；引用目标环境已有模板不构成包内依赖。存在环时抛 {@code CIRCULAR_DEPENDENCY}。</p>
     */
    // @feature template-bundle @rule AT94
    public static List<Map<String, Object>> sortTemplatesByDependency(List<Map<String, Object>> templates) {
        Map<String, Integer> orderByCode = new LinkedHashMap<>();
        for (int i = 0; i < templates.size(); i++) {
            String code = Objects.toString(templates.get(i).get("tmplCode"), "").trim();
            if (!code.isBlank()) orderByCode.putIfAbsent(code, i);
        }
        if (orderByCode.size() <= 1) return templates;

        List<Map<String, Object>> remaining = new ArrayList<>(templates);
        List<Map<String, Object>> ordered = new ArrayList<>(templates.size());
        Set<String> emittedCodes = new HashSet<>();
        while (!remaining.isEmpty()) {
            boolean progressed = false;
            for (int i = 0; i < remaining.size(); i++) {
                Map<String, Object> tmpl = remaining.get(i);
                Set<String> deps = collectPackageDependencies(tmpl, orderByCode.keySet());
                deps.removeAll(emittedCodes);
                if (deps.isEmpty()) {
                    ordered.add(tmpl);
                    String code = Objects.toString(tmpl.get("tmplCode"), "").trim();
                    if (!code.isBlank()) emittedCodes.add(code);
                    remaining.remove(i);
                    progressed = true;
                    i--;
                }
            }
            if (!progressed) {
                List<String> cycleCodes = remaining.stream()
                        .map(t -> Objects.toString(t.get("tmplCode"), "")).toList();
                throw new BizException("CIRCULAR_DEPENDENCY",
                        "配置包模板存在循环依赖，无法确定导入顺序: " + String.join(" -> ", cycleCodes));
            }
        }
        return ordered;
    }

    /** 收集单个模板对包内其他模板编码的直接依赖（仅 EXTERNAL_TEMPLATE 来源且编码属于本包）。 */
    public static Set<String> collectPackageDependencies(Map<String, Object> tmpl, Set<String> packageCodes) {
        Set<String> deps = new LinkedHashSet<>();
        if (!(tmpl.get("blocks") instanceof List<?> blocks)) return deps;
        for (Object bObj : blocks) {
            if (!(bObj instanceof Map<?, ?> block)) continue;
            if (!(block.get("rules") instanceof List<?> rules)) continue;
            for (Object rObj : rules) {
                if (!(rObj instanceof Map<?, ?> rule)) continue;
                if (!(rule.get("expression") instanceof Map<?, ?> expr)) continue;
                if (!(expr.get("sources") instanceof List<?> sources)) continue;
                for (Object sObj : sources) {
                    if (!(sObj instanceof Map<?, ?> source)) continue;
                    if (!"EXTERNAL_TEMPLATE".equals(source.get("sourceKind"))) continue;
                    String code = Objects.toString(source.get("sourceTmplCode"), "").trim();
                    if (!code.isBlank() && packageCodes.contains(code)) deps.add(code);
                }
            }
        }
        return deps;
    }

    /**
     * 对单张模板执行纯内存校验、资源码解析与变更动作规划（零数据库写入）。
     */
    // @feature template-bundle @rule AT94
    @SuppressWarnings("unchecked")
    public static PlannedTemplateItem planTemplate(
            Map<String, Object> rawTmpl,
            Long ownerTaskGid,
            Map<String, Long> resourceGidByCode,
            Map<Long, String> resourceCodeByGid,
            Map<String, Long> tmplGidByCode,
            Map<Long, String> tmplCodeByGid,
            Set<String> satisfiedTmplCodes,
            ExistingTemplateSnapshot existing) {

        String tmplCode = rawTmpl.get("tmplCode") != null ? rawTmpl.get("tmplCode").toString().trim() : "";
        String tmplName = rawTmpl.get("tmplName") != null ? rawTmpl.get("tmplName").toString().trim() : tmplCode;
        String scopeType = rawTmpl.get("scopeType") != null ? rawTmpl.get("scopeType").toString().trim().toUpperCase(Locale.ROOT) : "COMMON";
        Long effOwnerTask = "TASK".equals(scopeType) ? ownerTaskGid : null;

        List<String> itemIssues = new ArrayList<>();
        List<String> dependencyIssues = new ArrayList<>();
        if ("TASK".equals(scopeType) && effOwnerTask == null) {
            itemIssues.add("该模板作用域为任务专用(TASK)，导入前请先在页面顶部选定所属监审任务，禁止静默降级为公共模板");
        }
        if (tmplCode.isBlank()) {
            itemIssues.add("缺少模板编码 tmplCode");
        }
        List<Map<String, Object>> rawBlocks = rawTmpl.get("blocks") instanceof List<?> bl
                ? (List<Map<String, Object>>) bl : List.of();
        if (rawBlocks.isEmpty()) {
            itemIssues.add("模板至少需要包含一个数据块 blocks");
        }

        List<Map<String, Object>> resolvedBlocks = new ArrayList<>();
        for (Map<String, Object> rb : rawBlocks) {
            Map<String, Object> cb = deepCopyMap(rb);
            String resCode = cb.get("resourceCode") != null ? cb.get("resourceCode").toString().trim() : "";
            if (!resCode.isBlank()) {
                Long rGid = resourceGidByCode.get(resCode);
                if (rGid == null) {
                    itemIssues.add("数据块 [" + cb.get("blockKey") + "] 引用的资源编码不存在: " + resCode);
                } else {
                    cb.put("resourceGid", rGid);
                }
            } else if ("ENTITY".equals(cb.get("storageMode")) && cb.get("resourceGid") == null) {
                itemIssues.add("实体数据块 [" + cb.get("blockKey") + "] 缺少 resourceCode");
            }

            if (cb.get("fetchPlans") instanceof List<?> fps) {
                List<Map<String, Object>> newFps = new ArrayList<>();
                for (Object fpObj : fps) {
                    if (!(fpObj instanceof Map<?, ?> fm)) continue;
                    Map<String, Object> fp = deepCopyMap((Map<String, Object>) fm);
                    String fpResCode = fp.get("resourceCode") != null ? fp.get("resourceCode").toString().trim() : "";
                    if (!fpResCode.isBlank()) {
                        Long rGid = resourceGidByCode.get(fpResCode);
                        if (rGid == null) {
                            itemIssues.add("取数方案 [" + fp.get("planKey") + "] 引用的接口资源编码不存在: " + fpResCode);
                        } else {
                            fp.put("resourceGid", rGid);
                        }
                    }
                    newFps.add(fp);
                }
                cb.put("fetchPlans", newFps);
            }

            if (cb.get("rules") instanceof List<?> rls) {
                List<Map<String, Object>> newRls = new ArrayList<>();
                for (Object rObj : rls) {
                    if (!(rObj instanceof Map<?, ?> rm)) continue;
                    Map<String, Object> r = deepCopyMap((Map<String, Object>) rm);
                    if (r.get("expression") instanceof Map<?, ?> em && em.get("sources") instanceof List<?> srcs) {
                        for (Object sObj : srcs) {
                            if (sObj instanceof Map<?, ?> sm && "EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))) {
                                Map<String, Object> sMap = (Map<String, Object>) sm;
                                String srcTmplCode = sMap.get("sourceTmplCode") != null ? sMap.get("sourceTmplCode").toString().trim() : "";
                                if (!srcTmplCode.isBlank() && tmplGidByCode.containsKey(srcTmplCode)) {
                                    sMap.put("sourceTmplGid", tmplGidByCode.get(srcTmplCode));
                                } else if (!srcTmplCode.isBlank() && !satisfiedTmplCodes.contains(srcTmplCode)) {
                                    String ruleName = String.valueOf(r.getOrDefault("ruleName", r.getOrDefault("ruleKey", "")));
                                    dependencyIssues.add("MISSING_DEPENDENCY: 模板 [" + tmplCode + "] 的规则 [" + ruleName
                                            + "] 引用的模板 [" + srcTmplCode + "] 在目标环境与本配置包中均不存在");
                                }
                            }
                        }
                    }
                    newRls.add(r);
                }
                cb.put("rules", newRls);
            }
            resolvedBlocks.add(cb);
        }

        if (!itemIssues.isEmpty() || !dependencyIssues.isEmpty()) {
            boolean onlyDependency = itemIssues.isEmpty();
            List<String> allIssues = new ArrayList<>(itemIssues);
            allIssues.addAll(dependencyIssues);
            return new PlannedTemplateItem(
                    tmplCode, tmplName, scopeType, effOwnerTask,
                    onlyDependency ? "BLOCKED_MISSING_DEPENDENCY" : "ERROR",
                    String.join("；", allIssues),
                    allIssues, onlyDependency, !onlyDependency,
                    null, null, null, null, Map.of(), resolvedBlocks);
        }

        Map<String, Object> rawManifest = rawTmpl.get("manifest") instanceof Map<?, ?> mm
                ? (Map<String, Object>) mm : Map.of();
        Map<String, Object> normalizedIncoming = normalizePortableForFingerprint(
                tmplCode, tmplName, scopeType, rawManifest, resolvedBlocks, resourceCodeByGid, tmplCodeByGid);
        String incomingHash = computeCanonicalFingerprint(normalizedIncoming);
        Map<String, Object> manifest = buildImportManifest(tmplCode, tmplName, rawTmpl);

        if (existing == null) {
            return new PlannedTemplateItem(
                    tmplCode, tmplName, scopeType, effOwnerTask,
                    "CREATED_TEMPLATE",
                    "目标环境不存在该模板，将新建模板并生成 V1 草稿（不自动发布）",
                    List.of(), false, false,
                    null, null, null, null, manifest, resolvedBlocks);
        }

        boolean sameAsBaseline = existing.baselineFingerprint() != null
                && incomingHash.equals(existing.baselineFingerprint());
        if (sameAsBaseline) {
            String summary = existing.draftVersionGid() != null
                    ? "与当前已有草稿配置完全一致，无变动已跳过"
                    : "与当前最新发布版配置完全一致，无变动，不生成草稿";
            return new PlannedTemplateItem(
                    tmplCode, tmplName, scopeType, effOwnerTask,
                    "SKIPPED_NO_CHANGE", summary,
                    List.of(), false, false,
                    existing.tmplGid(), existing.latestVersionGid(), existing.draftVersionGid(), existing.draftRev(),
                    manifest, resolvedBlocks);
        }
        if (existing.draftVersionGid() != null) {
            return new PlannedTemplateItem(
                    tmplCode, tmplName, scopeType, effOwnerTask,
                    "UPDATED_DRAFT",
                    "检测到配置变动，将覆盖更新现有未发布草稿（不影响历史发布版）",
                    List.of(), false, false,
                    existing.tmplGid(), existing.latestVersionGid(), existing.draftVersionGid(), existing.draftRev(),
                    manifest, resolvedBlocks);
        }
        return new PlannedTemplateItem(
                tmplCode, tmplName, scopeType, effOwnerTask,
                "CREATED_DRAFT",
                "检测到配置变动，将基于最新发布版派生新草稿（待核验后手动发布）",
                List.of(), false, false,
                existing.tmplGid(), existing.latestVersionGid(), null, null,
                manifest, resolvedBlocks);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> toPortableTemplate(Map<String, Object> detail,
                                                         Map<Long, String> resourceCodeByGid,
                                                         Map<Long, String> tmplCodeByGid) {
        String tmplCode = String.valueOf(detail.get("tmplCode"));
        String tmplName = String.valueOf(detail.get("tmplName"));
        String scopeType = String.valueOf(detail.getOrDefault("scopeType", "COMMON"));
        Map<String, Object> manifest = detail.get("manifest") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        List<Map<String, Object>> blocks = detail.get("blocks") instanceof List<?> bl
                ? (List<Map<String, Object>>) bl : List.of();
        Map<String, Object> portable = normalizePortableForFingerprint(
                tmplCode, tmplName, scopeType, manifest, blocks, resourceCodeByGid, tmplCodeByGid);
        portable.put("sourceVersionNo", detail.get("versionNo"));
        portable.put("sourceVersionState", detail.get("versionState"));
        return portable;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> normalizePortableForFingerprint(String tmplCode, String tmplName, String scopeType,
                                                                      Map<String, Object> rawManifest,
                                                                      List<Map<String, Object>> rawBlocks,
                                                                      Map<Long, String> resourceCodeByGid,
                                                                      Map<Long, String> tmplCodeByGid) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("tmplCode", tmplCode);
        manifest.put("tmplName", tmplName);
        manifest.put("reportTitle", rawManifest.getOrDefault("reportTitle", tmplName));
        manifest.put("unitInfo", rawManifest.getOrDefault("unitInfo", "单位：万元"));
        manifest.put("instructions", rawManifest.getOrDefault("instructions", ""));

        List<Map<String, Object>> normBlocks = new ArrayList<>();
        for (Map<String, Object> b : rawBlocks) {
            Map<String, Object> nb = new LinkedHashMap<>();
            String tableType = String.valueOf(b.getOrDefault("tableType", "DIMENSION"));
            String storageMode = String.valueOf(b.getOrDefault("storageMode",
                    "DIMENSION".equals(tableType) ? "DIM_JSON" : ("QUERY".equals(tableType) ? "QUERY_ONLY" : "DTL_JSON")));
            nb.put("blockKey", String.valueOf(b.getOrDefault("blockKey", "BLK_MAIN")));
            nb.put("blockName", String.valueOf(b.getOrDefault("blockName", nb.get("blockKey"))));
            nb.put("tableType", tableType);
            nb.put("storageMode", storageMode);
            nb.put("businessType", String.valueOf(b.getOrDefault("businessType", tableType)));

            String resCode = b.get("resourceCode") != null && !b.get("resourceCode").toString().isBlank()
                    ? b.get("resourceCode").toString().trim()
                    : (b.get("resourceGid") != null ? resourceCodeByGid.get(Long.parseLong(b.get("resourceGid").toString())) : null);
            nb.put("resourceCode", resCode);
            nb.put("matchFields", b.get("matchFields") instanceof List<?> mf ? mf.stream().map(Object::toString).toList() : List.of());

            Map<String, Object> agg = b.get("unitAggregation") instanceof Map<?, ?> am
                    ? new LinkedHashMap<>((Map<String, Object>) am) : new LinkedHashMap<>(Map.of("enabled", false));
            nb.put("unitAggregation", agg);
            Map<String, Object> reportInfo = b.get("reportInfo") instanceof Map<?, ?> rm
                    ? new LinkedHashMap<>((Map<String, Object>) rm) : new LinkedHashMap<>();
            if ("DIMENSION".equals(tableType) && reportInfo.get("exportOptions") instanceof Map<?, ?> eo) {
                Map<String, Object> opts = new LinkedHashMap<>((Map<String, Object>) eo);
                opts.remove("showRowNo");
                if (opts.isEmpty()) reportInfo.remove("exportOptions");
                else reportInfo.put("exportOptions", opts);
            }
            nb.put("reportInfo", reportInfo);
            if (b.get("queryConfig") instanceof Map<?, ?> qm) {
                Map<String, Object> qc = new LinkedHashMap<>((Map<String, Object>) qm);
                if ("DIMENSION".equals(tableType)) {
                    qc.put("allowMultiOrgSelect", false);
                    qc.put("multiple", false);
                    qc.put("pagination", false);
                    qc.remove("showReportingOrgColumn");
                } else if ("DETAIL".equals(tableType)) {
                    if (!(qc.get("showReportingOrgColumn") instanceof Boolean)) {
                        qc.remove("showReportingOrgColumn");
                    }
                } else if ("QUERY".equals(tableType)) {
                    qc.remove("showReportingOrgColumn");
                }
                nb.put("queryConfig", qc);
            }
            if (b.get("queryInterface") instanceof Map<?, ?> qim) {
                nb.put("queryInterface", new LinkedHashMap<>((Map<String, Object>) qim));
            }
            if (b.get("layout") instanceof Map<?, ?> lm && !lm.isEmpty()) {
                nb.put("layout", new LinkedHashMap<>((Map<String, Object>) lm));
            }

            List<Map<String, Object>> normFields = new ArrayList<>();
            if (b.get("fields") instanceof List<?> fl) {
                for (Object fo : fl) {
                    if (!(fo instanceof Map<?, ?> fm)) continue;
                    Map<String, Object> nf = deepCopyMap((Map<String, Object>) fm);
                    nf.remove("sortNo");
                    nf.remove("physicalLocked");
                    normFields.add(nf);
                }
            }
            nb.put("fields", normFields);

            List<Map<String, Object>> normItems = new ArrayList<>();
            if ("DIMENSION".equals(tableType) && b.get("items") instanceof List<?> il) {
                for (Object io : il) {
                    if (!(io instanceof Map<?, ?> im)) continue;
                    Map<String, Object> ni = new LinkedHashMap<>();
                    ni.put("itemKey", im.get("itemKey"));
                    ni.put("itemCode", im.get("itemCode"));
                    ni.put("itemName", im.get("itemName"));
                    Map<String, Object> attrs = im.get("attrs") instanceof Map<?, ?> am ? new LinkedHashMap<>((Map<String, Object>) am) : new LinkedHashMap<>();
                    if (im.get("itemName") != null) attrs.put("itemName", im.get("itemName"));
                    attrs.remove("itemCode");
                    ni.put("attrs", attrs);
                    ni.put("cellConfig", im.get("cellConfig") instanceof Map<?, ?> cm ? deepCopyMap((Map<String, Object>) cm) : Map.of());
                    normItems.add(ni);
                }
            }
            nb.put("items", normItems);

            List<Map<String, Object>> normRules = new ArrayList<>();
            if (b.get("rules") instanceof List<?> rl) {
                for (Object ro : rl) {
                    if (!(ro instanceof Map<?, ?> rm)) continue;
                    Map<String, Object> nr = deepCopyMap((Map<String, Object>) rm);
                    nr.remove("ruleGid");
                    nr.remove("sortNo");
                    if (nr.get("expression") instanceof Map<?, ?> em && em.get("sources") instanceof List<?> srcs) {
                        for (Object so : srcs) {
                            if (so instanceof Map<?, ?> sm && "EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))) {
                                Map<String, Object> sMap = (Map<String, Object>) sm;
                                if (sMap.get("sourceTmplGid") != null && (sMap.get("sourceTmplCode") == null || sMap.get("sourceTmplCode").toString().isBlank())) {
                                    String sc = tmplCodeByGid.get(Long.parseLong(sMap.get("sourceTmplGid").toString()));
                                    if (sc != null) sMap.put("sourceTmplCode", sc);
                                }
                                sMap.remove("sourceTmplGid");
                            }
                        }
                    }
                    normRules.add(nr);
                }
            }
            nb.put("rules", normRules);

            List<Map<String, Object>> normPlans = new ArrayList<>();
            if (b.get("fetchPlans") instanceof List<?> pl) {
                for (Object po : pl) {
                    if (!(po instanceof Map<?, ?> pm)) continue;
                    Map<String, Object> np = deepCopyMap((Map<String, Object>) pm);
                    String fpResCode = np.get("resourceCode") != null && !np.get("resourceCode").toString().isBlank()
                            ? np.get("resourceCode").toString().trim()
                            : (np.get("resourceGid") != null ? resourceCodeByGid.get(Long.parseLong(np.get("resourceGid").toString())) : null);
                    np.put("resourceCode", fpResCode);
                    np.remove("fetchPlanGid");
                    np.remove("resourceGid");
                    np.remove("resourceName");
                    normPlans.add(np);
                }
            }
            nb.put("fetchPlans", normPlans);
            normBlocks.add(nb);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tmplCode", tmplCode);
        out.put("tmplName", tmplName);
        out.put("scopeType", scopeType);
        out.put("manifest", manifest);
        out.put("blocks", normBlocks);
        return out;
    }

    public static String computeCanonicalFingerprint(Map<String, Object> portableTmpl) {
        Map<String, Object> core = new LinkedHashMap<>();
        core.put("tmplCode", portableTmpl.get("tmplCode"));
        core.put("tmplName", portableTmpl.get("tmplName"));
        core.put("scopeType", portableTmpl.getOrDefault("scopeType", "COMMON"));
        core.put("manifest", portableTmpl.getOrDefault("manifest", Map.of()));
        core.put("blocks", portableTmpl.getOrDefault("blocks", List.of()));
        return JsonCodec.sha256(DefinitionCanonicalizer.canonicalize(core));
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> buildImportManifest(String tmplCode, String tmplName, Map<String, Object> rawTmpl) {
        Map<String, Object> manifest = rawTmpl.get("manifest") instanceof Map<?, ?> mm
                ? new LinkedHashMap<>((Map<String, Object>) mm) : new LinkedHashMap<>();
        manifest.put("tmplCode", tmplCode);
        manifest.put("tmplName", tmplName);
        manifest.putIfAbsent("reportTitle", tmplName);
        manifest.putIfAbsent("unitInfo", "单位：万元");
        manifest.putIfAbsent("instructions", "");
        return manifest;
    }

    /** 提供标准模板配置包样例 JSON（纯内存构建）。 */
    public static Map<String, Object> buildSampleConfigBundle() {
        Map<String, Object> dimFieldCode = new LinkedHashMap<>();
        dimFieldCode.put("fieldKey", "FK_ITEM_CODE");
        dimFieldCode.put("fieldCode", "itemCode");
        dimFieldCode.put("fieldName", "项目编码");
        dimFieldCode.put("dataType", "TEXT");
        dimFieldCode.put("role", "ITEM_CODE");
        dimFieldCode.put("visible", true);
        dimFieldCode.put("editable", false);
        dimFieldCode.put("exportable", true);

        Map<String, Object> dimFieldName = new LinkedHashMap<>();
        dimFieldName.put("fieldKey", "FK_ITEM_NAME");
        dimFieldName.put("fieldCode", "itemName");
        dimFieldName.put("fieldName", "项目名称");
        dimFieldName.put("dataType", "TEXT");
        dimFieldName.put("role", "ITEM_NAME");
        dimFieldName.put("visible", true);
        dimFieldName.put("editable", false);
        dimFieldName.put("exportable", true);

        Map<String, Object> f2024 = new LinkedHashMap<>();
        f2024.put("fieldKey", "FK_VAL_2024");
        f2024.put("fieldCode", "val2024");
        f2024.put("fieldName", "2024年");
        f2024.put("dataType", "NUMBER");
        f2024.put("headerPath", "管输成本/年度金额");
        f2024.put("visible", true);
        f2024.put("editable", true);
        f2024.put("exportable", true);
        f2024.put("displayFormat", "THOUSANDS");
        f2024.put("displayScale", 2);
        f2024.put("saveScale", 6);

        Map<String, Object> f2025 = new LinkedHashMap<>();
        f2025.put("fieldKey", "FK_VAL_2025");
        f2025.put("fieldCode", "val2025");
        f2025.put("fieldName", "2025年");
        f2025.put("dataType", "NUMBER");
        f2025.put("headerPath", "管输成本/年度金额");
        f2025.put("visible", true);
        f2025.put("editable", true);
        f2025.put("exportable", true);
        f2025.put("displayFormat", "THOUSANDS");
        f2025.put("displayScale", 2);
        f2025.put("saveScale", 6);

        Map<String, Object> fTotal = new LinkedHashMap<>();
        fTotal.put("fieldKey", "FK_TOTAL");
        fTotal.put("fieldCode", "totalAmt");
        fTotal.put("fieldName", "两年合计");
        fTotal.put("dataType", "NUMBER");
        fTotal.put("visible", true);
        fTotal.put("editable", false);
        fTotal.put("exportable", true);
        fTotal.put("displayFormat", "THOUSANDS");
        fTotal.put("displayScale", 2);
        fTotal.put("saveScale", 6);

        Map<String, Object> item1 = new LinkedHashMap<>();
        item1.put("itemKey", "IK_01");
        item1.put("itemCode", "01");
        item1.put("itemName", "一、材料费");
        item1.put("attrs", Map.of("itemName", "一、材料费"));
        item1.put("cellConfig", Map.of());

        Map<String, Object> item2 = new LinkedHashMap<>();
        item2.put("itemKey", "IK_02");
        item2.put("itemCode", "02");
        item2.put("itemName", "二、修理费");
        item2.put("attrs", Map.of("itemName", "二、修理费"));
        item2.put("cellConfig", Map.of());

        Map<String, Object> calcRule = new LinkedHashMap<>();
        calcRule.put("ruleKey", "RK_SAMPLE_TOTAL");
        calcRule.put("ruleName", "两年合计自动计算");
        calcRule.put("rulePurpose", "CALC");
        calcRule.put("target", Map.of("itemKey", "*", "fieldKey", "FK_TOTAL", "fieldCode", "totalAmt"));
        calcRule.put("expression", Map.of(
                "type", "EXPR_TEXT",
                "text", "v24 + v25",
                "sources", List.of(
                        Map.of("alias", "v24", "sourceKind", "CURRENT_RECORD", "fieldKey", "FK_VAL_2024", "fieldCode", "val2024", "aggMode", "SUM", "itemKeys", List.of(), "fieldFilters", List.of()),
                        Map.of("alias", "v25", "sourceKind", "CURRENT_RECORD", "fieldKey", "FK_VAL_2025", "fieldCode", "val2025", "aggMode", "SUM", "itemKeys", List.of(), "fieldFilters", List.of())
                )
        ));
        calcRule.put("sourceFilters", List.of());
        calcRule.put("aggPhase", "RECALCULATE");
        calcRule.put("config", Map.of("scale", 2));

        Map<String, Object> dimBlock = new LinkedHashMap<>();
        dimBlock.put("blockKey", "BLK_SUMMARY");
        dimBlock.put("blockName", "成本汇总维度块");
        dimBlock.put("tableType", "DIMENSION");
        dimBlock.put("storageMode", "DIM_JSON");
        dimBlock.put("businessType", "DIMENSION");
        dimBlock.put("resourceCode", null);
        dimBlock.put("matchFields", List.of("itemCode"));
        dimBlock.put("unitAggregation", Map.of("enabled", true, "forbidden", false, "fields", List.of("val2024", "val2025")));
        dimBlock.put("reportInfo", Map.of("title", "自定义成本汇总示范表", "unitInfo", "单位：万元", "instructions", "按年度填写，合计自动计算", "presetTable", false));
        dimBlock.put("fields", List.of(dimFieldCode, dimFieldName, f2024, f2025, fTotal));
        dimBlock.put("items", List.of(item1, item2));
        dimBlock.put("rules", List.of(calcRule));
        dimBlock.put("fetchPlans", List.of());

        Map<String, Object> dtlBlock = new LinkedHashMap<>();
        dtlBlock.put("blockKey", "BLK_DETAIL");
        dtlBlock.put("blockName", "合同明细块");
        dtlBlock.put("tableType", "DETAIL");
        dtlBlock.put("storageMode", "DTL_JSON");
        dtlBlock.put("businessType", "DETAIL_JSON");
        dtlBlock.put("resourceCode", null);
        dtlBlock.put("matchFields", List.of());
        dtlBlock.put("unitAggregation", Map.of("enabled", false, "forbidden", false, "fields", List.of()));
        dtlBlock.put("reportInfo", Map.of("title", "合同明细表", "unitInfo", "单位：万元", "instructions", "逐笔登记合同明细", "presetTable", false));
        Map<String, Object> dtlAmountField = new LinkedHashMap<>();
        dtlAmountField.put("fieldKey", "FK_AMOUNT");
        dtlAmountField.put("fieldCode", "amount");
        dtlAmountField.put("fieldName", "合同金额");
        dtlAmountField.put("dataType", "NUMBER");
        dtlAmountField.put("visible", true);
        dtlAmountField.put("editable", true);
        dtlAmountField.put("required", true);
        dtlAmountField.put("exportable", true);
        dtlAmountField.put("displayFormat", "THOUSANDS");
        dtlAmountField.put("displayScale", 2);
        dtlAmountField.put("saveScale", 6);
        dtlBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_CONTRACT_NO", "fieldCode", "contractNo", "fieldName", "合同编号", "dataType", "TEXT", "visible", true, "editable", true, "required", true, "exportable", true),
                dtlAmountField,
                Map.of("fieldKey", "FK_REMARK", "fieldCode", "remark", "fieldName", "备注", "dataType", "TEXT", "visible", true, "editable", true, "required", false, "exportable", true)
        ));
        dtlBlock.put("items", List.of());
        dtlBlock.put("rules", List.of());
        dtlBlock.put("fetchPlans", List.of());

        Map<String, Object> sampleTmpl = new LinkedHashMap<>();
        sampleTmpl.put("tmplCode", "SAMPLE_COST_MULTI_01");
        sampleTmpl.put("tmplName", "标准模板配置示范表（多块）");
        sampleTmpl.put("scopeType", "COMMON");
        sampleTmpl.put("manifest", Map.of(
                "tmplCode", "SAMPLE_COST_MULTI_01",
                "tmplName", "标准模板配置示范表（多块）",
                "reportTitle", "标准模板配置示范表（多块）",
                "unitInfo", "单位：万元",
                "instructions", "此文件为标准模板配置导入契约样例，可直接通过模板中心导入草稿并发布"
        ));
        sampleTmpl.put("blocks", List.of(dimBlock, dtlBlock));
        sampleTmpl.put("contentHash", computeCanonicalFingerprint(sampleTmpl));

        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("schemaFormat", CONFIG_BUNDLE_FORMAT);
        bundle.put("schemaVersion", CONFIG_BUNDLE_VERSION);
        bundle.put("exportedAt", Instant.now().toString());
        bundle.put("exportedBy", "system");
        bundle.put("templateCount", 1);
        bundle.put("templates", List.of(sampleTmpl));
        return bundle;
    }

    public static Map<String, Object> deepCopyMap(Map<String, Object> source) {
        return JsonCodec.parseMapExact(JsonCodec.toJson(source));
    }
}
