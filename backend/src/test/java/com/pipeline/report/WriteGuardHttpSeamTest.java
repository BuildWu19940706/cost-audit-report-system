package com.pipeline.report;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.task.TaskBindingService;
import com.pipeline.report.module.template.TemplateService;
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
    @Autowired private MenuAuthAdapter users;
    @Autowired private TemplateService templates;
    @Autowired private TaskBindingService bindings;
    @Autowired private MaterialFillService fill;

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

        Map<String, Object> created = templates.createTemplate(Map.of(
                "tmplCode", "WG_HTTP_MATRIX", "tmplName", "写入守卫矩阵测试表", "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templates.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", List.of(block)
        ));
        templates.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-WG-HTTP");
        bindings.registerNewMaterial(1001L, "WG-HTTP-01", "守卫矩阵资料", "", verGid, List.of("ORG_EAST"), false);

        Map<String, Object> listed = fill.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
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
