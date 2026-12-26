package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.excel.application.StageImportUseCase;
import com.pipeline.report.module.excel.application.ExportWorkbookUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.identity.UserContext;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.PrintSetup;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr021_excel;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class Cr021ReportTest {
    @Autowired MenuAuthPort users;
    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @Autowired JdbcTemplate jdbc;
    @Autowired ExportWorkbookUseCase exportWorkbookUseCase;
    @Autowired StageImportUseCase stageImportUseCase;

    private long version;
    private long rel;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void prepare() {
        UserContext.set(users.loadUserByUsername("admin"));
        var template = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR021",
                "tmplName", "CR021整表标准导出",
                "scopeType", "COMMON",
                "blocks", List.of(block("A", 2), block("B", 1), block("C", 12))));
        var blocks = (List<Map<String, Object>>) template.get("blocks");
        for (var b : blocks) {
            String key = String.valueOf(b.get("blockKey"));
            int count = switch (key) {
                case "A" -> 2;
                case "B" -> 1;
                default -> 12;
            };
            List<Map<String, Object>> fields = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                fields.add(Map.of(
                        "fieldKey", key + "_f" + i,
                        "fieldCode", "f" + i,
                        "headerPath", i % 2 == 0 ? "分组一/细项" : "分组二/细项",
                        "fieldName", "字段" + i,
                        "dataType", "TEXT"));
            }
            b.put("fields", fields);
            b.put("queryConfig", Map.of());
            b.put("reportInfo", Map.of(
                    "title", "块" + key + "标题",
                    "unitInfo", "单位：万元",
                    "instructions", "B".equals(key)
                            ? "本说明文字较长，用于验证空明细块仍保留标题、表头与说明，且说明自动换行并有足够行高便于打印阅读。"
                            : ""));
        }
        version = ((Number) template.get("tmplVersionGid")).longValue();
        var saved = templateDraftService.saveDraft(version, Map.of("blocks", blocks));
        templatePublishService.publishDraft(version, ((Number) saved.get("draftRev")).intValue(), "PUB-CR021");
        var material = bindingUseCase.registerNewMaterial(1001L, "CR021-MAT", "CR021资料", "", version,
                List.of("ORG_EAST"), false);
        rel = jdbc.queryForObject("SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT "
                + "WHERE DATA_VERSION_GID=2001 AND SOURCE_INDEX_GID=? AND SOURCE_COMP_ID='ORG_EAST'",
                Long.class, material.get("sourceIndexGid"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    private Map<String, Object> block(String key, int columns) {
        return Map.of("blockKey", key, "blockName", "块" + key, "tableType", "DETAIL",
                "storageMode", "DTL_JSON");
    }

    private byte[] export() {
        return exportWorkbookUseCase.exportMaterial(rel, "TASK_PERIOD", "STANDARD", null, java.util.List.of(), Map.of(), false, false);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> meta(Workbook wb) {
        Sheet sheet = wb.getSheet("__RPT_META__");
        assertNotNull(sheet);
        var json = new StringBuilder();
        sheet.forEach(row -> json.append(text(row.getCell(0))));
        return JsonCodec.parseMap(json.toString());
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> metaBlocks(Workbook wb) {
        return (List<Map<String, Object>>) meta(wb).get("blocks");
    }

    private static int startRow(Map<String, Object> block) {
        return ((Number) block.get("dataStartRow")).intValue();
    }

    private static int endRow(Map<String, Object> block) {
        return ((Number) block.get("dataEndRow")).intValue();
    }

    private static String text(Cell cell) {
        if (cell == null) return "";
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            default -> "";
        };
    }

    private static int subtitleRow(Sheet sheet, String title) {
        for (Row row : sheet) {
            if (title.equals(text(row.getCell(0)))) return row.getRowNum();
        }
        return -1;
    }

    // @feature excel-io @rule AT19
    @Test
    void wholeTableStandardExportStacksBlocksAndSetsPrintLayout() throws Exception {
        saveBlockUseCase.saveBlockData(rel, "A", Map.of("rows", List.of(Map.of("values",
                Map.of("f0", "很长的合同名称用于验证列宽按内容自适应", "f1", "短")))));
        saveBlockUseCase.saveBlockData(rel, "C", Map.of("rows", List.of(Map.of("values",
                Map.of("f0", "短")))));
        byte[] bytes = export();
        try (Workbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(
                new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheetAt(0);
            var blocks = metaBlocks(wb);
            assertEquals(List.of("A", "B", "C"),
                    blocks.stream().map(b -> String.valueOf(b.get("blockKey"))).toList());
            int a = startRow(blocks.get(0));
            int b = startRow(blocks.get(1));
            int c = startRow(blocks.get(2));
            assertTrue(a < b && b < c, "不同列数的块应沿同一 Sheet 物理行顺延");
            assertEquals(2, ((List<?>) blocks.get(0).get("fields")).size());
            assertEquals(1, ((List<?>) blocks.get(1).get("fields")).size());
            assertEquals(12, ((List<?>) blocks.get(2).get("fields")).size());
            assertTrue(sheet.getMergedRegions().stream().anyMatch(r -> r.getFirstRow() == 0
                    && r.getLastRow() == 0 && r.getFirstColumn() == 0 && r.getLastColumn() == 1),
                    "总标题按首块实际渲染列数合并至 A1:B1（首块 A 为 2 列）");
            boolean wrapped = false;
            for (int r = 1; r < a; r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                for (Cell cell : row) {
                    if ("分组一".equals(text(cell)) || "分组二".equals(text(cell))) {
                        wrapped = cell.getCellStyle().getWrapText();
                    }
                }
            }
            assertTrue(wrapped, "多层表头应自动换行");
            assertTrue(sheet.getColumnWidth(0) > 8 * 256, "同一物理列应按内容设置宽度");
            assertTrue(sheet.getColumnWidth(0) <= 60 * 256, "列宽应有界");
            assertNotNull(wb.getPrintArea(0), "应设置打印区域");
            assertEquals(PrintSetup.A4_PAPERSIZE, sheet.getPrintSetup().getPaperSize());
            assertEquals(1, sheet.getPrintSetup().getFitWidth());
            assertEquals(0, sheet.getPrintSetup().getFitHeight());
            assertTrue(sheet.getPrintSetup().getLandscape(), "宽表应横向打印");
            assertTrue(sheet.getMargin(Sheet.LeftMargin) > 0);
        }
    }

    // @feature excel-io @rule AT19
    @Test
    void singleColumnBlockShowsUnitInSeparateRightAlignedCell() throws Exception {
        try (Workbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(
                new ByteArrayInputStream(export()))) {
            Sheet sheet = wb.getSheetAt(0);
            int rowNum = subtitleRow(sheet, "块B标题");
            assertTrue(rowNum >= 0, "应保留空明细块子标题");
            Row row = sheet.getRow(rowNum);
            boolean found = false;
            for (Cell cell : row) {
                if (cell.getColumnIndex() > 0 && "单位：万元".equals(text(cell))) {
                    found = true;
                    assertEquals(HorizontalAlignment.RIGHT, cell.getCellStyle().getAlignment());
                }
            }
            assertTrue(found, "单列块也应在独立单元格显示单位，避免与子标题重叠");
        }
    }

    // @feature excel-io @rule AT19 @rule AT108 @rule AT109
    @Test
    void emptyDetailWithTallSeparatorRowPreviewsNoPhantomRows() throws Exception {
        byte[] wholeEdited;
        try (Workbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(
                new ByteArrayInputStream(export()));
             var out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.getSheetAt(0);
            int sub = subtitleRow(sheet, "块B标题");
            assertTrue(sub > 0);
            Row separator = sheet.getRow(sub - 1);
            if (separator == null) separator = sheet.createRow(sub - 1);
            separator.setHeightInPoints(28f);
            boolean hasInstruction = false;
            for (Row row : sheet) {
                if (text(row.getCell(0)).startsWith("填报说明：")) hasInstruction = true;
            }
            assertTrue(hasInstruction, "空明细块仍应保留填报说明");
            wb.write(out);
            wholeEdited = out.toByteArray();
        }
        // CR-026 AT108：整表文件禁止回导
        assertThrows(com.pipeline.report.shared.error.BizException.class,
                () -> stageImportUseCase.previewImport(rel, wholeEdited, "SYNC_KEYS", List.of(), "B", null));

        // 单块标准回导文件：空明细预检无幽灵行
        byte[] singleA = exportWorkbookUseCase.exportMaterial(rel, "TASK_PERIOD", "STANDARD", "A", List.of(), Map.of(), true, false);
        var result = stageImportUseCase.previewImport(rel, singleA, "SYNC_KEYS", List.of(), "A", null);
        assertEquals(0, ((Number) result.get("totalRows")).intValue());
        assertEquals(0, ((Number) result.get("insertCount")).intValue());
    }

    // @feature excel-io @rule AT19 @rule AT109
    @Test
    void lastBlockAppendedDetailIsStillImported() throws Exception {
        byte[] singleB = exportWorkbookUseCase.exportMaterial(rel, "TASK_PERIOD", "STANDARD", "B", List.of(), Map.of(), true, false);
        byte[] edited;
        try (Workbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(
                new ByteArrayInputStream(singleB));
             var out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.getSheetAt(0);
            var blocks = metaBlocks(wb);
            int end = endRow(blocks.get(blocks.size() - 1));
            Row row = sheet.getRow(end + 1);
            if (row == null) row = sheet.createRow(end + 1);
            row.createCell(0).setCellValue("末块离线新增");
            wb.write(out);
            edited = out.toByteArray();
        }
        var result = stageImportUseCase.previewImport(rel, edited, "SYNC_KEYS", List.of(), "B", null);
        assertEquals(1, ((Number) result.get("insertCount")).intValue());
    }
}
