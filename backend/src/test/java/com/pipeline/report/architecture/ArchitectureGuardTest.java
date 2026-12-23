package com.pipeline.report.architecture;

import com.pipeline.report.module.approval.ApprovalOriginFixture;
import com.pipeline.report.module.approval.ApprovalServiceFixture;
import com.pipeline.report.module.approval.facade.ApprovalFacadeFixture;
import com.pipeline.report.module.fill.FillOriginFixture;
import com.pipeline.report.module.fill.FillTargetFixture;
import com.pipeline.report.module.fill.facade.FillFacadeFixture;
import com.pipeline.report.module.query.QueryOriginFixture;
import com.pipeline.report.module.template.TemplateServiceFixture;
import com.pipeline.report.module.template.facade.TemplateFacadeFixture;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaConstructorCall;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.library.freeze.FreezingArchRule;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;

import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.lang.conditions.ArchConditions.be;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 后端架构红线守护（ARCH-01 ~ ARCH-08）。
 *
 * <p>Wave 0 采用 {@link FreezingArchRule} 冻结存量基线：首次运行把当前全部存量违规写入
 * {@code archunit_store/}（“已冻结存量放行”），此后任何“新增”违规立即红灯。Wave 3 结束前清零冻结豁免。</p>
 *
 * <p>本类还包含对两个自定义谓词（{@link #CROSS_MODULE_INTERNAL_ACCESS}、{@link #USES_FLOATING_POINT}）
 * 的反例单测：验证违规跨模块访问 / 浮点使用被精准拦截，合法访问放行。</p>
 */
class ArchitectureGuardTest {

    /** 仅扫描主代码（排除测试类与反例夹具），避免测试类自身污染架构红线。 */
    private static final JavaClasses MAIN_CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.pipeline.report");

    private static final String MODULE_PREFIX = "com.pipeline.report.module.";

    // ---------------------------------------------------------------------
    // 自定义谓词 1：跨业务模块访问非 facade 层（蓝图 5.1 + Q4 裁决修正）
    // ---------------------------------------------------------------------

    /**
     * 判定一条依赖是否属于“跨业务模块访问非 facade 层”违规。
     * 返回 {@code true} 表示违规：
     * <ul>
     *   <li>同模块内部访问放行；</li>
     *   <li>{@code module.approval -> module.fill.facade} 放行（Q4 单向依赖）；</li>
     *   <li>{@code module.query -> module.approval.facade} 放行（Q4 单向依赖）；</li>
     *   <li>{@code module.fill -> module.approval} 一律禁止（Q4：fill 严禁依赖 approval，含 facade）。</li>
     * </ul>
     */
    private static final DescribedPredicate<Dependency> CROSS_MODULE_INTERNAL_ACCESS =
            new DescribedPredicate<Dependency>("跨业务模块访问非 facade 层") {
                @Override
                public boolean test(Dependency dep) {
                    String originPkg = dep.getOriginClass().getPackageName();
                    String targetPkg = dep.getTargetClass().getPackageName();
                    if (!originPkg.startsWith(MODULE_PREFIX) || !targetPkg.startsWith(MODULE_PREFIX)) {
                        return false;
                    }
                    String originMod = originPkg.substring(MODULE_PREFIX.length()).split("\\.")[0];
                    String targetRest = targetPkg.substring(MODULE_PREFIX.length());
                    String[] parts = targetRest.split("\\.", 2);
                    String targetMod = parts[0];
                    String targetLayer = parts.length > 1 ? parts[1] : "";
                    if (originMod.equals(targetMod)) {
                        return false; // 同一模块内部访问完全合法
                    }
                    if ("ops".equals(originMod)) {
                        return false; // 离线 ops 维护模块单独受 @Profile("ops") 门禁管控
                    }
                    // Q4 裁决：module.fill 严禁依赖 module.approval（即使 facade）
                    if ("fill".equals(originMod) && "approval".equals(targetMod)) {
                        return true;
                    }
                    return !"facade".equals(targetLayer) && !targetLayer.startsWith("facade.");
                }
            };

    private static final ArchCondition<JavaClass> RESPECT_CROSS_MODULE_BOUNDARY =
            new ArchCondition<JavaClass>("跨业务模块仅允许访问对方 facade 层") {
                @Override
                public void check(JavaClass item, ConditionEvents events) {
                    for (Dependency dep : item.getDirectDependenciesFromSelf()) {
                        if (CROSS_MODULE_INTERNAL_ACCESS.test(dep)) {
                            String message = String.format("%s 违规访问 %s (%s)",
                                    dep.getOriginClass().getName(),
                                    dep.getTargetClass().getName(),
                                    dep.getDescription());
                            events.add(SimpleConditionEvent.violated(dep, message));
                        }
                    }
                }
            };

    // ---------------------------------------------------------------------
    // 自定义谓词 2：浮点使用检测（ARCH-07）
    // ---------------------------------------------------------------------

    private static boolean isDoubleType(JavaClass type) {
        if (type == null) {
            return false;
        }
        String name = type.getName();
        return "double".equals(name) || "java.lang.Double".equals(name);
    }

    /**
     * 判定一个类是否使用浮点：字段 / 方法签名 double|Double，或调用 doubleValue()，
     * 或调用返回 double 的方法（如 getNumericCellValue()）、以 double 为形参的方法（如 Math.ceil(double)），
     * 或 new BigDecimal(double)。
     */
    private static final DescribedPredicate<JavaClass> USES_FLOATING_POINT =
            new DescribedPredicate<JavaClass>("使用浮点类型(double/Double)或 doubleValue()/new BigDecimal(double)") {
                @Override
                public boolean test(JavaClass javaClass) {
                    for (JavaField field : javaClass.getAllFields()) {
                        if (isDoubleType(field.getRawType())) {
                            return true;
                        }
                    }
                    for (JavaMethod method : javaClass.getAllMethods()) {
                        if (isDoubleType(method.getRawReturnType())) {
                            return true;
                        }
                        for (JavaClass param : method.getRawParameterTypes()) {
                            if (isDoubleType(param)) {
                                return true;
                            }
                        }
                    }
                    for (JavaMethodCall call : javaClass.getMethodCallsFromSelf()) {
                        if ("doubleValue".equals(call.getTarget().getName())) {
                            return true;
                        }
                        if (isDoubleType(call.getTarget().getRawReturnType())) {
                            return true;
                        }
                        for (JavaClass param : call.getTarget().getRawParameterTypes()) {
                            if (isDoubleType(param)) {
                                return true;
                            }
                        }
                    }
                    for (JavaConstructorCall call : javaClass.getConstructorCallsFromSelf()) {
                        if ("java.math.BigDecimal".equals(call.getTarget().getOwner().getName())) {
                            for (JavaClass param : call.getTarget().getRawParameterTypes()) {
                                if (isDoubleType(param)) {
                                    return true;
                                }
                            }
                        }
                    }
                    return false;
                }
            };

    /** ARCH-07 白名单：POI 压缩比常量 / 已受 precision()>15 保护的 writeTypedCell / 演示种子。 */
    private static final DescribedPredicate<JavaClass> FLOATING_POINT_WHITELIST =
            JavaClass.Predicates.resideInAPackage("..adapter.mock..")
                    .or(name("com.pipeline.report.bootstrap.WebMvcAndSecurityConfig"))
                    .or(name("com.pipeline.report.module.excel.ExcelExporter"));

    private static final DescribedPredicate<JavaClass> CONTROLLER_FORBIDDEN_DEPENDENCY =
            JavaClass.Predicates.assignableTo(JdbcTemplate.class)
                    .or(JavaClass.Predicates.assignableTo(DataSource.class))
                    .or(JavaClass.Predicates.assignableTo(TransactionTemplate.class))
                    .or(JavaClass.Predicates.resideInAPackage("..adapter.mock.."));

    // ---------------------------------------------------------------------
    // ARCH 规则（FreezingArchRule 冻结存量基线）
    // ---------------------------------------------------------------------

    private static final ArchRule ARCH_01_SHARED = FreezingArchRule.freeze(
            noClasses().that().resideInAPackage("..shared..")
                    .should().dependOnClassesThat().resideInAnyPackage("..adapter..", "..engine..", "..kernel..", "..module..")
                    .orShould().dependOnClassesThat(JavaClass.Predicates.assignableTo(JdbcTemplate.class))
                    .allowEmptyShould(true)
                    .as("ARCH-01 shared layer must be pure"));

    private static final ArchRule ARCH_01_PORT = FreezingArchRule.freeze(
            noClasses().that().resideInAPackage("..adapter.port..")
                    .should().dependOnClassesThat().resideInAnyPackage("..adapter.mock..", "..adapter.real..", "..kernel..", "..module..", "..engine..")
                    .allowEmptyShould(true)
                    .as("ARCH-01 adapter.port layer must only depend on shared and JDK"));

    private static final ArchRule ARCH_02 = FreezingArchRule.freeze(
            noClasses().that().resideInAnyPackage("..engine..", "..module..domain..")
                    .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "java.sql..", "javax.sql..", "org.apache.poi..")
                    .orShould().dependOnClassesThat(name("com.pipeline.report.common.UserContext"))
                    .orShould().dependOnClassesThat(JavaClass.Predicates.simpleNameEndingWith("Repository"))
                    .allowEmptyShould(true)
                    .as("ARCH-02 engine and module domain layers must be framework-free"));

    private static final ArchRule ARCH_03 = FreezingArchRule.freeze(
            slices().matching("com.pipeline.report.module.(*)..").should().beFreeOfCycles()
                    .as("ARCH-03 business modules must form a DAG without cycles"));

    private static final ArchRule ARCH_04 = FreezingArchRule.freeze(
            classes().that().resideInAPackage("..module..")
                    .should(RESPECT_CROSS_MODULE_BOUNDARY)
                    .as("ARCH-04 cross-module access must go through facade only"));

    private static final ArchRule ARCH_05 = FreezingArchRule.freeze(
            noClasses().that().areAnnotatedWith(RestController.class)
                    .should().beAnnotatedWith(Transactional.class)
                    .orShould().dependOnClassesThat(CONTROLLER_FORBIDDEN_DEPENDENCY)
                    .as("ARCH-05 controllers must be free of SQL, transactions and mock adapters"));

    private static final ArchRule ARCH_06 = FreezingArchRule.freeze(
            classes().that().resideInAnyPackage("..adapter.mock..", "..module.ops..")
                    .and().areMetaAnnotatedWith(Component.class)
                    .should().beAnnotatedWith(Profile.class)
                    .allowEmptyShould(true)
                    .as("ARCH-06 mock adapters and ops components must declare @Profile"));

    private static final DescribedPredicate<JavaClass> ARCH_07_SCOPE =
            JavaClass.Predicates.resideInAPackage("com.pipeline.report..")
                    .and(DescribedPredicate.not(FLOATING_POINT_WHITELIST));

    private static final ArchRule ARCH_07 = FreezingArchRule.freeze(
            noClasses().that(ARCH_07_SCOPE)
                    .should(be(USES_FLOATING_POINT))
                    .as("ARCH-07 monetary and hashing core domains must be free of floating point"));

    // ---------------------------------------------------------------------
    // 冻结基线校验（每条规则独立方法，便于定位）
    // ---------------------------------------------------------------------

    @Test
    void arch01_sharedAndAdapterPortArePure() {
        ARCH_01_SHARED.check(MAIN_CLASSES);
        ARCH_01_PORT.check(MAIN_CLASSES);
    }

    @Test
    void arch02_engineAndDomainAreFrameworkFree() {
        ARCH_02.check(MAIN_CLASSES);
    }

    @Test
    void arch03_modulesAreAcyclic() {
        ARCH_03.check(MAIN_CLASSES);
    }

    @Test
    void arch04_crossModuleAccessOnlyViaFacade() {
        ARCH_04.check(MAIN_CLASSES);
    }

    @Test
    void arch05_controllersAreFreeOfSqlAndTransactions() {
        ARCH_05.check(MAIN_CLASSES);
    }

    @Test
    void arch06_mockAndOpsRequireProfile() {
        ARCH_06.check(MAIN_CLASSES);
    }

    @Test
    void arch07_noFloatingPointInCoreDomains() {
        ARCH_07.check(MAIN_CLASSES);
    }

    // ---------------------------------------------------------------------
    // ARCH-08 预留校验框架测试壳（Wave 1/2 建立目标包后启用）
    // ---------------------------------------------------------------------

    @Disabled("ARCH-08：需 Wave 1/2 建立 ExternalFetchPort / ExcelWorkbookParser / OrgPort 后启用")
    @Test
    void arch08_fetchAndPoiOutsideTransactionAndProdProfileRejectsMock() {
        // Wave 1/2 落地：
        // 1) 断言 ExternalFetchPort 与 ExcelWorkbookParser 执行时
        //    TransactionSynchronizationManager.isActualTransactionActive() == false
        // 2) ApplicationContextRunner 验证 profiles("gaussdb") 缺少真实 OrgPort
        //    或开启 allow-demo-fallback=true 时启动必然失败
    }

    // ---------------------------------------------------------------------
    // 自定义谓词反例单测（Red -> Green）
    // ---------------------------------------------------------------------

    private JavaClass importSingle(Class<?> type) {
        return new ClassFileImporter().importClasses(type).get(type.getName());
    }

    private Dependency dependencyTo(Class<?> origin, Class<?> target) {
        JavaClass originClass = importSingle(origin);
        return originClass.getDirectDependenciesFromSelf().stream()
                .filter(d -> d.getTargetClass().getName().equals(target.getName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "未发现依赖 " + origin.getName() + " -> " + target.getName()));
    }

    @Test
    void crossModuleInternalAccess_allowsSameModuleAndFacade_andForbidsFillToApproval() {
        // 放行：同模块内部访问
        assertFalse(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(FillOriginFixture.class, FillTargetFixture.class)));
        // 放行：同模块 facade 访问
        assertFalse(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(FillOriginFixture.class, FillFacadeFixture.class)));
        // 放行：fill -> template.facade（跨模块仅经 facade）
        assertFalse(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(FillOriginFixture.class, TemplateFacadeFixture.class)));
        // 放行：approval -> fill.facade（Q4 单向依赖）
        assertFalse(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(ApprovalOriginFixture.class, FillFacadeFixture.class)));
        // 放行：query -> approval.facade（Q4 单向依赖）
        assertFalse(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(QueryOriginFixture.class, ApprovalFacadeFixture.class)));

        // 拦截：fill -> approval.facade（Q4：fill 严禁依赖 approval，含 facade）
        assertTrue(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(FillOriginFixture.class, ApprovalFacadeFixture.class)));
        // 拦截：fill -> approval 内部层
        assertTrue(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(FillOriginFixture.class, ApprovalServiceFixture.class)));
        // 拦截：fill -> template 内部层（跨模块直连非 facade）
        assertTrue(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(FillOriginFixture.class, TemplateServiceFixture.class)));
        // 拦截：approval -> template 内部层
        assertTrue(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(ApprovalOriginFixture.class, TemplateServiceFixture.class)));
    }

    @Test
    void floatingPointPredicate_detectsDoubleUsage() {
        // 纯 BigDecimal：放行
        assertFalse(USES_FLOATING_POINT.test(importSingle(BigDecimalOnlyFixture.class)));
        // double 字段：拦截
        assertTrue(USES_FLOATING_POINT.test(importSingle(DoubleFieldFixture.class)));
        // doubleValue() 调用：拦截
        assertTrue(USES_FLOATING_POINT.test(importSingle(DoubleValueCallFixture.class)));
        // new BigDecimal(double)：拦截
        assertTrue(USES_FLOATING_POINT.test(importSingle(BigDecimalFromDoubleFixture.class)));
    }

    // ---- 浮点反例夹具（嵌套类，仅用于谓词单测，不进入主代码扫描） ----

    static class BigDecimalOnlyFixture {
        @SuppressWarnings("unused")
        java.math.BigDecimal amount = java.math.BigDecimal.TEN;
    }

    static class DoubleFieldFixture {
        @SuppressWarnings("unused")
        double ratio = 0.5;
    }

    static class DoubleValueCallFixture {
        @SuppressWarnings("unused")
        java.math.BigDecimal bd = java.math.BigDecimal.ONE;

        double toDouble() {
            return bd.doubleValue();
        }
    }

    static class BigDecimalFromDoubleFixture {
        java.math.BigDecimal fromDouble() {
            return new java.math.BigDecimal(0.5);
        }
    }
}
