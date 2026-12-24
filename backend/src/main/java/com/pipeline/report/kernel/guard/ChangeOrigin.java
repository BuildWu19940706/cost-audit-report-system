package com.pipeline.report.kernel.guard;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;

/** 仅由服务端操作入口指定。 */
public enum ChangeOrigin {
    MANUAL_FILL, EXCEL_IMPORT, EXTERNAL_FETCH, FORMULA_CALC, UNIT_AGGREGATE, SCHEMA_MIGRATION;

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    private static ChangeOrigin rejectClientValue(JsonNode ignored) {
        throw new IllegalArgumentException("写入来源仅由服务端指定");
    }
}
