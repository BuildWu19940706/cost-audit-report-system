package com.pipeline.report;
import com.pipeline.report.module.fill.application.InstanceStateUseCase;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.calc.facade.CalcFacade;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import com.pipeline.report.kernel.period.PeriodCalculator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-010 / AT84 / S09：按周期分份的存储隔离、跨期来源引用与跨期环检测。
 */
// 覆盖规则：S09 / AT84
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr010_split;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class Cr010PeriodSplitTest {

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private FillDataFacade fillDataFacade;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private InstanceStateUseCase instanceStateUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private CalcFacade calcFacade;
    @Autowired private PeriodCalculator periodResolver;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void login() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clear() {
        UserContext.clear();
    }

    @Test
    void splitDetailKeepsSameRecordKeyIndependentAcrossYears() {
        // 覆盖规则：AT84 / S09
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_DTL");
        block.put("blockName", "合同明细");
        block.put("tableType", "DETAIL");
        block.put("storageMode", "DTL_JSON");
        block.put("queryConfig", new LinkedHashMap<String, Object>());
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_NO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT"),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amount", "fieldName", "金额", "dataType", "NUMBER")
        ));
        long rel = createMaterial("CR010_SPLIT_DTL", List.of(block), true);

        for (String period : List.of("YEAR:2023", "YEAR:2024", "YEAR:2025")) {
            saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of("periodKey", period, "rows", List.of(
                    Map.of("recordKey", "SAME", "values", Map.of("contractNo", "C-" + period, "amount", "1")))));
        }
        for (String period : List.of("YEAR:2023", "YEAR:2024", "YEAR:2025")) {
            Map<String, Object> loaded = fillDataFacade.loadBlockRows(rel, block, period, 1, 20);
            assertEquals(1, loaded.get("total"), "各期间应各自保留一条同记录键明细");
            List<Map<String, Object>> rows = (List<Map<String, Object>>) loaded.get("rows");
            assertEquals("C-" + period, ((Map<String, Object>) rows.get(0).get("values")).get("contractNo"));
        }

        // 同一记录键跨期间在实体表唯一索引下也可共存
        jdbc.update("DELETE FROM OOS_PC_ACCOUNT_ENTITY_REL WHERE REL_UNIT_GID = ?", rel);
        jdbc.update("INSERT INTO OOS_PC_ACCOUNT_ENTITY_REL (ACC_ENT_REL_GID, REL_UNIT_GID, BLOCK_KEY, PERIOD_KEY, RECORD_KEY, ACC_BOOK_NAME) VALUES (?, ?, 'BLK_ENT', 'YEAR:2023', 'R1', '账套A')",
                90000001L, rel);
        jdbc.update("INSERT INTO OOS_PC_ACCOUNT_ENTITY_REL (ACC_ENT_REL_GID, REL_UNIT_GID, BLOCK_KEY, PERIOD_KEY, RECORD_KEY, ACC_BOOK_NAME) VALUES (?, ?, 'BLK_ENT', 'YEAR:2024', 'R1', '账套B')",
                90000002L, rel);
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_ACCOUNT_ENTITY_REL WHERE REL_UNIT_GID = ? AND RECORD_KEY = 'R1'",
                Integer.class, rel));
    }

    @Test
    void wholeTargetReadsSplitSourceByLastFirstAndAll() {
        Map<String, Object> srcBlock = dimensionBlock("BLK_SRC", List.of(
                Map.of("fieldKey", "FK_SC", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE"),
                Map.of("fieldKey", "FK_SN", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME"),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amount", "fieldName", "金额", "dataType", "NUMBER")
        ), List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "收入")));
        long srcVer = publish("CR010_SRC", List.of(srcBlock));
        Map<String, Object> registered = bindingUseCase.registerNewMaterial(1001L, "CR010_SPLIT_SRC", "分份来源", "", srcVer, List.of("ORG_EAST"), false);
        jdbc.update("UPDATE OOS_PC_SOURCE_INDEX SET IS_COM_ANN = 1 WHERE SOURCE_INDEX_GID = ?", registered.get("sourceIndexGid"));
        long srcRel = findRel(registered.get("sourceIndexGid"), "ORG_EAST");
        saveBlockUseCase.saveBlockData(srcRel, "BLK_SRC", Map.of("periodKey", "YEAR:2023",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amount", "100")))));
        saveBlockUseCase.saveBlockData(srcRel, "BLK_SRC", Map.of("periodKey", "YEAR:2025",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amount", "300")))));

        long srcTmplGid = ((Number) templateDraftService.getVersionDetail(srcVer).get("tmplGid")).longValue();
        Map<String, Object> target = dimensionBlock("BLK_MAIN", List.of(
                Map.of("fieldKey", "FK_MC", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE"),
                Map.of("fieldKey", "FK_MN", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME"),
                Map.of("fieldKey", "FK_REL", "fieldCode", "relAmt", "fieldName", "末年+首年", "dataType", "NUMBER"),
                Map.of("fieldKey", "FK_ALL", "fieldCode", "allAmt", "fieldName", "全周期合计", "dataType", "NUMBER")
        ), List.of(Map.of("itemKey", "IK_A", "itemCode", "A", "itemName", "组合"), Map.of("itemKey", "IK_B", "itemCode", "B", "itemName", "全周期")));
        target.put("rules", List.of(
                calcRule("R_REL", "IK_A", "FK_REL", "relAmt", "LAST_AMT + FIRST_AMT", List.of(
                        Map.of("alias", "LAST_AMT", "sourceKind", "EXTERNAL_TEMPLATE", "sourceTmplGid", srcTmplGid,
                                "sourceTmplName", "分份来源", "sourceBlockKey", "BLK_SRC", "fieldKey", "FK_AMT",
                                "fieldCode", "amount", "aggMode", "SUM", "sourcePeriod", "LAST"),
                        Map.of("alias", "FIRST_AMT", "sourceKind", "EXTERNAL_TEMPLATE", "sourceTmplGid", srcTmplGid,
                                "sourceTmplName", "分份来源", "sourceBlockKey", "BLK_SRC", "fieldKey", "FK_AMT",
                                "fieldCode", "amount", "aggMode", "SUM", "sourcePeriod", "FIRST"))),
                calcRule("R_ALL", "IK_B", "FK_ALL", "allAmt", "ALL_AMT", List.of(
                        Map.of("alias", "ALL_AMT", "sourceKind", "EXTERNAL_TEMPLATE", "sourceTmplGid", srcTmplGid,
                                "sourceTmplName", "分份来源", "sourceBlockKey", "BLK_SRC", "fieldKey", "FK_AMT",
                                "fieldCode", "amount", "aggMode", "SUM", "sourcePeriod", "ALL")))
        ));
        long targetRel = createMaterial("CR010_WHOLE_TGT", List.of(target), false);

        calcFacade.executeCalculateInLockedTx(targetRel, null, "YEAR:2025", null, false, null);

        Map<String, Object> rows = fillDataFacade.loadBlockRows(targetRel, target, "YEAR:2025", 1, 20);
        Map<String, Map<String, Object>> byItem = new LinkedHashMap<>();
        for (Map<String, Object> r : (List<Map<String, Object>>) rows.get("rows")) {
            byItem.put(String.valueOf(r.get("itemKey")), (Map<String, Object>) r.get("values"));
        }
        assertEquals("400", byItem.get("IK_A").get("relAmt"), "LAST=300 + FIRST=100");
        assertEquals("400", byItem.get("IK_B").get("allAmt"), "ALL SUM=100+300");
        assertEquals(false, periodResolver.resolve(targetRel).split());

        // K20：来源期间修订变化后，校验给出“来源已变更”提示而非自动跨期重算
        saveBlockUseCase.saveBlockData(srcRel, "BLK_SRC", Map.of("periodKey", "YEAR:2025",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amount", "350")))));
        Map<String, Object> validation = calcFacade.executeValidate(targetRel, null);
        assertTrue(((List<com.pipeline.report.shared.api.ValidationIssue>) validation.get("issues")).stream()
                .anyMatch(i -> "LINEAGE_STALE".equals(i.getCode())), "应提示来源已变更");
        Map<String, Object> after = fillDataFacade.loadBlockRows(targetRel, target, "YEAR:2025", 1, 20);
        assertEquals("400", ((Map<String, Object>) ((Map<String, Object>) ((List<Map<String, Object>>) after.get("rows")).stream()
                .filter(r -> "IK_A".equals(r.get("itemKey"))).findFirst().orElseThrow()).get("values")).get("relAmt"),
                "校验不得自动跨期重算已保存值");
    }

    @Test
    void crossPeriodCycleIsRejected() {
        Map<String, Object> b1 = dimensionBlock("BLK_B1", List.of(
                Map.of("fieldKey", "FK_I1", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE"),
                Map.of("fieldKey", "FK_N1", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME"),
                Map.of("fieldKey", "FK_V1", "fieldCode", "v1", "fieldName", "值1", "dataType", "NUMBER")
        ), List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "项1")));
        b1.put("rules", List.of(calcRule("R1", "IK_1", "FK_V1", "v1", "B2_PREV", List.of(
                Map.of("alias", "B2_PREV", "sourceKind", "OTHER_BLOCK", "sourceBlockKey", "BLK_B2",
                        "fieldKey", "FK_V2", "fieldCode", "v2", "aggMode", "SUM", "sourcePeriod", "OFFSET:-1")))));
        Map<String, Object> b2 = dimensionBlock("BLK_B2", List.of(
                Map.of("fieldKey", "FK_I2", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE"),
                Map.of("fieldKey", "FK_N2", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME"),
                Map.of("fieldKey", "FK_V2", "fieldCode", "v2", "fieldName", "值2", "dataType", "NUMBER")
        ), List.of(Map.of("itemKey", "IK_2", "itemCode", "02", "itemName", "项2")));
        b2.put("rules", List.of(calcRule("R2", "IK_2", "FK_V2", "v2", "B1_NEXT", List.of(
                Map.of("alias", "B1_NEXT", "sourceKind", "OTHER_BLOCK", "sourceBlockKey", "BLK_B1",
                        "fieldKey", "FK_V1", "fieldCode", "v1", "aggMode", "SUM", "sourcePeriod", "OFFSET:1")))));

        long rel = createMaterial("CR010_CYCLE", List.of(b1, b2), true);
        BizException ex = assertThrows(BizException.class,
                () -> calcFacade.executeCalculateInLockedTx(rel, null, "YEAR:2025", null, false, null));
        assertEquals("CIRCULAR_DEPENDENCY", ex.getCode());
        assertTrue(ex.getMessage().contains("跨期循环依赖") && ex.getMessage().contains("BLK_B1@YEAR:"),
                ex.getMessage());
    }

    @Test
    void blockStatesAreScopedByPeriodAndIncompleteAnyPeriodIsVisible() {
        Map<String, Object> block = dimensionBlock("BLK_DIM", List.of(
                Map.of("fieldKey", "FK_I", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE"),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME"),
                Map.of("fieldKey", "FK_V", "fieldCode", "val", "fieldName", "值", "dataType", "NUMBER")
        ), List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "项1")));
        long rel = createMaterial("CR010_STATE", List.of(block), true);
        Map<String, Object> states = new LinkedHashMap<>();
        states.put("BLK_DIM@YEAR:2023", Map.of("completeness", "INCOMPLETE", "dependencyStale", false));
        states.put("BLK_DIM@YEAR:2025", Map.of("completeness", "COMPLETE", "dependencyStale", false));
        states.put("BLK_DIM", Map.of("completeness", "COMPLETE"));
        jdbc.update("UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ? WHERE REL_UNIT_GID = ?",
                com.pipeline.report.shared.jdbc.JsonCodec.toJson(states), rel);

        Map<String, Object> d2025 = workspaceQuery.getMaterialDetail(rel, "BLK_DIM", "YEAR:2025", 1, 20);
        assertEquals("COMPLETE", ((Map<String, Object>) ((Map<String, Object>) d2025.get("blockStates")).get("BLK_DIM")).get("completeness"));
        Map<String, Object> d2023 = workspaceQuery.getMaterialDetail(rel, "BLK_DIM", "YEAR:2023", 1, 20);
        assertEquals("INCOMPLETE", ((Map<String, Object>) ((Map<String, Object>) d2023.get("blockStates")).get("BLK_DIM")).get("completeness"));

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
        Map<String, Object> item = ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(x -> "CR010_STATE".equals(x.get("costMonitorId"))).findFirst().orElseThrow();
        assertEquals(true, item.get("incomplete"), "任一期不完整必须在列表聚合显示");
        assertEquals(true, item.get("isComAnn"));
    }

    @Test
    void noBusinessDeclarationIsBlockedWhenAnyPeriodHasData() {
        Map<String, Object> block = dimensionBlock("BLK_DIM", List.of(
                Map.of("fieldKey", "FK_I", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE"),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME"),
                Map.of("fieldKey", "FK_V", "fieldCode", "val", "fieldName", "值", "dataType", "NUMBER")
        ), List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "项1")));
        long rel = createMaterial("CR010_NOBIZ", List.of(block), true);
        saveBlockUseCase.saveBlockData(rel, "BLK_DIM", Map.of("periodKey", "YEAR:2024",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("val", "9")))));
        BizException ex = assertThrows(BizException.class, () -> instanceStateUseCase.setBusinessState(rel, "NO_BUSINESS", null));
        assertEquals("VALIDATION_ERROR", ex.getCode());
    }

    @Test
    void wholeMaterialRejectsNonLastPeriodOnWriteAndRead() {
        Map<String, Object> block = dimensionBlock("BLK_DIM", List.of(
                Map.of("fieldKey", "FK_I", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE"),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME"),
                Map.of("fieldKey", "FK_V", "fieldCode", "val", "fieldName", "值", "dataType", "NUMBER")
        ), List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "项1")));
        long rel = createMaterial("CR010_WHOLE_LAST", List.of(block), false);
        BizException writeEx = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(rel, "BLK_DIM",
                Map.of("periodKey", "YEAR:2024", "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("val", "1"))))));
        assertEquals("PERIOD_NOT_ALLOWED", writeEx.getCode());
        BizException readEx = assertThrows(BizException.class, () -> workspaceQuery.getMaterialDetail(rel, "BLK_DIM", "YEAR:2024", 1, 20));
        assertEquals("PERIOD_NOT_ALLOWED", readEx.getCode());
    }

    private long createMaterial(String code, List<Map<String, Object>> blocks, boolean split) {
        long ver = publish(code, blocks);
        Map<String, Object> registered = bindingUseCase.registerNewMaterial(1001L, code, "CR010测试_" + code, "", ver, List.of("ORG_EAST"), false);
        if (split) {
            jdbc.update("UPDATE OOS_PC_SOURCE_INDEX SET IS_COM_ANN = 1 WHERE SOURCE_INDEX_GID = ?", registered.get("sourceIndexGid"));
        }
        return findRel(registered.get("sourceIndexGid"), "ORG_EAST");
    }

    private long findRel(Object sourceIndexGid, String compId) {
        return jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                Long.class, sourceIndexGid, compId);
    }

    @SuppressWarnings("unchecked")
    private long publish(String code, List<Map<String, Object>> blocks) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code, "tmplName", "CR010测试_" + code, "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        return verGid;
    }

    private static Map<String, Object> dimensionBlock(String key, List<Map<String, Object>> fields,
                                                      List<Map<String, Object>> items) {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", key);
        block.put("blockName", key);
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("fields", fields);
        block.put("items", items);
        return block;
    }

    private static Map<String, Object> calcRule(String ruleKey, String itemKey, String fieldKey, String fieldCode,
                                                String text, List<Map<String, Object>> sources) {
        return Map.of(
                "ruleKey", ruleKey,
                "ruleName", ruleKey,
                "rulePurpose", "CALC",
                "target", Map.of("itemKey", itemKey, "fieldKey", fieldKey, "fieldCode", fieldCode),
                "expression", Map.of("type", "EXPR_TEXT", "text", text, "sources", sources),
                "config", Map.of("nullStrategy", Map.of("emptyResult", "ZERO"))
        );
    }
}
