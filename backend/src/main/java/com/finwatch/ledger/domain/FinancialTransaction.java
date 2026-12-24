package com.finwatch.ledger.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record FinancialTransaction(
        UUID id,
        UUID tenantId,
        TransactionType type,
        TransactionStatus status,
        String description,
        Instant occurredAt,
        Instant postedAt,
        UUID actorId,
        UUID categoryId,
        String externalReference,
        UUID reversalOfTransactionId) {

    public FinancialTransaction {
        Objects.requireNonNull(id, "id is required");
        Objects.requireNonNull(tenantId, "tenantId is required");
        Objects.requireNonNull(type, "type is required");
        Objects.requireNonNull(status, "status is required");
        Objects.requireNonNull(occurredAt, "occurredAt is required");
        if (description == null || description.isBlank() || description.length() > 500) {
            throw new IllegalArgumentException("Description must contain 1 to 500 characters");
        }
        if (status == TransactionStatus.DRAFT && postedAt != null) {
            throw new IllegalArgumentException("Draft transactions cannot have a posted timestamp");
        }
        if (status == TransactionStatus.POSTED && postedAt == null) {
            throw new IllegalArgumentException("Posted transactions require a posted timestamp");
        }
        if (type == TransactionType.OPENING_BALANCE && categoryId != null) {
            throw new IllegalArgumentException("Opening balances cannot be categorized as income or expense");
        }
    }

    public FinancialTransaction post(Instant postingTime, LedgerJournal journal) {
        if (status != TransactionStatus.DRAFT) {
            throw new IllegalStateException("Only draft transactions can be posted");
        }
        Objects.requireNonNull(postingTime, "postingTime is required");
        Objects.requireNonNull(journal, "journal is required").validateForPosting();
        return new FinancialTransaction(
                id,
                tenantId,
                type,
                TransactionStatus.POSTED,
                description,
                occurredAt,
                postingTime,
                actorId,
                categoryId,
                externalReference,
                reversalOfTransactionId);
    }
}
