package com.pipeline.report;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.fetch.FetchExecutionService;
import com.pipeline.report.module.fetch.FetchProfileService;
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

        // 候选模板块目录查询（覆盖打开「取数方案路由」菜单时的核心 SQL）
        List<Map<String, Object>> candidates = fetchProfileService.listTemplateBlockCandidates();
        assertTrue(candidates.stream().anyMatch(c ->
                        Long.valueOf(tmplGid).equals(((Number) c.get("tmplGid")).longValue())
                                && "BLK_FP".equals(c.get("blockKey"))),
                "listTemplateBlockCandidates 应返回已发布模板的可路由数据块");

        // 未在模板取数规则中配置的已登记接口禁止纳入取数方案路由
        BizException invalidRouteEx = assertThrows(BizException.class, () -> fetchProfileService.createProfile(Map.of(
                "profileCode", "PROF_INVALID",
                "profileName", "越界接口方案",
                "items", List.of(Map.of(
                        "tmplGid", tmplGid,
                        "blockKey", "BLK_FP",
                        "resourceCode", "IF_MID_TRUST_REVENUE"
                ))
        )));
        assertEquals("VALIDATION_ERROR", invalidRouteEx.getCode());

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

        // 列表与详情查询应正常返回
        assertTrue(fetchProfileService.listProfiles().stream()
                .anyMatch(p -> Long.valueOf(profileGid).equals(((Number) p.get("profileGid")).longValue())));
        Map<String, Object> detail = fetchProfileService.getProfileDetail(profileGid);
        assertEquals(1, ((List<?>) detail.get("items")).size());

        // 已绑定数据版本的方案禁止停用或删除
        BizException disableEx = assertThrows(BizException.class, () -> fetchProfileService.updateProfile(profileGid, Map.of(
                "profileName", "AT79正式版方案",
                "enabled", false
        )));
        assertEquals("IN_USE", disableEx.getCode());
        BizException deleteEx = assertThrows(BizException.class, () -> fetchProfileService.deleteProfile(profileGid));
        assertEquals("IN_USE", deleteEx.getCode());

        // 试图手动切换为其他接口编码时，后端强制 FORBIDDEN 拦截
        BizException ex = assertThrows(BizException.class, () ->
                fetchExecutionService.previewFetch(relUnitGid, "BLK_FP", "FP_MAIN", "TASK_PERIOD", Map.of(), "IF_OTHER_API"));
        assertEquals("FORBIDDEN", ex.getCode());

        // 解除绑定后应允许删除
        taskAndVersionService.bindFetchProfile(2001L, null);
        assertEquals(Boolean.TRUE, fetchProfileService.deleteProfile(profileGid).get("deleted"));

        // 总部（ORG_HQ）未在该资料报送范围内，但下级 ORG_EAST 在范围内 -> 列表应返回虚拟穿透行（AT75）
        Map<String, Object> hqListed = fillService.listMaterials(1001L, 2001L, List.of("ORG_HQ"));
        boolean hasVirtual = ((List<Map<String, Object>>) hqListed.get("items")).stream()
                .anyMatch(it -> "AT79_MAT".equals(it.get("costMonitorId")) && Boolean.TRUE.equals(it.get("virtualDrilldown")));
        assertTrue(hasVirtual, "上级单位应看到仅下级填报资料的虚拟穿透行");
    }

    /**
     * 未配置取数规则的块也必须出现在方案配置候选列表中（routable=false 并给出原因），
     * 否则新建取数方案的「模板 · 数据块」下拉只会显示"无数据"，用户无从判断是权限、无模板还是无规则。
     */
    @Test
    void blockWithoutFetchRulesStaysListedButNotRoutable() {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_NO_RULE");
        block.put("blockName", "未配置取数规则块");
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_NR", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false)
        ));
        block.put("items", List.of(Map.of("itemKey", "IK_NR", "itemCode", "01", "itemName", "项目一")));

        Map<String, Object> created = templateService.createTemplate(Map.of(
                "tmplCode", "TMPL_NO_RULE", "tmplName", "无取数规则模板", "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", List.of(block)
        ));
        templateService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-NO-RULE");

        Map<String, Object> entry = fetchProfileService.listTemplateBlockCandidates().stream()
                .filter(c -> "BLK_NO_RULE".equals(c.get("blockKey")))
                .findFirst().orElseThrow(() -> new AssertionError("未配置取数规则的块不应被静默过滤"));
        assertEquals(Boolean.FALSE, entry.get("routable"));
        assertEquals(0, entry.get("planCount"));
        assertEquals(0, entry.get("draftPlanCount"));
        assertTrue(((List<?>) entry.get("candidateResources")).isEmpty());
    }
}
