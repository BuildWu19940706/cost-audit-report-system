package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateExcelImportService;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.identity.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-013：查询匹配方式词表统一（FUZZY→LIKE，EXACT/PERIOD→EQ），并验证 LIKE/EQ 的实际过滤差异。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr013_querymode;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class Cr013QueryModeTest {

    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired TemplateExcelImportService templateExcelImportService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired WorkspaceQueryService workspaceQueryService;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @Autowired MenuAuthPort users;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        // @rule AT87
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void t1ImportAndSaveDraftNormalizeLegacyQueryModes() {
        // @rule AT87
        templateExcelImportService.importT1Templates(true);
        for (String table : List.of("OOS_PC_RPT_BOUND_FIELD", "OOS_PC_RPT_DIM_FIELD", "OOS_PC_RPT_DTL_FIELD")) {
            Integer legacy = jdbc.queryForObject(
                    "SELECT COUNT(1) FROM " + table + " WHERE FIELD_CONFIG_JSON LIKE '%FUZZY%' " +
                            "OR FIELD_CONFIG_JSON LIKE '%EXACT%' OR FIELD_CONFIG_JSON LIKE '%PERIOD%'", Integer.class);
            assertEquals(0, legacy, table + " 不应残留旧查询词表");
        }
        // T1 中原本 FUZZY 的字段导入后应为 LIKE
        Integer likeCount = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_BOUND_FIELD WHERE FIELD_CONFIG_JSON LIKE '%\"queryMode\":\"LIKE\"%' " +
                        "OR FIELD_CONFIG_JSON LIKE '%\"queryMode\": \"LIKE\"%'", Integer.class);
        assertTrue(likeCount != null && likeCount > 0, "T1 模糊查询字段应归一为 LIKE");

        // 保存草稿时的同义映射：FUZZY→LIKE、EXACT/PERIOD/非法值→EQ
        Map<String, Object> tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR013_QM", "tmplName", "匹配方式归一", "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "A", "blockName", "明细A", "tableType", "DETAIL",
                        "storageMode", "DTL_JSON"))
        ));
        Long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = new ArrayList<>((List<Map<String, Object>>)
                templateDraftService.getVersionDetail(verGid).get("blocks"));
        blocks.get(0).put("fields", List.of(
                field("fuzzy", "FUZZY"), field("exact", "EXACT"),
                field("period", "PERIOD"), field("bogus", "BOGUS")));
        templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        Map<String, Object> detail = templateDraftService.getVersionDetail(verGid);
        List<Map<String, Object>> fields = (List<Map<String, Object>>)
                ((List<Map<String, Object>>) detail.get("blocks")).get(0).get("fields");
        assertEquals("LIKE", queryModeOf(fields, "fuzzy"));
        assertEquals("EQ", queryModeOf(fields, "exact"));
        assertEquals("EQ", queryModeOf(fields, "period"));
        assertEquals("EQ", queryModeOf(fields, "bogus"));
    }

    @Test
    void likeMatchesSubstringWhileEqRequiresExactValue() {
        // @rule AT87
        Map<String, Object> tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR013_FILTER", "tmplName", "过滤语义", "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "A", "blockName", "合同", "tableType", "DETAIL",
                        "storageMode", "DTL_JSON"))
        ));
        Long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = new ArrayList<>((List<Map<String, Object>>)
                templateDraftService.getVersionDetail(verGid).get("blocks"));
        blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_CODE", "fieldCode", "code", "fieldName", "编号",
                        "dataType", "TEXT", "queryable", true, "queryMode", "EXACT"),
                Map.of("fieldKey", "FK_NAME", "fieldCode", "name", "fieldName", "名称",
                        "dataType", "TEXT", "queryable", true, "queryMode", "FUZZY")));
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-CR013");
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "CR013-F", "过滤资料", "", verGid,
                List.of("ORG_EAST"), false);
        Long rel = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'",
                Long.class, reg.get("sourceIndexGid"));
        saveBlockUseCase.saveBlockData(rel, "A", Map.of("periodKey", "TASK_PERIOD", "rows", List.of(
                Map.of("values", Map.of("code", "CODE-1", "name", "合同一部")),
                Map.of("values", Map.of("code", "CODE-2", "name", "合同二部")))));

        assertEquals(1, workspaceQueryService.loadMultiOrgFilteredRows(rel, "A", "TASK_PERIOD", List.of("ORG_EAST"),
                Map.of("name", "合同二")).size(), "LIKE 应按包含匹配");
        assertEquals(0, workspaceQueryService.loadMultiOrgFilteredRows(rel, "A", "TASK_PERIOD", List.of("ORG_EAST"),
                Map.of("code", "CODE")).size(), "EQ 不应做部分匹配");
        assertEquals(1, workspaceQueryService.loadMultiOrgFilteredRows(rel, "A", "TASK_PERIOD", List.of("ORG_EAST"),
                Map.of("code", "CODE-1")).size(), "EQ 按全等匹配");
    }

    private static Map<String, Object> field(String code, String queryMode) {
        return Map.of("fieldKey", "FK_" + code, "fieldCode", code, "fieldName", code,
                "dataType", "TEXT", "queryable", true, "queryMode", queryMode);
    }

    private static String queryModeOf(List<Map<String, Object>> fields, String code) {
        return fields.stream().filter(f -> code.equals(f.get("fieldCode")))
                .map(f -> String.valueOf(f.get("queryMode"))).findFirst().orElse(null);
    }
}
