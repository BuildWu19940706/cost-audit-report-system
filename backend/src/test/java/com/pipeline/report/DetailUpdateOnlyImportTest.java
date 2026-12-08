package com.pipeline.report;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.JsonUtils;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.task.TaskBindingService;
import com.pipeline.report.module.template.TemplateService;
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
import java.io.ByteArrayOutputStream;
import java.util.*;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:detail_update_only;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class DetailUpdateOnlyImportTest {
    private static final String EAST = "ORG_EAST";

    @Autowired MockMvc mvc;
    @Autowired MenuAuthAdapter users;
    @Autowired TemplateService templates;
    @Autowired TaskBindingService bindings;
    @Autowired MaterialFillService fill;
    @Autowired JdbcTemplate jdbc;

    private long relUnitGid;
    private String url;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void prepare() {
        UserContext.set(users.loadUserByUsername("admin"));
        var template = templates.createTemplate(Map.of(
                "tmplCode", "UPD_ONLY_TMPL",
                "tmplName", "覆盖更新台账",
                "scopeType", "COMMON",
                "blocks", List.of(
                        Map.of("blockKey", "U", "blockName", "仅覆盖明细", "tableType", "DETAIL", "storageMode", "DTL_JSON"),
                        Map.of("blockKey", "F", "blockName", "完整导入明细", "tableType", "DETAIL", "storageMode", "DTL_JSON")
                )
        ));
        var blocks = (List<Map<String, Object>>) template.get("blocks");
        for (var b : blocks) {
            String key = String.valueOf(b.get("blockKey"));
            b.put("queryConfig", Map.of(
                    "allowManualAdd", false,
                    "excelImportPolicy", key.equals("U") ? "UPDATE_ONLY" : "FULL"
            ));
            b.put("fields", List.of(
                    field(key, "code", "资产编号", false, true),
                    field(key, "remark", "备注", true, true),
                    field(key, "secret", "内部标记", true, false)
            ));
        }
        long verGid = ((Number) template.get("tmplVersionGid")).longValue();
        var saved = templates.saveDraft(verGid, Map.of("blocks", blocks));
        templates.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-UPD-ONLY");
        var mat = bindings.registerNewMaterial(1001L, "UPD-MAT", "覆盖资料", "", verGid, List.of(EAST), false);
        relUnitGid = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                Long.class, mat.get("sourceIndexGid"), EAST);
        url = "/api/v1/materials/" + relUnitGid;
        fill.saveGeneratedBlockData(relUnitGid, "U", Map.of("rows", List.of(
                Map.of("values", Map.of("code", "A-01", "remark", "旧备注1", "secret", "内部1")),
                Map.of("values", Map.of("code", "A-02", "remark", "旧备注2", "secret", "内部2"))
        )));
        fill.saveGeneratedBlockData(relUnitGid, "F", Map.of("rows", List.of(
                Map.of("values", Map.of("code", "F-01", "remark", "旧F1", "secret", "内部F1"))
        )));
    }

    private Map<String, Object> field(String blk, String code, String name, boolean editable, boolean exportable) {
        return Map.of(
                "fieldKey", blk + "_" + code,
                "fieldCode", code,
                "fieldName", name,
                "dataType", "TEXT",
                "editable", editable,
                "readonly", !editable,
                "exportable", exportable
        );
    }

    @AfterEach
    void cleanup() {
        UserContext.clear();
    }

    // @feature excel-io @rule AT72
    @Test
    void hiddenKeyColumnEnablesPartialUpdateKeepingReadonlyAndUnexportedColumns() throws Exception {
        byte[] exported = mvc.perform(post(url + "/export")
                        .param("exportMode", "STANDARD")
                        .param("singleBlock", "true")
                        .param("blockKey", "U"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        byte[] modified;
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(exported))) {
            Map<String, Object> meta = readMeta(wb);
            Map<String, Object> blkMeta = ((List<Map<String, Object>>) meta.get("blocks")).get(0);
            int start = ((Number) blkMeta.get("dataStartRow")).intValue();
            int hiddenCol = ((Number) blkMeta.get("hiddenKeyColIdx")).intValue();
            Sheet sheet = wb.getSheetAt(0);
            assertEquals(2, hiddenCol);
            assertEquals(2, sheet.getRow(start - 1).getLastCellNum());
            assertTrue(sheet.isColumnHidden(hiddenCol));

            // 仅保留第 2 行移至第 1 行位置（模拟删行+排序），同时尝试修改只读列 code 和可编辑列 remark
            Row row0 = sheet.getRow(start);
            Row row1 = sheet.getRow(start + 1);
            String key2 = row1.getCell(hiddenCol).getStringCellValue();
            row0.getCell(0).setCellValue("篡改编号");
            row0.getCell(1).setCellValue("新备注2");
            row0.getCell(hiddenCol).setCellValue(key2);
            sheet.removeRow(row1);

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            modified = out.toByteArray();
        }

        String previewJson = mvc.perform(multipart(url + "/import/preview")
                        .file(new MockMultipartFile("file", "u.xlsx", "application/octet-stream", modified))
                        .param("detailImportMode", "UPDATE_ONLY")
                        .param("targetBlockKey", "U"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.insertCount").value(0))
                .andExpect(jsonPath("$.data.updateCount").value(1))
                .andExpect(jsonPath("$.data.deleteCount").value(0))
                .andReturn().getResponse().getContentAsString();
        long execGid = Long.parseLong(String.valueOf(((Map<?, ?>) JsonUtils.parseMap(previewJson).get("data")).get("execGid")));

        mvc.perform(post("/api/v1/import-executions/" + execGid + "/commit"))
                .andExpect(status().isOk());

        UserContext.set(users.loadUserByUsername("admin"));
        Map<String, Object> detail = fill.getMaterialDetail(relUnitGid, "U", "TASK_PERIOD", 1, 50);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) detail.get("data")).get("rows");
        assertEquals(2, rows.size());
        Map<String, Map<String, Object>> byCode = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> v = (Map<String, Object>) r.get("values");
            byCode.put(String.valueOf(v.get("code")), v);
        }
        // 未出现在 Excel 中的 A-01 保留不删
        assertEquals("旧备注1", byCode.get("A-01").get("remark"));
        assertEquals("内部1", byCode.get("A-01").get("secret"));
        // 命中的 A-02：可编辑列更新，只读列 code 与未导出列 secret 均保留原值
        assertEquals("新备注2", byCode.get("A-02").get("remark"));
        assertEquals("内部2", byCode.get("A-02").get("secret"));
    }

    // @feature excel-io @rule AT72
    @Test
    void updateOnlyRejectsInsertedRowsDuplicateKeysUnknownKeysAndDisallowedModes() throws Exception {
        byte[] exported = mvc.perform(post(url + "/export")
                        .param("exportMode", "STANDARD")
                        .param("singleBlock", "true")
                        .param("blockKey", "U"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        // 1) UPDATE_ONLY 块拒绝 APPEND / SYNC_KEYS / REPLACE_PERIOD 与下载空白模板
        mvc.perform(multipart(url + "/import/preview")
                        .file(new MockMultipartFile("file", "u.xlsx", "application/octet-stream", exported))
                        .param("detailImportMode", "APPEND")
                        .param("targetBlockKey", "U"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("UPDATE_ONLY")));

        mvc.perform(post(url + "/export")
                        .param("exportMode", "STANDARD")
                        .param("singleBlock", "true")
                        .param("blockKey", "U")
                        .param("blankTemplate", "true"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("空白导入模板")));

        // 2) 表尾新增一行（隐藏主键为空）被拦截
        byte[] withNewRow = mutateWorkbook(exported, (wb, start, hiddenCol) -> {
            Row extra = wb.getSheetAt(0).createRow(start + 2);
            extra.createCell(0).setCellValue("A-03");
            extra.createCell(1).setCellValue("新加行");
        });
        mvc.perform(multipart(url + "/import/preview")
                        .file(new MockMultipartFile("file", "new.xlsx", "application/octet-stream", withNewRow))
                        .param("detailImportMode", "UPDATE_ONLY")
                        .param("targetBlockKey", "U"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("新增行")));

        // 3) 复制整行导致隐藏主键重复被拦截
        byte[] withDupKey = mutateWorkbook(exported, (wb, start, hiddenCol) -> {
            Sheet s = wb.getSheetAt(0);
            String k0 = s.getRow(start).getCell(hiddenCol).getStringCellValue();
            s.getRow(start + 1).getCell(hiddenCol).setCellValue(k0);
        });
        mvc.perform(multipart(url + "/import/preview")
                        .file(new MockMultipartFile("file", "dup.xlsx", "application/octet-stream", withDupKey))
                        .param("detailImportMode", "UPDATE_ONLY")
                        .param("targetBlockKey", "U"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_KEY"));

        // 4) 无效隐藏主键被拦截
        byte[] withUnknownKey = mutateWorkbook(exported, (wb, start, hiddenCol) ->
                wb.getSheetAt(0).getRow(start).getCell(hiddenCol).setCellValue("NON_EXISTENT_KEY"));
        mvc.perform(multipart(url + "/import/preview")
                        .file(new MockMultipartFile("file", "bad.xlsx", "application/octet-stream", withUnknownKey))
                        .param("detailImportMode", "UPDATE_ONLY")
                        .param("targetBlockKey", "U"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("不存在")));
    }

    // @feature excel-io @rule AT72
    @Test
    void fullPolicySupportsBlankTemplateExportAndAppendImport() throws Exception {
        byte[] blank = mvc.perform(post(url + "/export")
                        .param("exportMode", "STANDARD")
                        .param("singleBlock", "true")
                        .param("blockKey", "F")
                        .param("blankTemplate", "true"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        byte[] filled;
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(blank))) {
            Map<String, Object> meta = readMeta(wb);
            assertEquals(true, meta.get("blankTemplate"));
            assertEquals(true, meta.get("reimportable"));
            Map<String, Object> blkMeta = ((List<Map<String, Object>>) meta.get("blocks")).get(0);
            assertTrue(((List<?>) blkMeta.get("rows")).isEmpty());
            int start = ((Number) blkMeta.get("dataStartRow")).intValue();
            Row row = wb.getSheetAt(0).createRow(start);
            row.createCell(0).setCellValue("F-02");
            row.createCell(1).setCellValue("空白模板追加");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            filled = out.toByteArray();
        }

        // 空白模板禁止用于 UPDATE_ONLY
        mvc.perform(multipart(url + "/import/preview")
                        .file(new MockMultipartFile("file", "blank.xlsx", "application/octet-stream", filled))
                        .param("detailImportMode", "UPDATE_ONLY")
                        .param("targetBlockKey", "F"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("空白导入模板")));

        // 空白模板用于 APPEND 追加成功
        String previewJson = mvc.perform(multipart(url + "/import/preview")
                        .file(new MockMultipartFile("file", "blank.xlsx", "application/octet-stream", filled))
                        .param("detailImportMode", "APPEND")
                        .param("targetBlockKey", "F"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.insertCount").value(1))
                .andReturn().getResponse().getContentAsString();
        long execGid = Long.parseLong(String.valueOf(((Map<?, ?>) JsonUtils.parseMap(previewJson).get("data")).get("execGid")));
        mvc.perform(post("/api/v1/import-executions/" + execGid + "/commit"))
                .andExpect(status().isOk());

        UserContext.set(users.loadUserByUsername("admin"));
        Map<String, Object> detail = fill.getMaterialDetail(relUnitGid, "F", "TASK_PERIOD", 1, 50);
        List<?> rows = (List<?>) ((Map<?, ?>) detail.get("data")).get("rows");
        assertEquals(2, rows.size());
    }

    @FunctionalInterface
    interface SheetMutator {
        void apply(Workbook wb, int dataStartRow, int hiddenColIdx);
    }

    @SuppressWarnings("unchecked")
    private byte[] mutateWorkbook(byte[] bytes, SheetMutator mutator) throws Exception {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            Map<String, Object> meta = readMeta(wb);
            Map<String, Object> blkMeta = ((List<Map<String, Object>>) meta.get("blocks")).get(0);
            int start = ((Number) blkMeta.get("dataStartRow")).intValue();
            int hiddenCol = ((Number) blkMeta.get("hiddenKeyColIdx")).intValue();
            mutator.apply(wb, start, hiddenCol);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }

    private Map<String, Object> readMeta(Workbook wb) {
        Sheet metaSheet = wb.getSheet("__RPT_META__");
        assertNotNull(metaSheet);
        StringBuilder sb = new StringBuilder();
        metaSheet.forEach(r -> sb.append(r.getCell(0).getStringCellValue()));
        return JsonUtils.parseMap(sb.toString());
    }
}
