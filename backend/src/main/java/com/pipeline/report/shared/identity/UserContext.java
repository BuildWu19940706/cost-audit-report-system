package com.pipeline.report.shared.identity;

import com.pipeline.report.shared.error.BizException;

/**
 * 请求级当前用户 ThreadLocal 上下文。
 */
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
            throw new BizException(com.pipeline.report.shared.error.ErrorCode.FORBIDDEN, "未登录或用户上下文缺失");
        }
        return u;
    }

    public static void clear() {
        HOLDER.remove();
    }
}
