package com.pipeline.report.module.fetch.application;

import com.pipeline.report.common.BizException;
import com.pipeline.report.kernel.asyncjob.AsyncTaskDispatcher;
import com.pipeline.report.kernel.asyncjob.AsyncTaskHandler;
import com.pipeline.report.kernel.asyncjob.ProgressReporter;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.kernel.execution.ExecutionLedgerService;
import com.pipeline.report.kernel.execution.ExecutionLedgerService.StageRow;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.module.fetch.infra.FetchExecutionReadRepository;
import com.pipeline.report.module.fetch.infra.FetchExecutionReadRepository.ExecutionTarget;
import com.pipeline.report.module.fetch.infra.FetchExecutionReadRepository.LockedExecution;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;

/**
 * 外部接口取数原子提交用例与 {@code FETCH_COMMIT} 异步处理器（AT11 / P1-03 / P1-04 / Q6）。
 * <ul>
 *   <li>全部执行台账与暂存表读写统一经 {@link ExecutionLedgerService}；</li>
 *   <li>先完成实例锁与菜单/管辖单位鉴权再允许幂等回放（P1-04）；</li>
 *   <li>经 {@link AsyncTaskDispatcher} 按 {@code ${report.async-threshold-rows:5000}} 自动分流同步/异步并实时上报进度。</li>
 * </ul>
 */
// @feature fetch @rule AT11
@Service
@RequiredArgsConstructor
public class FetchCommitUseCase implements AsyncTaskHandler<FetchCommitUseCase.CommitCommand, Map<String, Object>> {

    public static final String JOB_TYPE = "FETCH_COMMIT";

    private final FetchExecutionReadRepository executionReadRepository;
    private final ExecutionLedgerService executionLedgerService;
    private final FillInstanceFacade fillInstanceFacade;
    private final FillDataFacade fillDataFacade;
    private final PeriodResolver periodResolver;
    private final AuditLogService auditLogService;
    private final AsyncTaskDispatcher asyncTaskDispatcher;
    private final TransactionTemplate transactionTemplate;

    public record CommitCommand(long execGid, String requestId) {}

    public record DispatchOutcome(String status, long execGid, Long asyncJobGid, Map<String, Object> saveResult) {}

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public Optional<Long> resolveExecutionGid(Map<String, Object> payloadJson) {
        return AsyncTaskHandler.executionGid(payloadJson);
    }

    @Override
    public Map<String, Object> execute(CommitCommand command, ProgressReporter reporter) {
        return commitFetch(command.execGid(), command.requestId(), reporter);
    }

    /**
     * 按 {@code report.async-threshold-rows} 阈值分流同步/异步提交（P1-03 / G3）。
     */
    // @feature fetch @rule T07
    public DispatchOutcome dispatchCommit(long taskGid, long relUnitGid, long execGid, int sourceRows, String requestId) {
        AsyncTaskDispatcher.DispatchResult<Map<String, Object>> dispatched = asyncTaskDispatcher.dispatch(
                taskGid, relUnitGid, execGid, sourceRows, new CommitCommand(execGid, requestId), this);
        if (dispatched.asyncJobGid() != null) {
            return new DispatchOutcome("ASYNC", execGid, dispatched.asyncJobGid(), null);
        }
        Map<String, Object> res = dispatched.result();
        @SuppressWarnings("unchecked")
        Map<String, Object> saveResult = res != null && res.get("saveResult") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : null;
        return new DispatchOutcome("COMMITTED", execGid, null, saveResult);
    }

    /**
     * 二次复核并单实例原子提交暂存的取数结果（AT11）。
     */
    // @feature fetch @rule AT11
    public Map<String, Object> commitFetch(Long execGid, String requestId) {
        return commitFetch(execGid, requestId, ProgressReporter.NOOP);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> commitFetch(Long execGid, String requestId, ProgressReporter reporter) {
        ProgressReporter progress = reporter != null ? reporter : ProgressReporter.NOOP;
        return transactionTemplate.execute(status -> {
            ExecutionTarget target = executionReadRepository.findTarget(execGid)
                    .orElseThrow(() -> new BizException("NOT_FOUND", "取数执行记录不存在: " + execGid));
            if (!"FETCH".equals(target.execKind())) {
                throw new BizException("INVALID_EXEC_KIND", "该执行记录不是取数预览批次，禁止提交");
            }
            long relUnitGid = target.relUnitGid();
            // P1-04：拿到实例锁并复核菜单、管辖单位后，才允许查询执行状态和回放
            fillInstanceFacade.lockReadable(List.of(relUnitGid), true, "FETCH_EXEC");

            LockedExecution exec = executionReadRepository.lockForCommit(execGid, relUnitGid)
                    .orElseThrow(() -> new BizException("CONTEXT_MISMATCH", "取数批次目标已变更，请重新预检"));
            if ("COMMITTED".equals(exec.execState())) {
                return Map.of("execGid", execGid, "status", "COMMITTED", "idempotent", true);
            }
            if (!"PREVIEWED".equals(exec.execState())) {
                throw new BizException("INVALID_STATE", "取数批次当前状态不允许提交: " + exec.execState());
            }
            if (exec.expiresAt() != null && exec.expiresAt().toInstant().isBefore(Instant.now())) {
                throw new BizException("EXPIRED", "该取数预览批次已过期，请重新执行取数预览");
            }

            String blockKey = exec.blockKey();
            Map<String, Object> pCtx = JsonCodec.parseMap(exec.expectedContextJson());
            Integer expDataRev = ((Number) pCtx.get("expectedDataRev")).intValue();
            Integer expBindingRev = ((Number) pCtx.get("expectedBindingRev")).intValue();
            String rowPeriodKey = periodResolver.normalizeForWrite(relUnitGid,
                    pCtx.get("rowPeriodKey") != null ? pCtx.get("rowPeriodKey").toString() : null);

            // AT11 冲突复核：预览后若其他人保存或换版，此处直接抛 REV_CONFLICT / BINDING_CHANGED
            InstanceSnapshot ctx = fillInstanceFacade.lockWritable("FETCH_EXEC", ChangeOrigin.EXTERNAL_FETCH,
                    Map.of(relUnitGid, expDataRev), Map.of(relUnitGid, expBindingRev)).get(relUnitGid);

            // 经 ExecutionLedgerService 读取并逐行校验 PAYLOAD_HASH
            List<StageRow> stages;
            try {
                stages = executionLedgerService.readStages(execGid);
            } catch (com.pipeline.report.shared.error.BizException ex) {
                if (ex instanceof BizException be) throw be;
                throw new BizException(ex.getCode(), ex.getMessage(), null, ex.isRetryable());
            }
            int totalRows = stages.size();
            List<Map<String, Object>> upsertRows = new ArrayList<>();
            List<String> deleteKeys = new ArrayList<>();
            List<String> payloadHashes = new ArrayList<>(totalRows);
            int processed = 0;
            for (StageRow stage : stages) {
                Map<String, Object> payload = stage.payload();
                payloadHashes.add(JsonCodec.sha256(JsonCodec.toJson(payload)));
                String op = String.valueOf(payload.get("op"));
                if ("DELETE".equals(op)) {
                    deleteKeys.add(String.valueOf(payload.get("recordKey")));
                } else {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("recordKey", payload.get("recordKey"));
                    if (payload.get("itemKey") != null && !payload.get("itemKey").toString().isBlank()) {
                        r.put("itemKey", payload.get("itemKey"));
                    }
                    Map<String, Object> vals = (Map<String, Object>) payload.getOrDefault("values", Map.of());
                    Map<String, Object> states = new LinkedHashMap<>();
                    for (String k : vals.keySet()) {
                        states.put(k, "FETCHED");
                    }
                    r.put("values", vals);
                    r.put("valueStates", states);
                    upsertRows.add(r);
                }
                processed++;
                if (totalRows > 0 && processed % 500 == 0 && processed < totalRows) {
                    progress.report(processed, totalRows, "校验暂存明细并准备落库");
                }
            }

            String storedStageHash = exec.stageHash() != null ? exec.stageHash() : "";
            String execPeriod = exec.periodKey() != null ? exec.periodKey() : rowPeriodKey;
            if (!storedStageHash.isBlank()
                    && !storedStageHash.equals(JsonCodec.sha256(Map.of("periodKey", execPeriod, "payloadHashes", payloadHashes)))) {
                throw new BizException("STAGE_CORRUPTED", "取数暂存明细校验和与预览批次不一致，已拒绝提交以防数据篡改");
            }

            boolean transitioned = executionLedgerService.updateExecution(execGid, "PREVIEWED", "COMMITTED", pCtx);
            if (!transitioned) {
                throw new BizException("REV_CONFLICT", "该取数批次已被其他请求并发提交或取消，请刷新查看", null, true);
            }

            Map<String, Object> saveResult = Map.of("changed", false, "dataRev", ctx.dataRev());
            if (!upsertRows.isEmpty() || !deleteKeys.isEmpty()) {
                Map<String, Object> saveReq = new LinkedHashMap<>();
                saveReq.put("periodKey", rowPeriodKey);
                saveReq.put("expectedDataRev", expDataRev);
                saveReq.put("expectedBindingRev", expBindingRev);
                saveReq.put("rows", upsertRows);
                saveReq.put("deleteRecordKeys", deleteKeys);
                saveResult = fillDataFacade.saveGeneratedBlockData(relUnitGid, blockKey, saveReq, ChangeOrigin.FORMULA_CALC);
            }

            if (totalRows > 0) {
                progress.report(totalRows, totalRows, "取数提交完成");
            }
            auditLogService.record(ctx.taskGid(), relUnitGid, execGid, "FETCH_COMMIT", String.valueOf(execGid),
                    blockKey, null, null, pCtx, "接口取数原子提交", rowPeriodKey);
            return Map.of("execGid", execGid, "status", "COMMITTED", "saveResult", saveResult);
        });
    }
}
