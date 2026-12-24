package com.pipeline.report.kernel.guard;

// Wave 1 Expand 过渡桥接：待 Wave 2 T14 切断 fill->approval 存量引用后由 approval 直连 fill.facade 并在 T20 清理
public interface InstanceBusinessDataPort {
    boolean hasAnyBusinessData(Long relUnitGid);
}
