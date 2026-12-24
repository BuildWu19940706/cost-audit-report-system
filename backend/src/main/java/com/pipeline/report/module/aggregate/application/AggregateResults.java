package com.pipeline.report.module.aggregate.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.type.TypeReference;
import com.pipeline.report.shared.jdbc.JsonCodec;

import java.util.List;
import java.util.Map;

/** 可选字段缺省时保持历史响应形状，尤其是未配置单位与幂等回放。 */
public final class AggregateResults {
    private AggregateResults() {}

    public record Candidates(String effectiveDate, List<String> directChildrenIds, List<Candidate> candidates) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Candidate(String compId, String compName, String parentCompId, Integer orgLevel,
                            boolean isDirectChild, Long relUnitGid, boolean qualified, String processNode, String reason) {}

    public record Eligible(String compId, String compName, Long relUnitGid, int dataRev,
                           String businessState, String qualifiedNode) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Missing(String compId, String compName, Long relUnitGid, String processNode, String reason) {}

    public record Preview(Long targetRelUnitGid, String blockKey, String periodKey, int expectedDataRev,
                          int expectedBindingRev, boolean allUnavailable, boolean complete,
                          List<Eligible> eligibleSources, List<Missing> missingSources, String message) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Execution(Long execGid, boolean complete, int writtenRows, Integer includedCount,
                            List<Missing> missingSources, Integer dataRev, Boolean idempotent) {}

    public static Map<String, Object> asMap(Record value) {
        return JsonCodec.storageMapper().convertValue(value, new TypeReference<>() {});
    }
}
