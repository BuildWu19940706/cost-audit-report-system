package com.pipeline.report.module.fill.application;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.kernel.execution.ExecutionLedgerService;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WriteGuardService;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;
import com.pipeline.report.module.fill.facade.InstanceLockPolicy;
import com.pipeline.report.module.fill.facade.LockedInstanceContext;
import com.pipeline.report.module.fill.infra.MaterialInstanceRepository;
import com.pipeline.report.shared.identity.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class FillInstanceLockCoordinator implements FillInstanceFacade {
    private final MaterialInstanceRepository instances;
    private final ExecutionLedgerService ledger;
    private final WriteGuardService guard;
    private final MenuAuthPort auth;
    private final PlatformTransactionManager transactions;

    @Override
    public Map<Long, InstanceSnapshot> lockReadable(Collection<Long> targetIds, boolean includeDependentParents, String menuCode) {
        return lockInstances(targetIds, includeDependentParents, InstanceLockPolicy.readable(menuCode)).targets();
    }

    // @feature write-guard @rule AT11
    @Override
    public Map<Long, InstanceSnapshot> lockWritable(String menuCode, ChangeOrigin origin,
                                                     Map<Long, Integer> dataRevs, Map<Long, Integer> bindingRevs) {
        if (!dataRevs.keySet().equals(bindingRevs.keySet())) {
            throw new BizException("CONTEXT_MISMATCH", "预检数据修订与绑定修订的目标实例不一致");
        }
        var policy = new InstanceLockPolicy(menuCode, InstanceLockPolicy.Guard.WRITABLE, origin, dataRevs, bindingRevs);
        return lockInstances(dataRevs.keySet(), true, policy).targets();
    }

    // @feature write-guard @rule AT18
    @Override
    public LockedInstanceContext lockInstances(Collection<Long> targetRelUnitGids, boolean includeDependentParents,
                                                InstanceLockPolicy policy) {
        return lockPrepared(targetRelUnitGids, includeDependentParents, policy, Map.of());
    }

    private LockedInstanceContext lockPrepared(Collection<Long> targetRelUnitGids, boolean includeDependentParents,
                                                InstanceLockPolicy policy, Map<Long, Set<Long>> parents) {
        auth.requireMenu(policy.menuCode());
        var targets = new TreeSet<>(targetRelUnitGids);
        LockScope scope = currentScope();
        var lockIds = new TreeSet<>(targets);
        var dataRevs = new HashMap<>(policy.expectedDataRevById());
        var bindingRevs = new HashMap<>(policy.expectedBindingRevById());
        for (long id : targets) {
            if (!scope.locked.contains(id)) {
                if (policy.guard() == InstanceLockPolicy.Guard.WRITABLE) {
                    // 旧客户端可省略修订。此时从初检到拿锁也不允许覆盖并发改数或换版。
                    var initial = guard.requireWritable(id, policy.menuCode(), policy.origin(), dataRevs.get(id), bindingRevs.get(id));
                    dataRevs.put(id, initial.dataRev());
                    bindingRevs.put(id, initial.bindingRev());
                } else {
                    guard.requireReadable(id);
                }
            }
            if (includeDependentParents && scope.prepared.add(id)) {
                lockIds.addAll(parents.containsKey(id) ? parents.get(id) : ledger.findDependentParentRelUnitGids(id));
            }
        }
        for (long id : lockIds) {
            if (scope.locked.contains(id)) continue;
            if (instances.lock(id)) {
                scope.locked.add(id);
            } else if (targets.contains(id)) {
                throw new BizException("NOT_FOUND", "报表资料实例不存在: " + id);
            }
        }

        Map<Long, InstanceSnapshot> snapshots = new LinkedHashMap<>();
        for (long id : targets) {
            InstanceSnapshot snap = switch (policy.guard()) {
                case WRITABLE -> guard.verifyLockedWritable(id, UserContext.require(), policy.origin(),
                        dataRevs.get(id), bindingRevs.get(id));
                case READABLE -> guard.requireReadable(id);
                case ACTIVE -> {
                    InstanceSnapshot active = guard.requireReadable(id);
                    guard.requireTaskAndBindingActive(active);
                    yield active;
                }
            };
            if (policy.guard() == InstanceLockPolicy.Guard.WRITABLE) scope.writable.add(id);
            scope.targets.add(id);
            snapshots.put(id, snap);
        }
        return new LockedInstanceContext(snapshots);
    }

    // @feature aggregate @rule AT64
    @Override
    public void markDependentParentsStale(long sourceId, String actor, Timestamp now) {
        LockScope scope = currentScope();
        if (!scope.prepared.contains(sourceId) || !scope.locked.contains(sourceId)) {
            throw new IllegalStateException("未按锁序准备该来源实例及其上级");
        }
        instances.markParentsStale(sourceId, scope.locked, actor, now);
        scope.changed.put(sourceId, actor);
    }

    /** 同一事务内多块写回共用首轮锁集合。每次校验仍须重读，不能复用修订快照。 */
    private LockScope currentScope() {
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            if (sync instanceof LockScope scope) return scope;
        }
        var scope = new LockScope();
        TransactionSynchronizationManager.registerSynchronization(scope);
        return scope;
    }

    private final class LockScope implements TransactionSynchronization {
        final Set<Long> locked = new HashSet<>();
        final Set<Long> targets = new HashSet<>();
        final Set<Long> writable = new HashSet<>();
        final Set<Long> prepared = new HashSet<>();
        final Map<Long, String> changed = new LinkedHashMap<>();

        // @feature aggregate @rule AT64
        @Override
        public void afterCommit() {
            if (changed.isEmpty()) return;
            try {
                // 原事务已经提交，只在确有漏锁的新引用时才借另一条连接写入。
                var missed = new TreeSet<Long>();
                for (long source : changed.keySet()) missed.addAll(ledger.findDependentParentRelUnitGids(source));
                missed.removeAll(locked);
                if (missed.isEmpty()) return;
                var tx = new TransactionTemplate(transactions);
                tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                tx.executeWithoutResult(status -> {
                    Set<Long> acquired = new HashSet<>();
                    for (long id : missed) {
                        if (instances.lock(id)) acquired.add(id);
                    }
                    Timestamp now = Timestamp.from(Instant.now());
                    changed.forEach((id, actor) -> instances.markParentsStale(id, acquired, actor, now));
                });
            } catch (RuntimeException ex) {
                log.error("数据已提交，补标新增汇总引用失败，来源实例 {}", changed.keySet(), ex);
            }
        }
    }

    // @feature fill-workspace @rule AT73
    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public <T> T withLockedInstances(Collection<Long> targets, InstanceLockPolicy policy,
                                     java.util.function.Function<LockedInstanceContext, T> action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return action.apply(lockInstances(targets, true, policy));
        }
        // 独立提交先预查依赖，缩短持锁事务；外层事务则复用首轮已锁集合。
        auth.requireMenu(policy.menuCode());
        var ids = new TreeSet<>(targets);
        Map<Long, Set<Long>> parents = new HashMap<>();
        for (long id : ids) {
            guard.requireReadable(id);
            parents.put(id, ledger.findDependentParentRelUnitGids(id));
        }
        return new TransactionTemplate(transactions).execute(status ->
                action.apply(lockPrepared(ids, true, policy, parents)));
    }

    // @feature fill-workspace @rule AT09
    @Override
    public int bumpRevisionAndMergeBlockState(long id, String blockKey, String periodKey) {
        if (!currentScope().writable.contains(id)) throw new IllegalStateException("未完成写入复核");
        var ctx = guard.requireReadable(id);
        var now = Timestamp.from(Instant.now());
        String user = UserContext.require().getUsername();
        int revision = instances.bump(ctx, blockKey, periodKey, user, now);
        markDependentParentsStale(id, user, now);
        return revision;
    }

    // @feature fill-workspace @rule AT65
    @Override
    public void applyReopenFreezeOverride(long id, long previousRound, long newRound) {
        auth.requireMenu("REOPEN_FROZEN");
        var snap = requireLockedTarget(id);
        if (!"COMPLETED".equals(snap.processNode()) || !Objects.equals(previousRound, snap.currentRoundGid())
                || !instances.isOpenDraft(id, newRound)) {
            throw new BizException("REV_CONFLICT", "重开轮次与实例不一致", null, true);
        }
        instances.reopen(id, previousRound, newRound, snap.versionFrozen(), UserContext.require().getUsername());
    }

    private InstanceSnapshot requireLockedTarget(long id) {
        if (!currentScope().targets.contains(id)) throw new IllegalStateException("实例未按锁序完成复核");
        var snap = guard.requireReadable(id);
        guard.requireTaskAndBindingActive(snap);
        if (snap.queryOnly()) throw new BizException("FORBIDDEN", "查询资料不参与审批");
        return snap;
    }

    // @feature fill-workspace @rule AT65
    @Override
    public void updateApprovalPointer(long id, long expectedRound, ApprovalChange change) {
        Objects.requireNonNull(change);
        auth.requireMenu(change instanceof Submitted ? "REPORT_FILL" :
                change instanceof Withdrawn ? "WITHDRAW" : "APPROVAL_CENTER");
        var snap = requireLockedTarget(id);
        if (snap.effectiveFrozen()) throw new BizException("FROZEN", "当前资料已冻结");
        if (!Objects.equals(snap.currentRoundGid(), expectedRound)) {
            throw new BizException("REV_CONFLICT", "审批轮次已变化", null, true);
        }
        instances.updateApprovalPointer(id, expectedRound, change, UserContext.require(), Timestamp.from(Instant.now()));
    }

    // @feature calc-validate @rule C14
    @Override
    public Map<String, Object> mergeBlockStatesWithoutRevBump(long id, Collection<BlockMetadata> updates) {
        if (!currentScope().writable.contains(id)) throw new IllegalStateException("未完成写入复核");
        var snap = requireLockedTarget(id);
        return instances.mergeBlockMetadata(snap, updates, UserContext.require().getUsername());
    }

    // @feature aggregate @rule AT84
    @Override
    public void recordAggregationBlockState(long id, String block, String period, String defaultPeriod,
            long execGid, List<Map<String, Object>> missing) {
        if (!currentScope().writable.contains(id)) throw new IllegalStateException("未完成写入复核");
        instances.recordAggregationBlockState(requireLockedTarget(id), block, period, defaultPeriod,
                execGid, missing, UserContext.require().getUsername());
    }

    private final com.pipeline.report.module.template.facade.TemplateFacade templates;
    private final com.pipeline.report.shared.value.SnowflakeIdGenerator ids;
    private final com.pipeline.report.adapter.port.OrgPort organizations;

    // @feature binding @rule S04
    @Override
    public CreatedInstance ensureInstance(long task, long version, long index, String company, long template, int rev) {
        auth.requireMenu("TASK_SETTING");
        var actor = UserContext.require();
        if (!organizations.isSelfOrDescendant(actor.getCompId(), company)) throw new BizException("FORBIDDEN", "编报单位不在管辖范围内");
        if (!instances.validBinding(task, version, index, company, template, rev)) {
            throw new BizException("BINDING_CHANGED", "实例与资料绑定不匹配");
        }
        var existing = instances.existing(task, version, index, company);
        var def = templates.getVersionDefinition(template);
        if (!existing.isEmpty()) return new CreatedInstance(existing.get(0), false, def.isQueryOnly());
        long id = ids.nextId();
        instances.insert(id, task, index, company, version, template, rev, "HAS_DATA",
                initBlockStateMap(def.blocks()), null, actor, Timestamp.from(Instant.now()));
        return new CreatedInstance(id, true, def.isQueryOnly());
    }

    @Override
    public List<Long> lockVersion(long task, long version, boolean resetOverrides) {
        var targets = instances.versionIds(task, version);
        lockReadable(targets, false, "VERSION_MANAGE");
        if (resetOverrides) targets.forEach(instances::resetOverride);
        return targets;
    }

    // @feature data-version @rule AT16
    @Override
    public CreatedInstance copyInstance(long source, long targetVersion) {
        var snap = lockReadable(List.of(source), false, "VERSION_MANAGE").get(source);
        if (!instances.preparingCopy(snap.taskGid(), snap.dataVersionGid(), targetVersion)) {
            throw new BizException("CONTEXT_MISMATCH", "目标版本不处于复制准备状态");
        }
        long id = ids.nextId();
        var state = new LinkedHashMap<>(snap.blockState());
        state.keySet().removeIf(k -> k.startsWith("_copiedAggregationReviewed"));
        if (!snap.queryOnly()) state.put("_copiedFromRelUnitGid", String.valueOf(source));
        instances.insert(id, snap.taskGid(), snap.sourceIndexGid(), snap.sourceCompId(), targetVersion,
                snap.tmplVersionGid(), snap.bindingRev(), snap.businessState(), state,
                snap.queryOnly() ? null : source, UserContext.require(), Timestamp.from(Instant.now()));
        return new CreatedInstance(id, true, snap.queryOnly());
    }

    @Override
    public void attachInitialRound(long id, long round) {
        var snap = guard.requireReadable(id);
        auth.requireMenu(instances.isCopyTarget(id) ? "VERSION_MANAGE" : "TASK_SETTING");
        if (snap.currentRoundGid() != null || !instances.lock(id)) throw new BizException("REV_CONFLICT", "实例已初始化");
        instances.attachRound(id, round);
    }

    // @feature binding @rule AT17
    @Override
    public List<Long> lockForRebind(long task, long index, long from, int revision) {
        var targets = instances.materialIds(task, index);
        var locked = lockReadable(targets, false, "TASK_SETTING");
        for (var snap : locked.values()) verifyRebind(snap, from, revision);
        return targets;
    }

    static void verifyRebind(InstanceSnapshot snap, long from, int revision) {
        if (!"PREPARING".equals(snap.bindingState()) || snap.tmplVersionGid() != from
                || !Objects.equals(snap.bindingTmplVersionGid(), from) || snap.bindingRev() != revision
                || !Objects.equals(snap.latestBindingRev(), revision)) {
            throw new BizException("BINDING_CHANGED", "实例或绑定修订已变化");
        }
        if (!snap.queryOnly() && snap.effectiveFrozen()) {
            throw new BizException("FROZEN", "执行换版前二次复核发现实例 " + snap.relUnitGid() + " 已冻结，事务已回滚");
        }
    }

    @Override
    public void adoptVersion(long id, long from, long to, int revision, Long round) {
        var snap = lockReadable(List.of(id), false, "TASK_SETTING").get(id);
        verifyRebind(snap, from, revision);
        var def = templates.getVersionDefinition(to);
        if (!def.isPublished() || !Objects.equals(templates.latestPublishedVersion(def.tmplGid()), to)
                || ("TASK".equals(def.scopeType()) && !Objects.equals(def.ownerTaskGid(), snap.taskGid()))
                || def.isQueryOnly() != snap.queryOnly() || (round == null) != snap.queryOnly()) {
            throw new BizException("CONTEXT_MISMATCH", "换版目标或审批轮次不匹配");
        }
        instances.adopt(id, to, revision + 1, round, initBlockStateMap(def.blocks()),
                Timestamp.from(Instant.now()), UserContext.require().getUsername());
    }

    private Map<String, Object> initBlockStateMap(List<Map<String, Object>> blocks) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (blocks != null) {
            for (Map<String, Object> b : blocks) {
                Map<String, Object> st = new LinkedHashMap<>();
                st.put("dataRev", 1);
                st.put("fillStatus", "NOT_STARTED");
                st.put("completeness", "COMPLETE");
                st.put("validationStatus", "UNKNOWN");
                st.put("dependencyStale", false);
                map.put(String.valueOf(b.get("blockKey")), st);
            }
        }
        return map;
    }
}
