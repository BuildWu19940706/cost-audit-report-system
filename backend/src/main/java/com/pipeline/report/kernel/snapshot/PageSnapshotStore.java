package com.pipeline.report.kernel.snapshot;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.identity.CurrentUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static com.pipeline.report.shared.value.ImmutableData.*;
import java.time.Instant;
import java.util.*;

/**
 * 短期受控当前页结果快照存储（CR-026 / AT106）：
 * <p>绑定用户、实例、模板版本、数据块、期间、单位集合、已生效条件、排序、页码及实际页值，
 * 支持容量上限淘汰与过期自动清理；严禁信任客户端自报行，也不得静默重查最新数据冒充当前页。</p>
 */
// @feature excel-io @rule AT106
@Component
public class PageSnapshotStore {

    public static final String EXPIRED_MESSAGE = "当前页面数据已过期，请重新查询后导出。";

    @Value("${report.export.page-snapshot-ttl-seconds:1800}")
    private long ttlSeconds = 1800L;

    @Value("${report.export.page-snapshot-max-entries:2000}")
    private int maxEntries = 2000;

    private final Map<String, PageSnapshot> store = new LinkedHashMap<>(256, 0.75f, true);

    // @feature excel-io @rule AT106
    public record PageContext(Long relUnitGid, Long tmplVersionGid, String blockKey, String periodKey,
                              List<String> compIds, Map<String, Object> filters, String sortKey,
                              int pageNum, int pageSize) {
        public PageContext {
            compIds = canonicalCompIds(compIds);
            filters = deepCopyMap(filters);
            periodKey = Objects.toString(periodKey, "");
            sortKey = Objects.toString(sortKey, "");
        }
    }

    public record PageSnapshot(String snapshotId, String username, String userCompId,
                               PageContext context, int total, List<Map<String, Object>> rows,
                               Instant expiresAt) {
        public int pageNum() { return context.pageNum(); }
        public int pageSize() { return context.pageSize(); }
        public List<String> compIds() { return context.compIds(); }
    }

    public synchronized String issue(CurrentUser actor, PageContext context, int total, List<Map<String, Object>> rows) {
        Instant now = Instant.now();
        evictExpired(now);
        String id = UUID.randomUUID().toString();
        PageSnapshot snap = new PageSnapshot(id, actor.getUsername(), actor.getCompId(), context,
                total, deepCopyRows(rows), now.plusSeconds(Math.max(1L, ttlSeconds)));
        store.put(id, snap);
        while (store.size() > Math.max(1, maxEntries)) {
            Iterator<String> it = store.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            } else {
                break;
            }
        }
        return id;
    }

    public synchronized PageSnapshot requireValid(String snapshotId, CurrentUser actor, PageContext expected) {
        if (snapshotId == null || snapshotId.isBlank()) {
            throw new BizException("VALIDATION_ERROR", EXPIRED_MESSAGE);
        }
        Instant now = Instant.now();
        evictExpired(now);
        PageSnapshot snap = store.get(snapshotId.trim());
        if (snap == null || now.isAfter(snap.expiresAt())) {
            store.remove(snapshotId.trim());
            throw new BizException("VALIDATION_ERROR", EXPIRED_MESSAGE);
        }
        if (!Objects.equals(snap.username(), actor.getUsername())
                || !Objects.equals(snap.userCompId(), actor.getCompId())) {
            throw new BizException("FORBIDDEN", "无权使用其他用户或已变更权限上下文的页面快照");
        }
        if (!snap.context().equals(expected)) {
            throw new BizException("FORBIDDEN", "页面快照与资料、期间、单位、筛选、排序或分页不匹配，请重新查询后导出");
        }
        return snap;
    }

    /** 供测试显式模拟快照过期。 */
    public synchronized void expireForTest(String snapshotId) {
        if (snapshotId != null) {
            store.remove(snapshotId.trim());
        }
    }

    public synchronized void clearAllForTest() {
        store.clear();
    }

    private void evictExpired(Instant now) {
        store.entrySet().removeIf(e -> now.isAfter(e.getValue().expiresAt()));
    }

    private static List<String> canonicalCompIds(List<String> compIds) {
        if (compIds == null || compIds.isEmpty()) return List.of();
        return compIds.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .sorted()
                .toList();
    }

}
