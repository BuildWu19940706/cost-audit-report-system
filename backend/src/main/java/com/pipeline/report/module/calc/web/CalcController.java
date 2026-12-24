package com.pipeline.report.module.calc.web;

import com.pipeline.report.common.ApiResponse;
import com.pipeline.report.module.calc.CalcAndValidateService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 计算与校验控制器（承接原 MaterialController 的计算/校验/校验来源联查端点，URL 100% 兼容，严守 ARCH-05）。
 */
// @feature calc-validate @rule AT78
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class CalcController {

    private final CalcAndValidateService calcService;

    @PostMapping("/materials/{relUnitGid}/calculate")
    public ApiResponse<Map<String, Object>> calculate(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) Map<String, Object> req) {
        String blockKey = req != null && req.get("blockKey") != null ? req.get("blockKey").toString() : null;
        String periodKey = req != null && req.get("periodKey") != null ? req.get("periodKey").toString() : "TASK_PERIOD";
        Integer expDataRev = req != null && req.get("expectedDataRev") != null ? Integer.parseInt(req.get("expectedDataRev").toString()) : null;
        boolean force = req != null && Boolean.TRUE.equals(req.get("forceOverwriteManual"));
        return ApiResponse.ok(calcService.executeCalculate(relUnitGid, blockKey, periodKey, null, force, expDataRev));
    }

    @PostMapping("/materials/{relUnitGid}/validate")
    public ApiResponse<Map<String, Object>> validate(
            @PathVariable Long relUnitGid,
            @RequestBody(required = false) Map<String, Object> req) {
        String periodKey = req != null && req.get("periodKey") != null ? req.get("periodKey").toString() : "TASK_PERIOD";
        return ApiResponse.ok(calcService.validateMaterial(relUnitGid, periodKey));
    }

    /** 分页联查校验不通过规则涉及的来源报表与下级明细数据（AT78）。 */
    // @feature calc-validate @rule AT78
    @PostMapping("/materials/{relUnitGid}/validate/source-preview")
    public ApiResponse<Map<String, Object>> previewValidationSource(
            @PathVariable Long relUnitGid,
            @RequestBody Map<String, Object> req) {
        return ApiResponse.ok(calcService.previewValidationSource(relUnitGid, req));
    }
}
