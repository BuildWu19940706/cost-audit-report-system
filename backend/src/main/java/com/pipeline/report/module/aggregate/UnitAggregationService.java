package com.pipeline.report.module.aggregate;

import com.pipeline.report.module.aggregate.application.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

import static com.pipeline.report.module.aggregate.application.AggregateResults.asMap;

/** 仅保留既有 Java 调用方的 Map 契约。 */
@Deprecated
@Service
@RequiredArgsConstructor
public class UnitAggregationService {
    private final AggregateCandidateUseCase candidates;
    private final AggregatePreviewUseCase previews;
    private final ExecuteAggregateUseCase executions;

    public Map<String, Object> listAggregationCandidates(Long id, String key) {
        return asMap(candidates.listAggregationCandidates(id, key));
    }

    public Map<String, Object> previewAggregate(Long id, String key, String period, List<String> selected) {
        return asMap(previews.previewAggregate(id, key, period, selected));
    }

    public Map<String, Object> executeAggregate(Long id, String key, String period, List<String> selected,
                                                boolean allowIncomplete, String requestId) {
        return asMap(executions.executeAggregate(id, key, period, selected, allowIncomplete, requestId));
    }
}
