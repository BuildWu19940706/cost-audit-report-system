package com.pipeline.report;
import com.pipeline.report.kernel.asyncjob.AsyncTaskDispatcher;
import com.pipeline.report.kernel.asyncjob.AsyncJobQueryService;
import com.pipeline.report.kernel.asyncjob.AsyncJobRepository;

import com.pipeline.report.kernel.asyncjob.*;
import com.pipeline.report.kernel.execution.ExecutionLedgerService.ExecutionSource;
import com.pipeline.report.kernel.execution.ExecutionLedgerService.NewExecution;
import com.pipeline.report.kernel.execution.ExecutionLedgerService.StageRow;
import com.pipeline.report.kernel.execution.ExecutionLedgerService;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WritePolicy;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.jdbc.JsonCodec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

class KernelAsyncAndRecoverySeamTest {
    private final CurrentUser actor = CurrentUser.builder().username("operator").compId("parent").build();
    private final WritePolicy policy = new WritePolicy();

    private InstanceSnapshot writable() {
        return InstanceSnapshot.builder().sourceCompId("child").processNode("DRAFT")
                .taskActive(true).taskScopeActive(true).materialScopeActive(true)
                .bindingGid(3L).bindingState("READY").bindingTmplVersionGid(7L).tmplVersionGid(7L)
                .bindingRev(2).latestBindingRev(2).dataRev(4).allowProxyFill(false).build();
    }

    @Test
    void onlyDataEntryOriginsRequireProxyFillPermission() {
        for (ChangeOrigin origin : ChangeOrigin.values()) {
            switch (origin) {
                case MANUAL_FILL, EXCEL_IMPORT, EXTERNAL_FETCH -> {
                    assertCode("PROXY_FILL_FORBIDDEN", () -> policy.verifyWritable(writable(), actor, true, origin, 4, 2));
                    policy.verifyWritable(writable().toBuilder().sourceCompId("parent").build(), actor, true, origin, 4, 2);
                }
                case FORMULA_CALC, UNIT_AGGREGATE, SCHEMA_MIGRATION ->
                        policy.verifyWritable(writable(), actor, true, origin, 4, 2);
            }
        }
    }

    private void assertCode(String code, Runnable action) {
        assertEquals(code, assertThrows(BizException.class, action::run).getCode());
    }

    @Test
    void automaticChangesStillCheckScopeFreezeNodeAndRevisions() {
        InstanceSnapshot reopened = writable().toBuilder().versionFrozen(true).freezeOverride(true).build();
        for (String node : new String[]{"DRAFT", "MGMT_FILL", "LEGAL_FILL"}) {
            check(reopened.toBuilder().processNode(node).build());
        }
        assertAll(
                () -> assertCode("FROZEN", () -> check(reopened.toBuilder().freezeOverride(false).build())),
                () -> assertCode("FROZEN", () -> check(reopened.toBuilder().instanceFrozen(true).build())),
                () -> assertCode("NODE_READONLY", () -> check(reopened.toBuilder().processNode("MGMT_AUDIT").build())),
                () -> assertCode("BINDING_CHANGED", () -> check(reopened.toBuilder().bindingRev(3).latestBindingRev(3).build())),
                () -> assertCode("BINDING_CHANGED", () -> check(reopened.toBuilder().latestBindingRev(3).build())),
                () -> assertCode("REV_CONFLICT", () -> check(reopened.toBuilder().dataRev(5).build())),
                () -> assertCode("FORBIDDEN", () -> check(reopened.toBuilder().queryOnly(true).build())),
                () -> assertCode("FORBIDDEN", () -> policy.verifyWritable(reopened, actor, false, ChangeOrigin.FORMULA_CALC, 4, 2)),
                () -> assertCode("CONTEXT_MISMATCH", () -> check(reopened.toBuilder().taskActive(false).build())),
                () -> assertCode("FORBIDDEN", () -> check(reopened.toBuilder().taskScopeActive(false).build())),
                () -> assertCode("FORBIDDEN", () -> check(reopened.toBuilder().materialScopeActive(false).build())));
    }

    private void check(InstanceSnapshot snapshot) {
        policy.verifyWritable(snapshot, actor, true, ChangeOrigin.FORMULA_CALC, 4, 2);
    }

    @Test
    void clientsCannotSupplyAnExemptChangeOrigin() {
        assertThrows(IllegalStateException.class, () -> JsonCodec.fromJson("\"FORMULA_CALC\"", ChangeOrigin.class));
        assertThrows(IllegalStateException.class, () -> JsonCodec.fromJson("3", ChangeOrigin.class));
    }

    @Nested
    @SpringBootTest(properties = {
            "spring.datasource.url=jdbc:h2:mem:t07;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1",
            "report.async-threshold-rows=2"
    })
    @ActiveProfiles("local")
    class Jobs {
        @Autowired PlatformTransactionManager transactions;
        @Autowired AsyncJobQueryService asyncJobQueryService;
        @Autowired AsyncJobRepository repository;
        @Autowired AsyncTaskDispatcher dispatcher;
        @Autowired ExecutionLedgerService ledger;
        @Autowired AsyncJobRecoveryRunner recovery;

        @BeforeEach
        void login() {
            UserContext.set(actor);
        }

        @AfterEach
        void logout() {
            UserContext.clear();
        }

        @Test
        void progressIsVisibleToAnotherTransactionBeforeAndAfterBusinessRollback() {
            long job = repository.create(1L, null, "IMPORT", 1200, Map.of("execGid", 23L), UserContext.require()).jobGid();
            assertTrue(repository.start(job));
            AtomicLong nanos = new AtomicLong();
            ProgressReporter reporter = new ThrottledJobProgressReporter(job, repository, transactions, nanos::get);
            TransactionTemplate poll = new TransactionTemplate(transactions);
            poll.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                reporter.report(499, 1200, "写入");
                assertEquals(0, asyncJobQueryService.getJob(job).get("processedRows"));
                reporter.report(500, 1200, "写入");
                poll.executeWithoutResult(read -> {
                    assertEquals(500, asyncJobQueryService.getJob(job).get("processedRows"));
                    assertEquals(41, asyncJobQueryService.getJob(job).get("progressPct"));
                });
                nanos.set(1_000_000_000L);
                reporter.report(600, 1200, "写入");
                tx.setRollbackOnly();
            });
            assertEquals(600, asyncJobQueryService.getJob(job).get("processedRows"));
            assertEquals(50, asyncJobQueryService.getJob(job).get("progressPct"));
            reporter.report(1100, 1200, "写入");
            reporter.report(1200, 1200, "完成");
            assertEquals(100, asyncJobQueryService.getJob(job).get("progressPct"));
        }

        @Test
        void dispatchOnlyEnqueuesAfterCommitAndCapturesIdentityBeforeCommit() {
            Queue<Runnable> queue = new ArrayDeque<>();
            var dispatcher = new AsyncTaskDispatcher(repository, transactions, queue::add, 5000);
            var handler = new AsyncTaskHandler<String, String>() {
                public String jobType() { return "FETCH_COMMIT"; }

                public String execute(String command, ProgressReporter reporter) {
                    if (reporter == ProgressReporter.NOOP) return "sync-" + command;
                    CurrentUser caller = UserContext.require();
                    return command + "-" + caller.getUsername() + "-" + caller.hasRole("FILL");
                }
            };
            var sync = dispatcher.dispatch(1L, null, 81L, 5000, "small", handler);
            assertEquals("sync-small", sync.result());
            assertNull(sync.asyncJobGid());
            assertTrue(queue.isEmpty());

            TransactionTemplate tx = new TransactionTemplate(transactions);
            Long rolledBack = tx.execute(status -> {
                status.setRollbackOnly();
                return dispatcher.dispatch(1L, null, 82L, 5001, "rollback", handler).asyncJobGid();
            });
            assertTrue(queue.isEmpty());
            assertCode("NOT_FOUND", () -> asyncJobQueryService.getJob(rolledBack));

            actor.setRoles(new HashSet<>(Set.of("FILL")));
            Long job = tx.execute(status -> {
                var async = dispatcher.dispatch(1L, null, 83L, 5001, "large", handler);
                assertEquals("PENDING", asyncJobQueryService.getJob(async.asyncJobGid()).get("jobState"));
                assertTrue(queue.isEmpty());
                actor.setUsername("changed");
                actor.getRoles().clear();
                return async.asyncJobGid();
            });
            assertEquals(1, queue.size());
            UserContext.clear();
            queue.remove().run();
            assertNull(UserContext.get());
            UserContext.set(CurrentUser.builder().username("operator").build());
            assertEquals("COMPLETED", asyncJobQueryService.getJob(job).get("jobState"));
            assertEquals("large-operator-true", asyncJobQueryService.getJob(job).get("result"));
        }

        private long preview(String kind, String requestId, long target) {
            return ledger.createExecution(NewExecution.builder().taskGid(1L).relUnitGid(target)
                    .kind(kind).requestId(requestId).requestHash("hash").state("PREVIEWED")
                    .expectedContext(Map.of("dataRev", 4)).runConfig(Map.of()).build());
        }

        @Test
        void recoveryReconcilesRunningJobsWithCommittedAndPreviewedExecutionsWithoutReplaying() {
            long committed = preview("FETCH", "committed", 21);
            assertTrue(ledger.updateExecution(committed, "PREVIEWED", "COMMITTED", Map.of("rows", 5001)));
            long previewed = preview("FETCH", "previewed", 22);
            var interrupted = new AsyncTaskDispatcher(repository, transactions, ignored -> {}, 5000);
            var handler = new AsyncTaskHandler<String, String>() {
                public String jobType() { return "FETCH_COMMIT"; }
                public String execute(String command, ProgressReporter reporter) { return fail("重启不能重放业务"); }
            };
            long first = interrupted.dispatch(1L, null, committed, 5001, "first", handler).asyncJobGid();
            long second = interrupted.dispatch(1L, null, previewed, 5002, "second", handler).asyncJobGid();
            assertTrue(repository.start(first));
            assertTrue(repository.start(second));
            long pending = repository.create(1L, null, "LEGACY", 1, Map.of("execGid", "invalid"), UserContext.require()).jobGid();

            recovery.recoverOrphanJobs();
            assertEquals("COMPLETED", asyncJobQueryService.getJob(first).get("jobState"));
            assertEquals(100, asyncJobQueryService.getJob(first).get("progressPct"));
            assertEquals(5001, asyncJobQueryService.getJob(first).get("processedRows"));
            assertEquals("FAILED", asyncJobQueryService.getJob(second).get("jobState"));
            assertEquals("服务重启中断，请重新发起提交", asyncJobQueryService.getJob(second).get("errorMessage"));
            assertEquals("FAILED", asyncJobQueryService.getJob(pending).get("jobState"));
            assertEquals("PREVIEWED", ledger.findExecutionState(previewed).orElseThrow());
        }

        @Test
        void onlyCommittedDirectParentsEnterTheLockSetIncludingMissingSources() {
            long parent = preview("AGGREGATE", "parent", 41);
            long other = preview("AGGREGATE", "other", 42);
            long grandparent = preview("AGGREGATE", "grandparent", 43);
            ledger.addSource(parent, new ExecutionSource("missing", 31L, "block", "MISSING", Map.of(), "待补报"));
            ledger.addSource(other, new ExecutionSource("child", 31L, "block", "INCLUDED", Map.of(), null));
            ledger.addSource(grandparent, new ExecutionSource("parent", 41L, "block", "INCLUDED", Map.of(), null));
            assertTrue(ledger.updateExecution(parent, "PREVIEWED", "COMMITTED", Map.of()));
            assertTrue(ledger.updateExecution(grandparent, "PREVIEWED", "COMMITTED", Map.of()));
            assertEquals(Set.of(41L), ledger.findDependentParentRelUnitGids(31L));
            assertTrue(ledger.updateExecution(other, "PREVIEWED", "COMMITTED", Map.of()));
            assertEquals(Set.of(41L, 42L), ledger.findDependentParentRelUnitGids(31L));
        }

        @Test
        void stagingRoundTripsInSequenceOrderAcrossTheBatchBoundary() {
            long exec = preview("IMPORT", "stage", 51);
            List<StageRow> rows = IntStream.rangeClosed(1, 501)
                    .mapToObj(i -> new StageRow(i, "DELTA", 51L, "items", "row-" + i, "INSERT",
                            Map.of("amount", new BigDecimal("123456789.0123456789"), "line", i)))
                    .toList();
            List<StageRow> reversed = new ArrayList<>(rows);
            Collections.reverse(reversed);
            ledger.writeStages(exec, reversed);
            assertEquals(rows, ledger.readStages(exec));
        }

        @Test
        void recoveryUsesPersistedHandlerKeysAndFallsBackToTheCanonicalIdForLegacyPayloads() {
            long exec = preview("IMPORT", "legacy-committed", 25);
            assertTrue(ledger.updateExecution(exec, "PREVIEWED", "COMMITTED", Map.of()));
            var handler = new AsyncTaskHandler<String, String>() {
                public String jobType() { return "IMPORT_LEGACY"; }
                public Optional<Long> resolveExecutionGid(Map<String, Object> payload) {
                    return Optional.of(Long.valueOf(payload.get("oldId").toString()));
                }
                public String execute(String command, ProgressReporter reporter) { return fail("禁止重放"); }
            };
            long legacy = repository.create(1L, null, handler.jobType(), 12, Map.of("oldId", Long.toString(exec)), UserContext.require()).jobGid();
            long standard = repository.create(1L, null, handler.jobType(), 13, Map.of("execGid", exec), UserContext.require()).jobGid();
            new AsyncJobRecoveryRunner(repository, ledger, List.of(handler)).recoverOrphanJobs();
            assertEquals("COMPLETED", asyncJobQueryService.getJob(legacy).get("jobState"));
            assertEquals("COMPLETED", asyncJobQueryService.getJob(standard).get("jobState"));
        }

        @Test
        void configuredThresholdUsesTheWorkerPoolAndLegacyJobsKeepCallerIdentity() {
            long callerThread = Thread.currentThread().getId();
            var handler = new AsyncTaskHandler<String, String>() {
                public String jobType() { return "IMPORT_COMMIT"; }
                public String execute(String command, ProgressReporter reporter) {
                    assertNotEquals(callerThread, Thread.currentThread().getId());
                    return command + "-" + UserContext.require().getUsername();
                }
            };
            long job = dispatcher.dispatch(1L, null, 99L, 3, "new", handler).asyncJobGid();
            long legacy = repository.create(1L, null, "FETCH_COMMIT", 3, Map.of("execGid", 100L), UserContext.require()).jobGid();
            dispatcher.runAsync(legacy, actor,
                    () -> Map.of("user", UserContext.require().getUsername()));
            await().pollInSameThread().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                assertEquals("new-operator", asyncJobQueryService.getJob(job).get("result"));
                assertEquals(Map.of("user", "operator"), asyncJobQueryService.getJob(legacy).get("result"));
            });
        }
    }
}
