package com.pipeline.report;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.module.fill.application.InstanceStateUseCase;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.facade.FillDataFacade;

import com.pipeline.report.adapter.port.FetchPageResponse;
import com.pipeline.report.module.calc.application.CalculateUseCase;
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

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-006 批次 1（4.2 / 4.4 / 4.5 / 4.14 / 4.15）数据正确性回归用例。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr006_data;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Import(Cr006DataIntegrityTest.FakeFetchConfig.class)
class Cr006DataIntegrityTest {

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
                FetchPageResponse.builder().success(true).sourceBatch("FAKE-EMPTY").pageNo(pageNo)
                        .totalPages(1).totalCount(0).hasMore(false).expectedFields(List.of()).rows(List.of()).build();

        void respondSinglePage(List<String> expectedFields, List<Map<String, Object>> rows) {
            this.handler = (code, pageNo) -> FetchPageResponse.builder()
                    .success(true).sourceBatch("FAKE-BATCH-1").pageNo(pageNo)
                    .totalPages(1).totalCount(rows.size()).hasMore(false)
                    .expectedFields(expectedFields).rows(rows).build();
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
    @Autowired private InstanceStateUseCase instanceStateUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private CalculateUseCase calculateUseCase;
    @Autowired private FetchCommitUseCase fetchCommitUseCase;
    @Autowired private FetchPreviewUseCase fetchPreviewUseCase;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private FakeExternalFetchAdapter fakeAdapter;

    @BeforeEach
    void loginAdmin() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    // 覆盖规则：C11 / AT04 —— CALC 纵向汇总排除本行，VALIDATE 保留含本行（50.04 由现有用例守护）
    @Test
    @SuppressWarnings("unchecked")
    void calcSelfScopeExcludesCurrentRowWhenCalculatingVerticalSum() {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_CALC");
        block.put("blockName", "纵向合计块");
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_A", "fieldCode", "valA", "fieldName", "其他行合计", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_B", "fieldCode", "valB", "fieldName", "合计结果", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        block.put("items", List.of(
                Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "行1"),
                Map.of("itemKey", "IK_2", "itemCode", "02", "itemName", "行2")
        ));
        block.put("rules", List.of(Map.of(
                "ruleKey", "R_SUM_OTHER",
                "ruleName", "合计其余行",
                "rulePurpose", "CALC",
                "target", Map.of("fieldKey", "FK_B", "fieldCode", "valB", "itemKey", "*"),
                "expression", Map.of(
                        "type", "EXPR_TEXT",
                        "text", "S1",
                        "sources", List.of(Map.of(
                                "alias", "S1", "sourceKind", "RECORD_SET", "orgScope", "SELF",
                                "fieldKey", "FK_A", "fieldCode", "valA", "aggMode", "SUM"
                        ))
                ),
                "config", Map.of()
        )));

        long rel = createMaterial("CR006_CALC_SELF", List.of(block), List.of("ORG_HQ"));
        saveBlockUseCase.saveBlockData(rel, "BLK_CALC", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(
                        Map.of("itemKey", "IK_1", "values", Map.of("valA", "10")),
                        Map.of("itemKey", "IK_2", "values", Map.of("valA", "30"))
                )
        ));

        calculateUseCase.executeCalculate(rel, "BLK_CALC", "TASK_PERIOD", null, false, null);

        Map<String, Map<String, Object>> byItem = new LinkedHashMap<>();
        for (Map<String, Object> row : (List<Map<String, Object>>) fillDataFacade.loadBlockRows(rel, block, "TASK_PERIOD", 1, 100).get("rows")) {
            byItem.put(String.valueOf(row.get("itemKey")), (Map<String, Object>) row.get("values"));
        }
        // 不含本行：IK_1 只合计 IK_2，IK_2 只合计 IK_1；若包含本行两侧都会是 40
        assertEquals("30", byItem.get("IK_1").get("valB"));
        assertEquals("10", byItem.get("IK_2").get("valB"));
    }

    // 覆盖规则：AT65 —— NO_BUSINESS 状态下所有写入路径拒写，零变更放行
    @Test
    void noBusinessDeclarationBlocksWritesOnEveryPath() {
        long rel = createMaterial("CR006_NO_BIZ", List.of(detailBlock("BLK_DTL")), List.of("ORG_EAST"));
        instanceStateUseCase.setBusinessState(rel, "NO_BUSINESS", null);
        Integer rev = revision(rel);

        BizException manual = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(rel, "BLK_DTL",
                Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "A", "revenueAmt", "100"))))));
        assertEquals("FORBIDDEN", manual.getCode());
        assertEquals("当前资料已声明无相关业务，禁止写入数据；如需填报请先撤销声明", manual.getMessage());

        // 取数/计算/汇总/回导共用的系统写入入口同样拦截
        BizException generated = assertThrows(BizException.class, () -> fillDataFacade.saveGeneratedBlockData(rel, "BLK_DTL",
                Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "A", "revenueAmt", "100")))), ChangeOrigin.FORMULA_CALC));
        assertEquals("FORBIDDEN", generated.getCode());

        // 零行保存放行且不产生变更
        Map<String, Object> empty = saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of("rows", List.of()));
        assertEquals(false, empty.get("changed"));
        assertEquals(rev, revision(rel));

        instanceStateUseCase.setBusinessState(rel, "HAS_DATA", null);
        Map<String, Object> saved = saveBlockUseCase.saveBlockData(rel, "BLK_DTL",
                Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "A", "revenueAmt", "100")))));
        assertEquals(true, saved.get("changed"));
    }

    // 覆盖规则：AT44 —— 明细块单元格写保护仅作用于人工保存
    @Test
    @SuppressWarnings("unchecked")
    void detailCellWriteProtectionOnlyAppliesToManualSave() {
        Map<String, Object> block = detailBlock("BLK_DTL");
        Map<String, Object> fields = new HashMap<>();
        List<Map<String, Object>> fieldList = List.of(
                Map.of("fieldKey", "FK_CNO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "revenueAmt", "fieldName", "收入金额", "dataType", "NUMBER", "visible", true, "readonly", true),
                Map.of("fieldKey", "FK_CALC", "fieldCode", "calcAmt", "fieldName", "计算金额", "dataType", "NUMBER", "visible", true, "editable", true)
        );
        fields.putAll(block);
        fields.put("fields", fieldList);
        fields.put("rules", List.of(Map.of(
                "ruleKey", "R_CALC_AMT",
                "ruleName", "计算金额",
                "rulePurpose", "CALC",
                "target", Map.of("fieldKey", "FK_CALC", "fieldCode", "calcAmt", "itemKey", "*"),
                "expression", Map.of("type", "CONST", "value", "1"),
                "config", Map.of()
        )));

        long rel = createMaterial("CR006_CELL_GUARD", List.of(fields), List.of("ORG_EAST"));

        BizException readonly = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(rel, "BLK_DTL",
                Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "A", "revenueAmt", "100"))))));
        assertEquals("READONLY_CELL", readonly.getCode());

        BizException formula = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(rel, "BLK_DTL",
                Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "A", "calcAmt", "999"))))));
        assertEquals("FORBIDDEN", formula.getCode());

        // 客户端回传 MANUAL_OVERRIDE 不能绕过单元格配置：未配置 allowManualOverride 仍拒绝
        BizException forced = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(rel, "BLK_DTL",
                Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "A", "calcAmt", "999"),
                        "valueStates", Map.of("calcAmt", "MANUAL_OVERRIDE"))))));
        assertEquals("FORBIDDEN", forced.getCode());
        assertTrue(forced.getMessage().contains("公式计算单元格"), forced.getMessage());

        // 同一请求经系统写入入口（取数/计算/汇总/回导）不得被拦截
        Map<String, Object> generated = fillDataFacade.saveGeneratedBlockData(rel, "BLK_DTL",
                Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "A", "revenueAmt", "100")))), ChangeOrigin.FORMULA_CALC);
        assertEquals(true, generated.get("changed"));

        List<Map<String, Object>> rows = (List<Map<String, Object>>) fillDataFacade.loadBlockRows(rel, block, "TASK_PERIOD", 1, 20).get("rows");
        assertEquals(1, rows.size());
        assertEquals("100", ((Map<String, Object>) rows.get(0).get("values")).get("revenueAmt"));
    }

    // 覆盖规则：AT44 —— 实体块人工保存时原样回传的数值列不得因类型不同被误判为篡改
    @Test
    @SuppressWarnings("unchecked")
    void entityCellWriteProtectionDoesNotMisjudgeUnchangedNumericValue() {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_ENT");
        block.put("blockName", "特殊资产卡片");
        block.put("tableType", "DETAIL");
        block.put("storageMode", "ENTITY");
        block.put("businessType", "SPECIAL_ASSET");
        block.put("resourceGid", 8002L);
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_ENT_ASSET_CODE", "fieldCode", "ASSET_CODE", "fieldName", "资产编码",
                        "dataType", "TEXT", "storagePath", "ASSET_CODE", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_ENT_ASSET_NAME", "fieldCode", "ASSET_NAME", "fieldName", "资产名称",
                        "dataType", "TEXT", "storagePath", "ASSET_NAME", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_ENT_ACC_NET_VAL", "fieldCode", "ACC_NET_VAL", "fieldName", "资产净值",
                        "dataType", "NUMBER", "storagePath", "ACC_NET_VAL", "visible", true, "editable", true)
        ));
        block.put("rules", List.of(Map.of(
                "ruleKey", "R_NET_VALUE",
                "ruleName", "资产净值",
                "rulePurpose", "CALC",
                "target", Map.of("fieldKey", "FK_ENT_ACC_NET_VAL", "fieldCode", "ACC_NET_VAL", "itemKey", "*"),
                "expression", Map.of("type", "CONST", "value", "1"),
                "config", Map.of()
        )));

        long rel = createMaterial("CR006_ENT_GUARD", List.of(block), List.of("ORG_EAST"));
        fillDataFacade.saveGeneratedBlockData(rel, "BLK_ENT", Map.of("rows", List.of(Map.of(
                "recordKey", "ENT_1",
                "values", Map.of("ASSET_CODE", "A001", "ASSET_NAME", "资产一", "ACC_NET_VAL", "100.00")))), ChangeOrigin.FORMULA_CALC);

        // 物理列为 NUMERIC，前端回传整数 100：规范化后等于 100.00，不得抛 READONLY_CELL / FORBIDDEN
        Map<String, Object> saved = saveBlockUseCase.saveBlockData(rel, "BLK_ENT", Map.of("rows", List.of(Map.of(
                "recordKey", "ENT_1",
                "values", Map.of("ASSET_CODE", "A001", "ASSET_NAME", "资产二", "ACC_NET_VAL", 100)))));
        assertEquals(true, saved.get("changed"));

        // 前端按两位小数回传字符串 "100.00"（Excel 回导/金额格式化常见），与库内 100 等价，同样不得判为篡改
        Map<String, Object> savedText = saveBlockUseCase.saveBlockData(rel, "BLK_ENT", Map.of("rows", List.of(Map.of(
                "recordKey", "ENT_1",
                "values", Map.of("ASSET_CODE", "A001", "ASSET_NAME", "资产三", "ACC_NET_VAL", "100.00")))));
        assertEquals(true, savedText.get("changed"));

        // 真正改写公式目标列仍被拒绝
        BizException forbidden = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(rel, "BLK_ENT",
                Map.of("rows", List.of(Map.of("recordKey", "ENT_1", "values", Map.of("ACC_NET_VAL", "999"))))));
        assertEquals("FORBIDDEN", forbidden.getCode());
    }

    // 覆盖规则：AT51 —— 数值主键 1001.0 与 1001 归一化后匹配
    @Test
    @SuppressWarnings("unchecked")
    void numericSourceKeyMatchesStringTargetKeyAndWritesCanonicalValue() {
        long rel = createMaterial("CR006_KEY_NUM", List.of(detailBlockWithFetchPlan("FIELD_UPDATE")), List.of("ORG_EAST"));
        saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "1001", "revenueAmt", "10")))));

        fakeAdapter.respondSinglePage(List.of("contractNo", "revenueAmt"),
                List.of(Map.of("contractNo", 1001.0d, "revenueAmt", "150")));
        Map<String, Object> preview = fetchPreviewUseCase.previewFetch(rel, "BLK_DTL", "FP_1", "TASK_PERIOD", Map.of(), null);
        assertEquals(0, ((Number) preview.get("insertCount")).intValue());
        assertEquals(1, ((Number) preview.get("updateCount")).intValue());

        fetchCommitUseCase.commitFetch(((Number) preview.get("execGid")).longValue(), "CR006-KEY-NUM");
        Map<String, Object> row = (Map<String, Object>) ((List<Map<String, Object>>) fillDataFacade
                .loadBlockRows(rel, detailBlock("BLK_DTL"), "TASK_PERIOD", 1, 20).get("rows")).get(0);
        Map<String, Object> values = (Map<String, Object>) row.get("values");
        assertEquals("1001", values.get("contractNo"));
        assertEquals("150", values.get("revenueAmt"));
    }

    // 覆盖规则：AT51 —— 字符串前导零编码不参与数值归一化，仍视为不同主键
    @Test
    void leadingZeroStringKeyIsNotTreatedAsNumber() {
        long rel = createMaterial("CR006_KEY_ZERO", List.of(detailBlockWithFetchPlan("FIELD_UPDATE")), List.of("ORG_EAST"));
        saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "1001", "revenueAmt", "10")))));

        fakeAdapter.respondSinglePage(List.of("contractNo", "revenueAmt"),
                List.of(Map.of("contractNo", "01001", "revenueAmt", "150")));
        BizException ex = assertThrows(BizException.class, () ->
                fetchPreviewUseCase.previewFetch(rel, "BLK_DTL", "FP_1", "TASK_PERIOD", Map.of(), null));
        assertEquals("VALIDATION_ERROR", ex.getCode());
        assertTrue(ex.getMessage().contains("01001"), ex.getMessage());
    }

    // 覆盖规则：AT50 —— SYNC_KEYS 下 1001 与 1001.0 不再删旧建新
    @Test
    void syncKeysDoesNotRebuildRowsWhenOnlyNumericRepresentationDiffers() {
        long rel = createMaterial("CR006_KEY_SYNC", List.of(detailBlockWithFetchPlan("SYNC_KEYS")), List.of("ORG_EAST"));
        saveBlockUseCase.saveBlockData(rel, "BLK_DTL", Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "1001", "revenueAmt", "10")))));

        fakeAdapter.respondSinglePage(List.of("contractNo", "revenueAmt"),
                List.of(Map.of("contractNo", 1001.0d, "revenueAmt", "10")));
        Map<String, Object> preview = fetchPreviewUseCase.previewFetch(rel, "BLK_DTL", "FP_1", "TASK_PERIOD", Map.of(), null);
        assertEquals(0, ((Number) preview.get("deleteCount")).intValue());
        assertEquals(0, ((Number) preview.get("insertCount")).intValue());
        assertEquals(1, ((Number) preview.get("updateCount")).intValue());
    }

    // 覆盖规则：AT52 —— 未落库的模板合成行不产生 CLEAR_FIELDS，也不造空记录
    @Test
    @SuppressWarnings("unchecked")
    void clearFieldsSkipsUnsavedSyntheticDimensionRows() {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_DIM");
        block.put("blockName", "维度取数块");
        block.put("tableType", "DIMENSION");
        block.put("storageMode", "DIM_JSON");
        block.put("matchFields", List.of("itemCode"));
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_A", "fieldCode", "valA", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        block.put("items", List.of(
                Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "行1"),
                Map.of("itemKey", "IK_2", "itemCode", "02", "itemName", "行2")
        ));
        block.put("fetchPlans", List.of(Map.of(
                "planKey", "FP_1",
                "planName", "维度取数",
                "resourceGid", 8202L,
                "writeStrategy", "CLEAR_FIELDS_WRITE",
                "emptyPolicy", "KEEP",
                "periodMode", "TASK_WIDE",
                "keyFields", List.of("itemCode"),
                "mappings", List.of(
                        Map.of("sourceField", "valA", "targetField", "valA")
                )
        )));

        long rel = createMaterial("CR006_DIM_CLEAR", List.of(block), List.of("ORG_EAST"));
        saveBlockUseCase.saveBlockData(rel, "BLK_DIM", Map.of("periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1",
                        "values", Map.of("valA", "10"),
                        "valueStates", Map.of("valA", "MANUAL")))));

        List<Map<String, Object>> before = (List<Map<String, Object>>) fillDataFacade.loadBlockRows(rel, block, "TASK_PERIOD", 1, 100).get("rows");
        assertEquals(2, before.size());
        Map<String, Boolean> savedFlags = new LinkedHashMap<>();
        for (Map<String, Object> row : before) savedFlags.put(String.valueOf(row.get("itemKey")), (Boolean) row.get("saved"));
        assertEquals(true, savedFlags.get("IK_1"));
        assertEquals(false, savedFlags.get("IK_2"));
        Integer rev = revision(rel);

        fakeAdapter.respondSinglePage(List.of("itemCode", "valA"),
                List.of(Map.of("itemCode", "01", "valA", "10")));
        Map<String, Object> preview = fetchPreviewUseCase.previewFetch(rel, "BLK_DIM", "FP_1", "TASK_PERIOD", Map.of(), null);
        assertEquals(0, ((Number) preview.get("clearFieldCount")).intValue());
        assertEquals(0, ((Number) preview.get("insertCount")).intValue());

        fetchCommitUseCase.commitFetch(((Number) preview.get("execGid")).longValue(), "CR006-DIM-CLEAR");
        Integer rowCount = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = 'BLK_DIM'", Integer.class, rel);
        assertEquals(1, rowCount);
        assertEquals(rev, revision(rel));
    }

    private Integer revision(long rel) {
        return jdbc.queryForObject("SELECT DATA_REV FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?", Integer.class, rel);
    }

    private Map<String, Object> detailBlock(String key) {
        Map<String, Object> block = new HashMap<>();
        block.put("blockKey", key);
        block.put("blockName", key);
        block.put("tableType", "DETAIL");
        block.put("storageMode", "DTL_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_CNO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "revenueAmt", "fieldName", "收入金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        return block;
    }

    private Map<String, Object> detailBlockWithFetchPlan(String writeStrategy) {
        Map<String, Object> block = detailBlock("BLK_DTL");
        block.put("fetchPlans", List.of(Map.of(
                "planKey", "FP_1",
                "planName", "主键规范化取数",
                "resourceGid", 8202L,
                "writeStrategy", writeStrategy,
                "emptyPolicy", "KEEP",
                "periodMode", "TASK_WIDE",
                "keyFields", List.of("contractNo"),
                "mappings", List.of(
                        Map.of("sourceField", "contractNo", "targetField", "contractNo"),
                        Map.of("sourceField", "revenueAmt", "targetField", "revenueAmt")
                )
        )));
        return block;
    }

    @SuppressWarnings("unchecked")
    private long createMaterial(String code, List<Map<String, Object>> blocks, List<String> compIds) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code, "tmplName", "CR006用例_" + code, "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        bindingUseCase.registerNewMaterial(1001L, code, "CR006资料_" + code, "", verGid, compIds, false);

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, compIds);
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> code.equals(item.get("costMonitorId")))
                .filter(item -> !Boolean.TRUE.equals(item.get("virtualDrilldown")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }
}
