package com.pipeline.report;
import com.pipeline.report.module.fetch.application.FetchPreviewUseCase;
import com.pipeline.report.module.task.application.DataVersionUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.task.application.RebindMigrationUseCase;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.fetch.application.FetchProfileUseCase;
import com.pipeline.report.module.fetch.web.FetchExecutionController;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-009 取数方案按规则路由：规则锁定、默认规则回退、引用保护与版本兼容预检（AT79）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_fetch_profile;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class FetchProfileRoutingTest {

    @Autowired private MenuAuthPort users;
    @Autowired private FetchProfileUseCase fetchProfileService;
    @Autowired private DataVersionUseCase dataVersionUseCase;
    @Autowired private FetchPreviewUseCase fetchPreviewUseCase;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private RebindMigrationUseCase rebindMigrationUseCase;
    @Autowired private BindingUseCase bindingUseCase;

    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private FetchExecutionController materialController;
    @Autowired private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void loginAdmin() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    private Map<String, Object> rule(String planKey, String planName, long resourceGid, boolean isDefault) {
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("planKey", planKey);
        rule.put("planName", planName);
        rule.put("resourceGid", resourceGid);
        rule.put("writeStrategy", "FIELD_UPDATE");
        rule.put("emptyPolicy", "KEEP");
        rule.put("isDefault", isDefault);
        rule.put("keyFields", List.of("itemCode"));
        rule.put("mappings", List.of(Map.of("sourceField", "val2025", "targetField", "val2025")));
        return rule;
    }

    private Map<String, Object> blockWithRules(List<Map<String, Object>> rules) {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_FP");
        block.put("blockName", "基础指标");
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_V", "fieldCode", "val2025", "fieldName", "2025年", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        block.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "管输量")));
        block.put("fetchPlans", rules);
        return block;
    }

    private Map<String, Object> createTemplate(String tmplCode, List<Map<String, Object>> rules) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", tmplCode, "tmplName", tmplCode + " 模板", "scopeType", "COMMON"
        ));
        long tmplGid = ((Number) created.get("tmplGid")).longValue();
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", List.of(blockWithRules(rules))
        ));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tmplGid", tmplGid);
        out.put("verGid", verGid);
        out.put("draftRev", saved.get("draftRev"));
        return out;
    }

    private void publish(Map<String, Object> tpl, String requestId) {
        templatePublishService.publishDraft(((Number) tpl.get("verGid")).longValue(),
                ((Number) tpl.get("draftRev")).intValue(), requestId);
    }

    private Map<String, Object> candidateOf(long tmplGid) {
        return fetchProfileService.listTemplateBlockCandidates().stream()
                .filter(c -> "BLK_FP".equals(c.get("blockKey"))
                        && Long.valueOf(tmplGid).equals(((Number) c.get("tmplGid")).longValue()))
                .findFirst().orElseThrow(() -> new AssertionError("候选块未返回"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void versionBoundFetchProfileLocksPlanKeyAndBlocksManualRuleSwitch() {
        Map<String, Object> tpl = createTemplate("TMPL_AT79", List.of(
                rule("FP_MAIN", "默认取数", 8201L, true),
                rule("FP_ALT", "备用取数", 8201L, false)
        ));
        publish(tpl, "PUB-AT79");
        long tmplGid = ((Number) tpl.get("tmplGid")).longValue();
        long verGid = ((Number) tpl.get("verGid")).longValue();
        bindingUseCase.registerNewMaterial(1001L, "AT79_MAT", "取数路由测试资料", "", verGid, List.of("ORG_EAST"), false);

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
        long relUnitGid = ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(it -> "AT79_MAT".equals(it.get("costMonitorId")))
                .mapToLong(it -> ((Number) it.get("relUnitGid")).longValue())
                .findFirst().orElseThrow();

        Map<String, Object> candidate = candidateOf(tmplGid);
        assertEquals(Boolean.TRUE, candidate.get("routable"));
        List<Map<String, Object>> rules = (List<Map<String, Object>>) candidate.get("rules");
        assertEquals(2, rules.size());
        assertEquals("FP_MAIN", candidate.get("defaultPlanKey"));
        assertEquals("IF_MID_BASIC_INDICATORS", candidate.get("defaultResourceCode"));
        assertTrue(rules.stream().anyMatch(r -> "FP_MAIN".equals(r.get("planKey"))
                && Boolean.TRUE.equals(r.get("isDefault"))
                && "IF_MID_BASIC_INDICATORS".equals(r.get("resourceCode"))));

        // 路由项只接收规则编码，方案详情联查规则接口；缺规则编码直接拒绝
        BizException missingRule = assertThrows(BizException.class, () -> fetchProfileService.createProfile(Map.of(
                "profileCode", "PROF_NO_RULE",
                "profileName", "缺规则方案",
                "items", List.of(Map.of("tmplGid", tmplGid, "blockKey", "BLK_FP"))
        )));
        assertEquals("VALIDATION_ERROR", missingRule.getCode());

        Map<String, Object> profile = fetchProfileService.createProfile(Map.of(
                "profileCode", "PROF_AT79",
                "profileName", "AT79正式版方案",
                "items", List.of(Map.of("tmplGid", tmplGid, "blockKey", "BLK_FP", "planKey", "FP_MAIN"))
        ));
        long profileGid = ((Number) profile.get("profileGid")).longValue();
        Map<String, Object> detail = fetchProfileService.getProfileDetail(profileGid);
        Map<String, Object> item = ((List<Map<String, Object>>) detail.get("items")).get(0);
        assertEquals("FP_MAIN", item.get("planKey"));
        assertEquals(Boolean.TRUE, item.get("ruleFound"));
        assertEquals("IF_MID_BASIC_INDICATORS", item.get("resourceCode"));
        dataVersionUseCase.bindFetchProfile(2001L, profileGid);

        // 已绑定数据版本的方案禁止停用或删除
        assertEquals("IN_USE", assertThrows(BizException.class, () -> fetchProfileService.updateProfile(profileGid, Map.of(
                "profileName", "AT79正式版方案", "enabled", false
        ))).getCode());
        assertEquals("IN_USE", assertThrows(BizException.class, () -> fetchProfileService.deleteProfile(profileGid)).getCode());

        // 锁定的是规则：手动切换到同块其他规则必须被拒绝
        assertEquals("FORBIDDEN", assertThrows(BizException.class, () ->
                fetchPreviewUseCase.previewFetch(relUnitGid, "BLK_FP", "FP_ALT", "TASK_PERIOD", Map.of(), null)).getCode());

        // 未传规则时按方案锁定规则执行
        Map<String, Object> lockedPreview = fetchPreviewUseCase.previewFetch(
                relUnitGid, "BLK_FP", null, "TASK_PERIOD", Map.of("mockScenario", "EMPTY_RESULT"), null);
        assertEquals("FP_MAIN", lockedPreview.get("planKey"));
        assertEquals(Boolean.TRUE, lockedPreview.get("lockedByProfile"));

        // 未绑定方案时显式传入的非默认规则生效；缺省则回退默认规则
        dataVersionUseCase.bindFetchProfile(2001L, null);
        Map<String, Object> explicitPreview = fetchPreviewUseCase.previewFetch(
                relUnitGid, "BLK_FP", "FP_ALT", "TASK_PERIOD", Map.of("mockScenario", "EMPTY_RESULT"), null);
        assertEquals("FP_ALT", explicitPreview.get("planKey"));
        assertEquals(Boolean.FALSE, explicitPreview.get("lockedByProfile"));
        Map<String, Object> defaultPreview = fetchPreviewUseCase.previewFetch(
                relUnitGid, "BLK_FP", null, "TASK_PERIOD", Map.of("mockScenario", "EMPTY_RESULT"), null);
        assertEquals("FP_MAIN", defaultPreview.get("planKey"));

        assertEquals(Boolean.TRUE, fetchProfileService.deleteProfile(profileGid).get("deleted"));
    }

    @Test
    void referencedRuleCannotBeRenamedOrDeleted() {
        // AT83 引用保护与版本兼容预检
        Map<String, Object> tpl = createTemplate("TMPL_REF", List.of(
                rule("FP_MAIN", "默认取数", 8201L, true),
                rule("FP_ALT", "备用取数", 8201L, false)
        ));
        publish(tpl, "PUB-REF");
        long tmplGid = ((Number) tpl.get("tmplGid")).longValue();

        fetchProfileService.createProfile(Map.of(
                "profileCode", "PROF_REF",
                "profileName", "引用保护方案",
                "items", List.of(Map.of("tmplGid", tmplGid, "blockKey", "BLK_FP", "planKey", "FP_ALT"))
        ));

        Map<String, Object> draft = templateDraftService.createDraftFromPublished(tmplGid, ((Number) tpl.get("verGid")).longValue());
        long draftGid = ((Number) draft.get("tmplVersionGid")).longValue();
        int draftRev = ((Number) draft.get("draftRev")).intValue();

        BizException renameEx = assertThrows(BizException.class, () -> templateDraftService.saveDraft(draftGid, Map.of(
                "expectedDraftRev", draftRev,
                "blocks", List.of(blockWithRules(List.of(
                        rule("FP_MAIN", "默认取数", 8201L, true),
                        rule("FP_ALT2", "改名后的备用取数", 8201L, false)
                )))
        )));
        assertEquals("FETCH_PLAN_REFERENCED", renameEx.getCode());

        int revAfterRename = ((Number) templateDraftService.getVersionDetail(draftGid).get("draftRev")).intValue();
        BizException deleteEx = assertThrows(BizException.class, () -> templateDraftService.saveDraft(draftGid, Map.of(
                "expectedDraftRev", revAfterRename,
                "blocks", List.of(blockWithRules(List.of(rule("FP_MAIN", "默认取数", 8201L, true))))
        )));
        assertEquals("FETCH_PLAN_REFERENCED", deleteEx.getCode());
    }

    @Test
    void publishBlocksWhenRoutedRuleMissingInTargetVersion() {
        // AT83 引用保护与版本兼容预检
        Map<String, Object> tpl = createTemplate("TMPL_PUB", List.of(
                rule("FP_MAIN", "默认取数", 8201L, true),
                rule("FP_ALT", "备用取数", 8201L, false)
        ));
        publish(tpl, "PUB-PUB-V1");
        long tmplGid = ((Number) tpl.get("tmplGid")).longValue();

        Map<String, Object> draft = templateDraftService.createDraftFromPublished(tmplGid, ((Number) tpl.get("verGid")).longValue());
        long draftGid = ((Number) draft.get("tmplVersionGid")).longValue();
        int draftRev = ((Number) draft.get("draftRev")).intValue();
        // 先删规则再建方案：保存阶段无引用，允许移除
        templateDraftService.saveDraft(draftGid, Map.of(
                "expectedDraftRev", draftRev,
                "blocks", List.of(blockWithRules(List.of(rule("FP_MAIN", "默认取数", 8201L, true))))
        ));

        fetchProfileService.createProfile(Map.of(
                "profileCode", "PROF_PUB",
                "profileName", "发布预检方案",
                "items", List.of(Map.of("tmplGid", tmplGid, "blockKey", "BLK_FP", "planKey", "FP_ALT"))
        ));

        BizException ex = assertThrows(BizException.class,
                () -> templatePublishService.publishDraft(draftGid, draftRev + 1, "PUB-PUB-V2"));
        assertEquals("FETCH_PLAN_MISSING", ex.getCode());
    }

    @Test
    void bindingBlocksWhenMaterialVersionLacksRoutedRule() {
        // AT83 引用保护与版本兼容预检
        Map<String, Object> tpl = createTemplate("TMPL_BIND", List.of(rule("FP_MAIN", "默认取数", 8201L, true)));
        publish(tpl, "PUB-BIND-V1");
        long tmplGid = ((Number) tpl.get("tmplGid")).longValue();
        long verGid = ((Number) tpl.get("verGid")).longValue();
        bindingUseCase.registerNewMaterial(1001L, "BIND_MAT", "绑定预检资料", "", verGid, List.of("ORG_EAST"), false);

        Map<String, Object> draft = templateDraftService.createDraftFromPublished(tmplGid, verGid);
        long draftGid = ((Number) draft.get("tmplVersionGid")).longValue();
        int draftRev = ((Number) draft.get("draftRev")).intValue();
        templateDraftService.saveDraft(draftGid, Map.of(
                "expectedDraftRev", draftRev,
                "blocks", List.of(blockWithRules(List.of(
                        rule("FP_MAIN", "默认取数", 8201L, true),
                        rule("FP_NEW", "新增规则", 8201L, false)
                )))
        ));
        templatePublishService.publishDraft(draftGid, draftRev + 1, "PUB-BIND-V2");

        Map<String, Object> profile = fetchProfileService.createProfile(Map.of(
                "profileCode", "PROF_BIND",
                "profileName", "版本兼容方案",
                "items", List.of(Map.of("tmplGid", tmplGid, "blockKey", "BLK_FP", "planKey", "FP_NEW"))
        ));

        // 资料仍绑定 V1（无 FP_NEW），绑定方案必须当场阻断并指出受影响资料
        BizException ex = assertThrows(BizException.class,
                () -> dataVersionUseCase.bindFetchProfile(2001L, ((Number) profile.get("profileGid")).longValue()));
        assertEquals("FETCH_PROFILE_INCOMPATIBLE", ex.getCode());
        assertTrue(ex.getMessage().contains("绑定预检资料"), "错误信息应指出采用旧版本的资料名");
    }

    @Test
    void saveDraftEnforcesRuleKeyUniquenessAndSingleDefault() {
        BizException dupEx = assertThrows(BizException.class,
                () -> createTemplate("TMPL_DUP", List.of(
                        rule("FP_SAME", "规则一", 8201L, true),
                        rule("FP_SAME", "规则二", 8201L, false)
                )));
        assertEquals("DUPLICATE_KEY", dupEx.getCode());

        Map<String, Object> multiTpl = createTemplate("TMPL_MULTI", List.of(rule("FP_MAIN", "规则一", 8201L, true)));
        long multiVer = ((Number) multiTpl.get("verGid")).longValue();
        BizException ex = assertThrows(BizException.class, () -> templateDraftService.saveDraft(multiVer, Map.of(
                "expectedDraftRev", multiTpl.get("draftRev"),
                "blocks", List.of(blockWithRules(List.of(
                        rule("FP_A", "规则一", 8201L, true),
                        rule("FP_B", "规则二", 8201L, true)
                )))
        )));
        assertEquals("VALIDATION_ERROR", ex.getCode());
        assertTrue(ex.getMessage().contains("默认"));

        // 未显式指定默认时自动取第一条，未绑定方案的取数回退该规则
        Map<String, Object> autoTpl = createTemplate("TMPL_AUTO", List.of(rule("FP_FIRST", "规则一", 8201L, false)));
        assertEquals("FP_FIRST", candidateOf(((Number) autoTpl.get("tmplGid")).longValue()).get("defaultPlanKey"));
    }

    /**
     * 工作台取数弹窗不再选择规则：HTTP 入口必须允许省略 planKey，由默认规则或方案锁定规则解析。
     */
    @Test
    @SuppressWarnings("unchecked")
    void workbenchPreviewWithoutPlanKeyResolvesDefaultRule() {
        Map<String, Object> tpl = createTemplate("TMPL_HTTP", List.of(rule("FP_MAIN", "默认取数", 8201L, true)));
        publish(tpl, "PUB-HTTP-V1");
        long verGid = ((Number) tpl.get("verGid")).longValue();
        bindingUseCase.registerNewMaterial(1001L, "HTTP_MAT", "工作台取数资料", "", verGid, List.of("ORG_EAST"), false);

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
        long relUnitGid = ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(it -> "HTTP_MAT".equals(it.get("costMonitorId")))
                .mapToLong(it -> ((Number) it.get("relUnitGid")).longValue())
                .findFirst().orElseThrow();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("blockKey", "BLK_FP");
        body.put("periodKey", "TASK_PERIOD");
        body.put("params", Map.of("mockScenario", "EMPTY_RESULT"));
        Map<String, Object> preview = materialController.previewFetch(relUnitGid,
                com.pipeline.report.shared.jdbc.JsonCodec.storageMapper().convertValue(body, FetchExecutionController.PreviewFetchRequest.class)).getData().fields();
        assertEquals("FP_MAIN", preview.get("planKey"));
        assertEquals(Boolean.FALSE, preview.get("lockedByProfile"));
    }

    /**
     * 历史零命中路由项（PLAN_KEY 为空）不应阻断模板发布：发布无法修复该数据，应由方案页补选解决。
     */
    @Test
    void publishIgnoresLegacyRouteItemWithoutBoundRule() {
        Map<String, Object> tpl = createTemplate("TMPL_LEGACY", List.of(rule("FP_MAIN", "默认取数", 8201L, true)));
        publish(tpl, "PUB-LEGACY-V1");
        long tmplGid = ((Number) tpl.get("tmplGid")).longValue();
        long verGid = ((Number) tpl.get("verGid")).longValue();

        jdbcTemplate.update("INSERT INTO OOS_PC_RPT_FETCH_PROFILE (PROFILE_GID, PROFILE_CODE, PROFILE_NAME) VALUES (?, ?, ?)",
                770011L, "PROF_LEGACY", "历史迁移方案");
        jdbcTemplate.update("INSERT INTO OOS_PC_RPT_FETCH_PROFILE_ITEM " +
                        "(PROFILE_ITEM_GID, PROFILE_GID, TMPL_GID, BLOCK_KEY, PLAN_KEY) VALUES (?, ?, ?, ?, ?)",
                770012L, 770011L, tmplGid, "BLK_FP", null);

        Map<String, Object> draft = templateDraftService.createDraftFromPublished(tmplGid, verGid);
        long draftGid = ((Number) draft.get("tmplVersionGid")).longValue();
        int draftRev = ((Number) draft.get("draftRev")).intValue();

        assertDoesNotThrow(() -> templatePublishService.publishDraft(draftGid, draftRev, "PUB-LEGACY-V2"),
                "空规则编码的历史路由项不应阻断发布");
    }

    /**
     * 换版目标版本缺少方案路由规则时：预检阻断、状态为 BLOCKED_INCOMPATIBLE，确认换版必须报规则缺失而非"冻结"。
     * 场景用直接改库模拟历史/外部灌入的已发布版本（正常发布链路已被第 1、2 层拦住）。
     */
    @Test
    @SuppressWarnings("unchecked")
    void rebindBlocksWhenTargetVersionLacksRoutedRule() {
        // AT83 引用保护与版本兼容预检
        Map<String, Object> tpl = createTemplate("TMPL_REBIND", List.of(
                rule("FP_MAIN", "默认取数", 8201L, true),
                rule("FP_ALT", "备用取数", 8201L, false)
        ));
        publish(tpl, "PUB-REBIND-V1");
        long tmplGid = ((Number) tpl.get("tmplGid")).longValue();
        long v1 = ((Number) tpl.get("verGid")).longValue();
        bindingUseCase.registerNewMaterial(1001L, "REBIND_MAT", "换版阻断资料", "", v1, List.of("ORG_EAST"), false);

        Map<String, Object> profile = fetchProfileService.createProfile(Map.of(
                "profileCode", "PROF_REBIND",
                "profileName", "换版规则阻断方案",
                "items", List.of(Map.of("tmplGid", tmplGid, "blockKey", "BLK_FP", "planKey", "FP_ALT"))
        ));
        dataVersionUseCase.bindFetchProfile(2001L, ((Number) profile.get("profileGid")).longValue());

        // 模拟历史/外部灌入的已发布 V2：复制 V1 后移除 FP_ALT 并直接置为已发布，绕过草稿保存与发布预检
        Map<String, Object> draft = templateDraftService.createDraftFromPublished(tmplGid, v1);
        long v2 = ((Number) draft.get("tmplVersionGid")).longValue();
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_FETCH_PLAN WHERE TMPL_VERSION_GID = ? AND PLAN_KEY = ?", v2, "FP_ALT");
        jdbcTemplate.update("UPDATE OOS_PC_RPT_TMPL_VERSION SET VERSION_STATE = 'PUBLISHED' WHERE TMPL_VERSION_GID = ?", v2);
        jdbcTemplate.update("UPDATE OOS_PC_RPT_TEMPLATE SET LATEST_VERSION_GID = ? WHERE TMPL_GID = ?", v2, tmplGid);

        Long bindingGid = jdbcTemplate.queryForObject(
                "SELECT b.BINDING_GID FROM OOS_PC_RPT_TASK_BINDING b " +
                        "JOIN OOS_PC_SOURCE_INDEX idx ON idx.SOURCE_INDEX_GID = b.SOURCE_INDEX_GID " +
                        "WHERE b.TASK_GID = 1001 AND idx.COST_MONITOR_ID = 'REBIND_MAT'", Long.class);
        Map<String, Object> preview = rebindMigrationUseCase.previewRebind(bindingGid, v2);
        assertEquals(Boolean.FALSE, preview.get("canAdopt"));
        assertEquals(1, ((List<String>) preview.get("ruleRefBlockers")).size());
        assertTrue(String.valueOf(preview.get("riskSummary")).contains("取数规则"));

        BizException adoptEx = assertThrows(BizException.class,
                () -> rebindMigrationUseCase.adoptMigration(bindingGid, ((Number) preview.get("migrationGid")).longValue(), "REQ-REBIND"));
        assertEquals("FETCH_PLAN_MISSING", adoptEx.getCode());
    }
}
