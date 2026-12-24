package com.pipeline.report.kernel.audit;
import com.pipeline.report.adapter.port.OrgNode;

import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

@Service("kernelAuditLogService")
@RequiredArgsConstructor
public class AuditLogService implements AuditTrailService {

    private final AuditLogRepository repository;
    private final OrgPort orgAdapter;

    public void record(Long taskGid, Long relUnitGid, Long execGid, String objectType, String objectKey,
                       String blockKey, String fieldKey, Object beforeVal, Object afterVal, String reason) {
        record(taskGid, relUnitGid, execGid, objectType, objectKey, blockKey, fieldKey, beforeVal, afterVal, reason, null);
    }

    /** 带期间的业务审计（CR-010 K28）：配置类事件可传 null。 */
    public void record(Long taskGid, Long relUnitGid, Long execGid, String objectType, String objectKey,
                       String blockKey, String fieldKey, Object beforeVal, Object afterVal, String reason,
                       String periodKey) {
        String actor = UserContext.get() != null ? UserContext.get().getUsername() : "system";
        repository.append(taskGid, relUnitGid, execGid, objectType, objectKey, blockKey, fieldKey, beforeVal,
                afterVal, reason, periodKey, actor);
    }

    public List<Map<String, Object>> queryLogs(Long taskGid, Long relUnitGid, String objectType, String keyword, int limit) {
        CurrentUser curUser = UserContext.get();
        List<String> manageableCompIds = List.of();
        boolean isGlobalAdmin = false;
        if (curUser != null) {
            isGlobalAdmin = curUser.hasRole("ADMIN") || curUser.hasMenu("TEMPLATE_DESIGN") || curUser.hasMenu("TASK_SETTING");
            manageableCompIds = orgAdapter.listSelfAndDescendants(curUser.getCompId()).stream()
                    .map(OrgNode::getCompId)
                    .toList();
            if (relUnitGid != null) {
                List<String> owners = repository.owners(relUnitGid);
                if (!owners.isEmpty() && !manageableCompIds.contains(owners.get(0))) {
                    throw new BizException("FORBIDDEN", "无权查看非管辖单位的审计日志");
                }
            }
        }

        return repository.query(taskGid, relUnitGid, objectType, keyword, limit, manageableCompIds,
                isGlobalAdmin, curUser);
    }

    public List<Map<String, Object>> queryLogs(Long taskGid, Long relUnitGid, String objectType, int limit) {
        return queryLogs(taskGid, relUnitGid, objectType, null, limit);
    }
}
