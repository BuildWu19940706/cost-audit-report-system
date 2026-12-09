package com.pipeline.report.module.template;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.JsonUtils;
import com.pipeline.report.module.job.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 标准 Excel 模板导入服务（强校验、零猜测）：
 * - 提供标准 4-Sheet 导入模板下载（填写说明 / 模板与数据块 / 字段定义 / 维度行项目）
 * - 仅支持导入三类报表：维度表（DIMENSION）、公共明细表（DETAIL_JSON）、查询表（QUERY）
 * - 显式拦截实体明细表（ENTITY），实体明细表应直接新建并引用内部实体目录字段
 * - 所有数据 Sheet 中整行空行自动安全跳过，必填/枚举/引用错误按「Sheet + 行号 + 列名」精准反馈
 */
@Service
@RequiredArgsConstructor
public class TemplateExcelImportService {

    public static final String SHEET_README = "填写说明";
    public static final String SHEET_BLOCKS = "模板与数据块";
    public static final String SHEET_FIELDS = "字段定义";
    public static final String SHEET_ITEMS = "维度行项目";

    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Za-z0-9_\\-]{2,64}$");
    private static final Pattern FIELD_CODE_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    private static final Set<String> VALID_DATA_TYPES = Set.of("TEXT", "NUMBER", "DATE", "BOOLEAN", "ENUM");
    private static final Set<String> VALID_DISPLAY_FORMATS = Set.of("PLAIN", "THOUSANDS", "PERCENT");
    private static final Set<String> VALID_QUERY_MODES = Set.of("NONE", "EQ", "LIKE", "RANGE");
    private static final Set<String> RESERVED_DTL_CODES = Set.of(
            "REL_UNIT_GID", "TASK_GID", "DATA_VERSION_GID", "RECORD_KEY", "BLOCK_KEY", "ROW_REV"
    );

    private final TemplateService templateService;
    private final AuditLogService auditLogService;
    private final MenuAuthAdapter authAdapter;
    private final JdbcTemplate jdbcTemplate;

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
                    {"STD_QRY_DEMO", "示例_成本指标查询表", "COMMON", "BLK_QRY", "成本指标查询", "QUERY", "管输单位成本指标只读查询表", "单位：万元", "只读查询表，可直接关联已注册查询接口", "N", "IF_MID_TRUST_REVENUE"}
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
                    // 维度表示例字段
                    {"STD_DIM_DEMO", "BLK_DIM", "y2024Amt", "2024年实际", "历史年度", "NUMBER", "THOUSANDS", "2", "Y", "Y", "N", "Y", "NONE", ""},
                    {"STD_DIM_DEMO", "BLK_DIM", "y2025Amt", "2025年申报", "本年申报/合计", "NUMBER", "THOUSANDS", "2", "Y", "Y", "Y", "Y", "NONE", ""},
                    {"STD_DIM_DEMO", "BLK_DIM", "y2025Rate", "同比增幅", "本年申报/占比", "NUMBER", "PERCENT", "2", "Y", "Y", "N", "N", "NONE", ""},
                    {"STD_DIM_DEMO", "BLK_DIM", "remark", "备注说明", "", "TEXT", "PLAIN", "0", "Y", "Y", "N", "N", "NONE", ""},
                    // 公共明细表示例字段
                    {"STD_DTL_DEMO", "BLK_DTL", "contractNo", "合同编号", "", "TEXT", "PLAIN", "0", "Y", "Y", "Y", "N", "NONE", ""},
                    {"STD_DTL_DEMO", "BLK_DTL", "assetType", "资产类别", "", "ENUM", "PLAIN", "0", "Y", "Y", "N", "N", "NONE", "DICT_ASSET_TYPE"},
                    {"STD_DTL_DEMO", "BLK_DTL", "signDate", "签订日期", "", "DATE", "PLAIN", "0", "Y", "Y", "Y", "N", "NONE", ""},
                    {"STD_DTL_DEMO", "BLK_DTL", "feeAmount", "含税金额", "费用信息", "NUMBER", "THOUSANDS", "2", "Y", "Y", "Y", "Y", "NONE", ""},
                    {"STD_DTL_DEMO", "BLK_DTL", "isAudit", "是否已审计", "费用信息", "BOOLEAN", "PLAIN", "0", "Y", "Y", "N", "N", "NONE", ""},
                    // 查询表示例字段
                    {"STD_QRY_DEMO", "BLK_QRY", "orgName", "单位名称", "", "TEXT", "PLAIN", "0", "Y", "N", "N", "N", "LIKE", ""},
                    {"STD_QRY_DEMO", "BLK_QRY", "statYear", "统计年度", "", "TEXT", "PLAIN", "0", "Y", "N", "N", "N", "EQ", ""},
                    {"STD_QRY_DEMO", "BLK_QRY", "totalCost", "管输总成本", "成本汇总", "NUMBER", "THOUSANDS", "2", "Y", "N", "N", "N", "RANGE", ""}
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

    /**
     * 强校验解析标准导入 Excel，返回结构化预检报告（含行级错误定位与解析后的模板清单）。
     */
    public Map<String, Object> previewExcel(String fileName, byte[] bytes) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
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

        List<Map<String, Object>> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            Sheet blkSheet = wb.getSheet(SHEET_BLOCKS);
            Sheet fldSheet = wb.getSheet(SHEET_FIELDS);
            Sheet itemSheet = wb.getSheet(SHEET_ITEMS);

            if (blkSheet == null || fldSheet == null) {
                addError(errors, "工作簿结构", 0, "Sheet名称",
                        "未识别到标准导入模板结构（必须包含「模板与数据块」和「字段定义」工作表）。请先点击「下载标准 Excel 导入模板」并按规范填写后再上传。");
                return buildPreviewResponse(fileName, List.of(), errors, warnings);
            }

            // 校验表头列完整性
            Map<String, Integer> blkColMap = mapHeaders(blkSheet.getRow(0));
            Map<String, Integer> fldColMap = mapHeaders(fldSheet.getRow(0));
            Map<String, Integer> itemColMap = itemSheet != null ? mapHeaders(itemSheet.getRow(0)) : Map.of();

            requireColumns(errors, SHEET_BLOCKS, blkColMap, List.of("模板编码", "模板名称", "块编码", "块名称", "报表类型"));
            requireColumns(errors, SHEET_FIELDS, fldColMap, List.of("模板编码", "块编码", "字段编码", "字段名称", "数据类型"));
            if (!errors.isEmpty()) {
                return buildPreviewResponse(fileName, List.of(), errors, warnings);
            }

            // 读取数据库中已存在的模板编码、可用枚举字典（含别名->主码映射）与查询接口资源编码
            Set<String> existedTmplCodes = new HashSet<>(
                    jdbcTemplate.queryForList("SELECT TMPL_CODE FROM OOS_PC_RPT_TEMPLATE", String.class));
            Map<String, String> enumCanonicalByCode = new HashMap<>();
            Set<String> validResourceCodes = new HashSet<>();
            for (Map<String, Object> rr : jdbcTemplate.queryForList(
                    "SELECT RESOURCE_CODE, RESOURCE_KIND, CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE IS_ENABLED = 1")) {
                String rc = String.valueOf(rr.get("RESOURCE_CODE"));
                validResourceCodes.add(rc);
                if ("ENUM_DICT".equals(rr.get("RESOURCE_KIND"))) {
                    enumCanonicalByCode.put(rc, rc);
                    Map<String, Object> c = JsonUtils.parseMap(rr.get("CONTRACT_JSON"));
                    if (c.get("aliases") instanceof List<?> als) {
                        for (Object a : als) {
                            if (a != null) enumCanonicalByCode.put(a.toString(), rc);
                        }
                    }
                }
            }

            // 1. 解析《模板与数据块》
            Map<String, Map<String, Object>> templateMap = new LinkedHashMap<>();
            Map<String, Map<String, Object>> blockIndex = new LinkedHashMap<>(); // key = tmplCode + "::" + blockKey

            int blkLast = Math.min(blkSheet.getLastRowNum(), 2000);
            for (int r = 1; r <= blkLast; r++) {
                Row row = blkSheet.getRow(r);
                if (isRowBlank(row, 10)) continue; // 整行空行安全跳过
                int rowNo = r + 1;

                String tmplCode = readCol(row, blkColMap, "模板编码");
                String tmplName = readCol(row, blkColMap, "模板名称");
                String scopeType = readCol(row, blkColMap, "作用域");
                String blockKey = readCol(row, blkColMap, "块编码");
                String blockName = readCol(row, blkColMap, "块名称");
                String rawType = readCol(row, blkColMap, "报表类型");
                String reportTitle = readCol(row, blkColMap, "展示标题");
                String unitInfo = readCol(row, blkColMap, "计量单位");
                String instructions = readCol(row, blkColMap, "底部填报说明");
                String aggFlag = readCol(row, blkColMap, "启用单位汇总");
                String queryResourceCode = readCol(row, blkColMap, "查询接口编码");

                if (tmplCode.isEmpty()) {
                    addError(errors, SHEET_BLOCKS, rowNo, "模板编码*", "模板编码不能为空");
                } else if (!CODE_PATTERN.matcher(tmplCode).matches()) {
                    addError(errors, SHEET_BLOCKS, rowNo, "模板编码*", "模板编码「" + tmplCode + "」仅允许 2~64 位字母、数字、下划线或短横线");
                } else if (existedTmplCodes.contains(tmplCode)) {
                    addError(errors, SHEET_BLOCKS, rowNo, "模板编码*", "模板编码「" + tmplCode + "」已存在于模板库中，请更换新编码（若需更新已有模板请使用「导入配置包」）");
                }

                if (tmplName.isEmpty()) {
                    addError(errors, SHEET_BLOCKS, rowNo, "模板名称*", "模板名称不能为空");
                }

                String normScope = scopeType.isEmpty() ? "COMMON" : scopeType.toUpperCase(Locale.ROOT);
                if (!Set.of("COMMON", "TASK").contains(normScope)) {
                    addError(errors, SHEET_BLOCKS, rowNo, "作用域", "作用域仅允许 COMMON 或 TASK，当前值：" + scopeType);
                    normScope = "COMMON";
                }

                if (blockKey.isEmpty()) {
                    addError(errors, SHEET_BLOCKS, rowNo, "块编码*", "块编码不能为空");
                } else if (!CODE_PATTERN.matcher(blockKey).matches()) {
                    addError(errors, SHEET_BLOCKS, rowNo, "块编码*", "块编码「" + blockKey + "」仅允许 2~64 位字母、数字、下划线或短横线");
                }

                if (blockName.isEmpty()) {
                    addError(errors, SHEET_BLOCKS, rowNo, "块名称*", "块名称不能为空");
                }

                NormalizedType normType = normalizeReportType(rawType);
                if (normType == null) {
                    if (isEntityTypeAttempt(rawType)) {
                        addError(errors, SHEET_BLOCKS, rowNo, "报表类型*",
                                "实体明细表（" + rawType + "）不支持通过 Excel 导入！请直接在模板库点击「新建模板」选择物理实体并引用内部字段，再调整显示状态与表头名称。");
                    } else {
                        addError(errors, SHEET_BLOCKS, rowNo, "报表类型*",
                                "不支持的报表类型「" + rawType + "」，仅允许：DIMENSION（维度表）、DETAIL_JSON（公共明细表）、QUERY（查询表）");
                    }
                    continue;
                }

                if (tmplCode.isEmpty() || blockKey.isEmpty()) continue;

                String compositeKey = tmplCode + "::" + blockKey;
                if (blockIndex.containsKey(compositeKey)) {
                    addError(errors, SHEET_BLOCKS, rowNo, "块编码*", "同一模板「" + tmplCode + "」下存在重复的块编码「" + blockKey + "」");
                    continue;
                }

                final String finalScope = normScope;
                Map<String, Object> tmpl = templateMap.computeIfAbsent(tmplCode, k -> {
                    Map<String, Object> t = new LinkedHashMap<>();
                    t.put("tmplCode", tmplCode);
                    t.put("tmplName", tmplName);
                    t.put("scopeType", finalScope);
                    t.put("unitInfo", unitInfo.isEmpty() ? "单位：万元" : unitInfo);
                    t.put("instructions", instructions);
                    t.put("blocks", new ArrayList<Map<String, Object>>());
                    return t;
                });

                if (!tmplName.isEmpty() && !tmplName.equals(tmpl.get("tmplName"))) {
                    warnings.add("《模板与数据块》第 " + rowNo + " 行：模板编码「" + tmplCode + "」的模板名称与首块不一致，已采用首块名称「" + tmpl.get("tmplName") + "」");
                }
                if (!finalScope.equals(tmpl.get("scopeType"))) {
                    addError(errors, SHEET_BLOCKS, rowNo, "作用域(COMMON/TASK)",
                            "同一模板「" + tmplCode + "」下多个数据块的作用域必须一致（首块为 " + tmpl.get("scopeType") + "，当前为 " + finalScope + "）");
                }
                if ("QUERY".equals(normType.tableType) && !queryResourceCode.isEmpty() && !validResourceCodes.contains(queryResourceCode)) {
                    addError(errors, SHEET_BLOCKS, rowNo, "查询接口编码(查询表)",
                            "查询接口资源编码不存在或未启用：" + queryResourceCode);
                }

                boolean enableAgg = parseYesNo(aggFlag, false, errors, SHEET_BLOCKS, rowNo, "启用单位汇总(Y/N)");
                if ("QUERY".equals(normType.tableType) && enableAgg) {
                    warnings.add("《模板与数据块》第 " + rowNo + " 行：查询表不支持填报汇总，已自动忽略「启用单位汇总」");
                    enableAgg = false;
                } else if ("DETAIL".equals(normType.tableType) && enableAgg) {
                    warnings.add("《模板与数据块》第 " + rowNo + " 行：明细表禁止跨单位物理归集落库，已自动忽略「启用单位汇总」");
                    enableAgg = false;
                }

                Map<String, Object> block = new LinkedHashMap<>();
                block.put("tmplCode", tmplCode);
                block.put("blockKey", blockKey);
                block.put("blockName", blockName);
                block.put("importTypeCode", normType.importCode);
                block.put("tableType", normType.tableType);
                block.put("storageMode", normType.storageMode);
                block.put("businessType", normType.businessType);
                block.put("reportTitle", reportTitle.isEmpty() ? blockName : reportTitle);
                block.put("unitInfo", unitInfo.isEmpty() ? "单位：万元" : unitInfo);
                block.put("instructions", instructions);
                block.put("enableUnitAgg", enableAgg);
                block.put("queryResourceCode", queryResourceCode);
                block.put("fields", new ArrayList<Map<String, Object>>());
                block.put("items", new ArrayList<Map<String, Object>>());
                block.put("_rowNo", rowNo);
                block.put("_usedFieldCodes", new HashSet<String>());
                block.put("_usedItemCodes", new HashSet<String>());

                @SuppressWarnings("unchecked")
                List<Map<String, Object>> tmplBlocks = (List<Map<String, Object>>) tmpl.get("blocks");
                tmplBlocks.add(block);
                blockIndex.put(compositeKey, block);
            }

            if (blockIndex.isEmpty() && errors.isEmpty()) {
                addError(errors, SHEET_BLOCKS, 2, "模板编码*", "《模板与数据块》中没有有效数据行，请至少填写 1 个模板数据块");
            }

            // 2. 解析《字段定义》
            int fldLast = Math.min(fldSheet.getLastRowNum(), 5000);
            for (int r = 1; r <= fldLast; r++) {
                Row row = fldSheet.getRow(r);
                if (isRowBlank(row, 13)) continue; // 整行空行安全跳过
                int rowNo = r + 1;

                String tmplCode = readCol(row, fldColMap, "模板编码");
                String blockKey = readCol(row, fldColMap, "块编码");
                String fieldCode = readCol(row, fldColMap, "字段编码");
                String fieldName = readCol(row, fldColMap, "字段名称");
                String headerPath = readCol(row, fldColMap, "上级表头路径");
                String dataType = readCol(row, fldColMap, "数据类型").toUpperCase(Locale.ROOT);
                String displayFormat = readCol(row, fldColMap, "显示格式").toUpperCase(Locale.ROOT);
                String scaleStr = readCol(row, fldColMap, "小数位");
                String visibleStr = readCol(row, fldColMap, "是否显示");
                String editableStr = readCol(row, fldColMap, "是否可编辑");
                String requiredStr = readCol(row, fldColMap, "是否必填");
                String aggStr = readCol(row, fldColMap, "支持汇总");
                String queryModeStr = readCol(row, fldColMap, "查询条件模式").toUpperCase(Locale.ROOT);
                String enumCodeRaw = readCol(row, fldColMap, "枚举字典编码");

                if (tmplCode.isEmpty() || blockKey.isEmpty()) {
                    addError(errors, SHEET_FIELDS, rowNo, "模板编码/块编码*", "模板编码与块编码均不能为空");
                    continue;
                }
                Map<String, Object> blk = blockIndex.get(tmplCode + "::" + blockKey);
                if (blk == null) {
                    addError(errors, SHEET_FIELDS, rowNo, "模板编码/块编码*", "未在《模板与数据块》中找到对应的「" + tmplCode + " / " + blockKey + "」");
                    continue;
                }

                if (fieldCode.isEmpty()) {
                    addError(errors, SHEET_FIELDS, rowNo, "字段编码*", "字段编码不能为空");
                } else if (!FIELD_CODE_PATTERN.matcher(fieldCode).matches()) {
                    addError(errors, SHEET_FIELDS, rowNo, "字段编码*", "字段编码「" + fieldCode + "」必须以英文字母开头，仅允许字母、数字与下划线");
                } else if ("DTL_JSON".equals(blk.get("storageMode")) && RESERVED_DTL_CODES.contains(fieldCode.toUpperCase(Locale.ROOT))) {
                    addError(errors, SHEET_FIELDS, rowNo, "字段编码*", "公共明细表字段编码「" + fieldCode + "」占用了系统保留列，请更换其他编码");
                }
                if (fieldName.isEmpty()) {
                    addError(errors, SHEET_FIELDS, rowNo, "字段名称*", "字段名称（末级表头）不能为空");
                }
                if (!VALID_DATA_TYPES.contains(dataType)) {
                    addError(errors, SHEET_FIELDS, rowNo, "数据类型*", "数据类型仅允许 TEXT / NUMBER / DATE / BOOLEAN / ENUM，当前值：" + dataType);
                    dataType = "TEXT";
                }
                String resolvedEnumCode = "";
                if ("ENUM".equals(dataType)) {
                    if (enumCodeRaw.isEmpty()) {
                        addError(errors, SHEET_FIELDS, rowNo, "枚举字典编码(ENUM必填)", "数据类型为 ENUM 时必须填写枚举字典编码（如 DICT_ASSET_TYPE）");
                    } else if (!enumCanonicalByCode.containsKey(enumCodeRaw)) {
                        addError(errors, SHEET_FIELDS, rowNo, "枚举字典编码(ENUM必填)", "枚举字典编码不存在或未启用：" + enumCodeRaw);
                    } else {
                        resolvedEnumCode = enumCanonicalByCode.get(enumCodeRaw);
                    }
                }
                if (displayFormat.isEmpty()) {
                    displayFormat = "PLAIN";
                } else if (!VALID_DISPLAY_FORMATS.contains(displayFormat)) {
                    addError(errors, SHEET_FIELDS, rowNo, "显示格式", "显示格式仅允许 PLAIN / THOUSANDS / PERCENT，当前值：" + displayFormat);
                    displayFormat = "PLAIN";
                }
                if (!"NUMBER".equals(dataType) && !"PLAIN".equals(displayFormat)) {
                    warnings.add("《字段定义》第 " + rowNo + " 行：非数值字段「" + fieldCode + "」的显示格式已重置为 PLAIN");
                    displayFormat = "PLAIN";
                }

                int displayScale = "NUMBER".equals(dataType) ? 2 : 0;
                if (!scaleStr.isEmpty()) {
                    try {
                        displayScale = Integer.parseInt(scaleStr);
                        if (displayScale < 0 || displayScale > 6) {
                            addError(errors, SHEET_FIELDS, rowNo, "小数位", "小数位需为 0~6 之间的整数，当前值：" + scaleStr);
                            displayScale = 2;
                        }
                    } catch (NumberFormatException ex) {
                        addError(errors, SHEET_FIELDS, rowNo, "小数位", "小数位需为整数，当前值：" + scaleStr);
                    }
                }

                boolean visible = parseYesNo(visibleStr, true, errors, SHEET_FIELDS, rowNo, "是否显示(Y/N)");
                boolean isQueryBlk = "QUERY".equals(blk.get("tableType"));
                boolean editable = parseYesNo(editableStr, !isQueryBlk, errors, SHEET_FIELDS, rowNo, "是否可编辑(Y/N)");
                if (isQueryBlk) {
                    editable = false;
                }
                boolean required = !isQueryBlk && parseYesNo(requiredStr, false, errors, SHEET_FIELDS, rowNo, "是否必填(Y/N)");
                boolean aggregatable = parseYesNo(aggStr, false, errors, SHEET_FIELDS, rowNo, "支持汇总(Y/N)");
                if (aggregatable && (!"NUMBER".equals(dataType) || isQueryBlk)) {
                    warnings.add("《字段定义》第 " + rowNo + " 行：仅维度/公共明细表的数值列支持汇总，字段「" + fieldCode + "」已关闭汇总");
                    aggregatable = false;
                }

                String queryMode = queryModeStr.isEmpty() ? "NONE" : queryModeStr;
                if (!VALID_QUERY_MODES.contains(queryMode)) {
                    addError(errors, SHEET_FIELDS, rowNo, "查询条件模式", "查询条件模式仅允许 NONE / EQ / LIKE / RANGE，当前值：" + queryModeStr);
                    queryMode = "NONE";
                }

                String upperFc = fieldCode.toUpperCase(Locale.ROOT);
                if ("DIMENSION".equals(blk.get("tableType"))
                        && Set.of("ITEMCODE", "ITEMNAME", "ITEM_CODE", "ITEM_NAME").contains(upperFc)) {
                    warnings.add("《字段定义》第 " + rowNo + " 行：维度表系统已内置固定列「" + fieldCode + "」，已自动跳过重复定义");
                    continue;
                }

                @SuppressWarnings("unchecked")
                Set<String> usedFieldCodes = (Set<String>) blk.get("_usedFieldCodes");
                if (!fieldCode.isEmpty() && !usedFieldCodes.add(upperFc)) {
                    addError(errors, SHEET_FIELDS, rowNo, "字段编码*", "数据块「" + tmplCode + "/" + blockKey + "」内存在重复字段编码（忽略大小写冲突）：「" + fieldCode + "」");
                    continue;
                }

                @SuppressWarnings("unchecked")
                List<Map<String, Object>> blkFields = (List<Map<String, Object>>) blk.get("fields");
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("fieldKey", "FK_" + upperFc);
                f.put("fieldCode", fieldCode);
                f.put("fieldName", fieldName);
                f.put("headerPath", headerPath);
                f.put("dataType", dataType);
                if ("ENUM".equals(dataType) && !resolvedEnumCode.isEmpty()) {
                    f.put("enumCode", resolvedEnumCode);
                    f.put("dictCode", resolvedEnumCode);
                }
                f.put("displayFormat", displayFormat);
                f.put("displayScale", displayScale);
                f.put("saveScale", "NUMBER".equals(dataType) ? Math.max(displayScale, 6) : 0);
                f.put("visible", visible);
                f.put("editable", editable);
                f.put("readonly", !editable);
                f.put("required", required);
                f.put("exportable", true);
                f.put("aggregatable", aggregatable);
                if (isQueryBlk) {
                    boolean queryable = !"NONE".equals(queryMode);
                    f.put("queryable", queryable);
                    if (queryable) {
                        f.put("queryMode", queryMode);
                    }
                }
                blkFields.add(f);
            }

            // 3. 解析《维度行项目》
            if (itemSheet != null && !itemColMap.isEmpty()) {
                requireColumns(errors, SHEET_ITEMS, itemColMap, List.of("模板编码", "块编码", "项目编码", "项目名称"));
                if (errors.isEmpty() || itemColMap.containsKey("模板编码")) {
                    int itemLast = Math.min(itemSheet.getLastRowNum(), 5000);
                    for (int r = 1; r <= itemLast; r++) {
                        Row row = itemSheet.getRow(r);
                        if (isRowBlank(row, 6)) continue; // 整行空行安全跳过
                        int rowNo = r + 1;

                        String tmplCode = readCol(row, itemColMap, "模板编码");
                        String blockKey = readCol(row, itemColMap, "块编码");
                        String itemCode = readCol(row, itemColMap, "项目编码");
                        String itemName = readCol(row, itemColMap, "项目名称");
                        String rowType = readCol(row, itemColMap, "行类型").toUpperCase(Locale.ROOT);
                        String sortNoStr = readCol(row, itemColMap, "排序号");

                        if (tmplCode.isEmpty() || blockKey.isEmpty()) {
                            addError(errors, SHEET_ITEMS, rowNo, "模板编码/块编码*", "模板编码与块编码均不能为空");
                            continue;
                        }
                        Map<String, Object> blk = blockIndex.get(tmplCode + "::" + blockKey);
                        if (blk == null) {
                            addError(errors, SHEET_ITEMS, rowNo, "模板编码/块编码*", "未在《模板与数据块》中找到对应的「" + tmplCode + " / " + blockKey + "」");
                            continue;
                        }
                        if (!"DIMENSION".equals(blk.get("tableType"))) {
                            addError(errors, SHEET_ITEMS, rowNo, "块编码*", "数据块「" + tmplCode + "/" + blockKey + "」为非维度表（" + blk.get("importTypeCode") + "），不能配置维度行项目");
                            continue;
                        }
                        if (itemCode.isEmpty()) {
                            addError(errors, SHEET_ITEMS, rowNo, "项目编码*", "项目编码不能为空");
                        } else if (!CODE_PATTERN.matcher(itemCode).matches()) {
                            addError(errors, SHEET_ITEMS, rowNo, "项目编码*", "项目编码「" + itemCode + "」仅允许 2~64 位字母、数字、下划线或短横线");
                        }
                        if (itemName.isEmpty()) {
                            addError(errors, SHEET_ITEMS, rowNo, "项目名称*", "项目名称不能为空");
                        }
                        if (rowType.isEmpty()) {
                            rowType = "DATA";
                        } else if (!Set.of("DATA", "SECTION").contains(rowType)) {
                            addError(errors, SHEET_ITEMS, rowNo, "行类型", "行类型仅允许 DATA（数据行）或 SECTION（分节只读标题行），当前值：" + rowType);
                            rowType = "DATA";
                        }

                        @SuppressWarnings("unchecked")
                        Set<String> usedItemCodes = (Set<String>) blk.get("_usedItemCodes");
                        if (!itemCode.isEmpty() && !usedItemCodes.add(itemCode)) {
                            addError(errors, SHEET_ITEMS, rowNo, "项目编码*", "维度块「" + tmplCode + "/" + blockKey + "」内存在重复项目编码「" + itemCode + "」");
                            continue;
                        }

                        @SuppressWarnings("unchecked")
                        List<Map<String, Object>> blkItems = (List<Map<String, Object>>) blk.get("items");
                        int sortNo = blkItems.size() + 1;
                        if (!sortNoStr.isEmpty()) {
                            try {
                                sortNo = Integer.parseInt(sortNoStr);
                            } catch (NumberFormatException ex) {
                                addError(errors, SHEET_ITEMS, rowNo, "排序号", "排序号必须为整数，当前值：" + sortNoStr);
                            }
                        }

                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("itemKey", "IK_" + (blkItems.size() + 1));
                        item.put("itemCode", itemCode);
                        item.put("itemName", itemName);
                        item.put("rowType", rowType);
                        item.put("sortNo", sortNo);
                        item.put("attrs", Map.of("itemName", itemName));
                        blkItems.add(item);
                    }
                }
            }

            // 4. 跨 Sheet 完整性校验与整理
            List<Map<String, Object>> templates = new ArrayList<>();
            for (Map<String, Object> tmpl : templateMap.values()) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmpl.get("blocks");
                int totalFields = 0;
                int totalItems = 0;
                Set<String> typeLabels = new LinkedHashSet<>();

                boolean hasQuery = blocks.stream().anyMatch(b -> "QUERY".equals(b.get("tableType")));
                boolean hasFill = blocks.stream().anyMatch(b -> !"QUERY".equals(b.get("tableType")));
                if (hasQuery && hasFill) {
                    int firstRow = blocks.isEmpty() ? 2 : ((Number) blocks.get(0).getOrDefault("_rowNo", 2)).intValue();
                    addError(errors, SHEET_BLOCKS, firstRow, "报表类型*",
                            "模板「" + tmpl.get("tmplCode") + "」禁止将查询表(QUERY)与维度/明细填报块混装在同一模板中，请拆分为不同模板编码");
                }

                for (Map<String, Object> blk : blocks) {
                    int blkRowNo = ((Number) blk.remove("_rowNo")).intValue();
                    blk.remove("_usedFieldCodes");
                    blk.remove("_usedItemCodes");

                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> fields = (List<Map<String, Object>>) blk.get("fields");
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> items = (List<Map<String, Object>>) blk.get("items");

                    if (fields.isEmpty()) {
                        addError(errors, SHEET_FIELDS, blkRowNo, "字段定义",
                                "数据块「" + blk.get("tmplCode") + "/" + blk.get("blockKey") + "」未配置任何字段，请在《字段定义》中补充");
                    }
                    if ("DIMENSION".equals(blk.get("tableType"))) {
                        if (items.isEmpty()) {
                            addError(errors, SHEET_ITEMS, blkRowNo, "维度行项目",
                                    "维度块「" + blk.get("tmplCode") + "/" + blk.get("blockKey") + "」至少需要 1 行维度项目，请在《维度行项目》中补充");
                        } else {
                            items.sort(Comparator.comparingInt(it -> ((Number) it.getOrDefault("sortNo", 0)).intValue()));
                            // 为 SECTION 分节标题行自动配置右侧业务列只读
                            for (Map<String, Object> it : items) {
                                Map<String, Object> cellConfig = new LinkedHashMap<>();
                                if ("SECTION".equals(it.get("rowType"))) {
                                    for (Map<String, Object> f : fields) {
                                        cellConfig.put(String.valueOf(f.get("fieldKey")),
                                                Map.of("kind", "FIXED_TEXT", "dataType", "TEXT", "readonly", true, "defaultValue", ""));
                                    }
                                }
                                it.put("cellConfig", cellConfig);
                            }
                        }
                    }

                    blk.put("fieldCount", fields.size());
                    blk.put("itemCount", items.size());
                    totalFields += fields.size();
                    totalItems += items.size();
                    typeLabels.add(String.valueOf(blk.get("importTypeCode")));
                }

                tmpl.put("blockCount", blocks.size());
                tmpl.put("totalFields", totalFields);
                tmpl.put("totalItems", totalItems);
                tmpl.put("tableTypes", new ArrayList<>(typeLabels));
                templates.add(tmpl);
            }

            return buildPreviewResponse(fileName, templates, errors, warnings);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException("EXCEL_PARSE_FAILED", "解析标准 Excel 文件失败: " + e.getMessage());
        }
    }

    /**
     * 根据标准 Excel 预检通过的模板列表批量创建草稿（绝不自动发布，严禁实体明细表）。
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> createTemplatesFromPreview(Map<String, Object> req) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        List<Map<String, Object>> templates = req.get("templates") instanceof List<?> l
                ? (List<Map<String, Object>>) l : List.of();
        if (templates.isEmpty()) {
            throw new BizException("EMPTY_SELECTION", "请至少选择 1 张校验通过的模板进行导入");
        }
        Long ownerTaskGid = req.get("ownerTaskGid") != null && !req.get("ownerTaskGid").toString().isBlank()
                ? Long.parseLong(req.get("ownerTaskGid").toString()) : null;

        List<Map<String, Object>> createdList = new ArrayList<>();
        for (Map<String, Object> tmpl : templates) {
            String tmplCode = String.valueOf(tmpl.getOrDefault("tmplCode", "")).trim();
            String tmplName = String.valueOf(tmpl.getOrDefault("tmplName", "")).trim();
            String scopeType = "TASK".equalsIgnoreCase(String.valueOf(tmpl.getOrDefault("scopeType", "COMMON")))
                    ? "TASK" : "COMMON";
            if (tmplCode.isEmpty() || tmplName.isEmpty()) {
                throw new BizException("INVALID_TEMPLATE", "模板编码和模板名称不能为空");
            }
            if ("TASK".equals(scopeType) && ownerTaskGid == null) {
                throw new BizException("MISSING_OWNER_TASK", "任务专用模板「" + tmplCode + "」必须选定所属监审任务后才能导入");
            }

            List<Map<String, Object>> rawBlocks = tmpl.get("blocks") instanceof List<?> bl
                    ? (List<Map<String, Object>>) bl : List.of();
            if (rawBlocks.isEmpty()) {
                throw new BizException("EMPTY_BLOCKS", "模板「" + tmplCode + "」缺少数据块配置");
            }

            List<Map<String, Object>> builtBlocks = new ArrayList<>();
            for (int i = 0; i < rawBlocks.size(); i++) {
                builtBlocks.add(buildPersistedBlock(rawBlocks.get(i), i + 1));
            }

            String unitInfo = String.valueOf(tmpl.getOrDefault("unitInfo", "单位：万元"));
            String instructions = String.valueOf(tmpl.getOrDefault("instructions", ""));
            Map<String, Object> created = createAndSaveDraftTemplate(
                    tmplCode, tmplName, scopeType, "TASK".equals(scopeType) ? ownerTaskGid : null,
                    unitInfo, instructions, builtBlocks);
            createdList.add(created);
        }

        auditLogService.record(ownerTaskGid, null, null, "TEMPLATE_EXCEL_IMPORT", "STANDARD_EXCEL_IMPORT",
                null, null, null,
                Map.of("createdCount", createdList.size(),
                        "tmplCodes", createdList.stream().map(x -> x.get("tmplCode")).toList()),
                "标准 Excel 模板导入生成草稿");
        return Map.of("createdCount", createdList.size(), "created", createdList);
    }

    private Map<String, Object> createAndSaveDraftTemplate(String tmplCode, String tmplName, String scopeType, Long ownerTaskGid,
                                                           String unitInfo, String instructions, List<Map<String, Object>> blocks) {
        Map<String, Object> createReq = new LinkedHashMap<>();
        createReq.put("tmplCode", tmplCode);
        createReq.put("tmplName", tmplName);
        createReq.put("scopeType", scopeType);
        createReq.put("ownerTaskGid", ownerTaskGid);
        createReq.put("reportTitle", tmplName);
        createReq.put("unitInfo", unitInfo != null && !unitInfo.isBlank() ? unitInfo : "单位：万元");
        createReq.put("instructions", instructions != null ? instructions : "");
        createReq.put("blocks", blocks);

        Map<String, Object> created = templateService.createTemplate(createReq);
        Long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saveReq = new LinkedHashMap<>();
        saveReq.put("expectedDraftRev", created.get("draftRev"));
        saveReq.put("manifest", created.get("manifest"));
        saveReq.put("blocks", blocks);
        return templateService.saveDraft(verGid, saveReq);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> buildPersistedBlock(Map<String, Object> raw, int seq) {
        String rawType = String.valueOf(raw.getOrDefault("importTypeCode", raw.getOrDefault("tableType", "")));
        NormalizedType nt = normalizeReportType(rawType);
        if (nt == null) {
            throw new BizException("UNSUPPORTED_TABLE_TYPE",
                    "不支持通过 Excel 导入该报表类型（" + rawType + "），仅支持 DIMENSION / DETAIL_JSON / QUERY，实体明细表请直接新建引用内部字段");
        }

        String blockKey = String.valueOf(raw.getOrDefault("blockKey", "BLK_" + seq)).trim();
        String blockName = String.valueOf(raw.getOrDefault("blockName", blockKey)).trim();

        List<Map<String, Object>> rawFields = raw.get("fields") instanceof List<?> fl
                ? (List<Map<String, Object>>) fl : List.of();
        List<Map<String, Object>> fields = new ArrayList<>();
        Set<String> usedCodes = new HashSet<>();
        List<String> aggFieldCodes = new ArrayList<>();

        if ("DIMENSION".equals(nt.tableType)) {
            fields.add(Map.of(
                    "fieldKey", "FK_ITEM_CODE", "fieldCode", "itemCode", "fieldName", "项目编码",
                    "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false, "exportable", true
            ));
            fields.add(Map.of(
                    "fieldKey", "FK_ITEM_NAME", "fieldCode", "itemName", "fieldName", "项目名称",
                    "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false, "exportable", true
            ));
            usedCodes.add("itemCode");
            usedCodes.add("itemName");
        }

        int idx = 1;
        for (Map<String, Object> rf : rawFields) {
            String fCode = String.valueOf(rf.getOrDefault("fieldCode", "col_" + idx)).trim();
            if (fCode.isEmpty() || !usedCodes.add(fCode)) continue;

            String fKey = rf.get("fieldKey") != null && !rf.get("fieldKey").toString().isBlank()
                    ? rf.get("fieldKey").toString().trim() : ("FK_" + fCode.toUpperCase(Locale.ROOT));
            boolean isQuery = "QUERY".equals(nt.tableType);
            boolean editable = !isQuery && Boolean.TRUE.equals(rf.getOrDefault("editable", true));

            Map<String, Object> f = new LinkedHashMap<>();
            f.put("fieldKey", fKey);
            f.put("fieldCode", fCode);
            f.put("fieldName", rf.getOrDefault("fieldName", fCode));
            f.put("dataType", rf.getOrDefault("dataType", "TEXT"));
            if ("ENUM".equals(f.get("dataType"))) {
                Object ec = rf.get("enumCode") != null ? rf.get("enumCode") : rf.get("dictCode");
                if (ec != null && !ec.toString().isBlank()) {
                    f.put("enumCode", ec.toString().trim());
                    f.put("dictCode", ec.toString().trim());
                }
            }
            f.put("headerPath", rf.getOrDefault("headerPath", ""));
            f.put("visible", rf.getOrDefault("visible", true));
            f.put("editable", editable);
            f.put("readonly", !editable);
            f.put("required", !isQuery && Boolean.TRUE.equals(rf.getOrDefault("required", false)));
            f.put("exportable", rf.getOrDefault("exportable", true));
            f.put("displayFormat", rf.getOrDefault("displayFormat", "PLAIN"));
            f.put("displayScale", rf.getOrDefault("displayScale", "NUMBER".equals(f.get("dataType")) ? 2 : 0));
            f.put("saveScale", rf.getOrDefault("saveScale", "NUMBER".equals(f.get("dataType")) ? 6 : 0));
            if (isQuery) {
                boolean queryable = Boolean.TRUE.equals(rf.get("queryable"));
                f.put("queryable", queryable);
                if (queryable && rf.get("queryMode") != null) {
                    f.put("queryMode", rf.get("queryMode"));
                }
            }
            if (!isQuery && Boolean.TRUE.equals(rf.get("aggregatable")) && "NUMBER".equals(f.get("dataType"))) {
                aggFieldCodes.add(fCode);
            }
            fields.add(f);
            idx++;
        }

        List<Map<String, Object>> items = "DIMENSION".equals(nt.tableType) && raw.get("items") instanceof List<?> il
                ? (List<Map<String, Object>>) il : List.of();

        boolean enableUnitAgg = !"QUERY".equals(nt.tableType) && Boolean.TRUE.equals(raw.get("enableUnitAgg"));
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("blockKey", blockKey);
        b.put("blockName", blockName);
        b.put("tableType", nt.tableType);
        b.put("storageMode", nt.storageMode);
        b.put("businessType", nt.businessType);
        b.put("matchFields", "DIMENSION".equals(nt.tableType) ? List.of("itemCode") : List.of());
        b.put("unitAggregation", Map.of(
                "enabled", enableUnitAgg && !aggFieldCodes.isEmpty(),
                "forbidden", "QUERY".equals(nt.tableType),
                "fields", aggFieldCodes
        ));
        b.put("reportInfo", Map.of(
                "title", raw.getOrDefault("reportTitle", blockName),
                "unitInfo", raw.getOrDefault("unitInfo", "单位：万元"),
                "instructions", raw.getOrDefault("instructions", ""),
                "presetTable", false
        ));
        if ("QUERY".equals(nt.tableType)) {
            b.put("queryConfig", Map.of(
                    "pagination", true,
                    "multiple", true,
                    "exportAll", true,
                    "allowMultiOrgSelect", true,
                    "pageSizes", List.of(20, 50, 200, 500),
                    "defaultPageSize", 20,
                    "fixedParams", List.of()
            ));
            String qResCode = raw.get("queryResourceCode") != null ? raw.get("queryResourceCode").toString().trim() : "";
            if (!qResCode.isEmpty()) {
                List<Map<String, Object>> rMaps = new ArrayList<>();
                for (Map<String, Object> f : fields) {
                    String fc = String.valueOf(f.get("fieldCode"));
                    rMaps.add(Map.of("sourceField", fc, "targetField", fc));
                }
                b.put("queryInterface", Map.of(
                        "resourceCode", qResCode,
                        "paramMappings", List.of(Map.of("paramName", "compCode", "sourceType", "CTX_ORG", "fieldCode", "")),
                        "resultMappings", rMaps
                ));
            }
        }
        b.put("fields", fields);
        b.put("items", items);
        b.put("rules", List.of());
        b.put("fetchPlans", List.of());
        return b;
    }

    // ===================== 辅助方法 =====================

    private record NormalizedType(String importCode, String tableType, String storageMode, String businessType) {}

    private NormalizedType normalizeReportType(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String u = raw.trim().toUpperCase(Locale.ROOT);
        if ("DIMENSION".equals(u) || "DIM_JSON".equals(u) || "维度表".equals(raw.trim())) {
            return new NormalizedType("DIMENSION", "DIMENSION", "DIM_JSON", "DIMENSION");
        }
        if ("DETAIL_JSON".equals(u) || "DTL_JSON".equals(u) || "DETAIL".equals(u) || "公共明细表".equals(raw.trim())) {
            return new NormalizedType("DETAIL_JSON", "DETAIL", "DTL_JSON", "DETAIL_JSON");
        }
        if ("QUERY".equals(u) || "QUERY_ONLY".equals(u) || "查询表".equals(raw.trim())) {
            return new NormalizedType("QUERY", "QUERY", "QUERY_ONLY", "QUERY");
        }
        return null;
    }

    private boolean isEntityTypeAttempt(String raw) {
        if (raw == null) return false;
        String u = raw.trim().toUpperCase(Locale.ROOT);
        return u.contains("ENTITY") || raw.contains("实体") || u.startsWith("DTL_ENTITY");
    }

    private Map<String, Object> buildPreviewResponse(String fileName, List<Map<String, Object>> templates,
                                                     List<Map<String, Object>> errors, List<String> warnings) {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("fileName", fileName);
        res.put("valid", errors.isEmpty());
        res.put("errorCount", errors.size());
        res.put("warningCount", warnings.size());
        res.put("errors", errors);
        res.put("warnings", warnings);
        res.put("templateCount", templates.size());
        res.put("templates", templates);
        return res;
    }

    private void addError(List<Map<String, Object>> errors, String sheet, int rowNo, String column, String message) {
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("sheet", sheet);
        err.put("rowNo", rowNo);
        err.put("column", column);
        err.put("message", message);
        errors.add(err);
    }

    private Map<String, Integer> mapHeaders(Row headerRow) {
        Map<String, Integer> map = new LinkedHashMap<>();
        if (headerRow == null) return map;
        short lastCell = headerRow.getLastCellNum();
        for (int c = 0; c < lastCell; c++) {
            String raw = readCellText(headerRow.getCell(c));
            if (raw.isEmpty()) continue;
            // 归一化表头名：去除星号和括号说明（如“字段名称(末级表头)*” -> “字段名称”）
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

    private void requireColumns(List<Map<String, Object>> errors, String sheetName,
                                Map<String, Integer> colMap, List<String> requiredCols) {
        for (String col : requiredCols) {
            if (!colMap.containsKey(col)) {
                addError(errors, sheetName, 1, col, "缺少必需表头列「" + col + "」，请使用系统下载的标准导入模板");
            }
        }
    }

    private String readCol(Row row, Map<String, Integer> colMap, String colName) {
        Integer idx = colMap.get(colName);
        if (idx == null || row == null) return "";
        return readCellText(row.getCell(idx));
    }

    private boolean isRowBlank(Row row, int maxColCheck) {
        if (row == null) return true;
        int limit = Math.max(maxColCheck, Math.min(row.getLastCellNum(), 30));
        for (int c = 0; c < limit; c++) {
            if (!readCellText(row.getCell(c)).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private String readCellText(Cell cell) {
        if (cell == null) return "";
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue().trim();
            case NUMERIC -> {
                double d = cell.getNumericCellValue();
                yield (d == Math.floor(d) && !Double.isInfinite(d))
                        ? String.valueOf((long) d) : String.valueOf(d);
            }
            case BOOLEAN -> cell.getBooleanCellValue() ? "Y" : "N";
            case FORMULA -> {
                try {
                    yield cell.getStringCellValue().trim();
                } catch (Exception e) {
                    try {
                        double d = cell.getNumericCellValue();
                        yield (d == Math.floor(d)) ? String.valueOf((long) d) : String.valueOf(d);
                    } catch (Exception ex) {
                        yield "";
                    }
                }
            }
            default -> "";
        };
    }

    private boolean parseYesNo(String val, boolean defaultVal, List<Map<String, Object>> errors,
                               String sheet, int rowNo, String colName) {
        if (val == null || val.isBlank()) return defaultVal;
        String u = val.trim().toUpperCase(Locale.ROOT);
        if (Set.of("Y", "YES", "TRUE", "1", "是").contains(u)) return true;
        if (Set.of("N", "NO", "FALSE", "0", "否").contains(u)) return false;
        addError(errors, sheet, rowNo, colName, "布尔项仅允许填写 Y/N（或 是/否），当前值：" + val);
        return defaultVal;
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
