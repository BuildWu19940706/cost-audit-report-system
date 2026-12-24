package com.pipeline.report.module.approval.facade;

/** 整表取数资格对外只读契约。 */
public record ApprovalQualification(
        boolean qualified,
        String reason,
        Long passActionGid,
        String qualifiedNode
) {}
