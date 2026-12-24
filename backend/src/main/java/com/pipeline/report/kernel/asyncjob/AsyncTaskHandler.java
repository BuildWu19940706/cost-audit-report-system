package com.pipeline.report.kernel.asyncjob;

import java.util.Map;
import java.util.Optional;

public interface AsyncTaskHandler<C, R> {
    String jobType();

    default Optional<Long> resolveExecutionGid(Map<String, Object> payloadJson) {
        return executionGid(payloadJson);
    }

    static Optional<Long> executionGid(Map<String, Object> payloadJson) {
        Object value = payloadJson.get("execGid");
        if (value == null) return Optional.empty();
        try {
            return Optional.of(Long.valueOf(value.toString()));
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    R execute(C command, ProgressReporter reporter);
}
