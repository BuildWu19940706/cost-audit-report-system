package com.pipeline.report.shared.identity;

/**
 * 请求级视图只读上下文（用于虚拟穿透入口 {@code drilldown=1} 的服务端全程只读强制拦截，CR-026 / AT111）。
 */
// @feature write-guard @rule AT111
public final class ViewContext {

    public record Snapshot(boolean drilldownReadOnly, String drilldownParentCompId) {
    }

    private static final ThreadLocal<Snapshot> HOLDER = new ThreadLocal<>();

    private ViewContext() {
    }

    public static void set(boolean drilldownReadOnly, String drilldownParentCompId) {
        if (!drilldownReadOnly && (drilldownParentCompId == null || drilldownParentCompId.isBlank())) {
            HOLDER.remove();
            return;
        }
        String parent = drilldownParentCompId == null || drilldownParentCompId.isBlank()
                ? null : drilldownParentCompId.trim();
        HOLDER.set(new Snapshot(drilldownReadOnly, parent));
    }

    public static Snapshot get() {
        return HOLDER.get();
    }

    public static boolean isDrilldownReadOnly() {
        Snapshot s = HOLDER.get();
        return s != null && s.drilldownReadOnly();
    }

    public static String drilldownParentCompId() {
        Snapshot s = HOLDER.get();
        return s == null ? null : s.drilldownParentCompId();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
