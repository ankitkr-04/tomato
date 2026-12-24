package com.indiaai.tomato.common;

import org.springframework.transaction.support.TransactionSynchronizationManager;

/** For steps that take part in the transaction of their caller. */
public final class OpenTransaction {

    private OpenTransaction() {}

    /** Without one, each lock would be released at once and protect nothing. */
    public static void require() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The caller must open a transaction");
        }
    }
}
