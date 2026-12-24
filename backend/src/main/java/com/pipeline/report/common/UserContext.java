package com.pipeline.report.common;

/**
 * 过渡委托：唯一底层 ThreadLocal 位于 {@link com.pipeline.report.shared.identity.UserContext}。
 * 本类 {@code set / get / require / clear} 全部委托至共享层，通过 {@link CurrentUser#toShared()} /
 * {@link CurrentUser#fromShared(com.pipeline.report.shared.identity.CurrentUser)} 双向转换，
 * 保证任意一侧 {@code set} 后另一侧读到同一用户，且 {@code clear()} 双向同时清空。
 */
public final class UserContext {
    private UserContext() {}

    public static void set(CurrentUser user) {
        com.pipeline.report.shared.identity.UserContext.set(
                user == null ? null : user.toShared());
    }

    public static CurrentUser get() {
        return CurrentUser.fromShared(com.pipeline.report.shared.identity.UserContext.get());
    }

    public static CurrentUser require() {
        CurrentUser u = get();
        if (u == null) {
            throw new BizException("FORBIDDEN", "未登录或用户上下文缺失");
        }
        return u;
    }

    public static void clear() {
        com.pipeline.report.shared.identity.UserContext.clear();
    }
}
