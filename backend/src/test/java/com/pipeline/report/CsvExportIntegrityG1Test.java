package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;

import com.pipeline.report.adapter.port.FetchPageResponse;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pipeline.report.adapter.port.ExternalFetchPort;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.identity.UserContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * G1 反例（后端，真实 HTTP 协议层）：封堵 P0-01 分份明细 CSV 错期与 P0-02 查询资料全量 CSV 静默少行。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:csv_export_g1_http;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1",
        "report.query.csv-max-rows=1000"
})
@AutoConfigureMockMvc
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

    /** 支持按页切片的可控分页假适配器（查询接口每页 500 行）。 */
    static class FakeExternalFetchAdapter implements ExternalFetchPort {
        private List<String> expectedFields = List.of();
        private List<Map<String, Object>> rows = List.of();

        void respondWithRows(List<String> fields, List<Map<String, Object>> rows) {
            this.expectedFields = fields;
            this.rows = rows;
        }

        @Override
        public FetchPageResponse fetchPage(String resourceCode, Map<String, Object> params, int pageNo, int pageSize) {
            int total = rows.size();
            int safePageSize = Math.max(pageSize, 1);
            int totalPages = (total + safePageSize - 1) / safePageSize;
            totalPages = Math.max(1, totalPages);
            int from = Math.min((pageNo - 1) * safePageSize, total);
            int to = Math.min(from + safePageSize, total);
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

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MenuAuthPort authAdapter;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private FakeExternalFetchAdapter fakeAdapter;
    @Autowired private JdbcTemplate jdbc;

    // P0-01：按周期分份资料非末年全量跨页读取必须 100% 命中目标年数据，零末年混入。
    @Test
    void splitDetailCrossPageReadReturnsOnlyTargetYearData() throws Exception {
        UserContext.set(authAdapter.loadUserByUsername("admin"));
        long rel = registerSplitDetailMaterial("G1-P01");

        // 2023 年灌 250 行（> 默认页长 100，共 3 页），2024/2025 各灌 120 行（均 > 默认页长 100），特征各异
        saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of("periodKey", "YEAR:2023", "rows", splitRows("2023", 250)));
        saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of("periodKey", "YEAR:2024", "rows", splitRows("2024", 120)));
        saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of("periodKey", "YEAR:2025", "rows", splitRows("2025", 120)));
        UserContext.clear();

        // 逐页读取 2023 年数据（pageSize 默认 100），验证每页 100% 为 2023 且 total 恰为 250
        int accumulated = 0;
        for (int page = 1; page <= 3; page++) {
            MvcResult res = mvc.perform(get("/api/v1/materials/" + rel)
                            .header("X-User", "admin")
                            .param("blockKey", "BLK_DTL")
                            .param("periodKey", "YEAR:2023")
                            .param("pageNum", String.valueOf(page)))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode root = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertEquals("YEAR:2023", root.path("data").path("periodKey").asText());
            JsonNode rows = root.path("data").path("data").path("rows");
            assertEquals(250, root.path("data").path("data").path("total").asInt());
            for (JsonNode r : rows) {
                String contractNo = r.path("values").path("contractNo").asText();
                assertTrue(contractNo.startsWith("2023-"), "非末年数据不得混入 2023 年分页: " + contractNo);
                accumulated++;
            }
        }
        assertEquals(250, accumulated, "2023 年应完整跨页读取 250 行");
    }

    // P0-02：501 行查询资料（默认页长 20）在第 2 页场景下全量导出精确输出 501 行 UTF-8 BOM CSV。
    @Test
    void queryCsv501RowsExportsFullUtf8BomCsv() throws Exception {
        long northRel = registerQueryMaterial("G1-P02-501");
        fakeAdapter.respondWithRows(QUERY_FIELDS, buildQueryRows(501));

        // 先模拟前端翻至第 2 页（pageSize=20），确认分页查询仅返回 20 行但 total=501
        MvcResult page2Res = mvc.perform(post("/api/v1/materials/" + northRel + "/query")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pageNum\":2,\"pageSize\":20,\"compIds\":[\"ORG_NORTH\"],\"filters\":{}}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode page2Root = objectMapper.readTree(page2Res.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(501, page2Root.path("data").path("total").asInt());
        assertEquals(20, page2Root.path("data").path("rows").size());

        // 随后在第 2 页场景下发起服务端全量 CSV 导出（StreamingResponseBody 异步写出）
        MvcResult asyncRes = mvc.perform(post("/api/v1/materials/" + northRel + "/query/export-csv")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"compIds\":[\"ORG_NORTH\"],\"filters\":{}}"))
                .andExpect(request().asyncStarted())
                .andReturn();
        MvcResult res = mvc.perform(asyncDispatch(asyncRes))
                .andExpect(status().isOk())
                .andReturn();

        String contentType = res.getResponse().getContentType();
        assertNotNull(contentType);
        assertTrue(contentType.contains("text/csv"), "Content-Type 应为 text/csv，实际: " + contentType);
        byte[] bytes = res.getResponse().getContentAsByteArray();
        assertTrue(bytes.length > 3);
        assertEquals(0xEF, bytes[0] & 0xFF);
        assertEquals(0xBB, bytes[1] & 0xFF);
        assertEquals(0xBF, bytes[2] & 0xFF);

        String csv = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        String[] lines = csv.split("\r\n");
        assertEquals(502, lines.length, "应精确输出 1 行表头 + 501 行业务数据，绝不静默少行");
        assertTrue(lines[0].contains("合同编号"));
        assertTrue(lines[1].contains("HT-0001"));
        assertTrue(lines[501].contains("HT-0501"));
    }

    // P0-02：超过 report.query.csv-max-rows 上限时立即中止拉取并返回 HTTP 400 + VALIDATION_ERROR。
    @Test
    void queryCsvExceedsMaxRowsReturns400ValidationError() throws Exception {
        long northRel = registerQueryMaterial("G1-P02-LIMIT");
        // csv-max-rows 覆盖为 1000，构造 1001 行触发上限
        fakeAdapter.respondWithRows(QUERY_FIELDS, buildQueryRows(1001));

        mvc.perform(post("/api/v1/materials/" + northRel + "/query/export-csv")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    // P0-02：非管辖单位调用导出返回 HTTP 403 + FORBIDDEN。
    @Test
    void queryCsvNonManagedUnitReturns403Forbidden() throws Exception {
        long northRel = registerQueryMaterial("G1-P02-FORBID");
        fakeAdapter.respondWithRows(QUERY_FIELDS, buildQueryRows(5));

        mvc.perform(post("/api/v1/materials/" + northRel + "/query/export-csv")
                        .header("X-User", "east_filler")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    // ---- 辅助 ----

    /** 创建按周期分份（IS_COM_ANN=1）的明细资料实例，返回 ORG_EAST 实例主键。 */
    private long registerSplitDetailMaterial(String code) {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_DTL");
        block.put("blockName", "合同明细");
        block.put("tableType", "DETAIL");
        block.put("storageMode", "DTL_JSON");
        block.put("queryConfig", new LinkedHashMap<String, Object>());
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_NO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "exportable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amount", "fieldName", "金额", "dataType", "NUMBER", "exportable", true)
        ));
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code, "tmplName", code, "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", List.of(block)));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, code, code, "", verGid, List.of("ORG_EAST"), false);
        long sourceIndexGid = ((Number) reg.get("sourceIndexGid")).longValue();
        jdbc.update("UPDATE OOS_PC_SOURCE_INDEX SET IS_COM_ANN = 1 WHERE SOURCE_INDEX_GID = ?", sourceIndexGid);
        return jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE TASK_GID = 1001 AND DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'",
                Long.class, sourceIndexGid);
    }

    /** 注册查询类资料，返回 ORG_NORTH 实例主键。 */
    private long registerQueryMaterial(String code) {
        UserContext.set(authAdapter.loadUserByUsername("admin"));
        Long queryVerGid = templateCatalogService.ensureDefaultQueryTemplate();
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(
                1001L, code, code, "", queryVerGid, List.of("ORG_EAST", "ORG_NORTH"), false);
        long sourceIndexGid = ((Number) reg.get("sourceIndexGid")).longValue();
        Long rel = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT " +
                "WHERE TASK_GID = 1001 AND DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_NORTH'",
                Long.class, sourceIndexGid);
        UserContext.clear();
        return rel;
    }

    private static List<Map<String, Object>> splitRows(String year, int count) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            rows.add(Map.of("recordKey", "R" + i, "values", Map.of(
                    "contractNo", year + "-" + String.format("%04d", i),
                    // 金额以 BigDecimal 保留原始数值格式（含负数）
                    "amount", new BigDecimal("-123.45").add(BigDecimal.valueOf(i)).toPlainString())));
        }
        return rows;
    }

    private static List<Map<String, Object>> buildQueryRows(int count) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("compCode", "1002");
            row.put("compName", "华北管道分公司");
            row.put("contractNo", String.format("HT-%04d", i));
            row.put("customerName", "客户" + i);
            row.put("serviceType", "管线代维");
            row.put("revenueAmt", new BigDecimal("120.50").add(BigDecimal.valueOf(i)).toPlainString());
            row.put("taxRate", "0.06");
            row.put("remark", "行" + i);
            rows.add(row);
        }
        return rows;
    }
}
