package com.pipeline.report.module.task.facade;

import com.pipeline.report.module.task.infra.DataVersionRepository;
import com.pipeline.report.module.task.infra.TaskBindingRepository;
import com.pipeline.report.module.task.infra.TaskRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.Optional;

/** 跨模块只读元数据，不触发默认资料创建或范围变更。 */
@Service
@RequiredArgsConstructor
public class TaskFacade {
    private final TaskRepository tasks;
    private final DataVersionRepository versions;
    private final TaskBindingRepository bindings;

    public record Task(long taskGid, String title, boolean enabled, boolean archived) {}
    public record Version(long dataVersionGid, long taskGid, String name, boolean frozen, Long fetchProfileGid) {}
    public record Binding(long bindingGid, long taskGid, long sourceIndexGid, long tmplVersionGid,
                          int bindingRev, String state) {}

    // @feature task-scope @rule S01
    public Optional<Task> task(long id) {
        return tasks.snapshot(id);
    }

    public Optional<Version> version(long id) {
        return versions.snapshot(id);
    }

    public Optional<Binding> binding(long id) {
        return bindings.snapshot(id);
    }
}
