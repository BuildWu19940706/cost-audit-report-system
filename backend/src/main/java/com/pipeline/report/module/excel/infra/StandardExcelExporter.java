package com.pipeline.report.module.excel.infra;

import org.apache.poi.ss.usermodel.Sheet;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static com.pipeline.report.module.excel.infra.ExcelCellWriter.*;
import static com.pipeline.report.module.excel.infra.ExcelWorkbookParser.MULTI_ORG_META_SHEET;
import static com.pipeline.report.module.excel.infra.MaterialSheetRenderer.renderMaterialSheet;

@Component
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class StandardExcelExporter {
    // @feature excel-io @rule AT71
    public byte[] export(ExportSheet data, String period, String blockKey, boolean multiOrg, boolean singleBlock,
                         boolean blankTemplate, boolean multiOrgUpdateOnlyReimportable) {
        var ctx = data.context();
        var tmplDef = data.template();
        return writeExport("生成报表 Excel 失败", wb -> {
            String title = sanitizeSheetName(String.valueOf(tmplDef.getOrDefault("tmplName", "报表导出")));
            if (multiOrg && !multiOrgUpdateOnlyReimportable && MULTI_ORG_META_SHEET.equalsIgnoreCase(title)) title += "_2";
            Sheet sheet = wb.createSheet(uniqueSheetName(wb, title));
            // CR-012：正式展示版序号列编号在同一工作簿内跨块连续
            int[] seqNo = {0};
            var blocks = renderMaterialSheet(sheet, data, false, multiOrg, singleBlock, blankTemplate,
                    multiOrgUpdateOnlyReimportable, seqNo);
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("format", "PIPELINE_STANDARD_EXCEL_V1");
            meta.put("exportMode", "STANDARD");
            // CR-026 AT107/AT108：仅单块标准回导文件允许回导；整表标准 Excel 一律标记 reimportable=false
            meta.put("reimportable", singleBlock && (!multiOrg || multiOrgUpdateOnlyReimportable));
            if (singleBlock) {
                meta.put("singleBlockExport", true);
                meta.put("targetBlockKey", blockKey);
            }
            if (blankTemplate) {
                meta.put("blankTemplate", true);
            }
            if (multiOrgUpdateOnlyReimportable) {
                meta.put("multiOrgUpdateOnly", true);
            } else if (multiOrg) {
                meta.put("multiOrgExport", true);
            }
            meta.put("taskGid", String.valueOf(ctx.taskGid()));
            meta.put("relUnitGid", String.valueOf(ctx.relUnitGid()));
            meta.put("sourceCompId", ctx.sourceCompId());
            meta.put("tmplVersionGid", String.valueOf(ctx.tmplVersionGid()));
            meta.put("periodKey", period);
            meta.put("dataRev", ctx.dataRev());
            meta.put("blocks", blocks);
            writeMetadata(wb, meta);
        });
    }
}
