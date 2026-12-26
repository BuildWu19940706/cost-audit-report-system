package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.approval.application.ApprovalUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.approval.facade.ApprovalQualification;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import com.pipeline.report.module.query.web.MetaQueryController;
import com.pipeline.report.module.query.web.QueryReportController;
import com.pipeline.report.module.template.facade.TemplateFacade;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T14 接缝测试：验证 module.query 受控只读投影（管辖单位过滤、零 DML、审批资格唯一口径、元数据走 TemplateFacade）
 * 与拆除 MaterialController / SystemMetaController 后的全部 HTTP 路由可达性。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_query_projection;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class WorkspaceQueryProjectionSeamTest {

    @Autowired private MockMvc mvc;
    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private TemplateFacade templateFacade;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private ApprovalUseCase approvalUseCase;
    @Autowired private ApprovalFacade approvalFacade;
    @Autowired private MetaQueryController metaQueryController;
    @Autowired private QueryReportController queryReportController;

    private long eastRel;
    private long northRel;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setupMaterial() {
        UserContext.set(users.loadUserByUsername("admin"));
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_Q");
        block.put("blockName", "主表");
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        block.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "管输成本")));
        block.put("queryConfig", Map.of("allowMultiOrgSelect", true));

        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "QUERY_SEAM_TMPL", "tmplName", "只读投影接缝测试表", "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", List.of(block)
        ));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-Q-SEAM");
        bindingUseCase.registerNewMaterial(1001L, "Q-SEAM-1", "只读投影接缝资料", "", verGid,
                List.of("ORG_HQ", "ORG_EAST", "ORG_NORTH"), false);

        List<Map<String, Object>> eastItems = (List<Map<String, Object>>)
                workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST")).get("items");
        eastRel = eastItems.stream()
                .filter(m -> "Q-SEAM-1".equals(m.get("costMonitorId")))
                .map(m -> ((Number) m.get("relUnitGid")).longValue())
                .findFirst().orElseThrow();

        List<Map<String, Object>> northItems = (List<Map<String, Object>>)
                workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_NORTH")).get("items");
        northRel = northItems.stream()
                .filter(m -> "Q-SEAM-1".equals(m.get("costMonitorId")))
                .map(m -> ((Number) m.get("relUnitGid")).longValue())
                .findFirst().orElseThrow();
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    @Test
    void enforcesManageableOrgScopeAcrossWorkspaceAndQueryReports() {
        // 华东填报员无权查询华北单位资料列表、多单位视图或动态查询报表
        UserContext.set(users.loadUserByUsername("east_filler"));

        BizException listEx = assertThrows(BizException.class,
                () -> workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_NORTH")));
        assertEquals("FORBIDDEN", listEx.getCode());

        BizException multiEx = assertThrows(BizException.class,
                () -> workspaceQuery.getMultiOrgBlockData(eastRel, "BLK_Q", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH")));
        assertEquals("FORBIDDEN", multiEx.getCode());

        // 切换到具有 QUERY_REPORT 权限的华东审核/管理账号或先校验管辖边界
        UserContext.set(users.loadUserByUsername("east_filler"));
        BizException qrEx = assertThrows(BizException.class,
                () -> queryReportController.searchQueryReport(
                new QueryReportController.SearchRequest("IF_MID_TRUST_REVENUE", Map.of("compId", "ORG_NORTH"), null, null, null, null)));
        assertEquals("FORBIDDEN", qrEx.getCode());
    }

    @Test
    void moduleQuerySourceCodeContainsZeroDmlStatements() throws IOException {
        Path queryRoot = Path.of("src/main/java/com/pipeline/report/module/query");
        assertTrue(Files.isDirectory(queryRoot), "module/query 目录应存在");
        Pattern dmlPattern = Pattern.compile("\\b(INSERT\\s+INTO|UPDATE\\s+OOS_PC_|DELETE\\s+FROM|MERGE\\s+INTO|TRUNCATE\\s+TABLE)\\b",
                Pattern.CASE_INSENSITIVE);
        try (Stream<Path> files = Files.walk(queryRoot)) {
            List<Path> javaFiles = files.filter(p -> p.toString().endsWith(".java")).toList();
            assertFalse(javaFiles.isEmpty());
            for (Path f : javaFiles) {
                String content = Files.readString(f, StandardCharsets.UTF_8);
                assertFalse(dmlPattern.matcher(content).find(),
                        "module.query 严禁出现任何 DML 写语句，违规文件: " + f);
                assertFalse(content.contains("jdbcTemplate.update(") || content.contains("jdbcTemplate.batchUpdate("),
                        "module.query 严禁调用 jdbcTemplate 写方法，违规文件: " + f);
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void workspaceQueryReusesApprovalFacadeSingleSourceOfQualification() {
        // 初始草稿态：列表、详情与 ApprovalFacade 均返回未具备资格
        ApprovalQualification before = approvalFacade.evaluateQualification(eastRel);
        assertFalse(before.qualified());
        Map<String, Object> detailBefore = workspaceQuery.getMaterialDetail(eastRel, "BLK_Q", "TASK_PERIOD", 1, 20);
        assertEquals(before.qualified(), detailBefore.get("qualified"));
        assertEquals(before.reason(), detailBefore.get("qualificationReason"));

        // 填报数据并完成管理提报 -> 初审 -> 复核通过（三岗分离：east_filler -> east_auditor -> east_reviewer）
        UserContext.set(users.loadUserByUsername("east_filler"));
        saveBlockUseCase.saveBlockData(eastRel, "BLK_Q", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amt", "128.50")))
        ));
        approvalUseCase.submit(eastRel, "MANAGEMENT", null, null);

        UserContext.set(users.loadUserByUsername("east_filler"));
        approvalUseCase.review(eastRel, "PASS", "初审通过", null, null);

        UserContext.set(users.loadUserByUsername("east_reviewer"));
        approvalUseCase.review(eastRel, "PASS", "复核通过", null, null);

        ApprovalQualification after = approvalFacade.evaluateQualification(eastRel);
        assertTrue(after.qualified());

        UserContext.set(users.loadUserByUsername("admin"));
        Map<String, Object> detailAfter = workspaceQuery.getMaterialDetail(eastRel, "BLK_Q", "TASK_PERIOD", 1, 20);
        assertEquals(after.qualified(), detailAfter.get("qualified"));
        assertEquals(after.reason(), detailAfter.get("qualificationReason"));

        List<Map<String, Object>> itemsAfter = (List<Map<String, Object>>)
                workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST")).get("items");
        Map<String, Object> rowAfter = itemsAfter.stream()
                .filter(m -> Objects.equals(((Number) m.get("relUnitGid")).longValue(), eastRel))
                .findFirst().orElseThrow();
        assertEquals(after.qualified(), rowAfter.get("qualified"));
        assertEquals(after.reason(), rowAfter.get("qualificationReason"));
    }

    @Test
    void metaQueryControllerUsesTemplateFacadeWithoutJdbcTemplate() {
        for (Field f : MetaQueryController.class.getDeclaredFields()) {
            assertNotEquals(JdbcTemplate.class, f.getType(), "MetaQueryController 不得依赖 JdbcTemplate");
        }
        List<Map<String, Object>> viaFacadeRes = templateFacade.listEnabledResources(null);
        List<Map<String, Object>> viaCtrlRes = metaQueryController.listResources(null).getData();
        assertEquals(viaFacadeRes.size(), viaCtrlRes.size());

        List<Map<String, Object>> viaFacadeEnums = templateFacade.listEnabledEnumDicts();
        List<Map<String, Object>> viaCtrlEnums = metaQueryController.listEnums().getData();
        assertEquals(viaFacadeEnums.size(), viaCtrlEnums.size());
    }

    @Test
    void allSplitControllerHttpRoutesAreReachable() throws Exception {
        // 1. MetaQueryController
        mvc.perform(get("/api/v1/auth/me").header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));
        mvc.perform(get("/api/v1/orgs/tree").header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));
        mvc.perform(get("/api/v1/orgs/manageable").header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));
        mvc.perform(get("/api/v1/resources").header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));
        mvc.perform(get("/api/v1/meta/enums").header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));
        mvc.perform(get("/api/v1/meta/system-fields").header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));

        // 2. WorkspaceQueryController
        mvc.perform(get("/api/v1/materials")
                        .param("taskGid", "1001")
                        .param("dataVersionGid", "2001")
                        .param("compIds", "ORG_EAST")
                        .header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));
        mvc.perform(get("/api/v1/materials/" + eastRel)
                        .param("blockKey", "BLK_Q")
                        .header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));
        mvc.perform(get("/api/v1/materials/" + eastRel + "/all-blocks")
                        .header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));
        mvc.perform(get("/api/v1/materials/" + eastRel + "/multi-org-data")
                        .param("blockKey", "BLK_Q")
                        .param("compIds", "ORG_EAST")
                        .header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));

        // 3. QueryReportController
        mvc.perform(post("/api/v1/query-reports/search")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resourceCode\":\"IF_MID_TRUST_REVENUE_QUERY\",\"params\":{},\"pageNum\":1,\"pageSize\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));

        // 4. CalcController
        mvc.perform(post("/api/v1/materials/" + eastRel + "/calculate")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"blockKey\":\"BLK_Q\",\"periodKey\":\"TASK_PERIOD\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));
        mvc.perform(post("/api/v1/materials/" + eastRel + "/validate")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periodKey\":\"TASK_PERIOD\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));

        // 5. AggregateController
        mvc.perform(get("/api/v1/materials/" + northRel + "/aggregate/candidates")
                        .param("blockKey", "BLK_Q")
                        .header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));

        // 6. FetchExecutionController
        mvc.perform(post("/api/v1/materials/batch-fetch")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"));
    }
}
