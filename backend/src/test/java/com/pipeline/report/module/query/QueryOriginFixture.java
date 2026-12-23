package com.pipeline.report.module.query;

import com.pipeline.report.module.approval.facade.ApprovalFacadeFixture;
import com.pipeline.report.module.fetch.facade.FetchFacadeFixture;

/** 反例单测夹具：query 模块作为依赖起源，验证 query -> approval.facade 与 query -> fetch.facade 放行（Q4）。 */
public final class QueryOriginFixture {
    ApprovalFacadeFixture approvalFacade;
    FetchFacadeFixture fetchFacade;
}
