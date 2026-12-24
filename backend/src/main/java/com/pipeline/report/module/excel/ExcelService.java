package com.pipeline.report.module.excel;

import com.pipeline.report.module.excel.application.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Map;

/** 兼容旧 Java 调用方，待 T20 统一移除。 */
@Service
@Deprecated
@RequiredArgsConstructor
public class ExcelService {
    private final ExportWorkbookUseCase exports;
    private final StageImportUseCase stage;
    private final CommitImportUseCase commit;

    public byte[] exportQueryReport(Long relUnitGid, String blockKey, List<String> compIds,
                                    Map<String, Object> filters, int pageNo, int pageSize) {
        return exports.exportQueryReport(relUnitGid, blockKey, compIds, filters, pageNo, pageSize);
    }

    public byte[] exportOriginalLayout(Long relUnitGid, String periodKey) {
        return exportMaterial(relUnitGid, periodKey, "STANDARD");
    }

    public byte[] exportPresentationLayout(Long relUnitGid, String periodKey) {
        return exportMaterial(relUnitGid, periodKey, "PRESENTATION");
    }

    public byte[] exportMaterial(Long relUnitGid, String periodKey, String exportMode) {
        return exportMaterial(relUnitGid, periodKey, exportMode, null, List.of(), Map.of());
    }

    // @feature excel-io @rule AT69
    public byte[] exportMaterial(Long relUnitGid, String periodKey, String exportMode, String blockKey,
                                 List<String> compIds, Map<String, Object> filters) {
        return exportMaterial(relUnitGid, periodKey, exportMode, blockKey, compIds, filters, false);
    }

    // @feature excel-io @rule AT71
    public byte[] exportMaterial(Long relUnitGid, String periodKey, String exportMode, String blockKey,
                                 List<String> compIds, Map<String, Object> filters, boolean singleBlock) {
        return exportMaterial(relUnitGid, periodKey, exportMode, blockKey, compIds, filters, singleBlock, false);
    }

    // @feature excel-io @rule AT72
    public byte[] exportMaterial(Long relUnitGid, String periodKey, String exportMode, String blockKey,
                                 List<String> compIds, Map<String, Object> filters, boolean singleBlock, boolean blankTemplate) {
        return exports.exportMaterial(relUnitGid, periodKey, exportMode, blockKey, compIds, filters, singleBlock, blankTemplate);
    }

    public byte[] exportMergedPresentation(List<Long> relUnitGids, String periodKey) {
        return exports.exportMergedPresentation(relUnitGids, periodKey);
    }

    public Map<String, Object> previewImport(Long relUnitGid, byte[] excelBytes, String detailImportMode, List<String> keyFields) {
        return previewImport(relUnitGid, excelBytes, detailImportMode, keyFields, null, null);
    }

    // @feature excel-io @rule AT71 @rule AT72
    public Map<String, Object> previewImport(Long relUnitGid, byte[] excelBytes, String detailImportMode,
                                             List<String> keyFields, String targetBlockKey) {
        return previewImport(relUnitGid, excelBytes, detailImportMode, keyFields, targetBlockKey, null);
    }

    public Map<String, Object> previewImport(Long relUnitGid, byte[] excelBytes, String detailImportMode,
                                             List<String> keyFields, String targetBlockKey, String currentPeriodKey) {
        return stage.previewImport(relUnitGid, excelBytes, detailImportMode, keyFields, targetBlockKey, currentPeriodKey);
    }

    public Map<String, Object> commitImport(Long execGid) {
        return commit.commitImport(execGid);
    }
}
