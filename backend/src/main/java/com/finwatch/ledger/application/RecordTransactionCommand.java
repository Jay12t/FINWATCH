package com.finwatch.ledger.application;

import com.finwatch.ledger.domain.TransactionType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record RecordTransactionCommand(
        UUID tenantId,
        UUID actorId,
        String idempotencyKey,
        TransactionType type,
        UUID accountId,
        BigDecimal amount,
        String currency,
        UUID categoryId,
        String description,
        LocalDate occurredOn) {
}
