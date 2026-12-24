package com.pipeline.report;
import com.pipeline.report.module.fill.application.InstanceStateUseCase;
import com.pipeline.report.module.fill.application.SaveMultiOrgUseCase;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.approval.application.ApprovalUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.kernel.execution.ExecutionLedgerService;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.kernel.guard.WritePolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:g2;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ConcurrencyLockOrderG2Test {
    @Autowired MockMvc mvc;
    @Autowired MenuAuthPort users;
    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired JdbcTemplate jdbc;
    @Autowired FillDataFacade fillDataFacade;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @Autowired SaveMultiOrgUseCase saveMultiOrgUseCase;
    @Autowired InstanceStateUseCase instanceStateUseCase;
    @Autowired ApprovalUseCase approvalUseCase;
    @Autowired WriteGuardService guard;
    @Autowired ExecutionLedgerService ledger;
    @Autowired TransactionTemplate transactions;
    @SpyBean WritePolicy policy;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    @BeforeEach
    void login() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void cleanup() {
        worker.shutdownNow();
        UserContext.clear();
    }

    private <T> Future<T> concurrent(Callable<T> action) {
        return worker.submit(() -> {
            login();
            try {
                return action.call();
            } finally {
                UserContext.clear();
            }
        });
    }

    // @feature write-guard @rule AT18
    @ParameterizedTest
    @ValueSource(strings = {"MGMT_AUDIT", "LEGAL_AUDIT", "FROZEN"})
    void saveCannotPassACommittedTransitionWithUnchangedRevision(String transition) throws Exception {
        long id = material("G2_" + transition).get(0);
        int rev = save(id, "原值");
        CyclicBarrier gate = new CyclicBarrier(2);
        AtomicBoolean firstSave = new AtomicBoolean(true);
        // 真正的策略初检已通过，暂停保存线程，直至另一事务完成提交。
        doAnswer(call -> {
            Object result = call.callRealMethod();
            if (firstSave.getAndSet(false)) {
                gate.await(10, TimeUnit.SECONDS);
                gate.await(10, TimeUnit.SECONDS);
            }
            return result;
        }).when(policy).verifyWritable(any(), any(), anyBoolean(), eq(ChangeOrigin.MANUAL_FILL), any(), any());

        var lateSave = concurrent(() -> mvc.perform(patch("/api/v1/materials/{id}/blocks/D", id)
                .header("X-User", "admin").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"expectedDataRev":%d,"rows":[{"recordKey":"R","values":{"name":"越界写入"}}]}
                        """.formatted(rev))));
        gate.await(10, TimeUnit.SECONDS);
        boolean freeze = "FROZEN".equals(transition);
        if (freeze) {
            instanceStateUseCase.setSingleFreeze(id, true);
            assertTrue(guard.loadFreshSnapshot(id).effectiveFrozen());
        } else {
            approvalUseCase.submit(id, transition.startsWith("LEGAL") ? "LEGAL" : "MANAGEMENT", rev, null);
            assertEquals(transition, guard.loadFreshSnapshot(id).processNode());
        }
        assertEquals(rev, guard.loadFreshSnapshot(id).dataRev());
        int logs = logCount(id);
        gate.await(10, TimeUnit.SECONDS);
        lateSave.get(10, TimeUnit.SECONDS)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(freeze ? "FROZEN" : "NODE_READONLY"));
        assertEquals(rev, guard.loadFreshSnapshot(id).dataRev());
        assertEquals(logs, logCount(id));
        assertEquals("{\"name\":\"原值\"}", jdbc.queryForObject(
                "SELECT DATA_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ?", String.class, id));
    }

    // @feature approval @rule AT65
    @Test
    void submissionMustIgnoreStaleHasDataAfterLastRowDeletion() throws Exception {
        long id = material("G2_DELETE").get(0);
        save(id, "末行");
        CyclicBarrier gate = new CyclicBarrier(2);
        Future<BizException> submit = concurrent(() -> {
            boolean oldHasData = fillDataFacade.hasAnyBusinessData(id);
            assertTrue(oldHasData);
            gate.await(10, TimeUnit.SECONDS);
            gate.await(10, TimeUnit.SECONDS);
            return assertThrows(BizException.class, () -> approvalUseCase.submit(id, "MANAGEMENT", null, null));
        });
        gate.await(10, TimeUnit.SECONDS);
        assertEquals(1, saveBlockUseCase.saveBlockData(id, "D", Map.of("deleteRecordKeys", List.of("R"))).get("deletedCount"));
        gate.await(10, TimeUnit.SECONDS);
        assertEquals("VALIDATION_ERROR", submit.get(10, TimeUnit.SECONDS).getCode());
        assertFalse(fillDataFacade.hasAnyBusinessData(id));
        assertEquals("DRAFT", guard.loadFreshSnapshot(id).processNode());
        assertTrue(approvalUseCase.listApprovalHistory(id).isEmpty());

        save(id, "重新填报");
        assertEquals("MGMT_AUDIT", approvalUseCase.submit(id, "MANAGEMENT", null, null).get("processNode"));
    }

    // @feature approval @rule AT65
    @Test
    void submitWaitsForInFlightDeletionBeforeLookingForBusinessData() throws Exception {
        long id = material("G2_IN_FLIGHT").get(0);
        save(id, "末行");
        CyclicBarrier gate = new CyclicBarrier(2);
        var submitting = concurrent(() -> {
            gate.await(10, TimeUnit.SECONDS);
            return assertThrows(BizException.class, () -> approvalUseCase.submit(id, "MANAGEMENT", null, null));
        });
        transactions.executeWithoutResult(status -> {
            saveBlockUseCase.saveBlockData(id, "D", Map.of("deleteRecordKeys", List.of("R")));
            releaseWriterAndAwaitContention(gate);
        });
        assertEquals("VALIDATION_ERROR", submitting.get(10, TimeUnit.SECONDS).getCode());
        assertEquals("DRAFT", guard.loadFreshSnapshot(id).processNode());
        assertTrue(approvalUseCase.listApprovalHistory(id).isEmpty());
    }

    // @feature aggregate @rule AT64
    @Test
    void childWaitsForLowerParentBeforeTakingItsOwnLock() throws Exception {
        var ids = material("G2_ORDER");
        long parent = ids.get(0), child = ids.get(1);
        assertTrue(parent < child);
        int rev = save(parent, "已汇总");
        link(parent, child);
        CyclicBarrier gate = new CyclicBarrier(2);
        var childSave = concurrent(() -> {
            gate.await(10, TimeUnit.SECONDS);
            return save(child, "下级改数");
        });
        transactions.executeWithoutResult(status -> {
            instanceStateUseCase.setSingleFreeze(parent, true);
            releaseWriterAndAwaitContention(gate);
            // 父事务此时仍能取得子锁，反序实现将立即失败或形成环。
            assertEquals(child, jdbc.queryForObject("""
                    SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ? FOR UPDATE NOWAIT
                    """, Long.class, child));
        });
        assertTrue(childSave.get(10, TimeUnit.SECONDS) > 1);
        assertTrue(stale(parent));
        assertEquals(rev, guard.loadFreshSnapshot(parent).dataRev());
        assertTrue(guard.loadFreshSnapshot(parent).effectiveFrozen());
    }

    // @feature aggregate @rule AT64
    @Test
    void dependencyCreatedWhileWaitingIsMarkedOnlyAfterChildCommit() throws Exception {
        var ids = material("G2_LATE_PARENT");
        long parent = ids.get(0), child = ids.get(1);
        save(parent, "已汇总");
        CyclicBarrier gate = new CyclicBarrier(2);
        var childSave = concurrent(() -> {
            gate.await(10, TimeUnit.SECONDS);
            return transactions.execute(status -> {
                save(child, "子单位补报");
                return stale(parent);
            });
        });
        transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ? FOR UPDATE",
                    Long.class, child);
            releaseWriterAndAwaitContention(gate);
            link(parent, child);
        });
        assertFalse(childSave.get(10, TimeUnit.SECONDS), "持子锁时不能反向补锁新上级");
        assertTrue(stale(parent), "提交后须补标新引用的上级");
    }

    // @feature fill-workspace @rule AT73
    @Test
    void reverseOrderMultiUnitSaveLocksAllInstancesBeforeAnyDetail() throws Exception {
        var ids = material("G2_MULTI");
        long parent = ids.get(0), child = ids.get(1);
        assertTrue(parent < child);
        save(parent, "上级原值");
        save(child, "下级原值");
        CyclicBarrier gate = new CyclicBarrier(2);
        var both = concurrent(() -> {
            gate.await(10, TimeUnit.SECONDS);
            var units = List.of(child, parent).stream().map(id -> Map.of("relUnitGid", id, "rows",
                    List.of(Map.of("recordKey", "R", "values", Map.of("name", "新值"))))).toList();
            return saveMultiOrgUseCase.saveMultiOrgBlockData(parent, "D", Map.of("units", units));
        });
        transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ? FOR UPDATE",
                    Long.class, parent);
            releaseWriterAndAwaitContention(gate);
            assertEquals("R", jdbc.queryForObject("""
                    SELECT RECORD_KEY FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? FOR UPDATE NOWAIT
                    """, String.class, child));
        });
        assertEquals(2, both.get(10, TimeUnit.SECONDS).get("upsertedCount"));
    }

    private void releaseWriterAndAwaitContention(CyclicBarrier gate) {
        assertDoesNotThrow(() -> { gate.await(10, TimeUnit.SECONDS); });
        await().pollInSameThread().atMost(5, TimeUnit.SECONDS).until(() ->
                jdbc.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE BLOCKER_ID = SESSION_ID()",
                        Integer.class) > 0);
    }

    private void link(long parent, long child) {
        String key = "G2-" + child;
        long exec = ledger.createExecution(ExecutionLedgerService.NewExecution.builder()
                .taskGid(1001).relUnitGid(parent).blockKey("D").periodKey("YEAR:2025").kind("AGGREGATE")
                .requestId(key).requestHash(key).state("COMMITTED").expectedContext(Map.of()).runConfig(Map.of()).build());
        ledger.addSource(exec, new ExecutionLedgerService.ExecutionSource(key, child, "D", "INCLUDED", Map.of(), null));
    }

    private boolean stale(long parent) {
        var state = guard.loadFreshSnapshot(parent).blockState();
        return Boolean.TRUE.equals(((Map<?, ?>) state.get("D@YEAR:2025")).get("dependencyStale"));
    }

    private int logCount(long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM OOS_PC_RPT_CHANGE_LOG WHERE REL_UNIT_GID = ?", Integer.class, id);
    }

    private int save(long id, String name) {
        return (int) saveBlockUseCase.saveBlockData(id, "D", Map.of("rows", List.of(
                Map.of("recordKey", "R", "values", Map.of("name", name))))).get("dataRev");
    }

    private List<Long> material(String code) {
        var draft = templateCatalogService.createTemplate(Map.of("tmplCode", code, "tmplName", code, "tableType", "DETAIL"));
        long version = ((Number) draft.get("tmplVersionGid")).longValue();
        var block = Map.of("blockKey", "D", "blockName", "合同", "tableType", "DETAIL", "storageMode", "DTL_JSON",
                "queryConfig", Map.of("allowMultiOrgSelect", true),
                "fields", List.of(Map.of("fieldKey", "F", "fieldCode", "name", "fieldName", "名称",
                        "dataType", "TEXT", "editable", true)));
        var saved = templateDraftService.saveDraft(version, Map.of("blocks", List.of(block)));
        templatePublishService.publishDraft(version, ((Number) saved.get("draftRev")).intValue(), code);
        var material = bindingUseCase.registerNewMaterial(1001L, code, code, "", version, List.of("ORG_EAST", "ORG_EAST_A"), false);
        return jdbc.queryForList("""
                SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT
                 WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? ORDER BY SOURCE_COMP_ID
                """, Long.class, material.get("sourceIndexGid"));
    }
}
