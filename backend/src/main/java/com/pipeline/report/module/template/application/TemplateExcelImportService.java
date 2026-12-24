package com.pipeline.report.module.template.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.module.template.domain.T1BlockMapper;
import com.pipeline.report.module.template.infra.CatalogResourceRepository;
import com.pipeline.report.module.template.infra.TemplateDefinitionRepository;
import com.pipeline.report.module.template.infra.TemplateRepository;
import com.pipeline.report.module.template.infra.TemplateWorkbookReader;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.GidCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 标准 Excel 与 T1 交接包导模应用服务：
 * <ul>
 *   <li>事务外通过 {@link TemplateWorkbookReader} 解析 Excel 工作簿或读取 T1 JSON 并经 {@link T1BlockMapper} 映射；</li>
 *   <li>通过 {@link TransactionTemplate} 短事务原子创建模板主档与首版草稿（绝不在事务内解析 Excel）。</li>
 * </ul>
 */
// @feature template-excel-import @rule AT95
@Service
@RequiredArgsConstructor
public class TemplateExcelImportService {

    public static final String SHEET_README = TemplateWorkbookReader.SHEET_README;
    public static final String SHEET_BLOCKS = TemplateWorkbookReader.SHEET_BLOCKS;
    public static final String SHEET_FIELDS = TemplateWorkbookReader.SHEET_FIELDS;
    public static final String SHEET_ITEMS = TemplateWorkbookReader.SHEET_ITEMS;

    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Za-z0-9_\\-]{2,64}$");
    private static final Pattern FIELD_CODE_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    private static final Set<String> VALID_DATA_TYPES = Set.of("TEXT", "NUMBER", "DATE", "BOOLEAN", "ENUM");
    private static final Set<String> VALID_DISPLAY_FORMATS = Set.of("PLAIN", "THOUSANDS", "PERCENT");
    private static final Set<String> VALID_QUERY_MODES = Set.of("NONE", "EQ", "LIKE", "RANGE");
    private static final Set<String> RESERVED_DTL_CODES = Set.of(
            "REL_UNIT_GID", "TASK_GID", "DATA_VERSION_GID", "RECORD_KEY", "BLOCK_KEY", "ROW_REV"
    );

    private final TemplateWorkbookReader workbookReader;
    private final TemplateCatalogService catalogService;
    private final TemplateDraftService draftService;
    private final TemplatePublishService publishService;
    private final TemplateRepository templateRepository;
    private final CatalogResourceRepository catalogResourceRepository;
    private final TemplateDefinitionRepository definitionRepository;
    private final AuditLogService auditLogService;
    private final MenuAuthPort authPort;
    private final TransactionTemplate transactionTemplate;

    @Value("${report.t1-template-path:}")
    private String t1TemplatePath;

    /** 动态生成标准 4-Sheet Excel 建表导入模板。 */
    public byte[] generateStandardTemplateWorkbook() {
        return workbookReader.generateStandardTemplateWorkbook();
    }

    /**
     * 强校验解析标准导入 Excel（严格事务外解析工作簿，返回结构化预检报告）。
     */
    // @feature template-excel-import @rule AT95
    public Map<String, Object> previewExcel(String fileName, byte[] bytes) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        // 阶段 A：事务外解析 POI 工作簿（ARCH-08 守卫内建于 TemplateWorkbookReader）
        TemplateWorkbookReader.ParsedWorkbook wb = workbookReader.readWorkbook(fileName, bytes);

        List<Map<String, Object>> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        TemplateWorkbookReader.ParsedSheet blkSheet = wb.blocksSheet();
        TemplateWorkbookReader.ParsedSheet fldSheet = wb.fieldsSheet();
        TemplateWorkbookReader.ParsedSheet itemSheet = wb.itemsSheet();

        if (!blkSheet.present() || !fldSheet.present()) {
            addError(errors, "工作簿结构", 0, "Sheet名称",
                    "未识别到标准导入模板结构（必须包含「模板与数据块」和「字段定义」工作表）。请先点击「下载标准 Excel 导入模板」并按规范填写后再上传。");
            return buildPreviewResponse(fileName, List.of(), errors, warnings);
        }

        requireColumns(errors, SHEET_BLOCKS, blkSheet.headerCols(), List.of("模板编码", "模板名称", "块编码", "块名称", "报表类型"));
        requireColumns(errors, SHEET_FIELDS, fldSheet.headerCols(), List.of("模板编码", "块编码", "字段编码", "字段名称", "数据类型"));
        if (!errors.isEmpty()) {
            return buildPreviewResponse(fileName, List.of(), errors, warnings);
        }

        Set<String> existedTmplCodes = templateRepository.listAllTemplateCodes();
        CatalogResourceRepository.EnabledResourceCatalog resourceCatalog = catalogResourceRepository.loadEnabledCatalogForExcelPreview();
        Map<String, String> enumCanonicalByCode = resourceCatalog.enumCanonicalByCode();
        Set<String> validResourceCodes = resourceCatalog.validResourceCodes();

        // 1. 校验《模板与数据块》
        Map<String, Map<String, Object>> templateMap = new LinkedHashMap<>();
        Map<String, Map<String, Object>> blockIndex = new LinkedHashMap<>();

        for (TemplateWorkbookReader.ParsedRow row : blkSheet.rows()) {
            int rowNo = row.rowNo();
            String tmplCode = row.col("模板编码");
            String tmplName = row.col("模板名称");
            String scopeType = row.col("作用域");
            String blockKey = row.col("块编码");
            String blockName = row.col("块名称");
            String rawType = row.col("报表类型");
            String reportTitle = row.col("展示标题");
            String unitInfo = row.col("计量单位");
            String instructions = row.col("底部填报说明");
            String aggFlag = row.col("启用单位汇总");
            String queryResourceCode = row.col("查询接口编码");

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

            T1BlockMapper.NormalizedReportType normType = T1BlockMapper.normalizeReportType(rawType);
            if (normType == null) {
                if (T1BlockMapper.isEntityTypeAttempt(rawType)) {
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
            if ("QUERY".equals(normType.tableType()) && !queryResourceCode.isEmpty() && !validResourceCodes.contains(queryResourceCode)) {
                addError(errors, SHEET_BLOCKS, rowNo, "查询接口编码(查询表)",
                        "查询接口资源编码不存在或未启用：" + queryResourceCode);
            }

            boolean enableAgg = parseYesNo(aggFlag, false, errors, SHEET_BLOCKS, rowNo, "启用单位汇总(Y/N)");
            if ("QUERY".equals(normType.tableType()) && enableAgg) {
                warnings.add("《模板与数据块》第 " + rowNo + " 行：查询表不支持填报汇总，已自动忽略「启用单位汇总」");
                enableAgg = false;
            } else if ("DETAIL".equals(normType.tableType()) && enableAgg) {
                warnings.add("《模板与数据块》第 " + rowNo + " 行：明细表禁止跨单位物理归集落库，已自动忽略「启用单位汇总」");
                enableAgg = false;
            }

            Map<String, Object> block = new LinkedHashMap<>();
            block.put("tmplCode", tmplCode);
            block.put("blockKey", blockKey);
            block.put("blockName", blockName);
            block.put("importTypeCode", normType.importCode());
            block.put("tableType", normType.tableType());
            block.put("storageMode", normType.storageMode());
            block.put("businessType", normType.businessType());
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

        // 2. 校验《字段定义》
        for (TemplateWorkbookReader.ParsedRow row : fldSheet.rows()) {
            int rowNo = row.rowNo();
            String tmplCode = row.col("模板编码");
            String blockKey = row.col("块编码");
            String fieldCode = row.col("字段编码");
            String fieldName = row.col("字段名称");
            String headerPath = row.col("上级表头路径");
            String dataType = row.col("数据类型").toUpperCase(Locale.ROOT);
            String displayFormat = row.col("显示格式").toUpperCase(Locale.ROOT);
            String scaleStr = row.col("小数位");
            String visibleStr = row.col("是否显示");
            String editableStr = row.col("是否可编辑");
            String requiredStr = row.col("是否必填");
            String aggStr = row.col("支持汇总");
            String queryModeStr = row.col("查询条件模式").toUpperCase(Locale.ROOT);
            String enumCodeRaw = row.col("枚举字典编码");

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

        // 3. 校验《维度行项目》
        if (itemSheet.present() && !itemSheet.headerCols().isEmpty()) {
            requireColumns(errors, SHEET_ITEMS, itemSheet.headerCols(), List.of("模板编码", "块编码", "项目编码", "项目名称"));
            if (errors.isEmpty() || itemSheet.headerCols().containsKey("模板编码")) {
                for (TemplateWorkbookReader.ParsedRow row : itemSheet.rows()) {
                    int rowNo = row.rowNo();
                    String tmplCode = row.col("模板编码");
                    String blockKey = row.col("块编码");
                    String itemCode = row.col("项目编码");
                    String itemName = row.col("项目名称");
                    String rowType = row.col("行类型").toUpperCase(Locale.ROOT);
                    String sortNoStr = row.col("排序号");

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
    }

    /**
     * 根据标准 Excel 预检通过的模板列表批量创建草稿（事务外构建块结构 → 短事务原子建模板与首版草稿）。
     */
    // @feature template-excel-import @rule AT95
    @SuppressWarnings("unchecked")
    public Map<String, Object> createTemplatesFromPreview(Map<String, Object> req) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        List<Map<String, Object>> templates = req.get("templates") instanceof List<?> l
                ? (List<Map<String, Object>>) l : List.of();
        if (templates.isEmpty()) {
            throw new BizException("EMPTY_SELECTION", "请至少选择 1 张校验通过的模板进行导入");
        }
        Long ownerTaskGid = req.get("ownerTaskGid") != null && !req.get("ownerTaskGid").toString().isBlank()
                ? Long.parseLong(req.get("ownerTaskGid").toString()) : null;

        // 阶段 A（事务外）：校验并构建全部待持久化模板载荷
        record PreparedTemplate(String tmplCode, String tmplName, String scopeType, Long ownerTaskGid,
                                String unitInfo, String instructions, List<Map<String, Object>> blocks) {}
        List<PreparedTemplate> prepared = new ArrayList<>();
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
                builtBlocks.add(T1BlockMapper.buildPersistedExcelBlock(rawBlocks.get(i), i + 1));
            }
            String unitInfo = String.valueOf(tmpl.getOrDefault("unitInfo", "单位：万元"));
            String instructions = String.valueOf(tmpl.getOrDefault("instructions", ""));
            prepared.add(new PreparedTemplate(tmplCode, tmplName, scopeType,
                    "TASK".equals(scopeType) ? ownerTaskGid : null, unitInfo, instructions, builtBlocks));
        }

        // 阶段 B（短事务）：批量创建模板、首版草稿并记录审计
        return transactionTemplate.execute(status -> {
            List<Map<String, Object>> createdList = new ArrayList<>();
            for (PreparedTemplate p : prepared) {
                createdList.add(createAndSaveDraftTemplate(
                        p.tmplCode(), p.tmplName(), p.scopeType(), p.ownerTaskGid(),
                        p.unitInfo(), p.instructions(), p.blocks()));
            }
            auditLogService.record(ownerTaskGid, null, null, "TEMPLATE_EXCEL_IMPORT", "STANDARD_EXCEL_IMPORT",
                    null, null, null,
                    Map.of("createdCount", createdList.size(),
                            "tmplCodes", createdList.stream().map(x -> x.get("tmplCode")).toList()),
                    "标准 Excel 模板导入生成草稿");
            return Map.of("createdCount", createdList.size(), "created", createdList);
        });
    }

    /**
     * 导入交接包中的 36 张 T1 成本调查表模板配置（事务外解析 JSON 与块结构映射 → 短事务落库）。
     */
    // @feature template-excel-import @rule AT85
    @SuppressWarnings("unchecked")
    public Map<String, Object> importT1Templates(boolean autoPublish) {
        authPort.requireMenu("TEMPLATE_DESIGN");
        Path path = Path.of(t1TemplatePath);
        if (!Files.exists(path)) {
            throw new BizException("NOT_FOUND", "未找到 T1 模板配置文件，请检查服务端配置");
        }
        // 阶段 A（事务外）：读取 T1 JSON；先按 TMPL_CODE 跳过已存在的 COMMON 模板，再解析未导入模板的块结构
        record PreparedT1(String code, String name, Map<String, Object> v0, List<Map<String, Object>> blocks) {}
        try {
            Map<String, Object> root = JsonCodec.fromJson(Files.readString(path), new TypeReference<>() {});
            List<Map<String, Object>> templates = (List<Map<String, Object>>) root.get("templates");
            int preSkipped = 0;
            Set<String> seenCodes = new HashSet<>();
            List<PreparedT1> prepared = new ArrayList<>();
            for (Map<String, Object> t : templates) {
                String code = String.valueOf(t.get("id"));
                if (!seenCodes.add(code) || templateRepository.existsCodeInScope(code, "COMMON", null, null)) {
                    preSkipped++;
                    continue;
                }
                String name = String.valueOf(t.get("name"));
                List<Map<String, Object>> vers = (List<Map<String, Object>>) t.get("versions");
                Map<String, Object> v0 = (vers != null && !vers.isEmpty()) ? vers.get(0) : Map.of();
                List<Map<String, Object>> blocks = T1BlockMapper.buildBlocksFromT1(
                        code, name, v0, definitionRepository::loadEntityCatalogFields);
                prepared.add(new PreparedT1(code, name, v0, blocks));
            }

            final int skippedBeforeTx = preSkipped;
            final int totalTemplates = templates.size();
            // 阶段 B（短事务）：复检编码防并发重导，批量建模板、保存草稿并按需发布
            return transactionTemplate.execute(status -> {
                int imported = 0;
                int skipped = skippedBeforeTx;
                for (PreparedT1 p : prepared) {
                    if (templateRepository.existsCodeInScope(p.code(), "COMMON", null, null)) {
                        skipped++;
                        continue;
                    }
                    Map<String, Object> createReq = new LinkedHashMap<>();
                    createReq.put("tmplCode", p.code());
                    createReq.put("tmplName", p.name());
                    createReq.put("scopeType", "COMMON");
                    createReq.put("reportTitle", p.v0().getOrDefault("reportTitle", p.name()));
                    createReq.put("unitInfo", p.v0().getOrDefault("unitInfo", "单位：万元"));
                    createReq.put("instructions", p.v0().getOrDefault("instructions", ""));
                    createReq.put("blocks", p.blocks());

                    Map<String, Object> created = catalogService.createTemplate(createReq);
                    Long verGid = GidCodec.toLong(created.get("tmplVersionGid"));
                    Map<String, Object> saveReq = new LinkedHashMap<>();
                    saveReq.put("expectedDraftRev", created.get("draftRev"));
                    saveReq.put("manifest", created.get("manifest"));
                    saveReq.put("blocks", p.blocks());
                    Map<String, Object> saved = draftService.saveDraft(verGid, saveReq);

                    if (autoPublish) {
                        publishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "T1_IMPORT_" + p.code());
                    }
                    imported++;
                }
                return Map.of("imported", imported, "skipped", skipped, "total", totalTemplates);
            });
        } catch (BizException be) {
            throw be;
        } catch (Exception e) {
            throw new BizException("IMPORT_FAILED", "解析或导入 T1 模板失败: " + e.getMessage());
        }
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

        Map<String, Object> created = catalogService.createTemplate(createReq);
        Long verGid = GidCodec.toLong(created.get("tmplVersionGid"));
        Map<String, Object> saveReq = new LinkedHashMap<>();
        saveReq.put("expectedDraftRev", created.get("draftRev"));
        saveReq.put("manifest", created.get("manifest"));
        saveReq.put("blocks", blocks);
        return draftService.saveDraft(verGid, saveReq);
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

    private void requireColumns(List<Map<String, Object>> errors, String sheetName,
                                Map<String, Integer> colMap, List<String> requiredCols) {
        for (String col : requiredCols) {
            if (!colMap.containsKey(col)) {
                addError(errors, sheetName, 1, col, "缺少必需表头列「" + col + "」，请使用系统下载的标准导入模板");
            }
        }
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
}
