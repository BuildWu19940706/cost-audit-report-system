package com.pipeline.report.architecture;

import com.pipeline.report.module.approval.ApprovalOriginFixture;
import com.pipeline.report.module.approval.ApprovalServiceFixture;
import com.pipeline.report.module.approval.facade.ApprovalFacadeFixture;
import com.pipeline.report.module.fetch.facade.FetchFacadeFixture;
import com.pipeline.report.module.fill.FillOriginFixture;
import com.pipeline.report.module.fill.FillTargetFixture;
import com.pipeline.report.module.fill.facade.FillFacadeFixture;
import com.pipeline.report.module.query.QueryOriginFixture;
import com.pipeline.report.module.query.facade.QueryFacadeFixture;
import com.pipeline.report.module.task.facade.TaskFacadeFixture;
import com.pipeline.report.module.template.TemplateOriginFixture;
import com.pipeline.report.module.template.TemplateServiceFixture;
import com.pipeline.report.module.template.facade.TemplateFacadeFixture;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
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
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.codeUnits;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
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
 * <p>本类还包含对自定义谓词/条件的反例单测：验证违规跨模块访问 / 浮点使用被精准拦截，合法访问放行。</p>
 */
class ArchitectureGuardTest {

    /** 仅扫描主代码（排除测试类与反例夹具），避免测试类自身污染架构红线。 */
    private static final JavaClasses MAIN_CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.pipeline.report");

    private static final String MODULE_PREFIX = "com.pipeline.report.module.";

    // ---------------------------------------------------------------------
    // 模块允许依赖矩阵（蓝图 2.2 + Q4 裁决修正）
    // ---------------------------------------------------------------------

    /** 每个 module.<X> 允许跨模块依赖的 module.<Y>.facade 白名单；表外任何跨模块依赖一律拦截。 */
    private static final Map<String, Set<String>> ALLOWED_MODULE_FACADES = Map.ofEntries(
            Map.entry("template", Set.of()),                                   // 零下游业务域依赖
            Map.entry("approval", Set.of("fill")),                             // Q4：approval -> fill.facade
            Map.entry("fill", Set.of("template")),                             // Q4：仅 template.facade（移除 approval）
            Map.entry("fetch", Set.of("template", "fill")),
            Map.entry("task", Set.of("template", "fetch", "fill", "approval")),
            Map.entry("calc", Set.of("template", "fill", "approval")),
            Map.entry("aggregate", Set.of("template", "fill", "approval", "calc")),
            Map.entry("excel", Set.of("template", "fill", "query")),
            Map.entry("query", Set.of("template", "approval", "fetch")),       // Q4：+ approval.facade
            Map.entry("ops", Set.of("template", "task"))
    );

    private static String moduleName(String packageName) {
        return packageName.substring(MODULE_PREFIX.length()).split("\\.")[0];
    }

    /**
     * 判定一条依赖是否属于“跨业务模块表外访问”违规（返回 {@code true} 表示违规）：
     * <ul>
     *   <li>同模块内部访问放行；</li>
     *   <li>跨模块访问仅当目标为 {@code module.<Y>.facade} 且 {@code <Y>} 位于源模块白名单内放行；</li>
     *   <li>其余（表外模块、非 facade 层）一律拦截。</li>
     * </ul>
     */
    private static final DescribedPredicate<Dependency> CROSS_MODULE_INTERNAL_ACCESS =
            new DescribedPredicate<Dependency>("跨业务模块表外访问") {
                @Override
                public boolean test(Dependency dep) {
                    String originPkg = dep.getOriginClass().getPackageName();
                    String targetPkg = dep.getTargetClass().getPackageName();
                    if (!originPkg.startsWith(MODULE_PREFIX) || !targetPkg.startsWith(MODULE_PREFIX)) {
                        return false;
                    }
                    String originMod = moduleName(originPkg);
                    String[] parts = targetPkg.substring(MODULE_PREFIX.length()).split("\\.", 2);
                    String targetMod = parts[0];
                    String targetLayer = parts.length > 1 ? parts[1] : "";
                    if (originMod.equals(targetMod)) {
                        return false; // 同一模块内部访问完全合法
                    }
                    boolean isFacade = "facade".equals(targetLayer) || targetLayer.startsWith("facade.");
                    Set<String> allowed = ALLOWED_MODULE_FACADES.getOrDefault(originMod, Set.of());
                    return !(isFacade && allowed.contains(targetMod));
                }
            };

    private static final ArchCondition<JavaClass> RESPECT_CROSS_MODULE_BOUNDARY =
            new ArchCondition<JavaClass>("跨业务模块仅允许依赖白名单 facade") {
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
    // 浮点检测（成员级：字段 / 代码单元）
    // ---------------------------------------------------------------------

    private static boolean isDoubleType(JavaClass type) {
        if (type == null) {
            return false;
        }
        String n = type.getName();
        return "double".equals(n) || "java.lang.Double".equals(n);
    }

    /** ARCH-07 白名单方法（成员级精准收窄）：POI 压缩比常量 + 已受 precision()>15 保护的 writeTypedCell。 */
    private static final Set<String> FLOAT_WHITELISTED_METHODS = Set.of(
            "com.pipeline.report.bootstrap.WebMvcAndSecurityConfig#configurePoiSecurity",
            "com.pipeline.report.module.excel.infra.ExcelCellWriter#writeTypedCell"
    );

    private static final DescribedPredicate<JavaClass> FLOAT_CLASS_SCOPE =
            JavaClass.Predicates.resideInAPackage("com.pipeline.report..")
                    .and(DescribedPredicate.not(JavaClass.Predicates.resideInAPackage("..adapter.mock..")));

    private static boolean fieldUsesFloatingPoint(JavaField field) {
        return isDoubleType(field.getRawType());
    }

    private static boolean codeUnitUsesFloatingPoint(JavaCodeUnit codeUnit) {
        if (isDoubleType(codeUnit.getRawReturnType())) {
            return true;
        }
        for (JavaClass param : codeUnit.getRawParameterTypes()) {
            if (isDoubleType(param)) {
                return true;
            }
        }
        for (JavaMethodCall call : codeUnit.getMethodCallsFromSelf()) {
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
        for (JavaConstructorCall call : codeUnit.getConstructorCallsFromSelf()) {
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

    private static final ArchCondition<JavaField> FIELD_USES_FLOATING_POINT =
            new ArchCondition<JavaField>("字段类型非 double/Double") {
                @Override
                public void check(JavaField field, ConditionEvents events) {
                    if (fieldUsesFloatingPoint(field)) {
                        events.add(SimpleConditionEvent.violated(field,
                                field.getFullName() + " 使用 double/Double"));
                    }
                }
            };

    private static final ArchCondition<JavaCodeUnit> CODE_UNIT_USES_FLOATING_POINT =
            new ArchCondition<JavaCodeUnit>("代码单元不得使用浮点") {
                @Override
                public void check(JavaCodeUnit codeUnit, ConditionEvents events) {
                    if (codeUnitUsesFloatingPoint(codeUnit)) {
                        events.add(SimpleConditionEvent.violated(codeUnit,
                                codeUnit.getFullName() + " 使用 double/Double/doubleValue()/BigDecimal(double)"));
                    }
                }
            };

    // ---------------------------------------------------------------------
    // @Profile 精确取值
    // ---------------------------------------------------------------------

    private static ArchCondition<JavaClass> hasProfileExactly(Set<String> expected) {
        return new ArchCondition<JavaClass>("@Profile 精确等于 " + expected) {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                Profile annotation = item.getAnnotationOfType(Profile.class);
                if (annotation == null) {
                    events.add(SimpleConditionEvent.violated(item, item.getName() + " 缺少 @Profile"));
                    return;
                }
                Set<String> actual = new LinkedHashSet<>(Arrays.asList(annotation.value()));
                if (!actual.equals(expected)) {
                    events.add(SimpleConditionEvent.violated(item,
                            item.getName() + " @Profile 应为 " + expected + " 实为 " + actual));
                }
            }
        };
    }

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
            classes().that().resideInAPackage("..adapter.port..")
                    .should().onlyDependOnClassesThat().resideInAnyPackage(
                            "java..", "com.pipeline.report.shared..", "com.pipeline.report.adapter.port..")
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
                    .as("ARCH-04 cross-module access must follow facade allowlist"));

    private static final ArchRule ARCH_05_CLASS = FreezingArchRule.freeze(
            noClasses().that().areAnnotatedWith(RestController.class)
                    .should().beAnnotatedWith(Transactional.class)
                    .orShould().dependOnClassesThat(CONTROLLER_FORBIDDEN_DEPENDENCY)
                    .as("ARCH-05 controllers must be free of SQL, transactions and mock adapters"));

    private static final ArchRule ARCH_05_METHOD = FreezingArchRule.freeze(
            methods().that().areDeclaredInClassesThat().areAnnotatedWith(RestController.class)
                    .should().notBeAnnotatedWith(Transactional.class)
                    .as("ARCH-05 controller methods must not be @Transactional"));

    private static final ArchRule ARCH_06_MOCK = FreezingArchRule.freeze(
            classes().that().resideInAPackage("..adapter.mock..")
                    .and().areMetaAnnotatedWith(Component.class)
                    .should(hasProfileExactly(new LinkedHashSet<>(Arrays.asList("local", "demo"))))
                    .allowEmptyShould(true)
                    .as("ARCH-06 adapter.mock must declare @Profile({local,demo})"));

    private static final ArchRule ARCH_06_OPS = FreezingArchRule.freeze(
            classes().that().resideInAPackage("..module.ops..")
                    .and().areMetaAnnotatedWith(Component.class)
                    .should(hasProfileExactly(Set.of("ops")))
                    .allowEmptyShould(true)
                    .as("ARCH-06 module.ops must declare @Profile(ops)"));

    private static final ArchRule ARCH_07_FIELD = FreezingArchRule.freeze(
            fields().that(new DescribedPredicate<JavaField>("声明于浮点管控域") {
                @Override
                public boolean test(JavaField field) {
                    return FLOAT_CLASS_SCOPE.test(field.getOwner());
                }
            }).should(FIELD_USES_FLOATING_POINT)
                    .as("ARCH-07 fields must not use double/Double"));

    private static final ArchRule ARCH_07_CODE_UNIT = FreezingArchRule.freeze(
            codeUnits().that(new DescribedPredicate<JavaCodeUnit>("声明于浮点管控域且非白名单方法") {
                @Override
                public boolean test(JavaCodeUnit codeUnit) {
                    if (!FLOAT_CLASS_SCOPE.test(codeUnit.getOwner())) {
                        return false;
                    }
                    String key = codeUnit.getOwner().getName() + "#" + codeUnit.getName();
                    return !FLOAT_WHITELISTED_METHODS.contains(key);
                }
            }).should(CODE_UNIT_USES_FLOATING_POINT)
                    .as("ARCH-07 code units must not use floating point"));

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
    void arch04_crossModuleAccessFollowsFacadeAllowlist() {
        ARCH_04.check(MAIN_CLASSES);
    }

    @Test
    void arch05_controllersAreFreeOfSqlAndTransactions() {
        ARCH_05_CLASS.check(MAIN_CLASSES);
        ARCH_05_METHOD.check(MAIN_CLASSES);
    }

    @Test
    void arch06_mockAndOpsRequireExactProfile() {
        ARCH_06_MOCK.check(MAIN_CLASSES);
        ARCH_06_OPS.check(MAIN_CLASSES);
    }

    @Test
    void arch07_noFloatingPointInCoreDomains() {
        ARCH_07_FIELD.check(MAIN_CLASSES);
        ARCH_07_CODE_UNIT.check(MAIN_CLASSES);
    }

    // ---------------------------------------------------------------------
    // ARCH-08：事务边界探针契约（零跳过，为 ExternalFetchPort / ExcelWorkbookParser 铺路）
    // ---------------------------------------------------------------------

    @Test
    void arch08_transactionProbeIsInactiveOutsideTransaction() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive(),
                "非事务上下文中探针必须为 false（ExternalFetchPort / ExcelWorkbookParser 零事务护栏的前提）");
    }

    @Test
    void arch08_transactionProbeDetectsActiveTransaction() {
        // Spring 声明式事务提交/回滚时由 AbstractPlatformTransactionManager 调用同一
        // setActualTransactionActive(true) 机制绑定当前线程，此处直接驱动该探针验证其可被检出。
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive(),
                    "声明式事务激活时探针必须为 true，确保 Wave 1/3 的零事务断言真实有效");
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    // ---------------------------------------------------------------------
    // 自定义谓词/条件反例单测（Red -> Green）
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

    private JavaField field(Class<?> owner, String fieldName) {
        return importSingle(owner).getField(fieldName);
    }

    private JavaMethod method(Class<?> owner, String methodName) {
        return importSingle(owner).getMethods().stream()
                .filter(m -> m.getName().equals(methodName))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "未找到方法 " + owner.getName() + "#" + methodName));
    }

    @Test
    void crossModuleInternalAccess_enforcesFacadeAllowlistMatrix() {
        // 放行：同模块内部 / 同模块 facade
        assertFalse(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(FillOriginFixture.class, FillTargetFixture.class)));
        assertFalse(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(FillOriginFixture.class, FillFacadeFixture.class)));
        // 放行：fill -> template.facade
        assertFalse(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(FillOriginFixture.class, TemplateFacadeFixture.class)));
        // 放行：approval -> fill.facade（Q4 单向）
        assertFalse(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(ApprovalOriginFixture.class, FillFacadeFixture.class)));
        // 放行：query -> approval.facade / query -> fetch.facade（Q4）
        assertFalse(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(QueryOriginFixture.class, ApprovalFacadeFixture.class)));
        assertFalse(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(QueryOriginFixture.class, FetchFacadeFixture.class)));

        // 拦截：fill -> approval（Q4：含 facade 亦禁止）
        assertTrue(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(FillOriginFixture.class, ApprovalFacadeFixture.class)));
        // 拦截：fill -> approval 内部层
        assertTrue(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(FillOriginFixture.class, ApprovalServiceFixture.class)));
        // 拦截：fill -> template 内部层（非 facade）
        assertTrue(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(FillOriginFixture.class, TemplateServiceFixture.class)));
        // 拦截：fill -> fetch.facade（表外，fill 仅允许 template）
        assertTrue(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(FillOriginFixture.class, FetchFacadeFixture.class)));
        // 拦截：approval -> template 内部层
        assertTrue(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(ApprovalOriginFixture.class, TemplateServiceFixture.class)));
        // 拦截：approval -> query.facade（表外）
        assertTrue(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(ApprovalOriginFixture.class, QueryFacadeFixture.class)));
        // 拦截：template -> task.facade（template 零下游业务域依赖）
        assertTrue(CROSS_MODULE_INTERNAL_ACCESS.test(dependencyTo(TemplateOriginFixture.class, TaskFacadeFixture.class)));
    }

    @Test
    void floatingPointDetection_isMemberLevel() {
        // 字段级：BigDecimal 放行 / double 拦截
        assertFalse(fieldUsesFloatingPoint(field(BigDecimalOnlyFixture.class, "amount")));
        assertTrue(fieldUsesFloatingPoint(field(DoubleFieldFixture.class, "ratio")));
        // 代码单元级：干净方法放行
        assertFalse(codeUnitUsesFloatingPoint(method(CleanMethodFixture.class, "add")));
        // doubleValue() + double 返回：拦截
        assertTrue(codeUnitUsesFloatingPoint(method(DoubleValueCallFixture.class, "toDouble")));
        // new BigDecimal(double)：拦截
        assertTrue(codeUnitUsesFloatingPoint(method(BigDecimalFromDoubleFixture.class, "fromDouble")));
        // double 形参 + Math.ceil(double)：拦截
        assertTrue(codeUnitUsesFloatingPoint(method(DoubleParamFixture.class, "ceil")));
    }

    // ---- 浮点反例夹具（嵌套类，仅用于谓词单测，不进入主代码扫描） ----

    static class BigDecimalOnlyFixture {
        @SuppressWarnings("unused")
        java.math.BigDecimal amount = java.math.BigDecimal.TEN;
    }

    static class CleanMethodFixture {
        java.math.BigDecimal add(java.math.BigDecimal a, java.math.BigDecimal b) {
            return a.add(b);
        }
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

    static class DoubleParamFixture {
        long ceil(double v) {
            return (long) Math.ceil(v);
        }
    }
}
