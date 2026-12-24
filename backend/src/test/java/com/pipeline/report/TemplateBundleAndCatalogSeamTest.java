package com.pipeline.report;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.BizException;
import com.pipeline.report.module.template.application.EntityCatalogSyncService;
import com.pipeline.report.module.template.application.TemplateBundleService;
import com.pipeline.report.module.template.application.TemplateExcelImportService;
import com.pipeline.report.module.template.domain.BundlePlanner;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.module.template.infra.TemplateWorkbookReader;
import com.pipeline.report.module.template.web.EntityCatalogController;
import com.pipeline.report.shared.api.ApiResponse;
import com.pipeline.report.common.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T11 接缝测试：覆盖配置包纯内存预检/拓扑排序/成环拒止/原子回滚、
 * Excel/T1 导模事务外解析（ARCH-08）与实体目录单一仓储同步 + TemplateFacade 资源只读契约。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:t11_bundle_catalog_seam;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("local")
class TemplateBundleAndCatalogSeamTest {

    @Autowired private MenuAuthAdapter authPort;
    @Autowired private TemplateBundleService bundleService;
    @Autowired private TemplateExcelImportService excelImportService;
    @Autowired private TemplateWorkbookReader workbookReader;
    @Autowired private EntityCatalogSyncService entityCatalogSyncService;
    @Autowired private EntityCatalogController entityCatalogController;
    @Autowired private TemplateFacade templateFacade;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanup() {
        UserContext.clear();
    }

    private void loginAdmin() {
        UserContext.set(authPort.loadUserByUsername("admin"));
    }

    // ------------------------------------------------------------------ 1. 配置包纯内存规划：拓扑排序与成环拒止

    @Test
    void bundlePlanner_topologicalSortAndCycleDetection() {
        Map<String, Object> tmplA = externalRefTemplate("T11_DEP_A", "T11_DEP_B");
        Map<String, Object> tmplB = simpleDimTemplate("T11_DEP_B");

        List<Map<String, Object>> sorted = BundlePlanner.sortTemplatesByDependency(List.of(tmplA, tmplB));
        assertEquals(List.of("T11_DEP_B", "T11_DEP_A"),
                sorted.stream().map(t -> String.valueOf(t.get("tmplCode"))).toList(),
                "被引用模板 T11_DEP_B 必须排在引用方 T11_DEP_A 之前");

        Map<String, Object> cycA = externalRefTemplate("T11_CYC_A", "T11_CYC_B");
        Map<String, Object> cycB = externalRefTemplate("T11_CYC_B", "T11_CYC_A");
        BizException ex = assertThrows(BizException.class,
                () -> BundlePlanner.sortTemplatesByDependency(List.of(cycA, cycB)));
        assertEquals("CIRCULAR_DEPENDENCY", ex.getCode());
    }

    // ------------------------------------------------------------------ 2. 配置包预检零写入 + 导入异常全包回滚

    @Test
    @SuppressWarnings("unchecked")
    void bundlePreview_zeroDbWrites_andImportAtomicRollbackOnError() {
        loginAdmin();
        long tmplBefore = countRows("OOS_PC_RPT_TEMPLATE");
        long verBefore = countRows("OOS_PC_RPT_TMPL_VERSION");
        long auditBefore = countRows("OOS_PC_RPT_CHANGE_LOG");

        Map<String, Object> sample = bundleService.getSampleConfigBundle();
        Map<String, Object> preview = bundleService.previewConfigBundleImport(sample, null);
        assertEquals(Boolean.FALSE, preview.get("applied"));
        assertEquals(Boolean.TRUE, preview.get("canImport"));
        assertEquals(1, ((Number) preview.get("createdTemplateCount")).intValue());

        assertEquals(tmplBefore, countRows("OOS_PC_RPT_TEMPLATE"), "预检严禁写 OOS_PC_RPT_TEMPLATE");
        assertEquals(verBefore, countRows("OOS_PC_RPT_TMPL_VERSION"), "预检严禁写 OOS_PC_RPT_TMPL_VERSION");
        assertEquals(auditBefore, countRows("OOS_PC_RPT_CHANGE_LOG"), "预检严禁写审计日志");

        // 构造 1 张合法模板 + 1 张非法模板（缺块），验证正式导入原子回滚
        Map<String, Object> validTmpl = simpleDimTemplate("T11_ROLLBACK_OK");
        Map<String, Object> badTmpl = new LinkedHashMap<>();
        badTmpl.put("tmplCode", "T11_ROLLBACK_BAD");
        badTmpl.put("tmplName", "非法空块模板");
        badTmpl.put("scopeType", "COMMON");
        badTmpl.put("blocks", List.of());

        BizException ex = assertThrows(BizException.class,
                () -> bundleService.importConfigBundleToDraft(Map.of("templates", List.of(validTmpl, badTmpl)), null));
        assertEquals("VALIDATION_ERROR", ex.getCode());
        assertEquals(tmplBefore, countRows("OOS_PC_RPT_TEMPLATE"), "任一模板校验失败必须回滚整包模板写入");
        assertEquals(verBefore, countRows("OOS_PC_RPT_TMPL_VERSION"), "任一模板校验失败必须回滚整包版本写入");
    }

    // ------------------------------------------------------------------ 3. Excel 导模事务外解析（ARCH-08）与建草稿

    @Test
    @SuppressWarnings("unchecked")
    void excelImport_rejectsParsingInsideTransaction_andCreatesDraftOutsideTx() {
        loginAdmin();
        byte[] workbookBytes = excelImportService.generateStandardTemplateWorkbook();
        assertTrue(workbookBytes.length > 0);

        // ARCH-08 强制守卫：在活跃事务内调用 TemplateWorkbookReader 必须立即拒绝
        IllegalStateException txEx = assertThrows(IllegalStateException.class, () ->
                transactionTemplate.executeWithoutResult(status ->
                        workbookReader.readWorkbook("报表模板标准导入模板.xlsx", workbookBytes)));
        assertTrue(txEx.getMessage().contains("ARCH-08"));

        // 事务外正常预检并创建草稿
        Map<String, Object> preview = excelImportService.previewExcel("报表模板标准导入模板.xlsx", workbookBytes);
        assertEquals(Boolean.TRUE, preview.get("valid"), "标准模板预检应通过: " + preview.get("errors"));
        List<Map<String, Object>> parsed = (List<Map<String, Object>>) preview.get("templates");
        assertEquals(3, parsed.size());

        // 改用唯一编码避免与既有测试冲突，验证短事务建草稿
        Map<String, Object> dimCopy = new LinkedHashMap<>(parsed.get(0));
        dimCopy.put("tmplCode", "T11_EXCEL_DIM_01");
        Map<String, Object> created = excelImportService.createTemplatesFromPreview(Map.of("templates", List.of(dimCopy)));
        assertEquals(1, ((Number) created.get("createdCount")).intValue());
    }

    // ------------------------------------------------------------------ 4. 实体目录同步 + TemplateFacade 资源只读接口

    @Test
    void entityCatalogSync_appliesAllFour_andExposesResourcesViaTemplateFacade() {
        Map<String, Object> syncRes = entityCatalogSyncService.sync();
        assertEquals("SYNCED", syncRes.get("status"));
        assertEquals(4, ((Number) syncRes.get("applied")).intValue());
        assertEquals(0, ((Number) syncRes.get("skipped")).intValue());

        ApiResponse<Map<String, Object>> statusResp = entityCatalogController.syncStatus();
        assertEquals("OK", statusResp.getCode());
        assertEquals("SYNCED", statusResp.getData().get("status"));
        assertEquals(4, ((Number) statusResp.getData().get("applied")).intValue());

        List<Map<String, Object>> entityResources = templateFacade.listEnabledResources("ENTITY_CATALOG");
        assertEquals(4, entityResources.size(), "TemplateFacade 应返回 4 项已启用实体目录资源");

        List<Map<String, Object>> enumDicts = templateFacade.listEnabledEnumDicts();
        assertFalse(enumDicts.isEmpty(), "TemplateFacade 应返回已启用枚举字典目录");
    }

    // ------------------------------------------------------------------ 辅助构造

    private long countRows(String table) {
        Long cnt = jdbcTemplate.queryForObject("SELECT COUNT(1) FROM " + table, Long.class);
        return cnt == null ? 0L : cnt;
    }

    private Map<String, Object> simpleDimTemplate(String code) {
        Map<String, Object> blk = new LinkedHashMap<>();
        blk.put("blockKey", "BLK_MAIN");
        blk.put("blockName", "主维度块");
        blk.put("tableType", "DIMENSION");
        blk.put("storageMode", "DIM_JSON");
        blk.put("businessType", "DIMENSION");
        blk.put("matchFields", List.of("itemCode"));
        blk.put("unitAggregation", Map.of("enabled", false, "forbidden", false, "fields", List.of()));
        blk.put("reportInfo", Map.of("title", code, "unitInfo", "单位：万元", "instructions", ""));
        blk.put("fields", List.of(
                Map.of("fieldKey", "FK_ITEM_CODE", "fieldCode", "itemCode", "fieldName", "项目编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false, "exportable", true),
                Map.of("fieldKey", "FK_ITEM_NAME", "fieldCode", "itemName", "fieldName", "项目名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false, "exportable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amt", "fieldName", "金额", "dataType", "NUMBER", "visible", true, "editable", true, "exportable", true)
        ));
        blk.put("items", List.of(
                Map.of("itemKey", "IK_01", "itemCode", "01", "itemName", "项目一", "attrs", Map.of("itemName", "项目一"), "cellConfig", Map.of())
        ));
        blk.put("rules", List.of());
        blk.put("fetchPlans", List.of());

        Map<String, Object> tmpl = new LinkedHashMap<>();
        tmpl.put("tmplCode", code);
        tmpl.put("tmplName", code);
        tmpl.put("scopeType", "COMMON");
        tmpl.put("manifest", Map.of("tmplCode", code, "tmplName", code, "reportTitle", code));
        tmpl.put("blocks", List.of(blk));
        return tmpl;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> externalRefTemplate(String code, String refTmplCode) {
        Map<String, Object> tmpl = simpleDimTemplate(code);
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmpl.get("blocks");
        Map<String, Object> blk = new LinkedHashMap<>(blocks.get(0));
        blk.put("rules", List.of(Map.of(
                "ruleKey", "RK_EXT_" + code,
                "ruleName", "引用" + refTmplCode,
                "rulePurpose", "CALC",
                "target", Map.of("itemKey", "IK_01", "fieldKey", "FK_AMT", "fieldCode", "amt"),
                "expression", Map.of(
                        "type", "EXPR_TEXT",
                        "text", "extAmt",
                        "sources", List.of(Map.of(
                                "alias", "extAmt",
                                "sourceKind", "EXTERNAL_TEMPLATE",
                                "sourceTmplCode", refTmplCode,
                                "sourceBlockKey", "BLK_MAIN",
                                "fieldKey", "FK_AMT",
                                "fieldCode", "amt",
                                "aggMode", "SUM",
                                "itemKeys", List.of("IK_01"),
                                "fieldFilters", List.of()
                        ))
                ),
                "sourceFilters", List.of(),
                "aggPhase", "RECALCULATE",
                "config", Map.of("scale", 2)
        )));
        tmpl.put("blocks", List.of(blk));
        return tmpl;
    }
}
