package com.pipeline.report;

import com.pipeline.report.bootstrap.GaussDbSchemaMigrator;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Wave 1 T05 / G6 验收与反例测试：
 * <ol>
 *   <li>H2 下 {@code UK_REL_UNIT_NEW_LINK} 唯一索引硬性拦截同任务/同非空版本/同资料/同单位重复实例，
 *       同时允许不同版本或 {@code DATA_VERSION_GID IS NULL} 的合法记录写入；</li>
 *   <li>{@code bootstrap.GaussDbSchemaMigrator} 同连接事务执行与回滚、SHA-256 Checksum 写入、
 *       重跑幂等、历史空 Checksum 自动回填及脚本篡改阻断。</li>
 * </ol>
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:g6_migrator_uk;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
class SchemaMigratorAndUniqueIndexG6Test {

    private static final long TEST_TASK_GID = 950001L;
    private static final long TEST_SOURCE_INDEX_GID = 950101L;
    private static final long TEST_VER_D1 = 950201L;
    private static final long TEST_VER_D2 = 950202L;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanupTestRows() {
        jdbcTemplate.update("DELETE FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE TASK_GID = ?", TEST_TASK_GID);
    }

    // ---------------------------------------------------------------------
    // 1. G6 H2 唯一索引反例（V19）
    // ---------------------------------------------------------------------

    @Test
    void g6_h2UniqueIndexRejectsDuplicateNonNullVersionAndAllowsDistinctOrNullVersions() {
        String insertSql = "INSERT INTO OOS_PC_SOURCE_IND_REL_UNIT "
                + "(REL_UNIT_GID, TASK_GID, DATA_VERSION_GID, SOURCE_INDEX_GID, SOURCE_COMP_ID) "
                + "VALUES (?, ?, ?, ?, ?)";

        // 1. 合法基准记录：非空数据版本 D1
        jdbcTemplate.update(insertSql, 9509001L, TEST_TASK_GID, TEST_VER_D1, TEST_SOURCE_INDEX_GID, "COMP_G6_A");

        // 2. 反例：同任务 + 同非空版本 + 同资料 + 同单位重复插入，必须被 UK_REL_UNIT_NEW_LINK 硬性拒绝
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update(insertSql, 9509002L, TEST_TASK_GID, TEST_VER_D1, TEST_SOURCE_INDEX_GID, "COMP_G6_A"),
                "重复的 (TASK_GID, DATA_VERSION_GID, SOURCE_INDEX_GID, SOURCE_COMP_ID) 必须被唯一索引拦截");

        // 3. 正例：不同数据版本 D2 允许共存
        jdbcTemplate.update(insertSql, 9509003L, TEST_TASK_GID, TEST_VER_D2, TEST_SOURCE_INDEX_GID, "COMP_G6_A");

        // 4. 正例：DATA_VERSION_GID IS NULL 允许同任务/同资料/同单位存在多条（与高斯部分唯一索引语义一致）
        jdbcTemplate.update(insertSql, 9509004L, TEST_TASK_GID, null, TEST_SOURCE_INDEX_GID, "COMP_G6_A");
        jdbcTemplate.update(insertSql, 9509005L, TEST_TASK_GID, null, TEST_SOURCE_INDEX_GID, "COMP_G6_A");

        Integer totalRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE TASK_GID = ?",
                Integer.class, TEST_TASK_GID);
        assertEquals(4, totalRows, "仅 1 条 D1 + 1 条 D2 + 2 条 NULL 版本记录应成功落库");
    }

    // ---------------------------------------------------------------------
    // 2. bootstrap.GaussDbSchemaMigrator 五大契约测试（零 Docker，独立 H2 PostgreSQL 模式）
    // ---------------------------------------------------------------------

    @Test
    void migrator_executesInNumericOrderAndPersistsSha256Checksum(@TempDir Path dir) throws Exception {
        Profile profile = GaussDbSchemaMigrator.class.getAnnotation(Profile.class);
        assertNotNull(profile, "GaussDbSchemaMigrator 必须保留 @Profile(\"gaussdb\")");
        assertEquals(List.of("gaussdb"), Arrays.asList(profile.value()));

        DataSource ds = isolatedPgModeH2DataSource("mig_order");
        JdbcTemplate jdbc = new JdbcTemplate(ds);

        Path v1 = dir.resolve("V1__create_demo.sql");
        Path v2 = dir.resolve("V2__seed_demo.sql");
        Path v10 = dir.resolve("V10__update_demo.sql");
        Files.writeString(v1,
                "CREATE TABLE T_MIG_ORDER (ID INT PRIMARY KEY, LABEL VARCHAR(64));\n",
                StandardCharsets.UTF_8);
        Files.writeString(v2,
                "INSERT INTO T_MIG_ORDER (ID, LABEL) VALUES (1, 'from_v2');\n",
                StandardCharsets.UTF_8);
        Files.writeString(v10,
                "UPDATE T_MIG_ORDER SET LABEL = 'updated_by_v10' WHERE ID = 1;\n"
                        + "INSERT INTO T_MIG_ORDER (ID, LABEL) VALUES (2, 'row_from_v10');\n",
                StandardCharsets.UTF_8);

        GaussDbSchemaMigrator migrator = new GaussDbSchemaMigrator(ds, jdbc, filePattern(dir));
        migrator.migrate();

        assertEquals("updated_by_v10",
                jdbc.queryForObject("SELECT LABEL FROM T_MIG_ORDER WHERE ID = 1", String.class));
        assertEquals("row_from_v10",
                jdbc.queryForObject("SELECT LABEL FROM T_MIG_ORDER WHERE ID = 2", String.class));

        List<Map<String, Object>> history = jdbc.queryForList(
                "SELECT VERSION, SCRIPT, CHECKSUM FROM OOS_PC_RPT_SCHEMA_HISTORY ORDER BY VERSION");
        assertEquals(3, history.size());

        assertChecksumMatches(jdbc, "V1", v1);
        assertChecksumMatches(jdbc, "V2", v2);
        assertChecksumMatches(jdbc, "V10", v10);
    }

    @Test
    void migrator_rerunIsStrictlyIdempotent(@TempDir Path dir) throws Exception {
        DataSource ds = isolatedPgModeH2DataSource("mig_idempotent");
        JdbcTemplate jdbc = new JdbcTemplate(ds);

        Path v1 = dir.resolve("V1__once.sql");
        Files.writeString(v1,
                "CREATE TABLE T_MIG_IDEM (ID INT PRIMARY KEY, VAL VARCHAR(32));\n"
                        + "INSERT INTO T_MIG_IDEM (ID, VAL) VALUES (1, 'only_once');\n",
                StandardCharsets.UTF_8);

        GaussDbSchemaMigrator migrator = new GaussDbSchemaMigrator(ds, jdbc, filePattern(dir));
        migrator.migrate();
        // 第二次重跑若重复执行 INSERT 将直接因主键冲突失败
        assertDoesNotThrow(migrator::migrate);

        assertEquals(1, jdbc.queryForObject("SELECT COUNT(1) FROM T_MIG_IDEM", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(1) FROM OOS_PC_RPT_SCHEMA_HISTORY", Integer.class));
        assertChecksumMatches(jdbc, "V1", v1);
    }

    @Test
    void migrator_autoBackfillsNullChecksumOnLegacyHistoryTable(@TempDir Path dir) throws Exception {
        DataSource ds = isolatedPgModeH2DataSource("mig_backfill");
        JdbcTemplate jdbc = new JdbcTemplate(ds);

        // 模拟老库已存在旧版历史表（无 CHECKSUM 列）且已执行 V1
        jdbc.execute("CREATE TABLE OOS_PC_RPT_SCHEMA_HISTORY ("
                + "VERSION VARCHAR(64) NOT NULL PRIMARY KEY,"
                + "SCRIPT VARCHAR(255) NOT NULL,"
                + "EXECUTED_AT TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE T_LEGACY_TBL (ID INT PRIMARY KEY, NAME VARCHAR(64))");
        jdbc.update("INSERT INTO OOS_PC_RPT_SCHEMA_HISTORY (VERSION, SCRIPT) VALUES ('V1', 'V1__legacy_init.sql')");

        // V1 如果被误重跑，非幂等 CREATE TABLE 会立刻失败
        Path v1 = dir.resolve("V1__legacy_init.sql");
        Path v2 = dir.resolve("V2__add_row.sql");
        Files.writeString(v1, "CREATE TABLE T_LEGACY_TBL (ID INT PRIMARY KEY, NAME VARCHAR(64));\n", StandardCharsets.UTF_8);
        Files.writeString(v2, "INSERT INTO T_LEGACY_TBL (ID, NAME) VALUES (10, 'new_v2');\n", StandardCharsets.UTF_8);

        GaussDbSchemaMigrator migrator = new GaussDbSchemaMigrator(ds, jdbc, filePattern(dir));
        migrator.migrate();

        assertChecksumMatches(jdbc, "V1", v1);
        assertChecksumMatches(jdbc, "V2", v2);
        assertEquals("new_v2", jdbc.queryForObject("SELECT NAME FROM T_LEGACY_TBL WHERE ID = 10", String.class));

        // 若表已有 CHECKSUM 列但某历史记录 CHECKSUM 为空字符串或 NULL，重跑也应自动回填且不重跑脚本
        jdbc.update("UPDATE OOS_PC_RPT_SCHEMA_HISTORY SET CHECKSUM = NULL WHERE VERSION = 'V2'");
        migrator.migrate();
        assertChecksumMatches(jdbc, "V2", v2);
    }

    @Test
    void migrator_blocksStartupWhenAppliedScriptIsTampered(@TempDir Path dir) throws Exception {
        DataSource ds = isolatedPgModeH2DataSource("mig_tamper");
        JdbcTemplate jdbc = new JdbcTemplate(ds);

        Path v1 = dir.resolve("V1__base.sql");
        Path v2 = dir.resolve("V2__seed.sql");
        Files.writeString(v1, "CREATE TABLE T_TAMPER (ID INT PRIMARY KEY, VAL VARCHAR(64));\n", StandardCharsets.UTF_8);
        Files.writeString(v2, "INSERT INTO T_TAMPER (ID, VAL) VALUES (1, 'v2');\n", StandardCharsets.UTF_8);

        GaussDbSchemaMigrator migrator = new GaussDbSchemaMigrator(ds, jdbc, filePattern(dir));
        migrator.migrate();
        String originalV1Checksum = jdbc.queryForObject(
                "SELECT CHECKSUM FROM OOS_PC_RPT_SCHEMA_HISTORY WHERE VERSION = 'V1'", String.class);

        // 篡改已执行的 V1 字节并新增 V3
        Files.writeString(v1,
                "CREATE TABLE T_TAMPER (ID INT PRIMARY KEY, VAL VARCHAR(64));\n-- tampered\n",
                StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("V3__should_not_apply.sql"),
                "INSERT INTO T_TAMPER (ID, VAL) VALUES (3, 'must_not_run');\n",
                StandardCharsets.UTF_8);

        IllegalStateException ex = assertThrows(IllegalStateException.class, migrator::migrate,
                "篡改已执行迁移脚本后必须立即抛异常阻断启动");
        assertTrue(ex.getMessage().contains("V1"), "异常信息应指明被篡改的版本号 V1: " + ex.getMessage());

        // 验证阻断后 V3 未执行，且 V1 原 Checksum 未被覆写
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_SCHEMA_HISTORY WHERE VERSION = 'V3'", Integer.class));
        assertEquals(originalV1Checksum, jdbc.queryForObject(
                "SELECT CHECKSUM FROM OOS_PC_RPT_SCHEMA_HISTORY WHERE VERSION = 'V1'", String.class));
    }

    @Test
    void migrator_rollsBackSameConnectionTransactionOnSqlOrHistoryFailure(@TempDir Path dir) throws Exception {
        DataSource baseDs = isolatedPgModeH2DataSource("mig_tx_rollback");
        TxSpyDataSource spyDs = new TxSpyDataSource(baseDs);
        JdbcTemplate jdbc = new JdbcTemplate(baseDs);

        // 先跑通 V1 建表
        Files.writeString(dir.resolve("V1__init_tx.sql"),
                "CREATE TABLE T_TX_ROLLBACK (ID INT PRIMARY KEY, NOTE VARCHAR(64));\n",
                StandardCharsets.UTF_8);
        GaussDbSchemaMigrator migrator = new GaussDbSchemaMigrator(spyDs, jdbc, filePattern(dir));
        migrator.migrate();

        // 场景 A：V2 脚本先插入业务数据，随后执行非法 SQL 报错 -> 同连接回滚，不残留数据与历史记账
        Path v2 = dir.resolve("V2__midway_fail.sql");
        Files.writeString(v2,
                "INSERT INTO T_TX_ROLLBACK (ID, NOTE) VALUES (1, 'before_error');\n"
                        + "INSERT INTO NON_EXISTENT_TABLE_FOR_G6 (ID) VALUES (999);\n",
                StandardCharsets.UTF_8);

        spyDs.resetCounters();
        assertThrows(Exception.class, migrator::migrate);

        assertEquals(0, jdbc.queryForObject("SELECT COUNT(1) FROM T_TX_ROLLBACK", Integer.class),
                "中途报错后前序 INSERT 数据必须完整回滚");
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_SCHEMA_HISTORY WHERE VERSION = 'V2'", Integer.class),
                "中途报错后严禁残留 V2 历史记账");
        assertEquals(1, spyDs.connectionOpens.get(), "脚本执行与记账必须仅使用同一个数据库连接");
        assertTrue(spyDs.autoCommitDisabled.get() >= 1, "必须显式关闭 autoCommit 开启事务");
        assertEquals(0, spyDs.commits.get(), "失败分支严禁 commit");
        assertTrue(spyDs.rollbacks.get() >= 1, "失败分支必须执行 rollback");

        // 场景 B：V2 脚本本身成功，但 INSERT INTO OOS_PC_RPT_SCHEMA_HISTORY 记账失败 -> 前序脚本数据亦在同一连接回滚
        Files.writeString(v2,
                "INSERT INTO T_TX_ROLLBACK (ID, NOTE) VALUES (2, 'must_rollback_if_history_fails');\n",
                StandardCharsets.UTF_8);

        spyDs.resetCounters();
        spyDs.failHistoryInsert.set(true);
        try {
            assertThrows(Exception.class, migrator::migrate);
        } finally {
            spyDs.failHistoryInsert.set(false);
        }

        assertEquals(0, jdbc.queryForObject("SELECT COUNT(1) FROM T_TX_ROLLBACK", Integer.class),
                "历史记账失败时，同连接内的前序脚本数据必须一并回滚");
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_SCHEMA_HISTORY WHERE VERSION = 'V2'", Integer.class));
        assertEquals(1, spyDs.connectionOpens.get(), "脚本执行与历史记账必须复用同一连接");
        assertEquals(0, spyDs.commits.get());
        assertTrue(spyDs.rollbacks.get() >= 1);
    }

    // ---------------------------------------------------------------------
    // 辅助工具
    // ---------------------------------------------------------------------

    private static DataSource isolatedPgModeH2DataSource(String prefix) {
        JdbcDataSource ds = new JdbcDataSource();
        String dbName = prefix + "_" + UUID.randomUUID().toString().replace("-", "");
        ds.setURL("jdbc:h2:mem:" + dbName + ";MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");
        return ds;
    }

    private static String filePattern(Path dir) {
        String uri = dir.toUri().toString();
        return uri.endsWith("/") ? uri + "V*.sql" : uri + "/V*.sql";
    }

    private static void assertChecksumMatches(JdbcTemplate jdbc, String version, Path scriptPath) throws Exception {
        String expected = sha256Hex(Files.readAllBytes(scriptPath));
        String actual = jdbc.queryForObject(
                "SELECT CHECKSUM FROM OOS_PC_RPT_SCHEMA_HISTORY WHERE VERSION = ?",
                String.class, version);
        assertNotNull(actual, version + " 的 CHECKSUM 不得为空");
        assertEquals(64, actual.length(), version + " 的 CHECKSUM 必须为 64 位十六进制");
        assertEquals(expected, actual, version + " 的 CHECKSUM 必须等于脚本 UTF-8 原始字节 SHA-256");
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(md.digest(bytes));
    }

    /**
     * 透明代理 DataSource，用于验证同连接单事务边界并在场景 B 注入历史表 INSERT 故障。
     */
    private static final class TxSpyDataSource extends AbstractDataSource {
        private final DataSource delegate;
        final AtomicInteger connectionOpens = new AtomicInteger();
        final AtomicInteger autoCommitDisabled = new AtomicInteger();
        final AtomicInteger commits = new AtomicInteger();
        final AtomicInteger rollbacks = new AtomicInteger();
        final AtomicBoolean failHistoryInsert = new AtomicBoolean(false);

        TxSpyDataSource(DataSource delegate) {
            this.delegate = delegate;
        }

        void resetCounters() {
            connectionOpens.set(0);
            autoCommitDisabled.set(0);
            commits.set(0);
            rollbacks.set(0);
        }

        @Override
        public Connection getConnection() throws SQLException {
            connectionOpens.incrementAndGet();
            return wrap(delegate.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            connectionOpens.incrementAndGet();
            return wrap(delegate.getConnection(username, password));
        }

        private Connection wrap(Connection real) {
            return (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        if ("setAutoCommit".equals(name) && args != null && args.length == 1
                                && Boolean.FALSE.equals(args[0])) {
                            autoCommitDisabled.incrementAndGet();
                        } else if ("commit".equals(name)) {
                            commits.incrementAndGet();
                        } else if ("rollback".equals(name)) {
                            rollbacks.incrementAndGet();
                        } else if ("prepareStatement".equals(name) && args != null && args.length >= 1
                                && args[0] instanceof String sql
                                && failHistoryInsert.get()
                                && sql.toUpperCase().contains("INSERT INTO OOS_PC_RPT_SCHEMA_HISTORY")) {
                            throw new SQLException("Simulated history insert failure");
                        }
                        try {
                            return method.invoke(real, args);
                        } catch (java.lang.reflect.InvocationTargetException ite) {
                            throw ite.getTargetException();
                        }
                    });
        }
    }
}
