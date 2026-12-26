package com.pipeline.report.module.excel.infra;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.engine.grid.CellPolicyEvaluator;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.DecimalUtils;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static com.pipeline.report.module.excel.infra.ExcelWorkbookParser.*;

@Slf4j
final class ExcelCellWriter {
    private ExcelCellWriter() {}

    /** 顺序生成导出表格，每张表在内存中最多保留最近的 200 行。 */
    static byte[] writeExport(String errorMessage, Consumer<Workbook> render) {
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

    static String uniqueSheetName(Workbook wb, String materialName) {
        String base = WorkbookUtil.createSafeSheetName(materialName == null || materialName.isBlank() ? "报表" : materialName, '_');
        String name = base;
        for (int index = 2; META_SHEET.equalsIgnoreCase(name) || wb.getSheet(name) != null; index++) {
            String suffix = "_" + index;
            name = base.substring(0, Math.min(base.length(), 31 - suffix.length())) + suffix;
        }
        return name;
    }

    static void writeMetadata(Workbook wb, Map<String, Object> metadata) {
        Sheet sheet = wb.createSheet(Boolean.TRUE.equals(metadata.get("multiOrgExport")) ? MULTI_ORG_META_SHEET : META_SHEET);
        wb.setSheetHidden(wb.getSheetIndex(sheet), true);
        String json = JsonCodec.toJson(metadata);
        // Excel 单元格限制为 32,767 个字符，标准回导元数据需分片。
        for (int pos = 0; pos < json.length(); pos += 30000) {
            sheet.createRow(pos / 30000).createCell(0).setCellValue(json.substring(pos, Math.min(pos + 30000, json.length())));
        }
    }

    private static final Pattern PURE_NEGATIVE_NUMBER = Pattern.compile("^-\\d+(?:\\.\\d+)?$");
    private static final Pattern LEADING_ZERO_CODE = Pattern.compile("^0\\d+$");

    // @feature excel-io @rule AT20
    static void writeTypedCell(Workbook wb, Cell cell, Map<String, Object> field, Map<String, Object> item, Object rawVal,
                                boolean applyDisplayFormat, CellStyle textStyle, CellStyle rawNumStyle,
                                Map<String, CellStyle> styleCache) {
        writeTypedCell(wb, cell, field, item, rawVal, applyDisplayFormat, textStyle, rawNumStyle, styleCache, Map.of());
    }

    // @feature excel-io @rule AT20 @rule AT105
    static void writeTypedCell(Workbook wb, Cell cell, Map<String, Object> field, Map<String, Object> item, Object rawVal,
                                boolean applyDisplayFormat, CellStyle textStyle, CellStyle rawNumStyle,
                                Map<String, CellStyle> styleCache, Map<String, Map<String, String>> enumLookup) {
        Map<String, Object> cellCfg = cellConfigOf(field, item);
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
        String dt = CellPolicyEvaluator.evaluate(field, item, false).dataType();
        if ("NUMBER".equals(dt) && !"FIXED_TEXT".equals(kind)) {
            String rawStr = rawVal.toString().trim();
            BigDecimal bd = null;
            if (!LEADING_ZERO_CODE.matcher(rawStr).matches()) {
                try {
                    bd = DecimalUtils.parse(rawVal);
                } catch (NumberFormatException ignored) {
                    // 非数值文本回退按字符串写出，避免导出崩溃
                }
            }
            if (bd != null) {
                // 超过 15 位有效数字按文本无损导出；原版式(可回导)导出保持原值不做显示格式转换；展示版与普通块导出按显示格式渲染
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
        if (applyDisplayFormat && "BOOLEAN".equals(dt)) {
            String t = rawVal.toString().trim().toLowerCase(Locale.ROOT);
            if ("true".equals(t) || "1".equals(t) || "是".equals(t)) {
                cell.setCellValue("是");
                cell.setCellStyle(textStyle);
                return;
            }
            if ("false".equals(t) || "0".equals(t) || "否".equals(t)) {
                cell.setCellValue("否");
                cell.setCellStyle(textStyle);
                return;
            }
        }
        if (applyDisplayFormat && "ENUM".equals(dt) && enumLookup != null && !enumLookup.isEmpty()) {
            String enumCode = field.get("enumCode") != null && !field.get("enumCode").toString().isBlank()
                    ? field.get("enumCode").toString().trim()
                    : (field.get("dictCode") != null ? field.get("dictCode").toString().trim() : "");
            Map<String, String> opts = enumLookup.get(enumCode);
            String key = rawVal.toString().trim();
            if (opts != null && opts.containsKey(key)) {
                cell.setCellValue(opts.get(key));
                cell.setCellStyle(textStyle);
                return;
            }
        }
        if (applyDisplayFormat && "DATE".equals(dt)) {
            String rawDate = rawVal.toString().trim();
            String isoPart = rawDate.length() >= 10 ? rawDate.substring(0, 10) : rawDate;
            try {
                LocalDate parsedDate = LocalDate.parse(isoPart);
                cell.setCellValue(parsedDate);
                cell.setCellStyle(styleCache.computeIfAbsent("DATE:yyyy-mm-dd", k -> createDataStyle(wb, "yyyy-mm-dd")));
                return;
            } catch (Exception ignored) {
                // 非标准 ISO 日期回退按无损文本写出
            }
        }
        String textVal = rawVal.toString();
        // 展示版与普通导出防 Excel 公式注入（CWE-1236）：危险引导符前加单引号转义；纯负数文本保留原样；标准可回导版保持无损原值
        if (applyDisplayFormat && isPotentialFormulaText(textVal)) {
            textVal = "'" + textVal;
        }
        cell.setCellValue(textVal);
        cell.setCellStyle(textStyle);
    }

    private static boolean isPotentialFormulaText(String text) {
        if (text == null || text.isEmpty()) return false;
        char first = text.charAt(0);
        if (first == '-' && PURE_NEGATIVE_NUMBER.matcher(text.trim()).matches()) {
            return false;
        }
        return first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r';
    }

    private static int resolveDisplayScale(Map<String, Object> cellCfg, Map<String, Object> field) {
        Object raw = cellCfg.get("displayScale");
        if (raw == null || raw.toString().isBlank()) {
            raw = field.get("displayScale");
        }
        if (raw != null && !raw.toString().isBlank()) {
            try {
                int sc = Integer.parseInt(raw.toString().trim());
                return Math.max(0, Math.min(sc, 6));
            } catch (NumberFormatException ignored) {
                // 无效配置沿用两位小数
            }
        }
        return 2;
    }

    private static CellStyle resolveNumericStyle(Workbook wb, Map<String, CellStyle> cache, String dispFmt, int scale) {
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

    static CellStyle createTitleStyle(Workbook wb) {
        CellStyle s = wb.createCellStyle();
        Font f = wb.createFont();
        f.setBold(true);
        f.setFontHeightInPoints((short) 14);
        s.setFont(f);
        s.setAlignment(HorizontalAlignment.CENTER);
        s.setVerticalAlignment(VerticalAlignment.CENTER);
        return s;
    }

    static CellStyle createInstructionStyle(Workbook wb) {
        CellStyle s = wb.createCellStyle();
        s.setWrapText(true);
        s.setAlignment(HorizontalAlignment.LEFT);
        s.setVerticalAlignment(VerticalAlignment.CENTER);
        return s;
    }

    static CellStyle createHeaderStyle(Workbook wb) {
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

    static CellStyle createDataStyle(Workbook wb, String format) {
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

    static String sanitizeSheetName(String name) {
        String s = name.replaceAll("[\\\\/?*\\[\\]:]", "_");
        return s.length() > 30 ? s.substring(0, 30) : s;
    }

    private static Map<String, Object> cellConfigOf(Map<String, Object> field, Map<String, Object> item) {
        if (item == null || !(item.get("cellConfig") instanceof Map<?, ?> config)) return Map.of();
        Object cell = config.get(field.get("fieldKey"));
        if (cell == null) cell = config.get(field.get("fieldCode"));
        if (!(cell instanceof Map<?, ?> cfg)) return Map.of();
        Map<String, Object> result = new LinkedHashMap<>();
        cfg.forEach((k, v) -> result.put(String.valueOf(k), v));
        return result;
    }
}
