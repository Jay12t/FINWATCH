package com.finwatch.ledger.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** {@code description} and {@code reference} are optional. */
public record TransferCommand(
        UUID tenantId,
        UUID actorId,
        String idempotencyKey,
        UUID sourceAccountId,
        UUID destinationAccountId,
        BigDecimal amount,
        String currency,
        String description,
        String reference,
        LocalDate occurredOn) {
}
