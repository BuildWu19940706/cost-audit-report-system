package com.pipeline.report;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.module.fill.facade.FillDataFacade;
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
    private static final String NORTH = "ORG_NORTH";

    @Autowired MockMvc mvc;
    @Autowired MenuAuthPort users;
    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired FillDataFacade fillDataFacade;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired JdbcTemplate jdbc;

    private long relUnitGid;
    private long northUnitGid;
    private String url;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void prepare() {
        UserContext.set(users.loadUserByUsername("admin"));
        var template = templateCatalogService.createTemplate(Map.of(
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
                    "allowMultiOrgSelect", true,
                    "allowManualAdd", false,
                    "excelImportPolicy", key.equals("U") ? "UPDATE_ONLY" : "FULL"
            ));
            b.put("reportInfo", Map.of(
                    "title", b.get("blockName"),
                    "unitInfo", "单位：万元",
                    "instructions", "请严格按财务台账核对并填报本块明细数据，注意单位换算。"
            ));
            b.put("fields", List.of(
                    field(key, "code", "资产编号", false, true),
                    field(key, "remark", "备注", true, true),
                    field(key, "secret", "内部标记", true, false)
            ));
        }
        long verGid = ((Number) template.get("tmplVersionGid")).longValue();
        var saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-UPD-ONLY");
        var mat = bindingUseCase.registerNewMaterial(1001L, "UPD-MAT", "覆盖资料", "", verGid, List.of(EAST, NORTH), false);
        String sql = "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?";
        relUnitGid = jdbc.queryForObject(sql, Long.class, mat.get("sourceIndexGid"), EAST);
        northUnitGid = jdbc.queryForObject(sql, Long.class, mat.get("sourceIndexGid"), NORTH);
        url = "/api/v1/materials/" + relUnitGid;
        fillDataFacade.saveGeneratedBlockData(relUnitGid, "U", Map.of("rows", List.of(
                Map.of("values", Map.of("code", "A-01", "remark", "旧备注1", "secret", "内部1")),
                Map.of("values", Map.of("code", "A-02", "remark", "旧备注2", "secret", "内部2"))
        )), ChangeOrigin.FORMULA_CALC);
        fillDataFacade.saveGeneratedBlockData(northUnitGid, "U", Map.of("rows", List.of(
                Map.of("values", Map.of("code", "N-01", "remark", "华北旧备注", "secret", "华北内部"))
        )), ChangeOrigin.FORMULA_CALC);
        fillDataFacade.saveGeneratedBlockData(relUnitGid, "F", Map.of("rows", List.of(
                Map.of("values", Map.of("code", "F-01", "remark", "旧F1", "secret", "内部F1"))
        )), ChangeOrigin.FORMULA_CALC);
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
        long execGid = Long.parseLong(String.valueOf(((Map<?, ?>) JsonCodec.parseMap(previewJson).get("data")).get("execGid")));

        mvc.perform(post("/api/v1/import-executions/" + execGid + "/commit"))
                .andExpect(status().isOk());

        UserContext.set(users.loadUserByUsername("admin"));
        Map<String, Object> detail = workspaceQuery.getMaterialDetail(relUnitGid, "U", "TASK_PERIOD", 1, 50);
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
        long execGid = Long.parseLong(String.valueOf(((Map<?, ?>) JsonCodec.parseMap(previewJson).get("data")).get("execGid")));
        mvc.perform(post("/api/v1/import-executions/" + execGid + "/commit"))
                .andExpect(status().isOk());

        UserContext.set(users.loadUserByUsername("admin"));
        Map<String, Object> detail = workspaceQuery.getMaterialDetail(relUnitGid, "F", "TASK_PERIOD", 1, 50);
        List<?> rows = (List<?>) ((Map<?, ?>) detail.get("data")).get("rows");
        assertEquals(2, rows.size());
    }

    // @feature excel-io @rule AT72
    @Test
    @SuppressWarnings("unchecked")
    void multiOrgUpdateOnlyUsesRowFingerprintAndGuardsFrozenUnit() throws Exception {
        // 1) 多单位 UPDATE_ONLY 单块导出：首行即为表头、无填报说明、末尾隐藏列为 relUnitGid::recordKey::32位指纹
        byte[] exported = mvc.perform(post(url + "/export")
                        .param("exportMode", "STANDARD")
                        .param("singleBlock", "true")
                        .param("blockKey", "U")
                        .param("compIds", EAST, NORTH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(exported))) {
            Map<String, Object> meta = readMeta(wb);
            assertEquals(true, meta.get("reimportable"));
            assertEquals(true, meta.get("multiOrgUpdateOnly"));
            Map<String, Object> blkMeta = ((List<Map<String, Object>>) meta.get("blocks")).get(0);
            int start = ((Number) blkMeta.get("dataStartRow")).intValue();
            int hiddenCol = ((Number) blkMeta.get("hiddenKeyColIdx")).intValue();
            Sheet sheet = wb.getSheetAt(0);
            assertEquals(1, start);
            assertEquals("资产编号", sheet.getRow(0).getCell(0).getStringCellValue());
            assertEquals(2, sheet.getRow(0).getLastCellNum());
            assertTrue(sheet.isColumnHidden(hiddenCol));
            String token = sheet.getRow(start).getCell(hiddenCol).getStringCellValue();
            String[] parts = token.split("::", -1);
            assertEquals(3, parts.length);
            assertEquals(32, parts[2].length());
        }

        // 2) 冻结华北单位：若仅修改华东行、未改动华北行 -> 指纹自动跳过华北，预检与提交成功且华北 dataRev 不变
        mvc.perform(post("/api/v1/materials/" + northUnitGid + "/freeze"))
                .andExpect(status().isOk());
        int northRevBefore = jdbc.queryForObject(
                "SELECT DATA_REV FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?", Integer.class, northUnitGid);

        byte[] onlyEastChanged = mutateWorkbook(exported, (wb, start, hiddenCol) -> {
            Sheet s = wb.getSheetAt(0);
            s.getRow(start).getCell(1).setCellValue("华东新备注1");
        });
        String previewJson = mvc.perform(multipart(url + "/import/preview")
                        .file(new MockMultipartFile("file", "mo.xlsx", "application/octet-stream", onlyEastChanged))
                        .param("detailImportMode", "UPDATE_ONLY")
                        .param("targetBlockKey", "U"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.multiOrgUpdateOnly").value(true))
                .andExpect(jsonPath("$.data.updateCount").value(1))
                .andExpect(jsonPath("$.data.unchangedCount").value(2))
                .andExpect(jsonPath("$.data.affectedUnitCount").value(1))
                .andReturn().getResponse().getContentAsString();
        long execGid = Long.parseLong(String.valueOf(((Map<?, ?>) JsonCodec.parseMap(previewJson).get("data")).get("execGid")));
        mvc.perform(post("/api/v1/import-executions/" + execGid + "/commit"))
                .andExpect(status().isOk());

        int northRevAfter = jdbc.queryForObject(
                "SELECT DATA_REV FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?", Integer.class, northUnitGid);
        assertEquals(northRevBefore, northRevAfter);

        // 3) 若改动了已冻结的华北行 -> 预检直接拦截并指出该单位不可写入
        byte[] northChanged = mutateWorkbook(exported, (wb, start, hiddenCol) -> {
            Sheet s = wb.getSheetAt(0);
            s.getRow(start + 2).getCell(1).setCellValue("篡改冻结华北");
        });
        mvc.perform(multipart(url + "/import/preview")
                        .file(new MockMultipartFile("file", "mo_frozen.xlsx", "application/octet-stream", northChanged))
                        .param("detailImportMode", "UPDATE_ONLY")
                        .param("targetBlockKey", "U"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("不可写入")));

        // 4) 解冻华北后同时修改两家单位 -> 一次提交两家单位各自精确更新
        mvc.perform(post("/api/v1/materials/" + northUnitGid + "/unfreeze"))
                .andExpect(status().isOk());
        byte[] bothChanged = mutateWorkbook(exported, (wb, start, hiddenCol) -> {
            Sheet s = wb.getSheetAt(0);
            s.getRow(start + 1).getCell(1).setCellValue("华东新备注2");
            s.getRow(start + 2).getCell(1).setCellValue("华北新备注");
        });
        String previewBoth = mvc.perform(multipart(url + "/import/preview")
                        .file(new MockMultipartFile("file", "mo_both.xlsx", "application/octet-stream", bothChanged))
                        .param("detailImportMode", "UPDATE_ONLY")
                        .param("targetBlockKey", "U"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.updateCount").value(2))
                .andExpect(jsonPath("$.data.unchangedCount").value(1))
                .andExpect(jsonPath("$.data.affectedUnitCount").value(2))
                .andReturn().getResponse().getContentAsString();
        long execBoth = Long.parseLong(String.valueOf(((Map<?, ?>) JsonCodec.parseMap(previewBoth).get("data")).get("execGid")));
        mvc.perform(post("/api/v1/import-executions/" + execBoth + "/commit"))
                .andExpect(status().isOk());

        UserContext.set(users.loadUserByUsername("admin"));
        List<Map<String, Object>> northRows = (List<Map<String, Object>>) ((Map<String, Object>) workspaceQuery.getMaterialDetail(northUnitGid, "U", "TASK_PERIOD", 1, 50).get("data")).get("rows");
        assertEquals("华北新备注", ((Map<?, ?>) northRows.get(0).get("values")).get("remark"));
        assertEquals("华北内部", ((Map<?, ?>) northRows.get(0).get("values")).get("secret"));
    }

    // @feature excel-io @rule AT72
    @Test
    @SuppressWarnings("unchecked")
    void wholeReportExportMergesTitleAndWrapsInstructionsWithoutHiddenKeyColumn() throws Exception {
        byte[] whole = mvc.perform(post(url + "/export")
                        .param("exportMode", "STANDARD"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(whole))) {
            Map<String, Object> meta = readMeta(wb);
            for (Map<String, Object> b : (List<Map<String, Object>>) meta.get("blocks")) {
                assertFalse(b.containsKey("hiddenKeyColIdx"));
            }
            Sheet sheet = wb.getSheetAt(0);
            // 总标题行（第 0 行）水平居中并合并 0..1 列
            Cell titleCell = sheet.getRow(0).getCell(0);
            assertEquals(HorizontalAlignment.CENTER, titleCell.getCellStyle().getAlignment());
            assertTrue(sheet.getMergedRegions().stream().anyMatch(r -> r.getFirstRow() == 0 && r.getFirstColumn() == 0 && r.getLastColumn() == 1));
            // 填报说明行自动换行并合并 0..1 列
            boolean foundWrappedInstr = false;
            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null || row.getCell(0) == null) continue;
                if (row.getCell(0).getStringCellValue().startsWith("填报说明：")) {
                    assertTrue(row.getCell(0).getCellStyle().getWrapText());
                    final int rowNum = r;
                    assertTrue(sheet.getMergedRegions().stream().anyMatch(mr -> mr.getFirstRow() == rowNum && mr.getFirstColumn() == 0 && mr.getLastColumn() == 1));
                    foundWrappedInstr = true;
                }
            }
            assertTrue(foundWrappedInstr);
        }
    }

    // @feature fill-workspace @rule AT73
    @Test
    @SuppressWarnings("unchecked")
    void multiOrgOnlineSaveSupportsEditAndDeleteForbidsInsertAndGuardsFrozenUnit() throws Exception {
        String multiJson = mvc.perform(get(url + "/multi-org-data")
                        .param("blockKey", "F")
                        .param("compIds", EAST, NORTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unitRevs").isMap())
                .andReturn().getResponse().getContentAsString();
        Map<String, Object> multiData = (Map<String, Object>) JsonCodec.parseMap(multiJson).get("data");
        List<Map<String, Object>> rows = (List<Map<String, Object>>) multiData.get("rows");
        Map<String, Object> unitRevs = (Map<String, Object>) multiData.get("unitRevs");
        String eastRecKey = String.valueOf(rows.get(0).get("recordKey"));

        // 为华北补 2 条数据用于测试跨单位修改与删除
        UserContext.set(users.loadUserByUsername("admin"));
        fillDataFacade.saveGeneratedBlockData(northUnitGid, "F", Map.of("rows", List.of(
                Map.of("values", Map.of("code", "NF-01", "remark", "华北F1", "secret", "s1")),
                Map.of("values", Map.of("code", "NF-02", "remark", "华北F2", "secret", "s2"))
        )), ChangeOrigin.FORMULA_CALC);
        String multiJson2 = mvc.perform(get(url + "/multi-org-data")
                        .param("blockKey", "F")
                        .param("compIds", EAST, NORTH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Map<String, Object> multiData2 = (Map<String, Object>) JsonCodec.parseMap(multiJson2).get("data");
        List<Map<String, Object>> rows2 = (List<Map<String, Object>>) multiData2.get("rows");
        Map<String, Object> revs2 = (Map<String, Object>) multiData2.get("unitRevs");
        String northKey1 = rows2.stream().filter(r -> String.valueOf(northUnitGid).equals(String.valueOf(r.get("relUnitGid")))).findFirst().orElseThrow().get("recordKey").toString();
        String northKey2 = rows2.stream().filter(r -> String.valueOf(northUnitGid).equals(String.valueOf(r.get("relUnitGid")))).skip(1).findFirst().orElseThrow().get("recordKey").toString();

        // 1) 多单位保存严禁新增行（缺少 recordKey）
        Map<String, Object> insertAttempt = Map.of(
                "periodKey", "TASK_PERIOD",
                "units", List.of(Map.of(
                        "relUnitGid", relUnitGid,
                        "rows", List.of(Map.of("values", Map.of("code", "NEW", "remark", "企图新增")))
                ))
        );
        mvc.perform(patch(url + "/blocks/F/multi-org-save")
                        .contentType("application/json")
                        .content(JsonCodec.toJson(insertAttempt)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("新增")));

        // 2) 冻结华北后，若同一保存请求同时改华东和删华北 -> 整次原子拦截回滚，华东也未写入
        mvc.perform(post("/api/v1/materials/" + northUnitGid + "/freeze")).andExpect(status().isOk());
        Map<String, Object> mixedFrozenReq = Map.of(
                "periodKey", "TASK_PERIOD",
                "units", List.of(
                        Map.of("relUnitGid", relUnitGid,
                                "expectedDataRev", ((Map<?, ?>) revs2.get(String.valueOf(relUnitGid))).get("dataRev"),
                                "rows", List.of(Map.of("recordKey", eastRecKey, "values", Map.of("code", "F-01", "remark", "不应生效")))),
                        Map.of("relUnitGid", northUnitGid,
                                "expectedDataRev", ((Map<?, ?>) revs2.get(String.valueOf(northUnitGid))).get("dataRev"),
                                "deleteRecordKeys", List.of(northKey2))
                )
        );
        mvc.perform(patch(url + "/blocks/F/multi-org-save")
                        .contentType("application/json")
                        .content(JsonCodec.toJson(mixedFrozenReq)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("冻结")));

        UserContext.set(users.loadUserByUsername("admin"));
        List<Map<String, Object>> eastAfterRollback = (List<Map<String, Object>>) ((Map<String, Object>) workspaceQuery.getMaterialDetail(relUnitGid, "F", "TASK_PERIOD", 1, 50).get("data")).get("rows");
        assertEquals("旧F1", ((Map<?, ?>) eastAfterRollback.get(0).get("values")).get("remark"));

        // 3) 解冻华北后同时修改华东与华北并删除华北第 2 行 -> 原子成功
        mvc.perform(post("/api/v1/materials/" + northUnitGid + "/unfreeze")).andExpect(status().isOk());
        Map<String, Object> validMultiSave = Map.of(
                "periodKey", "TASK_PERIOD",
                "units", List.of(
                        Map.of("relUnitGid", relUnitGid,
                                "expectedDataRev", ((Map<?, ?>) revs2.get(String.valueOf(relUnitGid))).get("dataRev"),
                                "rows", List.of(Map.of("recordKey", eastRecKey, "values", Map.of("code", "F-01", "remark", "华东改后F1")))),
                        Map.of("relUnitGid", northUnitGid,
                                "expectedDataRev", ((Map<?, ?>) revs2.get(String.valueOf(northUnitGid))).get("dataRev"),
                                "rows", List.of(Map.of("recordKey", northKey1, "values", Map.of("code", "NF-01", "remark", "华北改后F1"))),
                                "deleteRecordKeys", List.of(northKey2))
                )
        );
        mvc.perform(patch(url + "/blocks/F/multi-org-save")
                        .contentType("application/json")
                        .content(JsonCodec.toJson(validMultiSave)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.affectedUnits").value(2))
                .andExpect(jsonPath("$.data.upsertedCount").value(2))
                .andExpect(jsonPath("$.data.deletedCount").value(1));

        UserContext.set(users.loadUserByUsername("admin"));
        List<Map<String, Object>> eastFinal = (List<Map<String, Object>>) ((Map<String, Object>) workspaceQuery.getMaterialDetail(relUnitGid, "F", "TASK_PERIOD", 1, 50).get("data")).get("rows");
        assertEquals("华东改后F1", ((Map<?, ?>) eastFinal.get(0).get("values")).get("remark"));
        List<Map<String, Object>> northFinal = (List<Map<String, Object>>) ((Map<String, Object>) workspaceQuery.getMaterialDetail(northUnitGid, "F", "TASK_PERIOD", 1, 50).get("data")).get("rows");
        assertEquals(1, northFinal.size());
        assertEquals("华北改后F1", ((Map<?, ?>) northFinal.get(0).get("values")).get("remark"));

        // 4) FULL 策略明细块也支持多单位单块标准导出（__RPT_META__ rows 已去重为空）与 UPDATE_ONLY 多单位覆盖回导
        byte[] fullMultiExport = mvc.perform(post(url + "/export")
                        .param("exportMode", "STANDARD")
                        .param("singleBlock", "true")
                        .param("blockKey", "F")
                        .param("compIds", EAST, NORTH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(fullMultiExport))) {
            Map<String, Object> meta = readMeta(wb);
            Map<String, Object> blkMeta = ((List<Map<String, Object>>) meta.get("blocks")).get(0);
            assertTrue(((List<?>) blkMeta.get("rows")).isEmpty());
        }
        byte[] fullMultiChanged = mutateWorkbook(fullMultiExport, (wb, start, hiddenCol) ->
                wb.getSheetAt(0).getRow(start).getCell(1).setCellValue("FULL多单位回导覆盖"));
        String fp = mvc.perform(multipart(url + "/import/preview")
                        .file(new MockMultipartFile("file", "fm.xlsx", "application/octet-stream", fullMultiChanged))
                        .param("detailImportMode", "UPDATE_ONLY")
                        .param("targetBlockKey", "F"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.updateCount").value(1))
                .andReturn().getResponse().getContentAsString();
        long fpExec = Long.parseLong(String.valueOf(((Map<?, ?>) JsonCodec.parseMap(fp).get("data")).get("execGid")));
        mvc.perform(post("/api/v1/import-executions/" + fpExec + "/commit")).andExpect(status().isOk());
    }

    // 覆盖规则：FIX-W1-04 —— UPDATE_ONLY/REPLACE_PERIOD/APPEND/SYNC_KEYS 全模式保护 CALC 公式列与只读列，且多单位改公式列不破行指纹
    @Test
    @SuppressWarnings("unchecked")
    void allDetailImportModesProtectCalcAndReadonlyColumnsFromTampering() throws Exception {
        UserContext.set(users.loadUserByUsername("admin"));
        var tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "W1_04_EXCEL_GUARD",
                "tmplName", "Excel写保护全模式测试",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "G", "blockName", "受保护明细", "tableType", "DETAIL", "storageMode", "DTL_JSON"))
        ));
        var blocks = (List<Map<String, Object>>) tmpl.get("blocks");
        blocks.get(0).put("queryConfig", Map.of("allowMultiOrgSelect", true, "excelImportPolicy", "FULL"));
        blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_RO", "fieldCode", "roCode", "fieldName", "只读编号", "dataType", "TEXT", "editable", false, "readonly", true, "exportable", true),
                Map.of("fieldKey", "FK_KEY", "fieldCode", "bizKey", "fieldName", "业务键", "dataType", "TEXT", "editable", true, "exportable", true),
                Map.of("fieldKey", "FK_IN", "fieldCode", "inAmt", "fieldName", "输入金额", "dataType", "NUMBER", "editable", true, "exportable", true),
                Map.of("fieldKey", "FK_CALC", "fieldCode", "calcAmt", "fieldName", "公式金额", "dataType", "NUMBER", "editable", true, "exportable", true)
        ));
        blocks.get(0).put("rules", List.of(Map.of(
                "ruleKey", "R_CALC", "ruleName", "公式列", "rulePurpose", "CALC",
                "target", Map.of("fieldKey", "FK_CALC", "fieldCode", "calcAmt", "itemKey", "*"),
                "expression", Map.of("type", "BIN_OP", "op", "*",
                        "left", Map.of("type", "FIELD_REF", "fieldKey", "FK_IN"),
                        "right", Map.of("type", "CONST", "value", "10")),
                "config", Map.of()
        )));
        long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        var saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-W1-04");
        var mat = bindingUseCase.registerNewMaterial(1001L, "W1-04-MAT", "W1-04资料", "", verGid, List.of(EAST, NORTH), false);
        String sql = "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?";
        long eastRel = jdbc.queryForObject(sql, Long.class, mat.get("sourceIndexGid"), EAST);
        long northRel = jdbc.queryForObject(sql, Long.class, mat.get("sourceIndexGid"), NORTH);
        String matUrl = "/api/v1/materials/" + eastRel;

        fillDataFacade.saveGeneratedBlockData(eastRel, "G", Map.of("rows", List.of(
                Map.of("values", Map.of("roCode", "RO-ORIG", "bizKey", "K-1", "inAmt", "10", "calcAmt", "100"))
        )), ChangeOrigin.FORMULA_CALC);
        fillDataFacade.saveGeneratedBlockData(northRel, "G", Map.of("rows", List.of(
                Map.of("values", Map.of("roCode", "RO-N1", "bizKey", "K-N", "inAmt", "20", "calcAmt", "200"))
        )), ChangeOrigin.FORMULA_CALC);

        // 1) 多单位导出后仅篡改公式列 calcAmt，不应破坏 editableRowHash（updateCount == 0）
        byte[] multiExport = mvc.perform(post(matUrl + "/export")
                        .param("exportMode", "STANDARD").param("singleBlock", "true").param("blockKey", "G")
                        .param("compIds", EAST, NORTH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        byte[] multiTamperCalc = mutateWorkbook(multiExport, (wb, start, hiddenCol) ->
                wb.getSheetAt(0).getRow(start).getCell(3).setCellValue(999999));
        mvc.perform(multipart(matUrl + "/import/preview")
                        .file(new MockMultipartFile("file", "m.xlsx", "application/octet-stream", multiTamperCalc))
                        .param("detailImportMode", "UPDATE_ONLY").param("targetBlockKey", "G"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.updateCount").value(0));

        // 2) 单单位导出：篡改只读列 roCode 与公式列 calcAmt，同时修改可写列 inAmt
        byte[] singleExport = mvc.perform(post(matUrl + "/export")
                        .param("exportMode", "STANDARD").param("singleBlock", "true").param("blockKey", "G"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        byte[] tamperedExisting = mutateWorkbook(singleExport, (wb, start, hiddenCol) -> {
            Row r = wb.getSheetAt(0).getRow(start);
            r.getCell(0).setCellValue("RO-TAMPER");
            r.getCell(2).setCellValue(15);
            r.getCell(3).setCellValue(88888);
        });

        // 2a) UPDATE_ONLY：仅更新 inAmt，roCode 与 calcAmt 保持原值
        String updPrev = mvc.perform(multipart(matUrl + "/import/preview")
                        .file(new MockMultipartFile("file", "u.xlsx", "application/octet-stream", tamperedExisting))
                        .param("detailImportMode", "UPDATE_ONLY").param("targetBlockKey", "G"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        long updExec = Long.parseLong(String.valueOf(((Map<?, ?>) JsonCodec.parseMap(updPrev).get("data")).get("execGid")));
        mvc.perform(post("/api/v1/import-executions/" + updExec + "/commit")).andExpect(status().isOk());
        UserContext.set(users.loadUserByUsername("admin"));
        Map<String, Object> afterUpd = (Map<String, Object>) ((List<Map<String, Object>>) ((Map<?, ?>) workspaceQuery.getMaterialDetail(eastRel, "G", "TASK_PERIOD", 1, 20).get("data")).get("rows")).get(0).get("values");
        assertEquals("RO-ORIG", afterUpd.get("roCode"));
        assertEquals("100", String.valueOf(afterUpd.get("calcAmt")));
        assertEquals("15", String.valueOf(afterUpd.get("inAmt")));

        // 2b) REPLACE_PERIOD：同主键行沿用旧 roCode/calcAmt，不落库篡改值
        String repPrev = mvc.perform(multipart(matUrl + "/import/preview")
                        .file(new MockMultipartFile("file", "r.xlsx", "application/octet-stream", tamperedExisting))
                        .param("detailImportMode", "REPLACE_PERIOD").param("targetBlockKey", "G"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        long repExec = Long.parseLong(String.valueOf(((Map<?, ?>) JsonCodec.parseMap(repPrev).get("data")).get("execGid")));
        mvc.perform(post("/api/v1/import-executions/" + repExec + "/commit")).andExpect(status().isOk());
        UserContext.set(users.loadUserByUsername("admin"));
        Map<String, Object> afterRep = (Map<String, Object>) ((List<Map<String, Object>>) ((Map<?, ?>) workspaceQuery.getMaterialDetail(eastRel, "G", "TASK_PERIOD", 1, 20).get("data")).get("rows")).get(0).get("values");
        assertEquals("RO-ORIG", afterRep.get("roCode"));
        assertEquals("100", String.valueOf(afterRep.get("calcAmt")));

        // 2c) SYNC_KEYS（按业务主键 bizKey）：已有行不覆写只读/公式列；新增行不写入只读/公式篡改值
        byte[] syncWithNewRow = mutateWorkbook(singleExport, (wb, start, hiddenCol) -> {
            Sheet s = wb.getSheetAt(0);
            Row r0 = s.getRow(start);
            r0.getCell(0).setCellValue("RO-SYNC-TAMPER");
            r0.getCell(2).setCellValue(25);
            r0.getCell(3).setCellValue(77777);
            Row r1 = s.createRow(start + 1);
            r1.createCell(0).setCellValue("RO-NEW-TAMPER");
            r1.createCell(1).setCellValue("K-2");
            r1.createCell(2).setCellValue(30);
            r1.createCell(3).setCellValue(66666);
        });
        String syncPrev = mvc.perform(multipart(matUrl + "/import/preview")
                        .file(new MockMultipartFile("file", "s.xlsx", "application/octet-stream", syncWithNewRow))
                        .param("detailImportMode", "SYNC_KEYS").param("keyFields", "bizKey").param("targetBlockKey", "G"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Map<String, Object> syncData = (Map<String, Object>) JsonCodec.parseMap(syncPrev).get("data");
        List<Map<String, Object>> syncIgnored = (List<Map<String, Object>>) syncData.get("ignoredFields");
        assertNotNull(syncIgnored);
        assertTrue(syncIgnored.stream().anyMatch(f -> "calcAmt".equals(f.get("fieldCode"))));
        assertTrue(syncIgnored.stream().anyMatch(f -> "roCode".equals(f.get("fieldCode"))));
        long syncExec = Long.parseLong(String.valueOf(syncData.get("execGid")));
        mvc.perform(post("/api/v1/import-executions/" + syncExec + "/commit")).andExpect(status().isOk());
        UserContext.set(users.loadUserByUsername("admin"));
        List<Map<String, Object>> afterSync = (List<Map<String, Object>>) ((Map<?, ?>) workspaceQuery.getMaterialDetail(eastRel, "G", "TASK_PERIOD", 1, 20).get("data")).get("rows");
        Map<String, Map<String, Object>> syncByKey = new LinkedHashMap<>();
        for (Map<String, Object> row : afterSync) {
            Map<String, Object> v = (Map<String, Object>) row.get("values");
            syncByKey.put(String.valueOf(v.get("bizKey")), v);
        }
        assertEquals("RO-ORIG", syncByKey.get("K-1").get("roCode"));
        assertEquals("100", String.valueOf(syncByKey.get("K-1").get("calcAmt")));
        assertEquals("25", String.valueOf(syncByKey.get("K-1").get("inAmt")));
        assertNull(syncByKey.get("K-2").get("roCode"));
        assertNull(syncByKey.get("K-2").get("calcAmt"));
        assertEquals("30", String.valueOf(syncByKey.get("K-2").get("inAmt")));

        // 2d) APPEND：过滤只读列与公式列，并在 ignoredFields 中列出
        byte[] appendRow = mutateWorkbook(singleExport, (wb, start, hiddenCol) -> {
            Row r = wb.getSheetAt(0).getRow(start);
            r.getCell(0).setCellValue("RO-APP-TAMPER");
            r.getCell(1).setCellValue("K-3");
            r.getCell(2).setCellValue(40);
            r.getCell(3).setCellValue(55555);
        });
        String appPrev = mvc.perform(multipart(matUrl + "/import/preview")
                        .file(new MockMultipartFile("file", "a.xlsx", "application/octet-stream", appendRow))
                        .param("detailImportMode", "APPEND").param("targetBlockKey", "G"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Map<String, Object> appData = (Map<String, Object>) JsonCodec.parseMap(appPrev).get("data");
        List<Map<String, Object>> appIgnored = (List<Map<String, Object>>) appData.get("ignoredFields");
        assertNotNull(appIgnored);
        assertTrue(appIgnored.stream().anyMatch(f -> "calcAmt".equals(f.get("fieldCode"))));
        assertTrue(appIgnored.stream().anyMatch(f -> "roCode".equals(f.get("fieldCode"))));
        long appExec = Long.parseLong(String.valueOf(appData.get("execGid")));
        mvc.perform(post("/api/v1/import-executions/" + appExec + "/commit")).andExpect(status().isOk());
        UserContext.set(users.loadUserByUsername("admin"));
        List<Map<String, Object>> afterApp = (List<Map<String, Object>>) ((Map<?, ?>) workspaceQuery.getMaterialDetail(eastRel, "G", "TASK_PERIOD", 1, 20).get("data")).get("rows");
        Map<String, Object> k3 = afterApp.stream()
                .map(r -> (Map<String, Object>) r.get("values"))
                .filter(v -> "K-3".equals(v.get("bizKey"))).findFirst().orElseThrow();
        assertNull(k3.get("roCode"));
        assertNull(k3.get("calcAmt"));
        assertEquals("40", String.valueOf(k3.get("inAmt")));
    }

    // 覆盖规则：FIX-W1-05 —— 维度块 NUMBER 列配 FIXED_TEXT "—" 在 STANDARD 与 PRESENTATION 两种导出均成功且写出 "—"
    @Test
    @SuppressWarnings("unchecked")
    void dimensionFixedTextInNumberColumnExportsWithoutCrashInBothModes() throws Exception {
        UserContext.set(users.loadUserByUsername("admin"));
        var tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "W1_05_FIXED_DASH",
                "tmplName", "数值列固定文本导出测试",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "DIM_D", "blockName", "维度块", "tableType", "DIMENSION", "storageMode", "DIM_JSON"))
        ));
        var blocks = (List<Map<String, Object>>) tmpl.get("blocks");
        blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_IC", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "editable", false, "exportable", true),
                Map.of("fieldKey", "FK_IN", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "editable", false, "exportable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER", "editable", true, "exportable", true)
        ));
        blocks.get(0).put("items", List.of(
                Map.of("itemKey", "IK_DASH", "itemCode", "01", "itemName", "不适用项",
                        "cellConfig", Map.of("FK_AMT", Map.of("kind", "FIXED_TEXT", "defaultValue", "—")))
        ));
        long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        var saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-W1-05");
        var mat = bindingUseCase.registerNewMaterial(1001L, "W1-05-MAT", "固定文本导出资料", "", verGid, List.of(EAST), false);
        long dimRel = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                Long.class, mat.get("sourceIndexGid"), EAST);

        for (String exportMode : List.of("STANDARD", "PRESENTATION")) {
            byte[] bytes = mvc.perform(post("/api/v1/materials/" + dimRel + "/export")
                            .param("exportMode", exportMode))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsByteArray();
            try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                Sheet sheet = wb.getSheetAt(0);
                boolean foundDash = false;
                for (Row row : sheet) {
                    for (Cell cell : row) {
                        if (cell.getCellType() == CellType.STRING && "—".equals(cell.getStringCellValue())) {
                            foundDash = true;
                        }
                    }
                }
                assertTrue(foundDash, exportMode + " 导出必须包含固定文本单元格值 —");
            }
        }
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
        return JsonCodec.parseMap(sb.toString());
    }
}
