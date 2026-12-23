package com.pipeline.report.module.template;

import com.pipeline.report.module.task.facade.TaskFacadeFixture;

/** 反例单测夹具：template 模块作为依赖起源（零下游业务域依赖，任何跨模块依赖均拦截）。 */
public final class TemplateOriginFixture {
    TaskFacadeFixture taskFacade;
}
