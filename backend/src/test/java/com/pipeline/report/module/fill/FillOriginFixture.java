package com.pipeline.report.module.fill;

import com.pipeline.report.module.approval.ApprovalServiceFixture;
import com.pipeline.report.module.approval.facade.ApprovalFacadeFixture;
import com.pipeline.report.module.fetch.facade.FetchFacadeFixture;
import com.pipeline.report.module.fill.facade.FillFacadeFixture;
import com.pipeline.report.module.template.TemplateServiceFixture;
import com.pipeline.report.module.template.facade.TemplateFacadeFixture;

/** 反例单测夹具：fill 模块作为依赖起源，覆盖同模块 / facade / Q4 禁依赖 approval / 表外 fetch 等场景。 */
public final class FillOriginFixture {
    FillTargetFixture sameModule;
    FillFacadeFixture sameModuleFacade;
    TemplateFacadeFixture templateFacade;
    ApprovalFacadeFixture approvalFacade;
    ApprovalServiceFixture approvalInternal;
    TemplateServiceFixture templateInternal;
    FetchFacadeFixture fetchFacade;
}
