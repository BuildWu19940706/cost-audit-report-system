package com.pipeline.report.module.excel.application;
import com.pipeline.report.kernel.guard.WritePolicy;
import com.pipeline.report.adapter.port.OrgNode;
import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.engine.grid.BlockDisplayPolicy;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.kernel.execution.ExecutionLedgerService.StageRow;
import com.pipeline.report.kernel.execution.ExecutionLedgerService;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.kernel.period.MaterialPeriod;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.module.excel.domain.ImportDiffPlanner;
import com.pipeline.report.module.excel.infra.*;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;

import static com.pipeline.report.module.excel.domain.ExcelBlockRules.*;
import static com.pipeline.report.module.excel.domain.ExcelRowFingerprint.editableRowHash;

@Service
@RequiredArgsConstructor
public class StageImportUseCase {
    private final WriteGuardService writeGuard;
    private final TemplateFacade templates;
    private final FillDataFacade fillService;
    private final ExcelReadProjection projection;
    private final OrgPort orgAdapter;
    private final PeriodResolver periodResolver;
    private final ExecutionLedgerService ledger;
    private final TransactionTemplate transactions;
    private final ExcelWorkbookParser parser;

    // @feature excel-io @rule AT84
    @SuppressWarnings("unchecked")
    public Map<String, Object> previewImport(Long relUnitGid, byte[] excelBytes, String detailImportMode,
                                             List<String> keyFields, String targetBlockKey, String currentPeriodKey) {
        WritePolicy.requireNormalWorkspace();
        InstanceSnapshot ctx = writeGuard.requireReadable(relUnitGid);
        if (targetBlockKey == null || targetBlockKey.isBlank()) {
            throw new BizException("VALIDATION_ERROR", WHOLE_REPORT_IMPORT_DISABLED_MESSAGE);
        }
        String normalizedTargetBlockKey = targetBlockKey.trim();
        if (detailImportMode == null || detailImportMode.isBlank()) {
            throw new BizException("VALIDATION_ERROR", "必须显式指定回导模式");
        }
        if (!Set.of("UPDATE_ONLY", "SYNC_KEYS", "REPLACE_PERIOD", "APPEND").contains(detailImportMode)) {
            throw new BizException("VALIDATION_ERROR", "不支持的明细标准导入模式: " + detailImportMode);
        }

        Map<String, Map<String, Object>> tmplBlockByKey = templateBlocksByKey(templates.getVersionDefinition(ctx.tmplVersionGid()).toLegacyMap());
        checkExcelImportAllowed(requireFillBlock(tmplBlockByKey, normalizedTargetBlockKey), true, detailImportMode);
        MaterialPeriod importPeriod = periodResolver.resolve(relUnitGid);
        String periodKey = periodResolver.normalize(importPeriod, currentPeriodKey, true);
        var parsed = parser.parse(excelBytes, meta -> {
            validateMetadata(meta, ctx, tmplBlockByKey, normalizedTargetBlockKey, detailImportMode, importPeriod, periodKey);
            return tmplBlockByKey;
        });
        var meta = parsed.metadata();
        boolean multiOrgUpdateOnly = Boolean.TRUE.equals(meta.get("multiOrgUpdateOnly"));
        if (!multiOrgUpdateOnly) {
            writeGuard.requireWritable(relUnitGid, "REPORT_FILL", ChangeOrigin.EXCEL_IMPORT, ctx.dataRev(), ctx.bindingRev());
        }
        List<Map<String, Object>> metaBlocks = (List<Map<String, Object>>) meta.get("blocks");
        List<String> cleanKeyFields = keyFields == null ? List.of()
                : keyFields.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isBlank()).toList();

        List<Map<String, Object>> blockSummaries = new ArrayList<>();
        List<Map<String, Object>> clearedFields = new ArrayList<>();
        List<Map<String, Object>> ignoredFields = new ArrayList<>();
        List<StageRow> stages = new ArrayList<>();
        int totalRows = 0;
        int totalInsert = 0;
        int totalUpdate = 0;
        int totalDelete = 0;
        int totalUnchanged = 0;
        Map<String, Map<String, Object>> unitExpectations = new LinkedHashMap<>();
        List<Map<String, Object>> affectedUnits = new ArrayList<>();

        for (var mb : metaBlocks) {
            String bk = String.valueOf(mb.get("blockKey"));
            Map<String, Object> tmplBlock = tmplBlockByKey.get(bk);
            String tableType = String.valueOf(mb.get("tableType"));
            List<Map<String, Object>> cols = (List<Map<String, Object>>) mb.get("fields");
            // REPLACE_PERIOD / APPEND / SYNC_KEYS 明细回导：明示不可写列（只读/公式列）将被过滤；REPLACE_PERIOD 额外列出文件缺失将被清空的列
            if ("DETAIL".equals(tableType) && tmplBlock != null
                    && ("REPLACE_PERIOD".equals(detailImportMode) || "APPEND".equals(detailImportMode) || "SYNC_KEYS".equals(detailImportMode))) {
                Set<String> writableCodes = editableFieldCodes(tmplBlock);
                Set<String> fileCodes = new LinkedHashSet<>();
                for (Map<String, Object> col : cols) {
                    if (col.get("fieldCode") != null) fileCodes.add(col.get("fieldCode").toString());
                }
                String blockName = String.valueOf(tmplBlock.getOrDefault("blockName", bk));
                for (Map<String, Object> tf : (List<Map<String, Object>>) tmplBlock.getOrDefault("fields", List.of())) {
                    String fc = tf.get("fieldCode") != null ? tf.get("fieldCode").toString() : "";
                    String role = tf.get("role") != null ? tf.get("role").toString() : "";
                    if (fc.isBlank() || "ITEM_CODE".equals(role) || "ITEM_NAME".equals(role)) continue;
                    String fn = tf.get("fieldName") != null ? tf.get("fieldName").toString() : fc;
                    Map<String, Object> entry = Map.of("blockKey", bk, "blockName", blockName,
                            "fieldCode", fc, "fieldName", fn);
                    if ("REPLACE_PERIOD".equals(detailImportMode) && !fileCodes.contains(fc)) {
                        clearedFields.add(entry);
                    } else if (fileCodes.contains(fc) && !writableCodes.contains(fc)) {
                        ignoredFields.add(entry);
                    }
                }
            }

            var parsedRows = parsed.rows().get(bk);
            totalRows += parsedRows.size();
            int blkIns = 0, blkUpd = 0, blkDel = 0;
            if ("DIMENSION".equals(tableType)) {
                for (var row : parsedRows) {
                    stages.add(new StageRow(stages.size() + 1L, "DELTA", relUnitGid, bk,
                            Objects.toString(row.get("recordKey"), null), "UPDATE", row));
                    blkUpd++;
                }
            } else if ("DETAIL".equals(tableType)) {
                if (multiOrgUpdateOnly) {
                    int before = stages.size();
                    stageMultiOrg(ctx, bk, tmplBlock, cols, parsedRows, periodKey, stages, unitExpectations, affectedUnits);
                    blkUpd = stages.size() - before;
                    totalUnchanged += parsedRows.size() - blkUpd;
                } else {
                    var current = (List<Map<String, Object>>) fillService.loadBlockRows(relUnitGid, tmplBlock,
                            periodKey, 1, 100000).getOrDefault("rows", List.of());
                    for (var change : ImportDiffPlanner.plan(detailImportMode, tmplBlock, cols, cleanKeyFields, current, parsedRows)) {
                        stages.add(new StageRow(stages.size() + 1L, "DELTA", relUnitGid, bk, change.recordKey(),
                                change.operation(), change.payload()));
                        switch (change.operation()) {
                            case "INSERT" -> blkIns++;
                            case "UPDATE" -> blkUpd++;
                            case "DELETE" -> blkDel++;
                        }
                    }
                }
            }

            totalInsert += blkIns;
            totalUpdate += blkUpd;
            totalDelete += blkDel;
            blockSummaries.add(Map.of(
                    "blockKey", bk,
                    "tableType", tableType,
                    "rowCount", parsedRows.size(),
                    "insertCount", blkIns,
                    "updateCount", blkUpd,
                    "deleteCount", blkDel
            ));
        }

        Map<String, Object> ctxPayload = new LinkedHashMap<>();
        ctxPayload.put("periodKey", periodKey);
        ctxPayload.put("detailImportMode", detailImportMode);
        ctxPayload.put("keyFields", cleanKeyFields);
        ctxPayload.put("expectedDataRev", ctx.dataRev());
        ctxPayload.put("expectedBindingRev", ctx.bindingRev());
        ctxPayload.put("totalRows", totalRows);
        ctxPayload.put("blocks", blockSummaries);
        ctxPayload.put("targetBlockKey", normalizedTargetBlockKey);
        if (multiOrgUpdateOnly) {
            ctxPayload.put("multiOrgUpdateOnly", true);
            ctxPayload.put("unitExpectations", unitExpectations);
        }

        var execution = ExecutionLedgerService.NewExecution.builder()
                .taskGid(ctx.taskGid()).relUnitGid(relUnitGid).blockKey(normalizedTargetBlockKey).periodKey(periodKey)
                .kind("IMPORT").requestId("IMP_" + UUID.randomUUID()).requestHash(JsonCodec.sha256(ctxPayload))
                .state("PREVIEWED").expectedContext(ctxPayload).runConfig(Map.of())
                .stageHash(stageHash(stages)).expiresAt(Instant.now().plusSeconds(1800))
                .result(Map.of("totalRows", totalRows, "insertCount", totalInsert, "updateCount", totalUpdate,
                        "deleteCount", totalDelete, "unchangedCount", totalUnchanged, "detailImportMode", detailImportMode,
                        "multiOrgUpdateOnly", multiOrgUpdateOnly)).build();
        long execGid = transactions.execute(status -> {
            long id = ledger.createExecution(execution);
            if (!stages.isEmpty()) ledger.writeStages(id, stages);
            return id;
        });

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("execGid", execGid);
        resp.put("relUnitGid", relUnitGid);
        resp.put("periodKey", periodKey);
        resp.put("detailImportMode", detailImportMode);
        resp.put("keyFields", cleanKeyFields);
        resp.put("multiOrgUpdateOnly", multiOrgUpdateOnly);
        resp.put("totalRows", totalRows);
        resp.put("insertCount", totalInsert);
        resp.put("updateCount", totalUpdate);
        resp.put("deleteCount", totalDelete);
        resp.put("unchangedCount", totalUnchanged);
        if (multiOrgUpdateOnly) {
            resp.put("affectedUnitCount", affectedUnits.size());
            resp.put("affectedUnits", affectedUnits);
        }
        if (!clearedFields.isEmpty()) resp.put("clearedFields", clearedFields);
        if (!ignoredFields.isEmpty()) resp.put("ignoredFields", ignoredFields);
        resp.put("blocks", blockSummaries);
        return resp;
    }

    static String stageHash(List<StageRow> stages) {
        return JsonCodec.sha256(stages.stream().map(row -> JsonCodec.sha256(JsonCodec.toJson(row.payload()))).toList());
    }

    // @feature excel-io @rule AT84 @rule AT108 @rule AT109
    @SuppressWarnings("unchecked")
    private void validateMetadata(Map<String, Object> meta, InstanceSnapshot ctx,
            Map<String, Map<String, Object>> tmplBlockByKey, String targetBlockKey, String detailImportMode,
            MaterialPeriod importPeriod, String periodKey) {
        if ("PRESENTATION".equals(meta.get("exportMode"))
                || "PIPELINE_PRESENTATION_EXCEL_V1".equals(meta.get("format"))) {
            throw new BizException("VALIDATION_ERROR", WHOLE_REPORT_IMPORT_DISABLED_MESSAGE);
        }
        if ("NORMAL_BLOCK".equals(meta.get("exportMode"))
                || "PIPELINE_BLOCK_EXPORT_V1".equals(meta.get("format"))) {
            throw new BizException("VALIDATION_ERROR",
                    "普通数据块导出文件不支持标准回导。请进入对应数据块，下载标准回导文件后再上传。");
        }
        if (!Boolean.TRUE.equals(meta.get("singleBlockExport"))) {
            throw new BizException("VALIDATION_ERROR", WHOLE_REPORT_IMPORT_DISABLED_MESSAGE);
        }
        if (!Boolean.TRUE.equals(meta.get("reimportable"))) {
            throw new BizException("VALIDATION_ERROR", WHOLE_REPORT_IMPORT_DISABLED_MESSAGE);
        }
        if (!"PIPELINE_STANDARD_EXCEL_V1".equals(meta.get("format"))
                || !"STANDARD".equals(meta.get("exportMode"))
                || !targetBlockKey.equals(meta.get("targetBlockKey"))) {
            throw new BizException("VALIDATION_ERROR", SINGLE_BLOCK_IMPORT_MESSAGE);
        }

        boolean multiOrgUpdateOnly = Boolean.TRUE.equals(meta.get("multiOrgUpdateOnly"));
        if (multiOrgUpdateOnly) {
            if (!"UPDATE_ONLY".equals(detailImportMode)) {
                throw new BizException("VALIDATION_ERROR", "多单位合并标准 Excel 仅支持在「仅覆盖更新已有行（UPDATE_ONLY）」模式下回导");
            }
            Map<String, Object> tb = requireFillBlock(tmplBlockByKey, targetBlockKey);
            if (!BlockDisplayPolicy.isDetail(tb) || !BlockDisplayPolicy.isMultiOrgAllowed(tb)) {
                throw new BizException("VALIDATION_ERROR", "仅开启多单位查看的明细数据块支持多单位覆盖更新回导");
            }
            if ("DISABLED".equals(resolveExcelImportPolicy(tb))) {
                throw new BizException("VALIDATION_ERROR", "模板已禁止该明细块 Excel 导入");
            }
        }
        long fileTmplVer;
        try {
            fileTmplVer = Long.parseLong(String.valueOf(meta.get("tmplVersionGid")).trim());
        } catch (NumberFormatException nfe) {
            throw new BizException("VALIDATION_ERROR", "身份元数据缺少或非法模板版本号");
        }
        if (fileTmplVer != ctx.tmplVersionGid()) {
            throw new BizException("BINDING_CHANGED",
                    "Excel 模板版本(" + fileTmplVer + ")与当前任务采用版本(" + ctx.tmplVersionGid() + ")不符，拒绝导入");
        }
        if (!String.valueOf(ctx.taskGid()).equals(Objects.toString(meta.get("taskGid"), "").trim())
                || !String.valueOf(ctx.relUnitGid()).equals(Objects.toString(meta.get("relUnitGid"), "").trim())) {
            throw new BizException("CONTEXT_MISMATCH", "文件不属于当前任务和资料实例，请从原资料实例下载标准回导文件");
        }
        if (!multiOrgUpdateOnly) {
            String fileCompId = Objects.toString(meta.get("sourceCompId"), "").trim();
            if (!fileCompId.equals(ctx.sourceCompId())) {
                throw new BizException("CONTEXT_MISMATCH",
                        "该 Excel 导出自其他编报单位 (" + fileCompId + ")，禁止跨单位误导入至当前单位 (" + ctx.sourceCompId() + ")");
            }
        }
        // 期间按资料形态解析：整期只收末年，分份要求文件期间与当前期间严格一致（CR-010 K24）
        Object rawFilePeriod = meta.get("periodKey");
        String filePeriod;
        try {
            filePeriod = periodResolver.normalize(importPeriod,
                    rawFilePeriod == null ? null : rawFilePeriod.toString(), false);
        } catch (BizException invalidPeriod) {
            throw new BizException("CONTEXT_MISMATCH",
                    "文件期间 " + rawFilePeriod + " 非法或不属于当前任务周期，拒绝回导");
        }
        if (!periodKey.equals(filePeriod)) {
            throw new BizException("CONTEXT_MISMATCH",
                    "文件期间 " + filePeriod + "，当前期间 " + periodKey + "，拒绝对非当前期间资料执行回导");
        }
        List<Map<String, Object>> metaBlocks = (List<Map<String, Object>>) meta.get("blocks");
        validateImportBlocks(tmplBlockByKey, metaBlocks, targetBlockKey, detailImportMode);
        if ("UPDATE_ONLY".equals(detailImportMode) && Boolean.TRUE.equals(meta.get("blankTemplate"))) {
            throw new BizException("VALIDATION_ERROR", "空白导入模板不含已有行主键，不能用于覆盖更新已有行，请先导出本块标准 Excel");
        }
    }

    // @feature excel-io @rule AT72
    @SuppressWarnings("unchecked")
    private void stageMultiOrg(InstanceSnapshot ctx, String bk, Map<String, Object> tmplBlock,
            List<Map<String, Object>> cols, List<Map<String, Object>> parsedRows, String periodKey,
            List<StageRow> stages, Map<String, Map<String, Object>> unitExpectations,
            List<Map<String, Object>> affectedUnits) {
        Set<String> editableCodes = editableFieldCodes(tmplBlock);
        Set<String> seenCompositeKeys = new HashSet<>();
        record ChangedRow(int rowIdx, String recordKey, Map<String, Object> filteredVals) {}
        Map<Long, List<ChangedRow>> changedByUnit = new LinkedHashMap<>();
        int rowIdx = 1;
        for (Map<String, Object> pr : parsedRows) {
            String rawHidden = pr.get("recordKey") != null ? pr.get("recordKey").toString().trim() : "";
            if (rawHidden.isEmpty()) {
                throw new BizException("VALIDATION_ERROR",
                        "第 " + rowIdx + " 行为新增行（缺少隐藏行主键），当前明细块禁止通过 Excel 导入新增");
            }
            String[] parts = rawHidden.split("::", -1);
            if (parts.length != 3 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) {
                throw new BizException("VALIDATION_ERROR",
                        "第 " + rowIdx + " 行的隐藏主键格式无效，请使用本块导出的标准 Excel");
            }
            long targetUnitGid;
            try {
                targetUnitGid = Long.parseLong(parts[0]);
            } catch (NumberFormatException e) {
                throw new BizException("VALIDATION_ERROR", "第 " + rowIdx + " 行的隐藏单位标识无效");
            }
            String rk = parts[1];
            String exportedHash = parts[2];
            String compositeKey = targetUnitGid + "::" + rk;
            if (!seenCompositeKeys.add(compositeKey)) {
                throw new BizException("DUPLICATE_KEY",
                        "上传 Excel 中块 [" + bk + "] 存在重复的行主键 [" + rk + "]，禁止复制已有行导入");
            }
            Map<String, Object> rawVals = (Map<String, Object>) pr.getOrDefault("values", Map.of());
            String curHash = editableRowHash(cols, editableCodes, rawVals);
            if (curHash.equals(exportedHash)) {
                rowIdx++;
                continue;
            }
            Map<String, Object> filteredVals = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : rawVals.entrySet()) {
                if (editableCodes.contains(entry.getKey())) {
                    filteredVals.put(entry.getKey(), entry.getValue());
                }
            }
            changedByUnit.computeIfAbsent(targetUnitGid, k -> new ArrayList<>())
                    .add(new ChangedRow(rowIdx, rk, filteredVals));
            rowIdx++;
        }

        if (!changedByUnit.isEmpty()) {
            CurrentUser curUser = UserContext.require();
            Map<String, String> allowedNames = new LinkedHashMap<>();
            for (OrgNode o : orgAdapter.listSelfAndDescendants(curUser.getCompId())) {
                allowedNames.put(o.getCompId(), o.getCompName());
            }
            for (Map.Entry<Long, List<ChangedRow>> unitEntry : changedByUnit.entrySet()) {
                long targetUnitGid = unitEntry.getKey();
                List<ChangedRow> unitChangedRows = unitEntry.getValue();
                int firstRowIdx = unitChangedRows.get(0).rowIdx();
                InstanceSnapshot unitCtx = writeGuard.loadFreshSnapshot(targetUnitGid);
                if (!Objects.equals(unitCtx.taskGid(), ctx.taskGid())
                        || !Objects.equals(unitCtx.dataVersionGid(), ctx.dataVersionGid())
                        || !Objects.equals(unitCtx.sourceIndexGid(), ctx.sourceIndexGid())) {
                    throw new BizException("CONTEXT_MISMATCH",
                            "第 " + firstRowIdx + " 行的记录不属于当前监审任务或资料版本，拒绝导入");
                }
                if (!allowedNames.containsKey(unitCtx.sourceCompId())) {
                    throw new BizException("FORBIDDEN",
                            "无权修改非管辖单位数据（第 " + firstRowIdx + " 行）");
                }
                String compName = allowedNames.getOrDefault(unitCtx.sourceCompId(), unitCtx.sourceCompId());
                try {
                    writeGuard.requireWritable(targetUnitGid, "REPORT_FILL", ChangeOrigin.EXCEL_IMPORT, null, null);
                } catch (BizException guardEx) {
                    // 禁代填（AT80）与修订冲突/DATA_REV 无关，不能用“数据已被修改”的措辞误导用户
                    String reason = "PROXY_FILL_FORBIDDEN".equals(guardEx.getCode())
                            ? "单位「" + compName + "」当前不允许上级代填下级数据，第 " + firstRowIdx + " 行无法写入：" + guardEx.getMessage()
                            : "单位「" + compName + "」第 " + firstRowIdx + " 行数据已被修改，但该单位当前不可写入：" + guardEx.getMessage();
                    throw new BizException(guardEx.getCode(), reason,
                            guardEx.getIssues(), guardEx.isRetryable());
                }
                // 仅针对实际改动的 recordKey 批量校验存在性（零全表查库）
                List<String> changedKeys = unitChangedRows.stream().map(ChangedRow::recordKey).toList();
                Set<String> existingKeys = new HashSet<>();
                if ("DTL_JSON".equals(tmplBlock.get("storageMode"))) {
                    existingKeys = projection.existingKeys(targetUnitGid, bk, periodKey, changedKeys);
                } else {
                    List<Map<String, Object>> unitRows = (List<Map<String, Object>>) fillService
                            .loadBlockRows(targetUnitGid, tmplBlock, periodKey, 1, 100000).getOrDefault("rows", List.of());
                    for (Map<String, Object> r : unitRows) existingKeys.add(String.valueOf(r.get("recordKey")));
                }
                for (ChangedRow cr : unitChangedRows) {
                    if (!existingKeys.contains(cr.recordKey())) {
                        throw new BizException("VALIDATION_ERROR",
                                "单位「" + compName + "」第 " + cr.rowIdx() + " 行的记录 [" + cr.recordKey() + "] 在当前数据中不存在或已被删除，无法覆盖更新");
                    }
                    Map<String, Object> stageRow = new LinkedHashMap<>();
                    stageRow.put("recordKey", cr.recordKey());
                    stageRow.put("values", cr.filteredVals());
                    stages.add(new StageRow(stages.size() + 1L, "DELTA", targetUnitGid, bk,
                            cr.recordKey(), "UPDATE", stageRow));
                }
                unitExpectations.put(String.valueOf(targetUnitGid), Map.of(
                        "compId", unitCtx.sourceCompId(),
                        "compName", compName,
                        "expectedDataRev", unitCtx.dataRev(),
                        "expectedBindingRev", unitCtx.bindingRev()
                ));
                affectedUnits.add(Map.of("compId", unitCtx.sourceCompId(), "compName", compName, "updateCount", unitChangedRows.size()));
            }
        }
    }
}
