package com.pipeline.report.module.approval;

import com.pipeline.report.common.JsonUtils;
import com.pipeline.report.module.approval.application.ApprovalUseCase;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.approval.facade.ApprovalQualification;
import com.pipeline.report.module.approval.facade.QualificationSnapshot;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

/**
 * 审批域向后兼容薄门面（零 SQL / 零 JdbcTemplate），转发至 {@link ApprovalUseCase} / {@link ApprovalFacade}。
 */
@Service
@RequiredArgsConstructor
public class ApprovalService {

    private final ApprovalUseCase approvalUseCase;
    private final ApprovalFacade approvalFacade;

    @Data
    @Builder
    @AllArgsConstructor
    public static class QualificationResult {
        private boolean qualified;
        private String reason;
        private Long passActionGid;
        private String qualifiedNode;

        static QualificationResult from(ApprovalQualification q) {
            return QualificationResult.builder()
                    .qualified(q.qualified())
                    .reason(q.reason())
                    .passActionGid(q.passActionGid())
                    .qualifiedNode(q.qualifiedNode())
                    .build();
        }
    }

    /** 取数资格只依赖当前轮次、绑定修订与受审数据快照。 */
    public record QualificationContext(long relUnitGid, Long roundGid, String roundState, String processNode,
                                       long tmplVersionGid, int bindingRev, int dataRev, String businessState,
                                       Map<String, Object> blockState) {
        public static QualificationContext read(ResultSet rs) throws SQLException {
            return new QualificationContext(
                    rs.getLong("REL_UNIT_GID"),
                    rs.getObject("CURRENT_ROUND_GID") == null ? null : rs.getLong("CURRENT_ROUND_GID"),
                    rs.getString("ROUND_STATE"),
                    Objects.requireNonNullElse(rs.getString("PROCESS_NODE"), "DRAFT"),
                    rs.getLong("TMPL_VERSION_GID"),
                    rs.getInt("BINDING_REV"),
                    rs.getInt("DATA_REV"),
                    rs.getString("BUSINESS_STATE"),
                    JsonUtils.parseMap(rs.getString("BLOCK_STATE_JSON")));
        }

        QualificationSnapshot toSnapshot() {
            return new QualificationSnapshot(relUnitGid, roundGid, roundState, processNode,
                    tmplVersionGid, bindingRev, dataRev, businessState, blockState);
        }
    }

    public QualificationResult evaluateQualification(Long relUnitGid) {
        return QualificationResult.from(approvalFacade.evaluateQualification(relUnitGid));
    }

    public Map<Long, QualificationResult> evaluateQualifications(Collection<QualificationContext> contexts) {
        if (contexts == null || contexts.isEmpty()) {
            return Map.of();
        }
        List<QualificationSnapshot> snapshots = contexts.stream().map(QualificationContext::toSnapshot).toList();
        Map<Long, ApprovalQualification> delegated = approvalFacade.evaluateQualifications(snapshots);
        Map<Long, QualificationResult> results = new HashMap<>();
        delegated.forEach((k, v) -> results.put(k, QualificationResult.from(v)));
        return results;
    }

    // @feature approval @rule AT65
    public Map<String, Object> submit(Long relUnitGid, String reportBasis, Integer expectedDataRev,
                                      boolean ignoredHasData, String requestId) {
        return approvalUseCase.submit(relUnitGid, reportBasis, expectedDataRev, requestId);
    }

    public Map<String, Object> review(Long relUnitGid, String actionType, String reason, String expectedNode, String requestId) {
        return approvalUseCase.review(relUnitGid, actionType, reason, expectedNode, requestId);
    }

    public Map<String, Object> withdraw(Long relUnitGid, String requestId) {
        return approvalUseCase.withdraw(relUnitGid, requestId);
    }

    public List<Map<String, Object>> listApprovalHistory(Long relUnitGid) {
        return approvalUseCase.listApprovalHistory(relUnitGid);
    }
}
