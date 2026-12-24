package com.pipeline.report.module.excel.infra;

import com.pipeline.report.engine.grid.HeaderAssembler;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static com.pipeline.report.module.excel.infra.ExcelCellWriter.*;
import static com.pipeline.report.module.excel.infra.MaterialSheetRenderer.renderMaterialSheet;

@Component
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class PresentationExcelExporter {
    // @feature excel-io @rule AT86
    public byte[] export(List<ExportSheet> sheets, boolean merged, boolean multiOrg, String period) {
        return writeExport(merged ? "生成合并报表 Excel 失败" : "生成报表 Excel 失败", wb -> {
            int[] seqNo = {0};
            for (var data : sheets) {
                String name = merged ? data.name() : sanitizeSheetName(data.name());
                if (multiOrg && "__META__".equalsIgnoreCase(name)) name += "_2";
                Sheet sheet = wb.createSheet(uniqueSheetName(wb, name));
                renderMaterialSheet(sheet, data, true, multiOrg, false, false, false, seqNo);
            }
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("format", "PIPELINE_PRESENTATION_EXCEL_V1");
            meta.put("exportMode", "PRESENTATION");
            meta.put("reimportable", false);
            if (merged) {
                meta.put("merged", true);
            } else {
                var ctx = sheets.get(0).context();
                if (multiOrg) meta.put("multiOrgExport", true);
                meta.put("taskGid", String.valueOf(ctx.taskGid()));
                meta.put("relUnitGid", String.valueOf(ctx.relUnitGid()));
                meta.put("sourceCompId", ctx.sourceCompId());
                meta.put("tmplVersionGid", String.valueOf(ctx.tmplVersionGid()));
                meta.put("periodKey", period);
            }
            writeMetadata(wb, meta);
        });
    }

    // @feature excel-io @rule AT19
    @SuppressWarnings("unchecked")
    public byte[] exportQuery(Map<String, Object> qr) {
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
            for (List<HeaderAssembler.HeaderGroup> level : header.groupLevels()) {
                Row hRow = sheet.createRow(rowCursor++);
                for (int c = 0; c < colCount; c++) {
                    hRow.createCell(c).setCellStyle(headerStyle);
                }
                if (multiOrgMode) {
                    hRow.getCell(0).setCellValue("编报单位");
                }
                for (HeaderAssembler.HeaderGroup grp : level) {
                    int startCol = grp.startIndex() + colOffset;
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
}
