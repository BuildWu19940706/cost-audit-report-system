package com.pipeline.report;

import com.pipeline.report.adapter.ExternalFetchAdapter;
import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.fill.MaterialController;
import com.pipeline.report.module.task.TaskBindingService;
import com.pipeline.report.module.template.TemplateService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G1 反例（后端）：查询资料全量 CSV 受控导出完整性。
 * <ul>
 *   <li>构造 501 行查询结果（默认页长 20，服务端按 500 行/页分两页拉取），全量导出精确输出 501 行 UTF-8 BOM CSV；</li>
 *   <li>构造超过 report.query.csv-max-rows 上限（本测试覆盖为 1000）场景，返回 VALIDATION_ERROR 绝不静默截断；</li>
 *   <li>非管辖单位调用导出被 FORBIDDEN 拦截。</li>
 * </ul>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:csv_export_g1;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1",
        "report.query.csv-max-rows=1000"
})
@ActiveProfiles("local")
@Import(CsvExportIntegrityG1Test.FakeFetchConfig.class)
class CsvExportIntegrityG1Test {

    @TestConfiguration
    static class FakeFetchConfig {
        @Bean
        @Primary
        FakeExternalFetchAdapter fakeExternalFetchAdapter() {
            return new FakeExternalFetchAdapter();
        }
    }

    /** 支持按页切片的可控分页假适配器（默认查询接口每页 500 行）。 */
    static class FakeExternalFetchAdapter implements ExternalFetchAdapter {
        private List<String> expectedFields = List.of();
        private List<Map<String, Object>> rows = List.of();

        void respondWithRows(List<String> fields, List<Map<String, Object>> rows) {
            this.expectedFields = fields;
            this.rows = rows;
        }

        @Override
        public FetchPageResponse fetchPage(String resourceCode, Map<String, Object> params, int pageNo, int pageSize) {
            int total = rows.size();
            int totalPages = Math.max(1, (int) Math.ceil((double) total / Math.max(pageSize, 1)));
            int from = Math.min((pageNo - 1) * pageSize, total);
            int to = Math.min(from + pageSize, total);
            List<Map<String, Object>> pageRows = new ArrayList<>(rows.subList(from, to));
            return FetchPageResponse.builder()
                    .success(true)
                    .sourceBatch("G1-BATCH")
                    .pageNo(pageNo)
                    .totalPages(totalPages)
                    .totalCount(total)
                    .hasMore(pageNo < totalPages)
                    .expectedFields(expectedFields)
                    .rows(pageRows)
                    .build();
        }
    }

    private static final List<String> QUERY_FIELDS = List.of(
            "contractNo", "customerName", "serviceType", "revenueAmt", "taxRate", "remark");

    @Autowired private MenuAuthAdapter authAdapter;
    @Autowired private TemplateService templateService;
    @Autowired private TaskBindingService taskBindingService;
    @Autowired private MaterialController materialController;
    @Autowired private FakeExternalFetchAdapter fakeAdapter;
    @Autowired private JdbcTemplate jdbc;

    private Long northRel;

    @BeforeEach
    void setUp() {
        UserContext.set(authAdapter.loadUserByUsername("admin"));
        Long queryVerGid = templateService.ensureDefaultQueryTemplate();
        Map<String, Object> reg = taskBindingService.registerNewMaterial(
                1001L, "G1-QRY-CSV", "G1查询导出资料", "", queryVerGid, List.of("ORG_EAST", "ORG_NORTH"), false);
        long sourceIndexGid = ((Number) reg.get("sourceIndexGid")).longValue();
        northRel = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT " +
                "WHERE TASK_GID = 1001 AND DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_NORTH'",
                Long.class, sourceIndexGid);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void queryCsv501RowsAcrossPagesExportsFullUtf8BomCsv() {
        fakeAdapter.respondWithRows(QUERY_FIELDS, buildRows(501));
        ResponseEntity<byte[]> resp = materialController.exportQueryCsv(northRel, Map.of());
        assertNotNull(resp);
        assertEquals(200, resp.getStatusCodeValue());
        byte[] bytes = resp.getBody();
        assertNotNull(bytes);

        // UTF-8 BOM 前缀 EF BB BF
        assertEquals(0xEF, bytes[0] & 0xFF);
        assertEquals(0xBB, bytes[1] & 0xFF);
        assertEquals(0xBF, bytes[2] & 0xFF);

        String csv = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        String[] lines = csv.split("\r\n");
        // 1 行表头 + 501 行数据
        assertEquals(502, lines.length, "应精确输出 501 行数据 + 1 行表头，绝不静默少行");
        // 首行表头包含全部 6 个字段名
        assertTrue(lines[0].contains("合同编号"));
        assertTrue(lines[0].contains("备注说明"));
        // 首条与末条数据行完整性
        assertTrue(lines[1].contains("HT-0001"), "首条数据应来自第 1 页");
        assertTrue(lines[501].contains("HT-0501"), "末条数据应跨页完整输出");
    }

    @Test
    void queryCsvExceedsMaxRowsRejectsWithValidationError() {
        // csv-max-rows 覆盖为 1000，构造 1001 行触发上限拒止
        fakeAdapter.respondWithRows(QUERY_FIELDS, buildRows(1001));
        BizException ex = assertThrows(BizException.class,
                () -> materialController.exportQueryCsv(northRel, Map.of()));
        assertEquals("VALIDATION_ERROR", ex.getCode());
    }

    @Test
    void queryCsvNonManagedUnitIsForbidden() {
        fakeAdapter.respondWithRows(QUERY_FIELDS, buildRows(5));
        UserContext.set(authAdapter.loadUserByUsername("east_filler"));
        BizException ex = assertThrows(BizException.class,
                () -> materialController.exportQueryCsv(northRel, Map.of()));
        assertEquals("FORBIDDEN", ex.getCode());
    }

    private static List<Map<String, Object>> buildRows(int count) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("contractNo", String.format("HT-%04d", i));
            row.put("customerName", "客户" + i);
            row.put("serviceType", "管线代维");
            row.put("revenueAmt", String.valueOf(120.50 + i));
            row.put("taxRate", "0.06");
            row.put("remark", "行" + i);
            rows.add(row);
        }
        return rows;
    }
}
