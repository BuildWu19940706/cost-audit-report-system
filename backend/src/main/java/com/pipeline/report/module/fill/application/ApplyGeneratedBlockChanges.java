package com.pipeline.report.module.fill.application;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.BizException;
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
    private final MenuAuthAdapter auth;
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
}
