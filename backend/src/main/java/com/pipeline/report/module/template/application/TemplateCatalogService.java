package com.pipeline.report.module.template.application;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.module.template.facade.EntityCatalogMeta;
import com.pipeline.report.module.template.facade.TemplateDefinition;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.module.template.infra.CatalogResourceRepository;
import com.pipeline.report.module.template.infra.CustomTypeRepository;
import com.pipeline.report.module.template.infra.TemplateDefinitionRepository;
import com.pipeline.report.module.template.infra.TemplateRepository;
import com.pipeline.report.module.template.infra.TemplateVersionRepository;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.GidCodec;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * 模板主档与自定义类型应用服务，并作为 {@link TemplateFacade} 跨模块唯一契约的官方实现。
 */
// @feature template-designer @rule M01
@Service
@RequiredArgsConstructor
public class TemplateCatalogService implements TemplateFacade {

    private static final String DEFAULT_QUERY_TMPL_CODE = "QRY_TRUST_REVENUE";
    private static final Set<String> FIXED_ITEM_ROLES = Set.of("ITEM_CODE", "ITEM_NAME", "FIXED_ITEM");

    private final TemplateRepository templateRepository;
    private final TemplateVersionRepository versionRepository;
    private final TemplateDefinitionRepository definitionRepository;
    private final CustomTypeRepository customTypeRepository;
    private final CatalogResourceRepository catalogResourceRepository;
    private final TemplateDraftService draftService;
    private final SnowflakeIdGenerator idGenerator;
    private final MenuAuthPort authPort;
    private final AuditLogService auditLogService;
    private final TransactionTemplate transactionTemplate;

    public long countTemplates() {
        ensureDefaultQueryTemplate();
        return templateRepository.count();
    }

    public List<Map<String, Object>> listTemplates(String keyword, String scopeType, String tableType, Long ownerTaskGid) {
        ensureDefaultQueryTemplate();
        List<Map<String, Object>> list = templateRepository.listTemplates(keyword, scopeType, ownerTaskGid);

        Map<Long, List<TemplateDefinitionRepository.BlockMeta>> blocksByVersion =
                definitionRepository.listBlockMetaByVersions(list.stream().map(this::activeVersion).toList());
        Map<Long, Integer> bindingsByTemplate =
                definitionRepository.countBindingsByTemplates(list.stream().map(t -> t.get("tmplGid")).toList());
        Map<Long, Integer> profileRefsByTemplate =
                definitionRepository.countProfileRefsByTemplates(list.stream().map(t -> t.get("tmplGid")).toList());
        Map<Long, List<String>> externalRefsByTemplate = definitionRepository.findExternalTemplateRefs();

        for (Map<String, Object> template : list) {
            List<TemplateDefinitionRepository.BlockMeta> blocks = blocksByVersion.getOrDefault(activeVersion(template), List.of());
            boolean queryOnly = !blocks.isEmpty() && blocks.stream().allMatch(b -> "QUERY".equals(b.type()));
            String primaryType = blocks.isEmpty() ? "DIMENSION" : blocks.get(0).type();
            if (blocks.size() > 1) primaryType = queryOnly ? "QUERY" : "MULTI";
            template.put("blockCount", blocks.size());
            template.put("primaryTableType", primaryType);
            template.put("queryOnly", queryOnly);
            template.put("storageMode", blocks.isEmpty() ? "DIM_JSON" : blocks.get(0).storageMode());

            long tmplGid = GidCodec.toLong(template.get("tmplGid"));
            int boundTaskCount = bindingsByTemplate.getOrDefault(tmplGid, 0);
            int fetchProfileRefCount = profileRefsByTemplate.getOrDefault(tmplGid, 0);
            int externalRefCount = externalRefsByTemplate.getOrDefault(tmplGid, List.of()).size();
            boolean systemPreset = DEFAULT_QUERY_TMPL_CODE.equals(template.get("tmplCode"));
            String deleteBlockedReason = systemPreset ? "系统预置查询模板，不能删除"
                    : boundTaskCount > 0 ? "已被 " + boundTaskCount + " 条任务资料绑定采用"
                    : fetchProfileRefCount > 0 ? "已被 " + fetchProfileRefCount + " 条取数方案路由引用"
                    : externalRefCount > 0 ? "已被 " + externalRefCount + " 条模板规则作为外部来源引用"
                    : null;
            template.put("boundTaskCount", boundTaskCount);
            template.put("fetchProfileRefCount", fetchProfileRefCount);
            template.put("externalRefCount", externalRefCount);
            template.put("deletable", deleteBlockedReason == null);
            template.put("deleteBlockedReason", deleteBlockedReason);
        }

        if (tableType != null && !tableType.isBlank()) {
            return list.stream().filter(x -> tableType.equals(x.get("primaryTableType"))).toList();
        }
        return list;
    }

    // @feature template-publish @rule M17
    public Map<String, Object> getPublishOverview() {
        requireTemplateViewMenu();
        ensureDefaultQueryTemplate();
        List<Map<String, Object>> drafts = versionRepository.listPublishOverviewDrafts();
        List<Object> draftIds = drafts.stream().map(d -> d.get("tmplVersionGid")).toList();
        Map<Long, Integer> fieldCounts = definitionRepository.countFieldsByVersions(draftIds);
        drafts.forEach(d -> d.put("fieldCount", fieldCounts.getOrDefault(d.get("tmplVersionGid"), 0)));
        List<Map<String, Object>> published = versionRepository.listPublishOverviewPublished();
        return Map.of("drafts", drafts, "published", published);
    }

    // @feature template-designer @rule M03
    public List<Map<String, Object>> listCustomTypes() {
        customTypeRepository.ensureBuiltinTypes();
        return customTypeRepository.listAll();
    }

    public Map<String, Object> createCustomType(Map<String, Object> req) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        String code = reqString(req, "typeCode", "类型编码不能为空").toUpperCase(Locale.ROOT);
        String name = reqString(req, "typeName", "类型名称不能为空");
        String tableType = reqString(req, "tableType", "基础分类不能为空");
        String storageMode = req.get("storageMode") != null && !req.get("storageMode").toString().isBlank()
                ? req.get("storageMode").toString()
                : ("DIMENSION".equals(tableType) ? "DIM_JSON" : ("QUERY".equals(tableType) ? "QUERY_ONLY" : "DTL_JSON"));
        Long resourceGid = req.get("resourceGid") != null && !req.get("resourceGid").toString().isBlank()
                ? Long.parseLong(req.get("resourceGid").toString()) : null;
        String desc = req.get("description") != null ? req.get("description").toString() : "";
        String user = UserContext.require().getUsername();

        return transactionTemplate.execute(status -> {
            if (customTypeRepository.existsByCode(code)) {
                throw new BizException("DUPLICATE_KEY", "报表类型编码已存在: " + code);
            }
            long gid = customTypeRepository.insertCustom(
                    code, name, tableType, storageMode, resourceGid, desc, Timestamp.from(Instant.now()), user);
            return Map.of("typeGid", gid, "typeCode", code, "typeName", name, "tableType", tableType, "storageMode", storageMode);
        });
    }

    public void deleteCustomType(Long typeGid) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        transactionTemplate.executeWithoutResult(status -> {
            if (customTypeRepository.isBuiltin(typeGid)) {
                throw new BizException("FORBIDDEN", "系统内置报表类型不能删除");
            }
            customTypeRepository.deleteByGid(typeGid);
        });
    }

    /**
     * 空白新建或复制已发布模板（M01 / M02 / M04 / AT01 / AT21）。
     */
    // @feature template-designer @rule M01
    @SuppressWarnings("unchecked")
    public Map<String, Object> createTemplate(Map<String, Object> req) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        String user = UserContext.require().getUsername();
        String tmplCode = reqString(req, "tmplCode", "模板编码不能为空");
        String tmplName = reqString(req, "tmplName", "模板名称不能为空");
        String scopeType = req.get("scopeType") != null ? req.get("scopeType").toString() : "COMMON";
        Long rawOwnerTaskGid = req.get("ownerTaskGid") != null && !req.get("ownerTaskGid").toString().isBlank()
                ? Long.parseLong(req.get("ownerTaskGid").toString()) : null;
        if ("TASK".equals(scopeType) && rawOwnerTaskGid == null) {
            throw new BizException("VALIDATION_ERROR", "任务专用模板必须明确所属监审任务");
        }
        Long ownerTaskGid = "COMMON".equals(scopeType) ? null : rawOwnerTaskGid;

        Long copiedFromVerGid = req.get("copyFromVersionGid") != null && !req.get("copyFromVersionGid").toString().isBlank()
                ? Long.parseLong(req.get("copyFromVersionGid").toString()) : null;

        Long createdVerGid = transactionTemplate.execute(status -> {
            if (templateRepository.existsCodeInScope(tmplCode, scopeType, ownerTaskGid, null)) {
                throw new BizException("DUPLICATE_KEY", "模板编码在当前适用范围内已存在: " + tmplCode);
            }
            if (copiedFromVerGid != null) {
                String state = versionRepository.findVersionState(copiedFromVerGid);
                if (!"PUBLISHED".equals(state)) {
                    throw new BizException("VALIDATION_ERROR", "只能从已发布的模板版本复制");
                }
                validateCopySource(copiedFromVerGid, scopeType, ownerTaskGid);
            }

            long tmplGid = idGenerator.nextId();
            long verGid = idGenerator.nextId();
            Timestamp now = Timestamp.from(Instant.now());

            templateRepository.insert(tmplGid, tmplCode, tmplName, scopeType, ownerTaskGid, copiedFromVerGid, now, user);

            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("tmplCode", tmplCode);
            manifest.put("tmplName", tmplName);
            manifest.put("reportTitle", req.getOrDefault("reportTitle", tmplName));
            manifest.put("unitInfo", req.getOrDefault("unitInfo", "单位：万元"));
            manifest.put("instructions", req.getOrDefault("instructions", ""));
            versionRepository.insertDraft(verGid, tmplGid, 1, JsonCodec.toJson(manifest), now, user);

            if (copiedFromVerGid != null) {
                Map<String, Object> overrideManifest = new LinkedHashMap<>();
                overrideManifest.put("tmplCode", tmplCode);
                overrideManifest.put("tmplName", tmplName);
                overrideManifest.put("reportTitle",
                        req.get("reportTitle") != null && !req.get("reportTitle").toString().isBlank()
                                ? req.get("reportTitle") : tmplName);
                if (req.containsKey("unitInfo") && req.get("unitInfo") != null) {
                    overrideManifest.put("unitInfo", req.get("unitInfo"));
                }
                if (req.containsKey("instructions") && req.get("instructions") != null) {
                    overrideManifest.put("instructions", req.get("instructions"));
                }
                draftService.copyVersionContent(copiedFromVerGid, verGid, user, overrideManifest);
            } else {
                List<Map<String, Object>> blocks = (List<Map<String, Object>>) req.get("blocks");
                if (blocks == null || blocks.isEmpty()) {
                    String tableType = req.get("tableType") != null ? req.get("tableType").toString() : "DIMENSION";
                    String storageMode = req.get("storageMode") != null ? req.get("storageMode").toString()
                            : ("DIMENSION".equals(tableType) ? "DIM_JSON" : ("QUERY".equals(tableType) ? "QUERY_ONLY" : "DTL_JSON"));
                    Map<String, Object> defaultBlock = new LinkedHashMap<>();
                    defaultBlock.put("blockKey", "BLK_MAIN");
                    defaultBlock.put("blockName", tmplName);
                    defaultBlock.put("tableType", tableType);
                    defaultBlock.put("storageMode", storageMode);
                    defaultBlock.put("businessType", req.getOrDefault("businessType", tableType));
                    defaultBlock.put("resourceGid", req.get("resourceGid"));
                    blocks = List.of(defaultBlock);
                }
                initBlocks(verGid, blocks, user, now);
            }

            auditLogService.record(ownerTaskGid, null, null, "TEMPLATE", String.valueOf(tmplGid), null, null,
                    null, Map.of("tmplCode", tmplCode, "tmplName", tmplName, "versionGid", verGid), "创建模板草稿");
            return verGid;
        });

        return draftService.getVersionDetail(createdVerGid);
    }

    /**
     * 删除未被引用的模板（CR-008 / M33）。
     */
    // @feature template-designer @rule M33
    public Map<String, Object> deleteTemplate(Long tmplGid) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        return transactionTemplate.execute(status -> {
            Map<String, Object> tmpl = templateRepository.findBasicByGid(tmplGid)
                    .orElseThrow(() -> new BizException("NOT_FOUND", "模板不存在: " + tmplGid));
            String tmplCode = String.valueOf(tmpl.get("TMPL_CODE"));
            String tmplName = String.valueOf(tmpl.get("TMPL_NAME"));
            String scopeType = String.valueOf(tmpl.get("SCOPE_TYPE"));
            Long ownerTaskGid = GidCodec.toLong(tmpl.get("OWNER_TASK_GID"));

            if (DEFAULT_QUERY_TMPL_CODE.equals(tmplCode)) {
                throw new BizException("TMPL_REFERENCED", "模板 [" + tmplName + "] 为系统预置查询模板，不能删除");
            }

            List<String> boundMaterials = definitionRepository.findBoundMaterialNames(tmplGid);
            if (!boundMaterials.isEmpty()) {
                throw new BizException("TMPL_REFERENCED",
                        "模板 [" + tmplName + "] 已被任务资料 " + TemplateDraftService.summarizeRefs(boundMaterials)
                                + " 绑定采用，不能删除；请先在报送设置中换版或解除采用");
            }

            List<String> profileRefs = definitionRepository.findFetchProfileReferrers(tmplGid);
            if (!profileRefs.isEmpty()) {
                throw new BizException("TMPL_REFERENCED",
                        "模板 [" + tmplName + "] 已被取数方案 " + TemplateDraftService.summarizeRefs(profileRefs)
                                + " 引用，不能删除；请先解除取数方案绑定");
            }

            List<String> externalRefs = definitionRepository.findExternalTemplateRefs().getOrDefault(tmplGid, List.of());
            if (!externalRefs.isEmpty()) {
                throw new BizException("TMPL_REFERENCED",
                        "模板 [" + tmplName + "] 已被其他模板 " + TemplateDraftService.summarizeRefs(externalRefs)
                                + " 作为外部来源引用，不能删除；请先调整引用方规则");
            }

            List<Long> verGids = versionRepository.listVersionGidsByTemplate(tmplGid);
            for (Long verGid : verGids) {
                definitionRepository.deleteVersionContent(verGid);
            }
            versionRepository.deleteByTemplate(tmplGid);
            templateRepository.deleteByGid(tmplGid);
            draftService.evictPublishedCache(verGids);

            auditLogService.record(ownerTaskGid, null, null, "TEMPLATE_DELETE", String.valueOf(tmplGid), null, null,
                    Map.of("tmplCode", tmplCode, "tmplName", tmplName, "scopeType", scopeType, "versionCount", verGids.size()),
                    null, "删除未被引用的模板");
            return Map.of("deleted", true, "tmplGid", tmplGid, "tmplCode", tmplCode, "versionCount", verGids.size());
        });
    }

    /**
     * 确保系统内置至少一张已发布的标准「查询表」模板。
     */
    public Long ensureDefaultQueryTemplate() {
        Optional<Long> existed = templateRepository.findLatestVersionGidByCode(DEFAULT_QUERY_TMPL_CODE);
        if (existed.isPresent()) return existed.get();
        try {
            long tmplGid = idGenerator.nextId();
            long verGid = idGenerator.nextId();
            Timestamp now = Timestamp.from(Instant.now());
            Map<String, Object> manifest = Map.of(
                    "tmplCode", DEFAULT_QUERY_TMPL_CODE, "tmplName", "中台受托运维收入查询表", "unitInfo", "单位：万元");
            templateRepository.insert(tmplGid, DEFAULT_QUERY_TMPL_CODE, "中台受托运维收入查询表",
                    "COMMON", null, null, now, "system");
            versionRepository.insertPublishedDirect(verGid, tmplGid, 1,
                    JsonCodec.sha256(manifest), JsonCodec.toJson(manifest), now, "system");

            Map<String, Object> blkCfg = new LinkedHashMap<>();
            blkCfg.put("matchFields", List.of());
            blkCfg.put("reportInfo", Map.of(
                    "title", "中台受托运维收入明细查询",
                    "unitInfo", "单位：万元",
                    "instructions", "只读查询中台受托运维合同收入明细，支持中台多单位联合分页、条件筛选与导出。"));
            Map<String, Object> queryCfg = new LinkedHashMap<>();
            queryCfg.put("pagination", true);
            queryCfg.put("multiple", true);
            queryCfg.put("allowMultiOrgSelect", true);
            queryCfg.put("pageSizes", List.of(20, 50, 200, 500));
            queryCfg.put("defaultPageSize", 20);
            queryCfg.put("fixedParams", List.of(Map.of("paramKey", "year", "label", "查询年度", "value", "2025")));
            blkCfg.put("queryConfig", queryCfg);
            blkCfg.put("queryInterface", Map.of(
                    "resourceCode", "IF_MID_TRUST_REVENUE_QUERY",
                    "paramMappings", List.of(
                            Map.of("paramName", "compCodes", "sourceType", "CTX_ORGS", "fieldCode", ""),
                            Map.of("paramName", "year", "sourceType", "FIXED", "fieldCode", "2025")),
                    "resultMappings", List.of(
                            Map.of("sourceField", "compName", "targetField", "compName"),
                            Map.of("sourceField", "compCode", "targetField", "compCode"),
                            Map.of("sourceField", "contractNo", "targetField", "contractNo"),
                            Map.of("sourceField", "customerName", "targetField", "customerName"),
                            Map.of("sourceField", "serviceType", "targetField", "serviceType"),
                            Map.of("sourceField", "revenueAmt", "targetField", "revenueAmt"),
                            Map.of("sourceField", "taxRate", "targetField", "taxRate"),
                            Map.of("sourceField", "remark", "targetField", "remark"))));

            definitionRepository.insertBlock(verGid, "BLK_QRY", "受托运维收入查询", "QUERY", "QUERY_ONLY",
                    "QUERY", 8206L, 1, blkCfg, Map.of(), Map.of(), "system", now);
            List<Map<String, Object>> qFields = List.of(
                    Map.of("fieldKey", "FK_Q_ORG_NAME", "fieldCode", "compName", "fieldName", "业务单位", "dataType", "TEXT", "visible", true, "exportable", true, "queryable", true, "queryMode", "LIKE"),
                    Map.of("fieldKey", "FK_Q_ORG_CODE", "fieldCode", "compCode", "fieldName", "单位编码", "dataType", "TEXT", "visible", false, "exportable", false, "queryable", true, "queryMode", "EQ"),
                    Map.of("fieldKey", "FK_Q1", "fieldCode", "contractNo", "fieldName", "合同编号", "dataType", "TEXT", "visible", true, "exportable", true, "queryable", true, "queryMode", "LIKE"),
                    Map.of("fieldKey", "FK_Q2", "fieldCode", "customerName", "fieldName", "客户名称", "dataType", "TEXT", "visible", true, "exportable", true, "queryable", true, "queryMode", "LIKE"),
                    Map.of("fieldKey", "FK_Q3", "fieldCode", "serviceType", "fieldName", "运维服务类型", "dataType", "ENUM", "enumCode", "SERVICE_TYPE", "visible", true, "exportable", true, "queryable", true, "queryMode", "EQ"),
                    Map.of("fieldKey", "FK_Q4", "fieldCode", "revenueAmt", "fieldName", "收入金额(万元)", "dataType", "NUMBER", "displayFormat", "THOUSANDS", "displayScale", 2, "visible", true, "exportable", true, "queryable", true, "queryMode", "RANGE"),
                    Map.of("fieldKey", "FK_Q5", "fieldCode", "taxRate", "fieldName", "适用税率", "dataType", "NUMBER", "displayFormat", "PERCENT", "displayScale", 2, "visible", true, "exportable", true, "queryable", false),
                    Map.of("fieldKey", "FK_Q6", "fieldCode", "remark", "fieldName", "备注说明", "dataType", "TEXT", "visible", true, "exportable", true, "queryable", false)
            );
            definitionRepository.saveBlockFields(verGid, "BLK_QRY", "QUERY", "QUERY_ONLY", 8206L, null, qFields, "system", now);
            templateRepository.updateLatestVersionDirect(tmplGid, verGid);
            return verGid;
        } catch (Exception ignored) {
            return templateRepository.findLatestVersionGidByCode(DEFAULT_QUERY_TMPL_CODE).orElse(null);
        }
    }

    /**
     * 显式幂等修复方法（P2-01）：已从 {@code ApplicationReadyEvent} 自动启动链路剥离，
     * 仅在显式运维/测试或 T1 导入路径调用；仅作用于草稿版本，已发布版本一律不动。
     */
    // @feature template-designer @rule M18
    public void ensureTable49PresetStructure() {
        transactionTemplate.executeWithoutResult(status -> {
            ensureDynamicHeaderPreset(true);
            ensureDynamicHeaderPreset(false);
        });
    }

    // ---- TemplateFacade 跨模块契约实现 ----

    @Override
    public TemplateDefinition getVersionDefinition(Long tmplVersionGid) {
        return draftService.getVersionDefinition(tmplVersionGid);
    }

    @Override
    public boolean isQueryOnlyVersion(Long tmplVersionGid) {
        if (tmplVersionGid == null) return false;
        List<String> types = definitionRepository.findBlockTableTypes(tmplVersionGid);
        return !types.isEmpty() && types.stream().allMatch("QUERY"::equals);
    }

    @Override
    public List<EntityCatalogMeta> listEntityDataCatalogs() {
        return definitionRepository.listEntityDataCatalogs();
    }

    @Override
    public Optional<EntityCatalogMeta> findEntityCatalogByGid(Long resourceGid) {
        return definitionRepository.findEntityCatalogByGid(resourceGid);
    }

    @Override
    public Optional<EntityCatalogMeta> findEntityCatalogByTable(String table) {
        return definitionRepository.findEntityCatalogByTable(table);
    }

    @Override
    public List<String> fetchProfileReferrers(Long tmplGid) {
        return definitionRepository.findFetchProfileReferrers(tmplGid);
    }

    // ---- 内部辅助 ----

    private Long activeVersion(Map<String, Object> template) {
        Long draft = GidCodec.toLong(template.get("draftVersionGid"));
        return draft != null ? draft : GidCodec.toLong(template.get("latestVersionGid"));
    }

    private void requireTemplateViewMenu() {
        CurrentUser u = UserContext.require();
        if (!u.hasMenu("TEMPLATE_DESIGN") && !u.hasMenu("TEMPLATE_PUBLISH")) {
            throw new BizException("FORBIDDEN", "当前账号缺少模板设计或模板发布查看权限");
        }
    }

    @SuppressWarnings("unchecked")
    private void validateCopySource(Long sourceVerGid, String targetScopeType, Long targetOwnerTaskGid) {
        Map<String, Object> src = templateRepository.findTemplateMetaByVersionGid(sourceVerGid)
                .orElseThrow(() -> new BizException("NOT_FOUND", "来源模板版本不存在: " + sourceVerGid));
        String srcScope = String.valueOf(src.get("SCOPE_TYPE"));
        Long srcOwner = GidCodec.toLong(src.get("OWNER_TASK_GID"));
        String srcName = String.valueOf(src.get("TMPL_NAME"));
        if ("COMMON".equals(targetScopeType) && !"COMMON".equals(srcScope)) {
            throw new BizException("EXT_SCOPE_FORBIDDEN", "公共模板不能从任务专用模板 [" + srcName + "] 复制");
        }
        if ("TASK".equals(targetScopeType) && "TASK".equals(srcScope) && !Objects.equals(targetOwnerTaskGid, srcOwner)) {
            throw new BizException("EXT_SCOPE_FORBIDDEN", "任务专用模板不能跨任务复制其他任务的私有模板 [" + srcName + "]");
        }

        Map<String, Object> sourceDef = draftService.getVersionDetail(sourceVerGid);
        Set<Long> externalTmplGids = new LinkedHashSet<>();
        for (Map<String, Object> block : (List<Map<String, Object>>) sourceDef.getOrDefault("blocks", List.of())) {
            for (Map<String, Object> rule : (List<Map<String, Object>>) block.getOrDefault("rules", List.of())) {
                if (!(rule.get("expression") instanceof Map<?, ?> expr)) continue;
                if (!(expr.get("sources") instanceof List<?> sources)) continue;
                for (Object sObj : sources) {
                    if (!(sObj instanceof Map<?, ?> sm) || !"EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))) continue;
                    if (sm.get("sourceTmplGid") == null) continue;
                    externalTmplGids.add(GidCodec.toLong(sm.get("sourceTmplGid")));
                }
            }
        }
        for (Long extGid : externalTmplGids) {
            Map<String, Object> ext = templateRepository.findBasicByGid(extGid)
                    .orElseThrow(() -> new BizException("MISSING_EXT_TMPL", "来源模板引用的外部模板不存在: " + extGid));
            if (ext.get("LATEST_VERSION_GID") == null) {
                throw new BizException("MISSING_EXT_TMPL",
                        "来源模板引用的外部模板 [" + ext.get("TMPL_NAME") + "] 尚未发布");
            }
        }
    }

    private void initBlocks(Long verGid, List<Map<String, Object>> blocks, String user, Timestamp now) {
        int sortNo = 1;
        for (Map<String, Object> b : blocks) {
            String blockKey = b.get("blockKey") != null ? b.get("blockKey").toString() : ("BLK_" + sortNo);
            String blockName = b.get("blockName") != null ? b.get("blockName").toString() : blockKey;
            String tableType = b.get("tableType") != null ? b.get("tableType").toString() : "DIMENSION";
            String storageMode = b.get("storageMode") != null ? b.get("storageMode").toString()
                    : ("DIMENSION".equals(tableType) ? "DIM_JSON" : ("QUERY".equals(tableType) ? "QUERY_ONLY" : "DTL_JSON"));
            String businessType = b.get("businessType") != null ? b.get("businessType").toString() : tableType;
            Long resourceGid = b.get("resourceGid") != null && !b.get("resourceGid").toString().isBlank()
                    ? Long.parseLong(b.get("resourceGid").toString()) : null;

            List<String> defaultMatch = "DIMENSION".equals(tableType) ? List.of("itemCode") : List.of();
            Map<String, Object> blkCfg = new LinkedHashMap<>();
            blkCfg.put("matchFields", defaultMatch);
            blkCfg.put("reportInfo", Map.of("title", blockName, "unitInfo", "单位：万元", "instructions", ""));
            if ("DETAIL".equals(tableType)) {
                Map<String, Object> config = new LinkedHashMap<>(TemplateDefinitionRepository.defaultQueryConfig(tableType));
                if (b.get("queryConfig") instanceof Map<?, ?> supplied) {
                    supplied.forEach((key, value) -> config.put(key.toString(), value));
                }
                TemplateDefinitionRepository.normalizeBlockQueryConfig(tableType, config);
                blkCfg.put("queryConfig", config);
            } else if ("DIMENSION".equals(tableType)) {
                Map<String, Object> config = new LinkedHashMap<>(TemplateDefinitionRepository.defaultQueryConfig(tableType));
                TemplateDefinitionRepository.normalizeBlockQueryConfig(tableType, config);
                blkCfg.put("queryConfig", config);
            } else if ("QUERY".equals(tableType)) {
                Map<String, Object> config = new LinkedHashMap<>(TemplateDefinitionRepository.defaultQueryConfig(tableType));
                if (b.get("queryConfig") instanceof Map<?, ?> supplied) {
                    supplied.forEach((key, value) -> config.put(key.toString(), value));
                }
                TemplateDefinitionRepository.normalizeBlockQueryConfig(tableType, config);
                blkCfg.put("queryConfig", config);
            }
            definitionRepository.insertBlock(verGid, blockKey, blockName, tableType, storageMode, businessType,
                    resourceGid, sortNo++, blkCfg, Map.of("enabled", false, "fields", List.of()), Map.of(), user, now);

            if ("DIMENSION".equals(tableType)) {
                definitionRepository.saveBlockFields(verGid, blockKey, tableType, storageMode, null, null, List.of(
                        Map.of("fieldKey", "FK_ITEM_CODE", "fieldCode", "itemCode", "fieldName", "项目编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false, "exportable", true),
                        Map.of("fieldKey", "FK_ITEM_NAME", "fieldCode", "itemName", "fieldName", "项目名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false, "exportable", true)
                ), user, now);
            } else if ("ENTITY".equals(storageMode) && resourceGid != null) {
                List<Map<String, Object>> entityFields = definitionRepository.loadEntityCatalogFields(resourceGid, businessType);
                definitionRepository.saveBlockFields(verGid, blockKey, tableType, storageMode, resourceGid, businessType, entityFields, user, now);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void ensureDynamicHeaderPreset(boolean table49) {
        List<TemplateDefinitionRepository.PresetBlockRow> blocks = definitionRepository.lockDraftPresetBlocks(table49);
        Timestamp now = Timestamp.from(Instant.now());
        for (TemplateDefinitionRepository.PresetBlockRow block : blocks) {
            String state = versionRepository.findVersionState(block.versionGid());
            if (!"DRAFT".equals(state)) continue;
            String sourceCode = table49 ? "PLACE_NAME" : "ASSET_NAME";
            List<Map<String, Object>> sourceItems = definitionRepository.findDimItemsByCode(
                    block.versionGid(), block.key(), sourceCode);
            if (sourceItems.isEmpty()) {
                if (!table49) continue;
                Map<String, Object> item = buildTable49PlaceNameItem(
                        definitionRepository.loadBlockFields(block.versionGid(), block.key(), "DIMENSION", block.storageMode()));
                definitionRepository.prependDimItem(block.versionGid(), block.key(), item, now);
                sourceItems = List.of(item);
            }
            Map<String, Object> blockConfig = new LinkedHashMap<>(JsonCodec.parseMap(block.blockConfig()));
            Map<String, Object> reportInfo = blockConfig.get("reportInfo") instanceof Map<?, ?> info
                    ? new LinkedHashMap<>((Map<String, Object>) info) : new LinkedHashMap<>();
            if (reportInfo.containsKey("dynamicHeaderExport")) continue;

            reportInfo.put("dynamicHeaderExport", table49
                    ? defaultDynamicHeaderExport(sourceItems, "PLACE_NAME", "IK_PLACE_NAME", "GROUP_HEADER", true)
                    : defaultDynamicHeaderExport(sourceItems, "ASSET_NAME", "", "LEAF_HEADER", false));
            reportInfo.put("presetTable", true);
            reportInfo.put("allowColumnExpansion", true);
            blockConfig.put("reportInfo", reportInfo);

            Map<String, Object> aggConfig = new LinkedHashMap<>(JsonCodec.parseMap(block.aggConfig()));
            aggConfig.put("enabled", false);
            aggConfig.put("forbidden", true);
            definitionRepository.updateBlockConfigs(block.gid(), blockConfig, aggConfig, now);
        }
    }

    private Map<String, Object> defaultDynamicHeaderExport(List<Map<String, Object>> items, String sourceCode,
                                                           String fallbackKey, String target, boolean stripPrefix) {
        String sourceKey = items.stream().filter(it -> sourceCode.equals(it.get("itemCode")))
                .map(it -> Objects.toString(it.get("itemKey"), "")).filter(key -> !key.isBlank())
                .findFirst().orElse(fallbackKey);
        return Map.of("enabled", true, "sourceItemKey", sourceKey, "sourceItemCode", sourceCode,
                "replaceTarget", target, "stripLeafGroupPrefix", stripPrefix, "hideSourceRow", true,
                "emptySlotPolicy", "HIDE_EMPTY_COLUMNS");
    }

    private Map<String, Object> buildTable49PlaceNameItem(List<Map<String, Object>> fields) {
        Map<String, Object> cellConfig = new LinkedHashMap<>();
        Map<String, List<Map<String, Object>>> groups = new LinkedHashMap<>();
        List<Map<String, Object>> standalone = new ArrayList<>();
        for (Map<String, Object> f : fields) {
            if (isFixedItemField(f)) continue;
            String hp = normalizeHeaderPathString(f.get("headerPath"));
            if (!hp.isEmpty()) {
                groups.computeIfAbsent(hp, k -> new ArrayList<>()).add(f);
            } else {
                standalone.add(f);
            }
        }
        for (List<Map<String, Object>> cols : groups.values()) {
            for (int i = 0; i < cols.size(); i++) {
                String fk = String.valueOf(cols.get(i).get("fieldKey"));
                if (i == 0) {
                    cellConfig.put(fk, buildCellCfg("INPUT", "TEXT", false, ""));
                } else {
                    cellConfig.put(fk, buildCellCfg("FIXED_TEXT", "TEXT", true, "—"));
                }
            }
        }
        for (Map<String, Object> f : standalone) {
            if ("NUMBER".equals(String.valueOf(f.get("dataType")))) {
                cellConfig.put(String.valueOf(f.get("fieldKey")), buildCellCfg("FIXED_TEXT", "TEXT", true, "—"));
            }
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("itemKey", "IK_PLACE_NAME");
        item.put("itemCode", "PLACE_NAME");
        item.put("itemName", "主要社保缴纳地");
        item.put("attrs", Map.of("itemName", "主要社保缴纳地"));
        item.put("cellConfig", cellConfig);
        return item;
    }

    private static boolean isFixedItemField(Map<String, Object> field) {
        String role = Objects.toString(field.get("role"), "");
        return FIXED_ITEM_ROLES.contains(role) || Boolean.TRUE.equals(field.get("fixedItem"));
    }

    private static String normalizeHeaderPathString(Object hp) {
        if (hp == null) return "";
        if (hp instanceof List<?> l) {
            return l.stream().map(x -> x == null ? "" : x.toString().trim()).filter(s -> !s.isEmpty())
                    .reduce((a, b) -> a + "/" + b).orElse("");
        }
        return hp.toString().trim();
    }

    private static Map<String, Object> buildCellCfg(String kind, String dataType, boolean readonly, String defaultValue) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("kind", kind);
        c.put("dataType", dataType);
        c.put("readonly", readonly);
        c.put("required", false);
        c.put("allowManualOverride", false);
        c.put("displayFormat", "PLAIN");
        c.put("displayScale", 2);
        c.put("unit", "");
        c.put("defaultValue", defaultValue);
        return c;
    }

    private static String reqString(Map<String, Object> m, String k, String errMsg) {
        Object v = m.get(k);
        if (v == null || v.toString().isBlank()) {
            throw new BizException("VALIDATION_ERROR", errMsg);
        }
        return v.toString().trim();
    }

    @Override
    public List<Map<String, Object>> listEnabledResources(String kind) {
        return catalogResourceRepository.listEnabledResources(kind);
    }

    @Override
    public List<Map<String, Object>> listEnabledEnumDicts() {
        return catalogResourceRepository.listEnabledEnumDicts();
    }

    @Override
    public Long latestPublishedVersion(Long tmplGid) {
        return templateRepository.findLatestVersionGid(tmplGid);
    }

    @Override
    public Map<Long, BindingSummary> bindingSummaries(List<Long> versions) {
        return templateRepository.bindingSummaries(versions);
    }
}
