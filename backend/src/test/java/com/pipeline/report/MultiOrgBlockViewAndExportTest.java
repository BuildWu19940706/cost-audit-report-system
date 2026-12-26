package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import org.apache.poi.ss.usermodel.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:multi_org_block;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class MultiOrgBlockViewAndExportTest {
    private static final String EAST = "ORG_EAST";
    private static final String NORTH = "ORG_NORTH";
    private static final String FILTERS = """
            {"kind":"合同","name":"abc","amount_min":9007199254740992.1,"amount_max":9007199254740992.2}
            """;
    @Autowired MockMvc mvc;
    @Autowired MenuAuthPort users;
    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired JdbcTemplate jdbc;
    private long east, north;
    private String url;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void prepare() {
        UserContext.set(users.loadUserByUsername("admin"));
        var template = templateCatalogService.createTemplate(Map.of("tmplCode", "MULTI_BLOCK", "tmplName", "合同台账", "scopeType", "COMMON",
                "blocks", List.of(block("B"), block("A"))));
        var blocks = (List<Map<String, Object>>) template.get("blocks");
        for (var block : blocks) {
            String key = block.get("blockKey").toString();
            block.put("queryConfig", Map.of("allowMultiOrgSelect", key.equals("B")));
            block.put("fields", List.of(field(key, "name", "合同名称", "LIKE"), field(key, "kind", "类别", "EQ"),
                    field(key, "amount", "金额", "RANGE")));
        }
        long version = ((Number) template.get("tmplVersionGid")).longValue();
        var saved = templateDraftService.saveDraft(version, Map.of("blocks", blocks));
        templatePublishService.publishDraft(version, ((Number) saved.get("draftRev")).intValue(), "PUB-MULTI");
        var material = bindingUseCase.registerNewMaterial(1001L, "MULTI-MAT", "合同资料", "", version, List.of(EAST, NORTH), false);
        String sql = "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?";
        east = jdbc.queryForObject(sql, Long.class, material.get("sourceIndexGid"), EAST);
        north = jdbc.queryForObject(sql, Long.class, material.get("sourceIndexGid"), NORTH);
        url = "/api/v1/materials/" + east;
        saveBlockUseCase.saveBlockData(east, "B", Map.of("rows", List.of(
                row("AbC-华东", "合同", "9007199254740992.1"), row("abc-类别不同", "合同附件", "9007199254740992.1"),
                row("其他名称", "合同", "9007199254740992.1"), row("abc-偏小", "合同", "9007199254740992.09"))));
        saveBlockUseCase.saveBlockData(north, "B", Map.of("rows", List.of(
                row("ABC-华北", "合同", "9007199254740992.2"), row("abc-偏大", "合同", "9007199254740992.21"),
                row("abc-无数值", "合同", "待核"), row("abc-空", "合同", ""))));
        saveBlockUseCase.saveBlockData(east, "A", Map.of("rows", List.of(row("主单位单选块", "合同", "1"))));
        saveBlockUseCase.saveBlockData(north, "A", Map.of("rows", List.of(row("其他单位单选块", "合同", "2"))));
    }

    private Map<String, Object> block(String key) {
        return Map.of("blockKey", key, "blockName", "数据块" + key, "tableType", "DETAIL", "storageMode", "DTL_JSON");
    }

    private Map<String, Object> field(String block, String code, String name, String mode) {
        return Map.of("fieldKey", block + "_" + code, "fieldCode", code, "fieldName", name, "dataType", "TEXT",
                "queryable", true, "queryMode", mode);
    }

    private Map<String, Object> row(String name, String kind, String amount) {
        return Map.of("values", Map.of("name", name, "kind", kind, "amount", amount));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    // @feature fill-workspace @rule AT68
    @Test
    void filterAndPageAcrossUnits() throws Exception {
        mvc.perform(get(url + "/multi-org-data").param("blockKey", "B").param("compIds", EAST, NORTH))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(8))
                .andExpect(jsonPath("$.data.pageNum").value(1)).andExpect(jsonPath("$.data.pageSize").value(50));
        mvc.perform(get(url + "/multi-org-data").param("blockKey", "B").param("compIds", EAST, NORTH)
                        .param("filtersJson", FILTERS).param("pageNum", "2").param("pageSize", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.multiOrgReadOnly").value(true))
                .andExpect(jsonPath("$.data.selectedCompIds[0]").value(EAST)).andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.pageNum").value(2)).andExpect(jsonPath("$.data.pageSize").value(1))
                .andExpect(jsonPath("$.data.rows.length()").value(1)).andExpect(jsonPath("$.data.rows[0].sourceCompId").value(NORTH))
                .andExpect(jsonPath("$.data.rows[0].sourceCompName").isNotEmpty())
                .andExpect(jsonPath("$.data.rows[0].relUnitGid").value(String.valueOf(north)))
                .andExpect(jsonPath("$.data.rows[0].values.name").value("ABC-华北"));
        mvc.perform(get(url + "/multi-org-data").param("blockKey", "B").param("compIds", EAST, NORTH)
                        .param("pageNum", "2147483647").param("pageSize", "11000"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.pageSize").value(10000))
                .andExpect(jsonPath("$.data.rows.length()").value(0));
    }

    @Test
    void readPastLegacyFiveThousandRowLimit() throws Exception {
        jdbc.update("DELETE FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID IN (?, ?) AND BLOCK_KEY = 'B' AND PERIOD_KEY = 'YEAR:2025'", east, north);
        jdbc.update("""
                INSERT INTO OOS_PC_RPT_DTL_DATA
                    (DTL_DATA_GID, REL_UNIT_GID, BLOCK_KEY, RECORD_KEY, PERIOD_KEY, SORT_NO, DATA_JSON,
                     VALUE_STATE_JSON, LINEAGE_JSON, FOUNDER, LS_MODIFIER)
                SELECT -(2000000 + X), ?, 'B', CONCAT('R', X), 'YEAR:2025', X, '{}', '{}', '{}', 'test', 'test'
                FROM SYSTEM_RANGE(1, 5001)
                """, east);
        var legacy = workspaceQuery.getMultiOrgBlockData(east, "B", "YEAR:2025", List.of(EAST, NORTH));
        assertEquals(5001, legacy.get("total"));
        assertEquals(5000, ((List<?>) legacy.get("rows")).size());
        mvc.perform(get(url + "/multi-org-data").param("blockKey", "B").param("compIds", EAST, NORTH)
                        .param("periodKey", "YEAR:2025").param("pageNum", "2").param("pageSize", "5000"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(5001))
                .andExpect(jsonPath("$.data.rows.length()").value(1))
                .andExpect(jsonPath("$.data.rows[0].recordKey").value("R5001"));
    }

    @Test
    void rejectOutsideScopeAndDisabledExport() throws Exception {
        mvc.perform(get(url + "/multi-org-data").header("X-User", "east_filler").param("blockKey", "B").param("compIds", EAST, NORTH))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post(url + "/export").header("X-User", "east_filler").param("blockKey", "B").param("compIds", EAST, NORTH))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post(url + "/export").param("blockKey", "A").param("singleBlock", "true").param("compIds", EAST, NORTH))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    // @feature excel-io @rule AT69 @rule AT107 @rule AT108 @rule AT109
    @Test
    void exportFilteredRowsWithOriginalColumns() throws Exception {
        // 1. CR-026 AT107/AT108：整表标准导出始终仅按主单位全表导出、忽略块选多单位与临时筛选，且标记 reimportable=false 禁止回导
        byte[] wholeBytes = mvc.perform(post(url + "/export").param("compIds", EAST, NORTH).param("filtersJson", FILTERS))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(wholeBytes))) {
            var meta = metadata(wb, "__RPT_META__");
            assertEquals(false, meta.get("reimportable"));
            assertFalse(meta.containsKey("multiOrgExport"));
            assertBlock(wb, meta, "B", List.of("AbC-华东", "abc-类别不同", "其他名称", "abc-偏小"));
            assertBlock(wb, meta, "A", List.of("主单位单选块"));
        }
        mvc.perform(multipart(url + "/import/preview")
                        .file(new MockMultipartFile("file", "整表.xlsx", "application/octet-stream", wholeBytes))
                        .param("targetBlockKey", "B")
                        .param("detailImportMode", "SYNC_KEYS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("整表导出文件不支持回导")));

        // 2. CR-026 AT109：多单位单块标准回导文件按已生效条件导出命中行，标记 singleBlockExport=true + multiOrgUpdateOnly=true，仅允许 UPDATE_ONLY
        byte[] multiBlockStd = mvc.perform(post(url + "/export")
                        .param("blockKey", "B").param("singleBlock", "true")
                        .param("compIds", EAST, NORTH).param("filtersJson", FILTERS))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(multiBlockStd))) {
            var meta = metadata(wb, "__RPT_META__");
            assertEquals(true, meta.get("reimportable"));
            assertEquals(true, meta.get("singleBlockExport"));
            assertEquals("B", meta.get("targetBlockKey"));
            assertEquals(true, meta.get("multiOrgUpdateOnly"));
            assertBlock(wb, meta, "B", List.of("AbC-华东", "ABC-华北"));
        }
        mvc.perform(multipart(url + "/import/preview")
                        .file(new MockMultipartFile("file", "多单位本块.xlsx", "application/octet-stream", multiBlockStd))
                        .param("targetBlockKey", "B")
                        .param("detailImportMode", "SYNC_KEYS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("UPDATE_ONLY")));

        // 3. 单单位本块标准回导文件（singleBlock=true）忽略页面筛选，输出本块全量且可回导
        byte[] singleBlockStd = mvc.perform(post(url + "/export")
                        .param("blockKey", "B").param("singleBlock", "true")
                        .param("compIds", EAST).param("filtersJson", FILTERS))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(singleBlockStd))) {
            var meta = metadata(wb, "__RPT_META__");
            assertEquals(true, meta.get("reimportable"));
            assertEquals(true, meta.get("singleBlockExport"));
            assertEquals("B", meta.get("targetBlockKey"));
            assertBlock(wb, meta, "B", List.of("AbC-华东", "abc-类别不同", "其他名称", "abc-偏小"));
        }
    }

    private Map<String, Object> metadata(Workbook wb, String name) {
        Sheet sheet = wb.getSheet(name);
        assertNotNull(sheet);
        assertTrue(wb.isSheetHidden(wb.getSheetIndex(sheet)));
        StringBuilder json = new StringBuilder();
        sheet.forEach(r -> json.append(r.getCell(0).getStringCellValue()));
        return JsonCodec.parseMap(json.toString());
    }

    @SuppressWarnings("unchecked")
    private void assertBlock(Workbook wb, Map<String, Object> meta, String key, List<String> names) {
        var blocks = (List<Map<String, Object>>) meta.get("blocks");
        var block = blocks.stream().filter(b -> key.equals(b.get("blockKey"))).findFirst().orElseThrow();
        int start = ((Number) block.get("dataStartRow")).intValue();
        int end = ((Number) block.get("dataEndRow")).intValue();
        Sheet sheet = wb.getSheetAt(0);
        Row header = sheet.getRow(start - 1);
        assertEquals(3, header.getLastCellNum());
        assertEquals("合同名称", header.getCell(0).getStringCellValue());
        assertEquals(names.size(), end - start + 1);
        for (int i = 0; i < names.size(); i++) assertEquals(names.get(i), sheet.getRow(start + i).getCell(0).getStringCellValue());
    }
}
