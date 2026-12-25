package com.pipeline.report.module.fill;

import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.module.excel.web.ExcelController;
import com.pipeline.report.module.fill.domain.BlockMigration;
import com.pipeline.report.module.fill.infra.EntityDataRepository;
import com.pipeline.report.module.query.web.MetaQueryController;
import com.pipeline.report.module.template.facade.EntityCatalogMeta;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 架构重构终审缺陷修复回归测试（D-01 / D-02 / D-03 / D-08 / D-09 / D-11）。
 */
class EntityDataRepositoryAuditRemediationTest {

    private static final String ENTITY_TABLE = "OOS_PC_ACCOUNT_ENTITY_REL";
    private static final String ENTITY_PK = "ACCOUNT_REL_GID";

    private JdbcTemplate jdbcTemplate;
    private SnowflakeIdGenerator idGenerator;
    private AuditLogService auditLogService;
    private TemplateFacade templateFacade;
    private EntityDataRepository repository;

    private EntityCatalogMeta enabledCatalog;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        idGenerator = mock(SnowflakeIdGenerator.class);
        auditLogService = mock(AuditLogService.class);
        templateFacade = mock(TemplateFacade.class);
        repository = new EntityDataRepository(jdbcTemplate, idGenerator, auditLogService, templateFacade);

        enabledCatalog = new EntityCatalogMeta(
                8001L,
                "ENT_ACCOUNT",
                ENTITY_TABLE,
                ENTITY_PK,
                true,
                List.of(
                        Map.of("code", "COL_A"),
                        Map.of("code", "COL_B"),
                        Map.of("code", "COL_C")
                )
        );

        when(templateFacade.findEntityCatalogByGid(8001L)).thenReturn(Optional.of(enabledCatalog));
        when(templateFacade.findEntityCatalogByTable(ENTITY_TABLE)).thenReturn(Optional.of(enabledCatalog));
        when(jdbcTemplate.queryForObject(
                eq("SELECT COUNT(1) FROM INFORMATION_SCHEMA.COLUMNS WHERE LOWER(TABLE_NAME) = LOWER(?)"),
                eq(Integer.class),
                anyString()))
                .thenReturn(10);
        when(idGenerator.nextId()).thenReturn(900001L, 900002L);

        UserContext.set(CurrentUser.builder()
                .userId(1L)
                .username("admin")
                .displayName("管理员")
                .compId("COMP_HQ")
                .menus(Set.of("TASK_SETTING", "DATA_FILL", "VERSION_MANAGE"))
                .build());
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    // ---- D-01：openGauss/PG 全小写列名 Map 兼容 ----

    @Test
    @SuppressWarnings("unchecked")
    void d01_copyEntityRowsHandlesLowercaseColumnsFromOpenGauss() throws Exception {
        Map<String, Object> lowercaseRow = new LinkedHashMap<>();
        lowercaseRow.put("account_rel_gid", 101L);
        lowercaseRow.put("task_gid", 1001L);
        lowercaseRow.put("data_version_gid", 2001L);
        lowercaseRow.put("rel_unit_gid", 3001L);
        lowercaseRow.put("block_key", "BLK_ENT");
        lowercaseRow.put("record_key", "REC_1");
        lowercaseRow.put("period_key", "2026-01");
        lowercaseRow.put("row_rev", 3);
        lowercaseRow.put("value_state_json", "{\"colA\":\"MANUAL\"}");
        lowercaseRow.put("lineage_json", "{}");
        lowercaseRow.put("col_a", "V_A");
        lowercaseRow.put("col_b", new BigDecimal("12.34"));
        lowercaseRow.put("col_c", null);

        when(jdbcTemplate.queryForList(startsWith("SELECT * FROM " + ENTITY_TABLE), eq(3001L), eq("BLK_ENT")))
                .thenReturn(List.of(lowercaseRow));

        List<Map<String, Object>> capturedRows = new ArrayList<>();
        when(jdbcTemplate.batchUpdate(anyString(), anyCollection(), eq(500), any(ParameterizedPreparedStatementSetter.class)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0);
                    assertTrue(sql.startsWith("INSERT INTO " + ENTITY_TABLE + " ("));
                    assertTrue(sql.contains(ENTITY_PK));
                    assertTrue(sql.contains("COL_A"));
                    assertTrue(sql.contains("COL_B"));
                    Collection<Map<String, Object>> batchRows = inv.getArgument(1);
                    ParameterizedPreparedStatementSetter<Map<String, Object>> setter = inv.getArgument(3);
                    PreparedStatement ps = mock(PreparedStatement.class);
                    for (Map<String, Object> r : batchRows) {
                        setter.setValues(ps, r);
                        capturedRows.add(r);
                    }
                    return new int[][]{{1}};
                });

        Map<String, Object> block = Map.of("blockKey", "BLK_ENT", "resourceGid", 8001L);
        List<String> periods = repository.copyEntityRows(3001L, 3002L, 2002L, block);

        assertEquals(List.of("2026-01"), periods);
        assertEquals(1, capturedRows.size());
        assertEquals(900001L, capturedRows.get(0).get(ENTITY_PK));
        assertEquals(3002L, capturedRows.get(0).get("REL_UNIT_GID"));
        assertEquals(2002L, capturedRows.get(0).get("DATA_VERSION_GID"));
        assertEquals(1, capturedRows.get(0).get("ROW_REV"));
        assertEquals("V_A", capturedRows.get(0).get("COL_A"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void d01_migrateEntityRowsHandlesLowercaseColumnsSwapRenameAndClear() throws Exception {
        // 字段 1：colA(TEXT, COL_A) <-> colB(TEXT, COL_B) 互换物理列；字段 3：colC 从 TEXT 改为 NUMBER（清空值）
        Map<String, Object> fromBlock = Map.of(
                "blockKey", "BLK_ENT",
                "resourceGid", 8001L,
                "fields", List.of(
                        Map.of("fieldKey", "k1", "fieldCode", "colA", "dataType", "TEXT", "storagePath", "COL_A"),
                        Map.of("fieldKey", "k2", "fieldCode", "colB", "dataType", "TEXT", "storagePath", "COL_B"),
                        Map.of("fieldKey", "k3", "fieldCode", "colC", "dataType", "TEXT", "storagePath", "COL_C")
                )
        );
        Map<String, Object> toBlock = Map.of(
                "blockKey", "BLK_ENT",
                "resourceGid", 8001L,
                "fields", List.of(
                        Map.of("fieldKey", "k1", "fieldCode", "colARenamed", "dataType", "TEXT", "storagePath", "COL_B"),
                        Map.of("fieldKey", "k2", "fieldCode", "colB", "dataType", "TEXT", "storagePath", "COL_A"),
                        Map.of("fieldKey", "k3", "fieldCode", "colC", "dataType", "NUMBER", "storagePath", "COL_C")
                )
        );
        BlockMigration migration = new BlockMigration(fromBlock, toBlock);

        Map<String, Object> lowercaseRow = new LinkedHashMap<>();
        lowercaseRow.put("account_rel_gid", 555L);
        lowercaseRow.put("record_key", "REC_SWAP");
        lowercaseRow.put("period_key", "2026-02");
        lowercaseRow.put("value_state_json", "{\"colA\":\"MANUAL\",\"colB\":\"FETCHED\",\"colC\":\"MANUAL\"}");
        lowercaseRow.put("lineage_json", "{\"colA\":{\"src\":\"x\"}}");
        lowercaseRow.put("col_a", "VAL_FROM_A");
        lowercaseRow.put("col_b", "VAL_FROM_B");
        lowercaseRow.put("col_c", "OLD_TEXT");

        when(jdbcTemplate.queryForList(startsWith("SELECT * FROM " + ENTITY_TABLE), eq(3001L), eq("BLK_ENT")))
                .thenReturn(List.of(lowercaseRow));

        List<Object[]> capturedBatch = new ArrayList<>();
        when(jdbcTemplate.batchUpdate(anyString(), anyCollection(), eq(500), any(ParameterizedPreparedStatementSetter.class)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0);
                    assertTrue(sql.startsWith("UPDATE " + ENTITY_TABLE + " SET "));
                    assertTrue(sql.endsWith(" WHERE " + ENTITY_PK + " = ?"));
                    Collection<Object[]> batch = inv.getArgument(1);
                    capturedBatch.addAll(batch);
                    return new int[][]{{1}};
                });

        List<String> changed = repository.migrateEntityRows(3001L, fromBlock, toBlock, migration, 1001L);

        assertEquals(List.of("2026-02"), changed);
        assertEquals(1, capturedBatch.size());
        Object[] args = capturedBatch.get(0);
        // 最后一个参数必须是主键 555L，不能是 null
        assertEquals(555L, args[args.length - 1]);
        // 验证审计日志包含 table 元信息（D-11）
        ArgumentCaptor<Object> beforeCap = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> afterCap = ArgumentCaptor.forClass(Object.class);
        verify(auditLogService).record(eq(1001L), eq(3001L), isNull(), eq("MIGRATE_ENTITY_ROW"),
                eq("REC_SWAP"), eq("BLK_ENT"), isNull(), beforeCap.capture(), afterCap.capture(), anyString());
        Map<String, Object> afterMap = (Map<String, Object>) afterCap.getValue();
        assertEquals(ENTITY_TABLE, afterMap.get("table"));
        assertEquals("VAL_FROM_A", afterMap.get("COL_B"));
        assertEquals("VAL_FROM_B", afterMap.get("COL_A"));
        assertNull(afterMap.get("COL_C"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void d01_loadEntityRowsHandlesLowercaseColumns() {
        Map<String, Object> lowercaseRow = new LinkedHashMap<>();
        lowercaseRow.put("record_key", "REC_LOAD");
        lowercaseRow.put("period_key", "2026-03");
        lowercaseRow.put("row_rev", 2);
        lowercaseRow.put("value_state_json", "{\"col_a\":\"MANUAL\"}");
        lowercaseRow.put("lineage_json", "{}");
        lowercaseRow.put("col_a", "HELLO");

        when(jdbcTemplate.queryForObject(startsWith("SELECT COUNT(1) FROM " + ENTITY_TABLE), eq(Integer.class),
                eq(3001L), eq("BLK_ENT"), eq("2026-03"))).thenReturn(1);
        when(jdbcTemplate.queryForList(startsWith("SELECT * FROM " + ENTITY_TABLE),
                eq(3001L), eq("BLK_ENT"), eq("2026-03"), eq(20), eq(0L))).thenReturn(List.of(lowercaseRow));

        Map<String, Object> fieldWithNullStorage = new LinkedHashMap<>();
        fieldWithNullStorage.put("fieldCode", "col_a");
        fieldWithNullStorage.put("storagePath", null);
        Map<String, Object> block = Map.of("blockKey", "BLK_ENT", "resourceGid", 8001L, "fields", List.of(fieldWithNullStorage));

        Map<String, Object> res = repository.loadEntityRows(3001L, block, "2026-03", 1, 20);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) res.get("rows");
        assertEquals(1, rows.size());
        assertEquals("REC_LOAD", rows.get(0).get("recordKey"));
        assertEquals("2026-03", rows.get(0).get("periodKey"));
        assertEquals(2, rows.get(0).get("rowRev"));
        assertEquals("HELLO", ((Map<String, Object>) rows.get(0).get("values")).get("col_a"));
    }

    // ---- D-02：storagePath 为 null 或空白串时回退 fieldCode ----

    @Test
    void d02_blockMigrationFallsBackToFieldCodeWhenStoragePathNullOrBlank() {
        Map<String, Object> fNull = new LinkedHashMap<>();
        fNull.put("fieldKey", "k1");
        fNull.put("fieldCode", "col_a");
        fNull.put("dataType", "TEXT");
        fNull.put("storagePath", null);

        Map<String, Object> fBlank = new LinkedHashMap<>();
        fBlank.put("fieldKey", "k2");
        fBlank.put("fieldCode", "col_b");
        fBlank.put("dataType", "TEXT");
        fBlank.put("storagePath", "   ");

        Map<String, Object> from = Map.of("fields", List.of(fNull, fBlank));
        Map<String, Object> to = Map.of("fields", List.of(fNull, fBlank));

        BlockMigration migration = new BlockMigration(from, to);
        assertEquals(Set.of("COL_A", "COL_B"), migration.columns());
        assertDoesNotThrow(() -> repository.requireColumns(ENTITY_TABLE, migration.columns()));
    }

    // ---- D-03：removeBlock 空串 resourceGid、legacy 8001 目录缺失、已停用目录 ----

    @Test
    void d03_removeBlockHandlesBlankResourceGidLegacy8001AndDisabledCatalog() {
        when(jdbcTemplate.update(eq("DELETE FROM " + ENTITY_TABLE + " WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ?"),
                eq(3001L), eq("BLK_OLD"))).thenReturn(2);

        // 1. resourceGid 为空串，走 businessType 兜底
        Map<String, Object> blankGidBlock = new LinkedHashMap<>();
        blankGidBlock.put("resourceGid", "");
        blankGidBlock.put("businessType", "ACCOUNT_ENTITY");
        assertEquals(2, repository.removeBlock(3001L, "BLK_OLD", blankGidBlock));

        // 2. resourceGid = 8001 但目录行缺失，走 legacy 8001 兜底
        when(templateFacade.findEntityCatalogByGid(8001L)).thenReturn(Optional.empty());
        Map<String, Object> legacy8001Block = Map.of("resourceGid", 8001L);
        assertEquals(2, repository.removeBlock(3001L, "BLK_OLD", legacy8001Block));

        // 3. 目录行存在但已停用（enabled = false），删除旧块时仍允许清理
        EntityCatalogMeta disabledCatalog = new EntityCatalogMeta(
                8099L, "ENT_DISABLED", ENTITY_TABLE, ENTITY_PK, false, List.of(Map.of("code", "COL_A")));
        when(templateFacade.findEntityCatalogByGid(8099L)).thenReturn(Optional.of(disabledCatalog));
        Map<String, Object> disabledBlock = Map.of("resourceGid", 8099L);
        assertEquals(2, repository.removeBlock(3001L, "BLK_OLD", disabledBlock));
    }

    // ---- D-08：OrgView.from(null) 防 NPE ----

    @Test
    void d08_orgViewFromNullReturnsNullWithoutNpe() throws Exception {
        var method = MetaQueryController.OrgView.class.getDeclaredMethod("from", com.pipeline.report.adapter.port.OrgNode.class);
        method.setAccessible(true);
        assertNull(method.invoke(null, new Object[]{null}));
    }

    // ---- D-09：ExcelController DTO 忽略未知字段 ----

    @Test
    void d09_excelControllerResponsesIgnoreUnknownFields() {
        Map<String, Object> previewMap = new LinkedHashMap<>();
        previewMap.put("execGid", 1L);
        previewMap.put("relUnitGid", 2L);
        previewMap.put("periodKey", "2026-01");
        previewMap.put("multiOrgUpdateOnly", false);
        previewMap.put("totalRows", 3);
        previewMap.put("insertCount", 1);
        previewMap.put("updateCount", 1);
        previewMap.put("deleteCount", 0);
        previewMap.put("unchangedCount", 1);
        previewMap.put("futureExtraField", "shouldBeIgnored");

        ExcelController.PreviewResponse preview = JsonCodec.storageMapper()
                .convertValue(previewMap, ExcelController.PreviewResponse.class);
        assertEquals(1L, preview.execGid());
        assertEquals(3, preview.totalRows());

        Map<String, Object> commitMap = new LinkedHashMap<>();
        commitMap.put("execGid", 1L);
        commitMap.put("status", "COMMITTED");
        commitMap.put("unknownExtra", true);

        ExcelController.CommitResponse commit = JsonCodec.storageMapper()
                .convertValue(commitMap, ExcelController.CommitResponse.class);
        assertEquals("COMMITTED", commit.status());
    }
}
