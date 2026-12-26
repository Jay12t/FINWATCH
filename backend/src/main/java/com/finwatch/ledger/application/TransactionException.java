package com.finwatch.ledger.application;

/** A transaction request that cannot be completed. Messages are safe to show to the user. */
public final class TransactionException extends RuntimeException {
    private final Reason reason;

    private TransactionException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public static TransactionException notFound(String message) {
        return new TransactionException(Reason.NOT_FOUND, message);
    }

    public static TransactionException invalid(String message) {
        return new TransactionException(Reason.INVALID, message);
    }

    public static TransactionException conflict(String message) {
        return new TransactionException(Reason.CONFLICT, message);
    }

    public Reason reason() {
        return reason;
    }

    public enum Reason {
        NOT_FOUND,
        INVALID,
        CONFLICT
    }
}
