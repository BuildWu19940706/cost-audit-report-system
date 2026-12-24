package com.pipeline.report.module.template;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 向后兼容薄委托：保留原包路径供既有测试（如 RouteAHardeningTest）编译与调用，
 * 实际逻辑已迁至 {@link com.pipeline.report.module.template.application.TemplateExcelImportService}。
 */
@Deprecated
@Service("legacyTemplateExcelImportService")
@RequiredArgsConstructor
public class TemplateExcelImportService {

    public static final String SHEET_README = com.pipeline.report.module.template.application.TemplateExcelImportService.SHEET_README;
    public static final String SHEET_BLOCKS = com.pipeline.report.module.template.application.TemplateExcelImportService.SHEET_BLOCKS;
    public static final String SHEET_FIELDS = com.pipeline.report.module.template.application.TemplateExcelImportService.SHEET_FIELDS;
    public static final String SHEET_ITEMS = com.pipeline.report.module.template.application.TemplateExcelImportService.SHEET_ITEMS;

    private final com.pipeline.report.module.template.application.TemplateExcelImportService delegate;

    public byte[] generateStandardTemplateWorkbook() {
        return delegate.generateStandardTemplateWorkbook();
    }

    public Map<String, Object> previewExcel(String fileName, byte[] bytes) {
        return delegate.previewExcel(fileName, bytes);
    }

    public Map<String, Object> createTemplatesFromPreview(Map<String, Object> req) {
        return delegate.createTemplatesFromPreview(req);
    }
}
