package com.pipeline.report.kernel.execution;

import com.pipeline.report.shared.identity.UserContext;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** 执行台账参与调用方的业务事务，不能与数据写入分开提交。 */
@Service
@RequiredArgsConstructor
public class ExecutionLedgerService {
    private final ExecutionRepository executions;
    private final ExecutionStageRepository stages;

    @Builder
    public record NewExecution(long taskGid, Long relUnitGid, Long migrationGid, String blockKey, String periodKey,
                               String kind, String requestId, String requestHash, String state,
                               Map<String, Object> expectedContext, Map<String, Object> runConfig,
                               String stageHash, Instant expiresAt, Map<String, Object> result) {}

    public long createExecution(NewExecution execution) {
        return executions.create(execution, UserContext.require().getUsername());
    }

    public boolean updateExecution(long execGid, String expectedState, String state, Map<String, Object> result) {
        return executions.update(execGid, expectedState, state, result, UserContext.require().getUsername());
    }

    // @feature job-audit @rule T07
    public Optional<String> findExecutionState(long execGid) {
        return executions.findState(execGid);
    }

    public record ExecutionSource(String sourceKey, Long sourceRelUnitGid, String sourceBlockKey,
                                  String state, Map<String, Object> snapshot, String missingReason) {}

    public void addSource(long execGid, ExecutionSource source) {
        executions.addSource(execGid, source, UserContext.require().getUsername());
    }

    /** 与现有待更新标记口径一致，缺失来源补报后也应通知其直接上级。 */
    // @feature aggregate @rule AT64
    public Set<Long> findDependentParentRelUnitGids(long sourceRelUnitGid) {
        return executions.findDependentParentRelUnitGids(sourceRelUnitGid);
    }

    public record StageRow(long sequence, String kind, Long targetRelUnitGid, String blockKey, String recordKey,
                           String operation, Map<String, Object> payload) {}

    public void writeStages(long execGid, List<StageRow> rows) {
        stages.insert(execGid, rows, UserContext.require().getUsername());
    }

    public List<StageRow> readStages(long execGid) {
        return stages.read(execGid);
    }

    public record RequestResult(String hash, String resultJson) {}

    public Optional<RequestResult> findRequest(long task, String requestId) {
        return executions.findRequest(task, requestId);
    }
}
