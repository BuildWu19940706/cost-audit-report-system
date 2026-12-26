package com.pipeline.report;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.module.fill.application.InstanceStateUseCase;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.calc.facade.CalcFacade;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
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
    @Autowired MenuAuthPort users;
    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired FillDataFacade fillDataFacade;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @Autowired InstanceStateUseCase instanceStateUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired CalcFacade calcFacade;
    @Autowired JdbcTemplate jdbc;
    private String url;
    private long version;
    private long rel;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void prepare() {
        UserContext.set(users.loadUserByUsername("admin"));
        var template = templateCatalogService.createTemplate(Map.of("tmplCode", "CONTROL", "tmplName", "独立开关", "scopeType", "COMMON",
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
        var saved = templateDraftService.saveDraft(version, Map.of("blocks", blocks));
        templatePublishService.publishDraft(version, ((Number) saved.get("draftRev")).intValue(), "PUB-CONTROL");
        var material = bindingUseCase.registerNewMaterial(1001L, "CONTROL", "合同资料", "", version, List.of("ORG_EAST", "ORG_NORTH"), false);
        rel = jdbc.queryForObject("SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID=2001 AND SOURCE_INDEX_GID=? AND SOURCE_COMP_ID='ORG_EAST'",
                Long.class, material.get("sourceIndexGid"));
        url = "/api/v1/materials/" + rel;
        saveBlockUseCase.saveBlockData(rel, "A", Map.of("rows", List.of(Map.of("values", Map.of("name", "原有合同")))));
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
        return JsonCodec.parseMap(json.toString());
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
        var data = (Map<?, ?>) JsonCodec.parseMap(response.getContentAsString()).get("data");
        mvc.perform(post("/api/v1/import-executions/" + data.get("execGid") + "/commit"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("COMMITTED"));
        assertEquals("离线新增", storedName("B"));
        assertEquals("原有合同", storedName("A"));
    }

    private Object storedName(String key) {
        var json = jdbc.queryForObject("SELECT DATA_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID=? AND BLOCK_KEY=? AND PERIOD_KEY='YEAR:2025'",
                String.class, rel, key);
        return JsonCodec.parseMap(json).get("name");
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
        mvc.perform(preview(whole, "B", "SYNC_KEYS")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value("整表导出文件不支持回导。请进入对应数据块，下载标准回导文件后再上传。"));
        mvc.perform(preview(export("A"), "B", "SYNC_KEYS")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value("当前数据块仅支持回导由本块导出的标准回导文件，请先在本块下载标准回导文件后再回导"));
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
                .andExpect(jsonPath("$.message").value("整表导出文件不支持回导。请进入对应数据块，下载标准回导文件后再上传。"));
        mvc.perform(preview(export("A"), "A", "SYNC_KEYS")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.updateCount").value(1));
    }

    // @feature excel-io @rule AT70
    @Test
    void commitRechecksImportSwitchBeforeWriting() throws Exception {
        var preview = mvc.perform(preview(export("A"), "A", "APPEND")).andExpect(status().isOk()).andReturn().getResponse();
        var data = (Map<?, ?>) JsonCodec.parseMap(preview.getContentAsString()).get("data");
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

    // 覆盖规则：FIX-W1-02 —— DTL_JSON 与 ENTITY 持久化 VALUE_STATE_JSON（MANUAL_OVERRIDE / CALCULATED）
    @Test
    @SuppressWarnings("unchecked")
    void detailJsonAndEntityPersistManualOverrideAndHonorCalcForceOverwrite() {
        // 1. DTL_JSON 块：calcAmt = baseAmt * 2，允许人工覆盖
        Map<String, Object> dtlTmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "W1_02_DTL",
                "tmplName", "明细状态持久化测试",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "BLK_D", "blockName", "明细块", "tableType", "DETAIL", "storageMode", "DTL_JSON"))
        ));
        long dtlVer = ((Number) dtlTmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> dtlBlocks = (List<Map<String, Object>>) dtlTmpl.get("blocks");
        dtlBlocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_BASE", "fieldCode", "baseAmt", "fieldName", "基础金额", "dataType", "NUMBER", "editable", true),
                Map.of("fieldKey", "FK_CALC", "fieldCode", "calcAmt", "fieldName", "计算金额", "dataType", "NUMBER", "editable", true, "formulaOverridable", true)
        ));
        dtlBlocks.get(0).put("rules", List.of(Map.of(
                "ruleKey", "R_DOUBLE", "ruleName", "两倍计算", "rulePurpose", "CALC",
                "target", Map.of("fieldKey", "FK_CALC", "fieldCode", "calcAmt", "itemKey", "*"),
                "expression", Map.of("type", "BIN_OP", "op", "*",
                        "left", Map.of("type", "FIELD_REF", "fieldKey", "FK_BASE"),
                        "right", Map.of("type", "CONST", "value", "2")),
                "config", Map.of()
        )));
        Map<String, Object> dtlSaved = templateDraftService.saveDraft(dtlVer, Map.of("blocks", dtlBlocks));
        templatePublishService.publishDraft(dtlVer, ((Number) dtlSaved.get("draftRev")).intValue(), "PUB-W1-02-DTL");
        Map<String, Object> dtlMat = bindingUseCase.registerNewMaterial(1001L, "W1-02-DTL", "DTL状态测试资料", "", dtlVer, List.of("ORG_EAST"), false);
        long dtlRel = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID=2001 AND SOURCE_INDEX_GID=? AND SOURCE_COMP_ID='ORG_EAST'",
                Long.class, dtlMat.get("sourceIndexGid"));

        saveBlockUseCase.saveBlockData(dtlRel, "BLK_D", Map.of("rows", List.of(Map.of("recordKey", "R1", "values", Map.of("baseAmt", "50")))));
        calcFacade.executeCalculateInLockedTx(dtlRel, "BLK_D", "TASK_PERIOD", null, false, null);
        Map<String, Object> afterCalc = (Map<String, Object>) ((List<?>) ((Map<?, ?>) workspaceQuery.getMaterialDetail(dtlRel, "BLK_D", "TASK_PERIOD", 1, 20).get("data")).get("rows")).get(0);
        assertEquals("100", String.valueOf(((Map<?, ?>) afterCalc.get("values")).get("calcAmt")));
        assertEquals("CALCULATED", ((Map<?, ?>) afterCalc.get("valueStates")).get("calcAmt"));

        // 人工覆盖公式列（admin 具备 OVERRIDE_FORMULA）-> 落库 MANUAL_OVERRIDE
        saveBlockUseCase.saveBlockData(dtlRel, "BLK_D", Map.of("rows", List.of(Map.of("recordKey", "R1", "values", Map.of("baseAmt", "50", "calcAmt", "999")))));
        String dtlStateJson = jdbc.queryForObject("SELECT VALUE_STATE_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID=? AND RECORD_KEY='R1'", String.class, dtlRel);
        assertEquals("MANUAL_OVERRIDE", JsonCodec.parseMap(dtlStateJson).get("calcAmt"));

        // forceOverwriteManual=false 不覆盖人工值
        calcFacade.executeCalculateInLockedTx(dtlRel, "BLK_D", "TASK_PERIOD", null, false, null);
        Map<String, Object> keptRow = (Map<String, Object>) ((List<?>) ((Map<?, ?>) workspaceQuery.getMaterialDetail(dtlRel, "BLK_D", "TASK_PERIOD", 1, 20).get("data")).get("rows")).get(0);
        assertEquals("999", String.valueOf(((Map<?, ?>) keptRow.get("values")).get("calcAmt")));
        assertEquals("MANUAL_OVERRIDE", ((Map<?, ?>) keptRow.get("valueStates")).get("calcAmt"));

        // forceOverwriteManual=true 恢复公式值与 CALCULATED 状态
        calcFacade.executeCalculateInLockedTx(dtlRel, "BLK_D", "TASK_PERIOD", null, true, null);
        Map<String, Object> restoredRow = (Map<String, Object>) ((List<?>) ((Map<?, ?>) workspaceQuery.getMaterialDetail(dtlRel, "BLK_D", "TASK_PERIOD", 1, 20).get("data")).get("rows")).get(0);
        assertEquals("100", String.valueOf(((Map<?, ?>) restoredRow.get("values")).get("calcAmt")));
        assertEquals("CALCULATED", ((Map<?, ?>) restoredRow.get("valueStates")).get("calcAmt"));

        // 人工覆盖为与公式结果相同的值（先改 888 再改回 100）后，forceOverwriteManual=true 即使同值也必须恢复 CALCULATED
        saveBlockUseCase.saveBlockData(dtlRel, "BLK_D", Map.of("rows", List.of(Map.of("recordKey", "R1", "values", Map.of("baseAmt", "50", "calcAmt", "888")))));
        saveBlockUseCase.saveBlockData(dtlRel, "BLK_D", Map.of("rows", List.of(Map.of("recordKey", "R1", "values", Map.of("baseAmt", "50", "calcAmt", "100")))));
        assertEquals("MANUAL_OVERRIDE", JsonCodec.parseMap(jdbc.queryForObject(
                "SELECT VALUE_STATE_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID=? AND RECORD_KEY='R1'", String.class, dtlRel)).get("calcAmt"));
        calcFacade.executeCalculateInLockedTx(dtlRel, "BLK_D", "TASK_PERIOD", null, false, null);
        assertEquals("MANUAL_OVERRIDE", JsonCodec.parseMap(jdbc.queryForObject(
                "SELECT VALUE_STATE_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID=? AND RECORD_KEY='R1'", String.class, dtlRel)).get("calcAmt"));
        calcFacade.executeCalculateInLockedTx(dtlRel, "BLK_D", "TASK_PERIOD", null, true, null);
        assertEquals("CALCULATED", JsonCodec.parseMap(jdbc.queryForObject(
                "SELECT VALUE_STATE_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID=? AND RECORD_KEY='R1'", String.class, dtlRel)).get("calcAmt"));

        // 2. ENTITY 块（8002 特殊资产）：ACC_NET_VAL = ACC_ASSE_ORI_VAL * 0.5
        Map<String, Object> entTmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "W1_02_ENT",
                "tmplName", "实体状态持久化测试",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_E", "blockName", "实体块",
                        "tableType", "DETAIL", "storageMode", "ENTITY",
                        "businessType", "SPECIAL_ASSET", "resourceGid", 8002L))
        ));
        long entVer = ((Number) entTmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> entBlocks = (List<Map<String, Object>>) entTmpl.get("blocks");
        List<Map<String, Object>> entFields = new java.util.ArrayList<>();
        String oriKey = null;
        String netKey = null;
        for (Map<String, Object> f : (List<Map<String, Object>>) entBlocks.get(0).get("fields")) {
            Map<String, Object> copy = new java.util.LinkedHashMap<>(f);
            if ("ACC_ASSE_ORI_VAL".equals(copy.get("fieldCode"))) oriKey = String.valueOf(copy.get("fieldKey"));
            if ("ACC_NET_VAL".equals(copy.get("fieldCode"))) {
                netKey = String.valueOf(copy.get("fieldKey"));
                copy.put("formulaOverridable", true);
            }
            entFields.add(copy);
        }
        assertNotNull(oriKey);
        assertNotNull(netKey);
        entBlocks.get(0).put("fields", entFields);
        entBlocks.get(0).put("rules", List.of(Map.of(
                "ruleKey", "R_HALF", "ruleName", "净值折半", "rulePurpose", "CALC",
                "target", Map.of("fieldKey", netKey, "fieldCode", "ACC_NET_VAL", "itemKey", "*"),
                "expression", Map.of("type", "BIN_OP", "op", "*",
                        "left", Map.of("type", "FIELD_REF", "fieldKey", oriKey),
                        "right", Map.of("type", "CONST", "value", "0.5")),
                "config", Map.of("scale", 2)
        )));
        Map<String, Object> entSaved = templateDraftService.saveDraft(entVer, Map.of("blocks", entBlocks));
        templatePublishService.publishDraft(entVer, ((Number) entSaved.get("draftRev")).intValue(), "PUB-W1-02-ENT");
        Map<String, Object> entMat = bindingUseCase.registerNewMaterial(1001L, "W1-02-ENT", "ENTITY状态测试资料", "", entVer, List.of("ORG_EAST"), false);
        long entRel = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID=2001 AND SOURCE_INDEX_GID=? AND SOURCE_COMP_ID='ORG_EAST'",
                Long.class, entMat.get("sourceIndexGid"));

        saveBlockUseCase.saveBlockData(entRel, "BLK_E", Map.of("rows", List.of(Map.of(
                "recordKey", "E1",
                "values", Map.of("ASSET_CODE", "AST-1", "ASSET_NAME", "资产一", "ACC_ASSE_ORI_VAL", "200")))));
        calcFacade.executeCalculateInLockedTx(entRel, "BLK_E", "TASK_PERIOD", null, false, null);
        String entStateAfterCalc = jdbc.queryForObject(
                "SELECT VALUE_STATE_JSON FROM OOS_PC_SPEC_ASSET_CARD WHERE REL_UNIT_GID=? AND RECORD_KEY='E1'", String.class, entRel);
        assertEquals("CALCULATED", JsonCodec.parseMap(entStateAfterCalc).get("ACC_NET_VAL"));

        saveBlockUseCase.saveBlockData(entRel, "BLK_E", Map.of("rows", List.of(Map.of(
                "recordKey", "E1",
                "values", Map.of("ASSET_CODE", "AST-1", "ASSET_NAME", "资产一", "ACC_ASSE_ORI_VAL", "200", "ACC_NET_VAL", "777")))));
        String entStateAfterOverride = jdbc.queryForObject(
                "SELECT VALUE_STATE_JSON FROM OOS_PC_SPEC_ASSET_CARD WHERE REL_UNIT_GID=? AND RECORD_KEY='E1'", String.class, entRel);
        assertEquals("MANUAL_OVERRIDE", JsonCodec.parseMap(entStateAfterOverride).get("ACC_NET_VAL"));

        calcFacade.executeCalculateInLockedTx(entRel, "BLK_E", "TASK_PERIOD", null, false, null);
        Map<String, Object> entKept = (Map<String, Object>) ((List<?>) ((Map<?, ?>) workspaceQuery.getMaterialDetail(entRel, "BLK_E", "TASK_PERIOD", 1, 20).get("data")).get("rows")).get(0);
        assertEquals(0, new java.math.BigDecimal("777").compareTo(new java.math.BigDecimal(String.valueOf(((Map<?, ?>) entKept.get("values")).get("ACC_NET_VAL")))));
        assertEquals("MANUAL_OVERRIDE", ((Map<?, ?>) entKept.get("valueStates")).get("ACC_NET_VAL"));

        calcFacade.executeCalculateInLockedTx(entRel, "BLK_E", "TASK_PERIOD", null, true, null);
        Map<String, Object> entRestored = (Map<String, Object>) ((List<?>) ((Map<?, ?>) workspaceQuery.getMaterialDetail(entRel, "BLK_E", "TASK_PERIOD", 1, 20).get("data")).get("rows")).get(0);
        assertEquals(0, new java.math.BigDecimal("100").compareTo(new java.math.BigDecimal(String.valueOf(((Map<?, ?>) entRestored.get("values")).get("ACC_NET_VAL")))));
        assertEquals("CALCULATED", ((Map<?, ?>) entRestored.get("valueStates")).get("ACC_NET_VAL"));

        // ENTITY 同值人工覆盖后，forceOverwriteManual=true 同样恢复 CALCULATED
        saveBlockUseCase.saveBlockData(entRel, "BLK_E", Map.of("rows", List.of(Map.of(
                "recordKey", "E1", "values", Map.of("ASSET_CODE", "AST-1", "ASSET_NAME", "资产一", "ACC_ASSE_ORI_VAL", "200", "ACC_NET_VAL", "666")))));
        saveBlockUseCase.saveBlockData(entRel, "BLK_E", Map.of("rows", List.of(Map.of(
                "recordKey", "E1", "values", Map.of("ASSET_CODE", "AST-1", "ASSET_NAME", "资产一", "ACC_ASSE_ORI_VAL", "200", "ACC_NET_VAL", "100")))));
        assertEquals("MANUAL_OVERRIDE", JsonCodec.parseMap(jdbc.queryForObject(
                "SELECT VALUE_STATE_JSON FROM OOS_PC_SPEC_ASSET_CARD WHERE REL_UNIT_GID=? AND RECORD_KEY='E1'", String.class, entRel)).get("ACC_NET_VAL"));
        calcFacade.executeCalculateInLockedTx(entRel, "BLK_E", "TASK_PERIOD", null, true, null);
        assertEquals("CALCULATED", JsonCodec.parseMap(jdbc.queryForObject(
                "SELECT VALUE_STATE_JSON FROM OOS_PC_SPEC_ASSET_CARD WHERE REL_UNIT_GID=? AND RECORD_KEY='E1'", String.class, entRel)).get("ACC_NET_VAL"));
    }

    // 覆盖规则：FIX-W1-02 (P1-7) —— 原无值字段回传空白串不写 CLEARED、不落 null 键、不递增 DATA_REV
    @Test
    @SuppressWarnings("unchecked")
    void blankAbsentFieldDoesNotWriteClearedNullKeyOrBumpDataRev() {
        Map<String, Object> tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "W1_02_BLANK_ABSENT",
                "tmplName", "空白缺省字段不写状态测试",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "BLK_B", "blockName", "明细块", "tableType", "DETAIL", "storageMode", "DTL_JSON"))
        ));
        long ver = ((Number) tmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blks = (List<Map<String, Object>>) tmpl.get("blocks");
        blks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_NO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "revenueAmt", "fieldName", "收入", "dataType", "NUMBER", "editable", true)
        ));
        Map<String, Object> saved = templateDraftService.saveDraft(ver, Map.of("blocks", blks));
        templatePublishService.publishDraft(ver, ((Number) saved.get("draftRev")).intValue(), "PUB-W1-02-BLANK");
        Map<String, Object> mat = bindingUseCase.registerNewMaterial(1001L, "W1-02-BLANK", "空白不写状态资料", "", ver, List.of("ORG_EAST"), false);
        long relGid = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID=2001 AND SOURCE_INDEX_GID=? AND SOURCE_COMP_ID='ORG_EAST'",
                Long.class, mat.get("sourceIndexGid"));

        fillDataFacade.saveGeneratedBlockData(relGid, "BLK_B", Map.of("rows", List.of(Map.of(
                "recordKey", "R1", "values", Map.of("contractNo", "C-1")))), ChangeOrigin.FORMULA_CALC);
        Integer revBefore = jdbc.queryForObject(
                "SELECT DATA_REV FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID=?", Integer.class, relGid);

        Map<String, Object> res = saveBlockUseCase.saveBlockData(relGid, "BLK_B", Map.of("rows", List.of(Map.of(
                "recordKey", "R1", "values", Map.of("contractNo", "C-1", "revenueAmt", "   ")))));
        assertEquals(false, res.get("changed"));
        assertEquals(revBefore, jdbc.queryForObject(
                "SELECT DATA_REV FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID=?", Integer.class, relGid));
        Map<String, Object> rowDb = jdbc.queryForMap(
                "SELECT DATA_JSON, VALUE_STATE_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID=? AND RECORD_KEY='R1'", relGid);
        assertEquals(Map.of("contractNo", "C-1"), JsonCodec.parseMap(rowDb.get("DATA_JSON")));
        assertEquals(Map.of("contractNo", "FETCHED"), JsonCodec.parseMap(rowDb.get("VALUE_STATE_JSON")));
    }

    // 覆盖规则：FIX-W1-03 —— NO_BUSINESS 拦截空明细行 + 禁止纯空明细行 + BOOLEAN 解析与非法拦截
    @Test
    @SuppressWarnings("unchecked")
    void noBusinessBlocksEmptyDetailRowsAndBooleanParsingRejectsInvalidText() {
        Map<String, Object> tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "W1_03_GUARD",
                "tmplName", "空明细与布尔守卫测试",
                "scopeType", "COMMON",
                "blocks", List.of(
                        Map.of("blockKey", "BLK_DIM", "blockName", "维度块", "tableType", "DIMENSION", "storageMode", "DIM_JSON"),
                        Map.of("blockKey", "BLK_DTL", "blockName", "公共明细", "tableType", "DETAIL", "storageMode", "DTL_JSON"),
                        Map.of("blockKey", "BLK_ENT", "blockName", "实体明细", "tableType", "DETAIL", "storageMode", "ENTITY",
                                "businessType", "SPECIAL_ASSET", "resourceGid", 8002L)
                )
        ));
        long ver = ((Number) tmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blks = (List<Map<String, Object>>) tmpl.get("blocks");
        blks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "editable", false),
                Map.of("fieldKey", "FK_FLG", "fieldCode", "flag", "fieldName", "是否启用", "dataType", "BOOLEAN", "editable", true)
        ));
        blks.get(0).put("items", List.of(
                Map.of("itemKey", "I1", "itemCode", "01", "itemName", "项目一"),
                Map.of("itemKey", "I2", "itemCode", "02", "itemName", "项目二"),
                Map.of("itemKey", "I3", "itemCode", "03", "itemName", "项目三")
        ));
        blks.get(1).put("fields", List.of(
                Map.of("fieldKey", "FK_D_NAME", "fieldCode", "name", "fieldName", "名称", "dataType", "TEXT", "editable", true),
                Map.of("fieldKey", "FK_D_FLG", "fieldCode", "flag", "fieldName", "是否启用", "dataType", "BOOLEAN", "editable", true)
        ));
        Map<String, Object> saved = templateDraftService.saveDraft(ver, Map.of("blocks", blks));
        templatePublishService.publishDraft(ver, ((Number) saved.get("draftRev")).intValue(), "PUB-W1-03");
        Map<String, Object> mat = bindingUseCase.registerNewMaterial(1001L, "W1-03-MAT", "W1-03资料", "", ver, List.of("ORG_EAST"), false);
        long relGid = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID=2001 AND SOURCE_INDEX_GID=? AND SOURCE_COMP_ID='ORG_EAST'",
                Long.class, mat.get("sourceIndexGid"));

        // 1. NO_BUSINESS 后向 DTL_JSON 与 ENTITY 提交 [{"values": {}}] 必须拦截，且 hasAnyBusinessData 保持 false
        instanceStateUseCase.setBusinessState(relGid, "NO_BUSINESS", null);
        BizException dtlNoBiz = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(relGid, "BLK_DTL",
                Map.of("rows", List.of(Map.of("values", Map.of())))));
        assertEquals("FORBIDDEN", dtlNoBiz.getCode());
        BizException entNoBiz = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(relGid, "BLK_ENT",
                Map.of("rows", List.of(Map.of("values", Map.of())))));
        assertEquals("FORBIDDEN", entNoBiz.getCode());
        assertFalse(fillDataFacade.hasAnyBusinessData(relGid));

        // 撤销 NO_BUSINESS 后，直接插入纯空明细行仍应被拒绝
        instanceStateUseCase.setBusinessState(relGid, "HAS_DATA", null);
        BizException emptyDtl = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(relGid, "BLK_DTL",
                Map.of("rows", List.of(Map.of("values", Map.of())))));
        assertEquals("VALIDATION_ERROR", emptyDtl.getCode());
        BizException emptyEnt = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(relGid, "BLK_ENT",
                Map.of("rows", List.of(Map.of("values", Map.of())))));
        assertEquals("VALIDATION_ERROR", emptyEnt.getCode());

        // 2. BOOLEAN 字段："1"、"是"、1 在维度块与 DTL_JSON 块回读均为 true；"abc" 拒绝
        saveBlockUseCase.saveBlockData(relGid, "BLK_DIM", Map.of("rows", List.of(
                Map.of("itemKey", "I1", "values", Map.of("flag", "1")),
                Map.of("itemKey", "I2", "values", Map.of("flag", "是")),
                Map.of("itemKey", "I3", "values", Map.of("flag", 1))
        )));
        List<Map<String, Object>> dimRows = (List<Map<String, Object>>) ((Map<?, ?>) workspaceQuery.getMaterialDetail(relGid, "BLK_DIM", "TASK_PERIOD", 1, 20).get("data")).get("rows");
        for (Map<String, Object> r : dimRows) {
            assertEquals(Boolean.TRUE, ((Map<?, ?>) r.get("values")).get("flag"));
        }

        saveBlockUseCase.saveBlockData(relGid, "BLK_DTL", Map.of("rows", List.of(
                Map.of("recordKey", "B1", "values", Map.of("name", "一", "flag", "1")),
                Map.of("recordKey", "B2", "values", Map.of("name", "二", "flag", "是")),
                Map.of("recordKey", "B3", "values", Map.of("name", "三", "flag", 1))
        )));
        List<Map<String, Object>> dtlRows = (List<Map<String, Object>>) ((Map<?, ?>) workspaceQuery.getMaterialDetail(relGid, "BLK_DTL", "TASK_PERIOD", 1, 20).get("data")).get("rows");
        assertEquals(3, dtlRows.size());
        for (Map<String, Object> r : dtlRows) {
            assertEquals(Boolean.TRUE, ((Map<?, ?>) r.get("values")).get("flag"));
        }

        BizException badDimBool = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(relGid, "BLK_DIM",
                Map.of("rows", List.of(Map.of("itemKey", "I1", "values", Map.of("flag", "abc"))))));
        assertEquals("VALIDATION_ERROR", badDimBool.getCode());
        BizException badDtlBool = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(relGid, "BLK_DTL",
                Map.of("rows", List.of(Map.of("recordKey", "B1", "values", Map.of("flag", "abc"))))));
        assertEquals("VALIDATION_ERROR", badDtlBool.getCode());
    }
}
