package com.pipeline.report.module.fetch;

import com.fasterxml.jackson.core.type.TypeReference;
import com.pipeline.report.adapter.ExternalFetchAdapter;
import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.common.*;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.InstanceLockPort;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.template.facade.TemplateFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * 接口取数引擎（中台 / 内部预置接口，T01～T09 / R61～R63 / AT48～AT59）。
 * 完整支持 4 种写入策略（FIELD_UPDATE / CLEAR_FIELDS_WRITE / CLEAR_DATA_WRITE / SYNC_KEYS）
 * 与 3 种成功空集策略（KEEP / ERROR / CLEAR_SCOPE），严格执行拉取→暂存→预检→二次复核→单实例原子提交。
 * 规格 §8.1：「清空取数结果字段后写入」遇成功空集保留原数据，因此该写入策略下的 CLEAR_SCOPE 归一为 KEEP。
 */
@Service
@RequiredArgsConstructor
public class FetchExecutionService {

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final WriteGuardService writeGuard;
    @Autowired private InstanceLockPort instances;
    private final TemplateFacade templateFacade;
    private final FillDataFacade fillDataFacade;
    private final ExternalFetchAdapter fetchAdapter;
    private final OrgAdapter orgAdapter;
    private final AuditLogService auditLogService;
    private final FetchProfileService fetchProfileService;
    private final PeriodResolver periodResolver;

    private static final int MAX_FETCH_PAGES = 200;
    private static final int MAX_FETCH_ROWS = 100_000;

    /**
     * 预检并暂存外部接口取数结果（承载 4 写 3 空策略 T01–T09 / AT48–AT59）。
     * <p>
     * 核心约束：
     * <ul>
     *   <li>{@code periodKey} 在 {@code ROW_PERIOD} 模式下按指定期间隔离写入范围，在 {@code TASK_WIDE} 模式下固定归入 {@code TASK_PERIOD}。</li>
     *   <li>系统上下文入参（taskGid/dataVersionGid/compId/compCode）在末位强制覆盖，防止业务参数注入越权。</li>
     *   <li>维度表禁止使用删除记录类策略（CLEAR_DATA_WRITE / SYNC_KEYS）与 CLEAR_SCOPE 空集策略。</li>
     *   <li>外部接口失败、缺少契约字段或分页不完整时直接阻断并返回原数据完整保留（AT54 / AT59）。</li>
     * </ul>
     *
     * @param relUnitGid    资料实例主键
     * @param blockKey      数据块标识
     * @param planKey       取数方案标识
     * @param periodKey     期间键（可选）
     * @param runtimeParams 运行时业务查询参数（可选）
     * @return 含 {@code execGid}、增改删统计与抽样预览的预检摘要
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> previewFetch(Long relUnitGid, String blockKey, String planKey,
                                            String periodKey, Map<String, Object> runtimeParams) {
        return previewFetch(relUnitGid, blockKey, planKey, periodKey, runtimeParams, null);
    }

    /**
     * 预检并暂存外部接口取数结果（AT79：方案锁定取数规则，未绑定方案回退块默认规则）。
     * <p>
     * 规则解析优先级：数据版本绑定的取数方案指定规则 &gt; 调用方显式传入的规则 &gt; 数据块默认规则。
     * 接口一律由规则 {@code RESOURCE_GID} 解析；{@code requestedResourceCode} 仅保留兼容入参，
     * 不再参与路由，实际使用接口以规则为准并写入预检上下文。
     */
    // @feature fetch @rule AT79
    @SuppressWarnings("unchecked")
    public Map<String, Object> previewFetch(Long relUnitGid, String blockKey, String planKey,
                                            String periodKey, Map<String, Object> runtimeParams,
                                            String requestedResourceCode) {
        WriteGuardService.InstanceContext ctx = writeGuard.requireWritable(relUnitGid, "FETCH_EXEC", null, null, true);
        Map<String, Object> tmplDef = templateFacade.getVersionDefinition(ctx.getTmplVersionGid()).toLegacyMap();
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
        Optional<FetchProfileService.LockedRoute> lockedOpt =
                fetchProfileService.resolveLockedRoute(ctx.getDataVersionGid(), tmplGid, blockKey);
        FetchProfileService.LockedRoute lockedRoute = lockedOpt.orElse(null);
        boolean lockedByProfile = lockedRoute != null;
        String fetchProfileName = lockedRoute != null ? lockedRoute.profileName() : null;
        Map<String, Object> plan;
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
            plan = plans.stream()
                    .filter(p -> lockedPlanKey.equals(p.get("planKey")))
                    .findFirst()
                    .orElseThrow(() -> new BizException("NOT_FOUND",
                            "取数方案锁定的取数规则 [" + lockedPlanKey + "] 不在当前模板版本中，请先发布含该规则的版本或调整方案"));
        } else if (planKey != null && !planKey.isBlank()) {
            plan = plans.stream()
                    .filter(p -> planKey.equals(p.get("planKey")))
                    .findFirst()
                    .orElseThrow(() -> new BizException("NOT_FOUND", "取数规则不存在: " + planKey));
        } else {
            plan = plans.stream()
                    .filter(p -> Boolean.TRUE.equals(p.get("isDefault")))
                    .findFirst()
                    .orElse(plans.get(0));
        }
        String effectivePlanKey = String.valueOf(plan.get("planKey"));
        String resourceCode = plan.get("resourceCode") != null ? plan.get("resourceCode").toString().trim() : null;
        if (resourceCode == null || resourceCode.isBlank()) {
            throw new BizException("CONFIG_REQUIRED", "取数规则 [" + effectivePlanKey + "] 未绑定取数接口，请先在模板设计器中补选接口");
        }

        String tableType = String.valueOf(block.get("tableType"));
        String storageMode = String.valueOf(block.get("storageMode"));
        String writeStrategy = String.valueOf(plan.get("writeStrategy"));
        String emptyPolicy = String.valueOf(plan.get("emptyPolicy"));
        // CR-010 K23：periodMode 停用，期间一律以传入期间为准并按资料形态校验合法集合，不再回退硬编码哨兵
        String rowPeriodKey = periodResolver.normalizeForWrite(relUnitGid, periodKey);
        int periodYear = PeriodResolver.yearOf(rowPeriodKey);

        if ("DIMENSION".equals(tableType) && Set.of("CLEAR_DATA_WRITE", "SYNC_KEYS").contains(writeStrategy)) {
            throw new BizException("VALIDATION_ERROR", "维度表禁止使用删除记录类写入策略: " + writeStrategy);
        }
        if ("DIMENSION".equals(tableType) && "CLEAR_SCOPE".equals(emptyPolicy)) {
            throw new BizException("VALIDATION_ERROR", "维度表禁止使用空集删除范围策略 CLEAR_SCOPE");
        }

        // 构造受控接口入参（自动拼接数据块固定查询参数，系统上下文不可被业务参数覆盖）
        OrgAdapter.OrgNode org = orgAdapter.getOrg(ctx.getSourceCompId());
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
        callParams.put("taskGid", ctx.getTaskGid());
        callParams.put("dataVersionGid", ctx.getDataVersionGid());
        callParams.put("compId", ctx.getSourceCompId());
        callParams.put("compCode", org.getCompCode());
        // CR-010 K23：服务端注入期间上下文，方案参数可用 {{periodKey}} / {{periodYear}} 占位符接接口键
        callParams.put("periodKey", rowPeriodKey);
        callParams.put("periodYear", periodYear);

        // 方案附加参数在合入时严格跳过系统保留上下文键（AT79）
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
        Map<String, Object> resolvedParams = applyPeriodPlaceholders(callParams, rowPeriodKey, periodYear);
        callParams.clear();
        callParams.putAll(resolvedParams);

        // 1. 完整分页拉取接口数据（校验失败/分页中断/缺少应有字段，绝不把错误当成功空集 AT54 / AT59）
        List<Map<String, Object>> sourceRows = new ArrayList<>();
        String sourceBatch = null;
        // 用 Math.max 追踪各页响应声明的最大总页数与总条数，防止外部接口中途误返回 hasMore=false 造成截断数据覆盖原表
        int declaredTotalPages = 0;
        int declaredTotalCount = 0;
        int pageNo = 1;
        while (true) {
            if (pageNo > MAX_FETCH_PAGES) {
                throw new BizException("LIMIT_EXCEEDED", "取数接口分页次数超过上限(" + MAX_FETCH_PAGES + "页)，原数据已完整保留");
            }
            ExternalFetchAdapter.FetchPageResponse resp = fetchAdapter.fetchPage(resourceCode, callParams, pageNo, 500);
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
        // 分页循环结束后二次核验：实际拉取页数或总行数未达到接口声明值，视为截断异常直接阻断（T09 / AT54）
        if ((declaredTotalPages > 0 && pageNo < declaredTotalPages)
                || (declaredTotalCount > 0 && sourceRows.size() < declaredTotalCount)) {
            throw new BizException("FETCH_INCOMPLETE",
                    "取数接口分页结果不完整（已拉取 " + pageNo + "/" + declaredTotalPages + " 页，记录 "
                            + sourceRows.size() + "/" + declaredTotalCount + " 条），原数据已完整保留");
        }

        // 2. 加载目标范围当前已保存记录
        Map<String, Object> targetLoaded = fillDataFacade.loadBlockRows(relUnitGid, block, rowPeriodKey, 1, 100000);
        List<Map<String, Object>> targetRows = (List<Map<String, Object>>) targetLoaded.get("rows");

        List<String> keyFields = (List<String>) plan.getOrDefault("keyFields", List.of());
        if (keyFields.isEmpty() && "DIMENSION".equals(tableType)) {
            List<String> blockMatch = (List<String>) block.getOrDefault("matchFields", List.of());
            keyFields = blockMatch;
        }
        List<Map<String, Object>> mappings = (List<Map<String, Object>>) plan.getOrDefault("mappings", List.of());
        if (mappings.isEmpty()) {
            throw new BizException("CONFIG_REQUIRED", "取数方案尚未配置返回字段映射");
        }

        Set<String> numericFields = new HashSet<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) block.getOrDefault("fields", List.of())) {
            if ("NUMBER".equals(f.get("dataType")) && f.get("fieldCode") != null) {
                numericFields.add(String.valueOf(f.get("fieldCode")));
            }
        }
        List<Map<String, Object>> stageActions = new ArrayList<>();
        int insertCount = 0;
        int updateCount = 0;
        int clearFieldCount = 0;
        int deleteCount = 0;

        // 3. 成功空集处理（T09 / AT53）
        // 规格 §8.1：「清空取数结果字段后写入」遇成功空集保留原数据，不生成任何删除或清字段动作
        boolean clearFieldsWrite = "CLEAR_FIELDS_WRITE".equals(writeStrategy);
        // 仅成功空集时才需要归一，非空集仍回报方案原策略
        String appliedEmptyPolicy = (sourceRows.isEmpty() && clearFieldsWrite && "CLEAR_SCOPE".equals(emptyPolicy))
                ? "KEEP" : emptyPolicy;
        if (sourceRows.isEmpty()) {
            if ("ERROR".equals(appliedEmptyPolicy)) {
                throw new BizException("EMPTY_RESULT", "接口返回零条数据，按空集策略 [ERROR] 中止并保留原数据");
            } else if ("CLEAR_SCOPE".equals(appliedEmptyPolicy)) {
                // 删除只作用于公共/ENTITY 明细（维度表已在方案执行前拦截删除类策略）
                for (Map<String, Object> tr : targetRows) {
                    Map<String, Object> delAct = new LinkedHashMap<>();
                    delAct.put("op", "DELETE");
                    delAct.put("recordKey", tr.get("recordKey"));
                    delAct.put("before", normalizeSnapshotValues(tr.get("values"), numericFields));
                    stageActions.add(delAct);
                    deleteCount++;
                }
            }
            // KEEP（含 CLEAR_FIELDS_WRITE + CLEAR_SCOPE 归一为 KEEP）不产生任何变更动作
        } else {
            // 构建目标索引（校验多义键）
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

            // 校验来源键非空且唯一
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

            // 按四种写入策略计算暂存变更集（AT49～AT52）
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
                    // 先处理目标中未返回的旧行：清空可写映射结果字段，保留记录、主键和未映射备注
                    for (Map.Entry<String, Map<String, Object>> e : targetByKey.entrySet()) {
                        if (!sourceByKey.containsKey(e.getKey())) {
                            // 模板合成行（未落库）本无值可清，不产生 CLEAR_FIELDS，避免造空记录（CR-006 4.15）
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
        }

        // 4. 写入 EXECUTION 与 EXEC_STAGE 暂存表
        long execGid = idGenerator.nextId();
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        List<Object[]> stageArgs = new ArrayList<>(stageActions.size());
        List<String> payloadHashes = new ArrayList<>(stageActions.size());
        for (Map<String, Object> act : stageActions) {
            String actJson = JsonUtils.toJson(act);
            String actHash = JsonUtils.sha256(actJson);
            payloadHashes.add(actHash);
            stageArgs.add(new Object[] {
                    idGenerator.nextId(), execGid, stageArgs.size() + 1, relUnitGid, blockKey,
                    String.valueOf(act.get("recordKey")), String.valueOf(act.get("op")),
                    actJson, actHash, now, user, now, user
            });
        }
        // CR-010 K28：REQUEST_HASH / STAGE_HASH 纳入期间，基于暂存原串逐行哈希聚合，消除反序列化再序列化表示差异
        String stageHash = JsonUtils.sha256(Map.of("periodKey", rowPeriodKey, "payloadHashes", payloadHashes));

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
        // 归一后的实际空集策略：CLEAR_FIELDS_WRITE + CLEAR_SCOPE 遇空集按 KEEP 执行（§8.1）
        previewContext.put("emptyPolicyApplied", appliedEmptyPolicy);
        previewContext.put("rowPeriodKey", rowPeriodKey);
        previewContext.put("tableType", tableType);
        previewContext.put("taskGid", ctx.getTaskGid());
        previewContext.put("expectedDataRev", ctx.getDataRev());
        previewContext.put("expectedBindingRev", ctx.getBindingRev());
        previewContext.put("stageHash", stageHash);
        previewContext.put("sourceRowCount", sourceRows.size());
        previewContext.put("insertCount", insertCount);
        previewContext.put("updateCount", updateCount);
        previewContext.put("clearFieldCount", clearFieldCount);
        previewContext.put("deleteCount", deleteCount);

        String contextJson = JsonUtils.toJson(previewContext);

        Timestamp expiresAt = Timestamp.from(Instant.now().plusSeconds(2L * 3600));
        transactionTemplate.executeWithoutResult(status -> {
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_EXECUTION (EXEC_GID, TASK_GID, REL_UNIT_GID, BLOCK_KEY, EXEC_KIND, REQUEST_ID, REQUEST_HASH, " +
                    "EXEC_STATE, EXPECTED_CONTEXT_JSON, RUN_CONFIG_JSON, STAGE_HASH, RESULT_JSON, EXPIRES_AT, PERIOD_KEY, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, 'FETCH', ?, ?, 'PREVIEWED', ?, '{}', ?, ?, ?, ?, ?, ?, ?, ?)",
                    execGid, ctx.getTaskGid(), relUnitGid, blockKey, "PRE_" + execGid, stageHash,
                    contextJson, stageHash, contextJson, expiresAt, rowPeriodKey, now, user, now, user);

            for (int start = 0; start < stageArgs.size(); start += 500) {
                jdbcTemplate.batchUpdate(
                        "INSERT INTO OOS_PC_RPT_EXEC_STAGE (STAGE_GID, EXEC_GID, SEQ_NO, STAGE_KIND, TARGET_REL_UNIT_GID, BLOCK_KEY, " +
                        "RECORD_KEY, OPERATION, PAYLOAD_JSON, PAYLOAD_HASH, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                        "VALUES (?, ?, ?, 'FETCH', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        stageArgs.subList(start, Math.min(start + 500, stageArgs.size())));
            }
        });

        previewContext.put("execGid", execGid);
        previewContext.put("previewActions", stageActions.size() > 50 ? stageActions.subList(0, 50) : stageActions);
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

    /**
     * 二次复核并单实例原子提交暂存的取数结果（AT11：预览后有人改数或换版直接拦截，原数据保留）。
     */
    // @feature fetch @rule AT11
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> commitFetch(Long execGid, String requestId) {
        // 先定位实例。拿到实例锁并复核菜单、管辖单位后，才允许查询执行状态和回放。
        List<Map<String, Object>> execRows = jdbcTemplate.queryForList(
                "SELECT EXEC_KIND, REL_UNIT_GID FROM OOS_PC_RPT_EXECUTION WHERE EXEC_GID = ?", execGid);
        if (execRows.isEmpty()) {
            throw new BizException("NOT_FOUND", "取数执行记录不存在: " + execGid);
        }
        Map<String, Object> target = execRows.get(0);
        if (!"FETCH".equals(target.get("EXEC_KIND"))) {
            throw new BizException("INVALID_EXEC_KIND", "该执行记录不是取数预览批次，禁止提交");
        }
        long relUnitGid = ((Number) target.get("REL_UNIT_GID")).longValue();
        instances.lockReadable(List.of(relUnitGid), true, "FETCH_EXEC");
        List<Map<String, Object>> lockedRows = jdbcTemplate.queryForList("""
                SELECT * FROM OOS_PC_RPT_EXECUTION
                 WHERE EXEC_GID = ? AND REL_UNIT_GID = ? AND EXEC_KIND = 'FETCH' FOR UPDATE
                """, execGid, relUnitGid);
        if (lockedRows.isEmpty()) throw new BizException("CONTEXT_MISMATCH", "取数批次目标已变更，请重新预检");
        Map<String, Object> exec = lockedRows.get(0);
        if ("COMMITTED".equals(exec.get("EXEC_STATE"))) {
            return Map.of("execGid", execGid, "status", "COMMITTED", "idempotent", true);
        }
        if (!"PREVIEWED".equals(exec.get("EXEC_STATE"))) {
            throw new BizException("INVALID_STATE", "取数批次当前状态不允许提交: " + exec.get("EXEC_STATE"));
        }
        if (exec.get("EXPIRES_AT") instanceof Timestamp expTs && expTs.toInstant().isBefore(Instant.now())) {
            throw new BizException("EXPIRED", "该取数预览批次已过期，请重新执行取数预览");
        }
        String blockKey = String.valueOf(exec.get("BLOCK_KEY"));
        Map<String, Object> pCtx = JsonUtils.parseMap(exec.get("EXPECTED_CONTEXT_JSON"));
        Integer expDataRev = ((Number) pCtx.get("expectedDataRev")).intValue();
        Integer expBindingRev = ((Number) pCtx.get("expectedBindingRev")).intValue();
        String rowPeriodKey = periodResolver.normalizeForWrite(relUnitGid,
                pCtx.get("rowPeriodKey") != null ? pCtx.get("rowPeriodKey").toString() : null);

        // AT11 冲突复核：预览后若其他人保存或换版，此处直接抛 REV_CONFLICT / BINDING_CHANGED
        var ctx = instances.lockWritable("FETCH_EXEC", ChangeOrigin.EXTERNAL_FETCH,
                Map.of(relUnitGid, expDataRev), Map.of(relUnitGid, expBindingRev)).get(relUnitGid);

        List<Map<String, Object>> stages = jdbcTemplate.queryForList(
                "SELECT PAYLOAD_JSON, PAYLOAD_HASH FROM OOS_PC_RPT_EXEC_STAGE WHERE EXEC_GID = ? ORDER BY SEQ_NO",
                execGid);

        List<Map<String, Object>> upsertRows = new ArrayList<>();
        List<String> deleteKeys = new ArrayList<>();
        List<String> payloadHashes = new ArrayList<>(stages.size());
        for (Map<String, Object> s : stages) {
            String rawJson = s.get("PAYLOAD_JSON") != null ? s.get("PAYLOAD_JSON").toString() : "";
            String storedRowHash = s.get("PAYLOAD_HASH") != null ? s.get("PAYLOAD_HASH").toString() : "";
            String actualRowHash = JsonUtils.sha256(rawJson);
            if (!storedRowHash.isBlank() && !storedRowHash.equals(actualRowHash)) {
                throw new BizException("STAGE_CORRUPTED", "取数暂存明细单行校验和不一致，已拒绝提交以防数据篡改");
            }
            payloadHashes.add(actualRowHash);
            Map<String, Object> payload = JsonUtils.parseMapExact(rawJson);
            String op = String.valueOf(payload.get("op"));
            if ("DELETE".equals(op)) {
                deleteKeys.add(String.valueOf(payload.get("recordKey")));
            } else {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("recordKey", payload.get("recordKey"));
                if (payload.get("itemKey") != null && !payload.get("itemKey").toString().isBlank()) {
                    r.put("itemKey", payload.get("itemKey"));
                }
                Map<String, Object> vals = (Map<String, Object>) payload.getOrDefault("values", Map.of());
                Map<String, Object> states = new LinkedHashMap<>();
                for (String k : vals.keySet()) {
                    states.put(k, "FETCHED");
                }
                r.put("values", vals);
                r.put("valueStates", states);
                upsertRows.add(r);
            }
        }
        String storedStageHash = exec.get("STAGE_HASH") != null ? exec.get("STAGE_HASH").toString() : "";
        String execPeriod = exec.get("PERIOD_KEY") != null ? exec.get("PERIOD_KEY").toString() : rowPeriodKey;
        if (!storedStageHash.isBlank()
                && !storedStageHash.equals(JsonUtils.sha256(Map.of("periodKey", execPeriod, "payloadHashes", payloadHashes)))) {
            throw new BizException("STAGE_CORRUPTED", "取数暂存明细校验和与预览批次不一致，已拒绝提交以防数据篡改");
        }

        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        int locked = jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_EXECUTION SET EXEC_STATE = 'COMMITTED', LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                "WHERE EXEC_GID = ? AND EXEC_STATE = 'PREVIEWED'",
                now, user, execGid);
        if (locked == 0) {
            throw new BizException("REV_CONFLICT", "该取数批次已被其他请求并发提交或取消，请刷新查看", null, true);
        }

        Map<String, Object> saveResult = Map.of("changed", false, "dataRev", ctx.dataRev());
        if (!upsertRows.isEmpty() || !deleteKeys.isEmpty()) {
            Map<String, Object> saveReq = new LinkedHashMap<>();
            saveReq.put("periodKey", rowPeriodKey);
            saveReq.put("expectedDataRev", expDataRev);
            saveReq.put("expectedBindingRev", expBindingRev);
            saveReq.put("rows", upsertRows);
            saveReq.put("deleteRecordKeys", deleteKeys);
            saveResult = fillDataFacade.saveGeneratedBlockData(relUnitGid, blockKey, saveReq, ChangeOrigin.FORMULA_CALC);
        }

        auditLogService.record(ctx.taskGid(), relUnitGid, execGid, "FETCH_COMMIT", String.valueOf(execGid),
                blockKey, null, null, pCtx, "接口取数原子提交", rowPeriodKey);
        return Map.of("execGid", execGid, "status", "COMMITTED", "saveResult", saveResult);
    }

    /**
     * 将方案参数中的 {{periodKey}} / {{periodYear}} 占位符替换为服务端注入的期间值（CR-010 K23）。
     * 同时处理参数键，避免接口按年份拼参数名。
     */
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

    @SuppressWarnings("unchecked")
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
            // T09 / AT59：null 或空白清空旧值，0 与 false 正常作为有效值写入
            if (val instanceof String s && s.isBlank()) {
                out.put(tgtField, null);
            } else {
                // 支持可选单位换算倍数（如元转万元 0.0001），换算失败直接阻断绝不写入未换算原值
                Object multObj = mp.get("unitMultiplier");
                if (val != null && multObj != null && !multObj.toString().isBlank()) {
                    try {
                        java.math.BigDecimal num = new java.math.BigDecimal(val.toString().trim().replace(",", ""));
                        java.math.BigDecimal mult = new java.math.BigDecimal(multObj.toString().trim());
                        out.put(tgtField, DecimalUtils.toCanonicalString(num.multiply(mult)));
                    } catch (Exception ex) {
                        throw new BizException("UNIT_CONVERT_FAILED",
                                "取数字段 [" + srcField + " -> " + tgtField + "] 单位换算失败（值=" + val + ", 倍数=" + multObj + "），已中止取数并保留原数据");
                    }
                } else {
                    // BigDecimal / 数值来源统一规范化为 canonical 字符串，避免尾随零漂移与 JSON 浮点精度丢失
                    out.put(tgtField, normalizeWriteValue(val, tgtField, keyFields, numericFields));
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private String resolveDimFieldRole(Map<String, Object> block, String fieldCode) {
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

    /**
     * 主键分段值规范化：数值统一转 canonical 字符串（{@code 1001.0} → {@code 1001}），
     * 字符串只做 {@code trim} 而不解析数值（保护 {@code 01001} 这类前导零编码）。
     * 任一主键分段为空返回 {@code null}。
     */
    // @feature fetch @rule AT51
    private static String normalizeKeyPart(Object v) {
        if (v == null) return null;
        if (v instanceof java.math.BigDecimal bd) return DecimalUtils.toCanonicalString(bd);
        if (v instanceof Number n) return DecimalUtils.toCanonicalString(new java.math.BigDecimal(n.toString()));
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }

    /** 写入值规范化：数值来源与数值目标列统一转 canonical 字符串，防精度丢失与尾随零漂移。 */
    // @feature fetch @rule AT49
    private static Object normalizeWriteValue(Object val, String targetField, List<String> keyFields, Set<String> numericFields) {
        if (val == null) return null;
        if (val instanceof Number) return normalizeKeyPart(val);
        if (numericFields != null && numericFields.contains(targetField) && !val.toString().isBlank()) {
            try {
                java.math.BigDecimal parsed = DecimalUtils.parse(val);
                if (parsed != null) return DecimalUtils.toCanonicalString(parsed);
            } catch (NumberFormatException ignored) {
                // 非法数字原样交由字段约束校验拦截
            }
        }
        return val;
    }

    /** 规范化删除动作 before 快照中的 BigDecimal / 数值，避免尾随零或浮点表示漂移。 */
    private static Map<String, Object> normalizeSnapshotValues(Object rawValues, Set<String> numericFields) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (!(rawValues instanceof Map<?, ?> m)) return out;
        for (Map.Entry<?, ?> e : m.entrySet()) {
            String key = String.valueOf(e.getKey());
            out.put(key, normalizeWriteValue(e.getValue(), key, List.of(), numericFields));
        }
        return out;
    }

    /** 拼装来源键原始值描述，仅用于 FIELD_UPDATE 失败提示，便于定位两侧主键差异。 */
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

    /**
     * 生成目标表已存行的归一化主键（格式：{@code keyField1=val1|keyField2=val2}）。
     * 维度表会按字段维度角色（{@code ITEM_CODE} / {@code ITEM_NAME}）回退读取行顶层属性；
     * 若任一主键字段为空则返回 {@code null}，表示该行不可参与主键匹配。
     */
    @SuppressWarnings("unchecked")
    private String buildTargetNormalizedKey(Map<String, Object> tr, List<String> keyFields, String tableType, Map<String, Object> block) {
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

    /**
     * 生成外部接口源数据的归一化主键（格式同 {@link #buildTargetNormalizedKey}）。
     * 优先取映射后字段值，其次取原始字段值，维度表仍为空时再按 {@code ITEM_CODE}/{@code ITEM_NAME} 角色回退；
     * 任一主键缺失返回 {@code null}，触发上层拒写或跳过逻辑。
     */
    private String buildSourceNormalizedKey(Map<String, Object> sr, Map<String, Object> mappedVals, List<String> keyFields, String tableType, Map<String, Object> block) {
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
