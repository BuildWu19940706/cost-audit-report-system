package com.pipeline.report.common;

import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WritePolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Set;

/** 旧调用方的访问器和代填开关适配。新入口直接使用内核的显式来源。 */
@Service
@RequiredArgsConstructor
public class WriteGuardService {
    public static final Set<String> WRITABLE_NODES = WritePolicy.WRITABLE_NODES;
    private final com.pipeline.report.kernel.guard.WriteGuardService delegate;

    @RequiredArgsConstructor
    public static class InstanceContext {
        private final InstanceSnapshot snapshot;

        public Long getRelUnitGid() { return snapshot.relUnitGid(); }
        public Long getTaskGid() { return snapshot.taskGid(); }
        public Long getDataVersionGid() { return snapshot.dataVersionGid(); }
        public Long getSourceIndexGid() { return snapshot.sourceIndexGid(); }
        public String getSourceCompId() { return snapshot.sourceCompId(); }
        public Long getTmplVersionGid() { return snapshot.tmplVersionGid(); }
        public Integer getBindingRev() { return snapshot.bindingRev(); }
        public Integer getDataRev() { return snapshot.dataRev(); }
        public Long getCurrentRoundGid() { return snapshot.currentRoundGid(); }
        public String getProcessNode() { return snapshot.processNode(); }
        public String getRoundState() { return snapshot.roundState(); }
        public String getReportBasis() { return snapshot.reportBasis(); }
        public Integer getRoundRev() { return snapshot.roundRev(); }
        public boolean isInstanceFrozen() { return snapshot.instanceFrozen(); }
        public boolean isVersionFrozen() { return snapshot.versionFrozen(); }
        public boolean isFreezeOverride() { return snapshot.freezeOverride(); }
        public boolean isEffectiveFrozen() { return snapshot.effectiveFrozen(); }
        public String getBusinessState() { return snapshot.businessState(); }
        public Map<String, Object> getBlockState() { return snapshot.blockState(); }
        public Long getBindingGid() { return snapshot.bindingGid(); }
        public String getBindingState() { return snapshot.bindingState(); }
        public Long getBindingTmplVersionGid() { return snapshot.bindingTmplVersionGid(); }
        public Integer getLatestBindingRev() { return snapshot.latestBindingRev(); }
        public boolean isRequireValidation() { return snapshot.requireValidation(); }
        public boolean isAllowProxyFill() { return snapshot.allowProxyFill(); }
        public boolean isQueryOnly() { return snapshot.queryOnly(); }
    }

    public InstanceContext loadContext(Long relUnitGid) {
        return new InstanceContext(delegate.loadFreshSnapshot(relUnitGid));
    }

    public InstanceContext requireReadable(Long relUnitGid) {
        return new InstanceContext(delegate.requireReadable(relUnitGid));
    }

    public void requireTaskAndBindingActive(InstanceContext ctx) {
        delegate.requireTaskAndBindingActive(ctx.snapshot);
    }

    public InstanceContext requireWritable(Long relUnitGid, String menuCode, Integer dataRev, Integer bindingRev) {
        return requireWritable(relUnitGid, menuCode, dataRev, bindingRev, false);
    }

    // @feature fill-workspace @rule AT80
    public InstanceContext requireWritable(Long relUnitGid, String menuCode, Integer dataRev, Integer bindingRev,
                                           boolean guardProxyFill) {
        // 旧开关只区分是否校验代填，分别映射到同一策略组，不能用于判定实际审计来源。
        ChangeOrigin origin = guardProxyFill ? ChangeOrigin.MANUAL_FILL : ChangeOrigin.FORMULA_CALC;
        return new InstanceContext(delegate.requireWritable(relUnitGid, menuCode, origin, dataRev, bindingRev));
    }
}
