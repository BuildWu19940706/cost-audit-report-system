package com.pipeline.report;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateBundleService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.api.ValidationIssue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-006 批次 3 回归用例：启动补数据草稿限定、配置包依赖闭环、复制/发布幂等、公式未声明标识符。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr006_tmpl;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
class Cr006TemplateGovernanceTest {

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplateBundleService templateBundleService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void loginAdmin() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    // 覆盖规则：模板版本不可变 —— 启动补数据只对草稿生效
    @Test
    void startupBackfillOnlyTouchesDrafts() {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "T_4_9", "tmplName", "CR006 预置补齐", "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        long tmplGid = ((Number) created.get("tmplGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", List.of(presetBlock())));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-CR006-49");

        String hashBefore = jdbc.queryForObject(
                "SELECT DEFINITION_HASH FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?", String.class, verGid);
        Integer itemBefore = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_DIM_ITEM WHERE TMPL_VERSION_GID = ?", Integer.class, verGid);

        templateCatalogService.ensureTable49PresetStructure();

        assertEquals(hashBefore, jdbc.queryForObject(
                "SELECT DEFINITION_HASH FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?", String.class, verGid));
        assertEquals(itemBefore, jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_DIM_ITEM WHERE TMPL_VERSION_GID = ?", Integer.class, verGid));
        assertFalse(reportInfo(verGid).containsKey("dynamicHeaderExport"), "已发布版本不得被启动补数据改写");

        // 同一模板的草稿仍应被补齐
        Map<String, Object> draft = templateDraftService.createDraftFromPublished(tmplGid, null);
        long draftGid = ((Number) draft.get("tmplVersionGid")).longValue();
        templateCatalogService.ensureTable49PresetStructure();
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_DIM_ITEM WHERE TMPL_VERSION_GID = ? AND ITEM_CODE = 'PLACE_NAME'",
                Integer.class, draftGid));
        assertTrue(reportInfo(draftGid).containsKey("dynamicHeaderExport"), "草稿应补齐预置动态表头配置");
        assertEquals(true, reportInfo(draftGid).get("presetTable"));
    }

    // 覆盖规则：配置包导入 —— 包内先后顺序不影响成败，依赖缺失只阻塞该模板
    @Test
    @SuppressWarnings("unchecked")
    void bundleImportSortsDependenciesAndBlocksMissingReference() {
        // A 在包内排在前、引用排在其后的 B：导入后 A 应解析到 B 的真实 gid
        Map<String, Object> a = portableTemplate("CR006_DEP_A", "CR006_DEP_B");
        Map<String, Object> b = portableTemplate("CR006_DEP_B", null);
        Map<String, Object> ordered = templateBundleService.importConfigBundleToDraft(
                Map.of("templates", List.of(a, b)), null);
        assertEquals(0, ordered.get("errorCount"));
        assertEquals(2, ordered.get("createdTemplateCount"));
        long bGid = jdbc.queryForObject(
                "SELECT TMPL_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = 'CR006_DEP_B'", Long.class);
        long aDraftGid = jdbc.queryForObject(
                "SELECT MAX(TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID " +
                "WHERE t.TMPL_CODE = 'CR006_DEP_A'", Long.class);
        Object resolved = firstExternalSource(aDraftGid).get("sourceTmplGid");
        assertNotNull(resolved);
        assertEquals(bGid, ((Number) resolved).longValue());

        // 只含 A、不含 B：A 被标记 MISSING_DEPENDENCY 阻塞，但不回滚整包
        Map<String, Object> missing = templateBundleService.importConfigBundleToDraft(
                Map.of("templates", List.of(portableTemplate("CR006_DEP_MISS", "CR006_NOT_IN_BUNDLE"))), null);
        assertEquals(1, missing.get("dependencyBlockedCount"));
        assertEquals(0, missing.get("errorCount"));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = 'CR006_DEP_MISS'", Integer.class));
        Map<String, Object> missItem = ((List<Map<String, Object>>) missing.get("items")).get(0);
        assertEquals("BLOCKED_MISSING_DEPENDENCY", missItem.get("action"));
        assertTrue(((List<?>) missItem.get("issues")).stream()
                .anyMatch(i -> i.toString().startsWith("MISSING_DEPENDENCY")));

        // 包内互引成环：抛 CIRCULAR_DEPENDENCY
        BizException cycle = assertThrows(BizException.class, () -> templateBundleService.importConfigBundleToDraft(
                Map.of("templates", List.of(
                        portableTemplate("CR006_CYCLE_A", "CR006_CYCLE_B"),
                        portableTemplate("CR006_CYCLE_B", "CR006_CYCLE_A"))), null));
        assertEquals("CIRCULAR_DEPENDENCY", cycle.getCode());
    }

    // 覆盖规则：复制前置作用域校验 —— 公共模板不能从任务专用模板复制
    @Test
    void copyingTaskTemplateIntoCommonScopeIsRejected() {
        Map<String, Object> taskCreated = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR006_TASK_SRC", "tmplName", "任务专用来源", "scopeType", "TASK", "ownerTaskGid", 1001));
        long taskVerGid = ((Number) taskCreated.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(taskVerGid, Map.of("blocks", List.of(presetBlock())));
        templatePublishService.publishDraft(taskVerGid, ((Number) saved.get("draftRev")).intValue(), "PUB-CR006-TASK");

        BizException ex = assertThrows(BizException.class, () -> templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR006_COMMON_FROM_TASK", "tmplName", "跨作用域复制",
                "scopeType", "COMMON", "copyFromVersionGid", taskVerGid)));
        assertEquals("EXT_SCOPE_FORBIDDEN", ex.getCode());
    }

    // 覆盖规则：复制前置依赖校验 —— 外部模板引用不可达时立即拒绝
    @Test
    void copyingTemplateWithDanglingExternalReferenceIsRejected() {
        createPublished("CR006_EXT_B", null, null);
        long bGid = jdbc.queryForObject(
                "SELECT TMPL_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = 'CR006_EXT_B'", Long.class);
        long aVerGid = createPublished("CR006_EXT_A", "V_EXT",
                Map.of("alias", "V_EXT", "sourceKind", "EXTERNAL_TEMPLATE", "orgScope", "SELF",
                        "sourceTmplGid", bGid, "sourceBlockKey", "BLK_MAIN", "fieldCode", "val", "aggMode", "SUM"));
        jdbc.update("UPDATE OOS_PC_RPT_TEMPLATE SET LATEST_VERSION_GID = NULL WHERE TMPL_GID = ?", bGid);

        BizException ex = assertThrows(BizException.class, () -> templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR006_EXT_COPY", "tmplName", "悬空引用复制",
                "scopeType", "COMMON", "copyFromVersionGid", aVerGid)));
        assertEquals("MISSING_EXT_TMPL", ex.getCode());
    }

    // 覆盖规则：发布幂等 —— 同请求 ID 重复发布返回同一版本，数据库唯一索引兜底
    @Test
    void publishIsIdempotentAndUniqueIndexProtectsRequestId() {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR006_PUB_IDEM", "tmplName", "发布幂等", "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        long tmplGid = ((Number) created.get("tmplGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", List.of(presetBlock())));
        int rev = ((Number) saved.get("draftRev")).intValue();

        Map<String, Object> first = templatePublishService.publishDraft(verGid, rev, "CR006-REQ-1");
        Map<String, Object> second = templatePublishService.publishDraft(verGid, rev, "CR006-REQ-1");
        assertEquals(verGid, ((Number) first.get("tmplVersionGid")).longValue());
        assertEquals(verGid, ((Number) second.get("tmplVersionGid")).longValue());

        // 同模板另一草稿占用同一发布请求 ID 必须被唯一索引拒绝
        Map<String, Object> draft = templateDraftService.createDraftFromPublished(tmplGid, null);
        long draftGid = ((Number) draft.get("tmplVersionGid")).longValue();
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE OOS_PC_RPT_TMPL_VERSION SET VERSION_STATE = 'PUBLISHED', PUBLISH_REQUEST_ID = 'CR006-REQ-1' " +
                "WHERE TMPL_VERSION_GID = ?", draftGid));
    }

    // 覆盖规则：公式未声明标识符阻断发布；字符串字面量内容不误判
    @Test
    void undeclaredFormulaIdentifierBlocksPublish() {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR006_FORMULA", "tmplName", "未声明变量", "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks",
                List.of(ruleBlock("A + B", List.of(Map.of("alias", "A", "sourceKind", "CURRENT_RECORD", "fieldCode", "baseAmt"))))));

        BizException ex = assertThrows(BizException.class, () -> templatePublishService.publishDraft(
                verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-CR006-F1"));
        assertEquals("VALIDATION_ERROR", ex.getCode());
        List<ValidationIssue> issues = ex.getIssues().stream().map(ValidationIssue.class::cast).toList();
        assertNotNull(issues);
        ValidationIssue undeclared = issues.stream()
                .filter(i -> "UNDECLARED_IDENTIFIER".equals(i.getCode())).findFirst().orElseThrow();
        assertTrue(undeclared.getMessage().contains("B"), undeclared.getMessage());

        // 字符串字面量中的 B 不是变量，不得阻断
        Map<String, Object> literal = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR006_FORMULA_LIT", "tmplName", "字面量", "scopeType", "COMMON"));
        long litVerGid = ((Number) literal.get("tmplVersionGid")).longValue();
        Map<String, Object> litSaved = templateDraftService.saveDraft(litVerGid, Map.of("blocks",
                List.of(ruleBlock("'B'", List.of()))));
        Map<String, Object> published = templatePublishService.publishDraft(
                litVerGid, ((Number) litSaved.get("draftRev")).intValue(), "PUB-CR006-F2");
        assertEquals("PUBLISHED", published.get("versionState"));
    }

    // ---------- helpers ----------

    private Map<String, Object> presetBlock() {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_MAIN");
        block.put("blockName", "预置维度块");
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_VAL", "fieldCode", "val", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        block.put("items", List.of(Map.of("itemKey", "IK_X", "itemCode", "X01", "itemName", "行1")));
        return block;
    }

    private Map<String, Object> ruleBlock(String text, List<Map<String, Object>> sources) {
        Map<String, Object> block = presetBlock();
        block.put("rules", List.of(Map.of(
                "ruleKey", "RK_1",
                "ruleName", "公式规则",
                "rulePurpose", "CALC",
                "aggPhase", "RECALCULATE",
                "target", Map.of("fieldKey", "FK_VAL", "fieldCode", "val", "itemKey", "*"),
                "expression", Map.of("type", "EXPR_TEXT", "text", text, "sources", sources),
                "config", Map.of("scale", 2))));
        return block;
    }

    private Map<String, Object> portableTemplate(String code, String depCode) {
        Map<String, Object> block = presetBlock();
        List<Map<String, Object>> sources = new ArrayList<>();
        if (depCode != null) {
            sources.add(Map.of("alias", "V_EXT", "sourceKind", "EXTERNAL_TEMPLATE", "orgScope", "SELF",
                    "sourceTmplCode", depCode, "sourceTmplName", depCode,
                    "sourceBlockKey", "BLK_MAIN", "fieldCode", "val", "aggMode", "SUM"));
        }
        block.put("rules", List.of(Map.of(
                "ruleKey", "RK_EXT",
                "ruleName", "外部模板引用",
                "rulePurpose", "CALC",
                "aggPhase", "RECALCULATE",
                "target", Map.of("fieldKey", "FK_VAL", "fieldCode", "val", "itemKey", "*"),
                "expression", Map.of("type", "EXPR_TEXT", "text", "V_EXT", "sources", sources),
                "config", Map.of("scale", 2))));
        Map<String, Object> tmpl = new LinkedHashMap<>();
        tmpl.put("tmplCode", code);
        tmpl.put("tmplName", code);
        tmpl.put("scopeType", "COMMON");
        tmpl.put("manifest", Map.of("tmplCode", code, "tmplName", code));
        tmpl.put("blocks", List.of(block));
        return tmpl;
    }

    private long createPublished(String code, String text, Map<String, Object> source) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code, "tmplName", code, "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> block = text == null ? presetBlock() : ruleBlock(text, List.of(source));
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", List.of(block)));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        return verGid;
    }

    private Map<String, Object> reportInfo(long verGid) {
        String json = jdbc.queryForObject(
                "SELECT BLOCK_CONFIG_JSON FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = 'BLK_MAIN'",
                String.class, verGid);
        Object info = JsonCodec.parseMap(json).get("reportInfo");
        return info instanceof Map<?, ?> m ? new LinkedHashMap<>((Map<String, Object>) m) : Map.of();
    }

    private Map<String, Object> firstExternalSource(long verGid) {
        Map<String, Object> detail = templateDraftService.getVersionDetail(verGid);
        for (Object b : (List<?>) detail.get("blocks")) {
            Map<String, Object> block = (Map<String, Object>) b;
            for (Object r : (List<?>) block.getOrDefault("rules", List.of())) {
                Map<String, Object> rule = (Map<String, Object>) r;
                Object expr = rule.get("expression");
                if (!(expr instanceof Map<?, ?> em)) continue;
                Object sources = em.get("sources");
                if (!(sources instanceof List<?> list)) continue;
                for (Object s : list) {
                    if (s instanceof Map<?, ?> sm && "EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))) {
                        return (Map<String, Object>) sm;
                    }
                }
            }
        }
        return Map.of();
    }
}
