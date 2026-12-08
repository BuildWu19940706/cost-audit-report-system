package com.pipeline.report;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.aggregate.UnitAggregationService;
import com.pipeline.report.module.approval.ApprovalService;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.task.TaskBindingService;
import com.pipeline.report.module.template.TemplateService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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

    // 覆盖规则：H04 / H08
    @Test
    @SuppressWarnings("unchecked")
    void detailBlockAggregationPreservesSameBusinessKeyAcrossUnitsAndRebuildsCleanlyOnRerun() {
        Map<String, Object> dtlBlock = new LinkedHashMap<>();
        dtlBlock.put("blockKey", "BLK_DTL");
        dtlBlock.put("blockName", "合同明细");
        dtlBlock.put("tableType", "DETAIL");
        dtlBlock.put("storageMode", "DTL_JSON");
        dtlBlock.put("unitAggregation", Map.of("enabled", true));
        dtlBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_CNO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amount", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));

        Map<String, Long> rels = createAndBind("AGG_H04", List.of(dtlBlock), List.of("ORG_HQ", "ORG_EAST", "ORG_NORTH"));
        long hqRel = rels.get("ORG_HQ");
        long eastRel = rels.get("ORG_EAST");
        long northRel = rels.get("ORG_NORTH");

        // 华东与华北各自上报同一合同号 HT-01（不同金额），并走完管理复核取得取数资格
        fill.saveBlockData(eastRel, "BLK_DTL", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("contractNo", "HT-01", "amount", "100")))
        ));
        qualifyByMgmtReview(eastRel, "east_filler", "east_reviewer", "H04-E");

        fill.saveBlockData(northRel, "BLK_DTL", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(
                        Map.of("values", Map.of("contractNo", "HT-01", "amount", "200")),
                        Map.of("values", Map.of("contractNo", "HT-02", "amount", "50"))
                )
        ));
        qualifyByMgmtReview(northRel, "north_filler", "north_reviewer", "H04-N");

        // 1. 总部归集明细：保留 3 条独立记录（两家单位的 HT-01 绝不跨单位去重覆盖）
        login("admin");
        Map<String, Object> firstAgg = aggregation.executeAggregate(
                hqRel, "BLK_DTL", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), false, "AGG-H04-1");
        assertEquals(true, firstAgg.get("complete"));
        assertEquals(3, ((Number) firstAgg.get("writtenRows")).intValue());

        List<Map<String, Object>> rows1 = loadBlockRows(hqRel, "BLK_DTL");
        assertEquals(3, rows1.size());
        List<String> amounts1 = rows1.stream()
                .map(r -> String.valueOf(((Map<String, Object>) r.get("values")).get("amount")))
                .sorted().toList();
        assertEquals(List.of("100", "200", "50"), amounts1);

        // 2. 再次重汇总（范围重建）：记录数仍为 3，不产生重复叠加
        Map<String, Object> secondAgg = aggregation.executeAggregate(
                hqRel, "BLK_DTL", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), false, "AGG-H04-2");
        assertEquals(3, ((Number) secondAgg.get("writtenRows")).intValue());
        assertEquals(3, loadBlockRows(hqRel, "BLK_DTL").size());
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
            if (code.equals(item.get("costMonitorId"))) {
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
