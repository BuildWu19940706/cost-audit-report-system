package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.task.application.DataVersionUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.task.application.RebindMigrationUseCase;
import com.pipeline.report.module.approval.application.ApprovalUseCase;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.value.DecimalUtils;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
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

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_binding_ver;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class BindingAndVersionSeamTest {

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private RebindMigrationUseCase rebindMigrationUseCase;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private DataVersionUseCase dataVersionUseCase;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private ApprovalFacade approvalFacade;
    @Autowired private ApprovalUseCase approvalUseCase;
    @Autowired private JdbcTemplate jdbc;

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
        Map<String, Object> tmpl = templateCatalogService.createTemplate(Map.of(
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
        templatePublishService.publishDraft(verGid, ((Number) tmpl.get("draftRev")).intValue(), "PUB-BV-ENT");
        bindingUseCase.registerNewMaterial(1001L, "BV-ENT-01", "特殊资产版本资料", "", verGid, List.of("ORG_EAST"), false);
        long d1Rel = findRelUnitGid(2001L, "BV-ENT-01", "ORG_EAST");

        // 1. D1 填报实体表数据并完成管理复核取得有效取数资格
        login("east_filler");
        saveBlockUseCase.saveBlockData(d1Rel, "BLK_ASSET", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of(
                        "ASSET_CODE", "AST-V1",
                        "ASSET_NAME", "西气东输压气站",
                        "ASSET_TYPE", "STATION",
                        "ACC_ASSE_ORI_VAL", "500000.50"
                )))
        ));
        approvalUseCase.submit(d1Rel, "MANAGEMENT", null, "BV-SUB-1");
        approvalUseCase.review(d1Rel, "PASS", "初审通过", "MGMT_AUDIT", "BV-AUD-1");
        login("east_reviewer");
        approvalUseCase.review(d1Rel, "PASS", "复核通过", "MGMT_REVIEW", "BV-REV-1");
        assertTrue(approvalFacade.evaluateQualification(d1Rel).qualified());

        // 2. 复制出新数据版本 D_ENT
        login("admin");
        Map<String, Object> copied = dataVersionUseCase.copyDataVersion(1001L, 2001L, "D_ENT", "实体复制版", "验证实体表深拷贝", "COPY-BV-ENT");
        long dNewVerGid = ((Number) copied.get("dataVersionGid")).longValue();
        long dNewRel = findRelUnitGid(dNewVerGid, "BV-ENT-01", "ORG_EAST");

        // 3. 新版本实体数据完整保留，且审批节点重置为 DRAFT、无取数资格
        Map<String, Object> newDetail = workspaceQuery.getMaterialDetail(dNewRel, "BLK_ASSET", "TASK_PERIOD", 1, 20);
        assertEquals("DRAFT", newDetail.get("processNode"));
        assertFalse(approvalFacade.evaluateQualification(dNewRel).qualified());
        List<Map<String, Object>> newRows = (List<Map<String, Object>>) ((Map<String, Object>) newDetail.get("data")).get("rows");
        assertEquals(1, newRows.size());
        Map<String, Object> newVals = (Map<String, Object>) newRows.get(0).get("values");
        assertEquals("AST-V1", newVals.get("ASSET_CODE"));
        assertEquals("西气东输压气站", newVals.get("ASSET_NAME"));
        assertEquals(0, DecimalUtils.parse("500000.50").compareTo(DecimalUtils.parse(newVals.get("ACC_ASSE_ORI_VAL"))));

        // 4. 在新版本修改实体记录，验证旧版本 D1 数据与取数资格完全隔离不受影响（G02）
        String newRecKey = String.valueOf(newRows.get(0).get("recordKey"));
        saveBlockUseCase.saveBlockData(dNewRel, "BLK_ASSET", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("recordKey", newRecKey, "values", Map.of(
                        "ASSET_CODE", "AST-V1",
                        "ASSET_NAME", "新版本压气站",
                        "ASSET_TYPE", "STATION",
                        "ACC_ASSE_ORI_VAL", "600000.00"
                )))
        ));

        Map<String, Object> d1After = workspaceQuery.getMaterialDetail(d1Rel, "BLK_ASSET", "TASK_PERIOD", 1, 20);
        List<Map<String, Object>> d1Rows = (List<Map<String, Object>>) ((Map<String, Object>) d1After.get("data")).get("rows");
        Map<String, Object> d1Vals = (Map<String, Object>) d1Rows.get(0).get("values");
        assertEquals("西气东输压气站", d1Vals.get("ASSET_NAME"));
        assertEquals(0, DecimalUtils.parse("500000.50").compareTo(DecimalUtils.parse(d1Vals.get("ACC_ASSE_ORI_VAL"))));
        assertTrue(approvalFacade.evaluateQualification(d1Rel).qualified());
    }

    // 覆盖规则：S06 / S07 / AT38 / AT61
    @Test
    @SuppressWarnings("unchecked")
    void detailRebindReportsDiffAndApprovalResetAndMigratesRenamedFieldsByStableFieldKey() {
        Map<String, Object> v1 = templateCatalogService.createTemplate(Map.of(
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
        Map<String, Object> savedV1 = templateDraftService.saveDraft(ver1Gid, Map.of("blocks", v1Blocks));
        templatePublishService.publishDraft(ver1Gid, ((Number) savedV1.get("draftRev")).intValue(), "PUB-REBIND-V1");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "BV-REB-01", "改码换版资料", "", ver1Gid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long eastRel = findRelUnitGid(2001L, "BV-REB-01", "ORG_EAST");

        // 华东填报数据并提报进入 MGMT_AUDIT（审核中）
        login("east_filler");
        saveBlockUseCase.saveBlockData(eastRel, "BLK_DTL", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("oldCode", "HT-2025", "keepAmt", "880", "dropNote", "旧备注")))
        ));
        assertEquals("MGMT_AUDIT", approvalUseCase.submit(eastRel, "MANAGEMENT", null, "BV-REB-SUB").get("processNode"));

        // 发布模板 V2：FK_REN 改码 oldCode -> newCode，删除 FK_DROP，新增 FK_NEW
        login("admin");
        Map<String, Object> draftV2 = templateDraftService.createDraftFromPublished(tmplGid, ver1Gid);
        long ver2Gid = ((Number) draftV2.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v2Blocks = (List<Map<String, Object>>) draftV2.get("blocks");
        v2Blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_REN", "fieldCode", "newCode", "fieldName", "合同编码", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_KEEP", "fieldCode", "keepAmt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_NEW", "fieldCode", "addedCol", "fieldName", "新增列", "dataType", "TEXT", "visible", true, "editable", true)
        ));
        Map<String, Object> savedV2 = templateDraftService.saveDraft(ver2Gid, Map.of("blocks", v2Blocks));
        templatePublishService.publishDraft(ver2Gid, ((Number) savedV2.get("draftRev")).intValue(), "PUB-REBIND-V2");

        // 1. 预检报告：审核中实例计入 approvalResetCount=1（不阻断），并识别改码/删列/增列 Diff
        Map<String, Object> preview = rebindMigrationUseCase.previewRebind(bindingGid, ver2Gid);
        assertEquals(true, preview.get("canAdopt"));
        assertEquals(1, ((Number) preview.get("approvalResetCount")).intValue());
        Map<String, Object> diff = (Map<String, Object>) preview.get("diff");
        assertNotNull(diff);

        // 2. 确认采用换版：审核中实例重置为 DRAFT（AT61），按稳定 fieldKey 将 oldCode 迁移为 newCode（AT38），删除字段清除
        rebindMigrationUseCase.adoptMigration(bindingGid, ((Number) preview.get("migrationGid")).longValue(), "MIG-BV-V2");

        Map<String, Object> afterDetail = workspaceQuery.getMaterialDetail(eastRel, "BLK_DTL", "TASK_PERIOD", 1, 20);
        assertEquals("DRAFT", afterDetail.get("processNode"));
        List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) afterDetail.get("data")).get("rows");
        assertEquals(1, rows.size());
        Map<String, Object> vals = (Map<String, Object>) rows.get(0).get("values");
        assertEquals("HT-2025", vals.get("newCode"));
        assertEquals("880", vals.get("keepAmt"));
        assertNull(vals.get("oldCode"));
        assertNull(vals.get("dropNote"));
    }

    // 覆盖规则：S06 / S07 / V04 / AT17 / AT61 / BUG-006（差异并集与删除整块清值留痕）
    @Test
    @SuppressWarnings("unchecked")
    void rebindReportsRemovedBlockInPreviewAndClearsItsRowsWithAuditOnAdopt() {
        Map<String, Object> v1 = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "BV_BLOCK_DROP",
                "tmplName", "删除整块换版表",
                "scopeType", "COMMON",
                "blocks", List.of(
                        Map.of("blockKey", "BLK_A", "blockName", "保留块", "tableType", "DIMENSION", "storageMode", "DIM_JSON"),
                        Map.of("blockKey", "BLK_B", "blockName", "待删除明细块", "tableType", "DETAIL", "storageMode", "DTL_JSON")
                )
        ));
        long tmplGid = ((Number) v1.get("tmplGid")).longValue();
        long ver1Gid = ((Number) v1.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v1Blocks = (List<Map<String, Object>>) v1.get("blocks");
        for (Map<String, Object> b : v1Blocks) {
            if ("BLK_A".equals(b.get("blockKey"))) {
                b.put("fields", List.of(
                        Map.of("fieldKey", "FK_AC", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                        Map.of("fieldKey", "FK_AN", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                        Map.of("fieldKey", "FK_AA", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true)
                ));
                b.put("items", List.of(Map.of("itemKey", "IK_A", "itemCode", "A1", "itemName", "保留项目")));
            } else {
                b.put("fields", List.of(
                        Map.of("fieldKey", "FK_BC", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "editable", true)
                ));
            }
        }
        Map<String, Object> savedV1 = templateDraftService.saveDraft(ver1Gid, Map.of("blocks", v1Blocks));
        templatePublishService.publishDraft(ver1Gid, ((Number) savedV1.get("draftRev")).intValue(), "PUB-DROP-V1");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "BV-DROP-01", "删除整块资料", "", ver1Gid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long eastRel = findRelUnitGid(2001L, "BV-DROP-01", "ORG_EAST");

        login("east_filler");
        saveBlockUseCase.saveBlockData(eastRel, "BLK_A", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", "IK_A", "values", Map.of("amt", "123")))
        ));
        saveBlockUseCase.saveBlockData(eastRel, "BLK_B", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("contractNo", "HT-DROP-1")))
        ));
        approvalUseCase.submit(eastRel, "MANAGEMENT", null, "DROP-SUB");

        // 发布 V2：仅保留 BLK_A，BLK_B 整块删除
        login("admin");
        Map<String, Object> draftV2 = templateDraftService.createDraftFromPublished(tmplGid, ver1Gid);
        long ver2Gid = ((Number) draftV2.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v2Blocks = (List<Map<String, Object>>) draftV2.get("blocks");
        v2Blocks.removeIf(b -> "BLK_B".equals(b.get("blockKey")));
        Map<String, Object> savedV2 = templateDraftService.saveDraft(ver2Gid, Map.of("blocks", v2Blocks));
        templatePublishService.publishDraft(ver2Gid, ((Number) savedV2.get("draftRev")).intValue(), "PUB-DROP-V2");

        Map<String, Object> preview = rebindMigrationUseCase.previewRebind(bindingGid, ver2Gid);
        assertEquals(true, preview.get("canAdopt"));
        Map<String, Object> diff = (Map<String, Object>) preview.get("diff");
        Map<String, Map<String, Object>> blockDiffs = (Map<String, Map<String, Object>>) diff.get("blocks");
        assertTrue(blockDiffs.containsKey("BLK_B"), "删除整块必须出现在预检差异中");
        assertEquals(true, blockDiffs.get("BLK_B").get("blockRemoved"));
        assertTrue(String.valueOf(diff.get("notes")).contains("删除数据块"), "预检说明必须列明删除整块");

        rebindMigrationUseCase.adoptMigration(bindingGid, ((Number) preview.get("migrationGid")).longValue(), "MIG-DROP-V2");

        Integer droppedRows = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = 'BLK_B'",
                Integer.class, eastRel);
        assertEquals(0, droppedRows, "采用换版后旧块数据必须清空");
        Map<String, Object> aDetail = workspaceQuery.getMaterialDetail(eastRel, "BLK_A", "TASK_PERIOD", 1, 20);
        List<Map<String, Object>> aRows = (List<Map<String, Object>>) ((Map<String, Object>) aDetail.get("data")).get("rows");
        assertEquals("123", ((Map<String, Object>) aRows.get(0).get("values")).get("amt"), "保留块数据不得受影响");
        Integer auditCount = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_CHANGE_LOG WHERE OBJECT_TYPE = 'MIGRATE_BLOCK_DELETE' AND BLOCK_KEY = 'BLK_B' AND REL_UNIT_GID = ?",
                Integer.class, eastRel);
        assertEquals(1, auditCount, "删除整块清值必须写审计");
    }

    // 覆盖规则：S06 / S07 / AT17 / AT61 / BUG-006（实体字段目录变更按物理列映射清值留痕）
    @Test
    @SuppressWarnings("unchecked")
    void entityFieldTypeChangedByCatalogIsClearedOnRebindAndOtherColumnsSurvive() {
        Map<String, Object> v1 = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "BV_ENT_DROP",
                "tmplName", "实体字段删除换版表",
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
        long tmplGid = ((Number) v1.get("tmplGid")).longValue();
        long ver1Gid = ((Number) v1.get("tmplVersionGid")).longValue();
        templatePublishService.publishDraft(ver1Gid, ((Number) v1.get("draftRev")).intValue(), "PUB-ENT-DROP-V1");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "BV-ENT-DROP-01", "实体字段删除资料", "", ver1Gid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long eastRel = findRelUnitGid(2001L, "BV-ENT-DROP-01", "ORG_EAST");

        login("east_filler");
        saveBlockUseCase.saveBlockData(eastRel, "BLK_ASSET", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of(
                        "ASSET_CODE", "AST-DROP-1",
                        "ASSET_NAME", "待保留资产",
                        "ASSET_TYPE", "固定资产",
                        "ACC_ASSE_ORI_VAL", "888.00"
                )))
        ));

        // 模拟目录变更：ASSET_TYPE 类型由 TEXT 改为 NUMBER（旧值需在换版时清空待补）
        login("admin");
        String catalogJson = jdbc.queryForObject(
                "SELECT CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = 8002", String.class);
        Map<String, Object> contract = JsonCodec.parseMap(catalogJson);
        List<Map<String, Object>> columns = new ArrayList<>((List<Map<String, Object>>) contract.get("columns"));
        for (Map<String, Object> c : columns) {
            if ("ASSET_TYPE".equalsIgnoreCase(String.valueOf(c.get("code")))) {
                c.put("type", "NUMBER");
                c.remove("maxLength");
            }
        }
        contract.put("columns", columns);
        jdbc.update("UPDATE OOS_PC_RPT_RESOURCE SET CONTRACT_JSON = ? WHERE RESOURCE_GID = 8002",
                JsonCodec.toJson(contract));

        Map<String, Object> draftV2 = templateDraftService.createDraftFromPublished(tmplGid, ver1Gid);
        long ver2Gid = ((Number) draftV2.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v2Blocks = (List<Map<String, Object>>) draftV2.get("blocks");
        Map<String, Object> savedV2 = templateDraftService.saveDraft(ver2Gid, Map.of("blocks", v2Blocks));
        templatePublishService.publishDraft(ver2Gid, ((Number) savedV2.get("draftRev")).intValue(), "PUB-ENT-DROP-V2");

        Map<String, Object> preview = rebindMigrationUseCase.previewRebind(bindingGid, ver2Gid);
        assertEquals(true, preview.get("canAdopt"));
        Map<String, Object> diff = (Map<String, Object>) preview.get("diff");
        Map<String, Map<String, Object>> blockDiffs = (Map<String, Map<String, Object>>) diff.get("blocks");
        List<String> clearedCodes = (List<String>) blockDiffs.get("BLK_ASSET").get("typeChangedCodes");
        assertTrue(clearedCodes.stream().anyMatch("ASSET_TYPE"::equalsIgnoreCase), "实体字段类型变更必须出现在预检");

        rebindMigrationUseCase.adoptMigration(bindingGid, ((Number) preview.get("migrationGid")).longValue(), "MIG-ENT-DROP-V2");

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT ASSET_CODE, ASSET_NAME, ASSET_TYPE, ACC_ASSE_ORI_VAL FROM OOS_PC_SPEC_ASSET_CARD WHERE REL_UNIT_GID = ? AND BLOCK_KEY = 'BLK_ASSET'",
                eastRel);
        assertEquals("AST-DROP-1", row.get("ASSET_CODE"));
        assertEquals("待保留资产", row.get("ASSET_NAME"));
        assertNull(row.get("ASSET_TYPE"), "类型变更字段的旧值必须清空待补");
        assertEquals(0, DecimalUtils.parse("888.00").compareTo(DecimalUtils.parse(row.get("ACC_ASSE_ORI_VAL"))));
        Integer auditCount = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_CHANGE_LOG WHERE OBJECT_TYPE = 'MIGRATE_ENTITY_ROW' AND REL_UNIT_GID = ?",
                Integer.class, eastRel);
        assertEquals(1, auditCount, "实体迁移必须留痕");
    }

    // 覆盖规则：FIX-W1-07 (P0-6) —— 连环改码 A(TEXT)->B(NUMBER) + B(NUMBER)->C(NUMBER) 时 C 保留原值不误清空
    @Test
    @SuppressWarnings("unchecked")
    void chainedCodeRenameWithTypeChangePreservesSecondField() {
        Map<String, Object> v1 = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "BV_W1_07_CHAIN",
                "tmplName", "连环改码换版测试",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "BLK_D", "blockName", "明细块", "tableType", "DETAIL", "storageMode", "DTL_JSON"))
        ));
        long tmplGid = ((Number) v1.get("tmplGid")).longValue();
        long ver1Gid = ((Number) v1.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v1Blocks = (List<Map<String, Object>>) v1.get("blocks");
        v1Blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_1", "fieldCode", "A", "fieldName", "字段A", "dataType", "TEXT", "editable", true),
                Map.of("fieldKey", "FK_2", "fieldCode", "B", "fieldName", "字段B", "dataType", "NUMBER", "editable", true)
        ));
        Map<String, Object> savedV1 = templateDraftService.saveDraft(ver1Gid, Map.of("blocks", v1Blocks));
        templatePublishService.publishDraft(ver1Gid, ((Number) savedV1.get("draftRev")).intValue(), "PUB-CHAIN-V1");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "BV-CHAIN-01", "连环改码资料", "", ver1Gid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long eastRel = findRelUnitGid(2001L, "BV-CHAIN-01", "ORG_EAST");
        saveBlockUseCase.saveBlockData(eastRel, "BLK_D", Map.of("rows", List.of(Map.of("recordKey", "R1", "values", Map.of("A", "旧文本", "B", "321.5")))));

        // V2: FK_1 从 A(TEXT) 改码为 B(NUMBER)（类型变更），FK_2 从 B(NUMBER) 改码为 C(NUMBER)（类型不变）
        Map<String, Object> draftV2 = templateDraftService.createDraftFromPublished(tmplGid, ver1Gid);
        long ver2Gid = ((Number) draftV2.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v2Blocks = (List<Map<String, Object>>) draftV2.get("blocks");
        v2Blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_1", "fieldCode", "B", "fieldName", "新字段B", "dataType", "NUMBER", "editable", true),
                Map.of("fieldKey", "FK_2", "fieldCode", "C", "fieldName", "新字段C", "dataType", "NUMBER", "editable", true)
        ));
        Map<String, Object> savedV2 = templateDraftService.saveDraft(ver2Gid, Map.of("blocks", v2Blocks));
        templatePublishService.publishDraft(ver2Gid, ((Number) savedV2.get("draftRev")).intValue(), "PUB-CHAIN-V2");

        Map<String, Object> preview = rebindMigrationUseCase.previewRebind(bindingGid, ver2Gid);
        rebindMigrationUseCase.adoptMigration(bindingGid, ((Number) preview.get("migrationGid")).longValue(), "MIG-CHAIN-V2");

        String dataJson = jdbc.queryForObject(
                "SELECT DATA_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = 'BLK_D' AND RECORD_KEY = 'R1'",
                String.class, eastRel);
        Map<String, Object> migrated = JsonCodec.parseMap(dataJson);
        assertNull(migrated.get("B"), "类型变更字段 A(TEXT)->B(NUMBER) 必须清空为 null");
        assertEquals("321.5", String.valueOf(migrated.get("C")), "连环改码字段 B(NUMBER)->C(NUMBER) 必须保留原值");
    }

    // 覆盖规则：FIX-W1-07 (P0-7.1) —— 禁用 8004 目录后换版删除该实体块成功并清理历史行
    @Test
    @SuppressWarnings("unchecked")
    void disabledEntityCatalogAllowsRemovingBlockDuringRebind() {
        Map<String, Object> v1 = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "BV_W1_07_DIS_DEL",
                "tmplName", "禁用目录删块换版测试",
                "scopeType", "COMMON",
                "blocks", List.of(
                        Map.of("blockKey", "BLK_KEEP", "blockName", "保留明细", "tableType", "DETAIL", "storageMode", "DTL_JSON"),
                        Map.of("blockKey", "BLK_ADJ", "blockName", "调整凭证块", "tableType", "DETAIL", "storageMode", "ENTITY",
                                "businessType", "ENT_ADJ_VOUCHER", "resourceGid", 8004L)
                )
        ));
        long tmplGid = ((Number) v1.get("tmplGid")).longValue();
        long ver1Gid = ((Number) v1.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v1Blocks = (List<Map<String, Object>>) v1.get("blocks");
        v1Blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_K", "fieldCode", "note", "fieldName", "说明", "dataType", "TEXT", "editable", true)
        ));
        Map<String, Object> savedV1 = templateDraftService.saveDraft(ver1Gid, Map.of("blocks", v1Blocks));
        templatePublishService.publishDraft(ver1Gid, ((Number) savedV1.get("draftRev")).intValue(), "PUB-DIS-DEL-V1");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "BV-DIS-DEL-01", "禁用目录删块资料", "", ver1Gid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long eastRel = findRelUnitGid(2001L, "BV-DIS-DEL-01", "ORG_EAST");
        saveBlockUseCase.saveBlockData(eastRel, "BLK_ADJ", Map.of("rows", List.of(Map.of("values", Map.of("DOCUMENT_NO", "DOC-8004-1")))));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(1) FROM OOS_PC_AUDIT_ADJ_CERTS WHERE REL_UNIT_GID = ?", Integer.class, eastRel));

        // 发布移除 BLK_ADJ 的新版后禁用 8004 目录，再执行换版采纳，必须成功定位已禁用目录物理表并清理旧行
        Map<String, Object> draftV2 = templateDraftService.createDraftFromPublished(tmplGid, ver1Gid);
        long ver2Gid = ((Number) draftV2.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v2Blocks = new ArrayList<>((List<Map<String, Object>>) draftV2.get("blocks"));
        v2Blocks.removeIf(b -> "BLK_ADJ".equals(b.get("blockKey")));
        Map<String, Object> savedV2 = templateDraftService.saveDraft(ver2Gid, Map.of("blocks", v2Blocks));
        templatePublishService.publishDraft(ver2Gid, ((Number) savedV2.get("draftRev")).intValue(), "PUB-DIS-DEL-V2");

        jdbc.update("UPDATE OOS_PC_RPT_RESOURCE SET IS_ENABLED = 0 WHERE RESOURCE_GID = 8004");
        Map<String, Object> preview = rebindMigrationUseCase.previewRebind(bindingGid, ver2Gid);
        rebindMigrationUseCase.adoptMigration(bindingGid, ((Number) preview.get("migrationGid")).longValue(), "MIG-DIS-DEL-V2");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(1) FROM OOS_PC_AUDIT_ADJ_CERTS WHERE REL_UNIT_GID = ?", Integer.class, eastRel));
    }

    // 覆盖规则：FIX-W1-07 (P0-7.3 & P0-7.4) —— 实体迁移按物理主键更新，即使历史行 PERIOD_KEY 为空仍准确生效
    @Test
    @SuppressWarnings("unchecked")
    void entityRebindMigratesRowEvenWhenPeriodKeyIsNull() {
        Map<String, Object> v1 = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "BV_W1_07_NULL_PK",
                "tmplName", "实体空期间主键迁移测试",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_ASSET", "blockName", "特殊资产",
                        "tableType", "DETAIL", "storageMode", "ENTITY",
                        "businessType", "SPECIAL_ASSET", "resourceGid", 8002L))
        ));
        long tmplGid = ((Number) v1.get("tmplGid")).longValue();
        long ver1Gid = ((Number) v1.get("tmplVersionGid")).longValue();
        templatePublishService.publishDraft(ver1Gid, ((Number) v1.get("draftRev")).intValue(), "PUB-NULLPK-V1");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "BV-NULLPK-01", "空期间实体资料", "", ver1Gid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long eastRel = findRelUnitGid(2001L, "BV-NULLPK-01", "ORG_EAST");
        saveBlockUseCase.saveBlockData(eastRel, "BLK_ASSET", Map.of("rows", List.of(Map.of("values", Map.of(
                "ASSET_CODE", "AST-NP-1", "ASSET_NAME", "资产", "ASSET_TYPE", "旧文本类型")))));
        // 模拟历史存量实体行 PERIOD_KEY 为 NULL
        jdbc.update("UPDATE OOS_PC_SPEC_ASSET_CARD SET PERIOD_KEY = NULL WHERE REL_UNIT_GID = ?", eastRel);

        String catalogJson = jdbc.queryForObject("SELECT CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = 8002", String.class);
        Map<String, Object> contract = JsonCodec.parseMap(catalogJson);
        for (Map<String, Object> c : (List<Map<String, Object>>) contract.get("columns")) {
            if ("ASSET_TYPE".equalsIgnoreCase(String.valueOf(c.get("code")))) {
                c.put("type", "NUMBER");
                c.remove("maxLength");
            }
        }
        jdbc.update("UPDATE OOS_PC_RPT_RESOURCE SET CONTRACT_JSON = ? WHERE RESOURCE_GID = 8002", JsonCodec.toJson(contract));

        Map<String, Object> draftV2 = templateDraftService.createDraftFromPublished(tmplGid, ver1Gid);
        long ver2Gid = ((Number) draftV2.get("tmplVersionGid")).longValue();
        Map<String, Object> savedV2 = templateDraftService.saveDraft(ver2Gid, Map.of("blocks", draftV2.get("blocks")));
        templatePublishService.publishDraft(ver2Gid, ((Number) savedV2.get("draftRev")).intValue(), "PUB-NULLPK-V2");

        Map<String, Object> preview = rebindMigrationUseCase.previewRebind(bindingGid, ver2Gid);
        rebindMigrationUseCase.adoptMigration(bindingGid, ((Number) preview.get("migrationGid")).longValue(), "MIG-NULLPK-V2");

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT ASSET_TYPE, ROW_REV FROM OOS_PC_SPEC_ASSET_CARD WHERE REL_UNIT_GID = ? AND BLOCK_KEY = 'BLK_ASSET'", eastRel);
        assertNull(row.get("ASSET_TYPE"), "按物理主键更新后，即使 PERIOD_KEY 为空也必须清空类型变更列");
        assertEquals(2, ((Number) row.get("ROW_REV")).intValue());
    }

    // 覆盖规则：FIX-W1-07 (P0-7.2) —— 同 blockKey 切换存储模式（DTL_JSON -> ENTITY）预检标记 storageChanged 并清空旧表
    @Test
    @SuppressWarnings("unchecked")
    void sameBlockKeyStorageModeChangeClearsOldTableAndMarksStorageChanged() {
        Map<String, Object> v1 = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "BV_W1_07_STORAGE",
                "tmplName", "同块跨存储换版测试",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "BLK_X", "blockName", "业务块", "tableType", "DETAIL", "storageMode", "DTL_JSON"))
        ));
        long tmplGid = ((Number) v1.get("tmplGid")).longValue();
        long ver1Gid = ((Number) v1.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v1Blocks = (List<Map<String, Object>>) v1.get("blocks");
        v1Blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_NOTE", "fieldCode", "note", "fieldName", "说明", "dataType", "TEXT", "editable", true)
        ));
        Map<String, Object> savedV1 = templateDraftService.saveDraft(ver1Gid, Map.of("blocks", v1Blocks));
        templatePublishService.publishDraft(ver1Gid, ((Number) savedV1.get("draftRev")).intValue(), "PUB-STOR-V1");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "BV-STOR-01", "跨存储资料", "", ver1Gid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long eastRel = findRelUnitGid(2001L, "BV-STOR-01", "ORG_EAST");
        saveBlockUseCase.saveBlockData(eastRel, "BLK_X", Map.of("rows", List.of(Map.of("values", Map.of("note", "旧JSON数据")))));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(1) FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = 'BLK_X'", Integer.class, eastRel));

        // V2 将同 blockKey BLK_X 从 DTL_JSON 改为 ENTITY (8002)
        Map<String, Object> draftV2 = templateDraftService.createDraftFromPublished(tmplGid, ver1Gid);
        long ver2Gid = ((Number) draftV2.get("tmplVersionGid")).longValue();
        Map<String, Object> savedV2 = templateDraftService.saveDraft(ver2Gid, Map.of("blocks", List.of(Map.of(
                "blockKey", "BLK_X", "blockName", "业务块(实体)",
                "tableType", "DETAIL", "storageMode", "ENTITY",
                "businessType", "SPECIAL_ASSET", "resourceGid", 8002L
        ))));
        templatePublishService.publishDraft(ver2Gid, ((Number) savedV2.get("draftRev")).intValue(), "PUB-STOR-V2");

        Map<String, Object> preview = rebindMigrationUseCase.previewRebind(bindingGid, ver2Gid);
        Map<String, Object> diff = (Map<String, Object>) preview.get("diff");
        Map<String, Map<String, Object>> blockDiffs = (Map<String, Map<String, Object>>) diff.get("blocks");
        assertEquals(true, blockDiffs.get("BLK_X").get("storageChanged"));
        assertTrue(((List<String>) diff.get("removedBlocks")).contains("BLK_X"));
        assertTrue(((List<String>) diff.get("addedBlocks")).contains("BLK_X"));

        rebindMigrationUseCase.adoptMigration(bindingGid, ((Number) preview.get("migrationGid")).longValue(), "MIG-STOR-V2");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(1) FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = 'BLK_X'", Integer.class, eastRel),
                "旧 DTL_JSON 表历史行必须被清理，不能静默孤立");
    }

    // 覆盖规则：FIX-W1-07 (P0-7.4) —— 实体列位移时，即使源列旧值为 null 也必须显式清空目标物理列原有脏值
    @Test
    @SuppressWarnings("unchecked")
    void entityColumnShiftWithNullSourceValueClearsTargetColumn() {
        Map<String, Object> v1 = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "BV_W1_07_NULL_SHIFT",
                "tmplName", "实体空值列位移测试",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_ADJ", "blockName", "调整凭证",
                        "tableType", "DETAIL", "storageMode", "ENTITY",
                        "businessType", "ENT_ADJ_VOUCHER", "resourceGid", 8004L))
        ));
        long tmplGid = ((Number) v1.get("tmplGid")).longValue();
        long ver1Gid = ((Number) v1.get("tmplVersionGid")).longValue();
        templatePublishService.publishDraft(ver1Gid, ((Number) v1.get("draftRev")).intValue(), "PUB-SHIFT-V1");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "BV-SHIFT-01", "空值列位移资料", "", ver1Gid, List.of("ORG_EAST"), false);
        long bindingGid = ((Number) reg.get("bindingGid")).longValue();
        long eastRel = findRelUnitGid(2001L, "BV-SHIFT-01", "ORG_EAST");
        // R1 的 SUB_NAME 为非空、ENTRY_SUMY 有旧值；R2 的 SUB_NAME 为 null、ENTRY_SUMY 有旧值
        saveBlockUseCase.saveBlockData(eastRel, "BLK_ADJ", Map.of("rows", List.of(
                Map.of("recordKey", "R1", "values", Map.of("DOCUMENT_NO", "D-1", "SUB_NAME", "新科目", "ENTRY_SUMY", "旧摘要1")),
                Map.of("recordKey", "R2", "values", Map.of("DOCUMENT_NO", "D-2", "ENTRY_SUMY", "旧摘要2"))
        )));

        // V2 将 SUB_NAME 对应的稳定 fieldKey 改码移列到 ENTRY_SUMY（原 ENTRY_SUMY 删除）
        Map<String, Object> draftV2 = templateDraftService.createDraftFromPublished(tmplGid, ver1Gid);
        long ver2Gid = ((Number) draftV2.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v2Blocks = (List<Map<String, Object>>) draftV2.get("blocks");
        List<Map<String, Object>> v2Fields = new ArrayList<>();
        String subNameKey = null;
        for (Map<String, Object> f : (List<Map<String, Object>>) v2Blocks.get(0).get("fields")) {
            if ("SUB_NAME".equals(f.get("fieldCode"))) {
                subNameKey = String.valueOf(f.get("fieldKey"));
            }
        }
        assertNotNull(subNameKey);
        for (Map<String, Object> f : (List<Map<String, Object>>) v2Blocks.get(0).get("fields")) {
            Map<String, Object> copy = new LinkedHashMap<>(f);
            if ("SUB_NAME".equals(copy.get("fieldCode"))) {
                copy.put("fieldKey", "FK_SUB_NEW");
            } else if ("ENTRY_SUMY".equals(copy.get("fieldCode"))) {
                copy.put("fieldKey", subNameKey);
            }
            v2Fields.add(copy);
        }
        v2Blocks.get(0).put("fields", v2Fields);
        Map<String, Object> savedV2 = templateDraftService.saveDraft(ver2Gid, Map.of("blocks", v2Blocks));
        templatePublishService.publishDraft(ver2Gid, ((Number) savedV2.get("draftRev")).intValue(), "PUB-SHIFT-V2");

        Map<String, Object> preview = rebindMigrationUseCase.previewRebind(bindingGid, ver2Gid);
        rebindMigrationUseCase.adoptMigration(bindingGid, ((Number) preview.get("migrationGid")).longValue(), "MIG-SHIFT-V2");

        List<Map<String, Object>> migrated = jdbc.queryForList(
                "SELECT RECORD_KEY, SUB_NAME, ENTRY_SUMY FROM OOS_PC_AUDIT_ADJ_CERTS WHERE REL_UNIT_GID = ? ORDER BY RECORD_KEY", eastRel);
        assertEquals(2, migrated.size());
        assertEquals("新科目", migrated.get(0).get("ENTRY_SUMY"));
        assertNull(migrated.get(1).get("ENTRY_SUMY"), "源列 SUB_NAME 为 null 位移到 ENTRY_SUMY 时，必须清空目标列原有旧摘要2");
    }

    @SuppressWarnings("unchecked")
    private long findRelUnitGid(long dataVersionGid, String costMonitorId, String compId) {
        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, dataVersionGid, List.of(compId));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> costMonitorId.equals(item.get("costMonitorId")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }
}
