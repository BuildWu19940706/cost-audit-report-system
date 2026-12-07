package com.pipeline.report.common;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.Arrays;
import java.util.Comparator;

/**
 * 面向高斯数据库（openGauss / GaussDB）的轻量版本化迁移器。
 * 规避 Flyway 10 因 openGauss 协议版本号(9.2.4)拒认的问题，确保 V1~V4 按序幂等执行并留痕。
 */
@Slf4j
@Component
@Profile("gaussdb")
@RequiredArgsConstructor
public class GaussDbSchemaMigrator {

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    @PostConstruct
    public void migrate() throws Exception {
        jdbcTemplate.execute(
                "CREATE TABLE IF NOT EXISTS OOS_PC_RPT_SCHEMA_HISTORY (" +
                "  VERSION VARCHAR(64) NOT NULL PRIMARY KEY," +
                "  SCRIPT VARCHAR(255) NOT NULL," +
                "  EXECUTED_AT TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP" +
                ")"
        );

        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Resource[] resources = resolver.getResources("classpath:db/gaussdb/V*.sql");
        Arrays.sort(resources, Comparator
                .comparingInt((Resource r) -> extractVersionNumber(r.getFilename()))
                .thenComparing(r -> r.getFilename() == null ? "" : r.getFilename()));

        for (Resource res : resources) {
            String filename = res.getFilename();
            if (filename == null) continue;
            String version = filename.split("__")[0];
            Integer applied = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_SCHEMA_HISTORY WHERE VERSION = ?",
                    Integer.class, version);
            if (applied != null && applied > 0) {
                log.info("GaussDB migration {} ({}) already applied, skipping.", version, filename);
                continue;
            }
            log.info("Applying GaussDB migration {} ({}) ...", version, filename);
            try (Connection conn = dataSource.getConnection()) {
                ScriptUtils.executeSqlScript(conn, res);
            } catch (Exception ex) {
                log.error("GaussDB migration {} ({}) failed: {}", version, filename, ex.getMessage(), ex);
                throw ex;
            }
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_SCHEMA_HISTORY (VERSION, SCRIPT) VALUES (?, ?)",
                    version, filename);
            log.info("GaussDB migration {} applied successfully.", version);
        }
    }

    private int extractVersionNumber(String filename) {
        if (filename == null) return Integer.MAX_VALUE;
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
}
