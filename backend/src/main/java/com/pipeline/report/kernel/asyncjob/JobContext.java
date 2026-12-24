package com.pipeline.report.kernel.asyncjob;

import com.pipeline.report.shared.identity.CurrentUser;

import java.util.Objects;
import java.util.Set;

public record JobContext(long jobGid, long taskGid, Long relUnitGid, CurrentUser actorSnapshot) {
    public JobContext {
        actorSnapshot = copy(Objects.requireNonNull(actorSnapshot, "作业必须携带调用人"));
    }

    // 共享层 CurrentUser 仍有 setter，构造与读取都需要隔离可变引用。
    @Override
    public CurrentUser actorSnapshot() {
        return copy(actorSnapshot);
    }

    private static CurrentUser copy(CurrentUser actor) {
        return new CurrentUser(actor.getUserId(), actor.getUsername(), actor.getDisplayName(), actor.getCompId(),
                actor.getRoles() == null ? null : Set.copyOf(actor.getRoles()),
                actor.getMenus() == null ? null : Set.copyOf(actor.getMenus()));
    }
}
