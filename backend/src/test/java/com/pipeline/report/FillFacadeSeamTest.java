package com.pipeline.report;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.fill.application.*;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;
import com.pipeline.report.module.fill.facade.InstanceLockPolicy;
import com.pipeline.report.module.fill.infra.EntityDataRepository;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:fillseam;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
class FillFacadeSeamTest {
    @Autowired EntityDataRepository entities;
    @Autowired MenuAuthPort users;

    @BeforeEach
    void login() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void logout() {
        UserContext.clear();
    }

    @Test
    void onlyRegisteredBusinessColumnsAreAllowed() {
        String table = "OOS_PC_ACCOUNT_ENTITY_REL";
        entities.requireColumns(table, List.of("ACC_BOOK_NAME"));
        assertThrows(BizException.class, () -> entities.requireColumns("OOS_PC_RPT_RESOURCE", List.of("RESOURCE_CODE")));
        assertThrows(BizException.class, () -> entities.requireColumns(table, List.of("REL_UNIT_GID")));
        assertThrows(BizException.class, () -> entities.requireColumns(table, List.of("ACC_BOOK_NAME = ?")));
    }

    @Autowired SaveBlockUseCase save;
    @Autowired FillDataFacade data;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired JdbcTemplate jdbc;

    @Test
    void savingTheSameBlockTwiceKeepsRevisions() {
        long id = material("FILL_SAVE").get(0);
        var result = save.saveBlockData(id, "D", payload("原值"));
        assertTrue(data.hasAnyBusinessData(id));
        var replay = save.saveBlockData(id, "D", payload("原值"));
        assertEquals(false, replay.get("changed"));
        assertEquals(result.get("dataRev"), replay.get("dataRev"));
        assertEquals(1, row(id).get("rowRev"));
    }

    private Map<String, Object> payload(String name) {
        return Map.of("rows", List.of(Map.of("recordKey", "R", "values", Map.of("name", name))));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> row(long id) {
        var block = Map.<String, Object>of("blockKey", "D", "tableType", "DETAIL", "storageMode", "DTL_JSON");
        var page = data.loadBlockRows(id, block, null, 1, 10);
        return ((List<Map<String, Object>>) page.get("rows")).get(0);
    }

    private List<Long> material(String code) {
        var draft = templateCatalogService.createTemplate(Map.of("tmplCode", code, "tmplName", code, "tableType", "DETAIL"));
        long version = ((Number) draft.get("tmplVersionGid")).longValue();
        var block = Map.of("blockKey", "D", "blockName", "合同", "tableType", "DETAIL", "storageMode", "DTL_JSON",
                "queryConfig", Map.of("allowMultiOrgSelect", true),
                "fields", List.of(Map.of("fieldKey", "F", "fieldCode", "name", "fieldName", "名称",
                        "dataType", "TEXT", "editable", true)));
        var saved = templateDraftService.saveDraft(version, Map.of("blocks", List.of(block)));
        templatePublishService.publishDraft(version, ((Number) saved.get("draftRev")).intValue(), code);
        var material = bindingUseCase.registerNewMaterial(1001L, code, code, "", version, List.of("ORG_EAST", "ORG_EAST_A"), false);
        return jdbc.queryForList("""
                SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT
                 WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? ORDER BY SOURCE_COMP_ID
                """, Long.class, material.get("sourceIndexGid"));
    }

    @Autowired SaveMultiOrgUseCase multi;

    @Test
    void lastUnitRowConflictRollsBackEarlierUnit() {
        var ids = material("FILL_MULTI").stream().sorted().toList();
        for (long id : ids) save.saveBlockData(id, "D", payload("原值"));
        var units = ids.stream().map(id -> Map.of("relUnitGid", id, "rows", List.of(Map.of(
                "recordKey", "R", "expectedRowRev", id.equals(ids.get(0)) ? 1 : 99,
                "values", Map.of("name", "新值"))))).toList();
        var error = assertThrows(BizException.class,
                () -> multi.saveMultiOrgBlockData(ids.get(0), "D", Map.of("units", units)));
        assertEquals("REV_CONFLICT", error.getCode());
        for (long id : ids) {
            assertEquals(Map.of("name", "原值"), row(id).get("values"));
            assertEquals(1, row(id).get("rowRev"));
        }
    }

    @Autowired InstanceStateUseCase state;

    @Test
    void stateChangesProtectDataAndPreserveNode() {
        long id = material("FILL_STATE").get(0);
        state.setBusinessState(id, "NO_BUSINESS", null);
        assertEquals("FORBIDDEN", assertThrows(BizException.class,
                () -> save.saveBlockData(id, "D", payload("阻断"))).getCode());
        state.setBusinessState(id, "HAS_DATA", null);
        assertEquals(true, state.reviewCopiedAggregation(id).get("copiedAggregationReviewed"));
        assertEquals(true, state.setSingleFreeze(id, true).get("effectiveFrozen"));
        assertEquals("DRAFT", state.setSingleFreeze(id, false).get("processNode"));
    }

    @Test
    void generatedWriteCannotBypassFreezeOrRevisions() {
        long id = material("FILL_GENERATED").get(0);
        var saved = data.saveGeneratedBlockData(id, "D", payload("已生成"));
        assertEquals(true, saved.get("changed"));
        var stale = new HashMap<>(payload("过期"));
        stale.put("expectedDataRev", 0);
        assertEquals("REV_CONFLICT", assertThrows(BizException.class,
                () -> data.saveGeneratedBlockData(id, "D", stale)).getCode());
        state.setSingleFreeze(id, true);
        assertEquals("FROZEN", assertThrows(BizException.class,
                () -> data.saveGeneratedBlockData(id, "D", payload("冻结后"))).getCode());
        assertEquals(Map.of("name", "已生成"), row(id).get("values"));
    }

    @Autowired com.pipeline.report.module.task.application.DataVersionUseCase versions;

    @Test
    void copyUsesTargetVersionAndRespectsFreeze() {
        long source = material("FILL_COPY").get(0);
        var version = versions.copyDataVersion(1001L, 2001L, "FCOPY", "复制测试", "", "fill-copy");
        long target = jdbc.queryForObject("SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT " +
                "WHERE DATA_VERSION_GID = ? AND COPIED_FROM_REL_UNIT_GID = ?", Long.class, version.get("dataVersionGid"), source);
        save.saveBlockData(source, "D", payload("复制前"));
        state.setSingleFreeze(target, true);
        assertEquals("FROZEN", assertThrows(BizException.class, () -> data.copyBlockData(source, target, "D")).getCode());
        state.setSingleFreeze(target, false);
        assertEquals(1, data.copyBlockData(source, target, "D"));
        assertEquals(Map.of("name", "复制前"), row(target).get("values"));
    }

    @Autowired org.springframework.transaction.support.TransactionTemplate transactions;

    @Test
    @SuppressWarnings("unchecked")
    void migrationRenamesByStableFieldKeyAndJoinsBindingTransaction() {
        long id = material("FILL_MIG").get(0);
        save.saveBlockData(id, "D", payload("保留"));
        long version = jdbc.queryForObject("SELECT TMPL_VERSION_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?", Long.class, id);
        var draft = templateDraftService.createDraftFromPublished(((Number) templateDraftService.getVersionDetail(version).get("tmplGid")).longValue(), version);
        long next = ((Number) draft.get("tmplVersionGid")).longValue();
        var blocks = (List<Map<String, Object>>) templateDraftService.getVersionDetail(next).get("blocks");
        ((List<Map<String, Object>>) blocks.get(0).get("fields")).get(0).put("fieldCode", "renamed");
        var saved = templateDraftService.saveDraft(next, Map.of("blocks", blocks));
        templatePublishService.publishDraft(next, ((Number) saved.get("draftRev")).intValue(), "fill-migrate");
        transactions.executeWithoutResult(tx -> {
            assertEquals(1, data.migrateBlockData(id, "D", version, next));
            assertEquals(Map.of("renamed", "保留"), row(id).get("values"));
            tx.setRollbackOnly();
        });
        assertEquals(Map.of("name", "保留"), row(id).get("values"));
    }

    @Autowired FillInstanceFacade instances;

    @Test
    void staleApprovalPointerIsRejectedUnderLock() {
        long id = material("FILL_POINTER").get(0);
        var error = assertThrows(BizException.class, () -> instances.withLockedInstances(
                List.of(id), InstanceLockPolicy.active("REPORT_FILL"), locked -> {
                    instances.updateApprovalPointer(id, -1L, new FillInstanceFacade.Submitted());
                    return null;
                }));
        assertEquals("REV_CONFLICT", error.getCode());
    }

    @Test
    void generatedOriginIsServerControlled() {
        long id = material("FILL_ORIGIN").get(0);
        assertThrows(BizException.class, () -> data.saveGeneratedBlockData(id, "D", payload("非法来源"),
                com.pipeline.report.kernel.guard.ChangeOrigin.SCHEMA_MIGRATION));
        assertFalse(data.hasAnyBusinessData(id));
    }

    @Test
    @SuppressWarnings("unchecked")
    void entityCopyRetainsExactAmountsAndCreatesIndependentRows() {
        var draft = templateCatalogService.createTemplate(Map.of("tmplCode", "FILL_ENT", "tmplName", "调整凭证",
                "scopeType", "COMMON", "blocks", List.of(Map.of("blockKey", "E", "blockName", "调整凭证",
                        "tableType", "DETAIL", "storageMode", "ENTITY", "businessType", "ENT_ADJ_VOUCHER", "resourceGid", 8004L))));
        long version = ((Number) draft.get("tmplVersionGid")).longValue();
        templatePublishService.publishDraft(version, ((Number) draft.get("draftRev")).intValue(), "FILL_ENT");
        var reg = bindingUseCase.registerNewMaterial(1001L, "FILL_ENT", "调整凭证", "", version, List.of("ORG_EAST"), false);
        long source = jdbc.queryForObject("SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT " +
                "WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ?", Long.class, reg.get("sourceIndexGid"));
        var copied = versions.copyDataVersion(1001L, 2001L, "FENT", "复制实体", "", "fill-ent");
        long target = jdbc.queryForObject("SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT " +
                "WHERE DATA_VERSION_GID = ? AND COPIED_FROM_REL_UNIT_GID = ?", Long.class, copied.get("dataVersionGid"), source);
        save.saveBlockData(source, "E", Map.of("rows", List.of(Map.of("recordKey", "R",
                "values", Map.of("DOCUMENT_NO", "记-01", "ADJ_AMT", "12345.67")))));
        assertEquals(1, data.copyBlockData(source, target, "E"));
        save.saveBlockData(source, "E", Map.of("deleteRecordKeys", List.of("R")));
        var block = ((List<Map<String, Object>>) templateDraftService.getVersionDetail(version).get("blocks")).get(0);
        var rows = (List<Map<String, Object>>) data.loadBlockRows(target, block, null, 1, 10).get("rows");
        var values = (Map<String, Object>) rows.get(0).get("values");
        assertEquals("记-01", values.get("DOCUMENT_NO"));
        assertEquals(0, new java.math.BigDecimal("12345.67").compareTo((java.math.BigDecimal) values.get("ADJ_AMT")));
    }
}
