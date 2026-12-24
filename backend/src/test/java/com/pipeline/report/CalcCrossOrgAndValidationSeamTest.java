package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.calc.application.ValidationSourcePreviewUseCase;
import com.pipeline.report.module.calc.facade.CalcFacade;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.approval.application.ApprovalUseCase;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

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

/**
 * CR-004 跨单位穿透（AT75）、文本条件计算（AT76）、6 种比较符与容差（AT77）及溯源预览分页与权限（AT78）集成测试。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_calc_cr004;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class CalcCrossOrgAndValidationSeamTest {

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private ApprovalFacade approvalFacade;
    @Autowired private ApprovalUseCase approvalUseCase;
    @Autowired private CalcFacade calcFacade;
    @Autowired private ValidationSourcePreviewUseCase validationSourcePreviewUseCase;

    @BeforeEach
    void loginAdmin() {
        login("admin");
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    private void login(String username) {
        UserContext.set(users.loadUserByUsername(username));
    }

    // 覆盖规则：AT75（DIRECT_CHILDREN 严格不跳级 vs LEAF_DESCENDANTS、本级无实例跨表明细 SQL 下推聚合、方案 A 未审核提醒含 LEGAL_AUDIT 口径）
    @Test
    @SuppressWarnings("unchecked")
    void directChildrenNeverSkipsLevelsWhileLeafDescendantsAggregatesDetailSqlAndReportsUnverifiedChildren() {
        // 1. 创建纯明细外部表：总部 ORG_HQ 不在编报范围，仅下级单位有实例
        Map<String, Object> dtlBlock = new LinkedHashMap<>();
        dtlBlock.put("blockKey", "BLK_DTL_EXT");
        dtlBlock.put("blockName", "基层费用明细");
        dtlBlock.put("tableType", "DETAIL");
        dtlBlock.put("storageMode", "DTL_JSON");
        dtlBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_CNO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amount", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        CreatedMaterial dtlMat = createAndBind("AT75_DTL_EXT", List.of(dtlBlock),
                List.of("ORG_EAST", "ORG_NORTH", "ORG_EAST_A", "ORG_EAST_B"));

        // ORG_EAST 不填数据；ORG_EAST_A 填 100，ORG_EAST_B 填 50，ORG_NORTH 填 200
        saveBlockUseCase.saveBlockData(dtlMat.relByComp().get("ORG_EAST_A"), "BLK_DTL_EXT", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("recordKey", "REC_EA_1", "values", Map.of("contractNo", "C-EA-1", "amount", "100")))
        ));
        saveBlockUseCase.saveBlockData(dtlMat.relByComp().get("ORG_EAST_B"), "BLK_DTL_EXT", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("recordKey", "REC_EB_1", "values", Map.of("contractNo", "C-EB-1", "amount", "50")))
        ));
        long northDtlRel = dtlMat.relByComp().get("ORG_NORTH");
        saveBlockUseCase.saveBlockData(northDtlRel, "BLK_DTL_EXT", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("recordKey", "REC_N_1", "values", Map.of("contractNo", "C-N-1", "amount", "200")))
        ));

        // 将 ORG_NORTH 提报到 LEGAL_AUDIT（法人审核中，尚未通过），验证不会被误判为已审核
        login("north_filler");
        approvalUseCase.submit(northDtlRel, "LEGAL", null, "AT75-SUB-N");
        login("admin");

        // 2. 创建总部维度表，分别按 DIRECT_CHILDREN 与 LEAF_DESCENDANTS 穿透汇总外部明细表
        Map<String, Object> dimBlock = new LinkedHashMap<>();
        dimBlock.put("blockKey", "BLK_HQ_SUM");
        dimBlock.put("blockName", "总部穿透汇总");
        dimBlock.put("tableType", "DIMENSION");
        dimBlock.put("storageMode", "DIM_JSON");
        dimBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_DIRECT", "fieldCode", "directSum", "fieldName", "直属下一级", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_LEAF", "fieldCode", "leafSum", "fieldName", "底层叶子汇总", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        dimBlock.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "费用穿透")));
        dimBlock.put("rules", List.of(
                Map.of(
                        "ruleKey", "R_DIRECT",
                        "ruleName", "直属下一级明细汇总",
                        "rulePurpose", "CALC",
                        "aggPhase", "RECALCULATE",
                        "target", Map.of("fieldKey", "FK_DIRECT", "fieldCode", "directSum", "itemKey", "IK_1"),
                        "expression", Map.of(
                                "type", "EXPR_TEXT",
                                "text", "V_DIR",
                                "sources", List.of(Map.of(
                                        "alias", "V_DIR",
                                        "sourceKind", "EXTERNAL_TEMPLATE",
                                        "orgScope", "DIRECT_CHILDREN",
                                        "sourceTmplGid", dtlMat.tmplGid(),
                                        "sourceTmplName", "基层费用明细",
                                        "sourceBlockKey", "BLK_DTL_EXT",
                                        "fieldCode", "amount",
                                        "aggMode", "SUM"
                                ))
                        ),
                        "config", Map.of("scale", 2)
                ),
                Map.of(
                        "ruleKey", "R_LEAF",
                        "ruleName", "底层叶子明细汇总",
                        "rulePurpose", "CALC",
                        "aggPhase", "RECALCULATE",
                        "target", Map.of("fieldKey", "FK_LEAF", "fieldCode", "leafSum", "itemKey", "IK_1"),
                        "expression", Map.of(
                                "type", "EXPR_TEXT",
                                "text", "V_LEAF",
                                "sources", List.of(Map.of(
                                        "alias", "V_LEAF",
                                        "sourceKind", "EXTERNAL_TEMPLATE",
                                        "orgScope", "LEAF_DESCENDANTS",
                                        "sourceTmplGid", dtlMat.tmplGid(),
                                        "sourceTmplName", "基层费用明细",
                                        "sourceBlockKey", "BLK_DTL_EXT",
                                        "fieldCode", "amount",
                                        "aggMode", "SUM"
                                ))
                        ),
                        "config", Map.of("scale", 2)
                )
        ));
        CreatedMaterial hqMat = createAndBind("AT75_HQ_SUM", List.of(dimBlock), List.of("ORG_HQ"));
        long hqRel = hqMat.relByComp().get("ORG_HQ");

        Map<String, Object> calcRes = calcFacade.executeCalculateInLockedTx(hqRel, null, "TASK_PERIOD", null, true, null);
        Map<String, Object> vals = (Map<String, Object>) loadBlockRows(hqRel, "BLK_HQ_SUM").get(0).get("values");
        // DIRECT_CHILDREN 仅含 ORG_EAST(0) + ORG_NORTH(200) = 200，绝不跳级穿透 ORG_EAST_A/B
        assertEquals("200", vals.get("directSum"));
        // LEAF_DESCENDANTS 穿透底层叶子 ORG_EAST_A(100) + ORG_EAST_B(50) + ORG_NORTH(200) = 350
        assertEquals("350", vals.get("leafSum"));

        // 方案 A 未审核提醒：处于 LEGAL_AUDIT 的 ORG_NORTH 仍属未审核，必须在清单中
        List<Map<String, Object>> unverified = (List<Map<String, Object>>) calcRes.get("unverifiedChildren");
        assertTrue(((Number) calcRes.get("unverifiedChildCount")).intValue() >= 3);
        assertTrue(unverified.stream().anyMatch(u -> "ORG_NORTH".equals(u.get("compId"))),
                "处于 LEGAL_AUDIT（尚未通过）的下级单位必须计入未审核清单");

        // ORG_NORTH 法人审核通过后，不再出现在未审核清单中（admin 具备 AUDITOR 岗位）
        login("admin");
        approvalUseCase.review(northDtlRel, "PASS", "法人审核通过", "LEGAL_AUDIT", "AT75-PASS-N");
        assertTrue(approvalFacade.evaluateQualification(northDtlRel).qualified());

        login("admin");
        Map<String, Object> calcResAfter = calcFacade.executeCalculateInLockedTx(hqRel, null, "TASK_PERIOD", null, true, null);
        List<Map<String, Object>> unverifiedAfter = (List<Map<String, Object>>) calcResAfter.get("unverifiedChildren");
        assertFalse(unverifiedAfter.stream().anyMatch(u -> "ORG_NORTH".equals(u.get("compId"))),
                "已通过审批取得取数资格的下级单位不应再提示未审核");
    }

    // 覆盖规则：AT76（CURRENT_RECORD 文本/枚举变量在 IF 条件计算中端到端生效）
    @Test
    @SuppressWarnings("unchecked")
    void currentRecordTextConditionWorksInCalculateRule() {
        Map<String, Object> dimBlock = new LinkedHashMap<>();
        dimBlock.put("blockKey", "BLK_TXT_IF");
        dimBlock.put("blockName", "文本条件计算");
        dimBlock.put("tableType", "DIMENSION");
        dimBlock.put("storageMode", "DIM_JSON");
        dimBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_T", "fieldCode", "bizType", "fieldName", "业务类型", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "baseAmt", "fieldName", "基数", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_OUT", "fieldCode", "calcAmt", "fieldName", "折算结果", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        dimBlock.put("items", List.of(
                Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "行1"),
                Map.of("itemKey", "IK_2", "itemCode", "02", "itemName", "行2")
        ));
        dimBlock.put("rules", List.of(Map.of(
                "ruleKey", "R_IF_TXT",
                "ruleName", "按业务类型条件计算",
                "rulePurpose", "CALC",
                "aggPhase", "RECALCULATE",
                "target", Map.of("fieldKey", "FK_OUT", "fieldCode", "calcAmt", "itemKey", "*"),
                "expression", Map.of(
                        "type", "EXPR_TEXT",
                        "text", "IF(T == '管道', AMT * 2, AMT)",
                        "sources", List.of(
                                Map.of("alias", "T", "sourceKind", "CURRENT_RECORD", "fieldCode", "bizType"),
                                Map.of("alias", "AMT", "sourceKind", "CURRENT_RECORD", "fieldCode", "baseAmt")
                        )
                ),
                "config", Map.of("scale", 2)
        )));

        CreatedMaterial mat = createAndBind("AT76_TXT_IF", List.of(dimBlock), List.of("ORG_EAST"));
        long eastRel = mat.relByComp().get("ORG_EAST");
        saveBlockUseCase.saveBlockData(eastRel, "BLK_TXT_IF", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(
                        Map.of("itemKey", "IK_1", "values", Map.of("bizType", "管道", "baseAmt", "100")),
                        Map.of("itemKey", "IK_2", "values", Map.of("bizType", "储气", "baseAmt", "50"))
                )
        ));

        calcFacade.executeCalculateInLockedTx(eastRel, null, "TASK_PERIOD", null, true, null);
        Map<String, String> outByItem = new HashMap<>();
        for (Map<String, Object> r : loadBlockRows(eastRel, "BLK_TXT_IF")) {
            Map<String, Object> v = (Map<String, Object>) r.get("values");
            outByItem.put(String.valueOf(r.get("itemKey")), String.valueOf(v.get("calcAmt")));
        }
        assertEquals("200", outByItem.get("IK_1"));
        assertEquals("50", outByItem.get("IK_2"));
    }

    // 覆盖规则：AT77（6 种比较符与容差边界）与 AT78（validate/source-preview 分页、高亮与跨单位越权阻断）
    @Test
    @SuppressWarnings("unchecked")
    void validateSixOperatorsToleranceAndSourcePreviewPaginationAndAuthGuard() {
        Map<String, Object> dimBlock = new LinkedHashMap<>();
        dimBlock.put("blockKey", "BLK_VAL");
        dimBlock.put("blockName", "校验规则块");
        dimBlock.put("tableType", "DIMENSION");
        dimBlock.put("storageMode", "DIM_JSON");
        dimBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_A", "fieldCode", "valA", "fieldName", "填报值", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        dimBlock.put("items", List.of(
                Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "行1"),
                Map.of("itemKey", "IK_2", "itemCode", "02", "itemName", "行2")
        ));
        // 配置 6 种比较符：其中 = (容差 0.05 临界通过)、!= (通过)、> (通过)、>= (容差通过)、< (故意不通过)、<= (故意不通过)
        dimBlock.put("rules", List.of(
                validateRule("R_EQ", "=", 0.05, "IK_1", "100.00"),      // actual=100.04 -> |0.04|<=0.05 PASS
                validateRule("R_NEQ", "!=", 0.05, "IK_1", "90.00"),    // actual=100.04 -> PASS
                validateRule("R_GT", ">", 0.05, "IK_1", "100.00"),     // 100.04 > 100.00 -> PASS
                validateRule("R_GTE", ">=", -0.05, "IK_1", "100.08"),  // 负容差自动 abs(0.05)：100.04+0.05 >= 100.08 -> PASS
                validateRule("R_LT", "<", 0.05, "IK_1", "100.00"),     // 100.04 < 100.00 -> FAIL
                Map.of(
                        "ruleKey", "R_LTE_SUM",
                        "ruleName", "小于等于合计校验",
                        "rulePurpose", "VALIDATE",
                        "target", Map.of("fieldKey", "FK_A", "fieldCode", "valA", "itemKey", "IK_1"),
                        "expression", Map.of(
                                "type", "EXPR_TEXT",
                                "text", "S1",
                                "sources", List.of(Map.of(
                                        "alias", "S1", "sourceKind", "RECORD_SET", "orgScope", "SELF",
                                        "fieldKey", "FK_A", "fieldCode", "valA", "aggMode", "SUM"
                                ))
                        ),
                        "config", Map.of("operator", "<=", "tolerance", 0.01, "severity", "BLOCKING")
                )
        ));

        CreatedMaterial mat = createAndBind("AT77_78_VAL", List.of(dimBlock), List.of("ORG_HQ"));
        long hqRel = mat.relByComp().get("ORG_HQ");
        saveBlockUseCase.saveBlockData(hqRel, "BLK_VAL", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(
                        Map.of("itemKey", "IK_1", "values", Map.of("valA", "100.04")),
                        Map.of("itemKey", "IK_2", "values", Map.of("valA", "-50.00"))
                )
        ));

        Map<String, Object> valRes = calcFacade.executeValidate(hqRel, "TASK_PERIOD");
        assertEquals(false, valRes.get("passed"));
        List<ValidationIssue> issues = (List<ValidationIssue>) valRes.get("issues");
        Set<String> failedRuleKeys = new HashSet<>();
        ValidationIssue sumIssue = null;
        for (ValidationIssue i : issues) {
            failedRuleKeys.add(i.getRuleKey());
            if ("R_LTE_SUM".equals(i.getRuleKey())) sumIssue = i;
        }
        assertEquals(Set.of("R_LT", "R_LTE_SUM"), failedRuleKeys, "仅 < 与 <= 两条规则应失败，其余 4 条应通过");
        assertNotNull(sumIssue);
        assertEquals("<=", sumIssue.getOperator());
        assertEquals("50.04", sumIssue.getExpectedValue());
        assertNotNull(sumIssue.getSources());

        // AT78：溯源预览分页验证（page=2, pageSize=1）
        Map<String, Object> src = sumIssue.getSources().get(0);
        Map<String, Object> preview = validationSourcePreviewUseCase.previewValidationSource(hqRel, Map.of(
                "periodKey", "TASK_PERIOD",
                "sourceKind", src.get("sourceKind"),
                "orgScope", src.get("orgScope"),
                "sourceBlockKey", src.get("sourceBlockKey"),
                "fieldKey", src.get("fieldKey"),
                "fieldCode", src.get("fieldCode"),
                "page", 2,
                "pageSize", 1
        ));
        assertEquals(2L, ((Number) preview.get("total")).longValue());
        assertEquals(1, ((List<?>) preview.get("rows")).size());
        assertEquals("50.04", preview.get("summarySum"));

        // AT78：无权下级用户（east_filler）越权查看总部（ORG_HQ）溯源数据应被 FORBIDDEN 拦截
        login("east_filler");
        BizException authEx = assertThrows(BizException.class, () ->
                validationSourcePreviewUseCase.previewValidationSource(hqRel, Map.of("sourceBlockKey", "BLK_VAL", "page", 1, "pageSize", 10)));
        assertEquals("FORBIDDEN", authEx.getCode());
    }

    private Map<String, Object> validateRule(String key, String op, double tol, String itemKey, String constExpr) {
        return Map.of(
                "ruleKey", key,
                "ruleName", "校验_" + key,
                "rulePurpose", "VALIDATE",
                "target", Map.of("fieldKey", "FK_A", "fieldCode", "valA", "itemKey", itemKey),
                "expression", Map.of("type", "EXPR_TEXT", "text", constExpr, "sources", List.of()),
                "config", Map.of("operator", op, "tolerance", tol, "severity", "BLOCKING")
        );
    }

    private record CreatedMaterial(long tmplGid, Map<String, Long> relByComp) {}

    @SuppressWarnings("unchecked")
    private CreatedMaterial createAndBind(String code, List<Map<String, Object>> blocks, List<String> compIds) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code, "tmplName", "CR004集成测试_" + code, "scopeType", "COMMON"
        ));
        long tmplGid = ((Number) created.get("tmplGid")).longValue();
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", blocks
        ));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        bindingUseCase.registerNewMaterial(1001L, code, "资料_" + code, "", verGid, compIds, false);

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, compIds);
        Map<String, Long> relByComp = new LinkedHashMap<>();
        for (Map<String, Object> item : (List<Map<String, Object>>) listed.get("items")) {
            if (code.equals(item.get("costMonitorId")) && !Boolean.TRUE.equals(item.get("virtualDrilldown"))) {
                relByComp.put(String.valueOf(item.get("sourceCompId")), ((Number) item.get("relUnitGid")).longValue());
            }
        }
        return new CreatedMaterial(tmplGid, relByComp);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadBlockRows(long relUnitGid, String blockKey) {
        Map<String, Object> detail = workspaceQuery.getMaterialDetail(relUnitGid, blockKey, "TASK_PERIOD", 1, 100);
        return (List<Map<String, Object>>) ((Map<String, Object>) detail.get("data")).get("rows");
    }
}
