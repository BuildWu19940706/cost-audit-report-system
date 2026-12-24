package com.pipeline.report.kernel.asyncjob;
import com.pipeline.report.adapter.port.OrgNode;

import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
@RequiredArgsConstructor
public class AsyncJobQueryService {
    private final OrgPort orgAdapter;
    private final AsyncJobRepository jobs;

    public Map<String, Object> getJob(long jobGid) {
        Map<String, Object> job = jobs.find(jobGid);
        String compId = (String) job.remove("_compId");
        enforceJobOrgScope(compId, (String) job.get("founder"));
        return job;
    }

    public List<Map<String, Object>> listJobs(Long taskGid) {
        CurrentUser user = UserContext.require();
        boolean isAdmin = user.hasRole("ADMIN");
        Set<String> allowedCompIds = isAdmin ? Set.of() : manageableCompIds(user);

        return jobs.list(taskGid, user, allowedCompIds);
    }

    private void enforceJobOrgScope(String compId, String founder) {
        CurrentUser user = UserContext.require();
        if (user.hasRole("ADMIN")) return;
        if (compId != null && !compId.isBlank()) {
            if (!manageableCompIds(user).contains(compId)) {
                throw new BizException("FORBIDDEN", "无权查看非管辖单位的异步作业");
            }
        } else if (founder != null && !founder.equals(user.getUsername())) {
            throw new BizException("FORBIDDEN", "无权查看他人发起的全局异步作业");
        }
    }

    private Set<String> manageableCompIds(CurrentUser user) {
        Set<String> set = new HashSet<>();
        for (OrgNode n : orgAdapter.listSelfAndDescendants(user.getCompId())) {
            if (n.getCompId() != null) set.add(n.getCompId());
        }
        return set;
    }
}
