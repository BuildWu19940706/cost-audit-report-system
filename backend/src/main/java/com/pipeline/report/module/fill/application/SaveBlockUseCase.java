package com.pipeline.report.module.fill.application;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.api.ValidationIssue;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;
import com.pipeline.report.shared.jdbc.JsonCodec;

import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.module.fill.facade.*;
import com.pipeline.report.module.fill.infra.*;
import com.pipeline.report.module.template.facade.TemplateFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

import static com.pipeline.report.module.fill.domain.CellConstraintValidator.*;
import static com.pipeline.report.module.fill.domain.RowChangePlanner.*;

// @feature fill-workspace @rule AT09
@RequiredArgsConstructor
@Service
public class SaveBlockUseCase {
    private final DimDataRepository dimensions;
    private final DtlDataRepository details;
    private final EntityDataRepository entities;
    private final PeriodResolver periodResolver;
    private final FillInstanceFacade instances;
    private final TemplateFacade templates;
    private final com.pipeline.report.kernel.guard.WriteGuardService guard;
    private final JdbcTemplate jdbcTemplate;

    /**
     * 分块保存业务数据（F03～F06 / F09 / AT09 / AT22 / AT37 / AT64 / AT67）。
     * 规范值实际变化才递增 DATA_REV；任一受审块实际改数使整表原资格失效并通知上级待更新。
     */
    // @feature fill-workspace @rule AT70
    public Map<String, Object> saveBlockData(Long relUnitGid, String blockKey, Map<String, Object> req) {
        return save(relUnitGid, blockKey, req, ChangeOrigin.MANUAL_FILL, false);
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> save(Long relUnitGid, String blockKey, Map<String, Object> req,
                             ChangeOrigin origin, boolean forbidDetailInsert) {
        boolean manualSave = origin == ChangeOrigin.MANUAL_FILL;
        Integer expectedDataRev = req.get("expectedDataRev") != null ? Integer.parseInt(req.get("expectedDataRev").toString()) : null;
        Integer expectedBindingRev = req.get("expectedBindingRev") != null ? Integer.parseInt(req.get("expectedBindingRev").toString()) : null;
        var initial = guard.requireWritable(relUnitGid, "REPORT_FILL", origin, expectedDataRev, expectedBindingRev);
        var policy = InstanceLockPolicy.writable(relUnitGid, origin, initial.dataRev(), initial.bindingRev());
        var blocks = templates.getVersionDefinition(initial.tmplVersionGid()).blocks();
        Map<String, Object> block = blocks.stream()
                .filter(b -> blockKey.equals(b.get("blockKey")))
                .findFirst()
                .orElseThrow(() -> new BizException("CONTEXT_MISMATCH", "数据块不存在于当前采用模板中: " + blockKey));

        String tableType = String.valueOf(block.get("tableType"));
        String storageMode = String.valueOf(block.get("storageMode"));
        if ("QUERY".equals(tableType)) {
            throw new BizException("FORBIDDEN", "查询块为只读视图，禁止写入");
        }

        String periodKey = periodResolver.normalizeForWrite(relUnitGid,
                req.get("periodKey") != null ? req.get("periodKey").toString() : null);
        List<Map<String, Object>> fields = (List<Map<String, Object>>) block.get("fields");
        Map<String, Map<String, Object>> fieldByCode = new LinkedHashMap<>();
        for (Map<String, Object> f : fields) {
            fieldByCode.put(String.valueOf(f.get("fieldCode")), f);
        }

        List<Map<String, Object>> rows = (List<Map<String, Object>>) req.getOrDefault("rows", List.of());
        // 字段类型与物理长度/精度校验（AT37）
        Map<String, Map<String, Object>> itemsByKey = itemsByKey(block);
        Map<String, Set<String>> dictionaries = new HashMap<>();
        for (var row : rows) {
            var item = itemsByKey.get(row.get("itemKey"));
            if (row.get("values") instanceof Map<?, ?> values) {
                for (var code : values.keySet()) {
                    var field = fieldByCode.get(code);
                    if (field == null || !"ENUM".equals(cellDataType(field, item))) continue;
                    String key = cellEnumCode(field, item);
                    if (!key.isBlank()) dictionaries.computeIfAbsent(key, this::loadAllowedEnumValues);
                }
            }
        }
        List<ValidationIssue> constraintIssues = validateRowConstraints(block, fieldByCode, itemsByKey, rows, dictionaries, false);
        if (!constraintIssues.isEmpty()) {
            ValidationIssue first = constraintIssues.get(0);
            if ("VALIDATION_ERROR".equals(first.getCode())) {
                throw new BizException("VALIDATION_ERROR", first.getMessage(), constraintIssues);
            }
            throw new BizException("TYPE_CONSTRAINT", "存在超出字段类型或物理约束的值，保存已取消：" + first.getMessage(), constraintIssues);
        }

        // 收集本块 CALC 公式目标格集合（itemKey:fieldCode 或 *:fieldCode），用于服务端防护人工绕过公式覆盖权限
        Set<String> formulaTargets = collectCalcTargets(block, fieldByCode);
        return instances.withLockedInstances(List.of(relUnitGid), policy, locked -> {
            var ctx = locked.snapshot(relUnitGid);
            if (ctx.tmplVersionGid() != initial.tmplVersionGid()) {
                throw new BizException("BINDING_CHANGED", "模板已变更，请刷新页面", null, true);
            }
            String user = UserContext.require().getUsername();
            Timestamp now = Timestamp.from(Instant.now());
            List<String> deleteRecordKeys = (List<String>) req.getOrDefault("deleteRecordKeys", List.of());

            // 无相关业务资料恒不得有数据，所有写入路径（人工保存/取数/计算/汇总/回导）统一在落库收口拦截；零变更请求放行（CR-006 4.4）
            if ("NO_BUSINESS".equals(ctx.businessState())
                    && (hasIncomingDataValues(rows) || ("DETAIL".equals(tableType) && !rows.isEmpty()))) {
                throw new BizException("FORBIDDEN", "当前资料已声明无相关业务，禁止写入数据；如需填报请先撤销声明");
            }

            boolean existingOnly = forbidDetailInsert
                    || (manualSave && block.get("queryConfig") instanceof Map<?, ?> config
                    && Boolean.FALSE.equals(config.get("allowManualAdd")));
            if ("DETAIL".equals(tableType) && (existingOnly || !deleteRecordKeys.isEmpty())) {
                deleteRecordKeys = validateExistingDetailRows(relUnitGid, block, periodKey, existingOnly ? rows : List.of(), deleteRecordKeys);
            }

            int[] counts;
            if ("DIMENSION".equals(tableType)) {
                counts = dimensions.save(ctx, block, periodKey, rows, user, now, fieldByCode, formulaTargets, manualSave);
            } else if ("DTL_JSON".equals(storageMode)) {
                counts = details.save(ctx, block, periodKey, rows, deleteRecordKeys, user, now, fieldByCode, formulaTargets, manualSave);
            } else if ("ENTITY".equals(storageMode)) {
                counts = entities.saveEntityRows(ctx, block, fields, periodKey, rows, deleteRecordKeys, user, now, fieldByCode, formulaTargets, manualSave);
            } else {
                throw new BizException("CONTEXT_MISMATCH", "未知存储模式: " + storageMode);
            }
            boolean changed = counts[0] + counts[1] > 0;
            int rev = changed ? instances.bumpRevisionAndMergeBlockState(relUnitGid, blockKey, periodKey) : ctx.dataRev();
            return Map.of("relUnitGid", relUnitGid, "blockKey", blockKey, "changed", changed,
                    "upsertedCount", counts[0], "deletedCount", counts[1], "dataRev", rev);
        });
    }

    /** 锁定本次修改的已有记录，防止校验后并发删除将更新变成新增。 */
    // @feature fill-workspace @rule AT70
    private List<String> validateExistingDetailRows(Long relUnitGid, Map<String, Object> block, String periodKey,
                                                    List<Map<String, Object>> rows, List<String> deleteKeys) {
        Set<String> editKeys = new HashSet<>();
        for (Map<String, Object> row : rows) {
            Object key = row.get("recordKey");
            if (key == null || key.toString().isBlank()) {
                throw new BizException("VALIDATION_ERROR", "模板已禁止该明细块手动新增明细行");
            }
            editKeys.add(key.toString());
        }
        Set<String> requestedKeys = new TreeSet<>(editKeys);
        deleteKeys.stream().filter(Objects::nonNull).forEach(requestedKeys::add);
        var existing = "ENTITY".equals(block.get("storageMode"))
                ? entities.lockRevisions(relUnitGid, block, periodKey, requestedKeys)
                : details.lockRevisions(relUnitGid, block, periodKey, requestedKeys);
        // 保存流程先删后写。同一主键既删除又更新，会导致重新插入。
        if (!existing.keySet().containsAll(editKeys) || !Collections.disjoint(editKeys, deleteKeys)) {
            throw new BizException("VALIDATION_ERROR", "模板已禁止该明细块手动新增明细行");
        }
        return deleteKeys.stream().filter(Objects::nonNull).distinct()
                .filter(key -> delete(existing.getOrDefault(key, 0)).operation() == Operation.DELETE).toList();
    }

    @SuppressWarnings("unchecked")
    private Set<String> loadAllowedEnumValues(String enumCode) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT RESOURCE_CODE, CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_KIND = 'ENUM_DICT' AND IS_ENABLED = 1");
        Set<String> allowed = new HashSet<>();
        for (Map<String, Object> r : rows) {
            String code = String.valueOf(r.get("RESOURCE_CODE"));
            Map<String, Object> contract = JsonCodec.parseMap(r.get("CONTRACT_JSON"));
            boolean matched = code.equals(enumCode);
            if (!matched && contract.get("aliases") instanceof List<?> aliases) {
                matched = aliases.stream().anyMatch(a -> enumCode.equals(String.valueOf(a)));
            }
            if (matched && contract.get("items") instanceof List<?> items) {
                for (Object io : items) {
                    if (io instanceof Map<?, ?> im) {
                        if (im.get("key") != null) allowed.add(im.get("key").toString());
                        if (im.get("value") != null) allowed.add(im.get("value").toString());
                        if (im.get("label") != null) allowed.add(im.get("label").toString());
                    }
                }
                break;
            }
        }
        return allowed;
    }
}
