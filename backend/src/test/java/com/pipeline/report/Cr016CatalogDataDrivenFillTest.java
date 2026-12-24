package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.task.application.DataVersionUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-016：数据驱动的实体表接入。
 * <p>在 H2 夹具中新增第 4 张实体表（CTAS 自会计主体表）并登记实体目录行，验证
 * “新建模板 → 填报保存 → 版本复制 → 业务数据探测”全链路不再依赖硬编码表清单；
 * 同时验证目录禁用后填报报明确错误、物理列缺失仍由 SCHEMA_MISMATCH 兜底。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr016_data_driven;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class Cr016CatalogDataDrivenFillTest {

    private static final String TEST_TABLE = "OOS_PC_CR016_TEST_ENTITY";
    private static final String BLOCK_KEY = "BLK_CR016";

    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired DataVersionUseCase dataVersionUseCase;
    @Autowired FillDataFacade fillDataFacade;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired MenuAuthPort users;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    // @rule AT89
    void setUp() {
        UserContext.set(users.loadUserByUsername("admin"));
        jdbc.execute("CREATE TABLE IF NOT EXISTS " + TEST_TABLE + " AS " +
                "SELECT * FROM OOS_PC_ACCOUNT_ENTITY_REL WHERE 1=0");
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    // @rule AT89
    void fourthEntityTableFlowsThroughSaveCopyAndBusinessDataProbe() {
        long versionGid = createPublishedTemplate(9920L, "ENTITY_CR016_TEST", "ENT_CR016", "CR16_DD",
                "OOS_PC_CR016_TEST_ENTITY",
                List.of(Map.of("code", "ACC_BOOK_NAME", "name", "会计主体名称", "type", "TEXT",
                                "maxLength", 200, "defaultVisible", true, "defaultExportable", true),
                        Map.of("code", "IS_MAIN_BIZ_POWER", "name", "是否以输气为主营业务", "type", "BOOLEAN",
                                "defaultVisible", true, "defaultExportable", true),
                        Map.of("code", "REMARK", "name", "重要事项说明", "type", "TEXT",
                                "maxLength", 4000, "defaultVisible", true, "defaultExportable", true)));
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "CR16-DD-01", "第4张实体表资料", "",
                versionGid, List.of("ORG_EAST"), false);
        Long relUnit = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 " +
                        "AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'",
                Long.class, reg.get("sourceIndexGid"));
        assertNotNull(relUnit);

        Map<String, Object> saved = saveBlockUseCase.saveBlockData(relUnit, BLOCK_KEY, Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of(
                        "ACC_BOOK_NAME", "第4张实体表-西部管道",
                        "IS_MAIN_BIZ_POWER", "true",
                        "REMARK", "CR-016 数据驱动")))));
        assertTrue(Boolean.TRUE.equals(saved.get("changed")));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT * FROM " + TEST_TABLE + " WHERE REL_UNIT_GID = ?", relUnit);
        assertEquals("第4张实体表-西部管道", row.get("ACC_BOOK_NAME"));
        assertTrue(fillDataFacade.hasAnyBusinessData(relUnit), "业务数据探测应覆盖目录新增的第 4 张表");

        // 版本复制：目录表清单驱动，新版本应生成新物理主键与新 REL_UNIT_GID
        Map<String, Object> copied = dataVersionUseCase.copyDataVersion(1001L, 2001L, "D_CR16", "CR016复制版",
                "验证第4张实体表深拷贝", "COPY-CR16-DD");
        long newVer = ((Number) copied.get("dataVersionGid")).longValue();
        Long newRel = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = ? " +
                        "AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'",
                Long.class, newVer, reg.get("sourceIndexGid"));
        assertNotNull(newRel);
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(1) FROM " + TEST_TABLE + " WHERE REL_UNIT_GID = ?", Integer.class, newRel));
        assertEquals("第4张实体表-西部管道", jdbc.queryForObject(
                "SELECT ACC_BOOK_NAME FROM " + TEST_TABLE + " WHERE REL_UNIT_GID = ?", String.class, newRel));
        assertNotEquals(relUnit, newRel);

        Map<String, Object> detail = workspaceQuery.getMaterialDetail(newRel, BLOCK_KEY, "TASK_PERIOD", 1, 20);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) detail.get("data")).get("rows");
        assertEquals(1, rows.size());
        assertEquals("第4张实体表-西部管道",
                String.valueOf(((Map<String, Object>) rows.get(0).get("values")).get("ACC_BOOK_NAME")));
    }

    @Test
    // @rule AT89
    void disabledCatalogRejectsFillWithExplicitError() {
        long versionGid = createPublishedTemplate(9920L, "ENTITY_CR016_TEST", "ENT_CR016", "CR16-OFF",
                "OOS_PC_CR016_TEST_ENTITY",
                List.of(Map.of("code", "ACC_BOOK_NAME", "name", "会计主体名称", "type", "TEXT",
                        "maxLength", 200, "defaultVisible", true, "defaultExportable", true)));
        Long relUnit = register(versionGid, "CR16-OFF-01");
        jdbc.update("UPDATE OOS_PC_RPT_RESOURCE SET IS_ENABLED = 0 WHERE RESOURCE_CODE = 'ENTITY_CR016_TEST'");

        BizException ex = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(relUnit, BLOCK_KEY, Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("ACC_BOOK_NAME", "禁用目录"))))));
        assertEquals("ENTITY_CATALOG_DISABLED", ex.getCode(), "禁用目录必须返回明确错误而非静默回退");
    }

    @Test
    // @rule AT89
    void catalogColumnMissingFromPhysicalTableStillThrowsSchemaMismatch() {
        // 目录声明了物理表不存在的 GHOST_COL：保存时必须由 SCHEMA_MISMATCH 兜底，而不是静默丢数
        long versionGid = createPublishedTemplate(9921L, "ENTITY_CR016_GHOST", "ENT_CR016_GHOST", "CR16-GHOST",
                "OOS_PC_CR016_TEST_ENTITY",
                List.of(Map.of("code", "ACC_BOOK_NAME", "name", "会计主体名称", "type", "TEXT",
                                "maxLength", 200, "defaultVisible", true, "defaultExportable", true),
                        Map.of("code", "GHOST_COL", "name", "幽灵列", "type", "TEXT",
                                "maxLength", 20, "defaultVisible", true, "defaultExportable", true)));
        Long relUnit = register(versionGid, "CR16-GHOST-01");

        BizException ex = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(relUnit, BLOCK_KEY, Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("ACC_BOOK_NAME", "正常列", "GHOST_COL", "幽灵值"))))));
        assertEquals("SCHEMA_MISMATCH", ex.getCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    // @rule AT89
    void normalizeKeepsUserFieldConfigAndAppliesCatalogDefaultsToNewColumns() {
        insertCatalog(9922L, "ENTITY_CR016_NORMALIZE", "ENT_CR016_NORM", TEST_TABLE,
                List.of(Map.of("code", "ACC_BOOK_NAME", "name", "会计主体名称", "type", "TEXT",
                        "maxLength", 200, "defaultVisible", true, "defaultExportable", true)));
        Map<String, Object> tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR16_NORM",
                "tmplName", "CR016 normalize 校验",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", BLOCK_KEY,
                        "blockName", "实体块",
                        "tableType", "DETAIL",
                        "storageMode", "ENTITY",
                        "businessType", "ENT_CR016_NORM",
                        "resourceGid", 9922L
                ))
        ));
        long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = new ArrayList<>((List<Map<String, Object>>)
                templateDraftService.getVersionDetail(verGid).get("blocks"));
        List<Map<String, Object>> fields = new ArrayList<>((List<Map<String, Object>>) blocks.get(0).get("fields"));
        Map<String, Object> tuned = new LinkedHashMap<>(fields.get(0));
        tuned.put("required", true);
        tuned.put("displayFormat", "PERCENT");
        tuned.put("unit", "万元");
        tuned.put("saveScale", 4);
        tuned.put("dataType", "NUMBER");
        tuned.put("storagePath", "NOT_A_COLUMN");
        fields.set(0, tuned);
        blocks.get(0).put("fields", fields);
        templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));

        Map<String, Object> reloaded = ((List<Map<String, Object>>)
                templateDraftService.getVersionDetail(verGid).get("blocks")).get(0);
        Map<String, Object> kept = ((List<Map<String, Object>>) reloaded.get("fields")).stream()
                .filter(f -> "ACC_BOOK_NAME".equals(f.get("fieldCode")))
                .findFirst().orElseThrow();
        assertEquals(Boolean.TRUE, kept.get("required"), "required 应保留用户配置");
        assertEquals("PERCENT", kept.get("displayFormat"));
        assertEquals("万元", kept.get("unit"));
        assertEquals(4, ((Number) kept.get("saveScale")).intValue());
        assertEquals("TEXT", kept.get("dataType"), "类型仍以目录为准");
        assertEquals("ACC_BOOK_NAME", kept.get("storagePath"), "存储路径仍以目录为准");

        // 目录新增列：保存时套用目录默认可见性（defaultVisible=true）
        Map<String, Object> contract = new LinkedHashMap<>();
        contract.put("table", TEST_TABLE);
        contract.put("pk", "ACC_ENT_REL_GID");
        contract.put("columns", List.of(
                Map.of("code", "ACC_BOOK_NAME", "name", "会计主体名称", "type", "TEXT",
                        "maxLength", 200, "defaultVisible", true, "defaultExportable", true),
                Map.of("code", "ACC_BOOK_CODE", "name", "会计账套编码", "type", "TEXT",
                        "maxLength", 50, "defaultVisible", true, "defaultExportable", true)));
        jdbc.update("UPDATE OOS_PC_RPT_RESOURCE SET CONTRACT_JSON = ? WHERE RESOURCE_GID = 9922",
                com.pipeline.report.shared.jdbc.JsonCodec.toJson(contract));
        List<Map<String, Object>> again = new ArrayList<>((List<Map<String, Object>>)
                templateDraftService.getVersionDetail(verGid).get("blocks"));
        templateDraftService.saveDraft(verGid, Map.of("blocks", again));
        Map<String, Object> added = ((List<Map<String, Object>>) ((List<Map<String, Object>>)
                templateDraftService.getVersionDetail(verGid).get("blocks")).get(0).get("fields")).stream()
                .filter(f -> "ACC_BOOK_CODE".equals(f.get("fieldCode")))
                .findFirst().orElseThrow();
        assertEquals(Boolean.TRUE, added.get("visible"), "目录新增列应套用目录默认可见性");
    }

    // ------------------------------------------------------------------ 辅助

    private Long register(long versionGid, String costMonitorId) {
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, costMonitorId, "第4张实体表资料-" + costMonitorId,
                "", versionGid, List.of("ORG_EAST"), false);
        return jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 " +
                        "AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'",
                Long.class, reg.get("sourceIndexGid"));
    }

    @SuppressWarnings("unchecked")
    private long createPublishedTemplate(long resourceGid, String resourceCode, String typeCode, String tmplCode,
                                         String table, List<Map<String, Object>> columns) {
        insertCatalog(resourceGid, resourceCode, typeCode, table, columns);
        Map<String, Object> tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", tmplCode,
                "tmplName", "CR016 第4张实体表 " + tmplCode,
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", BLOCK_KEY,
                        "blockName", "第4张实体表块",
                        "tableType", "DETAIL",
                        "storageMode", "ENTITY",
                        "businessType", typeCode,
                        "resourceGid", resourceGid
                ))
        ));
        long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        templatePublishService.publishDraft(verGid, ((Number) tmpl.get("draftRev")).intValue(), "PUB-" + tmplCode);
        return verGid;
    }

    private void insertCatalog(long gid, String code, String typeCode, String table, List<Map<String, Object>> columns) {
        Map<String, Object> contract = new LinkedHashMap<>();
        contract.put("table", table);
        contract.put("pk", "ACC_ENT_REL_GID");
        contract.put("columns", columns);
        jdbc.update("INSERT INTO OOS_PC_RPT_RESOURCE (RESOURCE_GID, RESOURCE_CODE, RESOURCE_VERSION, RESOURCE_KIND, " +
                        "RESOURCE_NAME, IMPLEMENTATION_REF, CONTRACT_JSON, CONTENT_HASH, IS_ENABLED, CRE_TIME, FOUNDER, " +
                        "LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, '1.0', 'ENTITY_CATALOG', ?, ?, ?, 'HASH', 1, " +
                        "CURRENT_TIMESTAMP, 'test', CURRENT_TIMESTAMP, 'test')",
                gid, code, "CR016 第4张实体表", table, com.pipeline.report.shared.jdbc.JsonCodec.toJson(contract));
        jdbc.update("INSERT INTO OOS_PC_RPT_CUSTOM_TYPE (TYPE_GID, TYPE_CODE, TYPE_NAME, TABLE_TYPE, STORAGE_MODE, " +
                        "RESOURCE_GID, DESCRIPTION, IS_BUILTIN) VALUES (?, ?, ?, 'DETAIL', 'ENTITY', ?, 'CR016 夹具', 1)",
                gid + 100_000, typeCode, "CR016 实体明细 - " + typeCode, gid);
    }
}
