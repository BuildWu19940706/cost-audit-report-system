package com.pipeline.report;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CR-011：数据编制列表中的虚拟穿透行按表号并入普通实例行排序，不再固定追加在末尾。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:virtual_row_order;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class VirtualDrilldownRowOrderTest {

    @Autowired
    private MenuAuthPort users;
    @Autowired
    private TemplateCatalogService templateCatalogService;
    @Autowired
    private TemplatePublishService templatePublishService;
    @Autowired
    private TemplateDraftService templateDraftService;
    @Autowired
    private BindingUseCase bindingUseCase;

    @Autowired
    private WorkspaceQueryService workspaceQuery;

    @BeforeEach
    void setUp() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    // @feature fill-workspace @rule AT75
    @Test
    @SuppressWarnings("unchecked")
    void virtualDrilldownRowSortsByCostMonitorIdWithNormalRows() {
        long version = publishDetailTemplate();
        bindingUseCase.registerNewMaterial(1001L, "VRT-900", "上级常规资料", "", version,
                List.of("ORG_HQ", "ORG_EAST"), false);
        bindingUseCase.registerNewMaterial(1001L, "VRT-100", "下级填报资料", "", version,
                List.of("ORG_EAST"), false);

        List<Map<String, Object>> items = (List<Map<String, Object>>)
                workspaceQuery.listMaterials(1001L, 2001L, List.of("ORG_HQ")).get("items");

        int virtualIndex = indexOf(items, "VRT-100");
        int normalIndex = indexOf(items, "VRT-900");
        assertTrue(virtualIndex >= 0 && normalIndex >= 0, "列表应同时包含虚拟穿透行与普通实例行");
        assertTrue(Boolean.TRUE.equals(items.get(virtualIndex).get("virtualDrilldown")),
                "下级填报资料在上级视图中应标记为虚拟穿透行");
        assertTrue(virtualIndex < normalIndex, "虚拟穿透行应按表号并入普通行排序，而不是固定追加在末尾");
    }

    @SuppressWarnings("unchecked")
    private long publishDetailTemplate() {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "VRT_BLK");
        block.put("blockName", "测试明细块");
        block.put("tableType", "DETAIL");
        block.put("storageMode", "DTL_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_NAME", "fieldCode", "name", "fieldName", "名称",
                        "dataType", "TEXT", "visible", true, "exportable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "amount", "fieldName", "金额",
                        "dataType", "NUMBER", "visible", true, "exportable", true)
        ));

        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "VRT_ORDER_TMPL", "tmplName", "虚拟行排序测试模板", "scopeType", "COMMON",
                "blocks", List.of(block)));
        long version = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> saved = templateDraftService.saveDraft(version, Map.of(
                "expectedDraftRev", created.get("draftRev"),
                "blocks", List.of(block)));
        templatePublishService.publishDraft(version, ((Number) saved.get("draftRev")).intValue(), "PUB-VRT-ORDER");
        return version;
    }

    private static int indexOf(List<Map<String, Object>> items, String code) {
        for (int i = 0; i < items.size(); i++) {
            if (code.equals(items.get(i).get("costMonitorId"))) return i;
        }
        return -1;
    }
}
