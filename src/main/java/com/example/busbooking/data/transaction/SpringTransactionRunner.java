package com.example.busbooking.data.transaction;

import com.example.busbooking.business.port.TransactionRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

public final class SpringTransactionRunner implements TransactionRunner {
    private final TransactionTemplate required;
    private final TransactionTemplate readOnly;
    private final TransactionTemplate requiresNew;

    public SpringTransactionRunner(PlatformTransactionManager manager) {
        required = new TransactionTemplate(manager);
        required.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);

        readOnly = new TransactionTemplate(manager);
        readOnly.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        readOnly.setReadOnly(true);

        requiresNew = new TransactionTemplate(manager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public <T> T inTransaction(Supplier<T> work) {
        return required.execute(status -> work.get());
    }

    @Override
    public <T> T inReadOnlyTransaction(Supplier<T> work) {
        return readOnly.execute(status -> work.get());
    }

    @Override
    public <T> T inNewTransaction(Supplier<T> work) {
        return requiresNew.execute(status -> work.get());
    }
}
