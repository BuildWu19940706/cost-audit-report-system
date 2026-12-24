package com.pipeline.report.module.excel.infra;

import com.pipeline.report.kernel.guard.InstanceSnapshot;

import java.util.*;
import java.util.function.Function;

public record ExportSheet(InstanceSnapshot context, String name, Map<String, Object> template,
                          Collection<Map<String, Object>> blocks,
                          Function<Map<String, Object>, List<Map<String, Object>>> rows) {
}
