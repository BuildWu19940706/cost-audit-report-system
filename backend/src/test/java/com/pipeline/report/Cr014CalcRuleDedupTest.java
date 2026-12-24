package com.pipeline.report;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.api.ValidationIssue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-014 / AT88：计算规则同目标阻断、同字段范围重叠告警、校验规则不查重、规则编码重复前置拦截。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr014_rule_dedup;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class Cr014CalcRuleDedupTest {

    @Autowired TemplateDraftService templateDraftService;
    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired MenuAuthPort users;

    @BeforeEach
    void setUp() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void duplicateCalcTargetIsBlocking() {
        // @rule AT88
        Long verGid = saveDraftWithRules("CR014_DUP", List.of(
                calcRule("RK_A", "*", "FK_A"),
                calcRule("RK_B", "*", "FK_A")));

        List<ValidationIssue> issues = templateDraftService.checkDraft(verGid);
        List<ValidationIssue> dup = issues.stream()
                .filter(i -> "DUP_CALC_TARGET".equals(i.getCode())).toList();
        assertEquals(1, dup.size(), "同项目同字段的两条 CALC 必须报重复目标");
        assertEquals("BLOCKING", dup.get(0).getSeverity());
        assertEquals("RK_B", dup.get(0).getRuleKey(), "重复目标应定位到后配置的规则");
        assertEquals("RK_B", dup.get(0).getRuleName());

        BizException ex = assertThrows(BizException.class, () -> publish(verGid));
        assertEquals("VALIDATION_ERROR", ex.getCode());
    }

    @Test
    void blankAndCurrentItemKeyNormalizeToWildcard() {
        // @rule AT88：空白与 CURRENT 都按整列通配处理
        for (String itemKey : List.of("CURRENT", "")) {
            Long verGid = saveDraftWithRules("CR014_ITEMKEY_" + (itemKey.isEmpty() ? "BLANK" : itemKey), List.of(
                    calcRule("RK_STAR", "*", "FK_A"),
                    calcRule("RK_NORM", itemKey, "FK_A")));
            assertTrue(templateDraftService.checkDraft(verGid).stream().anyMatch(i -> "DUP_CALC_TARGET".equals(i.getCode())),
                    "itemKey=[" + itemKey + "] 应归一为通配并命中重复目标");
        }
    }

    @Test
    void wildcardAndItemRuleOverlapIsWarning() {
        // @rule AT88
        Long verGid = saveDraftWithRules("CR014_OVERLAP", List.of(
                calcRule("RK_WILD", "*", "FK_A"),
                calcRule("RK_ITEM", "ROW_1", "FK_A")));

        List<ValidationIssue> issues = templateDraftService.checkDraft(verGid);
        List<ValidationIssue> overlap = issues.stream()
                .filter(i -> "CALC_SCOPE_OVERLAP".equals(i.getCode())).toList();
        assertEquals(1, overlap.size(), "通配范围与指定项目同字段应报一条范围重叠");
        assertEquals("WARNING", overlap.get(0).getSeverity());
        assertEquals("RK_ITEM", overlap.get(0).getRuleKey());
        assertTrue(issues.stream().noneMatch(i -> "DUP_CALC_TARGET".equals(i.getCode())));

        publish(verGid);
        assertEquals("PUBLISHED", templateDraftService.getVersionDetail(verGid).get("versionState"),
                "WARNING 不应阻断发布");
    }

    @Test
    void overlapWarningIgnoresAggPhase() {
        // @rule AT88：汇总阶段按整列排除求和，SOURCE_SUM 与 RECALCULATE 并存仍是覆盖关系
        Long verGid = saveDraftWithRules("CR014_PHASE", List.of(
                calcRule("RK_WILD", "*", "FK_A", "RECALCULATE"),
                calcRule("RK_ITEM", "ROW_1", "FK_A", "SOURCE_SUM")));

        List<ValidationIssue> issues = templateDraftService.checkDraft(verGid);
        assertTrue(issues.stream().anyMatch(i -> "CALC_SCOPE_OVERLAP".equals(i.getCode())),
                "aggPhase 不同也必须提示范围重叠");
    }

    @Test
    void validateRulesAreNotDeduplicated() {
        // @rule AT88：VALIDATE 不查重，CALC 与 VALIDATE 同格也不报
        Long verGid = saveDraftWithRules("CR014_VALIDATE", List.of(
                calcRule("RK_CALC", "*", "FK_A"),
                validateRule("RK_V1", "*", "FK_A"),
                validateRule("RK_V2", "*", "FK_B"),
                validateRule("RK_V3", "*", "FK_B")));

        List<ValidationIssue> issues = templateDraftService.checkDraft(verGid);
        assertTrue(issues.stream().noneMatch(i -> "DUP_CALC_TARGET".equals(i.getCode())));
        assertTrue(issues.stream().noneMatch(i -> "CALC_SCOPE_OVERLAP".equals(i.getCode())));
    }

    @Test
    void duplicateRuleKeyFailsSaveWithDuplicateKey() {
        // @rule AT88
        Long verGid = saveDraftWithRules("CR014_RULEKEY", List.of(calcRule("RK_SAME", "*", "FK_A")));
        List<Map<String, Object>> blocks = new ArrayList<>((List<Map<String, Object>>)
                templateDraftService.getVersionDetail(verGid).get("blocks"));
        blocks.get(0).put("rules", List.of(calcRule("RK_SAME", "*", "FK_A"), calcRule("RK_SAME", "ROW_1", "FK_B")));

        BizException ex = assertThrows(BizException.class, () -> templateDraftService.saveDraft(verGid, Map.of("blocks", blocks)));
        assertEquals("DUPLICATE_KEY", ex.getCode());
        assertTrue(ex.getMessage().contains("RK_SAME"));
    }

    private Long saveDraftWithRules(String tmplCode, List<Map<String, Object>> rules) {
        Map<String, Object> tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", tmplCode, "tmplName", tmplCode, "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "A", "blockName", "明细A", "tableType", "DETAIL",
                        "storageMode", "DTL_JSON"))
        ));
        Long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = new ArrayList<>((List<Map<String, Object>>)
                templateDraftService.getVersionDetail(verGid).get("blocks"));
        blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_A", "fieldCode", "A", "fieldName", "甲", "dataType", "NUMBER"),
                Map.of("fieldKey", "FK_B", "fieldCode", "B", "fieldName", "乙", "dataType", "NUMBER")));
        blocks.get(0).put("rules", rules);
        templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        return verGid;
    }

    private void publish(Long verGid) {
        Map<String, Object> detail = templateDraftService.getVersionDetail(verGid);
        templatePublishService.publishDraft(verGid, ((Number) detail.get("draftRev")).intValue(), "PUB-" + verGid);
    }

    private static Map<String, Object> calcRule(String ruleKey, String itemKey, String fieldKey) {
        return rule(ruleKey, "CALC", itemKey, fieldKey, "RECALCULATE");
    }

    private static Map<String, Object> calcRule(String ruleKey, String itemKey, String fieldKey, String aggPhase) {
        return rule(ruleKey, "CALC", itemKey, fieldKey, aggPhase);
    }

    private static Map<String, Object> validateRule(String ruleKey, String itemKey, String fieldKey) {
        return rule(ruleKey, "VALIDATE", itemKey, fieldKey, "RECALCULATE");
    }

    private static Map<String, Object> rule(String ruleKey, String purpose, String itemKey,
                                            String fieldKey, String aggPhase) {
        Map<String, Object> target = new LinkedHashMap<>();
        target.put("fieldKey", fieldKey);
        target.put("fieldCode", fieldKey.substring("FK_".length()));
        target.put("itemKey", itemKey);
        Map<String, Object> sourceList = Map.of(
                "type", "EXPR_TEXT", "text", "1", "sources", List.of());
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("ruleKey", ruleKey);
        rule.put("ruleName", ruleKey);
        rule.put("rulePurpose", purpose);
        rule.put("aggPhase", aggPhase);
        rule.put("target", target);
        rule.put("expression", sourceList);
        rule.put("config", Map.of("scale", 2, "operator", "=", "tolerance", 0.01,
                "nullStrategy", Map.of("mulNull", "NULL", "sumEmpty", "NULL")));
        return rule;
    }
}
