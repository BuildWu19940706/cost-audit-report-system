package com.pipeline.report.bootstrap;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

/**
 * 面向高斯数据库（openGauss / GaussDB）的轻量版本化迁移器。
 * <p>
 * 规避 Flyway 10 因 openGauss 协议版本号(9.2.4)拒认的问题：
 * <ul>
 *   <li>幂等建表并补齐 {@code OOS_PC_RPT_SCHEMA_HISTORY.CHECKSUM}（64 位小写 SHA-256）；</li>
 *   <li>已执行脚本若历史 Checksum 为空则首轮自动回填，若非空且与当前脚本字节不符则立即阻断启动；</li>
 *   <li>未执行脚本与历史记账在同一个数据库 {@link Connection} 事务内原子提交或完整回滚。</li>
 * </ul>
 */
@Slf4j
@Component
@Profile("gaussdb")
public class GaussDbSchemaMigrator {

    static final String DEFAULT_LOCATION_PATTERN = "classpath:db/gaussdb/V*.sql";

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;
    private final String locationPattern;

    @Autowired
    public GaussDbSchemaMigrator(DataSource dataSource, JdbcTemplate jdbcTemplate) {
        this(dataSource, jdbcTemplate, DEFAULT_LOCATION_PATTERN);
    }

    public GaussDbSchemaMigrator(DataSource dataSource, JdbcTemplate jdbcTemplate, String locationPattern) {
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
        this.locationPattern = locationPattern;
    }

    @PostConstruct
    public void migrate() throws Exception {
        ensureHistoryTable();

        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Resource[] resources = resolver.getResources(locationPattern);
        Arrays.sort(resources, Comparator
                .comparingInt((Resource r) -> extractVersionNumber(r.getFilename()))
                .thenComparing(r -> r.getFilename() == null ? "" : r.getFilename()));

        for (Resource res : resources) {
            String filename = res.getFilename();
            if (filename == null) {
                continue;
            }
            String version = filename.split("__")[0];
            byte[] scriptBytes = readAllBytes(res);
            String checksum = sha256Hex(scriptBytes);

            List<String> existingChecksums = jdbcTemplate.query(
                    "SELECT CHECKSUM FROM OOS_PC_RPT_SCHEMA_HISTORY WHERE VERSION = ?",
                    (rs, rowNum) -> rs.getString(1),
                    version);
            if (!existingChecksums.isEmpty()) {
                handleAlreadyApplied(version, filename, checksum, existingChecksums.get(0));
                continue;
            }

            applyInSingleTransaction(version, filename, scriptBytes, checksum);
        }
    }

    private void ensureHistoryTable() {
        jdbcTemplate.execute(
                "CREATE TABLE IF NOT EXISTS OOS_PC_RPT_SCHEMA_HISTORY (" +
                "  VERSION VARCHAR(64) NOT NULL PRIMARY KEY," +
                "  SCRIPT VARCHAR(255) NOT NULL," +
                "  CHECKSUM VARCHAR(64)," +
                "  EXECUTED_AT TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP" +
                ")"
        );
        jdbcTemplate.execute(
                "ALTER TABLE OOS_PC_RPT_SCHEMA_HISTORY ADD COLUMN IF NOT EXISTS CHECKSUM VARCHAR(64)"
        );
    }

    private void handleAlreadyApplied(String version, String filename, String actualChecksum, String rawStoredChecksum) {
        String storedChecksum = rawStoredChecksum == null ? null : rawStoredChecksum.trim();
        if (storedChecksum == null || storedChecksum.isEmpty()) {
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_SCHEMA_HISTORY SET CHECKSUM = ? WHERE VERSION = ?",
                    actualChecksum, version);
            log.info("GaussDB migration {} ({}) backfilled missing SHA-256 checksum.", version, filename);
            return;
        }
        if (!storedChecksum.equalsIgnoreCase(actualChecksum)) {
            String msg = String.format(
                    "GaussDB migration checksum mismatch for version %s (%s): expected %s, actual %s",
                    version, filename, storedChecksum, actualChecksum);
            log.error(msg);
            throw new IllegalStateException(msg);
        }
        log.info("GaussDB migration {} ({}) already applied (checksum verified), skipping.", version, filename);
    }

    private void applyInSingleTransaction(String version, String filename, byte[] scriptBytes, String checksum)
            throws Exception {
        log.info("Applying GaussDB migration {} ({}) ...", version, filename);
        try (Connection conn = dataSource.getConnection()) {
            boolean originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                EncodedResource encodedScript = new EncodedResource(
                        new NamedByteArrayResource(scriptBytes, filename),
                        StandardCharsets.UTF_8);
                ScriptUtils.executeSqlScript(conn, encodedScript);
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO OOS_PC_RPT_SCHEMA_HISTORY (VERSION, SCRIPT, CHECKSUM) VALUES (?, ?, ?)")) {
                    ps.setString(1, version);
                    ps.setString(2, filename);
                    ps.setString(3, checksum);
                    ps.executeUpdate();
                }
                conn.commit();
                log.info("GaussDB migration {} ({}) applied successfully.", version, filename);
            } catch (Exception ex) {
                try {
                    conn.rollback();
                } catch (Exception rollbackEx) {
                    ex.addSuppressed(rollbackEx);
                }
                log.error("GaussDB migration {} ({}) failed and rolled back: {}", version, filename, ex.getMessage(), ex);
                throw ex;
            } finally {
                try {
                    conn.setAutoCommit(originalAutoCommit);
                } catch (Exception restoreEx) {
                    log.warn("Failed to restore autoCommit={} on connection after migration {}: {}",
                            originalAutoCommit, version, restoreEx.getMessage(), restoreEx);
                }
            }
        }
    }

    private static byte[] readAllBytes(Resource res) throws IOException {
        try (InputStream in = res.getInputStream()) {
            return in.readAllBytes();
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private int extractVersionNumber(String filename) {
        if (filename == null) {
            return Integer.MAX_VALUE;
        }
        String prefix = filename.split("__")[0];
        if (prefix.startsWith("V") || prefix.startsWith("v")) {
            try {
                return Integer.parseInt(prefix.substring(1));
            } catch (NumberFormatException ignored) {
                return Integer.MAX_VALUE;
            }
        }
        return Integer.MAX_VALUE;
    }

    private static final class NamedByteArrayResource extends ByteArrayResource {
        private final String filename;

        private NamedByteArrayResource(byte[] byteArray, String filename) {
            super(byteArray, "migration script [" + filename + "]");
            this.filename = filename;
        }

        @Override
        public String getFilename() {
            return filename;
        }
    }
}
