package com.pipeline.report;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateExcelImportService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.adapter.mock.MockExternalFetchAdapter;
import com.pipeline.report.adapter.mock.MockMenuAuthAdapter;
import com.pipeline.report.adapter.mock.MockOrgAdapter;
import com.pipeline.report.adapter.port.ExternalFetchPort;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.bootstrap.JacksonAndAsyncConfig;
import com.pipeline.report.bootstrap.WebMvcAndSecurityConfig;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.ops.application.OfflineTemplateRebuildService;
import com.pipeline.report.module.ops.web.OpsTemplateRebuildController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Wave 1 T06 / G8 验收与反例测试（正交 Profile 隔离 + 防腐端口 + module.ops 离线隔离）。
 *
 * <ol>
 *   <li>{@code gaussdb}（不含 {@code demo}/{@code ops}）下 3 个 Mock 适配器绝不注册、
 *       缺失真实外部 Port 启动必然失败、开启 {@code allow-demo-fallback} /
 *       {@code expose-available-users} 主动 Fail-Fast；</li>
 *   <li>在线环境（{@code local}）重建端点已移除（离线运维组件不注册、请求不成功）；</li>
 *   <li>{@code ops} 模式下重建失败完整回滚，且正常执行不物理删除既有
 *       {@code OOS_PC_RPT_CHANGE_LOG} 与 {@code OOS_PC_RPT_APPROVAL_ACTION}。</li>
 * </ol>
 */
class ProfileAndOpsIsolationG8Test {

    // ---------------------------------------------------------------------
    // G8-1：生产 Profile 启动安全守卫（ApplicationContextRunner）
    // ---------------------------------------------------------------------

    private final ApplicationContextRunner securityRunner = new ApplicationContextRunner()
            .withUserConfiguration(WebMvcAndSecurityConfig.class, JacksonAndAsyncConfig.class);

    @Test
    void gaussdb_missingExternalPortsFailsStartup() {
        securityRunner.withPropertyValues("spring.profiles.active=gaussdb")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void gaussdb_allowDemoFallbackFailsStartup() {
        securityRunner.withPropertyValues("spring.profiles.active=gaussdb")
                .withBean(OrgPort.class, () -> mock(OrgPort.class))
                .withBean(MenuAuthPort.class, () -> mock(MenuAuthPort.class))
                .withBean(ExternalFetchPort.class, () -> mock(ExternalFetchPort.class))
                .withPropertyValues("report.security.allow-demo-fallback=true")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void gaussdb_exposeAvailableUsersFailsStartup() {
        securityRunner.withPropertyValues("spring.profiles.active=gaussdb")
                .withBean(OrgPort.class, () -> mock(OrgPort.class))
                .withBean(MenuAuthPort.class, () -> mock(MenuAuthPort.class))
                .withBean(ExternalFetchPort.class, () -> mock(ExternalFetchPort.class))
                .withPropertyValues("report.security.expose-available-users=true")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void gaussdb_withRealPortsStartsUp() {
        securityRunner.withPropertyValues("spring.profiles.active=gaussdb")
                .withBean(OrgPort.class, () -> mock(OrgPort.class))
                .withBean(MenuAuthPort.class, () -> mock(MenuAuthPort.class))
                .withBean(ExternalFetchPort.class, () -> mock(ExternalFetchPort.class))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void gaussdb_productionInterceptorRejectsAnonymousAndForgedXUser() {
        securityRunner.withPropertyValues("spring.profiles.active=gaussdb")
                .withBean(OrgPort.class, () -> mock(OrgPort.class))
                .withBean(MenuAuthPort.class, () -> mock(MenuAuthPort.class))
                .withBean(ExternalFetchPort.class, () -> mock(ExternalFetchPort.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    WebMvcAndSecurityConfig cfg = context.getBean(WebMvcAndSecurityConfig.class);
                    org.springframework.web.servlet.config.annotation.InterceptorRegistry reg =
                            new org.springframework.web.servlet.config.annotation.InterceptorRegistry();
                    cfg.addInterceptors(reg);
                    java.lang.reflect.Field f = org.springframework.web.servlet.config.annotation.InterceptorRegistry.class
                            .getDeclaredField("registrations");
                    f.setAccessible(true);
                    @SuppressWarnings("unchecked")
                    java.util.List<org.springframework.web.servlet.config.annotation.InterceptorRegistration> regs =
                            (java.util.List<org.springframework.web.servlet.config.annotation.InterceptorRegistration>) f.get(reg);
                    java.lang.reflect.Method gm = org.springframework.web.servlet.config.annotation.InterceptorRegistration.class
                            .getDeclaredMethod("getInterceptor");
                    gm.setAccessible(true);
                    org.springframework.web.servlet.HandlerInterceptor interceptor =
                            (org.springframework.web.servlet.HandlerInterceptor) gm.invoke(regs.get(0));

                    // 1) 无 Principal 且无 X-User 必须被 UNAUTHORIZED 拦截，禁止匿名放行
                    org.springframework.mock.web.MockHttpServletRequest anonReq =
                            new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/v1/tasks");
                    org.springframework.mock.web.MockHttpServletResponse resp =
                            new org.springframework.mock.web.MockHttpServletResponse();
                    com.pipeline.report.shared.error.BizException ex1 = assertThrows(
                            com.pipeline.report.shared.error.BizException.class,
                            () -> interceptor.preHandle(anonReq, resp, new Object()));
                    assertEquals("UNAUTHORIZED", ex1.getCode());

                    // 2) 伪造裸 X-User 必须被 FORBIDDEN 拦截
                    org.springframework.mock.web.MockHttpServletRequest forgedReq =
                            new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/v1/tasks");
                    forgedReq.addHeader("X-User", "admin");
                    com.pipeline.report.shared.error.BizException ex2 = assertThrows(
                            com.pipeline.report.shared.error.BizException.class,
                            () -> interceptor.preHandle(forgedReq, resp, new Object()));
                    assertEquals("FORBIDDEN", ex2.getCode());
                });
    }

    @Test
    void mockAdaptersAreStrictlyProfiledLocalAndDemo() {
        assertArrayEquals(new String[]{"local", "demo"},
                MockOrgAdapter.class.getAnnotation(Profile.class).value());
        assertArrayEquals(new String[]{"local", "demo"},
                MockMenuAuthAdapter.class.getAnnotation(Profile.class).value());
        assertArrayEquals(new String[]{"local", "demo"},
                MockExternalFetchAdapter.class.getAnnotation(Profile.class).value());
    }

    // ---------------------------------------------------------------------
    // G8-2：在线环境重建端点已移除（local，无 ops）
    // ---------------------------------------------------------------------

    @Nested
    @SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:g8_online;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
    @AutoConfigureMockMvc
    @ActiveProfiles("local")
    class OnlineEndpointTests {
        @Autowired
        ApplicationContext applicationContext;
        @Autowired
        MockMvc mockMvc;

        @Test
        void rebuildEntityTemplatesEndpointIsRemovedInOnlineEnvironment() throws Exception {
            // 在线环境（local，无 ops）下离线运维组件一律不注册
            assertThat(applicationContext.getBeanProvider(OpsTemplateRebuildController.class).getIfAvailable()).isNull();
            assertThat(applicationContext.getBeanProvider(OfflineTemplateRebuildService.class).getIfAvailable()).isNull();
            // 原路径在线环境已彻底移除，必须精确返回 HTTP 404
            mockMvc.perform(post("/api/v1/templates/rebuild-entity-templates")
                            .param("dryRun", "true")
                            .header("X-User", "admin"))
                    .andExpect(result -> assertEquals(HttpStatus.NOT_FOUND.value(), result.getResponse().getStatus()));
        }
    }

    // ---------------------------------------------------------------------
    // G8-3：ops 离线重建隔离（回滚 + 不删审计/审批历史）
    // ---------------------------------------------------------------------

    @Nested
    @SpringBootTest(properties = {
            "spring.datasource.url=jdbc:h2:mem:g8_rollback;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1",
            "report.rebuild-backup-dir=target/test-rebuild-backup"
    })
    @ActiveProfiles({"local", "ops"})
    class RollbackTests {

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
        void failureDuringRebuildRollsBackAllDeletions() {
            templateExcelImportService.importT1Templates(true);
            bindEleven();
            int changeLogsBefore = count("SELECT COUNT(1) FROM OOS_PC_RPT_CHANGE_LOG");
            int actionsBefore = count("SELECT COUNT(1) FROM OOS_PC_RPT_APPROVAL_ACTION");
            // 破坏 8002 目录，令重建在重导 T1 阶段失败
            jdbc.update("DELETE FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = 8002");

            assertThrows(BizException.class, () -> rebuild.execute());

            assertEquals(11, count("SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING"), "重建失败不得留下部分删除");
            assertEquals(11, count("SELECT COUNT(1) FROM OOS_PC_SOURCE_IND_REL_UNIT"));
            assertEquals(changeLogsBefore, count("SELECT COUNT(1) FROM OOS_PC_RPT_CHANGE_LOG"), "失败回滚不得变更审计日志");
            assertEquals(actionsBefore, count("SELECT COUNT(1) FROM OOS_PC_RPT_APPROVAL_ACTION"));
        }

        private void bindEleven() {
            for (String suffix : CODES) {
                Long verGid = jdbc.queryForObject(
                        "SELECT v.TMPL_VERSION_GID FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t " +
                                "ON t.TMPL_GID = v.TMPL_GID WHERE t.TMPL_CODE = ? AND v.VERSION_STATE = 'PUBLISHED' " +
                                "ORDER BY v.VERSION_NO DESC LIMIT 1", Long.class, PREFIX + suffix);
                bindingUseCase.registerNewMaterial(1001L, "G8-RB-" + suffix, "重建资料" + suffix, "",
                        verGid, List.of("ORG_EAST"), false);
            }
        }

        private int count(String sql, Object... args) {
            Integer c = jdbc.queryForObject(sql, Integer.class, args);
            return c == null ? 0 : c;
        }
    }

    @Nested
    @SpringBootTest(properties = {
            "spring.datasource.url=jdbc:h2:mem:g8_nodelete;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1",
            "report.rebuild-backup-dir=target/test-rebuild-backup"
    })
    @ActiveProfiles({"local", "ops"})
    @Transactional
    class NoDeleteTests {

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
        void successfulRebuildDoesNotPhysicallyDeleteChangeLogAndApprovalAction() {
            templateExcelImportService.importT1Templates(true);
            bindEleven();
            Long relUnitGid = jdbc.queryForObject(
                    "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT i " +
                            "JOIN OOS_PC_RPT_TASK_BINDING b ON b.SOURCE_INDEX_GID = i.SOURCE_INDEX_GID " +
                            "JOIN OOS_PC_RPT_TMPL_VERSION v ON v.TMPL_VERSION_GID = b.TMPL_VERSION_GID " +
                            "JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID " +
                            "WHERE t.TMPL_CODE = ? LIMIT 1", Long.class, PREFIX + "S04");
            jdbc.update("INSERT INTO OOS_PC_RPT_CHANGE_LOG " +
                            "(CHANGE_GID, TASK_GID, REL_UNIT_GID, OBJECT_TYPE, OBJECT_KEY, CHANGE_TYPE, ACTOR, ACTED_AT) " +
                            "VALUES (?, ?, ?, 'TEMPLATE_REBUILD', 'G8-PROBE', 'TEMPLATE_REBUILD', 'g8', CURRENT_TIMESTAMP)",
                    99000001L, 1001L, relUnitGid);
            jdbc.update("INSERT INTO OOS_PC_RPT_APPROVAL_ACTION " +
                            "(ACTION_GID, ROUND_GID, REL_UNIT_GID, REQUEST_ID, REQUEST_HASH, ACTION_TYPE, " +
                            "FROM_NODE, TO_NODE, ACTOR, ACTED_AT, REVIEWED_SNAPSHOT_JSON, POLICY_SNAPSHOT_JSON) " +
                            "VALUES (?, ?, ?, 'G8', 'G8-HASH', 'SUBMIT', 'DRAFT', 'MGMT_AUDIT', 'g8', " +
                            "CURRENT_TIMESTAMP, '{}', '{}')",
                    99000002L, 99000003L, relUnitGid);

            Map<String, Object> result = rebuild.execute();

            assertEquals(Boolean.FALSE, result.get("dryRun"));
            assertEquals(1, count("SELECT COUNT(1) FROM OOS_PC_RPT_CHANGE_LOG WHERE OBJECT_KEY = 'G8-PROBE'"),
                    "正常重建严禁物理删除审计日志 OOS_PC_RPT_CHANGE_LOG");
            assertEquals(1, count("SELECT COUNT(1) FROM OOS_PC_RPT_APPROVAL_ACTION WHERE REQUEST_ID = 'G8'"),
                    "正常重建严禁物理删除审批历史动作 OOS_PC_RPT_APPROVAL_ACTION");
        }

        private void bindEleven() {
            for (String suffix : CODES) {
                Long verGid = jdbc.queryForObject(
                        "SELECT v.TMPL_VERSION_GID FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t " +
                                "ON t.TMPL_GID = v.TMPL_GID WHERE t.TMPL_CODE = ? AND v.VERSION_STATE = 'PUBLISHED' " +
                                "ORDER BY v.VERSION_NO DESC LIMIT 1", Long.class, PREFIX + suffix);
                bindingUseCase.registerNewMaterial(1001L, "G8-RB-" + suffix, "重建资料" + suffix, "",
                        verGid, List.of("ORG_EAST"), false);
            }
        }

        private int count(String sql, Object... args) {
            Integer c = jdbc.queryForObject(sql, Integer.class, args);
            return c == null ? 0 : c;
        }
    }
}
