package com.pipeline.report.module.query;

import com.pipeline.report.adapter.ExternalFetchAdapter;
import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.CurrentUser;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.common.WriteGuardService;
import com.pipeline.report.module.template.TemplateService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;

/**
 * 查询报表执行服务：支持从「数据编制与填报」穿透进入的查询类资料实例执行只读查询（含单单位/多单位切换与条件筛选）。
 */
@Service
@RequiredArgsConstructor
public class QueryReportService {

    private final ExternalFetchAdapter fetchAdapter;
    private final MenuAuthAdapter authAdapter;
    private final TemplateService templateService;
    private final OrgAdapter orgAdapter;
    private final WriteGuardService writeGuard;
    private final JdbcTemplate jdbcTemplate;

    /** 查询资料全量 CSV 导出安全行数上限（Q7 裁决），超限返回 VALIDATION_ERROR，绝不静默截断。 */
    @Value("${report.query.csv-max-rows:50000}")
    private int csvMaxRows = 50000;

    /**
     * 按资料实例执行只读查询（穿透工作台主入口，严格按目标实例/选中单位解析 CTX_ORG）。
     */
    public Map<String, Object> executeMaterialQuery(Long relUnitGid, String blockKey, List<String> compIds,
                                                    Map<String, Object> filters, int pageNo, int pageSize) {
        return executeMaterialQuery(relUnitGid, blockKey, compIds, filters, pageNo, pageSize, false);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> executeMaterialQuery(Long relUnitGid, String blockKey, List<String> compIds,
                                                    Map<String, Object> filters, int pageNo, int pageSize, boolean includeAllRows) {
        WriteGuardService.InstanceContext ctx = writeGuard.requireReadable(relUnitGid);
        if (!ctx.isQueryOnly()) {
            throw new BizException("VALIDATION_ERROR", "该资料为填报类资料，不能按只读查询接口执行");
        }

        Map<String, Object> tmpl = templateService.getVersionDetail(ctx.getTmplVersionGid());
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmpl.getOrDefault("blocks", List.of());
        Map<String, Object> block = resolveQueryBlock(blocks, blockKey);
        Map<String, Object> queryInterface = (Map<String, Object>) block.getOrDefault("queryInterface", Map.of());
        Map<String, Object> queryConfig = (Map<String, Object>) block.getOrDefault("queryConfig", Map.of());
        List<Map<String, Object>> fields = (List<Map<String, Object>>) block.getOrDefault("fields", List.of());

        String resourceCode = String.valueOf(queryInterface.getOrDefault("resourceCode", "IF_MID_TRUST_REVENUE"));
        if (resourceCode.isBlank()) resourceCode = "IF_MID_TRUST_REVENUE";

        // 校验可管辖单位范围与多选开关
        CurrentUser curUser = UserContext.require();
        Map<String, OrgAdapter.OrgNode> manageableMap = new LinkedHashMap<>();
        for (OrgAdapter.OrgNode n : orgAdapter.listSelfAndDescendants(curUser.getCompId())) {
            manageableMap.put(n.getCompId(), n);
        }
        List<String> targetComps = (compIds == null || compIds.isEmpty())
                ? List.of(ctx.getSourceCompId())
                : compIds.stream().filter(Objects::nonNull).filter(s -> !s.isBlank()).distinct().toList();
        if (targetComps.isEmpty()) {
            targetComps = List.of(ctx.getSourceCompId());
        }
        for (String cid : targetComps) {
            if (!manageableMap.containsKey(cid)) {
                throw new BizException("FORBIDDEN", "无权查看非管辖单位的查询报表数据: " + cid);
            }
        }
        boolean multiOrgMode = targetComps.size() > 1;
        if (multiOrgMode && !Boolean.TRUE.equals(queryConfig.get("allowMultiOrgSelect"))) {
            throw new BizException("FORBIDDEN", "当前查询模板未开启页内多单位选择");
        }

        Map<String, Object> safeFilters = filters != null ? filters : Map.of();
        QueryRows matches = new QueryRows(queryConfig, pageNo, pageSize, includeAllRows);
        Map<String, Object> lastResolvedParams = new LinkedHashMap<>();
        List<Map<String, Object>> perOrgParams = new ArrayList<>();

        for (String cid : targetComps) {
            OrgAdapter.OrgNode org = manageableMap.get(cid);
            Map<String, Object> resolvedParams = buildResolvedParams(org, ctx.getTaskGid(), ctx.getDataVersionGid(),
                    queryConfig, queryInterface, safeFilters);
            lastResolvedParams = resolvedParams;
            perOrgParams.add(resolvedParams);

            forEachMappedRow(resourceCode, resolvedParams, queryInterface, row -> {
                if (matchesFilters(row, fields, safeFilters)) {
                    Map<String, Object> wrapped = new LinkedHashMap<>();
                    wrapped.put("recordKey", "Q_" + cid + "_" + matches.total);
                    wrapped.put("sourceCompId", cid);
                    wrapped.put("sourceCompName", org.getCompName());
                    wrapped.put("values", row);
                    matches.add(wrapped);
                }
            });
        }

        String materialName = jdbcTemplate.queryForObject(
                "SELECT PRJ_NAME FROM OOS_PC_SOURCE_INDEX WHERE SOURCE_INDEX_GID = ?",
                String.class, ctx.getSourceIndexGid());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("relUnitGid", relUnitGid);
        out.put("tmplVersionGid", ctx.getTmplVersionGid());
        out.put("tmplName", tmpl.get("tmplName"));
        out.put("materialName", materialName);
        out.put("blockKey", block.get("blockKey"));
        out.put("blockName", block.get("blockName"));
        out.put("resourceCode", resourceCode);
        out.put("selectedCompIds", targetComps);
        out.put("multiOrgMode", multiOrgMode);
        out.put("resolvedParams", multiOrgMode ? perOrgParams : lastResolvedParams);
        out.put("queryConfig", queryConfig);
        out.put("reportInfo", block.getOrDefault("reportInfo", Map.of()));
        out.put("fields", fields);
        matches.writeTo(out);
        return out;
    }

    /**
     * 按模板版本直接执行查询（保留旧端点兼容）。
     */
    public Map<String, Object> executeTemplateQuery(Long tmplVersionGid, Object taskGid, Object dataVersionGid,
                                                    Map<String, Object> filters, int pageNo, int pageSize) {
        return executeTemplateQuery(tmplVersionGid, taskGid, dataVersionGid, filters, pageNo, pageSize, false);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> executeTemplateQuery(Long tmplVersionGid, Object taskGid, Object dataVersionGid,
                                                    Map<String, Object> filters, int pageNo, int pageSize, boolean includeAllRows) {
        authAdapter.requireMenu("QUERY_REPORT");
        Map<String, Object> tmpl = templateService.getVersionDetail(tmplVersionGid);
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmpl.getOrDefault("blocks", List.of());
        Map<String, Object> block = resolveQueryBlock(blocks, null);
        Map<String, Object> queryInterface = (Map<String, Object>) block.getOrDefault("queryInterface", Map.of());
        Map<String, Object> queryConfig = (Map<String, Object>) block.getOrDefault("queryConfig", Map.of());
        List<Map<String, Object>> fields = (List<Map<String, Object>>) block.getOrDefault("fields", List.of());

        String resourceCode = String.valueOf(queryInterface.getOrDefault("resourceCode", "IF_MID_TRUST_REVENUE"));
        if (resourceCode.isBlank()) resourceCode = "IF_MID_TRUST_REVENUE";

        OrgAdapter.OrgNode org = orgAdapter.getOrg(UserContext.require().getCompId());
        Map<String, Object> safeFilters = filters != null ? filters : Map.of();
        Map<String, Object> resolvedParams = buildResolvedParams(org, taskGid, dataVersionGid, queryConfig, queryInterface, safeFilters);
        QueryRows matches = new QueryRows(queryConfig, pageNo, pageSize, includeAllRows);
        forEachMappedRow(resourceCode, resolvedParams, queryInterface, row -> {
            if (matchesFilters(row, fields, safeFilters)) {
                matches.add(row);
            }
        });

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tmplVersionGid", tmplVersionGid);
        out.put("tmplName", tmpl.get("tmplName"));
        out.put("resourceCode", resourceCode);
        out.put("resolvedParams", resolvedParams);
        out.put("queryConfig", queryConfig);
        out.put("fields", fields);
        matches.writeTo(out);
        return out;
    }

    /**
     * 查询资料全量 CSV 受控导出（封堵 P0-02 静默少行）：
     * 复用 {@link #executeMaterialQuery} 的管辖单位过滤、多单位开关与条件筛选，服务端输出 UTF-8 BOM CSV，
     * 超过 {@code report.query.csv-max-rows} 上限时返回 VALIDATION_ERROR，绝不静默截断。
     */
    @SuppressWarnings("unchecked")
    public byte[] exportQueryCsv(Long relUnitGid, String blockKey, List<String> compIds, Map<String, Object> filters) {
        Map<String, Object> qr = executeMaterialQuery(relUnitGid, blockKey, compIds, filters, 1, csvMaxRows, true);
        List<Map<String, Object>> allFields = (List<Map<String, Object>>) qr.getOrDefault("fields", List.of());
        List<Map<String, Object>> exportFields = allFields.stream()
                .filter(f -> f.get("exportable") == null || Boolean.TRUE.equals(f.get("exportable")))
                .toList();
        boolean multiOrgMode = Boolean.TRUE.equals(qr.get("multiOrgMode"));
        List<Map<String, Object>> allRows = (List<Map<String, Object>>) qr.getOrDefault(
                "allMatchedRows", qr.getOrDefault("rows", List.of()));
        if (allRows.size() > csvMaxRows) {
            throw new BizException("VALIDATION_ERROR",
                    "查询结果共 " + allRows.size() + " 行，超过 CSV 导出上限(" + csvMaxRows + "行)，请缩小筛选范围后重试");
        }

        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        List<String> header = new ArrayList<>();
        if (multiOrgMode) header.add("编报单位");
        for (Map<String, Object> f : exportFields) {
            header.add(f.get("fieldName") != null ? String.valueOf(f.get("fieldName")) : String.valueOf(f.get("fieldCode")));
        }
        appendCsvLine(sb, header);
        for (Map<String, Object> row : allRows) {
            List<String> line = new ArrayList<>();
            if (multiOrgMode) {
                line.add(String.valueOf(row.getOrDefault("sourceCompName", row.getOrDefault("sourceCompId", ""))));
            }
            Map<String, Object> vals = (Map<String, Object>) row.getOrDefault("values", Map.of());
            for (Map<String, Object> f : exportFields) {
                Object v = vals.get(String.valueOf(f.get("fieldCode")));
                line.add(v == null ? "" : String.valueOf(v));
            }
            appendCsvLine(sb, line);
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendCsvLine(StringBuilder sb, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) sb.append(',');
            String c = cells.get(i) == null ? "" : cells.get(i);
            sb.append('"').append(c.replace("\"", "\"\"")).append('"');
        }
        sb.append("\r\n");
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

    private Map<String, Object> buildResolvedParams(OrgAdapter.OrgNode org, Object taskGid, Object dataVersionGid,
                                                    Map<String, Object> queryConfig, Map<String, Object> queryInterface,
                                                    Map<String, Object> filters) {
        Map<String, Object> resolvedParams = new LinkedHashMap<>();
        if (queryInterface.get("paramMappings") instanceof List<?> pms) {
            for (Object o : pms) {
                if (o instanceof Map<?, ?> pm && pm.get("paramName") != null) {
                    String pname = pm.get("paramName").toString();
                    String srcType = pm.get("sourceType") != null ? pm.get("sourceType").toString() : "FIELD";
                    String fcode = pm.get("fieldCode") != null ? pm.get("fieldCode").toString() : "";
                    switch (srcType) {
                        case "CTX_ORG" -> resolvedParams.put(pname, org.getCompCode());
                        case "CTX_TASK" -> resolvedParams.put(pname, taskGid);
                        case "CTX_VERSION" -> resolvedParams.put(pname, dataVersionGid);
                        case "FIXED" -> resolvedParams.put(pname, fcode);
                        default -> {
                            if (filters.containsKey(fcode) && filters.get(fcode) != null && !filters.get(fcode).toString().isBlank()) {
                                resolvedParams.put(pname, filters.get(fcode));
                            }
                        }
                    }
                }
            }
        }
        // 固定查询参数自动拼接，优先于用户手工筛选条件
        if (queryConfig.get("fixedParams") instanceof List<?> fps) {
            for (Object o : fps) {
                if (o instanceof Map<?, ?> fp && fp.get("paramKey") != null && !fp.get("paramKey").toString().isBlank()) {
                    resolvedParams.put(fp.get("paramKey").toString().trim(), fp.get("value"));
                }
            }
        }
        // 系统上下文参数始终受控，不可被固定参数或前端筛选覆盖
        resolvedParams.put("compId", org.getCompId());
        resolvedParams.put("compCode", org.getCompCode());
        resolvedParams.put("compName", org.getCompName());
        if (taskGid != null) resolvedParams.put("taskGid", taskGid);
        if (dataVersionGid != null) resolvedParams.put("dataVersionGid", dataVersionGid);
        return resolvedParams;
    }

    private static final int MAX_QUERY_FETCH_PAGES = 200;
    private static final int MAX_QUERY_FETCH_ROWS = 100_000;

    @SuppressWarnings("unchecked")
    private void forEachMappedRow(String resourceCode, Map<String, Object> resolvedParams,
                                  Map<String, Object> queryInterface, Consumer<Map<String, Object>> consumer) {
        List<Map<String, Object>> resultMappings = queryInterface.get("resultMappings") instanceof List<?> rm
                ? (List<Map<String, Object>>) rm : List.of();
        int totalFetched = 0;
        for (int page = 1; ; page++) {
            if (page > MAX_QUERY_FETCH_PAGES) {
                throw new BizException("LIMIT_EXCEEDED", "查询接口分页次数超过上限(" + MAX_QUERY_FETCH_PAGES + "页)，已中止拉取");
            }
            ExternalFetchAdapter.FetchPageResponse resp = fetchAdapter.fetchPage(resourceCode, resolvedParams, page, 500);
            if (!resp.isSuccess()) {
                throw new BizException("FETCH_FAILED", "查询接口调用失败：" + resp.getErrorMessage());
            }
            if (resp.getRows() == null) return;
            for (Map<String, Object> raw : resp.getRows()) {
                totalFetched++;
                if (totalFetched > MAX_QUERY_FETCH_ROWS) {
                    throw new BizException("LIMIT_EXCEEDED", "查询接口返回总行数超过上限(" + MAX_QUERY_FETCH_ROWS + "行)，请缩小查询条件");
                }
                if (resultMappings.isEmpty()) {
                    consumer.accept(new LinkedHashMap<>(raw));
                } else {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (Map<String, Object> mapping : resultMappings) {
                        String source = String.valueOf(mapping.get("sourceField"));
                        String target = String.valueOf(mapping.get("targetField"));
                        row.put(target, raw.get(source));
                    }
                    consumer.accept(row);
                }
            }
            if (!resp.isHasMore() || (resp.getTotalPages() > 0 && page >= resp.getTotalPages())) {
                return;
            }
        }
    }

    /** 逐页统计匹配总数，仅按调用方请求保留当前页或全部匹配记录。 */
    private static final class QueryRows {
        private final int pageNo;
        private final int pageSize;
        private final long from;
        private final long to;
        private final List<Map<String, Object>> pageRows = new ArrayList<>();
        private final List<Map<String, Object>> allRows;
        private int total;

        QueryRows(Map<String, Object> config, int pageNo, int pageSize, boolean includeAllRows) {
            this.pageNo = Math.max(1, pageNo);
            this.pageSize = includeAllRows ? Math.max(1, pageSize) : Math.max(1, Math.min(pageSize, 500));
            boolean pagination = !Boolean.FALSE.equals(config.get("pagination"));
            from = pagination ? (long) (this.pageNo - 1) * this.pageSize : 0;
            to = pagination ? from + this.pageSize : Long.MAX_VALUE;
            allRows = includeAllRows ? (pagination ? new ArrayList<>() : pageRows) : null;
        }

        void add(Map<String, Object> row) {
            if (total >= from && total < to) pageRows.add(row);
            if (allRows != null && allRows != pageRows) allRows.add(row);
            total++;
        }

        void writeTo(Map<String, Object> out) {
            out.put("total", total);
            out.put("pageNum", pageNo);
            out.put("pageNo", pageNo);
            out.put("pageSize", pageSize);
            out.put("rows", pageRows);
            if (allRows != null) out.put("allMatchedRows", allRows);
        }
    }

    private boolean matchesFilters(Map<String, Object> row, List<Map<String, Object>> fields, Map<String, Object> filters) {
        if (filters == null || filters.isEmpty()) return true;
        for (Map<String, Object> f : fields) {
            if (!Boolean.TRUE.equals(f.get("queryable"))) continue;
            String fc = String.valueOf(f.get("fieldCode"));
            String mode = String.valueOf(f.getOrDefault("queryMode", "EQ"));
            if ("RANGE".equals(mode)) {
                Object minObj = filters.get(fc + "_min");
                Object maxObj = filters.get(fc + "_max");
                if ((minObj == null || minObj.toString().isBlank()) && (maxObj == null || maxObj.toString().isBlank())) continue;
                Object val = row.get(fc);
                if (val == null || val.toString().isBlank()) return false;
                try {
                    BigDecimal v = new BigDecimal(val.toString().trim());
                    if (minObj != null && !minObj.toString().isBlank() && v.compareTo(new BigDecimal(minObj.toString().trim())) < 0) return false;
                    if (maxObj != null && !maxObj.toString().isBlank() && v.compareTo(new BigDecimal(maxObj.toString().trim())) > 0) return false;
                } catch (Exception ignored) {
                    String sv = val.toString().trim();
                    if (minObj != null && !minObj.toString().isBlank() && sv.compareTo(minObj.toString().trim()) < 0) return false;
                    if (maxObj != null && !maxObj.toString().isBlank() && sv.compareTo(maxObj.toString().trim()) > 0) return false;
                }
            } else {
                Object fv = filters.get(fc);
                if (fv == null || fv.toString().isBlank()) continue;
                Object rv = row.get(fc);
                if (rv == null) return false;
                String sRow = rv.toString().trim();
                String sFilter = fv.toString().trim();
                if ("LIKE".equals(mode)) {
                    if (!sRow.toLowerCase().contains(sFilter.toLowerCase())) return false;
                } else if ("IN".equals(mode)) {
                    Set<String> allowed = new HashSet<>(Arrays.asList(sFilter.split("[,，]")));
                    if (!allowed.contains(sRow)) return false;
                } else {
                    if (!sRow.equalsIgnoreCase(sFilter)) return false;
                }
            }
        }
        return true;
    }
}
