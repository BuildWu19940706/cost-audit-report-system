package com.pipeline.report;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:detail_add;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
class DetailManualAddControlTest {
    @Autowired MenuAuthPort users;
    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired BindingUseCase bindingUseCase;
    @Autowired FillDataFacade fillDataFacade;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    // @feature template-designer @rule AT70
    @Test
    @SuppressWarnings("unchecked")
    void newDetailBlockEnablesBothControlsByDefault() {
        UserContext.set(users.loadUserByUsername("admin"));
        var template = templateCatalogService.createTemplate(Map.of("tmplCode", "DETAIL_DEFAULT", "tmplName", "明细默认开关", "tableType", "DETAIL"));
        var blocks = (List<Map<String, Object>>) template.get("blocks");
        var config = (Map<?, ?>) blocks.get(0).get("queryConfig");
        assertEquals(true, config.get("allowManualAdd"));
        assertEquals(true, config.get("allowExcelImport"));
    }

    // @feature fill-workspace @rule AT70
    @ParameterizedTest
    @ValueSource(strings = {"DTL_JSON", "ENTITY"})
    @SuppressWarnings("unchecked")
    void restrictedDetailOnlyUpdatesAndDeletesExistingRowsInCurrentPeriod(String storage) {
        UserContext.set(users.loadUserByUsername("admin"));
        Map<String, Object> schema = "ENTITY".equals(storage)
                ? Map.of("storageMode", storage, "resourceGid", 8002L, "businessType", "SPECIAL_ASSET", "tableType", "DETAIL")
                : Map.of("storageMode", storage, "tableType", "DETAIL");
        var draft = templateCatalogService.createTemplate(Map.of("tmplCode", storage + "_MANUAL", "tmplName", "明细手动新增控制",
                "blocks", List.of(definition(schema, "LOCKED"), definition(schema, "LEGACY"))));
        var blocks = (List<Map<String, Object>>) draft.get("blocks");
        for (var block : blocks) {
            var queryConfig = new HashMap<String, Object>();
            if ("LOCKED".equals(block.get("blockKey"))) {
                queryConfig.put("allowManualAdd", false);
            } else if ("ENTITY".equals(storage)) {
                queryConfig.put("allowManualAdd", null);
            }
            block.put("queryConfig", queryConfig);
            if ("DTL_JSON".equals(storage)) {
                block.put("fields", List.of(Map.of("fieldKey", "FK_ASSET_NAME", "fieldCode", "ASSET_NAME",
                        "fieldName", "资产名称", "dataType", "TEXT")));
            }
        }
        long version = ((Number) draft.get("tmplVersionGid")).longValue();
        var saved = templateDraftService.saveDraft(version, Map.of("blocks", blocks));
        templatePublishService.publishDraft(version, ((Number) saved.get("draftRev")).intValue(), storage + "_MANUAL_PUB");
        var material = bindingUseCase.registerNewMaterial(1001L, storage + "_MAT", "明细手动新增控制", "", version, List.of("ORG_EAST", "ORG_NORTH"), false);
        // 本用例验证跨期间隔离，需将资料切换为按周期分份（CR-010）
        jdbc.update("UPDATE OOS_PC_SOURCE_INDEX SET IS_COM_ANN = 1 WHERE SOURCE_INDEX_GID = ?", material.get("sourceIndexGid"));
        String relSql = "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?";
        long rel = jdbc.queryForObject(relSql, Long.class, material.get("sourceIndexGid"), "ORG_EAST");
        long north = jdbc.queryForObject(relSql, Long.class, material.get("sourceIndexGid"), "ORG_NORTH");

        // 历史配置仍允许手动新增，受限块可以接收系统生成的业务行。
        saveBlockUseCase.saveBlockData(rel, "LEGACY", Map.of("periodKey", "YEAR:2025", "rows", List.of(row("OTHER_BLOCK", "其他块"))));
        fillDataFacade.saveGeneratedBlockData(rel, "LOCKED", Map.of("periodKey", "YEAR:2025", "rows", List.of(row("EDIT", "原值"), row("DELETE", "待删除"))), ChangeOrigin.FORMULA_CALC);
        fillDataFacade.saveGeneratedBlockData(rel, "LOCKED", Map.of("periodKey", "YEAR:2024", "rows", List.of(row("OTHER_PERIOD", "其他期间"))), ChangeOrigin.FORMULA_CALC);
        fillDataFacade.saveGeneratedBlockData(north, "LOCKED", Map.of("periodKey", "YEAR:2025", "rows", List.of(row("OTHER_UNIT", "其他单位"))), ChangeOrigin.FORMULA_CALC);

        Map<String, Object> original = fillDataFacade.loadBlockRows(rel, blocks.get(0), "TASK_PERIOD", 1, 20);
        Integer originalRevision = revision(rel);
        for (String key : Arrays.asList(null, "  ", "UNKNOWN", "OTHER_BLOCK", "OTHER_PERIOD", "OTHER_UNIT", "DELETE")) {
            BizException ex = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(rel, "LOCKED", Map.of(
                    "periodKey", "YEAR:2025",
                    "rows", List.of(row("EDIT", "编辑"), row(key, "尝试新增")), "deleteRecordKeys", List.of("DELETE"))));
            assertEquals("VALIDATION_ERROR", ex.getCode());
            assertEquals("模板已禁止该明细块手动新增明细行", ex.getMessage());
            assertEquals(original, fillDataFacade.loadBlockRows(rel, blocks.get(0), "TASK_PERIOD", 1, 20));
            assertEquals(originalRevision, revision(rel));
        }
        var result = saveBlockUseCase.saveBlockData(rel, "LOCKED", Map.of("periodKey", "YEAR:2025", "rows", List.of(row("EDIT", "编辑")),
                "deleteRecordKeys", List.of("DELETE", "OTHER_PERIOD")));
        assertEquals(1, result.get("deletedCount"));
        assertEquals(1, result.get("upsertedCount"));
        var remaining = (List<Map<String, Object>>) fillDataFacade.loadBlockRows(rel, blocks.get(0), "TASK_PERIOD", 1, 20).get("rows");
        assertEquals(1, remaining.size());
        assertEquals("EDIT", remaining.get(0).get("recordKey"));
        assertEquals("编辑", ((Map<?, ?>) remaining.get(0).get("values")).get("ASSET_NAME"));
        assertEquals(1, fillDataFacade.loadBlockRows(rel, blocks.get(0), "YEAR:2024", 1, 20).get("total"));
    }

    private Integer revision(long rel) {
        return jdbc.queryForObject("SELECT DATA_REV FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?", Integer.class, rel);
    }

    // @feature fill-workspace @rule AT70
    @Test
    @SuppressWarnings("unchecked")
    void unrestrictedDetailDeleteIsScopedToCurrentPeriod() {
        UserContext.set(users.loadUserByUsername("admin"));
        Map<String, Object> schema = Map.of("storageMode", "DTL_JSON", "tableType", "DETAIL");
        var draft = templateCatalogService.createTemplate(Map.of("tmplCode", "DTL_PERIOD_SCOPE", "tmplName", "明细期间隔离",
                "blocks", List.of(definition(schema, "OPEN"))));
        var blocks = (List<Map<String, Object>>) draft.get("blocks");
        blocks.get(0).put("queryConfig", new HashMap<String, Object>());
        blocks.get(0).put("fields", List.of(Map.of("fieldKey", "FK_ASSET_NAME", "fieldCode", "ASSET_NAME",
                "fieldName", "资产名称", "dataType", "TEXT")));
        long version = ((Number) draft.get("tmplVersionGid")).longValue();
        var saved = templateDraftService.saveDraft(version, Map.of("blocks", blocks));
        templatePublishService.publishDraft(version, ((Number) saved.get("draftRev")).intValue(), "DTL_PERIOD_SCOPE_PUB");
        var material = bindingUseCase.registerNewMaterial(1001L, "DTL_PERIOD_SCOPE_MAT", "明细期间隔离", "", version, List.of("ORG_EAST"), false);
        jdbc.update("UPDATE OOS_PC_SOURCE_INDEX SET IS_COM_ANN = 1 WHERE SOURCE_INDEX_GID = ?", material.get("sourceIndexGid"));
        long rel = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'",
                Long.class, material.get("sourceIndexGid"));

        saveBlockUseCase.saveBlockData(rel, "OPEN", Map.of("periodKey", "TASK_PERIOD", "rows", List.of(row(null, "本期合同"))));
        String key = jdbc.queryForObject(
                "SELECT RECORD_KEY FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = 'OPEN' AND PERIOD_KEY = 'YEAR:2025'",
                String.class, rel);

        // F04：在其他期间按本期主键删除时，不得跨期间删掉本期明细行
        var result = saveBlockUseCase.saveBlockData(rel, "OPEN", Map.of("periodKey", "YEAR:2024", "deleteRecordKeys", List.of(key)));
        assertEquals(0, result.get("deletedCount"));
        assertEquals(1, fillDataFacade.loadBlockRows(rel, blocks.get(0), "TASK_PERIOD", 1, 20).get("total"));
    }

    private Map<String, Object> definition(Map<String, Object> schema, String key) {
        Map<String, Object> block = new HashMap<>(schema);
        block.put("blockKey", key);
        block.put("blockName", key);
        return block;
    }

    private Map<String, Object> row(String key, String name) {
        var row = new HashMap<String, Object>();
        if (key != null) row.put("recordKey", key);
        row.put("values", Map.of("ASSET_NAME", name));
        return row;
    }
}
