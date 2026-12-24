package com.pipeline.report.kernel.audit;

/** 配置类审计只开放追加操作，与调用方共享事务。 */
public interface AuditTrailService {
    void record(Long taskGid, Long relUnitGid, Long execGid, String objectType, String objectKey,
                String blockKey, String fieldKey, Object beforeVal, Object afterVal, String reason);
}
