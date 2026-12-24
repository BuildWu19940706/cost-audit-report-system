package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.template.domain.DefinitionCanonicalizer;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.task.application.RebindMigrationUseCase;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import com.pipeline.report.shared.error.ErrorCode;
import com.pipeline.report.shared.jdbc.JdbcDialectHelper;
import com.pipeline.report.shared.value.GidCodec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * G5 反例（后端，真实 HTTP 协议层 + 精确编解码）：封堵 P0-06 —— 19 位 GID 与高精度数值边界失真。
 *
 * <p>覆盖：</p>
 * <ul>
 *   <li>19 位 Snowflake GID 经 HTTP JSON 序列化为字符串而非裸数字（覆盖换版预检 frozenBlockers 与通用响应 /bindings）；</li>
 *   <li>{@link GidCodec} 精确把 JDBC 的 BigDecimal/Number/String 主键转 Long，并拒绝 BigInteger 越界 / 小数 / Double 静默截断；</li>
 *   <li>换版迁移 DATA_JSON 解析（parseMapExact）与模板哈希规范化（canonicalizeForHash）逐字符无损；</li>
 *   <li>HTTP 请求体高精度十进制精确反序列化（{@code JsonCodec.configure} 开启 USE_BIG_DECIMAL_FOR_FLOATS）；</li>
 *   <li>{@code UserContext} 身份切换与清理；</li>
 *   <li>{@link ErrorCode} 号段映射与未预期异常返回 traceId 隐藏堆栈。</li>
 * </ul>
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:g5_gid_decimal;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("local")
class GidAndDecimalRoundTripG5Test {

    @Autowired private MockMvc mvc;
    @Autowired private MenuAuthPort users;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private RebindMigrationUseCase rebindMigrationUseCase;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private JdbcTemplate jdbc;

    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void loginAdmin() {
        login("admin");
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    private void login(String username) {
        UserContext.set(users.loadUserByUsername(username));
    }

    @Test
    @SuppressWarnings("unchecked")
    void frozenBlockersSerializesGidAsJsonString() throws Exception {
        Map<String, Object> v1 = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "G5_FROZEN",
                "tmplName", "G5 冻结换版",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "BLK_DIM", "blockName", "维度块",
                        "tableType", "DIMENSION", "storageMode", "DIM_JSON"))
        ));
        long tmplGid = ((Number) v1.get("tmplGid")).longValue();
        long ver1Gid = ((Number) v1.get("tmplVersionGid")).longValue();
        templatePublishService.publishDraft(ver1Gid, ((Number) v1.get("draftRev")).intValue(), "PUB-G5-V1");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(
                1001L, "G5-FROZEN", "冻结换版资料", "", ver1Gid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long eastRel = findRelUnitGid(2001L, "G5-FROZEN", "ORG_EAST");

        // 冻结该实例，触发 previewRebind 的 frozenBlockers
        jdbc.update("UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET IS_FROZEN = 1 WHERE REL_UNIT_GID = ?", eastRel);

        Map<String, Object> draftV2 = templateDraftService.createDraftFromPublished(tmplGid, ver1Gid);
        long ver2Gid = ((Number) draftV2.get("tmplVersionGid")).longValue();
        templatePublishService.publishDraft(ver2Gid, ((Number) draftV2.get("draftRev")).intValue(), "PUB-G5-V2");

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
    @SuppressWarnings("unchecked")
    void genericHttpResponseSerializesGidAsString() throws Exception {
        Map<String, Object> v1 = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "G5_LIST", "tmplName", "G5 通用响应", "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "BLK_DIM", "blockName", "维度块",
                        "tableType", "DIMENSION", "storageMode", "DIM_JSON"))));
        long ver1Gid = ((Number) v1.get("tmplVersionGid")).longValue();
        templatePublishService.publishDraft(ver1Gid, ((Number) v1.get("draftRev")).intValue(), "PUB-G5-LIST");
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(
                1001L, "G5-LIST", "通用响应资料", "", ver1Gid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();

        MvcResult result = mvc.perform(get("/api/v1/tasks/1001/bindings").header("X-User", "admin"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = mapper.readTree(result.getResponse().getContentAsString());
        boolean found = false;
        for (JsonNode item : root.path("data")) {
            JsonNode gid = item.path("bindingGid");
            if (gid.isTextual() && gid.asText().equals(String.valueOf(bindingGid))) {
                found = true;
                assertEquals(19, gid.asText().length(), "bindingGid 应为 19 位字符串");
                break;
            }
        }
        assertTrue(found, "通用响应中 bindingGid 必须为 JSON 字符串: " + root);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rebindMigrationPreservesHighPrecisionAmountInDataJson() {
        // V1：公共明细块 DTL_JSON，含 TEXT 字段 oldCode 与 NUMBER 字段 keepAmt
        Map<String, Object> v1 = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "G5_MIGRATE", "tmplName", "G5 换版精度迁移", "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "BLK_DTL", "blockName", "明细块",
                        "tableType", "DETAIL", "storageMode", "DTL_JSON"))));
        long tmplGid = ((Number) v1.get("tmplGid")).longValue();
        long ver1Gid = ((Number) v1.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v1Blocks = (List<Map<String, Object>>) v1.get("blocks");
        v1Blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_CODE", "fieldCode", "oldCode", "fieldName", "编码",
                        "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "keepAmt", "fieldName", "金额",
                        "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        Map<String, Object> savedV1 = templateDraftService.saveDraft(ver1Gid, Map.of("blocks", v1Blocks));
        templatePublishService.publishDraft(ver1Gid, ((Number) savedV1.get("draftRev")).intValue(), "PUB-G5M-V1");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(
                1001L, "G5-MIGRATE", "精度迁移资料", "", ver1Gid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long eastRel = findRelUnitGid(2001L, "G5-MIGRATE", "ORG_EAST");

        login("east_filler");
        saveBlockUseCase.saveBlockData(eastRel, "BLK_DTL", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("oldCode", "HT-2025", "keepAmt", "1234567890123456.78")))
        ));
        // 直接注入 JSON 数字，使换版迁移走 parseMapExact 精确反序列化（旧实现 parseMap 会退化为 double）
        jdbc.update("UPDATE OOS_PC_RPT_DTL_DATA SET DATA_JSON = ? WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ?",
                "{\"oldCode\":\"HT-2025\",\"keepAmt\":1234567890123456.78}", eastRel, "BLK_DTL");

        // V2：oldCode 改码 newCode，触发真实换版迁移
        login("admin");
        Map<String, Object> draftV2 = templateDraftService.createDraftFromPublished(tmplGid, ver1Gid);
        long ver2Gid = ((Number) draftV2.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v2Blocks = (List<Map<String, Object>>) draftV2.get("blocks");
        v2Blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_CODE", "fieldCode", "newCode", "fieldName", "编码",
                        "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "keepAmt", "fieldName", "金额",
                        "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        Map<String, Object> savedV2 = templateDraftService.saveDraft(ver2Gid, Map.of("blocks", v2Blocks));
        templatePublishService.publishDraft(ver2Gid, ((Number) savedV2.get("draftRev")).intValue(), "PUB-G5M-V2");

        Map<String, Object> preview = rebindMigrationUseCase.previewRebind(bindingGid, ver2Gid);
        rebindMigrationUseCase.adoptMigration(bindingGid, ((Number) preview.get("migrationGid")).longValue(), "MIG-G5M");

        String dataJson = jdbc.queryForObject(
                "SELECT DATA_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ?",
                String.class, eastRel, "BLK_DTL");
        assertTrue(dataJson.contains("1234567890123456.78"), "18 位金额应逐字符无损: " + dataJson);
        assertFalse(dataJson.contains("1234567890123456.8"), "金额不得退化为 double 舍入: " + dataJson);
    }

    @Test
    void gidCodecConvertsBigDecimalNumberAndStringExactly() {
        String gid = "1000000000000000001";
        assertEquals(Long.parseLong(gid), GidCodec.toLong(new BigDecimal(gid)));
        assertEquals(Long.parseLong(gid), GidCodec.toLong(Long.parseLong(gid)));
        assertEquals(7L, GidCodec.toLong(Integer.valueOf(7)));
        assertEquals(Long.parseLong(gid), GidCodec.toLong(gid));
        assertEquals(gid, GidCodec.toPlainString(new BigDecimal(gid)));
        assertNull(GidCodec.toLong(null));
    }

    @Test
    void gidCodecRejectsOverflowFractionAndDouble() {
        // BigInteger 越界
        assertThrows(ArithmeticException.class,
                () -> GidCodec.toLong(new java.math.BigInteger("99999999999999999999")));
        // BigDecimal 含非零小数
        assertThrows(ArithmeticException.class, () -> GidCodec.toLong(new BigDecimal("1.5")));
        // Double / Float 拒绝静默截断
        assertThrows(IllegalArgumentException.class, () -> GidCodec.toLong(1.5d));
        assertThrows(IllegalArgumentException.class, () -> GidCodec.toLong(1.5f));
        // String 非数字 / 越界
        assertThrows(NumberFormatException.class, () -> GidCodec.toLong("abc"));
        assertThrows(NumberFormatException.class, () -> GidCodec.toLong("99999999999999999999"));
    }

    @Test
    void parseMapExactPreservesHighPrecisionDecimal() {
        Map<String, Object> parsed = JsonCodec.parseMapExact("{\"amt\":1234567890123456.78}");
        Object amt = parsed.get("amt");
        assertInstanceOf(BigDecimal.class, amt, "浮点必须精确反序列化为 BigDecimal");
        assertEquals(0, new BigDecimal("1234567890123456.78").compareTo((BigDecimal) amt));
        String json = JsonCodec.toJson(parsed);
        assertTrue(json.contains("1234567890123456.78"), "金额应逐字符无损: " + json);
        assertFalse(json.contains("1234567890123456.8"), "金额不得退化为 double 舍入: " + json);
    }

    @Test
    void httpMapperConfigureEnablesHighPrecisionDecimalAndLongToString() throws Exception {
        Jackson2ObjectMapperBuilder builder = new Jackson2ObjectMapperBuilder();
        JsonCodec.configure(builder);
        ObjectMapper http = builder.build();
        // HTTP 请求体高精度十进制反序列化不退化为 double
        Map<String, Object> body = http.readValue("{\"amt\":1234567890123456.78}", new TypeReference<>() {});
        Object amt = body.get("amt");
        assertInstanceOf(BigDecimal.class, amt, "HTTP 请求体小数必须反序列化为 BigDecimal");
        assertEquals(0, new BigDecimal("1234567890123456.78").compareTo((BigDecimal) amt));
        // HTTP 响应 Long -> JSON 字符串
        String json = http.writeValueAsString(Map.of("gid", 1000000000000000001L));
        assertEquals("{\"gid\":\"1000000000000000001\"}", json);
    }

    @Test
    void templateHashNormalizationPreservesHighPrecisionDecimal() throws Exception {
        Object result = DefinitionCanonicalizer.canonicalize(new BigDecimal("1234567890123456.78"));
        assertInstanceOf(BigDecimal.class, result, "哈希规范化结果必须为 BigDecimal 而非 double");
        assertEquals(0, new BigDecimal("1234567890123456.78").compareTo((BigDecimal) result));
    }

    @Test
    void userContextReplacesAndClearsIdentity() {
        try {
            com.pipeline.report.shared.identity.CurrentUser admin = com.pipeline.report.shared.identity.CurrentUser.builder()
                    .userId(9L).username("admin").displayName("管理员").compId("ORG_HQ")
                    .roles(Set.of("ADMIN")).menus(Set.of("TASK_SETTING")).build();
            // common set -> shared 读到同一用户
            UserContext.set(admin);
            com.pipeline.report.shared.identity.CurrentUser sharedUser =
                    com.pipeline.report.shared.identity.UserContext.require();
            assertEquals("admin", sharedUser.getUsername());
            assertEquals("ORG_HQ", sharedUser.getCompId());
            // shared set -> common 读到同一用户
            com.pipeline.report.shared.identity.CurrentUser filler =
                    com.pipeline.report.shared.identity.CurrentUser.builder()
                            .username("east_filler").compId("ORG_EAST").build();
            com.pipeline.report.shared.identity.UserContext.set(filler);
            assertEquals("east_filler", UserContext.require().getUsername());
            // shared clear -> common 同步清空
            com.pipeline.report.shared.identity.UserContext.clear();
            assertNull(UserContext.get());
            // common set 后 common clear -> shared 同步清空
            UserContext.set(admin);
            UserContext.clear();
            assertNull(com.pipeline.report.shared.identity.UserContext.get());
        } finally {
            UserContext.clear();
        }
    }

    @Test
    void jdbcDialectHelperDistinguishesDialects() {
        JdbcDialectHelper h2 = new JdbcDialectHelper("h2");
        JdbcDialectHelper gauss = new JdbcDialectHelper("gaussdb");
        assertFalse(h2.isGaussDb());
        assertTrue(gauss.isGaussDb());
        assertEquals("DATA_JSON", h2.jsonCastExpression("DATA_JSON"));
        assertEquals("DATA_JSON::jsonb", gauss.jsonCastExpression("DATA_JSON"));
        assertEquals("{}", gauss.bindJsonParameter(null));
        assertEquals("{}", h2.bindJsonParameter("  "));
        assertEquals("{\"a\":1}", h2.bindJsonParameter("{\"a\":1}"));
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
        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, dataVersionGid, List.of(compId));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> costMonitorId.equals(item.get("costMonitorId")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }
}
