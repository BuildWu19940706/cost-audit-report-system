package com.pipeline.report.module.fill.web;

import com.pipeline.report.shared.api.ApiResponse;
import com.pipeline.report.module.fill.application.InstanceStateUseCase;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.application.SaveMultiOrgUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.*;

// @feature fill-workspace @rule AT09
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class MaterialFillController {
    private final SaveBlockUseCase single;
    private final SaveMultiOrgUseCase multi;
    private final InstanceStateUseCase state;

    public record BlockRequest(String periodKey, Integer expectedDataRev, Integer expectedBindingRev,
                               List<Map<String, Object>> rows, List<String> deleteRecordKeys) {
        Map<String, Object> payload() {
            var payload = new LinkedHashMap<String, Object>();
            payload.put("periodKey", periodKey);
            payload.put("expectedDataRev", expectedDataRev);
            payload.put("expectedBindingRev", expectedBindingRev);
            payload.put("rows", rows == null ? List.of() : rows);
            payload.put("deleteRecordKeys", deleteRecordKeys == null ? List.of() : deleteRecordKeys);
            return payload;
        }
    }

    public record MultiRequest(String periodKey, List<Map<String, Object>> units) {}
    public record BusinessRequest(String businessState, Integer expectedDataRev) {}
    public record SaveResult(Long relUnitGid, String blockKey, boolean changed, int upsertedCount, int deletedCount, int dataRev) {}
    public record MultiResult(int affectedUnits, int upsertedCount, int deletedCount, Map<String, Object> unitDataRevs) {}
    public record BusinessResult(Long relUnitGid, String businessState, int dataRev) {}
    public record FreezeResult(Long relUnitGid, boolean effectiveFrozen, boolean freezeOverride, String processNode) {}
    public record ReviewResult(Long relUnitGid, boolean copiedAggregationReviewed) {}

    // @feature fill-workspace @rule AT09
    @PatchMapping("/materials/{relUnitGid}/blocks/{blockKey}")
    public ApiResponse<SaveResult> saveBlock(@PathVariable Long relUnitGid, @PathVariable String blockKey,
                                             @RequestBody BlockRequest req) {
        var result = single.saveBlockData(relUnitGid, blockKey, req.payload());
        return ApiResponse.ok(new SaveResult(relUnitGid, blockKey, (boolean) result.get("changed"),
                (int) result.get("upsertedCount"), (int) result.get("deletedCount"), (int) result.get("dataRev")));
    }

    // @feature fill-workspace @rule AT73
    @SuppressWarnings("unchecked")
    @PatchMapping("/materials/{relUnitGid}/blocks/{blockKey}/multi-org-save")
    public ApiResponse<MultiResult> saveMultiOrgBlock(@PathVariable Long relUnitGid, @PathVariable String blockKey,
                                                      @RequestBody MultiRequest req) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("periodKey", req.periodKey());
        payload.put("units", req.units());
        var result = multi.saveMultiOrgBlockData(relUnitGid, blockKey, payload);
        return ApiResponse.ok(new MultiResult((int) result.get("affectedUnits"), (int) result.get("upsertedCount"),
                (int) result.get("deletedCount"), (Map<String, Object>) result.get("unitDataRevs")));
    }

    // @feature fill-workspace @rule AT65
    @PostMapping("/materials/{relUnitGid}/business-state")
    public ApiResponse<BusinessResult> setBusinessState(@PathVariable Long relUnitGid, @RequestBody BusinessRequest req) {
        var result = state.setBusinessState(relUnitGid, req.businessState(), req.expectedDataRev());
        return ApiResponse.ok(new BusinessResult(relUnitGid, req.businessState(), (int) result.get("dataRev")));
    }

    @PostMapping("/materials/{relUnitGid}/freeze")
    public ApiResponse<FreezeResult> freeze(@PathVariable Long relUnitGid) {
        return setFreeze(relUnitGid, true);
    }

    @PostMapping("/materials/{relUnitGid}/unfreeze")
    public ApiResponse<FreezeResult> unfreeze(@PathVariable Long relUnitGid) {
        return setFreeze(relUnitGid, false);
    }

    private ApiResponse<FreezeResult> setFreeze(Long id, boolean freeze) {
        var result = state.setSingleFreeze(id, freeze);
        return ApiResponse.ok(new FreezeResult(id, (boolean) result.get("effectiveFrozen"),
                (boolean) result.get("freezeOverride"), (String) result.get("processNode")));
    }

    @PostMapping("/materials/{relUnitGid}/review-copied-aggregation")
    public ApiResponse<ReviewResult> reviewCopiedAggregation(@PathVariable Long relUnitGid) {
        var result = state.reviewCopiedAggregation(relUnitGid);
        return ApiResponse.ok(new ReviewResult(relUnitGid, (boolean) result.get("copiedAggregationReviewed")));
    }
}
