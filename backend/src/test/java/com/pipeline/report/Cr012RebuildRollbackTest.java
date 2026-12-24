package com.pipeline.report;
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

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-012：重建过程任一步失败必须整体回滚（不做部分删除）。
 * <p>故意删除 8002 实体目录令重建在“重导 T1”阶段失败，随后校验模板/绑定/实例均未减少。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr012_rollback;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1",
        "report.rebuild-backup-dir=target/test-rebuild-backup"
})
@ActiveProfiles({"local", "ops"})
class Cr012RebuildRollbackTest {

    private static final String PREFIX = "COST_0e182f78_";
    private static final List<String> CODES = List.of(
            "S04", "S09", "S10", "S11", "S12", "S13", "S14", "S15", "S16", "S26", "S27");

    @Autowired TemplateExcelImportService templateExcelImportService;
    @Autowired OfflineTemplateRebuildService rebuild;
    @Autowired BindingUseCase bindingUseCase;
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
    void failureDuringReimportRollsBackAllDeletions() {
        // @rule AT85
        templateExcelImportService.importT1Templates(true);
        for (String suffix : CODES) {
            Long verGid = jdbc.queryForObject(
                    "SELECT v.TMPL_VERSION_GID FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t " +
                            "ON t.TMPL_GID = v.TMPL_GID WHERE t.TMPL_CODE = ? AND v.VERSION_STATE = 'PUBLISHED' " +
                            "ORDER BY v.VERSION_NO DESC LIMIT 1", Long.class, PREFIX + suffix);
            bindingUseCase.registerNewMaterial(1001L, "CR012-RB-" + suffix, "重建资料" + suffix, "", verGid,
                    List.of("ORG_EAST"), false);
        }
        assertEquals(35, count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE"));
        assertEquals(11, count("SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING"));
        assertEquals(11, count("SELECT COUNT(1) FROM OOS_PC_SOURCE_IND_REL_UNIT"));

        // 破坏 8002 目录，令重建在重导 S09 时失败
        jdbc.update("DELETE FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = 8002");

        assertThrows(BizException.class, () -> rebuild.execute());

        assertEquals(35, count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE"), "重建失败不得留下部分删除");
        assertEquals(11, count("SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING"));
        assertEquals(11, count("SELECT COUNT(1) FROM OOS_PC_SOURCE_IND_REL_UNIT"));
        assertEquals(1, count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = ?", PREFIX + "S04"));
        assertEquals(0, count("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = ?", PREFIX + "S29"),
                "S29 已废弃，不应出现");
    }

    private int count(String sql, Object... args) {
        Integer c = jdbc.queryForObject(sql, Integer.class, args);
        return c == null ? 0 : c;
    }
}
