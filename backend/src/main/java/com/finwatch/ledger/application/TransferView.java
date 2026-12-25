package com.finwatch.ledger.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/** A posted movement between two of the tenant's financial accounts. */
public record TransferView(
        UUID id,
        UUID sourceAccountId,
        String sourceAccountName,
        UUID destinationAccountId,
        String destinationAccountName,
        BigDecimal amount,
        String currency,
        String description,
        String reference,
        LocalDate occurredOn,
        LocalDateTime postedAt) {
}
