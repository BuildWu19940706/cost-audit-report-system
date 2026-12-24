package com.pipeline.report;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.kernel.period.PeriodCalculator;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.kernel.period.MaterialPeriod;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-010 / AT84 / S09：期间解析器验收。
 * 整期取任务周期类型末个周期；分份按起止年展开；非法期间与非 YEAR 周期类型拒绝。
 */
// 覆盖规则：S09 / AT84
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr010_period;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class Cr010PeriodResolverTest {

    @Autowired private MenuAuthPort users;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PeriodCalculator resolver;

    private long relUnitGid;
    private long taskGid;
    private long sourceIndexGid;

    @BeforeEach
    void setUp() {
        UserContext.set(users.loadUserByUsername("admin"));
        taskGid = 1001L;
        sourceIndexGid = jdbc.queryForObject(
                "SELECT MIN(SOURCE_INDEX_GID) FROM OOS_PC_SOURCE_INDEX WHERE TASK_GID = ?", Long.class, taskGid);
        relUnitGid = 880001L;
        jdbc.update("DELETE FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?", relUnitGid);
        jdbc.update(
                "INSERT INTO OOS_PC_SOURCE_IND_REL_UNIT (REL_UNIT_GID, TASK_GID, SOURCE_INDEX_GID, SOURCE_COMP_ID, " +
                        "CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME) VALUES (?, ?, ?, 'ORG_EAST', CURRENT_TIMESTAMP, 'test', 'test', CURRENT_TIMESTAMP)",
                relUnitGid, taskGid, sourceIndexGid);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void wholePeriodMaterialOnlyExposesLastYearAndMigratesLegacyKey() {
        // 覆盖规则：AT84 / S09
        jdbc.update("UPDATE OOS_PC_SOURCE_INDEX SET IS_COM_ANN = NULL WHERE SOURCE_INDEX_GID = ?", sourceIndexGid);

        MaterialPeriod mp = resolver.resolve(relUnitGid);
        assertFalse(mp.split());
        assertEquals(List.of("YEAR:2025"), resolver.allowedPeriods(mp));
        assertEquals("YEAR:2025", resolver.defaultPeriod(mp));
        // 旧 TASK_PERIOD 入参仅作为末年别名兼容，不写入新数据
        assertEquals("YEAR:2025", resolver.normalize(mp, "TASK_PERIOD", false));
        assertEquals("YEAR:2025", resolver.normalize(mp, null, false));
        // 整期资料不接受非末年期间
        assertEquals("PERIOD_NOT_ALLOWED",
                assertThrows(BizException.class, () -> resolver.normalize(mp, "YEAR:2024", false)).getCode());
    }

    @Test
    void splitPeriodMaterialExpandsAllTaskYearsAndRequiresExplicitPeriod() {
        jdbc.update("UPDATE OOS_PC_SOURCE_INDEX SET IS_COM_ANN = 1 WHERE SOURCE_INDEX_GID = ?", sourceIndexGid);

        MaterialPeriod mp = resolver.resolve(relUnitGid);
        assertTrue(mp.split());
        assertEquals(List.of("YEAR:2023", "YEAR:2024", "YEAR:2025"), resolver.allowedPeriods(mp));
        assertEquals("YEAR:2025", resolver.defaultPeriod(mp));

        assertEquals("YEAR:2023", resolver.normalize(mp, "YEAR:2023", true));
        assertEquals("PERIOD_REQUIRED",
                assertThrows(BizException.class, () -> resolver.normalize(mp, null, true)).getCode());
        assertEquals("PERIOD_NOT_ALLOWED",
                assertThrows(BizException.class, () -> resolver.normalize(mp, "YEAR:2022", true)).getCode());
        assertEquals("PERIOD_NOT_ALLOWED",
                assertThrows(BizException.class, () -> resolver.normalize(mp, "YEAR:20O5", true)).getCode());
    }

    @Test
    void unsupportedPeriodTypeFailsWithoutFallback() {
        jdbc.update("UPDATE OOS_PC_AUDIT_TASKS SET PERIOD_TYPE = 'QUARTER' WHERE TASK_GID = ?", taskGid);
        BizException ex = assertThrows(BizException.class, () -> resolver.resolve(relUnitGid));
        assertEquals("PERIOD_TYPE_UNSUPPORTED", ex.getCode());
    }

    @Test
    void periodKeyCarriesYearAndUnknownTextIsRejected() {
        assertEquals(2025, PeriodResolver.yearOf("YEAR:2025"));
        assertEquals(-1, PeriodResolver.yearOf("YEAR:20O5"));
        assertEquals(-1, PeriodResolver.yearOf("TASK_PERIOD"));
        assertEquals(-1, PeriodResolver.yearOf(null));
    }
}
