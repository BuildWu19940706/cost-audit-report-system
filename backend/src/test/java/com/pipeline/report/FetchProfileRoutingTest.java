package com.pipeline.report;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.fetch.FetchExecutionService;
import com.pipeline.report.module.fetch.FetchProfileService;
import com.pipeline.report.module.fill.MaterialController;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.task.TaskAndVersionService;
import com.pipeline.report.module.task.TaskBindingService;
import com.pipeline.report.module.template.TemplateService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-004 取数方案路由与版本强制锁定（AT79）及数据编制虚拟穿透（AT75）集成测试。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_fetch_profile;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class FetchProfileRoutingTest {

    @Autowired private MenuAuthAdapter users;
    @Autowired private FetchProfileService fetchProfileService;
    @Autowired private TaskAndVersionService taskAndVersionService;
    @Autowired private FetchExecutionService fetchExecutionService;
    @Autowired private TemplateService templateService;
    @Autowired private TaskBindingService bindingService;
    @Autowired private MaterialFillService fillService;
    @Autowired private MaterialController materialController;

    @BeforeEach
    void loginAdmin() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void versionBoundFetchProfileLocksResourceCodeAndBlocksManualOverride() {
        Map<String, Object> dimBlock = new LinkedHashMap<>();
        dimBlock.put("blockKey", "BLK_FP");
        dimBlock.put("blockName", "基础指标");
        dimBlock.put("tableType", "DIMENSION");
        dimBlock.put("storageMode", "DIM_JSON");
        dimBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_V", "fieldCode", "val2025", "fieldName", "2025年", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        dimBlock.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "管输量")));
        dimBlock.put("fetchPlans", List.of(Map.of(
                "planKey", "FP_MAIN",
                "planName", "默认取数",
                "resourceGid", 8201L,
                "writeStrategy", "FIELD_UPDATE",
                "emptyPolicy", "KEEP",
                "keyFields", List.of("itemCode"),
                "mappings", List.of(Map.of("sourceField", "val2025", "targetField", "val2025"))
        )));

        Map<String, Object> created = templateService.createTemplate(Map.of(
                "tmplCode", "TMPL_AT79", "tmplName", "取数方案路由测试模板", "scopeType", "COMMON"
        ));
        long tmplGid = ((Number) created.get("tmplGid")).longValue();
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", List.of(dimBlock)
        ));
        templateService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-AT79");
        bindingService.registerNewMaterial(1001L, "AT79_MAT", "取数路由测试资料", "", verGid, List.of("ORG_EAST"), false);

        Map<String, Object> listed = fillService.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
        long relUnitGid = ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(it -> "AT79_MAT".equals(it.get("costMonitorId")))
                .mapToLong(it -> ((Number) it.get("relUnitGid")).longValue())
                .findFirst().orElseThrow();

        // 校验模板块候选接口目录查询（验证 VERSION_STATE 列名正确且返回该模板块）
        List<Map<String, Object>> blockCandidates = fetchProfileService.listTemplateBlockCandidates();
        assertTrue(blockCandidates.stream().anyMatch(b -> "BLK_FP".equals(b.get("blockKey"))));

        // 创建取数方案并绑定到数据版本 2001L
        Map<String, Object> profile = fetchProfileService.createProfile(Map.of(
                "profileCode", "PROF_AT79",
                "profileName", "AT79正式版方案",
                "items", List.of(Map.of(
                        "tmplGid", tmplGid,
                        "blockKey", "BLK_FP",
                        "resourceCode", "IF_MID_BASIC_INDICATORS"
                ))
        ));
        long profileGid = ((Number) profile.get("profileGid")).longValue();
        taskAndVersionService.bindFetchProfile(2001L, profileGid);

        // 试图手动切换为其他接口编码时，后端强制 FORBIDDEN 拦截
        BizException ex = assertThrows(BizException.class, () ->
                fetchExecutionService.previewFetch(relUnitGid, "BLK_FP", "FP_MAIN", "TASK_PERIOD", Map.of(), "IF_OTHER_API"));
        assertEquals("FORBIDDEN", ex.getCode());

        // 批量取数接口传入非锁定接口编码同样被拦截（AT79）
        Map<String, Object> batchResp = materialController.batchFetch(Map.of(
                "items", List.of(Map.of(
                        "relUnitGid", relUnitGid,
                        "blockKey", "BLK_FP",
                        "planKey", "FP_MAIN",
                        "resourceCode", "IF_OTHER_API"
                ))
        )).getData();
        assertEquals(0, ((Number) batchResp.get("successCount")).intValue());
        List<Map<String, Object>> batchResults = (List<Map<String, Object>>) batchResp.get("results");
        assertEquals(false, batchResults.get(0).get("success"));
        assertTrue(String.valueOf(batchResults.get(0).get("message")).contains("强制锁定"));

        // 删除已绑定数据版本的取数方案必须被 IN_USE 拦截；解绑后允许删除
        BizException delEx = assertThrows(BizException.class, () -> fetchProfileService.deleteProfile(profileGid));
        assertEquals("IN_USE", delEx.getCode());

        // 创建方案时绑定不在该块候选接口范围内的已注册资源应被拒绝
        BizException invalidCandEx = assertThrows(BizException.class, () -> fetchProfileService.createProfile(Map.of(
                "profileCode", "PROF_AT79_BAD",
                "profileName", "非法候选接口方案",
                "items", List.of(Map.of(
                        "tmplGid", tmplGid,
                        "blockKey", "BLK_FP",
                        "resourceCode", "ENTITY_ACCOUNT_SUBJECT"
                ))
        )));
        assertEquals("VALIDATION_ERROR", invalidCandEx.getCode());

        taskAndVersionService.bindFetchProfile(2001L, null);
        Map<String, Object> delOk = fetchProfileService.deleteProfile(profileGid);
        assertEquals(true, delOk.get("deleted"));

        // 总部（ORG_HQ）未在该资料报送范围内，但下级 ORG_EAST 在范围内 -> 列表应返回虚拟穿透行（AT75）
        Map<String, Object> hqListed = fillService.listMaterials(1001L, 2001L, List.of("ORG_HQ"));
        boolean hasVirtual = ((List<Map<String, Object>>) hqListed.get("items")).stream()
                .anyMatch(it -> "AT79_MAT".equals(it.get("costMonitorId")) && Boolean.TRUE.equals(it.get("virtualDrilldown")));
        assertTrue(hasVirtual, "上级单位应看到仅下级填报资料的虚拟穿透行");
    }
}
