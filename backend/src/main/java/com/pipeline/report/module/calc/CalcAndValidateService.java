package com.pipeline.report.module.calc;

import com.pipeline.report.common.BizException;
import com.pipeline.report.module.calc.application.*;
import com.pipeline.report.module.calc.facade.CalcFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.function.Supplier;

/** 仅供旧汇总调用方及依赖事务内可见性的存量调用方过渡使用，T20 移除。 */
@Deprecated
@Service
@RequiredArgsConstructor
public class CalcAndValidateService {
    private final CalculateUseCase calculate;
    private final ValidationSourcePreviewUseCase preview;
    private final CalcFacade facade;

    public Map<String, Object> executeCalculate(Long id, String block, String period, String phase, boolean force) {
        return executeCalculate(id, block, period, phase, force, null);
    }

    public Map<String, Object> executeCalculate(Long id, String block, String period, String phase, boolean force, Integer rev) {
        return legacy(() -> TransactionSynchronizationManager.isActualTransactionActive()
                ? facade.executeCalculateInLockedTx(id, block, period, phase, force, rev)
                : calculate.executeCalculate(id, block, period, phase, force, rev));
    }

    public Map<String, Object> validateMaterial(Long id, String period) {
        return legacy(() -> facade.executeValidate(id, period));
    }

    public Map<String, Object> previewValidationSource(Long id, Map<String, Object> request) {
        return legacy(() -> preview.previewValidationSource(id, request));
    }

    private static <T> T legacy(Supplier<T> call) {
        try {
            return call.get();
        } catch (com.pipeline.report.shared.error.BizException ex) {
            if (ex instanceof BizException original) throw original;
            throw new BizException(ex.getCode(), ex.getMessage(), null, ex.isRetryable());
        }
    }
}
