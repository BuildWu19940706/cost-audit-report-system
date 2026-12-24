package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.aggregate.application.AggregateResults;
import com.pipeline.report.module.aggregate.application.ExecuteAggregateUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.approval.application.ApprovalUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.module.calc.facade.CalcFacade;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.kernel.guard.WriteGuardService;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.mockito.Mockito.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:agg_g4;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
class AggregateAtomicRollbackG4Test {

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private ApprovalFacade approvalFacade;
    @Autowired private ApprovalUseCase approvalUseCase;
    @Autowired private ExecuteAggregateUseCase executeAggregateUseCase;
    @Autowired private JdbcTemplate jdbcTemplate;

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

    @SpyBean private CalcFacade calc;
    @SpyBean private FillInstanceFacade instances;
    @SpyBean private OrgPort organizations;
    @Autowired private ApprovalFacade qualifications;
    @Autowired private WriteGuardService guard;
    @Autowired private TransactionTemplate transactions;

    @Test
    void callerTransactionIsSuspendedForOrganizationLookup() {
        long hq = fixture("G4_OUTER").get("ORG_HQ");
        var before = guard.loadFreshSnapshot(hq);
        doAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return call.callRealMethod();
        }).when(organizations).detectAncestorDescendantConflicts(anyList());
        transactions.executeWithoutResult(status -> {
            AggregateResults.asMap(executeAggregateUseCase.executeAggregate(hq, "BLK_DIM", "TASK_PERIOD", List.of("ORG_EAST"), false, "G4-OUTER"));
            assertTrue(guard.loadFreshSnapshot(hq).dataRev() > before.dataRev());
            status.setRollbackOnly();
        });
        assertEquals(before, guard.loadFreshSnapshot(hq));
    }

    // @feature aggregate @rule AT46
    @Test
    void failedRecalculationRollsBackRowsRevisionStateAndLineage() {
        var ids = fixture("G4_ROLLBACK");
        long hq = ids.get("ORG_HQ");
        long east = ids.get("ORG_EAST");
        save(hq, "17");
        var before = guard.loadFreshSnapshot(hq);
        var rows = loadBlockRows(hq, "BLK_DIM");
        var targetQualification = qualifications.evaluateQualification(hq);
        var sourceQualification = qualifications.evaluateQualification(east);
        assertTrue(sourceQualification.qualified());
        var treeTransactions = new ArrayList<Boolean>();
        doAnswer(call -> {
            treeTransactions.add(TransactionSynchronizationManager.isActualTransactionActive());
            return call.callRealMethod();
        }).when(organizations).detectAncestorDescendantConflicts(anyList());
        var failure = new IllegalStateException("联动重算故障");
        doAnswer(call -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            call.callRealMethod();
            var during = guard.loadFreshSnapshot(hq);
            assertTrue(during.dataRev() > before.dataRev());
            var calculated = loadBlockRows(hq, "BLK_DIM");
            assertEquals(2, calculated.size());
            for (var row : calculated) {
                assertEquals("120", ((Map<?, ?>) row.get("values")).get("costAmt"));
            }
            assertTrue(during.blockStateJson().contains("lastAggExecGid"));
            assertEquals(1, sources());
            throw failure;
        }).when(calc).executeCalculateInLockedTx(eq(hq), eq("BLK_DIM"), anyString(),
                eq("RECALCULATE"), eq(false), nullable(Integer.class));

        assertSame(failure, assertThrows(IllegalStateException.class, () -> AggregateResults.asMap(executeAggregateUseCase.executeAggregate(
                hq, "BLK_DIM", "TASK_PERIOD", List.of("ORG_EAST"), false, "G4-FAIL"))));
        assertEquals(rows, loadBlockRows(hq, "BLK_DIM"));
        assertEquals(before, guard.loadFreshSnapshot(hq));
        assertEquals(targetQualification, qualifications.evaluateQualification(hq));
        assertEquals(sourceQualification, qualifications.evaluateQualification(east));
        assertEquals(0, sources());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM OOS_PC_RPT_EXECUTION WHERE REQUEST_ID='G4-FAIL'", Integer.class));
        assertFalse(treeTransactions.isEmpty());
        assertFalse(treeTransactions.contains(true), "组织树预检应在事务外");
    }

    // @feature aggregate @rule AT12
    @Test
    void incompleteDraftCannotBeSubmittedAndReplayDoesNotDuplicateLineage() {
        var ids = fixture("G4_INCOMPLETE");
        long hq = ids.get("ORG_HQ");
        var selected = List.of("ORG_EAST", "ORG_NORTH");
        var result = AggregateResults.asMap(executeAggregateUseCase.executeAggregate(hq, "BLK_DIM", "TASK_PERIOD", selected, true, "G4-INC"));
        assertEquals(false, result.get("complete"));
        var snapshot = guard.loadFreshSnapshot(hq);
        var state = (Map<?, ?>) snapshot.blockState().get("BLK_DIM");
        assertEquals("INCOMPLETE", state.get("completeness"));
        assertEquals(result.get("execGid").toString(), state.get("lastAggExecGid"));
        assertEquals(false, state.get("dependencyStale"));
        assertEquals(1, ((List<?>) state.get("missingSources")).size());
        var replay = AggregateResults.asMap(executeAggregateUseCase.executeAggregate(hq, "BLK_DIM", "TASK_PERIOD", selected, true, "G4-INC"));
        assertEquals(true, replay.get("idempotent"));
        assertEquals(result.get("execGid"), replay.get("execGid"));
        assertEquals(snapshot, guard.loadFreshSnapshot(hq));
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM OOS_PC_RPT_EXEC_SOURCE WHERE EXEC_GID=?", Integer.class, result.get("execGid")));
        var ex = assertThrows(BizException.class, () -> approvalUseCase.submit(hq, "MANAGEMENT", null, "G4-SUB"));
        assertEquals("SOURCE_INCOMPLETE", ex.getCode());
    }

    // @feature aggregate @rule AT12
    @Test
    void revisionChangeEvenOnMissingSourceRejectsStalePlan() {
        var ids = fixture("G4_REV");
        long hq = ids.get("ORG_HQ");
        var before = guard.loadFreshSnapshot(hq);
        beforeLocks(() -> save(ids.get("ORG_NORTH"), "9"));
        var ex = assertThrows(BizException.class, () -> AggregateResults.asMap(executeAggregateUseCase.executeAggregate(hq, "BLK_DIM",
                "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), true, "G4-STALE")));
        assertEquals("REV_CONFLICT", ex.getCode());
        assertEquals(before, guard.loadFreshSnapshot(hq));
    }

    // @feature aggregate @rule AT12
    @Test
    void newlyQualifiedSourceIsIncludedEvenWhenRevisionDoesNotChange() {
        var ids = fixture("G4_PASS");
        long north = ids.get("ORG_NORTH");
        save(north, "9");
        int rev = guard.loadFreshSnapshot(north).dataRev();
        assertFalse(qualifications.evaluateQualification(north).qualified());
        beforeLocks(() -> qualifyByMgmtReview(north, "north_filler", "north_reviewer", "G4-N"));
        var result = AggregateResults.asMap(executeAggregateUseCase.executeAggregate(ids.get("ORG_HQ"), "BLK_DIM", "TASK_PERIOD",
                List.of("ORG_EAST", "ORG_NORTH"), false, "G4-LATEST"));
        assertEquals(rev, guard.loadFreshSnapshot(north).dataRev());
        assertEquals(2, result.get("includedCount"));
        assertEquals(true, result.get("complete"));
    }

    /** 在第一次批量加锁前插入真实的保存或审批提交。 */
    private void beforeLocks(Runnable change) {
        doAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            change.run();
            return call.callRealMethod();
        }).when(instances).withLockedInstances(anyCollection(), argThat(p -> "AGGREGATE_EXEC".equals(p.menuCode())), any());
    }

    private int sources() {
        return jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM OOS_PC_RPT_EXEC_SOURCE s JOIN OOS_PC_RPT_EXECUTION e ON s.EXEC_GID=e.EXEC_GID
                WHERE e.REQUEST_ID='G4-FAIL'
                """, Integer.class);
    }

    private void save(long id, String amount) {
        saveBlockUseCase.saveBlockData(id, "BLK_DIM", Map.of("periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_BASE", "values", Map.of("costAmt", amount)))));
    }

    private Map<String, Long> fixture(String code) {
        Map<String, Object> dimBlock = new LinkedHashMap<>();
        dimBlock.put("blockKey", "BLK_DIM");
        dimBlock.put("blockName", "成本汇总块");
        dimBlock.put("tableType", "DIMENSION");
        dimBlock.put("storageMode", "DIM_JSON");
        // 模拟前端设计器存入 fieldKey（FK_AMT）而非 fieldCode（costAmt）
        dimBlock.put("unitAggregation", Map.of("enabled", true, "fields", List.of("FK_AMT")));
        dimBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "costAmt", "fieldName", "成本金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        dimBlock.put("items", List.of(
                Map.of("itemKey", "IK_BASE", "itemCode", "01", "itemName", "运维成本"),
                Map.of("itemKey", "IK_TOTAL", "itemCode", "99", "itemName", "成本合计")
        ));
        // 仅 IK_TOTAL 行配置 RECALCULATE 规则，同列 IK_BASE 基础行必须正常参与汇总求和
        dimBlock.put("rules", List.of(Map.of(
                "ruleKey", "R_TOT",
                "ruleName", "合计重算",
                "rulePurpose", "CALC",
                "aggPhase", "RECALCULATE",
                "target", Map.of("fieldKey", "FK_AMT", "fieldCode", "costAmt", "itemKey", "IK_TOTAL"),
                "expression", Map.of(
                        "type", "EXPR_TEXT",
                        "text", "V1",
                        "sources", List.of(Map.of(
                                "alias", "V1", "sourceKind", "RECORD_SET", "fieldCode", "costAmt",
                                "aggMode", "SUM", "itemKeys", List.of("IK_BASE")
                        ))
                ),
                "config", Map.of("scale", 2)
        )));

        var ids = createAndBind(code, List.of(dimBlock), List.of("ORG_HQ", "ORG_EAST", "ORG_NORTH"));
        long east = ids.get("ORG_EAST");
        save(east, "120");
        qualifyByMgmtReview(east, "east_filler", "east_reviewer", code);
        return ids;
    }

    private void qualifyByMgmtReview(long relUnitGid, String filler, String reviewer, String reqPrefix) {
        login(filler);
        approvalUseCase.submit(relUnitGid, "MANAGEMENT", null, reqPrefix + "-SUB");
        approvalUseCase.review(relUnitGid, "PASS", "管理初审通过", "MGMT_AUDIT", reqPrefix + "-AUD");
        login(reviewer);
        approvalUseCase.review(relUnitGid, "PASS", "管理复核通过", "MGMT_REVIEW", reqPrefix + "-REV");
        assertTrue(approvalFacade.evaluateQualification(relUnitGid).qualified());
        login("admin");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Long> createAndBind(String code, List<Map<String, Object>> blocks, List<String> compIds) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code, "tmplName", "汇总边界测试_" + code, "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", blocks
        ));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        bindingUseCase.registerNewMaterial(1001L, code, "汇总资料_" + code, "", verGid, compIds, false);

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, compIds);
        Map<String, Long> relByComp = new LinkedHashMap<>();
        for (Map<String, Object> item : (List<Map<String, Object>>) listed.get("items")) {
            if (code.equals(item.get("costMonitorId")) && !Boolean.TRUE.equals(item.get("virtualDrilldown"))) {
                relByComp.put(String.valueOf(item.get("sourceCompId")), ((Number) item.get("relUnitGid")).longValue());
            }
        }
        return relByComp;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadBlockRows(long relUnitGid, String blockKey) {
        Map<String, Object> detail = workspaceQuery.getMaterialDetail(relUnitGid, blockKey, "TASK_PERIOD", 1, 100);
        return (List<Map<String, Object>>) ((Map<String, Object>) detail.get("data")).get("rows");
    }
}

class DimensionAggregatorTest {
    @Test
    void sumsExactAmountsAndSkipsEntireRecalculatedColumnAndUnselectedFields() {
        Map<String, Object> block = Map.of(
                "unitAggregation", Map.of("fields", List.of("AMT", "derived")),
                "fields", List.of(Map.of("fieldKey", "AMT", "fieldCode", "amount"),
                        Map.of("fieldKey", "D", "fieldCode", "derived"),
                        Map.of("fieldKey", "X", "fieldCode", "other")),
                "rules", List.of(Map.of("rulePurpose", "CALC", "aggPhase", "RECALCULATE",
                        "target", Map.of("fieldKey", "D", "itemKey", "*"))),
                "items", List.of(Map.of("itemKey", "A")));
        List<Map<String, Object>> rows = List.of(
                Map.of("itemKey", "A", "values", Map.of("amount", "1234567890123456.78", "derived", "2", "other", "3")),
                Map.of("itemKey", "A", "values", Map.of("amount", "0.01")));
        var changes = com.pipeline.report.module.aggregate.domain.DimensionAggregator.aggregate(
                block, rows.stream(), List.of());
        assertEquals(List.of(Map.of("itemKey", "A", "values", Map.of("amount", "1234567890123456.79"),
                "valueStates", Map.of("amount", "AGGREGATED"))), changes);
    }
}
