package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.excel.application.StageImportUseCase;
import com.pipeline.report.module.excel.application.ExportWorkbookUseCase;
import com.pipeline.report.module.excel.application.CommitImportUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateExcelImportService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import com.pipeline.report.engine.grid.HeaderAssembler;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:dynamic_export;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DynamicHeaderExportTest {
    private static final String PERIOD = "TASK_PERIOD";
    private static final String GROUP_TWO = "主要社保缴纳地2";
    private static final String EXPANDED_GROUP = "主要社保缴纳地2(扩1)";
    @Autowired private MenuAuthPort auth;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplateExcelImportService templateExcelImportService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private FillDataFacade fillDataFacade;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private CommitImportUseCase commitImportUseCase;
    @Autowired private ExportWorkbookUseCase exportWorkbookUseCase;
    @Autowired private StageImportUseCase stageImportUseCase;
    private long originalAssets;
    private long originalPlaces;
    private long ordinaryVersion;

    @BeforeAll
    void importT1() {
        asAdmin();
        try {
            templateExcelImportService.importT1Templates(true);
            originalAssets = importedVersion("S19");
            originalPlaces = importedVersion("S25");
            ordinaryVersion = importedVersion("S03");
        } finally {
            UserContext.clear();
        }
    }

    @BeforeEach
    void asAdmin() {
        UserContext.set(auth.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    @Test
    void listPathsAndEscapedSlashesProduceLiteralCaptions() {
        // CR-006 4.11：分隔符统一为 /，> 与 | 视为普通字符（与前端 headerTree 一致），不再切分层级
        var header = HeaderAssembler.assemble(List.of(
                Map.of("headerPath", List.of("2023年")),
                Map.of("headerPath", "资产\\/设备>金额")), true);
        assertEquals(1, header.groupLevels().size());
        assertEquals("2023年", header.groupLevels().get(0).get(0).caption());
        assertEquals("资产/设备>金额", header.groupLevels().get(0).get(1).caption());

        // 正斜杠仍按层级切分，导出时合并为两层表头
        var nested = HeaderAssembler.assemble(List.of(Map.of("headerPath", "2023年/管输")), true);
        assertEquals(2, nested.groupLevels().size());
        assertEquals("2023年", nested.groupLevels().get(0).get(0).caption());
        assertEquals("管输", nested.groupLevels().get(1).get(0).caption());
    }

    @Test
    void standardFilesKeepAllSlotsAndRoundTripIdentifierTextInNumericColumns() throws IOException {
        var assets = assetMaterial();
        var places = placeMaterial(false);
        save(assets, "ASSET_NAME", Map.of("COL_B", "西气东输", "COL_C_E1", "扩容支线"));
        save(places, "PLACE_NAME", Map.of("COL_C", "北京市", "COL_I_G1", "0007"));
        save(places, "ROW_9", Map.of("COL_C", "42"));

        byte[] assetWholeFile = exportWorkbookUseCase.exportMaterial(assets.rel(), PERIOD, "STANDARD", null, java.util.List.of(), Map.of(), false, false);
        byte[] placeWholeFile = exportWorkbookUseCase.exportMaterial(places.rel(), PERIOD, "STANDARD", null, java.util.List.of(), Map.of(), false, false);
        try (var a = workbook(assetWholeFile); var p = workbook(placeWholeFile)) {
            for (var book : List.of(a, p)) {
                assertEquals("PIPELINE_STANDARD_EXCEL_V1", metadata(book).get("format"));
                assertEquals("STANDARD", metadata(book).get("exportMode"));
                // CR-026 AT107/AT108：整表标准 Excel 标记不可回导
                assertEquals(false, metadata(book).get("reimportable"));
                assertFalse(list(metadata(book), "blocks").isEmpty());
            }
            Sheet sheet = a.getSheetAt(0);
            assertTrue(hasText(sheet, "2023年"));
            assertFalse(hasText(sheet, "[2023年]"));
            assertEquals(16, cell(sheet, "管线2(扩1)").getRow().getLastCellNum());
            assertEquals("西气东输", cell(sheet, "ASSET_NAME").getRow().getCell(3).getStringCellValue());
            Sheet insurance = p.getSheetAt(0);
            assertEquals(29, cell(insurance, EXPANDED_GROUP + " / 实际缴费人数").getRow().getLastCellNum());
            assertTrue(hasText(insurance, "主要社保缴纳地3"));
            assertEquals("北京市", cell(insurance, "PLACE_NAME").getRow().getCell(4).getStringCellValue());
            assertEquals("0007", cell(insurance, "0007").getStringCellValue());
        }
        // CR-026 AT108：即使只有一个数据块的整表标准文件也禁止回导
        assertThrows(BizException.class, () -> stageImportUseCase.previewImport(assets.rel(), assetWholeFile, "SYNC_KEYS", List.of(), "MAIN", PERIOD));

        // 本块标准回导文件（singleBlock=true）完整保留数值列中的标识文本并可无损回导
        byte[] assetSingleFile = exportWorkbookUseCase.exportMaterial(assets.rel(), PERIOD, "STANDARD", "MAIN", java.util.List.of(), Map.of(), true, false);
        byte[] placeSingleFile = exportWorkbookUseCase.exportMaterial(places.rel(), PERIOD, "STANDARD", "MAIN", java.util.List.of(), Map.of(), true, false);
        save(assets, "ASSET_NAME", Map.of("COL_B", "暂存值"));
        save(places, "PLACE_NAME", Map.of("COL_C", "临时地名", "COL_I_G1", "0"));
        save(places, "ROW_9", Map.of("COL_C", "1"));
        Map<String, Object> aPre = stageImportUseCase.previewImport(assets.rel(), assetSingleFile, "SYNC_KEYS", List.of(), "MAIN", PERIOD);
        commitImportUseCase.commitImport(((Number) aPre.get("execGid")).longValue());
        Map<String, Object> pPre = stageImportUseCase.previewImport(places.rel(), placeSingleFile, "SYNC_KEYS", List.of(), "MAIN", PERIOD);
        commitImportUseCase.commitImport(((Number) pPre.get("execGid")).longValue());
        assertEquals("西气东输", values(assets, "ASSET_NAME").get("COL_B"));
        assertEquals("扩容支线", values(assets, "ASSET_NAME").get("COL_C_E1"));
        assertEquals("北京市", values(places, "PLACE_NAME").get("COL_C"));
        assertEquals("0007", values(places, "PLACE_NAME").get("COL_I_G1"));
        assertEquals("42", values(places, "ROW_9").get("COL_C"));
        var invalid = assertThrows(BizException.class, () -> save(places, "ROW_9", Map.of("COL_C", "非数值")));
        assertEquals("TYPE_CONSTRAINT", invalid.getCode());
    }

    @Test
    void leafPresentationKeepsProtectedAndValueOnlyColumnsAndRemovesEmptySlots() throws IOException {
        var assets = assetMaterial();
        save(assets, "ASSET_NAME", Map.of("COL_B", "西气东输", "COL_C_E1", "扩容支线", "COL_D", "……"));
        save(assets, "ROW_7", Map.of("COL_C", "0"));
        try (var book = workbook(exportWorkbookUseCase.exportMaterial(assets.rel(), PERIOD, "PRESENTATION", null, java.util.List.of(), Map.of(), false, false))) {
            Sheet sheet = book.getSheetAt(0);
            Row leaf = cell(sheet, "扩容支线").getRow();
            assertEquals(6, leaf.getLastCellNum());
            assertEquals("运维资产名称", leaf.getCell(2).getStringCellValue());
            assertEquals("西气东输", leaf.getCell(3).getStringCellValue());
            assertEquals("管线2", leaf.getCell(4).getStringCellValue());
            assertEquals("扩容支线", leaf.getCell(5).getStringCellValue());
            assertEquals("0", cell(sheet, "ROW_7").getRow().getCell(4).getStringCellValue());
            assertFalse(hasText(sheet, "ASSET_NAME"));
            assertFalse(hasText(sheet, "管线n"));
            assertVertical(sheet, cell(sheet, "项目编码"));
        }
    }

    @Test
    void groupPresentationReplacesAndTrimsExpandedAndNativeSixColumnGroups() throws IOException {
        var places = placeMaterial(false);
        save(places, "PLACE_NAME", Map.of("COL_C", "北京市", "COL_I_G1", "上海市"));
        save(places, "ROW_9", Map.of("COL_I_G1", "23"));
        try (var book = workbook(exportWorkbookUseCase.exportMaterial(places.rel(), PERIOD, "PRESENTATION", null, java.util.List.of(), Map.of(), false, false))) {
            Sheet sheet = book.getSheetAt(0);
            assertSixColumns(sheet, cell(sheet, "北京市"));
            Cell shanghai = cell(sheet, "上海市");
            assertSixColumns(sheet, shanghai);
            Row leaves = sheet.getRow(shanghai.getRowIndex() + 1);
            assertEquals(17, leaves.getLastCellNum());
            assertEquals("实际缴费人数", leaves.getCell(4).getStringCellValue());
            assertEquals("实际缴费人数", leaves.getCell(10).getStringCellValue());
            assertEquals("社保缴纳地省级比例上限", leaves.getCell(15).getStringCellValue());
            assertEquals(23.0, cell(sheet, "ROW_9").getRow().getCell(10).getNumericCellValue());
            assertFalse(hasText(sheet, GROUP_TWO));
            assertFalse(hasText(sheet, "主要社保缴纳地3"));
            assertFalse(hasText(sheet, "PLACE_NAME"));
            assertVertical(sheet, sheet.getRow(shanghai.getRowIndex()).getCell(2));
            assertEquals("项目名称", sheet.getRow(shanghai.getRowIndex()).getCell(2).getStringCellValue());
            assertVertical(sheet, cell(sheet, "公司注册地省级人民政府规定的比例上限"));
            assertVertical(sheet, cell(sheet, "备注"));
        }
    }

    @Test
    void keepTemplateRetainsEmptyGroupsAndSeparatesAdjacentIdenticalCaptions() throws IOException {
        var places = placeMaterial(true);
        save(places, "PLACE_NAME", Map.of("COL_C", "北京市", "COL_I", "北京市"));
        try (var book = workbook(exportWorkbookUseCase.exportMaterial(places.rel(), PERIOD, "PRESENTATION", null, java.util.List.of(), Map.of(), false, false))) {
            Sheet sheet = book.getSheetAt(0);
            Row groups = cell(sheet, "北京市").getRow();
            assertEquals("北京市", groups.getCell(4).getStringCellValue());
            assertEquals("北京市", groups.getCell(10).getStringCellValue());
            assertSixColumns(sheet, groups.getCell(4));
            assertSixColumns(sheet, groups.getCell(10));
            assertSixColumns(sheet, cell(sheet, EXPANDED_GROUP));
            assertSixColumns(sheet, cell(sheet, "主要社保缴纳地3"));
        }
    }

    @Test
    void bothPresentationExportsCarryHiddenMarkerAndRejectStandardReimport() throws IOException {
        var assets = assetMaterial();
        for (byte[] file : List.of(exportWorkbookUseCase.exportMaterial(assets.rel(), PERIOD, "PRESENTATION", null, java.util.List.of(), Map.of(), false, false),
                exportWorkbookUseCase.exportMergedPresentation(List.of(assets.rel()), PERIOD))) {
            try (var book = workbook(file)) {
                Map<String, Object> meta = metadata(book);
                assertEquals("PRESENTATION", meta.get("exportMode"));
                assertEquals("PIPELINE_PRESENTATION_EXCEL_V1", meta.get("format"));
                assertEquals(false, meta.get("reimportable"));
                assertFalse(meta.containsKey("blocks"));
            }
            var ex = assertThrows(BizException.class, () -> stageImportUseCase.previewImport(assets.rel(), file, "SYNC_KEYS", List.of(), "MAIN", PERIOD));
            assertEquals("VALIDATION_ERROR", ex.getCode());
            assertTrue(ex.getMessage().contains("不支持回导"));
            assertTrue(ex.getMessage().contains("标准回导文件"));
        }
    }

    @Test
    void mergedWorkbookPreservesSelectionOrderAndOrdinaryRowsAndRejectsQueryMaterial() throws IOException {
        var assets = assetMaterial();
        var places = placeMaterial(false);
        var ordinary = bind(ordinaryVersion, "TEST-S03", "普通维度");
        save(assets, "ASSET_NAME", Map.of("COL_B", "西气东输"));
        save(places, "PLACE_NAME", Map.of("COL_I_G1", "上海市"));
        save(ordinary, "ROW_8", Map.of("COL_B", "21"));
        try (var book = workbook(exportWorkbookUseCase.exportMergedPresentation(
                List.of(places.rel(), assets.rel(), places.rel(), ordinary.rel()), PERIOD))) {
            assertEquals(4, book.getNumberOfSheets());
            assertEquals(true, metadata(book).get("merged"));
            assertEquals("__RPT_META__", book.getSheetName(3));
            Sheet p = book.getSheetAt(0);
            Sheet a = book.getSheetAt(1);
            assertSixColumns(p, cell(p, "上海市"));
            assertFalse(hasText(p, "主要社保缴纳地3"));
            assertFalse(hasText(p, "PLACE_NAME"));
            assertEquals(4, cell(a, "西气东输").getRow().getLastCellNum());
            assertFalse(hasText(a, "ASSET_NAME"));
            Sheet o = book.getSheetAt(2);
            assertEquals("普通维度", o.getSheetName());
            assertEquals(7, cell(o, "2023年").getRow().getLastCellNum());
            assertEquals(21.0, cell(o, "ROW_8").getRow().getCell(3).getNumericCellValue());
            for (var item : list(ordinary.block(), "items")) {
                assertTrue(hasText(o, String.valueOf(item.get("itemCode"))));
            }
        }
        bindingUseCase.ensureDefaultQueryMaterial(1001L);
        long queryRel = materialRel("Q-01");
        var ex = assertThrows(BizException.class, () -> exportWorkbookUseCase.exportMergedPresentation(List.of(assets.rel(), queryRel), PERIOD));
        assertEquals("VALIDATION_ERROR", ex.getCode());
        assertTrue(ex.getMessage().contains("查询"));
    }

    @Test
    void t1DefaultsAndStartupBackfillRespectSavedOverridesAndCheckDraftRejectsMissingSource() {
        for (long version : List.of(originalAssets, originalPlaces)) {
            boolean assets = version == originalAssets;
            String code = assets ? "ASSET_NAME" : "PLACE_NAME";
            Map<String, Object> draft = draftOf(version);
            long draftId = id(draft, "tmplVersionGid");
            Map<String, Object> block = firstBlock(draft);
            Map<String, Object> info = map(block, "reportInfo");
            var imported = map(info, "dynamicHeaderExport");
            assertEquals("HIDE_EMPTY_COLUMNS", imported.get("emptySlotPolicy"));
            assertEquals(assets ? "LEAF_HEADER" : "GROUP_HEADER", imported.get("replaceTarget"));
            assertEquals(code, imported.get("sourceItemCode"));
            assertEquals(item(block, code).get("itemKey"), imported.get("sourceItemKey"));

            info.remove("dynamicHeaderExport");
            templateDraftService.saveDraft(draftId, Map.of("blocks", List.of(block)));
            templateCatalogService.ensureTable49PresetStructure();
            block = firstBlock(templateDraftService.getVersionDetail(draftId));
            assertEquals(imported, map(map(block, "reportInfo"), "dynamicHeaderExport"));

            var overrides = map(map(block, "reportInfo"), "dynamicHeaderExport");
            overrides.put("emptySlotPolicy", "KEEP_TEMPLATE");
            overrides.put("sourceItemCode", "MISSING_CODE");
            overrides.put("sourceItemKey", "MISSING_KEY");
            templateDraftService.saveDraft(draftId, Map.of("blocks", List.of(block)));
            templateCatalogService.ensureTable49PresetStructure();
            Map<String, Object> stored = firstBlock(templateDraftService.getVersionDetail(draftId));
            assertEquals(overrides, map(map(stored, "reportInfo"), "dynamicHeaderExport"));
            assertEquals(1L, list(stored, "items").stream().filter(i -> code.equals(i.get("itemCode"))).count());
            assertTrue(templateDraftService.checkDraft(draftId).stream().anyMatch(issue ->
                    "MISSING_HEADER_SOURCE_ITEM".equals(issue.getCode()) && "BLOCKING".equals(issue.getSeverity())));
        }
    }

    private record Material(long rel, Map<String, Object> block) {}

    private Material assetMaterial() {
        long version = publishEdit(originalAssets, block -> {
            var fields = list(block, "fields");
            var src = field(block, "COL_C");
            var copy = cloneSlot(block, src, "_E1");
            copy.put("fieldName", "管线2(扩1)");
            fields.add(fields.indexOf(src) + 1, copy);
        });
        return bind(version, "TEST-S19", "受托运维");
    }

    private Material placeMaterial(boolean keepTemplate) {
        long version = publishEdit(originalPlaces, block -> {
            var fields = list(block, "fields");
            var copies = new ArrayList<Map<String, Object>>();
            for (String code : List.of("COL_I", "COL_J", "COL_K", "COL_L", "COL_M", "COL_N")) {
                var src = field(block, code);
                var copy = cloneSlot(block, src, "_G1");
                copy.put("fieldName", src.get("fieldName").toString().replace(GROUP_TWO, EXPANDED_GROUP));
                copy.put("headerPath", List.of(EXPANDED_GROUP));
                copies.add(copy);
            }
            fields.addAll(fields.indexOf(field(block, "COL_N")) + 1, copies);
            if (keepTemplate) {
                map(map(block, "reportInfo"), "dynamicHeaderExport").put("emptySlotPolicy", "KEEP_TEMPLATE");
            }
        });
        return bind(version, "TEST-S25", "社会保险");
    }

    private Map<String, Object> cloneSlot(Map<String, Object> block, Map<String, Object> src, String suffix) {
        var clone = new LinkedHashMap<>(src);
        clone.put("fieldCode", src.get("fieldCode") + suffix);
        clone.put("fieldKey", src.get("fieldKey") + suffix);
        for (var item : list(block, "items")) {
            var cells = map(item, "cellConfig");
            if (cells.containsKey(src.get("fieldKey"))) {
                cells.put(clone.get("fieldKey").toString(), cells.get(src.get("fieldKey")));
            }
        }
        return clone;
    }

    private long importedVersion(String shortCode) {
        return id(templateCatalogService.listTemplates("COST_0e182f78_" + shortCode, "COMMON", null, null).get(0), "latestVersionGid");
    }

    private Map<String, Object> draftOf(long version) {
        return templateDraftService.createDraftFromPublished(id(templateDraftService.getVersionDetail(version), "tmplGid"), version);
    }

    private long publishEdit(long version, Consumer<Map<String, Object>> edit) {
        var draft = draftOf(version);
        var block = firstBlock(draft);
        edit.accept(block);
        long draftId = id(draft, "tmplVersionGid");
        var saved = templateDraftService.saveDraft(draftId, Map.of("blocks", List.of(block)));
        templatePublishService.publishDraft(draftId, ((Number) saved.get("draftRev")).intValue(), "PUBLISH-" + draftId);
        return draftId;
    }

    private Material bind(long version, String code, String name) {
        bindingUseCase.registerNewMaterial(1001L, code, name, "", version, List.of("ORG_EAST"), false);
        return new Material(materialRel(code), firstBlock(templateDraftService.getVersionDetail(version)));
    }

    private long materialRel(String code) {
        var materials = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
        return id(list(materials, "items").stream().filter(m -> code.equals(m.get("costMonitorId"))).findFirst().orElseThrow(), "relUnitGid");
    }

    private void save(Material material, String itemCode, Map<String, Object> values) {
        var row = Map.of("itemKey", item(material.block(), itemCode).get("itemKey"), "values", values);
        saveBlockUseCase.saveBlockData(material.rel(), "MAIN", Map.of("periodKey", PERIOD, "rows", List.of(row)));
    }

    private Map<String, Object> values(Material material, String itemCode) {
        var rows = list(fillDataFacade.loadBlockRows(material.rel(), material.block(), PERIOD, 1, 1000), "rows");
        return map(rows.stream().filter(r -> itemCode.equals(r.get("itemCode"))).findFirst().orElseThrow(), "values");
    }

    private void reimport(Material material, byte[] file) {
        var preview = stageImportUseCase.previewImport(material.rel(), file, "SYNC_KEYS", List.of(), null, null);
        assertEquals("COMMITTED", commitImportUseCase.commitImport(id(preview, "execGid")).get("status"));
    }

    private static XSSFWorkbook workbook(byte[] bytes) throws IOException {
        return new XSSFWorkbook(new ByteArrayInputStream(bytes));
    }

    private static Map<String, Object> metadata(Workbook book) {
        var sheet = book.getSheet("__RPT_META__");
        assertNotNull(sheet);
        assertTrue(book.isSheetHidden(book.getSheetIndex(sheet)));
        var json = new StringBuilder();
        for (Row row : sheet) json.append(row.getCell(0).getStringCellValue());
        return JsonCodec.parseMap(json.toString());
    }

    private static void assertSixColumns(Sheet sheet, Cell anchor) {
        assertTrue(sheet.getMergedRegions().contains(new CellRangeAddress(
                anchor.getRowIndex(), anchor.getRowIndex(), anchor.getColumnIndex(), anchor.getColumnIndex() + 5)),
                "缺少六列分组 " + anchor.getAddress());
    }

    private static void assertVertical(Sheet sheet, Cell anchor) {
        int r = anchor.getRowIndex(), c = anchor.getColumnIndex();
        assertTrue(sheet.getMergedRegions().contains(new CellRangeAddress(r, r + 1, c, c)));
        assertNotEquals(BorderStyle.NONE, sheet.getRow(r + 1).getCell(c).getCellStyle().getBorderBottom());
    }

    private static Optional<Cell> find(Sheet sheet, String text) {
        for (Row row : sheet) {
            for (Cell cell : row) {
                if (cell.getCellType() == CellType.STRING && text.equals(cell.getStringCellValue())) return Optional.of(cell);
            }
        }
        return Optional.empty();
    }

    private static Cell cell(Sheet sheet, String text) {
        return find(sheet, text).orElseThrow(() -> new AssertionError("工作表缺少 " + text));
    }

    private static boolean hasText(Sheet sheet, String text) {
        return find(sheet, text).isPresent();
    }

    private static long id(Map<String, Object> obj, String key) {
        return ((Number) obj.get(key)).longValue();
    }

    private static Map<String, Object> firstBlock(Map<String, Object> version) {
        return list(version, "blocks").get(0);
    }

    private static Map<String, Object> item(Map<String, Object> block, String code) {
        return list(block, "items").stream().filter(i -> code.equals(i.get("itemCode"))).findFirst().orElseThrow();
    }

    private static Map<String, Object> field(Map<String, Object> block, String code) {
        return list(block, "fields").stream().filter(f -> code.equals(f.get("fieldCode"))).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Map<String, Object> obj, String key) {
        return (List<Map<String, Object>>) obj.get(key);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Map<String, Object> obj, String key) {
        return (Map<String, Object>) obj.get(key);
    }
}
