package com.pipeline.report.kernel.guard;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.ViewContext;
import org.springframework.stereotype.Component;

import java.util.Set;

@Component
public class WritePolicy {
    public static final Set<String> WRITABLE_NODES = Set.of("DRAFT", "MGMT_FILL", "LEGAL_FILL");

    // @feature write-guard @rule AT111
    public static void requireNormalWorkspace() {
        if (ViewContext.isDrilldownReadOnly()) {
            throw new BizException("FORBIDDEN", "虚拟穿透查看模式全程只读，仅允许查看与普通导出");
        }
    }

    // @feature write-guard @rule AT80 @rule AT111
    public void verifyWritable(InstanceSnapshot snap, CurrentUser actor, boolean isSelfOrDescendant,
                               ChangeOrigin origin, Integer expectedDataRev, Integer expectedBindingRev) {
        requireNormalWorkspace();
        if (snap.queryOnly()) {
            throw new BizException("FORBIDDEN", "查询类资料仅支持只读查询与导出，不支持写入、取数、汇总或提报操作");
        }

        if (!isSelfOrDescendant) {
            throw new BizException("FORBIDDEN", "无权操作非本单位及下属单位的数据: " + snap.sourceCompId());
        }

        requireTaskAndBindingActive(snap);
        boolean dataEntry = switch (origin) {
            case MANUAL_FILL, EXCEL_IMPORT, EXTERNAL_FETCH -> true;
            case FORMULA_CALC, UNIT_AGGREGATE, SCHEMA_MIGRATION -> false;
        };
        if (dataEntry && !snap.allowProxyFill() && !actor.getCompId().equals(snap.sourceCompId())) {
            throw new BizException("PROXY_FILL_FORBIDDEN", "该目录资料已禁止上级代填下级数据");
        }
        if (snap.effectiveFrozen()) {
            throw new BizException("FROZEN", "当前资料或所属数据版本已冻结，禁止写入（如需修改请先单独重开本表）");
        }

        if (!WRITABLE_NODES.contains(snap.processNode())) {
            throw new BizException("NODE_READONLY", "当前整表审批节点 [" + snap.processNode() + "] 只读，禁止修改任何数据块");
        }

        if (expectedBindingRev != null && !expectedBindingRev.equals(snap.bindingRev())) {
            throw new BizException("BINDING_CHANGED", "模板绑定版本已变更，请刷新页面", null, true);
        }
        if (expectedDataRev != null && !expectedDataRev.equals(snap.dataRev())) {
            throw new BizException("REV_CONFLICT", "数据已被其他用户更新（当前修订 " + snap.dataRev() + "），请刷新后重试", null, true);
        }
    }

    public void requireTaskAndBindingActive(InstanceSnapshot snap) {
        requireNormalWorkspace();
        if (!snap.taskActive()) {
            throw new BizException("CONTEXT_MISMATCH", "监审任务不存在、已停用或已归档");
        }
        if (!snap.taskScopeActive()) {
            throw new BizException("FORBIDDEN", "该编报单位未下发或已被任务锁定: " + snap.sourceCompId());
        }
        if (snap.bindingGid() != null && !snap.materialScopeActive()) {
            throw new BizException("FORBIDDEN", "该单位不在本资料有效编报范围内: " + snap.sourceCompId());
        }
        if (!"READY".equals(snap.bindingState())) {
            throw new BizException("BINDING_CHANGED", "任务资料绑定正在换版准备中，暂不可操作");
        }
        if (snap.bindingTmplVersionGid() == null || snap.bindingTmplVersionGid() != snap.tmplVersionGid()
                || snap.latestBindingRev() == null || snap.latestBindingRev() != snap.bindingRev()) {
            throw new BizException("BINDING_CHANGED", "实例模板版本或修订与任务绑定不一致，请刷新重试");
        }
    }
}
