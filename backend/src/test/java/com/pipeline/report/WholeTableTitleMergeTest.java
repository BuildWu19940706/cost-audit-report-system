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
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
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

/**
 * CR-021：整表多块导出的总标题合并宽度按第一个数据块列数，不再取跨块最大列数。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr021_title;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class WholeTableTitleMergeTest {

    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @Autowired ExportWorkbookUseCase exportWorkbookUseCase;
    @Autowired MenuAuthPort users;
    @Autowired JdbcTemplate jdbc;

    private Long relGid;

    @BeforeEach
    void setUp() {
        UserContext.set(users.loadUserByUsername("admin"));
        relGid = registerMaterial("CR021_TITLE", "CR021 标题合并", "CR021-TITLE", "标题合并资料", twoBlockFields());
        saveBlockUseCase.saveBlockData(relGid, "A", Map.of("periodKey", "TASK_PERIOD", "rows", List.of(
                Map.of("values", Map.of("a1", "甲", "a2", "乙")))));
        saveBlockUseCase.saveBlockData(relGid, "B", Map.of("periodKey", "TASK_PERIOD", "rows", List.of(
                Map.of("values", Map.of("b1", "1", "b2", "2", "b3", "3", "b4", "4", "b5", "5", "b6", "6")))));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    // @feature excel-io @rule AT19
    @Test
    void standardWholeTableTitleMergesToFirstBlockWidth() throws Exception {
        try (Workbook wb = workbook(exportWorkbookUseCase.exportMaterial(relGid, "TASK_PERIOD", "STANDARD", null, java.util.List.of(), Map.of(), false, false))) {
            Sheet sheet = wb.getSheetAt(0);
            assertEquals(HorizontalAlignment.CENTER,
                    sheet.getRow(0).getCell(0).getCellStyle().getAlignment(), "总标题应居中");
            assertTrue(hasMerge(sheet, 0, 0, 1), "总标题只合并首块 2 列: " + sheet.getMergedRegions());
            assertFalse(hasMergeOnRow(sheet, 0, 2), "总标题不应延伸到次块列");
            assertEquals("单位：万元", text(sheet.getRow(1).getCell(1)), "首块单位应位于首块末列");
            assertEquals(5, columnOf(sheet, "次块列6"), "次块表头仍按自身 6 列渲染");

            int firstInstr = instrRow(sheet, "填报说明：首块说明");
            int secondInstr = instrRow(sheet, "填报说明：次块说明");
            assertTrue(firstInstr > 0 && secondInstr > firstInstr, "应同时导出两块填报说明");
            assertTrue(hasMerge(sheet, firstInstr, 0, 1), "首块填报说明合并到首块列宽");
            assertTrue(hasMerge(sheet, secondInstr, 0, 5), "次块填报说明仍按次块列宽合并");
        }
    }

    // @feature excel-io @rule AT19
    @Test
    void presentationWholeTableTitleMergesToFirstBlockWidth() throws Exception {
        try (Workbook wb = workbook(exportWorkbookUseCase.exportMaterial(relGid, "TASK_PERIOD", "PRESENTATION",
                null, List.of(), Map.of(), false, false))) {
            Sheet sheet = wb.getSheetAt(0);
            assertTrue(hasMerge(sheet, 0, 0, 1), "替换表头整表导出同样按首块列数合并");
            assertFalse(hasMergeOnRow(sheet, 0, 2), "替换表头整表导出不应扩展到次块列");
        }
    }

    // @feature excel-io @rule AT19
    @Test
    void mergedExportTitleMergesToFirstBlockWidthPerSheet() throws Exception {
        try (Workbook wb = workbook(exportWorkbookUseCase.exportMergedPresentation(List.of(relGid), "TASK_PERIOD"))) {
            Sheet sheet = wb.getSheetAt(0);
            assertTrue(hasMerge(sheet, 0, 0, 1), "合并导出每个 Sheet 按本表首块列数合并");
            assertFalse(hasMergeOnRow(sheet, 0, 2), "合并导出不应扩展到次块列");
        }
    }

    // @feature excel-io @rule AT19
    @Test
    void singleColumnFirstBlockLeavesTitleUnmerged() throws Exception {
        LinkedHashMap<String, List<String>> fields = new LinkedHashMap<>();
        fields.put("A", List.of("a1"));
        fields.put("B", List.of("b1", "b2", "b3"));
        Long single = registerMaterial("CR021_ONE_COL", "CR021 单列首块", "CR021-ONE", "单列首块资料", fields);
        try (Workbook wb = workbook(exportWorkbookUseCase.exportMaterial(single, "TASK_PERIOD", "STANDARD", null, java.util.List.of(), Map.of(), false, false))) {
            Sheet sheet = wb.getSheetAt(0);
            assertTrue(rowMerges(sheet, 0).isEmpty(), "首块单列时总标题不合并: " + sheet.getMergedRegions());
            assertEquals("CR021 单列首块", text(sheet.getRow(0).getCell(0)));
            assertEquals(2, columnOf(sheet, "次块列3"), "次块仍按自身列宽渲染");
        }
    }

    // ------------------------------------------------------------------ 辅助

    private LinkedHashMap<String, List<String>> twoBlockFields() {
        LinkedHashMap<String, List<String>> fields = new LinkedHashMap<>();
        fields.put("A", List.of("a1", "a2"));
        fields.put("B", List.of("b1", "b2", "b3", "b4", "b5", "b6"));
        return fields;
    }

    private Long registerMaterial(String tmplCode, String tmplName, String materialCode, String materialName,
                                  Map<String, List<String>> blockFields) {
        List<Map<String, Object>> blockDefs = new ArrayList<>();
        for (String key : blockFields.keySet()) {
            blockDefs.add(Map.of(
                    "blockKey", key,
                    "blockName", "块" + key,
                    "tableType", "DETAIL",
                    "storageMode", "DTL_JSON"));
        }
        Map<String, Object> tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", tmplCode, "tmplName", tmplName,
                "scopeType", "COMMON", "blocks", blockDefs));
        Long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = new ArrayList<>((List<Map<String, Object>>) tmpl.get("blocks"));
        for (Map<String, Object> b : blocks) {
            String key = String.valueOf(b.get("blockKey"));
            List<Map<String, Object>> fields = new ArrayList<>();
            for (String code : blockFields.get(key)) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("fieldKey", key + "_" + code);
                f.put("fieldCode", code);
                f.put("fieldName", ("A".equals(key) ? "首块列" : "次块列") + code.substring(1));
                f.put("dataType", "TEXT");
                f.put("editable", true);
                f.put("readonly", false);
                f.put("exportable", true);
                fields.add(f);
            }
            b.put("fields", fields);
            b.put("reportInfo", Map.of(
                    "title", "块" + key,
                    "unitInfo", "单位：万元",
                    "instructions", ("A".equals(key) ? "首块" : "次块") + "说明"));
        }
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + tmplCode);
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, materialCode, materialName, "", verGid,
                List.of("ORG_EAST"), false);
        return jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'",
                Long.class, reg.get("sourceIndexGid"));
    }

    private Workbook workbook(byte[] bytes) throws Exception {
        return WorkbookFactory.create(new ByteArrayInputStream(bytes));
    }

    private boolean hasMerge(Sheet sheet, int rowNum, int firstCol, int lastCol) {
        return sheet.getMergedRegions().stream().anyMatch(region ->
                region.getFirstRow() == rowNum && region.getLastRow() == rowNum
                        && region.getFirstColumn() == firstCol && region.getLastColumn() == lastCol);
    }

    private boolean hasMergeOnRow(Sheet sheet, int rowNum, int lastCol) {
        return sheet.getMergedRegions().stream().anyMatch(region ->
                region.getFirstRow() == rowNum && region.getLastColumn() >= lastCol);
    }

    private List<CellRangeAddress> rowMerges(Sheet sheet, int rowNum) {
        return sheet.getMergedRegions().stream()
                .filter(region -> region.getFirstRow() == rowNum && region.getLastRow() == rowNum)
                .toList();
    }

    private int instrRow(Sheet sheet, String prefix) {
        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row != null && text(row.getCell(0)).startsWith(prefix)) return r;
        }
        return -1;
    }

    private int columnOf(Sheet sheet, String value) {
        for (Row row : sheet) {
            for (Cell cell : row) {
                if (cell.getCellType() == CellType.STRING && value.equals(cell.getStringCellValue())) {
                    return cell.getColumnIndex();
                }
            }
        }
        return -1;
    }

    private String text(Cell cell) {
        return cell != null && cell.getCellType() == CellType.STRING ? cell.getStringCellValue() : "";
    }
}
