package com.pipeline.report;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.JsonUtils;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.excel.ExcelService;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import com.pipeline.report.module.task.TaskBindingService;
import com.pipeline.report.module.template.HeaderAssembler;
import com.pipeline.report.module.template.TemplateService;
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
    @Autowired private MenuAuthAdapter auth;
    @Autowired private TemplateService templates;
    @Autowired private MaterialFillService fill;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private TaskBindingService bindings;
    @Autowired private ExcelService excel;
    private long originalAssets;
    private long originalPlaces;
    private long ordinaryVersion;

    @BeforeAll
    void importT1() {
        asAdmin();
        try {
            templates.importT1Templates(true);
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
        assertEquals(1, header.getGroupLevels().size());
        assertEquals("2023年", header.getGroupLevels().get(0).get(0).getCaption());
        assertEquals("资产/设备>金额", header.getGroupLevels().get(0).get(1).getCaption());

        // 正斜杠仍按层级切分，导出时合并为两层表头
        var nested = HeaderAssembler.assemble(List.of(Map.of("headerPath", "2023年/管输")), true);
        assertEquals(2, nested.getGroupLevels().size());
        assertEquals("2023年", nested.getGroupLevels().get(0).get(0).getCaption());
        assertEquals("管输", nested.getGroupLevels().get(1).get(0).getCaption());
    }

    @Test
    void standardFilesKeepAllSlotsAndRoundTripIdentifierTextInNumericColumns() throws IOException {
        var assets = assetMaterial();
        var places = placeMaterial(false);
        save(assets, "ASSET_NAME", Map.of("COL_B", "西气东输", "COL_C_E1", "扩容支线"));
        save(places, "PLACE_NAME", Map.of("COL_C", "北京市", "COL_I_G1", "0007"));
        save(places, "ROW_9", Map.of("COL_C", "42"));

        byte[] assetFile = excel.exportOriginalLayout(assets.rel(), PERIOD);
        byte[] placeFile = excel.exportOriginalLayout(places.rel(), PERIOD);
        try (var a = workbook(assetFile); var p = workbook(placeFile)) {
            for (var book : List.of(a, p)) {
                assertEquals("PIPELINE_STANDARD_EXCEL_V1", metadata(book).get("format"));
                assertEquals("STANDARD", metadata(book).get("exportMode"));
                assertEquals(true, metadata(book).get("reimportable"));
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

        save(assets, "ASSET_NAME", Map.of("COL_B", "暂存值"));
        save(places, "PLACE_NAME", Map.of("COL_C", "临时地名", "COL_I_G1", "0"));
        save(places, "ROW_9", Map.of("COL_C", "1"));
        reimport(assets, assetFile);
        reimport(places, placeFile);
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
        try (var book = workbook(excel.exportPresentationLayout(assets.rel(), PERIOD))) {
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
        try (var book = workbook(excel.exportPresentationLayout(places.rel(), PERIOD))) {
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
        try (var book = workbook(excel.exportPresentationLayout(places.rel(), PERIOD))) {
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
        for (byte[] file : List.of(excel.exportPresentationLayout(assets.rel(), PERIOD),
                excel.exportMergedPresentation(List.of(assets.rel()), PERIOD))) {
            try (var book = workbook(file)) {
                Map<String, Object> meta = metadata(book);
                assertEquals("PRESENTATION", meta.get("exportMode"));
                assertEquals("PIPELINE_PRESENTATION_EXCEL_V1", meta.get("format"));
                assertEquals(false, meta.get("reimportable"));
                assertFalse(meta.containsKey("blocks"));
            }
            var ex = assertThrows(BizException.class, () -> excel.previewImport(assets.rel(), file, "SYNC_KEYS", List.of()));
            assertEquals("VALIDATION_ERROR", ex.getCode());
            assertTrue(ex.getMessage().contains("不支持标准回导"));
            assertTrue(ex.getMessage().contains("导出原版式Excel"));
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
        try (var book = workbook(excel.exportMergedPresentation(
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
        bindings.ensureDefaultQueryMaterial(1001L);
        long queryRel = materialRel("Q-01");
        var ex = assertThrows(BizException.class, () -> excel.exportMergedPresentation(List.of(assets.rel(), queryRel), PERIOD));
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
            templates.saveDraft(draftId, Map.of("blocks", List.of(block)));
            templates.ensureTable49PresetStructure();
            block = firstBlock(templates.getVersionDetail(draftId));
            assertEquals(imported, map(map(block, "reportInfo"), "dynamicHeaderExport"));

            var overrides = map(map(block, "reportInfo"), "dynamicHeaderExport");
            overrides.put("emptySlotPolicy", "KEEP_TEMPLATE");
            overrides.put("sourceItemCode", "MISSING_CODE");
            overrides.put("sourceItemKey", "MISSING_KEY");
            templates.saveDraft(draftId, Map.of("blocks", List.of(block)));
            templates.ensureTable49PresetStructure();
            Map<String, Object> stored = firstBlock(templates.getVersionDetail(draftId));
            assertEquals(overrides, map(map(stored, "reportInfo"), "dynamicHeaderExport"));
            assertEquals(1L, list(stored, "items").stream().filter(i -> code.equals(i.get("itemCode"))).count());
            assertTrue(templates.checkDraft(draftId).stream().anyMatch(issue ->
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
        return id(templates.listTemplates("COST_0e182f78_" + shortCode, "COMMON", null).get(0), "latestVersionGid");
    }

    private Map<String, Object> draftOf(long version) {
        return templates.createDraftFromPublished(id(templates.getVersionDetail(version), "tmplGid"), version);
    }

    private long publishEdit(long version, Consumer<Map<String, Object>> edit) {
        var draft = draftOf(version);
        var block = firstBlock(draft);
        edit.accept(block);
        long draftId = id(draft, "tmplVersionGid");
        var saved = templates.saveDraft(draftId, Map.of("blocks", List.of(block)));
        templates.publishDraft(draftId, ((Number) saved.get("draftRev")).intValue(), "PUBLISH-" + draftId);
        return draftId;
    }

    private Material bind(long version, String code, String name) {
        bindings.registerNewMaterial(1001L, code, name, "", version, List.of("ORG_EAST"), false);
        return new Material(materialRel(code), firstBlock(templates.getVersionDetail(version)));
    }

    private long materialRel(String code) {
        var materials = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
        return id(list(materials, "items").stream().filter(m -> code.equals(m.get("costMonitorId"))).findFirst().orElseThrow(), "relUnitGid");
    }

    private void save(Material material, String itemCode, Map<String, Object> values) {
        var row = Map.of("itemKey", item(material.block(), itemCode).get("itemKey"), "values", values);
        fill.saveBlockData(material.rel(), "MAIN", Map.of("periodKey", PERIOD, "rows", List.of(row)));
    }

    private Map<String, Object> values(Material material, String itemCode) {
        var rows = list(fill.loadBlockRows(material.rel(), material.block(), PERIOD, 1, 1000), "rows");
        return map(rows.stream().filter(r -> itemCode.equals(r.get("itemCode"))).findFirst().orElseThrow(), "values");
    }

    private void reimport(Material material, byte[] file) {
        var preview = excel.previewImport(material.rel(), file, "SYNC_KEYS", List.of());
        assertEquals("COMMITTED", excel.commitImport(id(preview, "execGid")).get("status"));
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
        return JsonUtils.parseMap(json.toString());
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
