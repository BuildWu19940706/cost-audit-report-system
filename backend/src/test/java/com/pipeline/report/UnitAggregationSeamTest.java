package com.pipeline.report;
import com.pipeline.report.module.fill.application.InstanceStateUseCase;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.aggregate.application.AggregateResults;
import com.pipeline.report.module.aggregate.application.ExecuteAggregateUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.approval.application.ApprovalUseCase;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import com.pipeline.report.kernel.period.PeriodResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_aggregate;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class UnitAggregationSeamTest {

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private InstanceStateUseCase instanceStateUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private ApprovalFacade approvalFacade;
    @Autowired private ApprovalUseCase approvalUseCase;
    @Autowired private ExecuteAggregateUseCase executeAggregateUseCase;
    @Autowired private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void loginAdmin() {
        login("admin");
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    private void login(String username) {
        UserContext.set(users.loadUserByUsername(username));
    }

    // 覆盖规则：AT74 / H04 废止（明细块强制禁止跨单位物理归集落库）
    @Test
    void detailBlockPhysicalAggregationIsStrictlyForbidden() {
        Map<String, Object> dtlBlock = new LinkedHashMap<>();
        dtlBlock.put("blockKey", "BLK_DTL");
        dtlBlock.put("blockName", "合同明细");
        dtlBlock.put("tableType", "DETAIL");
        dtlBlock.put("storageMode", "DTL_JSON");
        dtlBlock.put("unitAggregation", Map.of("enabled", false));
        dtlBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_CNO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amount", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));

        Map<String, Long> rels = createAndBind("AGG_AT74_NO_DTL", List.of(dtlBlock), List.of("ORG_HQ", "ORG_EAST"));
        long hqRel = rels.get("ORG_HQ");

        BizException ex = assertThrows(BizException.class, () -> AggregateResults.asMap(executeAggregateUseCase.executeAggregate(
                hqRel, "BLK_DTL", "TASK_PERIOD", List.of("ORG_EAST"), false, "AGG-DTL-FORBID")));
        assertEquals("FORBIDDEN", ex.getCode());
    }

    // 覆盖规则：AT74 / BUG-01（fieldKey 映射）与 BUG-02（指定行 RECALCULATE 不误伤同列基础行）
    @Test
    @SuppressWarnings("unchecked")
    void dimensionAggregationMapsFieldKeyAndPreservesBaseRowsUnderSpecifiedItemRecalc() {
        Map<String, Object> dimBlock = new LinkedHashMap<>();
        dimBlock.put("blockKey", "BLK_DIM");
        dimBlock.put("blockName", "成本汇总块");
        dimBlock.put("tableType", "DIMENSION");
        dimBlock.put("storageMode", "DIM_JSON");
        // 模拟前端设计器存入 fieldKey（FK_AMT）而非 fieldCode（costAmt）
        dimBlock.put("unitAggregation", Map.of("enabled", true, "fields", List.of("FK_AMT")));
        dimBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "costAmt", "fieldName", "成本金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        dimBlock.put("items", List.of(
                Map.of("itemKey", "IK_BASE", "itemCode", "01", "itemName", "运维成本"),
                Map.of("itemKey", "IK_TOTAL", "itemCode", "99", "itemName", "成本合计")
        ));
        // 仅 IK_TOTAL 行配置 RECALCULATE 规则，同列 IK_BASE 基础行必须正常参与汇总求和
        dimBlock.put("rules", List.of(Map.of(
                "ruleKey", "R_TOT",
                "ruleName", "合计重算",
                "rulePurpose", "CALC",
                "aggPhase", "RECALCULATE",
                "target", Map.of("fieldKey", "FK_AMT", "fieldCode", "costAmt", "itemKey", "IK_TOTAL"),
                "expression", Map.of(
                        "type", "EXPR_TEXT",
                        "text", "V1",
                        "sources", List.of(Map.of(
                                "alias", "V1", "sourceKind", "RECORD_SET", "fieldCode", "costAmt",
                                "aggMode", "SUM", "itemKeys", List.of("IK_BASE")
                        ))
                ),
                "config", Map.of("scale", 2)
        )));

        Map<String, Long> rels = createAndBind("AGG_AT74_KEY", List.of(dimBlock), List.of("ORG_HQ", "ORG_EAST", "ORG_NORTH"));
        long hqRel = rels.get("ORG_HQ");
        long eastRel = rels.get("ORG_EAST");
        long northRel = rels.get("ORG_NORTH");

        saveBlockUseCase.saveBlockData(eastRel, "BLK_DIM", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_BASE", "values", Map.of("costAmt", "120")))
        ));
        qualifyByMgmtReview(eastRel, "east_filler", "east_reviewer", "AT74-E");

        saveBlockUseCase.saveBlockData(northRel, "BLK_DIM", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_BASE", "values", Map.of("costAmt", "80")))
        ));
        qualifyByMgmtReview(northRel, "north_filler", "north_reviewer", "AT74-N");

        login("admin");
        Map<String, Object> agg = AggregateResults.asMap(executeAggregateUseCase.executeAggregate(
                hqRel, "BLK_DIM", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), false, "AGG-AT74-1"));
        assertEquals(true, agg.get("complete"));

        Map<String, String> byItem = new HashMap<>();
        for (Map<String, Object> r : loadBlockRows(hqRel, "BLK_DIM")) {
            Map<String, Object> vals = (Map<String, Object>) r.get("values");
            byItem.put(String.valueOf(r.get("itemKey")), String.valueOf(vals.get("costAmt")));
        }
        assertEquals("200", byItem.get("IK_BASE"));
        assertEquals("200", byItem.get("IK_TOTAL"));
    }

    // 覆盖规则：H06 / AT13 / DQ06
    @Test
    @SuppressWarnings("unchecked")
    void noBusinessChildCountsAsCompleteSourceAndReAggregateOverwritesAggFieldsWhileKeepingRemark() {
        Map<String, Object> dimBlock = new LinkedHashMap<>();
        dimBlock.put("blockKey", "BLK_DIM");
        dimBlock.put("blockName", "成本汇总块");
        dimBlock.put("tableType", "DIMENSION");
        dimBlock.put("storageMode", "DIM_JSON");
        dimBlock.put("unitAggregation", Map.of("enabled", true, "fields", List.of("costAmt")));
        dimBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "costAmt", "fieldName", "成本金额", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_RMK", "fieldCode", "remark", "fieldName", "备注", "dataType", "TEXT", "visible", true, "editable", true)
        ));
        dimBlock.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "运维成本")));

        Map<String, Long> rels = createAndBind("AGG_H06_13", List.of(dimBlock), List.of("ORG_HQ", "ORG_EAST", "ORG_NORTH"));
        long hqRel = rels.get("ORG_HQ");
        long eastRel = rels.get("ORG_EAST");
        long northRel = rels.get("ORG_NORTH");

        // 华东正常填报 150 并合格；华北声明无相关业务并合格（H06）
        saveBlockUseCase.saveBlockData(eastRel, "BLK_DIM", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("costAmt", "150", "remark", "华东备注")))
        ));
        qualifyByMgmtReview(eastRel, "east_filler", "east_reviewer", "H06-E");

        login("north_filler");
        instanceStateUseCase.setBusinessState(northRel, "NO_BUSINESS", null);
        qualifyByMgmtReview(northRel, "north_filler", "north_reviewer", "H06-N");

        // 1. H06：无业务来源也算合格，允许完整汇总（complete=true），且结果等于 150
        login("admin");
        Map<String, Object> agg1 = AggregateResults.asMap(executeAggregateUseCase.executeAggregate(
                hqRel, "BLK_DIM", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), false, "AGG-H06-1"));
        assertEquals(true, agg1.get("complete"));
        assertEquals(2, ((Number) agg1.get("includedCount")).intValue());
        Map<String, Object> vals1 = (Map<String, Object>) loadBlockRows(hqRel, "BLK_DIM").get(0).get("values");
        assertEquals("150", vals1.get("costAmt"));

        // 2. AT13 / DQ06：总部二次人工修改 costAmt=999 并自填未参与字段 remark，再执行汇总 -> costAmt 覆盖回 150，remark 保留
        saveBlockUseCase.saveBlockData(hqRel, "BLK_DIM", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("costAmt", "999", "remark", "总部核对说明")))
        ));
        AggregateResults.asMap(executeAggregateUseCase.executeAggregate(
                hqRel, "BLK_DIM", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), false, "AGG-H06-2"));
        Map<String, Object> vals2 = (Map<String, Object>) loadBlockRows(hqRel, "BLK_DIM").get(0).get("values");
        assertEquals("150", vals2.get("costAmt"));
        assertEquals("总部核对说明", vals2.get("remark"));
    }

    // 覆盖规则：AT74 / AT76（发布前阻断：维度汇总空字段、SOURCE_SUM 未勾选进汇总字段、明细块启用汇总、非法公式语法）
    @Test
    @SuppressWarnings("unchecked")
    void checkDraftBlocksEmptyAggFieldsDetailAggSourceSumMismatchAndInvalidFormula() {
        Map<String, Object> badDimBlock = new LinkedHashMap<>();
        badDimBlock.put("blockKey", "BLK_BAD_DIM");
        badDimBlock.put("blockName", "非法维度块");
        badDimBlock.put("tableType", "DIMENSION");
        badDimBlock.put("storageMode", "DIM_JSON");
        badDimBlock.put("unitAggregation", Map.of("enabled", true, "fields", List.of()));
        badDimBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_A", "fieldCode", "amtA", "fieldName", "金额A", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        badDimBlock.put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "项目1")));
        badDimBlock.put("rules", List.of(
                Map.of(
                        "ruleKey", "R_BAD_SUM",
                        "ruleName", "漏勾汇总字段规则",
                        "rulePurpose", "CALC",
                        "aggPhase", "SOURCE_SUM",
                        "target", Map.of("fieldKey", "FK_A", "fieldCode", "amtA", "itemKey", "*"),
                        "expression", Map.of("type", "EXPR_TEXT", "text", "amtA +", "sources", List.of()),
                        "config", Map.of("scale", 2)
                )
        ));

        Map<String, Object> badDetailBlock = new LinkedHashMap<>();
        badDetailBlock.put("blockKey", "BLK_BAD_DTL");
        badDetailBlock.put("blockName", "非法明细块");
        badDetailBlock.put("tableType", "DETAIL");
        badDetailBlock.put("storageMode", "DTL_JSON");
        badDetailBlock.put("unitAggregation", Map.of("enabled", true, "fields", List.of("FK_DAMT")));
        badDetailBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_DAMT", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));

        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "TMPL_AT74_CHECK", "tmplName", "发布前阻断校验测试", "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        templateDraftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"),
                "blocks", List.of(badDimBlock, badDetailBlock)
        ));

        List<com.pipeline.report.shared.api.ValidationIssue> issues = templateDraftService.checkDraft(verGid);
        Set<String> codes = new HashSet<>();
        for (com.pipeline.report.shared.api.ValidationIssue i : issues) {
            codes.add(i.getCode());
        }
        assertTrue(codes.contains("MISSING_AGG_FIELDS"), "启用维度汇总但未选字段应阻断");
        assertTrue(codes.contains("SOURCE_SUM_NOT_IN_AGG_FIELDS"), "SOURCE_SUM 目标字段未入汇总字段应阻断");
        assertTrue(codes.contains("INVALID_FORMULA_SYNTAX"), "末尾缺操作数公式 'amtA +' 应阻断");
        assertTrue(codes.contains("DETAIL_AGG_FORBIDDEN"), "明细块开启跨单位汇总应阻断");
    }

    // 覆盖规则：AT64 / CR-015（未启用跨单位汇总的块不展示历史遗留待更新）
    @Test
    @SuppressWarnings("unchecked")
    void staleFlagIsIgnoredWhenBlockHasNoUnitAggregation() {
        Map<String, Object> dimBlock = new LinkedHashMap<>();
        dimBlock.put("blockKey", "BLK_DIM");
        dimBlock.put("blockName", "未启用汇总块");
        dimBlock.put("tableType", "DIMENSION");
        dimBlock.put("storageMode", "DIM_JSON");
        dimBlock.put("unitAggregation", Map.of("enabled", false, "fields", List.of()));
        dimBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_C", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_N", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "costAmt", "fieldName", "成本金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        dimBlock.put("items", List.of(Map.of("itemKey", "IK_BASE", "itemCode", "01", "itemName", "运维成本")));

        Map<String, Long> rels = createAndBind("AGG_STALE_NO_AGG", List.of(dimBlock), List.of("ORG_HQ", "ORG_EAST"));
        long hqRel = rels.get("ORG_HQ");

        Map<String, Object> detail = workspaceQuery.getMaterialDetail(hqRel, "BLK_DIM", "TASK_PERIOD", 1, 100);
        String periodKey = String.valueOf(detail.get("periodKey"));
        // 模拟历史汇总遗留：块曾被标记待更新，但当前模板该块未启用跨单位汇总
        jdbcTemplate.update("UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ? WHERE REL_UNIT_GID = ?",
                JsonCodec.toJson(Map.of(PeriodResolver.scopedBlockKey("BLK_DIM", periodKey),
                        Map.of("dependencyStale", true))), hqRel);

        Map<String, Object> reloaded = workspaceQuery.getMaterialDetail(hqRel, "BLK_DIM", "TASK_PERIOD", 1, 100);
        Map<String, Object> blockState = (Map<String, Object>)
                ((Map<String, Object>) reloaded.get("blockStates")).get("BLK_DIM");
        assertFalse(Boolean.TRUE.equals(blockState.get("dependencyStale")), "未启用汇总的块不应下发待更新");

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_HQ"));
        Map<String, Object> hqRow = ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> "AGG_STALE_NO_AGG".equals(item.get("costMonitorId")))
                .filter(item -> "ORG_HQ".equals(item.get("sourceCompId")))
                .filter(item -> !Boolean.TRUE.equals(item.get("virtualDrilldown")))
                .findFirst().orElseThrow();
        assertFalse(Boolean.TRUE.equals(hqRow.get("dependencyStale")), "编制列表不应为未启用汇总的块显示待更新");
    }

    // 覆盖规则：H08 / H10 / AT46 / AT74 / BUG-004（联动重算只覆盖依赖块，人工值默认不被强制覆盖）
    @Test
    @SuppressWarnings("unchecked")
    void recalculationAfterAggregationOnlyTouchesDependentBlocksAndKeepsManualOverride() {
        Map<String, Object> blkA = new LinkedHashMap<>();
        blkA.put("blockKey", "BLK_A");
        blkA.put("blockName", "汇总块A");
        blkA.put("tableType", "DIMENSION");
        blkA.put("storageMode", "DIM_JSON");
        blkA.put("unitAggregation", Map.of("enabled", true, "fields", List.of("amt")));
        blkA.put("fields", List.of(
                Map.of("fieldKey", "FK_AC", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AN", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AAMT", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_ADER", "fieldCode", "derived", "fieldName", "派生", "dataType", "NUMBER", "visible", true, "editable", true, "formulaOverridable", true)
        ));
        blkA.put("items", List.of(Map.of("itemKey", "IK_A", "itemCode", "A01", "itemName", "汇总项目")));
        blkA.put("rules", List.of(Map.of(
                "ruleKey", "R_A_DER", "ruleName", "汇总后派生", "rulePurpose", "CALC", "aggPhase", "RECALCULATE",
                "target", Map.of("itemKey", "IK_A", "fieldKey", "FK_ADER", "fieldCode", "derived"),
                "expression", Map.of("type", "EXPR_TEXT", "text", "amt * 2", "sources", List.of(
                        Map.of("alias", "amt", "sourceKind", "CURRENT_RECORD", "fieldCode", "amt"))),
                "config", Map.of()
        )));

        Map<String, Object> blkB = new LinkedHashMap<>();
        blkB.put("blockKey", "BLK_B");
        blkB.put("blockName", "无关块B");
        blkB.put("tableType", "DIMENSION");
        blkB.put("storageMode", "DIM_JSON");
        blkB.put("unitAggregation", Map.of("enabled", false, "fields", List.of()));
        blkB.put("fields", List.of(
                Map.of("fieldKey", "FK_BC", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_BN", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_BAMT", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true, "formulaOverridable", true),
                Map.of("fieldKey", "FK_BRMK", "fieldCode", "remark", "fieldName", "备注", "dataType", "TEXT", "visible", true, "editable", true)
        ));
        blkB.put("items", List.of(Map.of("itemKey", "IK_B", "itemCode", "B01", "itemName", "无关项目")));
        blkB.put("rules", List.of(Map.of(
                "ruleKey", "R_B_CONST", "ruleName", "无关块重算", "rulePurpose", "CALC", "aggPhase", "RECALCULATE",
                "target", Map.of("itemKey", "IK_B", "fieldKey", "FK_BAMT", "fieldCode", "amt"),
                "expression", Map.of("type", "EXPR_TEXT", "text", "0 + 10", "sources", List.of()),
                "config", Map.of()
        )));

        Map<String, Long> rels = createAndBind("AGG_RECALC_SCOPE", List.of(blkA, blkB),
                List.of("ORG_HQ", "ORG_EAST", "ORG_NORTH"));
        long hqRel = rels.get("ORG_HQ");
        long eastRel = rels.get("ORG_EAST");
        long northRel = rels.get("ORG_NORTH");

        saveBlockUseCase.saveBlockData(eastRel, "BLK_A", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_A", "values", Map.of("amt", "120")))
        ));
        qualifyByMgmtReview(eastRel, "east_filler", "east_reviewer", "REC-E");
        saveBlockUseCase.saveBlockData(northRel, "BLK_A", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_A", "values", Map.of("amt", "80")))
        ));
        qualifyByMgmtReview(northRel, "north_filler", "north_reviewer", "REC-N");

        login("admin");
        // B 块人工覆盖 999 并填写备注，重算规则若全表强制执行会被改成 10 并清除覆盖
        saveBlockUseCase.saveBlockData(hqRel, "BLK_B", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of(
                        "itemKey", "IK_B",
                        "values", Map.of("amt", "999", "remark", "总部人工覆盖说明"),
                        "valueStates", Map.of("amt", "MANUAL_OVERRIDE")
                ))
        ));
        long revBefore = rowRev(hqRel, "BLK_B", "IK_B");

        Map<String, Object> agg = AggregateResults.asMap(executeAggregateUseCase.executeAggregate(
                hqRel, "BLK_A", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), false, "AGG-RECALC-1"));
        assertEquals(true, agg.get("complete"));

        Map<String, Map<String, Object>> aVals = dimValuesByItem(hqRel, "BLK_A");
        assertEquals("200", aVals.get("IK_A").get("amt"), "汇总块A应写入来源合计");
        assertEquals("400", aVals.get("IK_A").get("derived"), "汇总块A的依赖重算应执行");

        Map<String, Map<String, Object>> bVals = dimValuesByItem(hqRel, "BLK_B");
        assertEquals("999", bVals.get("IK_B").get("amt"), "无关块B的人工覆盖不得被强制覆盖");
        assertEquals("总部人工覆盖说明", bVals.get("IK_B").get("remark"), "无关块B的备注不得丢失");
        assertEquals(revBefore, rowRev(hqRel, "BLK_B", "IK_B"), "无关块B行修订不应因汇总联动而变化");
    }

    private long rowRev(long relUnitGid, String blockKey, String itemKey) {
        Long rev = jdbcTemplate.queryForObject(
                "SELECT ROW_REV FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND ITEM_KEY = ?",
                Long.class, relUnitGid, blockKey, itemKey);
        return rev == null ? 0L : rev;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Map<String, Object>> dimValuesByItem(long relUnitGid, String blockKey) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> r : loadBlockRows(relUnitGid, blockKey)) {
            out.put(String.valueOf(r.get("itemKey")), (Map<String, Object>) r.get("values"));
        }
        return out;
    }

    private void qualifyByMgmtReview(long relUnitGid, String filler, String reviewer, String reqPrefix) {
        login(filler);
        approvalUseCase.submit(relUnitGid, "MANAGEMENT", null, reqPrefix + "-SUB");
        approvalUseCase.review(relUnitGid, "PASS", "管理初审通过", "MGMT_AUDIT", reqPrefix + "-AUD");
        login(reviewer);
        approvalUseCase.review(relUnitGid, "PASS", "管理复核通过", "MGMT_REVIEW", reqPrefix + "-REV");
        assertTrue(approvalFacade.evaluateQualification(relUnitGid).qualified());
        login("admin");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Long> createAndBind(String code, List<Map<String, Object>> blocks, List<String> compIds) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code, "tmplName", "汇总边界测试_" + code, "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", blocks
        ));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        bindingUseCase.registerNewMaterial(1001L, code, "汇总资料_" + code, "", verGid, compIds, false);

        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, compIds);
        Map<String, Long> relByComp = new LinkedHashMap<>();
        for (Map<String, Object> item : (List<Map<String, Object>>) listed.get("items")) {
            if (code.equals(item.get("costMonitorId")) && !Boolean.TRUE.equals(item.get("virtualDrilldown"))) {
                relByComp.put(String.valueOf(item.get("sourceCompId")), ((Number) item.get("relUnitGid")).longValue());
            }
        }
        return relByComp;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadBlockRows(long relUnitGid, String blockKey) {
        Map<String, Object> detail = workspaceQuery.getMaterialDetail(relUnitGid, blockKey, "TASK_PERIOD", 1, 100);
        return (List<Map<String, Object>>) ((Map<String, Object>) detail.get("data")).get("rows");
    }
}
