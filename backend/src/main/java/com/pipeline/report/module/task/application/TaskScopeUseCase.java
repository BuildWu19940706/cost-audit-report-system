package com.pipeline.report.module.task.application;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.adapter.port.OrgNode;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.task.infra.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class TaskScopeUseCase {
    private final TaskRepository tasks;
    private final TaskScopeRepository taskScopes;
    private final OrgPort orgPort;
    private final MenuAuthPort authAdapter;

    public List<Map<String, Object>> listTasks() {
        return tasks.listTasks();
    }

    public List<Map<String, Object>> listTaskScopes(Long taskGid) {
        authAdapter.requireMenu("TASK_SETTING");
        // P0-04：业务范围只查 SOURCE_COMP_ID，机构名称/编码/层级/排序经 OrgPort 在内存关联，清零 SYS_MOCK_ORG 直查
        var scopes = taskScopes.list(taskGid);
        List<String> compIds = scopes.stream().map(s -> String.valueOf(s.get("sourceCompId"))).distinct().toList();
        Map<String, OrgNode> orgs = orgPort.findByCompIds(compIds);
        for (Map<String, Object> s : scopes) {
            OrgNode org = orgs.get(String.valueOf(s.get("sourceCompId")));
            s.put("compCode", org != null ? org.getCompCode() : null);
            s.put("compName", org != null ? org.getCompName() : null);
            s.put("parentCompId", org != null ? org.getParentCompId() : null);
            s.put("orgLevel", org != null && org.getOrgLevel() != null ? org.getOrgLevel() : 0);
            s.put("_sortNo", org != null && org.getSortNo() != null ? org.getSortNo() : Integer.MAX_VALUE);
        }
        scopes.sort(Comparator
                .comparing((Map<String, Object> m) -> (Integer) m.get("_sortNo"))
                .thenComparing(m -> String.valueOf(m.get("sourceCompId"))));
        for (Map<String, Object> s : scopes) {
            s.remove("_sortNo");
        }
        return scopes;
    }

    // @feature task-scope @rule G01
    @Transactional
    public void updateTaskScope(Long taskGid, String sourceCompId, Boolean published, Boolean locked) {
        authAdapter.requireMenu("TASK_SETTING");
        if (published == null && locked == null) {
            throw new BizException("VALIDATION_ERROR", "未指定要变更的范围状态（下发/锁定）");
        }
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        int affected = taskScopes.update(taskGid, sourceCompId, published, locked, now, user);
        // G01：服务端必须确认确实命中范围行，避免前端持有失效单位编码时静默“成功”
        if (affected == 0) {
            throw new BizException("NOT_FOUND", "任务范围内不存在该单位: " + sourceCompId);
        }
    }
}
