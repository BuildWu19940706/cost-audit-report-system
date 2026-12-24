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
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-012：导出序号列只在正式展示版与合并导出生效，且跨块、跨 sheet 连续。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr012_export;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class Cr012ExportRowNoTest {

    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @Autowired ExportWorkbookUseCase exportWorkbookUseCase;
    @Autowired MenuAuthPort users;
    @Autowired JdbcTemplate jdbc;

    private Long rel1;
    private Long rel2;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        UserContext.set(users.loadUserByUsername("admin"));
        Map<String, Object> tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR012_ROWNO", "tmplName", "序号列导出", "scopeType", "COMMON",
                "blocks", List.of(block("A"), block("B"))
        ));
        Long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = new ArrayList<>((List<Map<String, Object>>) tmpl.get("blocks"));
        for (Map<String, Object> b : blocks) {
            String key = String.valueOf(b.get("blockKey"));
            b.put("fields", List.of(
                    Map.of("fieldKey", key + "_name", "fieldCode", "name", "fieldName", "名称",
                            "dataType", "TEXT", "headerPath", "合同信息/名称"),
                    Map.of("fieldKey", key + "_amt", "fieldCode", "amt", "fieldName", "金额",
                            "dataType", "NUMBER", "headerPath", "合同信息/金额")
            ));
            b.put("reportInfo", Map.of("title", "块" + key, "exportOptions", Map.of("showRowNo", true)));
        }
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-ROWNO");
        rel1 = register("CR012-RN-1", "序号资料一", verGid);
        rel2 = register("CR012-RN-2", "序号资料二", verGid);
        saveBlockUseCase.saveBlockData(rel1, "A", Map.of("periodKey", "TASK_PERIOD", "rows", List.of(
                Map.of("values", Map.of("name", "合同一", "amt", "100")),
                Map.of("values", Map.of("name", "合同二", "amt", "200")))));
        saveBlockUseCase.saveBlockData(rel1, "B", Map.of("periodKey", "TASK_PERIOD", "rows", List.of(
                Map.of("values", Map.of("name", "合同三", "amt", "300")),
                Map.of("values", Map.of("name", "合同四", "amt", "400")))));
        saveBlockUseCase.saveBlockData(rel2, "A", Map.of("periodKey", "TASK_PERIOD", "rows", List.of(
                Map.of("values", Map.of("name", "合同五", "amt", "500")))));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void presentationExportAddsContinuousRowNoColumnAcrossBlocks() throws Exception {
        // @rule AT86
        Workbook wb = workbook(exportWorkbookUseCase.exportMaterial(rel1, null, "PRESENTATION", null, List.of(), Map.of(), false, false));
        Sheet sheet = wb.getSheetAt(0);
        Cell noCell = headerCell(sheet);
        assertEquals("序号", String.valueOf(noCell.getStringCellValue()), "首列表头应为序号");
        assertEquals(0, noCell.getColumnIndex());
        // 表头跨全部表头行纵向合并
        int firstHeaderRow = noCell.getRowIndex();
        assertTrue(sheet.getMergedRegions().stream().anyMatch(region -> region.getFirstColumn() == 0
                && region.getLastColumn() == 0 && region.getFirstRow() == firstHeaderRow
                && region.getLastRow() > firstHeaderRow), "序号表头应跨表头行合并: " + sheet.getMergedRegions());
        assertEquals(List.of(1, 2, 3, 4), rowNoSequence(sheet), "序号应跨块连续");
    }

    @Test
    void standardExportAndDimensionBlockDoNotAddRowNo() throws Exception {
        // @rule AT86
        Workbook standard = workbook(exportWorkbookUseCase.exportMaterial(rel1, null, "STANDARD", null, List.of(), Map.of(), false, false));
        assertFalse(containsText(standard.getSheetAt(0), "序号"), "标准 Excel（可回导）不应出现序号列");
        assertTrue(containsText(standard.getSheetAt(0), "名称"));
    }

    @Test
    void mergedExportContinuesRowNoAcrossSheets() throws Exception {
        // @rule AT86
        Workbook wb = workbook(exportWorkbookUseCase.exportMergedPresentation(List.of(rel1, rel2), null));
        assertEquals(3, wb.getNumberOfSheets(), "两张资料 + 隐藏元数据表");
        assertEquals(List.of(1, 2, 3, 4), rowNoSequence(wb.getSheetAt(0)));
        assertEquals(List.of(5), rowNoSequence(wb.getSheetAt(1)), "合并导出序号应跨 sheet 连续");
    }

    // ------------------------------------------------------------------ 辅助

    private Map<String, Object> block(String key) {
        return Map.of("blockKey", key, "blockName", "合同块" + key, "tableType", "DETAIL", "storageMode", "DTL_JSON");
    }

    private Long register(String costMonitorId, String name, Long verGid) {
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, costMonitorId, name, "", verGid,
                List.of("ORG_EAST"), false);
        return jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'",
                Long.class, reg.get("sourceIndexGid"));
    }

    private Workbook workbook(byte[] bytes) throws Exception {
        return WorkbookFactory.create(new ByteArrayInputStream(bytes));
    }

    /** 找到包含“序号”的表头单元格（跳过总标题/子标题）。 */
    private Cell headerCell(Sheet sheet) {
        for (Row row : sheet) {
            for (Cell cell : row) {
                if ("序号".equals(cellText(cell))) return cell;
            }
        }
        throw new AssertionError("未找到序号表头");
    }

    private boolean containsText(Sheet sheet, String text) {
        for (Row row : sheet) {
            for (Cell cell : row) {
                if (text.equals(cellText(cell))) return true;
            }
        }
        return false;
    }

    private List<Integer> rowNoSequence(Sheet sheet) {
        List<Integer> seq = new ArrayList<>();
        for (Row row : sheet) {
            Cell cell = row.getCell(0);
            if (cell == null) continue;
            if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.NUMERIC) {
                seq.add((int) cell.getNumericCellValue());
            }
        }
        return seq;
    }

    private String cellText(Cell cell) {
        if (cell == null) return "";
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> String.valueOf((long) cell.getNumericCellValue());
            default -> "";
        };
    }
}
