package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.approval.facade.ApprovalQualification;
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
import com.pipeline.report.module.approval.web.ApprovalController;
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

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_approval;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class ApprovalSeamTest {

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
    @Autowired private ApprovalController approvalController;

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

    // 覆盖规则：A13 / Q12
    @Test
    void withdrawRevertsPendingInitialAuditPreservesQualificationWhenUneditedAndRejectsReviewedOrCrossOrg() {
        long rel = createSingleBlockMaterial("APPR_A13", false, List.of("ORG_EAST"));

        // 1. 首轮 DRAFT -> MGMT_AUDIT，待初审时撤回 -> 回到 DRAFT，恢复可编辑，并记录 WITHDRAW 历史
        login("east_filler");
        saveBlockUseCase.saveBlockData(rel, "BLK_A", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amt", "100")))
        ));
        assertEquals("MGMT_AUDIT", approvalUseCase.submit(rel, "MANAGEMENT", null, "A13-SUB-1").get("processNode"));

        // 跨单位账号禁止撤回
        login("north_filler");
        BizException crossOrgEx = assertThrows(BizException.class, () -> approvalUseCase.withdraw(rel, "A13-CROSS"));
        assertEquals("FORBIDDEN", crossOrgEx.getCode());

        // 华东本人撤回回到 DRAFT 且可继续修改保存
        login("east_filler");
        Map<String, Object> w1 = approvalUseCase.withdraw(rel, "A13-WDR-1");
        assertEquals("DRAFT", w1.get("processNode"));
        assertTrue(approvalUseCase.listApprovalHistory(rel).stream().anyMatch(h -> "WITHDRAW".equals(h.get("actionType"))));
        saveBlockUseCase.saveBlockData(rel, "BLK_A", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amt", "120")))
        ));

        // 2. 再次提报并进入 MGMT_REVIEW（已初审办理）后禁止撤回
        approvalUseCase.submit(rel, "MANAGEMENT", null, "A13-SUB-2");
        approvalUseCase.review(rel, "PASS", "管理审核通过", "MGMT_AUDIT", "A13-PASS-1");
        BizException reviewedEx = assertThrows(BizException.class, () -> approvalUseCase.withdraw(rel, "A13-WDR-DENY"));
        assertEquals("NODE_READONLY", reviewedEx.getCode());

        // 3. 管理复核通过进入 LEGAL_FILL（已取得取数资格），未改数提报至 LEGAL_AUDIT 后撤回 -> 回到 LEGAL_FILL 且保留有效取数资格
        login("east_reviewer");
        approvalUseCase.review(rel, "PASS", "管理复核通过", "MGMT_REVIEW", "A13-PASS-2");
        assertTrue(approvalFacade.evaluateQualification(rel).qualified());

        login("east_filler");
        assertEquals("LEGAL_AUDIT", approvalUseCase.submit(rel, "LEGAL", null, "A13-SUB-3").get("processNode"));
        Map<String, Object> w2 = approvalUseCase.withdraw(rel, "A13-WDR-2");
        assertEquals("LEGAL_FILL", w2.get("processNode"));
        assertTrue(approvalFacade.evaluateQualification(rel).qualified());
    }

    // 覆盖规则：A04 / A05 / AT14
    @Test
    void managementToLegalFlowInvalidatesQualificationOnEditRequiresReturnReasonAndRecoversAfterReAudit() {
        long rel = createSingleBlockMaterial("APPR_AT14", false, List.of("ORG_EAST"));

        // 1. 管理口径走完管理审核 + 管理复核 -> 进入 LEGAL_FILL 且取得取数资格
        login("east_filler");
        saveBlockUseCase.saveBlockData(rel, "BLK_A", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amt", "200")))
        ));
        approvalUseCase.submit(rel, "MANAGEMENT", null, "AT14-SUB-M1");
        approvalUseCase.review(rel, "PASS", "管理初审通过", "MGMT_AUDIT", "AT14-MP1");
        login("east_reviewer");
        Map<String, Object> mRev = approvalUseCase.review(rel, "PASS", "管理复核通过", "MGMT_REVIEW", "AT14-MP2");
        assertEquals("LEGAL_FILL", mRev.get("processNode"));
        ApprovalQualification q1 = approvalFacade.evaluateQualification(rel);
        assertTrue(q1.qualified());
        assertEquals("MGMT_REVIEW", q1.qualifiedNode());

        // 2. AT14：在法人填报阶段修改业务数据 -> 原取数资格立即失效
        login("east_filler");
        saveBlockUseCase.saveBlockData(rel, "BLK_A", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amt", "260")))
        ));
        assertFalse(approvalFacade.evaluateQualification(rel).qualified());

        // 3. 提报法人审核，空白退回原因必须拦截；填写原因退回后回退至 LEGAL_FILL 且新轮次仍无资格
        assertEquals("LEGAL_AUDIT", approvalUseCase.submit(rel, "LEGAL", null, "AT14-SUB-L1").get("processNode"));
        BizException blankReason = assertThrows(BizException.class,
                () -> approvalUseCase.review(rel, "RETURN", "   ", "LEGAL_AUDIT", "AT14-RET-BLANK"));
        assertEquals("VALIDATION_ERROR", blankReason.getCode());

        Map<String, Object> retRes = approvalUseCase.review(rel, "RETURN", "法人口径金额需附依据", "LEGAL_AUDIT", "AT14-RET-1");
        assertEquals("LEGAL_FILL", retRes.get("processNode"));
        assertFalse(approvalFacade.evaluateQualification(rel).qualified());

        // 4. 修正后重新提报法人审核通过 -> 恢复取数资格；法人复核通过 -> 办结 COMPLETED
        saveBlockUseCase.saveBlockData(rel, "BLK_A", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amt", "265")))
        ));
        approvalUseCase.submit(rel, "LEGAL", null, "AT14-SUB-L2");
        Map<String, Object> lAud = approvalUseCase.review(rel, "PASS", "法人审核通过", "LEGAL_AUDIT", "AT14-LP1");
        assertEquals("LEGAL_REVIEW", lAud.get("processNode"));
        ApprovalQualification q2 = approvalFacade.evaluateQualification(rel);
        assertTrue(q2.qualified());
        assertEquals("LEGAL_AUDIT", q2.qualifiedNode());

        login("east_reviewer");
        Map<String, Object> lRev = approvalUseCase.review(rel, "PASS", "法人复核办结", "LEGAL_REVIEW", "AT14-LP2");
        assertEquals("COMPLETED", lRev.get("processNode"));
        assertTrue(approvalFacade.evaluateQualification(rel).qualified());
    }

    // 覆盖规则：A08 / AT15
    @Test
    void multiBlockSubmitHonorsValidationSwitchAndBlocksStaleValidationAfterEdit() {
        Map<String, Object> blkA = dimBlock("BLK_A", "A块", "amtA");
        Map<String, Object> blkB = dimBlock("BLK_B", "B块", "amtB");
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "APPR_AT15", "tmplName", "多块提报校验开关测试", "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", List.of(blkA, blkB)
        ));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-AT15");
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "APPR_AT15", "AT15资料", "", verGid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long rel = findRelUnitGid("APPR_AT15", "ORG_EAST");

        // 1. 仅填完 A 块、B 块必填留空：关闭提报校验时允许直接提报
        login("east_filler");
        saveBlockUseCase.saveBlockData(rel, "BLK_A", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amtA", "100")))
        ));
        assertEquals("MGMT_AUDIT", approvalUseCase.submit(rel, "MANAGEMENT", null, "AT15-OFF-OK").get("processNode"));

        // 2. 撤回回到 DRAFT，开启提报强校验
        assertEquals("DRAFT", approvalUseCase.withdraw(rel, "AT15-WDR").get("processNode"));
        login("admin");
        bindingUseCase.updateBindingConfig(bindingGid, null, true);

        // 3. 开启强校验后，未校验直接提报 -> 阻断；执行校验因 B 块必填缺失不通过 -> 仍阻断
        login("east_filler");
        BizException unvalidatedEx = assertThrows(BizException.class,
                () -> approvalUseCase.submit(rel, "MANAGEMENT", null, "AT15-ON-UNVAL"));
        assertEquals("VALIDATION_ERROR", unvalidatedEx.getCode());

        Map<String, Object> failVal = calcFacade.executeValidate(rel, "TASK_PERIOD");
        assertEquals(false, failVal.get("passed"));
        BizException failedValEx = assertThrows(BizException.class,
                () -> approvalUseCase.submit(rel, "MANAGEMENT", null, "AT15-ON-FAIL"));
        assertEquals("VALIDATION_ERROR", failedValEx.getCode());

        // 4. 补齐 B 块必填并校验通过 -> 校验后又改 A 块（DATA_REV 变化）必须重新校验，不可用旧校验绕过
        saveBlockUseCase.saveBlockData(rel, "BLK_B", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amtB", "50")))
        ));
        assertEquals(true, calcFacade.executeValidate(rel, "TASK_PERIOD").get("passed"));

        saveBlockUseCase.saveBlockData(rel, "BLK_A", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amtA", "105")))
        ));
        BizException staleValEx = assertThrows(BizException.class,
                () -> approvalUseCase.submit(rel, "MANAGEMENT", null, "AT15-ON-STALE"));
        assertEquals("VALIDATION_ERROR", staleValEx.getCode());

        // 5. 重新校验通过后，提报成功
        assertEquals(true, calcFacade.executeValidate(rel, "TASK_PERIOD").get("passed"));
        assertEquals("MGMT_AUDIT", approvalUseCase.submit(rel, "MANAGEMENT", null, "AT15-ON-OK").get("processNode"));
    }

    // 覆盖规则：A13 / Q15
    @Test
    @SuppressWarnings("unchecked")
    void batchSubmitAndBatchReviewDeduplicateIdsAndIsolateFailuresPerMaterial() {
        createSingleBlockMaterial("APPR_BATCH", false, List.of("ORG_EAST", "ORG_NORTH"));
        long eastRel = findRelUnitGid("APPR_BATCH", "ORG_EAST");
        long northRel = findRelUnitGid("APPR_BATCH", "ORG_NORTH");

        // 仅华东已填数，华北为空表未声明无业务
        saveBlockUseCase.saveBlockData(eastRel, "BLK_A", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amt", "300")))
        ));

        // 1. 批量提报（含重复 ID）：去重后 total=2，华东成功进入 MGMT_AUDIT，华北失败留在 DRAFT
        var batchSub = approvalController.batchSubmit(new ApprovalController.BatchSubmitRequest(
                List.of(eastRel, eastRel, northRel), "MANAGEMENT")).getData();
        assertEquals(2, batchSub.total());
        assertEquals(1, batchSub.successCount());
        assertEquals(1, batchSub.failCount());
        assertEquals("MGMT_AUDIT", workspaceQuery.getMaterialDetail(eastRel, "BLK_A", "TASK_PERIOD", 1, 10).get("processNode"));
        assertEquals("DRAFT", workspaceQuery.getMaterialDetail(northRel, "BLK_A", "TASK_PERIOD", 1, 10).get("processNode"));

        // 2. 批量审核（PASS）：华东成功推进至 MGMT_REVIEW，华北因处于 DRAFT 报 NODE_READONLY 且不回滚华东
        var batchRev = approvalController.batchReview(new ApprovalController.BatchReviewRequest(
                List.of(eastRel, northRel), "PASS", "批量管理初审")).getData();
        assertEquals(2, batchRev.total());
        List<Map<String, Object>> succeeded = (List<Map<String, Object>>) batchRev.succeeded();
        List<Map<String, Object>> failed = (List<Map<String, Object>>) batchRev.failed();
        assertEquals(1, succeeded.size());
        assertEquals("MGMT_REVIEW", succeeded.get(0).get("processNode"));
        assertEquals(1, failed.size());
        assertEquals(northRel, ((Number) failed.get(0).get("relUnitGid")).longValue());
        assertEquals("NODE_READONLY", failed.get(0).get("code"));
        assertEquals("MGMT_REVIEW", workspaceQuery.getMaterialDetail(eastRel, "BLK_A", "TASK_PERIOD", 1, 10).get("processNode"));
    }

    // 覆盖规则：三岗互斥 —— 复核节点比对本轮全部提报人与审核人，而非只比最近一条
    @Test
    void legalReviewRejectsAnyoneWhoAuditedAnySegmentOfSameRound() {
        long rel = createSingleBlockMaterial("APPR_EXCL", false, List.of("ORG_EAST"));

        // X=admin 审管理段 -> D=east_filler 提法人口径 -> Y=east_reviewer 审法人段
        login("east_filler");
        saveBlockUseCase.saveBlockData(rel, "BLK_A", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amt", "100")))
        ));
        approvalUseCase.submit(rel, "MANAGEMENT", null, "EXCL-S1");
        login("admin");
        approvalUseCase.review(rel, "PASS", "管理初审通过", "MGMT_AUDIT", "EXCL-P1");
        login("east_reviewer");
        approvalUseCase.review(rel, "PASS", "管理复核通过", "MGMT_REVIEW", "EXCL-P2");
        login("east_filler");
        approvalUseCase.submit(rel, "LEGAL", null, "EXCL-S2");
        // 需求口径：审核节点不比对提报人（填报与审核可兼任），本人提报后可直接审核
        approvalUseCase.review(rel, "PASS", "法人审核通过", "LEGAL_AUDIT", "EXCL-P3");

        // X 再复核法人段：本轮已有其管理段审核记录，必须拒绝（旧实现只比最近一条 PASS，会误放行）
        login("admin");
        BizException excluded = assertThrows(BizException.class,
                () -> approvalUseCase.review(rel, "PASS", "法人复核办结", "LEGAL_REVIEW", "EXCL-P4"));
        assertEquals("FORBIDDEN", excluded.getCode());
        assertTrue(excluded.getMessage().contains("互斥"), excluded.getMessage());

        // 未参与本轮任何提报/审核的人可以正常完成复核
        login("hq_reviewer");
        assertEquals("COMPLETED", approvalUseCase.review(rel, "PASS", "法人复核办结", "LEGAL_REVIEW", "EXCL-P5").get("processNode"));
    }

    // 覆盖规则：FIX-W1-01 —— 标准三岗（1填报+1审核+1复核）管理段与法人段全程无死锁办结
    @Test
    void standardThreeRolesCanCompleteMgmtAndLegalWithoutDeadlock() {
        long rel = createSingleBlockMaterial("APPR_THREE_ROLE", false, List.of("ORG_EAST"));

        // 角色分工：填报员 A=east_filler，审核员 B=admin，复核员 C=east_reviewer
        login("east_filler");
        saveBlockUseCase.saveBlockData(rel, "BLK_A", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amt", "500")))
        ));
        assertEquals("MGMT_AUDIT", approvalUseCase.submit(rel, "MANAGEMENT", null, "3R-SUB-1").get("processNode"));

        login("admin");
        assertEquals("MGMT_REVIEW", approvalUseCase.review(rel, "PASS", "管理初审通过", "MGMT_AUDIT", "3R-PASS-1").get("processNode"));

        login("east_reviewer");
        assertEquals("LEGAL_FILL", approvalUseCase.review(rel, "PASS", "管理复核通过", "MGMT_REVIEW", "3R-PASS-2").get("processNode"));

        login("east_filler");
        assertEquals("LEGAL_AUDIT", approvalUseCase.submit(rel, "LEGAL", null, "3R-SUB-2").get("processNode"));

        login("admin");
        assertEquals("LEGAL_REVIEW", approvalUseCase.review(rel, "PASS", "法人初审通过", "LEGAL_AUDIT", "3R-PASS-3").get("processNode"));

        // 审核员 B 仍不能代复核；复核员 C 仅在 MGMT_REVIEW 复核过，不与自身互斥，应正常办结
        BizException auditorBlocked = assertThrows(BizException.class,
                () -> approvalUseCase.review(rel, "PASS", "越岗复核", "LEGAL_REVIEW", "3R-DENY-B"));
        assertEquals("FORBIDDEN", auditorBlocked.getCode());

        login("east_reviewer");
        assertEquals("COMPLETED", approvalUseCase.review(rel, "PASS", "法人复核办结", "LEGAL_REVIEW", "3R-PASS-4").get("processNode"));
    }

    private Map<String, Object> dimBlock(String blockKey, String blockName, String amtFieldCode) {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", blockKey);
        block.put("blockName", blockName);
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", blockKey + "_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", blockKey + "_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", blockKey + "_AMT", "fieldCode", amtFieldCode, "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true, "required", true)
        ));
        block.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "成本项")));
        return block;
    }

    @SuppressWarnings("unchecked")
    private long createSingleBlockMaterial(String code, boolean requireValidation, List<String> compIds) {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_A");
        block.put("blockName", "主指标块");
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true, "required", true)
        ));
        block.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "管输成本")));

        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code,
                "tmplName", "审批边界测试_" + code,
                "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"),
                "blocks", List.of(block)
        ));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        bindingUseCase.registerNewMaterial(1001L, code, "审批资料_" + code, "", verGid, compIds, requireValidation);

        return findRelUnitGid(code, compIds.get(0));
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
}
