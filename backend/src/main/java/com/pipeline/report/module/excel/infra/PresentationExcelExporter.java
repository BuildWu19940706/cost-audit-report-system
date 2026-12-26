package com.pipeline.report.module.excel.infra;

import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static com.pipeline.report.module.excel.infra.ExcelCellWriter.*;
import static com.pipeline.report.module.excel.infra.MaterialSheetRenderer.renderMaterialSheet;

@Component
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class PresentationExcelExporter {

    // @feature excel-io @rule AT86
    public byte[] export(List<ExportSheet> sheets, boolean merged, boolean multiOrg, String period) {
        return writeExport(merged ? "生成合并报表 Excel 失败" : "生成报表 Excel 失败", wb -> {
            int[] seqNo = {0};
            for (var data : sheets) {
                String name = merged ? data.name() : sanitizeSheetName(data.name());
                if (multiOrg && "__META__".equalsIgnoreCase(name)) name += "_2";
                Sheet sheet = wb.createSheet(uniqueSheetName(wb, name));
                renderMaterialSheet(sheet, data, true, multiOrg, false, false, false, seqNo);
            }
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("format", "PIPELINE_PRESENTATION_EXCEL_V1");
            meta.put("exportMode", "PRESENTATION");
            meta.put("reimportable", false);
            if (merged) {
                meta.put("merged", true);
            } else {
                var ctx = sheets.get(0).context();
                if (multiOrg) meta.put("multiOrgExport", true);
                meta.put("taskGid", String.valueOf(ctx.taskGid()));
                meta.put("relUnitGid", String.valueOf(ctx.relUnitGid()));
                meta.put("sourceCompId", ctx.sourceCompId());
                meta.put("tmplVersionGid", String.valueOf(ctx.tmplVersionGid()));
                meta.put("periodKey", period);
            }
            writeMetadata(wb, meta);
        });
    }
}
