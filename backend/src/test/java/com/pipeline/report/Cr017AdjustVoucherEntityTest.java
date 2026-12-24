package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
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

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-017：调整凭证实体明细接入（OOS_PC_AUDIT_ADJ_CERTS）。
 * <p>验证目录第 4 条声明被启动同步落库、报表类型同生共死，并跑通新建模板 → 保存 → 读取。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr017_adj_voucher;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class Cr017AdjustVoucherEntityTest {

    private static final String TABLE = "OOS_PC_AUDIT_ADJ_CERTS";
    private static final String BLOCK_KEY = "BLK_ADJ";

    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired TemplatePublishService templatePublishService;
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
    void catalogAndReportTypeAreAppliedByStartupSync() {
        // @rule AT90
        Map<String, Object> contract = JsonCodec.parseMap(jdbc.queryForObject(
                "SELECT CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = 8004 AND RESOURCE_KIND = 'ENTITY_CATALOG'",
                String.class));
        assertEquals(TABLE, contract.get("table"));
        assertEquals("AUDIT_ADJ_CERTS_GID", contract.get("pk"));
        List<Map<String, Object>> columns = (List<Map<String, Object>>) contract.get("columns");
        assertEquals(81, columns.size(), "业务列应为 81（89 个字段去掉主键与 7 个系统字段）");
        assertTrue(columns.stream().anyMatch(c -> "DOCUMENT_NO".equals(c.get("code"))
                && Boolean.TRUE.equals(c.get("defaultVisible"))), "凭证编号默认可见");
        assertTrue(columns.stream().anyMatch(c -> "ADJ_AMT".equals(c.get("code"))
                && "NUMBER".equals(c.get("type")) && ((Number) c.get("precision")).intValue() == 19
                && ((Number) c.get("scale")).intValue() == 2), "调整后金额按物理 NUMERIC(19,2) 声明");
        assertEquals(1, jdbc.queryForObject(
                "SELECT IS_ENABLED FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = 8004", Integer.class));
        Map<String, Object> type = jdbc.queryForMap(
                "SELECT TYPE_NAME, TABLE_TYPE, STORAGE_MODE FROM OOS_PC_RPT_CUSTOM_TYPE WHERE TYPE_CODE = 'ENT_ADJ_VOUCHER'");
        assertEquals("实体明细 - 调整凭证表", type.get("TYPE_NAME"));
        assertEquals("ENTITY", type.get("STORAGE_MODE"));
        assertEquals(8004L, ((Number) jdbc.queryForObject(
                "SELECT RESOURCE_GID FROM OOS_PC_RPT_CUSTOM_TYPE WHERE TYPE_CODE = 'ENT_ADJ_VOUCHER'", Long.class)).longValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void templateCanSaveAndReadAdjustVoucherRows() {
        // @rule AT90
        Map<String, Object> tmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "CR017_ADJ_VOUCHER",
                "tmplName", "CR017 调整凭证表",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", BLOCK_KEY,
                        "blockName", "调整凭证实体块",
                        "tableType", "DETAIL",
                        "storageMode", "ENTITY",
                        "businessType", "ENT_ADJ_VOUCHER",
                        "resourceGid", 8004L
                ))
        ));
        long verGid = ((Number) tmpl.get("tmplVersionGid")).longValue();
        Map<String, Object> detail = templateDraftService.getVersionDetail(verGid);
        List<Map<String, Object>> fields = (List<Map<String, Object>>)
                ((List<Map<String, Object>>) detail.get("blocks")).get(0).get("fields");
        assertEquals(81, fields.size(), "模板实体字段应与目录 81 列一致");

        templatePublishService.publishDraft(verGid, ((Number) tmpl.get("draftRev")).intValue(), "PUB-CR017");
        Map<String, Object> reg = bindingUseCase.registerNewMaterial(1001L, "CR17-M1", "调整凭证表资料", "",
                verGid, List.of("ORG_EAST"), false);
        Long relUnit = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 " +
                        "AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'",
                Long.class, reg.get("sourceIndexGid"));

        Map<String, Object> saved = saveBlockUseCase.saveBlockData(relUnit, BLOCK_KEY, Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of(
                        "DOCUMENT_NO", "记-2025-001",
                        "CERT_DATE", "2025-03-31",
                        "ENTRY_SUMY", "调整凭证测试",
                        "SUB_CODE", "6001",
                        "SUB_NAME", "主营业务成本",
                        "DEBIT_AMT", "12345.67",
                        "ADJUST_TYPE", "调增",
                        "ADJ_AMT", "234.56",
                        "REMARK", "CR-017 接入验证")))));
        assertTrue(Boolean.TRUE.equals(saved.get("changed")));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT DOCUMENT_NO, ENTRY_SUMY, DEBIT_AMT, ADJUST_TYPE, ADJ_AMT, PERIOD_KEY FROM " + TABLE +
                        " WHERE REL_UNIT_GID = ?", relUnit);
        assertEquals("记-2025-001", row.get("DOCUMENT_NO"));
        assertEquals("调整凭证测试", row.get("ENTRY_SUMY"));
        assertEquals(0, new java.math.BigDecimal("12345.67")
                .compareTo(new java.math.BigDecimal(String.valueOf(row.get("DEBIT_AMT")))));
        assertEquals(0, new java.math.BigDecimal("234.56")
                .compareTo(new java.math.BigDecimal(String.valueOf(row.get("ADJ_AMT")))));

        Map<String, Object> loaded = workspaceQuery.getMaterialDetail(relUnit, BLOCK_KEY, "TASK_PERIOD", 1, 20);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) loaded.get("data")).get("rows");
        assertEquals(1, rows.size());
        Map<String, Object> values = (Map<String, Object>) rows.get(0).get("values");
        assertEquals("记-2025-001", String.valueOf(values.get("DOCUMENT_NO")));
        assertEquals("调增", String.valueOf(values.get("ADJUST_TYPE")));
    }

    // 覆盖规则：FIX-W1-09 / D2 —— 8004 调整凭证表全部 81 列真实中文名与 DDL 列注释补正
    @Test
    @SuppressWarnings("unchecked")
    void adjustVoucher81ColumnsHaveRealChineseNamesAndDdlComments() {
        Map<String, Object> contract = JsonCodec.parseMap(jdbc.queryForObject(
                "SELECT CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = 8004 AND RESOURCE_KIND = 'ENTITY_CATALOG'",
                String.class));
        List<Map<String, Object>> columns = (List<Map<String, Object>>) contract.get("columns");
        assertEquals(81, columns.size());

        Map<String, String> nameByCode = new java.util.LinkedHashMap<>();
        for (Map<String, Object> col : columns) {
            String code = String.valueOf(col.get("code"));
            String name = col.get("name") == null ? "" : col.get("name").toString().trim();
            assertFalse(name.isEmpty(), "列中文名不能为空: " + code);
            assertNotEquals("调整凭证明细账记录表", name, "列中文名不得残留表名: " + code);
            assertNull(nameByCode.put(code, name), "列编码重复: " + code);
        }
        assertEquals(81, new java.util.HashSet<>(nameByCode.values()).size(), "81 列中文名不应存在重复");

        // 核验全部 10 个默认可见核心列中文名精确匹配快照口径
        assertEquals("凭证编号", nameByCode.get("DOCUMENT_NO"));
        assertEquals("凭证日期", nameByCode.get("CERT_DATE"));
        assertEquals("摘要", nameByCode.get("ENTRY_SUMY"));
        assertEquals("科目编号", nameByCode.get("SUB_CODE"));
        assertEquals("科目名称", nameByCode.get("SUB_NAME"));
        assertEquals("借方金额", nameByCode.get("DEBIT_AMT"));
        assertEquals("贷方金额", nameByCode.get("C_AMT_INCURR"));
        assertEquals("调整类型", nameByCode.get("ADJUST_TYPE"));
        assertEquals("调整后金额", nameByCode.get("ADJ_AMT"));
        assertEquals("调整原因及说明", nameByCode.get("REMARK"));

        // 核验 V18__fix_adj_certs_comments.sql 已同步补正 H2 全部 81 个业务列及 8 个系统列物理注释
        for (Map.Entry<String, String> entry : nameByCode.entrySet()) {
            String colComment = jdbc.queryForObject(
                    "SELECT REMARKS FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME = 'OOS_PC_AUDIT_ADJ_CERTS' AND COLUMN_NAME = ?",
                    String.class, entry.getKey());
            assertEquals(entry.getValue(), colComment, "H2 物理列注释应与实体目录中文名一致: " + entry.getKey());
        }
        for (String sysCol : List.of("AUDIT_ADJ_CERTS_GID", "TASK_GID", "DATA_VERSION_GID", "COMPID",
                "FOUNDER", "CRE_TIME", "LS_MODIFIER", "LAST_UP_TIME")) {
            String sysComment = jdbc.queryForObject(
                    "SELECT REMARKS FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME = 'OOS_PC_AUDIT_ADJ_CERTS' AND COLUMN_NAME = ?",
                    String.class, sysCol);
            assertNotNull(sysComment);
            assertFalse(sysComment.isBlank());
            assertNotEquals("调整凭证明细账记录表", sysComment, "系统列注释亦不得残留物理表名: " + sysCol);
        }
    }
}
