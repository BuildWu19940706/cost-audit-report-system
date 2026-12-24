package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateExcelImportService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-012：实体明细字段物理化。
 * <p>覆盖 T1 导入后的实体块字段、目录编码、S11 去重、S29 丢弃，以及三张实体表的保存-读取。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr012_catalog;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class Cr012EntityCatalogTest {

    private static final Pattern PHYSICAL_CODE = Pattern.compile("^[A-Z][A-Z0-9_]*$");
    private static final List<String> ENTITY_SUFFIXES = List.of(
            "S04", "S09", "S10", "S11", "S12", "S13", "S14", "S15", "S16", "S26", "S27");

    @Autowired TemplateDraftService templateDraftService;
    @Autowired TemplateExcelImportService templateExcelImportService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired MenuAuthPort users;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void t1ImportProducesPhysicalEntityColumnsWithoutColCodesOrRowNumber() {
        // @rule AT85
        Map<String, Object> imported = templateExcelImportService.importT1Templates(true);
        assertEquals(35, ((Number) imported.get("imported")).intValue(), "T1 应导入 35 张模板");

        Integer s29 = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = 'COST_0e182f78_S29'", Integer.class);
        assertEquals(0, s29, "表4-13/S29 不应导入");

        for (String suffix : ENTITY_SUFFIXES) {
            Long verGid = latestVersion("COST_0e182f78_" + suffix);
            Map<String, Object> detail = templateDraftService.getVersionDetail(verGid);
            List<Map<String, Object>> blocks = (List<Map<String, Object>>) detail.get("blocks");
            assertFalse(blocks.isEmpty(), suffix + " 应有数据块");
            for (Map<String, Object> block : blocks) {
                if (!"DETAIL".equals(block.get("tableType"))) continue;
                List<Map<String, Object>> fields = (List<Map<String, Object>>) block.get("fields");
                Set<String> codes = fields.stream().map(f -> String.valueOf(f.get("fieldCode"))).collect(Collectors.toSet());
                for (Map<String, Object> f : fields) {
                    String code = String.valueOf(f.get("fieldCode"));
                    assertTrue(PHYSICAL_CODE.matcher(code).matches(), suffix + " 字段编码应为大写物理列: " + code);
                    assertFalse(code.startsWith("COL_"), suffix + " 不应残留 COL_ 编码: " + code);
                    assertNotEquals("序号", String.valueOf(f.get("fieldName")), suffix + " 不应保留序号字段");
                    assertEquals(code, String.valueOf(f.get("storagePath")), suffix + " storagePath 应等于物理列");
                }
                // 目录全列齐全（T1 未出现的列追加到末尾并隐藏）
                for (String catalogCode : catalogCodes(block)) {
                    assertTrue(codes.contains(catalogCode), suffix + " 缺少目录物理列: " + catalogCode);
                }
            }
        }
        // S11 删除重复组：COL_BT~COL_CC 共 10 列不再出现
        Long s11Ver = latestVersion("COST_0e182f78_S11");
        Map<String, Object> s11 = templateDraftService.getVersionDetail(s11Ver);
        List<Map<String, Object>> s11Fields = (List<Map<String, Object>>)
                ((List<Map<String, Object>>) s11.get("blocks")).get(0).get("fields");
        Set<String> s11Codes = s11Fields.stream().map(f -> String.valueOf(f.get("fieldCode"))).collect(Collectors.toSet());
        assertEquals(s11Fields.size(), s11Codes.size(), "S11 不应存在重复物理列");
        assertEquals(70, s11Fields.stream().filter(f -> Boolean.TRUE.equals(f.get("visible"))).count(),
                "S11 去重后应为 T1 的 70 个可见业务列，目录其余列自动补为隐藏");
        assertEquals(6, s11Codes.stream().filter(c -> c.startsWith("SECOND_ESTIM_REPORT_")).count(),
                "S11 第二次资产评估组应只保留一组 6 列");
        assertTrue(s11Codes.contains("FIRST_ESTIM_REPORT_NO"));

        // 目录契约：编码大写、可见核心列 7 个、可导出默认全开
        for (long gid : List.of(8001L, 8002L, 8003L)) {
            Map<String, Object> contract = JsonCodec.parseMap(jdbc.queryForObject(
                    "SELECT CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = ?", String.class, gid));
            List<Map<String, Object>> cols = (List<Map<String, Object>>) contract.get("columns");
            assertFalse(cols.isEmpty());
            long visible = cols.stream().filter(c -> Boolean.TRUE.equals(c.get("defaultVisible"))).count();
            assertEquals(7, visible, "实体目录默认可见核心列应为 7 个（含 COST_RELA）");
            for (Map<String, Object> c : cols) {
                assertTrue(PHYSICAL_CODE.matcher(String.valueOf(c.get("code"))).matches());
                assertEquals(Boolean.TRUE, c.get("defaultExportable"));
            }
        }
        Map<String, Object> account = JsonCodec.parseMap(jdbc.queryForObject(
                "SELECT CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = 8001", String.class));
        List<Map<String, Object>> accountCols = (List<Map<String, Object>>) account.get("columns");
        assertTrue(accountCols.stream().anyMatch(c -> "COST_RELA".equals(c.get("code"))
                && Boolean.TRUE.equals(c.get("defaultVisible"))), "8001 应保留 COST_RELA 且默认可见");
        assertEquals(16, accountCols.size(), "会计主体目录为 16 列");
    }

    @Test
    @SuppressWarnings("unchecked")
    void entityTablesRoundTripTextNumberDateAndBoolean() {
        // @rule AT85
        templateExcelImportService.importT1Templates(true);
        // 8001：文本 + 数值 + 日期 + 布尔（1 是 / 0 否）
        Long relAccount = register("COST_0e182f78_S04", "CR012-ACC", "会计主体");
        Map<String, Object> saved = saveBlockUseCase.saveBlockData(relAccount, firstDetailBlockKey(relAccount), Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of(
                        "ACC_BOOK_NAME", "西部管道会计主体",
                        "SHLD_RATIO", "12.3456",
                        "ACTI_TIME", "2024-01-02",
                        "IS_MAIN_BIZ_POWER", "true"
                )))
        ));
        assertTrue(Boolean.TRUE.equals(saved.get("changed")));
        Map<String, Object> accountRow = firstRow(relAccount, firstDetailBlockKey(relAccount));
        Map<String, Object> accountVals = (Map<String, Object>) accountRow.get("values");
        assertEquals("西部管道会计主体", String.valueOf(accountVals.get("ACC_BOOK_NAME")));
        assertEquals(0, new java.math.BigDecimal("12.3456")
                .compareTo(new java.math.BigDecimal(String.valueOf(accountVals.get("SHLD_RATIO")))));
        assertNotNull(accountVals.get("ACTI_TIME"));
        assertTrue(Set.of("1", "true", "TRUE").contains(String.valueOf(accountVals.get("IS_MAIN_BIZ_POWER"))),
                "布尔应按 1 是 / 0 否 保存: " + accountVals.get("IS_MAIN_BIZ_POWER"));

        // 8002：文本 + 数值 + 日期 + 布尔
        Long relAsset = register("COST_0e182f78_S09", "CR012-AST", "特殊资产");
        saveBlockUseCase.saveBlockData(relAsset, firstDetailBlockKey(relAsset), Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of(
                        "ASSET_CODE", "AST-CR012-01",
                        "ACC_ASSE_ORI_VAL", "123456.78",
                        "RENT_START_DATE", "2023-06-30",
                        "IS_AUDIT", "false"
                )))
        ));
        Map<String, Object> assetVals = (Map<String, Object>) firstRow(relAsset, firstDetailBlockKey(relAsset)).get("values");
        assertEquals("AST-CR012-01", String.valueOf(assetVals.get("ASSET_CODE")));
        assertEquals(0, new java.math.BigDecimal("123456.78")
                .compareTo(new java.math.BigDecimal(String.valueOf(assetVals.get("ACC_ASSE_ORI_VAL")))));
        assertNotNull(assetVals.get("RENT_START_DATE"));
        assertTrue(Set.of("0", "false", "FALSE").contains(String.valueOf(assetVals.get("IS_AUDIT"))),
                "布尔应按 1 是 / 0 否 保存: " + assetVals.get("IS_AUDIT"));

        // 8003：文本 + 数值 + 日期（目录无布尔列）
        Long relVoucher = register("COST_0e182f78_S26", "CR012-VOU", "特殊凭证");
        saveBlockUseCase.saveBlockData(relVoucher, firstDetailBlockKey(relVoucher), Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of(
                        "DOCUMENT_NO", "记-2024-001",
                        "AMT", "8888.88",
                        "CERT_DATE", "2024-03-15"
                )))
        ));
        Map<String, Object> voucherVals = (Map<String, Object>) firstRow(relVoucher, firstDetailBlockKey(relVoucher)).get("values");
        assertEquals("记-2024-001", String.valueOf(voucherVals.get("DOCUMENT_NO")));
        assertEquals(0, new java.math.BigDecimal("8888.88")
                .compareTo(new java.math.BigDecimal(String.valueOf(voucherVals.get("AMT")))));
        assertNotNull(voucherVals.get("CERT_DATE"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void saveDraftAlignsToCatalogAndPublishRejectsMissingColumns() {
        // @rule AT85
        templateExcelImportService.importT1Templates(true);
        Long published = latestVersion("COST_0e182f78_S26");
        Long tmplGid = jdbc.queryForObject(
                "SELECT TMPL_GID FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?", Long.class, published);
        Map<String, Object> draft = templateDraftService.createDraftFromPublished(tmplGid, published);
        Long verGid = ((Number) draft.get("tmplVersionGid")).longValue();
        Map<String, Object> detail = templateDraftService.getVersionDetail(verGid);
        List<Map<String, Object>> blocks = new ArrayList<>((List<Map<String, Object>>) detail.get("blocks"));
        List<Map<String, Object>> fields = new ArrayList<>((List<Map<String, Object>>) blocks.get(0).get("fields"));
        // 删除一个目录列、改一个显示名、并把类型/存储路径改成错误值
        fields.removeIf(f -> "CERT_DATE".equals(f.get("fieldCode")));
        Map<String, Object> renamed = new LinkedHashMap<>(fields.get(0));
        renamed.put("fieldName", "自定义显示名");
        renamed.put("dataType", "NUMBER");
        renamed.put("storagePath", "NOT_A_COLUMN");
        fields.set(0, renamed);
        blocks.get(0).put("fields", fields);
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        assertNotNull(saved);
        Map<String, Object> reloaded = templateDraftService.getVersionDetail(verGid);
        List<Map<String, Object>> after = (List<Map<String, Object>>)
                ((List<Map<String, Object>>) reloaded.get("blocks")).get(0).get("fields");
        Map<String, Object> cert = after.stream().filter(f -> "CERT_DATE".equals(f.get("fieldCode"))).findFirst().orElseThrow();
        assertEquals(Boolean.FALSE, cert.get("visible"), "缺列应自动补到末尾并隐藏");
        assertEquals("DATE", cert.get("dataType"), "类型以目录为准");
        Map<String, Object> first = after.get(0);
        assertEquals("自定义显示名", first.get("fieldName"), "允许修改显示名");
        assertEquals("TEXT", first.get("dataType"), "类型不允许被覆盖");
        assertEquals(String.valueOf(first.get("fieldCode")), String.valueOf(first.get("storagePath")), "存储路径以目录为准");

        // 目录外编码直接报错（另用 S27 验证，避免污染 S26 的检查结果）
        Long s27Published = latestVersion("COST_0e182f78_S27");
        Long s27TmplGid = jdbc.queryForObject(
                "SELECT TMPL_GID FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?", Long.class, s27Published);
        Long s27Ver = ((Number) templateDraftService.createDraftFromPublished(s27TmplGid, s27Published).get("tmplVersionGid")).longValue();
        List<Map<String, Object>> s27Blocks = new ArrayList<>((List<Map<String, Object>>)
                templateDraftService.getVersionDetail(s27Ver).get("blocks"));
        List<Map<String, Object>> s27Fields = new ArrayList<>((List<Map<String, Object>>) s27Blocks.get(0).get("fields"));
        s27Fields.add(Map.of("fieldKey", "FK_BAD", "fieldCode", "GHOST_COL", "fieldName", "幽灵"));
        s27Blocks.get(0).put("fields", s27Fields);
        BizException ex = assertThrows(BizException.class, () -> templateDraftService.saveDraft(s27Ver, Map.of("blocks", s27Blocks)));
        assertEquals("ENTITY_FIELD_UNKNOWN", ex.getCode());

        // 直接删库模拟手工改坏：发布预检必须阻断缺列
        jdbc.update("DELETE FROM OOS_PC_RPT_BOUND_FIELD WHERE TMPL_VERSION_GID = ? AND FIELD_CODE = 'CERT_DATE'", verGid);
        List<com.pipeline.report.shared.api.ValidationIssue> issues = templateDraftService.checkDraft(verGid);
        assertTrue(issues.stream().anyMatch(i -> "ENTITY_COLUMNS_MISSING".equals(i.getCode())),
                "发布前缺列应阻断: " + issues);
    }

    // ------------------------------------------------------------------ 辅助

    private Long latestVersion(String code) {
        Long gid = jdbc.queryForObject(
                "SELECT v.TMPL_VERSION_GID FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t " +
                        "ON t.TMPL_GID = v.TMPL_GID WHERE t.TMPL_CODE = ? AND v.VERSION_STATE = 'PUBLISHED' " +
                        "ORDER BY v.VERSION_NO DESC LIMIT 1", Long.class, code);
        assertNotNull(gid, "未找到已发布模板: " + code);
        return gid;
    }

    @SuppressWarnings("unchecked")
    private Set<String> catalogCodes(Map<String, Object> block) {
        Long resourceGid = ((Number) block.get("resourceGid")).longValue();
        Map<String, Object> contract = JsonCodec.parseMap(jdbc.queryForObject(
                "SELECT CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = ?", String.class, resourceGid));
        List<Map<String, Object>> cols = (List<Map<String, Object>>) contract.get("columns");
        return cols.stream().map(c -> String.valueOf(c.get("code"))).collect(Collectors.toSet());
    }

    @SuppressWarnings("unchecked")
    private Long register(String code, String costMonitorId, String name) {
        Long verGid = latestVersion(code);
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, costMonitorId, name, "", verGid,
                List.of("ORG_EAST"), false);
        return jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'",
                Long.class, reg.get("sourceIndexGid"));
    }

    @SuppressWarnings("unchecked")
    private String firstDetailBlockKey(Long relUnitGid) {
        Long verGid = jdbc.queryForObject(
                "SELECT TMPL_VERSION_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?", Long.class, relUnitGid);
        return jdbc.queryForObject(
                "SELECT BLOCK_KEY FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ? AND STORAGE_MODE = 'ENTITY' " +
                        "ORDER BY SORT_NO LIMIT 1", String.class, verGid);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> firstRow(Long relUnitGid, String blockKey) {
        Map<String, Object> detail = workspaceQuery.getMaterialDetail(relUnitGid, blockKey, "TASK_PERIOD", 1, 20);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) detail.get("data")).get("rows");
        assertEquals(1, rows.size());
        return rows.get(0);
    }
}
