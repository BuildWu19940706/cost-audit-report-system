package com.pipeline.report;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.JsonUtils;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.task.TaskBindingService;
import com.pipeline.report.module.template.TemplateService;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:detail_excel_control;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class DetailBlockControlAndSingleExportTest {
    @Autowired MockMvc mvc;
    @Autowired MenuAuthAdapter users;
    @Autowired TemplateService templates;
    @Autowired TaskBindingService bindings;
    @Autowired MaterialFillService fill;
    @Autowired JdbcTemplate jdbc;
    private String url;
    private long version;
    private long rel;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void prepare() {
        UserContext.set(users.loadUserByUsername("admin"));
        var template = templates.createTemplate(Map.of("tmplCode", "CONTROL", "tmplName", "独立开关", "scopeType", "COMMON",
                "blocks", List.of(block("A"), block("B"), block("C"))));
        var blocks = (List<Map<String, Object>>) template.get("blocks");
        for (var block : blocks) {
            String key = block.get("blockKey").toString();
            block.put("fields", List.of(Map.of("fieldKey", key + "_name", "fieldCode", "name",
                    "headerPath", "合同信息", "fieldName", "合同名称", "dataType", "TEXT")));
            block.put("queryConfig", switch (key) {
                case "B" -> Map.of("allowManualAdd", false, "allowExcelImport", true, "allowMultiOrgSelect", true);
                case "C" -> Map.of("allowExcelImport", false);
                default -> Map.of();
            });
        }
        version = ((Number) template.get("tmplVersionGid")).longValue();
        var saved = templates.saveDraft(version, Map.of("blocks", blocks));
        templates.publishDraft(version, ((Number) saved.get("draftRev")).intValue(), "PUB-CONTROL");
        var material = bindings.registerNewMaterial(1001L, "CONTROL", "合同资料", "", version, List.of("ORG_EAST", "ORG_NORTH"), false);
        rel = jdbc.queryForObject("SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID=2001 AND SOURCE_INDEX_GID=? AND SOURCE_COMP_ID='ORG_EAST'",
                Long.class, material.get("sourceIndexGid"));
        url = "/api/v1/materials/" + rel;
        fill.saveBlockData(rel, "A", Map.of("rows", List.of(Map.of("values", Map.of("name", "原有合同")))));
    }

    private Map<String, Object> block(String key) {
        return Map.of("blockKey", key, "blockName", "合同块" + key, "tableType", "DETAIL", "storageMode", "DTL_JSON");
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    private byte[] export(String key) throws Exception {
        var request = post(url + "/export").param("exportMode", "STANDARD");
        if (key != null) request.param("blockKey", key).param("singleBlock", "true");
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
    }

    private MockMultipartHttpServletRequestBuilder preview(byte[] bytes, String target, String mode) {
        var request = multipart(url + "/import/preview").file(new MockMultipartFile("file", "合同.xlsx",
                "application/octet-stream", bytes));
        request.param("detailImportMode", mode);
        if (target != null) request.param("targetBlockKey", target);
        return request;
    }

    private Map<String, Object> metadata(Workbook workbook, String name) {
        Sheet sheet = workbook.getSheet(name);
        assertNotNull(sheet);
        assertTrue(workbook.isSheetHidden(workbook.getSheetIndex(sheet)));
        var json = new StringBuilder();
        sheet.forEach(row -> json.append(row.getCell(0).getStringCellValue()));
        return JsonUtils.parseMap(json.toString());
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> metadataBlocks(Map<String, Object> meta) {
        return (List<Map<String, Object>>) meta.get("blocks");
    }

    // @feature excel-io @rule AT71
    @ParameterizedTest
    @ValueSource(strings = {"APPEND", "SYNC_KEYS", "REPLACE_PERIOD"})
    void importAddsRowsToOnlyTheSelectedBlockWhenManualAddIsDisabled(String mode) throws Exception {
        mvc.perform(patch(url + "/blocks/B").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rows\":[{\"values\":{\"name\":\"手工新增\"}}]}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        byte[] edited;
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(export("B")));
             var out = new ByteArrayOutputStream()) {
            var meta = metadata(wb, "__RPT_META__");
            assertEquals(true, meta.get("singleBlockExport"));
            assertEquals("B", meta.get("targetBlockKey"));
            assertEquals(true, meta.get("reimportable"));
            var blocks = metadataBlocks(meta);
            assertEquals(List.of("B"), blocks.stream().map(b -> b.get("blockKey")).toList());
            int start = ((Number) blocks.get(0).get("dataStartRow")).intValue();
            Sheet data = wb.getSheetAt(0);
            assertEquals("合同名称", data.getRow(start - 1).getCell(0).getStringCellValue());
            assertEquals("合同信息", data.getRow(start - 2).getCell(0).getStringCellValue());
            for (var row : data) for (var cell : row) {
                assertFalse(List.of("原有合同", "合同块A", "合同块C").contains(cell.toString()));
            }
            data.createRow(start).createCell(0).setCellValue("离线新增");
            wb.write(out);
            edited = out.toByteArray();
        }
        var response = mvc.perform(preview(edited, "B", mode)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.blocks.length()").value(1)).andExpect(jsonPath("$.data.blocks[0].blockKey").value("B"))
                .andExpect(jsonPath("$.data.insertCount").value(1)).andReturn().getResponse();
        var data = (Map<?, ?>) JsonUtils.parseMap(response.getContentAsString()).get("data");
        mvc.perform(post("/api/v1/import-executions/" + data.get("execGid") + "/commit"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("COMMITTED"));
        assertEquals("离线新增", storedName("B"));
        assertEquals("原有合同", storedName("A"));
    }

    private Object storedName(String key) {
        var json = jdbc.queryForObject("SELECT DATA_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID=? AND BLOCK_KEY=? AND PERIOD_KEY='TASK_PERIOD'",
                String.class, rel, key);
        return JsonUtils.parseMap(json).get("name");
    }

    // @feature excel-io @rule AT71
    @Test
    void strictPreviewRejectsWholeReportAndOtherBlockEvenWithSameFields() throws Exception {
        byte[] whole = export(null);
        try (var wb = WorkbookFactory.create(new ByteArrayInputStream(whole))) {
            var meta = metadata(wb, "__RPT_META__");
            assertNotEquals(true, meta.get("singleBlockExport"));
            assertEquals(3, metadataBlocks(meta).size());
        }
        for (var bytes : List.of(whole, export("A"))) {
            mvc.perform(preview(bytes, "B", "SYNC_KEYS")).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                    .andExpect(jsonPath("$.message").value("当前数据块仅支持回导由本块导出的单块标准 Excel，请先在本块导出标准 Excel 后再回导"));
        }
    }

    // @feature excel-io @rule AT71
    @Test
    void standardExportAndPreviewRequireAnExistingTargetBlock() throws Exception {
        mvc.perform(post(url + "/export").param("blockKey", "UNKNOWN").param("singleBlock", "true"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(preview(export("A"), "UNKNOWN", "SYNC_KEYS")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    // @feature excel-io @rule AT70
    @Test
    void importSwitchAppliesToTargetedAndLegacyPreviews() throws Exception {
        mvc.perform(patch(url + "/blocks/C").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rows\":[{\"values\":{\"name\":\"手动录入合同\"}}]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.upsertedCount").value(1));
        mvc.perform(preview(export("C"), "C", "APPEND")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value("模板已禁止该明细块 Excel 导入"));
        mvc.perform(preview(export(null), null, "APPEND")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value("模板已禁止明细块「合同块C」Excel 导入"));
        mvc.perform(preview(export("A"), "A", "SYNC_KEYS")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.updateCount").value(1));
    }

    // @feature excel-io @rule AT70
    @Test
    void commitRechecksImportSwitchBeforeWriting() throws Exception {
        var preview = mvc.perform(preview(export("A"), "A", "APPEND")).andExpect(status().isOk()).andReturn().getResponse();
        var data = (Map<?, ?>) JsonUtils.parseMap(preview.getContentAsString()).get("data");
        jdbc.update("UPDATE OOS_PC_RPT_TMPL_BLOCK SET BLOCK_CONFIG_JSON=? WHERE TMPL_VERSION_GID=? AND BLOCK_KEY='A'",
                "{\"queryConfig\":{\"allowExcelImport\":false}}", version);
        mvc.perform(post("/api/v1/import-executions/" + data.get("execGid") + "/commit")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertEquals("原有合同", storedName("A"));
    }

    // @feature excel-io @rule AT71
    @Test
    void mergedBlockExportKeepsTemplateFirstColumnAndRejectsReimport() throws Exception {
        var response = mvc.perform(post(url + "/export").param("compIds", "ORG_EAST", "ORG_NORTH")
                        .param("singleBlock", "true").param("blockKey", "B")).andExpect(status().isOk()).andReturn().getResponse();
        byte[] bytes = response.getContentAsByteArray();
        try (var wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            var meta = metadata(wb, "__RPT_META__");
            assertEquals(true, meta.get("reimportable"));
            assertEquals(true, meta.get("multiOrgUpdateOnly"));
            var blocks = metadataBlocks(meta);
            assertEquals(List.of("B"), blocks.stream().map(b -> b.get("blockKey")).toList());
            int start = ((Number) blocks.get(0).get("dataStartRow")).intValue();
            assertEquals("合同名称", wb.getSheetAt(0).getRow(start - 1).getCell(0).getStringCellValue());
        }
        // 多单位合并单块标准文件禁止 APPEND 新增导入（仅允许 UPDATE_ONLY 覆盖更新）
        mvc.perform(preview(bytes, "B", "APPEND")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }
}
