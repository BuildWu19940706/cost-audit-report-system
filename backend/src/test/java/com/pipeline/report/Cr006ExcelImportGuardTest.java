package com.pipeline.report;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.excel.application.StageImportUseCase;
import com.pipeline.report.module.excel.application.ExportWorkbookUseCase;
import com.pipeline.report.module.excel.application.CommitImportUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-006 批次 4（4.10 Excel 回导收口）回归用例：
 * 模式必填、期间严格校验、元数据解析兜底、REPLACE_PERIOD 可写列过滤与清空列明示。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr006_excel;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
class Cr006ExcelImportGuardTest {

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private FillDataFacade fillDataFacade;
    @Autowired private CommitImportUseCase commitImportUseCase;
    @Autowired private ExportWorkbookUseCase exportWorkbookUseCase;
    @Autowired private StageImportUseCase stageImportUseCase;
    @Autowired private JdbcTemplate jdbc;

    private long rel;
    private Map<String, Object> block;
    private static int seq = 0;

    @BeforeEach
    void setUp() {
        UserContext.set(users.loadUserByUsername("admin"));
        String code = "CR006_EXCEL_" + (++seq);
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code, "tmplName", "回导收口", "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        block = detailBlock();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", List.of(block)));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        Map<String, Object> material = bindingUseCase.registerNewMaterial(
                1001L, code, "回导收口", "", verGid, List.of("ORG_EAST"), false);
        long sourceIndexGid = ((Number) material.get("sourceIndexGid")).longValue();
        rel = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'",
                Long.class, sourceIndexGid);
        // 系统写入路径：只读列由取数/计算产生，不经人工保存即可落库
        fillDataFacade.saveGeneratedBlockData(rel, "BLK_DTL", Map.of("periodKey", "TASK_PERIOD", "rows", List.of(Map.of(
                "values", Map.of("contractNo", "C1", "amount", "100", "fetchedAmt", "55", "note", "secret")))), ChangeOrigin.FORMULA_CALC);
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    @Test
    void missingImportModeIsRejected() {
        byte[] file = export();
        BizException ex = assertThrows(BizException.class,
                () -> stageImportUseCase.previewImport(rel, file, " ", List.of(), "BLK_DTL", null));
        assertEquals("VALIDATION_ERROR", ex.getCode());
        assertTrue(ex.getMessage().contains("必须显式指定回导模式"), ex.getMessage());
    }

    @Test
    void periodMismatchIsRejected() {
        byte[] file = rewriteMeta(export(), json -> json.replace("\"periodKey\":\"YEAR:2025\"", "\"periodKey\":\"2025-01\""));
        BizException ex = assertThrows(BizException.class,
                () -> stageImportUseCase.previewImport(rel, file, "SYNC_KEYS", List.of(), "BLK_DTL", null));
        assertEquals("CONTEXT_MISMATCH", ex.getCode());
        assertTrue(ex.getMessage().contains("2025-01"), ex.getMessage());
    }

    @Test
    void invalidTemplateVersionMetadataYieldsValidationError() {
        byte[] file = rewriteMeta(export(), json -> json.replaceFirst("\"tmplVersionGid\":\"[^\"]*\"", "\"tmplVersionGid\":\"abc\""));
        BizException ex = assertThrows(BizException.class,
                () -> stageImportUseCase.previewImport(rel, file, "SYNC_KEYS", List.of(), "BLK_DTL", null));
        assertEquals("VALIDATION_ERROR", ex.getCode());
        assertTrue(ex.getMessage().contains("身份元数据缺少或非法模板版本号"), ex.getMessage());
    }

    @Test
    @SuppressWarnings("unchecked")
    void replacePeriodFiltersWritableColumnsAndPreservesReadOnlyValues() throws Exception {
        byte[] file = export();
        file = editRowCells(file, "C1", Map.of("amount", "200", "fetchedAmt", "999"));

        Map<String, Object> preview = stageImportUseCase.previewImport(rel, file, "REPLACE_PERIOD", List.of(), "BLK_DTL", null);
        List<Map<String, Object>> cleared = (List<Map<String, Object>>) preview.get("clearedFields");
        assertNotNull(cleared);
        assertEquals(1, cleared.size());
        assertEquals("note", cleared.get(0).get("fieldCode"));
        List<Map<String, Object>> ignored = (List<Map<String, Object>>) preview.get("ignoredFields");
        assertNotNull(ignored);
        assertTrue(ignored.stream().anyMatch(f -> "fetchedAmt".equals(f.get("fieldCode"))));

        commitImportUseCase.commitImport(((Number) preview.get("execGid")).longValue());

        List<Map<String, Object>> rows = (List<Map<String, Object>>) fillDataFacade
                .loadBlockRows(rel, block, "TASK_PERIOD", 1, 20).get("rows");
        assertEquals(1, rows.size());
        Map<String, Object> vals = (Map<String, Object>) rows.get(0).get("values");
        assertEquals("200", String.valueOf(vals.get("amount")));
        // 只读列：文件中的篡改值被过滤，沿用旧值
        assertEquals("55", String.valueOf(vals.get("fetchedAmt")));
        // 文件中不存在的列：清空，且已在预检中明示
        assertEquals(null, vals.get("note"));
    }

    // ---------- helpers ----------

    private Map<String, Object> detailBlock() {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("blockKey", "BLK_DTL");
        b.put("blockName", "回导明细");
        b.put("tableType", "DETAIL");
        b.put("storageMode", "DTL_JSON");
        Map<String, Object> contractNo = new LinkedHashMap<>();
        contractNo.put("fieldKey", "FK_CNO");
        contractNo.put("fieldCode", "contractNo");
        contractNo.put("fieldName", "合同号");
        contractNo.put("dataType", "TEXT");
        contractNo.put("visible", true);
        contractNo.put("editable", true);
        Map<String, Object> amount = new LinkedHashMap<>();
        amount.put("fieldKey", "FK_AMT");
        amount.put("fieldCode", "amount");
        amount.put("fieldName", "金额");
        amount.put("dataType", "NUMBER");
        amount.put("visible", true);
        amount.put("editable", true);
        Map<String, Object> fetched = new LinkedHashMap<>();
        fetched.put("fieldKey", "FK_FETCH");
        fetched.put("fieldCode", "fetchedAmt");
        fetched.put("fieldName", "取数金额");
        fetched.put("dataType", "NUMBER");
        fetched.put("visible", true);
        fetched.put("editable", false);
        Map<String, Object> note = new LinkedHashMap<>();
        note.put("fieldKey", "FK_NOTE");
        note.put("fieldCode", "note");
        note.put("fieldName", "备注");
        note.put("dataType", "TEXT");
        note.put("visible", true);
        note.put("editable", true);
        note.put("exportable", false);
        b.put("fields", List.of(contractNo, amount, fetched, note));
        return b;
    }

    private byte[] export() {
        return exportWorkbookUseCase.exportMaterial(rel, "TASK_PERIOD", "STANDARD", "BLK_DTL", List.of(), Map.of(), true, false);
    }

    private byte[] rewriteMeta(byte[] src, UnaryOperator<String> transform) {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(src))) {
            Sheet meta = wb.getSheet("__RPT_META__");
            assertNotNull(meta);
            StringBuilder sb = new StringBuilder();
            for (Row r : meta) {
                Cell c = r.getCell(0);
                if (c != null) sb.append(c.getStringCellValue());
            }
            meta.getRow(0).getCell(0).setCellValue(transform.apply(sb.toString()));
            for (int i = 1; i <= meta.getLastRowNum(); i++) {
                Row r = meta.getRow(i);
                if (r != null && r.getCell(0) != null) r.getCell(0).setCellValue("");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] editRowCells(byte[] src, String marker, Map<String, String> newValues) throws Exception {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(src))) {
            Sheet sheet = wb.getSheetAt(0);
            Row target = null;
            Map<String, Integer> colByCode = new LinkedHashMap<>();
            for (Row r : sheet) {
                for (Cell c : r) {
                    if (marker.equals(c.toString())) target = r;
                }
            }
            assertNotNull(target, "未找到待修改的数据行");
            Map<String, String> headerByCode = Map.of("amount", "金额", "fetchedAmt", "取数金额");
            Row header = sheet.getRow(target.getRowNum() - 1);
            for (Cell c : header) {
                for (Map.Entry<String, String> e : headerByCode.entrySet()) {
                    if (e.getValue().equals(c.toString())) colByCode.put(e.getKey(), c.getColumnIndex());
                }
            }
            for (Map.Entry<String, String> e : newValues.entrySet()) {
                Integer idx = colByCode.get(e.getKey());
                assertNotNull(idx, "未找到列: " + e.getKey());
                target.getCell(idx).setCellValue(Double.parseDouble(e.getValue()));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }
}
