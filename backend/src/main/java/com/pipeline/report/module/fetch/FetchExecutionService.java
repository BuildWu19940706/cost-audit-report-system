package com.pipeline.report.module.fetch;

import com.pipeline.report.module.fetch.application.FetchCommitUseCase;
import com.pipeline.report.module.fetch.application.FetchPreviewUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 过渡薄委托桥接（零 SQL / 零 {@code @Transactional}，仅向后兼容既有测试调用）。
 * 新代码请直接注入 {@link FetchPreviewUseCase} 与 {@link FetchCommitUseCase}。
 */
@Deprecated
@Service
@RequiredArgsConstructor
public class FetchExecutionService {

    private final FetchPreviewUseCase fetchPreviewUseCase;
    private final FetchCommitUseCase fetchCommitUseCase;

    public Map<String, Object> previewFetch(Long relUnitGid, String blockKey, String planKey,
                                            String periodKey, Map<String, Object> runtimeParams) {
        return fetchPreviewUseCase.previewFetch(relUnitGid, blockKey, planKey, periodKey, runtimeParams, null);
    }

    public Map<String, Object> previewFetch(Long relUnitGid, String blockKey, String planKey,
                                            String periodKey, Map<String, Object> runtimeParams,
                                            String requestedResourceCode) {
        return fetchPreviewUseCase.previewFetch(relUnitGid, blockKey, planKey, periodKey, runtimeParams, requestedResourceCode);
    }

    public Map<String, Object> commitFetch(Long execGid, String requestId) {
        return fetchCommitUseCase.commitFetch(execGid, requestId);
    }
}
