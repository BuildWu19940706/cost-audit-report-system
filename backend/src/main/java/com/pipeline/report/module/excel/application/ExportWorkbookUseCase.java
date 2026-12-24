package com.pipeline.report.module.excel.application;
import com.pipeline.report.adapter.port.OrgNode;

import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.module.excel.infra.*;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.query.facade.QueryFacade;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.value.DecimalUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.*;

import static com.pipeline.report.module.excel.domain.ExcelBlockRules.*;

@Service
@RequiredArgsConstructor
public class ExportWorkbookUseCase {
    private final WriteGuardService writeGuard;
    private final TemplateFacade templates;
    private final FillDataFacade fillService;
    private final ExcelReadProjection projection;
    private static final int MAX_MERGED_SHEETS = 50;
    private final OrgPort orgAdapter;
    private final PeriodResolver periodResolver;
    private final QueryFacade queryReportService;
    private final StandardExcelExporter standard;
    private final PresentationExcelExporter display;

    /**
     * 导出查询报表原版式 Excel（含多级合并表头、千分位/百分比数值格式；支持多单位首列补编报单位及 exportAll 全量/当前页策略）。
     */
    public byte[] exportQueryReport(Long relUnitGid, String blockKey, List<String> compIds,
                                    Map<String, Object> filters, int pageNo, int pageSize) {
        Map<String, Object> qr = queryReportService.executeMaterialQuery(relUnitGid, blockKey, compIds, filters, pageNo, pageSize, true);
        return display.exportQuery(qr);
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

    // @feature excel-io @rule AT72
    public byte[] exportMaterial(Long relUnitGid, String periodKey, String exportMode, String blockKey,
                                 List<String> compIds, Map<String, Object> filters, boolean singleBlock, boolean blankTemplate) {
        boolean multiOrg = compIds != null && compIds.size() > 1;
        boolean presentation = "PRESENTATION".equals(exportMode);
        if (!presentation && !"STANDARD".equals(exportMode)) {
            throw new BizException("VALIDATION_ERROR", "不支持的导出模式：" + exportMode);
        }
        InstanceSnapshot ctx = writeGuard.requireReadable(relUnitGid);
        if (singleBlock && (presentation || blockKey == null || blockKey.isBlank())) {
            throw new BizException("VALIDATION_ERROR", "单块导出需要选择数据块并使用标准 Excel 模式");
        }
        if (blankTemplate && (!singleBlock || multiOrg || presentation)) {
            throw new BizException("VALIDATION_ERROR", "空白导入模板仅支持单单位单块标准 Excel 导出");
        }
        if (ctx.queryOnly()) {
            if (multiOrg) throw new BizException("VALIDATION_ERROR", "填报页合并导出仅支持填报类资料");
            if (presentation) throw new BizException("VALIDATION_ERROR", "正式展示版导出仅支持填报类资料");
            if (blockKey != null) throw new BizException("VALIDATION_ERROR", "查询块不支持单块标准 Excel");
            return exportQueryReport(relUnitGid, null, null, Map.of(), 1, 500);
        }
        String period = periodResolver.normalizeForRead(relUnitGid, periodKey);
        Map<String, Object> tmplDef = templates.getVersionDefinition(ctx.tmplVersionGid()).toLegacyMap();
        Map<String, Map<String, Object>> blockByKey = templateBlocksByKey(tmplDef);
        Map<String, Object> targetBlock = !presentation && blockKey != null ? requireFillBlock(blockByKey, blockKey) : null;
        if (blankTemplate) {
            if (targetBlock == null || !"DETAIL".equals(targetBlock.get("tableType"))
                    || !"FULL".equals(resolveExcelImportPolicy(targetBlock))) {
                throw new BizException("VALIDATION_ERROR", "仅允许完整导入的明细块支持下载空白导入模板");
            }
        }
        Collection<Map<String, Object>> exportBlocks = singleBlock ? List.of(targetBlock) : blockByKey.values();
        Map<String, List<Map<String, Object>>> mergedRows = new HashMap<>();
        if (multiOrg) {
            for (var block : exportBlocks) {
                String key = String.valueOf(block.get("blockKey"));
                if (blockKey != null && !key.equals(blockKey)) continue;
                if (block.get("queryConfig") instanceof Map<?, ?> config && Boolean.TRUE.equals(config.get("allowMultiOrgSelect"))) {
                    mergedRows.put(key, loadMultiOrgFilteredRows(ctx, block, period, compIds.stream().distinct().toList(), filters));
                }
            }
            if (mergedRows.isEmpty()) throw new BizException("VALIDATION_ERROR", "未找到允许多单位合并导出的目标数据块");
        }
        boolean multiOrgUpdateOnlyReimportable = multiOrg && singleBlock && !presentation && !blankTemplate
                && targetBlock != null && "DETAIL".equals(targetBlock.get("tableType"))
                && !"DISABLED".equals(resolveExcelImportPolicy(targetBlock));
        var sheet = prepare(ctx, String.valueOf(tmplDef.get("tmplName")), tmplDef, exportBlocks, period, mergedRows, blankTemplate);
        byte[] bytes = presentation ? display.export(List.of(sheet), false, multiOrg, period)
                : standard.export(sheet, period, blockKey, multiOrg, singleBlock, blankTemplate, multiOrgUpdateOnlyReimportable);
        verifyExportRevision(ctx);
        return bytes;
    }

    // @feature excel-io @rule AT19
    public byte[] exportMergedPresentation(List<Long> relUnitGids, String periodKey) {
        if (relUnitGids == null || relUnitGids.isEmpty() || relUnitGids.stream().anyMatch(Objects::isNull)) {
            throw new BizException("VALIDATION_ERROR", "请选择有效的填报资料进行合并导出");
        }
        Set<Long> uniqueIds = new LinkedHashSet<>(relUnitGids);
        if (uniqueIds.size() > MAX_MERGED_SHEETS) {
            throw new BizException("LIMIT_EXCEEDED", "单次合并导出最多支持 " + MAX_MERGED_SHEETS + " 张资料表");
        }
        List<InstanceSnapshot> contexts = new ArrayList<>();
        for (Long id : uniqueIds) {
            InstanceSnapshot ctx = writeGuard.requireReadable(id);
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

    // 常规请求逐块读取。调用方已有未提交数据时先取快照，渲染阶段挂起其事务。
    @SuppressWarnings("unchecked")
    private ExportSheet prepare(InstanceSnapshot ctx, String name, Map<String, Object> template,
                                Collection<Map<String, Object>> blocks, String period,
                                Map<String, List<Map<String, Object>>> rows, boolean blank) {
        var sheet = new ExportSheet(ctx, name, template, blocks, block -> {
            if (blank) return List.of();
            var merged = rows.get(String.valueOf(block.get("blockKey")));
            if (merged != null) return merged;
            return (List<Map<String, Object>>) fillService.loadBlockRows(ctx.relUnitGid(), block, period, 1, 100000).get("rows");
        });
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            for (var block : blocks) rows.put(String.valueOf(block.get("blockKey")), sheet.rows().apply(block));
        }
        return sheet;
    }

    private void verifyExportRevision(InstanceSnapshot start) {
        if (!Objects.equals(start.dataRev(), writeGuard.loadFreshSnapshot(start.relUnitGid()).dataRev())) {
            throw new BizException("REV_CONFLICT", "导出期间业务数据发生变更，请重新导出以保证文件一致性", null, true);
        }
    }

    // @feature excel-io @rule AT69
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadMultiOrgFilteredRows(InstanceSnapshot ctx, Map<String, Object> block,
            String effPeriod, List<String> targetComps, Map<String, Object> filters) {
        CurrentUser curUser = UserContext.require();
        Map<String, String> allowedNames = new LinkedHashMap<>();
        for (OrgNode o : orgAdapter.listSelfAndDescendants(curUser.getCompId())) {
            allowedNames.put(o.getCompId(), o.getCompName());
        }
        for (String c : targetComps) {
            if (!allowedNames.containsKey(c)) {
                throw new BizException("FORBIDDEN", "无权查看非管辖单位数据: " + c);
            }
        }
        List<Map<String, Object>> mergedRows = new ArrayList<>();
        var fields = (List<Map<String, Object>>) block.getOrDefault("fields", List.of());
        for (String cid : targetComps) {
            List<Long> rels = projection.unitIds(ctx, cid);
            if (rels.isEmpty()) continue;
            Map<String, Object> loaded = fillService.loadBlockRows(rels.get(0), block, effPeriod, 1, Integer.MAX_VALUE);
            List<Map<String, Object>> rows = (List<Map<String, Object>>) loaded.getOrDefault("rows", List.of());
            for (Map<String, Object> r : rows) {
                if (filters != null && !filters.isEmpty() && !matchesFilters((Map<?, ?>) r.get("values"), fields, filters)) continue;
                Map<String, Object> copy = new LinkedHashMap<>(r);
                copy.put("sourceCompId", cid);
                copy.put("sourceCompName", allowedNames.get(cid));
                copy.put("relUnitGid", rels.get(0));
                mergedRows.add(copy);
            }
        }
        return mergedRows;
    }

    private boolean matchesFilters(Map<?, ?> values, List<Map<String, Object>> fields, Map<String, Object> filters) {
        for (var field : fields) {
            String code = String.valueOf(field.get("fieldCode"));
            Object value = values.get(code);
            if ("RANGE".equals(field.get("queryMode"))) {
                String min = Objects.toString(filters.get(code + "_min"), "").trim();
                String max = Objects.toString(filters.get(code + "_max"), "").trim();
                if (min.isEmpty() && max.isEmpty()) continue;
                try {
                    BigDecimal number = DecimalUtils.parse(value);
                    if (number == null) return false;
                    if (!min.isEmpty() && number.compareTo(new BigDecimal(min)) < 0) return false;
                    if (!max.isEmpty() && number.compareTo(new BigDecimal(max)) > 0) return false;
                } catch (NumberFormatException invalidNumber) {
                    return false;
                }
            } else {
                String filter = Objects.toString(filters.get(code), "");
                if (filter.isEmpty()) continue;
                String actual = Objects.toString(value, "");
                if ("LIKE".equals(field.get("queryMode"))) {
                    if (!actual.toLowerCase(Locale.ROOT).contains(filter.toLowerCase(Locale.ROOT))) return false;
                } else if (!actual.equals(filter)) {
                    return false;
                }
            }
        }
        return true;
    }
}
