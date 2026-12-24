package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.excel.application.ExportWorkbookUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.identity.UserContext;
import org.apache.poi.ss.usermodel.Cell;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr023_layout;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class Cr023PresentationLayoutTest {
    @Autowired MenuAuthPort users;
    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @Autowired JdbcTemplate jdbc;
    @Autowired ExportWorkbookUseCase exportWorkbookUseCase;

    private static final String LONG_TEXT = "成本监审项目合同明细与金额说明长文本需要自动换行并按显示宽度设置列宽";

    @BeforeEach
    void prepare() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    private Map<String, Object> block(String key) {
        return Map.of("blockKey", key, "blockName", "块" + key, "tableType", "DETAIL",
                "storageMode", "DTL_JSON");
    }

    private Map<String, Object> field(String key, String code, String headerPath) {
        return Map.of("fieldKey", key, "fieldCode", code, "headerPath", headerPath,
                "fieldName", "字段" + code, "dataType", "TEXT");
    }

    private List<Map<String, Object>> sixFields() {
        List<Map<String, Object>> fields = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            fields.add(field("A_f" + i, "f" + i,
                    (i % 2 == 0 ? "分组一" : "分组二") + "/细项"));
        }
        return fields;
    }

    @SuppressWarnings("unchecked")
    private long createMaterial(String code, List<Map<String, Object>> fields, boolean rowNo) {
        var template = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code, "tmplName", code + "展示版", "scopeType", "COMMON",
                "blocks", List.of(block("A"))));
        var blocks = (List<Map<String, Object>>) template.get("blocks");
        for (var b : blocks) {
            b.put("fields", fields);
            b.put("queryConfig", Map.of());
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("title", "很长的展示版块子标题用于验证不撑大序号与单列");
            info.put("unitInfo", "单位：万元");
            info.put("instructions", "填报说明：本说明文字较长，用于验证展示版整表布局下长说明换行并设置行高便于打印阅读。");
            if (rowNo) info.put("exportOptions", Map.of("showRowNo", true));
            b.put("reportInfo", info);
        }
        long version = ((Number) template.get("tmplVersionGid")).longValue();
        var saved = templateDraftService.saveDraft(version, Map.of("blocks", blocks));
        templatePublishService.publishDraft(version, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        var material = bindingUseCase.registerNewMaterial(1001L, code + "-MAT", code + "资料", "", version,
                List.of("ORG_EAST"), false);
        return jdbc.queryForObject("SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT "
                + "WHERE DATA_VERSION_GID=2001 AND SOURCE_INDEX_GID=? AND SOURCE_COMP_ID='ORG_EAST'",
                Long.class, material.get("sourceIndexGid"));
    }

    private void saveLongRow(long rel) {
        saveBlockUseCase.saveBlockData(rel, "A", Map.of("rows", List.of(Map.of("values", Map.of(
                "f0", LONG_TEXT, "f1", "短", "f2", "中等长度说明文本", "f3", "12", "f4", "补充说明文字", "f5", "末列")))));
    }

    private static String text(Cell cell) {
        if (cell == null) return "";
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            default -> "";
        };
    }

    private static void assertLayout(Sheet sheet, Workbook wb, int expectCols) {
        assertTrue(sheet.getColumnWidth(0) > 8 * 256, "长内容物理列应按显示宽度设置列宽");
        for (int c = 0; c < expectCols; c++) {
            assertTrue(sheet.getColumnWidth(c) <= 60 * 256, "列宽应有界（<=60）");
        }
        assertNotNull(wb.getPrintArea(0), "展示版整表应设置打印区");
        assertEquals(PrintSetup.A4_PAPERSIZE, sheet.getPrintSetup().getPaperSize());
        assertEquals(1, sheet.getPrintSetup().getFitWidth());
        assertEquals(0, sheet.getPrintSetup().getFitHeight());
    }

    // @feature excel-io @rule AT19
    @Test
    void presentationExportUsesBoundedWidthsAndPrintAreaLikeStandard() throws Exception {
        long rel = createMaterial("CR023A", sixFields(), false);
        saveLongRow(rel);
        try (Workbook std = new XSSFWorkbook(new ByteArrayInputStream(
                     exportWorkbookUseCase.exportMaterial(rel, "TASK_PERIOD", "STANDARD", null, java.util.List.of(), Map.of(), false, false)));
             Workbook pres = new XSSFWorkbook(new ByteArrayInputStream(
                     exportWorkbookUseCase.exportMaterial(rel, "TASK_PERIOD", "PRESENTATION", null, java.util.List.of(), Map.of(), false, false)))) {
            Sheet ps = pres.getSheetAt(0);
            assertLayout(ps, pres, 6);
            Sheet ss = std.getSheetAt(0);
            for (int c = 0; c < 6; c++) {
                assertEquals(ss.getColumnWidth(c), ps.getColumnWidth(c),
                        "同一数据展示版列宽应与整表标准版一致（列" + c + "）");
            }
        }
    }

    // @feature excel-io @rule AT19
    @Test
    void mergedPresentationExportUsesBoundedWidthsAndPrintArea() throws Exception {
        long rel = createMaterial("CR023B", sixFields(), false);
        saveLongRow(rel);
        byte[] bytes = exportWorkbookUseCase.exportMergedPresentation(List.of(rel), "TASK_PERIOD");
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertLayout(wb.getSheetAt(0), wb, 6);
        }
    }

    // @feature excel-io @rule AT19
    @Test
    void firstBlockSingleColumnShowsRightAlignedUnitAndUnmergedTitle() throws Exception {
        long rel = createMaterial("CR023C", List.of(field("A_f0", "f0", "细项")), false);
        byte[] bytes = exportWorkbookUseCase.exportMaterial(rel, "TASK_PERIOD", "PRESENTATION", null, java.util.List.of(), Map.of(), false, false);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheetAt(0);
            assertTrue(sheet.getMergedRegions().stream().noneMatch(r -> r.getFirstRow() == 0),
                    "首块单列时总标题不合并，标题留 A1");
            boolean unitFound = false;
            for (Row row : sheet) {
                for (Cell cell : row) {
                    if ("单位：万元".equals(text(cell))) {
                        assertEquals(1, cell.getColumnIndex(), "单列块单位放在业务列右侧独立列");
                        assertEquals(HorizontalAlignment.RIGHT, cell.getCellStyle().getAlignment());
                        unitFound = true;
                    }
                }
            }
            assertTrue(unitFound, "单列块应补单位列并右对齐");
            String area = wb.getPrintArea(0);
            assertNotNull(area);
            assertTrue(sheet.getColumnWidth(0) <= 60 * 256);
        }
    }

    // @feature excel-io @rule AT19
    @Test
    void rowNoColumnStaysCompactAndLongSubtitleDoesNotWidenColumns() throws Exception {
        long rel = createMaterial("CR023D", sixFields(), true);
        saveLongRow(rel);
        byte[] bytes = exportWorkbookUseCase.exportMaterial(rel, "TASK_PERIOD", "PRESENTATION", null, java.util.List.of(), Map.of(), false, false);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheetAt(0);
            assertEquals(10 * 256, sheet.getColumnWidth(0),
                    "仅序号时序号列应紧凑为 10");
            for (int c = 0; c < 7; c++) {
                assertTrue(sheet.getColumnWidth(c) <= 60 * 256, "合并子标题/组头不得撑大单列");
            }
            assertNotNull(wb.getPrintArea(0));
        }
    }
}
