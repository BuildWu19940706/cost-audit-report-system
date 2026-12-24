package com.pipeline.report;
import com.pipeline.report.module.template.application.TemplateExcelImportService;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.template.application.EntityCatalogSyncService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-016：实体目录配置化同步。
 * <p>夹具 {@code src/test/resources/entity-catalogs/sync-fixture.json} 声明 8001/8002/8003 三个真实目录，
 * 外加“物理列不存在（整条跳过）”与“类型族不一致 + 废弃列（软告警照常写入）”两个样例；
 * 运行时再补两条库内未声明目录，验证“被引用保留 / 无引用禁用”。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr016_catalog;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1",
        "report.entity-catalog-path=src/test/resources/entity-catalogs/sync-fixture.json"
})
@ActiveProfiles("local")
@Transactional
class Cr016EntityCatalogSyncTest {

    private static final Pattern CONTRACT_RE = Pattern.compile("SET CONTRACT_JSON = '(\\{.*?\\})',", Pattern.DOTALL);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String FIXTURE = "src/test/resources/entity-catalogs/sync-fixture.json";

    @Autowired EntityCatalogSyncService syncService;
    @Autowired TemplateExcelImportService templateExcelImportService;
    @Autowired MenuAuthPort users;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    // @rule AT89
    void setUp() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void declaredColumnsMatchV14ContractExactly() throws Exception {
        Map<Long, Map<String, Object>> declared = declaredCatalogs();
        List<Map<String, Object>> contracts = readV14Contracts();
        assertEquals(3, contracts.size(), "V14 应声明 3 个实体目录");

        for (Map<String, Object> contract : contracts) {
            String table = String.valueOf(contract.get("table"));
            Map<String, Object> catalog = declared.values().stream()
                    .filter(c -> table.equals(c.get("table")))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("声明文件缺少物理表: " + table));
            assertEquals(contract.get("pk"), catalog.get("pk"), table + " 主键应与 V14 一致");

            List<Map<String, Object>> expect = castList(contract.get("columns"));
            List<Map<String, Object>> actual = castList(catalog.get("columns"));
            assertEquals(expect.size(), actual.size(), table + " 列数应与 V14 一致");
            for (int i = 0; i < expect.size(); i++) {
                Map<String, Object> e = expect.get(i);
                Map<String, Object> a = actual.get(i);
                String where = table + " 第 " + (i + 1) + " 列 [" + e.get("code") + "]";
                for (String key : List.of("code", "name", "type", "maxLength", "precision", "scale",
                        "dictCode", "defaultVisible", "defaultExportable")) {
                    assertEquals(e.get(key), a.get(key), where + " 的 " + key + " 应与 V14 一致");
                }
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    // @rule AT89
    void syncAppliesDeclaredCatalogsIdempotentlyAndSkipsBrokenEntry() {
        Map<String, Object> first = syncService.sync();
        assertEquals("SYNCED", first.get("status"));
        assertTrue(String.valueOf(first.get("filePath")).endsWith(FIXTURE),
                "filePath 应指向夹具: " + first.get("filePath"));

        Map<String, Map<String, Object>> byCode = new LinkedHashMap<>();
        for (Map<String, Object> c : (List<Map<String, Object>>) first.get("catalogs")) {
            byCode.put(String.valueOf(c.get("resourceCode")), c);
        }
        assertEquals("APPLIED", byCode.get("ENTITY_ACCOUNT_SUBJECT").get("status"));
        assertEquals("APPLIED", byCode.get("ENTITY_SPEC_ASSET").get("status"));
        assertEquals("APPLIED", byCode.get("ENTITY_SPEC_VOUCHER").get("status"));
        assertEquals("SKIPPED", byCode.get("ENTITY_GHOST_COL").get("status"));
        assertTrue(String.valueOf(byCode.get("ENTITY_GHOST_COL").get("reason")).contains("GHOST_COL"),
                "跳过的目录必须说明缺失列");
        assertEquals("APPLIED", byCode.get("ENTITY_SOFT_WARN").get("status"));
        assertFalse(((List<String>) byCode.get("ENTITY_SOFT_WARN").get("warnings")).isEmpty(),
                "类型族不一致应产生软告警但不阻断");
        assertEquals(4, ((Number) first.get("applied")).intValue());
        assertEquals(1, ((Number) first.get("skipped")).intValue());

        // 跳过时目录行与报表类型行一起跳过
        Integer ghostResource = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'ENTITY_GHOST_COL'", Integer.class);
        assertEquals(0, ghostResource);
        Integer ghostType = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_CUSTOM_TYPE WHERE TYPE_CODE = 'ENT_GHOST'", Integer.class);
        assertEquals(0, ghostType);

        Integer resources = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_KIND = 'ENTITY_CATALOG'", Integer.class);
        Integer types = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_CUSTOM_TYPE WHERE STORAGE_MODE = 'ENTITY'", Integer.class);
        assertEquals(4, resources, "四个声明有效的目录应各一行");
        assertEquals(4, types, "四个目录对应的报表类型应各一行");

        // 连续第二次同步：内容未变化不重复写库
        Map<String, Object> second = syncService.sync();
        assertEquals(resources, jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_KIND = 'ENTITY_CATALOG'", Integer.class));
        assertEquals(types, jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_CUSTOM_TYPE WHERE STORAGE_MODE = 'ENTITY'", Integer.class));
        Map<String, Object> account = ((List<Map<String, Object>>) second.get("catalogs")).stream()
                .filter(c -> "ENTITY_ACCOUNT_SUBJECT".equals(c.get("resourceCode")))
                .findFirst().orElseThrow();
        assertEquals(Boolean.FALSE, account.get("changed"));
        assertEquals("内容未变化，跳过写库", account.get("reason"));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'ENTITY_ACCOUNT_SUBJECT' " +
                        "AND RESOURCE_VERSION = '1.0'", Integer.class), "RESOURCE_VERSION 应固定 1.0 原地更新");
        assertEquals("catalog-sync", jdbc.queryForObject(
                "SELECT LS_MODIFIER FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'ENTITY_ACCOUNT_SUBJECT'", String.class));
        assertTrue(jdbc.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_CHANGE_LOG WHERE OBJECT_TYPE = 'ENTITY_CATALOG_SYNC'",
                        Integer.class) >= 1,
                "同步应写一条 ENTITY_CATALOG_SYNC 审计日志");
    }

    @Test
    @SuppressWarnings("unchecked")
    void deprecatedColumnIsKeptButForcedHidden() {
        syncService.sync();
        Map<String, Object> contract = JsonCodec.parseMap(jdbc.queryForObject(
                "SELECT CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'ENTITY_SOFT_WARN'", String.class));
        Map<String, Object> deprecated = castList(contract.get("columns")).stream()
                .filter(c -> "ACC_BOO_NAME".equals(c.get("code")))
                .findFirst().orElseThrow();
        assertEquals(Boolean.TRUE, deprecated.get("deprecated"));
        assertEquals(Boolean.FALSE, deprecated.get("defaultVisible"), "废弃列必须强制默认不可见");
    }

    @Test
    @SuppressWarnings("unchecked")
    // @rule AT89
    void undeclaredCatalogRetainedWhenReferencedAndDisabledOtherwise() {
        insertUndocumentedCatalog(9913L, "ENTITY_RETAINED", 1);
        insertUndocumentedCatalog(9914L, "ENTITY_DISABLED", 1);
        jdbc.update("INSERT INTO OOS_PC_RPT_CUSTOM_TYPE (TYPE_GID, TYPE_CODE, TYPE_NAME, TABLE_TYPE, STORAGE_MODE, " +
                        "RESOURCE_GID, DESCRIPTION, IS_BUILTIN) VALUES (9951, 'ENT_RETAINED', '保留目录类型', 'DETAIL', " +
                        "'ENTITY', 9913, '夹具', 0)");

        Map<String, Object> result = syncService.sync();
        List<Map<String, Object>> retained = (List<Map<String, Object>>) result.get("retained");
        Map<String, Object> retainedItem = retained.stream()
                .filter(r -> "ENTITY_RETAINED".equals(r.get("resourceCode")))
                .findFirst().orElseThrow(() -> new AssertionError("被引用目录应进入 retained: " + result));
        assertTrue(((List<String>) retainedItem.get("refs")).stream().anyMatch(r -> r.contains("TYPE:ENT_RETAINED")),
                "retained 需列出引用方");
        assertEquals(1, jdbc.queryForObject(
                "SELECT IS_ENABLED FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = 9913", Integer.class));

        List<Map<String, Object>> disabled = (List<Map<String, Object>>) result.get("disabled");
        assertTrue(disabled.stream().anyMatch(d -> "ENTITY_DISABLED".equals(d.get("resourceCode"))));
        assertEquals(0, jdbc.queryForObject(
                "SELECT IS_ENABLED FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = 9914", Integer.class));
        Map<String, Object> diff = (Map<String, Object>) result.get("diff");
        assertTrue(((List<String>) diff.get("missingInFile")).contains("ENTITY_RETAINED"));
        assertTrue(((List<String>) diff.get("missingInFile")).contains("ENTITY_DISABLED"));
    }

    @Test
    @SuppressWarnings("unchecked")
    // @rule AT89
    void removedColumnStillReferencedIsRetained() throws Exception {
        templateExcelImportService.importT1Templates(true);

        // 生成一份删掉 COST_RELA 的临时目录文件，模拟“文件删列”
        Map<String, Object> root = JsonCodec.parseMap(new String(
                getClass().getClassLoader().getResourceAsStream("entity-catalogs.json").readAllBytes(),
                StandardCharsets.UTF_8));
        for (Map<String, Object> catalog : castList(root.get("catalogs"))) {
            if ("ENTITY_ACCOUNT_SUBJECT".equals(catalog.get("resourceCode"))) {
                castList(catalog.get("columns")).removeIf(c -> "COST_RELA".equals(c.get("code")));
            }
        }
        Path temp = Path.of("target/cr016-no-cost-rela.json");
        Files.createDirectories(temp.getParent());
        Files.writeString(temp, JsonCodec.toJson(root), StandardCharsets.UTF_8);

        Object original = ReflectionTestUtils.getField(syncService, "catalogPath");
        try {
            ReflectionTestUtils.setField(syncService, "catalogPath", temp.toAbsolutePath().toString());
            Map<String, Object> result = syncService.sync();
            Map<String, Object> report = ((List<Map<String, Object>>) result.get("catalogs")).stream()
                    .filter(c -> "ENTITY_ACCOUNT_SUBJECT".equals(c.get("resourceCode")))
                    .findFirst().orElseThrow();
            assertEquals("APPLIED", report.get("status"));
            assertTrue(((List<String>) report.get("warnings")).stream().anyMatch(w -> w.contains("COST_RELA")
                            && w.contains("保留")),
                    "仍被模板引用的列应告警并保留: " + report.get("warnings"));

            List<Map<String, Object>> columns = castList(JsonCodec.parseMap(jdbc.queryForObject(
                            "SELECT CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'ENTITY_ACCOUNT_SUBJECT'",
                            String.class))
                    .get("columns"));
            assertTrue(columns.stream().anyMatch(c -> "COST_RELA".equals(c.get("code"))), "被引用列不得从目录删除");
        } finally {
            ReflectionTestUtils.setField(syncService, "catalogPath", original);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    // @rule AT89
    void structuralErrorsAndGidChangeSkipEntryWithoutTouchingDatabase() throws Exception {
        Map<String, Object> root = JsonCodec.parseMap(new String(
                getClass().getClassLoader().getResourceAsStream("entity-catalogs.json").readAllBytes(),
                StandardCharsets.UTF_8));
        List<Map<String, Object>> catalogs = castList(root.get("catalogs"));
        catalogs.get(0).put("resourceGid", 8009);          // 与库内 8001 不一致
        catalogs.add(new LinkedHashMap<>(catalogs.get(2))); // 重复 resourceCode
        Path temp = Path.of("target/cr016-structure-errors.json");
        Files.createDirectories(temp.getParent());
        Files.writeString(temp, JsonCodec.toJson(root), StandardCharsets.UTF_8);

        Object original = ReflectionTestUtils.getField(syncService, "catalogPath");
        try {
            ReflectionTestUtils.setField(syncService, "catalogPath", temp.toAbsolutePath().toString());
            Map<String, Object> result = syncService.sync();
            Map<String, Map<String, Object>> byCode = new LinkedHashMap<>();
            for (Map<String, Object> c : (List<Map<String, Object>>) result.get("catalogs")) {
                byCode.put(String.valueOf(c.get("resourceCode")), c);
            }
            assertEquals("SKIPPED", byCode.get("ENTITY_ACCOUNT_SUBJECT").get("status"));
            assertTrue(String.valueOf(byCode.get("ENTITY_ACCOUNT_SUBJECT").get("reason")).contains("不一致"),
                    "资源号变更必须报错跳过: " + byCode.get("ENTITY_ACCOUNT_SUBJECT").get("reason"));
            assertEquals("SKIPPED", byCode.get("ENTITY_SPEC_VOUCHER").get("status"));
            assertTrue(String.valueOf(byCode.get("ENTITY_SPEC_VOUCHER").get("reason")).contains("重复"));
            assertEquals("APPLIED", byCode.get("ENTITY_SPEC_ASSET").get("status"));

            // 主键不可静默变更：库内 8001 仍存在且未新增 8009
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = 8001", Integer.class));
            assertEquals(0, jdbc.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = 8009", Integer.class));
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_KIND = 'ENTITY_CATALOG' " +
                            "AND RESOURCE_CODE = 'ENTITY_SPEC_VOUCHER'", Integer.class));
        } finally {
            ReflectionTestUtils.setField(syncService, "catalogPath", original);
        }
    }

    // ------------------------------------------------------------------ 辅助

    private void insertUndocumentedCatalog(long gid, String code, int enabled) {
        jdbc.update("INSERT INTO OOS_PC_RPT_RESOURCE (RESOURCE_GID, RESOURCE_CODE, RESOURCE_VERSION, RESOURCE_KIND, " +
                        "RESOURCE_NAME, IMPLEMENTATION_REF, CONTRACT_JSON, CONTENT_HASH, IS_ENABLED, CRE_TIME, FOUNDER, " +
                        "LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, '1.0', 'ENTITY_CATALOG', ?, 'OOS_PC_SPEC_ASSET_CARD', " +
                        "'{\"table\":\"OOS_PC_SPEC_ASSET_CARD\",\"pk\":\"SPEC_ASSET_CARD_GID\",\"columns\":[]}', 'HASH', ?, " +
                        "CURRENT_TIMESTAMP, 'test', CURRENT_TIMESTAMP, 'test')",
                gid, code, code, enabled);
    }

    private Map<Long, Map<String, Object>> declaredCatalogs() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("entity-catalogs.json")) {
            assertNotNull(in, "classpath 应存在 entity-catalogs.json");
            Map<String, Object> root = MAPPER.readValue(in.readAllBytes(), new TypeReference<>() {
            });
            Map<Long, Map<String, Object>> byGid = new LinkedHashMap<>();
            for (Map<String, Object> c : castList(root.get("catalogs"))) {
                byGid.put(((Number) c.get("resourceGid")).longValue(), c);
            }
            return byGid;
        }
    }

    private List<Map<String, Object>> readV14Contracts() throws Exception {
        Path script = Path.of("src/main/resources/db/h2/V14__entity_catalog_physical_columns.sql");
        assertTrue(Files.exists(script), "缺少 V14 迁移脚本: " + script.toAbsolutePath());
        String sql = Files.readString(script, StandardCharsets.UTF_8);
        List<Map<String, Object>> contracts = new ArrayList<>();
        Matcher m = CONTRACT_RE.matcher(sql);
        while (m.find()) {
            contracts.add(MAPPER.readValue(m.group(1), new TypeReference<>() {
            }));
        }
        return contracts;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> castList(Object raw) {
        return (List<Map<String, Object>>) raw;
    }
}
