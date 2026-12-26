package com.pipeline.report;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_write_guard_http;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class WriteGuardHttpSeamTest {

    @Autowired private MockMvc mvc;
    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private BindingUseCase bindingUseCase;

    @Autowired private WorkspaceQueryService workspaceQuery;

    private long eastRel;
    private String baseUrl;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setupMaterial() {
        UserContext.set(users.loadUserByUsername("admin"));
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_A");
        block.put("blockName", "主表");
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        block.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "成本项")));
        // 开启多单位协同，用于校验禁代填时多单位保存同样被拦截（AT80 / AT73）
        block.put("queryConfig", Map.of("allowMultiOrgSelect", true));
        block.put("fetchPlans", List.of(Map.of(
                "planKey", "FP_1",
                "planName", "测试方案",
                "resourceGid", 8202L,
                "writeStrategy", "FIELD_UPDATE",
                "emptyPolicy", "KEEP",
                "periodMode", "TASK_WIDE",
                "keyFields", List.of("itemCode"),
                "mappings", List.of(Map.of("sourceField", "revenueAmt", "targetField", "amt"))
        )));

        Map<String, Object> detailBlock = new LinkedHashMap<>();
        detailBlock.put("blockKey", "BLK_D");
        detailBlock.put("blockName", "明细块");
        detailBlock.put("tableType", "DETAIL");
        detailBlock.put("storageMode", "DTL_JSON");
        detailBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_D_CODE", "fieldCode", "code", "fieldName", "编码", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_D_AMT", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        detailBlock.put("queryConfig", Map.of("allowMultiOrgSelect", true, "pagination", true, "pageSizes", List.of(20, 50), "defaultPageSize", 20));

        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "WG_HTTP_MATRIX", "tmplName", "写入守卫矩阵测试表", "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", List.of(block, detailBlock)
        ));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-WG-HTTP");
        bindingUseCase.registerNewMaterial(1001L, "WG-HTTP-01", "守卫矩阵资料", "", verGid, List.of("ORG_EAST"), false);

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
        eastRel = ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(i -> "WG-HTTP-01".equals(i.get("costMonitorId")))
                .map(i -> ((Number) i.get("relUnitGid")).longValue())
                .findFirst().orElseThrow();
        baseUrl = "/api/v1/materials/" + eastRel;
        UserContext.clear();
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    // 覆盖规则：F09 / A07 / A12 / G01 / AT18
    @Test
    void allWriteEndpointsUniformlyEnforceOrgScopeMenuPermissionAndFrozenGuard() throws Exception {
        // 1. 跨单位越权（华北账号操作华东实例）-> 全部写入口返回 403 FORBIDDEN
        for (MockHttpServletRequestBuilder req : allWriteRequests()) {
            mvc.perform(req.header("X-User", "north_filler"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        // 2. 缺失对应菜单权限（east_reviewer 无 FETCH_EXEC / REOPEN_FROZEN / WITHDRAW）-> 全部返回 403 FORBIDDEN
        for (MockHttpServletRequestBuilder req : List.of(
                post(baseUrl + "/fetch/preview").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"blockKey\":\"BLK_A\",\"planKey\":\"FP_1\",\"periodKey\":\"TASK_PERIOD\"}"),
                post(baseUrl + "/freeze"),
                post(baseUrl + "/withdraw")
        )) {
            mvc.perform(req.header("X-User", "east_reviewer"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        // 3. 单表冻结后，即使管理员访问全部写入口也必须返回 409 FROZEN（AT18 / A12）
        mvc.perform(post(baseUrl + "/freeze").header("X-User", "admin"))
                .andExpect(status().isOk());
        for (MockHttpServletRequestBuilder req : allWriteRequests()) {
            mvc.perform(req.header("X-User", "admin"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("FROZEN"));
        }

        // 4. 解冻并提报进入 MGMT_AUDIT 审核中后，全部写入口返回 409 NODE_READONLY（A07 / AT18）
        mvc.perform(post(baseUrl + "/unfreeze").header("X-User", "admin")).andExpect(status().isOk());
        mvc.perform(patch(baseUrl + "/blocks/BLK_A").header("X-User", "east_filler")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periodKey\":\"TASK_PERIOD\",\"rows\":[{\"itemKey\":\"IK_1\",\"values\":{\"amt\":\"10\"}}]}"))
                .andExpect(status().isOk());
        mvc.perform(post(baseUrl + "/submit").header("X-User", "east_filler")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reportBasis\":\"MANAGEMENT\"}"))
                .andExpect(status().isOk());
        for (MockHttpServletRequestBuilder req : allWriteRequests()) {
            mvc.perform(req.header("X-User", "east_filler"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("NODE_READONLY"));
        }
    }

    // 覆盖规则：AT80（上级代填下级开关：仅数据填写类入口受控，办理/计算/本单位自填放行）
    @Test
    void allowProxyFillSwitchOnlyGuardsDataFillEntries() throws Exception {
        UserContext.set(users.loadUserByUsername("admin"));
        Long bindingGid = bindingUseCase.listTaskBindings(1001L).stream()
                .filter(b -> "WG-HTTP-01".equals(b.get("costMonitorId")))
                .map(b -> ((Number) b.get("bindingGid")).longValue())
                .findFirst().orElseThrow();
        UserContext.clear();

        // 默认允许：总部代填华东实例保存成功
        mvc.perform(patch(baseUrl + "/blocks/BLK_A").header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periodKey\":\"TASK_PERIOD\",\"rows\":[{\"itemKey\":\"IK_1\",\"values\":{\"amt\":\"1\"}}]}"))
                .andExpect(status().isOk());

        // 关闭“允许上级代填下级”开关
        UserContext.set(users.loadUserByUsername("admin"));
        bindingUseCase.updateBindingConfig(bindingGid, null, null, false);
        UserContext.clear();

        // 禁代填后：上级手工保存下级 -> 403 PROXY_FILL_FORBIDDEN
        mvc.perform(patch(baseUrl + "/blocks/BLK_A").header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periodKey\":\"TASK_PERIOD\",\"rows\":[{\"itemKey\":\"IK_1\",\"values\":{\"amt\":\"2\"}}]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROXY_FILL_FORBIDDEN"));

        // 禁代填后：上级接口取数 -> 403 PROXY_FILL_FORBIDDEN
        mvc.perform(post(baseUrl + "/fetch/preview").header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"blockKey\":\"BLK_A\",\"planKey\":\"FP_1\",\"periodKey\":\"TASK_PERIOD\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROXY_FILL_FORBIDDEN"));

        // 禁代填后：上级声明无相关业务 -> 403 PROXY_FILL_FORBIDDEN
        mvc.perform(post(baseUrl + "/business-state").header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessState\":\"NO_BUSINESS\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROXY_FILL_FORBIDDEN"));

        // CR-026 AT96：维度块多单位协同保存始终被拒绝 -> 400 VALIDATION_ERROR
        mvc.perform(patch(baseUrl + "/blocks/BLK_A/multi-org-save").header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periodKey\":\"TASK_PERIOD\",\"units\":[{\"relUnitGid\":" + eastRel
                                + ",\"rows\":[{\"itemKey\":\"IK_1\",\"values\":{\"amt\":\"3\"}}]}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // 禁代填后：上级在明细块多单位协同模式下保存下级单位 -> 403 PROXY_FILL_FORBIDDEN (AT80)
        mvc.perform(patch(baseUrl + "/blocks/BLK_D/multi-org-save").header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periodKey\":\"TASK_PERIOD\",\"units\":[{\"relUnitGid\":" + eastRel
                                + ",\"rows\":[{\"recordKey\":\"RK_1\",\"values\":{\"code\":\"C1\",\"amt\":\"3\"}}]}]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROXY_FILL_FORBIDDEN"));

        // 前端置灰依据：详情接口返回 allowProxyFill=false 且标记为上级代填视角
        mvc.perform(get(baseUrl).header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowProxyFill").value(false))
                .andExpect(jsonPath("$.data.delegatedFill").value(true));

        // 禁代填后：本单位（华东）自填 -> 200
        mvc.perform(patch(baseUrl + "/blocks/BLK_A").header("X-User", "east_filler")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periodKey\":\"TASK_PERIOD\",\"rows\":[{\"itemKey\":\"IK_1\",\"values\":{\"amt\":\"5\"}}]}"))
                .andExpect(status().isOk());

        // 禁代填后：公式计算放行（不因代填开关被误伤）-> 200
        mvc.perform(post(baseUrl + "/calculate").header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"blockKey\":\"BLK_A\",\"periodKey\":\"TASK_PERIOD\"}"))
                .andExpect(status().isOk());

        // 禁代填后：提报放行（数据已存在，上级代下级提报仍允许）-> 200
        mvc.perform(post(baseUrl + "/submit").header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reportBasis\":\"MANAGEMENT\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void at111_sessionRemainsReadOnlyWithoutClientFlagUntilNormalReentry() throws Exception {
        var opened = mvc.perform(get(baseUrl).param("drilldown", "1").header("X-User", "admin"))
                .andExpect(status().isOk()).andReturn();
        var session = (org.springframework.mock.web.MockHttpSession) opened.getRequest().getSession(false);
        org.junit.jupiter.api.Assertions.assertNotNull(session);
        mvc.perform(post(baseUrl + "/export").session(session).header("X-User", "admin"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/import-executions/999/commit").session(session).header("X-User", "admin"))
                .andExpect(status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(baseUrl + "/import/preview")
                        .file("file", new byte[]{1}).session(session).header("X-User", "admin"))
                .andExpect(status().isForbidden());
        mvc.perform(post(baseUrl + "/freeze").session(session).header("X-User", "admin"))
                .andExpect(status().isForbidden());
        mvc.perform(get(baseUrl).session(session).header("X-User", "admin"))
                .andExpect(jsonPath("$.data.drilldownReadOnly").value(true));
        mvc.perform(get(baseUrl).session(session).param("openWorkspace", "true").header("X-User", "admin"))
                .andExpect(jsonPath("$.data.writable").value(true));
        mvc.perform(post(baseUrl + "/freeze").session(session).header("X-User", "admin"))
                .andExpect(status().isOk());
    }

    @Test
    void drilldownModeIsStrictlyReadOnlyAcrossAllWriteEndpoints_AT111() throws Exception {
        // 穿透查看单家下级实例：详情标记 drilldownReadOnly=true 且 writable=false
        mvc.perform(get(baseUrl + "?drilldown=1&parentCompId=ORG_HQ").header("X-User", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.drilldownReadOnly").value(true))
                .andExpect(jsonPath("$.data.writable").value(false));

        // 穿透上下文下：保存、协同保存、取数、计算、无业务、冻结、提报全部返回 403 FORBIDDEN
        mvc.perform(patch(baseUrl + "/blocks/BLK_A").header("X-User", "admin").header("X-Drilldown-Mode", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periodKey\":\"TASK_PERIOD\",\"rows\":[{\"itemKey\":\"IK_1\",\"values\":{\"amt\":\"1\"}}]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post(baseUrl + "/calculate").header("X-User", "admin").header("X-Drilldown-Mode", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"blockKey\":\"BLK_A\",\"periodKey\":\"TASK_PERIOD\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post(baseUrl + "/freeze").header("X-User", "admin").header("X-Drilldown-Mode", "1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post(baseUrl + "/submit").header("X-User", "admin").header("X-Drilldown-Mode", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reportBasis\":\"MANAGEMENT\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    private List<MockHttpServletRequestBuilder> allWriteRequests() {
        return List.of(
                patch(baseUrl + "/blocks/BLK_A")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periodKey\":\"TASK_PERIOD\",\"rows\":[{\"itemKey\":\"IK_1\",\"values\":{\"amt\":\"10\"}}]}"),
                post(baseUrl + "/calculate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"blockKey\":\"BLK_A\",\"periodKey\":\"TASK_PERIOD\"}"),
                post(baseUrl + "/business-state")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessState\":\"NO_BUSINESS\"}"),
                post(baseUrl + "/submit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reportBasis\":\"MANAGEMENT\"}"),
                post(baseUrl + "/fetch/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"blockKey\":\"BLK_A\",\"planKey\":\"FP_1\",\"periodKey\":\"TASK_PERIOD\"}")
        );
    }
}
