package com.pipeline.report.module.excel.infra;

import com.pipeline.report.engine.grid.DynamicHeaderExportResolver;
import com.pipeline.report.engine.grid.HeaderAssembler;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.util.*;
import javax.xml.namespace.QName;

import static com.pipeline.report.module.excel.domain.ExcelBlockRules.editableFieldCodes;
import static com.pipeline.report.module.excel.domain.ExcelRowFingerprint.editableRowHash;
import static com.pipeline.report.module.excel.infra.ExcelCellWriter.*;

/** 标准版与展示版共用同一物理布局，保证表头、打印区和隐藏列使用同一列序。 */
final class MaterialSheetRenderer {
    private MaterialSheetRenderer() {}

    /** CR-012：导出序号列的合成字段标识（不入模板字段、不影响标准回导列索引）。 */
    private static final String ROW_NO_FIELD_KEY = "__ROW_NO__";
    private static final String ROW_NO_FIELD_NAME = "序号";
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
        int perCol = Math.max(1, (textDisplayWidth(String.valueOf(value)) + colSpan - 1) / colSpan);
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
            lines += Math.max(1, (textDisplayWidth(segment) + width - 1) / width);
        }
        return Math.max(1, lines);
    }

    // @feature excel-io @rule AT19
    /** 合并文本换行所需行高：按可用宽度估行，留安全边距并限制在 Excel 允许范围（<=400 磅）内。 */
    private static int estimateWrappedHeight(String text, int availUnits, int maxPoints) {
        int height = estimateMergedLines(text, availUnits) * 16 + 6;
        return Math.min(maxPoints, Math.max(20, height));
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
        // 直接写入 OOXML 英寸十进制属性，避免 POI 页边距 API 的浮点转换。
        var worksheet = ((SXSSFWorkbook) wb).getXSSFWorkbook().getSheetAt(wb.getSheetIndex(sheet)).getCTWorksheet();
        var margins = worksheet.isSetPageMargins() ? worksheet.getPageMargins() : worksheet.addNewPageMargins();
        try (var cursor = margins.newCursor()) {
            for (String side : List.of("left", "right")) cursor.setAttributeText(new QName(side), "0.3");
            for (String side : List.of("top", "bottom")) cursor.setAttributeText(new QName(side), "0.5");
            for (String side : List.of("header", "footer")) cursor.setAttributeText(new QName(side), "0.2");
        }
    }

    // @feature excel-io @rule AT19
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> renderMaterialSheet(Sheet sheet, ExportSheet data, boolean presentation,
            boolean multiOrg, boolean singleBlock, boolean blankTemplate, boolean multiOrgUpdateOnlyReimportable, int[] seqNo) {
        var tmplDef = data.template();
        var blocks = data.blocks();
        long relUnitGid = data.context().relUnitGid();
        Workbook wb = sheet.getWorkbook();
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
            List<Map<String, Object>> dataRows = data.rows().apply(block);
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
                subRow.setHeightInPoints(estimateWrappedHeight(subTitle, subAvailUnits, 120));
            }

            // 多层表头组装（仅针对 exportable=true 的列重新计算 startIndex 与 colSpan，满足 AT27）
            HeaderAssembler.AssembledHeader header = HeaderAssembler.assemble(exportFields, true);
            int headerStartRow = rowCursor;
            for (List<HeaderAssembler.HeaderGroup> level : header.groupLevels()) {
                Row hRow = sheet.createRow(rowCursor++);
                if (wholeTableLayout) hRow.setHeightInPoints(30);
                for (int c = 0; c < colCount; c++) {
                    Cell cell = hRow.createCell(c);
                    cell.setCellStyle(wholeTableLayout ? headerWrapStyle : headerStyle);
                    if (presentation && hRow.getRowNum() == headerStartRow && c < exportFields.size()
                            && HeaderAssembler.parseHeaderPath(exportFields.get(c).get("headerPath")).isEmpty()) {
                        cell.setCellValue(header.leafTitles().get(c));
                        // @feature excel-io @rule AT19 CR-023 序号列按叶标题测宽，保持紧凑
                        if (wholeTableLayout) trackColumnWidth(widthHint, c, header.leafTitles().get(c));
                    }
                }
                for (HeaderAssembler.HeaderGroup grp : level) {
                    Cell cell = hRow.getCell(grp.startIndex());
                    cell.setCellValue(grp.caption());
                    // @feature excel-io @rule AT19 CR-023 合并组头按跨列分摊，避免长标题压在首列
                    if (wholeTableLayout) trackGroupHeaderWidth(widthHint, grp.startIndex(), grp.colSpan(), grp.caption());
                    if (grp.colSpan() > 1) {
                        sheet.addMergedRegion(new CellRangeAddress(
                                hRow.getRowNum(), hRow.getRowNum(),
                                grp.startIndex(), grp.startIndex() + grp.colSpan() - 1));
                    }
                }
            }
            Row leafRow = sheet.createRow(rowCursor++);
            if (wholeTableLayout) leafRow.setHeightInPoints(30);
            for (int c = 0; c < exportFields.size(); c++) {
                Cell cell = leafRow.createCell(c);
                cell.setCellStyle(wholeTableLayout ? headerWrapStyle : headerStyle);
                if (presentation && headerStartRow < leafRow.getRowNum()
                        && HeaderAssembler.parseHeaderPath(exportFields.get(c).get("headerPath")).isEmpty()) {
                    sheet.addMergedRegion(new CellRangeAddress(headerStartRow, leafRow.getRowNum(), c, c));
                } else {
                    String leafTitle = header.leafTitles().get(c);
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
                        writeTypedCell(wb, noCell, f, null, ++seqNo[0], false, textStyle, textStyle, styleCache);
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
                    instrRow.setHeightInPoints(estimateWrappedHeight(fullInstr, availUnits, 400));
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
}
