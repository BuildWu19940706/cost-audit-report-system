package com.pipeline.report.module.excel.application;

import com.pipeline.report.kernel.guard.WritePolicy;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.engine.grid.BlockDisplayPolicy;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.kernel.execution.ExecutionLedgerService.StageRow;
import com.pipeline.report.kernel.execution.ExecutionLedgerService;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.module.excel.infra.*;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;
import com.pipeline.report.module.fill.facade.InstanceLockPolicy;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

import static com.pipeline.report.module.excel.domain.ExcelBlockRules.*;

@Service
@RequiredArgsConstructor
public class CommitImportUseCase {
    private final TemplateFacade templates;
    private final FillDataFacade fillService;
    private final ExcelReadProjection projection;
    private final FillInstanceFacade instances;
    private final ExecutionLedgerService ledger;
    private final AuditLogService auditLogService;
    private final TransactionTemplate transactions;

    // @feature excel-io @rule AT20
    public Map<String, Object> commitImport(Long execGid) {
        WritePolicy.requireNormalWorkspace();
        return transactions.execute(status -> commitLocked(execGid));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> commitLocked(long execGid) {
        // 多单位只授权主表还不够，预检记录中的每个实际写入目标都必须在当前用户管辖内。
        var targets = projection.targets(execGid);
        if (targets.isEmpty()) throw new BizException("NOT_FOUND", "导入预检记录不存在: " + execGid);
        Map<String, Object> target = targets.get(0);
        if (!"IMPORT".equals(target.get("EXEC_KIND"))) {
            throw new BizException("CONTEXT_MISMATCH", "执行记录类型不是 Excel 导入: " + target.get("EXEC_KIND"));
        }
        long relUnitGid = ((Number) target.get("REL_UNIT_GID")).longValue();
        Map<String, Object> payload = JsonCodec.parseMapExact(target.get("EXPECTED_CONTEXT_JSON"));
        boolean multiOrgUpdateOnly = Boolean.TRUE.equals(payload.get("multiOrgUpdateOnly"));
        Map<String, Map<String, Object>> unitExps = multiOrgUpdateOnly
                ? (Map<String, Map<String, Object>>) payload.getOrDefault("unitExpectations", Map.of())
                : Map.of(String.valueOf(relUnitGid), payload);
        Set<Long> readableIds = new TreeSet<>();
        readableIds.add(relUnitGid);
        for (String id : unitExps.keySet()) readableIds.add(Long.parseLong(id));
        // READABLE 在实例锁内复核菜单和管辖范围，通过后才能返回幂等结果。
        var readable = instances.lockInstances(readableIds, true, InstanceLockPolicy.readable("REPORT_FILL"));
        var lockedRows = projection.lockExecution(execGid, relUnitGid);
        if (lockedRows.isEmpty() || !Objects.equals(target.get("EXPECTED_CONTEXT_JSON"), lockedRows.get(0).get("EXPECTED_CONTEXT_JSON"))) {
            throw new BizException("CONTEXT_MISMATCH", "导入预检范围已变更，请重新预检");
        }
        Map<String, Object> exec = lockedRows.get(0);
        if ("COMMITTED".equals(exec.get("EXEC_STATE"))) {
            return Map.of("execGid", execGid, "status", "COMMITTED", "idempotent", true);
        }
        if (exec.get("EXPIRES_AT") instanceof Timestamp ts && ts.toInstant().isBefore(Instant.now())) {
            throw new BizException("PREVIEW_EXPIRED", "导入预检已过期，请重新上传文件预检");
        }

        String targetBlockKey = payload.get("targetBlockKey") == null ? null : payload.get("targetBlockKey").toString().trim();
        if (targetBlockKey == null || targetBlockKey.isEmpty()) {
            throw new BizException("VALIDATION_ERROR",
                    "该预检记录缺少目标数据块（旧整表回导已停用），请进入目标数据块重新下载标准回导文件并预检");
        }

        String periodKey = String.valueOf(payload.get("periodKey"));
        String detailMode = String.valueOf(payload.get("detailImportMode"));
        Map<Long, Integer> dataRevs = new HashMap<>();
        Map<Long, Integer> bindingRevs = new HashMap<>();
        unitExps.forEach((id, expectation) -> {
            long unitId = Long.parseLong(id);
            dataRevs.put(unitId, ((Number) expectation.get("expectedDataRev")).intValue());
            bindingRevs.put(unitId, ((Number) expectation.get("expectedBindingRev")).intValue());
        });
        var policy = new InstanceLockPolicy("REPORT_FILL", InstanceLockPolicy.Guard.WRITABLE,
                ChangeOrigin.EXCEL_IMPORT, dataRevs, bindingRevs);
        var writable = instances.lockInstances(dataRevs.keySet(), true, policy).targets();
        var ctx = readable.snapshot(relUnitGid);
        Map<String, Map<String, Object>> tmplBlockByKey = templateBlocksByKey(templates.getVersionDefinition(ctx.tmplVersionGid()).toLegacyMap());
        Set<String> importBlocks = validateImportBlocks(tmplBlockByKey,
                (List<Map<String, Object>>) payload.get("blocks"), targetBlockKey, detailMode);
        if (multiOrgUpdateOnly) {
            Map<String, Object> tb = requireFillBlock(tmplBlockByKey, targetBlockKey);
            if (!"UPDATE_ONLY".equals(detailMode)
                    || !BlockDisplayPolicy.isDetail(tb)
                    || !BlockDisplayPolicy.isMultiOrgAllowed(tb)
                    || "DISABLED".equals(resolveExcelImportPolicy(tb))) {
                throw new BizException("VALIDATION_ERROR", "当前明细块策略已变更，不再支持多单位覆盖更新回导");
            }
        }

        // 读取暂存行并复核 STAGE_HASH 完整性
        var stages = ledger.readStages(execGid);
        if (!StageImportUseCase.stageHash(stages).equals(exec.get("STAGE_HASH"))) {
            throw new BizException("STAGE_CORRUPTED", "导入暂存数据完整性校验失败，请重新上传预检");
        }

        Map<Long, Map<String, List<StageRow>>> groups = new TreeMap<>();
        for (var row : stages) {
            if (row.targetRelUnitGid() == null || !writable.containsKey(row.targetRelUnitGid())
                    || !importBlocks.contains(row.blockKey()) || !"DELTA".equals(row.kind())
                    || !Set.of("UPDATE", "INSERT", "DELETE").contains(row.operation())
                    || multiOrgUpdateOnly && !"UPDATE".equals(row.operation())
                    || !Objects.equals(row.recordKey(), row.payload().get("recordKey"))) {
                throw new BizException("STAGE_CORRUPTED", "导入暂存数据超出预检范围，请重新上传预检");
            }
            groups.computeIfAbsent(row.targetRelUnitGid(), k -> new TreeMap<>())
                    .computeIfAbsent(row.blockKey(), k -> new ArrayList<>()).add(row);
        }
        if (!multiOrgUpdateOnly) groups.putIfAbsent(relUnitGid, Map.of());
        int totalUpserted = 0;
        int totalDeleted = 0;
        int mainRevision = ctx.dataRev();
        for (var unit : groups.entrySet()) {
            long id = unit.getKey();
            int inTxDataRev = writable.get(id).dataRev();
            int upserted = 0;
            int deleted = 0;
            for (var block : unit.getValue().entrySet()) {
                List<Map<String, Object>> rows = new ArrayList<>();
                List<String> deletes = new ArrayList<>();
                for (var row : block.getValue()) {
                    if ("DELETE".equals(row.operation())) deletes.add(row.recordKey());
                    else rows.add(row.payload());
                }
                var result = fillService.saveGeneratedBlockData(id, block.getKey(), Map.of(
                        "periodKey", periodKey, "expectedDataRev", inTxDataRev,
                        "expectedBindingRev", bindingRevs.get(id), "rows", rows, "deleteRecordKeys", deletes),
                        ChangeOrigin.EXCEL_IMPORT);
                // 无变化的块不会抬升修订，下一块必须使用实际返回值。
                inTxDataRev = ((Number) result.get("dataRev")).intValue();
                upserted += ((Number) result.get("upsertedCount")).intValue();
                deleted += ((Number) result.get("deletedCount")).intValue();
            }
            if (id == relUnitGid) mainRevision = inTxDataRev;
            totalUpserted += upserted;
            totalDeleted += deleted;
            auditLogService.record(ctx.taskGid(), id, execGid, "EXCEL_IMPORT", String.valueOf(execGid),
                    null, null, null, multiOrgUpdateOnly
                            ? Map.of("detailImportMode", detailMode, "multiOrgUpdateOnly", true, "totalUpserted", upserted)
                            : Map.of("detailImportMode", detailMode, "totalUpserted", upserted, "totalDeleted", deleted),
                    multiOrgUpdateOnly ? "多单位覆盖更新Excel回导提交" : "标准Excel回导提交", periodKey);
        }
        if (!ledger.updateExecution(execGid, "PREVIEWED", "COMMITTED", JsonCodec.parseMapExact(exec.get("RESULT_JSON")))) {
            throw new BizException("REV_CONFLICT", "导入任务状态已变更或已提交，请刷新查看", null, true);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("execGid", execGid);
        response.put("status", "COMMITTED");
        response.put("totalUpserted", totalUpserted);
        response.put("totalDeleted", totalDeleted);
        response.put("dataRev", mainRevision);
        if (multiOrgUpdateOnly) response.put("affectedUnitCount", groups.size());
        return response;
    }
}
