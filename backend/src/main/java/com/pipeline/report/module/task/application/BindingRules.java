package com.pipeline.report.module.task.application;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.module.template.facade.TemplateFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class BindingRules {
    private final TemplateFacade templateService;

    void verifyNoMixedQueryBlocks(Long tmplVersionGid) {
        var types = templateService.getVersionDefinition(tmplVersionGid).blocks().stream()
                .map(block -> block.get("tableType")).toList();
        boolean hasQuery = types.stream().anyMatch("QUERY"::equals);
        boolean hasNonQuery = types.stream().anyMatch(t -> !"QUERY".equals(t));
        if (hasQuery && hasNonQuery) {
            throw new BizException("VALIDATION_ERROR", "查询表数据块不能与填报数据块混装在同一模板中");
        }
    }

    void verifyLatestPublishedVersionForTask(Long taskGid, Long tmplVersionGid) {
        var version = templateService.getVersionDefinition(tmplVersionGid);
        if (!version.isPublished()) {
            throw new BizException("VALIDATION_ERROR", "只能绑定已发布的模板版本，草稿不能被任务采用");
        }
        if ("TASK".equals(version.scopeType()) && !taskGid.equals(version.ownerTaskGid())) {
            throw new BizException("FORBIDDEN", "该任务专用模板归属其他任务，当前任务不可采用");
        }
        if (!tmplVersionGid.equals(templateService.latestPublishedVersion(version.tmplGid()))) {
            throw new BizException("BINDING_CHANGED", "只能选择目标模板的最新已发布版本，请刷新后重新选择");
        }
    }
}
