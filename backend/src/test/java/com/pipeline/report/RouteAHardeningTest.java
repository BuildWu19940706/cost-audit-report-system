package com.pipeline.report;
import com.pipeline.report.module.fill.application.InstanceStateUseCase;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.template.domain.BundlePlanner;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.api.ValidationIssue;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.value.DecimalUtils;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.kernel.asyncjob.AsyncJobRepository;
import com.pipeline.report.module.calc.facade.CalcFacade;
import com.pipeline.report.module.calc.application.CalculateUseCase;
import com.pipeline.report.module.excel.application.StageImportUseCase;
import com.pipeline.report.module.excel.application.ExportWorkbookUseCase;
import com.pipeline.report.module.excel.application.CommitImportUseCase;
import com.pipeline.report.module.task.application.DataVersionUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.approval.application.ApprovalUseCase;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateBundleService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.module.approval.application.ReopenMaterialUseCase;
import com.pipeline.report.module.query.web.MetaQueryController;
import com.pipeline.report.module.query.web.QueryReportController;
import com.pipeline.report.module.query.web.WorkspaceQueryController;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.module.job.JobAndAuditController;
import com.pipeline.report.module.query.application.QueryReportService;
import com.pipeline.report.module.template.web.TemplateCatalogController;
import com.pipeline.report.module.template.application.TemplateExcelImportService;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 路线 A（投产止血优先）全链路专项自动化验收测试：
 * 覆盖实体表零静默丢数、T1 36表导入契约、A12模式A、AT65、乐观锁CAS与幂等、
 * Excel SYNC_KEYS主键同步与跨单位拦截、越权隔离与三岗互斥、块内DAG拓扑、
 * pageNum/pageSize 服务端真分页、以及跨环境模板配置一键导出/导入（无变动不生草稿）。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:route_a_hardening;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("local")
class RouteAHardeningTest {

    @Autowired private MenuAuthPort authAdapter;
    @Autowired private MetaQueryController metaController;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplateBundleService templateBundleService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private TemplateCatalogController templateController;
    @Autowired private QueryReportService queryReportService;
    @Autowired private TemplateExcelImportService templateExcelImportService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private DataVersionUseCase dataVersionUseCase;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private FillDataFacade fillDataFacade;
    @Autowired private InstanceStateUseCase instanceStateUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private WorkspaceQueryController materialController;
    @Autowired private ApprovalFacade approvalFacade;
    @Autowired private ApprovalUseCase approvalUseCase;
    @Autowired private ReopenMaterialUseCase reopenMaterialUseCase;
    @Autowired private CalculateUseCase calculateUseCase;
    @Autowired private CalcFacade calcFacade;
    @Autowired private CommitImportUseCase commitImportUseCase;
    @Autowired private ExportWorkbookUseCase exportWorkbookUseCase;
    @Autowired private StageImportUseCase stageImportUseCase;
    @Autowired private JobAndAuditController jobAndAuditController;
    @Autowired private QueryReportController queryReportController;
    @Autowired private AsyncJobRepository asyncJobRepository;
    @Autowired private AuditLogService auditLogService;
    @Autowired private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanup() {
        UserContext.clear();
    }

    private void login(String username) {
        UserContext.set(authAdapter.loadUserByUsername(username));
    }

    private Long findInstanceGid(Long taskGid, Long dataVersionGid, Long sourceIndexGid, String compId) {
        return jdbcTemplate.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT " +
                "WHERE TASK_GID = ? AND DATA_VERSION_GID = ? AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                Long.class, taskGid, dataVersionGid, sourceIndexGid, compId);
    }

    @Test
    @SuppressWarnings("unchecked")
    void test01_EntityColumnsAlignedZeroLossAndEnumsFromDb() {
        login("admin");

        // 1. 枚举字典统一读库（含 DICT_ASSET_TYPE 及其兼容别名 ASSET_TYPE）
        List<Map<String, Object>> enums = metaController.listEnums().getData();
        assertTrue(enums.stream().anyMatch(e -> "DICT_ASSET_TYPE".equals(e.get("code"))));
        assertTrue(enums.stream().anyMatch(e -> "ASSET_TYPE".equals(e.get("code"))));
        assertTrue(enums.stream().anyMatch(e -> "DICT_SERVICE_TYPE".equals(e.get("code"))));

        // 2. 创建三类实体明细模板并验证全部核心金额/业务列 100% 落库与回读（零静默丢数）
        Map<String, Object> assetTmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "RA_ENTITY_ASSET_01",
                "tmplName", "路线A特殊资产实体测试表",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_ASSET", "blockName", "特殊资产", "tableType", "DETAIL",
                        "storageMode", "ENTITY", "businessType", "SPECIAL_ASSET", "resourceGid", 8002L
                ))
        ));
        Long assetVerGid = ((Number) assetTmpl.get("tmplVersionGid")).longValue();
        templatePublishService.publishDraft(assetVerGid, ((Number) assetTmpl.get("draftRev")).intValue(), "PUB-RA-ASSET");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(
                1001L, "RA-ENT-01", "特殊资产测试资料", "", assetVerGid, List.of("ORG_EAST"), false);
        Long srcIdxGid = ((Number) reg.get("sourceIndexGid")).longValue();
        Long relGid = findInstanceGid(1001L, 2001L, srcIdxGid, "ORG_EAST");

        login("east_filler");
        Map<String, Object> saved = saveBlockUseCase.saveBlockData(relGid, "BLK_ASSET", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of(
                        "ASSET_CODE", "AST-999",
                        "ASSET_NAME", "西气东输测试阀室",
                        "ASSET_TYPE", "STATION",
                        "ACC_ASSE_ORI_VAL", "123456.78",
                        "ACC_NET_VAL", "98765.43",
                        "ACC_ACC_DEP_YEAR", "4567.89",
                        "REMARK", "全列无损测试"
                )))
        ));
        assertTrue(Boolean.TRUE.equals(saved.get("changed")));
        assertEquals(1, ((Number) saved.get("upsertedCount")).intValue());

        Map<String, Object> detail = workspaceQuery.getMaterialDetail(relGid, "BLK_ASSET", "TASK_PERIOD", 1, 20);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) detail.get("data")).get("rows");
        assertEquals(1, rows.size());
        Map<String, Object> vals = (Map<String, Object>) rows.get(0).get("values");
        assertEquals("AST-999", String.valueOf(vals.get("ASSET_CODE")));
        assertEquals(0, DecimalUtils.parse(vals.get("ACC_ASSE_ORI_VAL")).compareTo(DecimalUtils.parse("123456.78")));
        assertEquals(0, DecimalUtils.parse(vals.get("ACC_NET_VAL")).compareTo(DecimalUtils.parse("98765.43")));
        assertEquals(0, DecimalUtils.parse(vals.get("ACC_ACC_DEP_YEAR")).compareTo(DecimalUtils.parse("4567.89")));

        // 3. 验证实体表审计日志已落库（ENTITY_SAVE）
        List<Map<String, Object>> entityLogs = auditLogService.queryLogs(1001L, relGid, "ENTITY_SAVE", null, 20);
        assertFalse(entityLogs.isEmpty());

        // 4. 验证目录外编码/物理列在保存阶段即显式拒绝（CR-012：实体字段必须是目录物理列，杜绝静默丢数）
        login("admin");
        Map<String, Object> badTmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "RA_BAD_ENTITY_COL",
                "tmplName", "错配物理列测试表",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_BAD", "blockName", "错配实体块", "tableType", "DETAIL",
                        "storageMode", "ENTITY", "businessType", "SPECIAL_VOUCHER", "resourceGid", 8003L
                ))
        ));
        Long badVerGid = ((Number) badTmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> badBlocks = (List<Map<String, Object>>) badTmpl.get("blocks");
        List<Map<String, Object>> badFields = new ArrayList<>((List<Map<String, Object>>) badBlocks.get(0).get("fields"));
        badFields.add(Map.of("fieldKey", "FK_GHOST", "fieldCode", "GHOST_AMT", "fieldName", "幽灵列",
                "dataType", "NUMBER", "storagePath", "NON_EXISTENT_COL_XYZ", "visible", true, "editable", true));
        badBlocks.get(0).put("fields", badFields);
        BizException schemaEx = assertThrows(BizException.class,
                () -> templateDraftService.saveDraft(badVerGid, Map.of("blocks", badBlocks)));
        assertEquals("ENTITY_FIELD_UNKNOWN", schemaEx.getCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void test02_T1ImportRetainsKeysCellOverridesDefaultsAnd30Rules() {
        login("admin");
        templateExcelImportService.importT1Templates(true);

        // 检查表 1-1（S03）：保留稳定 fieldKey、节标题 cellConfig、以及 30 条 expressionRules
        Long s03VerGid = jdbcTemplate.queryForObject(
                "SELECT LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = 'COST_0e182f78_S03'", Long.class);
        Map<String, Object> s03 = templateDraftService.getVersionDetail(s03VerGid);
        Map<String, Object> s03Blk = ((List<Map<String, Object>>) s03.get("blocks")).get(0);
        List<Map<String, Object>> s03Fields = (List<Map<String, Object>>) s03Blk.get("fields");
        assertTrue(s03Fields.stream().anyMatch(f -> "COST_0e182f78_S03_MAIN:FIELD:B".equals(f.get("fieldKey"))));

        List<Map<String, Object>> s03Items = (List<Map<String, Object>>) s03Blk.get("items");
        Map<String, Object> secRow6 = s03Items.stream().filter(i -> "ROW_6".equals(i.get("itemCode"))).findFirst().orElseThrow();
        Map<String, Object> row6Cc = (Map<String, Object>) secRow6.get("cellConfig");
        assertTrue(row6Cc.containsKey("COST_0e182f78_S03_MAIN:FIELD:B"));
        assertEquals("FIXED_TEXT", ((Map<String, Object>) row6Cc.get("COST_0e182f78_S03_MAIN:FIELD:B")).get("kind"));

        List<Map<String, Object>> s03Rules = (List<Map<String, Object>>) s03Blk.get("rules");
        assertEquals(30, s03Rules.size());
        // CR-007：利润链 4 行 × 3 个年度，纯下级合计走 CALC，多分项勾稽走 VALIDATE（AT81）
        assertTrue(s03Rules.stream().anyMatch(r -> "BASIC_TOTAL_COST_COST_0e182f78_S03_MAIN:FIELD:B".equals(r.get("ruleKey"))
                && "CALC".equals(r.get("rulePurpose"))));
        assertTrue(s03Rules.stream().anyMatch(r -> "BASIC_TOTAL_PROFIT_COST_0e182f78_S03_MAIN:FIELD:D".equals(r.get("ruleKey"))
                && "CALC".equals(r.get("rulePurpose"))));
        assertTrue(s03Rules.stream().anyMatch(r -> "BASIC_OPERATING_PROFIT_COST_0e182f78_S03_MAIN:FIELD:C".equals(r.get("ruleKey"))
                && "VALIDATE".equals(r.get("rulePurpose"))));
        assertTrue(s03Rules.stream().anyMatch(r -> "BASIC_NET_PROFIT_COST_0e182f78_S03_MAIN:FIELD:C".equals(r.get("ruleKey"))
                && "VALIDATE".equals(r.get("rulePurpose"))));

        // 检查表 4-16（S32）：105 行默认说明文字与只读覆盖保留
        Long s32VerGid = jdbcTemplate.queryForObject(
                "SELECT LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = 'COST_0e182f78_S32'", Long.class);
        Map<String, Object> s32 = templateDraftService.getVersionDetail(s32VerGid);
        Map<String, Object> s32Blk = ((List<Map<String, Object>>) s32.get("blocks")).get(0);
        List<Map<String, Object>> s32Items = (List<Map<String, Object>>) s32Blk.get("items");
        Map<String, Object> loss105 = s32Items.stream().filter(i -> "LOSS_105".equals(i.get("itemCode"))).findFirst().orElseThrow();
        Map<String, Object> cc105 = (Map<String, Object>) loss105.get("cellConfig");
        assertFalse(cc105.isEmpty());

        // 检查表 3-8（S13）：保留 attributes（如 COL_B = 政府无偿投入或移交）
        Long s13VerGid = jdbcTemplate.queryForObject(
                "SELECT LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = 'COST_0e182f78_S13'", Long.class);
        Map<String, Object> s13 = templateDraftService.getVersionDetail(s13VerGid);
        Map<String, Object> s13Blk0 = ((List<Map<String, Object>>) s13.get("blocks")).get(0);
        Map<String, Object> s13Row6 = ((List<Map<String, Object>>) s13Blk0.get("items")).stream()
                .filter(i -> "ROW_6".equals(i.get("itemCode"))).findFirst().orElseThrow();
        Map<String, Object> s13Attrs = (Map<String, Object>) s13Row6.get("attrs");
        assertEquals("政府无偿投入或移交", s13Attrs.get("COL_B"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void test02b_T1BasicInfoProfitChainCalcAndValidate() {
        login("admin");
        templateExcelImportService.importT1Templates(true);
        Long s03VerGid = jdbcTemplate.queryForObject(
                "SELECT LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = 'COST_0e182f78_S03'", Long.class);
        Map<String, Object> s03Blk = ((List<Map<String, Object>>) templateDraftService.getVersionDetail(s03VerGid).get("blocks")).get(0);
        Map<String, String> itemKeyByCode = new HashMap<>();
        for (Map<String, Object> it : (List<Map<String, Object>>) s03Blk.get("items")) {
            itemKeyByCode.put(String.valueOf(it.get("itemCode")), String.valueOf(it.get("itemKey")));
        }
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(
                1001L, "RA-T1-PROFIT", "1-1利润链计算与校验", "", s03VerGid, List.of("ORG_EAST"), false);
        Long rel = findInstanceGid(1001L, 2001L, ((Number) reg.get("sourceIndexGid")).longValue(), "ORG_EAST");
        String blockKey = String.valueOf(s03Blk.get("blockKey"));

        // 1. 计算目标单元格受写保护：营业总成本、利润总额不允许人工直填（AT81）
        login("east_filler");
        BizException calcCellEx = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(rel, blockKey, Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("itemKey", itemKeyByCode.get("ROW_19"), "values", Map.of("COL_B", "501")))
        )));
        assertEquals("FORBIDDEN", calcCellEx.getCode());

        // 2. 只填下级与校验行：营业利润按未填的营业总成本(视为0)应为 859，与填报 359 不一致
        String[][] seed = {
                {"ROW_16", "1000"}, {"ROW_20", "300"}, {"ROW_21", "200"},
                {"ROW_22", "10"}, {"ROW_24", "20"}, {"ROW_25", "30"}, {"ROW_26", "40"}, {"ROW_27", "50"},
                {"ROW_28", "5"}, {"ROW_29", "5"}, {"ROW_30", "0"}, {"ROW_31", "-2"}, {"ROW_32", "-3"},
                {"ROW_33", "4"}, {"ROW_34", "359"}, {"ROW_35", "10"}, {"ROW_36", "9"},
                {"ROW_38", "90"}, {"ROW_39", "270"}
        };
        List<Map<String, Object>> seedRows = new ArrayList<>();
        for (String[] pair : seed) {
            seedRows.add(Map.of("itemKey", itemKeyByCode.get(pair[0]), "values", Map.of("COL_B", pair[1])));
        }
        saveBlockUseCase.saveBlockData(rel, blockKey, Map.of("periodKey", "TASK_PERIOD", "rows", seedRows));

        // 3. 校验：命中营业利润勾稽不一致，其余规则不在本用例断言范围（AT81）
        Map<String, Object> badVal = calcFacade.executeValidate(rel, "TASK_PERIOD");
        List<ValidationIssue> badIssues = (List<ValidationIssue>) badVal.get("issues");
        assertTrue(badIssues.stream().anyMatch(i -> "BASIC_OPERATING_PROFIT_COST_0e182f78_S03_MAIN:FIELD:B".equals(i.getRuleKey())));
        assertEquals(false, badVal.get("passed"));

        // 4. 计算：两条 CALC 写入营业总成本 500、利润总额 360，人工无法直填的合计由系统补出（AT81）
        calculateUseCase.executeCalculate(rel, blockKey, "TASK_PERIOD", null, false, null);
        Map<String, Object> valuesByCode = new HashMap<>();
        for (Map<String, Object> row : (List<Map<String, Object>>) fillDataFacade
                .loadBlockRows(rel, s03Blk, "TASK_PERIOD", 1, 1000).get("rows")) {
            valuesByCode.put(String.valueOf(row.get("itemCode")), ((Map<String, Object>) row.get("values")).get("COL_B"));
        }
        assertEquals(0, DecimalUtils.parse(valuesByCode.get("ROW_19")).compareTo(DecimalUtils.parse("500")));
        assertEquals(0, DecimalUtils.parse(valuesByCode.get("ROW_37")).compareTo(DecimalUtils.parse("360")));

        // 5. 复算后利润链四条规则全部通过
        Map<String, Object> okVal = calcFacade.executeValidate(rel, "TASK_PERIOD");
        List<ValidationIssue> okIssues = (List<ValidationIssue>) okVal.get("issues");
        Set<String> profitRules = Set.of(
                "BASIC_TOTAL_COST_COST_0e182f78_S03_MAIN:FIELD:B",
                "BASIC_OPERATING_PROFIT_COST_0e182f78_S03_MAIN:FIELD:B",
                "BASIC_TOTAL_PROFIT_COST_0e182f78_S03_MAIN:FIELD:B",
                "BASIC_NET_PROFIT_COST_0e182f78_S03_MAIN:FIELD:B");
        assertTrue(okIssues.stream().noneMatch(i -> profitRules.contains(i.getRuleKey())));
    }

    @Test
    @SuppressWarnings("unchecked")
    void test03_A12ModeA_AT65_OptimisticLockCAS_IdempotencyAndAuthGuards() {
        login("admin");
        Map<String, Object> tmpl = createSimpleDimTemplate("RA_A12_TEST");
        Long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(
                1001L, "RA-A12", "A12与安全验收表", "", verGid, List.of("ORG_EAST", "ORG_NORTH"), true);
        Long srcIdxGid = ((Number) reg.get("sourceIndexGid")).longValue();
        Long eastRel = findInstanceGid(1001L, 2001L, srcIdxGid, "ORG_EAST");
        Long northRel = findInstanceGid(1001L, 2001L, srcIdxGid, "ORG_NORTH");

        // 1. AT65：空表直接提报必须被拦截；声明 NO_BUSINESS 后可提报
        login("north_filler");
        assertThrows(BizException.class, () -> approvalUseCase.submit(northRel, "LEGAL", null, "AT65-EMPTY-FAIL"));
        instanceStateUseCase.setBusinessState(northRel, "NO_BUSINESS", null);
        Map<String, Object> nbSub = approvalUseCase.submit(northRel, "LEGAL", null, "AT65-NB-OK");
        assertEquals("LEGAL_AUDIT", nbSub.get("processNode"));

        // 2. 强校验不可被空 BLOCK_STATE_JSON 绕过
        login("east_filler");
        Map<String, Object> saveRes = saveBlockUseCase.saveBlockData(eastRel, "BLK_DIM", Map.of(
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amtA", "100", "amtB", "50")))
        ));
        int rev1 = ((Number) saveRes.get("dataRev")).intValue();

        // 乐观锁 CAS：传入过期 expectedDataRev 抛 REV_CONFLICT
        BizException revEx = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(eastRel, "BLK_DIM", Map.of(
                "expectedDataRev", rev1 - 1,
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amtA", "200")))
        )));
        assertEquals("REV_CONFLICT", revEx.getCode());

        // 开启强校验且尚未校验时提报必须被阻断
        assertThrows(BizException.class, () -> approvalUseCase.submit(eastRel, "LEGAL", rev1, "SUB-NO-VAL"));
        calcFacade.executeValidate(eastRel, "TASK_PERIOD");

        // 提报（法人口径直达 LEGAL_AUDIT） + 幂等重放 + 同 ID 变参拒绝
        approvalUseCase.submit(eastRel, "LEGAL", rev1, "SUB-IDEM-01");
        Map<String, Object> replay = approvalUseCase.submit(eastRel, "LEGAL", rev1, "SUB-IDEM-01");
        assertTrue(Boolean.TRUE.equals(replay.get("idempotent")));
        BizException idemEx = assertThrows(BizException.class,
                () -> approvalUseCase.submit(eastRel, "MANAGEMENT", rev1, "SUB-IDEM-01"));
        assertEquals("IDEMPOTENT_CONFLICT", idemEx.getCode());

        // 三岗互斥：纯复核员 east_reviewer 严禁在 LEGAL_AUDIT 节点越岗代审
        login("east_reviewer");
        BizException auditRoleEx = assertThrows(BizException.class,
                () -> approvalUseCase.review(eastRel, "PASS", "越岗尝试", "LEGAL_AUDIT", "REV-ILLEGAL-ROLE"));
        assertEquals("FORBIDDEN", auditRoleEx.getCode());

        // 正常推进至 COMPLETED（办结）
        login("east_filler");
        approvalUseCase.review(eastRel, "PASS", "法人审核通过", "LEGAL_AUDIT", "REV-E-L1");
        login("east_reviewer");
        approvalUseCase.review(eastRel, "PASS", "法人复核办结", "LEGAL_REVIEW", "REV-E-L2");
        assertTrue(approvalFacade.evaluateQualification(eastRel).qualified());

        // 3. A12 模式 A 验证：整版本冻结 + 单表解冻（纯物理锁）绝不改变 COMPLETED 与取数资格
        login("admin");
        dataVersionUseCase.setVersionFreeze(2001L, true);
        try {
            // 冻结只读态执行 validate 不写库
            Map<String, Object> roVal = calcFacade.executeValidate(eastRel, "TASK_PERIOD");
            assertEquals(false, roVal.get("persisted"));

            // 单表解冻（纯物理锁）：审批节点仍为 COMPLETED、仍然严格只读、取数资格完好
            Map<String, Object> unfreezeRes = instanceStateUseCase.setSingleFreeze(eastRel, false);
            assertEquals("COMPLETED", unfreezeRes.get("processNode"));
            assertTrue(approvalFacade.evaluateQualification(eastRel).qualified());
            assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(eastRel, "BLK_DIM", Map.of(
                    "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amtA", "999")))
            )));

            // 已办结重开：缺少原因拦截
            assertThrows(BizException.class, () -> reopenMaterialUseCase.reopenCompleted(eastRel, "  "));

            // 已办结重开（带原因）：立即退回 DRAFT、旧轮次 INVALIDATED、取数资格失效、且整版本冻结下自动带 FREEZE_OVERRIDE=1 可改数
            Map<String, Object> reopenRes = reopenMaterialUseCase.reopenCompleted(eastRel, "资产原值口径核减需重报");
            assertEquals("DRAFT", reopenRes.get("processNode"));
            assertEquals(true, reopenRes.get("freezeOverride"));
            assertFalse(approvalFacade.evaluateQualification(eastRel).qualified());

            List<Map<String, Object>> hist = approvalUseCase.listApprovalHistory(eastRel);
            assertTrue(hist.stream().anyMatch(h -> "REOPEN_RESET".equals(h.get("actionType"))));

            // 重开后即使整版本仍冻结，本表也可正常修改保存
            Map<String, Object> editAfterReopen = saveBlockUseCase.saveBlockData(eastRel, "BLK_DIM", Map.of(
                    "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amtA", "180")))
            ));
            assertTrue(Boolean.TRUE.equals(editAfterReopen.get("changed")));
        } finally {
            dataVersionUseCase.setVersionFreeze(2001L, false);
        }

        // 4. 模块内越权隔离验证：华北账号无法查询总部 query-reports/search，也无法偷看华东审批历史
        login("north_filler");
        BizException queryIdor = assertThrows(BizException.class, () -> queryReportController.searchQueryReport(
                new QueryReportController.SearchRequest("IF_MID_TRUST_REVENUE", Map.of("compCode", "1000"), null, null, null, null)));
        assertEquals("FORBIDDEN", queryIdor.getCode());

        BizException histIdor = assertThrows(BizException.class, () -> approvalUseCase.listApprovalHistory(eastRel));
        assertEquals("FORBIDDEN", histIdor.getCode());

        BizException auditIdor = assertThrows(BizException.class, () -> auditLogService.queryLogs(1001L, eastRel, null, null, 20));
        assertEquals("FORBIDDEN", auditIdor.getCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void test04_ExcelSyncKeysCrossUnitGuardAndServerPaginationPageNum() throws Exception {
        login("admin");
        Map<String, Object> dtlTmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "RA_DTL_SYNC_PAGE",
                "tmplName", "路线A明细同步与真分页表",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_DTL", "blockName", "合同明细", "tableType", "DETAIL", "storageMode", "DTL_JSON"
                ))
        ));
        Long verGid = ((Number) dtlTmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) dtlTmpl.get("blocks");
        blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_NO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "editable", true, "exportable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amount", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true, "exportable", true),
                Map.of("fieldKey", "FK_RMK", "fieldCode", "secretRemark", "fieldName", "内部备注", "dataType", "TEXT", "visible", true, "editable", true, "exportable", false)
        ));
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-RA-DTL");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(
                1001L, "RA-DTL-01", "明细同步与分页资料", "", verGid, List.of("ORG_EAST", "ORG_NORTH"), false);
        Long srcIdxGid = ((Number) reg.get("sourceIndexGid")).longValue();
        Long eastRel = findInstanceGid(1001L, 2001L, srcIdxGid, "ORG_EAST");
        Long northRel = findInstanceGid(1001L, 2001L, srcIdxGid, "ORG_NORTH");

        // 1. 华东写入 3 条明细（含未导出列 secretRemark）
        login("east_filler");
        saveBlockUseCase.saveBlockData(eastRel, "BLK_DTL", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(
                        Map.of("values", Map.of("contractNo", "HT-01", "amount", "100", "secretRemark", "保留备注A")),
                        Map.of("values", Map.of("contractNo", "HT-02", "amount", "200", "secretRemark", "将被删行")),
                        Map.of("values", Map.of("contractNo", "HT-03", "amount", "300", "secretRemark", "保留备注C"))
                )
        ));

        // 2. 导出本块标准回导文件（并验证整表导出禁止回导），修改：HT-01 改金额为 150、删除 HT-02、新增 HT-04（金额 400）
        byte[] wholeExported = exportWorkbookUseCase.exportMaterial(eastRel, "TASK_PERIOD", "STANDARD", null, java.util.List.of(), Map.of(), false, false);
        assertThrows(BizException.class,
                () -> stageImportUseCase.previewImport(eastRel, wholeExported, "SYNC_KEYS", List.of("contractNo"), "BLK_DTL", null));
        byte[] exported = exportWorkbookUseCase.exportMaterial(eastRel, "TASK_PERIOD", "STANDARD", "BLK_DTL", java.util.List.of(), Map.of(), true, false);
        byte[] modifiedBytes;
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(exported));
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            Sheet sheet = wb.getSheetAt(0);
            int ht01Row = -1, ht02Row = -1, ht03Row = -1;
            for (int r = 0; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null || row.getCell(0) == null) continue;
                String c0 = row.getCell(0).getStringCellValue();
                if ("HT-01".equals(c0)) ht01Row = r;
                if ("HT-02".equals(c0)) ht02Row = r;
                if ("HT-03".equals(c0)) ht03Row = r;
            }
            assertTrue(ht01Row > 0 && ht02Row > 0 && ht03Row > 0);
            // 修改 HT-01 金额为 150
            sheet.getRow(ht01Row).getCell(1).setCellValue(150);
            // 清空 HT-02 模拟删除
            sheet.getRow(ht02Row).getCell(0).setBlank();
            sheet.getRow(ht02Row).getCell(1).setBlank();
            // 末行下方新增 HT-04
            Row newRow = sheet.createRow(ht03Row + 1);
            newRow.createCell(0).setCellValue("HT-04");
            newRow.createCell(1).setCellValue(400);
            wb.write(bos);
            modifiedBytes = bos.toByteArray();
        }

        // 3. 跨单位拦截：华北尝试导入华东导出的本块标准 Excel 必须拒绝
        login("north_filler");
        BizException crossUnitEx = assertThrows(BizException.class,
                () -> stageImportUseCase.previewImport(northRel, modifiedBytes, "SYNC_KEYS", List.of("contractNo"), "BLK_DTL", null));
        assertEquals("CONTEXT_MISMATCH", crossUnitEx.getCode());

        // 4. 华东按 contractNo 主键执行 SYNC_KEYS 预检并提交
        login("east_filler");
        Map<String, Object> prev = stageImportUseCase.previewImport(eastRel, modifiedBytes, "SYNC_KEYS", List.of("contractNo"), "BLK_DTL", null);
        assertEquals(1, ((Number) prev.get("insertCount")).intValue());
        assertEquals(2, ((Number) prev.get("updateCount")).intValue());
        assertEquals(1, ((Number) prev.get("deleteCount")).intValue());

        commitImportUseCase.commitImport(((Number) prev.get("execGid")).longValue());
        Map<String, Object> afterSync = workspaceQuery.getMaterialDetail(eastRel, "BLK_DTL", "TASK_PERIOD", 1, 50);
        List<Map<String, Object>> syncedRows = (List<Map<String, Object>>) ((Map<String, Object>) afterSync.get("data")).get("rows");
        assertEquals(3, syncedRows.size());
        Map<String, Map<String, Object>> byNo = new HashMap<>();
        for (Map<String, Object> r : syncedRows) {
            Map<String, Object> v = (Map<String, Object>) r.get("values");
            byNo.put(String.valueOf(v.get("contractNo")), v);
        }
        assertFalse(byNo.containsKey("HT-02")); // 确认已删除
        assertEquals("150", String.valueOf(byNo.get("HT-01").get("amount")));
        assertEquals("保留备注A", byNo.get("HT-01").get("secretRemark")); // 未导出备注列原值完整保留
        assertEquals("400", String.valueOf(byNo.get("HT-04").get("amount")));

        // 5. 服务端真分页（pageNum / pageSize）验证：向华北写入 125 条明细，消除 100 行截断
        login("north_filler");
        List<Map<String, Object>> bulk125 = new ArrayList<>();
        for (int i = 1; i <= 125; i++) {
            bulk125.add(Map.of("values", Map.of("contractNo", String.format("NB-%03d", i), "amount", String.valueOf(i * 10))));
        }
        saveBlockUseCase.saveBlockData(northRel, "BLK_DTL", Map.of("periodKey", "TASK_PERIOD", "rows", bulk125));

        Map<String, Object> p1 = materialController.getMaterial(northRel, "BLK_DTL", "TASK_PERIOD", 1, null, 50, null).getData().fields();
        Map<String, Object> p1Data = (Map<String, Object>) p1.get("data");
        assertEquals(125, ((Number) p1Data.get("total")).intValue());
        assertEquals(1, ((Number) p1Data.get("pageNum")).intValue());
        assertEquals(50, ((List<?>) p1Data.get("rows")).size());

        Map<String, Object> p3 = materialController.getMaterial(northRel, "BLK_DTL", "TASK_PERIOD", 3, null, 50, null).getData().fields();
        Map<String, Object> p3Data = (Map<String, Object>) p3.get("data");
        assertEquals(125, ((Number) p3Data.get("total")).intValue());
        assertEquals(3, ((Number) p3Data.get("pageNum")).intValue());
        assertEquals(25, ((List<?>) p3Data.get("rows")).size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void test05_InBlockDagTopoOrderAndCircularDetection() {
        login("admin");
        Map<String, Object> tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "RA_DAG_CALC",
                "tmplName", "块内公式拓扑测试表",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "BLK_DAG", "blockName", "主块", "tableType", "DIMENSION", "storageMode", "DIM_JSON"))
        ));
        Long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmpl.get("blocks");
        blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_IC", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_IN", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_A", "fieldCode", "a", "fieldName", "A", "dataType", "NUMBER", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_B", "fieldCode", "b", "fieldName", "B", "dataType", "NUMBER", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_C", "fieldCode", "c", "fieldName", "C", "dataType", "NUMBER", "visible", true, "editable", false)
        ));
        blocks.get(0).put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "测试项")));
        // 故意逆序：规则1（c = b * 2）排在规则2（b = a + 10）之前
        blocks.get(0).put("rules", List.of(
                Map.of("ruleKey", "R_C", "ruleName", "先定义C依赖B", "rulePurpose", "CALC",
                        "target", Map.of("itemKey", "*", "fieldKey", "FK_C", "fieldCode", "c"),
                        "expression", Map.of("type", "EXPR_TEXT", "text", "b * 2", "sources", List.of(
                                Map.of("alias", "b", "sourceKind", "CURRENT_RECORD", "fieldKey", "FK_B", "fieldCode", "b")
                        )),
                        "aggPhase", "RECALCULATE", "config", Map.of()),
                Map.of("ruleKey", "R_B", "ruleName", "后定义B依赖A", "rulePurpose", "CALC",
                        "target", Map.of("itemKey", "*", "fieldKey", "FK_B", "fieldCode", "b"),
                        "expression", Map.of("type", "EXPR_TEXT", "text", "a + 10", "sources", List.of(
                                Map.of("alias", "a", "sourceKind", "CURRENT_RECORD", "fieldKey", "FK_A", "fieldCode", "a")
                        )),
                        "aggPhase", "RECALCULATE", "config", Map.of())
        ));
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-RA-DAG");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(
                1001L, "RA-DAG-01", "DAG测试资料", "", verGid, List.of("ORG_EAST"), false);
        Long relGid = findInstanceGid(1001L, 2001L, ((Number) reg.get("sourceIndexGid")).longValue(), "ORG_EAST");

        login("east_filler");
        saveBlockUseCase.saveBlockData(relGid, "BLK_DAG", Map.of("rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("a", "5")))));
        calculateUseCase.executeCalculate(relGid, "BLK_DAG", "TASK_PERIOD", null, false, null);

        Map<String, Object> detail = workspaceQuery.getMaterialDetail(relGid, "BLK_DAG", "TASK_PERIOD", 1, 20);
        Map<String, Object> row0Vals = (Map<String, Object>) ((List<Map<String, Object>>) ((Map<String, Object>) detail.get("data")).get("rows")).get(0).get("values");
        assertEquals("15", String.valueOf(row0Vals.get("b"))); // 5 + 10 = 15
        assertEquals("30", String.valueOf(row0Vals.get("c"))); // 15 * 2 = 30
    }

    @Test
    @SuppressWarnings("unchecked")
    void test06_CrossEnvTemplateBundleExportImportNoChangeSkipsDraft() throws Exception {
        login("admin");

        // 1. 验证 docs/templates/标准模板配置包示例.json 可直接预检、导入草稿并发布
        Path samplePath = Path.of("../docs/templates/标准模板配置包示例.json");
        assertTrue(Files.exists(samplePath), "标准模板配置包示例文件必须存在");
        Map<String, Object> sampleBundle = JsonCodec.parseMap(Files.readString(samplePath));

        Map<String, Object> pre1 = templateBundleService.previewConfigBundleImport(sampleBundle, 1001L);
        assertEquals(true, pre1.get("canImport"));
        assertEquals(2, ((Number) pre1.get("createdTemplateCount")).intValue());

        Map<String, Object> imp1 = templateBundleService.importConfigBundleToDraft(sampleBundle, 1001L);
        assertEquals(2, ((Number) imp1.get("createdTemplateCount")).intValue());
        List<Map<String, Object>> imp1Items = (List<Map<String, Object>>) imp1.get("items");

        // 发布这两张刚导入的模板（确认导入后不自动发布，手动发布后即可用）
        List<Long> exportedTmplGids = new ArrayList<>();
        for (Map<String, Object> item : imp1Items) {
            Long draftVerGid = ((Number) item.get("draftVersionGid")).longValue();
            Map<String, Object> vDet = templateDraftService.getVersionDetail(draftVerGid);
            assertEquals("DRAFT", vDet.get("versionState"));
            templatePublishService.publishDraft(draftVerGid, ((Number) vDet.get("draftRev")).intValue(), "PUB-SAMPLE-" + item.get("tmplCode"));
            exportedTmplGids.add(((Number) item.get("tmplGid")).longValue());
        }

        // 2. 一键批量导出这两张已发布模板（检查去环境物理 ID，仅保留 resourceCode）
        Map<String, Object> exportedBundle = templateBundleService.exportConfigBundle(exportedTmplGids, null, "PREFER_PUBLISHED");
        assertEquals(BundlePlanner.CONFIG_BUNDLE_FORMAT, exportedBundle.get("schemaFormat"));
        assertEquals(2, ((Number) exportedBundle.get("templateCount")).intValue());
        String exportedJson = JsonCodec.toJson(exportedBundle);
        assertTrue(exportedJson.contains("ENTITY_SPEC_ASSET"));
        assertTrue(exportedJson.contains("IF_MID_TRUST_REVENUE"));

        // 3. 原样导入回同环境 -> 无变动必须全部跳过且绝不生成草稿
        Map<String, Object> noChangeImp = templateBundleService.importConfigBundleToDraft(exportedBundle, 1001L);
        assertEquals(2, ((Number) noChangeImp.get("skippedNoChangeCount")).intValue());
        assertEquals(0, ((Number) noChangeImp.get("createdDraftCount")).intValue());
        for (Long gid : exportedTmplGids) {
            Integer draftCnt = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID = ? AND VERSION_STATE = 'DRAFT'",
                    Integer.class, gid);
            assertEquals(0, draftCnt, "无变动导入不得生成任何新草稿");
        }

        // 4. 修改配置包中第 1 张模板名称与字段名、保持第 2 张不变 -> 仅第 1 张派生新草稿，第 2 张仍跳过
        Map<String, Object> modifiedBundle = JsonCodec.parseMap(exportedJson);
        List<Map<String, Object>> tmplList = (List<Map<String, Object>>) modifiedBundle.get("templates");
        tmplList.get(0).put("tmplName", "标准模板配置示范表（生产V2修订）");

        Map<String, Object> diffImp = templateBundleService.importConfigBundleToDraft(modifiedBundle, 1001L);
        assertEquals(1, ((Number) diffImp.get("createdDraftCount")).intValue());
        assertEquals(1, ((Number) diffImp.get("skippedNoChangeCount")).intValue());

        // 5. 再次重复导入同一份修改包 -> 命中已有草稿指纹一致，跳过不重复写入
        Map<String, Object> repeatImp = templateBundleService.importConfigBundleToDraft(modifiedBundle, 1001L);
        assertEquals(2, ((Number) repeatImp.get("skippedNoChangeCount")).intValue());
        assertEquals(0, ((Number) repeatImp.get("updatedDraftCount")).intValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void test07_StandardExcelTemplateDownloadValidateRejectEntityAndCreateDrafts() throws Exception {
        login("admin");

        // 1. 生成标准 4-Sheet 导入模板，并在数据区插入整行空行以验证空行容错
        byte[] stdTemplateBytes = templateExcelImportService.generateStandardTemplateWorkbook();
        byte[] withBlankRowsBytes;
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(stdTemplateBytes));
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            assertNotNull(wb.getSheet(TemplateExcelImportService.SHEET_README));
            assertNotNull(wb.getSheet(TemplateExcelImportService.SHEET_BLOCKS));
            assertNotNull(wb.getSheet(TemplateExcelImportService.SHEET_FIELDS));
            assertNotNull(wb.getSheet(TemplateExcelImportService.SHEET_ITEMS));
            // 在每个数据页末尾上方故意插入空白行
            wb.getSheet(TemplateExcelImportService.SHEET_BLOCKS).createRow(6);
            wb.getSheet(TemplateExcelImportService.SHEET_FIELDS).createRow(20);
            wb.getSheet(TemplateExcelImportService.SHEET_ITEMS).createRow(10);
            wb.write(bos);
            withBlankRowsBytes = bos.toByteArray();
        }

        // 2. 预检标准模板：应校验通过并解析出 3 张模板（DIMENSION + DETAIL_JSON + QUERY）
        Map<String, Object> preview = templateExcelImportService.previewExcel("报表模板标准导入模板.xlsx", withBlankRowsBytes);
        assertTrue(Boolean.TRUE.equals(preview.get("valid")), "标准模板预检应通过: " + preview.get("errors"));
        assertEquals(3, ((Number) preview.get("templateCount")).intValue());
        List<Map<String, Object>> parsedTemplates = (List<Map<String, Object>>) preview.get("templates");

        // 校验维度表解析结果含 SECTION 分节只读 cellConfig 和多级表头
        Map<String, Object> dimTmpl = parsedTemplates.stream().filter(t -> "STD_DIM_DEMO".equals(t.get("tmplCode"))).findFirst().orElseThrow();
        Map<String, Object> dimBlk = ((List<Map<String, Object>>) dimTmpl.get("blocks")).get(0);
        assertEquals("DIMENSION", dimBlk.get("tableType"));
        assertEquals("DIM_JSON", dimBlk.get("storageMode"));
        List<Map<String, Object>> dimItems = (List<Map<String, Object>>) dimBlk.get("items");
        assertEquals(3, dimItems.size());
        assertEquals("SECTION", dimItems.get(0).get("rowType"));
        assertFalse(((Map<String, Object>) dimItems.get(0).get("cellConfig")).isEmpty());

        // 校验公共明细表 & 查询表
        Map<String, Object> dtlTmpl = parsedTemplates.stream().filter(t -> "STD_DTL_DEMO".equals(t.get("tmplCode"))).findFirst().orElseThrow();
        Map<String, Object> dtlBlk = ((List<Map<String, Object>>) dtlTmpl.get("blocks")).get(0);
        assertEquals("DETAIL", dtlBlk.get("tableType"));
        assertEquals("DTL_JSON", dtlBlk.get("storageMode"));

        Map<String, Object> qryTmpl = parsedTemplates.stream().filter(t -> "STD_QRY_DEMO".equals(t.get("tmplCode"))).findFirst().orElseThrow();
        Map<String, Object> qryBlk = ((List<Map<String, Object>>) qryTmpl.get("blocks")).get(0);
        assertEquals("QUERY", qryBlk.get("tableType"));
        assertEquals("QUERY_ONLY", qryBlk.get("storageMode"));

        // 3. 批量创建 3 张草稿并验证全部可通过 checkDraft 并成功发布
        Map<String, Object> created = templateExcelImportService.createTemplatesFromPreview(Map.of(
                "templates", parsedTemplates
        ));
        assertEquals(3, ((Number) created.get("createdCount")).intValue());
        for (Map<String, Object> t : (List<Map<String, Object>>) created.get("created")) {
            Long verGid = ((Number) t.get("tmplVersionGid")).longValue();
            Map<String, Object> verDet = templateDraftService.getVersionDetail(verGid);
            assertEquals("DRAFT", verDet.get("versionState"));
            templatePublishService.publishDraft(verGid, ((Number) verDet.get("draftRev")).intValue(), "PUB-STD-" + t.get("tmplCode"));
        }

        // 4. 强拦截测试 A：上传非标准自由表样 Excel -> 必须校验失败并提示下载标准模板
        byte[] freeStyleBytes;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("随意报表");
            s.createRow(0).createCell(0).setCellValue("项目名称");
            wb.write(bos);
            freeStyleBytes = bos.toByteArray();
        }
        Map<String, Object> freeRes = templateExcelImportService.previewExcel("自由表样.xlsx", freeStyleBytes);
        assertFalse(Boolean.TRUE.equals(freeRes.get("valid")));
        assertTrue(((List<Map<String, Object>>) freeRes.get("errors")).stream()
                .anyMatch(e -> String.valueOf(e.get("message")).contains("下载标准 Excel 导入模板")));

        // 5. 强拦截测试 B：在标准模板中尝试填写实体明细表（ENTITY） -> 必须明确拒绝并引导至新建模板引用实体字段
        byte[] entityAttemptBytes;
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(stdTemplateBytes));
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            Sheet blkSheet = wb.getSheet(TemplateExcelImportService.SHEET_BLOCKS);
            Row r = blkSheet.createRow(4);
            r.createCell(0).setCellValue("STD_ENT_TRY");
            r.createCell(1).setCellValue("误导实体明细表");
            r.createCell(2).setCellValue("COMMON");
            r.createCell(3).setCellValue("BLK_ENT");
            r.createCell(4).setCellValue("实体明细块");
            r.createCell(5).setCellValue("ENTITY");
            wb.write(bos);
            entityAttemptBytes = bos.toByteArray();
        }
        Map<String, Object> entRes = templateExcelImportService.previewExcel("实体明细拦截测试.xlsx", entityAttemptBytes);
        assertFalse(Boolean.TRUE.equals(entRes.get("valid")));
        assertTrue(((List<Map<String, Object>>) entRes.get("errors")).stream()
                .anyMatch(e -> String.valueOf(e.get("message")).contains("实体明细表") && String.valueOf(e.get("message")).contains("引用内部字段")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void test08_Batch1P0HardeningVerification() {
        login("admin");

        // 1. 构造含 SECTION 分节只读行 + 纵向同列求和公式 + ENUM/DATE 字段的维度模板
        Map<String, Object> tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "B1_HARDEN_DIM",
                "tmplName", "批次1漏洞回归维度表",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "BLK_DIM", "blockName", "主表", "tableType", "DIMENSION", "storageMode", "DIM_JSON"))
        ));
        Long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmpl.get("blocks");
        Map<String, Object> blk = blocks.get(0);
        blk.put("fields", List.of(
                Map.of("fieldKey", "FK_IC", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_IN", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true, "required", true),
                Map.of("fieldKey", "FK_DOUBLE", "fieldCode", "dblAmt", "fieldName", "双倍金额", "dataType", "NUMBER", "visible", true, "editable", true, "required", false),
                Map.of("fieldKey", "FK_CAT", "fieldCode", "assetType", "fieldName", "资产类别", "dataType", "ENUM", "enumCode", "DICT_ASSET_TYPE", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_DT", "fieldCode", "bizDate", "fieldName", "业务日期", "dataType", "DATE", "visible", true, "editable", true)
        ));
        blk.put("items", List.of(
                Map.of("itemKey", "IK_SEC", "itemCode", "SEC_1", "itemName", "一、分节只读标题",
                        "cellConfig", Map.of("FK_AMT", Map.of("kind", "FIXED_TEXT", "dataType", "TEXT", "readonly", true, "defaultValue", ""))),
                Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "明细项1"),
                Map.of("itemKey", "IK_2", "itemCode", "02", "itemName", "明细项2"),
                Map.of("itemKey", "IK_TOTAL", "itemCode", "99", "itemName", "合计")
        ));
        // 规则1：同列纵向求和 IK_TOTAL.amt = SUM(IK_1, IK_2)（此前会误报 CIRCULAR_DEPENDENCY）
        // 规则2：每行 dblAmt = amt * 2
        blk.put("rules", List.of(
                Map.of(
                        "ruleKey", "R_SUM", "ruleName", "同列纵向合计", "rulePurpose", "CALC",
                        "target", Map.of("fieldKey", "FK_AMT", "fieldCode", "amt", "itemKey", "IK_TOTAL"),
                        "expression", Map.of(
                                "type", "EXPR_TEXT", "text", "subSum",
                                "sources", List.of(Map.of(
                                        "alias", "subSum", "sourceKind", "RECORD_SET", "aggFunc", "SUM",
                                        "fieldCode", "amt", "itemKeys", List.of("IK_1", "IK_2")
                                ))
                        )
                ),
                Map.of(
                        "ruleKey", "R_DBL", "ruleName", "行内乘2", "rulePurpose", "CALC",
                        "target", Map.of("fieldKey", "FK_DOUBLE", "fieldCode", "dblAmt", "itemKey", "*"),
                        "expression", Map.of("type", "EXPR_TEXT", "text", "amt * 2", "sources", List.of())
                )
        ));
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-B1-HARDEN");

        Map<String, Object> reg = bindingUseCase.registerNewMaterial(
                1001L, "B1-M01", "批次1漏洞回归资料", "", verGid, List.of("ORG_EAST", "ORG_NORTH"), true);
        Long srcIdxGid = ((Number) reg.get("sourceIndexGid")).longValue();
        Long eastRel = findInstanceGid(1001L, 2001L, srcIdxGid, "ORG_EAST");

        // 2. 服务端校验：非法 ENUM / 非法 DATE / 篡改只读分节格均必须被拦截
        login("east_filler");
        BizException badEnum = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(eastRel, "BLK_DIM", Map.of(
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amt", "10", "assetType", "INVALID_ENUM_VAL")))
        )));
        assertEquals("TYPE_CONSTRAINT", badEnum.getCode());

        BizException badDate = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(eastRel, "BLK_DIM", Map.of(
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amt", "10", "bizDate", "2025-13-45")))
        )));
        assertEquals("TYPE_CONSTRAINT", badDate.getCode());

        BizException readonlyAttempt = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(eastRel, "BLK_DIM", Map.of(
                "rows", List.of(Map.of("itemKey", "IK_SEC", "values", Map.of("amt", "999")))
        )));
        assertEquals("READONLY_CELL", readonlyAttempt.getCode());

        // 3. 合法填报 + 纵向求和公式计算（不抛循环依赖）+ SECTION 分节行跳过必填不死锁
        saveBlockUseCase.saveBlockData(eastRel, "BLK_DIM", Map.of(
                "rows", List.of(
                        Map.of("itemKey", "IK_1", "values", Map.of("amt", "100", "assetType", "PIPELINE", "bizDate", "2025-05-01")),
                        Map.of("itemKey", "IK_2", "values", Map.of("amt", "250", "assetType", "STATION", "bizDate", "2025-06"))
                )
        ));
        Map<String, Object> calcRes = calculateUseCase.executeCalculate(eastRel, "BLK_DIM", "TASK_PERIOD", null, false, null);
        assertEquals(2, ((Number) calcRes.get("evaluatedRules")).intValue());

        Map<String, Object> afterCalc = workspaceQuery.getMaterialDetail(eastRel, "BLK_DIM", "TASK_PERIOD", 1, 50);
        List<Map<String, Object>> calcRows = (List<Map<String, Object>>) ((Map<String, Object>) afterCalc.get("data")).get("rows");
        Map<String, Object> totalRow = calcRows.stream().filter(r -> "IK_TOTAL".equals(r.get("itemKey"))).findFirst().orElseThrow();
        Map<String, Object> totalVals = (Map<String, Object>) totalRow.get("values");
        assertEquals(0, new java.math.BigDecimal("350").compareTo(new java.math.BigDecimal(String.valueOf(totalVals.get("amt")))));
        assertEquals(0, new java.math.BigDecimal("700").compareTo(new java.math.BigDecimal(String.valueOf(totalVals.get("dblAmt")))));

        Map<String, Object> valRes = calcFacade.executeValidate(eastRel, "TASK_PERIOD");
        assertTrue(Boolean.TRUE.equals(valRes.get("passed")), "SECTION只读分节行不应导致必填死锁: " + valRes.get("issues"));

        // 4. 异步作业组织越权隔离：华东创建的作业，华北账号禁止查看
        Long eastJobGid = asyncJobRepository.create(1001L, eastRel, "IMPORT_TEST", 10, Map.of("note", "east"), UserContext.require()).jobGid();
        login("north_filler");
        BizException jobIdor = assertThrows(BizException.class, () -> jobAndAuditController.getJob(eastJobGid));
        assertEquals("FORBIDDEN", jobIdor.getCode());
        List<Map<String, Object>> northJobs = jobAndAuditController.listJobs(1001L).getData();
        assertTrue(northJobs.stream().noneMatch(j -> eastJobGid.equals(j.get("jobGid"))));

        // 5. 未绑定查询接口的 QUERY 模板发布前检查必须拦截
        login("admin");
        Map<String, Object> bareQry = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "B1_BARE_QUERY",
                "tmplName", "未绑接口查询表",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "BLK_Q", "blockName", "查询块", "tableType", "QUERY", "storageMode", "QUERY_ONLY"))
        ));
        Long bareQryVer = ((Number) bareQry.get("tmplVersionGid")).longValue();
        List<ValidationIssue> qryIssues = templateDraftService.checkDraft(bareQryVer);
        assertTrue(qryIssues.stream().anyMatch(i -> "MISSING_QUERY_INTERFACE".equals(i.getCode())));
    }

    @Test
    @SuppressWarnings("unchecked")
    void test09_Batch2PerformanceAndEquivalence() throws Exception {
        login("admin");
        Set<String> indexes = new HashSet<>(jdbcTemplate.queryForList(
                "SELECT INDEX_NAME FROM INFORMATION_SCHEMA.INDEXES WHERE INDEX_SCHEMA = 'PUBLIC'", String.class));
        assertTrue(indexes.containsAll(List.of("IDX_RPT_BINDING_TMPL_VER", "IDX_REL_UNIT_DATA_VER",
                "IDX_RPT_APPR_ACT_ROUND_TYPE", "IDX_RPT_EXEC_REL_KIND_TIME", "IDX_RPT_CHG_LOG_ACTED_AT")));

        long countBefore = templateController.count().getData().count();
        Map<String, Object> published = createSimpleDimTemplate("RA_BATCH2_PERF");
        long tmplGid = ((Number) published.get("tmplGid")).longValue();
        long version = ((Number) published.get("tmplVersionGid")).longValue();
        bindingUseCase.registerNewMaterial(1001L, "RA-B2", "批查验收", "", version, List.of("ORG_EAST"), false);
        assertEquals(countBefore + 1, templateController.count().getData().count());
        List<Map<String, Object>> templates = templateCatalogService.listTemplates(null, null, null, null);
        Map<String, Object> summary = templates.stream().filter(t -> t.get("tmplGid").equals(tmplGid)).findFirst().orElseThrow();
        assertEquals(false, summary.get("queryOnly"));
        assertEquals(1, summary.get("blockCount"));
        assertEquals(1, summary.get("boundTaskCount"));

        Map<String, Object> block = ((List<Map<String, Object>>) templateDraftService.getVersionDetail(version).get("blocks")).get(0);
        ((List<Map<String, Object>>) block.get("fields")).get(0).put("fieldName", "调用方改名");
        block.put("blockName", "调用方改块");
        Map<String, Object> reread = ((List<Map<String, Object>>) templateDraftService.getVersionDetail(version).get("blocks")).get(0);
        assertEquals("主表", reread.get("blockName"));
        assertNotEquals("调用方改名", ((List<Map<String, Object>>) reread.get("fields")).get(0).get("fieldName"));
        Map<String, Object> draft = templateDraftService.createDraftFromPublished(tmplGid, version);
        long draftVersion = ((Number) draft.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> draftBlocks = (List<Map<String, Object>>) draft.get("blocks");
        draftBlocks.get(0).put("blockName", "修改后草稿");
        templateDraftService.saveDraft(draftVersion, Map.of("blocks", draftBlocks));
        assertEquals("修改后草稿", ((List<Map<String, Object>>) templateDraftService.getVersionDetail(draftVersion).get("blocks")).get(0).get("blockName"));
        List<Map<String, Object>> drafts = (List<Map<String, Object>>) templateCatalogService.getPublishOverview().get("drafts");
        Map<String, Object> overview = drafts.stream().filter(d -> d.get("tmplVersionGid").equals(draftVersion)).findFirst().orElseThrow();
        assertEquals(1, overview.get("blockCount"));
        assertEquals(4, overview.get("fieldCount"));

        List<Map<String, Object>> bindings = bindingUseCase.listTaskBindings(1001L);
        Map<String, Object> binding = bindings.stream().filter(b -> "RA-B2".equals(b.get("costMonitorId"))).findFirst().orElseThrow();
        assertEquals(false, binding.get("queryOnly"));
        assertEquals(1, binding.get("blockCount"));
        assertEquals(List.of("主表"), binding.get("blockNames"));
        assertEquals(List.of("ORG_EAST"), binding.get("scopeCompIds"));
        List<Map<String, Object>> materials = (List<Map<String, Object>>) workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_EAST")).get("items");
        Map<String, Object> ordinary = materials.stream().filter(m -> "RA-B2".equals(m.get("costMonitorId"))).findFirst().orElseThrow();
        assertEquals(false, ordinary.get("queryOnly"));
        assertEquals(1, ordinary.get("blockCount"));
        assertEquals(false, ordinary.get("hasFetchPlan"));
        assertEquals(false, ordinary.get("qualified"));
        assertEquals("未提报", ordinary.get("qualificationReason"));
        Map<String, Object> query = materials.stream().filter(m -> "Q-01".equals(m.get("costMonitorId"))).findFirst().orElseThrow();
        assertEquals(true, query.get("queryOnly"));
        assertEquals(false, query.get("qualified"));
        long relGid = ((Number) query.get("relUnitGid")).longValue();
        Map<String, Object> page = queryReportService.executeMaterialQuery(relGid, null, null, Map.of(), 1, 1);
        assertFalse(page.containsKey("allMatchedRows"));
        assertEquals(3, ((Number) page.get("total")).intValue());
        assertEquals(1, ((List<?>) page.get("rows")).size());
        Map<String, Object> full = queryReportService.executeMaterialQuery(relGid, null, null, Map.of(), 1, 1, true);
        List<Map<String, Object>> all = (List<Map<String, Object>>) full.get("allMatchedRows");
        assertEquals(3, all.size());
        assertEquals(1, ((List<?>) full.get("rows")).size());
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(
                exportWorkbookUseCase.exportQueryReport(relGid, null, null, Map.of(), 1, 1)))) {
            Set<String> exported = new HashSet<>();
            for (Row row : workbook.getSheetAt(0)) {
                for (Cell cell : row) exported.add(cell.toString());
            }
            for (Map<String, Object> row : all) {
                assertTrue(exported.contains(((Map<?, ?>) row.get("values")).get("contractNo")));
            }
        }
        List<Long> tooMany = java.util.stream.LongStream.rangeClosed(1, 51).boxed().toList();
        BizException limit = assertThrows(BizException.class, () -> exportWorkbookUseCase.exportMergedPresentation(tooMany, "TASK_PERIOD"));
        assertEquals("LIMIT_EXCEEDED", limit.getCode());
    }

    @Test
    void test10_Batch3LatestRejectFeedbackInMaterialDetail() {
        login("admin");
        Map<String, Object> published = createSimpleDimTemplate("RA_BATCH3_REJECT");
        long version = ((Number) published.get("tmplVersionGid")).longValue();
        Map<String, Object> binding = bindingUseCase.registerNewMaterial(
                1001L, "RA-B3", "华东折旧费用表", "", version, List.of("ORG_EAST"), false);
        long instance = findInstanceGid(1001L, 2001L, ((Number) binding.get("sourceIndexGid")).longValue(), "ORG_EAST");

        login("east_filler");
        saveBlockUseCase.saveBlockData(instance, "BLK_DIM", Map.of(
                "rows", List.of(Map.of("itemKey", "IK_1", "values", Map.of("amtA", "100")))));
        assertEquals("MGMT_AUDIT", approvalUseCase.submit(instance, "MANAGEMENT", null, "B3-SUB-1").get("processNode"));
        login("admin");
        String comment = "请核实折旧费用口径";
        assertEquals("MGMT_FILL", approvalUseCase.review(instance, "RETURN", comment, "MGMT_AUDIT", "B3-RET").get("processNode"));

        login("east_filler");
        Map<String, Object> detail = workspaceQuery.getMaterialDetail(instance, "BLK_DIM", "TASK_PERIOD", 1, 20);
        Map<?, ?> feedback = assertInstanceOf(Map.class, detail.get("latestReject"));
        assertEquals(comment, feedback.get("comment"));
        assertEquals("admin", feedback.get("actor"));
        assertEquals("MGMT_AUDIT", feedback.get("fromNode"));
        assertEquals("MGMT_FILL", feedback.get("toNode"));
        assertNotNull(feedback.get("actedAt"));

        assertEquals("MGMT_AUDIT", approvalUseCase.submit(instance, "MANAGEMENT", null, "B3-SUB-2").get("processNode"));
        detail = workspaceQuery.getMaterialDetail(instance, "BLK_DIM", "TASK_PERIOD", 1, 20);
        assertTrue(detail.containsKey("latestReject"));
        assertNull(detail.get("latestReject"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> createSimpleDimTemplate(String code) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code,
                "tmplName", "测试维度模板_" + code,
                "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "BLK_DIM", "blockName", "主表", "tableType", "DIMENSION", "storageMode", "DIM_JSON"))
        ));
        Long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) created.get("blocks");
        blocks.get(0).put("fields", List.of(
                Map.of("fieldKey", "FK_IC", "fieldCode", "itemCode", "fieldName", "编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_IN", "fieldCode", "itemName", "fieldName", "名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false),
                Map.of("fieldKey", "FK_A", "fieldCode", "amtA", "fieldName", "金额A", "dataType", "NUMBER", "visible", true, "editable", true, "required", true),
                Map.of("fieldKey", "FK_B", "fieldCode", "amtB", "fieldName", "金额B", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        blocks.get(0).put("items", List.of(Map.of("itemKey", "IK_1", "itemCode", "01", "itemName", "测试指标")));
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        return templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
    }
}
