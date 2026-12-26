package com.finwatch.ledger.application;

import com.finwatch.account.domain.AccountStatus;
import com.finwatch.ledger.domain.EntrySide;
import com.finwatch.ledger.domain.TransactionType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/** A posted transaction as seen from the financial account it affects. */
public record TransactionView(
        UUID id,
        TransactionType type,
        String description,
        EntrySide accountSide,
        BigDecimal amount,
        String currency,
        UUID accountId,
        String accountName,
        AccountStatus accountStatus,
        UUID categoryId,
        String categoryName,
        LocalDate occurredOn,
        LocalDateTime postedAt,
        UUID reversalOfTransactionId,
        UUID reversedByTransactionId) {

    public boolean hasReversibleType() {
        return type == TransactionType.INCOME || type == TransactionType.EXPENSE;
    }

    public boolean reversible() {
        return hasReversibleType()
                && reversedByTransactionId == null
                && accountStatus != AccountStatus.ARCHIVED;
    }
}
