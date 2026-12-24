package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.calc.application.CalculateUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.engine.formula.AstEvaluator;
import com.pipeline.report.module.calc.facade.CalcFacade;
import org.springframework.transaction.support.TransactionTemplate;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.mockito.Mockito.mockStatic;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:g4_calc;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
class CalcSnapshotAndCycleG4Test {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;
    @Autowired private CalcFacade facade;
    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private CalculateUseCase calculateUseCase;
    @Autowired private CalcFacade calcFacade;

    @BeforeEach
    void loginAdmin() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    @Test
    void evaluatesOutsideTransaction() {
        long id = fixture("G4_TX");
        AtomicBoolean evaluated = new AtomicBoolean();
        try (var engine = mockStatic(AstEvaluator.class, invocation -> {
            if ("evaluate".equals(invocation.getMethod().getName())) {
                evaluated.set(true);
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            }
            return invocation.callRealMethod();
        })) {
            calculateUseCase.executeCalculate(id, "BLK_MAIN", "TASK_PERIOD", null, false, null);
            assertTrue(evaluated.get());
            evaluated.set(false);
            assertEquals(true, calcFacade.executeValidate(id, "TASK_PERIOD").get("persisted"));
            assertTrue(evaluated.get());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void concurrentSaveDuringEvaluationRejectsEntirePlan(boolean validate) {
        long id = fixture(validate ? "G4_RACE_VALIDATE" : "G4_RACE_CALC");
        AtomicBoolean saved = new AtomicBoolean();
        int initialRev = ((Number) detail(id).get("dataRev")).intValue();
        var actor = UserContext.require();
        try (var engine = mockStatic(AstEvaluator.class, invocation -> {
            if ("evaluate".equals(invocation.getMethod().getName())
                    && saved.compareAndSet(false, true)) {
                java.util.concurrent.CompletableFuture.runAsync(() -> {
                    UserContext.set(actor);
                    try {
                        save(id, Map.of("qty", "42"));
                    } finally {
                        UserContext.clear();
                    }
                }).get(10, java.util.concurrent.TimeUnit.SECONDS);
            }
            return invocation.callRealMethod();
        })) {
            var ex = assertThrows(com.pipeline.report.shared.error.BizException.class,
                    () -> {
                        if (validate) facade.executeValidate(id, "TASK_PERIOD");
                        else calculateUseCase.executeCalculate(id, "BLK_MAIN", "TASK_PERIOD", null, false, null);
                    });
            assertEquals("REV_CONFLICT", ex.getCode());
        }
        assertTrue(saved.get());
        var result = detail(id);
        assertEquals(initialRev + 1, result.get("dataRev"));
        var states = (Map<?, ?>) result.get("blockStates");
        var state = (Map<?, ?>) states.get("BLK_MAIN");
        assertEquals("UNKNOWN", state.get("validationStatus"));
        assertNull(state.get("validatedDataRev"));
        var values = loadRowValues(id, "BLK_MAIN", "IK_1");
        assertEquals("42", values.get("qty"));
        assertNull(values.get("total"));
    }

    @Test
    void lockedRecalculationSeesPendingChangesAndRollsBackWithCaller() {
        long id = fixture("G4_LOCKED");
        var before = detail(id);
        try (var engine = mockStatic(AstEvaluator.class, invocation -> {
            if ("evaluate".equals(invocation.getMethod().getName())) {
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            }
            return invocation.callRealMethod();
        })) {
            transactions.executeWithoutResult(status -> {
                save(id, Map.of("qty", "21"));
                facade.executeCalculateInLockedTx(id, "BLK_MAIN", "TASK_PERIOD", "RECALCULATE", false);
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                assertEquals("21", loadRowValues(id, "BLK_MAIN", "IK_1").get("total"));
                status.setRollbackOnly();
            });
        }
        var after = detail(id);
        assertEquals(before.get("dataRev"), after.get("dataRev"));
        assertEquals(before.get("blockStates"), after.get("blockStates"));
        assertEquals(before.get("data"), after.get("data"));
    }

    private Map<String, Object> detail(long id) {
        return workspaceQuery.getMaterialDetail(id, "BLK_MAIN", "TASK_PERIOD", 1, 50);
    }

    @Test
    void offsetCycleReportsOnlyTheTwoParticipatingPeriods() {
        long id = createAndBind("G4_CYCLE", List.of(offsetBlock("A", "B", -1), offsetBlock("B", "A", 1)));
        jdbc.update("UPDATE OOS_PC_SOURCE_INDEX SET IS_COM_ANN=1 WHERE SOURCE_INDEX_GID = " +
                "(SELECT SOURCE_INDEX_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID=?)", id);
        BizException failure = assertThrows(BizException.class,
                () -> calculateUseCase.executeCalculate(id, null, "YEAR:2025", null, false, null));
        assertEquals("CIRCULAR_DEPENDENCY", failure.getCode());
        assertTrue(failure.getMessage().endsWith("A@YEAR:2024 → B@YEAR:2023 → A@YEAR:2024"), failure.getMessage());
    }

    private Map<String, Object> offsetBlock(String key, String source, int offset) {
        var ref = Map.of("alias", "v", "sourceKind", "OTHER_BLOCK", "sourceBlockKey", source,
                "fieldKey", "F_" + source, "fieldCode", "amount", "aggMode", "SUM", "sourcePeriod", "OFFSET:" + offset);
        return Map.of("blockKey", key, "blockName", key, "tableType", "DIMENSION", "storageMode", "DIM_JSON",
                "items", List.of(Map.of("itemKey", "I_" + key, "itemCode", "01", "itemName", key)),
                "fields", List.of(
                        Map.of("fieldKey", "C_" + key, "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE"),
                        Map.of("fieldKey", "N_" + key, "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME"),
                        Map.of("fieldKey", "F_" + key, "fieldCode", "amount", "fieldName", "金额", "dataType", "NUMBER")),
                "rules", List.of(Map.of("ruleKey", "R_" + key, "ruleName", key, "rulePurpose", "CALC",
                        "target", Map.of("itemKey", "I_" + key, "fieldKey", "F_" + key, "fieldCode", "amount"),
                        "expression", Map.of("type", "EXPR_TEXT", "text", "v", "sources", List.of(ref)))));
    }

    @Test
    void blankAndZeroRemainDistinctAndOnlyExplicitForceRestoresCalculatedState() {
        long id = fixture("G4_ZERO");
        save(id, Map.of("qty", ""));
        calculateUseCase.executeCalculate(id, null, "TASK_PERIOD", null, false, null);
        assertNull(loadRowValues(id, "BLK_MAIN", "IK_1").get("total"));
        save(id, Map.of("qty", "0"));
        calculateUseCase.executeCalculate(id, null, "TASK_PERIOD", null, false, null);
        assertEquals("0", loadRowValues(id, "BLK_MAIN", "IK_1").get("total"));
        saveBlockUseCase.saveBlockData(id, "BLK_MAIN", Map.of("periodKey", "TASK_PERIOD", "rows", List.of(
                Map.of("itemKey", "IK_1", "values", Map.of("total", "99"), "valueStates", Map.of("total", "MANUAL_OVERRIDE")))));
        calculateUseCase.executeCalculate(id, null, "TASK_PERIOD", null, false, null);
        assertEquals("99", loadRowValues(id, "BLK_MAIN", "IK_1").get("total"));
        assertEquals("MANUAL_OVERRIDE", totalState(id));
        calculateUseCase.executeCalculate(id, null, "TASK_PERIOD", null, true, null);
        assertEquals("0", loadRowValues(id, "BLK_MAIN", "IK_1").get("total"));
        assertEquals("CALCULATED", totalState(id));
        save(id, Map.of("price", "0"));
        calculateUseCase.executeCalculate(id, null, "TASK_PERIOD", null, false, null);
        assertTrue(Objects.toString(loadRowValues(id, "BLK_MAIN", "IK_1").get("total"), "").isEmpty());
    }

    private Object totalState(long id) {
        var data = (Map<?, ?>) workspaceQuery.getMaterialDetail(id, "BLK_MAIN", "TASK_PERIOD", 1, 50).get("data");
        var row = (Map<?, ?>) ((List<?>) data.get("rows")).get(0);
        return ((Map<?, ?>) row.get("valueStates")).get("total");
    }

    private long fixture(String code) {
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
        Map<String, Object> rule = Map.of(
                "ruleKey", "R_TOTAL",
                "ruleName", "数量与单价的比值",
                "rulePurpose", "CALC",
                "aggPhase", "RECALCULATE",
                "target", Map.of("itemKey", "*", "fieldKey", "FK_TOTAL", "fieldCode", "total"),
                "expression", Map.of(
                        "type", "BIN_OP", "op", "/",
                        "left", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_QTY"),
                        "right", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_PRICE")
                ),
                "config", Map.of()
        );
        var check = new LinkedHashMap<>(rule);
        check.put("ruleKey", "CHECK_TOTAL");
        check.put("rulePurpose", "VALIDATE");
        block.put("rules", List.of(rule, check));

        long id = createAndBind(code, List.of(block));
        save(id, Map.of("qty", "731", "price", "1"));
        return id;
    }

    private void save(long id, Map<String, String> values) {
        saveBlockUseCase.saveBlockData(id, "BLK_MAIN", Map.of("periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", values))));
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
