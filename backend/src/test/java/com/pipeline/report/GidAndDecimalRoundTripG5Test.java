package com.pipeline.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.JsonUtils;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.task.TaskBindingService;
import com.pipeline.report.module.template.TemplateService;
import com.pipeline.report.shared.error.ErrorCode;
import com.pipeline.report.shared.value.GidCodec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * G5 反例（后端，真实 HTTP 协议层 + 精确编解码）：封堵 P0-06 —— 19 位 GID 与高精度数值边界失真。
 *
 * <p>覆盖：</p>
 * <ul>
 *   <li>19 位 Snowflake GID 经 HTTP JSON 序列化为字符串而非裸数字（覆盖换版预检 frozenBlockers）；</li>
 *   <li>{@link GidCodec} 精确把 JDBC 的 BigDecimal/Number/String 主键转 Long，杜绝精度丢失；</li>
 *   <li>换版迁移 DATA_JSON 解析（parseMapExact）与模板哈希规范化（canonicalizeForHash）逐字符无损；</li>
 *   <li>{@link ErrorCode} 号段映射与未预期异常返回 traceId 隐藏堆栈。</li>
 * </ul>
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:g5_gid_decimal;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("local")
class GidAndDecimalRoundTripG5Test {

    @Autowired private MockMvc mvc;
    @Autowired private MenuAuthAdapter users;
    @Autowired private TemplateService templates;
    @Autowired private TaskBindingService bindings;
    @Autowired private MaterialFillService fill;
    @Autowired private JdbcTemplate jdbc;

    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void loginAdmin() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void frozenBlockersSerializesGidAsJsonString() throws Exception {
        Map<String, Object> v1 = templates.createTemplate(Map.of(
                "tmplCode", "G5_FROZEN",
                "tmplName", "G5 冻结换版",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "BLK_DIM", "blockName", "维度块",
                        "tableType", "DIMENSION", "storageMode", "DIM_JSON"))
        ));
        long tmplGid = ((Number) v1.get("tmplGid")).longValue();
        long ver1Gid = ((Number) v1.get("tmplVersionGid")).longValue();
        templates.publishDraft(ver1Gid, ((Number) v1.get("draftRev")).intValue(), "PUB-G5-V1");

        Map<String, Object> reg = bindings.registerNewMaterial(
                1001L, "G5-FROZEN", "冻结换版资料", "", ver1Gid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long eastRel = findRelUnitGid(2001L, "G5-FROZEN", "ORG_EAST");

        // 冻结该实例，触发 previewRebind 的 frozenBlockers
        jdbc.update("UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET IS_FROZEN = 1 WHERE REL_UNIT_GID = ?", eastRel);

        Map<String, Object> draftV2 = templates.createDraftFromPublished(tmplGid, ver1Gid);
        long ver2Gid = ((Number) draftV2.get("tmplVersionGid")).longValue();
        templates.publishDraft(ver2Gid, ((Number) draftV2.get("draftRev")).intValue(), "PUB-G5-V2");

        MvcResult result = mvc.perform(post("/api/v1/bindings/" + bindingGid + "/preview")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetVersionGid\":" + ver2Gid + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canAdopt").value(false))
                .andExpect(jsonPath("$.data.frozenBlockers").isArray())
                .andReturn();

        JsonNode root = mapper.readTree(result.getResponse().getContentAsString());
        JsonNode gidNode = root.path("data").path("frozenBlockers").get(0).path("relUnitGid");
        // GID 必须为 JSON 字符串（而非裸数字），且逐字符等于 19 位主键
        assertTrue(gidNode.isTextual(), "frozenBlockers.relUnitGid 必须是 JSON 字符串而非数字: " + gidNode);
        assertEquals(String.valueOf(eastRel), gidNode.asText());
        assertEquals(19, gidNode.asText().length(), "GID 应为 19 位 NUMERIC(19) 主键");
    }

    @Test
    void gidCodecConvertsBigDecimalNumberAndStringExactly() {
        String gid = "1000000000000000001";
        assertEquals(Long.parseLong(gid), GidCodec.toLong(new BigDecimal(gid)));
        assertEquals(Long.parseLong(gid), GidCodec.toLong(Long.parseLong(gid)));
        assertEquals(Long.parseLong(gid), GidCodec.toLong(gid));
        assertEquals(gid, GidCodec.toPlainString(new BigDecimal(gid)));
        assertNull(GidCodec.toLong(null));
    }

    @Test
    void parseMapExactPreservesHighPrecisionDecimal() {
        Map<String, Object> parsed = JsonUtils.parseMapExact("{\"amt\":1234567890123456.78}");
        Object amt = parsed.get("amt");
        assertInstanceOf(BigDecimal.class, amt, "浮点必须精确反序列化为 BigDecimal");
        assertEquals(0, new BigDecimal("1234567890123456.78").compareTo((BigDecimal) amt));
        String json = JsonUtils.toJson(parsed);
        assertTrue(json.contains("1234567890123456.78"), "金额应逐字符无损: " + json);
        assertFalse(json.contains("1234567890123456.8"), "金额不得退化为 double 舍入: " + json);
    }

    @Test
    void templateHashNormalizationPreservesHighPrecisionDecimal() throws Exception {
        Method canonicalize = TemplateService.class.getDeclaredMethod("canonicalizeForHash", Object.class);
        canonicalize.setAccessible(true);
        Object result = canonicalize.invoke(templates, new BigDecimal("1234567890123456.78"));
        assertInstanceOf(BigDecimal.class, result, "哈希规范化结果必须为 BigDecimal 而非 double");
        assertEquals(0, new BigDecimal("1234567890123456.78").compareTo((BigDecimal) result));
    }

    @Test
    void errorCodeMapsExpectedStatuses() {
        assertEquals(HttpStatus.UNAUTHORIZED, ErrorCode.fromCode("UNAUTHORIZED").status());
        assertEquals(HttpStatus.FORBIDDEN, ErrorCode.fromCode("FORBIDDEN").status());
        assertEquals(HttpStatus.FORBIDDEN, ErrorCode.fromCode("PROXY_FILL_FORBIDDEN").status());
        assertEquals(HttpStatus.NOT_FOUND, ErrorCode.fromCode("NOT_FOUND").status());
        assertEquals(HttpStatus.CONFLICT, ErrorCode.fromCode("DUPLICATE_KEY").status());
        assertEquals(HttpStatus.CONFLICT, ErrorCode.fromCode("REV_CONFLICT").status());
        assertEquals(HttpStatus.BAD_REQUEST, ErrorCode.fromCode("VALIDATION_ERROR").status());
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.fromCode("INTERNAL_ERROR").status());
        // 历史别名 EXPIRED -> PREVIEW_EXPIRED
        assertEquals(ErrorCode.PREVIEW_EXPIRED, ErrorCode.fromCode("EXPIRED"));
        // 未命中查表兜底 -> 400（与原硬编码 switch default 一致）
        assertEquals(HttpStatus.BAD_REQUEST, ErrorCode.fromCode("SOME_UNKNOWN_CODE").status());
        assertTrue(ErrorCode.fromCode("REV_CONFLICT").retryable());
        assertFalse(ErrorCode.fromCode("FROZEN").retryable());
    }

    @Test
    void unexpectedExceptionHidesStackAndReturnsTraceId() throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/bindings/1/preview")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetVersionGid\":\"not-a-number\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.context.traceId").isNotEmpty())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        assertFalse(body.contains("NumberFormatException"), "未预期异常不得外泄异常类名: " + body);
        assertFalse(body.contains("at com.pipeline.report"), "未预期异常不得外泄堆栈: " + body);
    }

    @SuppressWarnings("unchecked")
    private long findRelUnitGid(long dataVersionGid, String costMonitorId, String compId) {
        Map<String, Object> listed = fill.listMaterials(1001L, dataVersionGid, List.of(compId));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> costMonitorId.equals(item.get("costMonitorId")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }
}
