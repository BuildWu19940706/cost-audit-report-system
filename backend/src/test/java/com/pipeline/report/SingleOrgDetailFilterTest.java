package com.pipeline.report;

import com.jayway.jsonpath.JsonPath;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateCatalogService;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.shared.identity.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:single_filter;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class SingleOrgDetailFilterTest {
    @Autowired MockMvc mvc;
    @Autowired MenuAuthPort users;
    @Autowired TemplateCatalogService catalog;
    @Autowired TemplateDraftService drafts;
    @Autowired TemplatePublishService publisher;
    @Autowired BindingUseCase bindings;
    @Autowired SaveBlockUseCase saves;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    // @feature fill-workspace @rule AT91
    @ParameterizedTest
    @ValueSource(strings = {"DTL_JSON", "ENTITY"})
    void filtersBeforePagingAndKeepsTabCount(String storage) throws Exception {
        // AT91 同一查询应命中两个区间端点，页签仍统计全部六行。
        String url = prepare(storage);
        String filters = """
                {"ADJUST_TYPE":"调增","ENTRY_SUMY":"abc","ADJ_AMT_min":"10.1","ADJ_AMT_max":"10.2"}
                """;
        Set<String> names = new HashSet<>();
        for (int page : List.of(-1, 2)) {
            var result = mvc.perform(get(url).param("blockKey", "B").param("filtersJson", filters)
                            .param("pageNum", String.valueOf(page)).param("pageSize", "1"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.data.total").value(2))
                    .andExpect(jsonPath("$.data.blockRowCounts.B").value(6))
                    .andExpect(jsonPath("$.data.data.pageNum").value(Math.max(1, page)))
                    .andExpect(jsonPath("$.data.data.page").value(Math.max(1, page)))
                    .andExpect(jsonPath("$.data.data.pageSize").value(1))
                    .andExpect(jsonPath("$.data.data.rows.length()").value(1))
                    .andReturn();
            names.add(JsonPath.read(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8),
                    "$.data.data.rows[0].values.ENTRY_SUMY"));
        }
        assertEquals(Set.of("记录AbC下限", "记录ABC上限"), names);
        mvc.perform(get(url).param("filtersJson", "{\"ADJUST_TYPE\":\"  \",\"ENTRY_SUMY\":null}")
                        .param("pageNum", "2").param("pageSize", "4"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.data.total").value(6))
                .andExpect(jsonPath("$.data.data.rows.length()").value(2));
        mvc.perform(get(url).param("filtersJson", filters).param("pageNum", "2147483647").param("pageSize", "10000"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.data.total").value(2))
                .andExpect(jsonPath("$.data.data.rows.length()").value(0));
        mvc.perform(get(url).param("filtersJson", "[]"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @SuppressWarnings("unchecked")
    private String prepare(String storage) {
        UserContext.set(users.loadUserByUsername("admin"));
        boolean entity = "ENTITY".equals(storage);
        Map<String, Object> block = entity
                ? Map.of("blockKey", "B", "blockName", "调整凭证", "tableType", "DETAIL", "storageMode", storage,
                         "businessType", "ENT_ADJ_VOUCHER", "resourceGid", 8004L)
                : Map.of("blockKey", "B", "blockName", "调整凭证", "tableType", "DETAIL", "storageMode", storage);
        var template = catalog.createTemplate(Map.of("tmplCode", "SINGLE_FILTER", "tmplName", "调整凭证",
                "scopeType", "COMMON", "blocks", List.of(block)));
        long version = ((Number) template.get("tmplVersionGid")).longValue();
        var blocks = (List<Map<String, Object>>) drafts.getVersionDetail(version).get("blocks");
        var modes = Map.of("ENTRY_SUMY", "LIKE", "ADJUST_TYPE", "EQ", "ADJ_AMT", "RANGE");
        if (entity) {
            var fields = (List<Map<String, Object>>) blocks.get(0).get("fields");
            for (var field : fields) {
                String mode = modes.get(field.get("fieldCode"));
                if (mode == null) continue;
                field.put("queryable", true);
                field.put("queryMode", mode);
            }
        } else {
            blocks.get(0).put("fields", modes.entrySet().stream().map(e -> Map.of(
                    "fieldKey", "B_" + e.getKey(), "fieldCode", e.getKey(), "fieldName", e.getKey(),
                    "dataType", "TEXT", "queryable", true, "queryMode", e.getValue())).toList());
        }
        var saved = drafts.saveDraft(version, Map.of("blocks", blocks));
        publisher.publishDraft(version, ((Number) saved.get("draftRev")).intValue(), "PUB-SINGLE");
        var material = bindings.registerNewMaterial(1001L, "SINGLE-MAT", "调整凭证", "", version, List.of("ORG_EAST"), false);
        long id = jdbc.queryForObject("SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 " +
                "AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'", Long.class, material.get("sourceIndexGid"));
        saves.saveBlockData(id, "B", Map.of("rows", List.of(
                row("其他", "调增", "10.1"), row("记录AbC", "调增项", "10.1"),
                row("记录AbC", "调增", "10.09"), row("记录AbC", "调增", "10.21"),
                row("记录AbC下限", "调增", "10.1"), row("记录ABC上限", "调增", "10.2"))));
        return "/api/v1/materials/" + id;
    }

    private Map<String, Object> row(String name, String type, String amount) {
        return Map.of("values", Map.of("ENTRY_SUMY", name, "ADJUST_TYPE", type, "ADJ_AMT", amount));
    }
}
