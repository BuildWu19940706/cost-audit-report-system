package com.pipeline.report.engine.grid;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.value.DecimalUtils;
import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

/** 普通报表 CSV 共用的单行表头、格式和转义规则。 */
// @feature excel-io @rule AT105
public final class ReportCsv {
    private ReportCsv() {}

    private static final Pattern PURE_NEGATIVE_NUMBER = Pattern.compile("^-\\d+(?:\\.\\d+)?$");

    public static List<String> buildFlatHeader(boolean showRowNo, boolean showOrgCol, List<Map<String, Object>> visibleFields) {
        List<String> header = new ArrayList<>();
        if (showRowNo) header.add("序号");
        if (showOrgCol) header.add("填报单位");
        for (Map<String, Object> f : visibleFields) {
            List<String> path = HeaderAssembler.parseHeaderPath(f.get("headerPath"));
            String leaf = f.get("fieldName") != null && !f.get("fieldName").toString().isBlank()
                    ? f.get("fieldName").toString().trim()
                    : String.valueOf(f.get("fieldCode"));
            header.add(path.isEmpty() ? leaf : String.join("/", path) + "/" + leaf);
        }
        return header;
    }

    public static String formatCsvValue(Object rawVal, Map<String, Object> field, Map<String, Map<String, String>> enumLookup) {
        if (rawVal == null) return "";
        String str = rawVal.toString();
        if (str.isEmpty()) return "";
        String dataType = field.get("dataType") == null ? "TEXT" : field.get("dataType").toString().trim().toUpperCase(Locale.ROOT);
        if ("NUMBER".equals(dataType)) {
            try {
                BigDecimal bd = DecimalUtils.parse(rawVal);
                return bd == null ? "" : bd.toPlainString();
            } catch (NumberFormatException ignored) {
                return str;
            }
        }
        if ("BOOLEAN".equals(dataType)) {
            String t = str.trim().toLowerCase(Locale.ROOT);
            if ("true".equals(t) || "1".equals(t) || "是".equals(t)) return "是";
            if ("false".equals(t) || "0".equals(t) || "否".equals(t)) return "否";
            return str;
        }
        if ("ENUM".equals(dataType)) {
            String enumCode = field.get("enumCode") != null && !field.get("enumCode").toString().isBlank()
                    ? field.get("enumCode").toString().trim()
                    : (field.get("dictCode") != null ? field.get("dictCode").toString().trim() : "");
            Map<String, String> opts = enumLookup.get(enumCode);
            if (opts != null && opts.containsKey(str.trim())) {
                return opts.get(str.trim());
            }
            return str;
        }
        if ("DATE".equals(dataType)) {
            String trimmed = str.trim();
            return trimmed.length() >= 10 && trimmed.charAt(4) == '-' && trimmed.charAt(7) == '-'
                    ? trimmed.substring(0, 10) : trimmed;
        }
        return str;
    }

    public static String escapeCsvCell(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String safe = raw;
        char first = safe.charAt(0);
        boolean formulaStart = first == '=' || first == '+' || first == '@' || first == '\t' || first == '\r'
                || (first == '-' && !PURE_NEGATIVE_NUMBER.matcher(safe.trim()).matches());
        if (formulaStart) {
            safe = "'" + safe;
        }
        if (safe.indexOf(',') >= 0 || safe.indexOf('"') >= 0 || safe.indexOf('\n') >= 0 || safe.indexOf('\r') >= 0) {
            return "\"" + safe.replace("\"", "\"\"") + "\"";
        }
        return safe;
    }

    public static void writeCsvRow(Writer writer, List<String> cells) {
        try {
            for (int i = 0; i < cells.size(); i++) {
                if (i > 0) writer.write(',');
                writer.write(escapeCsvCell(cells.get(i)));
            }
            writer.write("\r\n");
        } catch (IOException e) {
            throw new BizException("INTERNAL_ERROR", "导出 CSV 写入失败，请稍后重试", null, false);
        }
    }
}
