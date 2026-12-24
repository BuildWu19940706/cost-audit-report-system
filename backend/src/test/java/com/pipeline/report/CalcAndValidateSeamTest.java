package com.pipeline.report;
import com.pipeline.report.module.fill.application.InstanceStateUseCase;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.calc.facade.CalcFacade;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.api.ValidationIssue;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_calc;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class CalcAndValidateSeamTest {

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private InstanceStateUseCase instanceStateUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private CalcFacade calcFacade;

    @BeforeEach
    void loginAdmin() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    // 覆盖规则：C11 / AT09
    @Test
    @SuppressWarnings("unchecked")
    void manualOverrideSurvivesUnrelatedEditButRecalculatesWhenFormulaInputChanges() {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_MAIN");
        block.put("blockName", "主指标块");
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_CODE", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_NAME", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_QTY", "fieldCode", "qty", "fieldName", "数量", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_PRICE", "fieldCode", "price", "fieldName", "单价", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_TOTAL", "fieldCode", "total", "fieldName", "合计", "dataType", "NUMBER", "visible", true, "editable", true, "formulaOverridable", true),
                Map.of("fieldKey", "FK_RMK", "fieldCode", "remark", "fieldName", "备注", "dataType", "TEXT", "visible", true, "editable", true)
        ));
        block.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "管输服务")));
        block.put("rules", List.of(Map.of(
                "ruleKey", "R_TOTAL",
                "ruleName", "合计等于数量乘单价",
                "rulePurpose", "CALC",
                "aggPhase", "RECALCULATE",
                "target", Map.of("itemKey", "*", "fieldKey", "FK_TOTAL", "fieldCode", "total"),
                "expression", Map.of(
                        "type", "BIN_OP", "op", "*",
                        "left", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_QTY"),
                        "right", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_PRICE")
                ),
                "config", Map.of()
        )));

        long relUnitGid = createAndBind("CALC_AT09", List.of(block));

        // 1. 初始填报 qty=5, price=7 -> 计算得 total=35
        saveBlockUseCase.saveBlockData(relUnitGid, "BLK_MAIN", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("qty", "5", "price", "7")))
        ));
        calcFacade.executeCalculateInLockedTx(relUnitGid, "BLK_MAIN", "TASK_PERIOD", null, false, null);
        assertEquals("35", loadRowValues(relUnitGid, "BLK_MAIN", "IK_1").get("total"));

        // 2. 人工覆盖 total=99
        saveBlockUseCase.saveBlockData(relUnitGid, "BLK_MAIN", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of(
                        "itemKey", "IK_1",
                        "values", Map.of("total", "99"),
                        "valueStates", Map.of("total", "MANUAL_OVERRIDE")
                ))
        ));

        // 3. 修改无关字段 remark 后执行常规计算 -> 必须保留人工覆盖值 99
        saveBlockUseCase.saveBlockData(relUnitGid, "BLK_MAIN", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("remark", "补充说明")))
        ));
        calcFacade.executeCalculateInLockedTx(relUnitGid, "BLK_MAIN", "TASK_PERIOD", null, false, null);
        assertEquals("99", loadRowValues(relUnitGid, "BLK_MAIN", "IK_1").get("total"));

        // 4. 修改输入字段 qty=6 后执行常规计算 -> 人工覆盖失效，重新计算为 6 * 7 = 42
        saveBlockUseCase.saveBlockData(relUnitGid, "BLK_MAIN", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("qty", "6")))
        ));
        calcFacade.executeCalculateInLockedTx(relUnitGid, "BLK_MAIN", "TASK_PERIOD", null, false, null);
        assertEquals("42", loadRowValues(relUnitGid, "BLK_MAIN", "IK_1").get("total"));
    }

    // 覆盖规则：C04 / C05 / C06 / AT06 / AT07
    @Test
    @SuppressWarnings("unchecked")
    void crossTemplateFilteredSumAndCrossBlockRefIsolateByUnitAndHandleNoBusinessSource() {
        // 1. 来源明细表：保存华东与华北两家单位的合同数据
        Map<String, Object> srcBlock = new LinkedHashMap<>();
        srcBlock.put("blockKey", "BLK_SRC");
        srcBlock.put("blockName", "合同收入明细");
        srcBlock.put("tableType", "DETAIL");
        srcBlock.put("storageMode", "DTL_JSON");
        srcBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_CAT", "fieldCode", "category", "fieldName", "业务类别", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amount", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        Map<String, Object> srcTmpl = createTemplateAndPublish("CALC_SRC_AT06", List.of(srcBlock));
        long srcTmplGid = ((Number) srcTmpl.get("tmplGid")).longValue();
        long srcVerGid = ((Number) srcTmpl.get("tmplVersionGid")).longValue();
        bindingUseCase.registerNewMaterial(1001L, "CALC_SRC_AT06", "来源合同表", "", srcVerGid, List.of("ORG_EAST", "ORG_NORTH"), false);
        long eastSrcRel = findRelUnitGid("CALC_SRC_AT06", "ORG_EAST");
        long northSrcRel = findRelUnitGid("CALC_SRC_AT06", "ORG_NORTH");

        saveBlockUseCase.saveBlockData(eastSrcRel, "BLK_SRC", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(
                        Map.of("values", Map.of("category", "管输", "amount", "100")),
                        Map.of("values", Map.of("category", "管输", "amount", "250")),
                        Map.of("values", Map.of("category", "非管输", "amount", "999"))
                )
        ));
        saveBlockUseCase.saveBlockData(northSrcRel, "BLK_SRC", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("category", "管输", "amount", "888")))
        ));

        // 2. 目标多块表：BLK_MAIN 同时引用外部表(EXTERNAL_TEMPLATE 条件过滤) 与本表另一块(OTHER_BLOCK)
        Map<String, Object> extraBlock = new LinkedHashMap<>();
        extraBlock.put("blockKey", "BLK_EXTRA");
        extraBlock.put("blockName", "调整项块");
        extraBlock.put("tableType", "DIMENSION");
        extraBlock.put("storageMode", "DIM_JSON");
        extraBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_EC", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_EN", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_ADJ", "fieldCode", "adjAmt", "fieldName", "调整额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        extraBlock.put("items", List.of(Map.of("itemKey", "IK_ADJ", "itemCode", "A1", "itemName", "口径调整")));

        Map<String, Object> mainBlock = new LinkedHashMap<>();
        mainBlock.put("blockKey", "BLK_MAIN");
        mainBlock.put("blockName", "汇总主块");
        mainBlock.put("tableType", "DIMENSION");
        mainBlock.put("storageMode", "DIM_JSON");
        mainBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_MC", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_MN", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_SUM", "fieldCode", "finalAmt", "fieldName", "最终管输收入", "dataType", "NUMBER", "visible", true, "editable", false)
        ));
        mainBlock.put("items", List.of(Map.of("itemKey", "IK_FINAL", "itemCode", "F1", "itemName", "管输收入合计")));
        mainBlock.put("rules", List.of(Map.of(
                "ruleKey", "R_CROSS",
                "ruleName", "跨表条件汇总加跨块调整",
                "rulePurpose", "CALC",
                "target", Map.of("itemKey", "IK_FINAL", "fieldKey", "FK_SUM", "fieldCode", "finalAmt"),
                "expression", Map.of(
                        "type", "EXPR_TEXT",
                        "text", "extSum + adjVal",
                        "sources", List.of(
                                Map.of(
                                        "alias", "extSum",
                                        "sourceKind", "EXTERNAL_TEMPLATE",
                                        "sourceTmplGid", srcTmplGid,
                                        "sourceTmplName", "来源合同表",
                                        "sourceBlockKey", "BLK_SRC",
                                        "fieldKey", "FK_AMT",
                                        "fieldCode", "amount",
                                        "aggMode", "SUM",
                                        "fieldFilters", List.of(Map.of("fieldCode", "category", "op", "EQ", "value", "管输"))
                                ),
                                Map.of(
                                        "alias", "adjVal",
                                        "sourceKind", "OTHER_BLOCK",
                                        "sourceBlockKey", "BLK_EXTRA",
                                        "fieldKey", "FK_ADJ",
                                        "fieldCode", "adjAmt",
                                        "aggMode", "SUM",
                                        "itemKeys", List.of("IK_ADJ")
                                )
                        )
                ),
                "config", Map.of("nullStrategy", Map.of("emptyResult", "ZERO"))
        )));

        long eastTgtRel = createAndBind("CALC_TGT_AT06", List.of(extraBlock, mainBlock));
        saveBlockUseCase.saveBlockData(eastTgtRel, "BLK_EXTRA", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_ADJ", "values", Map.of("adjAmt", "50")))
        ));

        // 华东管输合同 100 + 250 = 350（不计非管输 999，不串读华北 888），加跨块调整 50 = 400
        calcFacade.executeCalculateInLockedTx(eastTgtRel, null, "TASK_PERIOD", null, false, null);
        assertEquals("400", loadRowValues(eastTgtRel, "BLK_MAIN", "IK_FINAL").get("finalAmt"));

        // 3. 来源表清空并声明 NO_BUSINESS 后重算：外部来源视为空集 0，仅剩跨块调整 50
        Map<String, Object> srcDetail = workspaceQuery.getMaterialDetail(eastSrcRel, "BLK_SRC", "TASK_PERIOD", 1, 50);
        List<String> srcKeys = ((List<Map<String, Object>>) ((Map<String, Object>) srcDetail.get("data")).get("rows"))
                .stream().map(r -> String.valueOf(r.get("recordKey"))).toList();
        saveBlockUseCase.saveBlockData(eastSrcRel, "BLK_SRC", Map.of("periodKey", "TASK_PERIOD", "deleteRecordKeys", srcKeys));
        instanceStateUseCase.setBusinessState(eastSrcRel, "NO_BUSINESS", null);
        calcFacade.executeCalculateInLockedTx(eastTgtRel, null, "TASK_PERIOD", null, false, null);
        assertEquals("50", loadRowValues(eastTgtRel, "BLK_MAIN", "IK_FINAL").get("finalAmt"));
    }

    // 覆盖规则：C08
    @Test
    void circularDependencyAcrossBlocksAndWithinBlockIsBlocked() {
        // 1. 块内循环依赖（a 依赖 b，b 依赖 a）在发布检查时被阻断
        Map<String, Object> inBlockCycle = new LinkedHashMap<>();
        inBlockCycle.put("blockKey", "BLK_CYC");
        inBlockCycle.put("blockName", "块内循环块");
        inBlockCycle.put("tableType", "DIMENSION");
        inBlockCycle.put("storageMode", "DIM_JSON");
        inBlockCycle.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_A", "fieldCode", "a", "fieldName", "A", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_B", "fieldCode", "b", "fieldName", "B", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        inBlockCycle.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "循环项")));
        inBlockCycle.put("rules", List.of(
                Map.of("ruleKey", "R1", "ruleName", "A依赖B", "rulePurpose", "CALC",
                        "target", Map.of("itemKey", "*", "fieldKey", "FK_A", "fieldCode", "a"),
                        "expression", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_B"),
                        "config", Map.of()),
                Map.of("ruleKey", "R2", "ruleName", "B依赖A", "rulePurpose", "CALC",
                        "target", Map.of("itemKey", "*", "fieldKey", "FK_B", "fieldCode", "b"),
                        "expression", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_A"),
                        "config", Map.of())
        ));
        Map<String, Object> draft1 = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CALC_IN_CYCLE", "tmplName", "块内循环测试", "scopeType", "COMMON"
        ));
        long ver1 = ((Number) draft1.get("tmplVersionGid")).longValue();
        templateDraftService.saveDraft(ver1, Map.of("expectedDraftRev", draft1.get("draftRev"), "blocks", List.of(inBlockCycle)));
        List<ValidationIssue> issues1 = templateDraftService.checkDraft(ver1);
        assertTrue(issues1.stream().anyMatch(i -> "CYCLE_RULE".equals(i.getCode()) && "BLOCKING".equals(i.getSeverity())));

        // 2. 块间循环依赖（BLK_A 引用 BLK_B，BLK_B 反向引用 BLK_A）必须被阻断（不可成功发布或执行）
        Map<String, Object> blkA = new LinkedHashMap<>();
        blkA.put("blockKey", "BLK_A");
        blkA.put("blockName", "数据块A");
        blkA.put("tableType", "DIMENSION");
        blkA.put("storageMode", "DIM_JSON");
        blkA.put("fields", List.of(
                Map.of("fieldKey", "FK_AC", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AN", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AV", "fieldCode", "valA", "fieldName", "值A", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        blkA.put("items", List.of(Map.of("itemKey", "IK_A", "itemCode", "A1", "itemName", "项A")));
        blkA.put("rules", List.of(Map.of(
                "ruleKey", "R_AB", "ruleName", "A引用B", "rulePurpose", "CALC",
                "target", Map.of("itemKey", "IK_A", "fieldKey", "FK_AV", "fieldCode", "valA"),
                "expression", Map.of("type", "EXPR_TEXT", "text", "bVal + 1", "sources", List.of(
                        Map.of("alias", "bVal", "sourceKind", "OTHER_BLOCK", "sourceBlockKey", "BLK_B", "fieldKey", "FK_BV", "fieldCode", "valB", "aggMode", "SUM")
                )),
                "config", Map.of()
        )));

        Map<String, Object> blkB = new LinkedHashMap<>();
        blkB.put("blockKey", "BLK_B");
        blkB.put("blockName", "数据块B");
        blkB.put("tableType", "DIMENSION");
        blkB.put("storageMode", "DIM_JSON");
        blkB.put("fields", List.of(
                Map.of("fieldKey", "FK_BC", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_BN", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_BV", "fieldCode", "valB", "fieldName", "值B", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        blkB.put("items", List.of(Map.of("itemKey", "IK_B", "itemCode", "B1", "itemName", "项B")));
        blkB.put("rules", List.of(Map.of(
                "ruleKey", "R_BA", "ruleName", "B引用A", "rulePurpose", "CALC",
                "target", Map.of("itemKey", "IK_B", "fieldKey", "FK_BV", "fieldCode", "valB"),
                "expression", Map.of("type", "EXPR_TEXT", "text", "aVal + 1", "sources", List.of(
                        Map.of("alias", "aVal", "sourceKind", "OTHER_BLOCK", "sourceBlockKey", "BLK_A", "fieldKey", "FK_AV", "fieldCode", "valA", "aggMode", "SUM")
                )),
                "config", Map.of()
        )));

        Map<String, Object> draft2 = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CALC_BLK_CYCLE", "tmplName", "块间循环测试", "scopeType", "COMMON"
        ));
        long ver2 = ((Number) draft2.get("tmplVersionGid")).longValue();
        Map<String, Object> saved2 = templateDraftService.saveDraft(ver2, Map.of("expectedDraftRev", draft2.get("draftRev"), "blocks", List.of(blkA, blkB)));
        // 若发布放行则运行时计算必须抛 CIRCULAR_DEPENDENCY；若发布前即拦截则同样满足阻断语义
        List<ValidationIssue> issues2 = templateDraftService.checkDraft(ver2);
        if (issues2.stream().anyMatch(i -> "CYCLE_RULE".equals(i.getCode()) && "BLOCKING".equals(i.getSeverity()))) {
            assertThrows(BizException.class, () -> templatePublishService.publishDraft(ver2, ((Number) saved2.get("draftRev")).intValue(), "PUB-BLK-CYC"));
        } else {
            templatePublishService.publishDraft(ver2, ((Number) saved2.get("draftRev")).intValue(), "PUB-BLK-CYC");
            bindingUseCase.registerNewMaterial(1001L, "CALC_BLK_CYCLE", "块间循环资料", "", ver2, List.of("ORG_EAST"), false);
            long rel = findRelUnitGid("CALC_BLK_CYCLE", "ORG_EAST");
            BizException cycEx = assertThrows(BizException.class, () -> calcFacade.executeCalculateInLockedTx(rel, null, "TASK_PERIOD", null, false, null));
            assertEquals("CIRCULAR_DEPENDENCY", cycEx.getCode());
        }
    }

    // 覆盖规则：C10 / Q07 / BUG-002 / BUG-003（AST 分支：双空按 0、除零为空）
    @Test
    @SuppressWarnings("unchecked")
    void astAdditionTreatsDoubleBlankAsZeroAndDivisionByZeroStaysEmpty() {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_MAIN");
        block.put("blockName", "计算空值块");
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_CODE", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_NAME", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_NA", "fieldCode", "numA", "fieldName", "数值A", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_NB", "fieldCode", "numB", "fieldName", "数值B", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_TOT", "fieldCode", "total", "fieldName", "合计", "dataType", "NUMBER", "visible", true, "editable", true, "formulaOverridable", true),
                Map.of("fieldKey", "FK_RATIO", "fieldCode", "ratio", "fieldName", "比例", "dataType", "NUMBER", "visible", true, "editable", true, "formulaOverridable", true)
        ));
        block.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "管输服务")));
        block.put("rules", List.of(
                Map.of(
                        "ruleKey", "R_ADD", "ruleName", "加减双空按零", "rulePurpose", "CALC",
                        "target", Map.of("itemKey", "IK_1", "fieldKey", "FK_TOT", "fieldCode", "total"),
                        "expression", Map.of("type", "BIN_OP", "op", "+",
                                "left", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_NA"),
                                "right", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_NB")),
                        "config", Map.of()
                ),
                Map.of(
                        "ruleKey", "R_RATIO", "ruleName", "比例分母为零为空", "rulePurpose", "CALC",
                        "target", Map.of("itemKey", "IK_1", "fieldKey", "FK_RATIO", "fieldCode", "ratio"),
                        "expression", Map.of("type", "BIN_OP", "op", "/",
                                "left", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_NA"),
                                "right", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_NB")),
                        "config", Map.of()
                )
        ));

        long rel = createAndBind("CALC_BLANK", List.of(block));

        // 1. 两侧均未填 -> 合计为 0，比例为空（不写旧值）
        saveBlockUseCase.saveBlockData(rel, "BLK_MAIN", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of()))
        ));
        calcFacade.executeCalculateInLockedTx(rel, "BLK_MAIN", "TASK_PERIOD", null, false, null);
        Map<String, Object> blank = loadRowValues(rel, "BLK_MAIN", "IK_1");
        assertEquals("0", blank.get("total"), "双空加法应按 0 参与");
        assertTrue(blank.get("ratio") == null || String.valueOf(blank.get("ratio")).isBlank(), "比例双空应保持为空");

        // 2. 分母为 0 -> 比例为空；分子单空 -> 加减仍按 0 参与
        saveBlockUseCase.saveBlockData(rel, "BLK_MAIN", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("numA", "10", "numB", "0")))
        ));
        calcFacade.executeCalculateInLockedTx(rel, "BLK_MAIN", "TASK_PERIOD", null, false, null);
        Map<String, Object> zeroDenom = loadRowValues(rel, "BLK_MAIN", "IK_1");
        assertEquals("10", zeroDenom.get("total"));
        assertTrue(zeroDenom.get("ratio") == null || String.valueOf(zeroDenom.get("ratio")).isBlank(), "分母为 0 比例应为空");

        saveBlockUseCase.saveBlockData(rel, "BLK_MAIN", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("numA", "", "numB", "7")))
        ));
        calcFacade.executeCalculateInLockedTx(rel, "BLK_MAIN", "TASK_PERIOD", null, false, null);
        assertEquals("7", loadRowValues(rel, "BLK_MAIN", "IK_1").get("total"), "单侧空按 0 参与");
    }

    // 覆盖规则：C10 / BUG-003（文本参与数值公式须定位报错且不写部分结果）
    @Test
    @SuppressWarnings("unchecked")
    void nonNumericTextFieldInAstArithmeticRaisesLocatedValidationErrorAndWritesNothing() {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_MAIN");
        block.put("blockName", "文本误用计算块");
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_CODE", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_NAME", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_TXT", "fieldCode", "txt", "fieldName", "文本列", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_NA", "fieldCode", "numA", "fieldName", "数值A", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_TOT", "fieldCode", "total", "fieldName", "合计", "dataType", "NUMBER", "visible", true, "editable", true, "formulaOverridable", true),
                Map.of("fieldKey", "FK_TOT2", "fieldCode", "total2", "fieldName", "合计2", "dataType", "NUMBER", "visible", true, "editable", true, "formulaOverridable", true)
        ));
        block.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "管输服务")));
        block.put("rules", List.of(
                Map.of(
                        "ruleKey", "R_VALID", "ruleName", "正常加法", "rulePurpose", "CALC",
                        "target", Map.of("itemKey", "IK_1", "fieldKey", "FK_TOT2", "fieldCode", "total2"),
                        "expression", Map.of("type", "BIN_OP", "op", "+",
                                "left", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_NA"),
                                "right", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_NA")),
                        "config", Map.of()
                ),
                Map.of(
                        "ruleKey", "R_TEXT", "ruleName", "文本误入加法", "rulePurpose", "CALC",
                        "target", Map.of("itemKey", "IK_1", "fieldKey", "FK_TOT", "fieldCode", "total"),
                        "expression", Map.of("type", "BIN_OP", "op", "+",
                                "left", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_TXT"),
                                "right", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_NA")),
                        "config", Map.of()
                )
        ));

        long rel = createAndBind("CALC_TEXT_ERR", List.of(block));
        saveBlockUseCase.saveBlockData(rel, "BLK_MAIN", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1",
                        "values", Map.of("txt", "管道资产", "numA", "5")))
        ));

        BizException ex = assertThrows(BizException.class,
                () -> calcFacade.executeCalculateInLockedTx(rel, "BLK_MAIN", "TASK_PERIOD", null, false, null));
        assertEquals("VALIDATION_ERROR", ex.getCode(), "非数值必须返回业务异常而非系统 500");
        assertTrue(ex.getMessage().contains("管道资产"), "错误信息必须包含原始文本: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("txt") || ex.getMessage().contains("文本列"), "错误信息必须定位字段: " + ex.getMessage());

        Map<String, Object> after = loadRowValues(rel, "BLK_MAIN", "IK_1");
        assertTrue(after.get("total") == null || String.valueOf(after.get("total")).isBlank(),
                "文本参与失败不得写入目标结果");
        assertTrue(after.get("total2") == null || String.valueOf(after.get("total2")).isBlank(),
                "同一块其它规则结果也不得部分写入");
        assertEquals("管道资产", after.get("txt"));
        assertEquals("5", after.get("numA"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> createTemplateAndPublish(String code, List<Map<String, Object>> blocks) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code,
                "tmplName", "计算边界测试_" + code,
                "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"),
                "blocks", blocks
        ));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        return created;
    }

    @SuppressWarnings("unchecked")
    private long findRelUnitGid(String costMonitorId, String compId) {
        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of(compId));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> costMonitorId.equals(item.get("costMonitorId")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private long createAndBind(String code, List<Map<String, Object>> blocks) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code,
                "tmplName", "计算边界测试_" + code,
                "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"),
                "blocks", blocks
        ));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        bindingUseCase.registerNewMaterial(1001L, code, "计算资料_" + code, "", verGid, List.of("ORG_EAST"), false);

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> code.equals(item.get("costMonitorId")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadRowValues(long relUnitGid, String blockKey, String itemKey) {
        Map<String, Object> detail = workspaceQuery.getMaterialDetail(relUnitGid, blockKey, "TASK_PERIOD", 1, 50);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) detail.get("data")).get("rows");
        return rows.stream()
                .filter(r -> itemKey.equals(r.get("itemKey")))
                .map(r -> (Map<String, Object>) r.get("values"))
                .findFirst()
                .orElseThrow();
    }
}
