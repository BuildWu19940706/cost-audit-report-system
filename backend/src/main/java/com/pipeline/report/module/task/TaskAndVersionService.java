package com.pipeline.report.module.task;

import com.pipeline.report.module.task.application.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.*;

/** 仅供旧调用方过渡，T20 删除。 */
@Deprecated
@Service
@RequiredArgsConstructor
public class TaskAndVersionService {
    private final TaskScopeUseCase tasks;
    private final DataVersionUseCase versions;

    public List<Map<String, Object>> listTasks() {
        return tasks.listTasks();
    }

    public List<Map<String, Object>> listTaskScopes(Long taskGid) {
        return tasks.listTaskScopes(taskGid);
    }

    public void updateTaskScope(Long taskGid, String sourceCompId, Boolean published, Boolean locked) {
        tasks.updateTaskScope(taskGid, sourceCompId, published, locked);
    }

    public List<Map<String, Object>> listDataVersions(Long taskGid) {
        return versions.listDataVersions(taskGid);
    }

    public Map<String, Object> setVersionFreeze(Long dataVersionGid, boolean freeze) {
        return versions.setVersionFreeze(dataVersionGid, freeze);
    }

    public Map<String, Object> bindFetchProfile(Long dataVersionGid, Long fetchProfileGid) {
        return versions.bindFetchProfile(dataVersionGid, fetchProfileGid);
    }

    public Map<String, Object> copyDataVersion(Long taskGid, Long fromVersionGid, String newCode, String newName, String desc, String requestId) {
        return versions.copyDataVersion(taskGid, fromVersionGid, newCode, newName, desc, requestId);
    }

    public Map<String, Object> copyDataVersion(Long taskGid, Long fromVersionGid, String newCode, String newName, String desc, String requestId, Long fetchProfileGid) {
        return versions.copyDataVersion(taskGid, fromVersionGid, newCode, newName, desc, requestId, fetchProfileGid);
    }
}
