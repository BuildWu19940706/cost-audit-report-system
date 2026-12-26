package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.excel.application.*;
import com.pipeline.report.module.excel.domain.ImportDiffPlanner;
import com.pipeline.report.module.excel.infra.ExcelWorkbookParser;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ExcelTwoPhaseSeamTest {
    @org.junit.jupiter.api.Nested
    @SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:t15;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
    class Workbook {
        @Autowired ExportWorkbookUseCase exports;
        @Autowired StageImportUseCase stage;
        @Autowired CommitImportUseCase commit;
        @Autowired MenuAuthPort users;
        @Autowired TemplateCatalogService templateCatalogService;
        @Autowired TemplatePublishService templatePublishService;
        @Autowired TemplateDraftService templateDraftService;
        @Autowired BindingUseCase bindingUseCase;
        @Autowired FillDataFacade fillDataFacade;
        @Autowired SaveBlockUseCase saveBlockUseCase;
        @Autowired JdbcTemplate jdbc;

        // @feature excel-io @rule AT20
        @Test
        void exactTextRoundTripAdvancesRevisionForBothBlocks() throws Exception {
            UserContext.set(users.loadUserByUsername("admin"));
            try {
                long id = material("T15_AMOUNT", List.of(detail("A"), detail("B")));
                String amount = "1234567890123456.78";
                int revision = 0;
                for (String key : List.of("A", "B")) {
                    var result = saveBlockUseCase.saveBlockData(id, key, Map.of("rows", List.of(Map.of("values", Map.of("amount", amount)))));
                    revision = ((Number) result.get("dataRev")).intValue();
                }
                var wholeFile = exports.exportOriginalLayout(id, "TASK_PERIOD");
                try (var wb = new XSSFWorkbook(new ByteArrayInputStream(wholeFile))) {
                    int count = 0;
                    for (var row : wb.getSheetAt(0)) {
                        var cell = row.getCell(0);
                        if (cell != null && cell.getCellType() == CellType.STRING && amount.equals(cell.getStringCellValue())) count++;
                    }
                    assertEquals(2, count);
                }
                // CR-026 AT108：整表标准文件禁止回导
                assertThrows(com.pipeline.report.shared.error.BizException.class,
                        () -> stage.previewImport(id, wholeFile, "REPLACE_PERIOD", List.of(), "A", null));

                // CR-026 AT109：逐块下载本块标准回导文件，无损回导并递进修订号
                int expectedRev = revision;
                for (String key : List.of("A", "B")) {
                    var blockFile = exports.exportMaterial(id, "TASK_PERIOD", "STANDARD", key, List.of(), Map.of(), true, false);
                    var preview = stage.previewImport(id, blockFile, "REPLACE_PERIOD", List.of(), key, null);
                    var result = commit.commitImport(((Number) preview.get("execGid")).longValue());
                    expectedRev++;
                    assertEquals(expectedRev, result.get("dataRev"));
                    assertEquals(1, result.get("totalUpserted"));
                    var rows = (List<?>) fillDataFacade.loadBlockRows(id, detail(key), preview.get("periodKey").toString(), 1, 10).get("rows");
                    assertEquals(1, rows.size());
                    assertEquals(amount, ((Map<?, ?>) ((Map<?, ?>) rows.get(0)).get("values")).get("amount"));
                }
            } finally {
                UserContext.clear();
            }
        }

        private Map<String, Object> detail(String key) {
            return new LinkedHashMap<>(Map.of("blockKey", key, "blockName", "合同" + key, "tableType", "DETAIL",
                    "storageMode", "DTL_JSON", "fields", List.of(Map.of("fieldKey", "F_" + key, "fieldCode", "amount",
                            "fieldName", "金额", "dataType", "NUMBER", "editable", true, "visible", true))));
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

        @Autowired ExcelWorkbookParser parser;
        @Autowired TransactionTemplate transactions;

        // @feature excel-io @rule AT20
        @Test
        void parsingSuspendsCallerTransactionAndPreservesRawDecimal() throws Exception {
            var bytes = new ByteArrayOutputStream();
            try (var wb = new XSSFWorkbook()) {
                wb.createSheet().createRow(0).createCell(0).getCTCell().setV("1234567890123456.78");
                wb.createSheet("__RPT_META__").createRow(0).createCell(0).setCellValue("""
                        {"blocks":[{"blockKey":"D","tableType":"DETAIL","dataStartRow":0,"dataEndRow":0,
                         "fields":[{"fieldCode":"amount","dataType":"NUMBER"}],"rows":[]}]}
                        """);
                wb.write(bytes);
            }
            transactions.executeWithoutResult(status -> {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                var parsed = parser.parse(bytes.toByteArray(), meta -> {
                    assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                    return Map.of("D", Map.of());
                });
                assertEquals(Map.of("amount", "1234567890123456.78"), parsed.rows().get("D").get(0).get("values"));
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            });
        }
    }

    // @feature excel-io @rule AT72
    @Test
    void fourModesRespectExistingKeysAndProtectedValues() {
        Map<String, Object> amount = Map.of("fieldCode", "amount");
        Map<String, Object> locked = Map.of("fieldCode", "locked", "readonly", true);
        Map<String, Object> block = Map.of("blockKey", "D", "fields", List.of(amount, locked));
        List<Map<String, Object>> old = List.of(
                Map.of("recordKey", "a", "values", Map.of("amount", "1", "locked", "原值")),
                Map.of("recordKey", "b", "values", Map.of("amount", "2")));
        List<Map<String, Object>> file = List.of(Map.of("recordKey", "a", "values", Map.of("amount", "3", "locked", "篡改")));
        var update = ImportDiffPlanner.plan("UPDATE_ONLY", block, List.of(amount, locked), List.of(), old, file);
        assertEquals(List.of(new ImportDiffPlanner.Change("UPDATE", "a",
                Map.of("recordKey", "a", "values", Map.of("amount", "3")))), update);
        var sync = ImportDiffPlanner.plan("SYNC_KEYS", block, List.of(amount, locked), List.of(), old, file);
        assertEquals(List.of(update.get(0), new ImportDiffPlanner.Change("DELETE", "b", Map.of("recordKey", "b"))), sync);
        var replace = ImportDiffPlanner.plan("REPLACE_PERIOD", block, List.of(amount, locked), List.of(), old, file);
        assertEquals(List.of("DELETE", "DELETE", "INSERT"), replace.stream().map(ImportDiffPlanner.Change::operation).toList());
        assertEquals(Map.of("amount", "3", "locked", "原值"), replace.get(2).payload().get("values"));
        var append = ImportDiffPlanner.plan("APPEND", block, List.of(amount, locked), List.of(), old, file);
        assertEquals(List.of(new ImportDiffPlanner.Change("INSERT", null, Map.of("values", Map.of("amount", "3")))), append);
    }
}
