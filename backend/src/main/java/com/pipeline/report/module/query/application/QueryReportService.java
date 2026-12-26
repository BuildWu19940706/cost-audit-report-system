package com.pipeline.report.module.query.application;

import com.pipeline.report.adapter.port.ExternalFetchPort;
import com.pipeline.report.adapter.port.FetchPageResponse;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.adapter.port.OrgNode;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.engine.grid.QueryContract;
import com.pipeline.report.engine.grid.BlockDisplayPolicy;
import static com.pipeline.report.engine.grid.ReportCsv.*;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.kernel.snapshot.PageSnapshotStore.PageContext;
import com.pipeline.report.kernel.snapshot.PageSnapshotStore;
import com.pipeline.report.module.query.facade.QueryFacade;
import com.pipeline.report.module.query.infra.WorkspaceQueryProjection;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;

/**
 * 查询报表应用服务（CR-026 重构为真正的中台多单位联合分页、条件下推与逐行授权核验）。
 *
 * <p>严禁逐单位循环查询、全量加载后内存分页或当前页二次过滤；页面、Excel、CSV 均不再自动附加编报单位列。</p>
 */
// @feature query-material @rule M11 @rule AT98 @rule AT100 @rule AT101 @rule AT102 @rule AT103 @rule AT105 @rule AT106
@Service("queryReportApplicationService")
@RequiredArgsConstructor
public class QueryReportService implements QueryFacade {

    private static final int EXPORT_BATCH_SIZE = 500;
    private static final int MAX_EXPORT_BATCH_PAGES = 500;
    private final ExternalFetchPort fetchAdapter;
    private final MenuAuthPort authAdapter;
    private final TemplateFacade templateFacade;
    private final OrgPort orgAdapter;
    private final WriteGuardService writeGuard;
    private final WorkspaceQueryProjection projection;
    private final PageSnapshotStore pageSnapshotStore;

    /** 查询资料跨页导出安全行数上限（Q7 / AT103），超限返回 VALIDATION_ERROR，绝不静默截断。 */
    @Value("${report.query.csv-max-rows:50000}")
    private int csvMaxRows = 50000;

    /**
     * 按资料实例执行只读联合分页查询（每次仅发一次中台分页请求）。
     */
    // @feature query-material @rule AT100 @rule AT101 @rule AT102
    public Map<String, Object> executeMaterialQuery(Long relUnitGid, String blockKey, List<String> compIds,
                                                    Map<String, Object> filters, int pageNo, int pageSize) {
        return executeMaterialQuery(relUnitGid, blockKey, compIds, filters, pageNo, pageSize, false);
    }

    @Override
    // @feature query-material @rule AT98 @rule AT100 @rule AT101 @rule AT102 @rule AT106
    public Map<String, Object> executeMaterialQuery(Long relUnitGid, String blockKey, List<String> compIds,
                                                    Map<String, Object> filters, int pageNo, int pageSize, boolean includeAllRows) {
        QueryContext qc = resolveMaterialQueryContext(relUnitGid, blockKey, compIds, filters);
        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.max(1, Math.min(pageSize, 500));

        Map<String, Object> resolvedParams = buildJointQueryParams(qc, qc.safeFilters);
        FetchPageResponse resp = invokeAndValidatePage(qc, resolvedParams, safePageNo, safePageSize);
        List<Map<String, Object>> mappedRows = mapAndVerifyRows(qc, resp.getRows(), safePageNo, safePageSize);

        String snapshotId = pageSnapshotStore.issue(UserContext.require(),
                pageContext(qc, safePageNo, safePageSize), resp.getTotalCount(), mappedRows);

        String materialName = projection.findMaterialName(qc.ctx.sourceIndexGid());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("relUnitGid", relUnitGid);
        out.put("tmplVersionGid", qc.tmplVersionGid);
        out.put("tmplName", qc.tmplName);
        out.put("materialName", materialName);
        out.put("blockKey", qc.block.get("blockKey"));
        out.put("blockName", qc.block.get("blockName"));
        out.put("resourceCode", qc.resourceCode);
        out.put("selectedCompIds", qc.targetCompIds);
        out.put("selectedCompCodes", qc.authorizedCompCodes);
        out.put("multiOrgMode", qc.multiOrgMode);
        out.put("resolvedParams", resolvedParams);
        out.put("queryConfig", qc.queryConfig);
        out.put("reportInfo", qc.block.getOrDefault("reportInfo", Map.of()));
        out.put("fields", qc.fields);
        out.put("total", resp.getTotalCount());
        out.put("totalPages", resp.getTotalPages());
        out.put("pageNum", safePageNo);
        out.put("pageNo", safePageNo);
        out.put("pageSize", safePageSize);
        out.put("outOfRange", resp.getTotalCount() > 0 && mappedRows.isEmpty() && (long) (safePageNo - 1) * safePageSize >= resp.getTotalCount());
        out.put("rows", mappedRows);
        out.put("pageSnapshotId", snapshotId);
        if (includeAllRows) out.put("allMatchedRows", collectJointExportRows(qc, resolvedParams));
        return out;
    }

    /**
     * 按模板版本直接执行查询（共享联合分页、筛选下推与逐行授权复核）。
     */
    @Override
    // @feature query-material @rule AT100 @rule AT101 @rule AT102
    public Map<String, Object> executeTemplateQuery(Long tmplVersionGid, Object taskGid, Object dataVersionGid,
                                                    List<String> compIds, Map<String, Object> filters,
                                                    int pageNo, int pageSize, boolean includeAllRows) {
        authAdapter.requireMenu("QUERY_REPORT");
        QueryContext qc = resolveTemplateQueryContext(tmplVersionGid, taskGid, dataVersionGid, compIds, filters);
        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.max(1, Math.min(pageSize, 500));

        Map<String, Object> resolvedParams = buildJointQueryParams(qc, qc.safeFilters);
        FetchPageResponse resp = invokeAndValidatePage(qc, resolvedParams, safePageNo, safePageSize);
        List<Map<String, Object>> mappedRows = mapAndVerifyRows(qc, resp.getRows(), safePageNo, safePageSize);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tmplVersionGid", tmplVersionGid);
        out.put("tmplName", qc.tmplName);
        out.put("blockKey", qc.block.get("blockKey"));
        out.put("resourceCode", qc.resourceCode);
        out.put("selectedCompIds", qc.targetCompIds);
        out.put("selectedCompCodes", qc.authorizedCompCodes);
        out.put("resolvedParams", resolvedParams);
        out.put("queryConfig", qc.queryConfig);
        out.put("reportInfo", qc.block.getOrDefault("reportInfo", Map.of()));
        out.put("fields", qc.fields);
        out.put("total", resp.getTotalCount());
        out.put("totalPages", resp.getTotalPages());
        out.put("pageNum", safePageNo);
        out.put("pageNo", safePageNo);
        out.put("pageSize", safePageSize);
        out.put("rows", mappedRows);
        if (includeAllRows) {
            List<Map<String, Object>> allRows = collectJointExportRows(qc, resolvedParams);
            out.put("allMatchedRows", allRows);
        }
        return out;
    }

    /**
     * 按导出范围加载查询数据（ALL / FILTERED / CURRENT_PAGE），供普通 Excel / CSV 导出共用（AT103 / AT104 / AT106）。
     */
    @Override
    // @feature query-material @rule AT103 @rule AT104 @rule AT106
    public QueryExportData loadQueryExportData(Long relUnitGid, String blockKey, List<String> compIds,
                                                   Map<String, Object> filters, String exportScope,
                                                   int pageNo, int pageSize, String pageSnapshotId) {
        QueryExport export = prepareExport(relUnitGid, blockKey, compIds, filters, exportScope,
                pageNo, pageSize, pageSnapshotId);
        QueryContext qc = export.context();
        String name = projection.findMaterialName(qc.ctx.sourceIndexGid());
        List<Map<String, Object>> rows = new ArrayList<>();
        forEachExportRow(export, rows::add);
        return new QueryExportData(name == null ? qc.tmplName : name, qc.block, rows,
                qc.targetCompIds.size(), export.rowNoStart());
    }

    private record QueryExport(QueryContext context, PageSnapshotStore.PageSnapshot snapshot) {
        int rowNoStart() {
            return snapshot == null ? 1 : BlockDisplayPolicy.computeRowNoStart(snapshot.pageNum(), snapshot.pageSize());
        }
    }

    private PageContext pageContext(QueryContext qc, int page, int size) {
        return new PageContext(qc.ctx.relUnitGid(), qc.tmplVersionGid, String.valueOf(qc.block.get("blockKey")),
                "", qc.targetCompIds, qc.safeFilters, QueryContract.sortBy(qc.contract), page, size);
    }

    private QueryExport prepareExport(Long rel, String block, List<String> units, Map<String, Object> filters,
                                      String scope, int page, int size, String snapshotId) {
        String normalized = normalizeExportScope(scope);
        var qc = resolveMaterialQueryContext(rel, block, units, "ALL".equals(normalized) ? Map.of() : filters);
        var snapshot = "CURRENT_PAGE".equals(normalized) ? pageSnapshotStore.requireValid(
                snapshotId, UserContext.require(), pageContext(qc, page, size)) : null;
        return new QueryExport(qc, snapshot);
    }

    private void forEachExportRow(QueryExport export, Consumer<Map<String, Object>> consumer) {
        if (export.snapshot() != null) {
            export.snapshot().rows().forEach(consumer);
            return;
        }
        QueryContext qc = export.context();
        streamJointExportRows(qc, buildJointQueryParams(qc, qc.safeFilters), consumer);
    }

    /**
     * 查询资料普通 CSV 受控导出（遵循所见即所得、UTF-8 BOM、单行中文表头、无编码行、公式注入防护、三范围支持）。
     */
    // @feature query-material @rule AT98 @rule AT99 @rule AT103 @rule AT104 @rule AT105 @rule AT106
    @Override
    @SuppressWarnings("unchecked")
    public Path exportQueryCsvToTempFile(Long relUnitGid, String blockKey, List<String> compIds,
                                         Map<String, Object> filters, String exportScope,
                                         int pageNo, int pageSize, String pageSnapshotId) {
        QueryExport export = prepareExport(relUnitGid, blockKey, compIds, filters, exportScope,
                pageNo, pageSize, pageSnapshotId);
        var visibleFields = BlockDisplayPolicy.visibleFields(export.context().block);
        boolean showRowNo = BlockDisplayPolicy.shouldShowRowNo(export.context().block);
        Map<String, Map<String, String>> enumLabelMap = loadEnumLabelLookup();

        Path temp = createExportTempFile();
        try (OutputStream os = Files.newOutputStream(temp);
             BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(os, StandardCharsets.UTF_8))) {
            writer.write('\uFEFF');
            writeCsvRow(writer, buildFlatHeader(showRowNo, false, visibleFields));
            int[] seq = {export.rowNoStart()};
            forEachExportRow(export, wrapped -> {
                Map<String, Object> values = extractRowValues(wrapped);
                List<String> cells = new ArrayList<>();
                if (showRowNo) {
                    cells.add(String.valueOf(seq[0]++));
                }
                for (Map<String, Object> f : visibleFields) {
                    String fc = String.valueOf(f.get("fieldCode"));
                    cells.add(formatCsvValue(values.get(fc), f, enumLabelMap));
                }
                writeCsvRow(writer, cells);
            });
            return temp;
        } catch (BizException e) {
            deleteQuietly(temp);
            throw e;
        } catch (IOException e) {
            deleteQuietly(temp);
            throw new BizException("INTERNAL_ERROR", "导出 CSV 失败，请稍后重试", null, false);
        } catch (Throwable t) {
            deleteQuietly(temp);
            throw t;
        }
    }

    // @feature query-material @rule AT102
    public FetchPageResponse searchDirect(String requestedResource, Map<String, Object> params, int page, int size) {
        authAdapter.requireMenu("QUERY_REPORT");
        String resource = requestedResource == null || requestedResource.isBlank()
                ? "IF_MID_TRUST_REVENUE_QUERY" : requestedResource.trim();
        var contract = loadResourceContract(resource);
        if (contract == null || !Boolean.TRUE.equals(contract.get("supportsPaging"))
                || !Boolean.TRUE.equals(contract.get("supportsMultiOrg"))
                || Objects.toString(contract.get("rowOrgCodeField"), "").isBlank()
                || !QueryContract.validOrgParam(Objects.toString(contract.get("multiOrgParam"), "").trim())) {
            throw new BizException("FORBIDDEN", "仅允许直查已启用且具备联合分页与行级授权契约的查询资源");
        }
        Map<String, Object> raw = params == null ? Map.of() : params;
        String actor = UserContext.require().getCompId();
        Map<String, OrgNode> byId = new HashMap<>(), byCode = new HashMap<>();
        for (var node : orgAdapter.listSelfAndDescendants(actor)) {
            if (!writeGuard.withinDrilldownScope(node.getCompId())) continue;
            byId.put(node.getCompId(), node);
            if (node.getCompCode() != null && !node.getCompCode().isBlank()) byCode.put(node.getCompCode().trim(), node);
        }
        Set<String> codes = new LinkedHashSet<>();
        for (String key : List.of("compIds", "compId", "compCodes", "compCode")) {
            if (!raw.containsKey(key)) continue;
            Object value = raw.get(key);
            Collection<?> requested = key.endsWith("s") && value instanceof Collection<?> items
                    ? items : Collections.singleton(value);
            if (requested.isEmpty() || key.endsWith("s") != (value instanceof Collection<?>)) {
                throw new BizException("FORBIDDEN", "查询单位参数格式不正确");
            }
            Set<String> current = new LinkedHashSet<>();
            for (Object item : requested) {
                var node = (key.startsWith("compId") ? byId : byCode).get(Objects.toString(item, "").trim());
                if (node == null || node.getCompCode() == null || node.getCompCode().isBlank()) {
                    throw new BizException("FORBIDDEN", "单位未授权或缺少中台编码");
                }
                current.add(node.getCompCode().trim());
            }
            if (!codes.isEmpty() && !codes.equals(current)) throw new BizException("FORBIDDEN", "查询单位参数互相冲突");
            codes.addAll(current);
        }
        if (codes.isEmpty()) {
            var self = byId.get(actor);
            if (self == null || self.getCompCode() == null || self.getCompCode().isBlank())
                throw new BizException("FORBIDDEN", "当前单位无有效组织编码");
            codes.add(self.getCompCode().trim());
        }
        int max = parsePositiveInt(contract.get("maxOrgCount"), 0);
        if (max > 0 && codes.size() > max) throw new BizException("VALIDATION_ERROR", "超过接口单位数量上限");
        Map<String, Object> safe = new LinkedHashMap<>();
        // 直查没有资料绑定，仅接收契约声明的业务参数。任务资料查询必须使用绑定入口。
        for (var param : raw.entrySet()) {
            String key = param.getKey();
            if (Set.of("compId", "compIds", "compCode", "compCodes").contains(key)) continue;
            if (QueryContract.RESERVED.contains(key) || key.equals(contract.get("multiOrgParam"))
                    || !(contract.get("params") instanceof List<?> names) || !names.contains(key)) {
                throw new BizException("FORBIDDEN", "直查禁止覆盖控制参数或使用未声明参数");
            }
            safe.put(key, param.getValue());
        }
        safe.put(contract.get("multiOrgParam").toString().trim(), List.copyOf(codes));
        safe.put("sortBy", QueryContract.sortBy(contract));
        var response = fetchAdapter.fetchPage(resource, safe, page, size);
        validateResponse(response, page, size);
        for (var row : response.getRows()) requireRowOrg(row, contract.get("rowOrgCodeField").toString(), codes);
        return response;
    }

    private static String requireRowOrg(Map<String, Object> row, String key, Set<String> codes) {
        String code = row == null ? "" : Objects.toString(row.get(key), "").trim();
        if (code.isEmpty() || !codes.contains(code)) {
            throw new BizException("FORBIDDEN", "查询接口返回行缺少单位标识或单位越权");
        }
        return code;
    }

    // ---------------------------------------------------------------------
    // 上下文解析、契约校验与单位授权
    // ---------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private QueryContext resolveMaterialQueryContext(Long relUnitGid, String blockKey,
                                                     List<String> compIds, Map<String, Object> filters) {
        InstanceSnapshot ctx = writeGuard.requireWorkspaceReadable(relUnitGid);
        if (!ctx.queryOnly()) {
            throw new BizException("VALIDATION_ERROR", "该资料为填报类资料，不能按只读查询接口执行");
        }
        Map<String, Object> tmpl = templateFacade.getVersionDefinition(ctx.tmplVersionGid()).toLegacyMap();
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmpl.getOrDefault("blocks", List.of());
        Map<String, Object> block = resolveQueryBlock(blocks, blockKey);
        return buildValidatedContext(ctx, ctx.tmplVersionGid(), ctx.taskGid(), ctx.dataVersionGid(),
                ctx.sourceCompId(), String.valueOf(tmpl.get("tmplName")), block, compIds, filters);
    }

    @SuppressWarnings("unchecked")
    private QueryContext resolveTemplateQueryContext(Long tmplVersionGid, Object taskGid, Object dataVersionGid,
                                                     List<String> compIds, Map<String, Object> filters) {
        Map<String, Object> tmpl = templateFacade.getVersionDefinition(tmplVersionGid).toLegacyMap();
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmpl.getOrDefault("blocks", List.of());
        Map<String, Object> block = resolveQueryBlock(blocks, null);
        String defaultCompId = UserContext.require().getCompId();
        return buildValidatedContext(null, tmplVersionGid, taskGid, dataVersionGid,
                defaultCompId, String.valueOf(tmpl.get("tmplName")), block, compIds, filters);
    }

    @SuppressWarnings("unchecked")
    private QueryContext buildValidatedContext(InstanceSnapshot ctx, Long tmplVersionGid,
                                               Object taskGid, Object dataVersionGid,
                                               String defaultCompId, String tmplName,
                                               Map<String, Object> block, List<String> compIds,
                                               Map<String, Object> filters) {
        Map<String, Object> queryInterface = (Map<String, Object>) block.getOrDefault("queryInterface", Map.of());
        Map<String, Object> queryConfig = (Map<String, Object>) block.getOrDefault("queryConfig", Map.of());
        List<Map<String, Object>> fields = (List<Map<String, Object>>) block.getOrDefault("fields", List.of());

        String resourceCode = queryInterface.get("resourceCode") == null
                ? "" : queryInterface.get("resourceCode").toString().trim();
        if (resourceCode.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "查询模板未绑定有效的查询接口资源，请先配置并升级模板");
        }

        // 1. 单位授权校验与编码转换（先于任何上游接口调用）
        List<String> targetCompIds;
        if (compIds == null || compIds.isEmpty()) {
            targetCompIds = List.of(defaultCompId);
        } else {
            List<String> cleaned = new ArrayList<>();
            for (String raw : compIds) {
                if (raw == null || raw.isBlank()) {
                    throw new BizException("VALIDATION_ERROR", "查询单位列表包含空单位标识");
                }
                String trimmed = raw.trim();
                if (!cleaned.contains(trimmed)) cleaned.add(trimmed);
            }
            targetCompIds = cleaned.isEmpty() ? List.of(defaultCompId) : List.copyOf(cleaned);
        }

        boolean multiOrgMode = targetCompIds.size() > 1;
        if (multiOrgMode && !BlockDisplayPolicy.isMultiOrgAllowed(block)) {
            throw new BizException("FORBIDDEN", "当前查询模板未开启多单位选择");
        }

        var authorizedUnits = authorizeUnits(ctx, taskGid, dataVersionGid, tmplVersionGid, targetCompIds);
        Map<String, OrgNode> authorizedByCode = new LinkedHashMap<>();
        for (OrgNode node : authorizedUnits.values()) {
            authorizedByCode.putIfAbsent(node.getCompCode().trim(), node);
        }
        List<String> authorizedCompCodes = List.copyOf(authorizedByCode.keySet());

        // 2. 校验中台联合分页与行级授权标识契约（历史旧配置运行时明确失败并提示升级，禁止退化）
        if (Boolean.FALSE.equals(queryConfig.get("pagination"))) {
            throw new BizException("VALIDATION_ERROR",
                    "当前查询模板关闭了分页配置（pagination=false），已不符合中台联合分页规范，请升级模板并换版");
        }
        Map<String, Object> contract = loadResourceContract(resourceCode);
        if (contract == null || contract.isEmpty()) {
            throw new BizException("VALIDATION_ERROR",
                    "查询接口资源 [" + resourceCode + "] 不存在、未启用或缺少契约配置，请升级查询模板");
        }
        if (!Boolean.TRUE.equals(contract.get("supportsPaging"))) {
            throw new BizException("VALIDATION_ERROR",
                    "查询接口资源 [" + resourceCode + "] 不支持中台分页能力，请升级为联合分页查询资源");
        }
        String multiOrgParam = contract.get("multiOrgParam") == null ? "" : contract.get("multiOrgParam").toString().trim();
        if (!Boolean.TRUE.equals(contract.get("supportsMultiOrg")) || multiOrgParam.isEmpty()) {
            throw new BizException("VALIDATION_ERROR",
                    "查询接口资源 [" + resourceCode + "] 不支持多单位联合编码数组参数，请升级模板至支持联合分页的查询资源");
        }
        String rowOrgCodeField = contract.get("rowOrgCodeField") == null ? "" : contract.get("rowOrgCodeField").toString().trim();
        if (rowOrgCodeField.isEmpty()) {
            throw new BizException("VALIDATION_ERROR",
                    "查询接口资源 [" + resourceCode + "] 未声明稳定行级单位授权标识（rowOrgCodeField），请升级查询资源");
        }
        int maxOrgCount = parsePositiveInt(contract.get("maxOrgCount"), 0);
        if (maxOrgCount > 0 && authorizedCompCodes.size() > maxOrgCount) {
            throw new BizException("VALIDATION_ERROR",
                    "所选查询单位数量(" + authorizedCompCodes.size() + ")超过中台接口单次查询上限(" + maxOrgCount + ")，请缩小单位范围后重试");
        }

        QueryContract caps = QueryContract.parse(contract, queryInterface);
        if (!caps.validOrgMapping()) {
            throw new BizException("VALIDATION_ERROR",
                    "CTX_ORGS 必须唯一映射到 " + multiOrgParam + "，不得覆盖筛选和排序，请升级模板并换版");
        }

        // 3. 校验客户端筛选不得覆盖授权单位范围参数
        Map<String, Object> safeFilters = filters != null ? filters : Map.of();
        Set<String> protectedKeys = new HashSet<>(QueryContract.RESERVED);
        protectedKeys.add(multiOrgParam);
        validateNoScopeOverrideInFixedParams(queryConfig, protectedKeys);
        validateNoScopeOverrideInClientFilters(safeFilters, fields, protectedKeys);

        // 4. 校验可下推筛选能力
        return new QueryContext(
                ctx, tmplVersionGid, taskGid, dataVersionGid, tmplName, block,
                queryInterface, queryConfig, fields, resourceCode, contract,
                multiOrgParam, rowOrgCodeField,
                List.copyOf(targetCompIds), authorizedCompCodes,
                Collections.unmodifiableMap(authorizedByCode), unitCodes(authorizedUnits), multiOrgMode,
                safeFilters, caps.supportedModes(), caps.filterableFields(), caps.targetToSourceField(),
                Collections.unmodifiableSet(protectedKeys)
        );
    }

    // @feature query-material @rule AT102 @rule AT103
    private Map<String, OrgNode> authorizeUnits(InstanceSnapshot ctx, Object taskGid, Object dataVersionGid,
                                                long template, List<String> units) {
        Map<String, OrgNode> manageable = new HashMap<>();
        for (OrgNode node : orgAdapter.listSelfAndDescendants(UserContext.require().getCompId())) {
            manageable.put(node.getCompId(), node);
        }
        Map<String, OrgNode> selected = new LinkedHashMap<>();
        for (String cid : units) {
            OrgNode node = manageable.get(cid);
            if (node == null || !writeGuard.withinDrilldownScope(cid)) {
                throw new BizException("FORBIDDEN", "无权查看未知或非管辖单位的查询报表数据: " + cid);
            }
            if (node.getCompCode() == null || node.getCompCode().isBlank()) {
                throw new BizException("VALIDATION_ERROR", "单位缺少有效的外部中台单位编码，无法执行查询: " + cid);
            }
            selected.put(cid, node);
        }
        if (!(taskGid instanceof Number task) || !(dataVersionGid instanceof Number version)
                || !projection.coversQueryScope(task.longValue(), version.longValue(), template,
                        ctx == null ? null : ctx.sourceIndexGid(), units)) {
            throw new BizException("FORBIDDEN", "所选单位不在当前任务、版本和资料的有效查询范围内");
        }
        return selected;
    }

    private static Map<String, String> unitCodes(Map<String, OrgNode> units) {
        Map<String, String> codes = new LinkedHashMap<>();
        units.forEach((id, node) -> codes.put(id, node.getCompCode().trim()));
        return Map.copyOf(codes);
    }

    // @feature query-material @rule AT103
    private void recheckExportScope(QueryContext qc) {
        if (qc.ctx == null) {
            authAdapter.requireMenu("QUERY_REPORT");
        } else {
            var current = writeGuard.requireWorkspaceReadable(qc.ctx.relUnitGid());
            if (current.tmplVersionGid() != qc.tmplVersionGid || current.bindingRev() != qc.ctx.bindingRev()) {
                throw new BizException("BINDING_CHANGED", "查询资料绑定已变更，请重新查询后导出");
            }
        }
        var units = authorizeUnits(qc.ctx, qc.taskGid, qc.dataVersionGid, qc.tmplVersionGid, qc.targetCompIds);
        if (!unitCodes(units).equals(qc.unitCodes)) {
            throw new BizException("FORBIDDEN", "查询单位编码已变更，已中止导出");
        }
    }

    private void validateNoScopeOverrideInFixedParams(Map<String, Object> queryConfig, Set<String> protectedKeys) {
        if (queryConfig.get("fixedParams") instanceof List<?> fps) {
            for (Object o : fps) {
                if (!(o instanceof Map<?, ?> fp) || fp.get("paramKey") == null) continue;
                String pKey = fp.get("paramKey").toString().trim();
                if (protectedKeys.contains(pKey)) {
                    throw new BizException("FORBIDDEN", "固定查询参数禁止覆盖系统单位或授权控制参数: " + pKey);
                }
            }
        }
    }

    private void validateNoScopeOverrideInClientFilters(Map<String, Object> filters,
                                                        List<Map<String, Object>> fields,
                                                        Set<String> protectedKeys) {
        if (filters == null || filters.isEmpty()) return;
        Set<String> declaredQueryableCodes = new HashSet<>();
        for (Map<String, Object> f : fields) {
            if (Boolean.TRUE.equals(f.get("queryable")) && f.get("fieldCode") != null) {
                String fc = f.get("fieldCode").toString().trim();
                declaredQueryableCodes.add(fc);
                declaredQueryableCodes.add(fc + "_min");
                declaredQueryableCodes.add(fc + "_max");
            }
        }
        for (Map.Entry<String, Object> e : filters.entrySet()) {
            String key = e.getKey();
            Object val = e.getValue();
            if (key == null || val == null || val.toString().isBlank()) continue;
            // 若客户端直接注入 compCodes / compId / taskGid / dataVersionGid 等非声明筛选控制键，一律拒绝
            if (protectedKeys.contains(key) && !declaredQueryableCodes.contains(key)) {
                throw new BizException("FORBIDDEN", "查询条件禁止传入或覆盖受保护的单位/授权控制参数: " + key);
            }
        }
    }

    private Map<String, Object> buildJointQueryParams(QueryContext qc, Map<String, Object> filters) {
        Map<String, Object> resolvedParams = new LinkedHashMap<>();

        // 1. 模板固定参数（已校验不含受保护控制键）
        if (qc.queryConfig.get("fixedParams") instanceof List<?> fps) {
            for (Object o : fps) {
                if (o instanceof Map<?, ?> fp && fp.get("paramKey") != null && !fp.get("paramKey").toString().isBlank()) {
                    String pk = fp.get("paramKey").toString().trim();
                    if (!qc.protectedKeys.contains(pk)) {
                        resolvedParams.put(pk, fp.get("value"));
                    }
                }
            }
        }

        // 2. 模板参数映射（CTX_ORGS / CTX_ORG / CTX_TASK / CTX_VERSION / FIXED / FIELD）
        if (qc.queryInterface.get("paramMappings") instanceof List<?> pms) {
            for (Object o : pms) {
                if (!(o instanceof Map<?, ?> pm) || pm.get("paramName") == null) continue;
                String pname = pm.get("paramName").toString().trim();
                if (pname.isEmpty()) continue;
                String srcType = pm.get("sourceType") != null ? pm.get("sourceType").toString().trim().toUpperCase(Locale.ROOT) : "FIELD";
                String fcode = pm.get("fieldCode") != null ? pm.get("fieldCode").toString().trim() : "";
                switch (srcType) {
                    case "CTX_ORGS" -> resolvedParams.put(pname, qc.authorizedCompCodes);
                    case "CTX_ORG" -> resolvedParams.put(pname, qc.authorizedCompCodes.get(0));
                    case "CTX_TASK" -> resolvedParams.put(pname, qc.taskGid);
                    case "CTX_VERSION" -> resolvedParams.put(pname, qc.dataVersionGid);
                    case "FIXED" -> {
                        if (qc.protectedKeys.contains(pname)) {
                            throw new BizException("FORBIDDEN", "固定参数映射禁止覆盖受保护参数: " + pname);
                        }
                        resolvedParams.put(pname, fcode);
                    }
                    default -> {
                        if (qc.protectedKeys.contains(pname)) {
                            throw new BizException("FORBIDDEN", "查询条件字段映射禁止覆盖受保护参数: " + pname);
                        }
                        Object fv = filters.get(fcode);
                        if (fv != null && !fv.toString().isBlank()) {
                            resolvedParams.put(pname, fv);
                        }
                    }
                }
            }
        }

        // 3. 构建结构化下推筛选条件列表（按 AT87 规范化，NONE 不参与，不可下推明确报错）
        List<Map<String, Object>> pushedFilters = buildPushdownFilters(qc, filters);
        resolvedParams.put("filters", pushedFilters);

        // 4. 强制回写可信系统与授权控制参数（防止任何前置映射覆盖）
        resolvedParams.put(qc.multiOrgParam, qc.authorizedCompCodes);
        if (!"compCodes".equals(qc.multiOrgParam)) {
            resolvedParams.put("compCodes", qc.authorizedCompCodes);
        }
        if (qc.taskGid != null) resolvedParams.put("taskGid", qc.taskGid);
        if (qc.dataVersionGid != null) resolvedParams.put("dataVersionGid", qc.dataVersionGid);
        resolvedParams.put("sortBy", QueryContract.sortBy(qc.contract));
        return resolvedParams;
    }

    private List<Map<String, Object>> buildPushdownFilters(QueryContext qc, Map<String, Object> filters) {
        if (filters == null || filters.isEmpty()) return List.of();
        List<Map<String, Object>> criteria = new ArrayList<>();
        for (Map<String, Object> f : qc.fields) {
            if (!Boolean.TRUE.equals(f.get("queryable"))) continue;
            String fc = Objects.toString(f.get("fieldCode"), "").trim();
            if (fc.isEmpty()) continue;
            String mode = normalizeFilterMode(f.get("queryMode"));
            if ("NONE".equals(mode)) continue;

            String sourceField = qc.targetToSourceField.getOrDefault(fc, fc);

            if ("RANGE".equals(mode)) {
                String minStr = trimmedOrEmpty(filters.get(fc + "_min"));
                String maxStr = trimmedOrEmpty(filters.get(fc + "_max"));
                if (minStr.isEmpty() && maxStr.isEmpty()) continue;
                ensurePushable(qc, f, sourceField, mode);
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("field", sourceField);
                c.put("targetField", fc);
                c.put("mode", "RANGE");
                if (!minStr.isEmpty()) c.put("min", minStr);
                if (!maxStr.isEmpty()) c.put("max", maxStr);
                criteria.add(c);
            } else if ("IN".equals(mode)) {
                Object raw = filters.get(fc);
                List<String> vals = extractInValues(raw);
                if (vals.isEmpty()) continue;
                ensurePushable(qc, f, sourceField, mode);
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("field", sourceField);
                c.put("targetField", fc);
                c.put("mode", "IN");
                c.put("values", vals);
                c.put("value", String.join(",", vals));
                criteria.add(c);
            } else {
                String valStr = trimmedOrEmpty(filters.get(fc));
                if (valStr.isEmpty()) continue;
                ensurePushable(qc, f, sourceField, mode);
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("field", sourceField);
                c.put("targetField", fc);
                c.put("mode", mode);
                c.put("value", valStr);
                criteria.add(c);
            }
        }
        return criteria;
    }

    private void ensurePushable(QueryContext qc, Map<String, Object> field, String sourceField, String mode) {
        if (!qc.supportedFilterModes.contains(mode)) {
            throw new BizException("VALIDATION_ERROR",
                    "查询字段 [" + field.get("fieldName") + "] 的匹配方式 [" + mode + "] 不受接口契约支持，禁止退化为页内过滤");
        }
        String fc = Objects.toString(field.get("fieldCode"), "").trim();
        if (!qc.filterableFields.isEmpty() && !qc.filterableFields.contains(sourceField) && !qc.filterableFields.contains(fc)) {
            throw new BizException("VALIDATION_ERROR",
                    "查询字段 [" + field.get("fieldName") + "] 不受中台接口筛选下推支持，禁止退化为页内过滤");
        }
    }

    private FetchPageResponse invokeAndValidatePage(QueryContext qc, Map<String, Object> resolvedParams,
                                                    int pageNo, int pageSize) {
        FetchPageResponse resp = fetchAdapter.fetchPage(qc.resourceCode, resolvedParams, pageNo, pageSize);
        validateResponse(resp, pageNo, pageSize);
        return resp;
    }

    private static void validateResponse(FetchPageResponse resp, int pageNo, int pageSize) {
        if (resp == null || !resp.isSuccess()) {
            String msg = resp == null ? "查询接口返回空响应" : resp.getErrorMessage();
            throw new BizException("FETCH_FAILED", "查询接口调用失败：" + msg);
        }
        if (resp.getTotalCount() < 0) {
            throw new BizException("FETCH_FAILED", "查询接口返回非法的总条数: " + resp.getTotalCount());
        }
        if (resp.getPageNo() != pageNo || resp.getRows() == null || resp.getRows().size() > pageSize
                || resp.getRows().size() > resp.getTotalCount()) {
            throw new BizException("FETCH_FAILED", "查询接口返回页码或分页条数异常");
        }
    }

    /**
     * 逐行核验行级单位授权标识并按模板 resultMappings 映射业务字段（AT98 / AT102）。
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> mapAndVerifyRows(QueryContext qc, List<Map<String, Object>> rawRows,
                                                       int pageNo, int pageSize) {
        if (rawRows == null || rawRows.isEmpty()) return List.of();
        List<Map<String, Object>> resultMappings = qc.queryInterface.get("resultMappings") instanceof List<?> rm
                ? (List<Map<String, Object>>) rm : List.of();
        int rowNoStart = BlockDisplayPolicy.computeRowNoStart(pageNo, pageSize);
        List<Map<String, Object>> out = new ArrayList<>(rawRows.size());
        int idx = 0;
        for (Map<String, Object> raw : rawRows) {
            String orgCode = requireRowOrg(raw, qc.rowOrgCodeField, qc.authorizedByCode.keySet());
            OrgNode authorizedOrg = qc.authorizedByCode.get(orgCode);

            Map<String, Object> mappedValues = new LinkedHashMap<>();
            if (resultMappings.isEmpty()) {
                mappedValues.putAll(raw);
            } else {
                for (Map<String, Object> mapping : resultMappings) {
                    String source = String.valueOf(mapping.get("sourceField"));
                    String target = String.valueOf(mapping.get("targetField"));
                    mappedValues.put(target, raw.get(source));
                }
            }

            Map<String, Object> wrapped = new LinkedHashMap<>();
            wrapped.put("recordKey", "Q_" + orgCode + "_" + (rowNoStart + idx));
            wrapped.put("sourceCompId", authorizedOrg.getCompId());
            wrapped.put("sourceCompCode", orgCode);
            wrapped.put("sourceCompName", authorizedOrg.getCompName());
            wrapped.put("values", mappedValues);
            out.add(wrapped);
            idx++;
        }
        return out;
    }

    /**
     * 跨页联合导出分批取数（AT103）：
     * 每批均发一次联合分页请求；严格校验总条数上限、总数漂移、上游快照一致（若有）、提前空页与最终条数一致。
     */
    private List<Map<String, Object>> collectJointExportRows(QueryContext qc, Map<String, Object> resolvedParams) {
        List<Map<String, Object>> collected = new ArrayList<>();
        streamJointExportRows(qc, resolvedParams, collected::add);
        return collected;
    }

    // @feature query-material @rule AT103
    private void streamJointExportRows(QueryContext qc, Map<String, Object> resolvedParams,
                                       Consumer<Map<String, Object>> consumer) {
        int delivered = 0;
        Integer declaredTotal = null;
        String baselineSnapshot = null;
        String uniqueKeyField = resolveUniqueKeyField(qc.contract);
        Set<String> seenUniqueKeys = new HashSet<>();
        Map<String, Integer> firstBatchByRow = new HashMap<>();

        for (int batchPage = 1; ; batchPage++) {
            if (batchPage > MAX_EXPORT_BATCH_PAGES) {
                throw new BizException("LIMIT_EXCEEDED",
                        "查询导出分页次数超过上限(" + MAX_EXPORT_BATCH_PAGES + "页)，请缩小查询范围后重试");
            }
            Map<String, Object> params = new LinkedHashMap<>(resolvedParams);
            if (baselineSnapshot != null) params.put("sourceBatch", baselineSnapshot);
            FetchPageResponse resp = invokeAndValidatePage(qc, params, batchPage, EXPORT_BATCH_SIZE);
            int respTotal = resp.getTotalCount();
            if (respTotal > csvMaxRows) {
                throw new BizException("VALIDATION_ERROR",
                        "查询结果共 " + respTotal + " 行，超过导出上限(" + csvMaxRows + "行)，请缩小筛选范围后重试");
            }
            if (declaredTotal == null) {
                declaredTotal = respTotal;
                baselineSnapshot = normalizeSnapshotToken(resp.getSourceBatch());
            } else {
                if (respTotal != declaredTotal) {
                    throw new BizException("DATA_CHANGED",
                            "导出期间中台总记录数发生变化（原 " + declaredTotal + " 行，现 " + respTotal + " 行），已中止导出，请重新导出");
                }
                String curSnapshot = normalizeSnapshotToken(resp.getSourceBatch());
                if (!Objects.equals(baselineSnapshot, curSnapshot)) {
                    throw new BizException("DATA_CHANGED",
                            "导出期间中台数据快照发生变化，已中止导出，请重新导出");
                }
            }

            List<Map<String, Object>> pageMapped = mapAndVerifyRows(qc, resp.getRows(), batchPage, EXPORT_BATCH_SIZE);
            if (pageMapped.size() != Math.min(EXPORT_BATCH_SIZE, declaredTotal - delivered)) {
                throw new BizException("FETCH_FAILED", "中台分页进度异常，已中止导出");
            }
            if (uniqueKeyField.isEmpty()) {
                if (declaredTotal > EXPORT_BATCH_SIZE) {
                    checkBatchOverlap(resp.getRows(), batchPage, firstBatchByRow);
                }
            } else {
                for (Map<String, Object> rawRow : resp.getRows()) {
                    if (rawRow == null) continue;
                    Object uk = rawRow.get(uniqueKeyField);
                    if (uk == null || uk.toString().isBlank()) {
                        throw new BizException("FETCH_FAILED", "中台缺少契约声明的唯一行标识，已中止导出");
                    }
                    String keyStr = rawRow.get(qc.rowOrgCodeField).toString().trim() + "::" + uk.toString().trim();
                    if (!seenUniqueKeys.add(keyStr)) {
                        throw new BizException("FETCH_FAILED", "同一单位的唯一行标识重复 [" + keyStr + "]，已中止导出");
                    }
                }
            }
            delivered += pageMapped.size();
            boolean more = delivered < declaredTotal;
            // 未提供总页数时端口默认为 0，空结果也兼容返回 1 页。
            int expectedPages = declaredTotal == 0 ? 1 : 1 + (declaredTotal - 1) / EXPORT_BATCH_SIZE;
            if (resp.isHasMore() != more || (resp.getTotalPages() != 0 && resp.getTotalPages() != expectedPages)) {
                throw new BizException("FETCH_FAILED", "中台分页标识与总记录数不一致，已中止导出");
            }
            pageMapped.forEach(consumer);
            // 首批在构建上下文时鉴权，此后每批写入暂存后、继续请求或交付前重读有效范围。
            recheckExportScope(qc);
            if (!more) return;
        }
    }

    // @feature query-material @rule AT103
    private static void checkBatchOverlap(List<Map<String, Object>> rows, int batchPage,
                                          Map<String, Integer> firstBatchByRow) {
        // 原始行包含已核验的单位和未展示字段。无唯一键时只检查跨批重放，保留同批相同行。
        for (var row : rows) {
            Integer previous = firstBatchByRow.putIfAbsent(JsonCodec.sha256(row), batchPage);
            if (previous != null && previous != batchPage) {
                throw new BizException("FETCH_FAILED", "中台第 " + previous + " 批和第 " + batchPage
                        + " 批存在完全相同的记录，无法确认是否重复，已中止导出。请核对分页或配置稳定行标识");
            }
        }
    }

    private static int parsePositiveInt(Object raw, int fallback) {
        if (raw instanceof Number n) {
            int v = n.intValue();
            return v > 0 ? v : fallback;
        }
        if (raw != null && !raw.toString().isBlank()) {
            try {
                int v = Integer.parseInt(raw.toString().trim());
                return v > 0 ? v : fallback;
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static String resolveUniqueKeyField(Map<String, Object> contract) {
        if (contract == null) return "";
        Object f = contract.get("rowUniqueKeyField");
        if (f == null || f.toString().isBlank()) f = contract.get("uniqueKeyField");
        return f == null ? "" : f.toString().trim();
    }

    private Map<String, Object> loadResourceContract(String resourceCode) {
        if (resourceCode == null || resourceCode.isBlank()) return null;
        for (Map<String, Object> r : templateFacade.listEnabledResources(null)) {
            if ("QUERY_API".equals(r.get("resourceKind")) && resourceCode.equals(r.get("resourceCode"))) {
                Object contract = r.get("contract");
                if (contract instanceof Map<?, ?> m) {
                    Map<String, Object> out = new LinkedHashMap<>();
                    m.forEach((k, v) -> out.put(String.valueOf(k), v));
                    return out;
                }
                if (contract instanceof String s && !s.isBlank()) {
                    return JsonCodec.parseMap(s);
                }
                return Map.of();
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Map<String, String>> loadEnumLabelLookup() {
        Map<String, Map<String, String>> lookup = new LinkedHashMap<>();
        for (Map<String, Object> dict : templateFacade.listEnabledEnumDicts()) {
            String code = Objects.toString(dict.get("code"), "").trim();
            Map<String, String> options = new LinkedHashMap<>();
            if (dict.get("options") instanceof List<?> optList) {
                for (Object o : optList) {
                    if (o instanceof Map<?, ?> om) {
                        String val = Objects.toString(om.get("value"), "").trim();
                        String lbl = Objects.toString(om.get("label"), val).trim();
                        if (!val.isEmpty()) options.put(val, lbl);
                    }
                }
            }
            if (!code.isEmpty()) lookup.put(code, options);
            if (dict.get("aliases") instanceof List<?> aliases) {
                for (Object a : aliases) {
                    if (a != null && !a.toString().isBlank()) lookup.put(a.toString().trim(), options);
                }
            }
        }
        return lookup;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> extractRowValues(Map<String, Object> row) {
        if (row == null) return Map.of();
        if (row.get("values") instanceof Map<?, ?> vm) {
            return (Map<String, Object>) vm;
        }
        return row;
    }

    private static String normalizeExportScope(String raw) {
        if (raw == null || raw.isBlank()) return "FILTERED";
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if ("ALL".equals(upper) || "FILTERED".equals(upper) || "CURRENT_PAGE".equals(upper)) {
            return upper;
        }
        throw new BizException("VALIDATION_ERROR", "不支持的导出范围: " + raw);
    }

    private static String normalizeFilterMode(Object raw) {
        String mode = raw == null ? "EQ" : raw.toString().trim().toUpperCase(Locale.ROOT);
        return switch (mode) {
            case "LIKE", "FUZZY" -> "LIKE";
            case "RANGE" -> "RANGE";
            case "IN" -> "IN";
            case "NONE" -> "NONE";
            case "EQ", "EXACT", "PERIOD", "" -> "EQ";
            default -> mode;
        };
    }

    private static String trimmedOrEmpty(Object raw) {
        return raw == null ? "" : raw.toString().trim();
    }

    private static List<String> extractInValues(Object raw) {
        if (raw == null) return List.of();
        List<String> out = new ArrayList<>();
        if (raw instanceof Collection<?> col) {
            for (Object item : col) {
                if (item != null && !item.toString().isBlank()) out.add(item.toString().trim());
            }
            return out;
        }
        String s = raw.toString().trim();
        if (s.isEmpty()) return List.of();
        for (String part : s.split("[,，]")) {
            if (!part.isBlank()) out.add(part.trim());
        }
        return out;
    }

    private static String normalizeSnapshotToken(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return raw.trim();
    }

    private Path createExportTempFile() {
        try {
            return Files.createTempFile("query-export-", ".csv");
        } catch (IOException e) {
            throw new BizException("INTERNAL_ERROR", "创建导出临时文件失败，请稍后重试", null, false);
        }
    }

    private static void deleteQuietly(Path path) {
        if (path == null) return;
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    private Map<String, Object> resolveQueryBlock(List<Map<String, Object>> blocks, String blockKey) {
        if (blockKey != null && !blockKey.isBlank()) {
            return blocks.stream()
                    .filter(b -> blockKey.equals(b.get("blockKey")) && "QUERY".equals(b.get("tableType")))
                    .findFirst()
                    .orElseThrow(() -> new BizException("VALIDATION_ERROR", "指定的查询数据块不存在: " + blockKey));
        }
        return blocks.stream()
                .filter(b -> "QUERY".equals(b.get("tableType")))
                .findFirst()
                .orElseThrow(() -> new BizException("VALIDATION_ERROR", "所选模板不包含查询表数据块"));
    }

    private record QueryContext(
            InstanceSnapshot ctx,
            Long tmplVersionGid,
            Object taskGid,
            Object dataVersionGid,
            String tmplName,
            Map<String, Object> block,
            Map<String, Object> queryInterface,
            Map<String, Object> queryConfig,
            List<Map<String, Object>> fields,
            String resourceCode,
            Map<String, Object> contract,
            String multiOrgParam,
            String rowOrgCodeField,
            List<String> targetCompIds,
            List<String> authorizedCompCodes,
            Map<String, OrgNode> authorizedByCode,
            Map<String, String> unitCodes,
            boolean multiOrgMode,
            Map<String, Object> safeFilters,
            Set<String> supportedFilterModes,
            Set<String> filterableFields,
            Map<String, String> targetToSourceField,
            Set<String> protectedKeys
    ) {
    }
}
