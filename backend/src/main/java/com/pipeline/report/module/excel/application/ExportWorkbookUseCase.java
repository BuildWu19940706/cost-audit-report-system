package com.pipeline.report.module.excel.application;

import com.pipeline.report.kernel.guard.WritePolicy;
import com.pipeline.report.adapter.port.OrgNode;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.engine.grid.BlockDisplayPolicy;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.kernel.snapshot.PageSnapshotStore.PageContext;
import com.pipeline.report.kernel.snapshot.PageSnapshotStore;
import com.pipeline.report.module.excel.infra.*;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.query.facade.QueryFacade;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import static com.pipeline.report.engine.grid.DetailFilter.matchesFilters;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.StandardOpenOption;
import java.nio.file.Files;
import java.util.*;

import static com.pipeline.report.module.excel.domain.ExcelBlockRules.*;

@Service
@RequiredArgsConstructor
public class ExportWorkbookUseCase {
    private static final int MAX_MERGED_SHEETS = 50;
    private static final int BATCH_LOAD_SIZE = 500;

    private final WriteGuardService writeGuard;
    private final TemplateFacade templates;
    private final FillDataFacade fillService;
    private final ExcelReadProjection projection;
    private final OrgPort orgAdapter;
    private final PeriodResolver periodResolver;
    private final QueryFacade queryReportService;
    private final StandardExcelExporter standard;
    private final PresentationExcelExporter display;
    private final BlockNormalExporter blockNormalExporter;
    private final PageSnapshotStore pageSnapshotStore;

    @Value("${report.export.max-rows:100000}")
    private int maxExportRows = 100000;

    /**
     * 导出查询报表普通 Excel（支持 ALL / FILTERED / CURRENT_PAGE、可见列、序号联动、无编报单位附加列）。
     */
    // @feature excel-io @rule AT98 @rule AT103 @rule AT104 @rule AT105 @rule AT106
    public byte[] exportQueryReport(Long relUnitGid, String blockKey, List<String> compIds,
                                    Map<String, Object> filters, String exportScope,
                                    int pageNo, int pageSize, String pageSnapshotId) {
        var qr = queryReportService.loadQueryExportData(
                relUnitGid, blockKey, compIds, filters, exportScope, pageNo, pageSize, pageSnapshotId);
        return blockNormalExporter.exportExcel(queryInput(qr));
    }

    private BlockNormalExporter.NormalExportInput queryInput(QueryFacade.QueryExportData data) {
        return new BlockNormalExporter.NormalExportInput(data.title(), data.block(), data.rows(),
                data.selectedCount(), data.rowNoStart(), loadEnumLabelLookup());
    }

    public byte[] exportQueryReport(Long relUnitGid, String blockKey, List<String> compIds,
                                    Map<String, Object> filters, int pageNo, int pageSize) {
        return exportQueryReport(relUnitGid, blockKey, compIds, filters, "FILTERED", pageNo, pageSize, null);
    }

    /** 兼容需要字节数组的进程内调用。HTTP 下载直接使用 openBlockExport。 */
    public byte[] exportBlockNormal(Long relUnitGid, String blockKey, String format, String scope,
                                    String periodKey, List<String> compIds, Map<String, Object> filters,
                                    Integer pageNum, Integer pageSize, String pageSnapshotId) {
        try (var data = openBlockExport(relUnitGid, blockKey, format, scope, periodKey, compIds, filters,
                pageNum, pageSize, pageSnapshotId)) {
            return data.readAllBytes();
        } catch (IOException e) {
            throw new BizException("INTERNAL_ERROR", "读取导出文件失败，请重新导出");
        }
    }

    /** 完成鉴权和全部批次校验后才提供文件流，由调用方关闭。 */
    // @feature excel-io @rule AT96 @rule AT97 @rule AT99 @rule AT103 @rule AT104 @rule AT105 @rule AT106
    public InputStream openBlockExport(Long relUnitGid, String blockKey, String format, String scope,
                                       String periodKey, List<String> compIds, Map<String, Object> filters,
                                       Integer pageNum, Integer pageSize, String pageSnapshotId) throws IOException {
        String normFormat = format == null || format.isBlank() ? "EXCEL" : format.trim().toUpperCase(Locale.ROOT);
        if (!"EXCEL".equals(normFormat) && !"CSV".equals(normFormat)) {
            throw new BizException("VALIDATION_ERROR", "不支持的导出格式: " + format);
        }
        String normScope = scope == null || scope.isBlank() ? "ALL" : scope.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ALL", "FILTERED", "CURRENT_PAGE").contains(normScope)) {
            throw new BizException("VALIDATION_ERROR", "不支持的导出范围: " + scope);
        }

        InstanceSnapshot ctx = writeGuard.requireWorkspaceReadable(relUnitGid);
        if (ctx.queryOnly()) {
            int pNo = pageNum == null ? 1 : Math.max(1, pageNum);
            int pSize = pageSize == null ? 20 : Math.max(1, Math.min(pageSize, 500));
            if ("EXCEL".equals(normFormat)) {
                return new ByteArrayInputStream(exportQueryReport(
                        relUnitGid, blockKey, compIds, filters, normScope, pNo, pSize, pageSnapshotId));
            }
            var csv = queryReportService.exportQueryCsvToTempFile(
                    relUnitGid, blockKey, compIds, filters, normScope, pNo, pSize, pageSnapshotId);
            try {
                return Files.newInputStream(csv, StandardOpenOption.READ, StandardOpenOption.DELETE_ON_CLOSE);
            } catch (IOException e) {
                Files.deleteIfExists(csv);
                throw e;
            }
        }

        String period = periodResolver.normalizeForRead(relUnitGid, periodKey);
        Map<String, Object> tmplDef = templates.getVersionDefinition(ctx.tmplVersionGid()).toLegacyMap();
        Map<String, Map<String, Object>> blockByKey = templateBlocksByKey(tmplDef);
        Map<String, Object> block = requireFillBlock(blockByKey, blockKey);

        List<String> targetComps = (compIds == null || compIds.isEmpty())
                ? List.of(ctx.sourceCompId())
                : compIds.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
        if (targetComps.isEmpty()) {
            targetComps = List.of(ctx.sourceCompId());
        }

        // 校验管辖权限（所有路径、包括 CURRENT_PAGE 均重新复核授权）
        CurrentUser curUser = UserContext.require();
        Map<String, String> allowedNames = new LinkedHashMap<>();
        for (OrgNode o : orgAdapter.listSelfAndDescendants(curUser.getCompId())) {
            allowedNames.put(o.getCompId(), o.getCompName());
        }
        for (String cid : targetComps) {
            if (!allowedNames.containsKey(cid)) {
                throw new BizException("FORBIDDEN", "无权导出非管辖单位数据: " + cid);
            }
        }

        if (targetComps.size() == 1 && !ctx.sourceCompId().equals(targetComps.get(0))) {
            throw new BizException("CONTEXT_MISMATCH", "单单位导出必须先切换至所选单位的资料实例");
        }

        if (BlockDisplayPolicy.isDimension(block)) {
            if (targetComps.size() > 1) {
                throw new BizException("VALIDATION_ERROR", "维度数据块强制单位单选，不支持多单位导出");
            }
            if (!"ALL".equals(normScope)) {
                throw new BizException("VALIDATION_ERROR", "维度数据块仅提供全量导出（ALL）");
            }
        } else if (targetComps.size() > 1 && !BlockDisplayPolicy.isMultiOrgAllowed(block)) {
            throw new BizException("VALIDATION_ERROR", "当前数据块未开启多单位查看，不支持多单位导出");
        }

        List<Map<String, Object>> rows;
        int rowNoStart = 1;
        if ("CURRENT_PAGE".equals(normScope)) {
            if (pageNum == null || pageSize == null || pageNum < 1 || pageSize < 1) {
                throw new BizException("VALIDATION_ERROR", "当前页导出须提供实际页码及每页条数");
            }
            var snap = pageSnapshotStore.requireValid(pageSnapshotId, curUser,
                    new PageContext(relUnitGid, ctx.tmplVersionGid(), blockKey, period, targetComps,
                            filters, "", pageNum, pageSize));
            if (targetComps.size() > 1) {
                for (String cid : snap.compIds()) requireSourceInstance(ctx, cid);
            }
            rows = snap.rows();
            rowNoStart = BlockDisplayPolicy.computeRowNoStart(snap.pageNum(), snap.pageSize());
        } else {
            Map<String, Object> effectiveFilters = "ALL".equals(normScope)
                    ? Map.of() : (filters == null ? Map.of() : filters);
            if (targetComps.size() > 1) {
                rows = loadMultiOrgFilteredRowsVerified(ctx, block, period, targetComps, effectiveFilters, allowedNames);
            } else {
                rows = loadSingleOrgFilteredRowsVerified(ctx, block, period, effectiveFilters);
            }
        }

        String materialName = projection.materialName(ctx);
        String title = materialName != null && !materialName.isBlank()
                ? materialName : String.valueOf(tmplDef.getOrDefault("tmplName", block.getOrDefault("blockName", "数据导出")));
        var input = new BlockNormalExporter.NormalExportInput(
                title, block, rows, targetComps.size(), rowNoStart, loadEnumLabelLookup());
        return new ByteArrayInputStream("EXCEL".equals(normFormat)
                ? blockNormalExporter.exportExcel(input)
                : blockNormalExporter.exportCsv(input));
    }

    public byte[] exportOriginalLayout(Long relUnitGid, String periodKey) {
        return exportMaterial(relUnitGid, periodKey, "STANDARD");
    }

    public byte[] exportPresentationLayout(Long relUnitGid, String periodKey) {
        return exportMaterial(relUnitGid, periodKey, "PRESENTATION");
    }

    public byte[] exportMaterial(Long relUnitGid, String periodKey, String exportMode) {
        return exportMaterial(relUnitGid, periodKey, exportMode, null, List.of(), Map.of());
    }

    // @feature excel-io @rule AT69
    public byte[] exportMaterial(Long relUnitGid, String periodKey, String exportMode, String blockKey,
                                 List<String> compIds, Map<String, Object> filters) {
        return exportMaterial(relUnitGid, periodKey, exportMode, blockKey, compIds, filters, false);
    }

    // @feature excel-io @rule AT71
    public byte[] exportMaterial(Long relUnitGid, String periodKey, String exportMode, String blockKey,
                                 List<String> compIds, Map<String, Object> filters, boolean singleBlock) {
        return exportMaterial(relUnitGid, periodKey, exportMode, blockKey, compIds, filters, singleBlock, false);
    }

    // @feature excel-io @rule AT72 @rule AT96 @rule AT107
    public byte[] exportMaterial(Long relUnitGid, String periodKey, String exportMode, String blockKey,
                                 List<String> compIds, Map<String, Object> filters, boolean singleBlock, boolean blankTemplate) {
        WritePolicy.requireNormalWorkspace();
        boolean requestedMultiOrg = compIds != null && compIds.size() > 1;
        boolean presentation = "PRESENTATION".equals(exportMode);
        if (!presentation && !"STANDARD".equals(exportMode)) {
            throw new BizException("VALIDATION_ERROR", "不支持的导出模式：" + exportMode);
        }
        InstanceSnapshot ctx = writeGuard.requireWorkspaceReadable(relUnitGid);
        if (singleBlock && (presentation || blockKey == null || blockKey.isBlank())) {
            throw new BizException("VALIDATION_ERROR", "单块导出需要选择数据块并使用标准 Excel 模式");
        }
        if (blankTemplate && (!singleBlock || requestedMultiOrg || presentation)) {
            throw new BizException("VALIDATION_ERROR", "空白导入模板仅支持单单位单块标准 Excel 导出");
        }
        if (ctx.queryOnly()) {
            if (requestedMultiOrg) throw new BizException("VALIDATION_ERROR", "填报页合并导出仅支持填报类资料");
            if (presentation) throw new BizException("VALIDATION_ERROR", "正式展示版导出仅支持填报类资料");
            if (blockKey != null) throw new BizException("VALIDATION_ERROR", "查询块不支持单块标准 Excel");
            return exportQueryReport(relUnitGid, null, compIds, Map.of(), "ALL", 1, 500, null);
        }
        String period = periodResolver.normalizeForRead(relUnitGid, periodKey);
        Map<String, Object> tmplDef = templates.getVersionDefinition(ctx.tmplVersionGid()).toLegacyMap();
        Map<String, Map<String, Object>> blockByKey = templateBlocksByKey(tmplDef);
        Map<String, Object> targetBlock = singleBlock ? requireFillBlock(blockByKey, blockKey) : null;
        if (blankTemplate) {
            if (targetBlock == null || !"DETAIL".equals(targetBlock.get("tableType"))
                    || !"FULL".equals(resolveExcelImportPolicy(targetBlock))) {
                throw new BizException("VALIDATION_ERROR", "仅允许完整导入的明细块支持下载空白导入模板");
            }
        }

        // 若显式传入 compIds，先做管辖范围鉴权（防止越权单位请求绕过 403）
        if (compIds != null && !compIds.isEmpty()) {
            CurrentUser curUser = UserContext.require();
            Set<String> allowedIds = new HashSet<>();
            for (OrgNode o : orgAdapter.listSelfAndDescendants(curUser.getCompId())) {
                allowedIds.add(o.getCompId());
            }
            for (String cid : compIds) {
                if (cid != null && !cid.isBlank() && !allowedIds.contains(cid.trim())) {
                    throw new BizException("FORBIDDEN", "无权导出非管辖单位数据: " + cid);
                }
            }
        }

        // CR-026 AT107：整表导出（singleBlock=false）始终按主单位、当前期间与模板全表 exportable 字段导出，
        // 不叠加块选多单位与临时筛选，且全部标记 reimportable=false；
        // 仅单块标准回导文件（singleBlock=true）支持多单位明细按已生效条件导出。
        if (singleBlock && compIds != null && compIds.size() == 1 && !ctx.sourceCompId().equals(compIds.get(0))) {
            throw new BizException("CONTEXT_MISMATCH", "标准回导文件必须从对应单位的资料实例下载");
        }
        boolean multiOrg = singleBlock && requestedMultiOrg;
        if (multiOrg) {
            if (BlockDisplayPolicy.isDimension(targetBlock)) {
                throw new BizException("VALIDATION_ERROR", "维度数据块强制单位单选，不支持多单位合并导出");
            }
            if (!BlockDisplayPolicy.isMultiOrgAllowed(targetBlock)) {
                throw new BizException("VALIDATION_ERROR", "当前数据块未开启多单位查看，不支持多单位标准文件导出");
            }
        }

        Collection<Map<String, Object>> exportBlocks = singleBlock ? List.of(targetBlock) : blockByKey.values();
        Map<String, List<Map<String, Object>>> mergedRows = new HashMap<>();
        if (multiOrg) {
            CurrentUser curUser = UserContext.require();
            Map<String, String> allowedNames = new LinkedHashMap<>();
            for (OrgNode o : orgAdapter.listSelfAndDescendants(curUser.getCompId())) {
                allowedNames.put(o.getCompId(), o.getCompName());
            }
            List<String> distinctComps = compIds.stream().distinct().toList();
            mergedRows.put(blockKey, loadMultiOrgFilteredRowsVerified(ctx, targetBlock, period, distinctComps, filters, allowedNames));
        }

        boolean multiOrgUpdateOnlyReimportable = multiOrg && singleBlock && !presentation && !blankTemplate
                && targetBlock != null && "DETAIL".equals(targetBlock.get("tableType"))
                && !"DISABLED".equals(resolveExcelImportPolicy(targetBlock));
        var sheet = prepare(ctx, String.valueOf(tmplDef.get("tmplName")), tmplDef, exportBlocks, period, mergedRows, blankTemplate);
        byte[] bytes = presentation ? display.export(List.of(sheet), false, false, period)
                : standard.export(sheet, period, singleBlock ? blockKey : null, multiOrg, singleBlock, blankTemplate, multiOrgUpdateOnlyReimportable);
        verifyExportRevision(ctx);
        return bytes;
    }

    // @feature excel-io @rule AT19 @rule AT107
    public byte[] exportMergedPresentation(List<Long> relUnitGids, String periodKey) {
        WritePolicy.requireNormalWorkspace();
        if (relUnitGids == null || relUnitGids.isEmpty() || relUnitGids.stream().anyMatch(Objects::isNull)) {
            throw new BizException("VALIDATION_ERROR", "请选择有效的填报资料进行合并导出");
        }
        Set<Long> uniqueIds = new LinkedHashSet<>(relUnitGids);
        if (uniqueIds.size() > MAX_MERGED_SHEETS) {
            throw new BizException("LIMIT_EXCEEDED", "单次合并导出最多支持 " + MAX_MERGED_SHEETS + " 张资料表");
        }
        List<InstanceSnapshot> contexts = new ArrayList<>();
        for (Long id : uniqueIds) {
            InstanceSnapshot ctx = writeGuard.requireWorkspaceReadable(id);
            if (ctx.queryOnly()) {
                throw new BizException("VALIDATION_ERROR", "合并导出仅支持填报类资料，不支持混选只读查询表");
            }
            contexts.add(ctx);
        }
        String period = periodResolver.normalizeForRead(contexts.get(0).relUnitGid(), periodKey);
        List<ExportSheet> sheets = new ArrayList<>();
        for (var ctx : contexts) {
            var template = templates.getVersionDefinition(ctx.tmplVersionGid()).toLegacyMap();
            sheets.add(prepare(ctx, projection.materialName(ctx), template, templateBlocksByKey(template).values(),
                    period, new HashMap<>(), false));
        }
        byte[] bytes = display.export(sheets, true, false, period);
        contexts.forEach(this::verifyExportRevision);
        return bytes;
    }

    // 常规请求逐块读取；不允许静默截断（总行数超限时明确报错）
    @SuppressWarnings("unchecked")
    private ExportSheet prepare(InstanceSnapshot ctx, String name, Map<String, Object> template,
                                Collection<Map<String, Object>> blocks, String period,
                                Map<String, List<Map<String, Object>>> rows, boolean blank) {
        var sheet = new ExportSheet(ctx, name, template, blocks, block -> {
            if (blank) return List.of();
            var merged = rows.get(String.valueOf(block.get("blockKey")));
            if (merged != null) return merged;
            return loadAllBlockRowsWithoutSilentTruncation(ctx.relUnitGid(), block, period);
        });
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            for (var block : blocks) rows.put(String.valueOf(block.get("blockKey")), sheet.rows().apply(block));
        }
        return sheet;
    }

    private List<Map<String, Object>> loadAllBlockRowsWithoutSilentTruncation(Long relUnitGid, Map<String, Object> block, String period) {
        return loadMatchingRows(relUnitGid, block, period, Map.of(), maxExportRows);
    }

    // @feature excel-io @rule AT103
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadMatchingRows(Long rel, Map<String, Object> block, String period,
                                                       Map<String, Object> filters, int remaining) {
        var fields = (List<Map<String, Object>>) block.getOrDefault("fields", List.of());
        boolean filtered = filters != null && !filters.isEmpty();
        List<Map<String, Object>> result = new ArrayList<>();
        int total = -1;
        int scanned = 0;
        for (int page = 1; ; page++) {
            var batch = fillService.loadBlockRows(rel, block, period, page, BATCH_LOAD_SIZE);
            int count = ((Number) batch.get("total")).intValue();
            if (page == 1) total = count;
            if (total != count) throw new BizException("REV_CONFLICT", "导出期间总条数发生变化，请重新导出", null, true);
            var rows = (List<Map<String, Object>>) batch.getOrDefault("rows", List.of());
            if (count < 0 || rows.size() != Math.min(BATCH_LOAD_SIZE, total - scanned)) {
                throw new BizException("EXPORT_FAILED", "导出分页进度异常，已中止交付残件");
            }
            for (var row : rows) {
                if (filtered && !matchesFilters((Map<?, ?>) row.get("values"), fields, filters)) continue;
                if (result.size() >= remaining) {
                    throw new BizException("LIMIT_EXCEEDED", "命中记录超过导出上限(" + maxExportRows + "行)，请缩小范围后重试");
                }
                result.add(row);
            }
            scanned += rows.size();
            if (scanned == total) return result;
        }
    }

    private void verifyExportRevision(InstanceSnapshot start) {
        if (!Objects.equals(start.dataRev(), writeGuard.requireWorkspaceReadable(start.relUnitGid()).dataRev())) {
            throw new BizException("REV_CONFLICT", "导出期间业务数据发生变更，请重新导出以保证文件一致性", null, true);
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadSingleOrgFilteredRowsVerified(InstanceSnapshot ctx, Map<String, Object> block,
                                                                        String period, Map<String, Object> filters) {
        var result = loadMatchingRows(ctx.relUnitGid(), block, period, filters, maxExportRows);
        verifyExportRevision(ctx);
        return result;
    }

    // @feature excel-io @rule AT106
    private InstanceSnapshot requireSourceInstance(InstanceSnapshot ctx, String cid) {
        List<Long> rels = projection.unitIds(ctx, cid);
        if (rels.size() != 1) throw new BizException("CONTEXT_MISMATCH", "所选单位缺少唯一的资料实例");
        InstanceSnapshot source = writeGuard.requireWorkspaceReadable(rels.get(0));
        if (source.tmplVersionGid() != ctx.tmplVersionGid()) {
            throw new BizException("FORBIDDEN", "所选单位已不在该版本的有效填报范围内");
        }
        return source;
    }

    // @feature excel-io @rule AT69 @rule AT103
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadMultiOrgFilteredRowsVerified(InstanceSnapshot ctx, Map<String, Object> block,
            String effPeriod, List<String> targetComps, Map<String, Object> filters, Map<String, String> allowedNames) {
        for (String c : targetComps) {
            if (!allowedNames.containsKey(c)) {
                throw new BizException("FORBIDDEN", "无权查看非管辖单位数据: " + c);
            }
        }
        Map<Long, InstanceSnapshot> unitSnapshots = new LinkedHashMap<>();
        List<Map<String, Object>> mergedRows = new ArrayList<>();
        for (String cid : targetComps) {
            var source = requireSourceInstance(ctx, cid);
            long targetRel = source.relUnitGid();
            unitSnapshots.put(targetRel, source);
            List<Map<String, Object>> rows = loadMatchingRows(targetRel, block, effPeriod, filters, maxExportRows - mergedRows.size());
            for (Map<String, Object> r : rows) {
                Map<String, Object> copy = new LinkedHashMap<>(r);
                copy.put("sourceCompId", cid);
                copy.put("sourceCompName", allowedNames.get(cid));
                copy.put("relUnitGid", targetRel);
                mergedRows.add(copy);
            }
        }
        for (InstanceSnapshot snap : unitSnapshots.values()) {
            verifyExportRevision(snap);
        }
        return mergedRows;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Map<String, String>> loadEnumLabelLookup() {
        Map<String, Map<String, String>> lookup = new LinkedHashMap<>();
        for (Map<String, Object> dict : templates.listEnabledEnumDicts()) {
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
}
