package com.pipeline.report.module.fill.application;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.BizException;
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
    private final MenuAuthAdapter auth;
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
                lockIds.addAll(ledger.findDependentParentRelUnitGids(id));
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
}
