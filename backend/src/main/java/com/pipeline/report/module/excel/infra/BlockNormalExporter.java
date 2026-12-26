package com.pipeline.report.module.excel.infra;

import com.pipeline.report.engine.grid.BlockDisplayPolicy;
import com.pipeline.report.engine.grid.HeaderAssembler;
import static com.pipeline.report.engine.grid.ReportCsv.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static com.pipeline.report.module.excel.infra.ExcelCellWriter.*;

/**
 * 统一的数据块普通导出器（Excel / CSV，覆盖 DIMENSION / ENTITY / DTL_JSON / QUERY，CR-026）。
 *
 * <p>严格所见即所得：列顺序固定为「序号（如开启）→ 填报单位（如开启）→ 可见业务字段（visible!=false）」；
 * 不输出隐藏字段、操作列、勾选框或内部技术列；不生成可回导身份（普通文件一律禁止回导）。</p>
 */
// @feature excel-io @rule AT97 @rule AT98 @rule AT99 @rule AT103 @rule AT104 @rule AT105
@Component
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class BlockNormalExporter {

    public record NormalExportInput(
            String title,
            Map<String, Object> block,
            List<Map<String, Object>> rows,
            int selectedOrgCount,
            int rowNoStart,
            Map<String, Map<String, String>> enumLookup
    ) {
    }

    /**
     * 生成数据块普通 Excel（保留多级表头合并、千分位/百分比/日期/枚举/布尔/长编码无损与防公式注入，标记 reimportable=false）。
     */
    @SuppressWarnings("unchecked")
    public byte[] exportExcel(NormalExportInput input) {
        Map<String, Object> block = input.block();
        Map<String, Object> reportInfo = BlockDisplayPolicy.reportInfo(block);
        List<Map<String, Object>> visibleFields = BlockDisplayPolicy.visibleFields(block);
        boolean showRowNo = BlockDisplayPolicy.shouldShowRowNo(block);
        boolean showOrgCol = BlockDisplayPolicy.shouldDisplayReportingOrgColumn(block, input.selectedOrgCount());
        int prefixCols = (showRowNo ? 1 : 0) + (showOrgCol ? 1 : 0);
        int colCount = Math.max(prefixCols + visibleFields.size(), 1);
        Map<String, Map<String, String>> enumLookup = input.enumLookup() == null ? Map.of() : input.enumLookup();
        Map<String, Map<String, Object>> itemByKey = buildItemMap(block);

        return writeExport("生成数据块普通 Excel 失败", wb -> {
            String sheetTitle = input.title() != null && !input.title().isBlank()
                    ? input.title() : String.valueOf(block.getOrDefault("blockName", "数据导出"));
            Sheet sheet = wb.createSheet(uniqueSheetName(wb, sanitizeSheetName(sheetTitle)));

            CellStyle titleStyle = createTitleStyle(wb);
            CellStyle headerStyle = createHeaderStyle(wb);
            headerStyle.setWrapText(true);
            CellStyle textStyle = createDataStyle(wb, null);
            CellStyle rawNumStyle = createDataStyle(wb, "General");
            CellStyle intStyle = createDataStyle(wb, "0");
            CellStyle instrStyle = createInstructionStyle(wb);
            Map<String, CellStyle> styleCache = new HashMap<>();

            int rowCursor = 0;

            // 总标题
            Row topRow = sheet.createRow(rowCursor++);
            Cell topCell = topRow.createCell(0);
            topCell.setCellValue(sheetTitle);
            topCell.setCellStyle(titleStyle);
            if (colCount > 1) {
                sheet.addMergedRegion(new CellRangeAddress(0, 0, 0, colCount - 1));
            }

            // 子标题 + 计量单位（单列时计量单位放在右侧 col 1，防止单列模板丢计量单位）
            String subTitle = String.valueOf(reportInfo.getOrDefault("title", block.getOrDefault("blockName", sheetTitle)));
            String unitInfo = String.valueOf(reportInfo.getOrDefault("unitInfo", ""));
            Row subRow = sheet.createRow(rowCursor++);
            subRow.createCell(0).setCellValue(subTitle);
            if (!unitInfo.isBlank()) {
                int unitCol = colCount > 1 ? colCount - 1 : 1;
                subRow.createCell(unitCol).setCellValue(unitInfo);
            }

            // 按可见字段重建多级表头
            HeaderAssembler.AssembledHeader header = HeaderAssembler.assemble(visibleFields, false);
            int headerStartRow = rowCursor;
            List<List<HeaderAssembler.HeaderGroup>> groupLevels = header.groupLevels();
            for (List<HeaderAssembler.HeaderGroup> level : groupLevels) {
                Row hRow = sheet.createRow(rowCursor++);
                for (int c = 0; c < colCount; c++) {
                    hRow.createCell(c).setCellStyle(headerStyle);
                }
                int pCol = 0;
                if (showRowNo) hRow.getCell(pCol++).setCellValue("序号");
                if (showOrgCol) hRow.getCell(pCol).setCellValue("填报单位");
                for (HeaderAssembler.HeaderGroup grp : level) {
                    int startCol = grp.startIndex() + prefixCols;
                    Cell cell = hRow.getCell(startCol);
                    cell.setCellValue(grp.caption());
                    if (grp.colSpan() > 1) {
                        sheet.addMergedRegion(new CellRangeAddress(
                                hRow.getRowNum(), hRow.getRowNum(),
                                startCol, startCol + grp.colSpan() - 1));
                    }
                }
            }

            Row leafRow = sheet.createRow(rowCursor++);
            int leafRowNum = leafRow.getRowNum();
            int pCol = 0;
            if (showRowNo) {
                Cell seqHeader = leafRow.createCell(pCol);
                seqHeader.setCellValue("序号");
                seqHeader.setCellStyle(headerStyle);
                if (leafRowNum > headerStartRow) {
                    sheet.addMergedRegion(new CellRangeAddress(headerStartRow, leafRowNum, pCol, pCol));
                }
                pCol++;
            }
            if (showOrgCol) {
                Cell orgHeader = leafRow.createCell(pCol);
                orgHeader.setCellValue("填报单位");
                orgHeader.setCellStyle(headerStyle);
                if (leafRowNum > headerStartRow) {
                    sheet.addMergedRegion(new CellRangeAddress(headerStartRow, leafRowNum, pCol, pCol));
                }
                pCol++;
            }
            for (int c = 0; c < visibleFields.size(); c++) {
                Map<String, Object> f = visibleFields.get(c);
                int colIdx = c + prefixCols;
                Cell cell = leafRow.createCell(colIdx);
                cell.setCellValue(String.valueOf(f.getOrDefault("fieldName", f.get("fieldCode"))));
                cell.setCellStyle(headerStyle);
                if (leafRowNum > headerStartRow && HeaderAssembler.parseHeaderPath(f.get("headerPath")).isEmpty()) {
                    // 无上层分组路径的业务列纵向合并全部表头行
                    sheet.getRow(headerStartRow).getCell(colIdx).setCellValue(
                            String.valueOf(f.getOrDefault("fieldName", f.get("fieldCode"))));
                    sheet.addMergedRegion(new CellRangeAddress(headerStartRow, leafRowNum, colIdx, colIdx));
                }
            }

            // 写入业务数据行
            Map<String, Object> rowNoField = Map.of("fieldCode", "__ROW_NO__", "dataType", "NUMBER",
                    "displayFormat", "PLAIN", "displayScale", 0);
            int seq = Math.max(1, input.rowNoStart());
            for (Map<String, Object> row : input.rows()) {
                Row xRow = sheet.createRow(rowCursor++);
                int c = 0;
                if (showRowNo) {
                    Cell sc = xRow.createCell(c++);
                    writeTypedCell(wb, sc, rowNoField, null, seq++, true, textStyle, rawNumStyle, styleCache, Map.of());
                }
                if (showOrgCol) {
                    Cell oc = xRow.createCell(c++);
                    String compName = Objects.toString(row.get("sourceCompName"), "");
                    oc.setCellValue(compName);
                    oc.setCellStyle(textStyle);
                }
                Map<String, Object> values = extractValues(row);
                Map<String, Object> item = resolveDimItem(row, itemByKey);
                for (Map<String, Object> f : visibleFields) {
                    Object val = resolveCellRawValue(row, values, f);
                    writeTypedCell(wb, xRow.createCell(c++), f, item, val, true, textStyle, rawNumStyle, styleCache, enumLookup);
                }
            }

            // 底部填报说明
            String instr = String.valueOf(reportInfo.getOrDefault("instructions", ""));
            if (!instr.isBlank()) {
                Row instrRow = sheet.createRow(rowCursor++);
                Cell ic = instrRow.createCell(0);
                ic.setCellValue("说明：" + instr);
                ic.setCellStyle(instrStyle);
            }

            for (int c = 0; c < colCount; c++) {
                int widthChars = (showRowNo && c == 0) ? 10 : 18;
                sheet.setColumnWidth(c, widthChars * 256);
            }

            // 明确标记为不可回导普通导出文件（防止误用于标准回导）
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("format", "PIPELINE_BLOCK_EXPORT_V1");
            meta.put("exportMode", "NORMAL_BLOCK");
            meta.put("reimportable", false);
            meta.put("blockKey", block.get("blockKey"));
            writeMetadata(wb, meta);
        });
    }

    /**
     * 生成数据块普通 CSV（UTF-8 BOM、单行扁平中文表头、无字段编码行、原始数值精度、枚举显示名、布尔是/否、防公式注入）。
     */
    public byte[] exportCsv(NormalExportInput input) {
        Map<String, Object> block = input.block();
        List<Map<String, Object>> visibleFields = BlockDisplayPolicy.visibleFields(block);
        boolean showRowNo = BlockDisplayPolicy.shouldShowRowNo(block);
        boolean showOrgCol = BlockDisplayPolicy.shouldDisplayReportingOrgColumn(block, input.selectedOrgCount());
        Map<String, Map<String, String>> enumLookup = input.enumLookup() == null ? Map.of() : input.enumLookup();

        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
                writer.write('\uFEFF');
                writeCsvRow(writer, buildFlatHeader(showRowNo, showOrgCol, visibleFields));
                int seq = Math.max(1, input.rowNoStart());
                for (Map<String, Object> row : input.rows()) {
                    List<String> cells = new ArrayList<>();
                    if (showRowNo) {
                        cells.add(String.valueOf(seq++));
                    }
                    if (showOrgCol) {
                        cells.add(Objects.toString(row.get("sourceCompName"), ""));
                    }
                    Map<String, Object> values = extractValues(row);
                    for (Map<String, Object> f : visibleFields) {
                        Object rawVal = resolveCellRawValue(row, values, f);
                        cells.add(formatCsvValue(rawVal, f, enumLookup));
                    }
                    writeCsvRow(writer, cells);
                }
            }
            return out.toByteArray();
        } catch (Exception e) {
            throw new com.pipeline.report.shared.error.BizException("EXPORT_FAILED", "生成数据块普通 CSV 失败: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> extractValues(Map<String, Object> row) {
        if (row == null) return Map.of();
        if (row.get("values") instanceof Map<?, ?> vm) return (Map<String, Object>) vm;
        return row;
    }

    private static Object resolveCellRawValue(Map<String, Object> row, Map<String, Object> values, Map<String, Object> field) {
        String role = Objects.toString(field.get("role"), "");
        String fc = String.valueOf(field.get("fieldCode"));
        if ("ITEM_CODE".equals(role)) {
            Object v = row.get("itemCode");
            return v != null ? v : values.get(fc);
        }
        if ("ITEM_NAME".equals(role)) {
            Object v = row.get("itemName");
            return v != null ? v : values.get(fc);
        }
        return values.get(fc);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> buildItemMap(Map<String, Object> block) {
        Map<String, Map<String, Object>> map = new HashMap<>();
        if (block != null && block.get("items") instanceof List<?> items) {
            for (Object obj : items) {
                if (obj instanceof Map<?, ?> im) {
                    Map<String, Object> item = (Map<String, Object>) im;
                    if (item.get("itemKey") != null) map.put(String.valueOf(item.get("itemKey")), item);
                    if (item.get("itemCode") != null) map.put(String.valueOf(item.get("itemCode")), item);
                }
            }
        }
        return map;
    }

    private static Map<String, Object> resolveDimItem(Map<String, Object> row, Map<String, Map<String, Object>> itemByKey) {
        if (itemByKey.isEmpty() || row == null) return null;
        Object ik = row.get("itemKey");
        if (ik != null && itemByKey.containsKey(ik.toString())) return itemByKey.get(ik.toString());
        Object ic = row.get("itemCode");
        if (ic != null && itemByKey.containsKey(ic.toString())) return itemByKey.get(ic.toString());
        return null;
    }
}
