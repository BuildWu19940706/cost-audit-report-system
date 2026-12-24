package com.pipeline.report;

import com.pipeline.report.adapter.port.FetchPageResponse;
import com.pipeline.report.module.task.application.BindingUseCase;
import com.pipeline.report.module.template.application.TemplateDraftService;
import com.pipeline.report.module.template.application.TemplatePublishService;
import com.pipeline.report.module.template.application.TemplateCatalogService;

import com.pipeline.report.adapter.port.ExternalFetchPort;
import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.kernel.asyncjob.AsyncJobRecoveryRunner;
import com.pipeline.report.kernel.asyncjob.AsyncJobRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Wave 3 T17 G3 反例与门禁验证：
 * <ul>
 *   <li>5,000 行同步 vs 5,001 行异步明细直存落库 100% 一致，异步进度单调递增并最终 COMPLETED；</li>
 *   <li>分份资料批量取数：传 periodKey 成功落库指定期，漏传清晰报 PERIOD_REQUIRED；</li>
 *   <li>预览后换版再提交被硬性拒止（BINDING_CHANGED）；</li>
 *   <li>ARCH-08：ExternalFetchPort 拉取执行点零活动事务；</li>
 *   <li>停机孤儿 FETCH_COMMIT 作业按 EXECUTION 状态对账恢复。</li>
 * </ul>
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:g3_fetch_t17;MODE=PostgreSQL;DATABASE_TO_UPPER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(FetchBatchAndThresholdG3Test.RecordingFetchConfig.class)
class FetchBatchAndThresholdG3Test {

    @TestConfiguration
    static class RecordingFetchConfig {
        @Bean
        @Primary
        RecordingFetchAdapter recordingFetchAdapter() {
            return new RecordingFetchAdapter();
        }
    }

    static class RecordingFetchAdapter implements ExternalFetchPort {
        private final List<Boolean> txActiveFlags = new CopyOnWriteArrayList<>();
        private BiFunction<Integer, Integer, FetchPageResponse> handler = (pageNo, pageSize) ->
                FetchPageResponse.builder()
                        .success(true)
                        .sourceBatch("G3-EMPTY")
                        .pageNo(pageNo)
                        .totalPages(1)
                        .totalCount(0)
                        .hasMore(false)
                        .expectedFields(List.of("contractNo", "revenueAmt"))
                        .rows(List.of())
                        .build();

        void reset() {
            txActiveFlags.clear();
        }

        List<Boolean> txActiveFlags() {
            return List.copyOf(txActiveFlags);
        }

        void respondRows(List<Map<String, Object>> allRows) {
            this.handler = (pageNo, pageSize) -> {
                int size = Math.max(1, pageSize);
                int total = allRows.size();
                int totalPages = Math.max(1, (total + size - 1) / size);
                int from = Math.min((pageNo - 1) * size, total);
                int to = Math.min(from + size, total);
                List<Map<String, Object>> slice = new ArrayList<>(allRows.subList(from, to));
                return FetchPageResponse.builder()
                        .success(true)
                        .sourceBatch("G3-BATCH-" + total)
                        .pageNo(pageNo)
                        .totalPages(totalPages)
                        .totalCount(total)
                        .hasMore(pageNo < totalPages)
                        .expectedFields(List.of("contractNo", "revenueAmt"))
                        .rows(slice)
                        .build();
            };
        }

        @Override
        public FetchPageResponse fetchPage(String resourceCode, Map<String, Object> params, int pageNo, int pageSize) {
            txActiveFlags.add(TransactionSynchronizationManager.isActualTransactionActive());
            return handler.apply(pageNo, pageSize);
        }
    }

    @Autowired private MockMvc mvc;
    @Autowired private MenuAuthPort users;
    @Autowired private TemplateCatalogService templateCatalogService;
    @Autowired private TemplatePublishService templatePublishService;
    @Autowired private TemplateDraftService templateDraftService;
    @Autowired private BindingUseCase bindingUseCase;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private RecordingFetchAdapter fetchAdapter;
    @Autowired private AsyncJobRepository asyncJobRepository;
    @Autowired private AsyncJobRecoveryRunner recoveryRunner;

    @BeforeEach
    void setup() {
        UserContext.set(users.loadUserByUsername("admin"));
        fetchAdapter.reset();
    }

    @AfterEach
    void teardown() {
        UserContext.clear();
    }

    // @feature fetch @rule AT84
    @Test
    @SuppressWarnings("unchecked")
    void batchFetchRequiresPeriodKeyForSplitMaterialAndSucceedsWhenProvided() throws Exception {
        MaterialFixture split = createDetailMaterial("T17_SPLIT_BATCH", true);
        fetchAdapter.respondRows(List.of(
                Map.of("contractNo", "SP-2024-01", "revenueAmt", "1234.56"),
                Map.of("contractNo", "SP-2024-02", "revenueAmt", "7890.12")
        ));

        // 1. 漏传 periodKey：必须清晰返回 PERIOD_REQUIRED
        String missingPeriodBody = JsonCodec.toJson(Map.of(
                "items", List.of(Map.of(
                        "relUnitGid", split.relUnitGid(),
                        "blockKey", "BLK_DTL",
                        "blockName", "明细块",
                        "materialName", "分份批量取数资料",
                        "planKey", "FP_DTL"
                ))
        ));
        mvc.perform(post("/api/v1/materials/batch-fetch")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(missingPeriodBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.successCount").value(0))
                .andExpect(jsonPath("$.data.results[0].success").value(false))
                .andExpect(jsonPath("$.data.results[0].errorCode").value("PERIOD_REQUIRED"));

        // 2. 透传 periodKey = YEAR:2024：批量取数成功，且精准写入 YEAR:2024 分区
        String withPeriodBody = JsonCodec.toJson(Map.of(
                "items", List.of(Map.of(
                        "relUnitGid", split.relUnitGid(),
                        "blockKey", "BLK_DTL",
                        "blockName", "明细块",
                        "materialName", "分份批量取数资料",
                        "planKey", "FP_DTL",
                        "periodKey", "YEAR:2024"
                ))
        ));
        mvc.perform(post("/api/v1/materials/batch-fetch")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withPeriodBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.successCount").value(1))
                .andExpect(jsonPath("$.data.results[0].success").value(true))
                .andExpect(jsonPath("$.data.results[0].status").value("COMMITTED"))
                .andExpect(jsonPath("$.data.results[0].execGid").isNotEmpty());

        Integer count2024 = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = 'BLK_DTL' AND PERIOD_KEY = 'YEAR:2024'",
                Integer.class, split.relUnitGid());
        Integer count2025 = jdbc.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = 'BLK_DTL' AND PERIOD_KEY = 'YEAR:2025'",
                Integer.class, split.relUnitGid());
        assertEquals(2, count2024);
        assertEquals(0, count2025);
    }

    // @feature fetch @rule T07
    @Test
    @SuppressWarnings("unchecked")
    void detailDirectCommitMatchesBetween5000SyncAnd5001AsyncWithProgress() throws Exception {
        MaterialFixture syncMat = createDetailMaterial("T17_SYNC_5000", false);
        MaterialFixture asyncMat = createDetailMaterial("T17_ASYNC_5001", false);

        List<Map<String, Object>> rows5001 = new ArrayList<>(5001);
        for (int i = 1; i <= 5001; i++) {
            rows5001.add(Map.of(
                    "contractNo", String.format("C-%05d", i),
                    "revenueAmt", i + ".25"
            ));
        }

        // 1. 5,000 行：同步提交
        fetchAdapter.respondRows(rows5001.subList(0, 5000));
        MvcResult syncRes = mvc.perform(post("/api/v1/materials/" + syncMat.relUnitGid() + "/fetch/preview")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonCodec.toJson(Map.of(
                                "blockKey", "BLK_DTL",
                                "planKey", "FP_DTL",
                                "periodKey", "YEAR:2025",
                                "directCommit", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMMITTED"))
                .andExpect(jsonPath("$.data.sourceRowCount").value(5000))
                .andExpect(jsonPath("$.data.asyncJobGid").doesNotExist())
                .andReturn();
        Map<String, Object> syncData = (Map<String, Object>) JsonCodec.parseMap(syncRes.getResponse().getContentAsString()).get("data");
        assertNotNull(syncData.get("execGid"));
        assertNotNull(syncData.get("saveResult"));

        // 2. 5,001 行：异步提交
        fetchAdapter.respondRows(rows5001);
        MvcResult asyncRes = mvc.perform(post("/api/v1/materials/" + asyncMat.relUnitGid() + "/fetch/preview")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonCodec.toJson(Map.of(
                                "blockKey", "BLK_DTL",
                                "planKey", "FP_DTL",
                                "periodKey", "YEAR:2025",
                                "directCommit", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ASYNC"))
                .andExpect(jsonPath("$.data.sourceRowCount").value(5001))
                .andExpect(jsonPath("$.data.asyncJobGid").isNotEmpty())
                .andReturn();
        Map<String, Object> asyncData = (Map<String, Object>) JsonCodec.parseMap(asyncRes.getResponse().getContentAsString()).get("data");
        String jobGid = String.valueOf(asyncData.get("asyncJobGid"));

        // 轮询异步作业进度，确认单调递增并最终 COMPLETED
        int lastPct = -1;
        String finalState = null;
        int finalProcessed = 0;
        long deadline = System.currentTimeMillis() + 30_000L;
        while (System.currentTimeMillis() < deadline) {
            MvcResult poll = mvc.perform(get("/api/v1/jobs/" + jobGid).header("X-User", "admin"))
                    .andExpect(status().isOk())
                    .andReturn();
            Map<String, Object> jobData = (Map<String, Object>) JsonCodec.parseMap(poll.getResponse().getContentAsString()).get("data");
            int pct = ((Number) jobData.get("progressPct")).intValue();
            assertTrue(pct >= lastPct, "异步作业进度必须单调非递减: " + lastPct + " -> " + pct);
            lastPct = pct;
            finalState = String.valueOf(jobData.get("jobState"));
            finalProcessed = ((Number) jobData.get("processedRows")).intValue();
            if ("COMPLETED".equals(finalState) || "FAILED".equals(finalState)) {
                break;
            }
            Thread.sleep(50);
        }
        assertEquals("COMPLETED", finalState, "5001 行异步取数作业必须成功完成");
        assertEquals(100, lastPct);
        assertEquals(5001, finalProcessed);

        // 校验落库结果 100% 一致（前 5000 行完全一致 + 异步多出第 5001 行）
        Map<String, String> syncValues = loadContractRevenueMap(syncMat.relUnitGid());
        Map<String, String> asyncValues = loadContractRevenueMap(asyncMat.relUnitGid());
        assertEquals(5000, syncValues.size());
        assertEquals(5001, asyncValues.size());
        for (Map.Entry<String, String> entry : syncValues.entrySet()) {
            assertEquals(entry.getValue(), asyncValues.get(entry.getKey()),
                    "合同 " + entry.getKey() + " 同步与异步落库值必须一致");
        }
        assertEquals("5001.25", asyncValues.get("C-05001"));
    }

    // @feature fetch @rule AT11
    @Test
    @SuppressWarnings("unchecked")
    void commitRejectedAfterBindingVersionChange() throws Exception {
        MaterialFixture mat = createDetailMaterial("T17_BIND_CHG", false);
        fetchAdapter.respondRows(List.of(Map.of("contractNo", "B-001", "revenueAmt", "500")));

        MvcResult previewRes = mvc.perform(post("/api/v1/materials/" + mat.relUnitGid() + "/fetch/preview")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonCodec.toJson(Map.of(
                                "blockKey", "BLK_DTL",
                                "planKey", "FP_DTL",
                                "periodKey", "YEAR:2025"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> previewData = (Map<String, Object>) JsonCodec.parseMap(previewRes.getResponse().getContentAsString()).get("data");
        String execGid = String.valueOf(previewData.get("execGid"));

        // 模拟预览后发生换版（递增任务绑定的 BINDING_REV 与实例的 BINDING_REV）
        jdbc.update("UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET BINDING_REV = BINDING_REV + 1 WHERE REL_UNIT_GID = ?", mat.relUnitGid());

        mvc.perform(post("/api/v1/executions/" + execGid + "/commit")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BINDING_CHANGED"));
    }

    // @feature fetch @rule AT54
    @Test
    void externalFetchPortExecutesOutsideActiveTransaction_arch08() throws Exception {
        MaterialFixture mat = createDetailMaterial("T17_ARCH08", false);
        fetchAdapter.respondRows(List.of(Map.of("contractNo", "TX-001", "revenueAmt", "100")));

        // 1. 单表预览拉取点必须零活动事务
        mvc.perform(post("/api/v1/materials/" + mat.relUnitGid() + "/fetch/preview")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonCodec.toJson(Map.of(
                                "blockKey", "BLK_DTL",
                                "planKey", "FP_DTL",
                                "periodKey", "YEAR:2025"
                        ))))
                .andExpect(status().isOk());

        // 2. 批量取数拉取点必须零活动事务
        mvc.perform(post("/api/v1/materials/batch-fetch")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonCodec.toJson(Map.of(
                                "items", List.of(Map.of(
                                        "relUnitGid", mat.relUnitGid(),
                                        "blockKey", "BLK_DTL",
                                        "planKey", "FP_DTL",
                                        "periodKey", "YEAR:2025"
                                ))
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.successCount").value(1));

        List<Boolean> flags = fetchAdapter.txActiveFlags();
        assertTrue(flags.size() >= 2, "ExternalFetchPort 应至少被调用两次");
        for (Boolean active : flags) {
            assertFalse(active, "ARCH-08: ExternalFetchPort.fetchPage 执行点严禁处于活动事务内");
        }
    }

    // @feature fetch @rule T07
    @Test
    @SuppressWarnings("unchecked")
    void orphanFetchCommitJobsRecoverFromExecutionState() throws Exception {
        MaterialFixture mat = createDetailMaterial("T17_ORPHAN", false);
        fetchAdapter.respondRows(List.of(Map.of("contractNo", "ORPH-01", "revenueAmt", "88")));

        // 构造已提交的 execGid1 与未提交的 execGid2
        MvcResult p1 = mvc.perform(post("/api/v1/materials/" + mat.relUnitGid() + "/fetch/preview")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonCodec.toJson(Map.of("blockKey", "BLK_DTL", "planKey", "FP_DTL", "periodKey", "YEAR:2025", "directCommit", true))))
                .andExpect(status().isOk())
                .andReturn();
        long committedExecGid = Long.parseLong(String.valueOf(((Map<String, Object>) JsonCodec.parseMap(p1.getResponse().getContentAsString()).get("data")).get("execGid")));

        MvcResult p2 = mvc.perform(post("/api/v1/materials/" + mat.relUnitGid() + "/fetch/preview")
                        .header("X-User", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonCodec.toJson(Map.of("blockKey", "BLK_DTL", "planKey", "FP_DTL", "periodKey", "YEAR:2025"))))
                .andExpect(status().isOk())
                .andReturn();
        long previewedExecGid = Long.parseLong(String.valueOf(((Map<String, Object>) JsonCodec.parseMap(p2.getResponse().getContentAsString()).get("data")).get("execGid")));

        UserContext.set(users.loadUserByUsername("admin"));
        var actor = com.pipeline.report.shared.identity.UserContext.require();
        var jobCommitted = asyncJobRepository.create(1001L, mat.relUnitGid(), "FETCH_COMMIT", 5001, Map.of("execGid", committedExecGid), actor);
        var jobPreviewed = asyncJobRepository.create(1001L, mat.relUnitGid(), "FETCH_COMMIT", 5001, Map.of("execGid", previewedExecGid), actor);
        assertTrue(asyncJobRepository.start(jobCommitted.jobGid()));
        assertTrue(asyncJobRepository.start(jobPreviewed.jobGid()));

        recoveryRunner.recoverOrphanJobs();

        String state1 = jdbc.queryForObject("SELECT JOB_STATE FROM OOS_PC_RPT_ASYNC_JOB WHERE JOB_GID = ?", String.class, jobCommitted.jobGid());
        String state2 = jdbc.queryForObject("SELECT JOB_STATE FROM OOS_PC_RPT_ASYNC_JOB WHERE JOB_GID = ?", String.class, jobPreviewed.jobGid());
        assertEquals("COMPLETED", state1);
        assertEquals("FAILED", state2);
    }

    private Map<String, String> loadContractRevenueMap(long relUnitGid) {
        List<String> jsons = jdbc.queryForList(
                "SELECT DATA_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = 'BLK_DTL' AND PERIOD_KEY = 'YEAR:2025'",
                String.class, relUnitGid);
        Map<String, String> result = new LinkedHashMap<>();
        for (String json : jsons) {
            Map<String, Object> m = JsonCodec.parseMapExact(json);
            result.put(String.valueOf(m.get("contractNo")), String.valueOf(m.get("revenueAmt")));
        }
        return result;
    }

    private record MaterialFixture(long relUnitGid, long tmplGid, long tmplVersionGid) {}

    private MaterialFixture createDetailMaterial(String code, boolean isComAnn) {
        Map<String, Object> created = templateCatalogService.createTemplate(Map.of(
                "tmplCode", code,
                "tmplName", code,
                "tableType", "DETAIL"
        ));
        long tmplGid = ((Number) created.get("tmplGid")).longValue();
        long versionGid = ((Number) created.get("tmplVersionGid")).longValue();
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("blockKey", "BLK_DTL");
        block.put("blockName", "明细块");
        block.put("tableType", "DETAIL");
        block.put("storageMode", "DTL_JSON");
        block.put("fields", List.of(
                Map.of("fieldKey", "F_CNO", "fieldCode", "contractNo", "fieldName", "合同编号", "dataType", "TEXT", "editable", true, "visible", true),
                Map.of("fieldKey", "F_REV", "fieldCode", "revenueAmt", "fieldName", "收入金额", "dataType", "NUMBER", "editable", true, "visible", true)
        ));
        block.put("fetchPlans", List.of(Map.of(
                "planKey", "FP_DTL",
                "planName", "默认取数规则",
                "resourceGid", 8202L,
                "writeStrategy", "SYNC_KEYS",
                "emptyPolicy", "KEEP",
                "isDefault", true,
                "keyFields", List.of("contractNo"),
                "mappings", List.of(
                        Map.of("sourceField", "contractNo", "targetField", "contractNo"),
                        Map.of("sourceField", "revenueAmt", "targetField", "revenueAmt")
                )
        )));
        Map<String, Object> saved = templateDraftService.saveDraft(versionGid, Map.of("blocks", List.of(block)));
        templatePublishService.publishDraft(versionGid, ((Number) saved.get("draftRev")).intValue(), "PUB-" + code);
        Map<String, Object> mat = bindingUseCase.registerNewMaterial(1001L, code, code, "", versionGid, List.of("ORG_EAST"), false);
        if (isComAnn) {
            jdbc.update("UPDATE OOS_PC_SOURCE_INDEX SET IS_COM_ANN = 1 WHERE SOURCE_INDEX_GID = ?", mat.get("sourceIndexGid"));
        }
        long relUnitGid = jdbc.queryForObject(
                "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE DATA_VERSION_GID = 2001 AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = 'ORG_EAST'",
                Long.class, mat.get("sourceIndexGid"));
        return new MaterialFixture(relUnitGid, tmplGid, versionGid);
    }
}
