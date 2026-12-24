package com.pipeline.report.module.excel.infra;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.engine.grid.CellPolicyEvaluator;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.DecimalUtils;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;

@Component
public class ExcelWorkbookParser {
    static final String META_SHEET = "__RPT_META__";
    static final String MULTI_ORG_META_SHEET = "__META__";
    private static final int MAX_IMPORT_BYTES = 20 * 1024 * 1024;

    public record Parsed(Map<String, Object> metadata, Map<String, List<Map<String, Object>>> rows) {}

    /** 挂起调用方事务。解压阈值由 WebMvcAndSecurityConfig 在启动时统一设置。 */
    // @feature excel-io @rule AT20
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @SuppressWarnings("unchecked")
    public Parsed parse(byte[] excelBytes,
                        Function<Map<String, Object>, Map<String, Map<String, Object>>> validateMetadata) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Excel 解析期间不允许存在活动事务");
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
            Map<String, Object> meta = JsonCodec.parseMapExact(sb.toString());

            var tmplBlockByKey = validateMetadata.apply(meta);
            Sheet dataSheet = wb.getSheetAt(0);
            List<Map<String, Object>> metaBlocks = (List<Map<String, Object>>) meta.get("blocks");
            Map<String, List<Map<String, Object>>> rows = new LinkedHashMap<>();
            for (int i = 0; i < metaBlocks.size(); i++) {
                String key = String.valueOf(metaBlocks.get(i).get("blockKey"));
                rows.put(key, parseBlock(dataSheet, metaBlocks, i, tmplBlockByKey.get(key)));
            }
            return new Parsed(meta, rows);
        } catch (BizException be) {
            throw be;
        } catch (Exception e) {
            throw new BizException("IMPORT_FAILED", "解析标准 Excel 失败: " + e.getMessage());
        }
    }

    // @feature excel-io @rule AT19
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> parseBlock(Sheet dataSheet, List<Map<String, Object>> metaBlocks,
                                                  int mbIdx, Map<String, Object> tmplBlock) {
        Map<String, Object> mb = metaBlocks.get(mbIdx);
        Map<String, Map<String, Object>> itemsByKey = new HashMap<>();
        for (var item : (List<Map<String, Object>>) tmplBlock.getOrDefault("items", List.of())) {
            itemsByKey.put(String.valueOf(item.get("itemKey")), item);
        }
        String tableType = String.valueOf(mb.get("tableType"));
        List<Map<String, Object>> cols = (List<Map<String, Object>>) mb.get("fields");
        List<Map<String, Object>> rowMetas = (List<Map<String, Object>>) mb.get("rows");
        Map<Integer, Map<String, Object>> metaByRowNum = new HashMap<>();
        for (Map<String, Object> rm : rowMetas) {
            metaByRowNum.put(((Number) rm.get("rowNum")).intValue(), rm);
        }
        int startRow = ((Number) mb.get("dataStartRow")).intValue();
        int endRow = ((Number) mb.get("dataEndRow")).intValue();
        if (startRow < 0 || endRow >= 1_048_576) {
            throw new BizException("VALIDATION_ERROR", "工作表数据行范围无效");
        }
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
                String dt = CellPolicyEvaluator.evaluate(col, item, false).dataType();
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
        }
        return parsedRows;
    }

    private Object readTypedCell(Cell cell, String dataType) {
        if (cell == null || cell.getCellType() == CellType.BLANK) return null;
        if ("NUMBER".equals(dataType)) {
            if (cell.getCellType() == CellType.NUMERIC) {
                return DecimalUtils.toCanonicalString(new BigDecimal(((XSSFCell) cell).getRawValue()));
            }
            if (cell.getCellType() == CellType.FORMULA && cell.getCachedFormulaResultType() == CellType.NUMERIC) {
                return DecimalUtils.toCanonicalString(new BigDecimal(((XSSFCell) cell).getRawValue()));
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
                yield DecimalUtils.toCanonicalString(new BigDecimal(((XSSFCell) cell).getRawValue()));
            }
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            case FORMULA -> switch (cell.getCachedFormulaResultType()) {
                case NUMERIC -> DecimalUtils.toCanonicalString(new BigDecimal(((XSSFCell) cell).getRawValue()));
                case STRING -> cell.getRichStringCellValue().getString();
                case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
                default -> "";
            };
            default -> "";
        };
    }
}
