package com.pipeline.report;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.DecimalUtils;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.approval.ApprovalService;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.task.TaskAndVersionService;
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

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_binding_ver;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class BindingAndVersionSeamTest {

    @Autowired private MenuAuthAdapter users;
    @Autowired private TemplateService templates;
    @Autowired private TaskBindingService bindings;
    @Autowired private TaskAndVersionService versions;
    @Autowired private MaterialFillService fill;
    @Autowired private ApprovalService approval;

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

    // 覆盖规则：V01 / V02 / V03 / G02
    @Test
    @SuppressWarnings("unchecked")
    void copyDataVersionDeepCopiesEntityRowsResetsApprovalAndIsolatesVersions() {
        Map<String, Object> tmpl = templates.createTemplate(Map.of(
                "tmplCode", "BV_ENT_COPY",
                "tmplName", "特殊资产版本复制表",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_ASSET",
                        "blockName", "特殊资产实体块",
                        "tableType", "DETAIL",
                        "storageMode", "ENTITY",
                        "businessType", "SPECIAL_ASSET",
                        "resourceGid", 8002L
                ))
        ));
        long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        templates.publishDraft(verGid, ((Number) tmpl.get("draftRev")).intValue(), "PUB-BV-ENT");
        bindings.registerNewMaterial(1001L, "BV-ENT-01", "特殊资产版本资料", "", verGid, List.of("ORG_EAST"), false);
        long d1Rel = findRelUnitGid(2001L, "BV-ENT-01", "ORG_EAST");

        // 1. D1 填报实体表数据并完成管理复核取得有效取数资格
        login("east_filler");
        fill.saveBlockData(d1Rel, "BLK_ASSET", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of(
                        "ASSET_CODE", "AST-V1",
                        "ASSET_NAME", "西气东输压气站",
                        "ASSET_TYPE", "STATION",
                        "ACC_ASSE_ORI_VAL", "500000.50"
                )))
        ));
        approval.submit(d1Rel, "MANAGEMENT", null, true, "BV-SUB-1");
        approval.review(d1Rel, "PASS", "初审通过", "MGMT_AUDIT", "BV-AUD-1");
        login("east_reviewer");
        approval.review(d1Rel, "PASS", "复核通过", "MGMT_REVIEW", "BV-REV-1");
        assertTrue(approval.evaluateQualification(d1Rel).isQualified());

        // 2. 复制出新数据版本 D_ENT
        login("admin");
        Map<String, Object> copied = versions.copyDataVersion(1001L, 2001L, "D_ENT", "实体复制版", "验证实体表深拷贝", "COPY-BV-ENT");
        long dNewVerGid = ((Number) copied.get("dataVersionGid")).longValue();
        long dNewRel = findRelUnitGid(dNewVerGid, "BV-ENT-01", "ORG_EAST");

        // 3. 新版本实体数据完整保留，且审批节点重置为 DRAFT、无取数资格
        Map<String, Object> newDetail = fill.getMaterialDetail(dNewRel, "BLK_ASSET", "TASK_PERIOD", 1, 20);
        assertEquals("DRAFT", newDetail.get("processNode"));
        assertFalse(approval.evaluateQualification(dNewRel).isQualified());
        List<Map<String, Object>> newRows = (List<Map<String, Object>>) ((Map<String, Object>) newDetail.get("data")).get("rows");
        assertEquals(1, newRows.size());
        Map<String, Object> newVals = (Map<String, Object>) newRows.get(0).get("values");
        assertEquals("AST-V1", newVals.get("ASSET_CODE"));
        assertEquals("西气东输压气站", newVals.get("ASSET_NAME"));
        assertEquals(0, DecimalUtils.parse("500000.50").compareTo(DecimalUtils.parse(newVals.get("ACC_ASSE_ORI_VAL"))));

        // 4. 在新版本修改实体记录，验证旧版本 D1 数据与取数资格完全隔离不受影响（G02）
        String newRecKey = String.valueOf(newRows.get(0).get("recordKey"));
        fill.saveBlockData(dNewRel, "BLK_ASSET", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("recordKey", newRecKey, "values", Map.of(
                        "ASSET_CODE", "AST-V1",
                        "ASSET_NAME", "新版本压气站",
                        "ASSET_TYPE", "STATION",
                        "ACC_ASSE_ORI_VAL", "600000.00"
                )))
        ));

        Map<String, Object> d1After = fill.getMaterialDetail(d1Rel, "BLK_ASSET", "TASK_PERIOD", 1, 20);
        List<Map<String, Object>> d1Rows = (List<Map<String, Object>>) ((Map<String, Object>) d1After.get("data")).get("rows");
        Map<String, Object> d1Vals = (Map<String, Object>) d1Rows.get(0).get("values");
        assertEquals("西气东输压气站", d1Vals.get("ASSET_NAME"));
        assertEquals(0, DecimalUtils.parse("500000.50").compareTo(DecimalUtils.parse(d1Vals.get("ACC_ASSE_ORI_VAL"))));
        assertTrue(approval.evaluateQualification(d1Rel).isQualified());
    }

    // 覆盖规则：S06 / S07 / AT38 / AT61
    @Test
    @SuppressWarnings("unchecked")
    void detailRebindReportsDiffAndApprovalResetAndMigratesRenamedFieldsByStableFieldKey() {
        Map<String, Object> v1 = templates.createTemplate(Map.of(
                "tmplCode", "BV_REBIND_DTL",
                "tmplName", "公共明细改码换版表",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "BLK_DTL", "blockName", "明细块", "tableType", "DETAIL", "storageMode", "DTL_JSON"))
        ));
        long tmplGid = ((Number) v1.get("tmplGid")).longValue();
        long ver1Gid = ((Number) v1.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v1Blocks = (List<Map<String, Object>>) v1.get("blocks");
        v1Blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_REN", "fieldCode", "oldCode", "fieldName", "合同编码", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_KEEP", "fieldCode", "keepAmt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_DROP", "fieldCode", "dropNote", "fieldName", "废弃备注", "dataType", "TEXT", "visible", true, "editable", true)
        ));
        Map<String, Object> savedV1 = templates.saveDraft(ver1Gid, Map.of("blocks", v1Blocks));
        templates.publishDraft(ver1Gid, ((Number) savedV1.get("draftRev")).intValue(), "PUB-REBIND-V1");

        Map<String, Object> reg = bindings.registerNewMaterial(1001L, "BV-REB-01", "改码换版资料", "", ver1Gid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long eastRel = findRelUnitGid(2001L, "BV-REB-01", "ORG_EAST");

        // 华东填报数据并提报进入 MGMT_AUDIT（审核中）
        login("east_filler");
        fill.saveBlockData(eastRel, "BLK_DTL", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("oldCode", "HT-2025", "keepAmt", "880", "dropNote", "旧备注")))
        ));
        assertEquals("MGMT_AUDIT", approval.submit(eastRel, "MANAGEMENT", null, true, "BV-REB-SUB").get("processNode"));

        // 发布模板 V2：FK_REN 改码 oldCode -> newCode，删除 FK_DROP，新增 FK_NEW
        login("admin");
        Map<String, Object> draftV2 = templates.createDraftFromPublished(tmplGid, ver1Gid);
        long ver2Gid = ((Number) draftV2.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v2Blocks = (List<Map<String, Object>>) draftV2.get("blocks");
        v2Blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_REN", "fieldCode", "newCode", "fieldName", "合同编码", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_KEEP", "fieldCode", "keepAmt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_NEW", "fieldCode", "addedCol", "fieldName", "新增列", "dataType", "TEXT", "visible", true, "editable", true)
        ));
        Map<String, Object> savedV2 = templates.saveDraft(ver2Gid, Map.of("blocks", v2Blocks));
        templates.publishDraft(ver2Gid, ((Number) savedV2.get("draftRev")).intValue(), "PUB-REBIND-V2");

        // 1. 预检报告：审核中实例计入 approvalResetCount=1（不阻断），并识别改码/删列/增列 Diff
        Map<String, Object> preview = bindings.previewRebind(bindingGid, ver2Gid);
        assertEquals(true, preview.get("canAdopt"));
        assertEquals(1, ((Number) preview.get("approvalResetCount")).intValue());
        Map<String, Object> diff = (Map<String, Object>) preview.get("diff");
        assertNotNull(diff);

        // 2. 确认采用换版：审核中实例重置为 DRAFT（AT61），按稳定 fieldKey 将 oldCode 迁移为 newCode（AT38），删除字段清除
        bindings.adoptMigration(bindingGid, ((Number) preview.get("migrationGid")).longValue(), "MIG-BV-V2");

        Map<String, Object> afterDetail = fill.getMaterialDetail(eastRel, "BLK_DTL", "TASK_PERIOD", 1, 20);
        assertEquals("DRAFT", afterDetail.get("processNode"));
        List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) afterDetail.get("data")).get("rows");
        assertEquals(1, rows.size());
        Map<String, Object> vals = (Map<String, Object>) rows.get(0).get("values");
        assertEquals("HT-2025", vals.get("newCode"));
        assertEquals("880", vals.get("keepAmt"));
        assertNull(vals.get("oldCode"));
        assertNull(vals.get("dropNote"));
    }

    @SuppressWarnings("unchecked")
    private long findRelUnitGid(long dataVersionGid, String costMonitorId, String compId) {
        Map<String, Object> listed = fill.listMaterials(1001L, dataVersionGid, List.of(compId));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> costMonitorId.equals(item.get("costMonitorId")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }
}
