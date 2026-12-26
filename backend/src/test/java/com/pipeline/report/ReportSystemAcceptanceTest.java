package com.pipeline.report;
import com.pipeline.report.module.fill.application.InstanceStateUseCase;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.aggregate.application.AggregateResults;
import com.pipeline.report.module.aggregate.application.AggregatePreviewUseCase;
import com.pipeline.report.module.aggregate.application.AggregateCandidateUseCase;
import com.pipeline.report.module.aggregate.application.ExecuteAggregateUseCase;
import com.pipeline.report.module.calc.facade.CalcFacade;
import com.pipeline.report.module.calc.application.CalculateUseCase;
import com.pipeline.report.module.fetch.application.FetchPreviewUseCase;
import com.pipeline.report.module.fetch.application.FetchCommitUseCase;
import com.pipeline.report.module.excel.application.StageImportUseCase;
import com.pipeline.report.module.excel.application.ExportWorkbookUseCase;
import com.pipeline.report.module.excel.application.CommitImportUseCase;
import com.pipeline.report.module.task.application.DataVersionUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.task.application.RebindMigrationUseCase;
import com.pipeline.report.module.approval.application.ApprovalUseCase;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateExcelImportService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import com.pipeline.report.module.query.application.QueryReportService;
import com.pipeline.report.engine.grid.HeaderAssembler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("local")
class ReportSystemAcceptanceTest {

    @Autowired private MenuAuthPort authAdapter;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplateExcelImportService templateExcelImportService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private DataVersionUseCase dataVersionUseCase;
    @Autowired private RebindMigrationUseCase rebindMigrationUseCase;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private InstanceStateUseCase instanceStateUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private ApprovalFacade approvalFacade;
    @Autowired private ApprovalUseCase approvalUseCase;
    @Autowired private CalculateUseCase calculateUseCase;
    @Autowired private CalcFacade calcFacade;
    @Autowired private FetchCommitUseCase fetchCommitUseCase;
    @Autowired private FetchPreviewUseCase fetchPreviewUseCase;
    @Autowired private ExecuteAggregateUseCase executeAggregateUseCase;
    @Autowired private AggregateCandidateUseCase aggregateCandidateUseCase;
    @Autowired private AggregatePreviewUseCase aggregatePreviewUseCase;
    @Autowired private CommitImportUseCase commitImportUseCase;
    @Autowired private ExportWorkbookUseCase exportWorkbookUseCase;
    @Autowired private StageImportUseCase stageImportUseCase;
    @Autowired private QueryReportService queryReportService;

    @BeforeEach
    void setupUser() {
        UserContext.set(authAdapter.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    @Test
    void testMultiHeaderAssembly_AT25_AT27() {
        List<Map<String, Object>> fields = List.of(
                Map.of("fieldKey", "F0", "fieldName", "项目编码", "headerPath", "", "visible", true, "exportable", true),
                Map.of("fieldKey", "F1", "fieldName", "项目名称", "headerPath", "", "visible", true, "exportable", true),
                Map.of("fieldKey", "F2", "fieldName", "收入", "headerPath", "管输业务/2023年", "visible", true, "exportable", true),
                Map.of("fieldKey", "F3", "fieldName", "成本", "headerPath", "管输业务/2023年", "visible", true, "exportable", false),
                Map.of("fieldKey", "F4", "fieldName", "收入", "headerPath", "管输业务/2024年", "visible", true, "exportable", true)
        );
        HeaderAssembler.AssembledHeader pageHeader = HeaderAssembler.assemble(fields, false);
        assertEquals(3, pageHeader.depth());
        assertEquals(5, pageHeader.leafTitles().size());
        assertEquals(3, pageHeader.groupLevels().get(0).get(0).colSpan()); // 管输业务跨3列

        // AT27：导出排除 F3 后，管输业务跨度应自动重算为 2 列
        HeaderAssembler.AssembledHeader exportHeader = HeaderAssembler.assemble(fields, true);
        assertEquals(4, exportHeader.leafTitles().size());
        assertEquals(2, exportHeader.groupLevels().get(0).get(0).colSpan());
    }

    @Test
    @SuppressWarnings("unchecked")
    void testEndToEndCoreLifecycle_AT01_to_AT67() {
        // 1. 创建多数据块模板（A块维度表 + B块公共JSON明细，覆盖 AT01 / AT02 / AT21 / AT23）
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "E2E_MULTI_T1",
                "tmplName", "端到端验收多块模板",
                "scopeType", "COMMON"
        ));
        Long tmplGid = ((Number) created.get("tmplGid")).longValue();
        Long ver1Gid = ((Number) created.get("tmplVersionGid")).longValue();

        Map<String, Object> dimBlock = new LinkedHashMap<>();
        dimBlock.put("blockKey", "BLK_DIM");
        dimBlock.put("blockName", "核心指标块");
        dimBlock.put("tableType", "DIMENSION");
        dimBlock.put("storageMode", "DIM_JSON");
        dimBlock.put("matchFields", List.of("itemCode"));
        dimBlock.put("unitAggregation", Map.of("enabled", true, "fields", List.of("assetAmt", "liabAmt", "ratio")));
        dimBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_CODE", "fieldCode", "itemCode", "fieldName", "项目编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "exportable", true),
                Map.of("fieldKey", "FK_NAME", "fieldCode", "itemName", "fieldName", "项目名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "exportable", true),
                Map.of("fieldKey", "FK_ASSET", "fieldCode", "assetAmt", "fieldName", "资产", "dataType", "NUMBER", "headerPath", "2025年", "visible", true, "exportable", true),
                Map.of("fieldKey", "FK_LIAB", "fieldCode", "liabAmt", "fieldName", "负债", "dataType", "NUMBER", "headerPath", "2025年", "visible", true, "exportable", true),
                Map.of("fieldKey", "FK_RATIO", "fieldCode", "ratio", "fieldName", "资产负债率", "dataType", "NUMBER", "displayFormat", "PERCENT", "displayScale", 2, "visible", true, "exportable", true),
                Map.of("fieldKey", "FK_SECRET", "fieldCode", "internalNote", "fieldName", "内部备注", "dataType", "TEXT", "visible", true, "exportable", false),
                Map.of("fieldKey", "FK_REMARK", "fieldCode", "remark", "fieldName", "填报备注", "dataType", "TEXT", "visible", true, "exportable", true)
        ));
        dimBlock.put("items", List.of(
                Map.of("itemKey", "IK_1", "itemCode", "P001", "itemName", "管输资产"),
                Map.of("itemKey", "IK_2", "itemCode", "P002", "itemName", "其他资产")
        ));
        // 规则：ratio = liabAmt / assetAmt（汇总后 RECALCULATE，且 0 除数结果为空 AT08 / AT46）
        dimBlock.put("rules", List.of(Map.of(
                "ruleKey", "R_RATIO",
                "ruleName", "资产负债率计算",
                "rulePurpose", "CALC",
                "aggPhase", "RECALCULATE",
                "target", Map.of("itemKey", "*", "fieldKey", "FK_RATIO", "fieldCode", "ratio"),
                "expression", Map.of(
                        "type", "BIN_OP", "op", "/",
                        "left", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_LIAB"),
                        "right", Map.of("type", "FIELD_REF", "itemKey", "CURRENT", "fieldKey", "FK_ASSET")
                ),
                "config", Map.of("scale", 4)
        )));

        Map<String, Object> dtlBlock = new LinkedHashMap<>();
        dtlBlock.put("blockKey", "BLK_DTL");
        dtlBlock.put("blockName", "运维收入明细块");
        dtlBlock.put("tableType", "DETAIL");
        dtlBlock.put("storageMode", "DTL_JSON");
        dtlBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_CNO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "exportable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "revenueAmt", "fieldName", "收入金额", "dataType", "NUMBER", "visible", true, "exportable", true),
                Map.of("fieldKey", "FK_DREM", "fieldCode", "remark", "fieldName", "备注", "dataType", "TEXT", "visible", true, "exportable", true)
        ));
        dtlBlock.put("fetchPlans", List.of(Map.of(
                "planKey", "FP_TRUST",
                "planName", "中台受托运维拉取",
                "resourceGid", 8202L,
                "writeStrategy", "SYNC_KEYS",
                "emptyPolicy", "KEEP",
                "periodMode", "TASK_WIDE",
                "keyFields", List.of("contractNo"),
                "mappings", List.of(
                        Map.of("sourceField", "contractNo", "targetField", "contractNo"),
                        Map.of("sourceField", "revenueAmt", "targetField", "revenueAmt"),
                        Map.of("sourceField", "remark", "targetField", "remark")
                )
        )));

        Map<String, Object> savedV1 = templateDraftService.saveDraft(ver1Gid, Map.of(
                "expectedDraftRev", created.get("draftRev"),
                "blocks", List.of(dimBlock, dtlBlock)
        ));
        templatePublishService.publishDraft(ver1Gid, ((Number) savedV1.get("draftRev")).intValue(), "PUB-E2E-V1");

        // AT24：已发布历史版本禁止直接保存改写
        assertThrows(BizException.class, () -> templateDraftService.saveDraft(ver1Gid, Map.of("blocks", List.of(dimBlock))));

        // 2. 报送设置首次绑定（强制最新已发布版）并初始化 HQ / EAST / NORTH / EAST_A 实例
        Map<String, Object> bindRes = bindingUseCase.createInitialBinding(
                1001L, 3001L, ver1Gid, List.of("ORG_HQ", "ORG_EAST", "ORG_NORTH", "ORG_EAST_A"), false);
        Long bindingGid = ((Number) bindRes.get("bindingGid")).longValue();

        // 获取各单位实例 ID
        Map<String, Object> listAll = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_HQ", "ORG_EAST", "ORG_NORTH", "ORG_EAST_A"));
        assertTrue(Boolean.TRUE.equals(listAll.get("multiCompReadOnly"))); // Q14 多单位筛选只读
        Map<String, Long> relByComp = new HashMap<>();
        for (Map<String, Object> item : (List<Map<String, Object>>) listAll.get("items")) {
            if (Long.valueOf(3001L).equals(((Number) item.get("sourceIndexGid")).longValue())) {
                relByComp.put(String.valueOf(item.get("sourceCompId")), ((Number) item.get("relUnitGid")).longValue());
            }
        }
        Long hqRel = relByComp.get("ORG_HQ");
        Long eastRel = relByComp.get("ORG_EAST");
        Long northRel = relByComp.get("ORG_NORTH");

        // 3. AT62：全部下级均未合格时，首次汇总报错且不生成空草稿
        assertThrows(BizException.class, () ->
                AggregateResults.asMap(executeAggregateUseCase.executeAggregate(hqRel, "BLK_DIM", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), true, null)));

        // 4. AT63：同次选择上下级混选（华东分公司 + 华东南京作业区）必须拦截
        assertThrows(BizException.class, () ->
                aggregatePreviewUseCase.previewAggregate(hqRel, "BLK_DIM", "TASK_PERIOD", List.of("ORG_EAST", "ORG_EAST_A")));

        // 5. 空表未声明无业务不能直接提报（用户确认规则）
        assertThrows(BizException.class, () -> approvalUseCase.submit(eastRel, "MANAGEMENT", null, null));

        // 6. 上级管理员代填下级单位（华东分公司）数据 + 计算 + 接口取数（SYNC_KEYS）
        saveBlockUseCase.saveBlockData(eastRel, "BLK_DIM", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(
                        Map.of("itemKey", "IK_1", "values", Map.of("assetAmt", "100", "liabAmt", "50", "internalNote", "保密原值", "remark", "华东备注")),
                        Map.of("itemKey", "IK_2", "values", Map.of("assetAmt", "0", "liabAmt", "10"))
                )
        ));
        calculateUseCase.executeCalculate(eastRel, "BLK_DIM", "TASK_PERIOD", null, false, null);

        // AT08：校验 IK_1 资产负债率 = 0.5，IK_2 分母为 0 结果为空
        Map<String, Object> eastDetail = workspaceQuery.getMaterialDetail(eastRel, "BLK_DIM", "TASK_PERIOD", 1, 50);
        List<Map<String, Object>> eastDimRows = (List<Map<String, Object>>) ((Map<String, Object>) eastDetail.get("data")).get("rows");
        assertEquals("0.5", ((Map<String, Object>) eastDimRows.get(0).get("values")).get("ratio"));
        assertNull(((Map<String, Object>) eastDimRows.get(1).get("values")).get("ratio"));

        // 接口取数测试（B块明细 SYNC_KEYS）
        Map<String, Object> fetchPre = fetchPreviewUseCase.previewFetch(eastRel, "BLK_DTL", "FP_TRUST", "TASK_PERIOD", Map.of(), null);
        assertEquals(3, ((Number) fetchPre.get("insertCount")).intValue());
        fetchCommitUseCase.commitFetch(((Number) fetchPre.get("execGid")).longValue(), null);

        // AT20 / AT44 / AT108 / AT109：整表标准 Excel 禁止回导；本块标准回导文件原样回导并保留不导出列 internalNote
        byte[] wholeXlsx = exportWorkbookUseCase.exportMaterial(eastRel, "TASK_PERIOD", "STANDARD", null, java.util.List.of(), Map.of(), false, false);
        assertTrue(wholeXlsx.length > 0);
        assertThrows(BizException.class, () -> stageImportUseCase.previewImport(eastRel, wholeXlsx, "SYNC_KEYS", List.of("contractNo"), "BLK_DIM", null));
        byte[] dimXlsx = exportWorkbookUseCase.exportMaterial(eastRel, "TASK_PERIOD", "STANDARD", "BLK_DIM", java.util.List.of(), Map.of(), true, false);
        Map<String, Object> impPre = stageImportUseCase.previewImport(eastRel, dimXlsx, "SYNC_KEYS", List.of("contractNo"), "BLK_DIM", null);
        commitImportUseCase.commitImport(((Number) impPre.get("execGid")).longValue());
        Map<String, Object> eastAfterImp = workspaceQuery.getMaterialDetail(eastRel, "BLK_DIM", "TASK_PERIOD", 1, 50);
        List<Map<String, Object>> rowsAfterImp = (List<Map<String, Object>>) ((Map<String, Object>) eastAfterImp.get("data")).get("rows");
        assertEquals("保密原值", ((Map<String, Object>) rowsAfterImp.get(0).get("values")).get("internalNote"));

        // 7. 华东整表提报 -> 管理审核 -> 管理复核（切换复核人满足三岗互斥）取得有效取数资格
        UserContext.set(authAdapter.loadUserByUsername("east_filler"));
        approvalUseCase.submit(eastRel, "MANAGEMENT", null, "SUB-EAST-1");
        // AT18：审核中禁止写入任何块
        assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(eastRel, "BLK_DIM", Map.of("rows", List.of())));
        approvalUseCase.review(eastRel, "PASS", "管理审核通过", "MGMT_AUDIT", "REV-EAST-1");
        UserContext.set(authAdapter.loadUserByUsername("east_reviewer"));
        approvalUseCase.review(eastRel, "PASS", "管理复核通过", "MGMT_REVIEW", "REV-EAST-2");
        assertTrue(approvalFacade.evaluateQualification(eastRel).qualified());

        // AT67：同绑定版本纯展示页签排序调整，沿用原审批与有效取数资格
        UserContext.set(authAdapter.loadUserByUsername("admin"));
        bindingUseCase.updateDisplayOrder(bindingGid, List.of("BLK_DTL", "BLK_DIM"));
        assertTrue(approvalFacade.evaluateQualification(eastRel).qualified());

        // 8. AT12：华东已合格、华北未提报，总部生成不完整草稿，不能提报
        saveBlockUseCase.saveBlockData(hqRel, "BLK_DIM", Map.of(
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("remark", "总部自填备注")))
        ));
        Map<String, Object> incAgg = AggregateResults.asMap(executeAggregateUseCase.executeAggregate(
                hqRel, "BLK_DIM", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), true, "AGG-INC-1"));
        assertFalse(Boolean.TRUE.equals(incAgg.get("complete")));
        assertThrows(BizException.class, () -> approvalUseCase.submit(hqRel, "MANAGEMENT", null, "SUB-HQ-FAIL"));

        // 9. 华北填报并管理复核通过，总部重汇总完成完整汇总并重算比率（AT46 / AT47：目标备注保留）
        UserContext.set(authAdapter.loadUserByUsername("north_filler"));
        saveBlockUseCase.saveBlockData(northRel, "BLK_DIM", Map.of(
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("assetAmt", "300", "liabAmt", "60", "remark", "华北备注")))
        ));
        approvalUseCase.submit(northRel, "MANAGEMENT", null, "SUB-N-1");
        approvalUseCase.review(northRel, "PASS", "通过", "MGMT_AUDIT", "REV-N-1");
        UserContext.set(authAdapter.loadUserByUsername("north_reviewer"));
        approvalUseCase.review(northRel, "PASS", "通过", "MGMT_REVIEW", "REV-N-2");

        UserContext.set(authAdapter.loadUserByUsername("admin"));
        Map<String, Object> fullAgg = AggregateResults.asMap(executeAggregateUseCase.executeAggregate(
                hqRel, "BLK_DIM", "TASK_PERIOD", List.of("ORG_EAST", "ORG_NORTH"), false, "AGG-FULL-1"));
        assertTrue(Boolean.TRUE.equals(fullAgg.get("complete")));
        Map<String, Object> hqDetail = workspaceQuery.getMaterialDetail(hqRel, "BLK_DIM", "TASK_PERIOD", 1, 50);
        List<Map<String, Object>> hqRows = (List<Map<String, Object>>) ((Map<String, Object>) hqDetail.get("data")).get("rows");
        Map<String, Object> hqIk1 = (Map<String, Object>) hqRows.get(0).get("values");
        assertEquals("400", hqIk1.get("assetAmt"));
        assertEquals("110", hqIk1.get("liabAmt"));
        assertEquals("0.275", hqIk1.get("ratio")); // 110/400=0.275，非50%+20%
        assertEquals("总部自填备注", hqIk1.get("remark")); // AT47 保留目标自填备注

        // 10. AT22 & AT64：华东在法人填报改 B 块明细 -> 华东整表原资格失效；总部提示待更新但保留原值且仍可提报
        UserContext.set(authAdapter.loadUserByUsername("east_filler"));
        saveBlockUseCase.saveBlockData(eastRel, "BLK_DTL", Map.of(
                "rows", List.of(Map.of("values", Map.of("contractNo", "NEW-01", "revenueAmt", "99")))
        ));
        assertFalse(approvalFacade.evaluateQualification(eastRel).qualified());

        UserContext.set(authAdapter.loadUserByUsername("admin"));
        Map<String, Object> hqAfterChildEdit = workspaceQuery.getMaterialDetail(hqRel, "BLK_DIM", "TASK_PERIOD", 1, 50);
        Map<String, Object> hqBlkState = (Map<String, Object>) ((Map<String, Object>) hqAfterChildEdit.get("blockStates")).get("BLK_DIM");
        assertTrue(Boolean.TRUE.equals(hqBlkState.get("dependencyStale"))); // AT64 待更新
        // 单凭待更新不阻断总部提报
        approvalUseCase.submit(hqRel, "MANAGEMENT", null, "SUB-HQ-OK");

        // 11. AT16：复制数据版本 D2，保留业务值且新版本为草稿无资格
        Map<String, Object> d2 = dataVersionUseCase.copyDataVersion(1001L, 2001L, "D2", "D2-上报版", "测试复制", "COPY-D2");
        assertTrue(((Number) d2.get("copiedInstances")).intValue() >= 4);

        // 12. AT66 + 冻结阻断换版 + AT61 换版重置草稿
        dataVersionUseCase.setVersionFreeze(2001L, true);
        // 冻结后总部表不可写，但单独重开仅解冻本表
        instanceStateUseCase.setSingleFreeze(hqRel, false);
        assertFalse((Boolean) workspaceQuery.getMaterialDetail(hqRel, "BLK_DIM", "TASK_PERIOD", 1, 10).get("effectiveFrozen"));
        assertTrue((Boolean) workspaceQuery.getMaterialDetail(eastRel, "BLK_DIM", "TASK_PERIOD", 1, 10).get("effectiveFrozen"));

        // 发布模板 V2（字段改码 assetAmt -> totalAssetAmt，稳定 fieldKey FK_ASSET 不变）
        Map<String, Object> draftV2 = templateDraftService.createDraftFromPublished(tmplGid, ver1Gid);
        Long ver2Gid = ((Number) draftV2.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> v2Blocks = (List<Map<String, Object>>) draftV2.get("blocks");
        for (Map<String, Object> f : (List<Map<String, Object>>) v2Blocks.get(0).get("fields")) {
            if ("FK_ASSET".equals(f.get("fieldKey"))) f.put("fieldCode", "totalAssetAmt");
        }
        Map<String, Object> savedV2 = templateDraftService.saveDraft(ver2Gid, Map.of("blocks", v2Blocks));
        templatePublishService.publishDraft(ver2Gid, ((Number) savedV2.get("draftRev")).intValue(), "PUB-E2E-V2");

        // 存在冻结实例时换版预检必须阻断（用户确认规则）
        Map<String, Object> blockedPreview = rebindMigrationUseCase.previewRebind(bindingGid, ver2Gid);
        assertFalse(Boolean.TRUE.equals(blockedPreview.get("canAdopt")));

        // 解冻 D1 后重新预检并确认换版 -> 各实例按稳定身份保留兼容值并重置为草稿 DRAFT（AT61）
        dataVersionUseCase.setVersionFreeze(2001L, false);
        Map<String, Object> okPreview = rebindMigrationUseCase.previewRebind(bindingGid, ver2Gid);
        assertTrue(Boolean.TRUE.equals(okPreview.get("canAdopt")));
        rebindMigrationUseCase.adoptMigration(bindingGid, ((Number) okPreview.get("migrationGid")).longValue(), "MIG-V2");

        Map<String, Object> hqAfterV2 = workspaceQuery.getMaterialDetail(hqRel, "BLK_DIM", "TASK_PERIOD", 1, 50);
        assertEquals("DRAFT", hqAfterV2.get("processNode"));
        List<Map<String, Object>> hqV2Rows = (List<Map<String, Object>>) ((Map<String, Object>) hqAfterV2.get("data")).get("rows");
        assertEquals("400", ((Map<String, Object>) hqV2Rows.get(0).get("values")).get("totalAssetAmt"));

        // 13. 验证一键导入交接包 35 张真实 T1 成本调查表模板配置（含 36 个数据块；表4-13/S29 已废弃）
        Map<String, Object> t1Res = templateExcelImportService.importT1Templates(true);
        assertEquals(35, ((Number) t1Res.get("imported")).intValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void testQueryMaterialDrilldownAndIsolation() {
        // 1. 默认任务自动预置 Q-01 查询资料，在报送设置与数据编制列表可见，但在 excludeQuery=true（审核中心）中自动过滤
        List<Map<String, Object>> bindings = bindingUseCase.listTaskBindings(1001L);
        Map<String, Object> q01Binding = bindings.stream()
                .filter(b -> "Q-01".equals(b.get("costMonitorId")))
                .findFirst().orElseThrow();
        assertTrue(Boolean.TRUE.equals(q01Binding.get("queryOnly")));
        assertFalse(Boolean.TRUE.equals(q01Binding.get("requireValidation")));

        Map<String, Object> compileNorth = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_NORTH"), false);
        Map<String, Object> q01North = ((List<Map<String, Object>>) compileNorth.get("items")).stream()
                .filter(m -> "Q-01".equals(m.get("costMonitorId")))
                .findFirst().orElseThrow();
        assertTrue(Boolean.TRUE.equals(q01North.get("queryOnly")));
        Long northQryRel = ((Number) q01North.get("relUnitGid")).longValue();

        Map<String, Object> approvalList = workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_NORTH"), true);
        assertTrue(((List<Map<String, Object>>) approvalList.get("items")).stream()
                .noneMatch(m -> Boolean.TRUE.equals(m.get("queryOnly"))));

        // 2. 穿透进入查询资料详情：queryOnly=true, writable=false
        Map<String, Object> detail = workspaceQuery.getMaterialDetail(northQryRel, null, null, 1, 20);
        assertTrue(Boolean.TRUE.equals(detail.get("queryOnly")));
        assertFalse(Boolean.TRUE.equals(detail.get("writable")));

        // 3. 管理员代看华北单位(ORG_NORTH, compCode=1002)：接口 CTX_ORGS 严格解析为 ["1002"]（非管理员自身 1000）
        Map<String, Object> qRes = queryReportService.executeMaterialQuery(northQryRel, null, null, Map.of("serviceType", "管线代维"), 1, 20);
        Map<String, Object> resolved = (Map<String, Object>) qRes.get("resolvedParams");
        assertEquals(List.of("1002"), resolved.get("compCodes"));
        List<Map<String, Object>> qRows = (List<Map<String, Object>>) qRes.get("rows");
        assertEquals(1, qRows.size());
        assertEquals("180.75", ((Map<String, Object>) qRows.get(0).get("values")).get("revenueAmt")); // 120.50 * 1.5

        // 4. 页内多单位合并查询（华东 + 华北）及原版式 Excel 导出
        Map<String, Object> multiRes = queryReportService.executeMaterialQuery(
                northQryRel, null, List.of("ORG_EAST", "ORG_NORTH"), Map.of(), 1, 50);
        assertTrue(Boolean.TRUE.equals(multiRes.get("multiOrgMode")));
        assertEquals(6, ((Number) multiRes.get("total")).intValue());
        byte[] singleXlsx = exportWorkbookUseCase.exportQueryReport(northQryRel, null, null, Map.of(), 1, 20);
        byte[] multiXlsx = exportWorkbookUseCase.exportQueryReport(northQryRel, null, List.of("ORG_EAST", "ORG_NORTH"), Map.of(), 1, 50);
        assertTrue(singleXlsx.length > 0);
        assertTrue(multiXlsx.length > 0);

        // 5. 写/提报/审核/撤回/冻结/校验/汇总操作全部被后端拦截
        assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(northQryRel, "BLK_QRY", Map.of("rows", List.of())));
        assertThrows(BizException.class, () -> instanceStateUseCase.setBusinessState(northQryRel, "NO_BUSINESS", null));
        assertThrows(BizException.class, () -> instanceStateUseCase.setSingleFreeze(northQryRel, true));
        assertThrows(BizException.class, () -> approvalUseCase.submit(northQryRel, "MANAGEMENT", null, null));
        assertThrows(BizException.class, () -> approvalUseCase.review(northQryRel, "PASS", "ok", null, null));
        assertThrows(BizException.class, () -> approvalUseCase.withdraw(northQryRel, null));
        assertThrows(BizException.class, () -> calcFacade.executeValidate(northQryRel, "TASK_PERIOD"));
        assertThrows(BizException.class, () -> aggregateCandidateUseCase.listAggregationCandidates(northQryRel, "BLK_QRY"));

        // 6. 报送设置手动登记新的查询资料 + 禁止混装模板 + 禁止跨类换版 + 同类查询模板轻量换版
        Long defaultQueryVerGid = templateCatalogService.ensureDefaultQueryTemplate();
        Map<String, Object> regRes = bindingUseCase.registerNewMaterial(
                1001L, "Q-02", "自定义受托运维收入查询", "", defaultQueryVerGid, List.of("ORG_HQ", "ORG_EAST"), true);
        assertTrue(Boolean.TRUE.equals(regRes.get("queryOnly")));
        Long q02BindingGid = ((Number) regRes.get("bindingGid")).longValue();

        // 创建一个新版本 V2 的查询模板，验证同类换版（即便 D1 已冻结也允许查询类轻量换版）
        Long qTmplGid = ((Number) q01Binding.get("tmplGid")).longValue();
        Map<String, Object> qDraftV2 = templateDraftService.createDraftFromPublished(qTmplGid, defaultQueryVerGid);
        Long qVer2Gid = ((Number) qDraftV2.get("tmplVersionGid")).longValue();
        Map<String, Object> savedQV2 = templateDraftService.saveDraft(qVer2Gid, Map.of("blocks", qDraftV2.get("blocks")));
        templatePublishService.publishDraft(qVer2Gid, ((Number) savedQV2.get("draftRev")).intValue(), "PUB-QRY-V2");

        dataVersionUseCase.setVersionFreeze(2001L, true);
        try {
            Map<String, Object> qPre = rebindMigrationUseCase.previewRebind(q02BindingGid, qVer2Gid);
            assertTrue(Boolean.TRUE.equals(qPre.get("canAdopt")));
            assertTrue(Boolean.TRUE.equals(qPre.get("queryOnly")));
            Map<String, Object> qAdopt = rebindMigrationUseCase.adoptMigration(q02BindingGid, ((Number) qPre.get("migrationGid")).longValue(), "MIG-Q-V2");
            assertTrue(Boolean.TRUE.equals(qAdopt.get("queryOnly")));
            assertEquals("COMMITTED", qAdopt.get("status"));
        } finally {
            dataVersionUseCase.setVersionFreeze(2001L, false);
        }

        // 创建一个普通填报模板，验证跨类换版（查询类 -> 填报类）被严格拦截
        Map<String, Object> fillTmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "FILL_ONLY_TEST", "tmplName", "填报隔离测试表", "scopeType", "COMMON"));
        Long fillVerGid = ((Number) fillTmpl.get("tmplVersionGid")).longValue();
        Map<String, Object> savedFill = templateDraftService.saveDraft(fillVerGid, Map.of(
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_F1", "blockName", "填报块", "tableType", "DETAIL", "storageMode", "DTL_JSON",
                        "fields", List.of(Map.of("fieldKey", "FF1", "fieldCode", "name", "fieldName", "名称", "dataType", "TEXT", "visible", true, "exportable", true))
                ))
        ));
        templatePublishService.publishDraft(fillVerGid, ((Number) savedFill.get("draftRev")).intValue(), "PUB-FILL-ISO");
        assertThrows(BizException.class, () -> rebindMigrationUseCase.previewRebind(q02BindingGid, fillVerGid));

        // 验证禁止在同一模板混装 QUERY 与 DETAIL 数据块
        Map<String, Object> mixTmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "MIX_FORBID_TEST", "tmplName", "混装拦截测试表", "scopeType", "COMMON"));
        Long mixVerGid = ((Number) mixTmpl.get("tmplVersionGid")).longValue();
        Map<String, Object> savedMix = templateDraftService.saveDraft(mixVerGid, Map.of(
                "blocks", List.of(
                        Map.of("blockKey", "B_D", "blockName", "明细", "tableType", "DETAIL", "storageMode", "DTL_JSON",
                                "fields", List.of(Map.of("fieldKey", "M1", "fieldCode", "f1", "fieldName", "字段1", "dataType", "TEXT"))),
                        Map.of("blockKey", "B_Q", "blockName", "查询", "tableType", "QUERY", "storageMode", "QUERY_ONLY",
                                "fields", List.of(Map.of("fieldKey", "M2", "fieldCode", "f2", "fieldName", "字段2", "dataType", "TEXT")))
                )
        ));
        assertThrows(BizException.class, () -> templatePublishService.publishDraft(mixVerGid, ((Number) savedMix.get("draftRev")).intValue(), "PUB-MIX-FAIL"));
    }
}
