package com.example.busbooking.support;

import com.example.busbooking.business.port.TransactionRunner;

import java.util.function.Supplier;

/** Executes callbacks directly for business unit tests; does not create real transactions. */
public final class DirectTransactionRunner implements TransactionRunner {
    @Override
    public <T> T inTransaction(Supplier<T> work) {
        return work.get();
    }

    @Override
    public <T> T inReadOnlyTransaction(Supplier<T> work) {
        return work.get();
    }

    @Override
    public <T> T inNewTransaction(Supplier<T> work) {
        return work.get();
    }
}
