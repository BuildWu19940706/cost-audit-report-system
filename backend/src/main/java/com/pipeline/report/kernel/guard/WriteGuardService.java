package com.pipeline.report.kernel.guard;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.identity.ViewContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service("kernelWriteGuardService")
@RequiredArgsConstructor
public class WriteGuardService {
    private final MaterialContextReader reader;
    private final MenuAuthPort auth;
    private final OrgPort org;
    private final WritePolicy policy;

    public InstanceSnapshot loadFreshSnapshot(long relUnitGid) {
        return reader.load(relUnitGid);
    }

    public InstanceSnapshot requireReadable(long relUnitGid) {
        InstanceSnapshot snap = loadFreshSnapshot(relUnitGid);
        if (!org.isSelfOrDescendant(UserContext.require().getCompId(), snap.sourceCompId())) {
            throw new BizException("FORBIDDEN", "无权查看非本单位及下属单位的数据: " + snap.sourceCompId());
        }
        return snap;
    }

    /** 工作台和导出只校验读取范围，冻结、审签中和禁止代填的单位仍然可读。 */
    // @feature write-guard @rule AT106 @rule AT111
    public InstanceSnapshot requireWorkspaceReadable(long relUnitGid) {
        var snap = requireReadable(relUnitGid);
        if (!snap.taskScopeActive() || !snap.materialScopeActive()) {
            throw new BizException("FORBIDDEN", "所选单位已不在该版本的有效填报范围内");
        }
        if (!withinDrilldownScope(snap.sourceCompId())) {
            throw new BizException("FORBIDDEN", "所选单位不属于穿透上级单位管辖范围: " + snap.sourceCompId());
        }
        return snap;
    }

    // @feature write-guard @rule AT111
    public boolean withinDrilldownScope(String compId) {
        String parent = ViewContext.drilldownParentCompId();
        return !ViewContext.isDrilldownReadOnly() || parent == null
                || (org.isSelfOrDescendant(UserContext.require().getCompId(), parent)
                    && org.isSelfOrDescendant(parent, compId));
    }

    public void requireTaskAndBindingActive(InstanceSnapshot snap) {
        policy.requireTaskAndBindingActive(snap);
    }

    public InstanceSnapshot requireWritable(long relUnitGid, String menuCode, ChangeOrigin origin,
                                            Integer expectedDataRev, Integer expectedBindingRev) {
        auth.requireMenu(menuCode);
        return verify(loadFreshSnapshot(relUnitGid), UserContext.require(), origin, expectedDataRev, expectedBindingRev);
    }

    /** 调用方已完成菜单鉴权并按升序持有实例锁。强制重读，避免复用锁前快照。 */
    // @feature write-guard @rule AT18
    public InstanceSnapshot verifyLockedWritable(long relUnitGid, CurrentUser actor, ChangeOrigin origin,
                                                 Integer expectedDataRev, Integer expectedBindingRev) {
        return verify(loadFreshSnapshot(relUnitGid), actor, origin, expectedDataRev, expectedBindingRev);
    }

    private InstanceSnapshot verify(InstanceSnapshot snap, CurrentUser actor, ChangeOrigin origin,
                                    Integer expectedDataRev, Integer expectedBindingRev) {
        policy.verifyWritable(snap, actor, org.isSelfOrDescendant(actor.getCompId(), snap.sourceCompId()),
                origin, expectedDataRev, expectedBindingRev);
        return snap;
    }
}
