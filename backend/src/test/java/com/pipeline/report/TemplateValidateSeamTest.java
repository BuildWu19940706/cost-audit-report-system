package com.pipeline.report;
import com.pipeline.report.module.fill.application.SaveBlockUseCase;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.query.application.WorkspaceQueryService;
import com.pipeline.report.engine.grid.HeaderAssembler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:seam_tmpl_validate;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("local")
@Transactional
class TemplateValidateSeamTest {

    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private SaveBlockUseCase saveBlockUseCase;
    @Autowired private WorkspaceQueryService workspaceQuery;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @BeforeEach
    void loginAdmin() {
        UserContext.set(users.loadUserByUsername("admin"));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    // 覆盖规则：AT35 / AT37 / M02 / AT26 / AT28
    @Test
    @SuppressWarnings("unchecked")
    void entityPhysicalConstraintsTemplateCopyAndDuplicateLeafReorderingWorkAsSpecified() {
        // 1. AT35 / AT37：实体明细表物理文本长度与数值精度约束拦截
        Map<String, Object> entityTmpl = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "TV_ENTITY_CONSTR",
                "tmplName", "实体物理约束测试表",
                "scopeType", "COMMON",
                "blocks", List.of(Map.of(
                        "blockKey", "BLK_ENT",
                        "blockName", "特殊资产",
                        "tableType", "DETAIL",
                        "storageMode", "ENTITY",
                        "businessType", "SPECIAL_ASSET",
                        "resourceGid", 8002L
                ))
        ));
        long entVerGid = ((Number) entityTmpl.get("tmplVersionGid")).longValue();
        List<Map<String, Object>> entBlocks = (List<Map<String, Object>>) entityTmpl.get("blocks");
        List<Map<String, Object>> entFields = (List<Map<String, Object>>) entBlocks.get(0).get("fields");
        Map<String, Object> codeField = entFields.stream()
                .filter(f -> "ASSET_CODE".equals(f.get("fieldCode"))).findFirst().orElseThrow();
        Map<String, Object> amtField = entFields.stream()
                .filter(f -> "ACC_ASSE_ORI_VAL".equals(f.get("fieldCode"))).findFirst().orElseThrow();
        int maxCodeLen = ((Number) codeField.get("maxLength")).intValue();
        int amtScale = ((Number) amtField.get("scale")).intValue();

        templatePublishService.publishDraft(entVerGid, ((Number) entityTmpl.get("draftRev")).intValue(), "PUB-TV-ENT");
        bindingUseCase.registerNewMaterial(1001L, "TV-ENT-01", "实体约束资料", "", entVerGid, List.of("ORG_EAST"), false);
        long rel = findRelUnitGid("TV-ENT-01", "ORG_EAST");

        // 超长文本拦截
        String overLongCode = "A".repeat(maxCodeLen + 5);
        BizException lenEx = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(rel, "BLK_ENT", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("ASSET_CODE", overLongCode, "ASSET_NAME", "压气站")))
        )));
        assertEquals("TYPE_CONSTRAINT", lenEx.getCode());

        // 超小数位拦截
        String overScaleAmt = "10." + "1".repeat(amtScale + 2);
        BizException scaleEx = assertThrows(BizException.class, () -> saveBlockUseCase.saveBlockData(rel, "BLK_ENT", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("ASSET_CODE", "OK-01", "ASSET_NAME", "压气站", "ACC_ASSE_ORI_VAL", overScaleAmt)))
        )));
        assertEquals("TYPE_CONSTRAINT", scaleEx.getCode());

        // 2. M02：模板复制完整继承结构且独立于原模板
        Map<String, Object> copied = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "TV_ENTITY_COPY",
                "tmplName", "实体物理约束副本",
                "scopeType", "COMMON",
                "copyFromVersionGid", entVerGid
        ));
        assertEquals("DRAFT", copied.get("versionState"));
        List<Map<String, Object>> copiedBlocks = (List<Map<String, Object>>) copied.get("blocks");
        assertEquals(1, copiedBlocks.size());
        assertEquals("ENTITY", copiedBlocks.get(0).get("storageMode"));
        assertEquals(entFields.size(), ((List<?>) copiedBlocks.get(0).get("fields")).size());

        // 3. AT26 / AT28：不连续同名分组防误合并 + 多个同名叶列改序保持 fieldKey 顺序
        List<Map<String, Object>> reordered = List.of(
                Map.of("fieldKey", "FK_2024_REV", "fieldName", "收入", "headerPath", "2024年", "visible", true, "exportable", true),
                Map.of("fieldKey", "FK_OTHER", "fieldName", "备注", "headerPath", "其他", "visible", true, "exportable", true),
                Map.of("fieldKey", "FK_2023_REV", "fieldName", "收入", "headerPath", "2024年", "visible", true, "exportable", true)
        );
        HeaderAssembler.AssembledHeader assembled = HeaderAssembler.assemble(reordered, false);
        assertEquals(3, assembled.groupLevels().get(0).size()); // 两个不连续的 "2024年" 不合并
        assertEquals(List.of("收入", "备注", "收入"), assembled.leafTitles());
        assertEquals(List.of("FK_2024_REV", "FK_OTHER", "FK_2023_REV"), assembled.leafFieldKeys());
    }

    // 覆盖规则：FIX-W1-08 —— 复制已发布模板保留新模板编码/名称/manifest 且不递增草稿修订号
    @Test
    @SuppressWarnings("unchecked")
    void copyFromPublishedPreservesNewTemplateNameAndCode() {
        Map<String, Object> src = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "TV_SRC_PUB",
                "tmplName", "源已发布模板",
                "reportTitle", "源表标题",
                "unitInfo", "单位：亿元",
                "instructions", "源表填报说明",
                "scopeType", "COMMON"
        ));
        long srcVerGid = ((Number) src.get("tmplVersionGid")).longValue();
        templatePublishService.publishDraft(srcVerGid, ((Number) src.get("draftRev")).intValue(), "PUB-TV-SRC");

        Map<String, Object> copied = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "TV_NEW_COPY",
                "tmplName", "新复制模板名称",
                "scopeType", "COMMON",
                "copyFromVersionGid", srcVerGid
        ));
        assertEquals("TV_NEW_COPY", copied.get("tmplCode"));
        assertEquals("新复制模板名称", copied.get("tmplName"));
        assertEquals(1, ((Number) copied.get("draftRev")).intValue(), "新建复制草稿 DRAFT_REV 应保持为 1");

        Map<String, Object> manifest = (Map<String, Object>) copied.get("manifest");
        assertEquals("TV_NEW_COPY", manifest.get("tmplCode"));
        assertEquals("新复制模板名称", manifest.get("tmplName"));
        assertEquals("新复制模板名称", manifest.get("reportTitle"));
        assertEquals("单位：亿元", manifest.get("unitInfo"), "未显式传 unitInfo 时继承源模板值");
        assertEquals("源表填报说明", manifest.get("instructions"), "未显式传 instructions 时继承源模板值");

        long copiedVerGid = ((Number) copied.get("tmplVersionGid")).longValue();
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_CHANGE_LOG WHERE OBJECT_TYPE = 'TEMPLATE_SAVE' AND OBJECT_KEY = ?",
                Integer.class, String.valueOf(copiedVerGid)), "复制内容不应额外写 TEMPLATE_SAVE 审计");

        // 显式传空串 instructions="" 应按调用方意图清空，不被源模板覆盖
        Map<String, Object> clearedCopy = templateCatalogService.createTemplate(Map.of(
                "tmplCode", "TV_NEW_COPY_EMPTY_INSTR",
                "tmplName", "显式清空说明复制模板",
                "reportTitle", "自定义标题",
                "instructions", "",
                "scopeType", "COMMON",
                "copyFromVersionGid", srcVerGid
        ));
        Map<String, Object> clearedManifest = (Map<String, Object>) clearedCopy.get("manifest");
        assertEquals("自定义标题", clearedManifest.get("reportTitle"));
        assertEquals("单位：亿元", clearedManifest.get("unitInfo"));
        assertEquals("", clearedManifest.get("instructions"));
    }

    @SuppressWarnings("unchecked")
    private long findRelUnitGid(String costMonitorId, String compId) {
        Map<String, Object> listed = workspaceQuery.listMaterials(1001L, 2001L, List.of(compId));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> costMonitorId.equals(item.get("costMonitorId")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }
}
