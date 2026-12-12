package com.pipeline.report;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.excel.ExcelService;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.task.TaskBindingService;
import com.pipeline.report.module.template.TemplateService;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr021_title_print;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class TitlePrintAreaTest {
    @Autowired MenuAuthAdapter users;
    @Autowired TemplateService templates;
    @Autowired TaskBindingService bindings;
    @Autowired MaterialFillService fill;
    @Autowired JdbcTemplate jdbc;
    @Autowired ExcelService excel;

    private long rel;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void prepare() {
        UserContext.set(users.loadUserByUsername("admin"));
        var template = templates.createTemplate(Map.of(
                "tmplCode", "CR021TITLE",
                "tmplName", "CR021标题跨度",
                "scopeType", "COMMON",
                "blocks", List.of(block("A"), block("B"))));
        var blocks = (List<Map<String, Object>>) template.get("blocks");
        for (var b : blocks) {
            String key = String.valueOf(b.get("blockKey"));
            int count = "A".equals(key) ? 1 : 12;
            List<Map<String, Object>> fields = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                fields.add(Map.of(
                        "fieldKey", key + "_f" + i,
                        "fieldCode", "f" + i,
                        "headerPath", "细项",
                        "fieldName", "字段" + i,
                        "dataType", "TEXT"));
            }
            b.put("fields", fields);
            b.put("queryConfig", Map.of());
            b.put("reportInfo", Map.of(
                    "title", "块" + key + "标题",
                    "unitInfo", "单位：万元",
                    "instructions", ""));
        }
        long version = ((Number) template.get("tmplVersionGid")).longValue();
        var saved = templates.saveDraft(version, Map.of("blocks", blocks));
        templates.publishDraft(version, ((Number) saved.get("draftRev")).intValue(), "PUB-CR021TITLE");
        var material = bindings.registerNewMaterial(1001L, "CR021TITLE-MAT", "CR021标题资料", "", version,
                List.of("ORG_EAST"), false);
        rel = jdbc.queryForObject("SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT "
                + "WHERE DATA_VERSION_GID=2001 AND SOURCE_INDEX_GID=? AND SOURCE_COMP_ID='ORG_EAST'",
                Long.class, material.get("sourceIndexGid"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    private Map<String, Object> block(String key) {
        return Map.of("blockKey", key, "blockName", "块" + key, "tableType", "DETAIL",
                "storageMode", "DTL_JSON");
    }

    // @feature excel-io @rule AT19
    @Test
    void firstBlockSingleColumnKeepsTitleUnmergedWhilePrintAreaCoversWideBlock() throws Exception {
        fill.saveBlockData(rel, "B", Map.of("rows", List.of(Map.of("values", Map.of("f0", "宽块数据")))));
        byte[] bytes = excel.exportMaterial(rel, "TASK_PERIOD", "STANDARD");
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheetAt(0);
            assertNotNull(sheet.getRow(0));
            assertNotNull(sheet.getRow(0).getCell(0));
            String title = sheet.getRow(0).getCell(0).getStringCellValue();
            assertNotNull(title);
            assertFalse(title.isBlank(), "标题非空");
            assertTrue(sheet.getMergedRegions().stream().noneMatch(r -> r.getFirstRow() == 0),
                    "首块单列时首行不合并，标题留 A1");
            String printArea = wb.getPrintArea(0);
            assertNotNull(printArea, "应设置打印区域");
            String rangeRef = printArea.contains("!") ? printArea.substring(printArea.indexOf('!') + 1) : printArea;
            CellRangeAddress area = CellRangeAddress.valueOf(rangeRef);
            assertEquals(0, area.getFirstRow(), "打印区从首行 A1 开始");
            assertEquals(0, area.getFirstColumn(), "打印区从首列 A 开始");
            assertTrue(area.getLastColumn() >= 11, "打印区仍覆盖宽块最宽物理列");
        }
    }
}
