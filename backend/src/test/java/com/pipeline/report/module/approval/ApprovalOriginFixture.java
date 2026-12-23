package com.pipeline.report.module.approval;

import com.pipeline.report.module.fill.facade.FillFacadeFixture;
import com.pipeline.report.module.query.facade.QueryFacadeFixture;
import com.pipeline.report.module.template.TemplateServiceFixture;

/** 反例单测夹具：approval 模块作为依赖起源，验证 approval -> fill.facade 放行、直连 template 内部层 / query.facade 拦截。 */
public final class ApprovalOriginFixture {
    FillFacadeFixture fillFacade;
    TemplateServiceFixture templateInternal;
    QueryFacadeFixture queryFacade;
}
