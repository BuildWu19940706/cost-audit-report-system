package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateExcelImportService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.ops.application.OfflineTemplateRebuildService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-012：一次性重建入口（dry-run 不写库、守卫不满足整体中止、重建后 35 张模板与 11 个绑定恢复）。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr012_rebuild;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1",
        "report.rebuild-backup-dir=target/test-rebuild-backup"
})
@ActiveProfiles({"local", "ops"})
@Transactional
class Cr012RebuildTest {

    private static final String PREFIX = "COST_0e182f78_";
    private static final List<String> CODES = List.of(
            "S04", "S09", "S10", "S11", "S12", "S13", "S14", "S15", "S16", "S26", "S27");

    @Autowired TemplateExcelImportService templateExcelImportService;
    @Autowired OfflineTemplateRebuildService rebuild;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @Autowired MenuAuthPort users;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void dryRunDoesNotWriteAndExecuteRestoresElevenMaterials() throws Exception {
        // @rule AT85
        templateExcelImportService.importT1Templates(true);
        bindEleven();

        int templatesBefore = count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE");
        int bindingsBefore = count("SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING");
        int instancesBefore = count("SELECT COUNT(1) FROM OOS_PC_SOURCE_IND_REL_UNIT");

        Map<String, Object> report = rebuild.dryRun();
        assertEquals(Boolean.TRUE, report.get("dryRun"));
        assertEquals(Boolean.TRUE, report.get("guardsPassed"), "守卫应全部通过: " + report.get("guards"));
        Map<String, Object> counts = (Map<String, Object>) report.get("deleteCounts");
        assertEquals(11, ((Number) counts.get("templates")).intValue(), "待删模板为现存 11 张实体模板（S29 未导入）");
        assertEquals(11, ((Number) counts.get("materials")).intValue());
        assertEquals(11, ((Number) counts.get("bindings")).intValue());
        assertEquals(11, ((Number) counts.get("instances")).intValue());
        assertEquals(11, ((List<Object>) report.get("rebuildSnapshots")).size());
        // dry-run 不写库
        assertEquals(templatesBefore, count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE"));
        assertEquals(bindingsBefore, count("SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING"));
        assertEquals(instancesBefore, count("SELECT COUNT(1) FROM OOS_PC_SOURCE_IND_REL_UNIT"));

        Map<String, Object> result = rebuild.execute();
        assertEquals(Boolean.FALSE, result.get("dryRun"));
        Map<String, Object> imported = (Map<String, Object>) result.get("imported");
        assertEquals(11, ((Number) imported.get("imported")).intValue(), "重建应重新导入 11 张实体模板");
        assertEquals(11, ((Number) result.get("restoredMaterials")).intValue());
        Path backup = Path.of(String.valueOf(result.get("backupFile")));
        assertTrue(Files.exists(backup), "执行前应写出备份文件");
        Files.deleteIfExists(backup);

        assertEquals(35, count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE"));
        assertEquals(0, count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = 'COST_0e182f78_S29'"));
        assertEquals(11, count("SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING"));
        assertEquals(11, count("SELECT COUNT(1) FROM OOS_PC_SOURCE_INDEX WHERE COST_MONITOR_ID LIKE 'CR012-RB-%'"));

        // 绑定配置按快照恢复
        Map<String, Object> restored = jdbc.queryForMap(
                "SELECT b.REQUIRE_VALIDATION, b.ALLOW_PROXY_FILL, b.SOURCE_POLICY_JSON, idx.LABEL_NAME, idx.IS_COM_ANN " +
                        "FROM OOS_PC_RPT_TASK_BINDING b JOIN OOS_PC_SOURCE_INDEX idx ON idx.SOURCE_INDEX_GID = b.SOURCE_INDEX_GID " +
                        "JOIN OOS_PC_RPT_TMPL_VERSION v ON v.TMPL_VERSION_GID = b.TMPL_VERSION_GID " +
                        "JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID WHERE t.TMPL_CODE = ?",
                PREFIX + "S04");
        assertEquals(1, ((Number) restored.get("REQUIRE_VALIDATION")).intValue());
        assertEquals(1, ((Number) restored.get("ALLOW_PROXY_FILL")).intValue());
        assertEquals(1, ((Number) restored.get("IS_COM_ANN")).intValue());
        assertEquals("重建资料S04", restored.get("LABEL_NAME"));
        assertTrue(String.valueOf(restored.get("SOURCE_POLICY_JSON")).contains("displayBlockOrder"));
        assertEquals(1, count("SELECT COUNT(1) FROM OOS_PC_RPT_MATERIAL_SCOPE ms " +
                "JOIN OOS_PC_RPT_TASK_BINDING b ON b.BINDING_GID = ms.BINDING_GID " +
                "JOIN OOS_PC_RPT_TMPL_VERSION v ON v.TMPL_VERSION_GID = b.TMPL_VERSION_GID " +
                "JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID WHERE t.TMPL_CODE = ?", PREFIX + "S04"));
    }

    @Test
    void guardFailureAbortsWithoutDeletingAnything() {
        // @rule AT85
        templateExcelImportService.importT1Templates(true);
        bindEleven();
        // 在实体块写入一行，守卫“0 行”不满足
        Long relGid = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT i " +
                        "JOIN OOS_PC_RPT_TASK_BINDING b ON b.SOURCE_INDEX_GID = i.SOURCE_INDEX_GID " +
                        "JOIN OOS_PC_RPT_TMPL_VERSION v ON v.TMPL_VERSION_GID = b.TMPL_VERSION_GID " +
                        "JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID " +
                        "WHERE t.TMPL_CODE = ? AND i.SOURCE_COMP_ID = 'ORG_EAST'", Long.class, PREFIX + "S26");
        String blockKey = jdbc.queryForObject(
                "SELECT BLOCK_KEY FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = " +
                        "(SELECT TMPL_VERSION_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?) " +
                        "AND STORAGE_MODE = 'ENTITY'", String.class, relGid);
        saveBlockUseCase.saveBlockData(relGid, blockKey, Map.of("periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("DOCUMENT_NO", "GUARD-1")))));

        int templatesBefore = count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE");
        int bindingsBefore = count("SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING");
        Map<String, Object> report = rebuild.dryRun();
        assertEquals(Boolean.FALSE, report.get("guardsPassed"));
        BizException ex = assertThrows(BizException.class, () -> rebuild.execute());
        assertEquals("REBUILD_GUARD_FAILED", ex.getCode());
        assertEquals(templatesBefore, count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE"), "守卫失败不得删除模板");
        assertEquals(bindingsBefore, count("SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING"), "守卫失败不得删除绑定");
    }

    // ------------------------------------------------------------------ 辅助

    private void bindEleven() {
        for (String suffix : CODES) {
            Long verGid = jdbc.queryForObject(
                    "SELECT v.TMPL_VERSION_GID FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t " +
                            "ON t.TMPL_GID = v.TMPL_GID WHERE t.TMPL_CODE = ? AND v.VERSION_STATE = 'PUBLISHED' " +
                            "ORDER BY v.VERSION_NO DESC LIMIT 1", Long.class, PREFIX + suffix);
            Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "CR012-RB-" + suffix, "重建资料" + suffix,
                    "重建资料" + suffix, verGid, List.of("ORG_EAST"), true, true);
            Long bindingGid = ((Number) reg.get("bindingGid")).longValue();
            bindingUseCase.updateBindingConfig(bindingGid, List.of("ORG_EAST"), true, true, true);
            String blockKey = jdbc.queryForObject(
                    "SELECT BLOCK_KEY FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ? AND STORAGE_MODE = 'ENTITY'",
                    String.class, verGid);
            bindingUseCase.updateDisplayOrder(bindingGid, List.of(blockKey));
        }
    }

    private int count(String sql, Object... args) {
        Integer c = jdbc.queryForObject(sql, Integer.class, args);
        return c == null ? 0 : c;
    }
}
