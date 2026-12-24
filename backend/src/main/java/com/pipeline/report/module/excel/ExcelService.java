package com.pipeline.report.module.excel;

import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.common.*;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.InstanceLockPort;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.job.AuditLogService;
import com.pipeline.report.module.query.QueryReportService;
import com.pipeline.report.module.task.PeriodResolver;
import com.pipeline.report.module.template.HeaderAssembler;
import com.pipeline.report.module.template.TemplateService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/**
 * 原版式 Excel 导出与标准回导服务（E01～E07 / F07 / AT19 / AT20 / AT27 / AT33 / AT44 / Q08）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExcelService {

    private static final String META_SHEET = "__RPT_META__";
    private static final String MULTI_ORG_META_SHEET = "__META__";
    private static final int MAX_MERGED_SHEETS = 50;
    private static final int MAX_IMPORT_BYTES = 20 * 1024 * 1024;
    private static final String SINGLE_BLOCK_IMPORT_MESSAGE =
            "当前数据块仅支持回导由本块导出的单块标准 Excel，请先在本块导出标准 Excel 后再回导";
    /** CR-012：导出序号列的合成字段标识（不入模板字段、不影响标准回导列索引）。 */
    private static final String ROW_NO_FIELD_KEY = "__ROW_NO__";
    private static final String ROW_NO_FIELD_NAME = "序号";

    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final WriteGuardService writeGuard;
    @Autowired private InstanceLockPort instances;
    private final TemplateService templateService;
    private final MaterialFillService fillService;
    private final AuditLogService auditLogService;
    private final QueryReportService queryReportService;
    private final OrgAdapter orgAdapter;
    private final PeriodResolver periodResolver;

    /**
     * 导出查询报表原版式 Excel（含多级合并表头、千分位/百分比数值格式；支持多单位首列补编报单位及 exportAll 全量/当前页策略）。
     */
    @SuppressWarnings("unchecked")
    public byte[] exportQueryReport(Long relUnitGid, String blockKey, List<String> compIds,
                                    Map<String, Object> filters, int pageNo, int pageSize) {
        Map<String, Object> qr = queryReportService.executeMaterialQuery(relUnitGid, blockKey, compIds, filters, pageNo, pageSize, true);
        Map<String, Object> queryConfig = (Map<String, Object>) qr.getOrDefault("queryConfig", Map.of());
        Map<String, Object> reportInfo = (Map<String, Object>) qr.getOrDefault("reportInfo", Map.of());
        List<Map<String, Object>> allFields = (List<Map<String, Object>>) qr.getOrDefault("fields", List.of());
        List<Map<String, Object>> exportFields = allFields.stream()
                .filter(f -> f.get("exportable") == null || Boolean.TRUE.equals(f.get("exportable")))
                .toList();
        boolean multiOrgMode = Boolean.TRUE.equals(qr.get("multiOrgMode"));
        boolean exportAll = !Boolean.FALSE.equals(queryConfig.get("exportAll"));
        List<Map<String, Object>> rows = (List<Map<String, Object>>) (exportAll
                ? qr.getOrDefault("allMatchedRows", qr.getOrDefault("rows", List.of()))
                : qr.getOrDefault("rows", List.of()));

        int colOffset = multiOrgMode ? 1 : 0;
        int colCount = Math.max(exportFields.size() + colOffset, 1);

        return writeExport("生成查询报表 Excel 失败", wb -> {
            String title = String.valueOf(qr.getOrDefault("materialName", qr.getOrDefault("tmplName", "查询报表导出")));
            Sheet sheet = wb.createSheet(sanitizeSheetName(title));

            CellStyle titleStyle = createTitleStyle(wb);
            CellStyle headerStyle = createHeaderStyle(wb);
            CellStyle textStyle = createDataStyle(wb, null);
            CellStyle rawNumStyle = createDataStyle(wb, "General");
            Map<String, CellStyle> styleCache = new HashMap<>();

            int rowCursor = 0;

            // 总标题
            Row topTitleRow = sheet.createRow(rowCursor++);
            Cell topCell = topTitleRow.createCell(0);
            topCell.setCellValue(title);
            topCell.setCellStyle(titleStyle);

            // 子标题与计量单位
            Row subRow = sheet.createRow(rowCursor++);
            subRow.createCell(0).setCellValue(String.valueOf(reportInfo.getOrDefault("title", qr.getOrDefault("blockName", title))));
            if (colCount > 1) {
                subRow.createCell(colCount - 1).setCellValue(String.valueOf(reportInfo.getOrDefault("unitInfo", "")));
            }

            // 多级表头组装
            HeaderAssembler.AssembledHeader header = HeaderAssembler.assemble(allFields, true);
            int headerStartRow = rowCursor;
            for (List<HeaderAssembler.HeaderGroup> level : header.getGroupLevels()) {
                Row hRow = sheet.createRow(rowCursor++);
                for (int c = 0; c < colCount; c++) {
                    hRow.createCell(c).setCellStyle(headerStyle);
                }
                if (multiOrgMode) {
                    hRow.getCell(0).setCellValue("编报单位");
                }
                for (HeaderAssembler.HeaderGroup grp : level) {
                    int startCol = grp.getStartIndex() + colOffset;
                    Cell cell = hRow.getCell(startCol);
                    cell.setCellValue(grp.getCaption());
                    if (grp.getColSpan() > 1) {
                        sheet.addMergedRegion(new CellRangeAddress(
                                hRow.getRowNum(), hRow.getRowNum(),
                                startCol, startCol + grp.getColSpan() - 1));
                    }
                }
            }
            Row leafRow = sheet.createRow(rowCursor++);
            if (multiOrgMode) {
                Cell orgCell = leafRow.createCell(0);
                orgCell.setCellValue("编报单位");
                orgCell.setCellStyle(headerStyle);
                if (leafRow.getRowNum() > headerStartRow) {
                    sheet.addMergedRegion(new CellRangeAddress(headerStartRow, leafRow.getRowNum(), 0, 0));
                }
            }
            for (int c = 0; c < exportFields.size(); c++) {
                Cell cell = leafRow.createCell(c + colOffset);
                cell.setCellValue(String.valueOf(exportFields.get(c).get("fieldName")));
                cell.setCellStyle(headerStyle);
            }

            // 渲染查询结果行
            for (Map<String, Object> dr : rows) {
                Row xRow = sheet.createRow(rowCursor++);
                if (multiOrgMode) {
                    Cell oc = xRow.createCell(0);
                    oc.setCellValue(String.valueOf(dr.getOrDefault("sourceCompName", dr.getOrDefault("sourceCompId", ""))));
                    oc.setCellStyle(textStyle);
                }
                Map<String, Object> vals = (Map<String, Object>) dr.getOrDefault("values", Map.of());
                for (int c = 0; c < exportFields.size(); c++) {
                    Map<String, Object> f = exportFields.get(c);
                    String fc = String.valueOf(f.get("fieldCode"));
                    writeTypedCell(wb, xRow.createCell(c + colOffset), f, null, vals.get(fc), true, textStyle, rawNumStyle, styleCache);
                }
            }

            String instr = String.valueOf(reportInfo.getOrDefault("instructions", ""));
            if (!instr.isBlank()) {
                Row instrRow = sheet.createRow(rowCursor++);
                instrRow.createCell(0).setCellValue("说明：" + instr);
            }

            for (int c = 0; c < colCount; c++) {
                sheet.setColumnWidth(c, 18 * 256);
            }

        });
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
        WriteGuardService.InstanceContext ctx = writeGuard.requireReadable(relUnitGid);
        if (singleBlock && (presentation || blockKey == null || blockKey.isBlank())) {
            throw new BizException("VALIDATION_ERROR", "单块导出需要选择数据块并使用标准 Excel 模式");
        }
        if (blankTemplate && (!singleBlock || multiOrg || presentation)) {
            throw new BizException("VALIDATION_ERROR", "空白导入模板仅支持单单位单块标准 Excel 导出");
        }
        if (ctx.isQueryOnly()) {
            if (multiOrg) throw new BizException("VALIDATION_ERROR", "填报页合并导出仅支持填报类资料");
            if (presentation) throw new BizException("VALIDATION_ERROR", "正式展示版导出仅支持填报类资料");
            if (blockKey != null) throw new BizException("VALIDATION_ERROR", "查询块不支持单块标准 Excel");
            return exportQueryReport(relUnitGid, null, null, Map.of(), 1, 500);
        }
        String period = periodResolver.normalizeForRead(relUnitGid, periodKey);
        Map<String, Object> tmplDef = templateService.getVersionDetail(ctx.getTmplVersionGid());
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
                    mergedRows.put(key, fillService.loadMultiOrgFilteredRows(relUnitGid, key, period, compIds, filters));
                }
            }
            if (mergedRows.isEmpty()) throw new BizException("VALIDATION_ERROR", "未找到允许多单位合并导出的目标数据块");
        }
        boolean multiOrgUpdateOnlyReimportable = multiOrg && singleBlock && !presentation && !blankTemplate
                && targetBlock != null && "DETAIL".equals(targetBlock.get("tableType"))
                && !"DISABLED".equals(resolveExcelImportPolicy(targetBlock));
        return writeExport("生成报表 Excel 失败", wb -> {
            String title = sanitizeSheetName(String.valueOf(tmplDef.getOrDefault("tmplName", "报表导出")));
            if (multiOrg && !multiOrgUpdateOnlyReimportable && MULTI_ORG_META_SHEET.equalsIgnoreCase(title)) title += "_2";
            Sheet sheet = wb.createSheet(uniqueSheetName(wb, title));
            // CR-012：正式展示版序号列编号在同一工作簿内跨块连续
            int[] seqNo = {0};
            List<Map<String, Object>> blocks = renderMaterialSheet(sheet, ctx, tmplDef, exportBlocks, period,
                    presentation, mergedRows, multiOrg, singleBlock, blankTemplate, multiOrgUpdateOnlyReimportable, seqNo);
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("format", presentation ? "PIPELINE_PRESENTATION_EXCEL_V1" : "PIPELINE_STANDARD_EXCEL_V1");
            meta.put("exportMode", exportMode);
            meta.put("reimportable", !presentation && (!multiOrg || multiOrgUpdateOnlyReimportable));
            if (singleBlock) {
                meta.put("singleBlockExport", true);
                meta.put("targetBlockKey", blockKey);
            }
            if (blankTemplate) {
                meta.put("blankTemplate", true);
            }
            if (multiOrgUpdateOnlyReimportable) {
                meta.put("multiOrgUpdateOnly", true);
            } else if (multiOrg) {
                meta.put("multiOrgExport", true);
            }
            meta.put("taskGid", String.valueOf(ctx.getTaskGid()));
            meta.put("relUnitGid", String.valueOf(ctx.getRelUnitGid()));
            meta.put("sourceCompId", ctx.getSourceCompId());
            meta.put("tmplVersionGid", String.valueOf(ctx.getTmplVersionGid()));
            meta.put("periodKey", period);
            if (!presentation) {
                meta.put("dataRev", ctx.getDataRev());
                meta.put("blocks", blocks);
            }
            writeMetadata(wb, meta);
            verifyExportRevision(ctx);
        });
    }

    public byte[] exportMergedPresentation(List<Long> relUnitGids, String periodKey) {
        if (relUnitGids == null || relUnitGids.isEmpty() || relUnitGids.stream().anyMatch(Objects::isNull)) {
            throw new BizException("VALIDATION_ERROR", "请选择有效的填报资料进行合并导出");
        }
        Set<Long> uniqueIds = new LinkedHashSet<>(relUnitGids);
        if (uniqueIds.size() > MAX_MERGED_SHEETS) {
            throw new BizException("LIMIT_EXCEEDED", "单次合并导出最多支持 " + MAX_MERGED_SHEETS + " 张资料表");
        }
        List<WriteGuardService.InstanceContext> contexts = new ArrayList<>();
        for (Long id : uniqueIds) {
            WriteGuardService.InstanceContext ctx = writeGuard.requireReadable(id);
            if (ctx.isQueryOnly()) {
                throw new BizException("VALIDATION_ERROR", "合并导出仅支持填报类资料，不支持混选只读查询表");
            }
            contexts.add(ctx);
        }
        String period = periodResolver.normalizeForRead(contexts.get(0).getRelUnitGid(), periodKey);
        return writeExport("生成合并报表 Excel 失败", wb -> {
            // CR-012：合并导出序号在同一工作簿内跨多资料、多 sheet 连续
            int[] seqNo = {0};
            for (WriteGuardService.InstanceContext ctx : contexts) {
                String materialName = jdbcTemplate.queryForObject(
                        "SELECT PRJ_NAME FROM OOS_PC_SOURCE_INDEX WHERE SOURCE_INDEX_GID = ?",
                        String.class, ctx.getSourceIndexGid());
                Sheet sheet = wb.createSheet(uniqueSheetName(wb, materialName));
                Map<String, Object> tmplDef = templateService.getVersionDetail(ctx.getTmplVersionGid());
                renderMaterialSheet(sheet, ctx, tmplDef, templateBlocksByKey(tmplDef).values(), period, true, Map.of(),
                        false, false, false, false, seqNo);
            }
            writeMetadata(wb, Map.of("format", "PIPELINE_PRESENTATION_EXCEL_V1", "exportMode", "PRESENTATION",
                    "merged", true, "reimportable", false));
            contexts.forEach(this::verifyExportRevision);
        });
    }

    /** 顺序生成导出表格，每张表在内存中最多保留最近的 200 行。 */
    private static byte[] writeExport(String errorMessage, Consumer<Workbook> render) {
        try (SXSSFWorkbook sxssf = new SXSSFWorkbook(null, 200, false, true)) {
            try {
                render.accept(sxssf);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                sxssf.write(bytes);
                return bytes.toByteArray();
            } finally {
                sxssf.dispose();
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("Excel export failed: {}", errorMessage, e);
            throw new BizException("EXPORT_FAILED", errorMessage + "，请联系管理员查看服务端日志");
        }
    }

    private static String effectivePeriod(String periodKey) {
        return periodKey == null || periodKey.isBlank() ? "TASK_PERIOD" : periodKey;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> templateBlocksByKey(Map<String, Object> tmplDef) {
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (Map<String, Object> block : (List<Map<String, Object>>) tmplDef.get("blocks")) {
            byKey.put(String.valueOf(block.get("blockKey")), block);
        }
        return byKey;
    }

    // @feature excel-io @rule AT71
    private static Map<String, Object> requireFillBlock(Map<String, Map<String, Object>> blockByKey, String blockKey) {
        Map<String, Object> block = blockByKey.get(blockKey);
        if (block == null || "QUERY".equals(block.get("tableType"))) {
            throw new BizException("VALIDATION_ERROR", "请选择当前模板中的填报数据块：" + blockKey);
        }
        return block;
    }

    // @feature excel-io @rule AT72
    private static String resolveExcelImportPolicy(Map<String, Object> block) {
        if (!"DETAIL".equals(block.get("tableType"))) {
            return "FULL";
        }
        return TemplateService.resolveExcelImportPolicy(block.get("queryConfig") instanceof Map<?, ?> cfg ? cfg : null);
    }

    // @feature excel-io @rule AT71 @rule AT72
    private static void checkExcelImportAllowed(Map<String, Object> block, boolean targeted, String detailMode) {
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

    // @feature excel-io @rule AT71 @rule AT72
    private static Set<String> validateImportBlocks(Map<String, Map<String, Object>> blockByKey,
                                                     List<Map<String, Object>> blocks, String targetBlockKey, String detailMode) {
        if (targetBlockKey != null && (blocks == null || blocks.size() != 1
                || !targetBlockKey.equals(blocks.get(0).get("blockKey")))) {
            throw new BizException("VALIDATION_ERROR", SINGLE_BLOCK_IMPORT_MESSAGE);
        }
        if (blocks == null) throw new BizException("VALIDATION_ERROR", "标准 Excel 缺少数据块元数据");
        Set<String> keys = new LinkedHashSet<>();
        for (Map<String, Object> entry : blocks) {
            String key = String.valueOf(entry.get("blockKey"));
            Map<String, Object> block = blockByKey.get(key);
            if (block == null || !Objects.equals(block.get("tableType"), entry.get("tableType")) || !keys.add(key)) {
                throw new BizException("VALIDATION_ERROR", "Excel 数据块与当前模板不符：" + key);
            }
            checkExcelImportAllowed(block, targetBlockKey != null, detailMode);
        }
        return keys;
    }

    /**
     * 筛选数据块中允许人工编辑且非公式计算目标的字段编码集合（排除固定项目列、只读列及 CALC 规则目标列）。
     * 用于多单位合并导出/回导（UPDATE_ONLY）时的行级指纹计算范围限定。
     */
    @SuppressWarnings("unchecked")
    private static Set<String> editableFieldCodes(Map<String, Object> tmplBlock) {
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

    private void verifyExportRevision(WriteGuardService.InstanceContext start) {
        if (!Objects.equals(start.getDataRev(), writeGuard.loadContext(start.getRelUnitGid()).getDataRev())) {
            throw new BizException("REV_CONFLICT", "导出期间业务数据发生变更，请重新导出以保证文件一致性", null, true);
        }
    }

    private static String uniqueSheetName(Workbook wb, String materialName) {
        String base = WorkbookUtil.createSafeSheetName(materialName == null || materialName.isBlank() ? "报表" : materialName, '_');
        String name = base;
        for (int index = 2; META_SHEET.equalsIgnoreCase(name) || wb.getSheet(name) != null; index++) {
            String suffix = "_" + index;
            name = base.substring(0, Math.min(base.length(), 31 - suffix.length())) + suffix;
        }
        return name;
    }

    private static void writeMetadata(Workbook wb, Map<String, Object> metadata) {
        Sheet sheet = wb.createSheet(Boolean.TRUE.equals(metadata.get("multiOrgExport")) ? MULTI_ORG_META_SHEET : META_SHEET);
        wb.setSheetHidden(wb.getSheetIndex(sheet), true);
        String json = JsonUtils.toJson(metadata);
        // Excel 单元格限制为 32,767 个字符，标准回导元数据需分片。
        for (int pos = 0; pos < json.length(); pos += 30000) {
            sheet.createRow(pos / 30000).createCell(0).setCellValue(json.substring(pos, Math.min(pos + 30000, json.length())));
        }
    }

    /**
     * 计算单行可编辑非公式字段的内容指纹（前 32 位 SHA-256），供多单位合并标准 Excel 回导差量判定使用。
     * <p>
     * 采用 {@code fieldCode=length:normalizedValue;} 的长度前缀编码，防止不同字段内容拼接产生哈希碰撞；
     * 数值字段经 {@link #normalizeForHash} 转规范字符串，消除 {@code 100} 与 {@code 100.00} 的格式差异。
     */
    // @feature excel-io @rule AT72
    private static String editableRowHash(List<Map<String, Object>> exportFields, Set<String> editableCodes, Map<String, Object> values) {
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> f : exportFields) {
            String fc = String.valueOf(f.get("fieldCode"));
            if (!editableCodes.contains(fc)) continue;
            Object raw = values != null ? values.get(fc) : null;
            String dt = String.valueOf(f.getOrDefault("dataType", "TEXT"));
            String norm = normalizeForHash(raw, dt);
            sb.append(fc).append('=').append(norm.length()).append(':').append(norm).append(';');
        }
        return JsonUtils.sha256(sb.toString()).substring(0, 32);
    }

    private static String normalizeForHash(Object raw, String dataType) {
        if (raw == null) return "";
        if ("NUMBER".equals(dataType)) {
            try {
                BigDecimal bd = DecimalUtils.parse(raw);
                if (bd != null) return DecimalUtils.toCanonicalString(bd);
            } catch (NumberFormatException ignored) {
                // 非数值文本（如 FIXED_TEXT "—"）回退为去空白原文本
            }
        }
        return raw.toString().trim();
    }

    @SuppressWarnings("unchecked")
    // @feature excel-io @rule AT86
    /** CR-012：序号列仅由块配置 reportInfo.exportOptions.showRowNo 开启，默认关闭。 */
    private static boolean isRowNoEnabled(Map<String, Object> reportInfo) {
        if (reportInfo == null) return false;
        Object opts = reportInfo.get("exportOptions");
        if (!(opts instanceof Map<?, ?> optMap)) return false;
        return Boolean.TRUE.equals(optMap.get("showRowNo"));
    }

    // @feature excel-io @rule AT19
    /** 中文/全角按 2、其余按 1 计显示宽度，供列宽与说明行高估算共用。 */
    private static int textDisplayWidth(String text) {
        int units = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            units += (ch >= 0x2E80 || ch == '\t') ? 2 : 1;
        }
        return units;
    }

    // @feature excel-io @rule AT19
    /** 按显示宽度估计列宽，全角/中文按 2 计；同一物理列只保留有界最大内容宽度，不回读已刷出的行。 */
    private static void trackColumnWidth(Map<Integer, Integer> widths, int col, Object value) {
        if (value == null) return;
        widths.merge(col, textDisplayWidth(String.valueOf(value)), Math::max);
    }

    // @feature excel-io @rule AT19
    /** 合并组头按跨列数分摊显示宽度，避免把长标题全长压在首列（CR-023）。 */
    private static void trackGroupHeaderWidth(Map<Integer, Integer> widths, int startCol, int colSpan, Object value) {
        if (value == null || colSpan <= 0) return;
        int perCol = Math.max(1, (int) Math.ceil(textDisplayWidth(String.valueOf(value)) / (double) colSpan));
        for (int c = startCol; c < startCol + colSpan; c++) {
            widths.merge(c, perCol, Math::max);
        }
    }

    // @feature excel-io @rule AT19
    /** 有界列宽：未测宽保守取下限制 10（避免默认 10 再加 4 变 14），已测宽取 max+4 并限 10~60；纯序号列因此保留 10。 */
    private static int boundedColumnWidth(Map<Integer, Integer> widths, int col) {
        Integer measured = widths.get(col);
        if (measured == null) return 10;
        return Math.max(10, Math.min(60, measured + 4));
    }

    // @feature excel-io @rule AT19
    /** 合并区可用显示宽度：逐列累加有界列宽。 */
    private static int availableUnits(Map<Integer, Integer> widths, int fromCol, int toColExclusive) {
        int units = 0;
        for (int c = fromCol; c < toColExclusive; c++) {
            units += boundedColumnWidth(widths, c);
        }
        return units;
    }

    // @feature excel-io @rule AT19
    /** 合并文本按显式换行（含 CRLF/LF/CR）与空行拆段，各段按可用宽度估行后相加，至少 1 行。 */
    private static int estimateMergedLines(String text, int availUnits) {
        int width = Math.max(10, availUnits);
        String value = text == null ? "" : String.valueOf(text);
        String[] segments = value.split("\\r\\n|\\n|\\r", -1);
        int lines = 0;
        for (String segment : segments) {
            lines += Math.max(1, (int) Math.ceil(textDisplayWidth(segment) / (double) width));
        }
        return Math.max(1, lines);
    }

    // @feature excel-io @rule AT19
    /** 合并文本换行所需行高：按可用宽度估行，留安全边距并限制在 Excel 允许范围（<=400 磅）内。 */
    private static float estimateWrappedHeight(String text, int availUnits, float maxPoints) {
        float height = estimateMergedLines(text, availUnits) * 16f + 6f;
        return Math.min(maxPoints, Math.max(20f, height));
    }

    // @feature excel-io @rule AT19
    /** 整表标准与展示版统一版式：有界列宽、A4 页边距与一页宽自适应打印；仅整表调用，不触碰单块与查询。 */
    private static void applyWholeTableLayout(Workbook wb, Sheet sheet, int lastColumn, int lastBusinessRow,
                                              Map<Integer, Integer> widthHint) {
        for (int c = 0; c < lastColumn; c++) {
            sheet.setColumnWidth(c, boundedColumnWidth(widthHint, c) * 256);
        }
        wb.setPrintArea(wb.getSheetIndex(sheet), 0, Math.max(lastColumn - 1, 0), 0, Math.max(lastBusinessRow, 0));
        PrintSetup setup = sheet.getPrintSetup();
        setup.setPaperSize(PrintSetup.A4_PAPERSIZE);
        setup.setLandscape(lastColumn > 10);
        setup.setFitWidth((short) 1);
        setup.setFitHeight((short) 0);
        sheet.setFitToPage(true);
        sheet.setMargin(Sheet.LeftMargin, 0.3);
        sheet.setMargin(Sheet.RightMargin, 0.3);
        sheet.setMargin(Sheet.TopMargin, 0.5);
        sheet.setMargin(Sheet.BottomMargin, 0.5);
        sheet.setMargin(Sheet.HeaderMargin, 0.2);
        sheet.setMargin(Sheet.FooterMargin, 0.2);
    }

    private List<Map<String, Object>> renderMaterialSheet(Sheet sheet, WriteGuardService.InstanceContext ctx,
                                                           Map<String, Object> tmplDef, Collection<Map<String, Object>> blocks,
                                                           String effPeriod, boolean presentation,
                                                           Map<String, List<Map<String, Object>>> mergedRows,
                                                           boolean multiOrg, boolean singleBlock, boolean blankTemplate,
                                                           boolean multiOrgUpdateOnlyReimportable, int[] seqNo) {
        Workbook wb = sheet.getWorkbook();
        Long relUnitGid = ctx.getRelUnitGid();
        Map<String, Object> manifest = (Map<String, Object>) tmplDef.getOrDefault("manifest", Map.of());
        CellStyle titleStyle = createTitleStyle(wb);
        CellStyle headerStyle = createHeaderStyle(wb);
        CellStyle textStyle = createDataStyle(wb, null);
        CellStyle rawNumStyle = createDataStyle(wb, "General");
        CellStyle instrStyle = createInstructionStyle(wb);
        CellStyle headerWrapStyle = null;
        CellStyle subtitleStyle = null;
        CellStyle unitStyle = wb.createCellStyle();
        unitStyle.setAlignment(HorizontalAlignment.RIGHT);
        unitStyle.setVerticalAlignment(VerticalAlignment.CENTER);
        Map<String, CellStyle> styleCache = new HashMap<>();

        // @feature excel-io @rule AT19 CR-023：整表标准、展示版与多资料合并导出共用同一有界版式；单块/空白模板/查询不变
        boolean wholeTableLayout = !singleBlock;
        int maxPhysicalCol = 1;
        if (wholeTableLayout) {
            // 整表表头自动换行居中（复用独立样式，不改变单块/查询表头）
            headerWrapStyle = wb.createCellStyle();
            headerWrapStyle.cloneStyleFrom(headerStyle);
            headerWrapStyle.setWrapText(true);
            headerWrapStyle.setAlignment(HorizontalAlignment.CENTER);
            headerWrapStyle.setVerticalAlignment(VerticalAlignment.CENTER);
            // 合并子标题可换行；wrapText 不会自动增高，行高另按可用宽度估算（见下）
            subtitleStyle = wb.createCellStyle();
            subtitleStyle.setWrapText(true);
            subtitleStyle.setVerticalAlignment(VerticalAlignment.CENTER);
        }
        Map<Integer, Integer> widthHint = new HashMap<>();
        int lastBusinessRow = 0;

        int rowCursor = 0;
        List<Map<String, Object>> metaBlocks = new ArrayList<>();

        // 整表导出保留文档总标题（按第一个数据块的渲染列数合并并居中）；单块标准导出与空白导入模板去掉标题，首行即为表头
        Row topTitleRow = null;
        int maxColCount = 1;
        int titleColCount = 1;
        boolean titleColCountSet = false;
        if (!singleBlock) {
            topTitleRow = sheet.createRow(rowCursor++);
            topTitleRow.setHeightInPoints(26);
            Cell topCell = topTitleRow.createCell(0);
            String reportTitle = String.valueOf(manifest.getOrDefault("reportTitle", tmplDef.get("tmplName")));
            topCell.setCellValue(reportTitle);
            topCell.setCellStyle(titleStyle);
        }

        for (Map<String, Object> block : blocks) {
            int blockStartRow = rowCursor;
            String bk = String.valueOf(block.get("blockKey"));
            String tableType = String.valueOf(block.get("tableType"));
            Map<String, Object> reportInfo = (Map<String, Object>) block.getOrDefault("reportInfo", Map.of());
            List<Map<String, Object>> allFields = (List<Map<String, Object>>) block.get("fields");
            List<Map<String, Object>> exportFields = allFields.stream()
                    .filter(f -> f.get("exportable") == null || Boolean.TRUE.equals(f.get("exportable")))
                    .toList();
            List<Map<String, Object>> dataRows;
            if (blankTemplate) {
                dataRows = List.of();
            } else {
                dataRows = mergedRows.get(bk);
                if (dataRows == null) {
                    dataRows = (List<Map<String, Object>>) fillService.loadBlockRows(relUnitGid, block, effPeriod, 1, 100000).get("rows");
                }
            }
            if (presentation) {
                var resolved = DynamicHeaderExportResolver.resolve(block, exportFields, dataRows);
                exportFields = resolved.resolvedFields();
                dataRows = resolved.resolvedRows();
            }
            // CR-012：正式展示版/合并导出按块配置在最前追加“序号”列（仅明细块，编号跨块跨 sheet 连续）
            boolean showRowNo = presentation && "DETAIL".equals(tableType) && isRowNoEnabled(reportInfo);
            if (showRowNo) {
                List<Map<String, Object>> withRowNo = new ArrayList<>();
                Map<String, Object> rowNoField = new LinkedHashMap<>();
                rowNoField.put("fieldKey", ROW_NO_FIELD_KEY);
                rowNoField.put("fieldCode", ROW_NO_FIELD_KEY);
                rowNoField.put("fieldName", ROW_NO_FIELD_NAME);
                rowNoField.put("dataType", "NUMBER");
                rowNoField.put("role", "ROW_NO");
                rowNoField.put("exportable", true);
                rowNoField.put("headerPath", "");
                withRowNo.add(rowNoField);
                withRowNo.addAll(exportFields);
                exportFields = withRowNo;
            }
            int colCount = Math.max(exportFields.size(), 1);
            if (colCount > maxColCount) maxColCount = colCount;
            // 总标题仅按首块实际渲染列数合并（首块空也计入），与打印区/宽度的最大物理列口径不同
            // @feature excel-io @rule AT19
            if (!titleColCountSet) {
                titleColCount = colCount;
                titleColCountSet = true;
            }

            // 整表导出展示子标题与右上角计量单位；单块标准导出/空白模板不渲染子标题
            // @feature excel-io @rule AT19 单列块也显示单位；子标题与右对齐单位分列避免重叠（仅整表）
            if (!singleBlock) {
                Row subRow = sheet.createRow(rowCursor++);
                String subTitle = String.valueOf(reportInfo.getOrDefault("title", block.get("blockName")));
                String unitInfo = String.valueOf(reportInfo.getOrDefault("unitInfo", "单位：万元"));
                Cell subTitleCell = subRow.createCell(0);
                subTitleCell.setCellValue(subTitle);
                subTitleCell.setCellStyle(subtitleStyle);
                int unitCol = Math.max(colCount - 1, 1);
                Cell unitCell = subRow.createCell(unitCol);
                unitCell.setCellValue(unitInfo);
                unitCell.setCellStyle(unitStyle);
                if (unitCol > 1) {
                    sheet.addMergedRegion(new CellRangeAddress(
                            subRow.getRowNum(), subRow.getRowNum(), 0, unitCol - 1));
                }
                if (unitCol + 1 > maxPhysicalCol) maxPhysicalCol = unitCol + 1;
                // @feature excel-io @rule AT19 CR-023 合并子标题自行换行，不撑大单物理列（尤其序号列）
                trackColumnWidth(widthHint, unitCol, unitInfo);
                // @feature excel-io @rule AT19 CR-023 wrapText 不会自动增高合并行，按可用宽度与显式换行拆段估高避免遮挡
                int subAvailUnits = availableUnits(widthHint, 0, unitCol);
                subRow.setHeightInPoints(estimateWrappedHeight(subTitle, subAvailUnits, 120f));
            }

            // 多层表头组装（仅针对 exportable=true 的列重新计算 startIndex 与 colSpan，满足 AT27）
            HeaderAssembler.AssembledHeader header = HeaderAssembler.assemble(exportFields, true);
            int headerStartRow = rowCursor;
            for (List<HeaderAssembler.HeaderGroup> level : header.getGroupLevels()) {
                Row hRow = sheet.createRow(rowCursor++);
                if (wholeTableLayout) hRow.setHeightInPoints(30f);
                for (int c = 0; c < colCount; c++) {
                    Cell cell = hRow.createCell(c);
                    cell.setCellStyle(wholeTableLayout ? headerWrapStyle : headerStyle);
                    if (presentation && hRow.getRowNum() == headerStartRow && c < exportFields.size()
                            && HeaderAssembler.parseHeaderPath(exportFields.get(c).get("headerPath")).isEmpty()) {
                        cell.setCellValue(header.getLeafTitles().get(c));
                        // @feature excel-io @rule AT19 CR-023 序号列按叶标题测宽，保持紧凑
                        if (wholeTableLayout) trackColumnWidth(widthHint, c, header.getLeafTitles().get(c));
                    }
                }
                for (HeaderAssembler.HeaderGroup grp : level) {
                    Cell cell = hRow.getCell(grp.getStartIndex());
                    cell.setCellValue(grp.getCaption());
                    // @feature excel-io @rule AT19 CR-023 合并组头按跨列分摊，避免长标题压在首列
                    if (wholeTableLayout) trackGroupHeaderWidth(widthHint, grp.getStartIndex(), grp.getColSpan(), grp.getCaption());
                    if (grp.getColSpan() > 1) {
                        sheet.addMergedRegion(new CellRangeAddress(
                                hRow.getRowNum(), hRow.getRowNum(),
                                grp.getStartIndex(), grp.getStartIndex() + grp.getColSpan() - 1));
                    }
                }
            }
            Row leafRow = sheet.createRow(rowCursor++);
            if (wholeTableLayout) leafRow.setHeightInPoints(30f);
            for (int c = 0; c < exportFields.size(); c++) {
                Cell cell = leafRow.createCell(c);
                cell.setCellStyle(wholeTableLayout ? headerWrapStyle : headerStyle);
                if (presentation && headerStartRow < leafRow.getRowNum()
                        && HeaderAssembler.parseHeaderPath(exportFields.get(c).get("headerPath")).isEmpty()) {
                    sheet.addMergedRegion(new CellRangeAddress(headerStartRow, leafRow.getRowNum(), c, c));
                } else {
                    String leafTitle = header.getLeafTitles().get(c);
                    cell.setCellValue(leafTitle);
                    if (wholeTableLayout) trackColumnWidth(widthHint, c, leafTitle);
                }
            }

            // 渲染数据行（动态明细自动扩行并顺延后续块，满足 AT19）
            int dataStartRow = rowCursor;
            List<Map<String, Object>> rowMetas = new ArrayList<>();
            // 仅单块标准导出明细块附加末尾隐藏主键列；整表导出不附加隐藏主键与指纹
            Integer hiddenKeyColIdx = (singleBlock && !presentation && "DETAIL".equals(tableType)
                    && (!multiOrg || multiOrgUpdateOnlyReimportable))
                    ? exportFields.size() : null;
            Set<String> editableCodesForHash = multiOrgUpdateOnlyReimportable ? editableFieldCodes(block) : Set.of();

            for (Map<String, Object> dr : dataRows) {
                Row xRow = sheet.createRow(rowCursor++);
                Map<String, Object> vals = (Map<String, Object>) dr.getOrDefault("values", Map.of());
                for (int c = 0; c < exportFields.size(); c++) {
                    Map<String, Object> f = exportFields.get(c);
                    if ("ROW_NO".equals(String.valueOf(f.get("role")))) {
                        Cell noCell = xRow.createCell(c);
                        noCell.setCellValue(++seqNo[0]);
                        noCell.setCellStyle(textStyle);
                        continue;
                    }
                    String fc = String.valueOf(f.get("fieldCode"));
                    String role = f.get("role") != null ? f.get("role").toString() : "";
                    Object rawVal;
                    if ("ITEM_CODE".equals(role)) {
                        rawVal = dr.get("itemCode");
                    } else if ("ITEM_NAME".equals(role)) {
                        rawVal = dr.get("itemName");
                    } else {
                        rawVal = vals.get(fc);
                    }
                    writeTypedCell(wb, xRow.createCell(c), f, dr, rawVal, presentation, textStyle, rawNumStyle, styleCache);
                    if (wholeTableLayout) trackColumnWidth(widthHint, c, rawVal);
                }
                if (hiddenKeyColIdx != null) {
                    Cell keyCell = xRow.createCell(hiddenKeyColIdx);
                    String rk = String.valueOf(dr.getOrDefault("recordKey", ""));
                    if (multiOrgUpdateOnlyReimportable) {
                        String rowUnitGid = String.valueOf(dr.getOrDefault("relUnitGid", relUnitGid));
                        String hash = editableRowHash(exportFields, editableCodesForHash, vals);
                        keyCell.setCellValue(rowUnitGid + "::" + rk + "::" + hash);
                    } else {
                        keyCell.setCellValue(rk);
                    }
                }
                if (!presentation) {
                    rowMetas.add(Map.of(
                            "rowNum", xRow.getRowNum(),
                            "recordKey", dr.getOrDefault("recordKey", ""),
                            "itemKey", dr.getOrDefault("itemKey", ""),
                            "itemCode", dr.getOrDefault("itemCode", "")
                    ));
                }
            }
            if (hiddenKeyColIdx != null) {
                sheet.setColumnHidden(hiddenKeyColIdx, true);
            }
            int dataEndRow = rowCursor - 1;
            if (wholeTableLayout) lastBusinessRow = Math.max(lastBusinessRow, dataEndRow);

            // 整表导出渲染底部填报说明（合并当前块列并自动换行）；单块标准导出/空白模板去掉填报说明
            if (!singleBlock) {
                String instr = String.valueOf(reportInfo.getOrDefault("instructions", ""));
                if (!instr.isBlank()) {
                    Row instrRow = sheet.createRow(rowCursor++);
                    String fullInstr = "填报说明：" + instr;
                    Cell instrCell = instrRow.createCell(0);
                    instrCell.setCellValue(fullInstr);
                    instrCell.setCellStyle(instrStyle);
                    if (colCount > 1) {
                        sheet.addMergedRegion(new CellRangeAddress(
                                instrRow.getRowNum(), instrRow.getRowNum(), 0, colCount - 1));
                    }
                    // @feature excel-io @rule AT19 CR-023 整表标准/展示版按当前列宽与显式换行拆段估高（合并行不自动增高），兼容单列
                    int availUnits = availableUnits(widthHint, 0, colCount);
                    instrRow.setHeightInPoints(estimateWrappedHeight(fullInstr, availUnits, 400f));
                    lastBusinessRow = Math.max(lastBusinessRow, instrRow.getRowNum());
                }
                rowCursor++; // 块间空行
            }

            if (!presentation) {
                Map<String, Object> metaBlock = new LinkedHashMap<>();
                metaBlock.put("blockKey", bk);
                metaBlock.put("tableType", tableType);
                metaBlock.put("dataStartRow", dataStartRow);
                metaBlock.put("dataEndRow", dataEndRow);
                // @feature excel-io @rule AT19 仅整表记录本块起始行，供回导限定上一块扫描边界；单块元数据不变
                if (wholeTableLayout) {
                    metaBlock.put("blockStartRow", blockStartRow);
                }
                if (hiddenKeyColIdx != null) {
                    metaBlock.put("hiddenKeyColIdx", hiddenKeyColIdx);
                }
                metaBlock.put("fields", exportFields.stream().map(f -> Map.of(
                        "fieldKey", f.get("fieldKey"),
                        "fieldCode", f.get("fieldCode"),
                        "role", f.getOrDefault("role", ""),
                        "dataType", f.getOrDefault("dataType", "TEXT")
                )).toList());
                // 明细块已通过末尾隐藏列承载行主键，不再在 __RPT_META__ 中重复存储逐行 rows
                metaBlock.put("rows", hiddenKeyColIdx != null ? List.of() : rowMetas);
                metaBlocks.add(metaBlock);
            }
        }

        if (topTitleRow != null) {
            // @feature excel-io @rule AT19 整表标准/展示/多资料各 Sheet 总标题仅按首块实际渲染列数合并；首块单列不合并
            int titleEndCol = titleColCount - 1;
            if (titleEndCol > 0) {
                sheet.addMergedRegion(new CellRangeAddress(
                        topTitleRow.getRowNum(), topTitleRow.getRowNum(), 0, titleEndCol));
            }
        }
        if (wholeTableLayout) {
            // @feature excel-io @rule AT19 仅整表（标准/展示/合并）：按最宽业务列/物理列收敛，打印区止于末个业务行
            applyWholeTableLayout(wb, sheet, Math.max(maxColCount, maxPhysicalCol), lastBusinessRow, widthHint);
        }

        return metaBlocks;
    }

    /**
     * 标准 Excel 回导预检（F07 / Q08 / AT20 / AT33）。
     * 维度表默认按匹配键覆盖已导出映射字段（不删未导入列原值）；明细表支持 SYNC_KEYS / REPLACE_PERIOD / APPEND 三选一。
     */
    @Transactional
    public Map<String, Object> previewImport(Long relUnitGid, byte[] excelBytes, String detailImportMode, List<String> keyFields) {
        return previewImport(relUnitGid, excelBytes, detailImportMode, keyFields, null, null);
    }

    // @feature excel-io @rule AT71 @rule AT72
    @Transactional
    public Map<String, Object> previewImport(Long relUnitGid, byte[] excelBytes, String detailImportMode,
                                             List<String> keyFields, String targetBlockKey) {
        return previewImport(relUnitGid, excelBytes, detailImportMode, keyFields, targetBlockKey, null);
    }

    // @feature excel-io @rule AT84
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> previewImport(Long relUnitGid, byte[] excelBytes, String detailImportMode,
                                             List<String> keyFields, String targetBlockKey, String currentPeriodKey) {
        WriteGuardService.InstanceContext ctx = writeGuard.requireReadable(relUnitGid);
        if (detailImportMode == null || detailImportMode.isBlank()) {
            throw new BizException("VALIDATION_ERROR", "必须显式指定回导模式");
        }
        String effDetailMode = detailImportMode;
        if (!Set.of("UPDATE_ONLY", "SYNC_KEYS", "REPLACE_PERIOD", "APPEND").contains(effDetailMode)) {
            throw new BizException("VALIDATION_ERROR", "不支持的明细标准导入模式: " + effDetailMode);
        }

        Map<String, Map<String, Object>> tmplBlockByKey = templateBlocksByKey(templateService.getVersionDetail(ctx.getTmplVersionGid()));
        if (targetBlockKey != null) {
            checkExcelImportAllowed(requireFillBlock(tmplBlockByKey, targetBlockKey), true, effDetailMode);
        }
        if (excelBytes == null || excelBytes.length < 4) {
            throw new BizException("VALIDATION_ERROR", "上传文件为空或格式无效，请上传标准 .xlsx 文件");
        }
        if (excelBytes.length > MAX_IMPORT_BYTES) {
            throw new BizException("VALIDATION_ERROR", "上传 Excel 文件超过大小上限（20MB），请拆分后导入");
        }
        // 校验 .xlsx (ZIP) 魔数 50 4B 03 04，拦截伪装扩展名的非 Excel 文件
        if (excelBytes[0] != 0x50 || excelBytes[1] != 0x4B || excelBytes[2] != 0x03 || excelBytes[3] != 0x04) {
            throw new BizException("VALIDATION_ERROR", "文件格式非法，仅支持标准 .xlsx 工作簿");
        }
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet metaSheet = wb.getSheet(META_SHEET);
            if (metaSheet == null && wb.getSheet(MULTI_ORG_META_SHEET) != null) {
                throw new BizException("VALIDATION_ERROR", "多单位合并导出的文件不能回导至单个单位");
            }
            if (metaSheet == null) {
                throw new BizException("VALIDATION_ERROR", "上传文件缺少标准身份元数据工作表，请先导出与当前模板一致的标准 Excel");
            }
            DataFormatter metaFormatter = new DataFormatter();
            StringBuilder sb = new StringBuilder();
            for (Row r : metaSheet) {
                Cell c = r.getCell(0);
                if (c != null) sb.append(metaFormatter.formatCellValue(c));
            }
            Map<String, Object> meta = JsonUtils.parseMap(sb.toString());
            boolean multiOrgUpdateOnly = Boolean.TRUE.equals(meta.get("multiOrgUpdateOnly"));
            if (!multiOrgUpdateOnly) {
                ctx = writeGuard.requireWritable(relUnitGid, "REPORT_FILL", null, null, true);
            } else {
                if (targetBlockKey == null || !"UPDATE_ONLY".equals(effDetailMode)) {
                    throw new BizException("VALIDATION_ERROR", "多单位合并标准 Excel 仅支持在「仅覆盖更新已有行（UPDATE_ONLY）」模式下回导");
                }
                Map<String, Object> tb = requireFillBlock(tmplBlockByKey, targetBlockKey);
                if ("DISABLED".equals(resolveExcelImportPolicy(tb))) {
                    throw new BizException("VALIDATION_ERROR", "模板已禁止该明细块 Excel 导入");
                }
            }
            if (targetBlockKey != null && (!Boolean.TRUE.equals(meta.get("singleBlockExport"))
                    || !targetBlockKey.equals(meta.get("targetBlockKey")) || !Boolean.TRUE.equals(meta.get("reimportable"))
                    || !"PIPELINE_STANDARD_EXCEL_V1".equals(meta.get("format")) || !"STANDARD".equals(meta.get("exportMode")))) {
                throw new BizException("VALIDATION_ERROR", SINGLE_BLOCK_IMPORT_MESSAGE);
            }
            if (Boolean.FALSE.equals(meta.get("reimportable")) || "PRESENTATION".equals(meta.get("exportMode"))
                    || "PIPELINE_PRESENTATION_EXCEL_V1".equals(meta.get("format"))) {
                throw new BizException("VALIDATION_ERROR",
                        "当前文件为“替换表头合并导出”的正式展示版，不支持标准回导；如需离线修改并回导，请先使用“导出原版式Excel”");
            }
            long fileTmplVer;
            try {
                fileTmplVer = Long.parseLong(String.valueOf(meta.get("tmplVersionGid")).trim());
            } catch (NumberFormatException nfe) {
                throw new BizException("VALIDATION_ERROR", "身份元数据缺少或非法模板版本号");
            }
            if (fileTmplVer != ctx.getTmplVersionGid()) {
                throw new BizException("BINDING_CHANGED",
                        "Excel 模板版本(" + fileTmplVer + ")与当前任务采用版本(" + ctx.getTmplVersionGid() + ")不符，拒绝导入");
            }
            if (!multiOrgUpdateOnly && meta.get("sourceCompId") != null && !meta.get("sourceCompId").toString().isBlank()) {
                String fileCompId = meta.get("sourceCompId").toString().trim();
                if (!fileCompId.equals(ctx.getSourceCompId())) {
                    throw new BizException("CONTEXT_MISMATCH",
                            "该 Excel 导出自其他编报单位 (" + fileCompId + ")，禁止跨单位误导入至当前单位 (" + ctx.getSourceCompId() + ")");
                }
            }
            // 期间按资料形态解析：整期只收末年，分份要求文件期间与当前期间严格一致（CR-010 K24）
            PeriodResolver.MaterialPeriod importPeriod = periodResolver.resolve(relUnitGid);
            String periodKey = periodResolver.normalize(importPeriod, currentPeriodKey, true);
            Object rawFilePeriod = meta.get("periodKey");
            String filePeriod;
            try {
                filePeriod = periodResolver.normalize(importPeriod,
                        rawFilePeriod == null ? null : rawFilePeriod.toString(), false);
            } catch (BizException invalidPeriod) {
                throw new BizException("CONTEXT_MISMATCH",
                        "文件期间 " + rawFilePeriod + " 非法或不属于当前任务周期，拒绝回导");
            }
            if (!periodKey.equals(filePeriod)) {
                throw new BizException("CONTEXT_MISMATCH",
                        "文件期间 " + filePeriod + "，当前期间 " + periodKey + "，拒绝对非当前期间资料执行回导");
            }
            Sheet dataSheet = wb.getSheetAt(0);
            List<Map<String, Object>> metaBlocks = (List<Map<String, Object>>) meta.get("blocks");
            validateImportBlocks(tmplBlockByKey, metaBlocks, targetBlockKey, effDetailMode);
            if ("UPDATE_ONLY".equals(effDetailMode) && Boolean.TRUE.equals(meta.get("blankTemplate"))) {
                throw new BizException("VALIDATION_ERROR", "空白导入模板不含已有行主键，不能用于覆盖更新已有行，请先导出本块标准 Excel");
            }

            long execGid = idGenerator.nextId();
            String user = UserContext.require().getUsername();
            Timestamp now = Timestamp.from(Instant.now());
            Timestamp expiresAt = Timestamp.from(Instant.now().plusSeconds(1800));
            List<String> cleanKeyFields = keyFields == null ? List.of()
                    : keyFields.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isBlank()).toList();

            List<Map<String, Object>> blockSummaries = new ArrayList<>();
            List<Map<String, Object>> clearedFields = new ArrayList<>();
            List<Map<String, Object>> ignoredFields = new ArrayList<>();
            List<Object[]> stageBatchArgs = new ArrayList<>();
            List<String> stageHashes = new ArrayList<>();
            long seqNo = 1;
            int totalRows = 0;
            int totalInsert = 0;
            int totalUpdate = 0;
            int totalDelete = 0;
            int totalUnchanged = 0;
            Map<String, Map<String, Object>> unitExpectations = new LinkedHashMap<>();
            List<Map<String, Object>> affectedUnits = new ArrayList<>();

            for (int mbIdx = 0; mbIdx < metaBlocks.size(); mbIdx++) {
                Map<String, Object> mb = metaBlocks.get(mbIdx);
                String bk = String.valueOf(mb.get("blockKey"));
                Map<String, Object> tmplBlock = tmplBlockByKey.get(bk);
                Map<String, Map<String, Object>> itemsByKey = MaterialFillService.itemsByKey(tmplBlock);
                String tableType = String.valueOf(mb.get("tableType"));
                List<Map<String, Object>> cols = (List<Map<String, Object>>) mb.get("fields");
                List<Map<String, Object>> rowMetas = (List<Map<String, Object>>) mb.get("rows");
                Map<Integer, Map<String, Object>> metaByRowNum = new HashMap<>();
                for (Map<String, Object> rm : rowMetas) {
                    metaByRowNum.put(((Number) rm.get("rowNum")).intValue(), rm);
                }
                // REPLACE_PERIOD / APPEND / SYNC_KEYS 明细回导：明示不可写列（只读/公式列）将被过滤；REPLACE_PERIOD 额外列出文件缺失将被清空的列
                if ("DETAIL".equals(tableType) && tmplBlock != null
                        && ("REPLACE_PERIOD".equals(effDetailMode) || "APPEND".equals(effDetailMode) || "SYNC_KEYS".equals(effDetailMode))) {
                    Set<String> writableCodes = editableFieldCodes(tmplBlock);
                    Set<String> fileCodes = new LinkedHashSet<>();
                    for (Map<String, Object> col : cols) {
                        if (col.get("fieldCode") != null) fileCodes.add(col.get("fieldCode").toString());
                    }
                    String blockName = String.valueOf(tmplBlock.getOrDefault("blockName", bk));
                    for (Map<String, Object> tf : (List<Map<String, Object>>) tmplBlock.getOrDefault("fields", List.of())) {
                        String fc = tf.get("fieldCode") != null ? tf.get("fieldCode").toString() : "";
                        String role = tf.get("role") != null ? tf.get("role").toString() : "";
                        if (fc.isBlank() || "ITEM_CODE".equals(role) || "ITEM_NAME".equals(role)) continue;
                        String fn = tf.get("fieldName") != null ? tf.get("fieldName").toString() : fc;
                        Map<String, Object> entry = Map.of("blockKey", bk, "blockName", blockName,
                                "fieldCode", fc, "fieldName", fn);
                        if ("REPLACE_PERIOD".equals(effDetailMode) && !fileCodes.contains(fc)) {
                            clearedFields.add(entry);
                        } else if (fileCodes.contains(fc) && !writableCodes.contains(fc)) {
                            ignoredFields.add(entry);
                        }
                    }
                }

                int startRow = ((Number) mb.get("dataStartRow")).intValue();
                int endRow = ((Number) mb.get("dataEndRow")).intValue();
                Integer hiddenKeyColIdx = mb.get("hiddenKeyColIdx") instanceof Number n ? n.intValue() : null;
                int maxAllowedRow = dataSheet.getLastRowNum();
                if (mbIdx + 1 < metaBlocks.size()) {
                    Map<String, Object> nextMb = metaBlocks.get(mbIdx + 1);
                    Object nextBlockStart = nextMb.get("blockStartRow");
                    // @feature excel-io @rule AT19 新整表按下块起始行限定；旧文件沿用 dataStartRow-2 兼容回退
                    if (nextBlockStart instanceof Number nextStartRow) {
                        int limit = nextStartRow.intValue() - 1;
                        maxAllowedRow = Math.min(maxAllowedRow, Math.max(endRow, limit));
                    } else {
                        int nextStart = ((Number) nextMb.get("dataStartRow")).intValue();
                        maxAllowedRow = Math.min(maxAllowedRow, Math.max(endRow, nextStart - 2));
                    }
                }
                List<Map<String, Object>> parsedRows = new ArrayList<>();

                int scanEnd = "DETAIL".equals(tableType) ? Math.max(endRow, maxAllowedRow) : endRow;
                for (int rNum = startRow; rNum <= scanEnd; rNum++) {
                    Row xRow = dataSheet.getRow(rNum);
                    if (xRow == null) {
                        if (rNum > endRow) break;
                        continue;
                    }
                    Cell first = xRow.getCell(0);
                    if (rNum > endRow && first != null && readCellAsString(first).startsWith("填报说明")) {
                        break;
                    }
                    Map<String, Object> rm = metaByRowNum.get(rNum);
                    Map<String, Object> values = new LinkedHashMap<>();
                    Map<String, Object> item = rm == null ? null : itemsByKey.get(rm.get("itemKey"));
                    boolean anyCellNonEmpty = false;
                    for (int c = 0; c < cols.size(); c++) {
                        Map<String, Object> col = cols.get(c);
                        String role = String.valueOf(col.getOrDefault("role", ""));
                        if ("ITEM_CODE".equals(role) || "ITEM_NAME".equals(role)) continue;
                        String fc = String.valueOf(col.get("fieldCode"));
                        String dt = MaterialFillService.cellDataType(col, item);
                        Object val = readTypedCell(xRow.getCell(c), dt);
                        if (val != null) anyCellNonEmpty = true;
                        // 仅写入本次导出的列，未导出列不出现在 values 中，从而不隐式清空其旧值（AT20）
                        values.put(fc, val);
                    }
                    if (!"DIMENSION".equals(tableType) && !anyCellNonEmpty) {
                        continue;
                    }
                    Map<String, Object> pr = new LinkedHashMap<>();
                    if (rm != null && rm.get("itemKey") != null && !rm.get("itemKey").toString().isBlank()) {
                        pr.put("itemKey", rm.get("itemKey"));
                    }
                    if ("DETAIL".equals(tableType) && hiddenKeyColIdx != null) {
                        Cell hiddenCell = xRow.getCell(hiddenKeyColIdx);
                        String hiddenKey = hiddenCell != null ? readCellAsString(hiddenCell).trim() : "";
                        if (!hiddenKey.isEmpty()) {
                            pr.put("recordKey", hiddenKey);
                        }
                    } else if (rm != null && rm.get("recordKey") != null && !rm.get("recordKey").toString().isBlank()) {
                        pr.put("recordKey", rm.get("recordKey"));
                    }
                    pr.put("values", values);
                    parsedRows.add(pr);
                    totalRows++;
                }

                int blkIns = 0, blkUpd = 0, blkDel = 0;
                if ("DIMENSION".equals(tableType)) {
                    for (Map<String, Object> pr : parsedRows) {
                        String recKey = pr.get("recordKey") != null ? pr.get("recordKey").toString() : null;
                        String pJson = JsonUtils.toJson(pr);
                        String pHash = JsonUtils.sha256(pJson);
                        stageHashes.add(pHash);
                        stageBatchArgs.add(new Object[]{
                                idGenerator.nextId(), execGid, seqNo++, "DELTA", relUnitGid, bk, recKey, "UPDATE",
                                pJson, pHash, now, user, now, user
                        });
                        blkUpd++;
                    }
                } else if ("DETAIL".equals(tableType)) {
                    if (multiOrgUpdateOnly) {
                        Set<String> editableCodes = editableFieldCodes(tmplBlock);
                        Set<String> seenCompositeKeys = new HashSet<>();
                        record ChangedRow(int rowIdx, long targetUnitGid, String recordKey, Map<String, Object> filteredVals) {}
                        Map<Long, List<ChangedRow>> changedByUnit = new LinkedHashMap<>();
                        int rowIdx = 1;
                        for (Map<String, Object> pr : parsedRows) {
                            String rawHidden = pr.get("recordKey") != null ? pr.get("recordKey").toString().trim() : "";
                            if (rawHidden.isEmpty()) {
                                throw new BizException("VALIDATION_ERROR",
                                        "第 " + rowIdx + " 行为新增行（缺少隐藏行主键），当前明细块禁止通过 Excel 导入新增");
                            }
                            String[] parts = rawHidden.split("::", -1);
                            if (parts.length != 3 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) {
                                throw new BizException("VALIDATION_ERROR",
                                        "第 " + rowIdx + " 行的隐藏主键格式无效，请使用本块导出的标准 Excel");
                            }
                            long targetUnitGid;
                            try {
                                targetUnitGid = Long.parseLong(parts[0]);
                            } catch (NumberFormatException e) {
                                throw new BizException("VALIDATION_ERROR", "第 " + rowIdx + " 行的隐藏单位标识无效");
                            }
                            String rk = parts[1];
                            String exportedHash = parts[2];
                            String compositeKey = targetUnitGid + "::" + rk;
                            if (!seenCompositeKeys.add(compositeKey)) {
                                throw new BizException("DUPLICATE_KEY",
                                        "上传 Excel 中块 [" + bk + "] 存在重复的行主键 [" + rk + "]，禁止复制已有行导入");
                            }
                            Map<String, Object> rawVals = (Map<String, Object>) pr.getOrDefault("values", Map.of());
                            String curHash = editableRowHash(cols, editableCodes, rawVals);
                            if (curHash.equals(exportedHash)) {
                                totalUnchanged++;
                                rowIdx++;
                                continue;
                            }
                            Map<String, Object> filteredVals = new LinkedHashMap<>();
                            for (Map.Entry<String, Object> entry : rawVals.entrySet()) {
                                if (editableCodes.contains(entry.getKey())) {
                                    filteredVals.put(entry.getKey(), entry.getValue());
                                }
                            }
                            changedByUnit.computeIfAbsent(targetUnitGid, k -> new ArrayList<>())
                                    .add(new ChangedRow(rowIdx, targetUnitGid, rk, filteredVals));
                            rowIdx++;
                        }

                        if (!changedByUnit.isEmpty()) {
                            CurrentUser curUser = UserContext.require();
                            Map<String, String> allowedNames = new LinkedHashMap<>();
                            for (OrgAdapter.OrgNode o : orgAdapter.listSelfAndDescendants(curUser.getCompId())) {
                                allowedNames.put(o.getCompId(), o.getCompName());
                            }
                            for (Map.Entry<Long, List<ChangedRow>> unitEntry : changedByUnit.entrySet()) {
                                long targetUnitGid = unitEntry.getKey();
                                List<ChangedRow> unitChangedRows = unitEntry.getValue();
                                int firstRowIdx = unitChangedRows.get(0).rowIdx();
                                WriteGuardService.InstanceContext unitCtx = writeGuard.loadContext(targetUnitGid);
                                if (!Objects.equals(unitCtx.getTaskGid(), ctx.getTaskGid())
                                        || !Objects.equals(unitCtx.getDataVersionGid(), ctx.getDataVersionGid())
                                        || !Objects.equals(unitCtx.getSourceIndexGid(), ctx.getSourceIndexGid())) {
                                    throw new BizException("CONTEXT_MISMATCH",
                                            "第 " + firstRowIdx + " 行的记录不属于当前监审任务或资料版本，拒绝导入");
                                }
                                if (!allowedNames.containsKey(unitCtx.getSourceCompId())) {
                                    throw new BizException("FORBIDDEN",
                                            "无权修改非管辖单位数据（第 " + firstRowIdx + " 行）");
                                }
                                String compName = allowedNames.getOrDefault(unitCtx.getSourceCompId(), unitCtx.getSourceCompId());
                                try {
                                    writeGuard.requireWritable(targetUnitGid, "REPORT_FILL", null, null, true);
                                } catch (BizException guardEx) {
                                    // 禁代填（AT80）与修订冲突/DATA_REV 无关，不能用“数据已被修改”的措辞误导用户
                                    String reason = "PROXY_FILL_FORBIDDEN".equals(guardEx.getCode())
                                            ? "单位「" + compName + "」当前不允许上级代填下级数据，第 " + firstRowIdx + " 行无法写入：" + guardEx.getMessage()
                                            : "单位「" + compName + "」第 " + firstRowIdx + " 行数据已被修改，但该单位当前不可写入：" + guardEx.getMessage();
                                    throw new BizException(guardEx.getCode(), reason,
                                            guardEx.getIssues(), guardEx.isRetryable());
                                }
                                // 仅针对实际改动的 recordKey 批量校验存在性（零全表查库）
                                List<String> changedKeys = unitChangedRows.stream().map(ChangedRow::recordKey).toList();
                                Set<String> existingKeys = new HashSet<>();
                                if ("DTL_JSON".equals(tmplBlock.get("storageMode"))) {
                                    BatchQuery.forEach(jdbcTemplate,
                                            "SELECT RECORD_KEY FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = :rel AND BLOCK_KEY = :block AND PERIOD_KEY = :period AND RECORD_KEY IN (:ids)",
                                            changedKeys,
                                            Map.of("rel", targetUnitGid, "block", bk, "period", periodKey),
                                            rs -> existingKeys.add(rs.getString("RECORD_KEY")));
                                } else {
                                    List<Map<String, Object>> unitRows = (List<Map<String, Object>>) fillService
                                            .loadBlockRows(targetUnitGid, tmplBlock, periodKey, 1, 100000).getOrDefault("rows", List.of());
                                    for (Map<String, Object> r : unitRows) existingKeys.add(String.valueOf(r.get("recordKey")));
                                }
                                for (ChangedRow cr : unitChangedRows) {
                                    if (!existingKeys.contains(cr.recordKey())) {
                                        throw new BizException("VALIDATION_ERROR",
                                                "单位「" + compName + "」第 " + cr.rowIdx() + " 行的记录 [" + cr.recordKey() + "] 在当前数据中不存在或已被删除，无法覆盖更新");
                                    }
                                    Map<String, Object> stageRow = new LinkedHashMap<>();
                                    stageRow.put("recordKey", cr.recordKey());
                                    stageRow.put("values", cr.filteredVals());
                                    String pJson = JsonUtils.toJson(stageRow);
                                    String pHash = JsonUtils.sha256(pJson);
                                    stageHashes.add(pHash);
                                    stageBatchArgs.add(new Object[]{
                                            idGenerator.nextId(), execGid, seqNo++, "DELTA", targetUnitGid, bk, cr.recordKey(), "UPDATE",
                                            pJson, pHash, now, user, now, user
                                    });
                                    blkUpd++;
                                }
                                unitExpectations.put(String.valueOf(targetUnitGid), Map.of(
                                        "compId", unitCtx.getSourceCompId(),
                                        "compName", compName,
                                        "expectedDataRev", unitCtx.getDataRev(),
                                        "expectedBindingRev", unitCtx.getBindingRev()
                                ));
                                affectedUnits.add(Map.of("compId", unitCtx.getSourceCompId(), "compName", compName, "updateCount", unitChangedRows.size()));
                            }
                        }
                    } else {
                        List<Map<String, Object>> curRows = (List<Map<String, Object>>) fillService
                                .loadBlockRows(relUnitGid, tmplBlock, periodKey, 1, 100000).getOrDefault("rows", List.of());
                        if ("UPDATE_ONLY".equals(effDetailMode)) {
                        Set<String> existingRecKeys = new LinkedHashSet<>();
                        for (Map<String, Object> cr : curRows) {
                            existingRecKeys.add(String.valueOf(cr.get("recordKey")));
                        }
                        Set<String> editableCodes = editableFieldCodes(tmplBlock);
                        Set<String> seenRecKeys = new HashSet<>();
                        int rowIdx = 1;
                        for (Map<String, Object> pr : parsedRows) {
                            String rk = pr.get("recordKey") != null ? pr.get("recordKey").toString().trim() : "";
                            if (rk.isEmpty()) {
                                throw new BizException("VALIDATION_ERROR",
                                        "第 " + rowIdx + " 行为新增行（缺少隐藏行主键），当前明细块禁止通过 Excel 导入新增");
                            }
                            if (!seenRecKeys.add(rk)) {
                                throw new BizException("DUPLICATE_KEY",
                                        "上传 Excel 中块 [" + bk + "] 存在重复的行主键 [" + rk + "]，禁止复制已有行导入");
                            }
                            if (!existingRecKeys.contains(rk)) {
                                throw new BizException("VALIDATION_ERROR",
                                        "第 " + rowIdx + " 行的记录 [" + rk + "] 在当前数据中不存在或已被删除，无法覆盖更新");
                            }
                            Map<String, Object> rawVals = (Map<String, Object>) pr.getOrDefault("values", Map.of());
                            Map<String, Object> filteredVals = new LinkedHashMap<>();
                            for (Map.Entry<String, Object> entry : rawVals.entrySet()) {
                                if (editableCodes.contains(entry.getKey())) {
                                    filteredVals.put(entry.getKey(), entry.getValue());
                                }
                            }
                            Map<String, Object> stageRow = new LinkedHashMap<>();
                            stageRow.put("recordKey", rk);
                            stageRow.put("values", filteredVals);
                            String pJson = JsonUtils.toJson(stageRow);
                            String pHash = JsonUtils.sha256(pJson);
                            stageHashes.add(pHash);
                            stageBatchArgs.add(new Object[]{
                                    idGenerator.nextId(), execGid, seqNo++, "DELTA", relUnitGid, bk, rk, "UPDATE",
                                    pJson, pHash, now, user, now, user
                            });
                            blkUpd++;
                            rowIdx++;
                        }
                    } else if ("REPLACE_PERIOD".equals(effDetailMode)) {
                        // 月份覆盖重建：只写入文件中的可写列，不可写列按"过滤 + 预检明示"处理，不因一格失败整份回滚
                        Set<String> editableCodes = editableFieldCodes(tmplBlock);
                        Set<String> fileCodes = new LinkedHashSet<>();
                        for (Map<String, Object> col : cols) {
                            if (col.get("fieldCode") != null) fileCodes.add(col.get("fieldCode").toString());
                        }
                        Set<String> carryCodes = new LinkedHashSet<>();
                        for (Map<String, Object> tf : (List<Map<String, Object>>) tmplBlock.getOrDefault("fields", List.of())) {
                            String role = tf.get("role") != null ? tf.get("role").toString() : "";
                            String fc = tf.get("fieldCode") != null ? tf.get("fieldCode").toString() : "";
                            if (fc.isBlank() || "ITEM_CODE".equals(role) || "ITEM_NAME".equals(role)
                                    || "FIXED_ITEM".equals(role) || editableCodes.contains(fc) || !fileCodes.contains(fc)) continue;
                            carryCodes.add(fc);
                        }
                        Map<String, Map<String, Object>> oldValsByRecKey = new LinkedHashMap<>();
                        for (Map<String, Object> cr : curRows) {
                            oldValsByRecKey.put(String.valueOf(cr.get("recordKey")),
                                    (Map<String, Object>) cr.getOrDefault("values", Map.of()));
                        }
                        for (Map<String, Object> cr : curRows) {
                            String delKey = String.valueOf(cr.get("recordKey"));
                            String pJson = JsonUtils.toJson(Map.of("recordKey", delKey));
                            String pHash = JsonUtils.sha256(pJson);
                            stageHashes.add(pHash);
                            stageBatchArgs.add(new Object[]{
                                    idGenerator.nextId(), execGid, seqNo++, "DELTA", relUnitGid, bk, delKey, "DELETE",
                                    pJson, pHash, now, user, now, user
                            });
                            blkDel++;
                        }
                        for (Map<String, Object> pr : parsedRows) {
                            Map<String, Object> keepVals = new LinkedHashMap<>((Map<String, Object>) pr.getOrDefault("values", Map.of()));
                            keepVals.keySet().retainAll(editableCodes);
                            // 同一隐藏主键的已有行：只读/公式列沿用旧值，文件中的篡改值被"过滤"而非覆盖
                            Object prKey = pr.get("recordKey");
                            Map<String, Object> oldVals = prKey == null ? null : oldValsByRecKey.get(prKey.toString());
                            if (oldVals != null) {
                                for (String code : carryCodes) {
                                    if (!keepVals.containsKey(code) && oldVals.containsKey(code)) {
                                        keepVals.put(code, oldVals.get(code));
                                    }
                                }
                            }
                            Map<String, Object> insPayload = Map.of("values", keepVals);
                            String pJson = JsonUtils.toJson(insPayload);
                            String pHash = JsonUtils.sha256(pJson);
                            stageHashes.add(pHash);
                            stageBatchArgs.add(new Object[]{
                                    idGenerator.nextId(), execGid, seqNo++, "DELTA", relUnitGid, bk, null, "INSERT",
                                    pJson, pHash, now, user, now, user
                            });
                            blkIns++;
                        }
                    } else if ("APPEND".equals(effDetailMode)) {
                        Set<String> editableCodes = editableFieldCodes(tmplBlock);
                        for (Map<String, Object> pr : parsedRows) {
                            Map<String, Object> keepVals = new LinkedHashMap<>((Map<String, Object>) pr.getOrDefault("values", Map.of()));
                            keepVals.keySet().retainAll(editableCodes);
                            Map<String, Object> insPayload = Map.of("values", keepVals);
                            String pJson = JsonUtils.toJson(insPayload);
                            String pHash = JsonUtils.sha256(pJson);
                            stageHashes.add(pHash);
                            stageBatchArgs.add(new Object[]{
                                    idGenerator.nextId(), execGid, seqNo++, "DELTA", relUnitGid, bk, null, "INSERT",
                                    pJson, pHash, now, user, now, user
                            });
                            blkIns++;
                        }
                    } else {
                        // SYNC_KEYS：优先按组合业务主键 keyFields 匹配，未提供时按稳定 recordKey 同步（真正增/改/删）
                        Set<String> editableCodes = editableFieldCodes(tmplBlock);
                        if (!cleanKeyFields.isEmpty()) {
                            Set<String> insertAllowedCodes = new LinkedHashSet<>(editableCodes);
                            insertAllowedCodes.addAll(cleanKeyFields);
                            Map<String, String> existingRecKeyByBizKey = new LinkedHashMap<>();
                            for (Map<String, Object> cr : curRows) {
                                Map<String, Object> cv = (Map<String, Object>) cr.getOrDefault("values", Map.of());
                                String bkVal = buildCompositeBizKey(cv, cleanKeyFields);
                                if (bkVal != null) {
                                    existingRecKeyByBizKey.putIfAbsent(bkVal, String.valueOf(cr.get("recordKey")));
                                }
                            }
                            Set<String> matchedExistingRecKeys = new HashSet<>();
                            Set<String> seenImportBizKeys = new HashSet<>();
                            int rowIdx = 1;
                            for (Map<String, Object> pr : parsedRows) {
                                Map<String, Object> iv = (Map<String, Object>) pr.getOrDefault("values", Map.of());
                                String bizKey = buildCompositeBizKey(iv, cleanKeyFields);
                                if (bizKey == null) {
                                    throw new BizException("VALIDATION_ERROR",
                                            "按主键同步模式(SYNC_KEYS)下，块 [" + bk + "] 第 " + rowIdx + " 行缺少必填业务主键字段: " + cleanKeyFields);
                                }
                                if (!seenImportBizKeys.add(bizKey)) {
                                    throw new BizException("DUPLICATE_KEY",
                                            "上传 Excel 中块 [" + bk + "] 存在重复的业务主键 [" + bizKey + "]，拒绝同步导入");
                                }
                                String targetRecKey = existingRecKeyByBizKey.get(bizKey);
                                Map<String, Object> filteredVals = new LinkedHashMap<>(iv);
                                Map<String, Object> stageRow = new LinkedHashMap<>();
                                String op;
                                if (targetRecKey != null) {
                                    filteredVals.keySet().retainAll(editableCodes);
                                    stageRow.put("recordKey", targetRecKey);
                                    matchedExistingRecKeys.add(targetRecKey);
                                    op = "UPDATE";
                                    blkUpd++;
                                } else {
                                    filteredVals.keySet().retainAll(insertAllowedCodes);
                                    op = "INSERT";
                                    blkIns++;
                                }
                                stageRow.put("values", filteredVals);
                                String pJson = JsonUtils.toJson(stageRow);
                                String pHash = JsonUtils.sha256(pJson);
                                stageHashes.add(pHash);
                                stageBatchArgs.add(new Object[]{
                                        idGenerator.nextId(), execGid, seqNo++, "DELTA", relUnitGid, bk, targetRecKey, op,
                                        pJson, pHash, now, user, now, user
                                });
                                rowIdx++;
                            }
                            // 库内存在但 Excel 中已删除的行 -> 标记 DELETE
                            for (Map<String, Object> cr : curRows) {
                                String oldRecKey = String.valueOf(cr.get("recordKey"));
                                if (!matchedExistingRecKeys.contains(oldRecKey)) {
                                    String pJson = JsonUtils.toJson(Map.of("recordKey", oldRecKey));
                                    String pHash = JsonUtils.sha256(pJson);
                                    stageHashes.add(pHash);
                                    stageBatchArgs.add(new Object[]{
                                            idGenerator.nextId(), execGid, seqNo++, "DELTA", relUnitGid, bk, oldRecKey, "DELETE",
                                            pJson, pHash, now, user, now, user
                                    });
                                    blkDel++;
                                }
                            }
                        } else {
                            // 未传 keyFields：按元数据稳定 recordKey 匹配同步，同时删除已移除的旧 recordKey
                            Set<String> existingRecKeys = new LinkedHashSet<>();
                            for (Map<String, Object> cr : curRows) {
                                existingRecKeys.add(String.valueOf(cr.get("recordKey")));
                            }
                            Set<String> seenRecKeys = new HashSet<>();
                            for (Map<String, Object> pr : parsedRows) {
                                String rk = pr.get("recordKey") != null ? pr.get("recordKey").toString() : null;
                                Map<String, Object> filteredVals = new LinkedHashMap<>((Map<String, Object>) pr.getOrDefault("values", Map.of()));
                                filteredVals.keySet().retainAll(editableCodes);
                                Map<String, Object> stageRow = new LinkedHashMap<>();
                                stageRow.put("values", filteredVals);
                                String op;
                                if (rk != null && existingRecKeys.contains(rk) && seenRecKeys.add(rk)) {
                                    stageRow.put("recordKey", rk);
                                    op = "UPDATE";
                                    blkUpd++;
                                } else {
                                    rk = null;
                                    op = "INSERT";
                                    blkIns++;
                                }
                                String pJson = JsonUtils.toJson(stageRow);
                                String pHash = JsonUtils.sha256(pJson);
                                stageHashes.add(pHash);
                                stageBatchArgs.add(new Object[]{
                                        idGenerator.nextId(), execGid, seqNo++, "DELTA", relUnitGid, bk, rk, op,
                                        pJson, pHash, now, user, now, user
                                });
                            }
                            for (String oldRk : existingRecKeys) {
                                if (!seenRecKeys.contains(oldRk)) {
                                    String pJson = JsonUtils.toJson(Map.of("recordKey", oldRk));
                                    String pHash = JsonUtils.sha256(pJson);
                                    stageHashes.add(pHash);
                                    stageBatchArgs.add(new Object[]{
                                            idGenerator.nextId(), execGid, seqNo++, "DELTA", relUnitGid, bk, oldRk, "DELETE",
                                            pJson, pHash, now, user, now, user
                                    });
                                    blkDel++;
                                }
                            }
                        }
                    }
                    }
                }

                totalInsert += blkIns;
                totalUpdate += blkUpd;
                totalDelete += blkDel;
                blockSummaries.add(Map.of(
                        "blockKey", bk,
                        "tableType", tableType,
                        "rowCount", parsedRows.size(),
                        "insertCount", blkIns,
                        "updateCount", blkUpd,
                        "deleteCount", blkDel
                ));
            }

            String stageHash = JsonUtils.sha256(stageHashes);
            Map<String, Object> ctxPayload = new LinkedHashMap<>();
            ctxPayload.put("periodKey", periodKey);
            ctxPayload.put("detailImportMode", effDetailMode);
            ctxPayload.put("keyFields", cleanKeyFields);
            ctxPayload.put("expectedDataRev", ctx.getDataRev());
            ctxPayload.put("expectedBindingRev", ctx.getBindingRev());
            ctxPayload.put("totalRows", totalRows);
            ctxPayload.put("blocks", blockSummaries);
            if (targetBlockKey != null) ctxPayload.put("targetBlockKey", targetBlockKey);
            if (multiOrgUpdateOnly) {
                ctxPayload.put("multiOrgUpdateOnly", true);
                ctxPayload.put("unitExpectations", unitExpectations);
            }

            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_EXECUTION (EXEC_GID, TASK_GID, REL_UNIT_GID, EXEC_KIND, REQUEST_ID, REQUEST_HASH, " +
                    "EXEC_STATE, EXPECTED_CONTEXT_JSON, RUN_CONFIG_JSON, STAGE_HASH, EXPIRES_AT, RESULT_JSON, PERIOD_KEY, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, 'IMPORT', ?, ?, 'PREVIEWED', ?, '{}', ?, ?, ?, ?, ?, ?, ?, ?)",
                    execGid, ctx.getTaskGid(), relUnitGid, "IMP_" + execGid, JsonUtils.sha256(ctxPayload),
                    JsonUtils.toJson(ctxPayload), stageHash, expiresAt,
                    JsonUtils.toJson(Map.of("totalRows", totalRows, "insertCount", totalInsert,
                            "updateCount", totalUpdate, "deleteCount", totalDelete, "unchangedCount", totalUnchanged,
                            "detailImportMode", effDetailMode, "multiOrgUpdateOnly", multiOrgUpdateOnly)),
                    periodKey, now, user, now, user);

            if (!stageBatchArgs.isEmpty()) {
                jdbcTemplate.batchUpdate(
                        "INSERT INTO OOS_PC_RPT_EXEC_STAGE (STAGE_GID, EXEC_GID, SEQ_NO, STAGE_KIND, TARGET_REL_UNIT_GID, " +
                        "BLOCK_KEY, RECORD_KEY, OPERATION, PAYLOAD_JSON, PAYLOAD_HASH, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        stageBatchArgs);
            }

            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("execGid", execGid);
            resp.put("relUnitGid", relUnitGid);
            resp.put("periodKey", periodKey);
            resp.put("detailImportMode", effDetailMode);
            resp.put("keyFields", cleanKeyFields);
            resp.put("multiOrgUpdateOnly", multiOrgUpdateOnly);
            resp.put("totalRows", totalRows);
            resp.put("insertCount", totalInsert);
            resp.put("updateCount", totalUpdate);
            resp.put("deleteCount", totalDelete);
            resp.put("unchangedCount", totalUnchanged);
            if (multiOrgUpdateOnly) {
                resp.put("affectedUnitCount", affectedUnits.size());
                resp.put("affectedUnits", affectedUnits);
            }
            if (!clearedFields.isEmpty()) resp.put("clearedFields", clearedFields);
            if (!ignoredFields.isEmpty()) resp.put("ignoredFields", ignoredFields);
            resp.put("blocks", blockSummaries);
            return resp;
        } catch (BizException be) {
            throw be;
        } catch (Exception e) {
            throw new BizException("IMPORT_FAILED", "解析标准 Excel 失败: " + e.getMessage());
        }
    }

    private String buildCompositeBizKey(Map<String, Object> values, List<String> keyFields) {
        if (values == null || keyFields.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keyFields.size(); i++) {
            Object v = values.get(keyFields.get(i));
            if (v == null || v.toString().trim().isEmpty()) {
                return null;
            }
            if (i > 0) sb.append("||");
            sb.append(v.toString().trim());
        }
        return sb.toString();
    }

    /**
     * 确认提交标准 Excel 回导，按预检目标锁定全部涉改实例后原子生效。
     */
    // @feature excel-io @rule AT20
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> commitImport(Long execGid) {
        // 多单位只授权主表还不够，预检记录中的每个实际写入目标都必须在当前用户管辖内。
        List<Map<String, Object>> targets = jdbcTemplate.queryForList("""
                SELECT EXEC_KIND, REL_UNIT_GID, EXPECTED_CONTEXT_JSON FROM OOS_PC_RPT_EXECUTION WHERE EXEC_GID = ?
                """, execGid);
        if (targets.isEmpty()) throw new BizException("NOT_FOUND", "导入预检记录不存在: " + execGid);
        Map<String, Object> target = targets.get(0);
        if (!"IMPORT".equals(target.get("EXEC_KIND"))) {
            throw new BizException("CONTEXT_MISMATCH", "执行记录类型不是 Excel 导入: " + target.get("EXEC_KIND"));
        }
        long relUnitGid = ((Number) target.get("REL_UNIT_GID")).longValue();
        Map<String, Object> payload = JsonUtils.parseMap(target.get("EXPECTED_CONTEXT_JSON"));
        boolean multiOrgUpdateOnly = Boolean.TRUE.equals(payload.get("multiOrgUpdateOnly"));
        Map<String, Map<String, Object>> unitExps = multiOrgUpdateOnly
                ? (Map<String, Map<String, Object>>) payload.getOrDefault("unitExpectations", Map.of())
                : Map.of(String.valueOf(relUnitGid), payload);
        Set<Long> readableIds = new TreeSet<>();
        readableIds.add(relUnitGid);
        for (String id : unitExps.keySet()) readableIds.add(Long.parseLong(id));
        var readable = instances.lockReadable(readableIds, true, "REPORT_FILL");
        List<Map<String, Object>> lockedRows = jdbcTemplate.queryForList("""
                SELECT * FROM OOS_PC_RPT_EXECUTION
                 WHERE EXEC_GID = ? AND REL_UNIT_GID = ? AND EXEC_KIND = 'IMPORT' FOR UPDATE
                """, execGid, relUnitGid);
        if (lockedRows.isEmpty() || !Objects.equals(target.get("EXPECTED_CONTEXT_JSON"), lockedRows.get(0).get("EXPECTED_CONTEXT_JSON"))) {
            throw new BizException("CONTEXT_MISMATCH", "导入预检范围已变更，请重新预检");
        }
        Map<String, Object> exec = lockedRows.get(0);
        if ("COMMITTED".equals(exec.get("EXEC_STATE"))) {
            return Map.of("execGid", execGid, "status", "COMMITTED", "idempotent", true);
        }
        if (exec.get("EXPIRES_AT") instanceof Timestamp ts && ts.toInstant().isBefore(Instant.now())) {
            throw new BizException("PREVIEW_EXPIRED", "导入预检已过期，请重新上传文件预检");
        }

        String periodKey = String.valueOf(payload.get("periodKey"));
        String detailMode = String.valueOf(payload.get("detailImportMode"));
        Map<Long, Integer> dataRevs = new HashMap<>();
        Map<Long, Integer> bindingRevs = new HashMap<>();
        unitExps.forEach((id, expectation) -> {
            long unitId = Long.parseLong(id);
            dataRevs.put(unitId, ((Number) expectation.get("expectedDataRev")).intValue());
            bindingRevs.put(unitId, ((Number) expectation.get("expectedBindingRev")).intValue());
        });
        var writable = instances.lockWritable("REPORT_FILL", ChangeOrigin.EXCEL_IMPORT, dataRevs, bindingRevs);
        var ctx = readable.get(relUnitGid);
        Map<String, Map<String, Object>> tmplBlockByKey = templateBlocksByKey(templateService.getVersionDetail(ctx.tmplVersionGid()));
        Set<String> importBlocks = validateImportBlocks(tmplBlockByKey,
                (List<Map<String, Object>>) payload.get("blocks"), (String) payload.get("targetBlockKey"), detailMode);
        if (multiOrgUpdateOnly) {
            String targetBk = (String) payload.get("targetBlockKey");
            if (targetBk == null || "DISABLED".equals(resolveExcelImportPolicy(requireFillBlock(tmplBlockByKey, targetBk)))) {
                throw new BizException("VALIDATION_ERROR", "当前明细块策略已变更，不再支持多单位覆盖更新回导");
            }
        }

        // 读取暂存行并复核 STAGE_HASH 完整性
        List<Map<String, Object>> stageRows = jdbcTemplate.queryForList(
                "SELECT TARGET_REL_UNIT_GID, BLOCK_KEY, RECORD_KEY, OPERATION, PAYLOAD_JSON, PAYLOAD_HASH " +
                "FROM OOS_PC_RPT_EXEC_STAGE WHERE EXEC_GID = ? ORDER BY SEQ_NO", execGid);
        List<String> actualHashes = stageRows.stream().map(r -> String.valueOf(r.get("PAYLOAD_HASH"))).toList();
        String expectedStageHash = exec.get("STAGE_HASH") != null ? exec.get("STAGE_HASH").toString() : null;
        if (expectedStageHash != null && !expectedStageHash.equals(JsonUtils.sha256(actualHashes))) {
            throw new BizException("STAGE_CORRUPTED", "导入暂存数据完整性校验失败，请重新上传预检");
        }

        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        // 原子 CAS 锁定执行状态，防止并发重复提交
        int locked = jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_EXECUTION SET EXEC_STATE = 'COMMITTED', LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE EXEC_GID = ? AND EXEC_STATE = 'PREVIEWED'",
                now, user, execGid);
        if (locked == 0) {
            throw new BizException("REV_CONFLICT", "导入任务状态已变更或已提交，请刷新查看", null, true);
        }

        int totalUpserted = 0;
        int totalDeleted = 0;
        if (multiOrgUpdateOnly) {
            Map<Long, Map<String, List<Map<String, Object>>>> upsertByUnitAndBlock = new TreeMap<>();
            for (Map<String, Object> sr : stageRows) {
                long targetUnitGid = ((Number) sr.get("TARGET_REL_UNIT_GID")).longValue();
                String bk = String.valueOf(sr.get("BLOCK_KEY"));
                if (!writable.containsKey(targetUnitGid) || !importBlocks.contains(bk)) {
                    throw new BizException("STAGE_CORRUPTED", "导入暂存数据超出预检范围，请重新上传预检");
                }
                Map<String, Object> pMap = JsonUtils.parseMap(sr.get("PAYLOAD_JSON"));
                upsertByUnitAndBlock
                        .computeIfAbsent(targetUnitGid, k -> new TreeMap<>())
                        .computeIfAbsent(bk, k -> new ArrayList<>())
                        .add(pMap);
            }
            for (Map.Entry<Long, Map<String, List<Map<String, Object>>>> uEntry : upsertByUnitAndBlock.entrySet()) {
                long targetUnitGid = uEntry.getKey();
                int unitUpserted = 0;
                int inTxDataRev = writable.get(targetUnitGid).dataRev();
                for (Map.Entry<String, List<Map<String, Object>>> bEntry : uEntry.getValue().entrySet()) {
                    Map<String, Object> res = fillService.saveGeneratedBlockData(targetUnitGid, bEntry.getKey(), Map.of(
                            "periodKey", periodKey,
                            "expectedDataRev", inTxDataRev,
                            "expectedBindingRev", bindingRevs.get(targetUnitGid),
                            "rows", bEntry.getValue(),
                            "deleteRecordKeys", List.of()
                    ));
                    inTxDataRev = ((Number) res.get("dataRev")).intValue();
                    unitUpserted += ((Number) res.get("upsertedCount")).intValue();
                }
                totalUpserted += unitUpserted;
                auditLogService.record(ctx.taskGid(), targetUnitGid, execGid, "EXCEL_IMPORT", String.valueOf(execGid),
                        null, null, null,
                        Map.of("detailImportMode", detailMode, "multiOrgUpdateOnly", true, "totalUpserted", unitUpserted),
                        "多单位覆盖更新Excel回导提交", periodKey);
            }
            return Map.of("execGid", execGid, "status", "COMMITTED",
                    "totalUpserted", totalUpserted, "totalDeleted", 0,
                    "affectedUnitCount", upsertByUnitAndBlock.size(),
                    "dataRev", writeGuard.loadContext(relUnitGid).getDataRev());
        }

        Map<String, List<Map<String, Object>>> upsertByBlock = new LinkedHashMap<>();
        Map<String, List<String>> deleteByBlock = new LinkedHashMap<>();
        for (Map<String, Object> sr : stageRows) {
            String bk = String.valueOf(sr.get("BLOCK_KEY"));
            if (!importBlocks.contains(bk)) {
                throw new BizException("STAGE_CORRUPTED", "导入暂存数据超出预检范围，请重新上传预检");
            }
            String op = String.valueOf(sr.get("OPERATION"));
            Map<String, Object> pMap = JsonUtils.parseMap(sr.get("PAYLOAD_JSON"));
            if ("DELETE".equals(op)) {
                String delKey = sr.get("RECORD_KEY") != null ? sr.get("RECORD_KEY").toString()
                        : (pMap.get("recordKey") != null ? pMap.get("recordKey").toString() : null);
                if (delKey != null && !delKey.isBlank()) {
                    deleteByBlock.computeIfAbsent(bk, k -> new ArrayList<>()).add(delKey);
                }
            } else {
                upsertByBlock.computeIfAbsent(bk, k -> new ArrayList<>()).add(pMap);
            }
        }

        Set<String> allBlocks = new TreeSet<>();
        allBlocks.addAll(upsertByBlock.keySet());
        allBlocks.addAll(deleteByBlock.keySet());

        // 预检修订只用于首块。无变化块不抬升修订，后续块使用上一次实际返回值。
        int inTxDataRev = writable.get(relUnitGid).dataRev();
        for (String bk : allBlocks) {
            List<Map<String, Object>> rows = upsertByBlock.getOrDefault(bk, List.of());
            List<String> deleteKeys = deleteByBlock.getOrDefault(bk, List.of());
            if (!rows.isEmpty() || !deleteKeys.isEmpty()) {
                Map<String, Object> res = fillService.saveGeneratedBlockData(relUnitGid, bk, Map.of(
                        "periodKey", periodKey,
                        "expectedDataRev", inTxDataRev,
                        "expectedBindingRev", bindingRevs.get(relUnitGid),
                        "rows", rows,
                        "deleteRecordKeys", deleteKeys
                ));
                inTxDataRev = ((Number) res.get("dataRev")).intValue();
                totalUpserted += ((Number) res.get("upsertedCount")).intValue();
                totalDeleted += ((Number) res.get("deletedCount")).intValue();
            }
        }

        auditLogService.record(ctx.taskGid(), relUnitGid, execGid, "EXCEL_IMPORT", String.valueOf(execGid),
                null, null, null,
                Map.of("detailImportMode", detailMode, "totalUpserted", totalUpserted, "totalDeleted", totalDeleted),
                "标准Excel回导提交", periodKey);
        return Map.of("execGid", execGid, "status", "COMMITTED",
                "totalUpserted", totalUpserted, "totalDeleted", totalDeleted,
                "dataRev", inTxDataRev);
    }

    private void writeTypedCell(Workbook wb, Cell cell, Map<String, Object> field, Map<String, Object> item, Object rawVal,
                                boolean applyDisplayFormat, CellStyle textStyle, CellStyle rawNumStyle,
                                Map<String, CellStyle> styleCache) {
        Map<String, Object> cellCfg = MaterialFillService.cellConfigOf(field, item);
        String kind = cellCfg.get("kind") != null && !cellCfg.get("kind").toString().isBlank()
                ? cellCfg.get("kind").toString()
                : String.valueOf(field.getOrDefault("defaultPurpose", "INPUT"));
        if (rawVal == null || rawVal.toString().isBlank()) {
            if ("FIXED_TEXT".equals(kind)) {
                Object defVal = cellCfg.containsKey("defaultValue") ? cellCfg.get("defaultValue") : field.get("defaultValue");
                if (defVal != null && !defVal.toString().isBlank()) {
                    cell.setCellValue(defVal.toString());
                }
            }
            cell.setCellStyle(textStyle);
            return;
        }
        String dt = MaterialFillService.cellDataType(field, item);
        if ("NUMBER".equals(dt) && !"FIXED_TEXT".equals(kind)) {
            BigDecimal bd = null;
            try {
                bd = DecimalUtils.parse(rawVal);
            } catch (NumberFormatException ignored) {
                // 非数值文本回退按字符串写出，避免导出崩溃
            }
            if (bd != null) {
                // 超过 15 位有效数字按文本无损导出；原版式(可回导)导出保持原值不做显示格式转换；展示版与查询表按单元格/字段显示格式与小数位渲染
                if (bd.precision() > 15) {
                    cell.setCellValue(bd.toPlainString());
                    cell.setCellStyle(textStyle);
                } else {
                    cell.setCellValue(bd.doubleValue());
                    if (!applyDisplayFormat) {
                        cell.setCellStyle(rawNumStyle);
                    } else {
                        String dispFmt = cellCfg.get("displayFormat") != null && !cellCfg.get("displayFormat").toString().isBlank()
                                ? cellCfg.get("displayFormat").toString()
                                : String.valueOf(field.getOrDefault("displayFormat", "PLAIN"));
                        int scale = resolveDisplayScale(cellCfg, field);
                        cell.setCellStyle(resolveNumericStyle(wb, styleCache, dispFmt, scale));
                    }
                }
                return;
            }
        }
        String textVal = rawVal.toString();
        // 展示版与查询导出防 Excel 公式注入（CWE-1236）：危险引导符前加单引号转义；标准可回导版保持原值以保证无损回导
        if (applyDisplayFormat && isPotentialFormulaText(textVal)) {
            textVal = "'" + textVal;
        }
        cell.setCellValue(textVal);
        cell.setCellStyle(textStyle);
    }

    private static boolean isPotentialFormulaText(String text) {
        if (text == null || text.isEmpty()) return false;
        char first = text.charAt(0);
        return first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r';
    }

    private int resolveDisplayScale(Map<String, Object> cellCfg, Map<String, Object> field) {
        Object raw = cellCfg.get("displayScale");
        if (raw == null || raw.toString().isBlank()) {
            raw = field.get("displayScale");
        }
        if (raw != null && !raw.toString().isBlank()) {
            try {
                int sc = Integer.parseInt(raw.toString().trim());
                return Math.max(0, Math.min(sc, 6));
            } catch (NumberFormatException ignored) {
                // fallback
            }
        }
        return 2;
    }

    private CellStyle resolveNumericStyle(Workbook wb, Map<String, CellStyle> cache, String dispFmt, int scale) {
        String fmtKey = (dispFmt == null ? "PLAIN" : dispFmt.toUpperCase()) + ":" + scale;
        return cache.computeIfAbsent(fmtKey, k -> {
            String dec = scale > 0 ? "." + "0".repeat(scale) : "";
            String excelPattern = switch (dispFmt == null ? "PLAIN" : dispFmt.toUpperCase()) {
                case "PERCENT" -> "0" + dec + "%";
                case "THOUSANDS" -> "#,##0" + dec;
                default -> "0" + dec;
            };
            return createDataStyle(wb, excelPattern);
        });
    }

    private Object readTypedCell(Cell cell, String dataType) {
        if (cell == null || cell.getCellType() == CellType.BLANK) return null;
        if ("NUMBER".equals(dataType)) {
            if (cell.getCellType() == CellType.NUMERIC) {
                return DecimalUtils.toCanonicalString(BigDecimal.valueOf(cell.getNumericCellValue()));
            }
            if (cell.getCellType() == CellType.FORMULA && cell.getCachedFormulaResultType() == CellType.NUMERIC) {
                return DecimalUtils.toCanonicalString(BigDecimal.valueOf(cell.getNumericCellValue()));
            }
            String s = readCellAsString(cell).trim().replace(",", "").replace("￥", "").replace("¥", "").replace(" ", "");
            if (s.isEmpty()) return null;
            if (s.endsWith("%")) {
                return DecimalUtils.toCanonicalString(new BigDecimal(s.substring(0, s.length() - 1)).divide(BigDecimal.valueOf(100)));
            }
            return DecimalUtils.toCanonicalString(new BigDecimal(s));
        }
        if ("DATE".equals(dataType)) {
            if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
                java.time.LocalDate ld = cell.getLocalDateTimeCellValue().toLocalDate();
                return ld.toString();
            }
            String s = readCellAsString(cell).trim();
            return s.isBlank() ? null : s;
        }
        if ("BOOLEAN".equals(dataType)) {
            if (cell.getCellType() == CellType.BOOLEAN) return cell.getBooleanCellValue();
            if (cell.getCellType() == CellType.FORMULA && cell.getCachedFormulaResultType() == CellType.BOOLEAN) {
                return cell.getBooleanCellValue();
            }
            String s = readCellAsString(cell).trim();
            return "true".equalsIgnoreCase(s) || "是".equals(s) || "1".equals(s);
        }
        String s = readCellAsString(cell);
        return s.isBlank() ? null : s;
    }

    private String readCellAsString(Cell cell) {
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> {
                if (DateUtil.isCellDateFormatted(cell)) {
                    yield cell.getLocalDateTimeCellValue().toLocalDate().toString();
                }
                yield DecimalUtils.toCanonicalString(BigDecimal.valueOf(cell.getNumericCellValue()));
            }
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            case FORMULA -> switch (cell.getCachedFormulaResultType()) {
                case NUMERIC -> DecimalUtils.toCanonicalString(BigDecimal.valueOf(cell.getNumericCellValue()));
                case STRING -> cell.getRichStringCellValue().getString();
                case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
                default -> "";
            };
            default -> "";
        };
    }

    private CellStyle createTitleStyle(Workbook wb) {
        CellStyle s = wb.createCellStyle();
        Font f = wb.createFont();
        f.setBold(true);
        f.setFontHeightInPoints((short) 14);
        s.setFont(f);
        s.setAlignment(HorizontalAlignment.CENTER);
        s.setVerticalAlignment(VerticalAlignment.CENTER);
        return s;
    }

    private CellStyle createInstructionStyle(Workbook wb) {
        CellStyle s = wb.createCellStyle();
        s.setWrapText(true);
        s.setAlignment(HorizontalAlignment.LEFT);
        s.setVerticalAlignment(VerticalAlignment.CENTER);
        return s;
    }

    private CellStyle createHeaderStyle(Workbook wb) {
        CellStyle s = wb.createCellStyle();
        Font f = wb.createFont();
        f.setBold(true);
        s.setFont(f);
        s.setAlignment(HorizontalAlignment.CENTER);
        s.setVerticalAlignment(VerticalAlignment.CENTER);
        s.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        s.setBorderTop(BorderStyle.THIN);
        s.setBorderBottom(BorderStyle.THIN);
        s.setBorderLeft(BorderStyle.THIN);
        s.setBorderRight(BorderStyle.THIN);
        return s;
    }

    private CellStyle createDataStyle(Workbook wb, String format) {
        CellStyle s = wb.createCellStyle();
        s.setBorderTop(BorderStyle.THIN);
        s.setBorderBottom(BorderStyle.THIN);
        s.setBorderLeft(BorderStyle.THIN);
        s.setBorderRight(BorderStyle.THIN);
        if (format != null) {
            s.setDataFormat(wb.createDataFormat().getFormat(format));
        }
        return s;
    }

    private String sanitizeSheetName(String name) {
        String s = name.replaceAll("[\\\\/?*\\[\\]:]", "_");
        return s.length() > 30 ? s.substring(0, 30) : s;
    }
}
