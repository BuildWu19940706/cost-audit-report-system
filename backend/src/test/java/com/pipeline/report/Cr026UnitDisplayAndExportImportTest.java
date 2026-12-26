package com.pipeline.report;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.engine.grid.BlockDisplayPolicy;
import com.pipeline.report.kernel.snapshot.PageSnapshotStore;
import com.pipeline.report.module.aggregate.application.AggregateCandidateUseCase;
import com.pipeline.report.module.excel.application.CommitImportUseCase;
import com.pipeline.report.module.excel.application.ExportWorkbookUseCase;
import com.pipeline.report.module.excel.application.StageImportUseCase;
import com.pipeline.report.module.fill.application.InstanceStateUseCase;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.application.SaveMultiOrgUseCase;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateBundleService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.shared.api.ValidationIssue;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.identity.ViewContext;
import com.pipeline.report.shared.jdbc.JsonCodec;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-026 专项自动化验收测试：
 * 覆盖 AT96、AT97、AT99、AT103、AT104、AT105、AT106、AT107、AT108、AT109、AT111。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr026_unit_export_import;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class Cr026UnitDisplayAndExportImportTest {

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService catalogService;
    @Autowired private TemplateDraftService draftService;
    @Autowired private TemplatePublishService publishService;
    @Autowired private TemplateBundleService bundleService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private SaveMultiOrgUseCase saveMultiOrgUseCase;
    @Autowired private InstanceStateUseCase instanceStateUseCase;
    @Autowired private AggregateCandidateUseCase aggregateCandidateUseCase;
    @Autowired private ExportWorkbookUseCase exportWorkbookUseCase;
    @Autowired private StageImportUseCase stageImportUseCase;
    @Autowired private CommitImportUseCase commitImportUseCase;
    @Autowired private PageSnapshotStore pageSnapshotStore;

    @AfterEach
    void tearDown() {
        ViewContext.clear();
        UserContext.clear();
        pageSnapshotStore.clearAllForTest();
    }

    private void login(String username) {
        UserContext.set(users.loadUserByUsername(username));
    }

    // =========================================================================
    // AT96: 维度块强制单位单选（含历史配置兼容、伪造多单位请求拒绝、不影响汇总与明细块）
    // =========================================================================
    @Test
    @SuppressWarnings("unchecked")
    void at96_dimensionForcedSingleSelectRejectsMultiOrgRequestsWhilePreservingAggregationAndDetail() {
        login("admin");
        Map<String, Object> dimBlock = new LinkedHashMap<>();
        dimBlock.put("blockKey", "DIM_1");
        dimBlock.put("blockName", "维度主表");
        dimBlock.put("tableType", "DIMENSION");
        dimBlock.put("storageMode", "DIM_JSON");
        dimBlock.put("queryConfig", Map.of("allowMultiOrgSelect", true)); // 试图传入多选
        dimBlock.put("unitAggregation", Map.of("enabled", true, "fields", List.of("FK_AMT")));
        dimBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "项目编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "项目名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        dimBlock.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "营业收入")));

        Map<String, Object> dtlBlock = new LinkedHashMap<>();
        dtlBlock.put("blockKey", "DTL_1");
        dtlBlock.put("blockName", "明细块");
        dtlBlock.put("tableType", "DETAIL");
        dtlBlock.put("storageMode", "DTL_JSON");
        dtlBlock.put("queryConfig", Map.of("allowMultiOrgSelect", true, "pagination", true, "pageSizes", List.of(20, 50), "defaultPageSize", 20));
        dtlBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_D1", "fieldCode", "name", "fieldName", "合同名称", "dataType", "TEXT", "visible", true, "editable", true)
        ));

        Map<String, Object> created = catalogService.createTemplate(Map.of(
                "tmplCode", "CR026_AT96", "tmplName", "AT96混合模板", "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = draftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", List.of(dimBlock, dtlBlock)));
        // 保存草稿已自动强制维度块 allowMultiOrgSelect=false
        List<Map<String, Object>> savedBlocks = (List<Map<String, Object>>) saved.get("blocks");
        Map<String, Object> savedDimQc = (Map<String, Object>) savedBlocks.get(0).get("queryConfig");
        assertEquals(false, savedDimQc.get("allowMultiOrgSelect"));

        publishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-AT96");
        // 模拟历史已发布版本中残留 allowMultiOrgSelect=true（不改写发布版本，运行时依然强制按单选拦截）
        jdbc.update("UPDATE OOS_PC_RPT_TMPL_BLOCK SET BLOCK_CONFIG_JSON = ? WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = 'DIM_1'",
                "{\"matchFields\":[\"itemCode\"],\"reportInfo\":{\"title\":\"维度主表\"},\"queryConfig\":{\"allowMultiOrgSelect\":true}}", verGid);

        bindingUseCase.registerNewMaterial(1001L, "CR026-AT96", "AT96资料", "", verGid, List.of("ORG_HQ", "ORG_EAST", "ORG_NORTH"), false);
        long hqRel = findRel("CR026-AT96", "ORG_HQ");
        long eastRel = findRel("CR026-AT96", "ORG_EAST");
        long northRel = findRel("CR026-AT96", "ORG_NORTH");

        // 1. 维度块多单位读取被拒绝
        BizException readEx = assertThrows(BizException.class, () ->
                workspaceQuery.getMultiOrgBlockData(eastRel, "DIM_1", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH")));
        assertEquals("VALIDATION_ERROR", readEx.getCode());

        // 2. 维度块多单位协同保存被拒绝
        BizException saveEx = assertThrows(BizException.class, () ->
                saveMultiOrgUseCase.saveMultiOrgBlockData(eastRel, "DIM_1", Map.of(
                        "periodKey", "TASK_PERIOD",
                        "units", List.of(Map.of("relUnitGid", eastRel, "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amt", "10"))))))));
        assertEquals("VALIDATION_ERROR", saveEx.getCode());

        // 3. 维度块多单位本块普通导出与标准导出均被拒绝
        assertThrows(BizException.class, () ->
                exportWorkbookUseCase.exportBlockNormal(eastRel, "DIM_1", "EXCEL", "ALL", "TASK_PERIOD",
                        List.of("ORG_EAST", "ORG_NORTH"), Map.of(), 1, 50, null));
        assertThrows(BizException.class, () ->
                exportWorkbookUseCase.exportMaterial(eastRel, "TASK_PERIOD", "STANDARD", "DIM_1",
                        List.of("ORG_EAST", "ORG_NORTH"), Map.of(), true, false));

        // 4. 维度块跨单位汇总候选仍可列出多个合法下级来源单位
        var candidates = aggregateCandidateUseCase.listAggregationCandidates(hqRel, "DIM_1");
        assertTrue(candidates.candidates().size() >= 2, "维度汇总仍应返回多个合法来源单位");

        // 5. 同模板的明细块 DTL_1 仍可正常多单位查看
        saveBlockUseCase.saveBlockData(eastRel, "DTL_1", Map.of("rows", List.of(Map.of("values", Map.of("name", "华东合同")))));
        saveBlockUseCase.saveBlockData(northRel, "DTL_1", Map.of("rows", List.of(Map.of("values", Map.of("name", "华北合同")))));
        Map<String, Object> multiDtl = workspaceQuery.getMultiOrgBlockData(eastRel, "DTL_1", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"));
        assertEquals(2, ((Number) multiDtl.get("total")).intValue());
    }

    // =========================================================================
    // AT97: ENTITY 与 DTL_JSON 填报单位列缺省行为不同 + 显式覆盖 + 配置包往返 + 发布提醒
    // =========================================================================
    @Test
    @SuppressWarnings("unchecked")
    void at97_entityAndDtlJsonReportingOrgColumnDefaultsOverridesAndBundleRoundTrip() throws Exception {
        login("admin");
        Map<String, Object> entityDefaultBlock = new LinkedHashMap<>();
        entityDefaultBlock.put("blockKey", "ENT_DEF");
        entityDefaultBlock.put("blockName", "实体默认块");
        entityDefaultBlock.put("tableType", "DETAIL");
        entityDefaultBlock.put("storageMode", "ENTITY");
        entityDefaultBlock.put("businessType", "ENT_ACCOUNT");
        entityDefaultBlock.put("resourceGid", 8001L);
        entityDefaultBlock.put("queryConfig", Map.of("allowMultiOrgSelect", true, "pagination", true, "pageSizes", List.of(20, 50), "defaultPageSize", 20));
        entityDefaultBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_E1", "fieldCode", "ACC_BOOK_NAME", "fieldName", "会计主体名称", "dataType", "TEXT", "visible", true, "editable", true)
        ));

        Map<String, Object> jsonDefaultBlock = new LinkedHashMap<>();
        jsonDefaultBlock.put("blockKey", "JSON_DEF");
        jsonDefaultBlock.put("blockName", "公共默认块");
        jsonDefaultBlock.put("tableType", "DETAIL");
        jsonDefaultBlock.put("storageMode", "DTL_JSON");
        jsonDefaultBlock.put("queryConfig", Map.of("allowMultiOrgSelect", true, "pagination", true, "pageSizes", List.of(20, 50), "defaultPageSize", 20));
        jsonDefaultBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_J1", "fieldCode", "contractNo", "fieldName", "合同编号", "dataType", "TEXT", "visible", true, "editable", true)
        ));

        Map<String, Object> jsonExplicitFalse = new LinkedHashMap<>();
        jsonExplicitFalse.put("blockKey", "JSON_OFF");
        jsonExplicitFalse.put("blockName", "公共显式关闭块");
        jsonExplicitFalse.put("tableType", "DETAIL");
        jsonExplicitFalse.put("storageMode", "DTL_JSON");
        jsonExplicitFalse.put("queryConfig", Map.of("allowMultiOrgSelect", true, "showReportingOrgColumn", false,
                "pagination", true, "pageSizes", List.of(20, 50), "defaultPageSize", 20));
        jsonExplicitFalse.put("fields", List.of(
                Map.of("fieldKey", "FK_J2", "fieldCode", "contractNo", "fieldName", "合同编号", "dataType", "TEXT", "visible", true, "editable", true)
        ));

        Map<String, Object> created = catalogService.createTemplate(Map.of(
                "tmplCode", "CR026_AT97", "tmplName", "AT97明细单位列模板", "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = draftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"),
                "blocks", List.of(entityDefaultBlock, jsonDefaultBlock, jsonExplicitFalse)));

        // 校验发布前对自定义明细缺可见业务单位列给出非阻断 WARNING，允许发布
        List<ValidationIssue> issues = draftService.checkDraft(verGid);
        assertTrue(issues.stream().anyMatch(i -> "ENTITY_MISSING_VISIBLE_ORG_FIELD".equals(i.getCode()) && "WARNING".equals(i.getSeverity())));
        assertTrue(issues.stream().noneMatch(i -> "BLOCKING".equals(i.getSeverity())));
        publishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-AT97");

        // 验证未配置 vs 显式 false 在配置包导出中严格区分
        Map<String, Object> bundle = bundleService.exportConfigBundle(List.of(((Number) created.get("tmplGid")).longValue()), null, "LATEST_PUBLISHED");
        List<Map<String, Object>> tmpls = (List<Map<String, Object>>) bundle.get("templates");
        List<Map<String, Object>> bBlocks = (List<Map<String, Object>>) tmpls.get(0).get("blocks");
        assertFalse(((Map<String, Object>) bBlocks.get(0).get("queryConfig")).containsKey("showReportingOrgColumn"), "ENTITY 未配置时不应写入该键");
        assertFalse(((Map<String, Object>) bBlocks.get(1).get("queryConfig")).containsKey("showReportingOrgColumn"), "DTL_JSON 未配置时不应写入该键");
        assertEquals(Boolean.FALSE, ((Map<String, Object>) bBlocks.get(2).get("queryConfig")).get("showReportingOrgColumn"), "显式 false 必须原样保留");

        // 绑定并实际多单位普通导出 CSV，核对实体默认隐藏、公共默认显示、显式关闭隐藏、单选始终隐藏
        bindingUseCase.registerNewMaterial(1001L, "CR026-AT97", "AT97资料", "", verGid, List.of("ORG_EAST", "ORG_NORTH"), false);
        long eastRel = findRel("CR026-AT97", "ORG_EAST");
        long northRel = findRel("CR026-AT97", "ORG_NORTH");
        saveBlockUseCase.saveBlockData(eastRel, "ENT_DEF", Map.of("rows", List.of(Map.of("values", Map.of("ACC_BOOK_NAME", "华东主体")))));
        saveBlockUseCase.saveBlockData(northRel, "ENT_DEF", Map.of("rows", List.of(Map.of("values", Map.of("ACC_BOOK_NAME", "华北主体")))));
        saveBlockUseCase.saveBlockData(eastRel, "JSON_DEF", Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "E-01")))));
        saveBlockUseCase.saveBlockData(northRel, "JSON_DEF", Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "N-01")))));
        saveBlockUseCase.saveBlockData(eastRel, "JSON_OFF", Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "E-02")))));
        saveBlockUseCase.saveBlockData(northRel, "JSON_OFF", Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "N-02")))));

        String entMultiCsv = stripBom(exportWorkbookUseCase.exportBlockNormal(
                eastRel, "ENT_DEF", "CSV", "ALL", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), Map.of(), 1, 20, null));
        String jsonMultiCsv = stripBom(exportWorkbookUseCase.exportBlockNormal(
                eastRel, "JSON_DEF", "CSV", "ALL", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), Map.of(), 1, 20, null));
        String jsonOffMultiCsv = stripBom(exportWorkbookUseCase.exportBlockNormal(
                eastRel, "JSON_OFF", "CSV", "ALL", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), Map.of(), 1, 20, null));
        String jsonSingleCsv = stripBom(exportWorkbookUseCase.exportBlockNormal(
                eastRel, "JSON_DEF", "CSV", "ALL", "TASK_PERIOD", List.of("ORG_EAST"), Map.of(), 1, 20, null));

        assertFalse(entMultiCsv.split("\r\n")[0].contains("填报单位"), "ENTITY 缺省关闭填报单位列");
        assertTrue(jsonMultiCsv.split("\r\n")[0].startsWith("填报单位,"), "DTL_JSON 多选缺省开启填报单位列");
        assertFalse(jsonOffMultiCsv.split("\r\n")[0].contains("填报单位"), "DTL_JSON 显式关闭时不显示填报单位列");
        assertFalse(jsonSingleCsv.split("\r\n")[0].contains("填报单位"), "单选始终隐藏填报单位列");
    }

    // =========================================================================
    // AT99 / AT103 / AT104 / AT105 / AT106:
    // 三范围导出(1000/135/20)、序号41~60、visible×exportable四组合、格式校验、当前页快照100 vs 200
    // =========================================================================
    @Test
    @SuppressWarnings("unchecked")
    void at99_103_104_105_106_scopesRowNoVisibleExportableFormatsAndPageSnapshotConsistency() throws Exception {
        login("admin");
        Map<String, Object> dtlBlock = new LinkedHashMap<>();
        dtlBlock.put("blockKey", "B_EXP");
        dtlBlock.put("blockName", "综合导出明细");
        dtlBlock.put("tableType", "DETAIL");
        dtlBlock.put("storageMode", "DTL_JSON");
        dtlBlock.put("reportInfo", Map.of(
                "title", "综合导出明细表",
                "unitInfo", "单位：万元",
                "instructions", "用于验收普通导出与整表导出差异",
                "exportOptions", Map.of("showRowNo", true)));
        dtlBlock.put("queryConfig", Map.of(
                "allowMultiOrgSelect", true, "pagination", true,
                "pageSizes", List.of(20, 50, 100), "defaultPageSize", 20));
        dtlBlock.put("fields", List.of(
                Map.ofEntries(Map.entry("fieldKey", "F1"), Map.entry("fieldCode", "code"), Map.entry("fieldName", "长编码"), Map.entry("headerPath", "基础信息"), Map.entry("dataType", "TEXT"), Map.entry("visible", true), Map.entry("exportable", true), Map.entry("queryable", true), Map.entry("queryMode", "LIKE")),
                Map.ofEntries(Map.entry("fieldKey", "F2"), Map.entry("fieldCode", "amt"), Map.entry("fieldName", "金额"), Map.entry("headerPath", "基础信息"), Map.entry("dataType", "NUMBER"), Map.entry("displayFormat", "THOUSANDS"), Map.entry("displayScale", 2), Map.entry("visible", true), Map.entry("exportable", false), Map.entry("queryable", true), Map.entry("queryMode", "RANGE")),
                Map.of("fieldKey", "F3", "fieldCode", "hiddenExp", "fieldName", "整表隐藏列", "dataType", "TEXT", "visible", false, "exportable", true),
                Map.of("fieldKey", "F4", "fieldCode", "bothOff", "fieldName", "双关列", "dataType", "TEXT", "visible", false, "exportable", false),
                Map.of("fieldKey", "F5", "fieldCode", "bizDate", "fieldName", "业务日期", "dataType", "DATE", "visible", true, "exportable", true),
                Map.of("fieldKey", "F6", "fieldCode", "svcType", "fieldName", "服务类型", "dataType", "ENUM", "enumCode", "DICT_SERVICE_TYPE", "visible", true, "exportable", true),
                Map.of("fieldKey", "F7", "fieldCode", "flag", "fieldName", "是否有效", "dataType", "BOOLEAN", "visible", true, "exportable", true),
                Map.of("fieldKey", "F8", "fieldCode", "bigNum", "fieldName", "超长数值", "dataType", "NUMBER", "visible", true, "exportable", true),
                Map.of("fieldKey", "F9", "fieldCode", "note", "fieldName", "备注", "dataType", "TEXT", "visible", true, "exportable", true)
        ));

        Map<String, Object> created = catalogService.createTemplate(Map.of(
                "tmplCode", "CR026_EXP_MAT", "tmplName", "CR026导出验收表", "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = draftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", List.of(dtlBlock)));
        publishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-EXP-MAT");
        bindingUseCase.registerNewMaterial(1001L, "CR026-EXP", "CR026导出资料", "", verGid, List.of("ORG_EAST", "ORG_NORTH"), false);
        long eastRel = findRel("CR026-EXP", "ORG_EAST");
        long northRel = findRel("CR026-EXP", "ORG_NORTH");

        // 灌入 1000 条（华东 500 + 华北 500），其中 135 条满足 code LIKE "MATCH"（华东 70 + 华北 65）
        List<Map<String, Object>> eastRows = new ArrayList<>();
        List<Map<String, Object>> northRows = new ArrayList<>();
        for (int i = 1; i <= 500; i++) {
            boolean matchEast = i <= 70;
            eastRows.add(Map.of("recordKey", String.format("E_%04d", i), "values", Map.of(
                    "code", matchEast ? String.format("00MATCH_%03d", i) : String.format("00OTHER_%03d", i),
                    "amt", i == 1 ? "0" : (i == 41 ? "100" : String.valueOf(i)),
                    "hiddenExp", "SECRET_EXP_" + i,
                    "bothOff", "SECRET_OFF_" + i,
                    "bizDate", "2025-03-15",
                    "svcType", "管线代维",
                    "flag", i % 2 == 1 ? "1" : "0",
                    "bigNum", "123456789012345678.95",
                    "note", i == 41 ? "=SUM(A1:A2)" : (i == 42 ? "-123.45" : "含,逗号\"引号\"")
            )));
            boolean matchNorth = i <= 65;
            northRows.add(Map.of("recordKey", String.format("N_%04d", i), "values", Map.of(
                    "code", matchNorth ? String.format("00MATCH_N_%03d", i) : String.format("00OTHER_N_%03d", i),
                    "amt", String.valueOf(1000 + i),
                    "hiddenExp", "SECRET_N_" + i,
                    "bothOff", "OFF_N_" + i,
                    "bizDate", "2025-04-20",
                    "svcType", "站场巡检",
                    "flag", "0",
                    "bigNum", "987654321098765432.10",
                    "note", "华北备注"
            )));
        }
        saveBlockUseCase.saveBlockData(eastRel, "B_EXP", Map.of("rows", eastRows));
        saveBlockUseCase.saveBlockData(northRel, "B_EXP", Map.of("rows", northRows));

        Map<String, Object> filter = Map.of("code", "MATCH");
        List<String> twoOrgs = List.of("ORG_EAST", "ORG_NORTH");

        // 加载第 3 页（每页 20 条，命中 135 条，第 3 页序号 41~60，其中首行 E_0041 金额=100）
        Map<String, Object> page3 = workspaceQuery.getMultiOrgBlockData(eastRel, "B_EXP", "TASK_PERIOD", twoOrgs, filter, 3, 20);
        assertEquals(135, ((Number) page3.get("total")).intValue());
        assertEquals(20, ((List<?>) page3.get("rows")).size());
        String snapId = (String) page3.get("pageSnapshotId");
        assertNotNull(snapId);

        // AT106：加载第 3 页（金额=100）后，将底层数据改为 200，不刷新直接导出当前页 Excel & CSV -> 仍为 100
        saveBlockUseCase.saveBlockData(eastRel, "B_EXP", Map.of(
                "rows", List.of(Map.of("recordKey", "E_0041", "values", Map.of(
                        "code", "00MATCH_041", "amt", "200", "hiddenExp", "SECRET_EXP_41",
                        "bothOff", "SECRET_OFF_41", "bizDate", "2025-03-15", "svcType", "管线代维",
                        "flag", "1", "bigNum", "123456789012345678.95", "note", "=SUM(A1:A2)")))));

        // 1. ALL (1000条, 序号 1~1000), FILTERED (135条, 序号 1~135), CURRENT_PAGE (20条, 序号 41~60 且值仍为 100)
        String allCsv = stripBom(exportWorkbookUseCase.exportBlockNormal(
                eastRel, "B_EXP", "CSV", "ALL", "TASK_PERIOD", twoOrgs, filter, 3, 20, snapId));
        String filteredCsv = stripBom(exportWorkbookUseCase.exportBlockNormal(
                eastRel, "B_EXP", "CSV", "FILTERED", "TASK_PERIOD", twoOrgs, filter, 3, 20, snapId));
        String pageCsv = stripBom(exportWorkbookUseCase.exportBlockNormal(
                eastRel, "B_EXP", "CSV", "CURRENT_PAGE", "TASK_PERIOD", twoOrgs, filter, 3, 20, snapId));

        String[] allLines = allCsv.split("\r\n");
        String[] filteredLines = filteredCsv.split("\r\n");
        String[] pageLines = pageCsv.split("\r\n");
        assertEquals(1001, allLines.length, "AT103 全量应为 1 表头 + 1000 行");
        assertEquals(136, filteredLines.length, "AT103 按当前条件应为 1 表头 + 135 行");
        assertEquals(21, pageLines.length, "AT103 当前页应为 1 表头 + 20 行");

        // AT104 & AT105 CSV 表头、列序、可见性、公式防护与纯负数、当前页序号 41~60 与金额 100
        assertEquals("序号,填报单位,基础信息/长编码,基础信息/金额,业务日期,服务类型,是否有效,超长数值,备注", pageLines[0]);
        assertFalse(pageCsv.contains("整表隐藏列"), "visible=false,exportable=true 不得进入普通 CSV");
        assertFalse(pageCsv.contains("双关列"), "visible=false,exportable=false 不得进入普通 CSV");
        assertFalse(pageCsv.contains("__ORG__") || pageCsv.contains("__ROW_NO__"), "CSV 禁止含系统编码行");
        assertTrue(pageLines[1].startsWith("41,华东管道分公司,00MATCH_041,100,2025-03-15,管线代维,是,123456789012345678.95,'=SUM(A1:A2)"),
                "实际首行: " + pageLines[1]);
        assertTrue(pageLines[2].startsWith("42,华东管道分公司,00MATCH_042,42,2025-03-15,管线代维,否,123456789012345678.95,-123.45"),
                "实际次行: " + pageLines[2]);
        assertTrue(pageLines[20].startsWith("60,"), "当前页末行序号应为 60");

        // AT104 & AT105 & AT106 普通 Excel 检查（POI 逐格核对）
        byte[] pageXlsx = exportWorkbookUseCase.exportBlockNormal(
                eastRel, "B_EXP", "EXCEL", "CURRENT_PAGE", "TASK_PERIOD", twoOrgs, filter, 3, 20, snapId);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(pageXlsx))) {
            Sheet sheet = wb.getSheetAt(0);
            // Row 0: title, Row 1: subtitle/unit, Row 2: group header, Row 3: leaf header, Row 4..23: 20 data rows
            assertEquals("基础信息", sheet.getRow(2).getCell(2).getStringCellValue());
            // 检查多级表头合并坐标：序号(2..3,0..0), 填报单位(2..3,1..1), 基础信息(2..2,2..3)
            List<CellRangeAddress> regions = sheet.getMergedRegions();
            assertTrue(regions.contains(new CellRangeAddress(2, 3, 0, 0)), "序号应跨表头行纵向合并");
            assertTrue(regions.contains(new CellRangeAddress(2, 3, 1, 1)), "填报单位应跨表头行纵向合并");
            assertTrue(regions.contains(new CellRangeAddress(2, 2, 2, 3)), "基础信息分组应横向合并 2 列");
            Row r0 = sheet.getRow(4);
            assertEquals(41.0, r0.getCell(0).getNumericCellValue());
            assertEquals("华东管道分公司", r0.getCell(1).getStringCellValue());
            assertEquals("00MATCH_041", r0.getCell(2).getStringCellValue()); // 前导零无损文本
            assertEquals(100.0, r0.getCell(3).getNumericCellValue()); // 当前页快照保持 100，非 200！
            assertEquals("#,##0.00", r0.getCell(3).getCellStyle().getDataFormatString());
            assertEquals("yyyy-mm-dd", r0.getCell(4).getCellStyle().getDataFormatString());
            assertEquals("管线代维", r0.getCell(5).getStringCellValue());
            assertEquals("是", r0.getCell(6).getStringCellValue());
            assertEquals(CellType.STRING, r0.getCell(7).getCellType());
            assertEquals("123456789012345678.95", r0.getCell(7).getStringCellValue()); // >15位无损文本
            assertEquals("'=SUM(A1:A2)", r0.getCell(8).getStringCellValue()); // 公式注入防护
        }

        // 普通 Excel 禁止回导（AT109）
        BizException normalReimportEx = assertThrows(BizException.class, () ->
                stageImportUseCase.previewImport(eastRel, pageXlsx, "UPDATE_ONLY", List.of(), "B_EXP", "TASK_PERIOD"));
        assertEquals("VALIDATION_ERROR", normalReimportEx.getCode());

        // AT104 整表标准 Excel：仅输出 exportable=true（包含 F3 整表隐藏列，排除 F2 visible=true,exportable=false 和 F4）
        byte[] wholeXlsx = exportWorkbookUseCase.exportMaterial(eastRel, "TASK_PERIOD", "STANDARD", null, twoOrgs, filter, false, false);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(wholeXlsx))) {
            String allText = collectSheetText(wb.getSheetAt(0));
            assertTrue(allText.contains("整表隐藏列"), "visible=false,exportable=true 必须进入整表导出");
            assertFalse(allText.contains("金额"), "visible=true,exportable=false 不应进入整表导出");
            assertFalse(allText.contains("双关列"), "visible=false,exportable=false 不应进入整表导出");
            assertFalse(allText.contains("填报单位"), "整表导出不加系统填报单位列");
        }

        // AT106 快照越权与过期校验
        login("north_filler");
        BizException crossUserEx = assertThrows(BizException.class, () ->
                exportWorkbookUseCase.exportBlockNormal(eastRel, "B_EXP", "CSV", "CURRENT_PAGE", "TASK_PERIOD", twoOrgs, filter, 3, 20, snapId));
        assertEquals("FORBIDDEN", crossUserEx.getCode());

        login("admin");
        pageSnapshotStore.expireForTest(snapId);
        BizException expiredEx = assertThrows(BizException.class, () ->
                exportWorkbookUseCase.exportBlockNormal(eastRel, "B_EXP", "EXCEL", "CURRENT_PAGE", "TASK_PERIOD", twoOrgs, filter, 3, 20, snapId));
        assertEquals("VALIDATION_ERROR", expiredEx.getCode());
        assertEquals(PageSnapshotStore.EXPIRED_MESSAGE, expiredEx.getMessage());
    }

    // =========================================================================
    // AT108 & AT109:
    // 停用整表回导（含伪造旧V1单块整表、旧无目标块 PREVIEWED 提交拒绝、已提交历史幂等重放）
    // + 本块多单位 UPDATE_ONLY 未改冻结单位放行、改动冻结或禁代填单位整次拒绝
    // =========================================================================
    @Test
    @SuppressWarnings("unchecked")
    void at108_109_disableWholeTableReimportIncludingLegacyPreviewedAndPreserveSingleBlockMultiOrgGuards() throws Exception {
        var fixture = importFixture();
        long eastRel = fixture.east(), northRel = fixture.north(), bindingGid = fixture.binding();

        // 1. AT108: 伪造历史 V1 整表文件（即使只有 1 个块且 reimportable=true，但无 singleBlockExport=true）必须被拒绝
        byte[] wholeNew = exportWorkbookUseCase.exportMaterial(eastRel, "TASK_PERIOD", "STANDARD", null, List.of(), Map.of(), false, false);
        byte[] legacyV1Whole = patchMetaReimportableTrueWithoutSingleBlockFlag(wholeNew);
        int revBefore = currentDataRev(eastRel);
        BizException exNew = assertThrows(BizException.class, () ->
                stageImportUseCase.previewImport(eastRel, wholeNew, "SYNC_KEYS", List.of("contractNo"), "B_IMP", "TASK_PERIOD"));
        assertTrue(exNew.getMessage().contains("整表导出文件不支持回导"));
        BizException exLegacy = assertThrows(BizException.class, () ->
                stageImportUseCase.previewImport(eastRel, legacyV1Whole, "SYNC_KEYS", List.of("contractNo"), "B_IMP", "TASK_PERIOD"));
        assertTrue(exLegacy.getMessage().contains("整表导出文件不支持回导"));
        assertEquals(revBefore, currentDataRev(eastRel));

        // 2. AT108: 升级前遗留的无 targetBlockKey 的 PREVIEWED 执行记录，在提交阶段必须拒绝
        byte[] validSingle = exportWorkbookUseCase.exportMaterial(eastRel, "TASK_PERIOD", "STANDARD", "B_IMP", List.of(), Map.of(), true, false);
        Map<String, Object> validPre = stageImportUseCase.previewImport(eastRel, validSingle, "UPDATE_ONLY", List.of(), "B_IMP", "TASK_PERIOD");
        long execGid = ((Number) validPre.get("execGid")).longValue();
        // 模拟历史无 targetBlockKey 的 PREVIEWED 记录
        String rawCtx = jdbc.queryForObject("SELECT EXPECTED_CONTEXT_JSON FROM OOS_PC_RPT_EXECUTION WHERE EXEC_GID = ?", String.class, execGid);
        Map<String, Object> mutCtx = new LinkedHashMap<>(JsonCodec.parseMapExact(rawCtx));
        mutCtx.remove("targetBlockKey");
        jdbc.update("UPDATE OOS_PC_RPT_EXECUTION SET BLOCK_KEY = NULL, EXPECTED_CONTEXT_JSON = ? WHERE EXEC_GID = ?",
                JsonCodec.toJson(mutCtx), execGid);
        BizException legacyCommitEx = assertThrows(BizException.class, () -> commitImportUseCase.commitImport(execGid));
        assertEquals("VALIDATION_ERROR", legacyCommitEx.getCode());
        assertTrue(legacyCommitEx.getMessage().contains("旧整表回导已停用"));
        assertEquals(revBefore, currentDataRev(eastRel));

        // 3. AT109: 多单位标准回导文件（UPDATE_ONLY）：冻结华北但不改动华北行，只改华东行 -> 成功！
        byte[] multiStd = exportWorkbookUseCase.exportMaterial(
                eastRel, "TASK_PERIOD", "STANDARD", "B_IMP", List.of("ORG_EAST", "ORG_NORTH"), Map.of(), true, false);
        instanceStateUseCase.setSingleFreeze(northRel, true);
        byte[] onlyEastEdited = editAmountInWorkbook(multiStd, "HT-E", "155");
        Map<String, Object> multiPre = stageImportUseCase.previewImport(eastRel, onlyEastEdited, "UPDATE_ONLY", List.of(), "B_IMP", "TASK_PERIOD");
        assertEquals(1, ((Number) multiPre.get("updateCount")).intValue());
        assertEquals(1, ((Number) multiPre.get("unchangedCount")).intValue());
        Map<String, Object> multiCommitted = commitImportUseCase.commitImport(((Number) multiPre.get("execGid")).longValue());
        assertEquals("COMMITTED", multiCommitted.get("status"));

        // 4. AT109: 若改动了已冻结的华北行 -> 整次拒绝（FROZEN）
        byte[] frozenNorthEdited = editAmountInWorkbook(multiStd, "HT-N", "299");
        BizException frozenEx = assertThrows(BizException.class, () ->
                stageImportUseCase.previewImport(eastRel, frozenNorthEdited, "UPDATE_ONLY", List.of(), "B_IMP", "TASK_PERIOD"));
        assertEquals("FROZEN", frozenEx.getCode());

        // 5. AT109 & AT80: 解冻华北后关闭 allowProxyFill，总部改动下级华北行 -> 整次拒绝（PROXY_FILL_FORBIDDEN）
        instanceStateUseCase.setSingleFreeze(northRel, false);
        bindingUseCase.updateBindingConfig(bindingGid, null, null, false);
        BizException proxyEx = assertThrows(BizException.class, () ->
                stageImportUseCase.previewImport(eastRel, frozenNorthEdited, "UPDATE_ONLY", List.of(), "B_IMP", "TASK_PERIOD"));
        assertEquals("PROXY_FILL_FORBIDDEN", proxyEx.getCode());
    }

    private record ImportFixture(long east, long north, long binding, long version) {}

    private ImportFixture importFixture() {
        login("admin");
        Map<String, Object> dtlBlock = new LinkedHashMap<>();
        dtlBlock.put("blockKey", "B_IMP");
        dtlBlock.put("blockName", "回导明细块");
        dtlBlock.put("tableType", "DETAIL");
        dtlBlock.put("storageMode", "DTL_JSON");
        dtlBlock.put("queryConfig", Map.of("allowMultiOrgSelect", true, "excelImportPolicy", "FULL",
                "pagination", true, "pageSizes", List.of(20, 50), "defaultPageSize", 20));
        dtlBlock.put("fields", List.of(
                Map.of("fieldKey", "F1", "fieldCode", "contractNo", "fieldName", "合同编号", "queryable", true, "queryMode", "IN", "dataType", "TEXT", "visible", true, "editable", true, "exportable", true),
                Map.of("fieldKey", "F2", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true, "exportable", true)
        ));

        Map<String, Object> created = catalogService.createTemplate(Map.of(
                "tmplCode", "CR026_AT108", "tmplName", "AT108单块模板", "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = draftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", List.of(dtlBlock)));
        publishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-AT108");
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "CR026-108", "AT108资料", "", verGid, List.of("ORG_EAST", "ORG_NORTH"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long eastRel = findRel("CR026-108", "ORG_EAST");
        long northRel = findRel("CR026-108", "ORG_NORTH");

        saveBlockUseCase.saveBlockData(eastRel, "B_IMP", Map.of("rows", List.of(Map.of("recordKey", "RK_1", "values", Map.of("contractNo", "HT-E", "amt", "100")))));
        saveBlockUseCase.saveBlockData(northRel, "B_IMP", Map.of("rows", List.of(Map.of("recordKey", "RK_1", "values", Map.of("contractNo", "HT-N", "amt", "200")))));

        return new ImportFixture(eastRel, northRel, bindingGid, verGid);
    }

    @Test
    void at109_rejectsAnotherMaterialWithSameUnitPeriodAndTemplate() {
        var f = importFixture();
        byte[] file = exportWorkbookUseCase.exportMaterial(f.east(), "TASK_PERIOD", "STANDARD", "B_IMP", List.of(), Map.of(), true, false);
        bindingUseCase.registerNewMaterial(1001L, "CR026-OTHER", "另一份资料", "", f.version(), List.of("ORG_EAST"), false);
        long other = findRel("CR026-OTHER", "ORG_EAST");
        assertEquals("CONTEXT_MISMATCH", assertThrows(BizException.class, () ->
                stageImportUseCase.previewImport(other, file, "APPEND", List.of(), "B_IMP", "TASK_PERIOD")).getCode());
    }

    @Test
    void at103_106_inFiltersAgreeAndRejectMismatchedSnapshotAndUnit() {
        var f = importFixture();
        var units = List.of("ORG_EAST", "ORG_NORTH");
        Map<String, Object> filters = Map.of("contractNo", "HT-E,HT-N");
        var page = workspaceQuery.getMultiOrgBlockData(f.east(), "B_IMP", "TASK_PERIOD", units, filters, 1, 20);
        assertEquals(2, page.get("total"));
        String csv = stripBom(exportWorkbookUseCase.exportBlockNormal(f.east(), "B_IMP", "CSV", "FILTERED",
                "TASK_PERIOD", units, filters, 1, 20, null));
        assertTrue(csv.contains("HT-E") && csv.contains("HT-N"));
        assertThrows(BizException.class, () -> exportWorkbookUseCase.exportBlockNormal(f.east(), "B_IMP", "CSV",
                "CURRENT_PAGE", "TASK_PERIOD", units, Map.of("contractNo", "HT-N"), 1, 20, (String) page.get("pageSnapshotId")));
        assertThrows(BizException.class, () -> exportWorkbookUseCase.exportBlockNormal(f.east(), "B_IMP", "CSV",
                "ALL", "TASK_PERIOD", List.of("ORG_NORTH"), Map.of(), 1, 20, null));
    }

    @Test
    void at103_limitAppliesToMatchedRowsAndNotSourceCount() {
        var f = importFixture();
        saveBlockUseCase.saveBlockData(f.east(), "B_IMP", Map.of("rows", List.of(
                Map.of("recordKey", "RK_2", "values", Map.of("contractNo", "HT-2", "amt", "200")))));
        var target = org.springframework.test.util.AopTestUtils.getUltimateTargetObject(exportWorkbookUseCase);
        var original = org.springframework.test.util.ReflectionTestUtils.getField(target, "maxExportRows");
        try {
            org.springframework.test.util.ReflectionTestUtils.setField(target, "maxExportRows", 1);
            var csv = stripBom(exportWorkbookUseCase.exportBlockNormal(f.east(), "B_IMP", "CSV", "FILTERED",
                    "TASK_PERIOD", List.of("ORG_EAST"), Map.of("contractNo", "HT-2"), 1, 20, null));
            assertTrue(csv.contains("HT-2"));
            assertFalse(csv.contains("HT-E"));
            assertEquals("LIMIT_EXCEEDED", assertThrows(BizException.class, () -> exportWorkbookUseCase.exportBlockNormal(
                    f.east(), "B_IMP", "CSV", "ALL", "TASK_PERIOD", List.of("ORG_EAST"), Map.of(), 1, 20, null)).getCode());
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(target, "maxExportRows", original);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void at111_mixedRowsReflectTheirOwnFreezeState() {
        var f = importFixture();
        instanceStateUseCase.setSingleFreeze(f.east(), true);
        var page = workspaceQuery.getMultiOrgBlockData(f.east(), "B_IMP", "TASK_PERIOD",
                List.of("ORG_EAST", "ORG_NORTH"), Map.of(), 1, 20);
        var rows = (List<Map<String, Object>>) page.get("rows");
        assertEquals(false, rows.get(0).get("sourceWritable"));
        assertEquals(true, rows.get(1).get("sourceWritable"));
    }

    @Test
    void at106_removedScopeCannotReadOrExportEvenWithOldSnapshot() {
        var f = importFixture();
        var detail = workspaceQuery.getMaterialDetail(f.east(), "B_IMP", "TASK_PERIOD", 1, 20);
        String token = (String) detail.get("pageSnapshotId");
        bindingUseCase.updateBindingConfig(f.binding(), List.of("ORG_NORTH"), null);

        for (String scope : List.of("CURRENT_PAGE", "FILTERED", "ALL")) {
            for (String format : List.of("CSV", "EXCEL")) {
                var error = assertThrows(BizException.class, () -> exportWorkbookUseCase.exportBlockNormal(
                        f.east(), "B_IMP", format, scope, "TASK_PERIOD", List.of("ORG_EAST"),
                        Map.of(), 1, 20, token));
                assertEquals("FORBIDDEN", error.getCode());
            }
        }
        assertThrows(BizException.class, () -> workspaceQuery.getMaterialDetail(f.east(), "B_IMP", "TASK_PERIOD", 1, 20));
        assertThrows(BizException.class, () -> workspaceQuery.getMultiOrgBlockData(f.north(), "B_IMP",
                "TASK_PERIOD", List.of("ORG_NORTH", "ORG_EAST"), Map.of(), 1, 20));
        var active = workspaceQuery.getMaterialDetail(f.north(), "B_IMP", "TASK_PERIOD", 1, 20);
        var siblings = (List<?>) active.get("siblingInstances");
        assertEquals(List.of("ORG_NORTH"), siblings.stream().map(s -> ((Map<?, ?>) s).get("compId")).toList());
    }

    @Test
    void at111_drilldownAndExportShareParentScopeEvenWithoutRepeatedHeaders() throws Exception {
        var f = importFixture();
        bindingUseCase.updateBindingConfig(f.binding(), List.of("ORG_EAST_A", "ORG_NORTH"), null);
        long child = findRel("CR026-108", "ORG_EAST_A");
        String url = "/api/v1/materials/" + child;
        var entry = mvc.perform(get(url).param("drilldown", "1").param("parentCompId", "ORG_EAST")
                        .header("X-User", "admin")).andExpect(status().isOk()).andReturn();
        var session = (org.springframework.mock.web.MockHttpSession) entry.getRequest().getSession(false);
        assertNotNull(session);
        // 刷新或切块时只传穿透标记，不能把服务端已记住的父单位清空。
        mvc.perform(get(url).session(session).header("X-User", "admin").param("drilldown", "1"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/materials/" + f.north()).session(session).header("X-User", "admin")
                        .param("drilldown", "1").param("parentCompId", "ORG_HQ"))
                .andExpect(status().isForbidden());
        mvc.perform(get(url + "/multi-org-data").session(session).header("X-User", "admin")
                        .param("blockKey", "B_IMP").param("compIds", "ORG_EAST_A", "ORG_NORTH"))
                .andExpect(status().isForbidden());
        for (String format : List.of("EXCEL", "CSV")) {
            for (String scope : List.of("ALL", "FILTERED")) {
                mvc.perform(post(url + "/blocks/B_IMP/export").session(session).header("X-User", "admin")
                                .contentType(MediaType.APPLICATION_JSON).content("""
                                    {"format":"%s","scope":"%s","compIds":["ORG_EAST_A","ORG_NORTH"]}
                                    """.formatted(format, scope)))
                        .andExpect(status().isForbidden());
            }
            mvc.perform(post(url + "/blocks/B_IMP/export").session(session).header("X-User", "admin")
                            .contentType(MediaType.APPLICATION_JSON).content("""
                                {"format":"%s","scope":"ALL","compIds":["ORG_EAST_A"]}
                                """.formatted(format)))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void at102_103_queryDownloadsUseSelectedUnitAndRejectUnknownUnit() throws Exception {
        login("admin");
        long ver = catalogService.ensureDefaultQueryTemplate();
        bindingUseCase.registerNewMaterial(1001L, "Q-ROUTE", "查询下载", "", ver,
                List.of("ORG_EAST", "ORG_NORTH"), false);
        String url = "/api/v1/materials/" + findRel("Q-ROUTE", "ORG_EAST");
        var response = mvc.perform(post(url + "/export").header("X-User", "admin")
                        .param("compIds", "ORG_NORTH")).andExpect(status().isOk()).andReturn().getResponse();
        assertExportedUnit(response.getContentAsByteArray(), "华北", "华东");
        mvc.perform(post(url + "/export").header("X-User", "admin").param("compIds", "ORG_UNKNOWN"))
                .andExpect(status().isForbidden());
        var csv = mvc.perform(post(url + "/blocks/BLK_QRY/export").header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                            {"format":"CSV","scope":"ALL","compIds":["ORG_NORTH"]}
                            """)).andExpect(status().isOk()).andReturn().getResponse();
        assertTrue(csv.getContentType().startsWith("text/csv"));
        assertTrue(csv.getContentAsString(StandardCharsets.UTF_8).contains("华北管道分公司"));
        assertFalse(csv.getContentAsString(StandardCharsets.UTF_8).contains("华东管道分公司"));
    }

    @Test
    void at102_103_legacyQueryExportHonorsJsonUnitSelection() throws Exception {
        login("admin");
        long ver = catalogService.ensureDefaultQueryTemplate();
        bindingUseCase.registerNewMaterial(1001L, "Q-JSON", "查询下载", "", ver,
                List.of("ORG_EAST", "ORG_NORTH"), false);
        String url = "/api/v1/materials/" + findRel("Q-JSON", "ORG_EAST");
        for (String path : List.of("/query/export", "/export")) {
            var response = mvc.perform(post(url + path).header("X-User", "admin")
                            .contentType(MediaType.APPLICATION_JSON).content("""
                                {"compIds":["ORG_NORTH"]}
                                """)).andExpect(status().isOk()).andReturn().getResponse();
            assertExportedUnit(response.getContentAsByteArray(), "华北", "华东");
            mvc.perform(post(url + path).header("X-User", "east_filler")
                            .contentType(MediaType.APPLICATION_JSON).content("""
                                {"compIds":["ORG_NORTH"]}
                                """)).andExpect(status().isForbidden());
            mvc.perform(post(url + path).header("X-User", "admin")
                            .contentType(MediaType.APPLICATION_JSON).content("""
                                {"compIds":["ORG_UNKNOWN"]}
                                """)).andExpect(status().isForbidden());
        }
    }

    @Test
    void at102_legacyQueryExportRejectsAmbiguousUnitsAndKeepsDefault() throws Exception {
        login("admin");
        long ver = catalogService.ensureDefaultQueryTemplate();
        bindingUseCase.registerNewMaterial(1001L, "Q-UNIT", "查询下载", "", ver,
                List.of("ORG_EAST", "ORG_NORTH"), false);
        String url = "/api/v1/materials/" + findRel("Q-UNIT", "ORG_EAST") + "/export";
        mvc.perform(post(url).header("X-User", "admin").param("compIds", "ORG_EAST")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                            {"compIds":["ORG_NORTH"]}
                            """)).andExpect(status().isBadRequest());
        mvc.perform(post(url).header("X-User", "admin").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"compIds\":[]}")).andExpect(status().isBadRequest());
        var response = mvc.perform(post(url).header("X-User", "admin"))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertExportedUnit(response.getContentAsByteArray(), "华东", "华北");
        var noBody = mvc.perform(post(url).header("X-User", "admin").contentType(MediaType.APPLICATION_JSON)
                        .param("compIds", "ORG_NORTH")).andExpect(status().isOk()).andReturn().getResponse();
        assertExportedUnit(noBody.getContentAsByteArray(), "华北", "华东");
        var form = mvc.perform(post(url).header("X-User", "admin").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .formField("compIds", "ORG_NORTH")).andExpect(status().isOk()).andReturn().getResponse();
        assertExportedUnit(form.getContentAsByteArray(), "华北", "华东");
    }

    private static void assertExportedUnit(byte[] bytes, String selected, String excluded) throws Exception {
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(bytes));
             var text = new org.apache.poi.xssf.extractor.XSSFExcelExtractor(wb)) {
            String content = text.getText();
            assertTrue(content.contains(selected + "管道分公司"));
            assertFalse(content.contains(excluded + "管道分公司"));
        }
    }

    // ---- 辅助方法 ----

    @SuppressWarnings("unchecked")
    private long findRel(String costMonitorId, String compId) {
        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of(compId));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(i -> costMonitorId.equals(i.get("costMonitorId")))
                .map(i -> ((Number) i.get("relUnitGid")).longValue())
                .findFirst().orElseThrow();
    }

    private int currentDataRev(long relUnitGid) {
        Integer rev = jdbc.queryForObject("SELECT DATA_REV FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?", Integer.class, relUnitGid);
        return rev == null ? 0 : rev;
    }

    private static String stripBom(byte[] bytes) {
        assertTrue(bytes.length >= 3);
        assertEquals(0xEF, bytes[0] & 0xFF);
        assertEquals(0xBB, bytes[1] & 0xFF);
        assertEquals(0xBF, bytes[2] & 0xFF);
        return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
    }

    private static String collectSheetText(Sheet sheet) {
        StringBuilder sb = new StringBuilder();
        DataFormatter fmt = new DataFormatter();
        for (Row row : sheet) {
            for (Cell cell : row) {
                sb.append(fmt.formatCellValue(cell)).append('|');
            }
        }
        return sb.toString();
    }

    private static byte[] patchMetaReimportableTrueWithoutSingleBlockFlag(byte[] xlsx) throws Exception {
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet meta = wb.getSheet("__RPT_META__");
            StringBuilder json = new StringBuilder();
            for (Row r : meta) json.append(r.getCell(0).getStringCellValue());
            Map<String, Object> map = new LinkedHashMap<>(JsonCodec.parseMap(json.toString()));
            map.put("reimportable", true);
            map.remove("singleBlockExport");
            map.remove("targetBlockKey");
            String updated = JsonCodec.toJson(map);
            for (int i = meta.getLastRowNum(); i >= 0; i--) {
                if (meta.getRow(i) != null) meta.removeRow(meta.getRow(i));
            }
            meta.createRow(0).createCell(0).setCellValue(updated);
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] editAmountInWorkbook(byte[] xlsx, String matchContractNo, String newAmt) throws Exception {
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter();
            boolean edited = false;
            for (Row r : sheet) {
                if (r == null || r.getCell(0) == null) continue;
                if (matchContractNo.equals(fmt.formatCellValue(r.getCell(0)))) {
                    r.getCell(1).setCellValue(Double.parseDouble(newAmt));
                    edited = true;
                    break;
                }
            }
            assertTrue(edited, "未找到目标合同号: " + matchContractNo);
            wb.write(out);
            return out.toByteArray();
        }
    }
}
