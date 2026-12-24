package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.task.application.DataVersionUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.module.approval.application.ApprovalUseCase;
import com.pipeline.report.module.approval.application.ReopenMaterialUseCase;
import com.pipeline.report.module.approval.domain.ApprovalStateMachine;
import com.pipeline.report.module.approval.domain.QualificationEvaluator;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.approval.web.ApprovalController;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 审批状态机、取数资格域、已办结重开豁免冻结与提报持锁并发复验接缝测试（T13）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_approval_sm;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@ActiveProfiles("local")
class ApprovalStateMachineSeamTest {

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private DataVersionUseCase dataVersionUseCase;
    @Autowired private FillDataFacade fillDataFacade;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private ApprovalUseCase approvalUseCase;
    @Autowired private ReopenMaterialUseCase reopenMaterialUseCase;
    @Autowired private ApprovalFacade approvalFacade;
    @Autowired private ApprovalController approvalController;
    @Autowired private WriteGuardService writeGuard;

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

    @Test
    void stateMachineCoversAllNodeTransitionsAndWritableNodes() {
        assertEquals(Set.of("DRAFT", "MGMT_FILL", "LEGAL_FILL"), ApprovalStateMachine.WRITABLE_NODES);
        for (String node : ApprovalStateMachine.ALL_NODES) {
            assertTrue(ApprovalStateMachine.isValidNode(node));
            assertEquals(Set.of("DRAFT", "MGMT_FILL", "LEGAL_FILL").contains(node),
                    ApprovalStateMachine.isWritableNode(node));
        }
        assertFalse(ApprovalStateMachine.isValidNode("UNKNOWN_NODE"));

        // 1. 管理口径首提与完整主链路：DRAFT -> MGMT_AUDIT -> MGMT_REVIEW -> LEGAL_FILL -> LEGAL_AUDIT -> LEGAL_REVIEW -> COMPLETED
        var s1 = ApprovalStateMachine.resolveSubmitTransition("DRAFT", "MANAGEMENT", null);
        assertEquals("MANAGEMENT", s1.effectiveBasis());
        assertEquals("MGMT_AUDIT", s1.toNode());

        var r1 = ApprovalStateMachine.resolveReviewTransition("MGMT_AUDIT", "PASS", "初审通过", "MGMT_AUDIT");
        assertEquals("MGMT_REVIEW", r1.toNode());
        assertEquals("OPEN", r1.nextRoundState());
        assertFalse(r1.auditedSummary());
        assertFalse(r1.invalidatesRound());

        var r2 = ApprovalStateMachine.resolveReviewTransition("MGMT_REVIEW", "PASS", "复核通过", "MGMT_REVIEW");
        assertEquals("LEGAL_FILL", r2.toNode());
        assertEquals("OPEN", r2.nextRoundState());
        assertTrue(r2.auditedSummary());

        var s2 = ApprovalStateMachine.resolveSubmitTransition("LEGAL_FILL", "LEGAL", "MANAGEMENT");
        assertEquals("MANAGEMENT", s2.effectiveBasis());
        assertEquals("LEGAL_AUDIT", s2.toNode());

        var r3 = ApprovalStateMachine.resolveReviewTransition("LEGAL_AUDIT", "PASS", "法人初审通过", "LEGAL_AUDIT");
        assertEquals("LEGAL_REVIEW", r3.toNode());
        assertEquals("OPEN", r3.nextRoundState());
        assertTrue(r3.auditedSummary());

        var r4 = ApprovalStateMachine.resolveReviewTransition("LEGAL_REVIEW", "PASS", "法人复核办结", "LEGAL_REVIEW");
        assertEquals("COMPLETED", r4.toNode());
        assertEquals("CLOSED", r4.nextRoundState());
        assertTrue(r4.auditedSummary());

        // 2. 法人口径直提：DRAFT -> LEGAL_AUDIT
        var sLegal = ApprovalStateMachine.resolveSubmitTransition("DRAFT", "LEGAL", null);
        assertEquals("LEGAL", sLegal.effectiveBasis());
        assertEquals("LEGAL_AUDIT", sLegal.toNode());

        // 3. 退回：管理段退回 MGMT_FILL，法人段退回 LEGAL_FILL，且均标记失效旧轮次
        var retMgmt = ApprovalStateMachine.resolveReviewTransition("MGMT_REVIEW", "RETURN", "口径不一致", "MGMT_REVIEW");
        assertEquals("MGMT_FILL", retMgmt.toNode());
        assertTrue(retMgmt.invalidatesRound());
        assertEquals("INVALIDATED", retMgmt.nextRoundState());

        var retLegal = ApprovalStateMachine.resolveReviewTransition("LEGAL_AUDIT", "RETURN", "缺附件", "LEGAL_AUDIT");
        assertEquals("LEGAL_FILL", retLegal.toNode());
        assertTrue(retLegal.invalidatesRound());

        // 退回空原因、非法节点、预期节点冲突均拦截
        assertEquals("VALIDATION_ERROR", assertThrows(BizException.class,
                () -> ApprovalStateMachine.resolveReviewTransition("MGMT_AUDIT", "RETURN", "  ", "MGMT_AUDIT")).getCode());
        assertEquals("REV_CONFLICT", assertThrows(BizException.class,
                () -> ApprovalStateMachine.resolveReviewTransition("MGMT_AUDIT", "PASS", "ok", "LEGAL_AUDIT")).getCode());
        assertEquals("NODE_READONLY", assertThrows(BizException.class,
                () -> ApprovalStateMachine.resolveSubmitTransition("MGMT_AUDIT", "MANAGEMENT", "MANAGEMENT")).getCode());
        assertEquals("NODE_READONLY", assertThrows(BizException.class,
                () -> ApprovalStateMachine.resolveReviewTransition("DRAFT", "PASS", "ok", "DRAFT")).getCode());

        // 4. 撤回与重开规则
        var wDraft = ApprovalStateMachine.resolveWithdrawTransition("MGMT_AUDIT", 1, "MANAGEMENT", false, false);
        assertEquals("DRAFT", wDraft.toNode());
        assertNull(wDraft.nextReportBasis());

        var wMgmtFill = ApprovalStateMachine.resolveWithdrawTransition("MGMT_AUDIT", 2, "MANAGEMENT", false, false);
        assertEquals("MGMT_FILL", wMgmtFill.toNode());
        assertEquals("MANAGEMENT", wMgmtFill.nextReportBasis());

        var wLegalFill = ApprovalStateMachine.resolveWithdrawTransition("LEGAL_AUDIT", 1, "MANAGEMENT", true, true);
        assertEquals("LEGAL_FILL", wLegalFill.toNode());
        assertEquals("MANAGEMENT", wLegalFill.nextReportBasis());

        assertEquals("NODE_READONLY", assertThrows(BizException.class,
                () -> ApprovalStateMachine.resolveWithdrawTransition("MGMT_REVIEW", 1, "MANAGEMENT", false, false)).getCode());

        assertEquals("口径核减", ApprovalStateMachine.validateReopenTransition("COMPLETED", false, " 口径核减 "));
        assertEquals("VALIDATION_ERROR", assertThrows(BizException.class,
                () -> ApprovalStateMachine.validateReopenTransition("COMPLETED", false, "  ")).getCode());
        assertEquals("FORBIDDEN", assertThrows(BizException.class,
                () -> ApprovalStateMachine.validateReopenTransition("COMPLETED", true, "重开")).getCode());
        assertEquals("VALIDATION_ERROR", assertThrows(BizException.class,
                () -> ApprovalStateMachine.validateReopenTransition("MGMT_AUDIT", false, "重开")).getCode());
    }

    @Test
    void threeRoleExclusionAllowsFillerAsAuditorAndBlocksSubmitterOrAuditorFromReview() {
        Set<String> roundActors = Set.of("east_filler", "east_auditor");

        // 填报与初审可兼任：east_filler 在本轮提报过，仍可执行 MGMT_AUDIT / LEGAL_AUDIT（前提具备 AUDITOR/ADMIN 角色）
        assertFalse(ApprovalStateMachine.isParticipantExcludedFromReview("MGMT_AUDIT", "east_filler", roundActors));
        assertFalse(ApprovalStateMachine.isParticipantExcludedFromReview("LEGAL_AUDIT", "east_filler", roundActors));
        assertDoesNotThrow(() -> ApprovalStateMachine.validateThreeRoleExclusion(
                "MGMT_AUDIT", "east_filler", Set.of("FILLER", "AUDITOR"), roundActors));

        // 复核排除本轮全部提报人与通过审核人
        assertTrue(ApprovalStateMachine.isParticipantExcludedFromReview("MGMT_REVIEW", "east_filler", roundActors));
        assertTrue(ApprovalStateMachine.isParticipantExcludedFromReview("LEGAL_REVIEW", "east_auditor", roundActors));
        assertEquals("FORBIDDEN", assertThrows(BizException.class, () -> ApprovalStateMachine.validateThreeRoleExclusion(
                "LEGAL_REVIEW", "east_auditor", Set.of("AUDITOR", "REVIEWER"), roundActors)).getCode());

        // 独立复核人未出现在提报/审核集中，允许执行复核（含连续管理复核与法人复核）
        assertFalse(ApprovalStateMachine.isParticipantExcludedFromReview("LEGAL_REVIEW", "east_reviewer", roundActors));
        assertDoesNotThrow(() -> ApprovalStateMachine.validateThreeRoleExclusion(
                "LEGAL_REVIEW", "east_reviewer", Set.of("REVIEWER"), roundActors));

        // 仅统计 SUBMIT 与 MGMT_AUDIT/LEGAL_AUDIT 的 PASS，不含 MGMT_REVIEW 的 PASS
        assertTrue(ApprovalStateMachine.countsTowardReviewExclusion("SUBMIT", "DRAFT"));
        assertTrue(ApprovalStateMachine.countsTowardReviewExclusion("PASS", "MGMT_AUDIT"));
        assertTrue(ApprovalStateMachine.countsTowardReviewExclusion("PASS", "LEGAL_AUDIT"));
        assertFalse(ApprovalStateMachine.countsTowardReviewExclusion("PASS", "MGMT_REVIEW"));
    }

    @Test
    void qualificationEvaluatorEnforcesPassSnapshotIncompleteBlockAndInvalidatedBarrier() {
        var passSnap = new QualificationEvaluator.PassActionSnapshot(9001L, "MGMT_REVIEW", 10L, 1, 2, "NORMAL");

        // 正常匹配：有资格
        var ok = QualificationEvaluator.evaluate(
                new QualificationEvaluator.QualificationInput(100L, "OPEN", "LEGAL_FILL", 10L, 1, 2, "NORMAL", Map.of()),
                passSnap);
        assertTrue(ok.qualified());
        assertEquals(9001L, ok.passActionGid());
        assertEquals("MGMT_REVIEW", ok.qualifiedNode());

        // 撤回至 LEGAL_FILL 但未改数（dataRev 与 businessState 一致）：恢复/保留资格
        var withdrawnUnedited = QualificationEvaluator.evaluate(
                new QualificationEvaluator.QualificationInput(100L, "OPEN", "LEGAL_FILL", 10L, 1, 2, "NORMAL", Map.of()),
                passSnap);
        assertTrue(withdrawnUnedited.qualified());

        // F01 退回持久失效屏障：INVALIDATED 轮次即使存在历史 PASS 也绝对无资格
        var invalidated = QualificationEvaluator.evaluate(
                new QualificationEvaluator.QualificationInput(100L, "INVALIDATED", "MGMT_FILL", 10L, 1, 2, "NORMAL", Map.of()),
                passSnap);
        assertFalse(invalidated.qualified());
        assertTrue(invalidated.reason().contains("已失效"));

        // 不完整汇总草稿拒止资格
        var incomplete = QualificationEvaluator.evaluate(
                new QualificationEvaluator.QualificationInput(100L, "OPEN", "LEGAL_FILL", 10L, 1, 2, "NORMAL",
                        Map.of("BLK_A", Map.of("completeness", "INCOMPLETE"))),
                passSnap);
        assertFalse(incomplete.qualified());
        assertTrue(incomplete.reason().contains("不完整"));

        // 改数或变更无业务声明导致资格失效
        var edited = QualificationEvaluator.evaluate(
                new QualificationEvaluator.QualificationInput(100L, "OPEN", "LEGAL_FILL", 10L, 1, 3, "NORMAL", Map.of()),
                passSnap);
        assertFalse(edited.qualified());

        var bizChanged = QualificationEvaluator.evaluate(
                new QualificationEvaluator.QualificationInput(100L, "OPEN", "LEGAL_FILL", 10L, 1, 2, "NO_BUSINESS", Map.of()),
                passSnap);
        assertFalse(bizChanged.qualified());

        // 模板或绑定版本变更导致资格失效
        var migrated = QualificationEvaluator.evaluate(
                new QualificationEvaluator.QualificationInput(100L, "OPEN", "LEGAL_FILL", 11L, 2, 2, "NORMAL", Map.of()),
                passSnap);
        assertFalse(migrated.qualified());
        assertTrue(migrated.reason().contains("绑定版本"));

        // 无 PASS 动作时按当前节点返回精确原因
        var noPass = QualificationEvaluator.evaluate(
                new QualificationEvaluator.QualificationInput(100L, "OPEN", "MGMT_AUDIT", 10L, 1, 2, "NORMAL", Map.of()),
                null);
        assertFalse(noPass.qualified());
        assertTrue(noPass.reason().contains("管理审核中"));
    }

    @Test
    void reopenCompletedOverridesVersionFreezeInvalidatesRoundAndRejectsNonCompleted() {
        long rel = createDetailMaterial("SM_REOPEN");

        // 1. 填报并直提法人口径办结
        login("east_filler");
        saveBlockUseCase.saveBlockData(rel, "D", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("recordKey", "R1", "values", Map.of("name", "初始明细")))
        ));
        approvalController.submit(rel, new ApprovalController.SubmitRequest("LEGAL", null, "SM-REOPEN-SUB"));
        approvalController.review(rel, new ApprovalController.ReviewRequest("PASS", "法人初审通过", "LEGAL_AUDIT", null));

        // 非 COMPLETED 节点拒绝重开
        login("admin");
        BizException notCompleted = assertThrows(BizException.class,
                () -> reopenMaterialUseCase.reopenCompleted(rel, "未办结尝试重开"));
        assertEquals("VALIDATION_ERROR", notCompleted.getCode());

        login("east_reviewer");
        approvalController.review(rel, new ApprovalController.ReviewRequest("PASS", "法人复核办结", "LEGAL_REVIEW", null));
        assertTrue(approvalFacade.evaluateQualification(rel).qualified());

        // 2. 整版本冻结下执行已办结重开：自动附带 FREEZE_OVERRIDE=true、退回 DRAFT、原资格失效、可立即改数
        login("admin");
        dataVersionUseCase.setVersionFreeze(2001L, true);
        try {
            var reopened = approvalController.reopen(rel, new ApprovalController.ReopenRequest("T13重开核减")).getData();
            assertEquals("DRAFT", reopened.processNode());
            assertEquals(true, reopened.freezeOverride());
            assertEquals(false, reopened.effectiveFrozen());
            assertFalse(approvalFacade.evaluateQualification(rel).qualified());

            List<Map<String, Object>> history = approvalController.approvalHistory(rel).getData();
            assertTrue(history.stream().anyMatch(h -> "REOPEN_RESET".equals(h.get("actionType"))));

            // 整版本仍冻结时，本表因 freezeOverride=true 可继续修改保存
            Map<String, Object> saved = saveBlockUseCase.saveBlockData(rel, "D", Map.of(
                    "periodKey", "TASK_PERIOD",
                    "rows", List.of(Map.of("recordKey", "R1", "values", Map.of("name", "重开后修订")))
            ));
            assertTrue(Boolean.TRUE.equals(saved.get("changed")));
        } finally {
            dataVersionUseCase.setVersionFreeze(2001L, false);
        }
    }

    @Test
    void submitReverifiesHasAnyBusinessDataUnderInstanceLockAgainstConcurrentDelete() throws Exception {
        long rel = createDetailMaterial("SM_CONCURRENT_DATA");
        saveBlockUseCase.saveBlockData(rel, "D", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("recordKey", "ONLY_ROW", "values", Map.of("name", "唯一记录")))
        ));
        assertTrue(fillDataFacade.hasAnyBusinessData(rel));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        try {
            Future<String> deleteOutcome = pool.submit(() -> {
                login("admin");
                try {
                    barrier.await(10, TimeUnit.SECONDS);
                    saveBlockUseCase.saveBlockData(rel, "D", Map.of(
                            "periodKey", "TASK_PERIOD",
                            "deleteRecordKeys", List.of("ONLY_ROW")
                    ));
                    return "DELETED";
                } catch (BizException ex) {
                    return ex.getCode();
                } finally {
                    UserContext.clear();
                }
            });
            Future<String> submitOutcome = pool.submit(() -> {
                login("admin");
                try {
                    barrier.await(10, TimeUnit.SECONDS);
                    approvalUseCase.submit(rel, "MANAGEMENT", null, "SM-CONC-SUB");
                    return "SUBMITTED";
                } catch (BizException ex) {
                    return ex.getCode();
                } finally {
                    UserContext.clear();
                }
            });

            String delRes = deleteOutcome.get(15, TimeUnit.SECONDS);
            String subRes = submitOutcome.get(15, TimeUnit.SECONDS);
            var finalSnap = writeGuard.loadFreshSnapshot(rel);
            boolean finalHasData = fillDataFacade.hasAnyBusinessData(rel);

            // 合法串行等价不变式：绝不允许“空表且未声明无业务却进入 MGMT_AUDIT”
            if ("SUBMITTED".equals(subRes)) {
                assertEquals("MGMT_AUDIT", finalSnap.processNode());
                assertTrue(finalHasData, "已提报的 NORMAL 资料必须仍有业务数据");
                assertEquals("NODE_READONLY", delRes);
            } else {
                assertEquals("DELETED", delRes);
                assertFalse(finalHasData);
                assertEquals("DRAFT", finalSnap.processNode());
                assertTrue(Set.of("VALIDATION_ERROR", "REV_CONFLICT").contains(subRes),
                        "先删空数据后滞后提报必须被无数据校验或修订冲突拦截，实得: " + subRes);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @SuppressWarnings("unchecked")
    private long createDetailMaterial(String code) {
        Map<String, Object> block = Map.of(
                "blockKey", "D", "blockName", "明细块", "tableType", "DETAIL", "storageMode", "DTL_JSON",
                "fields", List.of(Map.of("fieldKey", "F1", "fieldCode", "name", "fieldName", "名称",
                        "dataType", "TEXT", "visible", true, "editable", true))
        );
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code, "tmplName", "状态机接缝测试_" + code, "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", List.of(block)));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        bindingUseCase.registerNewMaterial(1001L, code, "状态机测试_" + code, "", verGid, List.of("ORG_EAST"), false);

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> code.equals(item.get("costMonitorId")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }
}
