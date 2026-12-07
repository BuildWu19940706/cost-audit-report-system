package com.pipeline.report.common;

public final class UserContext {
    private static final ThreadLocal<CurrentUser> HOLDER = new ThreadLocal<>();

    private UserContext() {}

    public static void set(CurrentUser user) {
        HOLDER.set(user);
    }

    public static CurrentUser get() {
        return HOLDER.get();
    }

    public static CurrentUser require() {
        CurrentUser u = HOLDER.get();
        if (u == null) {
            throw new BizException("FORBIDDEN", "未登录或用户上下文缺失");
        }
        return u;
    }

    public static void clear() {
        HOLDER.remove();
    }
}
