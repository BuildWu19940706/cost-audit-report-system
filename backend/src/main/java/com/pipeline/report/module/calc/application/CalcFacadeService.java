package com.pipeline.report.module.calc.application;

import com.pipeline.report.module.calc.facade.CalcFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
@RequiredArgsConstructor
public class CalcFacadeService implements CalcFacade {
    private final CalculateUseCase calculate;
    private final ValidateUseCase validate;

    @Override
    public Map<String, Object> executeCalculateInLockedTx(Long id, String block, String period, String phase, boolean force, Integer rev) {
        return calculate.executeCalculateInLockedTx(id, block, period, phase, force, rev);
    }

    @Override
    public Map<String, Object> executeValidate(Long id, String period) {
        return validate.executeValidate(id, period);
    }
}
