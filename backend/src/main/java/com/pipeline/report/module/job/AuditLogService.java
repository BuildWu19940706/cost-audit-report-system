package com.pipeline.report.module.job;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AuditLogService {
    private final com.pipeline.report.kernel.audit.AuditLogService delegate;

    public void record(Long taskGid, Long relUnitGid, Long execGid, String objectType, String objectKey,
                       String blockKey, String fieldKey, Object beforeVal, Object afterVal, String reason) {
        delegate.record(taskGid, relUnitGid, execGid, objectType, objectKey, blockKey, fieldKey, beforeVal, afterVal, reason);
    }

    public void record(Long taskGid, Long relUnitGid, Long execGid, String objectType, String objectKey,
                       String blockKey, String fieldKey, Object beforeVal, Object afterVal, String reason,
                       String periodKey) {
        delegate.record(taskGid, relUnitGid, execGid, objectType, objectKey, blockKey, fieldKey, beforeVal, afterVal, reason, periodKey);
    }

    public List<Map<String, Object>> queryLogs(Long taskGid, Long relUnitGid, String objectType, String keyword, int limit) {
        return delegate.queryLogs(taskGid, relUnitGid, objectType, keyword, limit);
    }

    public List<Map<String, Object>> queryLogs(Long taskGid, Long relUnitGid, String objectType, int limit) {
        return delegate.queryLogs(taskGid, relUnitGid, objectType, limit);
    }
}
