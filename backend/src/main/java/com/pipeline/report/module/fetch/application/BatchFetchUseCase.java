package com.pipeline.report.module.fetch.application;

import com.pipeline.report.shared.error.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 批量接口取数用例（P1-03：透传 {@code periodKey} 支持分份资料批取，并经 {@link FetchCommitUseCase#dispatchCommit} 打通 5000 行异步阈值）。
 */
// @feature fetch @rule AT84
@Slf4j
@Service
@RequiredArgsConstructor
public class BatchFetchUseCase {

    private final FetchPreviewUseCase fetchPreviewUseCase;
    private final FetchCommitUseCase fetchCommitUseCase;

    public record BatchFetchItem(
            Long relUnitGid,
            String blockKey,
            String blockName,
            String materialName,
            String planKey,
            String periodKey,
            String resourceCode,
            Map<String, Object> params
    ) {}

    public Map<String, Object> executeBatch(String defaultPeriodKey, List<BatchFetchItem> items) {
        List<BatchFetchItem> safeItems = items != null ? items : List.of();
        List<Map<String, Object>> results = new ArrayList<>(safeItems.size());
        int ok = 0;
        for (BatchFetchItem item : safeItems) {
            Long relUnitGid = item.relUnitGid();
            String blockKey = item.blockKey();
            String blockName = item.blockName() != null && !item.blockName().isBlank() ? item.blockName() : blockKey;
            String materialName = item.materialName() != null && !item.materialName().isBlank()
                    ? item.materialName() : String.valueOf(relUnitGid);
            String planKey = item.planKey() != null && !item.planKey().isBlank() ? item.planKey().trim() : null;
            String effectivePeriodKey = item.periodKey() != null && !item.periodKey().isBlank()
                    ? item.periodKey().trim()
                    : (defaultPeriodKey != null && !defaultPeriodKey.isBlank() ? defaultPeriodKey.trim() : null);
            String resourceCode = item.resourceCode() != null && !item.resourceCode().isBlank()
                    ? item.resourceCode().trim() : null;
            Map<String, Object> params = item.params() != null ? item.params() : Map.of();

            try {
                if (relUnitGid == null || blockKey == null || blockKey.isBlank()) {
                    throw new BizException("VALIDATION_ERROR", "批量取数项必须指定 relUnitGid 与 blockKey");
                }
                Map<String, Object> preview = fetchPreviewUseCase.previewFetch(
                        relUnitGid, blockKey, planKey, effectivePeriodKey, params, resourceCode);
                long execGid = ((Number) preview.get("execGid")).longValue();
                long taskGid = ((Number) preview.get("taskGid")).longValue();
                int sourceRows = preview.get("sourceRowCount") != null ? ((Number) preview.get("sourceRowCount")).intValue() : 0;

                FetchCommitUseCase.DispatchOutcome outcome = fetchCommitUseCase.dispatchCommit(
                        taskGid, relUnitGid, execGid, sourceRows, null);

                Map<String, Object> row = new LinkedHashMap<>();
                row.put("relUnitGid", relUnitGid);
                row.put("materialName", materialName);
                row.put("blockName", blockName);
                row.put("success", true);
                row.put("status", outcome.status());
                row.put("execGid", execGid);
                if (outcome.asyncJobGid() != null) {
                    row.put("asyncJobGid", outcome.asyncJobGid());
                    row.put("message", "已转入异步取数作业（共 " + sourceRows + " 行）");
                } else {
                    row.put("message", "取数成功（新增 " + preview.get("insertCount") + " / 更新 " + preview.get("updateCount") + "）");
                }
                results.add(row);
                ok++;
            } catch (BizException be) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("relUnitGid", relUnitGid);
                row.put("materialName", materialName);
                row.put("blockName", blockName);
                row.put("success", false);
                row.put("errorCode", be.getCode());
                row.put("message", be.getMessage());
                results.add(row);
            } catch (Exception ex) {
                log.error("Batch fetch failed for relUnitGid={}, blockKey={}", relUnitGid, blockKey, ex);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("relUnitGid", relUnitGid);
                row.put("materialName", materialName);
                row.put("blockName", blockName);
                row.put("success", false);
                row.put("errorCode", "INTERNAL_ERROR");
                row.put("message", "取数发生内部异常，请联系管理员");
                results.add(row);
            }
        }
        return Map.of("total", safeItems.size(), "successCount", ok, "results", results);
    }
}
