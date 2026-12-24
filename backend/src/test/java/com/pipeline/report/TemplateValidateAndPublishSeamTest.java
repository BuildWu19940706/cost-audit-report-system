package com.pipeline.report;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.domain.DefinitionCanonicalizer;
import com.pipeline.report.module.template.domain.TemplateCheckContext;
import com.pipeline.report.module.template.domain.TemplateCheckEngine;
import com.pipeline.report.module.template.domain.ValidationIssue;
import com.pipeline.report.module.template.facade.EntityCatalogMeta;
import com.pipeline.report.module.template.facade.TemplateDefinition;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.jdbc.JsonCodec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T10 模板核心拆解接缝测试：
 * <ul>
 *   <li>4 分项纯内存校验器（结构、AST/DAG 跨块成环、取数方案路由、实体绑定）；</li>
 *   <li>并发/交错改草稿导致发布 {@code REV_CONFLICT} 拒止；</li>
 *   <li>{@code BigDecimal} 定义快照哈希确定性（零浮点）；</li>
 *   <li>同 {@code requestId} 发布幂等回放与异参拒止；</li>
 *   <li>{@link TemplateFacade} 不可变结构契约。</li>
 * </ul>
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_tmpl_val_pub;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
class TemplateValidateAndPublishSeamTest {

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService catalogService;
    @Autowired private TemplateDraftService draftService;
    @Autowired private TemplatePublishService publishService;
    @Autowired private TemplateFacade templateFacade;
    @Autowired private JdbcTemplate jdbc;

    private final TemplateCheckEngine checkEngine = new TemplateCheckEngine();

    @BeforeEach
    void loginAdmin() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    // 1. 纯内存 4 分项校验器：块结构、AST/DAG 跨块成环、取数方案路由、实体绑定
    @Test
    void pureCheckEngineCatchesStructureCrossBlockCycleFetchRouteAndEntityBindingIssues() {
        // 1a. BlockStructureValidator: 重复块 + 重复字段编码 + 缺少枚举字典
        Map<String, Object> dupBlock = Map.of(
                "blockKey", "BLK_DUP",
                "tableType", "DIMENSION",
                "storageMode", "DIM_JSON",
                "fields", List.of(
                        Map.of("fieldKey", "FK1", "fieldCode", "amt", "fieldName", "金额1", "dataType", "NUMBER"),
                        Map.of("fieldKey", "FK2", "fieldCode", "amt", "fieldName", "金额2", "dataType", "ENUM")
                ),
                "items", List.of()
        );
        TemplateCheckContext structCtx = new TemplateCheckContext(
                100L, "COMMON", null,
                List.of(dupBlock, dupBlock),
                Set.of("YES_NO"), Set.of("IF_1"),
                Map.of(), Map.of(), Map.of(), Map.of(), List.of()
        );
        List<ValidationIssue> structIssues = checkEngine.check(structCtx);
        assertTrue(structIssues.stream().anyMatch(i -> "DUPLICATE_BLOCK".equals(i.code())));
        assertTrue(structIssues.stream().anyMatch(i -> "DUP_FIELD_CODE".equals(i.code())));
        assertTrue(structIssues.stream().anyMatch(i -> "MISSING_ENUM_CODE".equals(i.code())));

        // 1b. RuleAstAndDagValidator: 跨块 A -> B -> A 循环依赖 + 未声明变量
        Map<String, Object> blockA = Map.of(
                "blockKey", "BLK_A",
                "tableType", "DIMENSION",
                "storageMode", "DIM_JSON",
                "fields", List.of(
                        Map.of("fieldKey", "FK_CODE", "fieldCode", "itemCode", "fieldName", "编码", "role", "ITEM_CODE", "dataType", "TEXT"),
                        Map.of("fieldKey", "FK_A", "fieldCode", "valA", "fieldName", "值A", "dataType", "NUMBER")
                ),
                "items", List.of(Map.of("itemKey", "IK_1", "itemCode", "I1")),
                "rules", List.of(Map.of(
                        "ruleKey", "R_A",
                        "ruleName", "A依赖B",
                        "rulePurpose", "CALC",
                        "target", Map.of("itemKey", "*", "fieldKey", "FK_A"),
                        "expression", Map.of(
                                "type", "EXPR_TEXT",
                                "text", "bVal + unknownVar",
                                "sources", List.of(Map.of(
                                        "alias", "bVal",
                                        "sourceKind", "OTHER_BLOCK",
                                        "sourceBlockKey", "BLK_B",
                                        "fieldCode", "valB",
                                        "fieldKey", "FK_B"
                                ))
                        )
                ))
        );
        Map<String, Object> blockB = Map.of(
                "blockKey", "BLK_B",
                "tableType", "DIMENSION",
                "storageMode", "DIM_JSON",
                "fields", List.of(
                        Map.of("fieldKey", "FK_CODE_B", "fieldCode", "itemCode", "fieldName", "编码", "role", "ITEM_CODE", "dataType", "TEXT"),
                        Map.of("fieldKey", "FK_B", "fieldCode", "valB", "fieldName", "值B", "dataType", "NUMBER")
                ),
                "items", List.of(Map.of("itemKey", "IK_1", "itemCode", "I1")),
                "rules", List.of(Map.of(
                        "ruleKey", "R_B",
                        "ruleName", "B依赖A",
                        "rulePurpose", "CALC",
                        "target", Map.of("itemKey", "*", "fieldKey", "FK_B"),
                        "expression", Map.of(
                                "type", "EXPR_TEXT",
                                "text", "aVal",
                                "sources", List.of(Map.of(
                                        "alias", "aVal",
                                        "sourceKind", "OTHER_BLOCK",
                                        "sourceBlockKey", "BLK_A",
                                        "fieldCode", "valA",
                                        "fieldKey", "FK_A"
                                ))
                        )
                ))
        );
        TemplateCheckContext cycleCtx = new TemplateCheckContext(
                101L, "COMMON", null,
                List.of(blockA, blockB),
                Set.of(), Set.of(),
                Map.of(), Map.of(), Map.of(), Map.of(), List.of()
        );
        List<ValidationIssue> cycleIssues = checkEngine.check(cycleCtx);
        assertTrue(cycleIssues.stream().anyMatch(i -> "CYCLE_RULE".equals(i.code())), "应检出跨块循环依赖");
        assertTrue(cycleIssues.stream().anyMatch(i -> "UNDECLARED_IDENTIFIER".equals(i.code())), "应检出未声明变量");

        // 1c. FetchPlanValidator: 取数方案路由指向缺失规则 + 多条默认取数规则
        Map<String, Object> fetchBlock = Map.of(
                "blockKey", "BLK_F",
                "tableType", "DETAIL",
                "storageMode", "DTL_JSON",
                "fields", List.of(Map.of("fieldKey", "FK_1", "fieldCode", "c1", "fieldName", "列1", "dataType", "TEXT")),
                "fetchPlans", List.of(
                        Map.of("planKey", "P1", "isDefault", true, "resourceCode", "IF_VALID"),
                        Map.of("planKey", "P2", "isDefault", true, "resourceCode", "IF_UNKNOWN")
                )
        );
        TemplateCheckContext fetchCtx = new TemplateCheckContext(
                102L, "COMMON", null,
                List.of(fetchBlock),
                Set.of(), Set.of("IF_VALID"),
                Map.of(), Map.of(), Map.of(), Map.of(),
                List.of(new TemplateCheckContext.RoutedFetchPlanRef(9001L, "默认方案", "BLK_F", "P_MISSING"))
        );
        List<ValidationIssue> fetchIssues = checkEngine.check(fetchCtx);
        assertTrue(fetchIssues.stream().anyMatch(i -> "MULTI_DEFAULT_FETCH_PLAN".equals(i.code())));
        assertTrue(fetchIssues.stream().anyMatch(i -> "INVALID_FETCH_RESOURCE".equals(i.code())));
        assertTrue(fetchIssues.stream().anyMatch(i -> "FETCH_PLAN_MISSING".equals(i.code())));

        // 1d. EntityBindingValidator: 实体块缺列、未知列与类型不一致
        Map<String, Object> entityBlock = Map.of(
                "blockKey", "BLK_ENT",
                "tableType", "DETAIL",
                "storageMode", "ENTITY",
                "fields", List.of(
                        Map.of("fieldKey", "FK_1", "fieldCode", "COL_A", "fieldName", "A", "dataType", "NUMBER", "storagePath", "WRONG_COL"),
                        Map.of("fieldKey", "FK_2", "fieldCode", "UNKNOWN_COL", "fieldName", "未知", "dataType", "TEXT", "storagePath", "UNKNOWN_COL")
                )
        );
        TemplateCheckContext.EntityCatalogSnapshot catSnap = new TemplateCheckContext.EntityCatalogSnapshot(
                8001L, "OOS_PC_ACCOUNT_ENTITY_REL", true,
                List.of(
                        Map.of("fieldCode", "COL_A", "dataType", "TEXT"),
                        Map.of("fieldCode", "COL_B", "dataType", "NUMBER")
                )
        );
        TemplateCheckContext entCtx = new TemplateCheckContext(
                103L, "COMMON", null,
                List.of(entityBlock),
                Set.of(), Set.of(),
                Map.of(), Map.of(),
                Map.of("BLK_ENT", catSnap), Map.of(), List.of()
        );
        List<ValidationIssue> entIssues = checkEngine.check(entCtx);
        assertTrue(entIssues.stream().anyMatch(i -> "ENTITY_FIELD_UNKNOWN".equals(i.code())));
        assertTrue(entIssues.stream().anyMatch(i -> "ENTITY_TYPE_MISMATCH".equals(i.code())));
        assertTrue(entIssues.stream().anyMatch(i -> "ENTITY_STORAGE_MISMATCH".equals(i.code())));
        assertTrue(entIssues.stream().anyMatch(i -> "ENTITY_COLUMNS_MISSING".equals(i.code())));
    }

    // 2. BigDecimal 定义快照哈希确定性（零浮点，18位大数与不同数值类型/键序一致）
    @Test
    void bigDecimalCanonicalHashIsDeterministicAndPrecisionSafe() {
        Map<String, Object> def1 = new LinkedHashMap<>();
        def1.put("zKey", new BigDecimal("1234567890123456.7800"));
        def1.put("aScale", 2);
        def1.put("zero", new BigDecimal("0.00"));
        def1.put("ignored", null);

        Map<String, Object> def2 = new LinkedHashMap<>();
        def2.put("aScale", new BigDecimal("2.0"));
        def2.put("zero", 0L);
        def2.put("zKey", new BigDecimal("1234567890123456.78"));

        Map<String, Object> defDifferent = new LinkedHashMap<>();
        defDifferent.put("aScale", 2);
        defDifferent.put("zero", 0);
        defDifferent.put("zKey", new BigDecimal("1234567890123456.79"));

        String hash1 = JsonCodec.sha256(DefinitionCanonicalizer.canonicalize(def1));
        String hash2 = JsonCodec.sha256(DefinitionCanonicalizer.canonicalize(def2));
        String hashDiff = JsonCodec.sha256(DefinitionCanonicalizer.canonicalize(defDifferent));

        assertEquals(hash1, hash2, "键序不同、尾随零不同的等价 BigDecimal 定义应产出完全一致的哈希");
        assertNotEquals(hash1, hashDiff, "18 位高精度大数末位差异绝不能因浮点截断而碰撞");
    }

    // 3. 并发/交错修改草稿导致发布 REV_CONFLICT 拒止 + 同 requestId 发布幂等回放
    @Test
    void concurrentDraftEditCausesRevConflictAndSameRequestIdReplaysIdempotently() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> created = catalogService.createTemplate(Map.of(
                "tmplCode", "T10_SEAM_" + suffix,
                "tmplName", "T10 发布并发与幂等测试",
                "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        int rev1 = ((Number) created.get("draftRev")).intValue();

        // 模拟另一用户先修改草稿导致 DRAFT_REV 递进
        Map<String, Object> updated = draftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", rev1,
                "manifest", Map.of("tmplCode", "T10_SEAM_" + suffix, "tmplName", "T10 发布并发与幂等测试-已更新")
        ));
        int rev2 = ((Number) updated.get("draftRev")).intValue();
        assertEquals(rev1 + 1, rev2);

        // 持旧 rev1 发起发布必须被 REV_CONFLICT 拒止且 retryable = true
        BizException conflict = assertThrows(BizException.class, () ->
                publishService.publishDraft(verGid, rev1, "REQ-CONFLICT-" + suffix));
        assertEquals("REV_CONFLICT", conflict.getCode());
        assertTrue(conflict.isRetryable());

        // 并发多线程同 requestId 发布：均应幂等成功且返回同一定义哈希
        String sameReqId = "REQ-IDEMP-" + suffix;
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        try {
            Callable<Map<String, Object>> task = () -> {
                UserContext.set(users.loadUserByUsername("admin"));
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    return publishService.publishDraft(verGid, rev2, sameReqId);
                } finally {
                    UserContext.clear();
                }
            };
            Future<Map<String, Object>> f1 = pool.submit(task);
            Future<Map<String, Object>> f2 = pool.submit(task);
            Map<String, Object> r1 = f1.get(10, TimeUnit.SECONDS);
            Map<String, Object> r2 = f2.get(10, TimeUnit.SECONDS);
            assertEquals("PUBLISHED", r1.get("versionState"));
            assertEquals("PUBLISHED", r2.get("versionState"));
            assertEquals(r1.get("definitionHash"), r2.get("definitionHash"));
            assertNotNull(r1.get("definitionHash"));
        } finally {
            pool.shutdownNow();
        }

        // 同 requestId 携带不同 expectedDraftRev 必须被拒绝
        BizException dupEx = assertThrows(BizException.class, () ->
                publishService.publishDraft(verGid, rev2 + 99, sameReqId));
        assertEquals("DUPLICATE_KEY", dupEx.getCode());

        // TemplateFacade 深不可变快照验证：顶层与嵌套 Map/List 均不可变
        TemplateDefinition def = templateFacade.getVersionDefinition(verGid);
        assertEquals("PUBLISHED", def.versionState());
        assertTrue(def.isPublished());
        assertFalse(templateFacade.isQueryOnlyVersion(verGid));
        assertThrows(UnsupportedOperationException.class, () -> def.manifest().put("tamper", "x"));
        assertThrows(UnsupportedOperationException.class, () -> def.blocks().clear());
        assertThrows(UnsupportedOperationException.class, () -> def.blocks().get(0).put("blockName", "篡改"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> nestedFields = (List<Map<String, Object>>) def.blocks().get(0).get("fields");
        assertThrows(UnsupportedOperationException.class, () -> nestedFields.add(Map.of()));
        assertThrows(UnsupportedOperationException.class, () -> nestedFields.get(0).put("fieldName", "篡改"));

        List<EntityCatalogMeta> catalogs = templateFacade.listEntityDataCatalogs();
        assertFalse(catalogs.isEmpty());
        EntityCatalogMeta firstCat = catalogs.get(0);
        assertThrows(UnsupportedOperationException.class, () -> firstCat.columns().clear());
        if (!firstCat.columns().isEmpty()) {
            assertThrows(UnsupportedOperationException.class, () -> firstCat.columns().get(0).put("name", "篡改"));
        }
    }

    // 4. 真实双线程交错：阶段 A 预检通过后、阶段 B 持锁提交前并发改稿提升 DRAFT_REV 触发 REV_CONFLICT 拒止
    @Test
    void interleavedConcurrentDraftEditAfterPrecheckRejectsPublishWithRevConflict() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> created = catalogService.createTemplate(Map.of(
                "tmplCode", "T10_RACE_" + suffix,
                "tmplName", "T10 阶段间并发改稿测试",
                "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        int rev1 = ((Number) created.get("draftRev")).intValue();

        ExecutorService otherEditor = Executors.newSingleThreadExecutor();
        try {
            BizException ex = assertThrows(BizException.class, () ->
                    publishService.publishDraftWithHook(verGid, rev1, "REQ-RACE-" + suffix, () -> {
                        // 在阶段 A 全量校验通过后、阶段 B 进入短事务锁行前，另一线程提交草稿修改
                        Future<?> editFuture = otherEditor.submit(() -> {
                            UserContext.set(users.loadUserByUsername("admin"));
                            try {
                                draftService.saveDraft(verGid, Map.of(
                                        "expectedDraftRev", rev1,
                                        "manifest", Map.of("tmplCode", "T10_RACE_" + suffix, "tmplName", "并发修改后的名称")
                                ));
                            } finally {
                                UserContext.clear();
                            }
                        });
                        try {
                            editFuture.get(10, TimeUnit.SECONDS);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    }));
            assertEquals("REV_CONFLICT", ex.getCode());
            assertTrue(ex.isRetryable());

            // 确认版本仍停留在 DRAFT 且 DRAFT_REV 已推进为 rev1 + 1
            TemplateDefinition after = templateFacade.getVersionDefinition(verGid);
            assertEquals("DRAFT", after.versionState());
            assertEquals(rev1 + 1, after.draftRev());
        } finally {
            otherEditor.shutdownNow();
        }
    }

    // 5. 预检通过后取数方案路由并发漂移触发发布拒止（锁后二次复验）
    @Test
    void fetchProfileRouteDriftAfterPrecheckRejectsPublish() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> created = catalogService.createTemplate(Map.of(
                "tmplCode", "T10_ROUTE_" + suffix,
                "tmplName", "T10 取数路由漂移测试",
                "scopeType", "COMMON"
        ));
        long tmplGid = ((Number) created.get("tmplGid")).longValue();
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        int rev1 = ((Number) created.get("draftRev")).intValue();

        // 保存一条有效取数规则 PLAN_A
        Map<String, Object> saved = draftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", rev1,
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_MAIN",
                        "blockName", "主块",
                        "tableType", "DIMENSION",
                        "storageMode", "DIM_JSON",
                        "fields", List.of(
                                Map.of("fieldKey", "FK_CODE", "fieldCode", "itemCode", "fieldName", "项目编码", "dataType", "TEXT", "role", "ITEM_CODE"),
                                Map.of("fieldKey", "FK_AMT", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER")
                        ),
                        "items", List.of(Map.of("itemKey", "IK_1", "itemCode", "I1", "itemName", "项目一")),
                        "fetchPlans", List.of(Map.of("planKey", "PLAN_A", "planName", "默认规则", "resourceGid", 8201L, "isDefault", true))
                ))
        ));
        int rev2 = ((Number) saved.get("draftRev")).intValue();

        long profileGid = Math.abs(UUID.randomUUID().getMostSignificantBits());
        long itemGid = profileGid + 1;
        java.sql.Timestamp now = java.sql.Timestamp.from(java.time.Instant.now());

        // 在阶段 A 预检通过后、阶段 B 持锁前，并发新增一条绑定路由（签名漂移）
        BizException driftEx = assertThrows(BizException.class, () ->
                publishService.publishDraftWithHook(verGid, rev2, "REQ-DRIFT-" + suffix, () -> {
                    jdbc.update(
                            "INSERT INTO OOS_PC_RPT_FETCH_PROFILE (PROFILE_GID, PROFILE_CODE, PROFILE_NAME, DESCRIPTION, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                            "VALUES (?, ?, ?, '', ?, 'admin', ?, 'admin')",
                            profileGid, "PF_" + suffix, "并发漂移方案", now, now);
                    jdbc.update(
                            "INSERT INTO OOS_PC_RPT_FETCH_PROFILE_ITEM (PROFILE_ITEM_GID, PROFILE_GID, TMPL_GID, BLOCK_KEY, PLAN_KEY, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                            "VALUES (?, ?, ?, 'BLK_MAIN', 'PLAN_A', ?, 'admin', ?, 'admin')",
                            itemGid, profileGid, tmplGid, now, now);
                }));
        assertEquals("REV_CONFLICT", driftEx.getCode());
        assertTrue(driftEx.isRetryable());

        // 若路由指向版本中不存在的规则 PLAN_MISSING，则以 FETCH_PLAN_MISSING 阻断发布
        jdbc.update("UPDATE OOS_PC_RPT_FETCH_PROFILE_ITEM SET PLAN_KEY = 'PLAN_MISSING' WHERE PROFILE_ITEM_GID = ?", itemGid);
        BizException missingEx = assertThrows(BizException.class, () ->
                publishService.publishDraft(verGid, rev2, "REQ-MISS-" + suffix));
        assertEquals("FETCH_PLAN_MISSING", missingEx.getCode());
    }
}
