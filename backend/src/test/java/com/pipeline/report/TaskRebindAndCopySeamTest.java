package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.task.application.DataVersionUseCase;
import com.pipeline.report.module.task.facade.TaskFacade;
import com.pipeline.report.shared.jdbc.JsonCodec;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:t19;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("local")
class TaskRebindAndCopySeamTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired MenuAuthPort users;
    @Autowired TemplateDraftService templateDraftService;
    @Autowired TemplateCatalogService templateCatalogService;
    @Autowired TemplatePublishService templatePublishService;
    @Autowired TaskFacade metadata;
    @Autowired BindingUseCase bindings;
    @Autowired DataVersionUseCase versions;
    @Autowired SaveBlockUseCase saveBlockUseCase;
    @SpyBean FillDataFacade data;

    @BeforeEach
    void login() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clear() {
        UserContext.clear();
    }

    private JsonNode postJson(String path, Map<String, ?> request) throws Exception {
        var response = mvc.perform(post("/api/v1" + path).header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(request)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return mapper.readTree(response.getContentAsByteArray()).get("data");
    }

    @SuppressWarnings("unchecked")
    private long publish(Map<String, Object> draft, String code) {
        long id = ((Number) draft.get("tmplVersionGid")).longValue();
        var blocks = (List<Map<String, Object>>) draft.get("blocks");
        blocks.get(0).put("fields", List.of(Map.of("fieldKey", "AMOUNT", "fieldCode", code, "fieldName", "金额",
                "dataType", "NUMBER", "visible", true, "editable", true)));
        var saved = templateDraftService.saveDraft(id, Map.of("blocks", blocks));
        templatePublishService.publishDraft(id, ((Number) saved.get("draftRev")).intValue(), "T19-" + id);
        return id;
    }

    private Map<String, Object> draft(String code) {
        return templateCatalogService.createTemplate(Map.of("tmplCode", code, "tmplName", code, "scopeType", "COMMON",
                "blocks", List.of(Map.of("blockKey", "B", "blockName", "明细", "tableType", "DETAIL", "storageMode", "DTL_JSON"))));
    }

    private long instance(long index, long version) {
        return jdbc.queryForObject("""
                SELECT u.REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT u
                JOIN OOS_PC_RPT_APPROVAL_ROUND r ON r.ROUND_GID = u.CURRENT_ROUND_GID AND r.REL_UNIT_GID = u.REL_UNIT_GID
                WHERE u.SOURCE_INDEX_GID = ? AND u.DATA_VERSION_GID = ? AND r.PROCESS_NODE = 'DRAFT' AND r.ROUND_STATE = 'OPEN'
                """, Long.class, index, version);
    }

    @Test
    void existingMaterialBindsOnceAndReturnsVersionMetadata() throws Exception {
        long index = 7123456789012345678L;
        long template = publish(draft("T19_INITIAL"), "amt");
        jdbc.update("""
                INSERT INTO OOS_PC_SOURCE_INDEX (SOURCE_INDEX_GID, TASK_GID, COST_MONITOR_ID, PRJ_NAME, LABEL_NAME,
                IS_NOT_CLCT, COMP_ID, CRE_TIME, FOUNDER, LS_MODIFIER, LAST_UP_TIME)
                VALUES (?, 1001, 'T19-C', '首次绑定', '101 调查表', 0, 'ORG_HQ', CURRENT_TIMESTAMP, 'admin', 'admin', CURRENT_TIMESTAMP)
                """, index);
        var result = postJson("/tasks/1001/bindings", Map.of("sourceIndexGid", String.valueOf(index),
                "tmplVersionGid", String.valueOf(template), "scopeCompIds", List.of("ORG_EAST")));
        assertEquals(String.valueOf(template), result.get("tmplVersionGid").textValue());
        assertEquals(1, result.get("bindingRev").intValue());
        assertEquals(index, metadata.binding(result.get("bindingGid").asLong()).orElseThrow().sourceIndexGid());
        assertTrue(instance(index, 2001) > 0);
        var response = mvc.perform(get("/api/v1/tasks/1001/data-versions").header("X-User", "admin"))
                .andExpect(status().isOk()).andReturn().getResponse();
        var first = mapper.readTree(response.getContentAsByteArray()).at("/data/0");
        assertEquals("2001", first.get("dataVersionGid").textValue());
        assertTrue(first.get("isDefault").isBoolean());
        assertTrue(first.get("creTime").isTextual());
    }

    @Test
    void firstBindingFrozenPreviewAndExactRebind() throws Exception {
        var draft = draft("T19_EXACT");
        long v1 = publish(draft, "beforeAmt");
        var created = postJson("/tasks/1001/materials", Map.of("costMonitorId", "T19-A", "materialName", "换版",
                "tmplVersionGid", String.valueOf(v1), "scopeCompIds", List.of("ORG_EAST")));
        assertTrue(created.get("bindingGid").isTextual());
        long binding = created.get("bindingGid").asLong();
        assertEquals(1, metadata.binding(binding).orElseThrow().bindingRev());
        long id = instance(created.get("sourceIndexGid").asLong(), 2001);
        login();
        saveBlockUseCase.saveBlockData(id, "B", Map.of("periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("beforeAmt", "1")))));
        // 旧版 DATA_JSON 中的裸数必须经真实改码路径重写。
        String exact = "123456789012345678.123456789";
        jdbc.update("UPDATE OOS_PC_RPT_DTL_DATA SET DATA_JSON = ? WHERE REL_UNIT_GID = ?",
                "{\"beforeAmt\":" + exact + "}", id);
        long v2 = publish(templateDraftService.createDraftFromPublished(((Number) draft.get("tmplGid")).longValue(), v1), "afterAmt");
        versions.setVersionFreeze(2001L, true);
        String path = "/bindings/" + binding;
        var request = Map.of("targetVersionGid", String.valueOf(v2));
        var blocked = postJson(path + "/preview", request);
        assertFalse(blocked.get("canAdopt").asBoolean());
        var gid = blocked.at("/frozenBlockers/0/relUnitGid");
        assertTrue(gid.isTextual());
        assertEquals(19, gid.asText().length());
        assertEquals(String.valueOf(id), gid.asText());
        login();
        versions.setVersionFreeze(2001L, false);
        var preview = postJson(path + "/preview", request);
        assertEquals("afterAmt", preview.at("/diff/blocks/B/renamedCodeMap/beforeAmt").asText());
        var result = postJson(path + "/adopt", Map.of("migrationGid", preview.get("migrationGid").asText()));
        assertEquals("COMMITTED", result.get("status").asText());
        assertEquals(v2, metadata.binding(binding).orElseThrow().tmplVersionGid());
        var values = JsonCodec.parseMapExact(jdbc.queryForObject(
                "SELECT DATA_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ?", String.class, id));
        assertEquals(new BigDecimal(exact), values.get("afterAmt"));
        assertFalse(values.containsKey("beforeAmt"));
    }

    @Test
    void copyRollsBackVersionInstancesRoundsAndLedgerThenRetries() throws Exception {
        long template = publish(draft("T19_COPY"), "amt");
        var created = bindings.registerNewMaterial(1001L, "T19-B", "复制", "", template, List.of("ORG_EAST"), false);
        long index = (Long) created.get("sourceIndexGid");
        long source = instance(index, 2001);
        saveBlockUseCase.saveBlockData(source, "B", Map.of("periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("amt", "123.45")))));
        var counts = counts();
        FillDataFacade spy = org.springframework.test.util.AopTestUtils.getUltimateTargetObject(data);
        doThrow(new IllegalStateException("复制行失败")).doCallRealMethod().when(spy).copyVersionRows(eq(source), anyLong());
        assertThrows(IllegalStateException.class, () -> versions.copyDataVersion(1001L, 2001L, "T19", "复制", null, "T19-COPY"));
        assertEquals(counts, counts());
        var copy = versions.copyDataVersion(1001L, 2001L, "T19", "复制", null, "T19-COPY");
        long version = (Long) copy.get("dataVersionGid");
        long target = instance(index, version);
        var replay = postJson("/tasks/1001/data-versions/copy", Map.of("fromVersionGid", "2001",
                "calVersion", "T19", "versionName", "复制", "requestId", "T19-COPY"));
        assertEquals(String.valueOf(version), replay.get("dataVersionGid").textValue());
        assertEquals("2001", replay.get("copiedFromVersionGid").textValue());
        verify(spy).copyVersionRows(source, target);
        assertNotEquals(source, target);
        assertEquals(1001L, metadata.version(version).orElseThrow().taskGid());
        assertEquals("COMMITTED", jdbc.queryForObject("""
                SELECT x.EXEC_STATE FROM OOS_PC_RPT_EXECUTION x JOIN OOS_PC_RPT_VERSION_EXT e ON x.EXEC_GID = e.COPY_EXEC_GID
                WHERE e.DATA_VERSION_GID = ? AND e.COPY_STATE = 'READY'
                """, String.class, version));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ?", Integer.class, target));
    }

    private List<Integer> counts() {
        return List.of("AUDIT_DATA_VERSION", "RPT_VERSION_EXT", "SOURCE_IND_REL_UNIT", "RPT_APPROVAL_ROUND",
                        "RPT_DTL_DATA", "RPT_EXECUTION", "RPT_CHANGE_LOG").stream()
                .map(table -> jdbc.queryForObject("SELECT COUNT(*) FROM OOS_PC_" + table, Integer.class)).toList();
    }

    @Test
    void taskWritesOnlyOwnedTables() throws Exception {
        var write = Pattern.compile("(?i)\\b(?:INSERT INTO|UPDATE|DELETE FROM|MERGE INTO)\\s+(OOS_PC_\\w+)");
        var owned = java.util.Set.of("OOS_PC_AUDIT_TASKS", "OOS_PC_AUDIT_TASK_SCOPE", "OOS_PC_AUDIT_DATA_VERSION",
                "OOS_PC_RPT_VERSION_EXT", "OOS_PC_SOURCE_INDEX", "OOS_PC_RPT_TASK_BINDING",
                "OOS_PC_RPT_MATERIAL_SCOPE", "OOS_PC_RPT_MIGRATION");
        try (var paths = Files.walk(Path.of("src/main/java/com/pipeline/report/module/task"))) {
            for (Path file : paths.filter(p -> p.toString().endsWith(".java")).toList()) {
                var matcher = write.matcher(Files.readString(file));
                while (matcher.find()) assertTrue(owned.contains(matcher.group(1)), file + " " + matcher.group());
            }
        }
    }
}
