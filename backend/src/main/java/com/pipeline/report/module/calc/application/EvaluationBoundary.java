package com.pipeline.report.module.calc.application;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

/** 汇总调用方的未提交行须在原连接上读取。仅将纯内存规划和求值移出调用方事务。 */
@Component
final class EvaluationBoundary {
    private final TransactionTemplate outside;

    EvaluationBoundary(PlatformTransactionManager transactions) {
        outside = new TransactionTemplate(transactions);
        outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }

    // @feature calc-validate @rule C08
    <T> T evaluate(Supplier<T> plan) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) return plan.get();
        return outside.execute(status -> {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException("公式规划与求值须在事务外执行");
            }
            return plan.get();
        });
    }
}
