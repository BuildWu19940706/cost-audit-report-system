package com.pipeline.report.module.template.infra;

import com.pipeline.report.shared.error.BizException;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.*;

/**
 * 标准模板导入 Excel 工作簿读写器（基础设施层）：
 * <ul>
 *   <li>唯一封装 Apache POI 工作簿生成与解析，隔离业务编排层与 POI 依赖；</li>
 *   <li>严禁在活跃数据库事务内解析 Excel（遵守 ARCH-08）；</li>
 *   <li>使用 {@link DataFormatter} 读取单元格文本，零 {@code double} 浮点操作（遵守 ARCH-07）。</li>
 * </ul>
 */
// @feature template-excel-import @rule AT95
@Component
public class TemplateWorkbookReader {

    public static final String SHEET_README = "填写说明";
    public static final String SHEET_BLOCKS = "模板与数据块";
    public static final String SHEET_FIELDS = "字段定义";
    public static final String SHEET_ITEMS = "维度行项目";

    public record ParsedRow(int rowNo, Map<String, String> values) {
        public String col(String name) {
            return values.getOrDefault(name, "");
        }
    }

    public record ParsedSheet(boolean present, Map<String, Integer> headerCols, List<ParsedRow> rows) {
    }

    public record ParsedWorkbook(ParsedSheet blocksSheet, ParsedSheet fieldsSheet, ParsedSheet itemsSheet) {
    }

    /**
     * 事务外解析标准导入 Excel 工作簿，提取三张数据页的表头与非空数据行。
     */
    // @feature template-excel-import @rule AT95
    public ParsedWorkbook readWorkbook(String fileName, byte[] bytes) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("严禁在数据库事务内解析标准模板 Excel 工作簿（ARCH-08）");
        }
        if (bytes == null || bytes.length < 4) {
            throw new BizException("INVALID_FILE", "请上传有效的 .xlsx 或 .xls 文件");
        }
        if (bytes.length > 20 * 1024 * 1024) {
            throw new BizException("INVALID_FILE", "上传的模板 Excel 超过大小上限（20MB）");
        }
        String lower = fileName != null ? fileName.toLowerCase(Locale.ROOT) : "";
        if (!lower.endsWith(".xlsx") && !lower.endsWith(".xls")) {
            throw new BizException("INVALID_FILE_TYPE", "仅支持上传 .xlsx 或 .xls 格式的标准导入模板");
        }
        boolean isZipMagic = bytes[0] == 0x50 && bytes[1] == 0x4B && bytes[2] == 0x03 && bytes[3] == 0x04;
        boolean isOle2Magic = (bytes[0] & 0xFF) == 0xD0 && (bytes[1] & 0xFF) == 0xCF
                && (bytes[2] & 0xFF) == 0x11 && (bytes[3] & 0xFF) == 0xE0;
        if (!isZipMagic && !isOle2Magic) {
            throw new BizException("INVALID_FILE_TYPE", "文件内容不是有效的 Excel 工作簿（魔数校验失败）");
        }

        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            FormulaEvaluator evaluator = wb.getCreationHelper().createFormulaEvaluator();
            ParsedSheet blk = parseSheet(wb.getSheet(SHEET_BLOCKS), 2000, 10, formatter, evaluator);
            ParsedSheet fld = parseSheet(wb.getSheet(SHEET_FIELDS), 5000, 13, formatter, evaluator);
            ParsedSheet itm = parseSheet(wb.getSheet(SHEET_ITEMS), 5000, 6, formatter, evaluator);
            return new ParsedWorkbook(blk, fld, itm);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException("EXCEL_PARSE_FAILED", "解析标准 Excel 文件失败: " + e.getMessage());
        }
    }

    /**
     * 动态生成标准 4-Sheet Excel 建表导入模板（带下拉校验与完整三类示例）。
     */
    public byte[] generateStandardTemplateWorkbook() {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle titleStyle = buildStyle(wb, true, 13, IndexedColors.DARK_BLUE.getIndex(), IndexedColors.WHITE.getIndex(), HorizontalAlignment.LEFT);
            CellStyle headerStyle = buildStyle(wb, true, 10, IndexedColors.DARK_TEAL.getIndex(), IndexedColors.WHITE.getIndex(), HorizontalAlignment.CENTER);
            CellStyle reqHeaderStyle = buildStyle(wb, true, 10, IndexedColors.MAROON.getIndex(), IndexedColors.WHITE.getIndex(), HorizontalAlignment.CENTER);
            CellStyle noteStyle = buildStyle(wb, false, 10, IndexedColors.LEMON_CHIFFON.getIndex(), IndexedColors.BLACK.getIndex(), HorizontalAlignment.LEFT);
            CellStyle cellStyle = buildStyle(wb, false, 10, null, IndexedColors.BLACK.getIndex(), HorizontalAlignment.LEFT);

            // 1. 填写说明
            Sheet readme = wb.createSheet(SHEET_README);
            readme.setColumnWidth(0, 26 * 256);
            readme.setColumnWidth(1, 92 * 256);
            String[][] notes = new String[][]{
                    {"配置项", "标准 Excel 建表导入规范说明（本页导入时自动忽略）"},
                    {"1. 支持导入的报表类型", "仅支持三类自由定义字段的报表：\n"
                            + "  • DIMENSION：维度表（固定行项目 + 业务列，存储模式 DIM_JSON）\n"
                            + "  • DETAIL_JSON：公共明细表（动态增行明细，存储模式 DTL_JSON）\n"
                            + "  • QUERY：查询表（只读查询与展示列，存储模式 QUERY_ONLY）"},
                    {"2. 严禁导入实体明细表", "物理实体明细表（ENTITY）的字段严格绑定数据库物理表结构，不支持通过本 Excel 导入。\n"
                            + "如需配置实体明细表，请在模板库点击「新建模板」→ 选择实体明细表类型 → 直接引用内部物理字段后调整表头名称与是否显示。"},
                    {"3. 多模板与多数据块规则", "• 同一「模板编码」在《模板与数据块》中填写多行不同「块编码」，将合并生成一张多数据块模板；\n"
                            + "• 填写多个不同「模板编码」，可一次批量导入多张独立模板草稿。"},
                    {"4. 多级表头写法", "在《字段定义》中填写「上级表头路径(/分隔)」与「字段名称(末级表头)」，例如上级路径填 2025年度/其中、末级表头填 管输成本，即可生成三级表头。"},
                    {"5. 维度表固定列与分节行", "• 维度表系统会自动附带 itemCode(项目编码) 与 itemName(项目名称) 固定列，在《字段定义》中只需填写业务数据列；\n"
                            + "• 《维度行项目》中「行类型」填 SECTION 时，该行视为分节标题行，右侧业务单元格自动设为只读 FIXED_TEXT。"},
                    {"6. 空行与发布约束", "• 各数据页中整行全空的空行会自动安全跳过；\n"
                            + "• 模板导入后仅生成【草稿】版本（不自动发布），请在模板设计器中补充公式、取数与校验规则后再正式发布。\n"
                            + "• 样例数据可直接删除后替换为您要导入的真实报表定义。"}
            };
            for (int r = 0; r < notes.length; r++) {
                Row row = readme.createRow(r);
                row.setHeightInPoints(r == 0 ? 26 : 42);
                Cell c0 = row.createCell(0);
                Cell c1 = row.createCell(1);
                c0.setCellValue(notes[r][0]);
                c1.setCellValue(notes[r][1]);
                c0.setCellStyle(r == 0 ? titleStyle : headerStyle);
                c1.setCellStyle(r == 0 ? titleStyle : noteStyle);
            }

            // 2. 模板与数据块
            Sheet blkSheet = wb.createSheet(SHEET_BLOCKS);
            String[] blkHeaders = {
                    "模板编码*", "模板名称*", "作用域(COMMON/TASK)", "块编码*", "块名称*",
                    "报表类型*", "展示标题", "计量单位", "底部填报说明", "启用单位汇总(Y/N)", "查询接口编码(查询表)"
            };
            int[] blkWidths = {20, 26, 20, 16, 20, 18, 28, 16, 36, 18, 24};
            writeHeaderRow(blkSheet, blkHeaders, blkWidths, headerStyle, reqHeaderStyle);
            String[][] blkExamples = {
                    {"STD_DIM_DEMO", "示例_管道成本维度表", "COMMON", "BLK_DIM", "成本维度主表", "DIMENSION", "2025年管道运输成本维度调查表", "单位：万元", "请按经审计口径填报各科目金额", "Y", ""},
                    {"STD_DTL_DEMO", "示例_费用公共明细表", "COMMON", "BLK_DTL", "费用明细台账", "DETAIL_JSON", "管道运维费用明细表", "单位：万元", "逐笔登记单笔10万元以上运维合同费用", "N", ""},
                    {"STD_QRY_DEMO", "示例_成本指标查询表", "COMMON", "BLK_QRY", "成本指标查询", "QUERY", "管输单位成本指标只读查询表", "单位：万元", "只读查询表，可直接关联已注册查询接口", "N", "IF_MID_TRUST_REVENUE_QUERY"}
            };
            writeDataRows(blkSheet, blkExamples, cellStyle);
            addDropdownValidation(blkSheet, 1, 500, 2, new String[]{"COMMON", "TASK"});
            addDropdownValidation(blkSheet, 1, 500, 5, new String[]{"DIMENSION", "DETAIL_JSON", "QUERY"});
            addDropdownValidation(blkSheet, 1, 500, 9, new String[]{"Y", "N"});
            blkSheet.createFreezePane(0, 1);

            // 3. 字段定义
            Sheet fldSheet = wb.createSheet(SHEET_FIELDS);
            String[] fldHeaders = {
                    "模板编码*", "块编码*", "字段编码*", "字段名称(末级表头)*", "上级表头路径(/分隔)",
                    "数据类型*", "显示格式", "小数位", "是否显示(Y/N)", "是否可编辑(Y/N)",
                    "是否必填(Y/N)", "支持汇总(Y/N)", "查询条件模式(查询表)", "枚举字典编码(ENUM必填)"
            };
            int[] fldWidths = {18, 14, 18, 22, 24, 14, 14, 10, 14, 15, 14, 14, 20, 24};
            writeHeaderRow(fldSheet, fldHeaders, fldWidths, headerStyle, reqHeaderStyle);
            String[][] fldExamples = {
                    {"STD_DIM_DEMO", "BLK_DIM", "y2024Amt", "2024年实际", "历史年度", "NUMBER", "THOUSANDS", "2", "Y", "Y", "N", "Y", "NONE", ""},
                    {"STD_DIM_DEMO", "BLK_DIM", "y2025Amt", "2025年申报", "本年申报/合计", "NUMBER", "THOUSANDS", "2", "Y", "Y", "Y", "Y", "NONE", ""},
                    {"STD_DIM_DEMO", "BLK_DIM", "y2025Rate", "同比增幅", "本年申报/占比", "NUMBER", "PERCENT", "2", "Y", "Y", "N", "N", "NONE", ""},
                    {"STD_DIM_DEMO", "BLK_DIM", "remark", "备注说明", "", "TEXT", "PLAIN", "0", "Y", "Y", "N", "N", "NONE", ""},
                    {"STD_DTL_DEMO", "BLK_DTL", "contractNo", "合同编号", "", "TEXT", "PLAIN", "0", "Y", "Y", "Y", "N", "NONE", ""},
                    {"STD_DTL_DEMO", "BLK_DTL", "assetType", "资产类别", "", "ENUM", "PLAIN", "0", "Y", "Y", "N", "N", "NONE", "DICT_ASSET_TYPE"},
                    {"STD_DTL_DEMO", "BLK_DTL", "signDate", "签订日期", "", "DATE", "PLAIN", "0", "Y", "Y", "Y", "N", "NONE", ""},
                    {"STD_DTL_DEMO", "BLK_DTL", "feeAmount", "含税金额", "费用信息", "NUMBER", "THOUSANDS", "2", "Y", "Y", "Y", "Y", "NONE", ""},
                    {"STD_DTL_DEMO", "BLK_DTL", "isAudit", "是否已审计", "费用信息", "BOOLEAN", "PLAIN", "0", "Y", "Y", "N", "N", "NONE", ""},
                    {"STD_QRY_DEMO", "BLK_QRY", "compName", "业务单位", "", "TEXT", "PLAIN", "0", "Y", "N", "N", "N", "LIKE", ""},
                    {"STD_QRY_DEMO", "BLK_QRY", "contractNo", "合同编号", "", "TEXT", "PLAIN", "0", "Y", "N", "N", "N", "EQ", ""},
                    {"STD_QRY_DEMO", "BLK_QRY", "revenueAmt", "收入金额", "收入汇总", "NUMBER", "THOUSANDS", "2", "Y", "N", "N", "N", "RANGE", ""}
            };
            writeDataRows(fldSheet, fldExamples, cellStyle);
            addDropdownValidation(fldSheet, 1, 1000, 5, new String[]{"TEXT", "NUMBER", "DATE", "BOOLEAN", "ENUM"});
            addDropdownValidation(fldSheet, 1, 1000, 6, new String[]{"PLAIN", "THOUSANDS", "PERCENT"});
            addDropdownValidation(fldSheet, 1, 1000, 8, new String[]{"Y", "N"});
            addDropdownValidation(fldSheet, 1, 1000, 9, new String[]{"Y", "N"});
            addDropdownValidation(fldSheet, 1, 1000, 10, new String[]{"Y", "N"});
            addDropdownValidation(fldSheet, 1, 1000, 11, new String[]{"Y", "N"});
            addDropdownValidation(fldSheet, 1, 1000, 12, new String[]{"NONE", "EQ", "LIKE", "RANGE"});
            fldSheet.createFreezePane(0, 1);

            // 4. 维度行项目
            Sheet itemSheet = wb.createSheet(SHEET_ITEMS);
            String[] itemHeaders = {"模板编码*", "块编码*", "项目编码*", "项目名称*", "行类型(DATA/SECTION)", "排序号"};
            int[] itemWidths = {18, 14, 16, 32, 22, 12};
            writeHeaderRow(itemSheet, itemHeaders, itemWidths, headerStyle, reqHeaderStyle);
            String[][] itemExamples = {
                    {"STD_DIM_DEMO", "BLK_DIM", "SEC_1", "一、管输运行成本", "SECTION", "1"},
                    {"STD_DIM_DEMO", "BLK_DIM", "ROW_101", "  1. 材料及备品备件费", "DATA", "2"},
                    {"STD_DIM_DEMO", "BLK_DIM", "ROW_102", "  2. 燃料及动力费", "DATA", "3"}
            };
            writeDataRows(itemSheet, itemExamples, cellStyle);
            addDropdownValidation(itemSheet, 1, 1000, 4, new String[]{"DATA", "SECTION"});
            itemSheet.createFreezePane(0, 1);

            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new BizException("TEMPLATE_EXPORT_FAILED", "生成标准导入 Excel 模板失败: " + e.getMessage());
        }
    }

    private ParsedSheet parseSheet(Sheet sheet, int maxRows, int blankCheckCols,
                                   DataFormatter formatter, FormulaEvaluator evaluator) {
        if (sheet == null) {
            return new ParsedSheet(false, Map.of(), List.of());
        }
        Map<String, Integer> headerCols = mapHeaders(sheet.getRow(0), formatter, evaluator);
        List<ParsedRow> rows = new ArrayList<>();
        int last = Math.min(sheet.getLastRowNum(), maxRows);
        for (int r = 1; r <= last; r++) {
            Row row = sheet.getRow(r);
            if (isRowBlank(row, blankCheckCols, formatter, evaluator)) continue;
            Map<String, String> values = new LinkedHashMap<>();
            for (Map.Entry<String, Integer> col : headerCols.entrySet()) {
                values.put(col.getKey(), readCellText(row.getCell(col.getValue()), formatter, evaluator));
            }
            rows.add(new ParsedRow(r + 1, values));
        }
        return new ParsedSheet(true, headerCols, rows);
    }

    private Map<String, Integer> mapHeaders(Row headerRow, DataFormatter formatter, FormulaEvaluator evaluator) {
        Map<String, Integer> map = new LinkedHashMap<>();
        if (headerRow == null) return map;
        short lastCell = headerRow.getLastCellNum();
        for (int c = 0; c < lastCell; c++) {
            String raw = readCellText(headerRow.getCell(c), formatter, evaluator);
            if (raw.isEmpty()) continue;
            String normalized = raw.replace("*", "").replace("＊", "").trim();
            int lp = normalized.indexOf('(');
            int lpCn = normalized.indexOf('（');
            int cut = (lp >= 0 && lpCn >= 0) ? Math.min(lp, lpCn) : Math.max(lp, lpCn);
            if (cut > 0) {
                normalized = normalized.substring(0, cut).trim();
            }
            map.put(normalized, c);
        }
        return map;
    }

    private boolean isRowBlank(Row row, int maxColCheck, DataFormatter formatter, FormulaEvaluator evaluator) {
        if (row == null) return true;
        int limit = Math.max(maxColCheck, Math.min(row.getLastCellNum(), 30));
        for (int c = 0; c < limit; c++) {
            if (!readCellText(row.getCell(c), formatter, evaluator).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private String readCellText(Cell cell, DataFormatter formatter, FormulaEvaluator evaluator) {
        if (cell == null) return "";
        if (cell.getCellType() == CellType.BOOLEAN) {
            return cell.getBooleanCellValue() ? "Y" : "N";
        }
        if (cell.getCellType() == CellType.STRING) {
            return cell.getStringCellValue().trim();
        }
        if (cell.getCellType() == CellType.NUMERIC) {
            if (cell instanceof XSSFCell xssfCell) {
                String normalized = normalizeExactDecimal(xssfCell.getRawValue());
                if (normalized != null) {
                    return normalized;
                }
            }
            return formatter.formatCellValue(cell).trim();
        }
        if (cell.getCellType() == CellType.FORMULA) {
            if (cell instanceof XSSFCell xssfCell && cell.getCachedFormulaResultType() == CellType.NUMERIC) {
                String normalized = normalizeExactDecimal(xssfCell.getRawValue());
                if (normalized != null) {
                    return normalized;
                }
            }
            try {
                return formatter.formatCellValue(cell, evaluator).trim();
            } catch (Exception e) {
                return "";
            }
        }
        return formatter.formatCellValue(cell).trim();
    }

    /** 基于原始 XML 数值文本做零浮点精确规范化（保留全部有效小数位，整值自动去 .0）。 */
    private static String normalizeExactDecimal(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            BigDecimal bd = new BigDecimal(raw.trim()).stripTrailingZeros();
            return bd.compareTo(BigDecimal.ZERO) == 0 ? "0" : bd.toPlainString();
        } catch (NumberFormatException e) {
            return raw.trim();
        }
    }

    private CellStyle buildStyle(Workbook wb, boolean bold, int fontSize, Short bgColor, short fontColor, HorizontalAlignment align) {
        CellStyle style = wb.createCellStyle();
        Font font = wb.createFont();
        font.setBold(bold);
        font.setFontHeightInPoints((short) fontSize);
        font.setColor(fontColor);
        font.setFontName("Microsoft YaHei");
        style.setFont(font);
        if (bgColor != null) {
            style.setFillForegroundColor(bgColor);
            style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        }
        style.setAlignment(align);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        style.setWrapText(true);
        style.setBorderTop(BorderStyle.THIN);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
        return style;
    }

    private void writeHeaderRow(Sheet sheet, String[] headers, int[] widths, CellStyle normalStyle, CellStyle reqStyle) {
        Row row = sheet.createRow(0);
        row.setHeightInPoints(26);
        for (int i = 0; i < headers.length; i++) {
            Cell c = row.createCell(i);
            c.setCellValue(headers[i]);
            c.setCellStyle(headers[i].contains("*") ? reqStyle : normalStyle);
            sheet.setColumnWidth(i, widths[i] * 256);
        }
    }

    private void writeDataRows(Sheet sheet, String[][] rows, CellStyle cellStyle) {
        for (int r = 0; r < rows.length; r++) {
            Row row = sheet.createRow(r + 1);
            row.setHeightInPoints(22);
            for (int c = 0; c < rows[r].length; c++) {
                Cell cell = row.createCell(c);
                cell.setCellValue(rows[r][c]);
                cell.setCellStyle(cellStyle);
            }
        }
    }

    private void addDropdownValidation(Sheet sheet, int firstRow, int lastRow, int col, String[] values) {
        DataValidationHelper helper = sheet.getDataValidationHelper();
        DataValidationConstraint constraint = helper.createExplicitListConstraint(values);
        CellRangeAddressList regions = new CellRangeAddressList(firstRow, lastRow, col, col);
        DataValidation validation = helper.createValidation(constraint, regions);
        validation.setShowErrorBox(true);
        sheet.addValidationData(validation);
    }
}
