package com.pipeline.report.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ValidationIssue {
    private String severity; // BLOCKING, WARNING, INFO
    private String code;
    private String blockKey;
    private String periodKey;
    private String itemKey;
    private String recordKey;
    private String fieldKey;
    private String compId;
    private String message;
}
