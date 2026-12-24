package com.pipeline.report.module.fill.application;

import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.module.fill.infra.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

// @feature fill-workspace @rule AT09
@RequiredArgsConstructor
@Service
public class BlockDataReader {
    private final DimDataRepository dimensions;
    private final DtlDataRepository details;
    private final EntityDataRepository entities;
    private final PeriodResolver periodResolver;

    public boolean hasAnyBusinessData(Long id) {
        return dimensions.hasData(id) || details.hasData(id) || entities.hasData(id);
    }

    public Map<String, Object> loadBlockRows(Long relUnitGid, Map<String, Object> block, String periodKey, int page, int pageSize) {
        // 旧 TASK_PERIOD 入参按末年别名读取；显式年份期间原样读取，非本年期间自然为空
        if (periodKey == null || periodKey.isBlank() || PeriodResolver.LEGACY_PERIOD_KEY.equalsIgnoreCase(periodKey)) {
            periodKey = periodResolver.defaultPeriod(periodResolver.resolve(relUnitGid));
        }
        if ("DIMENSION".equals(block.get("tableType"))) return dimensions.load(relUnitGid, block, periodKey, page, pageSize);
        if ("DTL_JSON".equals(block.get("storageMode"))) return details.load(relUnitGid, block, periodKey, page, pageSize);
        if ("ENTITY".equals(block.get("storageMode"))) return entities.loadEntityRows(relUnitGid, block, periodKey, page, pageSize);
        return Map.of("rows", List.of(), "total", 0, "pageNum", page, "page", page, "pageSize", pageSize);
    }
}
