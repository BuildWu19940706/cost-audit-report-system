package com.pipeline.report.module.fill.application;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.kernel.audit.AuditLogService;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.module.fill.domain.BlockMigration;
import com.pipeline.report.module.fill.facade.*;
import com.pipeline.report.module.fill.infra.*;
import com.pipeline.report.module.template.facade.TemplateFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

// @feature fill-workspace @rule AT09
@RequiredArgsConstructor
@Service
public class ApplyGeneratedBlockChanges implements FillDataFacade {
    private final FillInstanceFacade instances;
    private final TemplateFacade templates;
    private final DimDataRepository dimensions;
    private final DtlDataRepository details;
    private final EntityDataRepository entities;
    private final AuditLogService audit;
    private final MenuAuthPort auth;
    private final SaveBlockUseCase single;
    private final BlockDataReader reader;

    // @feature fill-workspace @rule AT70
    @Override
    public Map<String, Object> saveGeneratedBlockData(Long id, String blockKey, Map<String, Object> request, ChangeOrigin origin) {
        if (origin == null || origin == ChangeOrigin.MANUAL_FILL || origin == ChangeOrigin.SCHEMA_MIGRATION) {
            throw new BizException("VALIDATION_ERROR", "生成数据来源不合法");
        }
        if (origin == ChangeOrigin.EXTERNAL_FETCH) auth.requireMenu("FETCH_EXEC");
        return single.save(id, blockKey, request, origin, false);
    }

    @Override
    public boolean hasAnyBusinessData(Long id) {
        return reader.hasAnyBusinessData(id);
    }

    @Override
    public Map<String, Object> loadBlockRows(Long id, Map<String, Object> block, String period, int page, int size) {
        return reader.loadBlockRows(id, block, period, page, size);
    }

    // @feature fill-workspace @rule AT09
    @Override
    @Transactional
    public int copyBlockData(long sourceId, long targetId, String blockKey) {
        var context = instances.lockInstances(List.of(sourceId, targetId), true, InstanceLockPolicy.readable("VERSION_MANAGE"));
        var source = context.snapshot(sourceId);
        var target = context.snapshot(targetId);
        if (source.taskGid() != target.taskGid() || source.sourceIndexGid() != target.sourceIndexGid()
                || !source.sourceCompId().equals(target.sourceCompId()) || source.dataVersionGid() == target.dataVersionGid()
                || source.tmplVersionGid() != target.tmplVersionGid()) {
            throw new BizException("CONTEXT_MISMATCH", "复制来源与目标资料不匹配");
        }
        var policy = new InstanceLockPolicy("VERSION_MANAGE", InstanceLockPolicy.Guard.WRITABLE,
                ChangeOrigin.SCHEMA_MIGRATION, Map.of(targetId, target.dataRev()), Map.of(targetId, target.bindingRev()));
        return instances.withLockedInstances(List.of(targetId), policy, locked -> {
            var block = block(target.tmplVersionGid(), blockKey);
            if ("NO_BUSINESS".equals(target.businessState())) {
                throw new BizException("FORBIDDEN", "无相关业务实例禁止写入");
            }
            List<String> periods;
            if ("DIMENSION".equals(block.get("tableType"))) {
                periods = dimensions.copy(sourceId, targetId, blockKey);
            } else if ("DTL_JSON".equals(block.get("storageMode"))) {
                periods = details.copy(sourceId, targetId, blockKey);
            } else {
                periods = entities.copyEntityRows(sourceId, targetId, target.dataVersionGid(), block);
            }
            recordChanges(target, blockKey, periods, "COPY_BLOCK", "复制资料块");
            return periods.size();
        });
    }

    private Map<String, Object> block(long version, String key) {
        return templates.getVersionDefinition(version).blocks().stream()
                .filter(b -> key.equals(b.get("blockKey")) && !"QUERY".equals(b.get("tableType")))
                .findFirst().orElseThrow(() -> new BizException("CONTEXT_MISMATCH", "未找到可写块: " + key));
    }

    private void recordChanges(com.pipeline.report.kernel.guard.InstanceSnapshot target, String key,
                               List<String> periods, String operation, String message) {
        if (periods.isEmpty()) return;
        for (String period : new TreeSet<>(periods)) {
            instances.bumpRevisionAndMergeBlockState(target.relUnitGid(), key, period);
        }
        audit.record(target.taskGid(), target.relUnitGid(), null, operation, key, key, null,
                null, Map.of("rows", periods.size()), message);
    }

    // @feature fill-workspace @rule AT09
    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public int migrateBlockData(long id, String key, long fromVersion, long toVersion) {
        var policy = new InstanceLockPolicy("TASK_SETTING", InstanceLockPolicy.Guard.WRITABLE,
                ChangeOrigin.SCHEMA_MIGRATION, Map.of(), Map.of());
        return instances.withLockedInstances(List.of(id), policy, locked -> {
            var target = locked.snapshot(id);
            var next = templates.getVersionDefinition(toVersion);
            if (target.tmplVersionGid() != fromVersion || !next.isPublished()
                    || !Objects.equals(templates.getVersionDefinition(fromVersion).tmplGid(), next.tmplGid())) {
                throw new BizException("BINDING_CHANGED", "迁移版本与实例绑定不匹配");
            }
            var from = block(fromVersion, key);
            var to = block(toVersion, key);
            if (!Objects.equals(from.get("storageMode"), to.get("storageMode"))
                    || !Objects.equals(from.get("tableType"), to.get("tableType"))) {
                throw new BizException("CONTEXT_MISMATCH", "不支持跨存储模式迁移");
            }
            var migration = new BlockMigration(from, to);
            List<String> periods;
            if ("DIMENSION".equals(from.get("tableType"))) {
                periods = dimensions.migrate(id, key, migration);
            } else if ("DTL_JSON".equals(from.get("storageMode"))) {
                periods = details.migrate(id, key, migration);
            } else {
                periods = entities.migrateEntityRows(id, from, to, migration);
            }
            recordChanges(target, key, periods, "MIGRATE_BLOCK", "模板换版兼容迁移");
            return periods.size();
        });
    }

    private final MaterialInstanceRepository materials;

    @Override
    public boolean hasMaterialData(long task, long index, String excludedPeriod) {
        auth.requireMenu("TASK_SETTING");
        return entities.hasMaterialData(task, index, excludedPeriod);
    }

    // @feature data-version @rule V03
    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public int copyVersionRows(long source, long target) {
        var locked = instances.lockReadable(List.of(source, target), false, "VERSION_MANAGE");
        var src = locked.get(source);
        var dst = locked.get(target);
        if (src.taskGid() != dst.taskGid() || src.sourceIndexGid() != dst.sourceIndexGid()
                || !src.sourceCompId().equals(dst.sourceCompId()) || src.tmplVersionGid() != dst.tmplVersionGid()
                || dst.queryOnly() || dst.effectiveFrozen() || dst.dataRev() != 1 || !"DRAFT".equals(dst.processNode())
                || !materials.preparingCopy(src.taskGid(), src.dataVersionGid(), dst.dataVersionGid())) {
            throw new BizException("CONTEXT_MISMATCH", "复制来源与准备中的目标实例不匹配");
        }
        return dimensions.copyAll(source, target) + details.copyAll(source, target)
                + entities.copyAll(source, target, dst.dataVersionGid());
    }

    // @feature binding @rule AT17
    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void migrateVersionRows(long id, long from, long to) {
        var snap = instances.lockReadable(List.of(id), false, "TASK_SETTING").get(id);
        FillInstanceLockCoordinator.verifyRebind(snap, from, snap.bindingRev());
        var target = templates.getVersionDefinition(to);
        if (!target.isPublished() || target.isQueryOnly() || snap.queryOnly()
                || !Objects.equals(templates.latestPublishedVersion(target.tmplGid()), to)
                || ("TASK".equals(target.scopeType()) && !Objects.equals(target.ownerTaskGid(), snap.taskGid()))) {
            throw new BizException("BINDING_CHANGED", "迁移目标版本不匹配");
        }
        Map<String, Map<String, Object>> next = new HashMap<>();
        for (var block : target.blocks()) next.put((String) block.get("blockKey"), block);
        var blocks = new TreeMap<String, Map<String, Object>>();
        for (var block : templates.getVersionDefinition(from).blocks()) blocks.put((String) block.get("blockKey"), block);
        blocks.forEach((key, old) -> {
            var replacement = next.get(key);
            boolean dim = "DIMENSION".equals(old.get("tableType"));
            boolean json = "DTL_JSON".equals(old.get("storageMode"));
            if (replacement == null || !Objects.equals(old.get("tableType"), replacement.get("tableType"))
                    || !Objects.equals(old.get("storageMode"), replacement.get("storageMode"))
                    || ("ENTITY".equals(old.get("storageMode")) && !entityResourceSignature(old).equals(entityResourceSignature(replacement)))) {
                if (replacement != null && "ENTITY".equals(replacement.get("storageMode"))) entities.resolveEntityTable(replacement);
                String table = dim ? "OOS_PC_RPT_DIM_DATA" : json ? "OOS_PC_RPT_DTL_DATA" : entities.resolveEntityTable(old, true);
                int count = dim ? dimensions.removeBlock(id, key) : json ? details.removeBlock(id, key)
                        : entities.removeBlock(id, key, old);
                if (count > 0) audit.record(snap.taskGid(), id, null, "MIGRATE_BLOCK_DELETE", key, key, null,
                        Map.of("table", table, "deletedRows", count, "blockName", Objects.toString(old.get("blockName"), "")),
                        null, "模板换版删除整块，清空旧块数据");
                return;
            }
            var migration = new BlockMigration(old, replacement);
            if (dim) dimensions.migrate(id, key, migration, snap.taskGid());
            else if (json) details.migrate(id, key, migration, snap.taskGid());
            else entities.migrateEntityRows(id, old, replacement, migration, snap.taskGid());
        });
    }

    private static String entityResourceSignature(Map<String, Object> block) {
        if (block == null) return "";
        Object resGid = block.get("resourceGid");
        if (resGid == null) resGid = block.get("entityResourceGid");
        if (resGid != null && !resGid.toString().isBlank()) {
            return "GID:" + resGid.toString().trim();
        }
        return "BT:" + String.valueOf(block.getOrDefault("businessType", "")).trim().toUpperCase(Locale.ROOT);
    }
}
