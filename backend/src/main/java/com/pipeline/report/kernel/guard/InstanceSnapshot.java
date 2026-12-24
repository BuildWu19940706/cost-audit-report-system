package com.pipeline.report.kernel.guard;

import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.Builder;

import java.util.Map;

/** 块状态仅保存原始 JSON，调用方对解析结果的修改不会回写快照。 */
@Builder(toBuilder = true)
public record InstanceSnapshot(
        long relUnitGid, long taskGid, long dataVersionGid, long sourceIndexGid, String sourceCompId,
        long tmplVersionGid, int bindingRev, int dataRev, Long currentRoundGid, String processNode,
        String roundState, String reportBasis, int roundRev,
        boolean instanceFrozen, boolean versionFrozen, boolean freezeOverride,
        String businessState, String blockStateJson, Long bindingGid, String bindingState,
        Long bindingTmplVersionGid, Integer latestBindingRev, boolean requireValidation,
        boolean allowProxyFill, boolean queryOnly,
        boolean taskActive, boolean taskScopeActive, boolean materialScopeActive) {

    // @feature write-guard @rule AT66
    public boolean effectiveFrozen() {
        return instanceFrozen || (versionFrozen && !freezeOverride);
    }

    public Map<String, Object> blockState() {
        return JsonCodec.parseMapExact(blockStateJson);
    }
}
