package com.pipeline.report.module.calc.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pipeline.report.shared.api.ApiResponse;
import com.pipeline.report.shared.api.ValidationIssue;
import com.pipeline.report.module.calc.application.CalculateUseCase;
import com.pipeline.report.module.calc.application.ValidateUseCase;
import com.pipeline.report.module.calc.application.ValidationSourcePreviewUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

// @feature calc-validate @rule AT78
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class CalcController {
    private final CalculateUseCase calculationService;
    private final ValidateUseCase validationService;
    private final ValidationSourcePreviewUseCase previewService;
    private final ObjectMapper mapper;

    public record CalculateRequest(String blockKey, String periodKey, Integer expectedDataRev,
                                   @JsonDeserialize(using = ExplicitForce.class) Boolean forceOverwriteManual) {}

    /** 仅 JSON 布尔 true 可授权覆盖，避免隐式转换字符串或数字。 */
    public static final class ExplicitForce extends JsonDeserializer<Boolean> {
        @Override
        public Boolean deserialize(JsonParser parser, DeserializationContext context) throws java.io.IOException {
            boolean force = parser.hasToken(JsonToken.VALUE_TRUE);
            parser.skipChildren();
            return force;
        }
    }

    public record ValidateRequest(String periodKey) {}
    public record Source(String sourceKind, String orgScope, String sourceBlockKey, String sourceTmplGid,
                         String sourceTmplName, String fieldKey, String fieldCode, List<String> itemKeys,
                         List<Map<String, Object>> fieldFilters) {}
    public record PreviewRequest(String periodKey, String blockKey, Integer pageNum, Integer page, Integer pageSize,
                                 Source source, String sourceKind, String orgScope, String sourceBlockKey,
                                 String sourceTmplGid, String sourceTmplName, String fieldKey, String fieldCode,
                                 List<String> itemKeys, List<Map<String, Object>> fieldFilters) {}

    public record Child(String compId, String compName) {}
    public record Calculation(Long relUnitGid, int evaluatedRules, int updatedCells, boolean changed, int dataRev,
                              int unverifiedChildCount, List<Child> unverifiedChildren) {}
    public record Validation(Long relUnitGid, int dataRev, boolean passed, boolean persisted,
                             Map<String, Object> blockStates, long blockingCount, int issueCount,
                             List<ValidationIssue> issues, int unverifiedChildCount, List<Child> unverifiedChildren) {}
    public record Column(String fieldKey, String fieldCode, String fieldName, String dataType, boolean highlight) {}
    public record Preview(String tmplName, String blockKey, String blockName, String tableType, String fieldCode,
                          String fieldName, String orgScope, int total, int page, int pageSize, boolean truncated,
                          String summarySum, int unverifiedChildCount, List<Child> unverifiedChildren,
                          @JsonInclude(JsonInclude.Include.NON_NULL) String emptyReason,
                          List<Column> columns, List<Map<String, Object>> rows) {}

    @PostMapping("/materials/{relUnitGid}/calculate")
    public ApiResponse<Calculation> calculate(@PathVariable Long relUnitGid,
                                               @RequestBody(required = false) CalculateRequest req) {
        if (req == null) req = new CalculateRequest(null, null, null, null);
        var result = calculationService.executeCalculate(relUnitGid, req.blockKey(), period(req.periodKey()),
                null, Boolean.TRUE.equals(req.forceOverwriteManual()), req.expectedDataRev());
        return ApiResponse.ok(mapper.convertValue(result, Calculation.class));
    }

    @PostMapping("/materials/{relUnitGid}/validate")
    public ApiResponse<Validation> validate(@PathVariable Long relUnitGid,
                                             @RequestBody(required = false) ValidateRequest req) {
        var result = validationService.executeValidate(relUnitGid, period(req == null ? null : req.periodKey()));
        return ApiResponse.ok(mapper.convertValue(result, Validation.class));
    }

    // @feature calc-validate @rule AT78
    @PostMapping("/materials/{relUnitGid}/validate/source-preview")
    public ApiResponse<Preview> previewValidationSource(@PathVariable Long relUnitGid, @RequestBody PreviewRequest req) {
        var result = previewService.previewValidationSource(relUnitGid, mapper.convertValue(req, new TypeReference<>() {}));
        return ApiResponse.ok(mapper.convertValue(result, Preview.class));
    }

    private static String period(String value) {
        return value == null ? "TASK_PERIOD" : value;
    }
}
