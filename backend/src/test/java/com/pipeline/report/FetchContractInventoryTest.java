package com.pipeline.report;

import com.pipeline.report.adapter.port.FetchPageResponse;

import com.pipeline.report.adapter.port.ExternalFetchPort;
import com.pipeline.report.shared.jdbc.JsonCodec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 取数接口契约盘点：每个启用的 FETCH_API 必须在 OOS_PC_RPT_RESOURCE 声明 returnFields，
 * 且 MockExternalFetchAdapter 声明的返回字段与契约一致；缺契约的接口不应只靠适配器硬编码字段存在。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:fetch_contract_inventory;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
class FetchContractInventoryTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ExternalFetchPort adapter;

    @SuppressWarnings("unchecked")
    @Test
    void auditCaliberBasicIndicatorsIsRegisteredAsFetchApiWithContract() {
        Long gid = jdbc.queryForObject(
                "SELECT RESOURCE_GID FROM OOS_PC_RPT_RESOURCE " +
                "WHERE RESOURCE_CODE = 'IF_MID_BASIC_INDICATORS_AUDIT' AND IS_ENABLED = 1",
                Long.class);
        assertEquals(8205L, gid);
        assertEquals("中台-基本情况财务指标接口（审定口径）", jdbc.queryForObject(
                "SELECT RESOURCE_NAME FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'IF_MID_BASIC_INDICATORS_AUDIT'",
                String.class));
        assertEquals("FETCH_API", jdbc.queryForObject(
                "SELECT RESOURCE_KIND FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'IF_MID_BASIC_INDICATORS_AUDIT'",
                String.class));

        String contractJson = jdbc.queryForObject(
                "SELECT CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'IF_MID_BASIC_INDICATORS_AUDIT'",
                String.class);
        Map<String, Object> contract = JsonCodec.parseMap(contractJson);
        assertEquals("DIMENSION", contract.get("mode"));
        assertEquals(List.of("compCode", "year"), contract.get("params"));
        assertEquals(List.of("itemCode", "itemName", "val2023", "val2024", "val2025", "remark"),
                contract.get("returnFields"));

        FetchPageResponse response = adapter.fetchPage(
                "IF_MID_BASIC_INDICATORS_AUDIT", Map.of("compCode", "1001", "year", "2025"), 1, 200);
        assertTrue(response.isSuccess());
        assertFalse(response.getRows().isEmpty());
        assertEquals(contract.get("returnFields"), response.getExpectedFields());
        assertTrue(response.getRows().get(0).keySet().containsAll((List<String>) contract.get("returnFields")));
    }

    @SuppressWarnings("unchecked")
    @Test
    void everyEnabledFetchApiContractMatchesMockAdapterReturnFields() {
        List<Map<String, Object>> resources = jdbc.queryForList(
                "SELECT RESOURCE_CODE, CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE " +
                "WHERE RESOURCE_KIND = 'FETCH_API' AND IS_ENABLED = 1 ORDER BY RESOURCE_CODE");
        assertFalse(resources.isEmpty());

        for (Map<String, Object> resource : resources) {
            String code = String.valueOf(resource.get("RESOURCE_CODE"));
            Map<String, Object> contract = JsonCodec.parseMap(resource.get("CONTRACT_JSON"));
            Object rawFields = contract.get("returnFields");
            assertTrue(rawFields instanceof List<?> fields && !fields.isEmpty(), code + " 契约缺少 returnFields");
            List<String> fields = ((List<?>) rawFields).stream().map(String::valueOf).toList();

            FetchPageResponse response = adapter.fetchPage(
                    code, Map.of("compCode", "1001", "year", "2025"), 1, 200);
            assertTrue(response.isSuccess(), code);
            assertFalse(response.getRows().isEmpty(), code + " Mock 未返回数据");
            assertEquals(fields, response.getExpectedFields(), code + " Mock 字段与契约不一致");
            for (Map<String, Object> row : response.getRows()) {
                assertTrue(row.keySet().containsAll(fields), code + " 返回行缺少契约字段：" + row.keySet());
            }
        }
    }
}
