package com.finwatch.connection.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One line an institution reported about a followed account.
 *
 * @param source identifies the line, as a hash in hexadecimal
 * @param amount money out is negative
 * @param inOpeningBalance the first balance already included it, so recording it must not change the balance
 * @param reviewReason why the person has to decide, or null
 * @param transactionId the record in the ledger, or null
 * @param settledAmount what that record says, or null
 * @param kept the person kept the record although the institution withdrew the line
 */
public record ExternalLine(
        UUID id,
        UUID connectionId,
        UUID accountId,
        String source,
        BigDecimal amount,
        String currency,
        LocalDate occurredOn,
        String description,
        String reference,
        Status status,
        boolean inOpeningBalance,
        ReviewReason reviewReason,
        UUID suggestedTransactionId,
        UUID suggestedLineId,
        UUID transactionId,
        BigDecimal settledAmount,
        LocalDate settledOn,
        int revision,
        boolean kept) {

    public enum Status {
        /** Not final at the institution. Never recorded. */
        PENDING,
        /** Final, and waiting to be matched or decided. */
        NEW,
        /** Recorded as income or an expense. */
        POSTED,
        /** The same as something the person had already recorded. */
        MATCHED,
        /** One side of a move between the person's own accounts. */
        TRANSFER,
        /** The institution withdrew it. */
        REMOVED,
        /** The person said that it should not count. */
        IGNORED
    }

    public enum ReviewReason {
        POSSIBLE_DUPLICATE,
        POSSIBLE_TRANSFER,
        /** The institution seems to have given the money of an earlier line back. */
        POSSIBLE_REVERSAL,
        /** The institution changed a line that is already recorded. */
        CHANGED,
        /** The institution no longer reports a line that is already recorded. */
        WITHDRAWN
    }

    public boolean settled() {
        return transactionId != null;
    }

    public boolean sameMoney(BigDecimal otherAmount, LocalDate otherDay) {
        return amount.compareTo(otherAmount) == 0 && occurredOn.equals(otherDay);
    }

    /** As the institution reports it now. A line that is already recorded keeps its record. */
    public ExternalLine reported(ExternalLine latest) {
        return new ExternalLine(id, latest.connectionId, accountId, latest.source, latest.amount, currency,
                latest.occurredOn, latest.description, latest.reference, settled() ? status : latest.status,
                settled() || status == Status.NEW ? inOpeningBalance : latest.inOpeningBalance,
                null, null, null, transactionId, settledAmount, settledOn, revision, kept);
    }

    /** Keeps the person's earlier decision, whatever the institution reports now. */
    public ExternalLine settledAs(ExternalLine decided) {
        return new ExternalLine(id, connectionId, accountId, source, amount, currency, occurredOn, description,
                reference, decided.status, inOpeningBalance, null, null, null, decided.transactionId,
                decided.settledAmount, decided.settledOn, revision, kept);
    }

    public ExternalLine review(ReviewReason reason, UUID transaction, UUID line) {
        return new ExternalLine(id, connectionId, accountId, source, amount, currency, occurredOn, description,
                reference, status, inOpeningBalance, reason, transaction, line, transactionId, settledAmount,
                settledOn, revision, kept);
    }

    public ExternalLine settle(Status how, UUID transaction) {
        return new ExternalLine(id, connectionId, accountId, source, amount, currency, occurredOn, description,
                reference, how, inOpeningBalance, null, null, null, transaction, amount, occurredOn, revision, kept);
    }

    /** No longer in the ledger. A later record of the same line gets a new revision. */
    public ExternalLine unsettle(Status next) {
        return new ExternalLine(id, connectionId, accountId, source, amount, currency, occurredOn, description,
                reference, next, inOpeningBalance, null, null, null, null, null, null, revision + 1, kept);
    }

    public ExternalLine keep() {
        return new ExternalLine(id, connectionId, accountId, source, amount, currency, occurredOn, description,
                reference, status, inOpeningBalance, null, null, null, transactionId, settledAmount, settledOn,
                revision, true);
    }
}
