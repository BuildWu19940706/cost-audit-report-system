package com.pipeline.report;

import com.pipeline.report.adapter.port.ExternalFetchPort;
import com.pipeline.report.adapter.port.FetchPageResponse;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.adapter.port.OrgNode;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.kernel.snapshot.PageSnapshotStore;
import com.pipeline.report.module.excel.application.ExportWorkbookUseCase;
import com.pipeline.report.module.fetch.application.FetchPreviewUseCase;
import com.pipeline.report.module.query.application.QueryReportService;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import com.pipeline.report.module.query.web.QueryReportController;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.shared.api.ValidationIssue;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-026 中台多单位联合分页、筛选下推、行级单位映射、权限与查询导出专项验收测试：
 * 覆盖 AT98、AT100、AT101、AT102、AT103、AT104、AT106。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr026_query_joint;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.main.allow-bean-definition-overriding=true",
        "report.query.csv-max-rows=1500"
})
@ActiveProfiles("local")
@Transactional
class Cr026QueryJointPaginationTest {

    record RecordedCall(String resourceCode, Map<String, Object> params, int pageNo, int pageSize) {}

    @TestConfiguration
    static class StubFetchConfig {
        @Bean
        @Primary
        RecordingFetchAdapter recordingFetchAdapter() {
            return new RecordingFetchAdapter();
        }
    }

    static class RecordingFetchAdapter implements ExternalFetchPort {
        final List<RecordedCall> calls = new ArrayList<>();
        volatile Function<RecordedCall, FetchPageResponse> handler;

        void reset(Function<RecordedCall, FetchPageResponse> nextHandler) {
            calls.clear();
            this.handler = nextHandler;
        }

        @Override
        public FetchPageResponse fetchPage(String resourceCode, Map<String, Object> params, int pageNo, int pageSize) {
            RecordedCall call = new RecordedCall(resourceCode, params == null ? Map.of() : new LinkedHashMap<>(params), pageNo, pageSize);
            calls.add(call);
            if (handler != null) {
                return handler.apply(call);
            }
            return FetchPageResponse.builder()
                    .success(true).pageNo(pageNo).totalPages(1).totalCount(0).hasMore(false)
                    .expectedFields(List.of("compCode", "compName", "contractNo")).rows(List.of()).build();
        }
    }

    @Autowired private RecordingFetchAdapter adapter;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MenuAuthPort users;
    @Autowired private OrgPort orgPort;
    @Autowired private TemplateCatalogService catalogService;
    @Autowired private TemplateDraftService draftService;
    @Autowired private TemplatePublishService publishService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private QueryReportService queryReportService;
    @Autowired private QueryReportController queryReportController;
    @Autowired private ExportWorkbookUseCase exportWorkbookUseCase;
    @Autowired private FetchPreviewUseCase fetchPreviewUseCase;
    @Autowired private PageSnapshotStore pageSnapshotStore;

    @AfterEach
    void tearDown() {
        UserContext.clear();
        adapter.reset(null);
        pageSnapshotStore.clearAllForTest();
    }

    private void login(String username) {
        UserContext.set(users.loadUserByUsername(username));
    }

    // =========================================================================
    // AT100: 选择 10 家单位直跳第 50 页（总条数 120,000），中台只调用 1 次！
    // =========================================================================
    @Test
    @SuppressWarnings("unchecked")
    void at100_tenOrgsJumpToPage50CallsAdapterExactlyOnceWithAllTenCompCodesAndOver100kTotal() {
        login("admin");
        // 向 SYS_MOCK_ORG 补充到至少 10 家受管辖下级单位（当前事务结束自动回滚）
        List<String> tenCompIds = new ArrayList<>();
        List<String> expectedCodes = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            String cid = "ORG_TEN_" + i;
            String code = "200" + i;
            jdbc.update("""
                    INSERT INTO SYS_MOCK_ORG (COMP_ID, COMP_CODE, COMP_NAME, PARENT_COMP_ID, ORG_LEVEL, ORG_PATH, FINANCE_ORG_CODE, SORT_NO, IS_ENABLED)
                    VALUES (?, ?, ?, 'ORG_HQ', 2, ?, ?, ?, 1)
                    """, cid, code, "十单位测试分公司" + i, "/ORG_HQ/" + cid, code, 100 + i);
            jdbc.update("""
                    INSERT INTO OOS_PC_AUDIT_TASK_SCOPE (TASK_SCOPE_GID, TASK_GID, SOURCE_COMP_ID, IS_PUBLISH, IS_LOCKED, IS_DELETE)
                    VALUES (?, 1001, ?, 1, 0, 0)
                    """, 99000L + i, cid);
            tenCompIds.add(cid);
            expectedCodes.add(code);
        }

        long qVer = catalogService.ensureDefaultQueryTemplate();
        bindingUseCase.registerNewMaterial(1001L, "Q-AT100", "十单位联合分页查询", "", qVer, tenCompIds, false);
        long relGid = findRel("Q-AT100", tenCompIds.get(0));

        adapter.reset(call -> {
            List<Map<String, Object>> pageRows = new ArrayList<>();
            for (int r = 0; r < call.pageSize(); r++) {
                String cc = expectedCodes.get(r % expectedCodes.size());
                pageRows.add(Map.of(
                        "compCode", cc,
                        "compName", "十单位测试分公司" + ((r % 10) + 1),
                        "contractNo", "HT-P" + call.pageNo() + "-" + r,
                        "customerName", "客户" + r,
                        "serviceType", "管线代维",
                        "revenueAmt", "100.00",
                        "taxRate", "0.06",
                        "remark", "第50页"
                ));
            }
            return FetchPageResponse.builder()
                    .success(true)
                    .pageNo(call.pageNo())
                    .totalPages(6000)
                    .totalCount(120_000)
                    .hasMore(true)
                    .rows(pageRows)
                    .build();
        });

        Map<String, Object> res = queryReportService.executeMaterialQuery(relGid, "BLK_QRY", tenCompIds, Map.of(), 50, 20);
        // 核心断言：中台接口仅被调用 1 次！
        assertEquals(1, adapter.calls.size(), "选择 10 家单位直跳第 50 页时，中台接口必须只调用 1 次");
        RecordedCall c = adapter.calls.get(0);
        assertEquals("IF_MID_TRUST_REVENUE_QUERY", c.resourceCode());
        assertEquals(50, c.pageNo());
        assertEquals(20, c.pageSize());
        assertEquals(expectedCodes, c.params().get("compCodes"));
        assertEquals(120_000, ((Number) res.get("total")).intValue());
        assertEquals(20, ((List<?>) res.get("rows")).size());

        // 单选时仍传长度为 1 的数组，且支持越界空页
        adapter.reset(call -> FetchPageResponse.builder()
                .success(true).pageNo(call.pageNo()).totalPages(1).totalCount(5).hasMore(false).rows(List.of()).build());
        Map<String, Object> outOfRange = queryReportService.executeMaterialQuery(relGid, "BLK_QRY", List.of(tenCompIds.get(0)), Map.of(), 99, 20);
        assertEquals(1, adapter.calls.size());
        assertEquals(List.of("2001"), adapter.calls.get(0).params().get("compCodes"));
        assertEquals(Boolean.TRUE, outOfRange.get("outOfRange"));
        assertEquals(5, ((Number) outOfRange.get("total")).intValue());
    }

    // =========================================================================
    // AT98 & AT101: 业务单位映射到第3列位置一致、无编报单位附加列、组合 EQ/LIKE/RANGE/IN 筛选下推、NONE 忽略
    // =========================================================================
    @Test
    @SuppressWarnings("unchecked")
    void at98_at101_unitColumnMappedAt3rdPositionNoAutoAppendedOrgAndFilterPushdown() throws Exception {
        login("admin");
        Map<String, Object> qBlock = new LinkedHashMap<>();
        qBlock.put("blockKey", "BLK_Q3");
        qBlock.put("blockName", "单位在第3列查询");
        qBlock.put("tableType", "QUERY");
        qBlock.put("storageMode", "QUERY_ONLY");
        qBlock.put("reportInfo", Map.of("title", "自定义列序查询", "unitInfo", "单位：万元",
                "exportOptions", Map.of("showRowNo", false)));
        qBlock.put("queryConfig", Map.of("pagination", true, "multiple", true,
                "pageSizes", List.of(20, 50), "defaultPageSize", 20,
                "fixedParams", List.of(Map.of("paramKey", "year", "label", "年度", "value", "2025"))));
        qBlock.put("queryInterface", Map.of(
                "resourceCode", "IF_MID_TRUST_REVENUE_QUERY",
                "paramMappings", List.of(Map.of("paramName", "compCodes", "sourceType", "CTX_ORGS", "fieldCode", "")),
                "resultMappings", List.of(
                        Map.of("sourceField", "contractNo", "targetField", "contractNo"),
                        Map.of("sourceField", "revenueAmt", "targetField", "revenueAmt"),
                        Map.of("sourceField", "compName", "targetField", "bizOrgName"),
                        Map.of("sourceField", "serviceType", "targetField", "serviceType"),
                        Map.of("sourceField", "customerName", "targetField", "customerName"),
                        Map.of("sourceField", "remark", "targetField", "remark")
                )));
        qBlock.put("fields", List.of(
                Map.of("fieldKey", "F1", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "exportable", true, "queryable", true, "queryMode", "LIKE"),
                Map.of("fieldKey", "F2", "fieldCode", "revenueAmt", "fieldName", "收入金额", "dataType", "NUMBER", "visible", true, "exportable", true, "queryable", true, "queryMode", "RANGE"),
                Map.of("fieldKey", "F3", "fieldCode", "bizOrgName", "fieldName", "所属业务单位", "dataType", "TEXT", "visible", true, "exportable", true, "queryable", false),
                Map.of("fieldKey", "F4", "fieldCode", "serviceType", "fieldName", "服务类型", "dataType", "ENUM", "enumCode", "SERVICE_TYPE", "visible", true, "exportable", true, "queryable", true, "queryMode", "IN"),
                Map.of("fieldKey", "F5", "fieldCode", "customerName", "fieldName", "客户名称", "dataType", "TEXT", "visible", true, "exportable", true, "queryable", true, "queryMode", "EQ"),
                Map.of("fieldKey", "F6", "fieldCode", "remark", "fieldName", "不筛选备注", "dataType", "TEXT", "visible", true, "exportable", true, "queryable", true, "queryMode", "NONE")
        ));

        Map<String, Object> created = catalogService.createTemplate(Map.of(
                "tmplCode", "CR026_Q3", "tmplName", "AT98与AT101查询表", "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = draftService.saveDraft(verGid, Map.of(
                "expectedDraftRev", created.get("draftRev"), "blocks", List.of(qBlock)));
        publishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-Q3");
        bindingUseCase.registerNewMaterial(1001L, "Q-AT98", "AT98查询资料", "", verGid, List.of("ORG_EAST", "ORG_NORTH"), false);
        long eastRel = findRel("Q-AT98", "ORG_EAST");

        // 两单位交叉返回相同合同号与零金额记录；总命中 135 条
        adapter.reset(call -> FetchPageResponse.builder()
                .success(true).pageNo(call.pageNo()).totalPages(7).totalCount(135).hasMore(call.pageNo() < 7)
                .rows(List.of(
                        Map.of("compCode", "1001", "compName", "华东管道分公司", "contractNo", "HT-SAME", "revenueAmt", "0", "serviceType", "管线代维", "customerName", "燃气A", "remark", "忽略"),
                        Map.of("compCode", "1002", "compName", "华北管道分公司", "contractNo", "HT-SAME", "revenueAmt", "150", "serviceType", "站场巡检", "customerName", "燃气A", "remark", "忽略")
                )).build());

        Map<String, Object> filters = Map.of(
                "contractNo", "HT",
                "revenueAmt_min", "0",
                "revenueAmt_max", "500",
                "serviceType", "管线代维,站场巡检",
                "customerName", "燃气A",
                "remark", "不应下推"
        );
        Map<String, Object> page = queryReportService.executeMaterialQuery(
                eastRel, "BLK_Q3", List.of("ORG_EAST", "ORG_NORTH"), filters, 1, 20);
        assertEquals(135, ((Number) page.get("total")).intValue());
        assertEquals(1, adapter.calls.size());

        // 验证 EQ/LIKE/RANGE/IN 均已下推且 NONE 未下推
        List<Map<String, Object>> pushed = (List<Map<String, Object>>) adapter.calls.get(0).params().get("filters");
        assertEquals(4, pushed.size(), "EQ/LIKE/RANGE/IN 4 个条件下推，NONE 忽略");
        assertTrue(pushed.stream().noneMatch(c -> "remark".equals(c.get("field"))));

        assertThrows(BizException.class, () -> queryReportService.exportQueryCsvToTempFile(eastRel, "BLK_Q3",
                List.of("ORG_EAST", "ORG_NORTH"), Map.of(), "CURRENT_PAGE", 1, 20, (String) page.get("pageSnapshotId")));
        assertEquals(1, adapter.calls.size(), "快照条件不符必须拒绝，不得重查");
        var data = queryReportService.loadQueryExportData(eastRel, "BLK_Q3", List.of("ORG_EAST", "ORG_NORTH"),
                filters, "CURRENT_PAGE", 1, 20, (String) page.get("pageSnapshotId"));
        assertThrows(UnsupportedOperationException.class, () -> data.block().clear());
        assertThrows(UnsupportedOperationException.class, () -> ((Map<?, ?>) data.rows().get(0).get("values")).clear());

        // 验证普通 CSV 与普通 Excel：无“编报单位/填报单位”附加列，且第 3 列（索引 2）为“所属业务单位”
        Path csvPath = queryReportService.exportQueryCsvToTempFile(
                eastRel, "BLK_Q3", List.of("ORG_EAST", "ORG_NORTH"), filters, "CURRENT_PAGE", 1, 20, (String) page.get("pageSnapshotId"));
        String csv = Files.readString(csvPath, StandardCharsets.UTF_8).substring(1);
        Files.deleteIfExists(csvPath);
        String[] lines = csv.split("\r\n");
        assertEquals("合同号,收入金额,所属业务单位,服务类型,客户名称,不筛选备注", lines[0]);
        assertFalse(lines[0].contains("编报单位") || lines[0].contains("填报单位"));
        assertTrue(lines[1].startsWith("HT-SAME,0,华东管道分公司,"));
        assertTrue(lines[2].startsWith("HT-SAME,150,华北管道分公司,"));

        byte[] xlsx = exportWorkbookUseCase.exportQueryReport(
                eastRel, "BLK_Q3", List.of("ORG_EAST", "ORG_NORTH"), filters, "CURRENT_PAGE", 1, 20, (String) page.get("pageSnapshotId"));
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter();
            Row header = sheet.getRow(2);
            assertEquals("合同号", fmt.formatCellValue(header.getCell(0)));
            assertEquals("收入金额", fmt.formatCellValue(header.getCell(1)));
            assertEquals("所属业务单位", fmt.formatCellValue(header.getCell(2)));
        }

        // 单位列未映射或隐藏时给出 WARNING 且允许发布（AT98）
        Map<String, Object> noOrgBlock = new LinkedHashMap<>(qBlock);
        noOrgBlock.put("fields", List.of(
                Map.of("fieldKey", "F1", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "exportable", true)
        ));
        Map<String, Object> c2 = catalogService.createTemplate(Map.of("tmplCode", "CR026_Q_NO_ORG", "tmplName", "无单位列查询", "scopeType", "COMMON"));
        long v2 = ((Number) c2.get("tmplVersionGid")).longValue();
        Map<String, Object> s2 = draftService.saveDraft(v2, Map.of("expectedDraftRev", c2.get("draftRev"), "blocks", List.of(noOrgBlock)));
        List<ValidationIssue> warnIssues = draftService.checkDraft(v2);
        assertTrue(warnIssues.stream().anyMatch(i -> "QUERY_MISSING_VISIBLE_ORG_FIELD".equals(i.getCode()) && "WARNING".equals(i.getSeverity())));
        assertDoesNotThrow(() -> publishService.publishDraft(v2, ((Number) s2.get("draftRev")).intValue(), "PUB-Q-NO-ORG"));
    }

    // =========================================================================
    // AT102: 查询权限校验（调用前拒越权、拒覆盖范围、响应越界或缺标识整次失败）+ 资源 8202 隔离回归
    // =========================================================================
    @Test
    void at102_queryAuthPreCallAndPostCallRowValidationAndLegacy8202Isolation() {
        login("admin");
        long qVer = catalogService.ensureDefaultQueryTemplate();
        bindingUseCase.registerNewMaterial(1001L, "Q-AT102", "AT102权限查询", "", qVer, List.of("ORG_EAST", "ORG_NORTH"), false);
        long eastRel = findRel("Q-AT102", "ORG_EAST");

        // 1. 华东用户混入华北单位：调用前拒绝，中台零调用
        login("east_filler");
        adapter.reset(call -> { throw new AssertionError("越权请求不应触发中台调用"); });
        BizException unauthEx = assertThrows(BizException.class, () ->
                queryReportService.executeMaterialQuery(eastRel, "BLK_QRY", List.of("ORG_EAST", "ORG_NORTH"), Map.of(), 1, 20));
        assertEquals("FORBIDDEN", unauthEx.getCode());
        assertEquals(0, adapter.calls.size());

        // 2. 筛选条件试图覆盖 compCodes 控制参数：调用前拒绝
        login("admin");
        BizException overrideEx = assertThrows(BizException.class, () ->
                queryReportService.executeMaterialQuery(eastRel, "BLK_QRY", List.of("ORG_EAST"),
                        Map.of("compCodes", "9999"), 1, 20));
        assertEquals("FORBIDDEN", overrideEx.getCode());
        assertEquals(0, adapter.calls.size());

        // 3. 中台响应混入越权单位记录 -> 整次失败（FORBIDDEN）
        adapter.reset(call -> FetchPageResponse.builder()
                .success(true).pageNo(1).totalPages(1).totalCount(1).hasMore(false)
                .rows(List.of(Map.of("compCode", "9999_ROGUE", "compName", "越权单位", "contractNo", "HT-1"))).build());
        BizException rogueEx = assertThrows(BizException.class, () ->
                queryReportService.executeMaterialQuery(eastRel, "BLK_QRY", List.of("ORG_EAST"), Map.of(), 1, 20));
        assertEquals("FORBIDDEN", rogueEx.getCode());

        // 4. 中台响应缺少行级单位授权标识 -> 整次失败（FORBIDDEN）
        adapter.reset(call -> FetchPageResponse.builder()
                .success(true).pageNo(1).totalPages(1).totalCount(1).hasMore(false)
                .rows(List.of(Map.of("compName", "缺编码单位", "contractNo", "HT-1"))).build());
        BizException missingIdEx = assertThrows(BizException.class, () ->
                queryReportService.executeMaterialQuery(eastRel, "BLK_QRY", List.of("ORG_EAST"), Map.of(), 1, 20));
        assertEquals("FORBIDDEN", missingIdEx.getCode());

        // 5. 直查 /query-reports/search 混入越权 compCodes 数组 -> 调用前拒绝
        login("east_filler");
        adapter.reset(call -> { throw new AssertionError("越权直查不应调用中台"); });
        BizException searchEx = assertThrows(BizException.class, () ->
                queryReportController.searchQueryReport(new QueryReportController.SearchRequest(
                        "IF_MID_TRUST_REVENUE_QUERY", Map.of("compCodes", List.of("1001", "1002")), 1, null, null, 20)));
        assertEquals("FORBIDDEN", searchEx.getCode());
        assertEquals(0, adapter.calls.size());

        // 6. 旧查询配置（绑定 8202 或 pagination=false）发布预检阻断
        login("admin");
        Map<String, Object> badQueryBlock = new LinkedHashMap<>();
        badQueryBlock.put("blockKey", "BLK_OLD_Q");
        badQueryBlock.put("blockName", "旧查询块");
        badQueryBlock.put("tableType", "QUERY");
        badQueryBlock.put("storageMode", "QUERY_ONLY");
        badQueryBlock.put("queryConfig", Map.of("pagination", false, "multiple", true));
        badQueryBlock.put("queryInterface", Map.of("resourceCode", "IF_MID_TRUST_REVENUE",
                "paramMappings", List.of(Map.of("paramName", "compCode", "sourceType", "CTX_ORG", "fieldCode", ""))));
        badQueryBlock.put("fields", List.of(Map.of("fieldKey", "F1", "fieldCode", "contractNo", "fieldName", "合同", "dataType", "TEXT")));
        Map<String, Object> oldC = catalogService.createTemplate(Map.of("tmplCode", "CR026_OLD_Q", "tmplName", "旧查询", "scopeType", "COMMON"));
        long oldV = ((Number) oldC.get("tmplVersionGid")).longValue();
        draftService.saveDraft(oldV, Map.of("expectedDraftRev", oldC.get("draftRev"), "blocks", List.of(badQueryBlock)));
        List<ValidationIssue> badIssues = draftService.checkDraft(oldV);
        assertTrue(badIssues.stream().anyMatch(i -> "QUERY_PAGINATION_REQUIRED".equals(i.getCode())));
        assertTrue(badIssues.stream().anyMatch(i -> "QUERY_RESOURCE_NO_MULTI_ORG".equals(i.getCode())));
        assertTrue(badIssues.stream().anyMatch(i -> "QUERY_MISSING_CTX_ORGS_MAPPING".equals(i.getCode())));

        // 7. 旧资源 8202 (IF_MID_TRUST_REVENUE) 在填报取数中仍正常使用（零破坏）
        Long r8202 = jdbc.queryForObject("SELECT RESOURCE_GID FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_CODE = 'IF_MID_TRUST_REVENUE' AND RESOURCE_KIND = 'FETCH_API' AND IS_ENABLED = 1", Long.class);
        assertEquals(8202L, r8202);
    }

    // =========================================================================
    // AT103 & AT106 (Query): 1250 条分批(500)拉取 3 次；断页/总数变化中止；当前页快照 100->200 保持 100
    // =========================================================================
    @Test
    void at103_at106_queryBatchExport3CallsDriftAbortsAndCurrentPageSnapshotImmutable() throws Exception {
        login("admin");
        long qVer = catalogService.ensureDefaultQueryTemplate();
        bindingUseCase.registerNewMaterial(1001L, "Q-AT103", "AT103分批导出", "", qVer, List.of("ORG_EAST", "ORG_NORTH"), false);
        long eastRel = findRel("Q-AT103", "ORG_EAST");

        // 1. 1250 条每批 500 条精确拉取 3 次（500 + 500 + 250）
        adapter.reset(call -> {
            int total = 1250;
            int from = (call.pageNo() - 1) * call.pageSize();
            int to = Math.min(from + call.pageSize(), total);
            List<Map<String, Object>> rows = new ArrayList<>();
            for (int i = from; i < to; i++) {
                rows.add(Map.of("compCode", "1001", "compName", "华东管道分公司",
                        "contractNo", "HT-" + (i + 1), "customerName", "客户", "serviceType", "管线代维",
                        "revenueAmt", "100", "taxRate", "0.06", "remark", ""));
            }
            return FetchPageResponse.builder()
                    .success(true).pageNo(call.pageNo()).totalPages(3).totalCount(total)
                    .hasMore(call.pageNo() < 3).rows(rows).build();
        });
        Path batchCsv = queryReportService.exportQueryCsvToTempFile(eastRel, "BLK_QRY", List.of("ORG_EAST"), Map.of(), "ALL", 1, 20, null);
        String content = Files.readString(batchCsv, StandardCharsets.UTF_8).substring(1);
        Files.deleteIfExists(batchCsv);
        assertEquals(3, adapter.calls.size(), "1250 条按每批 500 条必须精确拉取 3 次");
        assertEquals(1251, content.split("\r\n").length, "1 行表头 + 1250 行数据");

        byte[] generic = exportWorkbookUseCase.exportBlockNormal(eastRel, "BLK_QRY", "CSV", "ALL",
                "TASK_PERIOD", List.of("ORG_EAST"), Map.of(), 1, 20, null);
        assertEquals(content, new String(generic, StandardCharsets.UTF_8).substring(1));
        assertEquals(6, adapter.calls.size());

        // 2. 总数漂移（第 1 批 1250，第 2 批变 1251）中止导出
        AtomicInteger seq = new AtomicInteger();
        adapter.reset(call -> {
            int n = seq.incrementAndGet();
            List<Map<String, Object>> rows = new ArrayList<>();
            for (int i = 0; i < 500; i++) {
                rows.add(Map.of("compCode", "1001", "compName", "华东管道分公司", "contractNo", "HT-" + i));
            }
            return FetchPageResponse.builder()
                    .success(true).pageNo(call.pageNo()).totalPages(3).totalCount(n == 1 ? 1250 : 1251)
                    .hasMore(true).rows(rows).build();
        });
        BizException driftEx = assertThrows(BizException.class, () ->
                queryReportService.exportQueryCsvToTempFile(eastRel, "BLK_QRY", List.of("ORG_EAST"), Map.of(), "ALL", 1, 20, null));
        assertEquals("DATA_CHANGED", driftEx.getCode());

        // 3. 当前页快照一致性：先加载金额 100，中台随后改为 200，不刷新导出当前页 Excel & CSV 仍为 100
        String[] liveAmount = {"100"};
        adapter.reset(call -> FetchPageResponse.builder()
                .success(true).pageNo(1).totalPages(1).totalCount(1).hasMore(false)
                .rows(List.of(Map.of("compCode", "1001", "compName", "华东管道分公司",
                        "contractNo", "HT-SNAP", "customerName", "客户A", "serviceType", "管线代维",
                        "revenueAmt", liveAmount[0], "taxRate", "0.06", "remark", ""))).build());
        Map<String, Object> loaded = queryReportService.executeMaterialQuery(eastRel, "BLK_QRY", List.of("ORG_EAST"), Map.of(), 1, 20);
        String snapId = (String) loaded.get("pageSnapshotId");
        liveAmount[0] = "200"; // 源端已改为 200
        adapter.calls.clear();

        Path snapCsv = queryReportService.exportQueryCsvToTempFile(eastRel, "BLK_QRY", List.of("ORG_EAST"), Map.of(), "CURRENT_PAGE", 1, 20, snapId);
        String snapCsvText = Files.readString(snapCsv, StandardCharsets.UTF_8);
        Files.deleteIfExists(snapCsv);
        assertEquals(0, adapter.calls.size(), "导出当前页不得重新调用中台");
        assertTrue(snapCsvText.contains(",100,") && !snapCsvText.contains(",200,"), "当前页 CSV 应保持 100");

        byte[] snapXlsx = exportWorkbookUseCase.exportQueryReport(eastRel, "BLK_QRY", List.of("ORG_EAST"), Map.of(), "CURRENT_PAGE", 1, 20, snapId);
        assertEquals(0, adapter.calls.size(), "导出当前页 Excel 不得重新调用中台");
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(snapXlsx))) {
            Sheet sheet = wb.getSheetAt(0);
            // col 0: compName, col 1: contractNo, col 2: customerName, col 3: serviceType, col 4: revenueAmt
            assertEquals(100.0, sheet.getRow(3).getCell(4).getNumericCellValue());
        }

        // 4. 超过契约 maxOrgCount 上限时调用前明确报错，禁止拆分请求伪造全局分页（§4.5）
        jdbc.update("""
                UPDATE OOS_PC_RPT_RESOURCE
                SET CONTRACT_JSON = REPLACE(CONTRACT_JSON, '"maxOrgCount":200', '"maxOrgCount":1,"rowUniqueKeyField":"rowId"')
                WHERE RESOURCE_CODE = 'IF_MID_TRUST_REVENUE_QUERY'
                """);
        adapter.calls.clear();
        BizException maxOrgEx = assertThrows(BizException.class, () ->
                queryReportService.executeMaterialQuery(eastRel, "BLK_QRY", List.of("ORG_EAST", "ORG_NORTH"), Map.of(), 1, 20));
        assertEquals("VALIDATION_ERROR", maxOrgEx.getCode());
        assertEquals(0, adapter.calls.size(), "超过单位上限必须在调用中台前拒绝");

        // 5. 声明稳定唯一行标识 rowUniqueKeyField 时，跨页重复行立即中止导出（§5.8）
        adapter.reset(call -> {
            List<Map<String, Object>> rows = new ArrayList<>();
            for (int i = 0; i < 500; i++) {
                // 第 2 页重复返回第 1 页的 rowId="DUP-1"
                String rid = (call.pageNo() == 2 && i == 0) ? "DUP-1" : ("P" + call.pageNo() + "-" + i);
                if (call.pageNo() == 1 && i == 0) rid = "DUP-1";
                rows.add(Map.of("rowId", rid, "compCode", "1001", "compName", "华东管道分公司", "contractNo", "HT-" + i));
            }
            return FetchPageResponse.builder()
                    .success(true).pageNo(call.pageNo()).totalPages(2).totalCount(1000)
                    .hasMore(call.pageNo() < 2).rows(rows).build();
        });
        BizException dupEx = assertThrows(BizException.class, () ->
                queryReportService.exportQueryCsvToTempFile(eastRel, "BLK_QRY", List.of("ORG_EAST"), Map.of(), "ALL", 1, 20, null));
        assertEquals("FETCH_FAILED", dupEx.getCode());
        assertTrue(dupEx.getMessage().contains("DUP-1"));

        adapter.reset(call -> FetchPageResponse.builder().success(true).pageNo(1).totalPages(1).totalCount(1)
                .hasMore(false).rows(List.of(Map.of("compCode", "1001", "contractNo", "HT-1"))).build());
        var missing = assertThrows(BizException.class, () -> exportWorkbookUseCase.exportBlockNormal(
                eastRel, "BLK_QRY", "CSV", "ALL", "TASK_PERIOD", List.of("ORG_EAST"), Map.of(), 1, 20, null));
        assertEquals("FETCH_FAILED", missing.getCode());
        assertTrue(missing.getMessage().contains("缺少契约声明的唯一行标识"));
    }

    @Test
    void at98_101_invalidMappingAndMissingUnitMappingAreReportedSeparately() {
        login("admin");
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "Q");
        block.put("blockName", "错误映射");
        block.put("tableType", "QUERY");
        block.put("storageMode", "QUERY_ONLY");
        block.put("queryConfig", Map.of("pagination", true, "pageSizes", List.of(20, 1000), "defaultPageSize", 20));
        block.put("queryInterface", Map.of("resourceCode", "IF_MID_TRUST_REVENUE_QUERY",
                "paramMappings", List.of(Map.of("paramName", "filters", "sourceType", "CTX_ORGS")),
                "resultMappings", List.of(Map.of("sourceField", "contractNo", "targetField", "contractNo"))));
        block.put("fields", List.of(
                Map.of("fieldKey", "F1", "fieldCode", "contractNo", "fieldName", "合同", "dataType", "TEXT"),
                Map.of("fieldKey", "F2", "fieldCode", "compName", "fieldName", "单位", "dataType", "TEXT", "visible", true)));
        var created = catalogService.createTemplate(Map.of("tmplCode", "CR026_WARN", "tmplName", "预检", "scopeType", "COMMON"));
        long id = ((Number) created.get("tmplVersionGid")).longValue();
        draftService.saveDraft(id, Map.of("expectedDraftRev", created.get("draftRev"), "blocks", List.of(block)));
        var issues = draftService.checkDraft(id);
        assertTrue(issues.stream().anyMatch(i -> "QUERY_MISSING_CTX_ORGS_MAPPING".equals(i.getCode())));
        assertTrue(issues.stream().anyMatch(i -> "INVALID_PAGE_SIZE".equals(i.getCode())));
        assertTrue(issues.stream().anyMatch(i -> "QUERY_MISSING_VISIBLE_ORG_FIELD".equals(i.getCode())
                && "WARNING".equals(i.getSeverity())));
    }

    private long registerEastQuery(String id) {
        login("admin");
        long ver = catalogService.ensureDefaultQueryTemplate();
        bindingUseCase.registerNewMaterial(1001L, id, "仅华东查询", "", ver, List.of("ORG_EAST"), false);
        return findRel(id, "ORG_EAST");
    }

    @Test
    void at102_rejectsUnassignedSiblingAndMismatchedTemplateContextBeforeFetch() {
        long rel = registerEastQuery("Q-SCOPE");
        long ver = catalogService.ensureDefaultQueryTemplate();
        adapter.reset(c -> { throw new AssertionError("拒绝请求不得调用中台"); });
        assertThrows(BizException.class, () -> queryReportService.executeMaterialQuery(
                rel, "BLK_QRY", List.of("ORG_NORTH"), Map.of(), 1, 20));
        assertThrows(BizException.class, () -> queryReportService.exportQueryCsvToTempFile(
                rel, "BLK_QRY", List.of("ORG_NORTH"), Map.of()));
        assertThrows(BizException.class, () -> queryReportService.executeTemplateQuery(
                ver, 1001L, 99999L, List.of("ORG_EAST"), Map.of(), 1, 20, false));
        assertTrue(adapter.calls.isEmpty());
        adapter.reset(c -> FetchPageResponse.builder().success(true).pageNo(1).rows(List.of()).build());
        queryReportService.executeTemplateQuery(ver, 1001L, 2001L, List.of("ORG_EAST"), Map.of(), 1, 20, false);
        assertEquals(1, adapter.calls.size());
    }

    @Test
    void at100_templateHttpQueryNeverCollectsAllRowsAndUsesActualPageSize() throws Exception {
        registerEastQuery("Q-HTTP");
        long ver = catalogService.ensureDefaultQueryTemplate();
        adapter.reset(c -> FetchPageResponse.builder().success(true).pageNo(c.pageNo())
                .totalCount(1250).totalPages(3).hasMore(false)
                .rows(java.util.stream.IntStream.rangeClosed(1001, 1250)
                        .mapToObj(i -> Map.<String, Object>of("compCode", "1001", "contractNo", "HT-" + i))
                        .toList()).build());
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(queryReportController).build();
        var result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/query-reports/execute-template?includeAllRows=true")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"tmplVersionGid":%d,"taskGid":1001,"dataVersionGid":2001,
                                 "compIds":["ORG_EAST"],"pageNum":3,"pageSize":1000}
                                """.formatted(ver)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        var data = new com.fasterxml.jackson.databind.ObjectMapper().readTree(result).path("data");
        assertEquals(1, adapter.calls.size());
        assertEquals(500, adapter.calls.get(0).pageSize());
        assertEquals(3, data.path("pageNum").asInt());
        assertEquals(500, data.path("pageSize").asInt());
        assertEquals(250, data.path("rows").size());
        assertFalse(data.has("allMatchedRows"));
    }

    @Test
    void at102_directSearchRequiresQueryContractAndConsistentScope() {
        login("admin");
        adapter.reset(c -> { throw new AssertionError("无效契约或冲突范围必须在调用前拒绝"); });
        assertThrows(BizException.class, () -> queryReportController.searchQueryReport(
                new QueryReportController.SearchRequest("IF_MID_TRUST_REVENUE", Map.of("compIds", List.of("ORG_NORTH")), 1, null, null, 20)));
        assertThrows(BizException.class, () -> queryReportController.searchQueryReport(
                new QueryReportController.SearchRequest(null, Map.of("compIds", List.of("ORG_EAST"), "compCodes", List.of("1002")), 1, null, null, 20)));
        assertTrue(adapter.calls.isEmpty());
        adapter.reset(c -> FetchPageResponse.builder().success(true).pageNo(1).totalCount(1)
                .rows(List.of(Map.of("contractNo", "无单位"))).build());
        assertThrows(BizException.class, () -> queryReportController.searchQueryReport(
                new QueryReportController.SearchRequest(null, Map.of("compIds", List.of("ORG_EAST")), 1, null, null, 20)));
        assertEquals(1, adapter.calls.size());
    }

    @Test
    void at103_repeatedPageAndMissingSnapshotNeverDeliverPartialExports() {
        long rel = registerEastQuery("Q-BATCH");
        for (boolean repeat : List.of(true, false)) {
            adapter.reset(c -> {
                int page = repeat ? 1 : c.pageNo();
                List<Map<String, Object>> rows = new ArrayList<>();
                for (int i = 0; i < 500; i++)
                    rows.add(Map.of("compCode", "1001", "contractNo", "HT-" + page + "-" + i));
                return FetchPageResponse.builder().success(true).pageNo(page).totalCount(1000).totalPages(2)
                        .sourceBatch(page == 1 ? "SNAP-1" : null).hasMore(page == 1).rows(rows).build();
            });
            assertThrows(BizException.class, () -> queryReportService.exportQueryCsvToTempFile(
                    rel, "BLK_QRY", List.of("ORG_EAST"), Map.of()));
            assertEquals(2, adapter.calls.size());
            assertEquals("SNAP-1", adapter.calls.get(1).params().get("sourceBatch"));
            assertEquals("compCode:ASC,contractNo:ASC", adapter.calls.get(0).params().get("sortBy"));
        }
    }

    @Test
    void at103_repeatedContentsWithAdvancingPageNumberAreRejected() {
        long rel = registerEastQuery("Q-REPEAT");
        adapter.reset(call -> batch(call.pageNo(), 0, "1001"));
        var error = assertThrows(BizException.class, () -> queryReportService.exportQueryCsvToTempFile(
                rel, "BLK_QRY", List.of("ORG_EAST"), Map.of()));
        assertEquals("FETCH_FAILED", error.getCode());
        assertEquals(2, adapter.calls.size());
        assertThrows(BizException.class, () -> exportWorkbookUseCase.exportQueryReport(
                rel, "BLK_QRY", List.of("ORG_EAST"), Map.of(), 1, 20));
    }

    @Test
    void at103_singleRowOverlapWithCorrectPageNumbersStopsBothFormats() {
        long rel = registerEastQuery("Q-OVERLAP");
        for (String format : List.of("CSV", "EXCEL")) {
            adapter.reset(call -> {
                var response = batch(call.pageNo(), call.pageNo() == 1 ? 0 : 499, "1001");
                response.setTotalCount(501);
                if (call.pageNo() == 2) response.setRows(response.getRows().subList(0, 1));
                return response;
            });
            var error = assertThrows(BizException.class, () -> exportWorkbookUseCase.exportBlockNormal(
                    rel, "BLK_QRY", format, "ALL", "TASK_PERIOD", List.of("ORG_EAST"), Map.of(), 1, 20, null));
            assertEquals("FETCH_FAILED", error.getCode());
            assertTrue(error.getMessage().contains("第 1 批和第 2 批"));
            assertEquals(2, adapter.calls.size());
        }
    }

    @Test
    void at103_reorderedRowsFromNonAdjacentBatchStopFilteredExport() {
        long rel = registerEastQuery("Q-REORDER");
        adapter.reset(call -> {
            var response = batch(call.pageNo(), call.pageNo() == 2 ? 500 : 0, "1001");
            response.setTotalCount(1500);
            response.setTotalPages(3);
            response.setHasMore(call.pageNo() < 3);
            if (call.pageNo() == 3) Collections.reverse(response.getRows());
            return response;
        });
        var error = assertThrows(BizException.class, () -> exportWorkbookUseCase.exportQueryReport(
                rel, "BLK_QRY", List.of("ORG_EAST"), Map.of(), 1, 20));
        assertEquals("FETCH_FAILED", error.getCode());
        assertEquals(3, adapter.calls.size());
    }

    @Test
    void at103_inconsistentPageCountStopsBeforeNextFetch() {
        long rel = registerEastQuery("Q-PAGES");
        for (int invalid : List.of(3, -1)) {
            adapter.reset(call -> {
                var response = batch(call.pageNo(), (call.pageNo() - 1) * 500, "1001");
                if (call.pageNo() == 1) response.setTotalPages(invalid);
                return response;
            });
            var error = assertThrows(BizException.class, () -> exportWorkbookUseCase.exportQueryReport(
                    rel, "BLK_QRY", List.of("ORG_EAST"), Map.of(), 1, 20));
            assertEquals("FETCH_FAILED", error.getCode());
            assertEquals(1, adapter.calls.size());
        }
    }

    @Test
    void at103_sameContractWithDistinctSourceRowsAndOmittedPageCountIsAllowed() throws Exception {
        long rel = registerEastQuery("Q-SAME");
        adapter.reset(call -> {
            var response = batch(call.pageNo(), 0, "1001");
            response.setTotalPages(0);
            response.getRows().replaceAll(row -> Map.of("compCode", "1001", "contractNo", row.get("contractNo"),
                    "sourceLine", call.pageNo()));
            response.getRows().set(1, response.getRows().get(0));
            return response;
        });
        var file = queryReportService.exportQueryCsvToTempFile(rel, "BLK_QRY", List.of("ORG_EAST"), Map.of());
        try {
            assertEquals(1001, Files.readAllLines(file).size());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void at103_equalContractsInDifferentUnitsAreNotRepeatedPages() throws Exception {
        login("admin");
        long version = catalogService.ensureDefaultQueryTemplate();
        var units = List.of("ORG_EAST", "ORG_NORTH");
        bindingUseCase.registerNewMaterial(1001L, "Q-BOTH", "两家同合同", "", version, units, false);
        long rel = findRel("Q-BOTH", "ORG_EAST");
        adapter.reset(call -> batch(call.pageNo(), 0, call.pageNo() == 1 ? "1001" : "1002"));
        var file = queryReportService.exportQueryCsvToTempFile(rel, "BLK_QRY", units, Map.of());
        try {
            assertEquals(1001, Files.readAllLines(file).size());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void at103_revocationDuringFirstBatchStopsBeforeNextFetch() {
        verifyRevocationDuringExport(1);
    }

    @Test
    void at103_revocationDuringFinalBatchPreventsDelivery() {
        verifyRevocationDuringExport(2);
    }

    private void verifyRevocationDuringExport(int revokeAt) {
        login("admin");
        long ver = catalogService.ensureDefaultQueryTemplate();
        var reg = bindingUseCase.registerNewMaterial(1001L, "Q-REVOKE", "导出中途撤权", "", ver,
                List.of("ORG_EAST", "ORG_NORTH"), false);
        long binding = ((Number) reg.get("bindingGid")).longValue();
        long rel = findRel("Q-REVOKE", "ORG_EAST");
        adapter.reset(call -> {
            if (call.pageNo() == revokeAt) bindingUseCase.updateBindingConfig(binding, List.of("ORG_NORTH"), null);
            return batch(call.pageNo(), (call.pageNo() - 1) * 500, "1001");
        });
        var error = assertThrows(BizException.class, () -> queryReportService.exportQueryCsvToTempFile(
                rel, "BLK_QRY", List.of("ORG_EAST"), Map.of()));
        assertEquals("FORBIDDEN", error.getCode());
        assertEquals(revokeAt, adapter.calls.size());
    }

    private FetchPageResponse batch(int page, int start, String orgCode) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = start; i < start + 500; i++) {
            rows.add(Map.of("compCode", orgCode, "contractNo", "HT-%04d".formatted(i)));
        }
        return FetchPageResponse.builder().success(true).pageNo(page).totalPages(2).totalCount(1000)
                .sourceBatch("FIXED").hasMore(page == 1).rows(rows).build();
    }

    @SuppressWarnings("unchecked")
    private long findRel(String costMonitorId, String compId) {
        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of(compId));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(i -> costMonitorId.equals(i.get("costMonitorId")))
                .map(i -> ((Number) i.get("relUnitGid")).longValue())
                .findFirst().orElseThrow();
    }
}
