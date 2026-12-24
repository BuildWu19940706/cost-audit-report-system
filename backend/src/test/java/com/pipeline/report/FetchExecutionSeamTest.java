package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.facade.FillDataFacade;

import com.pipeline.report.adapter.port.FetchPageResponse;
import com.pipeline.report.module.fetch.application.FetchPreviewUseCase;
import com.pipeline.report.module.fetch.application.FetchCommitUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.ExternalFetchPort;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_fetch;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Import(FetchExecutionSeamTest.FakeFetchConfig.class)
@Transactional
class FetchExecutionSeamTest {

    @TestConfiguration
    static class FakeFetchConfig {
        @Bean
        @Primary
        FakeExternalFetchAdapter fakeExternalFetchAdapter() {
            return new FakeExternalFetchAdapter();
        }
    }

    static class FakeExternalFetchAdapter implements ExternalFetchPort {
        private BiFunction<String, Integer, FetchPageResponse> handler = (code, pageNo) ->
                FetchPageResponse.builder()
                        .success(true)
                        .sourceBatch("FAKE-EMPTY")
                        .pageNo(pageNo)
                        .totalPages(1)
                        .totalCount(0)
                        .hasMore(false)
                        .expectedFields(List.of())
                        .rows(List.of())
                        .build();

        void respondWith(BiFunction<String, Integer, FetchPageResponse> handler) {
            this.handler = handler;
        }

        void respondSinglePage(List<String> expectedFields, List<Map<String, Object>> rows) {
            respondWith((code, pageNo) -> FetchPageResponse.builder()
                    .success(true)
                    .sourceBatch("FAKE-BATCH-1")
                    .pageNo(pageNo)
                    .totalPages(1)
                    .totalCount(rows.size())
                    .hasMore(false)
                    .expectedFields(expectedFields)
                    .rows(rows)
                    .build());
        }

        @Override
        public FetchPageResponse fetchPage(String resourceCode, Map<String, Object> params, int pageNo, int pageSize) {
            return handler.apply(resourceCode, pageNo);
        }
    }

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private FillDataFacade fillDataFacade;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private FetchCommitUseCase fetchCommitUseCase;
    @Autowired private FetchPreviewUseCase fetchPreviewUseCase;
    @Autowired private FakeExternalFetchAdapter fakeFetchAdapter;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void loginAdmin() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    // 覆盖规则：AT50 / DQ01
    @Test
    @SuppressWarnings("unchecked")
    void clearFieldsWriteUpdatesMatchedClearsUnmatchedMappedFieldsKeepsRemarkAndInsertsNewKeys() {
        long relUnitGid = createDetailMaterial("FETCH_AT50", "CLEAR_FIELDS_WRITE", "KEEP", List.of("contractNo"));

        // 预置旧记录 A、B，均含未映射的手工备注列
        saveBlockUseCase.saveBlockData(relUnitGid, "BLK_DTL", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(
                        Map.of("values", Map.of("contractNo", "A", "revenueAmt", "100", "remark", "A手工备注")),
                        Map.of("values", Map.of("contractNo", "B", "revenueAmt", "200", "remark", "B手工备注"))
                )
        ));

        // 外部接口返回 A（新金额 150）与新主键 C（金额 300），不返回 B
        fakeFetchAdapter.respondSinglePage(
                List.of("contractNo", "revenueAmt"),
                List.of(
                        Map.of("contractNo", "A", "revenueAmt", "150"),
                        Map.of("contractNo", "C", "revenueAmt", "300")
                )
        );

        Map<String, Object> preview = fetchPreviewUseCase.previewFetch(relUnitGid, "BLK_DTL", "FP_1", "TASK_PERIOD", Map.of(), null);
        assertEquals(1, ((Number) preview.get("updateCount")).intValue());
        assertEquals(1, ((Number) preview.get("clearFieldCount")).intValue());
        assertEquals(1, ((Number) preview.get("insertCount")).intValue());
        assertEquals(0, ((Number) preview.get("deleteCount")).intValue());

        fetchCommitUseCase.commitFetch(((Number) preview.get("execGid")).longValue(), "AT50-COMMIT");

        Map<String, Map<String, Object>> byContract = loadDetailValuesByKey(relUnitGid, "TASK_PERIOD", "contractNo");
        assertEquals(Set.of("A", "B", "C"), byContract.keySet());
        // A：映射字段更新，未映射手工备注保留
        assertEquals("150", byContract.get("A").get("revenueAmt"));
        assertEquals("A手工备注", byContract.get("A").get("remark"));
        // B：记录、主键、未映射备注均保留，映射结果字段 revenueAmt 清空
        assertEquals("B", byContract.get("B").get("contractNo"));
        assertNull(byContract.get("B").get("revenueAmt"));
        assertEquals("B手工备注", byContract.get("B").get("remark"));
        // C：明细表新增记录
        assertEquals("300", byContract.get("C").get("revenueAmt"));
    }

    // 覆盖规则：AT53 / AT57 / DQ02
    @Test
    void emptySuccessResultHonorsKeepErrorAndClearScopeWithoutTouchingOtherPeriods() {
        long keepRel = createDetailMaterial("FETCH_EMPTY_KEEP", "SYNC_KEYS", "KEEP", List.of("contractNo"), "ROW_PERIOD");
        long errRel = createDetailMaterial("FETCH_EMPTY_ERR", "SYNC_KEYS", "ERROR", List.of("contractNo"), "ROW_PERIOD");
        long clearRel = createDetailMaterial("FETCH_EMPTY_CLR", "SYNC_KEYS", "CLEAR_SCOPE", List.of("contractNo"), "ROW_PERIOD");

        for (long rel : List.of(keepRel, errRel, clearRel)) {
            saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of(
                    "periodKey", "YEAR:2025",
                    "rows", List.of(Map.of("values", Map.of("contractNo", "C-2025", "revenueAmt", "500")))
            ));
            saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of(
                    "periodKey", "YEAR:2024",
                    "rows", List.of(Map.of("values", Map.of("contractNo", "C-2024", "revenueAmt", "400")))
            ));
        }

        // 外部接口返回成功零条结果
        fakeFetchAdapter.respondSinglePage(List.of("contractNo", "revenueAmt"), List.of());

        // 1. ERROR 策略：中止并抛 EMPTY_RESULT，2025 与 2024 原数据均完整保留
        BizException errEx = assertThrows(BizException.class,
                () -> fetchPreviewUseCase.previewFetch(errRel, "BLK_DTL", "FP_1", "YEAR:2025", Map.of(), null));
        assertEquals("EMPTY_RESULT", errEx.getCode());
        assertEquals(Set.of("C-2025"), loadDetailValuesByKey(errRel, "YEAR:2025", "contractNo").keySet());
        assertEquals(Set.of("C-2024"), loadDetailValuesByKey(errRel, "YEAR:2024", "contractNo").keySet());

        // 2. KEEP 策略：允许提交但不删除任何记录
        Map<String, Object> keepPreview = fetchPreviewUseCase.previewFetch(keepRel, "BLK_DTL", "FP_1", "YEAR:2025", Map.of(), null);
        assertEquals(0, ((Number) keepPreview.get("deleteCount")).intValue());
        fetchCommitUseCase.commitFetch(((Number) keepPreview.get("execGid")).longValue(), "AT53-KEEP");
        assertEquals(Set.of("C-2025"), loadDetailValuesByKey(keepRel, "YEAR:2025", "contractNo").keySet());
        assertEquals(Set.of("C-2024"), loadDetailValuesByKey(keepRel, "YEAR:2024", "contractNo").keySet());

        // 3. CLEAR_SCOPE 策略：仅清空目标期间 YEAR:2025，其他期间 YEAR:2024 必须完整保留（AT57/DQ02）
        Map<String, Object> clearPreview = fetchPreviewUseCase.previewFetch(clearRel, "BLK_DTL", "FP_1", "YEAR:2025", Map.of(), null);
        assertEquals(1, ((Number) clearPreview.get("deleteCount")).intValue());
        fetchCommitUseCase.commitFetch(((Number) clearPreview.get("execGid")).longValue(), "AT53-CLEAR");
        assertTrue(loadDetailValuesByKey(clearRel, "YEAR:2025", "contractNo").isEmpty());
        assertEquals("400", loadDetailValuesByKey(clearRel, "YEAR:2024", "contractNo").get("C-2024").get("revenueAmt"));
    }

    // 覆盖规则：AT53 / T09 / R63 / BUG-001（4 写入策略 × 3 空集策略矩阵）
    @Test
    void successEmptyResultMatrixKeepsClearFieldsWriteScopeAndDeletesOnlyDetailRows() {
        String[] strategies = {"FIELD_UPDATE", "CLEAR_FIELDS_WRITE", "CLEAR_DATA_WRITE", "SYNC_KEYS"};
        String[] policies = {"KEEP", "ERROR", "CLEAR_SCOPE"};
        int seq = 0;
        for (String strategy : strategies) {
            for (String policy : policies) {
                String code = "FETCH_MTX_" + (++seq);
                long rel = createDetailMaterial(code, strategy, policy, List.of("contractNo"));
                saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of(
                        "periodKey", "TASK_PERIOD",
                        "rows", List.of(
                                Map.of("values", Map.of("contractNo", "A", "revenueAmt", "100", "remark", "A人工备注")),
                                Map.of("values", Map.of("contractNo", "B", "revenueAmt", "200", "remark", "B人工备注"))
                        )
                ));
                // 接口成功返回零条
                fakeFetchAdapter.respondSinglePage(List.of("contractNo", "revenueAmt"), List.of());
                String label = strategy + "+" + policy;

                if ("ERROR".equals(policy)) {
                    BizException errEx = assertThrows(BizException.class,
                            () -> fetchPreviewUseCase.previewFetch(rel, "BLK_DTL", "FP_1", "TASK_PERIOD", Map.of(), null), label);
                    assertEquals("EMPTY_RESULT", errEx.getCode(), label);
                    assertEmptySetRowsIntact(rel, label);
                    continue;
                }

                Map<String, Object> preview = fetchPreviewUseCase.previewFetch(rel, "BLK_DTL", "FP_1", "TASK_PERIOD", Map.of(), null);
                // 规格 §8.1：清空结果字段后写入遇成功空集保留原数据；其余写入策略的 CLEAR_SCOPE 才删除目标范围
                boolean shouldDelete = "CLEAR_SCOPE".equals(policy) && !"CLEAR_FIELDS_WRITE".equals(strategy);
                if ("CLEAR_SCOPE".equals(policy) && "CLEAR_FIELDS_WRITE".equals(strategy)) {
                    assertEquals("KEEP", preview.get("emptyPolicyApplied"), label + "：应按保留原值执行");
                }
                assertEquals(shouldDelete ? 2 : 0, ((Number) preview.get("deleteCount")).intValue(), label);
                fetchCommitUseCase.commitFetch(((Number) preview.get("execGid")).longValue(), "MTX-" + code);

                if (shouldDelete) {
                    assertTrue(loadDetailValuesByKey(rel, "TASK_PERIOD", "contractNo").isEmpty(),
                            label + "：CLEAR_SCOPE 应删除指定范围明细");
                } else {
                    assertEmptySetRowsIntact(rel, label);
                }
            }
        }
    }

    private void assertEmptySetRowsIntact(long rel, String label) {
        Map<String, Map<String, Object>> rows = loadDetailValuesByKey(rel, "TASK_PERIOD", "contractNo");
        assertEquals(Set.of("A", "B"), rows.keySet(), label + "：目标行不得被空集删除");
        assertEquals("100", rows.get("A").get("revenueAmt"), label + "：A 金额应保留");
        assertEquals("A人工备注", rows.get("A").get("remark"), label + "：A 备注应保留");
        assertEquals("200", rows.get("B").get("revenueAmt"), label + "：B 金额应保留");
        assertEquals("B人工备注", rows.get("B").get("remark"), label + "：B 备注应保留");
    }

    // 覆盖规则：AT53 / T09 / R63 / BUG-001（维度项目不被空集删除）
    @Test
    void dimensionBlockRejectsDeleteStrategiesAndKeepsItemsOnEmptySuccessResult() {
        long rel = createDimensionMaterial("FETCH_DIM_EMPTY");
        saveBlockUseCase.saveBlockData(rel, "BLK_DIM", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("costAmt", "777", "remark", "维度人工备注")))
        ));
        fakeFetchAdapter.respondSinglePage(List.of("itemCode", "costAmt"), List.of());

        // 删除记录类策略与空集删除范围策略在维度块上必须被拒绝，原数据不动（T09 / R63）
        for (String planKey : List.of("FP_CLR_SCOPE", "FP_DATA", "FP_SYNC")) {
            BizException ex = assertThrows(BizException.class,
                    () -> fetchPreviewUseCase.previewFetch(rel, "BLK_DIM", planKey, "TASK_PERIOD", Map.of(), null), planKey);
            assertEquals("VALIDATION_ERROR", ex.getCode(), planKey);
            Map<String, Map<String, Object>> items = loadDimensionRows(rel);
            assertEquals("777", items.get("IK_1").get("costAmt"), planKey + "：维度值不得被删除");
            assertEquals("维度人工备注", items.get("IK_1").get("remark"), planKey + "：维度备注不得被清除");
        }

        // 清空结果字段后写入遇成功空集：保留维度项目及其值
        Map<String, Object> preview = fetchPreviewUseCase.previewFetch(rel, "BLK_DIM", "FP_KEEP", "TASK_PERIOD", Map.of(), null);
        assertEquals(0, ((Number) preview.get("deleteCount")).intValue());
        fetchCommitUseCase.commitFetch(((Number) preview.get("execGid")).longValue(), "DIM-EMPTY");
        Map<String, Map<String, Object>> items = loadDimensionRows(rel);
        assertEquals(Set.of("IK_1"), items.keySet());
        assertEquals("777", items.get("IK_1").get("costAmt"));
        assertEquals("维度人工备注", items.get("IK_1").get("remark"));
    }

    // 覆盖规则：AT54 / AT59 / DQ04
    @Test
    void fetchRejectsFailureMissingFieldIncompletePaginationAndDistinguishesNullBlankFromZeroFalse() {
        long rel = createDetailMaterialWithFlag("FETCH_AT54_59", "FIELD_UPDATE", "CLEAR_SCOPE", List.of("contractNo"));

        saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(
                        Map.of("values", Map.of("contractNo", "K1", "revenueAmt", "100", "activeFlag", true, "remark", "旧说明1")),
                        Map.of("values", Map.of("contractNo", "K2", "revenueAmt", "200", "activeFlag", true, "remark", "旧说明2"))
                )
        ));

        // 1. AT54-A：接口明确失败（即使空集策略为 CLEAR_SCOPE，绝不可误当空集清空原数据）
        fakeFetchAdapter.respondWith((code, pageNo) -> FetchPageResponse.builder()
                .success(false).errorMessage("中台超时").pageNo(pageNo).rows(List.of()).build());
        BizException failEx = assertThrows(BizException.class,
                () -> fetchPreviewUseCase.previewFetch(rel, "BLK_DTL", "FP_1", "TASK_PERIOD", Map.of(), null));
        assertEquals("FETCH_FAILED", failEx.getCode());
        assertEquals(Set.of("K1", "K2"), loadDetailValuesByKey(rel, "TASK_PERIOD", "contractNo").keySet());

        // 2. AT54-B：缺少应有契约字段
        fakeFetchAdapter.respondSinglePage(
                List.of("contractNo", "revenueAmt", "activeFlag", "remark"),
                List.of(Map.of("contractNo", "K1", "revenueAmt", "88"))
        );
        BizException missingEx = assertThrows(BizException.class,
                () -> fetchPreviewUseCase.previewFetch(rel, "BLK_DTL", "FP_1", "TASK_PERIOD", Map.of(), null));
        assertEquals("MISSING_FIELD", missingEx.getCode());

        // 3. AT54-C：分页不全（声明 totalPages=2 且 totalCount=2，但第 1 页仅返回 1 条即提前 hasMore=false）
        fakeFetchAdapter.respondWith((code, pageNo) -> FetchPageResponse.builder()
                .success(true)
                .sourceBatch("INCOMPLETE-BATCH")
                .pageNo(pageNo)
                .totalPages(2)
                .totalCount(2)
                .hasMore(false)
                .expectedFields(List.of("contractNo", "revenueAmt", "activeFlag", "remark"))
                .rows(List.of(Map.of("contractNo", "K1", "revenueAmt", "88", "activeFlag", true, "remark", "部分页")))
                .build());
        BizException incompleteEx = assertThrows(BizException.class,
                () -> fetchPreviewUseCase.previewFetch(rel, "BLK_DTL", "FP_1", "TASK_PERIOD", Map.of(), null));
        assertEquals("FETCH_INCOMPLETE", incompleteEx.getCode());
        assertEquals("100", loadDetailValuesByKey(rel, "TASK_PERIOD", "contractNo").get("K1").get("revenueAmt"));

        // 4. AT59 / DQ04：null 与空白清空目标旧值；0 与 false（否）保留为有效值
        Map<String, Object> k1Row = new LinkedHashMap<>();
        k1Row.put("contractNo", "K1");
        k1Row.put("revenueAmt", null);
        k1Row.put("activeFlag", false);
        k1Row.put("remark", "   ");

        Map<String, Object> k2Row = new LinkedHashMap<>();
        k2Row.put("contractNo", "K2");
        k2Row.put("revenueAmt", 0);
        k2Row.put("activeFlag", false);
        k2Row.put("remark", "有效说明");

        fakeFetchAdapter.respondSinglePage(
                List.of("contractNo", "revenueAmt", "activeFlag", "remark"),
                List.of(k1Row, k2Row)
        );
        Map<String, Object> preview = fetchPreviewUseCase.previewFetch(rel, "BLK_DTL", "FP_1", "TASK_PERIOD", Map.of(), null);
        fetchCommitUseCase.commitFetch(((Number) preview.get("execGid")).longValue(), "AT59-COMMIT");

        Map<String, Map<String, Object>> after = loadDetailValuesByKey(rel, "TASK_PERIOD", "contractNo");
        assertNull(after.get("K1").get("revenueAmt"));
        assertEquals(false, after.get("K1").get("activeFlag"));
        assertNull(after.get("K1").get("remark"));
        assertEquals("0", after.get("K2").get("revenueAmt"));
        assertEquals(false, after.get("K2").get("activeFlag"));
        assertEquals("有效说明", after.get("K2").get("remark"));
    }

    // 覆盖规则：AT58 / AT11
    @Test
    @SuppressWarnings("unchecked")
    void compositeBusinessKeySyncsIndependentlyAndCommitRejectsConcurrentModification() {
        long rel = createCompositeKeyMaterial("FETCH_AT58_11");

        // 预置两条相同 contractNo 但不同 costCenter 的记录
        saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(
                        Map.of("values", Map.of("contractNo", "HT-01", "costCenter", "CC-A", "revenueAmt", "100")),
                        Map.of("values", Map.of("contractNo", "HT-01", "costCenter", "CC-B", "revenueAmt", "200"))
                )
        ));

        // 1. AT58：复合主键 [contractNo, costCenter] 同步 —— 更新 (HT-01, CC-A)，删除 (HT-01, CC-B)，新增 (HT-01, CC-C)
        fakeFetchAdapter.respondSinglePage(
                List.of("contractNo", "costCenter", "revenueAmt"),
                List.of(
                        Map.of("contractNo", "HT-01", "costCenter", "CC-A", "revenueAmt", "180"),
                        Map.of("contractNo", "HT-01", "costCenter", "CC-C", "revenueAmt", "350")
                )
        );
        Map<String, Object> preview1 = fetchPreviewUseCase.previewFetch(rel, "BLK_DTL", "FP_COMP", "TASK_PERIOD", Map.of(), null);
        assertEquals(1, ((Number) preview1.get("updateCount")).intValue());
        assertEquals(1, ((Number) preview1.get("insertCount")).intValue());
        assertEquals(1, ((Number) preview1.get("deleteCount")).intValue());
        fetchCommitUseCase.commitFetch(((Number) preview1.get("execGid")).longValue(), "AT58-COMMIT");

        Map<String, String> afterSync = loadCompositeAmounts(rel);
        assertEquals(Map.of("HT-01|CC-A", "180", "HT-01|CC-C", "350"), afterSync);

        // 2. AT11：再次预检后，提交前有人手工保存了新数据 -> 提交必须抛 REV_CONFLICT 且保留并发保存值
        fakeFetchAdapter.respondSinglePage(
                List.of("contractNo", "costCenter", "revenueAmt"),
                List.of(Map.of("contractNo", "HT-01", "costCenter", "CC-A", "revenueAmt", "999"))
        );
        Map<String, Object> stalePreview = fetchPreviewUseCase.previewFetch(rel, "BLK_DTL", "FP_COMP", "TASK_PERIOD", Map.of(), null);
        long staleExecGid = ((Number) stalePreview.get("execGid")).longValue();

        saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("contractNo", "HT-99", "costCenter", "CC-X", "revenueAmt", "777")))
        ));

        BizException conflictEx = assertThrows(BizException.class, () -> fetchCommitUseCase.commitFetch(staleExecGid, "AT11-STALE"));
        assertEquals("REV_CONFLICT", conflictEx.getCode());
        Map<String, String> afterConflict = loadCompositeAmounts(rel);
        assertEquals("180", afterConflict.get("HT-01|CC-A"));
        assertEquals("777", afterConflict.get("HT-99|CC-X"));
    }

    @SuppressWarnings("unchecked")
    private long createCompositeKeyMaterial(String code) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code,
                "tmplName", "复合主键取数测试_" + code,
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_DTL",
                        "blockName", "成本中心合同明细",
                        "tableType", "DETAIL",
                        "storageMode", "DTL_JSON"
                ))
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) created.get("blocks");
        Map<String, Object> block = blocks.get(0);
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_CNO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_CC", "fieldCode", "costCenter", "fieldName", "成本中心", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "revenueAmt", "fieldName", "收入金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        block.put("fetchPlans", List.of(Map.of(
                "planKey", "FP_COMP",
                "planName", "复合主键同步方案",
                "resourceGid", 8202L,
                "writeStrategy", "SYNC_KEYS",
                "emptyPolicy", "KEEP",
                "periodMode", "TASK_WIDE",
                "keyFields", List.of("contractNo", "costCenter"),
                "mappings", List.of(
                        Map.of("sourceField", "contractNo", "targetField", "contractNo"),
                        Map.of("sourceField", "costCenter", "targetField", "costCenter"),
                        Map.of("sourceField", "revenueAmt", "targetField", "revenueAmt")
                )
        )));
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        bindingUseCase.registerNewMaterial(1001L, code, "复合主键资料_" + code, "", verGid, List.of("ORG_EAST"), false);

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> code.equals(item.get("costMonitorId")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> loadCompositeAmounts(long relUnitGid) {
        Map<String, Object> detail = workspaceQuery.getMaterialDetail(relUnitGid, "BLK_DTL", "TASK_PERIOD", 1, 100);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) detail.get("data")).get("rows");
        Map<String, String> out = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> v = (Map<String, Object>) row.get("values");
            out.put(v.get("contractNo") + "|" + v.get("costCenter"), String.valueOf(v.get("revenueAmt")));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private long createDetailMaterialWithFlag(String code, String writeStrategy, String emptyPolicy, List<String> keyFields) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code,
                "tmplName", "取数异常与空值测试_" + code,
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_DTL",
                        "blockName", "合同明细",
                        "tableType", "DETAIL",
                        "storageMode", "DTL_JSON"
                ))
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) created.get("blocks");
        Map<String, Object> block = blocks.get(0);
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_CNO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "revenueAmt", "fieldName", "收入金额", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_FLG", "fieldCode", "activeFlag", "fieldName", "是否有效", "dataType", "BOOLEAN", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_RMK", "fieldCode", "remark", "fieldName", "说明", "dataType", "TEXT", "visible", true, "editable", true)
        ));
        block.put("fetchPlans", List.of(Map.of(
                "planKey", "FP_1",
                "planName", "测试取数方案",
                "resourceGid", 8202L,
                "writeStrategy", writeStrategy,
                "emptyPolicy", emptyPolicy,
                "periodMode", "TASK_WIDE",
                "keyFields", keyFields,
                "mappings", List.of(
                        Map.of("sourceField", "contractNo", "targetField", "contractNo"),
                        Map.of("sourceField", "revenueAmt", "targetField", "revenueAmt"),
                        Map.of("sourceField", "activeFlag", "targetField", "activeFlag"),
                        Map.of("sourceField", "remark", "targetField", "remark")
                )
        )));
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        bindingUseCase.registerNewMaterial(1001L, code, "取数资料_" + code, "", verGid, List.of("ORG_EAST"), false);

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> code.equals(item.get("costMonitorId")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private long createDimensionMaterial(String code) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code,
                "tmplName", "维度取数空集测试_" + code,
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_DIM",
                        "blockName", "成本维度块",
                        "tableType", "DIMENSION",
                        "storageMode", "DIM_JSON"
                ))
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) created.get("blocks");
        Map<String, Object> block = blocks.get(0);
        block.put("unitAggregation", Map.of("enabled", false, "fields", List.of()));
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "costAmt", "fieldName", "成本金额", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_RMK", "fieldCode", "remark", "fieldName", "备注", "dataType", "TEXT", "visible", true, "editable", true)
        ));
        block.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "运维成本")));
        List<Map<String, Object>> mappings = List.of(
                Map.of("sourceField", "itemCode", "targetField", "itemCode"),
                Map.of("sourceField", "costAmt", "targetField", "costAmt")
        );
        block.put("fetchPlans", List.of(
                Map.of("planKey", "FP_CLR_SCOPE", "planName", "清空结果字段+清空范围",
                        "resourceGid", 8202L, "writeStrategy", "CLEAR_FIELDS_WRITE", "emptyPolicy", "CLEAR_SCOPE",
                        "isDefault", true, "keyFields", List.of("itemCode"), "mappings", mappings),
                Map.of("planKey", "FP_KEEP", "planName", "清空结果字段+保留",
                        "resourceGid", 8202L, "writeStrategy", "CLEAR_FIELDS_WRITE", "emptyPolicy", "KEEP",
                        "keyFields", List.of("itemCode"), "mappings", mappings),
                Map.of("planKey", "FP_DATA", "planName", "清空数据后写入",
                        "resourceGid", 8202L, "writeStrategy", "CLEAR_DATA_WRITE", "emptyPolicy", "KEEP",
                        "keyFields", List.of("itemCode"), "mappings", mappings),
                Map.of("planKey", "FP_SYNC", "planName", "按主键同步",
                        "resourceGid", 8202L, "writeStrategy", "SYNC_KEYS", "emptyPolicy", "KEEP",
                        "keyFields", List.of("itemCode"), "mappings", mappings)
        ));
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        bindingUseCase.registerNewMaterial(1001L, code, "维度取数资料_" + code, "", verGid, List.of("ORG_EAST"), false);

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> code.equals(item.get("costMonitorId")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Map<String, Object>> loadDimensionRows(long relUnitGid) {
        Map<String, Object> detail = workspaceQuery.getMaterialDetail(relUnitGid, "BLK_DIM", "TASK_PERIOD", 1, 100);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) detail.get("data")).get("rows");
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            result.put(String.valueOf(row.get("itemKey")), (Map<String, Object>) row.get("values"));
        }
        return result;
    }

    private long createDetailMaterial(String code, String writeStrategy, String emptyPolicy, List<String> keyFields) {
        return createDetailMaterial(code, writeStrategy, emptyPolicy, keyFields, "TASK_WIDE");
    }

    @SuppressWarnings("unchecked")
    private long createDetailMaterial(String code, String writeStrategy, String emptyPolicy, List<String> keyFields, String periodMode) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code,
                "tmplName", "取数边界测试_" + code,
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_DTL",
                        "blockName", "合同明细",
                        "tableType", "DETAIL",
                        "storageMode", "DTL_JSON"
                ))
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) created.get("blocks");
        Map<String, Object> block = blocks.get(0);
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_CNO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "revenueAmt", "fieldName", "收入金额", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_RMK", "fieldCode", "remark", "fieldName", "手工备注", "dataType", "TEXT", "visible", true, "editable", true)
        ));
        block.put("fetchPlans", List.of(Map.of(
                "planKey", "FP_1",
                "planName", "测试取数方案",
                "resourceGid", 8202L,
                "writeStrategy", writeStrategy,
                "emptyPolicy", emptyPolicy,
                "periodMode", periodMode,
                "keyFields", keyFields,
                "mappings", List.of(
                        Map.of("sourceField", "contractNo", "targetField", "contractNo"),
                        Map.of("sourceField", "revenueAmt", "targetField", "revenueAmt")
                )
        )));
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        bindingUseCase.registerNewMaterial(1001L, code, "取数资料_" + code, "", verGid, List.of("ORG_EAST"), false);
        // AT57/DQ02：跨期间隔离用例需要资料按周期分份，才允许 YEAR:2024 / YEAR:2025 共存
        if ("ROW_PERIOD".equals(periodMode)) {
            jdbc.update("UPDATE OOS_PC_SOURCE_INDEX SET IS_COM_ANN = 1 WHERE TASK_GID = 1001 AND COST_MONITOR_ID = ?", code);
        }

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST"));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> code.equals(item.get("costMonitorId")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Map<String, Object>> loadDetailValuesByKey(long relUnitGid, String periodKey, String keyField) {
        Map<String, Object> detail = workspaceQuery.getMaterialDetail(relUnitGid, "BLK_DTL", periodKey, 1, 100);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) detail.get("data")).get("rows");
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> values = (Map<String, Object>) row.get("values");
            result.put(String.valueOf(values.get(keyField)), values);
        }
        return result;
    }

    // 覆盖规则：FIX-W1-06 —— BigDecimal 尾随零、20位高精度数值及 ENTITY CLEAR_SCOPE 不触发 STAGE_CORRUPTED 且精度无损
    @Test
    @SuppressWarnings("unchecked")
    void bigDecimalTrailingZerosHighPrecisionAndEntityClearScopeCommitWithoutCorruption() {
        // 1. DTL_JSON：Mock 返回带尾随零的 BigDecimal("100.00") 与 20 位高精度 BigDecimal("123456789012345678.95")
        long dtlRel = createDetailMaterial("FCH_W1_06_BD", "SYNC_KEYS", "KEEP", List.of("contractNo"));
        fakeFetchAdapter.respondSinglePage(
                List.of("contractNo", "revenueAmt"),
                List.of(
                        Map.of("contractNo", "C-TRAIL", "revenueAmt", new java.math.BigDecimal("100.00")),
                        Map.of("contractNo", "C-BIG", "revenueAmt", new java.math.BigDecimal("123456789012345678.95"))
                )
        );
        Map<String, Object> preview = fetchPreviewUseCase.previewFetch(dtlRel, "BLK_DTL", "FP_1", "TASK_PERIOD", Map.of(), null);
        long execGid = ((Number) preview.get("execGid")).longValue();
        Map<String, Object> committed = fetchCommitUseCase.commitFetch(execGid, "CMT-W1-06-BD");
        assertEquals("COMMITTED", committed.get("status"));

        Map<String, Map<String, Object>> rows = loadDetailValuesByKey(dtlRel, "TASK_PERIOD", "contractNo");
        assertEquals("100", String.valueOf(rows.get("C-TRAIL").get("revenueAmt")));
        assertEquals("123456789012345678.95", String.valueOf(rows.get("C-BIG").get("revenueAmt")),
                "超过 15 位有效数字的大金额经 preview -> stage -> commit 必须精度零丢失");

        // 2. ENTITY 实体表含 NUMERIC(18,2) 旧行，空集触发 CLEAR_SCOPE 删行不误报 STAGE_CORRUPTED
        Map<String, Object> entTmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "FCH_W1_06_ENT",
                "tmplName", "实体取数清空测试",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_ENT", "blockName", "特殊资产",
                        "tableType", "DETAIL", "storageMode", "ENTITY",
                        "businessType", "SPECIAL_ASSET", "resourceGid", 8002L))
        ));
        long entVer = ((Number) entTmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> entBlocks = (List<Map<String, Object>>) entTmpl.get("blocks");
        entBlocks.get(0).put("fetchPlans", List.of(Map.of(
                "planKey", "FP_ENT_CLR", "planName", "空集清空实体",
                "resourceGid", 8202L, "writeStrategy", "SYNC_KEYS", "emptyPolicy", "CLEAR_SCOPE",
                "periodMode", "TASK_WIDE", "keyFields", List.of("ASSET_CODE"),
                "mappings", List.of(
                        Map.of("sourceField", "assetCode", "targetField", "ASSET_CODE"),
                        Map.of("sourceField", "oriVal", "targetField", "ACC_ASSE_ORI_VAL")
                )
        )));
        Map<String, Object> entSaved = templateDraftService.saveDraft(entVer, Map.of("blocks", entBlocks));
        templatePublishService.publishDraft(entVer, ((Number) entSaved.get("draftRev")).intValue(), "PUB-W1-06-ENT");
        bindingUseCase.registerNewMaterial(1001L, "FCH_W1_06_ENT", "实体空集资料", "", entVer, List.of("ORG_EAST"), false);
        long entRel = ((List<Map<String, Object>>) workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST")).get("items")).stream()
                .filter(i -> "FCH_W1_06_ENT".equals(i.get("costMonitorId")))
                .map(i -> ((Number) i.get("relUnitGid")).longValue()).findFirst().orElseThrow();

        saveBlockUseCase.saveBlockData(entRel, "BLK_ENT", Map.of("rows", List.of(Map.of("values", Map.of(
                "ASSET_CODE", "AST-CLR-1", "ASSET_NAME", "待删资产", "ACC_ASSE_ORI_VAL", "888.00")))));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(1) FROM OOS_PC_SPEC_ASSET_CARD WHERE REL_UNIT_GID = ?", Integer.class, entRel));

        fakeFetchAdapter.respondSinglePage(List.of("assetCode", "oriVal"), List.of());
        Map<String, Object> entPreview = fetchPreviewUseCase.previewFetch(entRel, "BLK_ENT", "FP_ENT_CLR", "TASK_PERIOD", Map.of(), null);
        assertEquals(1, ((Number) entPreview.get("deleteCount")).intValue());
        Map<String, Object> entCommit = fetchCommitUseCase.commitFetch(((Number) entPreview.get("execGid")).longValue(), "CMT-W1-06-ENT");
        assertEquals("COMMITTED", entCommit.get("status"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(1) FROM OOS_PC_SPEC_ASSET_CARD WHERE REL_UNIT_GID = ?", Integer.class, entRel));
    }

    // 覆盖规则：FIX-W1-06 —— 篡改单行 PAYLOAD_JSON 或连带伪造 PAYLOAD_HASH 均触发 STAGE_CORRUPTED 且不落库
    @Test
    void stageRejectsModifiedPayloadAndRecomputedRowHash() {
        long rel = createDetailMaterial("FCH_W1_06_TAMPER", "SYNC_KEYS", "KEEP", List.of("contractNo"));
        fakeFetchAdapter.respondSinglePage(List.of("contractNo", "revenueAmt"), List.of(
                Map.of("contractNo", "A", "revenueAmt", "100")
        ));
        Map<String, Object> preview = fetchPreviewUseCase.previewFetch(rel, "BLK_DTL", "FP_1", "TASK_PERIOD", Map.of(), null);
        long execGid = ((Number) preview.get("execGid")).longValue();

        jdbc.update("UPDATE OOS_PC_RPT_EXEC_STAGE SET PAYLOAD_JSON = '{}' WHERE EXEC_GID = ?", execGid);
        BizException rowMismatch = assertThrows(BizException.class, () -> fetchCommitUseCase.commitFetch(execGid, "BAD-ROW-HASH"));
        assertEquals("STAGE_CORRUPTED", rowMismatch.getCode());

        jdbc.update("UPDATE OOS_PC_RPT_EXEC_STAGE SET PAYLOAD_HASH = ? WHERE EXEC_GID = ?",
                com.pipeline.report.shared.jdbc.JsonCodec.sha256("{}"), execGid);
        BizException batchMismatch = assertThrows(BizException.class, () -> fetchCommitUseCase.commitFetch(execGid, "BAD-BATCH-HASH"));
        assertEquals("STAGE_CORRUPTED", batchMismatch.getCode());
        assertFalse(fillDataFacade.hasAnyBusinessData(rel));
    }
}
