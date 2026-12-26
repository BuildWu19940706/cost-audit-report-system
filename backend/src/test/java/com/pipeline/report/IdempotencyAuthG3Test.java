package com.pipeline.report;
import com.pipeline.report.module.fill.application.InstanceStateUseCase;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fetch.application.FetchPreviewUseCase;
import com.pipeline.report.module.fetch.application.FetchCommitUseCase;
import com.pipeline.report.module.excel.application.StageImportUseCase;
import com.pipeline.report.module.excel.application.ExportWorkbookUseCase;
import com.pipeline.report.module.excel.application.CommitImportUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.identity.UserContext;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:g3;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("local")
class IdempotencyAuthG3Test {
    @Autowired MockMvc mvc;
    @Autowired MenuAuthPort users;
    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @Autowired InstanceStateUseCase instanceStateUseCase;
    @Autowired FetchCommitUseCase fetchCommitUseCase;
    @Autowired FetchPreviewUseCase fetchPreviewUseCase;
    @Autowired CommitImportUseCase commitImportUseCase;
    @Autowired ExportWorkbookUseCase exportWorkbookUseCase;
    @Autowired StageImportUseCase stageImportUseCase;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void login() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void cleanup() {
        UserContext.clear();
    }

    // @feature fetch @rule AT66
    @Test
    void fetchReplayRequiresBothMenuAndJurisdictionEvenAfterCommit() throws Exception {
        var block = detail("D");
        block.put("fetchPlans", List.of(Map.of("planKey", "FP", "planName", "合同取数", "resourceGid", 8202L,
                "writeStrategy", "SYNC_KEYS", "emptyPolicy", "KEEP", "periodMode", "TASK_WIDE",
                "keyFields", List.of("contractNo"),
                "mappings", List.of(Map.of("sourceField", "contractNo", "targetField", "contractNo")))));
        long id = material("G3_FETCH", List.of(block));
        long exec = ((Number) fetchPreviewUseCase.previewFetch(id, "D", "FP", "TASK_PERIOD", Map.of(), null).get("execGid")).longValue();
        assertEquals("COMMITTED", fetchCommitUseCase.commitFetch(exec, null).get("status"));
        instanceStateUseCase.setSingleFreeze(id, true);
        String path = "/api/v1/executions/" + exec + "/commit";
        forbidden(path, "north_filler");
        forbidden(path, "east_reviewer");
        replay(path);
    }

    // @feature excel-io @rule AT20 @rule AT108 @rule AT109
    @Test
    void standardImportAdvancesRevisionPerBlockAndGuardsReplay() throws Exception {
        long id = material("G3_IMPORT", List.of(detail("A"), detail("B")));
        for (String block : List.of("A", "B")) {
            saveBlockUseCase.saveBlockData(id, block, Map.of("rows", List.of(Map.of("values", Map.of("contractNo", block)))));
        }
        // 整表文件禁止回导（AT108）
        byte[] wholeFile = exportWorkbookUseCase.exportMaterial(id, "TASK_PERIOD", "STANDARD", null, java.util.List.of(), Map.of(), false, false);
        org.junit.jupiter.api.Assertions.assertThrows(com.pipeline.report.shared.error.BizException.class,
                () -> stageImportUseCase.previewImport(id, wholeFile, "REPLACE_PERIOD", List.of(), "A", null));

        // 逐块标准回导文件：修订号递增、已提交执行经鉴权可幂等重放且越权拒绝
        int rev = jdbc.queryForObject("SELECT DATA_REV FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?",
                Integer.class, id);
        long lastExec = 0L;
        for (String blk : List.of("A", "B")) {
            byte[] file = exportWorkbookUseCase.exportMaterial(id, "TASK_PERIOD", "STANDARD", blk, java.util.List.of(), Map.of(), true, false);
            lastExec = ((Number) stageImportUseCase.previewImport(id, file, "REPLACE_PERIOD", List.of(), blk, null).get("execGid")).longValue();
            var result = commitImportUseCase.commitImport(lastExec);
            assertEquals("COMMITTED", result.get("status"));
            assertEquals(1, result.get("totalUpserted"));
            rev++;
            assertEquals(rev, result.get("dataRev"));
        }
        instanceStateUseCase.setSingleFreeze(id, true);
        String path = "/api/v1/import-executions/" + lastExec + "/commit";
        forbidden(path, "north_filler");
        replay(path);
    }

    // @feature excel-io @rule AT73
    @Test
    void multiOrgReplayAlsoChecksUnitsOtherThanTheExportingUnit() throws Exception {
        var block = detail("D");
        block.put("queryConfig", Map.of("allowMultiOrgSelect", true, "excelImportPolicy", "UPDATE_ONLY"));
        long east = material("G3_MULTI", List.of(block));
        long north = jdbc.queryForObject("""
                SELECT n.REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT n JOIN OOS_PC_SOURCE_IND_REL_UNIT e
                    ON n.SOURCE_INDEX_GID = e.SOURCE_INDEX_GID AND n.DATA_VERSION_GID = e.DATA_VERSION_GID
                 WHERE e.REL_UNIT_GID = ? AND n.SOURCE_COMP_ID = 'ORG_NORTH'
                """, Long.class, east);
        saveBlockUseCase.saveBlockData(north, "D", Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "原编号")))));
        byte[] file = exportWorkbookUseCase.exportMaterial(east, "TASK_PERIOD", "STANDARD", "D",
                List.of("ORG_EAST", "ORG_NORTH"), Map.of(), true);
        var bytes = new ByteArrayOutputStream();
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(file))) {
            var cell = workbook.getSheetAt(0).getRow(1).getCell(0);
            assertEquals("原编号", cell.getStringCellValue());
            cell.setCellValue("华北新编号");
            workbook.write(bytes);
        }
        var preview = stageImportUseCase.previewImport(east, bytes.toByteArray(), "UPDATE_ONLY", List.of(), "D", null);
        long exec = ((Number) preview.get("execGid")).longValue();
        assertEquals(1, commitImportUseCase.commitImport(exec).get("totalUpserted"));
        String path = "/api/v1/import-executions/" + exec + "/commit";
        forbidden(path, "east_filler");
        replay(path);
    }

    private void forbidden(String path, String username) throws Exception {
        mvc.perform(post(path).header("X-User", username))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.data.idempotent").doesNotExist());
    }

    private void replay(String path) throws Exception {
        mvc.perform(post(path).header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMMITTED"))
                .andExpect(jsonPath("$.data.idempotent").value(true));
    }

    private Map<String, Object> detail(String key) {
        return new LinkedHashMap<>(Map.of("blockKey", key, "blockName", "合同" + key, "tableType", "DETAIL",
                "storageMode", "DTL_JSON", "fields", List.of(Map.of("fieldKey", "F_" + key, "fieldCode", "contractNo",
                        "fieldName", "合同编号", "dataType", "TEXT", "editable", true, "visible", true))));
    }

    private long material(String code, List<Map<String, Object>> blocks) {
        var draft = templateCatalogService.createTemplate(Map.of("tmplCode", code, "tmplName", code, "tableType", "DETAIL"));
        long version = ((Number) draft.get("tmplVersionGid")).longValue();
        var saved = templateDraftService.saveDraft(version, Map.of("blocks", blocks));
        templatePublishService.publishDraft(version, ((Number) saved.get("draftRev")).intValue(), code);
        var material = bindingUseCase.registerNewMaterial(1001L, code, code, "", version, List.of("ORG_EAST", "ORG_NORTH"), false);
        return jdbc.queryForObject("""
                SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT
                 WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'
                """, Long.class, material.get("sourceIndexGid"));
    }
}
