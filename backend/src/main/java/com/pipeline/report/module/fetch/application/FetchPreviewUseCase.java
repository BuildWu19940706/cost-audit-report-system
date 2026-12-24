package com.pipeline.report.module.fetch.application;

import com.pipeline.report.adapter.port.ExternalFetchPort;
import com.pipeline.report.adapter.port.FetchPageResponse;
import com.pipeline.report.adapter.port.OrgNode;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.value.DecimalUtils;
import com.pipeline.report.kernel.execution.ExecutionLedgerService;
import com.pipeline.report.kernel.execution.ExecutionLedgerService.NewExecution;
import com.pipeline.report.kernel.execution.ExecutionLedgerService.StageRow;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.module.fetch.facade.FetchProfileFacade;
import com.pipeline.report.module.fetch.facade.FetchProfileFacade.LockedRoute;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * 外部接口取数预检与暂存用例（严守 ARCH-08：分页拉取全程在事务外执行，仅最后写执行台账与 500 行分批暂存开启短事务）。
 */
// @feature fetch @rule AT79
@Slf4j
@Service
@RequiredArgsConstructor
public class FetchPreviewUseCase {

    private final TransactionTemplate transactionTemplate;
    private final WriteGuardService writeGuard;
    private final TemplateFacade templateFacade;
    private final FillDataFacade fillDataFacade;
    private final ExternalFetchPort externalFetchPort;
    private final OrgPort orgPort;
    private final FetchProfileFacade fetchProfileFacade;
    private final PeriodResolver periodResolver;
    private final ExecutionLedgerService executionLedgerService;

    private static final int MAX_FETCH_PAGES = 200;
    private static final int MAX_FETCH_ROWS = 100_000;

    /**
     * 预检并暂存外部接口取数结果（4 写 3 空策略 T01–T09 / AT48–AT59 / AT79）。
     */
    // @feature fetch @rule AT79
    @SuppressWarnings("unchecked")
    public Map<String, Object> previewFetch(Long relUnitGid, String blockKey, String planKey,
                                            String periodKey, Map<String, Object> runtimeParams,
                                            String requestedResourceCode) {
        InstanceSnapshot ctx = writeGuard.requireWritable(relUnitGid, "FETCH_EXEC", ChangeOrigin.EXTERNAL_FETCH, null, null);
        Map<String, Object> tmplDef = templateFacade.getVersionDefinition(ctx.tmplVersionGid()).toLegacyMap();
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        Map<String, Object> block = blocks.stream()
                .filter(b -> blockKey.equals(b.get("blockKey")))
                .findFirst()
                .orElseThrow(() -> new BizException("NOT_FOUND", "数据块不存在: " + blockKey));

        List<Map<String, Object>> plans = (List<Map<String, Object>>) block.getOrDefault("fetchPlans", List.of());
        if (plans.isEmpty()) {
            throw new BizException("CONFIG_REQUIRED",
                    "数据块 [" + blockKey + "] 未配置取数规则，请先在模板设计器「取数规则配置」中新增规则并发布");
        }

        // CR-009 / AT79：绑定方案时锁定规则；未绑定时按显式传入规则，缺省回退块默认规则；接口一律由规则解析
        Long tmplGid = tmplDef.get("tmplGid") != null ? ((Number) tmplDef.get("tmplGid")).longValue() : null;
        LockedRoute lockedRoute = fetchProfileFacade.resolveLockedRoute(ctx.dataVersionGid(), tmplGid, blockKey).orElse(null);
        boolean lockedByProfile = lockedRoute != null;
        String fetchProfileName = lockedRoute != null ? lockedRoute.profileName() : null;
        Map<String, Object> plan = resolveEffectivePlan(plans, blockKey, planKey, lockedRoute);

        String effectivePlanKey = String.valueOf(plan.get("planKey"));
        String resourceCode = plan.get("resourceCode") != null ? plan.get("resourceCode").toString().trim() : null;
        if (resourceCode == null || resourceCode.isBlank()) {
            throw new BizException("CONFIG_REQUIRED", "取数规则 [" + effectivePlanKey + "] 未绑定取数接口，请先在模板设计器中补选接口");
        }

        String tableType = String.valueOf(block.get("tableType"));
        String writeStrategy = String.valueOf(plan.get("writeStrategy"));
        String emptyPolicy = String.valueOf(plan.get("emptyPolicy"));
        String rowPeriodKey = periodResolver.normalizeForWrite(relUnitGid, periodKey);
        int periodYear = PeriodResolver.yearOf(rowPeriodKey);

        if ("DIMENSION".equals(tableType) && Set.of("CLEAR_DATA_WRITE", "SYNC_KEYS").contains(writeStrategy)) {
            throw new BizException("VALIDATION_ERROR", "维度表禁止使用删除记录类写入策略: " + writeStrategy);
        }
        if ("DIMENSION".equals(tableType) && "CLEAR_SCOPE".equals(emptyPolicy)) {
            throw new BizException("VALIDATION_ERROR", "维度表禁止使用空集删除范围策略 CLEAR_SCOPE");
        }

        Map<String, Object> callParams = buildCallParams(ctx, block, plan, runtimeParams, lockedRoute, rowPeriodKey, periodYear);

        // 1. 事务外完整分页拉取接口数据（严守 ARCH-08：以 PROPAGATION_NOT_SUPPORTED 挂起任意外层事务并硬断言零活动事务）
        TransactionTemplate noTx = new TransactionTemplate(Objects.requireNonNull(transactionTemplate.getTransactionManager()));
        noTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        FetchResult fetched = noTx.execute(status -> {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException(
                        "ARCH-08 违规：外部接口拉取禁止在活动数据库事务内执行 (relUnitGid=" + relUnitGid + ", blockKey=" + blockKey + ")");
            }
            return fetchAllPages(resourceCode, callParams);
        });
        List<Map<String, Object>> sourceRows = fetched.rows();
        String sourceBatch = fetched.sourceBatch();

        // 2. 加载目标范围当前已保存记录
        Map<String, Object> targetLoaded = fillDataFacade.loadBlockRows(relUnitGid, block, rowPeriodKey, 1, 100000);
        List<Map<String, Object>> targetRows = (List<Map<String, Object>>) targetLoaded.get("rows");

        List<String> keyFields = (List<String>) plan.getOrDefault("keyFields", List.of());
        if (keyFields.isEmpty() && "DIMENSION".equals(tableType)) {
            keyFields = (List<String>) block.getOrDefault("matchFields", List.of());
        }
        List<Map<String, Object>> mappings = (List<Map<String, Object>>) plan.getOrDefault("mappings", List.of());
        if (mappings.isEmpty()) {
            throw new BizException("CONFIG_REQUIRED", "取数方案尚未配置返回字段映射");
        }

        Set<String> numericFields = extractNumericFields(block);
        StagePlan stagePlan = buildStagePlan(
                tableType, block, writeStrategy, emptyPolicy, keyFields, mappings, numericFields, sourceRows, targetRows);

        // 4. 经 ExecutionLedgerService 短事务写入 EXECUTION 与 500 行分批 EXEC_STAGE
        List<StageRow> stageRows = new ArrayList<>(stagePlan.actions().size());
        List<String> payloadHashes = new ArrayList<>(stagePlan.actions().size());
        long seq = 0;
        for (Map<String, Object> act : stagePlan.actions()) {
            String actJson = JsonCodec.toJson(act);
            payloadHashes.add(JsonCodec.sha256(actJson));
            stageRows.add(new StageRow(
                    ++seq,
                    "FETCH",
                    relUnitGid,
                    blockKey,
                    String.valueOf(act.get("recordKey")),
                    String.valueOf(act.get("op")),
                    act
            ));
        }
        String stageHash = JsonCodec.sha256(Map.of("periodKey", rowPeriodKey, "payloadHashes", payloadHashes));

        Map<String, Object> previewContext = new LinkedHashMap<>();
        previewContext.put("planKey", effectivePlanKey);
        previewContext.put("resourceCode", resourceCode);
        previewContext.put("lockedByProfile", lockedByProfile);
        if (planKey != null && !planKey.isBlank() && !planKey.equals(effectivePlanKey)) {
            previewContext.put("requestedPlanKey", planKey);
        }
        if (requestedResourceCode != null && !requestedResourceCode.isBlank()) {
            previewContext.put("requestedResourceCode", requestedResourceCode.trim());
        }
        if (fetchProfileName != null) {
            previewContext.put("fetchProfileName", fetchProfileName);
        }
        previewContext.put("sourceBatch", sourceBatch);
        previewContext.put("writeStrategy", writeStrategy);
        previewContext.put("emptyPolicy", emptyPolicy);
        previewContext.put("emptyPolicyApplied", stagePlan.appliedEmptyPolicy());
        previewContext.put("rowPeriodKey", rowPeriodKey);
        previewContext.put("tableType", tableType);
        previewContext.put("taskGid", ctx.taskGid());
        previewContext.put("expectedDataRev", ctx.dataRev());
        previewContext.put("expectedBindingRev", ctx.bindingRev());
        previewContext.put("stageHash", stageHash);
        previewContext.put("sourceRowCount", sourceRows.size());
        previewContext.put("insertCount", stagePlan.insertCount());
        previewContext.put("updateCount", stagePlan.updateCount());
        previewContext.put("clearFieldCount", stagePlan.clearFieldCount());
        previewContext.put("deleteCount", stagePlan.deleteCount());

        Long execGid = transactionTemplate.execute(status -> {
            long id = executionLedgerService.createExecution(NewExecution.builder()
                    .taskGid(ctx.taskGid())
                    .relUnitGid(relUnitGid)
                    .blockKey(blockKey)
                    .periodKey(rowPeriodKey)
                    .kind("FETCH")
                    .requestId("PRE_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16))
                    .requestHash(stageHash)
                    .state("PREVIEWED")
                    .expectedContext(previewContext)
                    .runConfig(Map.of())
                    .stageHash(stageHash)
                    .expiresAt(Instant.now().plusSeconds(2L * 3600))
                    .result(previewContext)
                    .build());
            if (!stageRows.isEmpty()) {
                executionLedgerService.writeStages(id, stageRows);
            }
            return id;
        });

        previewContext.put("execGid", execGid);
        previewContext.put("previewActions",
                stagePlan.actions().size() > 50 ? stagePlan.actions().subList(0, 50) : stagePlan.actions());
        List<String> previewFields = mappings.stream()
                .map(mp -> String.valueOf(mp.get("targetField")))
                .distinct().limit(8).toList();
        List<Map<String, Object>> sampleRows = new ArrayList<>();
        for (int idx = 0; idx < Math.min(sourceRows.size(), 6); idx++) {
            sampleRows.add(applyMappings(sourceRows.get(idx), mappings, keyFields, numericFields));
        }
        previewContext.put("previewFields", previewFields);
        previewContext.put("sampleRows", sampleRows);
        return previewContext;
    }

    private record FetchResult(List<Map<String, Object>> rows, String sourceBatch) {}

    private FetchResult fetchAllPages(String resourceCode, Map<String, Object> callParams) {
        List<Map<String, Object>> sourceRows = new ArrayList<>();
        String sourceBatch = null;
        int declaredTotalPages = 0;
        int declaredTotalCount = 0;
        int pageNo = 1;
        while (true) {
            if (pageNo > MAX_FETCH_PAGES) {
                throw new BizException("LIMIT_EXCEEDED", "取数接口分页次数超过上限(" + MAX_FETCH_PAGES + "页)，原数据已完整保留");
            }
            FetchPageResponse resp = externalFetchPort.fetchPage(resourceCode, callParams, pageNo, 500);
            if (!resp.isSuccess()) {
                throw new BizException("FETCH_FAILED", "取数接口执行失败，原数据已完整保留: " + resp.getErrorMessage());
            }
            sourceBatch = resp.getSourceBatch();
            if (resp.getTotalPages() > 0) declaredTotalPages = Math.max(declaredTotalPages, resp.getTotalPages());
            if (resp.getTotalCount() > 0) declaredTotalCount = Math.max(declaredTotalCount, resp.getTotalCount());
            List<String> expectedFields = resp.getExpectedFields() != null ? resp.getExpectedFields() : List.of();
            if (resp.getRows() != null) {
                for (Map<String, Object> r : resp.getRows()) {
                    for (String ef : expectedFields) {
                        if (!r.containsKey(ef)) {
                            throw new BizException("MISSING_FIELD", "接口返回记录缺少契约字段 [" + ef + "]，原数据已完整保留");
                        }
                    }
                    sourceRows.add(r);
                    if (sourceRows.size() > MAX_FETCH_ROWS) {
                        throw new BizException("LIMIT_EXCEEDED", "取数接口返回总行数超过上限(" + MAX_FETCH_ROWS + "行)，原数据已完整保留");
                    }
                }
            }
            if (!resp.isHasMore() || (resp.getTotalPages() > 0 && pageNo >= resp.getTotalPages())) {
                break;
            }
            pageNo++;
        }
        if ((declaredTotalPages > 0 && pageNo < declaredTotalPages)
                || (declaredTotalCount > 0 && sourceRows.size() < declaredTotalCount)) {
            throw new BizException("FETCH_INCOMPLETE",
                    "取数接口分页结果不完整（已拉取 " + pageNo + "/" + declaredTotalPages + " 页，记录 "
                            + sourceRows.size() + "/" + declaredTotalCount + " 条），原数据已完整保留");
        }
        return new FetchResult(sourceRows, sourceBatch);
    }

    private Map<String, Object> resolveEffectivePlan(List<Map<String, Object>> plans, String blockKey,
                                                     String planKey, LockedRoute lockedRoute) {
        if (lockedRoute != null) {
            String lockedPlanKey = lockedRoute.planKey();
            if (lockedPlanKey == null || lockedPlanKey.isBlank()) {
                throw new BizException("VALIDATION_ERROR",
                        "当前监审数据版本绑定的取数方案 [" + lockedRoute.profileName()
                                + "] 在数据块 [" + blockKey + "] 未绑定取数规则，请先在方案配置中补选规则");
            }
            if (planKey != null && !planKey.isBlank() && !planKey.equals(lockedPlanKey)) {
                throw new BizException("FORBIDDEN",
                        "当前监审数据版本已绑定取数方案 [" + lockedRoute.profileName() + "]，强制锁定使用取数规则 ["
                                + lockedPlanKey + "]，禁止手动切换为 [" + planKey + "]");
            }
            return plans.stream()
                    .filter(p -> lockedPlanKey.equals(p.get("planKey")))
                    .findFirst()
                    .orElseThrow(() -> new BizException("NOT_FOUND",
                            "取数方案锁定的取数规则 [" + lockedPlanKey + "] 不在当前模板版本中，请先发布含该规则的版本或调整方案"));
        }
        if (planKey != null && !planKey.isBlank()) {
            return plans.stream()
                    .filter(p -> planKey.equals(p.get("planKey")))
                    .findFirst()
                    .orElseThrow(() -> new BizException("NOT_FOUND", "取数规则不存在: " + planKey));
        }
        return plans.stream()
                .filter(p -> Boolean.TRUE.equals(p.get("isDefault")))
                .findFirst()
                .orElse(plans.get(0));
    }

    private Map<String, Object> buildCallParams(InstanceSnapshot ctx, Map<String, Object> block,
                                                Map<String, Object> plan, Map<String, Object> runtimeParams,
                                                LockedRoute lockedRoute, String rowPeriodKey, int periodYear) {
        OrgNode org = orgPort.findByCompIds(List.of(ctx.sourceCompId())).get(ctx.sourceCompId());
        if (org == null) {
            throw new BizException("NOT_FOUND", "组织机构不存在: " + ctx.sourceCompId());
        }
        Map<String, Object> callParams = new LinkedHashMap<>();
        if (plan.get("params") instanceof Map<?, ?> pm) {
            pm.forEach((k, v) -> callParams.put(String.valueOf(k), v));
        }
        if (runtimeParams != null) {
            callParams.putAll(runtimeParams);
        }
        if (block.get("queryConfig") instanceof Map<?, ?> qc && qc.get("fixedParams") instanceof List<?> fps) {
            for (Object o : fps) {
                if (o instanceof Map<?, ?> fp && fp.get("paramKey") != null && !fp.get("paramKey").toString().isBlank()) {
                    callParams.put(fp.get("paramKey").toString().trim(), fp.get("value"));
                }
            }
        }
        callParams.put("taskGid", ctx.taskGid());
        callParams.put("dataVersionGid", ctx.dataVersionGid());
        callParams.put("compId", ctx.sourceCompId());
        callParams.put("compCode", org.getCompCode());
        callParams.put("periodKey", rowPeriodKey);
        callParams.put("periodYear", periodYear);

        if (lockedRoute != null && lockedRoute.extraParams() != null && !lockedRoute.extraParams().isEmpty()) {
            Map<String, Object> merged = new LinkedHashMap<>(callParams);
            lockedRoute.extraParams().forEach((k, v) -> {
                if (!Set.of("taskGid", "dataVersionGid", "compId", "compCode", "periodKey", "periodYear").contains(k)) {
                    merged.put(k, v);
                }
            });
            callParams.clear();
            callParams.putAll(merged);
        }
        return applyPeriodPlaceholders(callParams, rowPeriodKey, periodYear);
    }

    private record StagePlan(
            List<Map<String, Object>> actions,
            String appliedEmptyPolicy,
            int insertCount,
            int updateCount,
            int clearFieldCount,
            int deleteCount
    ) {}

    private StagePlan buildStagePlan(String tableType, Map<String, Object> block, String writeStrategy,
                                     String emptyPolicy, List<String> keyFields, List<Map<String, Object>> mappings,
                                     Set<String> numericFields, List<Map<String, Object>> sourceRows,
                                     List<Map<String, Object>> targetRows) {
        List<Map<String, Object>> stageActions = new ArrayList<>();
        int insertCount = 0;
        int updateCount = 0;
        int clearFieldCount = 0;
        int deleteCount = 0;

        boolean clearFieldsWrite = "CLEAR_FIELDS_WRITE".equals(writeStrategy);
        String appliedEmptyPolicy = (sourceRows.isEmpty() && clearFieldsWrite && "CLEAR_SCOPE".equals(emptyPolicy))
                ? "KEEP" : emptyPolicy;

        if (sourceRows.isEmpty()) {
            if ("ERROR".equals(appliedEmptyPolicy)) {
                throw new BizException("EMPTY_RESULT", "接口返回零条数据，按空集策略 [ERROR] 中止并保留原数据");
            } else if ("CLEAR_SCOPE".equals(appliedEmptyPolicy)) {
                for (Map<String, Object> tr : targetRows) {
                    Map<String, Object> delAct = new LinkedHashMap<>();
                    delAct.put("op", "DELETE");
                    delAct.put("recordKey", tr.get("recordKey"));
                    delAct.put("before", normalizeSnapshotValues(tr.get("values"), numericFields));
                    stageActions.add(delAct);
                    deleteCount++;
                }
            }
            return new StagePlan(stageActions, appliedEmptyPolicy, insertCount, updateCount, clearFieldCount, deleteCount);
        }

        Map<String, Map<String, Object>> targetByKey = new LinkedHashMap<>();
        if (!"CLEAR_DATA_WRITE".equals(writeStrategy)) {
            if (keyFields.isEmpty()) {
                throw new BizException("CONFIG_REQUIRED", "当前写入策略 [" + writeStrategy + "] 必须配置记录匹配主键字段");
            }
            for (Map<String, Object> tr : targetRows) {
                String nk = buildTargetNormalizedKey(tr, keyFields, tableType, block);
                if (nk == null) continue;
                if (targetByKey.containsKey(nk)) {
                    throw new BizException("DUPLICATE_KEY", "目标表存在多条匹配键相同的记录（匹配多义），禁止按顺序猜测写入: " + nk);
                }
                targetByKey.put(nk, tr);
            }
        }

        Map<String, Map<String, Object>> sourceByKey = new LinkedHashMap<>();
        Map<String, String> sourceRawKeyDesc = new LinkedHashMap<>();
        int seq = 0;
        for (Map<String, Object> sr : sourceRows) {
            Map<String, Object> mappedVals = applyMappings(sr, mappings, keyFields, numericFields);
            if ("CLEAR_DATA_WRITE".equals(writeStrategy)) {
                sourceByKey.put("__SEQ_" + (++seq), mappedVals);
            } else {
                String nk = buildSourceNormalizedKey(sr, mappedVals, keyFields, tableType, block);
                if (nk == null) {
                    throw new BizException("VALIDATION_ERROR", "接口返回记录缺少主键字段值，整批拒绝写入");
                }
                if (sourceByKey.containsKey(nk)) {
                    throw new BizException("DUPLICATE_KEY", "接口返回数据存在重复业务主键 [" + nk + "]，整批拒绝写入");
                }
                sourceByKey.put(nk, mappedVals);
                if ("FIELD_UPDATE".equals(writeStrategy)) {
                    sourceRawKeyDesc.put(nk, describeSourceKey(sr, mappings, keyFields));
                }
            }
        }

        Set<String> mappedTargetFields = new LinkedHashSet<>();
        for (Map<String, Object> mp : mappings) {
            mappedTargetFields.add(String.valueOf(mp.get("targetField")));
        }

        switch (writeStrategy) {
            case "FIELD_UPDATE" -> {
                for (Map.Entry<String, Map<String, Object>> e : sourceByKey.entrySet()) {
                    Map<String, Object> tr = targetByKey.get(e.getKey());
                    if (tr == null) {
                        String samples = targetByKey.keySet().stream().limit(3).toList().toString();
                        throw new BizException("VALIDATION_ERROR", "策略 [更新明确映射字段] 遇到目标不存在的新主键 ["
                                + e.getKey() + "]（来源键原始值 [" + sourceRawKeyDesc.getOrDefault(e.getKey(), "") + "]，"
                                + "目标现有键样例 " + samples + "），整次不写入");
                    }
                    stageActions.add(Map.of("op", "UPDATE", "recordKey", tr.get("recordKey"),
                            "itemKey", tr.getOrDefault("itemKey", ""), "values", e.getValue()));
                    updateCount++;
                }
            }
            case "CLEAR_FIELDS_WRITE" -> {
                Set<String> protectedKeys = new HashSet<>(keyFields);
                for (Map.Entry<String, Map<String, Object>> e : targetByKey.entrySet()) {
                    if (!sourceByKey.containsKey(e.getKey())) {
                        if (Boolean.FALSE.equals(e.getValue().get("saved"))) continue;
                        Map<String, Object> clr = new LinkedHashMap<>();
                        for (String tf : mappedTargetFields) {
                            if (!protectedKeys.contains(tf)) clr.put(tf, null);
                        }
                        stageActions.add(Map.of("op", "CLEAR_FIELDS", "recordKey", e.getValue().get("recordKey"),
                                "itemKey", e.getValue().getOrDefault("itemKey", ""), "values", clr));
                        clearFieldCount++;
                    }
                }
                for (Map.Entry<String, Map<String, Object>> e : sourceByKey.entrySet()) {
                    Map<String, Object> tr = targetByKey.get(e.getKey());
                    if (tr == null) {
                        if ("DIMENSION".equals(tableType)) {
                            throw new BizException("VALIDATION_ERROR", "维度表遇到模板外未知项目主键 [" + e.getKey() + "]，整次报错不写入");
                        }
                        stageActions.add(Map.of("op", "INSERT", "recordKey", "FCH_" + UUID.randomUUID().toString().substring(0, 12),
                                "values", e.getValue()));
                        insertCount++;
                    } else {
                        stageActions.add(Map.of("op", "UPDATE", "recordKey", tr.get("recordKey"),
                                "itemKey", tr.getOrDefault("itemKey", ""), "values", e.getValue()));
                        updateCount++;
                    }
                }
            }
            case "CLEAR_DATA_WRITE" -> {
                for (Map<String, Object> tr : targetRows) {
                    stageActions.add(Map.of("op", "DELETE", "recordKey", tr.get("recordKey")));
                    deleteCount++;
                }
                for (Map<String, Object> mv : sourceByKey.values()) {
                    stageActions.add(Map.of("op", "INSERT", "recordKey", "FCH_" + UUID.randomUUID().toString().substring(0, 12),
                            "values", mv));
                    insertCount++;
                }
            }
            case "SYNC_KEYS" -> {
                for (Map.Entry<String, Map<String, Object>> e : targetByKey.entrySet()) {
                    if (!sourceByKey.containsKey(e.getKey())) {
                        stageActions.add(Map.of("op", "DELETE", "recordKey", e.getValue().get("recordKey")));
                        deleteCount++;
                    }
                }
                for (Map.Entry<String, Map<String, Object>> e : sourceByKey.entrySet()) {
                    Map<String, Object> tr = targetByKey.get(e.getKey());
                    if (tr == null) {
                        stageActions.add(Map.of("op", "INSERT", "recordKey", "FCH_" + UUID.randomUUID().toString().substring(0, 12),
                                "values", e.getValue()));
                        insertCount++;
                    } else {
                        stageActions.add(Map.of("op", "UPDATE", "recordKey", tr.get("recordKey"), "values", e.getValue()));
                        updateCount++;
                    }
                }
            }
            default -> throw new BizException("VALIDATION_ERROR", "不支持的写入策略: " + writeStrategy);
        }
        return new StagePlan(stageActions, appliedEmptyPolicy, insertCount, updateCount, clearFieldCount, deleteCount);
    }

    @SuppressWarnings("unchecked")
    private static Set<String> extractNumericFields(Map<String, Object> block) {
        Set<String> numericFields = new HashSet<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) block.getOrDefault("fields", List.of())) {
            if ("NUMBER".equals(f.get("dataType")) && f.get("fieldCode") != null) {
                numericFields.add(String.valueOf(f.get("fieldCode")));
            }
        }
        return numericFields;
    }

    private static Map<String, Object> applyPeriodPlaceholders(Map<String, Object> params, String periodKey, int periodYear) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : params.entrySet()) {
            String key = e.getKey()
                    .replace("{{periodKey}}", periodKey)
                    .replace("{{periodYear}}", String.valueOf(periodYear));
            out.put(key, replacePeriodPlaceholderValue(e.getValue(), periodKey, periodYear));
        }
        return out;
    }

    private static Object replacePeriodPlaceholderValue(Object value, String periodKey, int periodYear) {
        if (value instanceof String s) {
            return s.replace("{{periodKey}}", periodKey).replace("{{periodYear}}", String.valueOf(periodYear));
        }
        if (value instanceof Map<?, ?> m) {
            Map<String, Object> nested = new LinkedHashMap<>();
            m.forEach((k, v) -> nested.put(String.valueOf(k), replacePeriodPlaceholderValue(v, periodKey, periodYear)));
            return nested;
        }
        if (value instanceof List<?> list) {
            List<Object> nested = new ArrayList<>(list.size());
            for (Object item : list) nested.add(replacePeriodPlaceholderValue(item, periodKey, periodYear));
            return nested;
        }
        return value;
    }

    private Map<String, Object> applyMappings(Map<String, Object> sr, List<Map<String, Object>> mappings,
                                              List<String> keyFields, Set<String> numericFields) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map<String, Object> mp : mappings) {
            String srcField = String.valueOf(mp.get("sourceField"));
            String tgtField = String.valueOf(mp.get("targetField"));
            Object val = sr.get(srcField);
            if (val instanceof String s && s.isBlank()) {
                out.put(tgtField, null);
            } else {
                Object multObj = mp.get("unitMultiplier");
                if (val != null && multObj != null && !multObj.toString().isBlank()) {
                    try {
                        BigDecimal num = new BigDecimal(val.toString().trim().replace(",", ""));
                        BigDecimal mult = new BigDecimal(multObj.toString().trim());
                        out.put(tgtField, DecimalUtils.toCanonicalString(num.multiply(mult)));
                    } catch (Exception ex) {
                        throw new BizException("UNIT_CONVERT_FAILED",
                                "取数字段 [" + srcField + " -> " + tgtField + "] 单位换算失败（值=" + val + ", 倍数=" + multObj + "），已中止取数并保留原数据");
                    }
                } else {
                    out.put(tgtField, normalizeWriteValue(val, tgtField, numericFields));
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static String resolveDimFieldRole(Map<String, Object> block, String fieldCode) {
        if (block == null || fieldCode == null) return "";
        if ("itemCode".equals(fieldCode) || "ITEM_CODE".equalsIgnoreCase(fieldCode)) return "ITEM_CODE";
        if ("itemName".equals(fieldCode) || "ITEM_NAME".equalsIgnoreCase(fieldCode)) return "ITEM_NAME";
        for (Map<String, Object> f : (List<Map<String, Object>>) block.getOrDefault("fields", List.of())) {
            if (fieldCode.equals(String.valueOf(f.get("fieldCode")))) {
                return f.get("role") != null ? f.get("role").toString() : "";
            }
        }
        return "";
    }

    // @feature fetch @rule AT51
    private static String normalizeKeyPart(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal bd) return DecimalUtils.toCanonicalString(bd);
        if (v instanceof Number n) return DecimalUtils.toCanonicalString(new BigDecimal(n.toString()));
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }

    // @feature fetch @rule AT49
    private static Object normalizeWriteValue(Object val, String targetField, Set<String> numericFields) {
        if (val == null) return null;
        if (val instanceof Number) return normalizeKeyPart(val);
        if (numericFields != null && numericFields.contains(targetField) && !val.toString().isBlank()) {
            try {
                BigDecimal parsed = DecimalUtils.parse(val);
                if (parsed != null) return DecimalUtils.toCanonicalString(parsed);
            } catch (NumberFormatException ignored) {
                // 非法数字原样交由字段约束校验拦截
            }
        }
        return val;
    }

    private static Map<String, Object> normalizeSnapshotValues(Object rawValues, Set<String> numericFields) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (!(rawValues instanceof Map<?, ?> m)) return out;
        for (Map.Entry<?, ?> e : m.entrySet()) {
            String key = String.valueOf(e.getKey());
            out.put(key, normalizeWriteValue(e.getValue(), key, numericFields));
        }
        return out;
    }

    // @feature fetch @rule AT49
    private static String describeSourceKey(Map<String, Object> sr, List<Map<String, Object>> mappings, List<String> keyFields) {
        List<String> parts = new ArrayList<>();
        for (String kf : keyFields) {
            Object raw = null;
            for (Map<String, Object> mp : mappings) {
                if (kf.equals(String.valueOf(mp.get("targetField")))) {
                    raw = sr.get(String.valueOf(mp.get("sourceField")));
                    break;
                }
            }
            if (raw == null) raw = sr.get(kf);
            parts.add(kf + "=" + (raw == null ? "null" : raw.toString().trim()));
        }
        return String.join(", ", parts);
    }

    @SuppressWarnings("unchecked")
    private static String buildTargetNormalizedKey(Map<String, Object> tr, List<String> keyFields,
                                                   String tableType, Map<String, Object> block) {
        Map<String, Object> vals = (Map<String, Object>) tr.getOrDefault("values", Map.of());
        List<String> parts = new ArrayList<>();
        for (String kf : keyFields) {
            Object v;
            String role = "DIMENSION".equals(tableType) ? resolveDimFieldRole(block, kf) : "";
            if ("ITEM_CODE".equals(role)) {
                v = tr.get("itemCode");
            } else if ("ITEM_NAME".equals(role)) {
                v = tr.get("itemName");
            } else {
                v = vals.get(kf);
            }
            String keyPart = normalizeKeyPart(v);
            if (keyPart == null) return null;
            parts.add(kf + "=" + keyPart);
        }
        return String.join("|", parts);
    }

    private static String buildSourceNormalizedKey(Map<String, Object> sr, Map<String, Object> mappedVals,
                                                   List<String> keyFields, String tableType, Map<String, Object> block) {
        List<String> parts = new ArrayList<>();
        for (String kf : keyFields) {
            Object v = mappedVals.containsKey(kf) ? mappedVals.get(kf) : sr.get(kf);
            if ((v == null || v.toString().isBlank()) && "DIMENSION".equals(tableType)) {
                String role = resolveDimFieldRole(block, kf);
                if ("ITEM_CODE".equals(role)) v = sr.get("itemCode");
                else if ("ITEM_NAME".equals(role)) v = sr.get("itemName");
            }
            String keyPart = normalizeKeyPart(v);
            if (keyPart == null) return null;
            parts.add(kf + "=" + keyPart);
        }
        return String.join("|", parts);
    }
}
