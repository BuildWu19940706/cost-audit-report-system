package com.pipeline.report.bootstrap;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.adapter.port.ExternalFetchPort;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.UserContext;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;

/**
 * 应用装配层 Web 配置：CORS、X-User 认证拦截器、POI 安全阈值与生产安全启动守卫。
 *
 * <p>由原 {@code common.WebConfig} 拆迁而来。生产安全守卫（ADR-0004）：当处于非
 * {@code local}/{@code demo}（如 {@code gaussdb} / {@code gaussdb,prod}）时，
 * ① 缺失任一外部 Port 实现立即 Fail-Fast；② 禁止开启 {@code allow-demo-fallback} /
 * {@code expose-available-users}；③ 拦截器拒绝客户端伪造裸 {@code X-User}。</p>
 */
@Configuration
@RequiredArgsConstructor
public class WebMvcAndSecurityConfig implements WebMvcConfigurer {

    private final Environment environment;
    private final ObjectProvider<OrgPort> orgPortProvider;
    private final ObjectProvider<MenuAuthPort> menuAuthPortProvider;
    private final ObjectProvider<ExternalFetchPort> externalFetchPortProvider;
    private final ObjectProvider<MenuAuthAdapter> menuAuthAdapterProvider;

    @Value("${report.security.allow-demo-fallback:false}")
    private boolean allowDemoFallback;

    @Value("${report.security.expose-available-users:false}")
    private boolean exposeAvailableUsers;

    @Value("${report.security.cors-allowed-origin-patterns:http://localhost:*,http://127.0.0.1:*}")
    private String corsAllowedOriginPatterns;

    /**
     * 启动时收紧 Apache POI ZIP 解压保护阈值，防范恶意高压缩比 Excel（Zip Bomb）引发 OOM。
     * 本方法为 ARCH-07 浮点白名单出口（POI 压缩比常量）。
     */
    @PostConstruct
    public void configurePoiSecurity() {
        ZipSecureFile.setMinInflateRatio(0.02d);
        ZipSecureFile.setMaxEntrySize(20L * 1024 * 1024);
        ZipSecureFile.setMaxTextSize(2L * 1024 * 1024);
    }

    /**
     * 生产环境安全启动校验（Fail-Fast）：仅在非 {@code local}/{@code demo} 时生效。
     */
    @PostConstruct
    public void assertProductionSecurity() {
        if (isLocalOrDemo()) {
            return;
        }
        if (orgPortProvider.getIfAvailable() == null
                || menuAuthPortProvider.getIfAvailable() == null
                || externalFetchPortProvider.getIfAvailable() == null) {
            throw new IllegalStateException(
                    "生产环境（非 local/demo）缺少真实外部系统 Port 实现：必须提供 OrgPort / MenuAuthPort / ExternalFetchPort");
        }
        if (allowDemoFallback) {
            throw new IllegalStateException("生产环境禁止开启 report.security.allow-demo-fallback");
        }
        if (exposeAvailableUsers) {
            throw new IllegalStateException("生产环境禁止开启 report.security.expose-available-users");
        }
    }

    private boolean isLocalOrDemo() {
        return environment.acceptsProfiles(Profiles.of("local", "demo"));
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] patterns = Arrays.stream(corsAllowedOriginPatterns.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);
        registry.addMapping("/**")
                .allowedOriginPatterns(patterns.length > 0 ? patterns : new String[]{"http://localhost:*", "http://127.0.0.1:*"})
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders("Content-Disposition")
                .allowCredentials(false);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
                    return true;
                }
                if (isLocalOrDemo()) {
                    // 演示/本地：保留既有 X-User 注入契约（含缺省回退 admin）
                    String username = request.getHeader("X-User");
                    if (username == null || username.isBlank()) {
                        if (!allowDemoFallback) {
                            throw new BizException("UNAUTHORIZED", "缺少用户身份认证头 X-User");
                        }
                        username = "admin";
                    }
                    MenuAuthAdapter authAdapter = menuAuthAdapterProvider.getIfAvailable();
                    if (authAdapter == null) {
                        throw new IllegalStateException("演示/本地模式缺少 MenuAuthAdapter 实现");
                    }
                    UserContext.set(authAdapter.loadUserByUsername(username));
                } else {
                    // 生产：严格拒绝客户端伪造裸 X-User，且必须存在经网关/SSO 认证的受信主体（禁止匿名放行）
                    String xUser = request.getHeader("X-User");
                    if (xUser != null && !xUser.isBlank()) {
                        throw new BizException("FORBIDDEN", "生产环境禁止客户端直接伪造 X-User 身份，请经网关/SSO 注入受信主体");
                    }
                    if (com.pipeline.report.shared.identity.UserContext.get() == null) {
                        java.security.Principal principal = request.getUserPrincipal();
                        if (principal == null || principal.getName() == null || principal.getName().isBlank()) {
                            throw new BizException("UNAUTHORIZED", "生产环境缺少经网关/SSO 认证的受信主体");
                        }
                        MenuAuthPort authPort = menuAuthPortProvider.getIfAvailable();
                        if (authPort == null) {
                            throw new IllegalStateException("生产环境缺少 MenuAuthPort 实现");
                        }
                        com.pipeline.report.shared.identity.UserContext.set(
                                authPort.loadTrustedPrincipal(principal.getName()));
                    }
                }
                return true;
            }

            @Override
            public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
                UserContext.clear();
            }
        }).addPathPatterns("/api/**");
    }
}
