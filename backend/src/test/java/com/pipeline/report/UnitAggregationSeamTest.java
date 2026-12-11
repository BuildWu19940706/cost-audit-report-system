package com.pipeline.report;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.JsonUtils;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.aggregate.UnitAggregationService;
import com.pipeline.report.module.approval.ApprovalService;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.task.PeriodResolver;
import com.pipeline.report.module.task.TaskBindingService;
import com.pipeline.report.module.template.TemplateService;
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

    @Autowired private MenuAuthAdapter users;
    @Autowired private TemplateService templates;
    @Autowired private TaskBindingService bindings;
    @Autowired private MaterialFillService fill;
    @Autowired private ApprovalService approval;
    @Autowired private UnitAggregationService aggregation;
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

        BizException ex = assertThrows(BizException.class, () -> aggregation.executeAggregate(
                hqRel, "BLK_DTL", "TASK_PERIOD", List.of("ORG_EAST"), false, "AGG-DTL-FORBID"));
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

        fill.saveBlockData(eastRel, "BLK_DIM", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_BASE", "values", Map.of("costAmt", "120")))
        ));
        qualifyByMgmtReview(eastRel, "east_filler", "east_reviewer", "AT74-E");

        fill.saveBlockData(northRel, "BLK_DIM", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_BASE", "values", Map.of("costAmt", "80")))
        ));
        qualifyByMgmtReview(northRel, "north_filler", "north_reviewer", "AT74-N");

        login("admin");
        Map<String, Object> agg = aggregation.executeAggregate(
                hqRel, "BLK_DIM", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), false, "AGG-AT74-1");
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
        fill.saveBlockData(eastRel, "BLK_DIM", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("costAmt", "150", "remark", "华东备注")))
        ));
        qualifyByMgmtReview(eastRel, "east_filler", "east_reviewer", "H06-E");

        login("north_filler");
        fill.setBusinessState(northRel, "NO_BUSINESS", null);
        qualifyByMgmtReview(northRel, "north_filler", "north_reviewer", "H06-N");

        // 1. H06：无业务来源也算合格，允许完整汇总（complete=true），且结果等于 150
        login("admin");
        Map<String, Object> agg1 = aggregation.executeAggregate(
                hqRel, "BLK_DIM", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), false, "AGG-H06-1");
        assertEquals(true, agg1.get("complete"));
        assertEquals(2, ((Number) agg1.get("includedCount")).intValue());
        Map<String, Object> vals1 = (Map<String, Object>) loadBlockRows(hqRel, "BLK_DIM").get(0).get("values");
        assertEquals("150", vals1.get("costAmt"));

        // 2. AT13 / DQ06：总部二次人工修改 costAmt=999 并自填未参与字段 remark，再执行汇总 -> costAmt 覆盖回 150，remark 保留
        fill.saveBlockData(hqRel, "BLK_DIM", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("costAmt", "999", "remark", "总部核对说明")))
        ));
        aggregation.executeAggregate(
                hqRel, "BLK_DIM", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), false, "AGG-H06-2");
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

        Map<String, Object> created = templates.createTemplate(Map.of(
                "tmplCode", "TMPL_AT74_CHECK", "tmplName", "发布前阻断校验测试", "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        templates.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"),
                "blocks", List.of(badDimBlock, badDetailBlock)
        ));

        List<com.pipeline.report.common.ValidationIssue> issues = templates.checkDraft(verGid);
        Set<String> codes = new HashSet<>();
        for (com.pipeline.report.common.ValidationIssue i : issues) {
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

        Map<String, Object> detail = fill.getMaterialDetail(hqRel, "BLK_DIM", "TASK_PERIOD", 1, 100);
        String periodKey = String.valueOf(detail.get("periodKey"));
        // 模拟历史汇总遗留：块曾被标记待更新，但当前模板该块未启用跨单位汇总
        jdbcTemplate.update("UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BLOCK_STATE_JSON = ? WHERE REL_UNIT_GID = ?",
                JsonUtils.toJson(Map.of(PeriodResolver.scopedBlockKey("BLK_DIM", periodKey),
                        Map.of("dependencyStale", true))), hqRel);

        Map<String, Object> reloaded = fill.getMaterialDetail(hqRel, "BLK_DIM", "TASK_PERIOD", 1, 100);
        Map<String, Object> blockState = (Map<String, Object>)
                ((Map<String, Object>) reloaded.get("blockStates")).get("BLK_DIM");
        assertFalse(Boolean.TRUE.equals(blockState.get("dependencyStale")), "未启用汇总的块不应下发待更新");

        Map<String, Object> listed = fill.listMaterials(1001L, 2001L, List.of("ORG_HQ"));
        Map<String, Object> hqRow = ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> "AGG_STALE_NO_AGG".equals(item.get("costMonitorId")))
                .filter(item -> "ORG_HQ".equals(item.get("sourceCompId")))
                .filter(item -> !Boolean.TRUE.equals(item.get("virtualDrilldown")))
                .findFirst().orElseThrow();
        assertFalse(Boolean.TRUE.equals(hqRow.get("dependencyStale")), "编制列表不应为未启用汇总的块显示待更新");
    }

    private void qualifyByMgmtReview(long relUnitGid, String filler, String reviewer, String reqPrefix) {
        login(filler);
        approval.submit(relUnitGid, "MANAGEMENT", null, fill.hasAnyBusinessData(relUnitGid), reqPrefix + "-SUB");
        approval.review(relUnitGid, "PASS", "管理初审通过", "MGMT_AUDIT", reqPrefix + "-AUD");
        login(reviewer);
        approval.review(relUnitGid, "PASS", "管理复核通过", "MGMT_REVIEW", reqPrefix + "-REV");
        assertTrue(approval.evaluateQualification(relUnitGid).isQualified());
        login("admin");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Long> createAndBind(String code, List<Map<String, Object>> blocks, List<String> compIds) {
        Map<String, Object> created = templates.createTemplate(Map.of(
                "tmplCode", code, "tmplName", "汇总边界测试_" + code, "scopeType", "COMMON"
        ));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templates.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", blocks
        ));
        templates.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        bindings.registerNewMaterial(1001L, code, "汇总资料_" + code, "", verGid, compIds, false);

        Map<String, Object> listed = fill.listMaterials(1001L, 2001L, compIds);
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
        Map<String, Object> detail = fill.getMaterialDetail(relUnitGid, blockKey, "TASK_PERIOD", 1, 100);
        return (List<Map<String, Object>>) ((Map<String, Object>) detail.get("data")).get("rows");
    }
}
