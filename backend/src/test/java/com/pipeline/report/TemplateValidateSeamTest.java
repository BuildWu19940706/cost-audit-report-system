package com.pipeline.report;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.module.fill.MaterialFillService;
import com.pipeline.report.module.task.TaskBindingService;
import com.pipeline.report.module.template.HeaderAssembler;
import com.pipeline.report.module.template.TemplateService;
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

    @Autowired private MenuAuthAdapter users;
    @Autowired private TemplateService templates;
    @Autowired private TaskBindingService bindings;
    @Autowired private MaterialFillService fill;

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
        Map<String, Object> entityTmpl = templates.createTemplate(Map.of(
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

        templates.publishDraft(entVerGid, ((Number) entityTmpl.get("draftRev")).intValue(), "PUB-TV-ENT");
        bindings.registerNewMaterial(1001L, "TV-ENT-01", "实体约束资料", "", entVerGid, List.of("ORG_EAST"), false);
        long rel = findRelUnitGid("TV-ENT-01", "ORG_EAST");

        // 超长文本拦截
        String overLongCode = "A".repeat(maxCodeLen + 5);
        BizException lenEx = assertThrows(BizException.class, () -> fill.saveBlockData(rel, "BLK_ENT", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("ASSET_CODE", overLongCode, "ASSET_NAME", "压气站")))
        )));
        assertEquals("TYPE_CONSTRAINT", lenEx.getCode());

        // 超小数位拦截
        String overScaleAmt = "10." + "1".repeat(amtScale + 2);
        BizException scaleEx = assertThrows(BizException.class, () -> fill.saveBlockData(rel, "BLK_ENT", Map.of(
                "periodKey", "TASK_PERIOD",
                "rows", List.of(Map.of("values", Map.of("ASSET_CODE", "OK-01", "ASSET_NAME", "压气站", "ACC_ASSE_ORI_VAL", overScaleAmt)))
        )));
        assertEquals("TYPE_CONSTRAINT", scaleEx.getCode());

        // 2. M02：模板复制完整继承结构且独立于原模板
        Map<String, Object> copied = templates.createTemplate(Map.of(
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
        assertEquals(3, assembled.getGroupLevels().get(0).size()); // 两个不连续的 "2024年" 不合并
        assertEquals(List.of("收入", "备注", "收入"), assembled.getLeafTitles());
        assertEquals(List.of("FK_2024_REV", "FK_OTHER", "FK_2023_REV"), assembled.getLeafFieldKeys());
    }

    @SuppressWarnings("unchecked")
    private long findRelUnitGid(String costMonitorId, String compId) {
        Map<String, Object> listed = fill.listMaterials(1001L, 2001L, List.of(compId));
        return ((List<Map<String, Object>>) listed.get("items")).stream()
                .filter(item -> costMonitorId.equals(item.get("costMonitorId")))
                .map(item -> ((Number) item.get("relUnitGid")).longValue())
                .findFirst()
                .orElseThrow();
    }
}
