package com.pipeline.report;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-008 回归用例：未被引用的模板可删除且级联清理；被任务绑定或外部模板规则引用时拒绝删除；
 * 内置报表类型缺失时自愈补录，保证新建模板的「报表类型」始终可选。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr008_tmpl;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
class Cr008TemplateDeleteTest {

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void loginAdmin() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    // 覆盖规则：M33 / AT82 —— 未被引用的模板可删除，版本与块定义一并清理
    @Test
    void unreferencedTemplateIsDeletedWithVersionsAndBlocks() {
        // M33 / AT82
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR008_DEL_FREE", "tmplName", "可删模板", "scopeType", "COMMON"));
        long tmplGid = ((Number) created.get("tmplGid")).longValue();
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", List.of(presetBlock())));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-CR008-FREE");

        Map<String, Object> row = templateCatalogService.listTemplates(null, null, null, null).stream()
                .filter(t -> "CR008_DEL_FREE".equals(t.get("tmplCode"))).findFirst().orElseThrow();
        assertEquals(Boolean.TRUE, row.get("deletable"), "未被引用的模板应标记为可删除");

        Map<String, Object> deleted = templateCatalogService.deleteTemplate(tmplGid);
        assertEquals(Boolean.TRUE, deleted.get("deleted"));
        assertEquals(0, count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?", tmplGid));
        assertEquals(0, count("SELECT COUNT(1) FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID = ?", tmplGid));
        assertEquals(0, count("SELECT COUNT(1) FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ?", verGid));
        // 版本下的字段、固定项目、规则一并清理，不留悬空定义
        assertEquals(0, count("SELECT COUNT(1) FROM OOS_PC_RPT_DIM_FIELD WHERE TMPL_VERSION_GID = ?", verGid));
        assertEquals(0, count("SELECT COUNT(1) FROM OOS_PC_RPT_DIM_ITEM WHERE TMPL_VERSION_GID = ?", verGid));
        assertEquals(0, count("SELECT COUNT(1) FROM OOS_PC_RPT_RULE WHERE TMPL_VERSION_GID = ?", verGid));
        assertEquals(0, count("SELECT COUNT(1) FROM OOS_PC_RPT_BOUND_FIELD WHERE TMPL_VERSION_GID = ?", verGid));
    }

    // 覆盖规则：M33 / AT82 —— 已被任务采用的模板不得删除，并提示具体引用方资料
    @Test
    void boundTemplateIsRejected() {
        // M33 / AT82
        String code = "CR008_DEL_BOUND";
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code, "tmplName", "绑定中模板", "scopeType", "COMMON"));
        long tmplGid = ((Number) created.get("tmplGid")).longValue();
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", List.of(presetBlock())));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        bindingUseCase.registerNewMaterial(1001L, code, "绑定中资料名称", "", verGid, List.of("ORG_EAST"), false);

        BizException ex = assertThrows(BizException.class, () -> templateCatalogService.deleteTemplate(tmplGid));
        assertEquals("TMPL_REFERENCED", ex.getCode());
        assertTrue(ex.getMessage().contains("绑定采用"), ex.getMessage());
        // CR-008：拒绝删除时必须提示具体引用方，便于定位要解除哪条绑定
        assertTrue(ex.getMessage().contains("绑定中资料名称"), ex.getMessage());
        assertEquals(1, count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?", tmplGid));
    }

    // 覆盖规则：M33 / AT82 —— 被取数方案路由引用的模板不得删除，并提示方案与数据块
    @Test
    void fetchProfileReferencedTemplateIsRejected() {
        // M33 / AT82
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR008_DEL_PROFILE", "tmplName", "取数方案引用模板", "scopeType", "COMMON"));
        long tmplGid = ((Number) created.get("tmplGid")).longValue();
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        templateDraftService.saveDraft(verGid, Map.of("blocks", List.of(presetBlock())));
        jdbc.update("INSERT INTO OOS_PC_RPT_FETCH_PROFILE (PROFILE_GID, PROFILE_CODE, PROFILE_NAME) VALUES (?, ?, ?)",
                880011L, "CR008_PROFILE", "2025 年度取数方案");
        jdbc.update("INSERT INTO OOS_PC_RPT_FETCH_PROFILE_ITEM " +
                        "(PROFILE_ITEM_GID, PROFILE_GID, TMPL_GID, BLOCK_KEY, PLAN_KEY) VALUES (?, ?, ?, ?, ?)",
                880012L, 880011L, tmplGid, "BLK_MAIN", "FP_CR008");

        Map<String, Object> row = templateCatalogService.listTemplates(null, null, null, null).stream()
                .filter(t -> "CR008_DEL_PROFILE".equals(t.get("tmplCode"))).findFirst().orElseThrow();
        assertEquals(Boolean.FALSE, row.get("deletable"));
        assertEquals(1, row.get("fetchProfileRefCount"));

        BizException ex = assertThrows(BizException.class, () -> templateCatalogService.deleteTemplate(tmplGid));
        assertEquals("TMPL_REFERENCED", ex.getCode());
        assertTrue(ex.getMessage().contains("取数方案"), ex.getMessage());
        assertTrue(ex.getMessage().contains("2025 年度取数方案"), ex.getMessage());
        assertEquals(1, count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?", tmplGid));
    }

    // 覆盖规则：M33 / AT82 —— 被其他模板规则作为外部来源引用时不得删除
    @Test
    void externallyReferencedTemplateIsRejected() {
        // M33 / AT82
        Map<String, Object> target = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR008_DEL_REF", "tmplName", "被引用模板", "scopeType", "COMMON"));
        long targetGid = ((Number) target.get("tmplGid")).longValue();
        long targetVer = ((Number) target.get("tmplVersionGid")).longValue();
        templateDraftService.saveDraft(targetVer, Map.of("blocks", List.of(presetBlock())));

        Map<String, Object> consumer = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR008_DEL_CONSUMER", "tmplName", "引用方模板", "scopeType", "COMMON"));
        long consumerVer = ((Number) consumer.get("tmplVersionGid")).longValue();
        Map<String, Object> block = presetBlock();
        block.put("rules", List.of(Map.of(
                "ruleKey", "RK_EXT",
                "ruleName", "外部模板引用",
                "rulePurpose", "CALC",
                "aggPhase", "RECALCULATE",
                "target", Map.of("fieldKey", "FK_VAL", "fieldCode", "val", "itemKey", "*"),
                "expression", Map.of("type", "EXPR_TEXT", "text", "V_EXT", "sources", List.of(Map.of(
                        "alias", "V_EXT", "sourceKind", "EXTERNAL_TEMPLATE", "orgScope", "SELF",
                        "sourceTmplGid", String.valueOf(targetGid), "sourceTmplName", "被引用模板",
                        "sourceBlockKey", "BLK_MAIN", "fieldCode", "val", "aggMode", "SUM"))),
                "config", Map.of("scale", 2))));
        templateDraftService.saveDraft(consumerVer, Map.of("blocks", List.of(block)));

        BizException ex = assertThrows(BizException.class, () -> templateCatalogService.deleteTemplate(targetGid));
        assertEquals("TMPL_REFERENCED", ex.getCode());
        assertTrue(ex.getMessage().contains("外部来源"), ex.getMessage());
        // CR-008：提示具体引用方模板，便于调整引用方规则
        assertTrue(ex.getMessage().contains("引用方模板"), ex.getMessage());
        assertEquals(1, count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?", targetGid));
    }

    // 覆盖规则：M03 / AT82 —— 内置报表类型缺失时自愈补录，报表类型下拉不再为空
    @Test
    void missingBuiltinReportTypesAreRecreated() {
        // M03 / AT82
        jdbc.update("DELETE FROM OOS_PC_RPT_CUSTOM_TYPE");

        List<Map<String, Object>> types = templateCatalogService.listCustomTypes();

        assertEquals(6, types.size());
        assertTrue(types.stream().anyMatch(t -> "DIMENSION".equals(t.get("typeCode"))));
        assertTrue(types.stream().anyMatch(t -> "DETAIL_JSON".equals(t.get("typeCode"))));
        assertTrue(types.stream().anyMatch(t -> "QUERY".equals(t.get("typeCode"))));
        assertTrue(types.stream().allMatch(t -> Boolean.TRUE.equals(t.get("builtin"))));
        // 实体类型必须带回资源 GID，否则新建实体块拿不到物理表（与 V5 种子一致）
        assertEquals(8002L, types.stream().filter(t -> "ENT_ASSET".equals(t.get("typeCode")))
                .findFirst().orElseThrow().get("resourceGid"));
    }

    // 覆盖规则：M33 / AT82 —— 同一引用规则在草稿与已发布版本各存一份时只算一条
    @Test
    void externalReferenceIsCountedOnceAcrossVersions() {
        // M33 / AT82
        Map<String, Object> target = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR008_DEL_DEDUP", "tmplName", "去重目标模板", "scopeType", "COMMON"));
        long targetGid = ((Number) target.get("tmplGid")).longValue();
        long targetVer = ((Number) target.get("tmplVersionGid")).longValue();
        Map<String, Object> targetSaved = templateDraftService.saveDraft(targetVer, Map.of("blocks", List.of(presetBlock())));
        templatePublishService.publishDraft(targetVer, ((Number) targetSaved.get("draftRev")).intValue(), "PUB-CR008-DEDUP");

        String consumerCode = "CR008_DEL_DEDUP_CONSUMER";
        Map<String, Object> consumer = templateCatalogService.createTemplate(Map.of(
                "tmplCode", consumerCode, "tmplName", "去重引用方", "scopeType", "COMMON"));
        long consumerGid = ((Number) consumer.get("tmplGid")).longValue();
        long consumerVer = ((Number) consumer.get("tmplVersionGid")).longValue();
        Map<String, Object> block = presetBlock();
        block.put("rules", List.of(Map.of(
                "ruleKey", "RK_EXT_DEDUP",
                "ruleName", "外部模板引用",
                "rulePurpose", "CALC",
                "aggPhase", "RECALCULATE",
                "target", Map.of("fieldKey", "FK_VAL", "fieldCode", "val", "itemKey", "*"),
                "expression", Map.of("type", "EXPR_TEXT", "text", "V_EXT", "sources", List.of(Map.of(
                        "alias", "V_EXT", "sourceKind", "EXTERNAL_TEMPLATE", "orgScope", "SELF",
                        "sourceTmplGid", String.valueOf(targetGid), "sourceTmplName", "去重目标模板",
                        "sourceBlockKey", "BLK_MAIN", "fieldCode", "val", "aggMode", "SUM"))),
                "config", Map.of("scale", 2))));
        Map<String, Object> consumerSaved = templateDraftService.saveDraft(consumerVer, Map.of("blocks", List.of(block)));
        templatePublishService.publishDraft(consumerVer, ((Number) consumerSaved.get("draftRev")).intValue(), "PUB-" + consumerCode);
        // 发布后派生调整草稿会整版本复制规则，同一逻辑规则此时在草稿与已发布版本各存一份
        templateDraftService.createDraftFromPublished(consumerGid, consumerVer);

        Map<String, Object> row = templateCatalogService.listTemplates(null, null, null, null).stream()
                .filter(t -> "CR008_DEL_DEDUP".equals(t.get("tmplCode"))).findFirst().orElseThrow();
        assertEquals(1, row.get("externalRefCount"), "同一规则的多版本副本不应重复计数");

        BizException ex = assertThrows(BizException.class, () -> templateCatalogService.deleteTemplate(targetGid));
        assertEquals("TMPL_REFERENCED", ex.getCode());
        // 引用方只提示一次，不因多版本副本重复列出
        assertEquals(1, ex.getMessage().split("去重引用方", -1).length - 1, ex.getMessage());
    }

    // 覆盖规则：M03 / AT82 —— 按编码补录：内置类型总数相同但缺某个编码时仍需补齐
    @Test
    void missingBuiltinCodeIsRefilledEvenWhenBuiltinCountMatches() {
        // M03 / AT82
        jdbc.update("DELETE FROM OOS_PC_RPT_CUSTOM_TYPE WHERE TYPE_CODE = 'DIMENSION'");
        jdbc.update("INSERT INTO OOS_PC_RPT_CUSTOM_TYPE " +
                        "(TYPE_GID, TYPE_CODE, TYPE_NAME, TABLE_TYPE, STORAGE_MODE, DESCRIPTION, IS_BUILTIN) " +
                        "VALUES (?, ?, ?, ?, ?, ?, 1)",
                990011L, "LEGACY_BUILTIN", "历史遗留内置类型", "DETAIL", "DTL_JSON", "旧库残留");

        List<Map<String, Object>> types = templateCatalogService.listCustomTypes();

        assertEquals(1, types.stream().filter(t -> "DIMENSION".equals(t.get("typeCode"))).count(),
                "缺失的内置编码必须补齐且不重复");
        assertEquals(1, types.stream().filter(t -> "LEGACY_BUILTIN".equals(t.get("typeCode"))).count(),
                "既有内置类型不得被覆盖或删除");
    }

    private Integer count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private Map<String, Object> presetBlock() {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_MAIN");
        block.put("blockName", "预置维度块");
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT",
                        "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_VAL", "fieldCode", "val", "fieldName", "金额", "dataType", "NUMBER",
                        "visible", true, "editable", true)
        ));
        block.put("items", List.of(Map.of("itemKey", "IK_X", "itemCode", "X01", "itemName", "行1")));
        return block;
    }
}
