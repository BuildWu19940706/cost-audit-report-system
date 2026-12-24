package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CR-006 批次 2（4.7 移除编报单位）回归用例：读取侧范围过滤、移除前置校验、重新加入数据回归。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr006_scope;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
class Cr006ScopeArchivalTest {

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private FillDataFacade fillDataFacade;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void loginAdmin() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    // 覆盖规则：AT68 / F04 —— 移除单位后读取侧不再返回、写入被拒，重新加入后数据原样回归
    @Test
    @SuppressWarnings("unchecked")
    void removedUnitDisappearsFromMaterialListAndReturnsOnRejoin() {
        String code = "CR006_SCOPE_ARCHIVE";
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code, "tmplName", "移除编报单位用例", "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = List.of(detailBlock());
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        Map<String, Object> material = bindingUseCase.registerNewMaterial(1001L, code, "移除编报单位用例", "",
                verGid, List.of("ORG_EAST", "ORG_NORTH"), false);
        long sourceIndexGid = ((Number) material.get("sourceIndexGid")).longValue();
        long bindingGid = jdbc.queryForObject(
                "SELECT BINDING_GID FROM OOS_PC_RPT_TASK_BINDING WHERE TASK_GID = 1001 AND SOURCE_INDEX_GID = ?",
                Long.class, sourceIndexGid);
        long northRel = relUnitGid(2001L, sourceIndexGid, "ORG_NORTH");

        saveBlockUseCase.saveBlockData(northRel, "BLK_DTL", Map.of("rows",
                List.of(Map.of("values", Map.of("contractNo", "N-1", "revenueAmt", "88")))));
        assertEquals(2, materialCount(code, List.of("ORG_EAST", "ORG_NORTH")));

        // 移除 ORG_NORTH：读取侧严格过滤，被移除单位不再出现在编制列表
        bindingUseCase.updateBindingConfig(bindingGid, List.of("ORG_EAST"), null);
        assertEquals(0, materialCount(code, List.of("ORG_NORTH")));
        BizException writeEx = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(northRel, "BLK_DTL",
                Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "N-2", "revenueAmt", "99"))))));
        assertEquals("FORBIDDEN", writeEx.getCode());

        // 重新加入：历史数据原样回归且可继续写入
        bindingUseCase.updateBindingConfig(bindingGid, List.of("ORG_EAST", "ORG_NORTH"), null);
        assertEquals(2, materialCount(code, List.of("ORG_EAST", "ORG_NORTH")));
        Map<String, Object> rows = fillDataFacade.loadBlockRows(northRel, blocks.get(0), "TASK_PERIOD", 1, 20);
        assertEquals(1, ((List<?>) rows.get("rows")).size());
        assertEquals("N-1", ((Map<String, Object>) ((List<Map<String, Object>>) rows.get("rows")).get(0).get("values")).get("contractNo"));
        Map<String, Object> rewrite = saveBlockUseCase.saveBlockData(northRel, "BLK_DTL",
                Map.of("rows", List.of(Map.of("values", Map.of("contractNo", "N-3", "revenueAmt", "77")))));
        assertEquals(true, rewrite.get("changed"));
    }

    // 覆盖规则：AT66 —— 审批中的单位禁止移出编报范围，避免轮次卡死
    @Test
    void removingUnitUnderApprovalIsRejected() {
        String code = "CR006_SCOPE_APPROVING";
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code, "tmplName", "审批中移除用例", "scopeType", "COMMON"));
        long verGid = ((Number) created.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> blocks = List.of(detailBlock());
        Map<String, Object> saved = templateDraftService.saveDraft(verGid, Map.of("blocks", blocks));
        templatePublishService.publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        Map<String, Object> material = bindingUseCase.registerNewMaterial(1001L, code, "审批中移除用例", "",
                verGid, List.of("ORG_EAST", "ORG_NORTH"), false);
        long sourceIndexGid = ((Number) material.get("sourceIndexGid")).longValue();
        long bindingGid = jdbc.queryForObject(
                "SELECT BINDING_GID FROM OOS_PC_RPT_TASK_BINDING WHERE TASK_GID = 1001 AND SOURCE_INDEX_GID = ?",
                Long.class, sourceIndexGid);
        long northRel = relUnitGid(2001L, sourceIndexGid, "ORG_NORTH");

        // 构造"该单位正在审批中"的现场：当前轮次节点推进到管理段审核
        jdbc.update("UPDATE OOS_PC_RPT_APPROVAL_ROUND SET PROCESS_NODE = 'MGMT_AUDIT' " +
                "WHERE ROUND_GID = (SELECT CURRENT_ROUND_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID = ?)", northRel);

        BizException blocked = assertThrows(BizException.class, () ->
                bindingUseCase.updateBindingConfig(bindingGid, List.of("ORG_EAST"), null));
        assertEquals("VALIDATION_ERROR", blocked.getCode());
        assertTrue(blocked.getMessage().contains("请先撤回或退回该单位资料后再移出编报范围"), blocked.getMessage());
        assertTrue(blocked.getMessage().contains("ORG_NORTH"), blocked.getMessage());

        // 范围未被部分停用：被拒后 ORG_NORTH 仍在有效范围内
        Integer active = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_MATERIAL_SCOPE WHERE BINDING_GID = ? AND SOURCE_COMP_ID = 'ORG_NORTH' AND IS_ACTIVE = 1",
                Integer.class, bindingGid);
        assertEquals(1, active);
    }

    @SuppressWarnings("unchecked")
    private int materialCount(String code, List<String> compIds) {
        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, compIds);
        return (int) ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> code.equals(item.get("costMonitorId")))
                .filter(item -> !Boolean.TRUE.equals(item.get("virtualDrilldown")))
                .count();
    }

    private long relUnitGid(long dataVersionGid, long sourceIndexGid, String compId) {
        return jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = ? AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                Long.class, dataVersionGid, sourceIndexGid, compId);
    }

    private Map<String, Object> detailBlock() {
        Map<String, Object> block = new HashMap<>();
        block.put("blockKey", "BLK_DTL");
        block.put("blockName", "合同明细");
        block.put("tableType", "DETAIL");
        block.put("storageMode", "DTL_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "FK_CNO", "fieldCode", "contractNo", "fieldName", "合同号", "dataType", "TEXT", "visible", true, "editable", true),
                Map.of("fieldKey", "FK_AMT", "fieldCode", "revenueAmt", "fieldName", "收入金额", "dataType", "NUMBER", "visible", true, "editable", true)
        ));
        return block;
    }
}
