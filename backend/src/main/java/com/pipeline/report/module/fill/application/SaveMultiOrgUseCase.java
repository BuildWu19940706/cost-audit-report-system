package com.pipeline.report.module.fill.application;
import com.pipeline.report.adapter.port.OrgNode;
import com.pipeline.report.engine.grid.BlockDisplayPolicy;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.shared.identity.CurrentUser;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;

import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.module.fill.facade.*;
import com.pipeline.report.module.fill.infra.*;
import com.pipeline.report.module.template.facade.TemplateFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

// @feature fill-workspace @rule AT09
@RequiredArgsConstructor
@Service
public class SaveMultiOrgUseCase {
    private final WriteGuardService writeGuard;
    private final TemplateFacade templates;
    private final OrgPort orgAdapter;
    private final PeriodResolver periodResolver;
    private final FillInstanceFacade instances;
    private final SaveBlockUseCase single;

    /**
     * 多单位协同编辑保存（支持修改与删除已有数据，严禁新增行；任一涉改单位不可写或版本冲突则整次原子回滚）。
     */
    // @feature fill-workspace @rule AT73
    @SuppressWarnings("unchecked")
    public Map<String, Object> saveMultiOrgBlockData(Long relUnitGid, String blockKey, Map<String, Object> req) {
        InstanceSnapshot rootCtx = writeGuard.requireReadable(relUnitGid);
        var blocks = templates.getVersionDefinition(rootCtx.tmplVersionGid()).blocks();
        Map<String, Object> block = blocks.stream()
                .filter(b -> blockKey.equals(b.get("blockKey")))
                .findFirst()
                .orElseThrow(() -> new BizException("CONTEXT_MISMATCH", "数据块不存在于当前采用模板中: " + blockKey));
        if (BlockDisplayPolicy.isDimension(block)) {
            throw new BizException("VALIDATION_ERROR", "维度数据块强制单位单选，不支持多单位协同保存");
        }
        if (!BlockDisplayPolicy.isMultiOrgAllowed(block)) {
            throw new BizException("VALIDATION_ERROR", "当前数据块未开启多单位查看，不支持多单位保存");
        }
        if ("QUERY".equals(block.get("tableType"))) {
            throw new BizException("FORBIDDEN", "查询块为只读视图，禁止写入");
        }

        CurrentUser curUser = UserContext.require();
        Map<String, String> allowedNames = new LinkedHashMap<>();
        for (OrgNode o : orgAdapter.listSelfAndDescendants(curUser.getCompId())) {
            allowedNames.put(o.getCompId(), o.getCompName());
        }

        String periodKey = periodResolver.normalizeForWrite(rootCtx.relUnitGid(),
                req.get("periodKey") != null ? req.get("periodKey").toString() : null);
        List<Map<String, Object>> units = req.get("units") instanceof List<?> list
                ? (List<Map<String, Object>>) list : List.of();
        record ValidatedUnitSave(long targetUnitGid, String compName, Map<String, Object> savePayload) {}
        List<ValidatedUnitSave> validatedUnits = new ArrayList<>();

        Map<Long, Integer> dataRevs = new HashMap<>();
        Map<Long, Integer> bindingRevs = new HashMap<>();
        // 此处只读。禁新增校验会锁明细行，必须等全部实例按序锁定之后再执行。
        for (Map<String, Object> unitReq : units) {
            if (unitReq.get("relUnitGid") == null) continue;
            long targetUnitGid = Long.parseLong(unitReq.get("relUnitGid").toString());
            List<Map<String, Object>> uRows = unitReq.get("rows") instanceof List<?> rl ? (List<Map<String, Object>>) rl : List.of();
            List<String> uDelKeys = unitReq.get("deleteRecordKeys") instanceof List<?> dl
                    ? dl.stream().filter(Objects::nonNull).map(Object::toString).filter(s -> !s.isBlank()).toList()
                    : List.of();
            if (uRows.isEmpty() && uDelKeys.isEmpty()) continue;

            InstanceSnapshot unitCtx = writeGuard.loadFreshSnapshot(targetUnitGid);
            if (!Objects.equals(unitCtx.taskGid(), rootCtx.taskGid())
                    || !Objects.equals(unitCtx.dataVersionGid(), rootCtx.dataVersionGid())
                    || !Objects.equals(unitCtx.sourceIndexGid(), rootCtx.sourceIndexGid())) {
                throw new BizException("CONTEXT_MISMATCH", "目标单位实例不属于当前监审任务或资料版本: " + targetUnitGid);
            }
            if (!allowedNames.containsKey(unitCtx.sourceCompId())) {
                throw new BizException("FORBIDDEN", "无权修改非管辖单位数据: " + unitCtx.sourceCompId());
            }
            String compName = allowedNames.getOrDefault(unitCtx.sourceCompId(), unitCtx.sourceCompId());
            Integer expDataRev = unitReq.get("expectedDataRev") != null ? Integer.parseInt(unitReq.get("expectedDataRev").toString()) : null;
            Integer expBindingRev = unitReq.get("expectedBindingRev") != null ? Integer.parseInt(unitReq.get("expectedBindingRev").toString()) : null;
            try {
                var checked = writeGuard.requireWritable(targetUnitGid, "REPORT_FILL", ChangeOrigin.MANUAL_FILL, expDataRev, expBindingRev);
                dataRevs.put(targetUnitGid, checked.dataRev());
                bindingRevs.put(targetUnitGid, checked.bindingRev());
            } catch (BizException ex) {
                throw new BizException(ex.getCode(),
                        "单位「" + compName + "」保存失败：" + ex.getMessage(),
                        ex.getIssues(), ex.isRetryable());
            }

            Map<String, Object> savePayload = new LinkedHashMap<>();
            savePayload.put("periodKey", periodKey);
            savePayload.put("rows", uRows);
            savePayload.put("deleteRecordKeys", uDelKeys);
            if (expDataRev != null) savePayload.put("expectedDataRev", expDataRev);
            if (expBindingRev != null) savePayload.put("expectedBindingRev", expBindingRev);
            validatedUnits.add(new ValidatedUnitSave(targetUnitGid, compName, savePayload));
        }

        var policy = new InstanceLockPolicy("REPORT_FILL", InstanceLockPolicy.Guard.WRITABLE,
                ChangeOrigin.MANUAL_FILL, dataRevs, bindingRevs);
        return instances.withLockedInstances(dataRevs.keySet(), policy, locked -> {
            validatedUnits.sort(Comparator.comparingLong(ValidatedUnitSave::targetUnitGid));

            // 全部实例锁后复核通过，按单位校验已有行并写入。任一失败整次回滚。
            int totalUpserted = 0;
            int totalDeleted = 0;
            int affectedUnits = 0;
            Map<String, Object> updatedUnitRevs = new LinkedHashMap<>();
            for (ValidatedUnitSave vu : validatedUnits) {
                try {
                    Map<String, Object> saved = single.save(vu.targetUnitGid(), blockKey, vu.savePayload(), ChangeOrigin.MANUAL_FILL, true);
                    totalUpserted += ((Number) saved.getOrDefault("upsertedCount", 0)).intValue();
                    totalDeleted += ((Number) saved.getOrDefault("deletedCount", 0)).intValue();
                    affectedUnits++;
                    updatedUnitRevs.put(String.valueOf(vu.targetUnitGid()), saved.get("dataRev"));
                } catch (BizException ex) {
                    throw new BizException(ex.getCode(),
                            "单位「" + vu.compName() + "」保存失败：" + ex.getMessage(),
                            ex.getIssues(), ex.isRetryable());
                }
            }
            return Map.of(
                    "affectedUnits", affectedUnits,
                    "upsertedCount", totalUpserted,
                    "deletedCount", totalDeleted,
                    "unitDataRevs", updatedUnitRevs
            );
        });
    }
}
